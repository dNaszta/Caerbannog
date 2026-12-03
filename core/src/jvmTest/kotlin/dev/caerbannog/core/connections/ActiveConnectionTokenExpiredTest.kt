package dev.caerbannog.core.connections

import dev.caerbannog.core.access.SecretGuard
import dev.caerbannog.core.connections.fakes.FakeConnectionGateway
import dev.caerbannog.core.streams.CatalogResult
import dev.caerbannog.core.streams.StreamListRequest
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * M10-10 part 1 step 2 (test developer). `ActiveConnection.tokenExpired(source)` is the one entry point for "the broker closed this live connection because its token
 * expired" (mirror of `connectionLost`, D2), and the fresh-connect refusal wording follows decision D-A (a): the SHAPE of the saved password (the SecretGuard JWT shape,
 * three dot-separated parts starting `eyJ`, no decoding) picks "Sign-in refused" over "Credentials were refused". The app labels; it never reads, refreshes, replaces or
 * deletes the token. Brief: docs/tasks/M10-10-chip-token-expired.md "Update 2026-12-03". Fakes only. All values below are made-up test values, never real credentials.
 */
class ActiveConnectionTokenExpiredTest {
    // A made-up JWT-shaped value (header.payload.signature), not a real token.
    private val token = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJkZW1vLXVzZXIifQ.c2lnbmF0dXJlLW5vdC1yZWFs"
    private val newToken = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJkZW1vLXVzZXIiLCJpYXQiOjJ9.bmV3LXNpZ25hdHVyZS1ub3QtcmVhbA"

    // The precondition of the tests below that go on after an expiry: the link really is Token expired (otherwise they would pass on a no-op).
    private fun expire(h: Harness) {
        h.active.tokenExpired(h.active.source!!)
        assertEquals(LinkState.Failed(h.active.state.value.name!!, "Token expired"), h.active.state.value, "precondition: the link is Token expired")
    }

    // ---- the entry point ---------------------------------------------------------------------------------

    @Test
    fun `tokenExpired with the current source fails the link with Token expired, closes the connection once and kills the source`() = runBlocking<Unit> {
        val h = Harness()
        h.secrets.store("uat-eu", token)
        h.active.connect(h.uat)
        val source = h.active.source!!

        h.active.tokenExpired(source)
        h.active.tokenExpired(source)

        assertEquals(LinkState.Failed("uat-eu", "Token expired"), h.active.state.value)
        assertEquals("Token expired", ConnectionFailureReason.TOKEN_EXPIRED)
        assertEquals(1, h.gateway.everOpened.single().closeCalls, "closed exactly once, however often it is reported")
        assertNull(h.active.source)
        assertNull(h.active.heldSecret(), "the held password is released with the connection")
        assertEquals(CatalogResult.Unreachable, source.catalog.listStreams(StreamListRequest(vhost = "/")))
    }

    @Test
    fun `tokenExpired with a superseded or ended source changes nothing`() = runBlocking<Unit> {
        val h = Harness()
        h.active.connect(h.uat)
        val old = h.active.source!!
        h.active.connect(h.prod)
        h.active.tokenExpired(old)
        assertEquals(LinkState.Connected("prod-eu"), h.active.state.value)
        assertEquals("prod-eu", h.gateway.heldNow.single().profileName)

        val current = h.active.source!!
        h.active.disconnect()
        h.active.tokenExpired(current)
        assertEquals(LinkState.Disconnected("prod-eu"), h.active.state.value, "an ended connection is not relabelled")
    }

    @Test
    fun `tokenExpired runs no permission check, opens nothing and does not touch the stored password`() = runBlocking<Unit> {
        val h = Harness()
        h.secrets.store("uat-eu", token)
        h.active.connect(h.uat)
        val checks = h.checker.calls.size
        val opens = h.gateway.openCalls.size

        expire(h)

        assertEquals(checks, h.checker.calls.size, "no permission check")
        assertEquals(opens, h.gateway.openCalls.size, "no automatic reconnect, no automatic re-login")
        assertEquals(token, h.secrets.retrieve("uat-eu"), "the token stays in the keychain where the user put it")
    }

