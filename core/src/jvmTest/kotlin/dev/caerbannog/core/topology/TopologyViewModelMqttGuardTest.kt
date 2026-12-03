package dev.caerbannog.core.topology

import dev.caerbannog.core.access.ClientsTexts
import dev.caerbannog.core.mqtt.MqttClientRow
import dev.caerbannog.core.mqtt.MqttSubscription
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * M10-07c step 2 (test developer): what the Topology view model does with guarded MQTT rows. The guard itself is `MqttClientGuardTest`; here the fake catalog applies the SAME pure function
 * (`FakeMqttCatalog.guardWithHeldSecret`), so the view model sees what the real catalog gives. Red until step 3 (rowKey and the notice are not mapped yet).
 * Decision of the test developer (architect may overrule): the notice counts the hidden values of ALL loaded MQTT rows, not only the shown page or the search result.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TopologyViewModelMqttGuardTest {
    private val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJkZXZpY2UtMDEifQ.c2lnbmF0dXJlLW5vdC1yZWFs"

    private fun client(id: String, user: String = "svc-iot", subs: List<MqttSubscription> = emptyList(), hiddenValues: Int = 0) = MqttClientRow(
        clientId = id, connectionName = "10.0.0.1:5000 -> 10.0.0.5:1883", vhost = "/", username = user, peerHost = "10.0.0.1", peerPort = 5000, protocol = "MQTT 5-0",
        connectedAt = 1000L, ssl = false, cleanSession = true, subscriptions = subs, hiddenValues = hiddenValues,
    )

    private suspend fun kotlinx.coroutines.test.TestScope.open(
        rows: List<MqttClientRow>,
        guarded: Boolean,
        pageSize: Int = 5,
    ): TopologyHarness {
        val harness = TopologyHarness(this, pageSize = pageSize)
        val mqtt = harness.h.gateway.mqttOf("uat-eu")
        if (guarded) mqtt.guardWithHeldSecret = { "correct-horse-battery" }
        mqtt.clients += rows
        harness.connect()
        harness.vm.setShown(true)
        harness.vm.setTab(TopologyTab.Mqtt)
        harness.settle()
        return harness
    }

    @Test
    fun `two hidden ids stay two rows with distinct keys and their own subscriptions`() = runTest {
        val harness = open(
            listOf(
                client(jwt, subs = listOf(MqttSubscription("sensors/a", 1))),
                client("Bearer other-token-value", subs = listOf(MqttSubscription("sensors/b", 0))),
            ),
            guarded = true,
        )
        val views = harness.state.mqttClients
        assertEquals(listOf("hidden", "hidden"), views.map { it.clientId })
        assertEquals(listOf("hidden-1", "hidden-2"), views.map { it.rowKey })
        assertEquals(listOf("sensors/a", "sensors/b"), views.map { it.subscriptions.single().topic })
        assertEquals(2, harness.state.total)
    }

    @Test
    fun `an ordinary row keeps its client id as its key`() = runTest {
        val harness = open(listOf(client("sensor-01")), guarded = true)
        assertEquals("sensor-01", harness.state.mqttClients.single().rowKey)
        assertEquals("sensor-01", harness.state.mqttClients.single().clientId)
    }

    @Test
    fun `the notice sums the hidden values of the rows and reads like the Clients tab`() = runTest {
        val one = open(listOf(client(jwt)), guarded = true)
        assertEquals(ClientsTexts.hidden(1), one.state.mqttHiddenNotice)
    }

    @Test
    fun `the notice sums over rows and over several values of one row`() = runTest {
        val harness = open(listOf(client("a", hiddenValues = 3), client("b"), client("c", hiddenValues = 2)), guarded = false)
        assertEquals(ClientsTexts.hidden(5), harness.state.mqttHiddenNotice)
    }

    @Test
    fun `a hostile user and topic are counted through the real guard`() = runTest {
        val harness = open(listOf(client("sensor-01", user = "token=abc", subs = listOf(MqttSubscription("secret=x/y", 1), MqttSubscription("ok/t", 0)))), guarded = true)
        assertEquals(ClientsTexts.hidden(2), harness.state.mqttHiddenNotice)
        val view = harness.state.mqttClients.single()
        assertEquals("hidden", view.username)
        assertEquals(2, view.subscriptionCount)
    }

    @Test
    fun `no hidden value means no notice`() = runTest {
        val harness = open(listOf(client("sensor-01"), client("sensor-02")), guarded = true)
        assertNull(harness.state.mqttHiddenNotice)
    }

    @Test
    fun `the notice counts the rows on other pages and rows a search filters out`() = runTest {
        val harness = open(listOf(client("a"), client("b"), client("c"), client(jwt)), guarded = true, pageSize = 2)
        assertEquals(2, harness.state.mqttClients.size)
        assertEquals(ClientsTexts.hidden(1), harness.state.mqttHiddenNotice, "the hidden row is on page 2")
        harness.vm.setSearch("a")
        harness.settle()
        assertEquals(ClientsTexts.hidden(1), harness.state.mqttHiddenNotice, "the notice is about what was read, not about the filter")
    }

    @Test
    fun `no secret is in the state of the tab`() = runTest {
        val harness = open(listOf(client(jwt, user = "u-correct-horse-battery", subs = listOf(MqttSubscription("t/token=zz", 1)))), guarded = true)
        val text = harness.state.mqttClients.toString() + harness.state.mqttHiddenNotice
        for (secret in listOf(jwt, "correct-horse", "token=zz")) assertFalse(text.contains(secret), "$secret in $text")
    }
}
