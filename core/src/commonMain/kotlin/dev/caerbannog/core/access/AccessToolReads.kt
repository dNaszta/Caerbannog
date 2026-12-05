package dev.caerbannog.core.access

import dev.caerbannog.core.streams.StreamClientsTexts

/**
 * M10-08 contract (test developer, COMPILE-ONLY STUB: the types and words are final, the behaviour behind them is not built; every function throws NotImplementedError).
 * The read-only shaping behind the three MCP tools `caerbannog_get_access_summary`, `caerbannog_check_access`, `caerbannog_list_clients` (brief docs/tasks/M10-08-access-mcp-tools.md).
 * Pure decisions live here, the JSON encoding lives in `mcp-server`. Nothing here ever writes: the gateway has GET calls only.
 */
object AccessToolLimits {
    /** The default `limit` of `caerbannog_list_clients` (owner, 2026-12-02, Q-08-1). */
    const val DEFAULT_LIMIT: Int = 100

    /** The largest `limit`; a larger one is clamped, not an error. */
    const val MAX_LIMIT: Int = 500

    /** The total JSON text of any output; rows are dropped from the end of a list until it fits, and `omittedRows` grows by exactly the dropped rows. */
    const val MAX_OUTPUT_CHARS: Int = 100_000

    /** Summary: at most this many virtual hosts, and `rows` plus `topicRows` together at most this many. */
    const val MAX_SUMMARY_ROWS: Int = 200

    /** A profile name echoed in "Profile 'x' not found" is cut to this many characters. */
    const val MAX_PROFILE_ECHO: Int = 200

    /** [asked] null is [DEFAULT_LIMIT]; below 1 is 1; above [MAX_LIMIT] is [MAX_LIMIT]. */
    fun clampLimit(asked: Int?): Int = (asked ?: DEFAULT_LIMIT).coerceIn(1, MAX_LIMIT)
}

/** The fixed words of the three tools. Every text that may carry broker text is NOT here: a failure is [UNREADABLE], never a reason or a body. */
object AccessToolTexts {
    const val NOT_OFFERED: String = "The Access view is not offered on a RabbitMQ 3.x connection (migration source only)."
    const val UNREADABLE: String = "The broker could not be read."
    const val ONLY_ADMINISTRATOR: String = "Only an administrator can read permissions."
    const val TOKEN_USER_PERMISSIONS: String = "Token user: permissions come from the token."
    const val NO_SUCH_USER: String = "The broker has no such user."
    const val CHECK_NOTE: String = "Prediction from the patterns above; the broker decides. Check sends nothing to the broker."
    const val QUEUE_AND_STREAM: String = "Give either 'queue' or 'stream', not both."
    const val OWN_CONNECTIONS: String = "own connections only"
    const val ALL_CONNECTIONS: String = "all connections"
    const val NOT_AVAILABLE_ON_SERVER: String = "This tool is not available on this MCP server."
    const val CONNECT_FAILED: String = "The connection could not be opened."

    fun unknownAction(asked: String?): String = "Unknown action '${asked.orEmpty()}'. Allowed: publish, read, configure."

    /** "Profile 'x' not found"; the name is the agent's own input: redacted whole first (a secret across the cut is still caught), then cut to [AccessToolLimits.MAX_PROFILE_ECHO] characters. */
    fun profileNotFound(name: String): String = "Profile '${SecretGuard.redact(name).text.take(AccessToolLimits.MAX_PROFILE_ECHO)}' not found"

    /** "counts cover the first N connections" (the connection read was cut). */
    fun readNote(read: Int): String = "counts cover the first $read connections"
}

/** The one place the tag decisions of the Access tabs live (spec "Access view (M10)"); the view models and the tools call it. Tags match exactly, case-sensitive. */
object AccessTagRules {
    /** `administrator`, `monitoring` or `management`: the user may read connections at all (otherwise the Clients tab is Locked). */
    fun canSeeConnections(tags: List<String>): Boolean = tags.any { it in SEEING }

    /** `management` and neither `administrator` nor `monitoring`: the broker returns only the user's own connections. */
    fun seesOwnConnectionsOnly(tags: List<String>): Boolean = MANAGEMENT in tags && tags.none { it in BROKER_WIDE }

