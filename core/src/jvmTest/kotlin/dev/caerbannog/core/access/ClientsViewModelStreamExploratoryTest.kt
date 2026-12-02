package dev.caerbannog.core.access

import dev.caerbannog.core.access.fakes.HostileValues
import dev.caerbannog.core.connections.fakes.FakeStreamCatalog
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * M10-07 part A step 4 (test developer): gaps found while reviewing the diff. Behaviour only the brief states or implies; the unruled "stream read answers NotFound" case is deliberately NOT pinned here.
 */
class ClientsViewModelStreamExploratoryTest {
    private val vhost = "/"
    private val stream = "events"

    private fun ClientsHarness.world() {
        access.addConnection("svc-orders", name = "10.0.4.21:51234 -> 10.0.0.5:5551")
        access.setStreamClients(
            vhost, stream,
            publishers = listOf(FakeStreamCatalog.publisher("checkout-1", published = 10, connectionName = "10.0.4.21:51234 -> 10.0.0.5:5551", user = "svc-orders")),
            consumers = emptyList(),
        )
    }

    @Test
    fun `a stream read that fails after rows arrived keeps the older rows, and the next good read replaces them`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.open()
        s.vm.chooseStream(vhost, stream)
        s.settle()
        assertEquals(1, (s.state.stream!!.clients as StreamClientsView.Rows).publishers.size)
        s.access.streamClientsFailure = AccessResult.Unexpected("HTTP 500")
        s.vm.refreshNow()
        s.settle()
        assertNotNull(s.state.readErrorBanner)
        assertEquals(1, (s.state.stream!!.clients as StreamClientsView.Rows).publishers.size, "the older rows stay under the banner: ${s.state.stream}")
        s.access.streamClientsFailure = null
        s.vm.refreshNow()
        s.settle()
        assertNull(s.state.readErrorBanner, "the banner leaves with the next good read")
    }

    @Test
    fun `the hidden count of a stream read is not added up over refreshes`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.access.setStreamClients(
            vhost, stream,
            publishers = listOf(FakeStreamCatalog.publisher(HostileValues.JWT.value, published = 1, connectionName = "10.0.4.21:51234 -> 10.0.0.5:5551", user = "svc-orders")),
            consumers = emptyList(),
        )
        s.open()
        s.vm.chooseStream(vhost, stream)
        s.settle()
        val first = s.state.hiddenNotice
        assertNotNull(first, "a secret-shaped reference is counted")
        repeat(3) { s.vm.refreshNow(); s.settle() }
        assertEquals(first, s.state.hiddenNotice, "the same single hidden value must not grow with every read")
        s.vm.showUsers()
        s.settle()
        assertNull(s.state.stream)
    }

    @Test
    fun `back in By user mode the MQTT section is there again and the stream is gone`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.access.addConnection("sensor-user", name = "10.0.9.1:40000 -> 10.0.0.5:1883", protocol = "MQTT 5-0")
        s.open()
        s.vm.chooseStream(vhost, stream)
        s.settle()
        assertTrue(s.state.mqtt.isEmpty(), "no MQTT section next to a stream target")
        s.vm.showUsers()
        s.settle()
        assertNull(s.state.stream)
        assertEquals(listOf("sensor-user"), s.state.mqtt.map { it.user })
        assertIs<ClientsMode>(s.state.mode)
    }
}
