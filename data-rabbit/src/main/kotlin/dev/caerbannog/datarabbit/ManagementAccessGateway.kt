package dev.caerbannog.datarabbit

import dev.caerbannog.core.access.AccessGateway
import dev.caerbannog.core.access.AccessResult
import dev.caerbannog.core.access.ClientConnection
import dev.caerbannog.core.access.StreamClientsRead
import dev.caerbannog.core.access.ClientsColumns
import dev.caerbannog.core.access.ClientsLimits
import dev.caerbannog.core.access.ConnectionPage
import dev.caerbannog.core.access.ConsumerList
import dev.caerbannog.core.access.PublishesTo
import dev.caerbannog.core.access.QueueConsumer
import dev.caerbannog.core.access.QueuePublishers
import dev.caerbannog.core.access.OAuthPlugin
import dev.caerbannog.core.access.PatternCell
import dev.caerbannog.core.access.PatternReading
import dev.caerbannog.core.access.PermissionRow
import dev.caerbannog.core.access.SecretGuard
import dev.caerbannog.core.access.TopicPermissionRow
import dev.caerbannog.core.access.UserNames
import dev.caerbannog.core.access.UserPermissions
import dev.caerbannog.core.access.WhoAmI
import dev.caerbannog.core.connections.isMigrationSourceOnly
import dev.caerbannog.core.streams.CatalogResult
import dev.caerbannog.core.streams.ConsumerRow
import dev.caerbannog.core.streams.PublisherRow
import dev.caerbannog.core.json.UntrustedJson
import dev.caerbannog.core.json.parseUntrustedJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The [AccessGateway] over the management API of the held connection ([http], [requests]): GET only, the profile's own scheme and port, and every
 * string that leaves passes [SecretGuard] (with the held secret from [heldSecret], read per call and never stored), so the data is already
 * redacted when it leaves `data-rabbit`. A known 3.x [brokerVersion] refuses and sends nothing; an unknown version does not (same rule as
 * `isMigrationSourceOnly`). No broker body is ever put in a result: a refusal is a type, a failure is a status text or a fixed sentence.
 */
