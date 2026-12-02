package dev.caerbannog.core.access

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
    fun clampLimit(asked: Int?): Int = TODO("M10-08 part B")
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

    /** "Profile 'x' not found"; the name is the agent's own input, cut to [AccessToolLimits.MAX_PROFILE_ECHO] characters. */
    fun profileNotFound(name: String): String = "Profile '${name.take(AccessToolLimits.MAX_PROFILE_ECHO)}' not found"

    /** "counts cover the first N connections" (the connection read was cut). */
    fun readNote(read: Int): String = "counts cover the first $read connections"
}

/** The one place the tag decisions of the Access tabs live (spec "Access view (M10)"); the view models and the tools call it. Tags match exactly, case-sensitive. */
object AccessTagRules {
    /** `administrator`, `monitoring` or `management`: the user may read connections at all (otherwise the Clients tab is Locked). */
    fun canSeeConnections(tags: List<String>): Boolean = TODO("M10-08 part A")

    /** `management` and neither `administrator` nor `monitoring`: the broker returns only the user's own connections. */
    fun seesOwnConnectionsOnly(tags: List<String>): Boolean = TODO("M10-08 part A")

    /** `administrator` or `monitoring`: `GET /api/nodes` (the OAuth 2 plugin line) may be asked. */
    fun canReadPlugins(tags: List<String>): Boolean = TODO("M10-08 part A")

    /** `administrator`: the users and their permissions may be asked. */
    fun canReadPermissions(tags: List<String>): Boolean = TODO("M10-08 part A")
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
    suspend fun summary(user: String?, includePermissions: Boolean): AccessToolResult<AccessSummary> = TODO("M10-08 part A")

    /** Validates first (action, lengths, name rules: [AccessToolResult.BadInput], no call at all), then `whoAmI()`, then the same permission read as the summary, then [AccessMatcher.check]. */
    suspend fun check(request: CheckRequest): AccessToolResult<CheckResult> = TODO("M10-08 part A")

    /** By user: `whoAmI()`, [readConnections], `consumers()`. Queue: `whoAmI()`, `consumers()`, `queuePublishers()`. Stream: `whoAmI()`, `streamClients()`. Queue and stream together is [AccessToolResult.BadInput]. */
    suspend fun clients(request: ClientsRequest): AccessToolResult<ClientsContent> = TODO("M10-08 part B")
}
