package dev.caerbannog.core.topology

import dev.caerbannog.core.connections.LinkState
import dev.caerbannog.core.connections.fakes.FakeConnectionGateway
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** M10-10 part 1 step 2: the Topology view model goes stale for Token expired exactly like for a lost connection (shared predicate `LinkState.Failed.isLost`). Fakes, virtual time. */
class TopologyTokenExpiredTest {
    @Test
    fun `a token expiry keeps the queues stale with the banner and Retry, stops refreshing and never reconnects by itself`() = runTest {
        val s = TopologyHarness(this)
        s.quorumQueues(2)
        s.open()
        val rows = s.state.queues

        s.topology.tokenExpired = true
        s.pass(5)

        assertEquals(LinkState.Failed("uat-eu", "Token expired"), s.h.active.state.value)
        assertEquals(rows, s.state.queues, "the last rows stay")
        assertTrue(s.state.stale)
        assertEquals(
            "Token expired. The broker closed the connection because the token expired. The data below is the last that was read. " +
                "Get a new token and update the password in the connection settings, then Retry.",
            s.state.connectionBanner,
        )
        assertEquals("Retry", s.state.action)
        assertIs<TopologyScreen.Ready>(s.state.screen)
        assertEquals(emptyList<FakeConnectionGateway.Held>(), s.h.gateway.heldNow)

        val calls = s.topology.calls.size
        s.pass(600)
        assertEquals(calls, s.topology.calls.size, "no refresh request while the token is expired")
        assertEquals(1, s.h.gateway.openCalls.size, "no automatic reconnect")
        assertEquals(emptyList(), s.reconnects)
    }
}
