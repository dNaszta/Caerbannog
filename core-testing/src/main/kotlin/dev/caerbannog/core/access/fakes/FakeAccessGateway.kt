package dev.caerbannog.core.access.fakes

import dev.caerbannog.core.access.AccessGateway
import dev.caerbannog.core.access.AccessResult
import dev.caerbannog.core.access.ClientConnection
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
import dev.caerbannog.core.access.StreamClientsRead
import dev.caerbannog.core.streams.ConsumerRow
import dev.caerbannog.core.streams.PublisherRow
import dev.caerbannog.core.access.TopicPermissionRow
import dev.caerbannog.core.access.UserNames
import dev.caerbannog.core.access.UserPermissions
import dev.caerbannog.core.access.WhoAmI
import dev.caerbannog.core.connections.fakes.CallGate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Collections
import java.util.concurrent.atomic.AtomicReference

/**
 * M10-02 test double for [AccessGateway]. Lives in `core-testing`, so the unit tests and the Gherkin steps use the same fake. No network.
 *
 * Honest by design: it answers like the measured broker (M10-00, S-A). A user without a management tag gets [AccessResult.NoManagementTag] on EVERY
 * call (the broker answers 401 on whoami and on vhosts alike); a refused sign-in is [AccessResult.NotAuthorised]; a broker that is down is
 * [AccessResult.Unreachable]. The virtual host list of a non-administrator holds only the hosts the broker lists for it ([listedVhosts]), in broker
 * order (the fake does NOT sort: the view model owns the order). Every call is recorded in [requests] in order ("whoami", "vhosts"), and a test can
 * hold the next call ([holdNext]) to finish it late without any sleep. The fake only has reads: there is nothing in it that could change a broker.
 *
 * M10-03 (measured by the capture `RealBrokerAccessUsersSpikeTest`, fixtures `s-b-users-*`, `s-b-topic-permissions-*`, `s-b-user-permissions-*`): `users()` and
 * `permissionsOf()` answer [AccessResult.NotAuthorised] to a user without the `administrator` tag (the broker's 401 "Not administrator user" is not the
 * management-tag 401), `permissionsOf` of a name that is not an internal user (a token user, an unknown name) answers [AccessResult.NotFound] (404), a user
 * with no row answers an empty [UserPermissions], an empty pattern is [PatternReading.NoPermission], and like the real gateway every name and pattern passes
 * [SecretGuard] (so a name that looks like a token comes out as the hidden marker). The fake keeps no hash and no tag of any user: there is nothing to leak.
 * Requests are recorded as "whoami", "vhosts", "users" and "permissions:<user>" (the real gateway does two GETs for that last one).
 *
 * M10-06 (measured by the spike M10-00, S-D to S-H, S-N, S-O): `connections(page)` pages like the broker (pages of at most
 * [ClientsLimits.PAGE_SIZE], `total_count` the whole list, a page past the last one is [AccessResult.Unexpected]), `consumers()` ignores paging (one answer, bounded to
 * [ClientsLimits.MAX_CONSUMERS] with `cut`), a `management` user sees only the connections, channels and consumers of its own user NAME (shared names share visibility), a
 * `monitoring` or `administrator` user sees all. Records are built as the broker returns them (every client property, noise fields included, hostile values on demand, see
 * [HostileValues]) and then pass the SAME `SecretGuard` allow-list as the real gateway, so what a test sees is what leaves the real gateway. Publishers of a queue: the queue
 * lists its exchanges, an exchange lists the users publishing to it ONLY when [detailedRates] is true (the default rates mode lists none, S-G). Requests are recorded as
 * "connections:<page>", "consumers" and "queue-publishers:<vhost>/<queue>". The fake has no call that could change a broker or read a queue message.
 *
 * M10-07: `streamClients(vhost, stream)` answers the rows a test put there ([setStreamClients], [addStreamPublisher], [addStreamConsumer]; a row built with an EMPTY connection name is a
 * settling row, exactly what the broker sends for a client that has just attached), every text of a row passes the SAME `SecretGuard.redactAll` with [heldSecret] as the real gateway
 * (hidden count in the result), [streamPluginMissing] answers [StreamClientsRead.PluginMissing] (a Loaded value, as the real gateway: a 404 on the top-level path), and
 * [streamClientsFailure] answers any other result. Recorded as "stream-clients:<vhost>/<stream>". [streamEndpointsFilterByUser] (default true, measured by spike S-Q) makes a `management`-only user see the rows of its own user only. MQTT clients are plain connections: `addConnection(user, protocol = "MQTT 5-0", clientProperties = mapOf("client_id" to ...))`.
 */
