package dev.caerbannog.core.access

import dev.caerbannog.core.access.fakes.HostileValues
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * M10-06 part A step 2: `SecretGuard.guardConsumer` and the connection and channel allow-lists the Clients tab relies on, one field at a time (brief "allow-list entries added one field
 * at a time"). Shapes are those measured by the spike (fixtures `s-f-consumers-A`, `s-e-channels-A`, `s-n-connections-secret-shaped-names`), written inline. Red until `guardConsumer` is built
 * (today a stub that keeps nothing); the connection and channel cases are green (M10-02 allow-list) and stay as the negative tests of the list.
 */
class SecretGuardClientsTest {
    private fun obj(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    private val consumer = """
        {"arguments":{"x-note":"n"},"ack_required":false,"active":true,"activity_status":"up",
         "channel_details":{"connection_name":"192.168.65.1:25935 -> 172.17.0.3:5672","name":"192.168.65.1:25935 -> 172.17.0.3:5672 (1)","node":"rabbit@n1","number":1,
           "peer_host":"192.168.65.1","peer_port":25935,"user":"i-mgmt"},
         "consumer_tag":"consumer-imgmt","consumer_timeout":1800000,"exclusive":false,"prefetch_count":20,"queue":{"name":"q.imgmt","vhost":"/orders"}}
    """.trimIndent()

    @Test
    fun `a consumer keeps exactly the nine allow-listed fields, flattened`() {
        val kept = SecretGuard.guardConsumer(obj(consumer))
        assertEquals(
            mapOf(
                "consumer_tag" to "consumer-imgmt", "active" to "true", "prefetch_count" to "20", "queue.name" to "q.imgmt", "queue.vhost" to "/orders",
                "channel_details.name" to "192.168.65.1:25935 -> 172.17.0.3:5672 (1)", "channel_details.number" to "1",
                "channel_details.connection_name" to "192.168.65.1:25935 -> 172.17.0.3:5672", "channel_details.user" to "i-mgmt",
            ),
            kept.fields,
        )
        assertEquals(0, kept.hidden)
    }

    @Test
    fun `a consumer drops every field that is not on the list, one by one`() {
        val kept = SecretGuard.guardConsumer(obj(consumer)).fields.keys
        for (dropped in listOf("arguments", "ack_required", "activity_status", "consumer_timeout", "exclusive", "channel_details.node", "channel_details.peer_host", "channel_details.peer_port")) {
            assertFalse(dropped in kept || kept.any { it.startsWith("$dropped.") }, "$dropped must not be kept: $kept")
        }
        assertFalse(kept.any { it.startsWith("arguments") }, "$kept")
    }

    @Test
    fun `a consumer value that looks like a secret is hidden whole and counted, in every kept field`() {
        for (h in HostileValues.ALL) {
            val record = obj(consumer.replace("consumer-imgmt", h.value))
            val kept = SecretGuard.guardConsumer(record)
            assertEquals(SecretGuard.HIDDEN, kept.fields["consumer_tag"], h.value)
            assertEquals(1, kept.hidden, h.value)
            assertFalse(kept.fields.values.any { h.fragment in it }, h.value)
        }
        val user = SecretGuard.guardConsumer(obj(consumer.replace("i-mgmt", HostileValues.JWT.value)))
        assertEquals(SecretGuard.HIDDEN, user.fields["channel_details.user"])
        val queue = SecretGuard.guardConsumer(obj(consumer.replace("q.imgmt", HostileValues.URI_WITH_CREDENTIALS.value)))
        assertEquals(SecretGuard.HIDDEN, queue.fields["queue.name"])
    }

    @Test
    fun `a consumer that holds the held password is hidden, and nothing but scalars is kept`() {
        val held = HostileValues.HELD_JWT
        val kept = SecretGuard.guardConsumer(obj(consumer.replace("consumer-imgmt", "x-${HostileValues.HELD_JWT_PART}")), held)
        assertEquals(SecretGuard.HIDDEN, kept.fields["consumer_tag"])
        val nonScalar = SecretGuard.guardConsumer(obj("""{"consumer_tag":{"a":1},"active":null,"queue":"not-an-object","channel_details":[1]}"""))
        assertEquals(emptyMap(), nonScalar.fields, "objects, nulls and arrays in a scalar place are dropped, never kept as text")
    }

    @Test
    fun `a connection record keeps the allow-listed fields and four client properties, and drops password, internal_note and the rest`() {
        val record = obj(
            """{"name":"n","user":"u","vhost":"/","node":"nd","state":"running","protocol":"AMQP 0-9-1","peer_host":"h","peer_port":5,"connected_at":1,"channels":2,"auth_mechanism":"PLAIN","ssl":true,
               "user_provided_name":"upn","recv_oct":1,"peer_cert_subject":"CN=x","garbage_collection":{"minor_gcs":1},
               "client_properties":{"product":"P","version":"1","platform":"L","connection_name":"cn","password":"hunter2","internal_note":"n","capabilities":{"a":true},"note":"password=x"}}""",
        )
        val kept = SecretGuard.guardConnection(record).fields
        assertEquals(
            setOf("name", "user", "vhost", "node", "state", "protocol", "peer_host", "peer_port", "connected_at", "channels", "auth_mechanism", "ssl", "user_provided_name",
                "client_properties.product", "client_properties.version", "client_properties.platform", "client_properties.connection_name"),
            kept.keys,
        )
        assertFalse(kept.values.any { "hunter2" in it || "password=x" in it })
    }

    @Test
    fun `user_provided_name is scanned like connection_name, both are counted`() {
        val record = obj("""{"name":"n","user":"u","user_provided_name":"${HostileValues.JWT.value}","client_properties":{"connection_name":"${HostileValues.JWT.value}"}}""")
        val kept = SecretGuard.guardConnection(record)
        assertEquals(SecretGuard.HIDDEN, kept.fields["user_provided_name"])
        assertEquals(SecretGuard.HIDDEN, kept.fields["client_properties.connection_name"])
        assertEquals(2, kept.hidden)
    }

    @Test
    fun `a channel record keeps the allow-listed fields and the three connection details, nothing else`() {
        val record = obj(
            """{"name":"c (1)","user":"u","vhost":"/","node":"nd","state":"running","prefetch_count":0,"message_stats":{"publish":1},"user_who_performed_action":"u",
               "connection_details":{"name":"c","peer_host":"h","peer_port":5,"connection_name":"x"}}""",
        )
        assertEquals(
            setOf("name", "user", "vhost", "node", "state", "connection_details.name", "connection_details.peer_host", "connection_details.peer_port"),
            SecretGuard.guardChannel(record).fields.keys,
        )
    }
}
