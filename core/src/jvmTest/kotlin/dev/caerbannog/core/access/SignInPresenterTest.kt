package dev.caerbannog.core.access

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * M10-05 step 2 (test developer): the pure mapping of whoami, the virtual hosts and the plugin answer to the Sign-in state (brief "Scope" 3 and 4, "Unit tests";
 * spike M10-00 outcome B). No coroutines. Red until [SignInPresenter.present] is built (today it throws NotImplementedError).
 */
class SignInPresenterTest {
    private val token = WhoAmI("jdoe", listOf("monitoring"), isInternalUser = false)
    private val internal = WhoAmI("ops-admin", listOf("administrator", "monitoring"), isInternalUser = true)
    private val vhosts = AccessResult.Loaded(listOf("/orders"))

    private fun present(who: WhoAmI, plugin: AccessResult<OAuthPlugin>?, hosts: AccessResult<List<String>> = vhosts, secret: String? = null) =
        SignInPresenter.present(who, hosts, plugin, home = "/orders", heldSecret = secret)

    private val pluginAnswers: List<Pair<String, AccessResult<OAuthPlugin>?>> = listOf(
        "Loaded" to AccessResult.Loaded(OAuthPlugin.Loaded),
        "NotLoaded" to AccessResult.Loaded(OAuthPlugin.NotLoaded),
        "not asked" to null,
        "NotAuthorised" to AccessResult.NotAuthorised,
        "NoManagementTag" to AccessResult.NoManagementTag,
        "NotFound" to AccessResult.NotFound,
        "Unexpected" to AccessResult.Unexpected("nodes differ"),
    )

    // ---------------------------------------------------------------- the table: whoami x plugin answer

    @Test
    fun `the plugin answer maps to the plugin line, the text and the detail`() {
        val expected = mapOf(
            "Loaded" to Triple(PluginLine.Loaded, SignInTexts.PLUGIN_LOADED, SignInTexts.PLUGIN_LOADED_DETAIL),
            "NotLoaded" to Triple(PluginLine.NotLoaded, SignInTexts.PLUGIN_NOT_LOADED, SignInTexts.PLUGIN_NOT_LOADED_DETAIL),
            "not asked" to Triple(PluginLine.CannotTell(PluginUnknown.NoTag), SignInTexts.PLUGIN_UNKNOWN, SignInTexts.PLUGIN_NOT_READABLE_DETAIL),
            "NotAuthorised" to Triple(PluginLine.CannotTell(PluginUnknown.NotReadable), SignInTexts.PLUGIN_UNKNOWN, SignInTexts.PLUGIN_NOT_READABLE_DETAIL),
            "NoManagementTag" to Triple(PluginLine.CannotTell(PluginUnknown.NotReadable), SignInTexts.PLUGIN_UNKNOWN, SignInTexts.PLUGIN_NOT_READABLE_DETAIL),
            "NotFound" to Triple(PluginLine.CannotTell(PluginUnknown.NotReadable), SignInTexts.PLUGIN_UNKNOWN, SignInTexts.PLUGIN_NOT_READABLE_DETAIL),
            "Unexpected" to Triple(PluginLine.CannotTell(PluginUnknown.Starting), SignInTexts.PLUGIN_UNKNOWN, SignInTexts.PLUGIN_STARTING_DETAIL),
        )
        for (who in listOf(token, internal)) {
            for ((name, answer) in pluginAnswers) {
                val state = present(who, answer)
                val (line, text, detail) = expected.getValue(name)
                assertEquals(line, state.plugin, "$name for ${who.name}")
                assertEquals(text, state.pluginText, "$name for ${who.name}")
                assertEquals(detail, state.pluginDetail, "$name for ${who.name}")
                assertIs<SignInScreen.Loaded>(state.screen)
            }
        }
    }

    @Test
    fun `no other result of the node call can read as a missing or a loaded plugin`() {
        for (answer in listOf(AccessResult.Unreachable, AccessResult.NotOffered)) {
            val line = present(internal, answer).plugin
            assertIs<PluginLine.CannotTell>(line, "answer $answer")
        }
    }

    @Test
    fun `an unreadable plugin line is drawn in the same words for every reason, with no claim in either direction`() {
        for ((name, answer) in pluginAnswers) {
            if (answer is AccessResult.Loaded<*>) continue
            val text = present(internal, answer).toDisplayText()
            assertTrue(SignInTexts.PLUGIN_UNKNOWN in text, name)
            assertFalse(SignInTexts.PLUGIN_NOT_LOADED in text, "$name must not say the plugin is not in the list")
            assertFalse(SignInTexts.PLUGIN_LOADED in text, "$name must not say the plugin is loaded")
        }
    }

    // ---------------------------------------------------------------- the statement comes from whoami only

    @Test
    fun `a token user is always told the token statement, whatever the plugin answer is`() {
        for ((name, answer) in pluginAnswers) {
            val state = present(token, answer)
            assertEquals(SignInTexts.TOKEN_STATEMENT, state.statement, name)
            assertEquals(SignInTexts.TOKEN_EXPLANATION, state.tokenExplanation, name)
            assertEquals(SignInTexts.RESOLVED_LABEL, state.resolvedLabel, name)
            assertEquals(SignInTexts.PERMISSIONS_NOTE, state.permissionsNote, name)
        }
    }

