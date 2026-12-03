package dev.caerbannog.core.topology

import dev.caerbannog.core.mqtt.MqttClientRow
import dev.caerbannog.core.mqtt.MqttSubscription
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** M10-07c step 2 (test developer): a graph node of an MQTT client is `m:<rowKey>`, so two hidden ids are two nodes. Red until step 3 (the graph still keys on the client id). */
class BindingGraphMqttRowKeyTest {
    private fun row(id: String, key: String = id, topic: String) = MqttClientRow(
        clientId = id, connectionName = null, vhost = "/", username = "svc", peerHost = "10.0.0.1", peerPort = 5000, protocol = "MQTT 5-0", connectedAt = 1L, ssl = false,
        subscriptions = listOf(MqttSubscription(topic, 1)), rowKey = key,
    )

    @Test
    fun `two hidden clients are two nodes, each with its own edge and binding count`() {
        val graph = buildBindingGraph(
            exchanges = emptyList(), queues = emptyList(), bindings = emptyList(),
            mqttClients = listOf(row("hidden", "hidden-1", "sensors/a"), row("hidden", "hidden-2", "sensors/b"), row("sensor-01", topic = "sensors/c")),
        )
        val mqttNodes = graph.nodes.map { it.node }.filter { it.kind == GraphNodeKind.MqttClient }
        assertEquals(3, mqttNodes.size, "nodes: ${mqttNodes.map { it.id }}")
        assertEquals(listOf("m:hidden-1", "m:hidden-2", "m:sensor-01"), mqttNodes.map { it.id }.sorted())
        assertEquals(listOf("hidden", "hidden", "sensor-01"), mqttNodes.map { it.name }.sorted(), "the display name stays the client id")
        assertEquals(4, graph.nodes.map { it.node.id }.toSet().size, "the three MQTT nodes plus the amq.topic exchange node the graph adds for MQTT clients (M6 behaviour)")
        assertEquals(1, graph.nodes.count { it.node.kind == GraphNodeKind.Exchange && it.node.id == "e:amq.topic" })
        val edgeTargets = graph.edges.filter { it.edge.targetId.startsWith("m:") }.associate { it.edge.targetId to it.edge.routingKey }
        assertEquals("sensors/a (QoS 1)", edgeTargets["m:hidden-1"])
        assertEquals("sensors/b (QoS 1)", edgeTargets["m:hidden-2"])
        assertEquals("sensors/c (QoS 1)", edgeTargets["m:sensor-01"])
        assertTrue(mqttNodes.all { it.bindingCount == 1 })
    }
}
