package dev.caerbannog.core.access

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * M10-05 step 2 (test developer): the words of the Sign-in tab. Word-for-word only for the short, stable sentences (the scenarios of feature 23 and the brief name them);
 * the long explanatory sentences are pinned by MEANING only, so an edit of their wording does not break a test but dropping the meaning does.
 */
class SignInTextsTest {
    @Test
    fun `the short stable sentences are the drawn ones`() {
        assertEquals("This connection signs in with a token from an identity provider.", SignInTexts.TOKEN_STATEMENT)
        assertEquals("This connection signs in as a user stored on the broker.", SignInTexts.INTERNAL_STATEMENT)
        assertEquals("Resolved by RabbitMQ from the token", SignInTexts.RESOLVED_LABEL)
        assertEquals("The OAuth 2 plugin is loaded on this broker.", SignInTexts.PLUGIN_LOADED)
        assertEquals("It could not be told whether the OAuth 2 plugin is loaded.", SignInTexts.PLUGIN_UNKNOWN)
    }

    @Test
    fun `the honesty sentences say what RabbitMQ resolved and that the identity provider's setup is not shown`() {
        for (text in listOf(SignInTexts.HONESTY_SHOWS, SignInTexts.HONESTY_NOT_SHOWN)) assertTrue(text.isNotBlank())
        assertTrue("RabbitMQ resolved" in SignInTexts.HONESTY_SHOWS, SignInTexts.HONESTY_SHOWS)
        assertTrue("identity provider" in SignInTexts.HONESTY_SHOWS + SignInTexts.HONESTY_NOT_SHOWN)
        val notShown = SignInTexts.HONESTY_NOT_SHOWN
        assertTrue("not shown" in notShown, notShown)
        for (word in listOf("clients", "roles", "mappers")) assertTrue(word in notShown.lowercase(), "'$word' is missing from: $notShown")
    }

    @Test
    fun `the token explanation and the permissions note carry their meaning`() {
        assertTrue(SignInTexts.TOKEN_EXPLANATION.isNotBlank())
        assertTrue("RabbitMQ resolved" in SignInTexts.TOKEN_EXPLANATION, SignInTexts.TOKEN_EXPLANATION)
        assertTrue("identity provider" in SignInTexts.TOKEN_EXPLANATION, SignInTexts.TOKEN_EXPLANATION)
        assertTrue("never shown" in SignInTexts.TOKEN_EXPLANATION, "the token itself is never shown: ${SignInTexts.TOKEN_EXPLANATION}")
        assertTrue("not stored on the broker" in SignInTexts.PERMISSIONS_NOTE, SignInTexts.PERMISSIONS_NOTE)
        assertTrue("cannot list" in SignInTexts.PERMISSIONS_NOTE, SignInTexts.PERMISSIONS_NOTE)
    }

    @Test
    fun `the plugin details never claim what the broker uses`() {
        assertTrue("cannot tell" in SignInTexts.PLUGIN_LOADED_DETAIL, SignInTexts.PLUGIN_LOADED_DETAIL)
        assertTrue("does not say" in SignInTexts.PLUGIN_NOT_LOADED_DETAIL, SignInTexts.PLUGIN_NOT_LOADED_DETAIL)
        assertTrue("Nothing is guessed" in SignInTexts.PLUGIN_NOT_READABLE_DETAIL)
        assertTrue("Nothing is guessed" in SignInTexts.PLUGIN_STARTING_DETAIL)
        val all = SignInTexts.run {
            listOf(PLUGIN_LOADED, PLUGIN_LOADED_DETAIL, PLUGIN_NOT_LOADED, PLUGIN_NOT_LOADED_DETAIL, PLUGIN_UNKNOWN, PLUGIN_NOT_READABLE_DETAIL, PLUGIN_STARTING_DETAIL, INTERNAL_STATEMENT)
        }
        for (text in all) {
            assertFalse(text.contains("only", ignoreCase = true), "'only' in: $text")
            assertFalse(text.contains("tokens are in use", ignoreCase = true), text)
        }
    }

    @Test
    fun `no text mentions a scope, a claim or a role of the token`() {
        val all = SignInTexts.run {
            listOf(HONESTY_SHOWS, HONESTY_NOT_SHOWN, TOKEN_STATEMENT, TOKEN_EXPLANATION, RESOLVED_LABEL, PERMISSIONS_NOTE, INTERNAL_STATEMENT, LOADING, ERROR)
        }
        for (text in all) for (word in listOf("scope", "claim")) assertFalse(text.contains(word, ignoreCase = true), "'$word' in: $text")
    }
}
