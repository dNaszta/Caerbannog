package dev.caerbannog.core.access

import dev.caerbannog.core.connections.fakes.FakeStreamCatalog
import dev.caerbannog.core.streams.StreamClientsTexts
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * M10-07 part A round 2 (test developer), architect verdict on e318fbce:
 * 1. a stream read that answers NotFound is [StreamClientsView.Gone] with `StreamClientsTexts.STREAM_GONE`: no banner, no retry action, the screen stays Loaded. The mapping `AccessResult.NotFound` to Gone
 *    is made in the VIEW MODEL (the gateway keeps answering NotFound, pinned in `ManagementAccessGatewayStreamClientsTest`); the fake needs no new switch (`streamClientsFailure = AccessResult.NotFound`).
 * 2. on the Empty screen (no connections) `state.stream` is null and `state.mqtt` is empty, the chosen stream is kept, and no `stream-clients` call is made while the connection list is empty.
 */
class ClientsViewModelStreamGoneTest {
    private val vhost = "/"
    private val stream = "events"
    private val conn = "10.0.4.21:51234 -> 10.0.0.5:5551"

    private fun ClientsHarness.world() {
        access.addConnection("svc-orders", name = conn)
        access.setStreamClients(vhost, stream, publishers = listOf(FakeStreamCatalog.publisher("checkout-1", published = 10, connectionName = conn, user = "svc-orders")), consumers = emptyList())
    }

    private fun ClientsHarness.clients() = state.stream?.clients

    @Test
    fun `a first read that answers NotFound shows the stream is gone, with no banner, no retry and a Loaded screen`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.access.streamClientsFailure = AccessResult.NotFound
        s.open()
        s.vm.chooseStream(vhost, stream)
        s.settle()
        assertEquals(StreamClientsView.Gone(StreamClientsTexts.STREAM_GONE), s.clients(), "state: ${s.state.stream}")
        assertEquals(ClientsScreen.Loaded, s.state.screen)
        assertNull(s.state.readErrorBanner); assertNull(s.state.refusalBanner); assertNull(s.state.connectionBanner)
        assertNull(s.state.action, "gone is not a failure: no retry")
        assertEquals(stream, s.state.stream?.name, "the target stays chosen")
        assertTrue(s.shown().contains(StreamClientsTexts.STREAM_GONE))
    }

    @Test
    fun `NotFound after rows drops the old rows and shows gone, and the next load shows rows again when the stream is re-created`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.open()
        s.vm.chooseStream(vhost, stream)
        s.settle()
        assertIs<StreamClientsView.Rows>(s.clients())
        s.access.streamClientsFailure = AccessResult.NotFound
        s.vm.refreshNow()
        s.settle()
        assertEquals(StreamClientsView.Gone(StreamClientsTexts.STREAM_GONE), s.clients(), "the rows of a deleted stream must not stay: ${s.state.stream}")
        assertNull(s.state.readErrorBanner)
        s.forgetRequests()
        s.access.streamClientsFailure = null
        s.vm.refreshNow()
        s.settle()
        assertEquals(1, s.count("stream-clients"), "the next load asks again: ${s.requests()}")
        assertIs<StreamClientsView.Rows>(s.clients())
    }

    @Test
    fun `gone leaves the picker and By user usable`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.access.streamClientsFailure = AccessResult.NotFound
        s.open()
        s.vm.chooseStream(vhost, stream)
        s.settle()
        s.vm.chooseQueue(vhost, "orders")
        s.settle()
        assertNull(s.state.stream, "choosing a queue clears the gone stream")
        assertNotNull(s.state.queue)
        s.vm.showUsers()
        s.settle()
        assertEquals(ClientsMode.ByUser, s.state.mode)
        assertEquals(ClientsScreen.Loaded, s.state.screen)
    }

    @Test
    fun `refused, no management tag and unexpected answers keep their banners and the older rows`() = runTest {
        for (failure in listOf<AccessResult<StreamClientsRead>>(AccessResult.NotAuthorised, AccessResult.NoManagementTag, AccessResult.Unexpected("HTTP 500"))) {
            val s = ClientsHarness(this)
            s.world()
            s.open()
            s.vm.chooseStream(vhost, stream)
            s.settle()
            s.access.streamClientsFailure = failure
            s.vm.refreshNow()
            s.settle()
            assertIs<StreamClientsView.Rows>(s.clients(), "$failure keeps the older rows: ${s.state.stream}")
            assertTrue(s.state.refusalBanner != null || s.state.readErrorBanner != null, "$failure shows today's banner")
        }
    }

    @Test
    fun `a late NotFound of a stream that is no longer chosen is dropped, and choosing another stream clears gone`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.access.setStreamClients(vhost, "other", publishers = listOf(FakeStreamCatalog.publisher("x", published = 1, connectionName = conn, user = "svc-orders")), consumers = emptyList())
        s.open()
        s.access.streamClientsFailure = AccessResult.NotFound
        s.vm.chooseStream(vhost, stream)
        s.settle()
        assertIs<StreamClientsView.Gone>(s.clients())
        s.access.streamClientsFailure = null
        s.vm.chooseStream(vhost, "other")
        s.settle()
        assertIs<StreamClientsView.Rows>(s.clients(), "a new target starts clean, not gone: ${s.state.stream}")
        val gate = s.access.holdNext("stream-clients")
        s.vm.chooseStream(vhost, stream)
        s.settle()
        s.access.streamClientsFailure = AccessResult.NotFound
        s.vm.chooseStream(vhost, "other")
        s.access.streamClientsFailure = null
        gate.release()
        s.settle()
        assertEquals("other", s.state.stream?.name)
        assertTrue(s.clients() !is StreamClientsView.Gone, "the late answer of the older choice must not mark the new one gone: ${s.state.stream}")
    }

    // ---------------------------------------------------------------- the Empty screen

    @Test
    fun `on the Empty screen there is no stream and no MQTT row, nothing is asked, and the chosen stream shows again when a connection appears`() = runTest {
        val s = ClientsHarness(this)
        s.world()
        s.access.clearClients()
        s.access.setStreamClients(vhost, stream, publishers = listOf(FakeStreamCatalog.publisher("checkout-1", published = 10, connectionName = conn, user = "svc-orders")), consumers = emptyList())
        s.open()
        s.vm.chooseStream(vhost, stream)
        s.settle()
        assertEquals(ClientsScreen.Empty, s.state.screen)
        assertNull(s.state.stream, "the Empty screen shows no stream")
        assertTrue(s.state.mqtt.isEmpty())
        assertEquals(0, s.count("stream-clients"), "no stream read while the connection list is empty: ${s.requests()}")
        s.access.addConnection("svc-orders", name = conn)
        s.vm.refreshNow()
        s.settle()
        assertEquals(ClientsScreen.Loaded, s.state.screen)
        assertEquals(stream, s.state.stream?.name, "the choice was kept")
        assertIs<StreamClientsView.Rows>(s.clients())
    }
}