    /** `administrator` or `monitoring`: `GET /api/nodes` (the OAuth 2 plugin line) may be asked. */
    fun canReadPlugins(tags: List<String>): Boolean = tags.any { it in BROKER_WIDE }

    /** `administrator`: the users and their permissions may be asked. */
    fun canReadPermissions(tags: List<String>): Boolean = ADMINISTRATOR in tags

    private const val ADMINISTRATOR = "administrator"
    private const val MANAGEMENT = "management"
    private val BROKER_WIDE: Set<String> = setOf(ADMINISTRATOR, "monitoring")
    private val SEEING: Set<String> = BROKER_WIDE + MANAGEMENT
}

/** The shared states of every tool (brief "Shared states"). [Ok] is the normal result; the others are decided once, here. */
sealed interface AccessToolResult<out T> {
    data class Ok<T>(val value: T) : AccessToolResult<T>

    /** An input the tool rejects before any broker call ([text] is fixed and may echo the agent's own input only). The server answers `isError`. */
    data class BadInput(val text: String) : AccessToolResult<Nothing>

    /** 3.x: `{available: false, reason: AccessToolTexts.NOT_OFFERED}`; nothing was sent. */
    data object NotOffered : AccessToolResult<Nothing>

    /** `{readable: false, reason: SecretGuard.REASON_NO_MANAGEMENT_TAG}`. */
    data object NoManagementTag : AccessToolResult<Nothing>

    /** `{readable: false, reason: SecretGuard.REASON_REFUSED}`; no other credential is ever tried. */
    data object Refused : AccessToolResult<Nothing>

    /** Unreachable or an unreadable answer: the server answers `isError` with [AccessToolTexts.UNREADABLE] (no reason, no body). */
    data object Unreadable : AccessToolResult<Nothing>
}

// ---- summary ------------------------------------------------------------------------------------------------------------------------------------------------

/** `signIn.oauth2PluginLoaded`: JSON `true`, `false` or `"unknown"`, never "oauth2 backend in use". */
enum class OAuthPluginReading { Loaded, NotLoaded, Unknown }

/** [note] is the `SignInTexts` PLUGIN_* text of the reading (for a token user the statement is [SignInTexts.TOKEN_STATEMENT], in [statement]). */
data class SignInSummary(val tokenUser: Boolean, val oauth2Plugin: OAuthPluginReading, val note: String, val statement: String)

sealed interface PermissionsPart {
    /** [rows] and [topicRows] together at most [AccessToolLimits.MAX_SUMMARY_ROWS] (rows first), [omittedRows] the rest. Source is always "broker". */
    data class Readable(val user: String, val rows: List<PermissionRow>, val topicRows: List<TopicPermissionRow>, val omittedRows: Int) : PermissionsPart

    /** [reason] is one of [AccessToolTexts.ONLY_ADMINISTRATOR], [AccessToolTexts.TOKEN_USER_PERMISSIONS], [AccessToolTexts.NO_SUCH_USER]. */
    data class NotReadable(val reason: String) : PermissionsPart
}

/** Everything of `caerbannog_get_access_summary` except the profile fields. [permissions] null: not asked for. Every text has passed `SecretGuard.redact`. */
data class AccessSummary(
    val user: String,
    val tags: List<String>,
    val tokenUser: Boolean,
    val virtualHosts: List<String>,
    val omittedVirtualHosts: Int,
    val signIn: SignInSummary,
    val honesty: String,
    val permissions: PermissionsPart?,
    val hidden: Int,
)

// ---- check --------------------------------------------------------------------------------------------------------------------------------------------------

/** The raw inputs of `caerbannog_check_access`; [vhost] is already the profile's virtual host when the agent gave none. [name] null or empty is the default exchange for `publish` only. */
data class CheckRequest(val action: String?, val vhost: String, val name: String?, val routingKey: String?, val user: String?)

/** Why the permissions of the asked user cannot be read: JSON codes `locked`, `token_user`, `no_such_user` (never `not_loaded`: nothing is loading in a tool). */
enum class ToolPermissionsUnavailable { Locked, TokenUser, NoSuchUser }