class FakeAccessGateway : AccessGateway {
    @Volatile var user: String = "svc-orders"
    @Volatile var tags: List<String> = listOf("monitoring")
    @Volatile var internalUser: Boolean = true

    /** The names `GET /api/vhosts` lists for the user, in the broker's order. */
    @Volatile var listedVhosts: List<String> = emptyList()

    /** The broker answers 401 "Not management user" on every call. */
    @Volatile var hasManagementTag: Boolean = true

    /** The broker answers a plain 401 (wrong or expired credentials) on every call. */
    @Volatile var refusesSignIn: Boolean = false

    /** The connection is a known 3.x broker as the real gateway sees it: every call is [AccessResult.NotOffered] and nothing is sent. */
    @Volatile var notOffered: Boolean = false

    /** The broker does not answer at all: every call is [AccessResult.Unreachable]. */
    @Volatile var unreachable: Boolean = false

    /** M10-10: the broker closed the connection with `credential expired` (code 320): every call is [AccessResult.TokenExpired]. */
    @Volatile var tokenExpired: Boolean = false

    /** M10-10 part 2: the broker refuses the credential mid-session (401 `Not_Authorized`): every call is [AccessResult.SignInRefused]. Not [refusesSignIn] (that is a bare NotAuthorised). */
    @Volatile var signInRefused: Boolean = false

    /** When set, `whoami` answers this instead of the user (for example `Unexpected("HTTP 500")`). */
    @Volatile var whoamiFailure: AccessResult<WhoAmI>? = null

    /** When set, `vhosts` answers this instead of the list (for example `Unexpected("HTTP 500")`); whoami still answers. */
    @Volatile var vhostsFailure: AccessResult<List<String>>? = null

    /** M10-03: the internal users `GET /api/users` lists, in the broker's order. A token user is never in it. */
    @Volatile var internalUsers: List<String> = emptyList()

    /** M10-03: the held secret the guard is given, as the real gateway reads it per call. */
    @Volatile var heldSecret: String? = null

    /** M10-03: when set, `users` answers this instead of the list (for example `Unexpected("HTTP 500")`). */
    @Volatile var usersFailure: AccessResult<UserNames>? = null

    /** M10-03: when set, `permissionsOf` answers this for every user (for example `Unexpected("HTTP 500")`). */
    @Volatile var permissionsFailure: AccessResult<UserPermissions>? = null

    /**
     * M10-05: what `GET /api/nodes` says about the OAuth 2 plugin once every node answered fully. Default [OAuthPlugin.NotLoaded] (a broker without the plugin).
     * Honest like the measured broker (S-C): a user with neither the `administrator` nor the `monitoring` tag gets [AccessResult.NotAuthorised] (401), and the
     * fake keeps nothing of the node answer but this value (no `config_files`, no `auth_mechanisms`).
     */
    @Volatile var plugins: OAuthPlugin = OAuthPlugin.NotLoaded

    /**
     * M10-05: when set, `plugins` answers this instead (for example `NotAuthorised` for a user that may not read the node list, or
     * `Unexpected("nodes without enabled_plugins")` for the 6-key answer a node gives right after its start, which must never read as "plugin not loaded").
     */
    @Volatile var pluginsFailure: AccessResult<OAuthPlugin>? = null

    /** M10-05: the host this fake stands for (the profile's own broker), set when a connection is opened. Every call records it in [requestedHosts]. */
    @Volatile var host: String = "unset"

