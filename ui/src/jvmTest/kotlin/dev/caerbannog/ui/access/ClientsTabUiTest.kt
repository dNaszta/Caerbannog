package dev.caerbannog.ui.access

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import dev.caerbannog.core.access.AccessTexts
import dev.caerbannog.core.access.ClientsMode
import dev.caerbannog.core.access.ClientsState
import dev.caerbannog.core.access.ClientsTexts
import dev.caerbannog.core.access.PublishersView
import dev.caerbannog.core.access.SecretGuard
import dev.caerbannog.core.connections.ConnectionNotes
import dev.caerbannog.core.streams.StreamClientsTexts
import org.junit.jupiter.api.Test
import java.lang.reflect.Modifier
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * M10-06 part B step 2 (test developer): the Clients tab through its stable test tags (mockup `docs/ux/Access.dc.html`, frames `cl-users`, `cl-queue`, `cl-queue-unknown`, `cl-mgmt`, `cl-filter`,
 * `cl-paging`, `cl-empty`, `cl-locked`, `layout-narrow`). The tab draws the strings of [ClientsState] and decides none. RED until `ClientsPage` is built (today a stub that draws nothing, and the
 * tab row has no Clients entry).
 *
 * CONTRACT for the senior developer (tags are stable):
 * - Tab: `accessTabClients`, label [ClientsTexts.TAB], fourth after `accessTabSignIn`. Selecting it reports `clientsEvents.setShown(true)`; leaving the tab or the screen reports `false` (D3). The
 *   refresh icon (`refreshIcon`) calls `clientsEvents.refreshNow()` and is enabled only when the state is Loaded with no banner (as on the other tabs).
 * - Frames without data: NotConnected and Connecting draw `clientsMessage` only (no tab row, as Sign-in). Locked, Failed and Empty keep the tab row; each draws `clientsMessage` (`message`) and
 *   `clientsDetail` (`detail`); Failed also `clientsRetry` (text `action`, click calls `retry()`). Empty keeps the banners, `accessReadOnlyNote` and `clientsVisibilityNotice` but draws NO mode switch and NO filter (mockup `cl-empty`).
 * - Frame with data (Loaded, Loading): root `clientsScreen` holding, in this order, the banners (`AccessBanners`: `accessConnectionBanner`, `accessRefusalBanner`, `accessReadErrorBanner`,
 *   `accessNotEncrypted`, with their own Retry), the tab row, `accessReadOnlyNote`, `clientsVisibilityNotice`, the mode switch (`clientsModeUsers` "By user", `clientsModeQueue`
 *   "One queue or stream"), the filter field (`clientsFilter`, the text field node itself, shows `state.userFilter`, typing calls `setUserFilter(all text)`) and `clientsContent` (dimmed while stale).
 *   Texts (each tag on the Text node): `clientsTotal`, `clientsReading`, `clientsSharedNameNotice`, `clientsHiddenNotice`, `clientsReadCutNotice`, `clientsConsumersCutNotice`.
 *   Loading: `clientsLoading` and the loading rows, no list.
 * - By user: `clientsUserList` is a LAZY list (a `LazyColumn`; the scroll sits where the content overflows, CLAUDE.md pitfall) with `clientsScrollbar` (a `VerticalScrollbar`) beside it. Row
 *   `clientsUserRow:<key>` (key = the user; a user that is the hidden marker is keyed `hidden:<index>`), clicking it calls `toggleUser(user)`; inside: `clientsUserName:<key>`,
 *   `clientsUserConnections:<key>`, `clientsUserChannels:<key>`, `clientsUserConsumers:<key>` (the number as text). An expanded group is followed by `clientsConnectionRow:<name>` (name = the broker's
 *   `ip:port -> ip:port`; click calls `openConnection(name)`) with `clientsConnectionLabel:<name>` (`label`) and `clientsConnectionClient:<name>` (`client`); an opened one has
 *   `clientsDetailValue:<label>` for each [dev.caerbannog.core.access.DetailLine] (the value), nothing else of the connection's client data.
 * - Mode: `clientsModeQueue` opens the picker `clientsQueuePicker` with `clientsQueueOption:<vhost>:<name>` per [ClientsQueueOption] given to `AccessScreen`; clicking one calls
 *   `chooseQueue(vhost, name)`. `clientsModeUsers` calls `showUsers()`.
 * - Queue (state.queue set): `clientsQueue` (a text holding the virtual host and the name), per consumer `clientsConsumerRow:<tag>` with `clientsConsumerUser:<tag>`,
 *   `clientsConsumerConnection:<tag>`, `clientsConsumerChannel:<tag>`, `clientsConsumerStatus:<tag>` (the `status` text); publishers: `clientsPublishersLoading`; `clientsPublishersNote` (Told) with
 *   `clientsPublisherRow:<index>` and `clientsPublisherUser:<index>`, `clientsPublisherExchange:<index>`, `clientsPublisherRoutes:<index>`; `clientsPublishersCut` (cutNote);
 *   `clientsPublishersUnknown` (the unknown text, no rows). No text says a user publishes to the queue itself.
 * - No text of its own: every text drawn under `clientsScreen` is a part of `state.toDisplayText()` or one of the fixed labels of the mockup ([FIXED_LABELS]) or a tab label.
 * - No control that closes a connection or a channel, or gets, consumes, acknowledges, rejects, requeues or purges a queue message: no such text, and [ClientsEvents] has only the methods listed here.
 */