/** The result of a check: the matcher's answer, or the reason there were no permissions to check against. */
sealed interface CheckOutcome {
    /** [answer] is the matcher's (never `PermissionsNotReadable`); `Hit.checked` already passed `SecretGuard.redact`. */
    data class Answered(val answer: AccessAnswer) : CheckOutcome

    data class NotReadable(val reason: ToolPermissionsUnavailable) : CheckOutcome
}

/** [user], [vhost] and the echoed inputs have passed `SecretGuard.redact`. [action] is `publish`, `read` or `configure`. */
data class CheckResult(val user: String, val vhost: String, val action: String, val outcome: CheckOutcome)

// ---- clients ------------------------------------------------------------------------------------------------------------------------------------------------

/** The raw inputs of `caerbannog_list_clients`; [vhost] is already the profile's virtual host when the agent gave none; [limit] is clamped by [AccessToolLimits.clampLimit]. */
data class ClientsRequest(val user: String?, val queue: String?, val stream: String?, val vhost: String, val limit: Int?)

/** One user: connections, channels and protocols counted over the connections read. */
/** [consumers]: consumers of this user among the first [ClientsLimits.MAX_CONSUMERS] the broker listed; null when the consumer call failed or was refused (the tool still answers). */
data class ClientGroup(val user: String, val connections: Int, val channels: Int, val protocols: Map<String, Int>, val consumers: Int? = null)

sealed interface ClientsContent {
    /** The limit used (after the clamp). */
    val limit: Int

    /** A `management`-only user: `visibility` "own connections only" and `visibilityNote` [dev.caerbannog.core.streams.StreamClientsTexts.OWN_CONNECTIONS_NOTICE]. */
    val ownConnectionsOnly: Boolean

    /** Sum of the `hidden` of every read of this tool call. */
    val hidden: Int
}

/**
 * By user. [groups]: one per user over the connections read, more connections first then name, at most [limit] ([omittedGroups]). [rows]: the connections (user then name),
 * filtered by the user filter, at most [limit] ([omittedRows] = matching rows not returned). [mqtt] is `ClientsPresenter.mqttClients` bounded by [limit] ([omittedMqtt]).
 * The user filter applies to [groups], [rows] and [mqtt]; [totalConnections] and [readConnections] stay unfiltered. [consumersCut] is true when the broker's consumer list was cut at 500.
 * [readNote] only when [readCut]. [sharedNameWarning] is `ClientsTexts.SHARED_NAME_NOTICE` whenever at least one group is listed (the tab's rule), else null.
 */
data class ClientsByUser(
    override val limit: Int,
    override val ownConnectionsOnly: Boolean,
    override val hidden: Int,
    val totalConnections: Int,
    val readConnections: Int,
    val readCut: Boolean,
    val readNote: String?,
    val groups: List<ClientGroup>,
    val omittedGroups: Int,
    val rows: List<ClientConnection>,
    val omittedRows: Int,
    val mqtt: List<MqttClientView>,
    val omittedMqtt: Int,
    val consumersCut: Boolean,
    val sharedNameWarning: String?,
) : ClientsContent

/**
 * One queue; the user filter applies to [consumers] and [publishers]. [found] false: `queuePublishers` answered NotFound. [publishersAvailable] false: `PublishersUnknown`, or the read failed,
 * was refused or unreachable (never a tool failure): [publishers] empty, [publishersNote] = `ClientsTexts.PUBLISHERS_UNKNOWN`.
 */
data class ClientsQueue(
    override val limit: Int,
    override val ownConnectionsOnly: Boolean,
    override val hidden: Int,
    val found: Boolean,
    val consumers: List<QueueConsumer>,
    val omittedConsumers: Int,
    val consumersCut: Boolean,
    val publishers: List<PublishesTo>,
    val publishersAvailable: Boolean,
    val publishersNote: String?,
) : ClientsContent

/**
 * One stream: [view] is `StreamClientsView.Rows` (the presenter mapping of the tab, user filter applied), `PluginMissing` or `Gone`. Publishers and consumers in `Rows` are each bounded by
 * [limit] in the broker's order; [omittedPublishers] and [omittedConsumers] count the rest (0 for the other views).
 */
data class ClientsStream(
    override val limit: Int,
    override val ownConnectionsOnly: Boolean,
    override val hidden: Int,
    val view: StreamClientsView,
    val omittedPublishers: Int = 0,
    val omittedConsumers: Int = 0,
) : ClientsContent

