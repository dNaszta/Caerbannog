package dev.caerbannog.desktopapp

import dev.caerbannog.core.topology.QueueRowView
import dev.caerbannog.core.topology.TopologyState
import dev.caerbannog.ui.access.ClientsQueueOption
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** The queue picker of the Clients tab is fed from the rows the Topology screen already holds: its virtual host, no streams, nothing before a vhost is chosen. */
class ClientsQueueOptionsTest {
    private fun row(name: String, type: String) = QueueRowView(name, type, "0", "0", "0", "-", "-", false)

    @Test
    fun `the queues of the chosen virtual host are offered and streams are left out`() {
        val state = TopologyState(vhost = "/orders", queues = listOf(row("orders", "Quorum queue"), row("events", "Stream"), row("old", "Classic queue")))
        assertEquals(listOf(ClientsQueueOption("/orders", "orders"), ClientsQueueOption("/orders", "old")), clientsQueueOptions(state))
    }

    @Test
    fun `no virtual host chosen yet means no options`() {
        assertEquals(emptyList(), clientsQueueOptions(TopologyState(queues = listOf(row("orders", "Quorum queue")))))
    }
}
