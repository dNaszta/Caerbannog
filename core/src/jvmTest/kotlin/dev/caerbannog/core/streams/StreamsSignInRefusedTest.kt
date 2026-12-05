package dev.caerbannog.core.streams

import dev.caerbannog.core.connections.ConnectionNotes
import dev.caerbannog.core.connections.LinkState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * M10-10 part 2 step 2b (test developer), p2-2: a refused sign-in on a data call (typed `CatalogResult.SignInRefused`, the 401 `Not_Authorized`, D-B 2026-12-05) keeps the stream
 * list and the stream clients rows STALE (never `cannotRead`, never cleared), the banner carries the reason and, for a token-shaped held secret, the hint
 * (`ConnectionNotes.SIGN_IN_REFUSED_DETAIL`); the refresh stops; nothing reconnects. NOT pinned: the exact banner layout (the developer chooses it; reason first, hint after).
 * Contrast: a bare `NotAuthorised` (missing permission) keeps its screen. Fakes, virtual time.
 */
class StreamsSignInRefusedTest {
    private val token = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJkZW1vLXVzZXIifQ.c2lnbmF0dXJlLW5vdC1yZWFs"
    private val hint = ConnectionNotes.SIGN_IN_REFUSED_DETAIL

    @Test
    fun `the stream list keeps its rows stale with Sign-in refused and the hint, offers Retry, stops its timer, never reconnects, never says cannot read`() = runTest {
        val s = StreamListHarness(this)
        s.h.gateway.setHeldSecret("uat-eu", token)
        s.streams(3)
        s.open()
        val rows = s.state.rows

        s.catalog.signInRefused = true
        s.pass(5)

        assertEquals(LinkState.Failed("uat-eu", "Sign-in refused"), s.h.active.state.value)
        assertEquals(rows, s.state.rows, "the last rows stay")
        assertTrue(s.state.stale)
        assertNotEquals(StreamListScreen.CannotReadStatistics, s.state.screen, "a refused sign-in is not a missing permission")
        val banner = s.state.banner.orEmpty()
        assertTrue(banner.startsWith("Sign-in refused"), "banner was: $banner")
        assertTrue(banner.contains(hint), "the token hint is in the banner: $banner")
        assertFalse(banner.contains("Token expired"), banner)
        assertEquals("Retry", s.state.action)
        assertEquals(emptyList(), s.h.gateway.heldNow, "the dead connection was released")

        val calls = s.catalog.calls.size
        s.pass(600)
        assertEquals(calls, s.catalog.calls.size, "no refresh request while the sign-in is refused")
        assertEquals(1, s.h.gateway.openCalls.size, "no automatic reconnect")
        assertEquals(emptyList(), s.reconnects)
    }

    @Test
    fun `a plain held password gives Credentials were refused with no token hint, rows still stale`() = runTest {
        val s = StreamListHarness(this)
        s.streams(3)
        s.open()
        val rows = s.state.rows

        s.catalog.signInRefused = true
        s.pass(5)

        assertEquals(LinkState.Failed("uat-eu", "Credentials were refused"), s.h.active.state.value)
        assertEquals(rows, s.state.rows)
        assertTrue(s.state.stale)
        val banner = s.state.banner.orEmpty()
        assertTrue(banner.startsWith("Credentials were refused"), "banner was: $banner")
        assertFalse(banner.contains("token", ignoreCase = true), "no token talk for a plain password: $banner")
        assertEquals("Retry", s.state.action)
    }

    @Test
    fun `the very first load meeting a refused sign-in shows the failure, not a cannot-read screen`() = runTest {
        val s = StreamListHarness(this)
        s.h.gateway.setHeldSecret("uat-eu", token)
        s.catalog.signInRefused = true
        s.open()

        assertEquals(LinkState.Failed("uat-eu", "Sign-in refused"), s.h.active.state.value)
        assertNotEquals(StreamListScreen.CannotReadStatistics, s.state.screen)
        assertTrue(s.state.message.orEmpty().startsWith("Sign-in refused"), "message was: ${s.state.message}")
        assertEquals("Retry", s.state.action)
    }

    @Test
    fun `Retry after a refused sign-in connects again with the saved password and reads fresh rows`() = runTest {
        val s = StreamListHarness(this)
        s.h.gateway.setHeldSecret("uat-eu", token)
        s.addStream("a", messages = 3)
        s.open()
        s.catalog.signInRefused = true
        s.pass(5)

        s.h.gateway.signInAccepted("uat-eu")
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
    fun `a bare NotAuthorised mid-session is still not allowed, not a refused sign-in`() = runTest {
        val s = StreamListHarness(this)
        s.streams(2)
        s.open()

        s.catalog.failCall("listStreams", dev.caerbannog.core.streams.CatalogResult.NotAuthorised)
        s.pass(5)

        assertEquals(StreamListScreen.CannotReadStatistics, s.state.screen, "the existing screen of a missing permission is unchanged")
        assertEquals(LinkState.Connected("uat-eu"), s.h.active.state.value, "the link is untouched")
    }

    @Test
    fun `the stream clients view model keeps its rows stale with the banner and the hint, no further call, no reconnect, no cannot-read`() = runTest {
        val s = ClientsHarness(this)
        s.h.gateway.setHeldSecret("uat-eu", token)
        s.consumers(s.consumerAt("billing", 48299))
        s.open()
        val rows = s.state.consumers

        s.catalog.signInRefused = true
        s.pass(5)

        assertEquals(LinkState.Failed("uat-eu", "Sign-in refused"), s.h.active.state.value)
        assertEquals(rows, s.state.consumers, "the rows stay")
        assertTrue(s.state.stale)
        assertNotEquals(StreamClientsScreen.CannotReadStatistics, s.state.screen)
        val banner = s.state.banner.orEmpty()
        assertTrue(banner.startsWith("Sign-in refused") && banner.contains(hint), "banner was: $banner")
        val calls = s.allCalls()
        s.pass(600)
        assertEquals(calls, s.allCalls(), "no call while the sign-in is refused")
        assertEquals(1, s.h.gateway.openCalls.size, "no automatic reconnect")
        assertEquals(emptyList(), s.reconnects)
    }

    @Test
    fun `the stream clients view model with a plain password says Credentials were refused and no token hint`() = runTest {
        val s = ClientsHarness(this)
        s.consumers(s.consumerAt("billing", 48299))
        s.open()

        s.catalog.signInRefused = true
        s.pass(5)

        assertTrue(s.state.stale)
        val banner = s.state.banner.orEmpty()
        assertTrue(banner.startsWith("Credentials were refused"), "banner was: $banner")
        assertFalse(banner.contains("token", ignoreCase = true), banner)
    }
}
