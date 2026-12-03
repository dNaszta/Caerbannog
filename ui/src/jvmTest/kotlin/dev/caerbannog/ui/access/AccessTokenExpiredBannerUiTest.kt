package dev.caerbannog.ui.access

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import dev.caerbannog.core.access.AccessScreen as Screen
import dev.caerbannog.core.access.AccessState
import dev.caerbannog.core.access.AccessTexts
import dev.caerbannog.core.access.VhostRowView
import dev.caerbannog.core.access.VhostsStatus
import dev.caerbannog.core.connections.ChipIcon
import dev.caerbannog.core.connections.ChipState
import dev.caerbannog.core.connections.ConnectionChipState
import dev.caerbannog.core.connections.ConnectionControlEvents
import dev.caerbannog.core.connections.ConnectionControlState
import dev.caerbannog.core.connections.RefreshSectionState
import dev.caerbannog.core.streams.RefreshInterval
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * M10-10 part 1 step 2 (test developer): the stale banner of a token expiry on the Access screen (mockup `Main.dc.html` frame 5, `Access.dc.html` P12). The state carries the
 * banner text (core decides it, see `AccessTokenExpiredTest`); the screen draws it in the existing "accessConnectionBanner" with the Retry action, keeps the data
 * dimmed and stops refresh. Access.dc.html P12: the bold sentence, then "Get a new token and update the password in the connection settings, then Retry." The text of the state is a
 * whole sentence ending in a full stop, so the screen must not add a second one (today it draws "$banner. The data below is the last that was read." for "Connection lost").
 */
@OptIn(ExperimentalTestApi::class)
class AccessTokenExpiredBannerUiTest {
    private class Events : AccessEvents {
        var retries = 0
        var refreshes = 0
        override fun setShown(shown: Boolean) = Unit
        override fun refreshNow() { refreshes++ }
        override fun retry() { retries++ }
    }

    private val noop = object : ConnectionControlEvents {
        override fun connect(name: String) = Unit
        override fun disconnect(name: String) = Unit
        override fun retry(name: String) = Unit
        override fun setRefreshInterval(interval: RefreshInterval) = Unit
        override fun refreshNow() = Unit
        override fun openConnections() = Unit
    }

    private val control = ConnectionControlState(
        chip = ConnectionChipState(ChipState.NoConnection, ChipIcon.LinkOff, "No connection", null, null, null, "No connection. Open connection menu", false),
        rows = emptyList(),
        emptyText = null,
        refresh = RefreshSectionState(RefreshInterval.Every5, enabled = false, note = "Connect to refresh"),
    )

    private val banner = "The broker closed the connection because the token expired."

    private val stale = AccessState(
        screen = Screen.Loaded,
        message = null,
        readOnlyNote = AccessTexts.READ_ONLY_NOTE,
        user = "alice",
        tags = listOf("monitoring"),
        vhostsStatus = VhostsStatus.Listed,
        vhosts = listOf(VhostRowView("/", AccessTexts.CONNECTION_VHOST_NOTE)),
        stale = true,
        connectionBanner = banner,
        action = AccessTexts.RETRY,
    )

    private fun DesktopComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().let { n ->
            n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }
                ?: n.children.joinToString(" ") { c -> c.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty() }
        }

    @Test
    fun `the Token expired banner shows the whole sentence once, with the last-data line, Retry, the data dimmed and refresh off`() = runDesktopComposeUiTest(1280, 800) {
        val events = Events()
        setContent { AccessScreen(stale, null, 10_000L, events, control, noop) }

        val shown = text("accessConnectionBanner")
        assertTrue(shown.contains("The broker closed the connection because the token expired."), shown)
        assertTrue(shown.contains("Get a new token and update the password in the connection settings, then Retry."), shown)
        assertFalse(shown.contains(".."), "no doubled full stop: $shown")
        onNodeWithTag("accessUser").assertExists("the last data stays")
        onNodeWithTag("refreshIcon").assertIsNotEnabled()
        onNodeWithTag("accessConnectionBanner", useUnmergedTree = true).assertExists()
        assertEquals(0, events.refreshes)
    }
}
