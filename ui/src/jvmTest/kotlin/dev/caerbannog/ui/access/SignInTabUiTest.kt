package dev.caerbannog.ui.access

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import dev.caerbannog.core.access.AccessScreen as Screen
import dev.caerbannog.core.access.AccessTexts
import dev.caerbannog.core.access.PluginLine
import dev.caerbannog.core.access.SecretGuard
import dev.caerbannog.core.access.SignInState
import dev.caerbannog.core.access.SignInTexts
import dev.caerbannog.core.access.VhostRowView
import dev.caerbannog.core.access.VhostsStatus
import dev.caerbannog.core.connections.ConnectionNotes
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * M10-05 part 2 step 2 (test developer): every frame of the Sign-in tab through its stable test tags (mockup `docs/ux/Access.dc.html`, frames `sign-*`). The tab draws
 * the strings of [SignInState] and decides none. RED until `SignInPage` is built (the stub draws nothing).
 *
 * CONTRACT for the senior developer (tags are stable; the mapping to the state is in the brief, "Test tags"):
 * - Selecting the tab: `accessTabSignIn` (label [SignInTexts.TAB], third after `accessTabWhoAmI` and `accessTabPermissions`); the Who am I state of `AccessScreen` only has to let the
 *   tab row show (Loading, Loaded, Locked, Failed keep the tab row; the selected tab draws its own frame from its own state, also when the Who am I state is Locked or Failed).
 * - A frame with data (screen Loaded or Loading): root `signInScreen` (a scrolling column) holding, in this order, the banners (`AccessBanners`), the tab row and `signInContent`
 *   (the dimmed column). Inside `signInContent`, each tag is on the `Text` node itself: `signInHonesty`, `signInStatement`, `signInTokenExplanation`, `signInUser`, `signInTag:<tag>`
 *   (a chip with the tag text, the row is `signInTags`), `signInResolvedLabel`, `signInPermissionsNote`, `signInPluginLine`, `signInPluginDetail`. Vhost rows: `signInVhostsTable` with
 *   `signInVhostRow:<name>` and `signInVhostNote:<name>` (a name that is the hidden marker is keyed `hidden:<index>`, like the Who am I tab); `signInVhostsEmpty`; `signInReadError` for an
 *   unreadable list (message and reason). Loading: `signInLoading` (the loading rows) plus `signInHonesty`, and no user, no plugin line.
 * - Frames without data (NotConnected, Connecting, Locked, Failed): `signInMessage` (`message`), `signInDetail` (`detail`), `signInRetry` (the Failed button, text `action`); no `signInScreen`.
 *   Locked and Failed keep the tab row. No honesty sentence and no plugin line there.
 * - No text of its own: every text under `signInScreen` is a line of `state.toDisplayText()`, except the fixed field labels of the mockup in [FIXED_LABELS] and the tab labels. In the Content
 *   the content is in a `SelectionContainer`, no copy button.
 */
@OptIn(ExperimentalTestApi::class)
class SignInTabUiTest {

    private class Events : SignInEvents {
        val shown = mutableListOf<Boolean>()
        var refreshes = 0
        var retries = 0
        override fun setShown(shown: Boolean) { this.shown += shown }
        override fun refreshNow() { refreshes++ }
        override fun retry() { retries++ }
    }

    private class WhoEvents : AccessEvents {
        override fun setShown(shown: Boolean) = Unit
        override fun refreshNow() = Unit
        override fun retry() = Unit
    }

    private companion object {
        /** The words the mockup draws as labels of fixed fields (frames `sign-*`); they carry no state, like the labels of the Who am I tab. Anything else drawn must come from the state. */
        val FIXED_LABELS = setOf("The connection user", "User", "Management tags", "Virtual hosts", "Virtual host", "Note", "loading...")
        val TAB_LABELS = setOf("Who am I", "Permissions", SignInTexts.TAB)
        val TOKEN_TEXTS = listOf(SignInTexts.TOKEN_STATEMENT, SignInTexts.TOKEN_EXPLANATION, SignInTexts.RESOLVED_LABEL, SignInTexts.PERMISSIONS_NOTE)
    }

