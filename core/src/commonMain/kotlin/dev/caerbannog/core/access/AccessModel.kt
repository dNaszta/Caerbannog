package dev.caerbannog.core.access

/**
 * M10-02 contract (test developer, COMPILE-ONLY STUB: the types are final, the behaviour behind them is not built).
 * Read-only gateway of the Access view (spec "Access view (M10)"). Two calls only; later slices add their reads. Every call is a GET on the
 * management API of the held connection with the profile's own TLS setting. Data leaves the gateway already through `SecretGuard`.
 */
interface AccessGateway {
    /** `GET /api/whoami`: `{name, tags, is_internal_user}`. */
    suspend fun whoAmI(): AccessResult<WhoAmI>

    /** `GET /api/vhosts`: the virtual host names the broker lists for the connection user. Names only. */
    suspend fun virtualHosts(): AccessResult<List<String>>

    /**
     * M10-03: `GET /api/users`, names only (the parser keeps `name` and drops every other field; a user whose name looks like a secret reads [SecretGuard.HIDDEN]).
     * Administrator only: the broker answers 401 "Not administrator user" otherwise (-> [AccessResult.NotAuthorised]); the view model does not ask without the tag.
     */
    suspend fun users(): AccessResult<UserNames>

    /**
     * M10-03: `GET /api/users/{user}/permissions` AND `GET /api/users/{user}/topic-permissions`, both GET, the user as an encoded path segment. [AccessResult.Loaded]
     * only when both parse (no half table); a 404 for the user (a token user, or an unknown name) is [AccessResult.NotFound]. Rows keep the broker's order.
     */
    suspend fun permissionsOf(user: String): AccessResult<UserPermissions>

    /**
     * M10-05: `GET /api/nodes` (administrator or monitoring tag; any other user gets 401, which is [AccessResult.NotAuthorised], never a sign-in refusal of the tab).
     * Strict parse (spike M10-00, S-C: the first answer after a start had 6 keys, later ones 98): a node counts only when its object has the key `enabled_plugins`;
     * [OAuthPlugin.Loaded] only when `rabbitmq_auth_backend_oauth2` is listed (in `enabled_plugins` or `applications`) on EVERY node, [OAuthPlugin.NotLoaded] only
     * when every node answered fully and none lists it. A node without `enabled_plugins`, no node at all, junk, or nodes that differ is [AccessResult.Unexpected]
     * (never NotLoaded). Fields kept: `name`, `enabled_plugins`, `applications`; nothing else of the answer is kept.
     */
    suspend fun plugins(): AccessResult<OAuthPlugin>

    /**
     * M10-06 (test developer, contract; the behaviour behind it is built in step 3): one page of `GET /api/connections?page=N&page_size=500&columns=...`
     * ([ClientsColumns.CONNECTIONS]; never more than [ClientsLimits.PAGE_SIZE] a page, page numbers start at 1). A plain GET, through `SecretGuard.guardConnection`:
     * allow-listed fields only, every kept text scanned, the number of hidden values in [ConnectionPage.hidden]. Visibility follows the user's tag (S-H): the broker
     * itself returns only the user's own connections for `management`, and 401 "Not management user" is [AccessResult.NoManagementTag].
     * A record that is not an object, or has no `name` or no `user`, makes the whole answer [AccessResult.Unexpected] (never a half list).
     */
    suspend fun connections(page: Int): AccessResult<ConnectionPage>

    /**
     * M10-06: `GET /api/consumers?columns=...` ([ClientsColumns.CONSUMERS]). The broker ignores paging here (S-O): ONE call, the plain array is bounded on arrival to
     * [ClientsLimits.MAX_CONSUMERS] and [ConsumerList.cut] says so. Through `SecretGuard.guardConsumer`.
     */
    suspend fun consumers(): AccessResult<ConsumerList>

    /**
     * M10-06: who publishes to one queue, as far as the broker tells (S-G, AQ10). GET `/api/queues/{vhost}/{queue}` (its `incoming` lists exchanges, never users)
     * and, for each exchange listed there, GET `/api/exchanges/{vhost}/{exchange}` (`incoming[].channel_details.user`, filled only with `management.rates_mode = detailed`).
     * An empty `incoming` is [QueuePublishers.PublishersUnknown] with no exchange request; the default exchange (empty name) is skipped, its name never goes in a URL; at most
     * [ClientsLimits.MAX_PUBLISHER_EXCHANGES] exchanges are read ([QueuePublishers.Told.cut] says when more were listed).
     * [QueuePublishers.Told] only when at least one such user was read; otherwise [QueuePublishers.PublishersUnknown]. Never a publisher guessed from a name, never
     * a message endpoint (`/get`), never the bindings of a name pattern.
     */
    suspend fun queuePublishers(vhost: String, queue: String): AccessResult<QueuePublishers>

    /**
     * M10-07 (test developer, contract; the behaviour behind it is built in step 3): the publishers and consumers of ONE stream, read through the EXISTING `ManagementStreamCatalog`
     * (`GET /api/stream/publishers/{vhost}/{stream}` and `GET /api/stream/consumers/{vhost}`, GET only, no new endpoint, never the stream protocol), and passed through
     * `SecretGuard.redactAll(..., heldSecret)` for every text of a row (`connectionName`, `user`, `reference`, consumer `name`). [StreamClientsRead.Rows.hidden] counts the replaced values.
     * `CatalogResult.PluginMissing` is [StreamClientsRead.PluginMissing] (a Loaded value, NOT a failure: the queue lists stay usable); the other catalog failures map like the other calls
     * (NotAuthorised, Unreachable, Unexpected). A known 3.x broker is [AccessResult.NotOffered] and nothing is sent.
     */
    suspend fun streamClients(vhost: String, stream: String): AccessResult<StreamClientsRead>
}

