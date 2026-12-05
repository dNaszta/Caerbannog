package dev.caerbannog.core.connections

import dev.caerbannog.core.connections.fakes.FakeConnectionGateway
import dev.caerbannog.core.streams.CatalogResult
import dev.caerbannog.core.streams.StreamListRequest
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * M10-10 part 2 step 2b (test developer), p2-2. `ActiveConnection.signInRefused(source)` is the mirror of `tokenExpired` for a data call the broker answered with the 401
 * `Not_Authorized` (a credential it refused: an expired token looks exactly like a wrong password, spike S-L2, owner decision D-B 2026-12-05). The link becomes Failed, the
 * clients are closed once, nothing reconnects, nothing reads the keychain. The REASON comes from the secret HELD IN MEMORY (`heldSecret()`): token-shaped gives SIGN_IN_REFUSED
 * (with the hint), anything else CREDENTIALS_REFUSED. It is never TOKEN_EXPIRED. Brief: docs/tasks/M10-10p2-token-expiry-live.md (a). Fakes only; all values are made up.
 */
class ActiveConnectionSignInRefusedTest {
    private val token = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJkZW1vLXVzZXIifQ.c2lnbmF0dXJlLW5vdC1yZWFs"

    private suspend fun connected(heldSecret: String?, savedPassword: String = PASSWORD): Harness {
        val h = Harness()
        h.secrets.store("uat-eu", savedPassword)
        if (heldSecret != null) h.gateway.setHeldSecret("uat-eu", heldSecret)
        h.active.connect(h.uat)
        assertEquals(LinkState.Connected("uat-eu"), h.active.state.value, "precondition: connected")
        return h
    }

    @Test
    fun `a token-shaped held secret gives Failed Sign-in refused, closes the clients once and kills the source`() = runBlocking<Unit> {
        val h = connected(heldSecret = token)
        val source = h.active.source!!

        h.active.signInRefused(source)
        h.active.signInRefused(source)

        assertEquals(LinkState.Failed("uat-eu", "Sign-in refused"), h.active.state.value)
        assertEquals(1, h.gateway.everOpened.single().closeCalls, "closed exactly once, however often it is reported")
        assertNull(h.active.source)
        assertNull(h.active.heldSecret(), "the held password is released with the connection")
        assertEquals(CatalogResult.Unreachable, source.catalog.listStreams(StreamListRequest(vhost = "/")))
    }

    @Test
    fun `a held secret that is not token-shaped gives Failed Credentials were refused`() = runBlocking<Unit> {
        val h = connected(heldSecret = PASSWORD)

        h.active.signInRefused(h.active.source!!)

        assertEquals(LinkState.Failed("uat-eu", "Credentials were refused"), h.active.state.value)
        assertEquals(1, h.gateway.everOpened.single().closeCalls)
    }

    @Test
    fun `no held secret at all is Credentials were refused, never a hint`() = runBlocking<Unit> {
        val h = connected(heldSecret = null)

        h.active.signInRefused(h.active.source!!)

        assertEquals(LinkState.Failed("uat-eu", "Credentials were refused"), h.active.state.value)
    }

    @Test
    fun `the reason is picked from the HELD secret in memory, not from the keychain`() = runBlocking<Unit> {
        // The keychain holds a token now, but the connection was opened with a plain password: the keychain must not be read for the wording.
        val plainHeld = connected(heldSecret = PASSWORD, savedPassword = token)
        plainHeld.active.signInRefused(plainHeld.active.source!!)
        assertEquals(LinkState.Failed("uat-eu", "Credentials were refused"), plainHeld.active.state.value)

        // And the other way round: a plain password in the keychain, a token held.
        val tokenHeld = connected(heldSecret = token, savedPassword = PASSWORD)
        tokenHeld.active.signInRefused(tokenHeld.active.source!!)
        assertEquals(LinkState.Failed("uat-eu", "Sign-in refused"), tokenHeld.active.state.value)
    }

    @Test
    fun `signInRefused is never Token expired, whatever the held secret`() = runBlocking<Unit> {
        listOf(token, PASSWORD, null).forEach { secret ->
            val h = connected(heldSecret = secret)
            h.active.signInRefused(h.active.source!!)
            val state = h.active.state.value as LinkState.Failed
            assertTrue(state.reason != ConnectionFailureReason.TOKEN_EXPIRED, "a bare 401 cannot prove expiry: ${state.reason}")
            assertTrue(state.reason != ConnectionFailureReason.CONNECTION_LOST, "not a lost connection either: ${state.reason}")
        }
    }