    @Test
    fun `an internal user never gets the token statement or any token text, whatever the plugin answer is`() {
        for ((name, answer) in pluginAnswers) {
            val state = present(internal, answer)
            assertEquals(SignInTexts.INTERNAL_STATEMENT, state.statement, name)
            assertNull(state.tokenExplanation, name)
            assertNull(state.resolvedLabel, name)
            assertNull(state.permissionsNote, name)
            val text = state.toDisplayText()
            for (tokenText in listOf(SignInTexts.TOKEN_STATEMENT, SignInTexts.TOKEN_EXPLANATION, SignInTexts.RESOLVED_LABEL, SignInTexts.PERMISSIONS_NOTE)) {
                assertFalse(tokenText in text, "$name: '$tokenText' is on an internal user's tab")
            }
            assertFalse("signs in with a token" in text, name)
        }
    }

    @Test
    fun `an internal user with the plugin not loaded is never told the broker uses only its own users`() {
        val text = present(internal, AccessResult.Loaded(OAuthPlugin.NotLoaded)).toDisplayText()
        assertFalse(text.contains("only", ignoreCase = true), "'only' is in: $text")
        assertFalse(text.contains("own users", ignoreCase = true), text)
        assertFalse(text.contains("uses tokens", ignoreCase = true), text)
    }

    @Test
    fun `no state of any input claims that the broker uses tokens or only its own users`() {
        for (who in listOf(token, internal)) {
            for ((name, answer) in pluginAnswers) {
                val text = present(who, answer).toDisplayText()
                assertFalse(text.contains("only its own", ignoreCase = true), "$name: $text")
                assertFalse(text.contains("uses tokens", ignoreCase = true), "$name: $text")
                assertFalse(text.contains("tokens are in use", ignoreCase = true), "$name: $text")
            }
        }
    }

    @Test
    fun `the honesty sentence is on every loaded state and says what is and is not shown`() {
        for (who in listOf(token, internal)) {
            val honesty = present(who, null).honesty
            assertEquals(SignInTexts.HONESTY_SHOWS + " " + SignInTexts.HONESTY_NOT_SHOWN, honesty)
        }
    }

    // ---------------------------------------------------------------- virtual hosts

    @Test
    fun `the virtual hosts are the broker's names, the connection's own first, the others alphabetical ignoring case`() {
        val state = SignInPresenter.present(token, AccessResult.Loaded(listOf("/billing", "/", "/Zeta", "/orders", "/alpha")), null, home = "/orders")
        assertEquals(VhostsStatus.Listed, state.vhostsStatus)
        assertEquals(
            listOf(VhostRowView("/orders", AccessTexts.CONNECTION_VHOST_NOTE), VhostRowView("/", null), VhostRowView("/alpha", null), VhostRowView("/billing", null), VhostRowView("/Zeta", null)),
            state.vhosts,
        )
    }

    @Test
    fun `an empty list, an unexpected answer and any other result map to Empty and Unreadable, the user stays`() {
        val empty = present(token, null, hosts = AccessResult.Loaded(emptyList()))
        assertEquals(VhostsStatus.Empty, empty.vhostsStatus)
        assertEquals(AccessTexts.NO_VHOSTS, empty.vhostsMessage)
        assertEquals(emptyList(), empty.vhosts)
        val broken = present(token, null, hosts = AccessResult.Unexpected("HTTP 500"))
        assertEquals(VhostsStatus.Unreadable, broken.vhostsStatus)
        assertEquals(AccessTexts.VHOSTS_ERROR, broken.vhostsMessage)
        assertEquals("HTTP 500", broken.vhostsReason)
        assertEquals("jdoe", broken.user)
        val refused = present(token, null, hosts = AccessResult.NotAuthorised)
        assertEquals(VhostsStatus.Unreadable, refused.vhostsStatus)
    }

    @Test
    fun `a name that holds the held password or looks like a token reads hidden, in the user, the tags and the hosts`() {
        val secret = "S3cret-PW-4711-xyz"
        val jwt = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ1c2VyIn0.c2lnbmF0dXJl"
        val who = WhoAmI("u-$secret", listOf("monitoring", jwt), isInternalUser = false)
        val state = SignInPresenter.present(who, AccessResult.Loaded(listOf("/orders", "/v-$secret")), null, home = "/orders", heldSecret = secret)
        assertEquals(SecretGuard.HIDDEN, state.user)
        assertEquals(listOf("monitoring", SecretGuard.HIDDEN), state.tags)
        assertEquals(listOf("/orders", SecretGuard.HIDDEN), state.vhosts.map { it.name })
        assertFalse(state.toDisplayText().contains("S3cret"))
        assertFalse(state.toDisplayText().contains("eyJ"))
    }

    @Test
    fun `the banners and the Not encrypted note are left to the view model, the presenter sets none`() {
        val state = present(token, AccessResult.Loaded(OAuthPlugin.Loaded))
        assertFalse(state.stale)
        assertNull(state.connectionBanner)
        assertNull(state.refusalBanner)
        assertNull(state.readErrorBanner)
        assertNull(state.notEncrypted)
        assertNull(state.message)
    }
}
