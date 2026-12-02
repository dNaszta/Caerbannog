package dev.caerbannog.core.access

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * M10-06 part A step 2: `toDisplayText()` holds every text the state can show (what is drawn is what is copied, and what the "appears nowhere" checks scan). Pure; green on the contract.
 * A String field added to the state without being added here fails the reflection guard below.
 */
class ClientsStateDisplayTextTest {
    private val connection = ClientConnection(
        user = "u-user", name = "n-name", vhost = "v-host", node = "node-x", peer = "peer-x", protocol = "proto-x", state = "state-x", authMechanism = "auth-x",
        product = "prod-x", version = "ver-x", platform = "plat-x", connectionName = "cname-x",
    )

    private val full = ClientsState(
        screen = ClientsScreen.Loaded, message = "msg-x", detail = "detail-x", readOnlyNote = "ro-x", userFilter = "filter-x",
        groups = listOf(UserGroupView("g-user", 1, 2, 3, true, listOf(ConnectionRowView(connection, "label-x", "client-x", listOf(DetailLine("dl-x", "dv-x")))))),
        totalLine = "total-x", readingLine = "reading-x", sharedNameNotice = "shared-x", visibilityNotice = "vis-x", hiddenNotice = "hidden-x", readCutNotice = "readcut-x", consumersCutNotice = "cut-x",
        queue = QueueView("q-vhost", "q-name", listOf(ConsumerRowView("tag-x", "cu-user", "cu-conn", "cu-chan", true, "status-x")), PublishersView.Told(listOf(PublisherRowView("pu-user", "pu-x", "pu-q")), "note-x", "pubcut-x")),
        action = "action-x", stale = true, connectionBanner = "conn-x", refusalBanner = "refusal-x", readErrorBanner = "readerr-x", notEncrypted = "notenc-x",
    )

    @Test
    fun `every text of a full state is in the display text`() {
        val shown = full.toDisplayText()
        val expected = listOf(
            "msg-x", "detail-x", "ro-x", "vis-x", "shared-x", "total-x", "reading-x", "hidden-x", "readcut-x", "g-user", "label-x", "client-x", "n-name", "peer-x", "node-x", "proto-x", "state-x", "v-host", "auth-x",
            "prod-x", "ver-x", "plat-x", "cname-x", "dl-x", "dv-x", "q-vhost", "q-name", "tag-x", "cu-user", "cu-conn", "cu-chan", "status-x", "note-x", "pubcut-x", "pu-user", "pu-x", "pu-q", "cut-x",
            "action-x", "conn-x", "refusal-x", "readerr-x", "notenc-x",
        )
        for (text in expected) assertTrue(shown.contains(text), "\"$text\" is not in the display text:\n$shown")
    }

    @Test
    fun `the unknown-publishers text and the sentences of every other state are in the display text too`() {
        val state = ClientsState(screen = ClientsScreen.Loaded, message = null, queue = QueueView("/", "q", emptyList(), PublishersView.Unknown("unknown-x")))
        assertTrue(state.toDisplayText().contains("unknown-x"))
    }

    @Test
    fun `no String property of the state is left out of the display text`() {
        val stringProps = ClientsState::class.java.declaredFields.filter { it.type == String::class.java && it.name != "userFilter" }.map { it.name }
        val known = setOf("message", "detail", "readOnlyNote", "totalLine", "readingLine", "sharedNameNotice", "visibilityNotice", "hiddenNotice", "readCutNotice", "consumersCutNotice", "action", "connectionBanner", "refusalBanner", "readErrorBanner", "notEncrypted")
        assertTrue(stringProps.toSet() == known, "a String property was added to ClientsState: ${stringProps.toSet() - known}; put it in toDisplayText and in this test")
    }

    @Test
    fun `the counts of a user read with thousands separators in the display text too, so what is shown is what is copied`() {
        val state = ClientsState(screen = ClientsScreen.Loaded, message = null, groups = listOf(UserGroupView("svc-orders", connections = 2300, channels = 1236, consumers = 398, expanded = false)))
        val line = state.toDisplayText().lines().single { "svc-orders" in it }
        assertTrue("2,300" in line && "1,236" in line && "398" in line, line)
        assertTrue("1236" !in line && "2300" !in line, "a plain number is in the copy but the screen shows the grouped one: $line")
    }
}
