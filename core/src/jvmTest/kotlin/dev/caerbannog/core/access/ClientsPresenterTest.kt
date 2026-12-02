package dev.caerbannog.core.access

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * M10-06 part A step 2 (test developer): the pure mapping of the read lists to the Clients tab (brief "Scope" 2 to 4; spec "Access view (M10)"; mockup frames `cl-users`, `cl-queue`).
 * No coroutines. Red until [ClientsPresenter] is built (today every function throws NotImplementedError).
 */
class ClientsPresenterTest {
    private fun conn(user: String, name: String, channels: Int = 1, connectionName: String? = null, product: String? = null, version: String? = null, platform: String? = null) =
        ClientConnection(user = user, name = name, vhost = "/", channels = channels, connectionName = connectionName, product = product, version = version, platform = platform)

    private fun consumer(queue: String, user: String, tag: String = "c", vhost: String = "/", active: Boolean = true, channel: String = "1", connection: String = "10.0.0.1:1 -> 10.0.0.5:5671") =
        QueueConsumer(queue, vhost, tag, channel, connection, user, active)

    @Test
    fun `groups count connections, channels and consumers per user`() {
        val groups = ClientsPresenter.groups(
            connections = listOf(conn("a", "n1", channels = 2), conn("a", "n2", channels = 5), conn("b", "n3", channels = 0)),
            consumers = listOf(consumer("q", "a"), consumer("q2", "a"), consumer("q", "b")),
            userFilter = "", expanded = emptySet(), opened = null,
        )
        assertEquals(listOf(UserGroupView("a", 2, 7, 2, false), UserGroupView("b", 1, 0, 1, false)), groups)
    }

    @Test
    fun `a user with consumers but no connection in the list is not invented, a user is only a user the connections name`() {
        val groups = ClientsPresenter.groups(listOf(conn("a", "n1")), listOf(consumer("q", "ghost")), "", emptySet(), null)
        assertEquals(listOf("a"), groups.map { it.user })
    }

    @Test
    fun `the order is more connections first, equal counts by name ignoring case, then as written`() {
        val connections = listOf("b" to 2, "A" to 2, "a" to 2, "c" to 3, "d" to 1).flatMap { (u, n) -> (1..n).map { conn(u, "$u-$it") } }
        assertEquals(listOf("c", "A", "a", "b", "d"), ClientsPresenter.groups(connections, emptyList(), "", emptySet(), null).map { it.user })
    }

    @Test
    fun `the user filter is a case-insensitive substring and a blank filter keeps everything`() {
        val connections = listOf(conn("svc-orders", "1"), conn("svc-events", "2"), conn("jdoe", "3"))
        fun users(filter: String) = ClientsPresenter.groups(connections, emptyList(), filter, emptySet(), null).map { it.user }.toSet()
        assertEquals(setOf("svc-orders", "svc-events"), users("SVC"))
        assertEquals(setOf("svc-events"), users("events"))
        assertEquals(setOf("svc-orders", "svc-events", "jdoe"), users(""))
        assertEquals(setOf("svc-orders", "svc-events", "jdoe"), users("   "))
        assertEquals(emptySet(), users("zzz"))
    }

    @Test
    fun `the filter does not change the counts of a group that stays`() {
        val connections = listOf(conn("a", "1", channels = 4), conn("a", "2", channels = 1), conn("b", "3"))
        val group = ClientsPresenter.groups(connections, listOf(consumer("q", "a")), "a", emptySet(), null).single()
        assertEquals(UserGroupView("a", 2, 5, 1, false), group)
    }

    @Test
    fun `an expanded group carries its rows in the broker's order, a collapsed one none, and only the opened row has details`() {
        val connections = listOf(
            conn("a", "n1", connectionName = "w1", product = "Java client", version = "5.20", platform = "Linux"),
            conn("a", "n2"),
            conn("b", "n3", connectionName = "other"),
        )
        val groups = ClientsPresenter.groups(connections, emptyList(), "", expanded = setOf("a"), opened = "n1")
        val a = groups.first { it.user == "a" }
        val b = groups.first { it.user == "b" }
        assertTrue(a.expanded)
        assertEquals(listOf("n1", "n2"), a.rows.map { it.connection.name })
        assertEquals(listOf("w1", ClientsTexts.NO_NAME), a.rows.map { it.label })
        assertEquals(listOf("Java client 5.20 (Linux)", ClientsTexts.UNKNOWN_CLIENT), a.rows.map { it.client })
        assertEquals(ClientsPresenter.details(connections[0]), a.rows[0].details)
        assertEquals(null, a.rows[1].details)
        assertEquals(false, b.expanded)
        assertEquals(emptyList(), b.rows)
    }