/** M10-07: what [AccessGateway.streamClients] holds. Rows keep the broker's order. A row with no `connection_details` yet is a SETTLING row (see `isSettling`), never an error. */
sealed interface StreamClientsRead {
    data class Rows(val publishers: List<dev.caerbannog.core.streams.PublisherRow>, val consumers: List<dev.caerbannog.core.streams.ConsumerRow>, val hidden: Int = 0) : StreamClientsRead

    /** `rabbitmq_stream_management` is not enabled (404 on the top-level path). */
    data object PluginMissing : StreamClientsRead
}

/** M10-05: whether the plugin `rabbitmq_auth_backend_oauth2` is loaded on the broker. A typed value, not a Boolean. It says nothing about whether the broker USES it (S-C: that cannot be detected). */
sealed interface OAuthPlugin {
    data object Loaded : OAuthPlugin

    data object NotLoaded : OAuthPlugin
}

/** M10-03: the user names of `GET /api/users` in the broker's order. A name that was hidden by the guard reads [SecretGuard.HIDDEN]; the real name is gone. Nothing else of a user is kept. */
data class UserNames(val names: List<String>)

/** M10-03: how a pattern reads. The empty string is "no permission"; every other text, `^$` included, is a pattern (spec "Broker-read permission"). */
sealed interface PatternReading {
    data object NoPermission : PatternReading

    data class HasPattern(val text: String) : PatternReading
}

/**
 * M10-03: one pattern as the broker returned it. [text] is the raw text (the empty string stays empty), [reading] its meaning, [hidden] true when the guard replaced
 * the text by [SecretGuard.HIDDEN] (M10-04 must treat it as "pattern could not be read", never as a regular expression). Pattern text is never evaluated in M10-03.
 */
data class PatternCell(val text: String, val reading: PatternReading, val hidden: Boolean = false)

/** M10-03: `GET /api/users/{u}/permissions`, one row per virtual host with a permission. */
data class PermissionRow(val vhost: String, val configure: PatternCell, val write: PatternCell, val read: PatternCell)

/** M10-03: `GET /api/users/{u}/topic-permissions`, one row per virtual host and exchange. */
data class TopicPermissionRow(val vhost: String, val exchange: String, val write: PatternCell, val read: PatternCell)

/** M10-03: what the broker returned for one user, as a plain value (M10-04 takes it as input without touching the gateway). */
data class UserPermissions(val user: String, val rows: List<PermissionRow>, val topicRows: List<TopicPermissionRow>)

/** The connection user as the broker reports it. [isInternalUser] false marks a token user (measured by M10-00, S-A). */
data class WhoAmI(val name: String, val tags: List<String>, val isInternalUser: Boolean)

/**
 * Typed result of one Access call (seven types). [Unexpected] carries a reason only, never a body, never a secret; the reason is mapped (`SecretGuard.brokerErrorText`)
 * or a status text such as "HTTP 500".
 */
sealed interface AccessResult<out T> {
    data class Loaded<T>(val value: T) : AccessResult<T>

    /** 401 with the broker reason `Not management user`: the user has no management tag (the locked state). */
    data object NoManagementTag : AccessResult<Nothing>

    /** Any other 401 or 403: the broker refused the sign-in or the request. */
    data object NotAuthorised : AccessResult<Nothing>

    /** Timeout, refused connection, closed holder, TLS failure: D2 turns it into a lost connection. */
    data object Unreachable : AccessResult<Nothing>

    /** M10-10: the broker closed the connection because its token expired (`credential expired`): `askAccess` turns it into `ActiveConnection.tokenExpired`. */
    data object TokenExpired : AccessResult<Nothing>

    /** M10-10 part 2 (STUB, p2-1): the 401 `Not_Authorized` of a credential the broker refused mid-session; `askAccess` turns it into `ActiveConnection.signInRefused`. */
    data object SignInRefused : AccessResult<Nothing>

    data class Unexpected(val reason: String) : AccessResult<Nothing>

    /** M10-03: 404 for the asked user. It is how a token user answers (M10-00, S-B); the Permissions tab shows the token text, never an error. */
    data object NotFound : AccessResult<Nothing>

    /** A known RabbitMQ 3.x broker (AQ6): nothing was sent. The view model leaves Access with the one-line notice; it never shows this as a failure. */
    data object NotOffered : AccessResult<Nothing>
}

/** The gateway of a connection that is not a held 4.x one (and the default of a source built without one): answers [AccessResult.NotOffered], sends nothing. */
object UnavailableAccessGateway : AccessGateway {
    override suspend fun whoAmI(): AccessResult<WhoAmI> = AccessResult.NotOffered

    override suspend fun virtualHosts(): AccessResult<List<String>> = AccessResult.NotOffered

    override suspend fun users(): AccessResult<UserNames> = AccessResult.NotOffered

    override suspend fun permissionsOf(user: String): AccessResult<UserPermissions> = AccessResult.NotOffered

    override suspend fun plugins(): AccessResult<OAuthPlugin> = AccessResult.NotOffered

    override suspend fun connections(page: Int): AccessResult<ConnectionPage> = AccessResult.NotOffered

    override suspend fun consumers(): AccessResult<ConsumerList> = AccessResult.NotOffered

    override suspend fun queuePublishers(vhost: String, queue: String): AccessResult<QueuePublishers> = AccessResult.NotOffered

    override suspend fun streamClients(vhost: String, stream: String): AccessResult<StreamClientsRead> = AccessResult.NotOffered
}
