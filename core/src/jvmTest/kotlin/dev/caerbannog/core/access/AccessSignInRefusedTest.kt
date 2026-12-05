package dev.caerbannog.core.access

import dev.caerbannog.core.connections.ConnectionNotes
import dev.caerbannog.core.connections.LinkState
import dev.caerbannog.core.streams.RefreshInterval
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * M10-10 part 2 step 2b (test developer), p2-2: the four Access view models (Who am I, Permissions, Sign-in, Clients) no longer take the bare 401 for a refusal of the tab. The typed
 * `AccessResult.SignInRefused` goes to the link (`askAccess` -> `ActiveConnection.signInRefused`), the link is Failed, and the tab keeps its last data stale through the widened
 * predicate, with the SHARED connection banner (not `refusalBanner`, that stays for the 403 / permission refusals) carrying the reason and, for a token-shaped held secret, the hint.
 * The drawn text is `AccessTexts.accessConnectionBannerLine(state.connectionBanner)`: the hint may live in the state banner or be added by that function (developer's choice),
 * the test accepts both. Fakes, virtual time. All token values are made up.
 */
class AccessSignInRefusedTest {
    private val token = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJkZW1vLXVzZXIifQ.c2lnbmF0dXJlLW5vdC1yZWFs"
    private val hint = ConnectionNotes.SIGN_IN_REFUSED_DETAIL

    private fun assertTokenBanner(banner: String?) {
        val text = banner.orEmpty()
        assertTrue(text.startsWith("Sign-in refused"), "banner was: $text")
        val drawn = AccessTexts.accessConnectionBannerLine(text)
        assertTrue(drawn.contains(hint), "the hint is drawn: $drawn")
        assertFalse(drawn.contains("Token expired") || drawn.contains("token expired"), "never claims expiry: $drawn")
    }

    private fun assertPlainBanner(banner: String?) {
        val drawn = AccessTexts.accessConnectionBannerLine(banner.orEmpty())
        assertTrue(drawn.startsWith("Credentials were refused"), "banner was: $drawn")
        assertFalse(drawn.contains("token", ignoreCase = true), "no token talk for a plain password: $drawn")
    }

    @Test
    fun `Who am I keeps the data stale with the shared banner and the hint, Retry, stops asking, no reconnect`() = runTest {
        val s = AccessHarness(this)
        s.h.gateway.setHeldSecret("prod-eu", token)
        s.open()
        val vhosts = s.state.vhosts

        s.access.signInRefused = true
        s.pass(5)

        assertEquals(LinkState.Failed("prod-eu", "Sign-in refused"), s.h.active.state.value)
        assertEquals("svc-orders", s.state.user, "the last data stays")
        assertEquals(vhosts, s.state.vhosts)
        assertTrue(s.state.stale)
        assertTokenBanner(s.state.connectionBanner)
        assertEquals(null, s.state.refusalBanner, "the tab's own refusal banner is for permission refusals, not for this")
        assertEquals(AccessTexts.RETRY, s.state.action)
        assertIs<AccessScreen.Loaded>(s.state.screen)
        assertEquals(emptyList(), s.h.gateway.heldNow)

        val asked = s.requests().size
        s.pass(600)
        assertEquals(asked, s.requests().size, "no request while the sign-in is refused")
        assertEquals(1, s.h.gateway.openCalls.size)
        assertEquals(emptyList(), s.reconnects)
    }

    @Test
    fun `Who am I with a plain password says Credentials were refused and no token hint`() = runTest {
        val s = AccessHarness(this)
        s.open()

        s.access.signInRefused = true
        s.pass(5)

        assertEquals(LinkState.Failed("prod-eu", "Credentials were refused"), s.h.active.state.value)
        assertTrue(s.state.stale)
        assertPlainBanner(s.state.connectionBanner)
        assertEquals("svc-orders", s.state.user)
    }

    @Test
    fun `Permissions keeps the last patterns stale with the banner and asks no more`() = runTest {
        val s = PermissionsHarness(this)
        s.h.gateway.setHeldSecret("prod-eu", token)
        s.openAndChoose("svc-orders")
        val rows = s.state.rows

        s.access.signInRefused = true
        s.pass(5)

        assertIs<PermissionsScreen.Loaded>(s.state.screen)
        assertTrue(s.state.stale)
        assertTokenBanner(s.state.connectionBanner)
        assertEquals(rows, s.state.rows, "the last data stays")
        assertEquals(AccessTexts.RETRY, s.state.action)
        val asked = synchronized(s.access.requests) { s.access.requests.size }
        s.pass(600)
        assertEquals(asked, synchronized(s.access.requests) { s.access.requests.size }, "no request while the sign-in is refused")
        assertEquals(emptyList(), s.reconnects)
    }

    @Test
    fun `Sign-in keeps the last data stale with the banner and asks no more`() = runTest {
        val s = SignInHarness(this)
        s.h.gateway.setHeldSecret("prod-eu", token)
        s.tokenUser("jdoe", "monitoring")
        s.access.plugins = OAuthPlugin.Loaded
        s.open()

        s.access.signInRefused = true
        s.pass(5)

        assertIs<SignInScreen.Loaded>(s.state.screen)
        assertTrue(s.state.stale)
        assertTokenBanner(s.state.connectionBanner)
        assertEquals("jdoe", s.state.user, "the last data stays")
        assertEquals(AccessTexts.RETRY, s.state.action)
        val asked = synchronized(s.access.requests) { s.access.requests.size }
        s.pass(600)
        assertEquals(asked, synchronized(s.access.requests) { s.access.requests.size }, "no request while the sign-in is refused")
        assertEquals(emptyList(), s.reconnects)
    }

    @Test
    fun `Clients keeps the last data stale with the banner and asks no more`() = runTest {
        val s = ClientsHarness(this, refresh = RefreshInterval.Every5)
        s.h.gateway.setHeldSecret("prod-eu", token)
        s.access.addConnections("svc-orders", 3)
        s.open()

        s.access.signInRefused = true
        s.pass(5)

        assertTrue(s.state.stale)
        assertTokenBanner(s.state.connectionBanner)
        assertEquals(3, s.group("svc-orders")?.connections, "the last data stays")
        assertEquals(AccessTexts.RETRY, s.state.action)
        val asked = s.requests().size
        s.pass(600)
        assertEquals(asked, s.requests().size, "no request while the sign-in is refused")
        assertEquals(emptyList(), s.reconnects)
    }

    @Test
    fun `Retry after a refused sign-in connects again and reads fresh data`() = runTest {
        val s = AccessHarness(this)
        s.h.gateway.setHeldSecret("prod-eu", token)
        s.open()
        s.access.signInRefused = true
        s.pass(5)

        s.h.gateway.signInAccepted("prod-eu")
        s.access.tags = listOf("administrator")
        s.vm.retry()
        s.settle()

        assertEquals(listOf("prod-eu"), s.reconnects)
        assertEquals(false, s.state.stale)
        assertEquals(null, s.state.connectionBanner)
        assertEquals(listOf("administrator"), s.state.tags)
    }

    @Test
    fun `a permission refusal keeps its own refusal banner and does not touch the link`() = runTest {
        val s = AccessHarness(this)
        s.open()

        s.access.refusesSignIn = true
        s.pass(5)

        assertEquals(LinkState.Connected("prod-eu"), s.h.active.state.value, "a bare NotAuthorised is not a refused sign-in")
        assertTrue(s.state.stale)
        assertEquals(AccessTexts.SIGN_IN_REFUSED, s.state.refusalBanner)
        assertEquals(null, s.state.connectionBanner)
    }
}
