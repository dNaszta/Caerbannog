package dev.caerbannog.ui.connections

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import dev.caerbannog.core.connections.ConnectionProfile
import dev.caerbannog.core.connections.ConnectionsState
import dev.caerbannog.core.connections.LinkState
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * M10-10 part 1 (architect ruling 1, 2026-12-03; mockup `Main.dc.html` "Connection panel (profile card)", frames 1 to 4): the profile card draws the one panel line of its link
 * state. Contract: `SavedProfilesList(state, onSelect, connectedName, modifier, links)` with `links` = `ActiveConnection.stateOf(name)` per profile (missing = Disconnected);
 * tag `panelLine:<name>` holds `connectionPanelLine(link)` and replaces "Editing" / "Not connected" when non-null; when null the card is unchanged. Not Encrypted lines are untouched.
 */
@OptIn(ExperimentalTestApi::class)
class ProfilePanelLineUiTest {
    private val prod = ConnectionProfile(name = "prod-eu", host = "rabbit-prod.example.com", virtualHost = "/", username = "svc")
    private val uat = ConnectionProfile(name = "uat-eu", host = "rabbit-uat.example.com", virtualHost = "/", username = "svc")

    private fun DesktopComposeUiTest.show(links: Map<String, LinkState>, selected: String? = null) {
        setContent { SavedProfilesList(ConnectionsState(profiles = listOf(prod, uat), selectedProfileName = selected), {}, null, links = links) }
    }

    private fun DesktopComposeUiTest.line(name: String): String? =
        onAllNodes(hasTestTag("panelLine:$name"), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.config
            ?.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }

    private fun DesktopComposeUiTest.cardHasText(name: String, text: String) =
        onAllNodes(hasText(text).and(hasAnyAncestor(hasTestTag("profileCard:$name"))), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `Token expired shows the bare line Token expired`() = runDesktopComposeUiTest(800, 600) {
        show(mapOf("prod-eu" to LinkState.Failed("prod-eu", "Token expired")))
        assertEquals("Token expired", line("prod-eu"))
        assertFalse(cardHasText("prod-eu", "Not connected"), "the failed line replaces Not connected")
    }

    @Test
    fun `Sign-in refused shows Failed colon Sign-in refused`() = runDesktopComposeUiTest(800, 600) {
        show(mapOf("prod-eu" to LinkState.Failed("prod-eu", "Sign-in refused")))
        assertEquals("Failed: Sign-in refused", line("prod-eu"))
    }

    @Test
    fun `Credentials were refused shows Failed colon with the reason`() = runDesktopComposeUiTest(800, 600) {
        show(mapOf("prod-eu" to LinkState.Failed("prod-eu", "Credentials were refused")))
        assertEquals("Failed: Credentials were refused", line("prod-eu"))
    }

    @Test
    fun `Connected and Disconnected show no panel line and the card keeps Not connected`() = runDesktopComposeUiTest(800, 600) {
        show(mapOf("prod-eu" to LinkState.Connected("prod-eu"), "uat-eu" to LinkState.Disconnected("uat-eu")))
        onAllNodesWithTag("panelLine:prod-eu", useUnmergedTree = true).assertCountEquals(0)
        onAllNodesWithTag("panelLine:uat-eu", useUnmergedTree = true).assertCountEquals(0)
        assertEquals(true, cardHasText("prod-eu", "Not connected"))
        assertEquals(true, cardHasText("uat-eu", "Not connected"))
    }

    @Test
    fun `a profile without a link entry is unchanged`() = runDesktopComposeUiTest(800, 600) {
        show(emptyMap())
        onAllNodesWithTag("panelLine:prod-eu", useUnmergedTree = true).assertCountEquals(0)
        assertEquals(true, cardHasText("prod-eu", "Not connected"))
    }

    @Test
    fun `a selected card with a failed link shows the failed line, not Editing`() = runDesktopComposeUiTest(800, 600) {
        show(mapOf("prod-eu" to LinkState.Failed("prod-eu", "Token expired")), selected = "prod-eu")
        assertEquals("Token expired", line("prod-eu"))
        assertFalse(cardHasText("prod-eu", "Editing"))
    }

    @Test
    fun `a selected card without a failure still says Editing`() = runDesktopComposeUiTest(800, 600) {
        show(mapOf("prod-eu" to LinkState.Connected("prod-eu")), selected = "prod-eu")
        assertEquals(true, cardHasText("prod-eu", "Editing"))
        onAllNodesWithTag("panelLine:prod-eu", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `the card shows no token-shaped text for any link`() = runDesktopComposeUiTest(800, 600) {
        show(mapOf("prod-eu" to LinkState.Failed("prod-eu", "Sign-in refused"), "uat-eu" to LinkState.Failed("uat-eu", "Token expired")))
        for (name in listOf("prod-eu", "uat-eu")) {
            val all = onAllNodes(hasAnyAncestor(hasTestTag("profileCard:$name")), useUnmergedTree = true).fetchSemanticsNodes()
                .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { t -> t.text } }
            assertFalse(all.any { it.contains("eyJ") }, "token shape on the card of $name: $all")
        }
    }
}
