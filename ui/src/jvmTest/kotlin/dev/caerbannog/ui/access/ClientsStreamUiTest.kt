package dev.caerbannog.ui.access

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import dev.caerbannog.core.access.ClientsState
import dev.caerbannog.core.access.ClientsTexts
import dev.caerbannog.core.access.StreamClientsView
import dev.caerbannog.core.streams.StreamClientsTexts
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * M10-07 part B step 2 (test developer): the stream panel, the stream tables, the MQTT section and the picker entries of the Clients tab (brief "Part B contract"; mockup frames `cl-stream`,
 * `cl-mqtt`, `cl-noplugin`, `cl-empty`). Same style and helpers as [ClientsTabUiTest]; states come from [ClientsFixtures] through the real presenter. RED until step 3 draws them (today the tab
 * knows no stream and no MQTT section: the nodes are missing).
 *
 * CONTRACT (tags are stable, see the brief): picker option `clientsQueueOption:<vhost>:<name>` for every entry, a stream entry ALSO `clientsOptionStream:<vhost>:<name>`; a stream option calls
 * `chooseStream`, a queue option `chooseQueue`. Panel `clientsStream` (holds the stream name), `clientsStreamLoading`, `clientsStreamPluginMissing` (exactly the state's text), `clientsStreamGone`
 * (exactly the state's text); containers `clientsStreamPublishers` / `clientsStreamConsumers`, pills `clientsStreamPublishersCount` / `clientsStreamConsumersCount`, rows
 * `clientsStreamPublisherRow:<i>` with cells `clientsStreamPublisher{Reference,Connection,User,Published}:<i>`, `clientsStreamConsumerRow:<i>` with `clientsStreamConsumer{Name,Connection,User,Offset}:<i>`;
 * a `userMissing` user cell has the accessible label "no user"; headers are UI constants. MQTT: `clientsMqtt`, `clientsMqttCount`, `clientsMqttRow:<i>`, `clientsMqttUser/Label/Peer/Protocol/Tls:<i>`,
 * header "Client". The queue panel `clientsQueue` and the stream panel are never both shown.
 */
@OptIn(ExperimentalTestApi::class)
class ClientsStreamUiTest {
    private class Events : ClientsEvents {
        val calls = mutableListOf<String>()
        override fun setShown(shown: Boolean) = Unit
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
        /** The fixed labels the new frames add (mockup `cl-stream`, `cl-mqtt`); every other text must come from the state. */
        val NEW_LABELS = setOf("Reference", "Published", "Consumer", "Offset", "MQTT clients", "TLS", "Stream")
        val BASE_LABELS = setOf(
            "By user", "One queue or stream", "Filter by user", "User", "Connections", "Channels", "Consumers", "Connection name", "Peer", "Node", "Protocol", "State", "Connected", "Client", "TLS", "Auth",
            "Consumer tag", "Connection", "Channel", "Active", "Publishers", "Publishes to", "Which routes to", "Virtual host", "Queue", "loading...", "exchange", "queue",
        )
        val TAB_LABELS = setOf("Who am I", "Permissions", "Sign-in", ClientsTexts.TAB)
        val AGO = Regex("\\d+ (s|min|h|days?) ago")
        val FORBIDDEN = Regex("close|disconnect|stop|delete|purge|acknowledge|\\back\\b|reject|requeue|get message|consume message|kill", RegexOption.IGNORE_CASE)
        val HEADERS = listOf("Reference", "Connection", "User", "Published", "Consumer", "Offset", "Client", "Peer", "Protocol")
        val NEW_TAG_PREFIXES = listOf("clientsStream", "clientsMqtt", "clientsOptionStream:")
    }

    private fun DesktopComposeUiTest.show(state: ClientsState, events: Events = Events(), fontScale: Float = 1f, queues: List<ClientsQueueOption> = ClientsFixtures.pickerWithStreams): Events {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                AccessScreen(
                    SignInFixtures.who, null, ClientsFixtures.NOW, WhoEvents(), SignInFixtures.control, SignInFixtures.noopControl,
                    clients = state, clientsEvents = events, clientsQueues = queues,
                )
            }
        }
        onNodeWithTag("accessTabClients").performClick()
        waitForIdle()
        return events
    }

    private fun SemanticsNode.ownText(): String? = config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text }

    private fun DesktopComposeUiTest.text(tag: String): String =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().let { n -> n.ownText() ?: n.children.joinToString(" ") { it.ownText().orEmpty() } }

    /** Every text under the node with [tag], joined (the panel holds the vhost and the name as separate texts). */
    private fun DesktopComposeUiTest.allTextUnder(tag: String): String =
        onAllNodes(hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { it.ownText() }.joinToString(" ") +
            " " + (onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().ownText().orEmpty())

    private fun DesktopComposeUiTest.absent(vararg tags: String) = tags.forEach { onAllNodesWithTag(it, useUnmergedTree = true).assertCountEquals(0) }

    private fun DesktopComposeUiTest.present(vararg tags: String) = tags.forEach { onNodeWithTag(it, useUnmergedTree = true).assertExists("no node with tag $it") }

    private fun DesktopComposeUiTest.countWithPrefix(prefix: String): Int =
        onAllNodes(SemanticsMatcher("tag starts with $prefix") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }, useUnmergedTree = true).fetchSemanticsNodes().size

    private fun DesktopComposeUiTest.shownTexts(): Set<String> =
        onAllNodes(hasAnyAncestor(hasTestTag("clientsScreen")), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { it.ownText() }.filter { it.isNotBlank() }.toSet()

    private fun DesktopComposeUiTest.allTexts(): List<String> = onAllNodes(androidx.compose.ui.test.isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { root ->
        fun walk(n: SemanticsNode): List<String> = listOfNotNull(n.ownText()) + n.children.flatMap(::walk)
        walk(root)
    }

    private fun DesktopComposeUiTest.contentDescription(tag: String): String? =
        onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().let { n ->
            n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ") ?: n.children.firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ") }
        }

    // ---------------------------------------------------------------- the picker

    @Test
    fun `the picker offers streams next to queues, a stream option carries its own tag, choosing calls the matching event`() = runDesktopComposeUiTest(1280, 900) {
        val events = show(ClientsFixtures.users)
        onNodeWithTag("clientsModeQueue").performClick()
        waitForIdle()
        for (o in ClientsFixtures.pickerWithStreams) {
            present("clientsQueueOption:${o.vhost}:${o.name}")
            val isStream = o.kind == dev.caerbannog.core.access.ClientsTargetKind.Stream
            onAllNodesWithTag("clientsOptionStream:${o.vhost}:${o.name}", useUnmergedTree = true).assertCountEquals(if (isStream) 1 else 0)
        }
        onNodeWithTag("clientsQueueOption:/:events", useUnmergedTree = true).performClick()
        waitForIdle()
        onNodeWithTag("clientsModeQueue").performClick()
        waitForIdle()
        onNodeWithTag("clientsQueueOption:/:orders", useUnmergedTree = true).performClick()
        assertEquals(listOf("queueMode", "stream:/:events", "queueMode", "queue:/:orders"), events.calls)
    }

    @Test
    fun `the partitions of a super stream are separate entries and picking never changes the mode tags`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.streamRows)
        onNodeWithTag("clientsModeQueue").performClick()
        waitForIdle()
        present("clientsOptionStream:/:invoices-0", "clientsOptionStream:/:invoices-1")
        absent("clientsOptionStream:/:invoices")
        present("clientsModeUsers", "clientsModeQueue", "clientsFilter")
    }

    // ---------------------------------------------------------------- the stream panel

    @Test
    fun `a chosen stream shows the stream panel with its name and never the queue panel`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.streamRows)
        present("clientsStream", "clientsStreamPublishers", "clientsStreamConsumers")
        assertTrue("orders-events" in allTextUnder("clientsStream"), "the panel names the stream: ${allTextUnder("clientsStream")}")
        absent("clientsQueue", "clientsUserList", "clientsStreamLoading", "clientsStreamPluginMissing", "clientsStreamGone", "clientsMqtt")
        present("clientsModeUsers", "clientsModeQueue", "clientsFilter")
    }

    @Test
    fun `while the stream is read the panel says loading and draws no table`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.streamLoading)
        present("clientsStream", "clientsStreamLoading")
        absent("clientsStreamPublishers", "clientsStreamConsumers", "clientsStreamPluginMissing", "clientsStreamGone")
    }

    @Test
    fun `a missing stream plugin is the one sentence of the state, neutral, no tables, no retry, no banner, the picker stays`() = runDesktopComposeUiTest(1280, 900) {
        val s = ClientsFixtures.streamPluginMissing
        show(s)
        assertEquals(StreamClientsTexts.PLUGIN_MISSING, text("clientsStreamPluginMissing"))
        absent("clientsStreamPublishers", "clientsStreamConsumers", "clientsStreamLoading", "clientsStreamGone", "clientsRetry", "accessConnectionBanner", "accessRefusalBanner", "accessReadErrorBanner", "clientsMessage")
        present("clientsModeUsers", "clientsModeQueue", "clientsFilter")
    }

    @Test
    fun `a deleted stream is the one sentence of the state, neutral, no tables, no retry, no banner`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.streamGone)
        assertEquals(StreamClientsTexts.STREAM_GONE, text("clientsStreamGone"))
        absent("clientsStreamPublishers", "clientsStreamConsumers", "clientsStreamLoading", "clientsStreamPluginMissing", "clientsRetry", "accessConnectionBanner", "accessRefusalBanner", "accessReadErrorBanner")
        present("clientsModeUsers", "clientsModeQueue", "clientsFilter")
    }

    // ---------------------------------------------------------------- the tables

    @Test
    fun `the publisher and consumer tables draw the view fields exactly, with the count pill of the shown rows`() = runDesktopComposeUiTest(1280, 900) {
        val s = ClientsFixtures.streamRows
        show(s)
        val rows = s.stream!!.clients as StreamClientsView.Rows
        assertEquals(ClientsTexts.grouped(rows.publishers.size), text("clientsStreamPublishersCount"))
        assertEquals(ClientsTexts.grouped(rows.consumers.size), text("clientsStreamConsumersCount"))
        assertEquals(rows.publishers.size, countWithPrefix("clientsStreamPublisherRow:"))
        assertEquals(rows.consumers.size, countWithPrefix("clientsStreamConsumerRow:"))
        rows.publishers.forEachIndexed { i, p ->
            present("clientsStreamPublisherRow:$i")
            assertEquals(p.reference, text("clientsStreamPublisherReference:$i"))
            assertEquals(p.connection, text("clientsStreamPublisherConnection:$i"))
            assertEquals(p.user, text("clientsStreamPublisherUser:$i"))
            assertEquals(p.published, text("clientsStreamPublisherPublished:$i"))
        }
        rows.consumers.forEachIndexed { i, c ->
            present("clientsStreamConsumerRow:$i")
            assertEquals(c.name, text("clientsStreamConsumerName:$i"))
            assertEquals(c.connection, text("clientsStreamConsumerConnection:$i"))
            assertEquals(c.user, text("clientsStreamConsumerUser:$i"))
            assertEquals(c.offset, text("clientsStreamConsumerOffset:$i"))
        }
        assertEquals("48,100", text("clientsStreamPublisherPublished:0"))
    }

    @Test
    fun `a settling row says unknown and updating and no cell is drawn as 0`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.streamRows)
        assertEquals(StreamClientsTexts.UNKNOWN, text("clientsStreamPublisherConnection:1"))
        assertEquals(StreamClientsTexts.UPDATING, text("clientsStreamPublisherUser:1"))
        assertEquals(StreamClientsTexts.UPDATING, text("clientsStreamPublisherPublished:1"))
        assertEquals(StreamClientsTexts.UPDATING, text("clientsStreamConsumerOffset:1"))
        assertEquals(StreamClientsTexts.UNKNOWN, text("clientsStreamConsumerConnection:1"))
        assertEquals(StreamClientsTexts.UPDATING, text("clientsStreamConsumerUser:1"))
        for (tag in listOf("clientsStreamPublisherPublished:1", "clientsStreamConsumerOffset:1")) assertFalse(text(tag) == "0", "$tag is drawn as 0")
    }

    @Test
    fun `a settled row without a user draws the em dash with the accessible label no user, a settling row does not`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.streamRows)
        assertEquals(StreamClientsTexts.NO_USER, text("clientsStreamPublisherUser:2"))
        assertEquals(StreamClientsTexts.NO_USER_NAME, contentDescription("clientsStreamPublisherUser:2"))
        assertEquals(StreamClientsTexts.NO_USER, text("clientsStreamConsumerUser:2"))
        assertEquals(StreamClientsTexts.NO_USER_NAME, contentDescription("clientsStreamConsumerUser:2"))
        assertTrue(contentDescription("clientsStreamPublisherUser:1") != StreamClientsTexts.NO_USER_NAME, "a settling row is updating, not no user")
    }

    @Test
    fun `a stream without publishers and consumers draws two empty tables with a count of 0`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.streamEmpty)
        present("clientsStreamPublishers", "clientsStreamConsumers")
        assertEquals("0", text("clientsStreamPublishersCount"))
        assertEquals("0", text("clientsStreamConsumersCount"))
        assertEquals(0, countWithPrefix("clientsStreamPublisherRow:") + countWithPrefix("clientsStreamConsumerRow:"))
    }

    @Test
    fun `at 900 dp and font scale 1_5 no header breaks inside a word and the tables scroll sideways`() {
        for (state in listOf(ClientsFixtures.streamRows, ClientsFixtures.streamLong)) {
            runDesktopComposeUiTest(900, 1800) {
                show(state, fontScale = 1.5f)
                val headers = onAllNodes(hasAnyAncestor(hasTestTag("clientsStream")), useUnmergedTree = true).fetchSemanticsNodes().filter { it.ownText() in HEADERS }
                assertTrue(headers.isNotEmpty(), "no header drawn under clientsStream")
                for (h in headers) {
                    val text = h.ownText()!!
                    val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                    h.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
                    val r = results.firstOrNull() ?: throw AssertionError("header \"$text\" gives no text layout")
                    assertEquals(1, r.lineCount, "header \"$text\" breaks inside a word (lines: ${r.lineCount})")
                }
                // The tables are wider than the window, so they scroll sideways: a scroll container with a scrollbar, and nothing runs out of the window unscrolled.
                present("clientsStreamPublishers", "clientsStreamConsumers")
                for (tag in listOf("clientsStreamPublishers", "clientsStreamConsumers")) {
                    val n = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
                    assertTrue(n.boundsInRoot.right <= 901f, "$tag runs out of the window: right=${n.boundsInRoot.right}")
                }
                onAllNodesWithTag("clientsStreamScrollbar", useUnmergedTree = true).assertCountEquals(2) // one per stream table (architect ruling)
            }
        }
    }

    // ---------------------------------------------------------------- the MQTT section

    @Test
    fun `the MQTT section lists user, client, peer, protocol and TLS, with the count, below the user list`() = runDesktopComposeUiTest(1280, 900) {
        val s = ClientsFixtures.usersWithMqtt
        show(s)
        present("clientsMqtt", "clientsUserList")
        assertEquals(ClientsTexts.grouped(s.mqtt.size), text("clientsMqttCount"))
        assertEquals(s.mqtt.size, countWithPrefix("clientsMqttRow:"))
        s.mqtt.forEachIndexed { i, m ->
            assertEquals(m.user, text("clientsMqttUser:$i"))
            assertEquals(m.label, text("clientsMqttLabel:$i"))
            assertEquals(m.protocol, text("clientsMqttProtocol:$i"))
            if (m.peer != null) assertEquals(m.peer, text("clientsMqttPeer:$i"))
            onAllNodesWithTag("clientsMqttTls:$i", useUnmergedTree = true).assertCountEquals(1)
            assertEquals(m.tls, allTextUnder("clientsMqttTls:$i").contains("TLS"), "the TLS pill shows exactly when the connection is encrypted (row $i)")
        }
        assertEquals(setOf("sensor-gw-1", "sensor-gw-2"), s.mqtt.map { it.label }.filter { it.startsWith("sensor") }.toSet())
        val list = onNodeWithTag("clientsUserList", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val mqtt = onNodeWithTag("clientsMqtt", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(mqtt.top > list.top, "the MQTT section sits below the user list start: list=$list mqtt=$mqtt")
    }

    @Test
    fun `the MQTT connections stay in the user groups and counts`() = runDesktopComposeUiTest(1280, 900) {
        val s = ClientsFixtures.usersWithMqtt
        show(s)
        for (user in listOf("svc-telemetry", "legacy")) present("clientsUserRow:$user")
    }

    @Test
    fun `no MQTT section without MQTT clients, in queue mode, for a stream, or on the empty, loading and locked frames`() = runDesktopComposeUiTest(1280, 900) {
        for (state in listOf(ClientsFixtures.users, ClientsFixtures.queueTold, ClientsFixtures.streamRows, ClientsFixtures.empty, ClientsFixtures.loading, ClientsFixtures.locked)) {
            runDesktopComposeUiTest(1280, 900) {
                show(state)
                absent("clientsMqtt", "clientsMqttCount")
                assertEquals(0, countWithPrefix("clientsMqttRow:"))
            }
        }
    }

    @Test
    fun `at 900 dp and font scale 1_5 the MQTT headers stay on one line`() = runDesktopComposeUiTest(900, 1800) {
        show(ClientsFixtures.usersWithMqtt, fontScale = 1.5f)
        val headers = onAllNodes(hasAnyAncestor(hasTestTag("clientsMqtt")), useUnmergedTree = true).fetchSemanticsNodes().filter { it.ownText() in HEADERS + "TLS" }
        assertTrue(headers.size >= 4, "the MQTT headers are drawn: ${headers.map { it.ownText() }}")
        for (h in headers) {
            val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            h.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
            val r = results.firstOrNull() ?: throw AssertionError("header \"${h.ownText()}\" gives no text layout")
            assertEquals(1, r.lineCount, "MQTT header \"${h.ownText()}\" breaks inside a word")
        }
    }

    @Test
    fun `with thousands of users the MQTT section is the last item and is reached by scrolling the list`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.many.copy(mqtt = ClientsFixtures.usersWithMqtt.mqtt))
        onNodeWithTag("clientsUserList", useUnmergedTree = true).performScrollToNode(hasTestTag("clientsMqtt"))
        waitForIdle()
        present("clientsMqtt", "clientsMqttRow:0")
    }

    // ---------------------------------------------------------------- the empty frame, texts, safety

    @Test
    fun `the empty frame draws none of the new tags, no chips and no filter`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.empty)
        for (prefix in NEW_TAG_PREFIXES) assertEquals(0, countWithPrefix(prefix), "empty frame draws a node tagged $prefix...")
        absent("clientsModeUsers", "clientsModeQueue", "clientsFilter")
    }

    @Test
    fun `the empty frame of a management user keeps its notice and draws none of the new tags either`() = runDesktopComposeUiTest(1280, 900) {
        show(ClientsFixtures.emptyManagement)
        present("clientsVisibilityNotice")
        for (prefix in NEW_TAG_PREFIXES) assertEquals(0, countWithPrefix(prefix))
    }

    @Test
    fun `every text drawn in the new frames is a part of the display text, a fixed label of the mockup or a tab label`() {
        val frames = mapOf(
            "cl-stream" to ClientsFixtures.streamRows, "cl-noplugin" to ClientsFixtures.streamPluginMissing, "cl-stream-gone" to ClientsFixtures.streamGone,
            "stream-loading" to ClientsFixtures.streamLoading, "stream-empty" to ClientsFixtures.streamEmpty, "cl-mqtt" to ClientsFixtures.usersWithMqtt,
        )
        for ((name, state) in frames) {
            runDesktopComposeUiTest(1280, 900) {
                show(state)
                val display = state.toDisplayText()
                val own = shownTexts().filter { t -> t !in BASE_LABELS && t !in NEW_LABELS && t !in TAB_LABELS && t !in display && !AGO.matches(t) && t != "0" && t.toIntOrNull() == null }
                assertEquals(emptySet(), own.toSet(), "frame $name draws a text that is not the state's: $own")
            }
        }
    }

    @Test
    fun `no control closes, gets, consumes, acknowledges or purges anything in the new frames, and the picker with streams draws none either`() {
        for ((name, state) in mapOf("stream" to ClientsFixtures.streamRows, "noplugin" to ClientsFixtures.streamPluginMissing, "gone" to ClientsFixtures.streamGone, "mqtt" to ClientsFixtures.usersWithMqtt)) {
            runDesktopComposeUiTest(1280, 900) {
                show(state)
                onNodeWithTag("clientsModeQueue").performClick()
                waitForIdle()
                val bad = allTexts().filter { FORBIDDEN.containsMatchIn(it) }
                assertEquals(emptyList(), bad, "frame $name draws a control or text for a forbidden action: $bad")
            }
        }
    }

    @Test
    fun `the events of the tab gained chooseStream and nothing else`() {
        val names = ClientsEvents::class.java.methods.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }.map { it.name }.toSet()
        assertEquals(setOf("setShown", "refreshNow", "retry", "setUserFilter", "toggleUser", "openConnection", "chooseQueue", "chooseStream", "showUsers", "queueModeChosen"), names, "a new event needs the architect")
    }
}
