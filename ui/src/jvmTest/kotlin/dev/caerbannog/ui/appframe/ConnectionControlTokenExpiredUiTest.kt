package dev.caerbannog.ui.appframe

import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import dev.caerbannog.core.connections.ChipIcon
import dev.caerbannog.core.connections.ChipState
import dev.caerbannog.core.connections.ConnectionChipState
import dev.caerbannog.core.connections.ConnectionControlEvents
import dev.caerbannog.core.connections.ConnectionControlState
import dev.caerbannog.core.connections.ConnectionRowState
import dev.caerbannog.core.connections.RefreshSectionState
import dev.caerbannog.core.connections.RowAction
import dev.caerbannog.core.streams.RefreshInterval
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * M10-10 part 1 step 2 (test developer): the chip and the popup row of Token expired, Sign-in refused and Credentials were refused, as drawn in
 * `docs/ux/Main.dc.html` section "Token expired and sign-in refused (M10-10)", frames 1 to 4. State in, events out: the states are built by hand (the rule is
 * `connectionControlState`, pinned in core), so this test is red only for what the screen must draw.
 *
 * Contract (new tags, existing ones stay):
 *   "chipReasonPill"       the red reason pill inside the chip (text = `ConnectionChipState.reasonPill`); absent when the state has none
 *   "popupDetail:<name>"   the sentence under the state text of a popup row (text = `ConnectionRowState.detail`); absent when the row has none
 *   "icon:key_off" | "icon:block" | "icon:error"   inside the chip and inside the popup row (Token expired, Sign-in refused, Credentials were refused)
 * The existing "popupRow:<name>", "popupAction:<name>" (Retry, the only action: D-C), "chipNotEncrypted", "popupNotEncrypted:<name>" keep their meaning.
 * The chip accessible label is `ConnectionChipState.accessibleLabel` (core decides it).
 */
@OptIn(ExperimentalTestApi::class)
class ConnectionControlTokenExpiredUiTest {

    private class Recorder : ConnectionControlEvents {
        val events = mutableListOf<String>()
        override fun connect(name: String) { events += "connect:$name" }
        override fun disconnect(name: String) { events += "disconnect:$name" }
        override fun retry(name: String) { events += "retry:$name" }
        override fun setRefreshInterval(interval: RefreshInterval) { events += "interval:${interval.seconds}" }
        override fun refreshNow() { events += "refreshNow" }
        override fun openConnections() { events += "openConnections" }
    }

    private val expiredDetail = "The broker closed the connection because the token expired. Get a new token and update the password in the connection settings, then Retry."
    private val refusedDetail = "The token may have expired or be wrong. Check the token saved as this connection's password in the connection settings."

    private fun failed(reason: String, icon: ChipIcon, pill: String?, label: String, notEncrypted: Boolean = false) = ConnectionChipState(
        ChipState.Failed, icon, "prod-eu", null, null, reason, label, errorBorder = true, notEncrypted = notEncrypted, reasonPill = pill,
    )

    private fun control(chip: ConnectionChipState, row: ConnectionRowState) = ConnectionControlState(
        chip = chip,
        rows = listOf(row),
        emptyText = null,
        refresh = RefreshSectionState(RefreshInterval.Every5, enabled = false, note = "Connect to refresh"),
    )

    private val tokenExpired = control(
        failed("Token expired", ChipIcon.KeyOff, "Token expired", "Connection prod-eu, Token expired. Open connection menu"),
        ConnectionRowState("prod-eu", ChipIcon.KeyOff, "Token expired", RowAction.Retry, current = true, detail = expiredDetail),
    )
    private val tokenExpiredPlain = control(
        failed("Token expired", ChipIcon.KeyOff, "Token expired", "Connection prod-eu, Token expired, Not encrypted. Open connection menu", notEncrypted = true),
        ConnectionRowState("prod-eu", ChipIcon.KeyOff, "Token expired", RowAction.Retry, current = true, detail = expiredDetail, notEncrypted = true),
    )
    private val signInRefused = control(
        failed("Sign-in refused", ChipIcon.Block, "Sign-in refused", "Connection prod-eu, Sign-in refused. Open connection menu"),
        ConnectionRowState("prod-eu", ChipIcon.Block, "Sign-in refused", RowAction.Retry, current = true, detail = refusedDetail),
    )
    private val credentialsRefused = control(
        failed("Credentials were refused", ChipIcon.Error, "Credentials were refused", "Connection prod-eu, Credentials were refused. Open connection menu"),
        ConnectionRowState("prod-eu", ChipIcon.Error, "Failed: Credentials were refused", RowAction.Retry, current = true),
    )
    private val otherFailure = control(
        failed("The broker could not be reached", ChipIcon.Error, null, "Connection prod-eu, Failed. Open connection menu"),
        ConnectionRowState("prod-eu", ChipIcon.Error, "Failed: The broker could not be reached", RowAction.Retry, current = true),
    )

    private fun DesktopComposeUiTest.show(state: ConnectionControlState, recorder: Recorder = Recorder()): Recorder {
        setContent { ConnectionControl(state, recorder) }
        return recorder
    }

