package dev.caerbannog.core.access

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * M10-05 step 2 (test developer): the secret-window property of the Sign-in tab (brief "Unit tests", scope 6; spec "Access view (M10)" redaction rules). For many JWT-shaped
 * held secrets, and for whoami names, tags, virtual host names that embed a window of [WINDOW] or more characters of the secret, NO text of ANY state of the presenter
 * (every plugin answer, token or internal user) holds a window of [WINDOW] characters of the secret. A fixed seed, so a failure repeats. Red until the presenter is built.
 */
class SecretGuardSignInPropertyTest {
    private companion object {
        const val WINDOW = 7
        const val SEED = 20261201
        const val ROUNDS = 60
    }

    private val base64url = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    private fun part(random: Random, length: Int) = (1..length).map { base64url[random.nextInt(base64url.length)] }.joinToString("")

    private fun jwt(random: Random): String = "eyJ" + part(random, 17) + "." + "eyJ" + part(random, 40 + random.nextInt(40)) + "." + part(random, 43)

    private fun windows(secret: String): List<String> = (0..secret.length - WINDOW).map { secret.substring(it, it + WINDOW) }

    private fun leaks(text: String, secret: String): List<String> = windows(secret).filter { it in text }

    private val answers: List<AccessResult<OAuthPlugin>?> = listOf(
        AccessResult.Loaded(OAuthPlugin.Loaded), AccessResult.Loaded(OAuthPlugin.NotLoaded), null, AccessResult.NotAuthorised, AccessResult.Unexpected("nodes differ"),
    )

    @Test
    fun `a held JWT or password that is embedded in a name, a tag or a host never reaches any text of the state`() {
        val random = Random(SEED)
        repeat(ROUNDS) { round ->
            val secret = if (round % 3 == 0) "pw-" + part(random, 14 + random.nextInt(20)) else jwt(random)
            val from = random.nextInt(secret.length - WINDOW)
            val piece = secret.substring(from, from + WINDOW + random.nextInt(secret.length - from - WINDOW + 1))
            val who = WhoAmI("user-$piece", listOf("monitoring", "t-$piece"), isInternalUser = random.nextBoolean())
            for (answer in answers) {
                val state = SignInPresenter.present(who, AccessResult.Loaded(listOf("/orders", "/v-$piece")), answer, home = "/orders", heldSecret = secret)
                val shown = state.toDisplayText()
                assertTrue(leaks(shown, secret).isEmpty(), "round $round, answer $answer: a window of the secret is on the tab: ${leaks(shown, secret)}\n$shown")
                assertFalse(state.toString().contains(piece), "round $round: the piece is in toString of the state")
            }
        }
    }

    @Test
    fun `a name that is itself token-shaped is hidden even when the held password is something else`() {
        val random = Random(SEED + 1)
        repeat(ROUNDS) {
            val own = jwt(random)
            val who = WhoAmI(own, listOf(own), isInternalUser = false)
            val state = SignInPresenter.present(who, AccessResult.Loaded(listOf(own)), null, home = null, heldSecret = "unrelated-password-123")
            assertTrue(leaks(state.toDisplayText(), own).isEmpty(), "a token-shaped name is on the tab: ${state.toDisplayText()}")
            assertFalse(state.toDisplayText().contains("eyJ"))
        }
    }

    @Test
    fun `an ordinary name that shares fewer than seven characters with the secret is kept as it is`() {
        val state = SignInPresenter.present(WhoAmI("jdoe", listOf("monitoring"), false), AccessResult.Loaded(listOf("/orders")), null, home = "/orders", heldSecret = "jdoe-1")
        assertTrue(state.user == "jdoe" && state.vhosts.single().name == "/orders", "names that only share a short window with the secret stay readable: $state")
    }
}