    @Test
    fun `a superseded or ended source changes nothing`() = runBlocking<Unit> {
        val h = Harness()
        h.active.connect(h.uat)
        val old = h.active.source!!
        h.active.connect(h.prod)
        h.active.signInRefused(old)
        assertEquals(LinkState.Connected("prod-eu"), h.active.state.value)
        assertEquals("prod-eu", h.gateway.heldNow.single().profileName)

        val current = h.active.source!!
        h.active.disconnect()
        h.active.signInRefused(current)
        assertEquals(LinkState.Disconnected("prod-eu"), h.active.state.value, "an ended connection is not relabelled")
    }

    @Test
    fun `signInRefused runs no permission check, opens nothing, reads and changes no keychain entry`() = runBlocking<Unit> {
        val h = connected(heldSecret = token, savedPassword = token)
        val checks = h.checker.calls.size
        val opens = h.gateway.openCalls.size

        h.active.signInRefused(h.active.source!!)
        assertEquals(LinkState.Failed("uat-eu", "Sign-in refused"), h.active.state.value, "precondition: the link really failed (otherwise this passes on a no-op)")

        assertEquals(checks, h.checker.calls.size, "no permission check")
        assertEquals(opens, h.gateway.openCalls.size, "no automatic reconnect, no automatic re-login")
        assertEquals(token, h.secrets.retrieve("uat-eu"), "the saved password stays where the user put it")
    }

    @Test
    fun `Retry after a refused sign-in reads the keychain again and connects with a newly saved token`() = runBlocking<Unit> {
        val h = connected(heldSecret = token)
        h.active.signInRefused(h.active.source!!)

        h.secrets.store("uat-eu", token.reversed())
        h.active.connect(h.uat)

        assertEquals(LinkState.Connected("uat-eu"), h.active.state.value)
        assertEquals(token.reversed(), h.checker.calls.last().second, "the second connect used what the keychain holds now")
    }

    @Test
    fun `it is not a lost connection and not a failed connect`() = runBlocking<Unit> {
        val h = connected(heldSecret = token)
        h.active.connectionLost(h.active.source!!)
        assertEquals(LinkState.Failed("uat-eu", "Connection lost"), h.active.state.value)

        h.active.connect(h.uat)
        h.active.signInRefused(h.active.source!!)
        assertEquals(LinkState.Failed("uat-eu", "Sign-in refused"), h.active.state.value)
    }

    @Test
    fun `no text of the state, the session or the gateway log holds the token or any part of its shape`() = runBlocking<Unit> {
        val h = connected(heldSecret = token, savedPassword = token)
        h.active.signInRefused(h.active.source!!)
        assertEquals(LinkState.Failed("uat-eu", "Sign-in refused"), h.active.state.value, "precondition: the link really failed (otherwise this passes on a no-op)")

        val text = h.exposedText()
        assertFalse(text.contains(token), "the token must not appear in: $text")
        assertFalse(text.contains("eyJ"), "no part of the token shape must appear in: $text")
        assertFalse(text.contains(token.split('.')[1]), "no payload window must appear in: $text")
        assertFalse(text.contains(token.split('.')[2]), "no signature window must appear in: $text")
    }

    // ---- the widened predicate (part 1 pin changed ON PURPOSE) --------------------------------------------------

    @Test
    fun `keepsRowsStale is true for a lost connection, an expired token and a refused sign-in, and false for failures that hold no rows`() {
        fun stale(reason: String) = LinkState.Failed("prod-eu", reason).keepsRowsStale
        listOf(
            ConnectionFailureReason.CONNECTION_LOST,
            ConnectionFailureReason.TOKEN_EXPIRED,
            ConnectionFailureReason.SIGN_IN_REFUSED,
            ConnectionFailureReason.CREDENTIALS_REFUSED,
        ).forEach { assertTrue(stale(it), "should keep rows stale: $it") }
        listOf(
            ConnectionFailureReason.BROKER_NOT_REACHABLE,
            ConnectionFailureReason.CERTIFICATE_NOT_TRUSTED,
            ConnectionFailureReason.NO_PASSWORD_STORED,
            ConnectionFailureReason.NO_TLS_ANSWER,
            "",
        ).forEach { assertFalse(stale(it), "a failed connect holds no rows: $it") }
    }

    @Test
    fun `a failed CONNECT with a refused credential still has no rows to keep, the connect screens are unchanged`() = runBlocking<Unit> {
        val h = Harness()
        h.secrets.store("uat-eu", token)
        h.gateway.failWith("uat-eu", FakeConnectionGateway.Failure.CREDENTIALS_REFUSED)

        h.active.connect(h.uat)

        assertEquals(LinkState.Failed("uat-eu", "Sign-in refused"), h.active.state.value)
        assertNull(h.active.source)
    }
}
