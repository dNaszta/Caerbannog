package dev.caerbannog.core.topology

import dev.caerbannog.core.connections.ConnectionNotes
import dev.caerbannog.core.connections.LinkState
import dev.caerbannog.core.connections.fakes.FakeConnectionGateway
import dev.caerbannog.core.streams.CatalogResult
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * M10-10 part 2 step 2b, p2-2: Topology goes stale for a refused sign-in (typed `CatalogResult.SignInRefused`) through the widened predicate: the rows stay (they were
 * dropped by `notAllowed()` for a bare 401 before), the banner says Sign-in refused (hint for a token-shaped held secret) or Credentials were refused, Retry is offered,
 * the refresh stops, nothing reconnects. A bare NotAuthorised keeps its CannotRead screen. Fakes, virtual time.
 */
class TopologySignInRefusedTest {
    private val token = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJkZW1vLXVzZXIifQ.c2lnbmF0dXJlLW5vdC1yZWFs"

    @Test
    fun `a refused sign-in keeps the queues stale with the reason and the hint, offers Retry, stops refreshing, never reconnects, never says cannot read`() = runTest {
        val s = TopologyHarness(this)
        s.h.gateway.setHeldSecret("uat-eu", token)
        s.quorumQueues(2)
        s.open()
        val rows = s.state.queues

        s.topology.signInRefused = true
        s.pass(5)

        assertEquals(LinkState.Failed("uat-eu", "Sign-in refused"), s.h.active.state.value)
        assertEquals(rows, s.state.queues, "the last rows stay")
        assertTrue(s.state.stale)
        assertIs<TopologyScreen.Ready>(s.state.screen)
        assertNotEquals(TopologyScreen.CannotRead, s.state.screen)
        val banner = s.state.connectionBanner.orEmpty()
        assertTrue(banner.startsWith("Sign-in refused"), "banner was: $banner")
        assertTrue(banner.contains(ConnectionNotes.SIGN_IN_REFUSED_DETAIL), "the hint is in the banner: $banner")
        assertFalse(banner.contains("Token expired"), banner)
        assertEquals("Retry", s.state.action)
        assertEquals(emptyList<FakeConnectionGateway.Held>(), s.h.gateway.heldNow)

        val calls = s.topology.calls.size
        s.pass(600)
        assertEquals(calls, s.topology.calls.size, "no refresh request while the sign-in is refused")
        assertEquals(1, s.h.gateway.openCalls.size, "no automatic reconnect")
        assertEquals(emptyList(), s.reconnects)
    }

    @Test
    fun `a plain held password says Credentials were refused and no token hint`() = runTest {
        val s = TopologyHarness(this)
        s.quorumQueues(2)
        s.open()
        val rows = s.state.queues

        s.topology.signInRefused = true
        s.pass(5)

        assertEquals(LinkState.Failed("uat-eu", "Credentials were refused"), s.h.active.state.value)
        assertEquals(rows, s.state.queues)
        assertTrue(s.state.stale)
        val banner = s.state.connectionBanner.orEmpty()
        assertTrue(banner.startsWith("Credentials were refused"), "banner was: $banner")
        assertFalse(banner.contains("token", ignoreCase = true), banner)
    }

    @Test
    fun `Retry after a refused sign-in connects again and reads fresh rows, the stale mark and the banner go`() = runTest {
        val s = TopologyHarness(this)
        s.h.gateway.setHeldSecret("uat-eu", token)
        s.quorumQueues(2)
        s.open()
        s.topology.signInRefused = true
        s.pass(5)

        s.h.gateway.signInAccepted("uat-eu")
        s.vm.retry()
        s.settle()

        assertEquals(listOf("uat-eu"), s.reconnects)
        assertEquals(false, s.state.stale)
        assertEquals(null, s.state.connectionBanner)
    }

    @Test
    fun `a bare NotAuthorised on a data call is still not allowed and clears the rows, the link is untouched`() = runTest {
        val s = TopologyHarness(this)
        s.quorumQueues(2)
        s.open()

        s.topology.failCall("queues", CatalogResult.NotAuthorised)
        s.pass(5)

        assertEquals(TopologyScreen.CannotRead, s.state.screen, "the existing missing-permission screen is unchanged")
        assertEquals(LinkState.Connected("uat-eu"), s.h.active.state.value)
    }
}