    @Test
    fun `tokenExpired is not a lost connection and a lost connection is not Token expired`() = runBlocking<Unit> {
        val h = Harness()
        h.active.connect(h.uat)
        h.active.connectionLost(h.active.source!!)
        assertEquals(LinkState.Failed("uat-eu", "Connection lost"), h.active.state.value)

        h.active.connect(h.uat)
        h.active.tokenExpired(h.active.source!!)
        assertEquals(LinkState.Failed("uat-eu", "Token expired"), h.active.state.value)
    }

    @Test
    fun `no text of the state, the session or the gateway log holds the token`() = runBlocking<Unit> {
        val h = Harness()
        h.secrets.store("uat-eu", token)
        h.active.connect(h.uat)
        expire(h)

        val text = h.exposedText()
        assertFalse(text.contains(token), "the token must not appear in: $text")
        assertFalse(text.contains("eyJ"), "no part of the token shape must appear in: $text")
    }

    // ---- fresh connect: the shape picks the text (D-A (a)) ------------------------------------------------

    @Test
    fun `a fresh connect refused with a token-shaped password is Sign-in refused, never Token expired`() = runBlocking<Unit> {
        val h = Harness()
        h.secrets.store("uat-eu", token)
        h.gateway.failWith("uat-eu", FakeConnectionGateway.Failure.CREDENTIALS_REFUSED)

        h.active.connect(h.uat)

        assertEquals(LinkState.Failed("uat-eu", "Sign-in refused"), h.active.state.value)
        assertEquals("Sign-in refused", ConnectionFailureReason.SIGN_IN_REFUSED)
        assertFalse(h.exposedText().contains("eyJ"), "the token is not echoed: ${h.exposedText()}")
    }

    @Test
    fun `a fresh connect refused with a password that is not token-shaped keeps Credentials were refused`() = runBlocking<Unit> {
        val h = Harness()
        h.gateway.failWith("uat-eu", FakeConnectionGateway.Failure.CREDENTIALS_REFUSED)

        h.active.connect(h.uat)

        assertEquals(LinkState.Failed("uat-eu", "Credentials were refused"), h.active.state.value)
    }

    @Test
    fun `things that only look a little like a token are not token-shaped`() = runBlocking<Unit> {
        // The SecretGuard JWT shape needs eyJ, a dot, a second part and a dot again; two parts, no eyJ start or a plain word are not it.
        listOf("eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ4In0", "abc.def.ghi", "S3cret-PW-4711", "eyJonly").forEach { password ->
            val h = Harness()
            h.secrets.store("uat-eu", password)
            h.gateway.failWith("uat-eu", FakeConnectionGateway.Failure.CREDENTIALS_REFUSED)
            h.active.connect(h.uat)
            assertEquals(LinkState.Failed("uat-eu", "Credentials were refused"), h.active.state.value, "password shaped like: ${password.length} chars")
        }
    }

    @Test
    fun `other failures keep their own text even when the password is token-shaped`() = runBlocking<Unit> {
        val h = Harness()
        h.secrets.store("uat-eu", token)
        h.gateway.failWith("uat-eu", FakeConnectionGateway.Failure.BROKER_NOT_REACHABLE)
        h.active.connect(h.uat)
        assertEquals(LinkState.Failed("uat-eu", "The broker could not be reached"), h.active.state.value)

        h.gateway.failWith("uat-eu", FakeConnectionGateway.Failure.CERTIFICATE_NOT_TRUSTED)
        h.active.connect(h.uat)
        assertEquals(LinkState.Failed("uat-eu", "The certificate was not trusted"), h.active.state.value)
    }

    @Test
    fun `a fresh connect is never Token expired whatever the password`() = runBlocking<Unit> {
        listOf(token, "S3cret-PW-4711").forEach { password ->
            val h = Harness()
            h.secrets.store("uat-eu", password)
            h.gateway.failWith("uat-eu", FakeConnectionGateway.Failure.CREDENTIALS_REFUSED)
            h.active.connect(h.uat)
            val state = assertIs<LinkState.Failed>(h.active.state.value)
            assertTrue(state.reason != ConnectionFailureReason.TOKEN_EXPIRED, "a fresh connect cannot tell an expired token from a wrong one: ${state.reason}")
        }
    }

