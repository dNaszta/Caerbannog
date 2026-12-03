package dev.caerbannog.core.access

import dev.caerbannog.core.connections.LinkState
import dev.caerbannog.core.streams.RefreshInterval
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * M10-10 part 1 step 2: the four Access view models (Who am I, Permissions, Sign-in, Clients) go stale for Token expired like for a lost connection through the one
 * shared predicate, show the banner "The broker closed the connection because the token expired.", offer Retry and stop asking (D3). Trigger: the fake access gateway
 * answers the typed `AccessResult.TokenExpired` (feature 23 "A live connection closed because its token expired says so"). Fakes, virtual time.
 */
class AccessTokenExpiredTest {
    private val closedSentence = "The broker closed the connection because the token expired."

    // Access.dc.html P12: the banner of the Access tabs is the one bold sentence; the screen adds the "Get a new token ... then Retry" line. Exactly this text, because
    // feature 23 asserts `I see "The broker closed the connection because the token expired."` as a whole line of the tab.
    private fun assertBanner(banner: String?) {
        assertEquals(closedSentence, banner)
    }

    @Test
    fun `Who am I keeps the data stale with the banner and Retry, stops asking, no reconnect`() = runTest {
        val s = AccessHarness(this)
        s.open()
        val vhosts = s.state.vhosts

        s.access.tokenExpired = true
        s.pass(5)

        assertEquals(LinkState.Failed("prod-eu", "Token expired"), s.h.active.state.value)
        assertEquals("svc-orders", s.state.user, "the last data stays")
        assertEquals(vhosts, s.state.vhosts)
        assertTrue(s.state.stale)
        assertBanner(s.state.connectionBanner)
        assertEquals(null, s.state.refusalBanner, "not the refusal banner of a bare 401")
        assertEquals(AccessTexts.RETRY, s.state.action)
        assertIs<AccessScreen.Loaded>(s.state.screen)
        assertEquals(emptyList(), s.h.gateway.heldNow)

        val asked = s.requests().size
        s.pass(600)
        assertEquals(asked, s.requests().size, "no request while the token is expired")
        assertEquals(1, s.h.gateway.openCalls.size)
        assertEquals(emptyList(), s.reconnects)
    }

    @Test
    fun `Permissions keeps the last patterns stale with the banner and asks no more`() = runTest {
        val s = PermissionsHarness(this)
        s.openAndChoose("svc-orders")
        s.access.tokenExpired = true
        s.pass(5)

        assertIs<PermissionsScreen.Loaded>(s.state.screen)
        assertTrue(s.state.stale)
        assertBanner(s.state.connectionBanner)
        assertTrue(s.state.rows.isNotEmpty(), "the last data stays")
        assertEquals(AccessTexts.RETRY, s.state.action)
        val asked = synchronized(s.access.requests) { s.access.requests.size }
        s.pass(600)
        assertEquals(asked, synchronized(s.access.requests) { s.access.requests.size }, "no request while the token is expired")
        assertEquals(emptyList(), s.reconnects)
    }

    @Test
    fun `Sign-in keeps the last data stale with the banner and asks no more`() = runTest {
        val s = SignInHarness(this)
        s.tokenUser("jdoe", "monitoring")
        s.access.plugins = OAuthPlugin.Loaded
        s.open()
        s.access.tokenExpired = true
        s.pass(5)

        assertIs<SignInScreen.Loaded>(s.state.screen)
        assertTrue(s.state.stale)
        assertBanner(s.state.connectionBanner)
        assertEquals("jdoe", s.state.user, "the last data stays")
        assertEquals(AccessTexts.RETRY, s.state.action)
        val asked = synchronized(s.access.requests) { s.access.requests.size }
        s.pass(600)
        assertEquals(asked, synchronized(s.access.requests) { s.access.requests.size }, "no request while the token is expired")
        assertEquals(emptyList(), s.reconnects)
    }

    @Test
    fun `Clients keeps the last data stale with the banner and asks no more`() = runTest {
        val s = ClientsHarness(this, refresh = RefreshInterval.Every5)
        s.access.addConnections("svc-orders", 3)
        s.open()
        s.access.tokenExpired = true
        s.pass(5)

        assertTrue(s.state.stale)
        assertBanner(s.state.connectionBanner)
        assertEquals(3, s.group("svc-orders")?.connections, "the last data stays")
        assertEquals(AccessTexts.RETRY, s.state.action)
        val asked = s.requests().size
        s.pass(600)
        assertEquals(asked, s.requests().size, "no request while the token is expired")
        assertEquals(emptyList(), s.reconnects)
    }

    @Test
    fun `Retry after Token expired connects again and reads fresh data`() = runTest {
        val s = AccessHarness(this)
        s.open()
        s.access.tokenExpired = true
        s.pass(5)

        s.access.tokenExpired = false
        s.access.tags = listOf("administrator")
        s.vm.retry()
        s.settle()

        assertEquals(listOf("prod-eu"), s.reconnects)
        assertEquals(false, s.state.stale)
        assertEquals(null, s.state.connectionBanner)
        assertEquals(listOf("administrator"), s.state.tags)
    }
}

class AccessSignInRefusedAtConnectTest {
    // A made-up JWT-shaped value, not a real token.
    private val token = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJkZW1vLXVzZXIifQ.c2lnbmF0dXJlLW5vdC1yZWFs"

    @Test
    fun `a token-shaped password refused at connect gives the Access view Sign-in refused with the hint, never Token expired, and never echoes the token`() = runTest {
        val s = AccessHarness(this)
        s.h.secrets.store("prod-eu", token)
        s.h.gateway.failWith("prod-eu", dev.caerbannog.core.connections.fakes.FakeConnectionGateway.Failure.CREDENTIALS_REFUSED)
        s.open()

        assertEquals(LinkState.Failed("prod-eu", "Sign-in refused"), s.h.active.state.value)
        assertIs<AccessScreen.Failed>(s.state.screen)
        assertTrue(s.state.message.orEmpty().contains("Sign-in refused."), "message was: ${s.state.message}")
        assertTrue(s.state.detail.orEmpty().contains("The token may have expired or be wrong."), "detail was: ${s.state.detail}")
        val shown = listOfNotNull(s.state.message, s.state.detail, s.state.connectionBanner, s.state.refusalBanner).joinToString("\n")
        assertTrue(!shown.contains("Token expired"), shown)
        assertTrue(!shown.contains("eyJ") && !shown.contains(token.substring(10, 30)), "the token must not be echoed: $shown")
        assertEquals(AccessTexts.RETRY, s.state.action)
    }

    @Test
    fun `a password that is not token-shaped refused at connect keeps the Access view text without a token hint`() = runTest {
        val s = AccessHarness(this)
        s.h.gateway.failWith("prod-eu", dev.caerbannog.core.connections.fakes.FakeConnectionGateway.Failure.CREDENTIALS_REFUSED)
        s.open()

        assertIs<AccessScreen.Failed>(s.state.screen)
        val shown = listOfNotNull(s.state.message, s.state.detail).joinToString("\n")
        assertTrue(shown.contains("Credentials were refused"), shown)
        assertTrue(!shown.contains("token", ignoreCase = true), shown)
    }
}