    private fun DesktopComposeUiTest.open() {
        onNodeWithTag("connectionChip").performClick()
        waitForIdle()
        onNodeWithTag("connectionPopup").assertExists("the popup must be open")
    }

    private fun DesktopComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().let { n ->
            n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }
                ?: n.children.joinToString(" ") { c -> c.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty() }
        }

    private fun DesktopComposeUiTest.iconIn(container: String, icon: String) =
        onAllNodes(hasTestTag("icon:$icon").and(hasAnyAncestor(hasTestTag(container))), useUnmergedTree = true).fetchSemanticsNodes().size

    // ---- frame 1 ---------------------------------------------------------------------------------------------

    @Test
    fun `the Token expired chip shows the key_off icon and the red pill Token expired, and says it in its accessible label`() = runDesktopComposeUiTest(1280, 400) {
        show(tokenExpired)

        assertEquals("Token expired", text("chipReasonPill"))
        assertEquals(1, iconIn("connectionChip", "key_off"), "icon:key_off inside the chip")
        val described = onNodeWithTag("connectionChip").fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)
        assertEquals(listOf("Connection prod-eu, Token expired. Open connection menu"), described)
        onAllNodesWithTag("chipPill", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `the Token expired popup row says Token expired with the sentence, and offers Retry only`() = runDesktopComposeUiTest(1280, 400) {
        val recorder = show(tokenExpired)
        open()

        assertEquals(1, iconIn("popupRow:prod-eu", "key_off"), "icon:key_off inside the row")
        assertTrue("Token expired" in text("popupRow:prod-eu"), text("popupRow:prod-eu"))
        assertEquals(expiredDetail, text("popupDetail:prod-eu"))
        onAllNodesWithTag("popupAction:prod-eu", useUnmergedTree = true).assertCountEquals(1)
        assertTrue(hasText("Retry").matches(onNodeWithTag("popupAction:prod-eu", useUnmergedTree = true).fetchSemanticsNode()) ||
            text("popupAction:prod-eu") == "Retry", "the one action reads Retry")
        onAllNodesWithTag("connection-popup-migrate3x", useUnmergedTree = true).assertCountEquals(0)
        onNodeWithTag("popupAction:prod-eu").performClick()
        assertEquals(listOf("retry:prod-eu"), recorder.events, "Retry retries; nothing else is offered (D-C)")
    }

    // ---- frame 2 ---------------------------------------------------------------------------------------------

    @Test
    fun `a plain profile with Token expired keeps the Not encrypted marker on the chip and in the row`() = runDesktopComposeUiTest(1280, 400) {
        show(tokenExpiredPlain)
        assertEquals("Token expired", text("chipReasonPill"))
        onNodeWithTag("chipNotEncrypted", useUnmergedTree = true).assertExists("Not encrypted stays on the chip (D9a)")
        open()
        onNodeWithTag("popupNotEncrypted:prod-eu", useUnmergedTree = true).assertExists("Not encrypted stays in the row")
        assertEquals(expiredDetail, text("popupDetail:prod-eu"))
    }

    // ---- frame 3 ---------------------------------------------------------------------------------------------

    @Test
    fun `the Sign-in refused chip and row show the block icon and the token hint, never Token expired`() = runDesktopComposeUiTest(1280, 400) {
        show(signInRefused)
        assertEquals("Sign-in refused", text("chipReasonPill"))
        assertEquals(1, iconIn("connectionChip", "block"))
        open()
        assertEquals(1, iconIn("popupRow:prod-eu", "block"))
        assertEquals(refusedDetail, text("popupDetail:prod-eu"))
        val everything = text("chipReasonPill") + text("popupRow:prod-eu") + text("popupDetail:prod-eu")
        assertTrue("Token expired" !in everything, everything)
    }

    // ---- frame 4 ---------------------------------------------------------------------------------------------

    @Test
    fun `the Credentials were refused chip shows the pill, the row keeps Failed with the reason and no detail`() = runDesktopComposeUiTest(1280, 400) {
        show(credentialsRefused)
        assertEquals("Credentials were refused", text("chipReasonPill"))
        assertEquals(1, iconIn("connectionChip", "error"))
        open()
        assertTrue("Failed: Credentials were refused" in text("popupRow:prod-eu"))
        onAllNodesWithTag("popupDetail:prod-eu", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `a failure without a reason pill keeps the chip as today`() = runDesktopComposeUiTest(1280, 400) {
        show(otherFailure)
        onAllNodesWithTag("chipReasonPill", useUnmergedTree = true).assertCountEquals(0)
        open()
        onAllNodesWithTag("popupDetail:prod-eu", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `a long connection name does not push the reason pill out of the chip`() = runDesktopComposeUiTest(400, 400) {
        val long = "a-rather-long-connection-name-".repeat(5)
        show(tokenExpired.copy(chip = tokenExpired.chip.copy(text = long)))
        val chip = onNodeWithTag("connectionChip").fetchSemanticsNode().boundsInRoot
        val pill = onNodeWithTag("chipReasonPill", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(pill.left >= chip.left && pill.right <= chip.right + 0.5f, "the pill stays inside the chip: chip $chip, pill $pill")
        assertTrue(chip.right <= 400f + 0.5f, "the chip stays inside the window: $chip")
    }
}