    /** M10-05: the hosts every request went to: the "no request to any identity provider" scenario compares this set to the profile's host. */
    val requestedHosts: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())

    // ---- M10-06 ------------------------------------------------------------------------------------------------------------------------------------------------

    /** The broker runs with `management.rates_mode = detailed` (S-G): exchanges list the users that publish to them. Default false (the default mode lists none). */
    @Volatile var detailedRates: Boolean = false

    /** When set, `connections` answers this for every page (for example `Unexpected("HTTP 500")`). */
    @Volatile var connectionsFailure: AccessResult<ConnectionPage>? = null

    /** When set, `consumers` answers this. */
    @Volatile var consumersFailure: AccessResult<ConsumerList>? = null

    /** When set, `queuePublishers` answers this (for example `NotAuthorised`). */
    @Volatile var publishersFailure: AccessResult<QueuePublishers>? = null

    /** A broker whose `page_count` and `total_count` are not what its pages hold (a broken or hostile one): pages cycle through the real ones and are non-empty. Null: honest. */
    @Volatile var reportedPageCount: Int? = null
    @Volatile var reportedTotal: Int? = null

    /** From this page on `items` is empty although `page_count` says more (the broker's count was wrong). Null: never. */
    @Volatile var emptyFromPage: Int? = null

    /** When set, `connections(n)` answers [AccessResult.Unreachable] for exactly this page number (the broker goes away mid-read). */
    @Volatile var unreachableAtConnectionsPage: Int? = null

    /** What a connection of the broker looks like before the guard: the fields that matter, and every client property the client sent (the broker returns them all, S-N). */
    class Conn(
        val user: String,
        val name: String,
        val vhost: String = "/",
        val node: String = "rabbit@node-1",
        val protocol: String = "AMQP 0-9-1",
        val state: String = "running",
        val channels: Int = 1,
        val tls: Boolean = true,
        val authMechanism: String = "PLAIN",
        val connectedAt: Long = 1_795_598_146_143,
        val clientProperties: Map<String, String> = emptyMap(),
        val userProvidedName: String? = null,
    )

    /** M10-07: the stream endpoints answer 404 on the top-level path (no `rabbitmq_stream_management`). */
    @Volatile var streamPluginMissing: Boolean = false

    /** M10-07: when set, `streamClients` answers this (for example `NotAuthorised`, `Unexpected("HTTP 500")`). */
    @Volatile var streamClientsFailure: AccessResult<StreamClientsRead>? = null

    /** M10-07 (spike S-Q: the stream endpoints filter by user name): true makes a `management`-only user see only rows whose user is its own. A row with no user is always visible. */
    @Volatile var streamEndpointsFilterByUser: Boolean = true

    private val streamRows = java.util.concurrent.ConcurrentHashMap<Pair<String, String>, Pair<List<PublisherRow>, List<ConsumerRow>>>()

    private class Cons(val queue: String, val vhost: String, val tag: String, val user: String, val connection: String, val channel: Int, val active: Boolean, val prefetch: Int)

    private val conns: MutableList<Conn> = Collections.synchronizedList(ArrayList())
    private val consumersOf: MutableList<Cons> = Collections.synchronizedList(ArrayList())
    private val bindings: MutableList<Triple<String, String, String>> = Collections.synchronizedList(ArrayList()) // vhost, exchange, queue
    private val publishing: MutableList<Triple<String, String, String>> = Collections.synchronizedList(ArrayList()) // vhost, exchange, user
    private companion object {
        const val LYING_PAGE_BUDGET = 150
    }

    private var nextPort = 40_000

    /** The broker has no connection, channel, consumer, binding or publisher any more (a test that needs an empty or a differently filled broker). */
    fun clearClients() {
        conns.clear(); consumersOf.clear(); bindings.clear(); publishing.clear()
    }

    /** A connection as the broker lists it; its `name` is the `ip:port -> ip:port` text unless given. Returns that name. */
    fun addConnection(user: String, name: String? = null, clientProperties: Map<String, String> = emptyMap(), userProvidedName: String? = null, channels: Int = 1, vhost: String = "/", protocol: String = "AMQP 0-9-1", tls: Boolean = true): String {
        val brokerName = name ?: "10.0.4.${nextPort % 250}:${nextPort++} -> 10.0.0.5:5671"
        conns += Conn(user, brokerName, vhost = vhost, channels = channels, protocol = protocol, tls = tls, clientProperties = clientProperties, userProvidedName = userProvidedName)
        return brokerName
    }

    /** [count] cheap connections of [user], each with the client property `connection_name` "<user>-<n>". */
    fun addConnections(user: String, count: Int, channelsEach: Int = 1) {
        repeat(count) { n -> addConnection(user, clientProperties = mapOf("connection_name" to "$user-${n + 1}"), channels = channelsEach) }
    }

    /** A consumer of [queue] on a channel of a connection of [user]; [connection] is the broker name of that connection. */
    fun addConsumer(queue: String, vhost: String = "/", tag: String, user: String, connection: String, channel: Int = 1, active: Boolean = true, prefetch: Int = 0) {
        consumersOf += Cons(queue, vhost, tag, user, connection, channel, active, prefetch)
    }

    /** M10-07: replaces the publishers and consumers of [stream] on [vhost]. Build rows with `FakeStreamCatalog.publisher(...)` and `FakeStreamCatalog.consumer(...)`; an empty `connectionName` is a settling row. */
    fun setStreamClients(vhost: String, stream: String, publishers: List<PublisherRow>, consumers: List<ConsumerRow>) {
        streamRows[vhost to stream] = publishers to consumers
    }

    fun addStreamPublisher(vhost: String, stream: String, row: PublisherRow) {
        val (p, c) = streamRows[vhost to stream] ?: (emptyList<PublisherRow>() to emptyList())
        streamRows[vhost to stream] = (p + row) to c
    }

    fun addStreamConsumer(vhost: String, stream: String, row: ConsumerRow) {
        val (p, c) = streamRows[vhost to stream] ?: (emptyList<PublisherRow>() to emptyList())
        streamRows[vhost to stream] = p to (c + row)
    }

    /** The exchange [exchange] is bound to the queue [queue]: the queue lists it as an incoming exchange. */
    fun bind(exchange: String, queue: String, vhost: String = "/") {
        bindings += Triple(vhost, exchange, queue)
    }

    /** A channel of [user] publishes to [exchange]; the broker only says so with [detailedRates]. */
    fun publishesTo(exchange: String, user: String, vhost: String = "/") {
        publishing += Triple(vhost, exchange, user)
    }

    /** Hides what the connected user may not see: a `management` user sees only its own user name, a `monitoring` or `administrator` user sees all. */
    private fun sees(owner: String): Boolean = "monitoring" in tags || "administrator" in tags || owner == user

    private fun pageOf(total: Int, page: Int): Pair<IntRange, Int>? {
        val pageCount = maxOf(1, (total + ClientsLimits.PAGE_SIZE - 1) / ClientsLimits.PAGE_SIZE)
        if (page < 1 || page > pageCount) return null
        val from = (page - 1) * ClientsLimits.PAGE_SIZE
        return from until minOf(total, from + ClientsLimits.PAGE_SIZE) to pageCount
    }

    override suspend fun connections(page: Int): AccessResult<ConnectionPage> {
        enter("connections", record = "connections:$page")
        common()?.let { return it }
        connectionsFailure?.let { return it }
        if (unreachableAtConnectionsPage == page) return AccessResult.Unreachable
        val visible = synchronized(conns) { conns.filter { sees(it.user) } }
        val lying = reportedPageCount
        if (lying != null) {
            if (page < 1 || page > lying) return AccessResult.Unexpected("HTTP 400")
            // A guard for a test of a view model that does not bound its page loop: after this many pages the fake gives up instead of letting the test run for minutes.
            if (page > LYING_PAGE_BUDGET) return AccessResult.Unexpected("test fake: page budget exhausted")
            val empty = emptyFromPage?.let { page >= it } == true
            val real = maxOf(1, (visible.size + ClientsLimits.PAGE_SIZE - 1) / ClientsLimits.PAGE_SIZE)
            val slice = if (empty || visible.isEmpty()) emptyList() else visible.slice(pageOf(visible.size, (page - 1) % real + 1)!!.first)
            val items = slice.map { c -> connectionOf(SecretGuard.guardConnection(connectionRecord(c), heldSecret).fields) }
            return AccessResult.Loaded(ConnectionPage(items, page, lying, reportedTotal ?: visible.size, 0))
        }
        val (range, pageCount) = pageOf(visible.size, page) ?: return AccessResult.Unexpected("HTTP 400")
        var hidden = 0
        val items = visible.slice(range).map { c ->
            val guarded = SecretGuard.guardConnection(connectionRecord(c), heldSecret)
            hidden += guarded.hidden
            connectionOf(guarded.fields)
        }
        return AccessResult.Loaded(ConnectionPage(items, page, pageCount, visible.size, hidden))
    }

    override suspend fun consumers(): AccessResult<ConsumerList> {
        enter("consumers")
        common()?.let { return it }
        consumersFailure?.let { return it }
        val visible = synchronized(consumersOf) { consumersOf.filter { sees(it.user) } }
        var hidden = 0
        val all = visible.map { c ->
            val guarded = SecretGuard.guardConsumer(consumerRecord(c), heldSecret)
            hidden += guarded.hidden
            val f = guarded.fields
            QueueConsumer(
                queue = f["queue.name"].orEmpty(), vhost = f["queue.vhost"].orEmpty(), consumerTag = f["consumer_tag"].orEmpty(), channel = f["channel_details.number"].orEmpty(),
                connection = f["channel_details.connection_name"].orEmpty(), user = f["channel_details.user"].orEmpty(), active = f["active"] == "true", prefetch = f["prefetch_count"]?.toIntOrNull(),
            )
        }
        return AccessResult.Loaded(ConsumerList(all.take(ClientsLimits.MAX_CONSUMERS), all.size, cut = all.size > ClientsLimits.MAX_CONSUMERS, hidden = hidden))
    }

    override suspend fun queuePublishers(vhost: String, queue: String): AccessResult<QueuePublishers> {
        enter("queue-publishers", record = "queue-publishers:$vhost/$queue")
        common()?.let { return it }
        publishersFailure?.let { return it }
        if (!detailedRates) return AccessResult.Loaded(QueuePublishers.PublishersUnknown)
        val exchanges = synchronized(bindings) { bindings.filter { it.first == vhost && it.third == queue }.map { it.second }.distinct() }
        val rows = exchanges.flatMap { x ->
            synchronized(publishing) { publishing.filter { it.first == vhost && it.second == x && sees(it.third) }.map { it.third }.distinct() }
                .map { u -> PublishesTo(guard(u), guard(x), guard(queue)) }
        }
        return AccessResult.Loaded(if (rows.isEmpty()) QueuePublishers.PublishersUnknown else QueuePublishers.Told(rows))
    }

    override suspend fun streamClients(vhost: String, stream: String): AccessResult<StreamClientsRead> {
        enter("stream-clients", record = "stream-clients:$vhost/$stream")
        common()?.let { return it }
        streamClientsFailure?.let { return it }
        if (streamPluginMissing) return AccessResult.Loaded(StreamClientsRead.PluginMissing)
        val (publishers, consumers) = streamRows[vhost to stream] ?: (emptyList<PublisherRow>() to emptyList())
        val own = streamEndpointsFilterByUser && "monitoring" !in tags && "administrator" !in tags
        fun visible(rowUser: String?): Boolean = !own || rowUser == null || rowUser == user
        var hidden = 0
        fun text(raw: String): String = SecretGuard.redact(raw, heldSecret).also { if (it.hidden) hidden++ }.text
        fun textOrNull(raw: String?): String? = raw?.let(::text)
        val shownPublishers = publishers.filter { visible(it.user) }.map { it.copy(connectionName = text(it.connectionName), user = textOrNull(it.user), reference = textOrNull(it.reference)) }
        val shownConsumers = consumers.filter { visible(it.user) }.map { it.copy(connectionName = text(it.connectionName), user = textOrNull(it.user), name = textOrNull(it.name)) }
        return AccessResult.Loaded(StreamClientsRead.Rows(shownPublishers, shownConsumers, hidden))
    }

    private fun connectionRecord(c: Conn): JsonObject {
        val peerHost = "10.0.4.${c.name.substringBefore(':').substringAfterLast('.').filter { it.isDigit() }.ifEmpty { "1" }}"
        val client = buildMap<String, kotlinx.serialization.json.JsonElement> {
            c.clientProperties.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
            put("capabilities", JsonObject(mapOf("basic.nack" to JsonPrimitive(true)))) // noise the guard must drop
        }
        return JsonObject(
            buildMap {
                put("name", JsonPrimitive(c.name)); put("user", JsonPrimitive(c.user)); put("vhost", JsonPrimitive(c.vhost)); put("node", JsonPrimitive(c.node))
                put("state", JsonPrimitive(c.state)); put("protocol", JsonPrimitive(c.protocol)); put("peer_host", JsonPrimitive(peerHost)); put("peer_port", JsonPrimitive(c.name.substringAfter(':').substringBefore(' ').toIntOrNull() ?: 0))
                put("connected_at", JsonPrimitive(c.connectedAt)); put("channels", JsonPrimitive(c.channels)); put("auth_mechanism", JsonPrimitive(c.authMechanism)); put("ssl", JsonPrimitive(c.tls))
                c.userProvidedName?.let { put("user_provided_name", JsonPrimitive(it)) }
                put("client_properties", JsonObject(client))
                // Fields the broker returns that the app must never keep (S-N / S-O): they are in the record, the guard drops them.
                put("recv_oct", JsonPrimitive(1234)); put("garbage_collection", JsonObject(mapOf("minor_gcs" to JsonPrimitive(9)))); put("peer_cert_subject", JsonPrimitive("CN=client"))
            },
        )
    }

    private fun connectionOf(f: Map<String, String>): ClientConnection = ClientConnection(
        user = f["user"].orEmpty(), name = f["name"].orEmpty(), vhost = f["vhost"].orEmpty(), node = f["node"], peer = f["peer_host"]?.let { "$it:${f["peer_port"]}" },
        protocol = f["protocol"], state = f["state"], channels = f["channels"]?.toIntOrNull() ?: 0, tls = f["ssl"] == "true", authMechanism = f["auth_mechanism"],
        connectedAtMillis = f["connected_at"]?.toLongOrNull(), product = f["client_properties.product"], version = f["client_properties.version"], platform = f["client_properties.platform"],
        connectionName = f["client_properties.connection_name"] ?: f["user_provided_name"],
        clientId = f["client_properties.client_id"],
    )

    private fun consumerRecord(c: Cons): JsonObject = JsonObject(
        mapOf(
            "consumer_tag" to JsonPrimitive(c.tag), "active" to JsonPrimitive(c.active), "prefetch_count" to JsonPrimitive(c.prefetch), "ack_required" to JsonPrimitive(false),
            "arguments" to JsonObject(mapOf("x-note" to JsonPrimitive("dropped"))), "exclusive" to JsonPrimitive(false), "activity_status" to JsonPrimitive("up"),
            "queue" to JsonObject(mapOf("name" to JsonPrimitive(c.queue), "vhost" to JsonPrimitive(c.vhost))),
            "channel_details" to JsonObject(
                mapOf(
                    "connection_name" to JsonPrimitive(c.connection), "name" to JsonPrimitive("${c.connection} (${c.channel})"), "number" to JsonPrimitive(c.channel),
                    "node" to JsonPrimitive("rabbit@node-1"), "peer_host" to JsonPrimitive("10.0.4.1"), "peer_port" to JsonPrimitive(40_000), "user" to JsonPrimitive(c.user),
                ),
            ),
        ),
    )

    private class Perm(val user: String, val vhost: String, val configure: String, val write: String, val read: String)
    private class Topic(val user: String, val vhost: String, val exchange: String, val write: String, val read: String)

    private val perms: MutableList<Perm> = Collections.synchronizedList(ArrayList())
    private val topics: MutableList<Topic> = Collections.synchronizedList(ArrayList())

    /** M10-03: [name] is an internal user of the broker (listed, and answers 200 with an empty list when it has no row). */
    fun addUser(name: String) { if (name !in internalUsers) internalUsers = internalUsers + name }

    /** M10-03: a permission row for [user] on [vhost] (replaces an earlier row of the same pair); the user becomes an internal user. */
    fun setPermissions(user: String, vhost: String, configure: String, write: String, read: String) {
        addUser(user)
        perms.removeAll { it.user == user && it.vhost == vhost }
        perms += Perm(user, vhost, configure, write, read)
    }

    /** M10-03: a topic permission row for [user] on [vhost] and [exchange]. */
    fun setTopicPermissions(user: String, vhost: String, exchange: String, write: String, read: String) {
        addUser(user)
        topics.removeAll { it.user == user && it.vhost == vhost && it.exchange == exchange }
        topics += Topic(user, vhost, exchange, write, read)
    }

    /** Names of the calls in order: "whoami", "vhosts", "users", "permissions:<user>", "plugins" (M10-05). Thread-safe; tests may clear it. */
    val requests: MutableList<String> = Collections.synchronizedList(ArrayList())

    private val gate = AtomicReference<Pair<String, CallGate>?>(null)

    /** The next call named [call] ("whoami", "vhosts", "users" or "permissions") waits until the gate is released. */
    fun holdNext(call: String, ignoreCancellation: Boolean = false): CallGate {
        val g = CallGate(ignoreCancellation)
        gate.set(call to g)
        return g
    }

    override suspend fun whoAmI(): AccessResult<WhoAmI> {
        enter("whoami")
        return common() ?: whoamiFailure ?: AccessResult.Loaded(WhoAmI(user, tags, internalUser))
    }

    override suspend fun virtualHosts(): AccessResult<List<String>> {
        enter("vhosts")
        return common() ?: vhostsFailure ?: AccessResult.Loaded(listedVhosts.toList())
    }

    override suspend fun users(): AccessResult<UserNames> {
        enter("users")
        return common() ?: administratorOnly() ?: usersFailure ?: AccessResult.Loaded(UserNames(SecretGuard.redactAll(internalUsers, heldSecret).values))
    }

    override suspend fun permissionsOf(user: String): AccessResult<UserPermissions> {
        enter("permissions", record = "permissions:$user")
        common()?.let { return it }
        administratorOnly()?.let { return it }
        permissionsFailure?.let { return it }
        if (user !in internalUsers) return AccessResult.NotFound
        val rows = synchronized(perms) { perms.filter { it.user == user } }.map {
            PermissionRow(guard(it.vhost), cell(it.configure), cell(it.write), cell(it.read))
        }
        val topicRows = synchronized(topics) { topics.filter { it.user == user } }.map {
            TopicPermissionRow(guard(it.vhost), guard(it.exchange), cell(it.write), cell(it.read))
        }
        return AccessResult.Loaded(UserPermissions(user, rows, topicRows))
    }

    override suspend fun plugins(): AccessResult<OAuthPlugin> {
        enter("plugins")
        common()?.let { return it }
        if ("administrator" !in tags && "monitoring" !in tags) return AccessResult.NotAuthorised
        return pluginsFailure ?: AccessResult.Loaded(plugins)
    }

    /** The broker's 401 "Not administrator user": not the management-tag 401, so [AccessResult.NotAuthorised]. */
    private fun administratorOnly(): AccessResult<Nothing>? = if ("administrator" in tags) null else AccessResult.NotAuthorised

    private fun guard(text: String): String = SecretGuard.redact(text, heldSecret).text

    private fun cell(raw: String): PatternCell {
        val guarded = SecretGuard.redact(raw, heldSecret)
        return PatternCell(guarded.text, if (raw.isEmpty()) PatternReading.NoPermission else PatternReading.HasPattern(guarded.text), guarded.hidden)
    }

    private fun common(): AccessResult<Nothing>? = when {
        notOffered -> AccessResult.NotOffered
        unreachable -> AccessResult.Unreachable
        tokenExpired -> AccessResult.TokenExpired
        signInRefused -> AccessResult.SignInRefused
        !hasManagementTag -> AccessResult.NoManagementTag
        refusesSignIn -> AccessResult.NotAuthorised
        else -> null
    }

    private suspend fun enter(call: String, record: String = call) {
        // A known 3.x broker (AQ6): the real gateway sends nothing, so the log of requests sent stays empty (M10-08 step 4).
        if (notOffered) return
        requests += record
        requestedHosts += host
        val held = gate.get()
        if (held != null && held.first == call && gate.compareAndSet(held, null)) held.second.await()
    }
}
