package dev.caerbannog.ui.access

import dev.caerbannog.core.access.AccessTexts
import dev.caerbannog.core.access.ClientConnection
import dev.caerbannog.core.access.ClientsMode
import dev.caerbannog.core.access.ClientsPresenter
import dev.caerbannog.core.access.ClientsScreen
import dev.caerbannog.core.access.ClientsState
import dev.caerbannog.core.access.ClientsTexts
import dev.caerbannog.core.access.ConsumerRowView
import dev.caerbannog.core.access.PublisherRowView
import dev.caerbannog.core.access.PublishersView
import dev.caerbannog.core.access.QueueConsumer
import dev.caerbannog.core.access.QueueView
import dev.caerbannog.core.access.SecretGuard
import dev.caerbannog.core.access.UserGroupView
import dev.caerbannog.core.connections.ConnectionNotes
import dev.caerbannog.core.streams.StreamClientsTexts

/**
 * M10-06 part B step 2 (test developer): the states of the frames `cl-users`, `cl-queue`, `cl-queue-unknown`, `cl-mgmt`, `cl-filter`, `cl-paging`, `cl-empty`, `cl-locked` and the stale,
 * refused, failed and narrow ones of `docs/ux/Access.dc.html`, shared by `ClientsTabUiTest` and the opt-in `ClientsTabScreenshotTest`. Groups and rows come from the real [ClientsPresenter],
 * so the texts and counts are the product's; everything else is a plain state. The hostile values are made up (never real credentials).
 */
internal object ClientsFixtures {
    /** The clock of every frame: fixed, so the "Connected" cells are the same on every run. */
    const val NOW: Long = 1_800_000_000_000L
    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR

    private fun conn(user: String, name: String, label: String?, product: String? = "Java client", channels: Int = 1, connectedAgo: Long? = 3 * HOUR) = ClientConnection(
        user = user, name = name, vhost = "/", node = "rabbit@node-1", peer = name.substringBefore(" ->"), protocol = "AMQP 0-9-1", state = "running", channels = channels, tls = true,
        authMechanism = "PLAIN", connectedAtMillis = connectedAgo?.let { NOW - it }, product = product, version = if (product == null) null else "5.20", platform = if (product == null) null else "Linux",
        connectionName = label,
    )

    val billing1 = conn("svc-billing", "10.0.4.21:51234 -> 10.0.0.5:5671", "billing-worker-1", connectedAgo = 2 * DAY)
    val billingHidden = conn("svc-billing", "10.0.4.22:51980 -> 10.0.0.5:5671", SecretGuard.HIDDEN)
    val billingNoName = conn("svc-billing", "10.0.7.8:40022 -> 10.0.0.5:5671", null, product = null, connectedAgo = null)

    val connections: List<ClientConnection> = listOf(
        conn("svc-orders", "10.0.1.1:40001 -> 10.0.0.5:5671", "orders-1", channels = 3), conn("svc-orders", "10.0.1.2:40002 -> 10.0.0.5:5671", "orders-2", channels = 2),
        conn("svc-orders", "10.0.1.3:40003 -> 10.0.0.5:5671", "orders-3", channels = 1),
        billing1, billingHidden, billingNoName,
        conn("jdoe", "10.0.9.3:52901 -> 10.0.0.5:5671", "jdoe-laptop"),
    )

    val consumers: List<QueueConsumer> = listOf(
        QueueConsumer("orders", "/", "ctag-billing.1", "1", "10.0.4.21:51234 -> 10.0.0.5:5671", "svc-billing", true),
        QueueConsumer("orders", "/", "ctag-billing.2", "2", "10.0.4.21:51234 -> 10.0.0.5:5671", "svc-billing", true),
        QueueConsumer("orders", "/", "ctag-ops", "1", "10.0.9.3:52901 -> 10.0.0.5:5671", "ops-admin", false),
    )

    private val base = ClientsState(
        screen = ClientsScreen.Loaded, message = null, readOnlyNote = AccessTexts.READ_ONLY_NOTE, totalLine = ClientsTexts.total(connections.size),
        sharedNameNotice = ClientsTexts.SHARED_NAME_NOTICE,
    )

    private fun groups(expanded: Set<String> = emptySet(), opened: String? = null, filter: String = "") =
        ClientsPresenter.groups(connections, consumers, filter, expanded, opened)

    /** cl-users: every user collapsed. */
    val users: ClientsState = base.copy(groups = groups())

    /** The counts of the mockup (`cl-users`): 2,300 connections, 1,236 channels, 398 consumers of one user. */
    val bigUser: ClientsState = base.copy(groups = listOf(UserGroupView("svc-orders", connections = 2300, channels = 1236, consumers = 398, expanded = false)), totalLine = ClientsTexts.total(2300))

    /** cl-users with `svc-billing` expanded: a hidden name and a connection without a name. */
    val usersExpanded: ClientsState = base.copy(groups = groups(expanded = setOf("svc-billing")), hiddenNotice = ClientsTexts.hidden(1))

    /** cl-users with one connection opened: its four allow-listed properties. */
    val usersOpened: ClientsState = base.copy(groups = groups(expanded = setOf("svc-billing"), opened = billing1.name), hiddenNotice = ClientsTexts.hidden(1))

    /** cl-filter. */
    val filtered: ClientsState = base.copy(userFilter = "svc-bill", groups = groups(filter = "svc-bill"))