internal class ManagementAccessGateway(
    private val http: ManagementHttp,
    private val requests: ManagementRequests,
    private val brokerVersion: String?,
    private val heldSecret: () -> String? = { null },
) : AccessGateway {
    // One read-only catalog over the same held connection, for the stream calls (M10-07).
    private val catalog = ManagementStreamCatalog(http, requests)

    override suspend fun whoAmI(): AccessResult<WhoAmI> = read(requests.whoami(), ::parseWhoAmI)

    override suspend fun virtualHosts(): AccessResult<List<String>> = read(requests.vhosts(), ::parseVirtualHosts)

    override suspend fun users(): AccessResult<UserNames> = read(requests.users(), ::parseUsers)

    /** Two GETs; a result only when both parse, so the tab never draws half a table. The first answer that is not a table decides the result (404: a token user). */
    override suspend fun permissionsOf(user: String): AccessResult<UserPermissions> {
        return read(requests.userPermissions(user), ::parsePermissionRows, notFoundIsResult = true).andThen { rows ->
            read(requests.userTopicPermissions(user), ::parseTopicRows, notFoundIsResult = true).andThen { topics ->
                AccessResult.Loaded(UserPermissions(user, rows, topics))
            }
        }
    }

    /**
     * `GET /api/nodes`, strict parse (spike M10-00, S-C: the first answer after a start had 6 keys, later ones 98). A node counts only when its object has the key
     * `enabled_plugins` (a list); the plugin counts when its exact name is in that list, or is the `name` of an `applications` entry of such a node. Only `name` of an
     * entry and those two keys are read; nothing else of the body is kept or reported.
     */
    override suspend fun plugins(): AccessResult<OAuthPlugin> {
        val answer = read(requests.nodes(), { root, _ -> parseNodes(root) }).andThen { verdict ->
            when (verdict) {
                NodesVerdict.Differ -> AccessResult.Unexpected(NODES_DIFFER)
                NodesVerdict.AllListIt -> AccessResult.Loaded(OAuthPlugin.Loaded)
                NodesVerdict.NoneListsIt -> AccessResult.Loaded(OAuthPlugin.NotLoaded)
            }
        }
        // Any 401 is "this user may not read the node list", whatever the broker's reason says.
        return if (answer == AccessResult.NoManagementTag) AccessResult.NotAuthorised else answer
    }

    /** One page of `GET /api/connections`. The page number is the caller's to get right: below 1 nothing is sent. */
    override suspend fun connections(page: Int): AccessResult<ConnectionPage> {
        if (page < 1) return AccessResult.Unexpected(BAD_PAGE)
        return read(requests.connectionsPage(page, ClientsColumns.CONNECTIONS), { root, secret -> parseConnections(root, page, secret) })
    }

    /** One `GET /api/consumers` (the broker ignores paging, S-O): at most [ClientsLimits.MAX_CONSUMERS] records are kept, the answer says when it was cut. */
    override suspend fun consumers(): AccessResult<ConsumerList> =
        read(requests.consumerList(ClientsColumns.CONSUMERS), ::parseConsumers)

    /**
     * The queue is read for its `incoming` (exchanges bound to it, never users); each exchange (the default one, with the empty name, is skipped and never put in a URL; at most
     * [ClientsLimits.MAX_PUBLISHER_EXCHANGES]) is read for `incoming[].channel_details.user`, which the broker fills only with `management.rates_mode = detailed` (S-G).
     * An exchange that cannot be read (gone, refused, not understood) contributes nothing; a broker that does not answer ends the whole call.
     */
    override suspend fun queuePublishers(vhost: String, queue: String): AccessResult<QueuePublishers> =
        read(requests.queueIncoming(vhost, queue), { root, _ -> parseIncomingExchanges(root) }, notFoundIsResult = true).andThen { exchanges ->
            if (exchanges.isEmpty()) return@andThen AccessResult.Loaded(QueuePublishers.PublishersUnknown)
            val asked = exchanges.take(ClientsLimits.MAX_PUBLISHER_EXCHANGES)
            val secret = heldSecret()
            // Deduped on the raw names BEFORE redaction: two different users that both look like a secret are two rows, not one "hidden" row.
            val rows = LinkedHashMap<Pair<String, String>, PublishesTo>()
            for (exchange in asked) {
                when (val answer = read(requests.exchangeDetail(vhost, exchange), { root, _ -> parseExchangeUsers(root) })) {
                    is AccessResult.Loaded -> answer.value.forEach { user ->
                        rows.getOrPut(user to exchange) {
                            PublishesTo(SecretGuard.redact(user, secret).text, SecretGuard.redact(exchange, secret).text, SecretGuard.redact(queue, secret).text)
                        }
                    }
                    AccessResult.Unreachable -> return@andThen AccessResult.Unreachable
                    else -> Unit
                }
            }
            AccessResult.Loaded(
                if (rows.isEmpty()) QueuePublishers.PublishersUnknown
                else QueuePublishers.Told(rows.values.toList(), cut = exchanges.size > ClientsLimits.MAX_PUBLISHER_EXCHANGES),
            )
        }

    /**
     * M10-07: the publishers and consumers of one stream through the EXISTING [ManagementStreamCatalog] (`GET /api/stream/publishers/{vhost}/{stream}`, `GET /api/stream/consumers/{vhost}`,
     * the plugin probe only after a 404; GET only, never the stream protocol). The catalog parsers pre-date the guard, so every text of a row passes [SecretGuard.redactAll] here with the
     * held password, and the count of replaced values travels in the result. A 404 on both paths with the plugin absent is [StreamClientsRead.PluginMissing], a Loaded value: the queue lists stay
     * usable. No broker body is put in a failure (the catalog drops it before this point). A known 3.x broker is asked nothing.
     */
    override suspend fun streamClients(vhost: String, stream: String): AccessResult<StreamClientsRead> {
        if (isMigrationSourceOnly(brokerVersion)) return AccessResult.NotOffered
        val publishers = when (val answer = catalog.publishers(vhost, stream)) {
            is CatalogResult.Success -> answer.value
            is CatalogResult.Failure -> return answer.asAccess()
        }
        val consumers = when (val answer = catalog.consumers(vhost, stream)) {
            is CatalogResult.Success -> answer.value
            is CatalogResult.Failure -> return answer.asAccess()
        }
        return AccessResult.Loaded(guardStreamRows(publishers, consumers, heldSecret()))
    }

    private fun CatalogResult.Failure.asAccess(): AccessResult<StreamClientsRead> = when (this) {
        CatalogResult.PluginMissing -> AccessResult.Loaded(StreamClientsRead.PluginMissing)
        CatalogResult.NotAuthorised -> AccessResult.NotAuthorised
        CatalogResult.NotFound -> AccessResult.NotFound
        CatalogResult.Unreachable -> AccessResult.Unreachable
        CatalogResult.TokenExpired -> AccessResult.TokenExpired
        CatalogResult.SignInRefused -> AccessResult.SignInRefused
        CatalogResult.BadPaging, CatalogResult.Unexpected -> AccessResult.Unexpected(NOT_UNDERSTOOD)
    }

    // Each text is guarded on its own; the hidden count is summed here. A null text is not a value and is not counted.
    private fun guardStreamRows(publishers: List<PublisherRow>, consumers: List<ConsumerRow>, secret: String?): StreamClientsRead.Rows {
        var hidden = 0
        fun guarded(text: String): String = SecretGuard.redact(text, secret).also { if (it.hidden) hidden++ }.text
        fun guardedOrNull(text: String?): String? = text?.let(::guarded)
        val shownPublishers = publishers.map { it.copy(connectionName = guarded(it.connectionName), user = guardedOrNull(it.user), reference = guardedOrNull(it.reference)) }
        val shownConsumers = consumers.map { it.copy(connectionName = guarded(it.connectionName), user = guardedOrNull(it.user), name = guardedOrNull(it.name)) }
        return StreamClientsRead.Rows(shownPublishers, shownConsumers, hidden)
    }

    /** Continues with the value of a loaded result and passes every other answer on unchanged: a `when` over the sealed type, so no branch can throw. */
    private suspend fun <T, R> AccessResult<T>.andThen(next: suspend (T) -> AccessResult<R>): AccessResult<R> = when (this) {
        is AccessResult.Loaded -> next(value)
        AccessResult.NoManagementTag -> AccessResult.NoManagementTag
        AccessResult.NotAuthorised -> AccessResult.NotAuthorised
        AccessResult.Unreachable -> AccessResult.Unreachable
        AccessResult.TokenExpired -> AccessResult.TokenExpired
        AccessResult.SignInRefused -> AccessResult.SignInRefused
        is AccessResult.Unexpected -> AccessResult.Unexpected(reason)
        AccessResult.NotFound -> AccessResult.NotFound
        AccessResult.NotOffered -> AccessResult.NotOffered
    }

    private sealed interface NodesVerdict {
        data object AllListIt : NodesVerdict

        data object NoneListsIt : NodesVerdict

        data object Differ : NodesVerdict
    }

    // Null (junk, no node, a node without the key) is "not understood": a partial answer is never NotLoaded.
    private fun parseNodes(root: JsonElement): NodesVerdict? {
        val nodes = (root as? JsonArray)?.takeIf { it.isNotEmpty() } ?: return null
        val listed = nodes.map { node ->
            val obj = node as? JsonObject ?: return null
            val enabled = obj[ENABLED_PLUGINS] as? JsonArray ?: return null
            val applications = (obj[APPLICATIONS] as? JsonArray).orEmpty()
            (enabled + applications).any { entry -> pluginName(entry) == OAUTH_PLUGIN }
        }
        return when {
            listed.all { it } -> NodesVerdict.AllListIt
            listed.none { it } -> NodesVerdict.NoneListsIt
            else -> NodesVerdict.Differ
        }
    }

    // A plain string, or the `name` of an object ({name, description, version}); exact equality is done by the caller.
    private fun pluginName(entry: JsonElement): String? = when (entry) {
        is JsonObject -> text(entry["name"])
        else -> text(entry)
    }

    private suspend fun <T> read(url: String, parse: (JsonElement, String?) -> T?, notFoundIsResult: Boolean = false): AccessResult<T> {
        if (isMigrationSourceOnly(brokerVersion)) return AccessResult.NotOffered
        return when (val reply = http.get(url)) {
            ManagementReply.Unreachable, ManagementReply.CertificateRejected, ManagementReply.NoTlsAnswer -> AccessResult.Unreachable
            is ManagementReply.Response -> when (reply.status) {
                200 -> parseBody(reply.body, parse)
                404 -> if (notFoundIsResult) AccessResult.NotFound else AccessResult.Unexpected("HTTP 404")
                401 -> when {
                    ManagementErrors.isNotManagementUser(reply.body) -> AccessResult.NoManagementTag
                    ManagementErrors.isSignInRefused(reply.body) -> AccessResult.SignInRefused
                    else -> AccessResult.NotAuthorised
                }
                403 -> AccessResult.NotAuthorised
                else -> AccessResult.Unexpected("HTTP ${reply.status}")
            }
        }
    }

    private fun <T> parseBody(body: String, parse: (JsonElement, String?) -> T?): AccessResult<T> {
        val root = (parseUntrustedJson(body, MAX_JSON_DEPTH) as? UntrustedJson.Parsed)?.element
        val value = root?.let { parse(it, heldSecret()) }
        return if (value == null) AccessResult.Unexpected(NOT_UNDERSTOOD) else AccessResult.Loaded(value)
    }

    private fun parseWhoAmI(root: JsonElement, secret: String?): WhoAmI? {
        val obj = root as? JsonObject ?: return null
        val name = text(obj["name"]) ?: return null
        val tags = (obj["tags"] as? JsonArray)?.map { text(it) ?: return null } ?: emptyList()
        // A missing flag is not a token user: only an explicit false is the signal (M10-00, S-A).
        val internal = (obj["is_internal_user"] as? JsonPrimitive)?.content != "false"
        val shown = SecretGuard.redactAll(listOf(name) + tags, secret).values
        return WhoAmI(shown.first(), shown.drop(1), internal)
    }

    private fun parseVirtualHosts(root: JsonElement, secret: String?): List<String>? {
        val names = (root as? JsonArray)?.map { text((it as? JsonObject)?.get("name")) ?: return null } ?: return null
        return SecretGuard.redactAll(names, secret).values
    }

    // Names only: every other field of a user (password_hash, tags, limits) is dropped here and never enters a model.
    private fun parseUsers(root: JsonElement, secret: String?): UserNames? {
        val names = (root as? JsonArray)?.map { text((it as? JsonObject)?.get("name")) ?: return null } ?: return null
        return UserNames(SecretGuard.redactAll(names, secret).values)
    }

    private fun parsePermissionRows(root: JsonElement, secret: String?): List<PermissionRow>? =
        (root as? JsonArray)?.map { element ->
            val obj = element as? JsonObject ?: return null
            PermissionRow(
                vhost = SecretGuard.redact(text(obj["vhost"]) ?: return null, secret).text,
                configure = cell(obj["configure"], secret) ?: return null,
                write = cell(obj["write"], secret) ?: return null,
                read = cell(obj["read"], secret) ?: return null,
            )
        }

    private fun parseTopicRows(root: JsonElement, secret: String?): List<TopicPermissionRow>? =
        (root as? JsonArray)?.map { element ->
            val obj = element as? JsonObject ?: return null
            TopicPermissionRow(
                vhost = SecretGuard.redact(text(obj["vhost"]) ?: return null, secret).text,
                exchange = SecretGuard.redact(text(obj["exchange"]) ?: return null, secret).text,
                write = cell(obj["write"], secret) ?: return null,
                read = cell(obj["read"], secret) ?: return null,
            )
        }

    // The raw text stays; the empty string is "no permission", everything else (`^$` included) is a pattern. A hidden pattern is never a regular expression.
    private fun cell(element: JsonElement?, secret: String?): PatternCell? {
        val raw = text(element) ?: return null
        val guarded = SecretGuard.redact(raw, secret)
        return when {
            guarded.hidden -> PatternCell(guarded.text, PatternReading.HasPattern(guarded.text), hidden = true)
            raw.isEmpty() -> PatternCell("", PatternReading.NoPermission)
            else -> PatternCell(raw, PatternReading.HasPattern(raw))
        }
    }

    // The envelope of a paged list. A record without `name` or `user` makes the whole page not understood (never a half list); the guard runs on every kept field.
    private fun parseConnections(root: JsonElement, page: Int, secret: String?): ConnectionPage? {
        val envelope = root as? JsonObject ?: return null
        val records = envelope["items"] as? JsonArray ?: return null
        var hidden = 0
        val items = records.map { element ->
            val record = element as? JsonObject ?: return null
            val guarded = SecretGuard.guardConnection(record, secret)
            hidden += guarded.hidden
            connectionOf(guarded.fields) ?: return null
        }
        return ConnectionPage(
            items = items,
            page = page,
            pageCount = count(envelope["page_count"]) ?: 1,
            totalCount = count(envelope["total_count"]) ?: items.size,
            hidden = hidden,
        )
    }

    private fun connectionOf(f: Map<String, String>): ClientConnection? {
        val name = f["name"] ?: return null
        val user = f["user"] ?: return null
        val peerHost = f["peer_host"]
        return ClientConnection(
            user = user,
            name = name,
            vhost = f["vhost"].orEmpty(),
            node = f["node"],
            peer = peerHost?.let { host -> f["peer_port"]?.let { "$host:$it" } ?: host },
            protocol = f["protocol"],
            state = f["state"],
            channels = f["channels"]?.toIntOrNull() ?: 0,
            tls = f["ssl"] == "true",
            authMechanism = f["auth_mechanism"],
            connectedAtMillis = f["connected_at"]?.toLongOrNull(),
            product = f["client_properties.product"],
            version = f["client_properties.version"],
            platform = f["client_properties.platform"],
            // The user-provided name is the stand-in when the client sent no connection_name (S-N); both are scanned.
            connectionName = f["client_properties.connection_name"] ?: f["user_provided_name"],
            clientId = f["client_properties.client_id"],
        )
    }

    private fun parseConsumers(root: JsonElement, secret: String?): ConsumerList? {
        val records = root as? JsonArray ?: return null
        var hidden = 0
        val kept = records.take(ClientsLimits.MAX_CONSUMERS).map { element ->
            val guarded = SecretGuard.guardConsumer(element as? JsonObject ?: return null, secret)
            hidden += guarded.hidden
            val f = guarded.fields
            QueueConsumer(
                queue = f["queue.name"] ?: return null,
                vhost = f["queue.vhost"] ?: return null,
                consumerTag = f["consumer_tag"] ?: return null,
                channel = f["channel_details.number"].orEmpty(),
                connection = f["channel_details.connection_name"].orEmpty(),
                user = f["channel_details.user"].orEmpty(),
                active = f["active"] == "true",
                prefetch = f["prefetch_count"]?.toIntOrNull(),
            )
        }
        return ConsumerList(kept, total = records.size, cut = records.size > kept.size, hidden = hidden)
    }

    // The names of the exchanges in `incoming`, the default exchange (empty name) left out, each once, in the broker's order.
    private fun parseIncomingExchanges(root: JsonElement): List<String>? {
        val incoming = (root as? JsonObject)?.get("incoming") as? JsonArray ?: return emptyList<String>().takeIf { root is JsonObject }
        return incoming.map { entry ->
            val exchange = (entry as? JsonObject)?.get("exchange") as? JsonObject ?: return null
            text(exchange["name"]) ?: return null
        }.filter { it.isNotEmpty() }.distinct()
    }

    // The users of the channels publishing to the exchange; empty without `incoming` or with default rates (S-G).
    private fun parseExchangeUsers(root: JsonElement): List<String>? {
        val obj = root as? JsonObject ?: return null
        val incoming = obj["incoming"] as? JsonArray ?: return emptyList()
        return incoming.mapNotNull { entry -> text(((entry as? JsonObject)?.get("channel_details") as? JsonObject)?.get("user")) }.distinct()
    }

    private fun count(element: JsonElement?): Int? = (element as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toIntOrNull()

    private fun text(element: JsonElement?): String? = (element as? JsonPrimitive)?.takeIf { it.isString }?.content

    private companion object {
        const val MAX_JSON_DEPTH = 64
        const val NODES_DIFFER = "nodes differ"
        const val ENABLED_PLUGINS = "enabled_plugins"
        const val APPLICATIONS = "applications"
        const val OAUTH_PLUGIN = "rabbitmq_auth_backend_oauth2"
        const val BAD_PAGE = "The page number is not valid."
        const val NOT_UNDERSTOOD = "The answer was not understood."
    }
}