@OptIn(ExperimentalTestApi::class)
class ClientsTabUiTest {

    private class Events : ClientsEvents {
        val shown = mutableListOf<Boolean>()
        val calls = mutableListOf<String>()
        override fun setShown(shown: Boolean) { this.shown += shown }
        override fun refreshNow() { calls += "refresh" }
        override fun retry() { calls += "retry" }
        override fun setUserFilter(text: String) { calls += "filter:$text" }
        override fun toggleUser(user: String) { calls += "toggle:$user" }
        override fun openConnection(name: String?) { calls += "open:$name" }
        override fun chooseQueue(vhost: String, queue: String) { calls += "queue:$vhost:$queue" }
        override fun chooseStream(vhost: String, stream: String) { calls += "stream:$vhost:$stream" }
        override fun showUsers() { calls += "users" }
        override fun queueModeChosen() { calls += "queueMode" }
    }

    private class WhoEvents : AccessEvents {
        override fun setShown(shown: Boolean) = Unit
        override fun refreshNow() = Unit
        override fun retry() = Unit
    }

    private companion object {
        /** The words the mockup draws as labels of fixed fields (frames `cl-*`); they carry no state. */
        val FIXED_LABELS = setOf(
            "By user", "One queue or stream", "Filter by user", "User", "Connections", "Channels", "Consumers", "Connection name", "Peer", "Node", "Protocol", "State", "Connected", "Client", "TLS", "Auth",
            "Consumer tag", "Connection", "Channel", "Active", "Publishers", "Publishes to", "Which routes to", "Virtual host", "Queue", "loading...", "exchange", "queue",
        )
        val TAB_LABELS = setOf("Who am I", "Permissions", "Sign-in", ClientsTexts.TAB)
        /** The "Connected" cell: an age computed from the clock, not a line of the state ([dev.caerbannog.core.access.ConnectedAge]). */
        val AGO = Regex("\\d+ (s|min|h|days?) ago")
        val FORBIDDEN = Regex("close|disconnect|stop|delete|purge|acknowledge|\\back\\b|reject|requeue|get message|consume message|kill", RegexOption.IGNORE_CASE)
    }

