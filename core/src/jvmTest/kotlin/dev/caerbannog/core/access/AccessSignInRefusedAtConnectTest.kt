package dev.caerbannog.core.access

import dev.caerbannog.core.connections.LinkState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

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
