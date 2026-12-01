package dev.caerbannog.core.access

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * M10-05 step 2 (test developer): `toDisplayText()` is what the secret-window property and the copy test read, so it must hold EVERY text of the state. A new String or
 * List of Strings field that the function forgets would hide a leak from every test that asks it; this guard fails then. (Plain Java reflection on the getters is test-only: the function itself has none.)
 */
class SignInStateDisplayTextTest {
    @Test
    fun `every text of a fully populated state is in toDisplayText`() {
        val full = SignInState(
            screen = SignInScreen.Loaded,
            message = "m-message", detail = "m-detail", honesty = "m-honesty", statement = "m-statement", tokenExplanation = "m-explanation", permissionsNote = "m-note",
            user = "m-user", tags = listOf("m-tag-1", "m-tag-2"), resolvedLabel = "m-label", vhostsStatus = VhostsStatus.Listed,
            vhosts = listOf(VhostRowView("m-vhost", "m-vhost-note"), VhostRowView("m-vhost-2", null)),
            vhostsMessage = "m-vhosts-message", vhostsReason = "m-vhosts-reason", plugin = PluginLine.Loaded, pluginText = "m-plugin", pluginDetail = "m-plugin-detail",
            action = "m-action", stale = true, connectionBanner = "m-conn", refusalBanner = "m-refusal", readErrorBanner = "m-read", notEncrypted = "m-plain",
        )
        val shown = full.toDisplayText()
        val missing = SignInState::class.java.methods.filter { it.name.startsWith("get") && it.parameterCount == 0 && it.name != "getClass" }.flatMap { getter ->
            when (val value = getter.invoke(full)) {
                is String -> listOf(value)
                is List<*> -> value.flatMap { item ->
                    when (item) {
                        is String -> listOf(item)
                        is VhostRowView -> listOfNotNull(item.name, item.note)
                        else -> emptyList()
                    }
                }
                else -> emptyList()
            }
        }.filter { it !in shown }
        assertTrue(missing.isEmpty(), "texts of SignInState that toDisplayText() does not hold: $missing")
    }
}
