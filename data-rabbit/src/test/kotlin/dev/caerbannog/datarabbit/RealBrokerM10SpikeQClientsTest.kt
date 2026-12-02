package dev.caerbannog.datarabbit

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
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
import java.io.ByteArrayOutputStream
import java.net.Socket

/**
 * M10-07 step 0, spike S-Q (docs/tasks/M10-07-clients-streams-and-mqtt.md "Scope"). Records, on the pinned 4.x broker (`BrokerImages.CURRENT_4X`, 4.4.1 today):
 * 1. what `GET /api/connections` holds for an MQTT 5 client and for an MQTT 3.1.1 client with the client id `sensor-7`: keys of `client_properties`, whether `client_id` is among them,
 *    `protocol`, `peer_host`, `peer_port`, `ssl`, `user`, `auth_mechanism`, `type` (decides Q-07-1 a or the fallback b);
 * 2. whether `/api/stream/publishers/{vhost}/{stream}` and `/api/stream/consumers/{vhost}` list only the own rows for a user with ONLY the `management` tag, or everyone's.
 * Facts only (lines `[S-Q]` in `build/m10-00-facts.txt`); the asserts check that the measurement happened, never what the broker answered.
 * Run: `./gradlew :data-rabbit:brokerSpikeTest --tests '*RealBrokerM10SpikeQClients*'`. Run once on 2026-12-02 (the first pass read still-settling rows, so the second waits for settled ones).
 */
