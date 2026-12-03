package dev.caerbannog.datarabbit

import dev.caerbannog.core.mqtt.MqttSubscription
import dev.caerbannog.core.streams.CatalogResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/**
 * M10-07c ruling 1: `parseMqttClients` gets an optional `heldSecret: String? = null` that scans the RAW routing key (and it with `%2E` read as `.`). `ManagementJsonMqttTest` stays unchanged;
 * these are the new cases. Round 2 ruling: a null secret still shape-scans all three forms and only skips the held-password windows. Red until step 3 for the hiding.
 */
class ManagementJsonMqttGuardTest {
    private val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJkZXZpY2UtMDEifQ.c2lnbmF0dXJlLW5vdC1yZWFs"
    private val connections = """[{"name":"n","user":"u","vhost":"/","protocol":"MQTT 5-0","peer_host":"h","peer_port":1,"client_properties":{"client_id":"c1"}}]"""
    private fun bindings(key: String) = """[{"source":"amq.topic","vhost":"/","destination":"mqtt-subscription-c1qos1","destination_type":"queue","routing_key":"$key"}]"""

    private fun subs(key: String, secret: String?): List<MqttSubscription> =
        ((if (secret == null) ManagementJson.parseMqttClients(connections, bindings(key), "/") else ManagementJson.parseMqttClients(connections, bindings(key), "/", secret))
            as CatalogResult.Success).value.single().subscriptions

    @Test
    fun `without a held secret an ordinary key is unchanged and a JWT key is still hidden, not translated`() {
        assertEquals(listOf(MqttSubscription("telemetry/temperature", 1)), subs("telemetry.temperature", null))
        assertEquals(subs("telemetry.temperature", null), subs("telemetry.temperature", "correct-horse-battery"))
        assertEquals(listOf(MqttSubscription("hidden", 1, hidden = true)), subs(jwt, null))
    }

    @Test
    fun `with a held secret a raw JWT key, an encoded one and a token equals key are hidden by the parser`() {
        for (key in listOf(jwt, jwt.replace(".", "%2E"), "a.$jwt.b", "x.token=abc")) {
            val out = subs(key, "correct-horse-battery")
            assertEquals(listOf(MqttSubscription("hidden", 1, hidden = true)), out, key)
        }
    }

    @Test
    fun `a null held secret still hides every secret shape in the raw, the encoded and the translated form`() {
        for (key in listOf(jwt, jwt.replace(".", "%2E"), "a.$jwt.b", "x.token=abc")) {
            assertEquals(listOf(MqttSubscription("hidden", 1, hidden = true)), subs(key, null), key)
        }
    }

    @Test
    fun `a held password window in a key is hidden with a secret and kept with null`() {
        val key = "devices.x-correct-horse-battery-y"
        assertEquals(listOf(MqttSubscription("hidden", 1, hidden = true)), subs(key, "correct-horse-battery"))
        assertEquals(listOf(MqttSubscription("devices/x-correct-horse-battery-y", 1)), subs(key, null), "null only skips the held-password windows")
    }

    @Test
    fun `an ordinary key is not flagged when a held secret is given`() {
        val out = subs("telemetry.temperature", "correct-horse-battery")
        assertEquals(listOf(MqttSubscription("telemetry/temperature", 1)), out)
        assertFalse(out.single().hidden)
    }
}