/** The shaping of the three tools over one [AccessGateway]. A fresh instance per call is fine; it keeps no state. */
class AccessToolReads(private val access: AccessGateway, private val matcher: AccessMatcher = AccessMatcher()) {
    /**
     * Calls: `whoAmI()`, `virtualHosts()`, `plugins()` only when [AccessTagRules.canReadPlugins], and with [includePermissions] `permissionsOf(user)` only when readable
     * (ONE function serves summary and check, in this order: the target is the connection user and it is a token user: [AccessToolTexts.TOKEN_USER_PERMISSIONS], no call;
     * no administrator tag: [AccessToolTexts.ONLY_ADMINISTRATOR], no call; else `permissionsOf(target)`; a token administrator asking about ANOTHER user reads it; `NotFound`: [AccessToolTexts.NO_SUCH_USER]). [user] null is the connection user. Input longer than [AccessLimits.MAX_NAME] is [AccessToolResult.BadInput].
     */
    suspend fun summary(user: String?, includePermissions: Boolean): AccessToolResult<AccessSummary> {
        validateSummary(user)?.let { return AccessToolResult.BadInput(it) }
        val who = readIdentity { return it }
        val vhosts = when (val answer = access.virtualHosts()) {
            is AccessResult.Loaded -> answer.value
            else -> return answer.asToolState()
        }
        val plugin: AccessResult<OAuthPlugin>? = if (AccessTagRules.canReadPlugins(who.tags)) access.plugins() else null
        if (plugin is AccessResult.Unreachable) return AccessToolResult.Unreadable
        val signIn = SignInPresenter.present(who, AccessResult.Loaded(vhosts), plugin, home = null)

        var hidden = 0
        fun guard(text: String): String = SecretGuard.redact(text).also { if (it.hidden) hidden++ }.text

        val permissions: PermissionsPart? = if (includePermissions) {
            when (val read = readPermissions(who, user)) {
                is PermissionRead.Failed -> return read.state
                is PermissionRead.Unavailable -> PermissionsPart.NotReadable(read.reason.text())
                is PermissionRead.Read -> capped(read.permissions, ::guard)
            }
        } else {
            null
        }
        val shownHosts = vhosts.take(AccessToolLimits.MAX_SUMMARY_ROWS).map(::guard)
        return AccessToolResult.Ok(
            AccessSummary(
                user = guard(who.name),
                tags = who.tags.map(::guard),
                tokenUser = !who.isInternalUser,
                virtualHosts = shownHosts,
                omittedVirtualHosts = vhosts.size - shownHosts.size,
                signIn = SignInSummary(
                    tokenUser = !who.isInternalUser,
                    oauth2Plugin = when (signIn.plugin) {
                        PluginLine.Loaded -> OAuthPluginReading.Loaded
                        PluginLine.NotLoaded -> OAuthPluginReading.NotLoaded
                        is PluginLine.CannotTell, null -> OAuthPluginReading.Unknown
                    },
                    note = signIn.pluginText.orEmpty(),
                    statement = signIn.statement.orEmpty(),
                ),
                honesty = SignInTexts.HONESTY_SHOWS,
                permissions = permissions,
                hidden = hidden,
            ),
        )
    }

    /** Validates first (action, lengths, name rules: [AccessToolResult.BadInput], no call at all), then `whoAmI()`, then the same permission read as the summary, then [AccessMatcher.check]. */
    suspend fun check(request: CheckRequest): AccessToolResult<CheckResult> {
        validateCheck(request)?.let { return AccessToolResult.BadInput(it) }
        val action = actionOf(request.action) ?: return AccessToolResult.BadInput(AccessToolTexts.unknownAction(request.action))
        val name = request.name.orEmpty()
        val who = readIdentity { return it }
        val target = request.user?.takeIf { it.isNotEmpty() } ?: who.name
        val permissions = when (val read = readPermissions(who, target)) {
            is PermissionRead.Failed -> return read.state
            is PermissionRead.Unavailable -> return AccessToolResult.Ok(result(target, request, CheckOutcome.NotReadable(read.reason)))
            is PermissionRead.Read -> read.permissions
        }
        val answer = matcher.check(permissions, AccessQuestion(action, request.vhost, name, request.routingKey))
        val shown = when (answer) {
            is AccessAnswer.WouldMatch -> AccessAnswer.WouldMatch(answer.hits.map(::guardHit))
            is AccessAnswer.NoMatch -> answer.copy(deciding = guardHit(answer.deciding))
            else -> answer
        }
        return AccessToolResult.Ok(result(target, request, CheckOutcome.Answered(shown)))
    }

