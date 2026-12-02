package dev.caerbannog.core.access

import dev.caerbannog.core.access.fakes.HostileValues
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * M10-07 part A step 2 (test developer), Q-07-1 decided (a) by the owner on 2026-12-02: the allow-list of `SecretGuard.guardConnection` widens by EXACTLY `client_properties.client_id`, for MQTT
 * connections only (protocol starts with `MQTT`, case-insensitive), guarded like every value. CONDITIONAL on the spike S-Q: if the spike shows that the key is absent from `client_properties`,
 * these tests are deleted with the architect's word and the label falls back to the socket pair (no new question). Red until step 3. Also pins stream-row texts through `redactAll`.
 */
class SecretGuardClientIdTest {
    private fun record(protocol: String, clientProperties: Map<String, String>, extra: Map<String, String> = emptyMap()) = JsonObject(
        buildMap {
            put("name", JsonPrimitive("10.0.0.1:1 -> 10.0.0.5:8883")); put("user", JsonPrimitive("svc-iot")); put("protocol", JsonPrimitive(protocol))
            extra.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
            put("client_properties", JsonObject(clientProperties.mapValues { JsonPrimitive(it.value) }))
        },
    )

    @Test
    fun `an MQTT connection keeps its client id, whatever the case of the protocol`() {
        for (protocol in listOf("MQTT 5-0", "MQTT 3-1-1", "mqtt 3-1-1", "MQTT")) {
            val guarded = SecretGuard.guardConnection(record(protocol, mapOf("client_id" to "sensor-7")))
            assertEquals("sensor-7", guarded.fields["client_properties.client_id"], protocol)
        }
    }

    @Test
    fun `no other connection keeps a client id, and no other new property is kept on an MQTT connection`() {
        for (protocol in listOf("AMQP 0-9-1", "AMQP 1-0", "stream", "STOMP 1.2", "")) {
            val guarded = SecretGuard.guardConnection(record(protocol, mapOf("client_id" to "sensor-7")))
            assertFalse("client_properties.client_id" in guarded.fields, "kept for $protocol")
        }
        val mqtt = SecretGuard.guardConnection(record("MQTT 5-0", mapOf("client_id" to "c", "password" to "pw", "username" to "u", "will" to "w", "clean_session" to "true", "product" to "p")))
        assertEquals(setOf("client_properties.client_id", "client_properties.product"), mqtt.fields.keys.filter { it.startsWith("client_properties.") }.toSet(), "exactly client_id is added")
    }

    @Test
    fun `a client id that looks like a secret or holds a part of the held password is hidden and counted`() {
        for (hostile in HostileValues.ALL) {
            val guarded = SecretGuard.guardConnection(record("MQTT 5-0", mapOf("client_id" to hostile.value)))
            assertEquals(SecretGuard.HIDDEN, guarded.fields["client_properties.client_id"], hostile.value)
            assertEquals(1, guarded.hidden)
        }
        val held = SecretGuard.guardConnection(record("MQTT 5-0", mapOf("client_id" to "dev-${HostileValues.HELD_JWT_PART}")), HostileValues.HELD_JWT)
        assertEquals(SecretGuard.HIDDEN, held.fields["client_properties.client_id"])
    }

    @Test
    fun `the texts of a stream row, connection name, user, reference and consumer name, are hidden by redactAll, in order, with the count`() {
        for (hostile in HostileValues.ALL) {
            val guarded = SecretGuard.redactAll(listOf("10.0.4.21:51234 -> 10.0.0.5:5551", hostile.value, "svc-orders", hostile.value), HostileValues.HELD_JWT)
            assertEquals(listOf("10.0.4.21:51234 -> 10.0.0.5:5551", SecretGuard.HIDDEN, "svc-orders", SecretGuard.HIDDEN), guarded.values)
            assertEquals(2, guarded.hidden)
            assertTrue(guarded.values.none { it.contains(hostile.fragment) })
        }
    }
}