@Tag("broker")
@Tag("spike")
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RealBrokerM10SpikeQClientsTest {
    private lateinit var env: AccessEnv

    @BeforeAll
    fun start() {
        env = AccessEnv("Q", accessBroker().also { it.start() })
        env.addUser("q-mgmt", "management", "/")
        env.addUser("q-admin", "administrator", "/")
        AccessFacts.note("S-Q", "image=${BrokerImages.CURRENT_4X}")
    }

    @AfterAll
    fun stop() { runCatching { env.container.stop() } }

    private fun mqttConnections(): List<JsonObject> =
        env.admin("GET", "/api/connections").arr.orEmpty().map { it.jsonObject }.filter { it.field("protocol").startsWith("MQTT", ignoreCase = true) }

    private fun describe(label: String, c: JsonObject) {
        val props = c["client_properties"] as? JsonObject
        AccessFacts.note(
            "S-Q",
            "$label: protocol=${c.field("protocol")} type=${c.field("type")} user=${c.field("user")} auth_mechanism=${c.field("auth_mechanism")} peer_host=${c.field("peer_host")} " +
                "peer_port=${c.field("peer_port")} ssl=${c.field("ssl")} name=${c.field("name")} user_provided_name=${c.field("user_provided_name")} " +
                "client_properties_keys=[${props?.keyList() ?: "<absent>"}] client_id_in_client_properties=${props?.containsKey("client_id")} connection_keys=[${c.keyList()}]",
        )
    }

    @Test
    fun `an MQTT 5 client and an MQTT 3 1 1 client with the id sensor-7 as the connection list shows them`() {
        val v5 = MqttClient("tcp://${env.host}:${env.mqttPort()}", "sensor-7", MemoryPersistence())
        v5.connect(MqttConnectionOptions().apply { isCleanStart = true; userName = "q-admin"; password = ACCESS_PASSWORD.toByteArray() })
        try {
            val seen = env.awaitJson("the MQTT 5 connection", "/api/connections") { reply -> reply.arr.orEmpty().any { it.jsonObject.field("protocol").startsWith("MQTT", true) } }
            assertTrue(seen.ok)
            mqttConnections().forEach { describe("MQTT 5 (Paho v5, id sensor-7)", it) }
        } finally {
            runCatching { v5.disconnect() }; runCatching { v5.close(true) }
        }
        awaitUntil("the MQTT 5 connection is gone") { mqttConnections().isEmpty() }
        Socket(env.host, env.mqttPort()).use { socket ->
            socket.getOutputStream().apply { write(mqtt311Connect("sensor-7", "q-admin", ACCESS_PASSWORD)); flush() }
            val connack = ByteArray(4)
            check(socket.getInputStream().readNBytes(connack, 0, 4) == 4) { "no CONNACK" }
            AccessFacts.note("S-Q", "MQTT 3.1.1 CONNACK bytes=${connack.joinToString(",") { (it.toInt() and 0xff).toString() }} (32,2,0,0 is accepted)")
            awaitUntil("the MQTT 3.1.1 connection") { mqttConnections().isNotEmpty() }
            mqttConnections().forEach { describe("MQTT 3.1.1 (raw CONNECT, id sensor-7)", it) }
        }
    }

    @Test
    fun `stream publishers and consumers as a user with only the management tag, own and foreign rows`() {
        val own = LiveClients(env, Persona("q-mgmt", "q-mgmt", ACCESS_PASSWORD, false, "/"), "qown", withStreamAndMqtt = true).open()
        // The foreign rows: an administrator with its own stream publisher and consumer.
        val foreignStreams = LiveClients(env, Persona("q-admin", "q-admin", ACCESS_PASSWORD, false, "/"), "qforeign", withStreamAndMqtt = true).open()
        try {
            val mgmt = AccessAuth.Basic("q-mgmt", ACCESS_PASSWORD)
            for (stream in listOf(own.stream, foreignStreams.stream)) {
                // Settled rows only: a row whose connection_details is still {} has no user yet (settling, spec "Management API facts").
                env.awaitJson("settled publishers of $stream as admin", "/api/stream/publishers/%2F/$stream") { r -> (r.arr?.size ?: 0) > 0 && r.arr.users().none { it == "<absent>" || it == "<no details>" } }
                val asAdmin = env.http.get("/api/stream/publishers/%2F/$stream", env.guest)
                val asMgmt = env.http.get("/api/stream/publishers/%2F/$stream", mgmt)
                AccessFacts.note("S-Q", "publishers of $stream: guest status=${asAdmin.status} users=${asAdmin.arr.users()}; management-only status=${asMgmt.status} users=${asMgmt.arr.users()} rows=${asMgmt.arr?.size} body-head=${asMgmt.body.take(120)}")
            }
            env.awaitJson("settled consumers as admin", "/api/stream/consumers/%2F") { r -> (r.arr?.size ?: 0) > 0 && r.arr.users().none { it == "<absent>" || it == "<no details>" } }
            val consumersAdmin = env.http.get("/api/stream/consumers/%2F", env.guest)
            val consumersMgmt = env.http.get("/api/stream/consumers/%2F", mgmt)
            AccessFacts.note("S-Q", "consumers of the vhost: guest status=${consumersAdmin.status} users=${consumersAdmin.arr.users()}; management-only status=${consumersMgmt.status} users=${consumersMgmt.arr.users()}")
        } finally {
            foreignStreams.close(); own.close()
        }
    }

    private fun JsonArray?.users(): List<String> = this.orEmpty().map { (it as? JsonObject)?.get("connection_details")?.jsonObject?.field("user") ?: "<no details>" }

    /** A hand-built MQTT 3.1.1 CONNECT (protocol level 4), clean session, user name and password. */
    private fun mqtt311Connect(clientId: String, user: String, password: String): ByteArray {
        fun str(s: String) = s.toByteArray().let { byteArrayOf((it.size shr 8).toByte(), it.size.toByte()) + it }
        val body = ByteArrayOutputStream().apply {
            write(str("MQTT")); write(4); write(0xC2); write(0); write(60)
            write(str(clientId)); write(str(user)); write(str(password))
        }.toByteArray()
        check(body.size < 128) { "remaining length would need two bytes" }
        return byteArrayOf(0x10, body.size.toByte()) + body
    }
}