    /** By user: `whoAmI()`, [readConnections], `consumers()`. Queue: `whoAmI()`, `consumers()`, `queuePublishers()`. Stream: `whoAmI()`, `streamClients()`. Queue and stream together is [AccessToolResult.BadInput]. */
    suspend fun clients(request: ClientsRequest): AccessToolResult<ClientsContent> {
        validateClients(request)?.let { return AccessToolResult.BadInput(it) }
        val queue = request.queue?.takeIf { it.isNotEmpty() }
        val stream = request.stream?.takeIf { it.isNotEmpty() }
        val limit = AccessToolLimits.clampLimit(request.limit)
        val filter = request.user.orEmpty()
        val who = readIdentity { return it }
        val own = AccessTagRules.seesOwnConnectionsOnly(who.tags)
        return when {
            queue != null -> queueClients(request.vhost, queue, filter, limit, own)
            stream != null -> streamClients(request.vhost, stream, filter, limit, own)
            else -> byUser(filter, limit, own)
        }
    }

    /** The input rules, pure, so a caller can reject bad input before it opens any connection ([summary], [check] and [clients] apply them again first thing). Null: fine. */
    companion object {
        fun validateSummary(user: String?): String? = tooLongField(listOf("user" to user))

        fun validateCheck(request: CheckRequest): String? {
            val action = actionOf(request.action)
                ?: return AccessToolTexts.unknownAction(request.action?.let { SecretGuard.redact(it).text.take(AccessToolLimits.MAX_PROFILE_ECHO) })
            if (request.name.isNullOrEmpty() && action != AccessAction.PublishToExchange) return "A name is needed for '${request.action}'."
            return tooLongField(listOf("name" to request.name, "routingKey" to request.routingKey, "vhost" to request.vhost, "user" to request.user))
        }

        fun validateClients(request: ClientsRequest): String? {
            val queue = request.queue?.takeIf { it.isNotEmpty() }
            val stream = request.stream?.takeIf { it.isNotEmpty() }
            if (queue != null && stream != null) return AccessToolTexts.QUEUE_AND_STREAM
            return tooLongField(listOf("user" to request.user, "queue" to queue, "stream" to stream, "vhost" to request.vhost.takeIf { queue != null || stream != null }))
        }

        private fun actionOf(asked: String?): AccessAction? = when (asked) {
            "publish" -> AccessAction.PublishToExchange
            "read" -> AccessAction.ReadFromQueue
            "configure" -> AccessAction.Configure
            else -> null
        }

        private fun tooLongField(fields: List<Pair<String, String?>>): String? =
            fields.firstOrNull { (_, value) -> value != null && value.length > AccessLimits.MAX_NAME }?.let { "'${it.first}' is longer than ${AccessLimits.MAX_NAME} characters." }
    }

    // ---- shared pieces ------------------------------------------------------------------------------------------------------------------------------------

    /** `whoAmI()` and the lock decision, once for every tool: a failure or a user without a management tag leaves through [leave] as the shared state. */
    private suspend inline fun readIdentity(leave: (AccessToolResult<Nothing>) -> Nothing): WhoAmI {
        val who = when (val answer = access.whoAmI()) {
            is AccessResult.Loaded -> answer.value
            else -> leave(answer.asToolState())
        }
        if (!AccessTagRules.canSeeConnections(who.tags)) leave(AccessToolResult.NoManagementTag)
        return who
    }

    private sealed interface PermissionRead {
        data class Read(val permissions: PermissionsSource.Available) : PermissionRead

        data class Unavailable(val reason: ToolPermissionsUnavailable) : PermissionRead

        data class Failed(val state: AccessToolResult<Nothing>) : PermissionRead
    }

