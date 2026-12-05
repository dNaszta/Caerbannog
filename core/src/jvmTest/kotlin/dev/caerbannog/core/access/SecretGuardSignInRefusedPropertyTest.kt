package dev.caerbannog.core.access

import dev.caerbannog.core.connections.Harness
import dev.caerbannog.core.connections.LinkState
import dev.caerbannog.core.streams.CatalogResult
import dev.caerbannog.core.streams.StreamListHarness
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * M10-10 part 2 step 2b, p2-2 (secret property, fixed seed): for many made-up JWT-shaped held secrets, after a mid-session refused sign-in NO text of the link, the session, the
 * gateway log, the stream list state or the Access state holds a window of [WINDOW] characters of the secret (nor the three parts, nor `eyJ`). The wording is fixed text; the
 * secret is only ever used for its SHAPE. Red together with the entry point (until then the link never fails).
 */
class SecretGuardSignInRefusedPropertyTest {
    private companion object {
        const val WINDOW = 7
        const val SEED = 20261205
        const val ROUNDS = 25
    }

    private val base64url = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    private fun part(random: Random, length: Int) = (1..length).map { base64url[random.nextInt(base64url.length)] }.joinToString("")

    private fun jwt(random: Random): String = "eyJ" + part(random, 17) + "." + "eyJ" + part(random, 40 + random.nextInt(40)) + "." + part(random, 43)

    private fun leaks(text: String, secret: String): List<String> =
        (0..secret.length - WINDOW).map { secret.substring(it, it + WINDOW) }.filter { it in text } + secret.split('.').filter { it in text }

    @Test
    fun `the link, the session and the gateway log never hold any window of the held secret after a refused sign-in`() = kotlinx.coroutines.runBlocking {
        val random = Random(SEED)
        repeat(ROUNDS) { round ->
            val secret = if (round % 4 == 0) "pw-" + part(random, 12 + random.nextInt(20)) else jwt(random)
            val h = Harness()
            h.secrets.store("uat-eu", secret)
            h.gateway.setHeldSecret("uat-eu", secret)
            h.active.connect(h.uat)
            h.active.signInRefused(h.active.source!!)

            val failed = h.active.state.value as? LinkState.Failed
            assertTrue(failed != null, "round $round precondition: the link is Failed, was ${h.active.state.value}")
            val text = h.exposedText()
            assertTrue(leaks(text, secret).isEmpty(), "round $round: ${leaks(text, secret)} in $text")
            assertEquals(if (secret.startsWith("eyJ")) "Sign-in refused" else "Credentials were refused", failed.reason, "round $round")
        }
    }

    @Test
    fun `the stream list and the Access state never hold any window of the held secret after a refused sign-in`() = runTest {
        val random = Random(SEED + 1)
        repeat(8) { round ->
            val secret = jwt(random)
            val streams = StreamListHarness(this)
            streams.h.gateway.setHeldSecret("uat-eu", secret)
            streams.streams(2)
            streams.open()
            streams.catalog.signInRefused = true
            streams.pass(5)
            assertTrue(streams.h.active.state.value is LinkState.Failed, "round $round precondition: the stream link failed")
            val shown = listOf(streams.state.toString(), streams.state.banner, streams.state.message, streams.h.exposedTextForTest()).joinToString("\n")
            assertTrue(leaks(shown, secret).isEmpty(), "round $round stream list: ${leaks(shown, secret)}")

            val access = AccessHarness(this)
            access.h.gateway.setHeldSecret("prod-eu", secret)
            access.open()
            access.access.signInRefused = true
            access.pass(5)
            assertTrue(access.h.active.state.value is LinkState.Failed, "round $round precondition: the access link failed")
            val accessShown = listOf(access.state.toString(), access.state.connectionBanner, access.state.message, access.state.detail, access.h.exposedTextForTest()).joinToString("\n")
            assertTrue(leaks(accessShown, secret).isEmpty(), "round $round access: ${leaks(accessShown, secret)}")
        }
    }

    @Test
    fun `a typed refusal result carries no text at all`() {
        assertEquals("SignInRefused", CatalogResult.SignInRefused.toString())
        assertEquals("SignInRefused", AccessResult.SignInRefused.toString())
    }

    private fun Harness.exposedTextForTest(): String = exposedText()
}
