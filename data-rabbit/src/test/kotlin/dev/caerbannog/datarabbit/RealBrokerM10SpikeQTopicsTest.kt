package dev.caerbannog.datarabbit

import kotlinx.serialization.json.jsonObject
import org.eclipse.paho.mqttv5.client.MqttClient
import org.eclipse.paho.mqttv5.client.MqttConnectionOptions
import org.eclipse.paho.mqttv5.client.persist.MemoryPersistence
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.testcontainers.junit.jupiter.Testcontainers

/**
 * M10-07c spike S-Q2 (ruling 1, optional). Records, on the pinned 4.x broker (`BrokerImages.CURRENT_4X`), how a JWT-shaped MQTT subscription topic (dots in it) arrives in
 * `GET /api/bindings/%2F`: the `routing_key` as stored (dots kept, `%2E`, or other) and the `destination`. Facts only (lines `[S-Q2]` in `build/m10-00-facts.txt`); the assert checks that a
 * binding was found, never what the broker answered. The JWT is invented. Run: `./gradlew :data-rabbit:brokerSpikeTest --tests '*RealBrokerM10SpikeQTopics*'`.
 */
@Tag("broker")
@Tag("spike")
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RealBrokerM10SpikeQTopicsTest {
    private lateinit var env: AccessEnv
    private val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJkZXZpY2UtMDEifQ.c2lnbmF0dXJlLW5vdC1yZWFs"

    @BeforeAll
    fun start() {
        env = AccessEnv("Q2", accessBroker().also { it.start() })
        env.addUser("q2-admin", "administrator", "/")
        AccessFacts.note("S-Q2", "image=${BrokerImages.CURRENT_4X}")
    }

    @AfterAll
    fun stop() { runCatching { env.container.stop() } }

    @Test
    fun `how a JWT shaped subscription topic appears as a binding routing key`() {
        val client = MqttClient("tcp://${env.host}:${env.mqttPort()}", "q2-client", MemoryPersistence())
        client.connect(MqttConnectionOptions().apply { isCleanStart = true; userName = "q2-admin"; password = ACCESS_PASSWORD.toByteArray() })
        try {
            val topics = listOf(jwt, "devices/$jwt/status", "plain/a.b/c", "a/token=abc123", "x/y/z")
            topics.forEach { client.subscribe(it, 1) }
            val seen = env.awaitJson("the bindings of the MQTT queue", "/api/bindings/%2F") { r ->
                r.arr.orEmpty().count { it.jsonObject.field("destination").startsWith("mqtt-subscription-") } >= topics.size
            }
            assertTrue(seen.ok)
            seen.arr.orEmpty().map { it.jsonObject }.filter { it.field("destination").startsWith("mqtt-subscription-") }.forEach {
                AccessFacts.note("S-Q2", "source=${it.field("source")} destination=${it.field("destination")} routing_key=${it.field("routing_key")}")
            }
            AccessFacts.note("S-Q2", "subscribed topics (as sent): ${topics.joinToString(" | ")}")
        } finally {
            runCatching { client.disconnect() }; runCatching { client.close(true) }
        }
    }
}