    /** The one permission-read decision of summary and check, in the pinned order (see [summary]). */
    private suspend fun readPermissions(who: WhoAmI, asked: String?): PermissionRead {
        val target = asked?.takeIf { it.isNotEmpty() } ?: who.name
        return when {
            target == who.name && !who.isInternalUser -> PermissionRead.Unavailable(ToolPermissionsUnavailable.TokenUser)
            !AccessTagRules.canReadPermissions(who.tags) -> PermissionRead.Unavailable(ToolPermissionsUnavailable.Locked)
            else -> when (val answer = access.permissionsOf(target)) {
                is AccessResult.Loaded -> PermissionRead.Read(PermissionsSource.Available(answer.value))
                AccessResult.NotFound -> PermissionRead.Unavailable(ToolPermissionsUnavailable.NoSuchUser)
                else -> PermissionRead.Failed(answer.asToolState())
            }
        }
    }

    private fun ToolPermissionsUnavailable.text(): String = when (this) {
        ToolPermissionsUnavailable.TokenUser -> AccessToolTexts.TOKEN_USER_PERMISSIONS
        ToolPermissionsUnavailable.Locked -> AccessToolTexts.ONLY_ADMINISTRATOR
        ToolPermissionsUnavailable.NoSuchUser -> AccessToolTexts.NO_SUCH_USER
    }

    private fun capped(source: PermissionsSource.Available, guard: (String) -> String): PermissionsPart.Readable {
        val all = source.permissions
        val rows = all.rows.take(AccessToolLimits.MAX_SUMMARY_ROWS)
        val topic = all.topicRows.take(AccessToolLimits.MAX_SUMMARY_ROWS - rows.size)
        return PermissionsPart.Readable(
            user = guard(all.user),
            rows = rows.map { it.copy(vhost = guard(it.vhost)) },
            topicRows = topic.map { it.copy(vhost = guard(it.vhost), exchange = guard(it.exchange)) },
            omittedRows = all.rows.size + all.topicRows.size - rows.size - topic.size,
        )
    }

    private fun result(target: String, request: CheckRequest, outcome: CheckOutcome) =
        CheckResult(SecretGuard.redact(target).text, SecretGuard.redact(request.vhost).text, request.action.orEmpty(), outcome)

    // The match is made on the real name; only what is echoed goes through the guard (shape scan: the server holds no password).
    private fun guardHit(hit: Hit): Hit = hit.copy(checked = SecretGuard.redact(hit.checked).text, exchange = hit.exchange?.let { SecretGuard.redact(it).text })

    // ---- clients ------------------------------------------------------------------------------------------------------------------------------------------

    private suspend fun byUser(filter: String, limit: Int, own: Boolean): AccessToolResult<ClientsContent> {
        val read = when (val answer = readConnections(access)) {
            is AccessResult.Loaded -> answer.value
            else -> return answer.asToolState()
        }
        // A failed consumer call only costs the per-user counts (as on the tab); the connections are the answer.
        val consumers = (access.consumers() as? AccessResult.Loaded)?.value
        val groups = ClientsPresenter.groups(read.items, consumers?.items.orEmpty(), filter, emptySet(), null)
        val protocols = read.items.groupBy { it.user }.mapValues { (_, own) -> own.groupingBy { it.protocol ?: ClientsTexts.UNKNOWN_CLIENT }.eachCount() }
        val rows = read.items.filter { matchesUser(it.user, filter) }
            .sortedWith(compareBy<ClientConnection, String>(String.CASE_INSENSITIVE_ORDER) { it.user }.thenBy { it.user }.thenBy { it.name })
        val mqtt = ClientsPresenter.mqttClients(read.items, filter)
        return AccessToolResult.Ok(
            ClientsByUser(
                limit = limit,
                ownConnectionsOnly = own,
                hidden = read.hidden + (consumers?.hidden ?: 0),
                totalConnections = read.total,
                readConnections = read.items.size,
                readCut = read.cut,
                readNote = AccessToolTexts.readNote(read.items.size).takeIf { read.cut },
                groups = groups.take(limit).map { ClientGroup(it.user, it.connections, it.channels, protocols[it.user].orEmpty(), if (consumers == null) null else it.consumers) },
                omittedGroups = (groups.size - limit).coerceAtLeast(0),
                rows = rows.take(limit),
                omittedRows = (rows.size - limit).coerceAtLeast(0),
                mqtt = mqtt.take(limit),
                omittedMqtt = (mqtt.size - limit).coerceAtLeast(0),
                consumersCut = consumers?.cut == true,
                sharedNameWarning = ClientsTexts.SHARED_NAME_NOTICE.takeIf { groups.isNotEmpty() },
            ),
        )
    }

