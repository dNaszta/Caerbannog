package dev.caerbannog.core.access

/**
 * M10-06 contract (test developer, COMPILE-ONLY STUB: the types and texts are final, the presenter and the view model behind them are not built).
 * What the Clients tab shows, all as display text (what is shown is what is copied). Mockup: `docs/ux/Access.dc.html`, frames `cl-*`.
 * Texts drawn in the mockup are the owner-approved ones; [SHARED_NAME_NOTICE] and [PUBLISHERS_INDIRECT_NOTE] are NOT drawn word for word and are provisional (see the report).
 */
object ClientsTexts {
    const val TAB: String = "Clients"
    const val LOADING: String = "Reading the connections and consumers"
    const val LOCKED_TITLE: String = "This user cannot read connections."
    const val LOCKED_DETAIL: String = "Ask for the management tag (own connections) or the monitoring tag (all)."
    const val EMPTY: String = "Nothing is connected to this broker."
    const val EMPTY_DETAIL: String = "Not an error."
    const val NO_NAME: String = "(no name)"
    const val UNKNOWN_CLIENT: String = "unknown"
    const val ACTIVE: String = "Active"
    const val NOT_ACTIVE: String = "Not active"
    const val PUBLISHERS_UNKNOWN: String = "The publishers could not be told from the broker's data. No publisher is guessed from names."
    const val PUBLISHERS_INDIRECT_NOTE: String =
        "The broker does not list who publishes to a queue. These users publish to an exchange that routes to the queue. A user is shown only when the broker reports a channel publishing to that exchange."
    const val SHARED_NAME_NOTICE: String = "The broker's user name may be shared by several people (for example every token without the user claim is \"unknown\")."
    const val PUBLISHERS_CUT: String = "Only the first 20 exchanges of the queue were read, so more publishers may exist."
    const val READ_ERROR: String = "The connections could not be read."

    /** "2,300 connections in total", "1 connection in total". */
    fun total(count: Int): String = "${grouped(count)} ${if (count == 1) "connection" else "connections"} in total"

    /** "Reading connections: 1,500 of 2,300" while pages arrive. */
    fun reading(done: Int, total: Int): String = "Reading connections: ${grouped(done)} of ${grouped(total)}"

    /** "1 value was hidden because it looked like a secret ..." (the value is never named). */
    fun hidden(count: Int): String =
        (if (count == 1) "1 value was hidden because it looked like" else "${grouped(count)} values were hidden because they looked like") +
            " a secret (a token, a password or an address with credentials). The value is not logged."

    /** F1 (provisional wording): shown when the page cap or an empty page cut the read of the connections: "Only the first 50,000 of 50,000,000 connections were read." */
    fun pagesCut(read: Int, total: Int): String = "Only the first ${grouped(read)} of ${grouped(total)} connections were read."

    /** "Only the first 500 of 600 consumers are shown." */
    fun consumersCut(shown: Int, total: Int): String = "Only the first ${grouped(shown)} of ${grouped(total)} consumers are shown."

    /** 2300 -> "2,300". */
    fun grouped(n: Int): String {
        val digits = n.toString().removePrefix("-")
        val out = digits.reversed().chunked(3).joinToString(",").reversed()
        return if (n < 0) "-$out" else out
    }
}

sealed interface ClientsScreen {
    data object NotConnected : ClientsScreen

    data object Connecting : ClientsScreen

    /** The first read is running: loading rows, never a blank page. */
    data object Loading : ClientsScreen

    /** At least one connection or consumer is known (the list may be cut by a filter). */
    data object Loaded : ClientsScreen

    /** The broker lists no connection at all: [ClientsTexts.EMPTY], "Not an error". */
    data object Empty : ClientsScreen

    /** No management, monitoring or administrator tag: the lock text only. */
    data object Locked : ClientsScreen

    /** Nothing could be read (refused sign-in, unexpected answer, lost link on the first read). [reason] is a mapped reason, never a body. */
    data class Failed(val reason: String) : ClientsScreen
}

enum class ClientsMode { ByUser, Queue }

/** One label and its value of a connection's details (only the four allow-listed client properties exist: `product`, `version`, `platform`, `connection_name`). */
data class DetailLine(val label: String, val value: String)

data class ConnectionRowView(
    val connection: ClientConnection,
    /** The client's connection name as it passed the guard ("hidden" when it looked like a secret), else [ClientsTexts.NO_NAME]. */
    val label: String,
    /** "Java client 5.20 (Linux)": product, version, (platform); [ClientsTexts.UNKNOWN_CLIENT] without a product. */
    val client: String,
    /** The allow-listed client properties that exist, only while this connection is opened ([ClientsViewModel.openConnection]); null otherwise. */
    val details: List<DetailLine>? = null,
)

data class UserGroupView(
    val user: String,
    val connections: Int,
    /** The sum of the `channels` of the user's connections. */
    val channels: Int,
    /** The consumers of the user in the (bounded) consumer list. */
    val consumers: Int,
    val expanded: Boolean,
    /** The user's connections in the broker's order; empty while collapsed. */
    val rows: List<ConnectionRowView> = emptyList(),
)

data class ConsumerRowView(
    val consumerTag: String,
    val user: String,
    val connection: String,
    val channel: String,
    val active: Boolean,
    /** [ClientsTexts.ACTIVE] or [ClientsTexts.NOT_ACTIVE] (neutral, never an error). */
    val status: String,
)

data class PublisherRowView(val user: String, val exchange: String, val routesTo: String)

sealed interface PublishersView {
    data object Loading : PublishersView

    /** [note] is [ClientsTexts.PUBLISHERS_INDIRECT_NOTE]: the rows are users of an exchange that routes to the queue, never direct publishers. */
    data class Told(val rows: List<PublisherRowView>, val note: String, val cutNote: String? = null) : PublishersView