    private fun DesktopComposeUiTest.show(
        state: ClientsState, events: Events = Events(), fontScale: Float = 1f, queues: List<ClientsQueueOption> = ClientsFixtures.queues, openTab: Boolean = true,
    ): Events {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                AccessScreen(
                    SignInFixtures.who, null, ClientsFixtures.NOW, WhoEvents(), SignInFixtures.control, SignInFixtures.noopControl,
                    clients = state, clientsEvents = events, clientsQueues = queues,
                )
            }
        }
        if (openTab) onNodeWithTag("accessTabClients").performClick()
        waitForIdle()
        return events
    }

    private fun SemanticsNode.ownText(): String? = config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }

    private fun DesktopComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().let { n -> n.ownText() ?: n.children.joinToString(" ") { it.ownText().orEmpty() } }

    private fun DesktopComposeUiTest.absent(vararg tags: String) = tags.forEach { onAllNodesWithTag(it, useUnmergedTree = true).assertCountEquals(0) }

    private fun DesktopComposeUiTest.present(vararg tags: String) = tags.forEach { onNodeWithTag(it, useUnmergedTree = true).assertExists("no node with tag $it") }

    /** The reused banners draw "<banner text>. <AccessTexts.CONNECTION_LOST_DETAIL>" (or the refusal / read-error text followed by it): the state holds the banner text, the screen appends the detail. */
    private fun isBannerDetail(text: String, state: ClientsState): Boolean =
        listOfNotNull(state.connectionBanner, state.refusalBanner, state.readErrorBanner).any { text.startsWith(it) && text.endsWith(AccessTexts.CONNECTION_LOST_DETAIL) }

    private fun DesktopComposeUiTest.countWithPrefix(prefix: String): Int =
        onAllNodes(SemanticsMatcher("tag starts with $prefix") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun DesktopComposeUiTest.shownTexts(): Set<String> =
        onAllNodes(hasAnyAncestor(hasTestTag("clientsScreen")), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { it.ownText() }.filter { it.isNotBlank() }.toSet()

    private fun DesktopComposeUiTest.allTexts(): List<String> = onAllNodes(androidx.compose.ui.test.isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { root ->
        fun walk(n: SemanticsNode): List<String> = listOfNotNull(n.ownText()) + n.children.flatMap(::walk)
        walk(root)
    }

    // ---------------------------------------------------------------- the tab and D3

    @Test
    fun `the Clients tab is the fourth tab, selecting it reports shown, switching away reports not shown`() = runDesktopComposeUiTest(1280, 900) {
        val events = show(ClientsFixtures.users)
        present("accessTabClients", "clientsScreen")
        assertEquals(ClientsTexts.TAB, text("accessTabClients"))
        assertEquals(listOf(true), events.shown)
        onNodeWithTag("accessTabWhoAmI").performClick()
        waitForIdle()
        assertEquals(listOf(true, false), events.shown, "leaving the tab reports not shown (D3)")
        absent("clientsScreen")
    }

    @Test
    fun `the refresh icon refreshes the Clients tab when data is on screen and is off with a banner`() = runDesktopComposeUiTest(1280, 900) {
        val events = show(ClientsFixtures.users)
        onNodeWithTag("refreshIcon").assertIsEnabled().performClick()
        assertEquals(listOf("refresh"), events.calls)
    }

    @Test
    fun `no refresh while a banner offers its own retry`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.stale)
        onNodeWithTag("refreshIcon").assertIsNotEnabled()
    }

    // ---------------------------------------------------------------- by user

    @Test
    fun `the by-user frame shows the total, the shared-name notice and one row per user with the counts`() = runDesktopComposeUiTest(1280, 900) {
        val s = ClientsFixtures.users
        show(s)
        present("clientsScreen", "accessReadOnlyNote", "clientsContent", "clientsUserList", "clientsFilter", "clientsModeUsers", "clientsModeQueue")
        assertEquals(s.totalLine, text("clientsTotal"))
        assertEquals(s.sharedNameNotice, text("clientsSharedNameNotice"))
        for (g in s.groups) {
            assertEquals(g.user, text("clientsUserName:${g.user}"))
            assertEquals(ClientsTexts.grouped(g.connections), text("clientsUserConnections:${g.user}"))
            assertEquals(ClientsTexts.grouped(g.channels), text("clientsUserChannels:${g.user}"))
            assertEquals(ClientsTexts.grouped(g.consumers), text("clientsUserConsumers:${g.user}"))
        }
        absent("clientsMessage", "clientsLoading", "clientsReading", "clientsVisibilityNotice", "clientsHiddenNotice", "clientsReadCutNotice", "clientsConsumersCutNotice", "clientsQueue")
    }

    @Test
    fun `the counts of a user row read with thousands separators, as in the mockup`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.bigUser)
        assertEquals("1,236", text("clientsUserChannels:svc-orders"))
        assertEquals("2,300", text("clientsUserConnections:svc-orders"))
        assertEquals("398", text("clientsUserConsumers:svc-orders"))
    }

    @Test
    fun `clicking a user row expands or collapses it through the events`() = runDesktopComposeUiTest(1280, 900) {
        val events = show(ClientsFixtures.users)
        onNodeWithTag("clientsUserRow:svc-billing", useUnmergedTree = true).performClick()
        assertEquals(listOf("toggle:svc-billing"), events.calls)
    }

    @Test
    fun `an expanded group shows its connections with the name, a hidden name as hidden and a missing name as no name`() = runDesktopComposeUiTest(1280, 900) {
        val s = ClientsFixtures.usersExpanded
        show(s)
        assertEquals("billing-worker-1", text("clientsConnectionLabel:${ClientsFixtures.billing1.name}"))
        assertEquals(SecretGuard.HIDDEN, text("clientsConnectionLabel:${ClientsFixtures.billingHidden.name}"))
        assertEquals(ClientsTexts.NO_NAME, text("clientsConnectionLabel:${ClientsFixtures.billingNoName.name}"))
        assertEquals("Java client 5.20 (Linux)", text("clientsConnectionClient:${ClientsFixtures.billing1.name}"))
        assertEquals(ClientsTexts.UNKNOWN_CLIENT, text("clientsConnectionClient:${ClientsFixtures.billingNoName.name}"))
        assertEquals("2 days ago", text("clientsConnectionConnected:${ClientsFixtures.billing1.name}"))
        assertEquals("3 h ago", text("clientsConnectionConnected:${ClientsFixtures.billingHidden.name}"))
        assertEquals("", text("clientsConnectionConnected:${ClientsFixtures.billingNoName.name}"), "no connection time: an empty cell, no invented age")
        assertEquals(s.hiddenNotice, text("clientsHiddenNotice"))
        assertEquals(0, countWithPrefix("clientsConnectionRow:svc-orders"), "a collapsed group shows no connection")
    }

    @Test
    fun `clicking a connection opens its details, which are the four allow-listed properties and nothing else`() = runDesktopComposeUiTest(1280, 900) {
        val events = show(ClientsFixtures.usersExpanded)
        onNodeWithTag("clientsConnectionRow:${ClientsFixtures.billing1.name}", useUnmergedTree = true).performClick()
        assertEquals(listOf("open:${ClientsFixtures.billing1.name}"), events.calls)
        runDesktopComposeUiTest(1280, 900) {
            show(ClientsFixtures.usersOpened)
            assertEquals(listOf("Java client", "5.20", "Linux", "billing-worker-1"), listOf("product", "version", "platform", "connection_name").map { text("clientsDetailValue:$it") })
            assertEquals(4, countWithPrefix("clientsDetailValue:"))
        }
    }

    @Test
    fun `the filter field shows the state's filter, typing reports the whole text, and the filtered list is what the state holds`() = runDesktopComposeUiTest(1280, 900) {
        val events = show(ClientsFixtures.filtered)
        assertEquals("svc-bill", onNodeWithTag("clientsFilter").fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        onNodeWithTag("clientsFilter").performTextInput("ing")
        assertEquals(listOf("filter:svc-billing"), events.calls)
        assertEquals(ClientsFixtures.filtered.groups.size, countWithPrefix("clientsUserRow:"))
    }

    // ---------------------------------------------------------------- notices, paging, cut

    @Test
    fun `the reading line shows while pages arrive and the list stays on screen`() = runDesktopComposeUiTest(1280, 900) {
        val s = ClientsFixtures.reading
        show(s)
        assertEquals(s.readingLine, text("clientsReading"))
        assertEquals(s.totalLine, text("clientsTotal"))
        present("clientsUserList")
    }

    @Test
    fun `the cut notices and the hidden notice are shown as the state says`() = runDesktopComposeUiTest(1280, 900) {
        val s = ClientsFixtures.cut
        show(s)
        assertEquals(s.readCutNotice, text("clientsReadCutNotice"))
        assertEquals(s.consumersCutNotice, text("clientsConsumersCutNotice"))
        assertEquals(s.hiddenNotice, text("clientsHiddenNotice"))
    }

    @Test
    fun `the management notice is the fixed one of S3b, also on an empty list`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.management)
        assertEquals(StreamClientsTexts.OWN_CONNECTIONS_NOTICE, text("clientsVisibilityNotice"))
        runDesktopComposeUiTest(1280, 900) {
            show(ClientsFixtures.emptyManagement)
            assertEquals(StreamClientsTexts.OWN_CONNECTIONS_NOTICE, text("clientsVisibilityNotice"))
            assertEquals(ClientsTexts.EMPTY, text("clientsMessage"))
        }
    }

    // ---------------------------------------------------------------- frames without a list

    @Test
    fun `the empty frame says nothing is connected, is not an error, and keeps the tab row and the read-only note`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.empty)
        assertEquals(ClientsTexts.EMPTY, text("clientsMessage"))
        assertEquals(ClientsTexts.EMPTY_DETAIL, text("clientsDetail"))
        present("accessTabClients", "accessReadOnlyNote")
        absent("clientsRetry", "clientsUserList", "accessReadErrorBanner", "accessRefusalBanner", "accessConnectionBanner", "clientsModeUsers", "clientsModeQueue", "clientsFilter")
    }

    @Test
    fun `an empty list for a management user keeps the notice and still draws no mode switch and no filter`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.emptyManagement)
        assertEquals(StreamClientsTexts.OWN_CONNECTIONS_NOTICE, text("clientsVisibilityNotice"))
        absent("clientsModeUsers", "clientsModeQueue", "clientsFilter")
    }

    @Test
    fun `the locked frame shows the lock text and keeps the tab row`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.locked)
        assertEquals(ClientsTexts.LOCKED_TITLE, text("clientsMessage"))
        assertEquals(ClientsTexts.LOCKED_DETAIL, text("clientsDetail"))
        present("accessTabClients", "accessTabWhoAmI")
        absent("clientsUserList", "clientsRetry", "clientsFilter")
    }

    @Test
    fun `the failed frame shows the broker text and a retry that calls the event`() = runDesktopComposeUiTest(1280, 900) {
        val events = show(ClientsFixtures.failed)
        assertEquals(ClientsTexts.READ_ERROR, text("clientsMessage"))
        assertEquals(AccessTexts.brokerText("HTTP 500"), text("clientsDetail"))
        assertEquals(AccessTexts.RETRY, text("clientsRetry"))
        onNodeWithTag("clientsRetry").performClick()
        assertEquals(listOf("retry"), events.calls)
    }

    @Test
    fun `not connected draws only its message, loading draws the loading rows and no list`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.notConnected)
        assertEquals(AccessTexts.NOT_CONNECTED, text("clientsMessage"))
        absent("clientsScreen", "clientsUserList")
        runDesktopComposeUiTest(1280, 900) {
            show(ClientsFixtures.loading)
            present("clientsScreen", "clientsLoading", "accessReadOnlyNote")
            absent("clientsUserList", "clientsMessage")
            assertTrue(text("clientsLoading").isNotBlank(), "the loading frame says what is read")
        }
    }

    // ---------------------------------------------------------------- banners (reused from M10-05)

    @Test
    fun `a lost connection is the connection banner with its retry, and the data stays dimmed`() = runDesktopComposeUiTest(1280, 900) {
        val events = show(ClientsFixtures.stale)
        present("accessConnectionBanner", "clientsContent", "clientsUserList")
        assertTrue(ClientsFixtures.LOST in text("accessConnectionBanner"), text("accessConnectionBanner"))
        absent("accessRefusalBanner", "accessReadErrorBanner")
        onNodeWithTag("accessConnectionBanner", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(events.calls.isEmpty())
    }

    @Test
    fun `a refused sign-in is the refusal banner and a read error is the read-error banner, the last data stays`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.refused)
        present("accessRefusalBanner", "clientsUserList")
        assertTrue(AccessTexts.SIGN_IN_REFUSED in text("accessRefusalBanner"))
        absent("accessConnectionBanner", "accessReadErrorBanner")
        runDesktopComposeUiTest(1280, 900) {
            show(ClientsFixtures.readError)
            present("accessReadErrorBanner", "clientsUserList")
            absent("accessConnectionBanner", "accessRefusalBanner")
        }
    }

    @Test
    fun `a plain profile shows the Not encrypted banner on this tab too`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.plain)
        assertTrue(ConnectionNotes.NOT_ENCRYPTED in text("accessNotEncrypted"), text("accessNotEncrypted"))
    }

    // ---------------------------------------------------------------- the lazy list and the scrollbar

    @Test
    fun `a broker with thousands of users draws only the rows in view, has a scrollbar, and scrolls to the end`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.many)
        present("clientsUserList", "clientsScrollbar")
        val composed = countWithPrefix("clientsUserRow:")
        assertTrue(composed in 1..150, "a lazy list composes the rows in view, not all 3000: $composed")
        onNodeWithTag("clientsUserList").performScrollToIndex(2999)
        waitForIdle()
        present("clientsUserRow:user-3000")
        assertTrue(countWithPrefix("clientsUserRow:") in 1..150)
    }

    // ---------------------------------------------------------------- one queue

    @Test
    fun `the mode switch offers the queues, choosing one calls chooseQueue, By user calls showUsers`() = runDesktopComposeUiTest(1280, 900) {
        val events = show(ClientsFixtures.users)
        absent("clientsQueuePicker")
        onNodeWithTag("clientsModeQueue").performClick()
        present("clientsQueuePicker")
        ClientsFixtures.queues.forEach { present("clientsQueueOption:${it.vhost}:${it.name}") }
        onNodeWithTag("clientsQueueOption:/orders:orders", useUnmergedTree = true).performClick()
        assertEquals(listOf("queueMode", "queue:/orders:orders"), events.calls, "choosing the mode tells the host first (it reads the queue names), then the queue")
        onNodeWithTag("clientsModeUsers").performClick()
        assertEquals(listOf("queueMode", "queue:/orders:orders", "users"), events.calls)
    }

    @Test
    fun `the queue frame shows its consumers with user, connection, channel and active, and the publishers through the exchange`() = runDesktopComposeUiTest(1280, 900) {
        val s = ClientsFixtures.queueTold
        show(s)
        assertEquals(ClientsMode.Queue, s.mode)
        val header = text("clientsQueue")
        assertTrue("/orders" in header && "orders" in header, header)
        for (c in s.queue!!.consumers) {
            assertEquals(c.user, text("clientsConsumerUser:${c.consumerTag}"))
            assertEquals(c.connection, text("clientsConsumerConnection:${c.consumerTag}"))
            assertEquals(c.channel, text("clientsConsumerChannel:${c.consumerTag}"))
            assertEquals(c.status, text("clientsConsumerStatus:${c.consumerTag}"))
        }
        assertEquals(ClientsTexts.NOT_ACTIVE, text("clientsConsumerStatus:ctag-ops"))
        val told = s.queue!!.publishers as PublishersView.Told
        assertEquals(told.note, text("clientsPublishersNote"))
        assertEquals("svc-orders", text("clientsPublisherUser:0"))
        assertEquals("orders-in", text("clientsPublisherExchange:0"))
        assertEquals("orders", text("clientsPublisherRoutes:0"))
        absent("clientsPublishersUnknown", "clientsPublishersLoading", "clientsUserList")
    }

    @Test
    fun `when the broker does not tell who publishes the frame says so and shows no publisher`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.queueUnknown)
        assertEquals(ClientsTexts.PUBLISHERS_UNKNOWN, text("clientsPublishersUnknown"))
        assertEquals(0, countWithPrefix("clientsPublisherRow:"))
        absent("clientsPublishersNote", "clientsPublishersLoading")
        assertFalse(allTexts().any { "publishes to the queue" in it })
    }

    @Test
    fun `while the publishers are read the frame says so and the consumers are already there`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.queueLoading)
        present("clientsPublishersLoading", "clientsConsumerRow:ctag-ops")
        absent("clientsPublishersUnknown", "clientsPublishersNote")
    }

    @Test
    fun `two hidden publisher users are two rows, and a cut list of publishers says so`() = runDesktopComposeUiTest(1280, 900) {
        val s = ClientsFixtures.queueToldHidden
        show(s)
        assertEquals(2, countWithPrefix("clientsPublisherRow:"))
        assertEquals(SecretGuard.HIDDEN, text("clientsPublisherUser:0"))
        assertEquals(SecretGuard.HIDDEN, text("clientsPublisherUser:1"))
        assertEquals((s.queue!!.publishers as PublishersView.Told).cutNote, text("clientsPublishersCut"))
    }

    @Test
    fun `a queue nobody consumes draws no consumer rows`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.queueNoConsumers)
        assertEquals(0, countWithPrefix("clientsConsumerRow:"))
        present("clientsQueue")
    }

    // ---------------------------------------------------------------- only state text, nothing that changes anything

    @Test
    fun `every text drawn is a part of the state's display text, a fixed label of the mockup or a tab label`() {
        for ((name, state) in ClientsFixtures.frames.filterKeys { it in setOf("cl-queue", "cl-queue-unknown", "cl-mgmt", "cl-filter", "cl-paging", "cl-stale") } + ("cut" to ClientsFixtures.cut)) {
            runDesktopComposeUiTest(1280, 900) {
                show(state)
                val display = state.toDisplayText()
                val own = shownTexts().filter { t -> t !in FIXED_LABELS && t !in TAB_LABELS && t !in display && !AGO.matches(t) && !isBannerDetail(t, state) }
                assertEquals(emptySet(), own.toSet(), "frame $name draws a text that is not the state's: $own")
            }
        }
    }

    @Test
    fun `no control closes a connection or touches a queue message, in any frame`() {
        for ((name, state) in ClientsFixtures.frames + mapOf("opened" to ClientsFixtures.usersOpened, "told-hidden" to ClientsFixtures.queueToldHidden)) {
            runDesktopComposeUiTest(1280, 900) {
                show(state)
                val bad = allTexts().filter { FORBIDDEN.containsMatchIn(it) }
                assertEquals(emptyList(), bad, "frame $name draws a control or text for a forbidden action: $bad")
            }
        }
    }

    @Test
    fun `the events of the tab read, filter and navigate, nothing else`() {
        val names = ClientsEvents::class.java.methods.filter { !Modifier.isStatic(it.modifiers) }.map { it.name }.toSet()
        assertEquals(setOf("setShown", "refreshNow", "retry", "setUserFilter", "toggleUser", "openConnection", "chooseQueue", "chooseStream", "showUsers", "queueModeChosen"), names, "a new event needs the architect")
    }

    // ---------------------------------------------------------------- narrow window, big font

    @Test
    fun `at 900 dp and font scale 1_5 the texts stay inside the window`() {
        for (state in listOf(ClientsFixtures.users, ClientsFixtures.cut, ClientsFixtures.management, ClientsFixtures.queueTold)) {
            runDesktopComposeUiTest(900, 1800) {
                show(state, fontScale = 1.5f)
                val tags = listOf("clientsTotal", "clientsSharedNameNotice", "clientsVisibilityNotice", "clientsReadCutNotice", "clientsConsumersCutNotice", "clientsHiddenNotice", "clientsPublishersNote", "clientsQueue")
                for (tag in tags) {
                    onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().forEach { n -> assertTrue(n.boundsInRoot.right <= 901f, "$tag runs out of the window: right=${n.boundsInRoot.right}") }
                }
            }
        }
    }

    @Test
    fun `the filter field and the mode switch stay reachable at a narrow width`() = runDesktopComposeUiTest(900, 900) {
        show(ClientsFixtures.users, fontScale = 1.5f)
        for (tag in listOf("clientsFilter", "clientsModeUsers", "clientsModeQueue")) {
            val b = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue(b.right <= 901f && b.width > 0f, "$tag is not inside the window: $b")
        }
    }
}