    // ---- Retry re-reads the keychain -----------------------------------------------------------------------

    @Test
    fun `Retry after Token expired reads the keychain again and connects with a newly saved token`() = runBlocking<Unit> {
        val h = Harness()
        h.secrets.store("uat-eu", token)
        h.active.connect(h.uat)
        expire(h)

        h.secrets.store("uat-eu", newToken)
        h.active.connect(h.uat)

        assertEquals(LinkState.Connected("uat-eu"), h.active.state.value)
        assertEquals(listOf(token, newToken), h.checker.calls.map { it.second }, "the second connect used what the keychain holds now")
        assertNotNull(h.active.source)
        assertEquals(1, h.gateway.heldNow.size)
    }

    @Test
    fun `Retry with the same expired token is refused and says Sign-in refused, not Token expired again`() = runBlocking<Unit> {
        val h = Harness()
        h.secrets.store("uat-eu", token)
        h.active.connect(h.uat)
        expire(h)

        h.gateway.failWith("uat-eu", FakeConnectionGateway.Failure.CREDENTIALS_REFUSED)
        h.active.connect(h.uat)

        assertEquals(LinkState.Failed("uat-eu", "Sign-in refused"), h.active.state.value)
    }

    @Test
    fun `Retry after the token was removed from the keychain says No password is stored`() = runBlocking<Unit> {
        val h = Harness()
        h.secrets.store("uat-eu", token)
        h.active.connect(h.uat)
        expire(h)

        h.secrets.delete("uat-eu")
        h.active.connect(h.uat)

        assertEquals(LinkState.Failed("uat-eu", "No password is stored"), h.active.state.value)
    }

    // ---- the new reasons are fixed texts, not token-shaped ---------------------------------------------------

    @Test
    fun `the two new reasons and their sentences are not secret-shaped, so the redaction guard never hides them`() {
        listOf(
            ConnectionFailureReason.TOKEN_EXPIRED,
            ConnectionFailureReason.SIGN_IN_REFUSED,
            ConnectionNotes.TOKEN_EXPIRED_DETAIL,
            ConnectionNotes.SIGN_IN_REFUSED_DETAIL,
        ).forEach { text -> assertFalse(SecretGuard.redact(text).hidden, "token-shaped text: $text") }
    }

    @Test
    fun `the wording is the wording of the mockup`() {
        assertEquals("Token expired", ConnectionFailureReason.TOKEN_EXPIRED)
        assertEquals("Sign-in refused", ConnectionFailureReason.SIGN_IN_REFUSED)
        assertEquals(
            "The broker closed the connection because the token expired. Get a new token and update the password in the connection settings, then Retry.",
            ConnectionNotes.TOKEN_EXPIRED_DETAIL,
        )
        assertEquals(
            "The token may have expired or be wrong. Check the token saved as this connection's password in the connection settings.",
            ConnectionNotes.SIGN_IN_REFUSED_DETAIL,
        )
    }

    // ---- the shared predicate ---------------------------------------------------------------------------------

    @Test
    fun `Failed isLost is true for Connection lost and Token expired only`() {
        fun lost(reason: String) = LinkState.Failed("prod-eu", reason).isLost
        assertTrue(lost(ConnectionFailureReason.CONNECTION_LOST))
        assertTrue(lost(ConnectionFailureReason.TOKEN_EXPIRED))
        listOf(
            ConnectionFailureReason.SIGN_IN_REFUSED,
            ConnectionFailureReason.CREDENTIALS_REFUSED,
            ConnectionFailureReason.BROKER_NOT_REACHABLE,
            ConnectionFailureReason.CERTIFICATE_NOT_TRUSTED,
            ConnectionFailureReason.NO_PASSWORD_STORED,
            ConnectionFailureReason.NO_TLS_ANSWER,
            "",
        ).forEach { assertFalse(lost(it), "should not count as lost: $it") }
    }
}