    @Test
    fun `details are the four allow-listed properties in order, only those that exist`() {
        assertEquals(
            listOf(DetailLine("product", "P"), DetailLine("version", "1"), DetailLine("platform", "L"), DetailLine("connection_name", "n")),
            ClientsPresenter.details(conn("a", "x", connectionName = "n", product = "P", version = "1", platform = "L")),
        )
        assertEquals(listOf(DetailLine("version", "1")), ClientsPresenter.details(conn("a", "x", version = "1")))
        assertEquals(emptyList(), ClientsPresenter.details(conn("a", "x")))
    }

    @Test
    fun `the client text is the product, the version and the platform in brackets, only the parts that exist`() {
        assertEquals("Java client 5.20 (Linux)", ClientsPresenter.clientText(conn("a", "x", product = "Java client", version = "5.20", platform = "Linux")))
        assertEquals("Java client 5.20", ClientsPresenter.clientText(conn("a", "x", product = "Java client", version = "5.20")))
        assertEquals("Java client (Linux)", ClientsPresenter.clientText(conn("a", "x", product = "Java client", platform = "Linux")))
        assertEquals("Java client", ClientsPresenter.clientText(conn("a", "x", product = "Java client")))
        assertEquals(ClientsTexts.UNKNOWN_CLIENT, ClientsPresenter.clientText(conn("a", "x", version = "5.20", platform = "Linux")))
    }

    @Test
    fun `consumer rows match the queue name AND the virtual host, keep the broker's order and say active or not`() {
        val consumers = listOf(
            consumer("orders", "a", "c1"), consumer("orders", "b", "c2", active = false), consumer("orders", "a", "c3", vhost = "/other"), consumer("billing", "a", "c4"),
            consumer("Orders", "a", "c5"), // names are case-sensitive
        )
        val rows = ClientsPresenter.consumerRows(consumers, "/", "orders", "")
        assertEquals(listOf("c1", "c2"), rows.map { it.consumerTag })
        assertEquals(listOf(ClientsTexts.ACTIVE, ClientsTexts.NOT_ACTIVE), rows.map { it.status })
        assertEquals(listOf(true, false), rows.map { it.active })
        assertEquals(listOf("c1"), ClientsPresenter.consumerRows(consumers, "/", "orders", "A").map { it.consumerTag }, "the user filter narrows the rows")
    }

    @Test
    fun `a consumer row carries the user, the connection and the channel as the broker reported them`() {
        val row = ClientsPresenter.consumerRows(listOf(consumer("q", "svc", "ctag", channel = "3", connection = "1.2.3.4:5 -> 6.7.8.9:5671")), "/", "q", "").single()
        assertEquals(ConsumerRowView("ctag", "svc", "1.2.3.4:5 -> 6.7.8.9:5671", "3", true, ClientsTexts.ACTIVE), row)
    }

    @Test
    fun `publishers become rows with the indirect note, or the could-not-be-told text`() {
        val told = ClientsPresenter.publishers(QueuePublishers.Told(listOf(PublishesTo("svc-orders", "orders-in", "orders"), PublishesTo("svc-billing", "orders-in", "orders"))), "")
        assertEquals(
            PublishersView.Told(listOf(PublisherRowView("svc-orders", "orders-in", "orders"), PublisherRowView("svc-billing", "orders-in", "orders")), ClientsTexts.PUBLISHERS_INDIRECT_NOTE),
            told,
        )
        assertEquals(PublishersView.Unknown(ClientsTexts.PUBLISHERS_UNKNOWN), ClientsPresenter.publishers(QueuePublishers.PublishersUnknown, ""))
        val narrowed = ClientsPresenter.publishers(QueuePublishers.Told(listOf(PublishesTo("svc-orders", "x", "q"), PublishesTo("svc-billing", "x", "q"))), "bill") as PublishersView.Told
        assertEquals(listOf("svc-billing"), narrowed.rows.map { it.user })
    }

    @Test
    fun `a cut list of publishers carries the cut note, an uncut one none`() {
        val rows = listOf(PublishesTo("a", "x", "q"))
        assertEquals(ClientsTexts.PUBLISHERS_CUT, (ClientsPresenter.publishers(QueuePublishers.Told(rows, cut = true), "") as PublishersView.Told).cutNote)
        assertEquals(null, (ClientsPresenter.publishers(QueuePublishers.Told(rows), "") as PublishersView.Told).cutNote)
    }
}