    private suspend fun queueClients(vhost: String, queue: String, filter: String, limit: Int, own: Boolean): AccessToolResult<ClientsContent> {
        val list = when (val answer = access.consumers()) {
            is AccessResult.Loaded -> answer.value
            else -> return answer.asToolState()
        }
        val consumers = list.items.filter { it.vhost == vhost && it.queue == queue && matchesUser(it.user, filter) }
        // A refused or failed publisher read is "could not be told", never a tool failure (the consumers decide the error state); a missing queue is the one answer that says so.
        val told: QueuePublishers? = when (val answer = access.queuePublishers(vhost, queue)) {
            is AccessResult.Loaded -> answer.value
            AccessResult.NotFound -> return AccessToolResult.Ok(ClientsQueue(limit, own, list.hidden, false, emptyList(), 0, list.cut, emptyList(), false, null))
            else -> null
        }
        val publishers = (told as? QueuePublishers.Told)?.rows.orEmpty().filter { matchesUser(it.user, filter) }
        return AccessToolResult.Ok(
            ClientsQueue(
                limit = limit,
                ownConnectionsOnly = own,
                hidden = list.hidden,
                found = true,
                consumers = consumers.take(limit),
                omittedConsumers = (consumers.size - limit).coerceAtLeast(0),
                consumersCut = list.cut,
                publishers = publishers.take(limit),
                publishersAvailable = told is QueuePublishers.Told,
                publishersNote = ClientsTexts.PUBLISHERS_UNKNOWN.takeIf { told !is QueuePublishers.Told },
            ),
        )
    }

    private suspend fun streamClients(vhost: String, stream: String, filter: String, limit: Int, own: Boolean): AccessToolResult<ClientsContent> {
        val read = when (val answer = access.streamClients(vhost, stream)) {
            is AccessResult.Loaded -> answer.value
            AccessResult.NotFound -> return AccessToolResult.Ok(ClientsStream(limit, own, 0, StreamClientsView.Gone(StreamClientsTexts.STREAM_GONE)))
            else -> return answer.asToolState()
        }
        return AccessToolResult.Ok(
            when (read) {
                StreamClientsRead.PluginMissing -> ClientsStream(limit, own, 0, StreamClientsView.PluginMissing(StreamClientsTexts.PLUGIN_MISSING))
                is StreamClientsRead.Rows -> {
                    val view = ClientsPresenter.streamRows(read, filter)
                    ClientsStream(
                        limit = limit,
                        ownConnectionsOnly = own,
                        hidden = read.hidden,
                        view = StreamClientsView.Rows(view.publishers.take(limit), view.consumers.take(limit)),
                        omittedPublishers = (view.publishers.size - limit).coerceAtLeast(0),
                        omittedConsumers = (view.consumers.size - limit).coerceAtLeast(0),
                    )
                }
            },
        )
    }

    private fun matchesUser(user: String, filter: String): Boolean = filter.isBlank() || user.contains(filter.trim(), ignoreCase = true)
}

/** The shared states of every tool, decided once (brief "Shared states"); never called with a [AccessResult.Loaded]. */
internal fun AccessResult<*>.asToolState(): AccessToolResult<Nothing> = when (this) {
    AccessResult.NotOffered -> AccessToolResult.NotOffered
    AccessResult.NoManagementTag -> AccessToolResult.NoManagementTag
    // A headless call has no history: a refused credential (token or password, nothing tells which) is a refusal, never an expiry claim.
    AccessResult.NotAuthorised, AccessResult.SignInRefused, AccessResult.TokenExpired -> AccessToolResult.Refused
    is AccessResult.Loaded, AccessResult.Unreachable, AccessResult.NotFound, is AccessResult.Unexpected -> AccessToolResult.Unreadable
}
