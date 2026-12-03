package dev.caerbannog.core.streams

import dev.caerbannog.core.connections.ConnectionFailureReason
import dev.caerbannog.core.connections.LinkState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * M10-10 part 1 step 2 (test developer): the stream list and the stream clients view model treat a token expiry like a lost connection (D2) through ONE shared
 * predicate (`LinkState.Failed.isLost`): data stays, marked stale, the banner says why, Retry is offered, the refresh stops, nothing reconnects by itself.
 * Trigger: the fake catalog answers the typed `CatalogResult.TokenExpired` (the broker closed the connection with `credential expired`). Virtual time, fakes only.
 * Brief: docs/tasks/M10-10-chip-token-expired.md "Update 2026-12-03", scenarios "A connection with Token expired keeps the last data as stale and offers Retry"
 * and "The stream refresh and the Access tabs stop refreshing while the token is expired".
 */
class StreamsTokenExpiredTest {
    private val closedSentence = "The broker closed the connection because the token expired."

    @Test
    fun `the stream list keeps its rows stale with the Token expired banner, offers Retry, stops its timer and never reconnects`() = runTest {
        val s = StreamListHarness(this)
        s.streams(3)
        s.open()
        val rows = s.state.rows

        s.catalog.tokenExpired = true
        s.pass(5)

        assertEquals(LinkState.Failed("uat-eu", "Token expired"), s.h.active.state.value)
        assertEquals(rows, s.state.rows, "the last rows stay")
        assertTrue(s.state.stale, "stale for the new reason too")
        val banner = s.state.banner.orEmpty()
        assertTrue(banner.startsWith("Token expired"), "banner should start with 'Token expired' but was: $banner")
        assertTrue(banner.contains(closedSentence), "banner should say why but was: $banner")
        assertEquals("Retry", s.state.action)
        assertEquals(emptyList(), s.h.gateway.heldNow, "the dead connection was released")

        val calls = s.catalog.calls.size
        s.pass(600)
        assertEquals(calls, s.catalog.calls.size, "no refresh request while the token is expired")
        assertEquals(1, s.h.gateway.openCalls.size, "no automatic reconnect")
        assertEquals(emptyList(), s.reconnects)
    }

    @Test
    fun `the stream list says Token expired when the very first load meets the closed connection`() = runTest {
        val s = StreamListHarness(this)
        s.catalog.tokenExpired = true
        s.open()

        assertEquals(LinkState.Failed("uat-eu", "Token expired"), s.h.active.state.value)
        assertEquals("Token expired", s.state.message)
        assertEquals("Retry", s.state.action)
    }

    @Test
    fun `Retry after Token expired connects again and reads fresh rows, the stale mark and the banner go`() = runTest {
        val s = StreamListHarness(this)
        s.addStream("a", messages = 3)
        s.open()
        s.catalog.tokenExpired = true
        s.pass(5)

        s.catalog.tokenExpired = false
        s.addStream("a", messages = 8)
        s.vm.retry()
        s.settle()

        assertEquals(listOf("uat-eu"), s.reconnects)
        assertEquals(LinkState.Connected("uat-eu"), s.h.active.state.value)
        assertEquals(false, s.state.stale)
        assertEquals(null, s.state.banner)
        assertEquals("8", s.state.rows.single().messages)
    }

    @Test
    fun `the stream clients view model keeps its rows stale with the banner, no further call, no reconnect`() = runTest {
        val s = ClientsHarness(this)
        s.consumers(s.consumerAt("billing", 48299))
        s.open()
        val rows = s.state.consumers

        s.catalog.tokenExpired = true
        s.pass(5)

        assertEquals(LinkState.Failed("uat-eu", "Token expired"), s.h.active.state.value)
        assertEquals(rows, s.state.consumers, "the rows stay")
        assertTrue(s.state.stale)
        val banner = s.state.banner.orEmpty()
        assertTrue(banner.startsWith("Token expired") && banner.contains(closedSentence), "banner was: $banner")
        val calls = s.allCalls()
        s.pass(600)
        assertEquals(calls, s.allCalls(), "no call while the token is expired")
        assertEquals(1, s.h.gateway.openCalls.size, "no automatic reconnect")
        assertEquals(emptyList(), s.reconnects)
    }

    @Test
    fun `the reason of a lost connection still reads Connection lost, the new reason does not change the old one`() = runTest {
        val s = StreamListHarness(this)
        s.streams(2)
        s.open()
        s.catalog.unreachable = true
        s.pass(5)

        assertEquals(LinkState.Failed("uat-eu", ConnectionFailureReason.CONNECTION_LOST), s.h.active.state.value)
        assertEquals("Connection lost", s.state.banner)
    }
}