    /** cl-paging: pages are still arriving. */
    val reading: ClientsState = base.copy(groups = groups(), totalLine = ClientsTexts.total(2300), readingLine = ClientsTexts.reading(1500, 2300))

    /** The read was cut by the page cap, the consumers were cut, and values were hidden. */
    val cut: ClientsState = base.copy(
        groups = groups(), totalLine = ClientsTexts.total(50_000_000), readCutNotice = ClientsTexts.pagesCut(50_000, 50_000_000), consumersCutNotice = ClientsTexts.consumersCut(500, 600),
        hiddenNotice = ClientsTexts.hidden(3),
    )

    /** cl-mgmt. */
    val management: ClientsState = base.copy(
        groups = ClientsPresenter.groups(connections.filter { it.user == "svc-orders" }, emptyList(), "", emptySet(), null), totalLine = ClientsTexts.total(3),
        visibilityNotice = StreamClientsTexts.OWN_CONNECTIONS_NOTICE,
    )

    /** cl-empty. */
    val empty: ClientsState = ClientsState(
        screen = ClientsScreen.Empty, message = ClientsTexts.EMPTY, detail = ClientsTexts.EMPTY_DETAIL, readOnlyNote = AccessTexts.READ_ONLY_NOTE,
    )

    /** An empty list for a management user: the notice stays. */
    val emptyManagement: ClientsState = empty.copy(visibilityNotice = StreamClientsTexts.OWN_CONNECTIONS_NOTICE)

    /** cl-locked. */
    val locked: ClientsState = ClientsState(screen = ClientsScreen.Locked, message = ClientsTexts.LOCKED_TITLE, detail = ClientsTexts.LOCKED_DETAIL)

    val failed: ClientsState = ClientsState(
        screen = ClientsScreen.Failed("HTTP 500"), message = ClientsTexts.READ_ERROR, detail = AccessTexts.brokerText("HTTP 500"), action = AccessTexts.RETRY,
    )

    val notConnected: ClientsState = ClientsState()

    val loading: ClientsState = ClientsState(screen = ClientsScreen.Loading, message = ClientsTexts.LOADING, readOnlyNote = AccessTexts.READ_ONLY_NOTE)

    const val LOST = "The connection to prod-eu was lost"

    /** The last data after a lost link: dimmed with the connection banner. */
    val stale: ClientsState = users.copy(stale = true, connectionBanner = LOST, action = AccessTexts.RETRY)

    val refused: ClientsState = users.copy(stale = true, refusalBanner = AccessTexts.SIGN_IN_REFUSED, action = AccessTexts.RETRY)

    val readError: ClientsState = users.copy(stale = true, readErrorBanner = "${ClientsTexts.READ_ERROR} ${AccessTexts.brokerText("HTTP 500")}.", action = AccessTexts.RETRY)

    val plain: ClientsState = users.copy(notEncrypted = ConnectionNotes.NOT_ENCRYPTED)

    private fun queue(publishers: PublishersView) = base.copy(
        mode = ClientsMode.Queue, totalLine = null, sharedNameNotice = null,
        queue = QueueView("/orders", "orders", ClientsPresenter.consumerRows(consumers.map { it.copy(vhost = "/orders") }, "/orders", "orders", ""), publishers),
    )

    /** cl-queue: the publishers through the exchange (AQ10). */
    val queueTold: ClientsState = queue(PublishersView.Told(listOf(PublisherRowView("svc-orders", "orders-in", "orders")), ClientsTexts.PUBLISHERS_INDIRECT_NOTE))

    /** cl-queue-unknown. */
    val queueUnknown: ClientsState = queue(PublishersView.Unknown(ClientsTexts.PUBLISHERS_UNKNOWN))

    val queueLoading: ClientsState = queue(PublishersView.Loading)

    /** Two hidden publisher users stay two rows (F2), and the list of exchanges was cut. */
    val queueToldHidden: ClientsState = queue(
        PublishersView.Told(
            listOf(PublisherRowView(SecretGuard.HIDDEN, "orders-in", "orders"), PublisherRowView(SecretGuard.HIDDEN, "orders-in", "orders")),
            ClientsTexts.PUBLISHERS_INDIRECT_NOTE, ClientsTexts.PUBLISHERS_CUT,
        ),
    )

    val queueNoConsumers: ClientsState = queueUnknown.copy(queue = queueUnknown.queue?.copy(consumers = emptyList()))

    /** A broker with thousands of users: the list must be lazy. */
    val many: ClientsState = base.copy(
        groups = (1..3000).map { UserGroupView("user-%04d".format(it), connections = 3000 - it + 1, channels = 1, consumers = 0, expanded = false) }, totalLine = ClientsTexts.total(50_000),
    )

    val queues: List<ClientsQueueOption> = listOf(ClientsQueueOption("/orders", "orders"), ClientsQueueOption("/orders", "billing"), ClientsQueueOption("/", "events"))

    /** Every frame by the mockup's name, for the screenshot test. */
    val frames: Map<String, ClientsState> = linkedMapOf(
        "cl-users" to usersExpanded, "cl-queue" to queueTold, "cl-queue-unknown" to queueUnknown, "cl-mgmt" to management, "cl-filter" to filtered, "cl-paging" to reading,
        "cl-empty" to empty, "cl-locked" to locked, "cl-stale" to stale,
    )
}