    /** [text] is [ClientsTexts.PUBLISHERS_UNKNOWN]. Also what a refused or failed read of the publishers says: never a banner, never a guess. */
    data class Unknown(val text: String) : PublishersView
}

data class QueueView(
    val vhost: String,
    val name: String,
    /** The consumers of this queue in this virtual host (the user filter applies), in the broker's order. */
    val consumers: List<ConsumerRowView>,
    val publishers: PublishersView,
)

data class ClientsState(
    val screen: ClientsScreen = ClientsScreen.NotConnected,
    /** The one message of the screen when it has no data: not connected, connecting, loading, the lock title, the empty text, the failure text. Null when data shows. */
    val message: String? = AccessTexts.NOT_CONNECTED,
    /** The lock explanation, [ClientsTexts.EMPTY_DETAIL], or the broker text of a failure; null otherwise. */
    val detail: String? = null,
    /** [AccessTexts.READ_ONLY_NOTE] on every screen that shows data, loading rows or the empty state; null otherwise. */
    val readOnlyNote: String? = null,
    val mode: ClientsMode = ClientsMode.ByUser,
    val userFilter: String = "",
    /** By user: highest number of connections first, equal counts by name (case-insensitive); the user filter (case-insensitive substring) applies. */
    val groups: List<UserGroupView> = emptyList(),
    /** [ClientsTexts.total] of the broker's `total_count`, once the first page is in; null before. */
    val totalLine: String? = null,
    /** [ClientsTexts.reading] while pages are still arriving; null when all are in. */
    val readingLine: String? = null,
    /** [ClientsTexts.SHARED_NAME_NOTICE] whenever the by-user list shows at least one user; null otherwise. */
    val sharedNameNotice: String? = null,
    /** `StreamClientsTexts.OWN_CONNECTIONS_NOTICE` for a user with the management tag only (also when the list is empty); null otherwise. */
    val visibilityNotice: String? = null,
    /** [ClientsTexts.hidden] while at least one value was hidden by the guard in the last read; null otherwise. */
    val hiddenNotice: String? = null,
    /** [ClientsTexts.pagesCut] when the cap of [ClientsLimits.MAX_PAGES] or an empty page ended the read of the connections before the broker's total was read; null otherwise. */
    val readCutNotice: String? = null,
    /** [ClientsTexts.consumersCut] when the consumer answer was bounded; null otherwise. */
    val consumersCutNotice: String? = null,
    /** Set in [ClientsMode.Queue] when a queue is the target. */
    val queue: QueueView? = null,
    /** M10-07: set in [ClientsMode.Queue] when a stream is the target (then [queue] is null); null otherwise. */
    val stream: StreamTargetView? = null,
    /** M10-07: the MQTT clients (connections whose protocol starts with `MQTT`) in [ClientsMode.ByUser], user filter applied, sorted by user then label (case-insensitive); empty otherwise. */
    val mqtt: List<MqttClientView> = emptyList(),
    /** [AccessTexts.RETRY] after a failure, an unreadable list or a lost link; else null. */
    val action: String? = null,
    val stale: Boolean = false,
    val connectionBanner: String? = null,
    val refusalBanner: String? = null,
    val readErrorBanner: String? = null,
    val notEncrypted: String? = null,
) {
    /**
     * Every text of the state, one per line, in the order it is drawn: what the screen shows and what a copy contains. A test that wants to know whether a text (a JWT, a
     * password, a URI) is anywhere in the tab asks this and nothing else. Every String and every row of the state is in it; `ClientsStateDisplayTextTest` guards that.
     */
    fun toDisplayText(): String = buildList {
        add(message); add(detail); add(readOnlyNote); add(visibilityNotice); add(sharedNameNotice); add(totalLine); add(readingLine); add(hiddenNotice); add(readCutNotice)
        for (g in groups) {
            add("${g.user} ${ClientsTexts.grouped(g.connections)} ${ClientsTexts.grouped(g.channels)} ${ClientsTexts.grouped(g.consumers)}")
            for (r in g.rows) {
                val c = r.connection
                add(listOfNotNull(r.label, c.name, c.peer, c.node, c.protocol, c.state, c.vhost, c.authMechanism, r.client, c.product, c.version, c.platform, c.connectionName).joinToString(" "))
                r.details?.forEach { add("${it.label} ${it.value}") }
            }
        }
        queue?.let { q ->
            add("${q.vhost} ${q.name}")
            for (c in q.consumers) add("${c.consumerTag} ${c.user} ${c.connection} ${c.channel} ${c.status}")
            when (val p = q.publishers) {
                PublishersView.Loading -> Unit
                is PublishersView.Told -> { add(p.note); add(p.cutNote); p.rows.forEach { add("${it.user} ${it.exchange} ${it.routesTo}") } }
                is PublishersView.Unknown -> add(p.text)
            }
        }
        stream?.let { t ->
            add("${t.vhost} ${t.name}")
            when (val c = t.clients) {
                StreamClientsView.Loading -> Unit
                is StreamClientsView.PluginMissing -> add(c.text)
                is StreamClientsView.Gone -> Unit // stub, round 2
                is StreamClientsView.Rows -> {
                    for (p in c.publishers) add("${p.reference} ${p.connection} ${p.user} ${p.published}")
                    for (r in c.consumers) add("${r.name} ${r.connection} ${r.user} ${r.offset}")
                }
            }
        }
        for (m in mqtt) add(listOfNotNull(m.user, m.label, m.peer, m.protocol).joinToString(" "))
        add(consumersCutNotice); add(action); add(connectionBanner); add(refusalBanner); add(readErrorBanner); add(notEncrypted)
    }.filterNotNull().joinToString("\n")
}