    private fun DesktopComposeUiTest.show(
        state: SignInState, events: Events = Events(), who: dev.caerbannog.core.access.AccessState = SignInFixtures.who, fontScale: Float = 1f,
    ): Events {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                AccessScreen(who, null, 10_000L, WhoEvents(), SignInFixtures.control, SignInFixtures.noopControl, signIn = state, signInEvents = events)
            }
        }
        onNodeWithTag("accessTabSignIn").performClick()
        waitForIdle()
        return events
    }

    private fun SemanticsNode.ownText(): String? = config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }

    private fun DesktopComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().let { n ->
            n.ownText() ?: n.children.joinToString(" ") { it.ownText().orEmpty() }
        }

    private fun DesktopComposeUiTest.absent(vararg tags: String) = tags.forEach { onAllNodesWithTag(it, useUnmergedTree = true).assertCountEquals(0) }

    /** Every text of every node of the whole tree (unmerged), for "this sentence is nowhere". */
    private fun DesktopComposeUiTest.allTexts(): List<String> = onAllNodes(androidx.compose.ui.test.isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { root ->
        fun walk(n: SemanticsNode): List<String> = listOfNotNull(n.ownText()) + n.children.flatMap(::walk)
        walk(root)
    }

    /** The distinct non-blank texts of the nodes under `signInScreen`. */
    private fun DesktopComposeUiTest.shownTexts(): Set<String> =
        onAllNodes(hasAnyAncestor(hasTestTag("signInScreen")), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { it.ownText() }.filter { it.isNotBlank() }.toSet()

    private fun lines(state: SignInState): Set<String> = state.toDisplayText().lines().filter { it.isNotBlank() }.toSet()

    /** The lines of the display text, with a vhost line "name note" split into the two nodes that draw it. */
    private fun expected(state: SignInState): Set<String> {
        val vhostLines = state.vhosts.map { listOfNotNull(it.name, it.note).joinToString(" ") }.toSet()
        val parts = state.vhosts.flatMap { listOfNotNull(it.name, it.note) }
        return (lines(state) - vhostLines) + parts
    }

    private fun DesktopComposeUiTest.layout(tag: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
        return results.single()
    }

    // ---------------------------------------------------------------- frames with data: the token user

    @Test
    fun `the token user frame shows the statement, explanation, label, user, tags, vhosts, permissions note and plugin line from the state`() = runDesktopComposeUiTest(1280, 900) {
        val s = SignInFixtures.tokenUser
        show(s)
        onNodeWithTag("signInScreen").assertExists()
        onNodeWithTag("signInContent").assertExists()
        assertEquals(s.honesty, text("signInHonesty"))
        assertEquals(SignInTexts.TOKEN_STATEMENT, text("signInStatement"))
        assertEquals(s.statement, text("signInStatement"))
        assertEquals(s.tokenExplanation, text("signInTokenExplanation"))
        assertEquals(SignInTexts.RESOLVED_LABEL, text("signInResolvedLabel"))
        assertEquals("jdoe", text("signInUser"))
        onNodeWithTag("signInTags").assertExists()
        assertEquals("monitoring", text("signInTag:monitoring"))
        onNodeWithTag("signInVhostsTable").assertExists()
        assertTrue("/orders" in text("signInVhostRow:/orders"))
        assertEquals(AccessTexts.CONNECTION_VHOST_NOTE, text("signInVhostNote:/orders"))
        assertEquals(s.permissionsNote, text("signInPermissionsNote"))
        assertEquals(SignInTexts.PLUGIN_LOADED, text("signInPluginLine"), "a monitoring token user has the plugin line")
        assertEquals(SignInTexts.PLUGIN_LOADED_DETAIL, text("signInPluginDetail"))
        absent("signInMessage", "signInRetry", "accessConnectionBanner", "accessRefusalBanner", "accessReadErrorBanner", "accessNotEncrypted", "signInVhostsEmpty", "signInReadError")
    }

    @Test
    fun `the token user without the node list shows the could not be told line with its reason and still the token texts`() = runDesktopComposeUiTest(1280, 900) {
        val s = SignInFixtures.tokenNoNodes
        show(s)
        assertEquals(SignInTexts.TOKEN_STATEMENT, text("signInStatement"))
        assertEquals(SignInTexts.PLUGIN_UNKNOWN, text("signInPluginLine"))
        assertEquals(SignInTexts.PLUGIN_NOT_READABLE_DETAIL, text("signInPluginDetail"))
        assertEquals(PluginLine.CannotTell(dev.caerbannog.core.access.PluginUnknown.NoTag), s.plugin, "precondition: the fixture is the NoTag state")
    }

    // ---------------------------------------------------------------- frames with data: the internal user

    @Test
    fun `an internal user with the plugin loaded gets the internal statement and no token sentence anywhere`() = runDesktopComposeUiTest(1280, 900) {
        show(SignInFixtures.internalLoaded)
        assertEquals(SignInTexts.INTERNAL_STATEMENT, text("signInStatement"))
        assertEquals(SignInTexts.PLUGIN_LOADED, text("signInPluginLine"))
        assertEquals("This view cannot tell whether the broker uses it.", text("signInPluginDetail"))
        assertEquals("ops-admin", text("signInUser"))
        assertEquals("administrator", text("signInTag:administrator"))
        absent("signInTokenExplanation", "signInResolvedLabel", "signInPermissionsNote")
        val texts = allTexts()
        TOKEN_TEXTS.forEach { sentence -> assertFalse(texts.any { sentence in it }, "a token sentence is drawn for an internal user: $sentence") }
    }

    @Test
    fun `an internal user with the plugin not loaded gets the not loaded line and never says only its own users`() = runDesktopComposeUiTest(1280, 900) {
        show(SignInFixtures.internalNoPlugin)
        assertEquals(SignInTexts.PLUGIN_NOT_LOADED, text("signInPluginLine"))
        assertEquals("This view does not say which sign-in methods the broker uses.", text("signInPluginDetail"))
        assertFalse(allTexts().any { "only its own users" in it }, "the tab must never claim that the broker uses only its own users")
        absent("signInTokenExplanation", "signInResolvedLabel", "signInPermissionsNote")
    }

    @Test
    fun `a node list that is not readable says it could not be told and gives the not readable reason`() = runDesktopComposeUiTest(1280, 900) {
        show(SignInFixtures.internalNotReadable)
        assertEquals(SignInTexts.PLUGIN_UNKNOWN, text("signInPluginLine"))
        assertEquals(SignInTexts.PLUGIN_NOT_READABLE_DETAIL, text("signInPluginDetail"))
    }

    @Test
    fun `a node list that is still starting says it could not be told and gives the starting reason`() = runDesktopComposeUiTest(1280, 900) {
        show(SignInFixtures.internalStarting)
        assertEquals(SignInTexts.PLUGIN_UNKNOWN, text("signInPluginLine"))
        assertEquals(SignInTexts.PLUGIN_STARTING_DETAIL, text("signInPluginDetail"))
    }

    // ---------------------------------------------------------------- the virtual hosts

    @Test
    fun `an empty virtual host list says so and an unreadable one shows the error and the reason, the user stays`() = runDesktopComposeUiTest(1280, 900) {
        val empty = SignInFixtures.tokenUser.copy(vhostsStatus = VhostsStatus.Empty, vhosts = emptyList(), vhostsMessage = AccessTexts.NO_VHOSTS)
        show(empty)
        assertEquals(AccessTexts.NO_VHOSTS, text("signInVhostsEmpty"))
        absent("signInVhostsTable", "signInReadError")
        onNodeWithTag("signInUser").assertExists()
    }

    @Test
    fun `an unreadable virtual host list shows the message and the mapped reason under signInReadError and keeps the user`() = runDesktopComposeUiTest(1280, 900) {
        val bad = SignInFixtures.internalLoaded.copy(vhostsStatus = VhostsStatus.Unreadable, vhosts = emptyList(), vhostsMessage = AccessTexts.VHOSTS_ERROR, vhostsReason = "HTTP 500")
        show(bad)
        val said = text("signInReadError")
        assertTrue(AccessTexts.VHOSTS_ERROR in said, "read error text was: $said")
        assertTrue("HTTP 500" in said, "read error text was: $said")
        absent("signInVhostsTable", "signInVhostsEmpty")
        onNodeWithTag("signInUser").assertExists()
    }

    @Test
    fun `two hidden virtual host names are both drawn, each with its own row tag`() = runDesktopComposeUiTest(1280, 900) {
        show(SignInFixtures.internalLoaded.copy(vhosts = listOf(VhostRowView(SecretGuard.HIDDEN, null), VhostRowView(SecretGuard.HIDDEN, "x"))))
        onNodeWithTag("signInVhostRow:hidden:0").assertExists()
        onNodeWithTag("signInVhostRow:hidden:1").assertExists()
        assertEquals("x", text("signInVhostNote:hidden:1"))
    }

    // ---------------------------------------------------------------- loading, error, locked, not connected

    @Test
    fun `loading draws the honesty sentence and loading rows, no user and no plugin line, never a blank page`() = runDesktopComposeUiTest(1280, 900) {
        val s = SignInFixtures.loading
        show(s)
        onNodeWithTag("signInScreen").assertExists()
        assertEquals(s.honesty, text("signInHonesty"))
        assertTrue(SignInTexts.LOADING in text("signInLoading"), "loading text was: ${text("signInLoading")}")
        absent("signInUser", "signInPluginLine", "signInStatement", "signInRetry")
    }

    @Test
    fun `error shows the message, the broker text and a Retry that sends retry, keeps the tab row, no honesty and no plugin line`() = runDesktopComposeUiTest(1280, 900) {
        val s = SignInFixtures.error
        val e = show(s)
        assertEquals(SignInTexts.ERROR, text("signInMessage"))
        assertEquals(s.detail, text("signInDetail"))
        onNodeWithTag("accessTabSignIn").assertExists()
        absent("signInScreen", "signInHonesty", "signInPluginLine", "signInUser")
        onNodeWithTag("signInRetry").performClick()
        assertEquals(1, e.retries)
    }

    @Test
    fun `locked shows the lock title and detail, keeps the tab row, no honesty sentence, no plugin line and no Retry`() = runDesktopComposeUiTest(1280, 900) {
        show(SignInFixtures.locked)
        assertEquals(AccessTexts.LOCKED_TITLE, text("signInMessage"))
        assertEquals(AccessTexts.LOCKED_DETAIL, text("signInDetail"))
        onNodeWithTag("accessTabSignIn").assertExists()
        absent("signInScreen", "signInHonesty", "signInPluginLine", "signInRetry")
    }

    @Test
    fun `not connected and connecting show their one message and nothing else`() = runDesktopComposeUiTest(1280, 900) {
        show(SignInState())
        assertEquals(AccessTexts.NOT_CONNECTED, text("signInMessage"))
        absent("signInScreen", "signInHonesty", "signInPluginLine", "signInRetry")
    }

    @Test
    fun `the Sign-in frame is drawn also when the Who am I state is locked, failed or loading (each tab draws its own state)`() {
        listOf(
            dev.caerbannog.core.access.AccessState(screen = Screen.Locked, message = AccessTexts.LOCKED_TITLE, detail = AccessTexts.LOCKED_DETAIL),
            dev.caerbannog.core.access.AccessState(screen = Screen.Failed("HTTP 500"), message = "x", detail = "y", action = AccessTexts.RETRY),
            dev.caerbannog.core.access.AccessState(screen = Screen.Loading, message = AccessTexts.LOADING),
        ).forEach { who ->
            runDesktopComposeUiTest(1280, 900) {
                show(SignInFixtures.tokenUser, who = who)
                onNodeWithTag("signInScreen").assertExists()
                assertEquals(SignInTexts.TOKEN_STATEMENT, text("signInStatement"), "Who am I state: ${who.screen}")
                absent("accessMessage", "accessUser")
            }
        }
    }

    // ---------------------------------------------------------------- banners (shared with the other tabs)

    @Test
    fun `a stale frame keeps the content and the tags, dims it under signInContent and shows the connection banner with Retry`() = runDesktopComposeUiTest(1280, 900) {
        val e = show(SignInFixtures.stale)
        onNodeWithTag("signInContent").assertExists()
        assertEquals("monitoring", text("signInTag:monitoring"))
        assertEquals(SignInTexts.TOKEN_STATEMENT, text("signInStatement"))
        assertTrue(SignInFixtures.LOST in text("accessConnectionBanner"), text("accessConnectionBanner"))
        onNodeWithText(AccessTexts.RETRY).performClick()
        assertEquals(1, e.retries)
        onNodeWithTag("refreshIcon").assertIsNotEnabled()
    }

    @Test
    fun `a refusal banner and a read-error banner reuse the tags of the other tabs and each Retry calls retry once`() = runDesktopComposeUiTest(1280, 900) {
        val refused = SignInFixtures.tokenUser.copy(stale = true, refusalBanner = SignInFixtures.REFUSED, action = AccessTexts.RETRY)
        val e = show(refused)
        assertTrue(SignInFixtures.REFUSED in text("accessRefusalBanner"), text("accessRefusalBanner"))
        absent("accessConnectionBanner", "accessReadErrorBanner")
        onNodeWithText(AccessTexts.RETRY).performClick()
        assertEquals(1, e.retries)
    }

    @Test
    fun `a read-error banner shows its text with the last-read note and Retry calls retry once`() = runDesktopComposeUiTest(1280, 900) {
        val bad = SignInFixtures.tokenUser.copy(stale = true, readErrorBanner = SignInFixtures.READ_ERROR, action = AccessTexts.RETRY)
        val e = show(bad)
        val said = text("accessReadErrorBanner")
        assertTrue(SignInFixtures.READ_ERROR in said && AccessTexts.CONNECTION_LOST_DETAIL in said, "banner text was: $said")
        absent("accessConnectionBanner", "accessRefusalBanner")
        onNodeWithText(AccessTexts.RETRY).performClick()
        assertEquals(1, e.retries)
    }

    @Test
    fun `a plain profile shows the Not encrypted banner, the sign-in frame is still complete`() = runDesktopComposeUiTest(1280, 900) {
        show(SignInFixtures.plain)
        assertTrue(ConnectionNotes.NOT_ENCRYPTED in text("accessNotEncrypted"), text("accessNotEncrypted"))
        assertEquals(SignInTexts.INTERNAL_STATEMENT, text("signInStatement"))
        assertEquals(SignInTexts.PLUGIN_LOADED, text("signInPluginLine"))
    }

    // ---------------------------------------------------------------- the tab draws no text of its own, and what is shown is what is copied

    @Test
    fun `for a loaded token state and a loaded internal state the texts under signInScreen are exactly the lines of the display text, and the secret is nowhere`() {
        val jwt = SignInFixtures.FAKE_JWT
        listOf(
            dev.caerbannog.core.access.SignInPresenter.present(
                dev.caerbannog.core.access.WhoAmI(jwt.substring(10, 40), listOf("monitoring"), isInternalUser = false),
                dev.caerbannog.core.access.AccessResult.Loaded(listOf("/orders", "/v-" + jwt.substring(30, 60))),
                dev.caerbannog.core.access.AccessResult.Loaded(dev.caerbannog.core.access.OAuthPlugin.Loaded), home = null, heldSecret = jwt,
            ),
            dev.caerbannog.core.access.SignInPresenter.present(
                dev.caerbannog.core.access.WhoAmI("ops-admin", listOf("administrator", "monitoring", "t-" + jwt.substring(5, 25)), isInternalUser = true),
                dev.caerbannog.core.access.AccessResult.Loaded(listOf("/orders", "/billing")),
                dev.caerbannog.core.access.AccessResult.Loaded(dev.caerbannog.core.access.OAuthPlugin.NotLoaded), home = null, heldSecret = jwt,
            ),
        ).forEach { state ->
            runDesktopComposeUiTest(1280, 900) {
                show(state)
                val shown = shownTexts() - TAB_LABELS - FIXED_LABELS
                assertEquals(expected(state), shown, "copy equals shown: the tab draws what its state says, nothing more and nothing less")
                val all = allTexts()
                (0..jwt.length - 7).forEach { from ->
                    val window = jwt.substring(from, from + 7)
                    assertFalse(all.any { window in it }, "a window of the secret is drawn: $window")
                }
            }
        }
    }

    @Test
    fun `every frame with data draws only texts of its state, the fixed field labels and the tab labels`() {
        SignInFixtures.frames.filterValues { it.screen is dev.caerbannog.core.access.SignInScreen.Loaded || it.screen is dev.caerbannog.core.access.SignInScreen.Loading }
            .filterKeys { it != "sign-stale" && it != "sign-plain" }
            .forEach { (name, state) ->
                runDesktopComposeUiTest(1280, 900) {
                    show(state)
                    val extra = shownTexts() - TAB_LABELS - FIXED_LABELS - expected(state)
                    assertTrue(extra.isEmpty(), "$name draws text that is not in its state: $extra")
                }
            }
    }

    // ---------------------------------------------------------------- narrow window and big font (as M10-04h)

    private fun DesktopComposeUiTest.assertReadable(state: SignInState) {
        onNodeWithTag("accessTabSignIn").assertExists()
        assertEquals(1, layout("accessTabSignIn").lineCount, "the tab label must stay on one line")
        listOf("signInHonesty", "signInStatement", "signInPluginLine", "signInPluginDetail").filter { onAllNodesWithTag(it, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }.forEach { tag ->
            val result = layout(tag)
            val text = result.layoutInput.text.text
            assertTrue(!result.didOverflowWidth, "$tag: the text is wider than its box")
            (0 until result.lineCount - 1).forEach { line ->
                val end = result.getLineEnd(line)
                assertTrue(end in 1 until text.length && (text[end - 1].isWhitespace() || text[end].isWhitespace() || text[end - 1] == '-'), "$tag: a word was broken mid-way at $end of '$text'")
            }
        }
        assertEquals(state.pluginText, text("signInPluginLine"))
    }

    @Test
    fun `at 900 dp and font scale 1_5 the token frame keeps the tab row and the plugin line readable with no per-letter breaks`() = runDesktopComposeUiTest(900, 1600) {
        show(SignInFixtures.tokenUser, fontScale = 1.5f)
        assertReadable(SignInFixtures.tokenUser)
        onNodeWithTag("signInUser").assertExists()
    }

    @Test
    fun `at 900 dp and font scale 1_5 the internal frame without the plugin keeps the tab row and the plugin line readable with no per-letter breaks`() = runDesktopComposeUiTest(900, 1600) {
        show(SignInFixtures.internalNoPlugin, fontScale = 1.5f)
        assertReadable(SignInFixtures.internalNoPlugin)
    }
}
