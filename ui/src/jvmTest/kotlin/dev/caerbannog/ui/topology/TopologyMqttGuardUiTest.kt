package dev.caerbannog.ui.topology

import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import dev.caerbannog.core.access.ClientsTexts
import dev.caerbannog.core.mqtt.MqttSubscription
import dev.caerbannog.core.topology.MqttClientRowView
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

/**
 * M10-07c step 2 (test developer): the MQTT tab with guarded rows. Two hidden client ids read "hidden" in the cell and stay two rows: the tags and cell keys use `rowKey`, never the display name.
 * The notice line (owner, Q-07c-1 a) is `ClientsTexts.hidden(count)` above the table, tag `mqttHiddenNotice`, only when `TopologyState.mqttHiddenNotice` is set.
 * Red until step 3. The M6 cases of `TopologyMqttUiTest` stay as they are (rows without a rowKey keep `mqttRow:<clientId>`).
 */
@OptIn(ExperimentalTestApi::class)
class TopologyMqttGuardUiTest {
    private fun view(id: String, key: String, topic: String, user: String = "svc-iot", connected: Boolean = true) = MqttClientRowView(
        clientId = id, connectionName = "10.0.0.1:5000 -> 10.0.0.5:1883", username = user, peerAddress = "10.0.0.1:5000", protocol = "MQTT 5-0", connectedDuration = "5m", ssl = false,
        cleanSession = "Yes", subscriptionCount = 1, subscriptions = listOf(MqttSubscription(topic, 1)), connected = connected, rowKey = key,
    )

    private fun twoHidden() = listOf(view("hidden", "hidden-1", "sensors/a"), view("hidden", "hidden-2", "sensors/b", connected = false), view("sensor-01", "sensor-01", "sensors/c"))

    @Test
    fun `two hidden client ids are two rows with their own tags and cells`() = runDesktopComposeUiTest(1280, 800) {
        screen(mqttState(twoHidden()))
        for (key in listOf("hidden-1", "hidden-2", "sensor-01")) {
            onAllNodesWithTag("mqttRow:$key", useUnmergedTree = true).assertCountEquals(1)
            onAllNodesWithTag("mqttStatusPill:$key", useUnmergedTree = true).assertCountEquals(1)
            onAllNodesWithTag("cell:$key:ClientId", useUnmergedTree = true).assertCountEquals(1)
        }
        onNodeWithTag("cell:hidden-1:ClientId", useUnmergedTree = true).assertTextEquals("hidden")
        onNodeWithTag("cell:hidden-2:ClientId", useUnmergedTree = true).assertTextEquals("hidden")
        onNodeWithTag("cell:hidden-1:Subscriptions", useUnmergedTree = true).assertTextEquals("sensors/a (QoS 1)")
        onNodeWithTag("cell:hidden-2:Subscriptions", useUnmergedTree = true).assertTextEquals("sensors/b (QoS 1)")
        onNodeWithTag("mqttStatusPill:hidden-1", useUnmergedTree = true).assertTextEquals("Active")
        onNodeWithTag("mqttStatusPill:hidden-2", useUnmergedTree = true).assertTextEquals("Offline")
        onAllNodesWithTag("mqttRow:hidden", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `a hidden topic and a hidden user read hidden in their cells`() = runDesktopComposeUiTest(1280, 800) {
        screen(mqttState(listOf(view("sensor-01", "sensor-01", "hidden", user = "hidden"))))
        onNodeWithTag("cell:sensor-01:User", useUnmergedTree = true).assertTextEquals("hidden")
        onNodeWithTag("cell:sensor-01:Subscriptions", useUnmergedTree = true).assertTextEquals("hidden (QoS 1)")
    }

    @Test
    fun `the notice line is shown above the table when the state carries it`() = runDesktopComposeUiTest(1280, 800) {
        screen(mqttState(twoHidden()).copy(mqttHiddenNotice = ClientsTexts.hidden(2)))
        onNodeWithTag("mqttHiddenNotice", useUnmergedTree = true).assertTextEquals(ClientsTexts.hidden(2))
        val noticeBottom = onNodeWithTag("mqttHiddenNotice", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.bottom
        val headerTop = onNodeWithTag("columnHeader:ClientId", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
        assertTrue(noticeBottom <= headerTop, "the notice ends at $noticeBottom, the table starts at $headerTop")
    }

    @Test
    fun `no notice line without a count`() = runDesktopComposeUiTest(1280, 800) {
        screen(mqttState(listOf(view("sensor-01", "sensor-01", "sensors/c"))))
        onAllNodesWithTag("mqttHiddenNotice", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `the notice is drawn as the shared Note with its icon and the same text`() = runDesktopComposeUiTest(1280, 800) {
        screen(mqttState(twoHidden()).copy(mqttHiddenNotice = ClientsTexts.hidden(2)))
        onAllNodesWithTag("mqttHiddenNoticeIcon", useUnmergedTree = true).assertCountEquals(1)
        onNodeWithTag("mqttHiddenNotice", useUnmergedTree = true).assertTextEquals(ClientsTexts.hidden(2))
    }

    @Test
    fun `no notice icon without a count`() = runDesktopComposeUiTest(1280, 800) {
        screen(mqttState(listOf(view("sensor-01", "sensor-01", "sensors/c"))))
        onAllNodesWithTag("mqttHiddenNoticeIcon", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `the notice line does not show on the other tabs`() = runDesktopComposeUiTest(1280, 800) {
        screen(queuesState().copy(mqttHiddenNotice = ClientsTexts.hidden(1)))
        onAllNodesWithTag("mqttHiddenNotice", useUnmergedTree = true).assertCountEquals(0)
    }
}
