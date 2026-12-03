package dev.caerbannog.datarabbit

import dev.caerbannog.core.access.SecretGuard
import dev.caerbannog.core.mqtt.MqttClientRow
import dev.caerbannog.core.mqtt.MqttSubscription
import dev.caerbannog.core.streams.CatalogResult
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * M10-07c step 2 (test developer): the real `ManagementMqttCatalog` over a recording plain server guards the finished rows with the held password, AFTER the subscription join and the
 * offline merge (the join key is the raw client id). Red until step 3. `ManagementJsonMqttTest` and `ManagementMqttCatalogTest` stay untouched. Fixtures are invented.
 */
class ManagementMqttCatalogGuardTest {
    private val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJkZXZpY2UtMDEifQ.c2lnbmF0dXJlLW5vdC1yZWFs"
    private val jwt2 = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJkZXZpY2UtMDIifQ.b3RoZXItc2lnbmF0dXJl"
    private val held = "correct-horse-battery"
    private val hidden = SecretGuard.HIDDEN
    private val connectionsPath = "/api/connections"
    private val bindingsPath = "/api/bindings/%2F"

    private fun connection(clientId: String?, user: String = "svc-iot", name: String = "10.0.0.1:50000 -> 10.0.0.5:1883") = """
        {"name": "$name", "user": "$user", "vhost": "/", "protocol": "MQTT 5-0", "peer_host": "10.0.0.1", "peer_port": 50000, "ssl": false, "connected_at": 1712345678000,
         "client_properties": {${if (clientId != null) "\"client_id\": \"$clientId\"" else ""}}}
    """.trimIndent()

    private fun binding(clientId: String, routingKey: String, qos: Int = 1) = """
        {"source": "amq.topic", "vhost": "/", "destination": "mqtt-subscription-${clientId}qos$qos", "destination_type": "queue", "routing_key": "$routingKey"}
    """.trimIndent()

    private fun list(
        connections: List<String>,
        bindings: List<String> = emptyList(),
        secret: String? = held,
    ): Pair<List<MqttClientRow>, List<String>> {
        val routes = mapOf(connectionsPath to (200 to "[${connections.joinToString(",")}]"), bindingsPath to (200 to "[${bindings.joinToString(",")}]"))
        PlainManagementServer(routes).use { server ->
            val requests = ManagementRequests("http://127.0.0.1:${server.port}", BrokerTransport.Plain)
            val http = ManagementHttp(TlsSupport.buildHttpClient(BrokerTransport.Plain, 5_000), "user", "pass")
            try {
                val result = runBlocking { withTimeout(5_000) { ManagementMqttCatalog(http, requests, heldSecret = { secret }).listClients("/") } }
                assertTrue(result is CatalogResult.Success, "expected Success, was $result")
                return (result as CatalogResult.Success).value to server.seen.map { "${it.method} ${it.rawPath}" }
            } finally {
                http.close()
            }
        }
    }

    @Test
    fun `a hostile client id is hidden and its subscriptions still join on the raw id`() {
        val (rows, _) = list(listOf(connection(jwt)), listOf(binding(jwt, "sensors.temp")))
        val row = rows.single()
        assertEquals(hidden, row.clientId)
        assertEquals("hidden-1", row.rowKey)
        assertEquals(1, row.hiddenValues)
        assertEquals(listOf(MqttSubscription("sensors/temp", 1)), row.subscriptions, "the join ran before the guard")
        assertEquals("svc-iot", row.username)
        assertTrue(row.connected)
    }

    @Test
    fun `a hostile client id of an offline client, taken from a binding destination, is hidden`() {
        val (rows, _) = list(listOf(connection("sensor-01")), listOf(binding("sensor-01", "a.b"), binding(jwt, "sensors.off")))
        assertEquals(2, rows.size)
        val offline = rows.single { !it.connected }
        assertEquals(hidden, offline.clientId)
        assertEquals("hidden-1", offline.rowKey)
        assertEquals(1, offline.hiddenValues)
        assertEquals(listOf(MqttSubscription("sensors/off", 1)), offline.subscriptions)
        assertEquals("sensor-01", rows.single { it.connected }.clientId, "the ordinary client is untouched")
    }

    @Test
    fun `an offline client id that holds the held password is hidden`() {
        val (rows, _) = list(emptyList(), listOf(binding("dev-$held-01", "a.b")))
        assertEquals(hidden, rows.single().clientId)
    }

    @Test
    fun `a hostile subscription topic is hidden and counted`() {
        val (rows, _) = list(
            listOf(connection("sensor-01")),
            listOf(binding("sensor-01", "token=abc123.x"), binding("sensor-01", "sensors.temp", qos = 0), binding("sensor-01", "dev.$held", qos = 2)),
        )
        val row = rows.single()
        assertEquals("sensor-01", row.clientId)
        assertEquals("sensor-01", row.rowKey)
        assertEquals(2, row.hiddenValues)
        assertEquals(listOf(hidden, "sensors/temp", hidden), row.subscriptions.map { it.topic })
        assertEquals(listOf(1, 0, 2), row.subscriptions.map { it.qos })
    }

    @Test
    fun `a user that holds a 7 character window of the held password is hidden, a 6 character one is not`() {
        val (rows, _) = list(listOf(connection("a", user = "svc-battery-1"), connection("b", user = "svc-attery-1")))
        assertEquals(hidden, rows[0].username)
        assertEquals(1, rows[0].hiddenValues)
        assertEquals("svc-attery-1", rows[1].username)
        assertEquals(0, rows[1].hiddenValues)
    }

    @Test
    fun `a short held password hides only an equal client id`() {
        val (rows, _) = list(listOf(connection("pw12"), connection("pw12-device")), secret = "pw12")
        assertEquals(hidden, rows[0].clientId)
        assertEquals("pw12-device", rows[1].clientId)
    }

    @Test
    fun `no held password still hides a secret shape`() {
        val (rows, _) = list(listOf(connection(jwt)), secret = null)
        assertEquals(hidden, rows.single().clientId)
    }

    @Test
    fun `a hostile connection name is hidden, and so is a client id that falls back to it`() {
        val (rows, _) = list(listOf(connection(null, name = "Bearer abcdef")))
        val row = rows.single()
        assertEquals(hidden, row.connectionName)
        assertEquals(hidden, row.clientId, "no client_id: the id is the connection name, guarded as an id")
        assertEquals(2, row.hiddenValues)
    }

    @Test
    fun `two hostile ids, one active and one offline, stay two rows with their own subscriptions and distinct keys`() {
        val (rows, _) = list(
            listOf(connection(jwt), connection("ordinary")),
            listOf(binding(jwt, "sensors.a"), binding(jwt2, "sensors.b"), binding("ordinary", "x.y")),
        )
        assertEquals(3, rows.size)
        val hiddenRows = rows.filter { it.clientId == hidden }
        assertEquals(2, hiddenRows.size)
        assertEquals(2, hiddenRows.map { it.rowKey }.toSet().size, "keys: ${hiddenRows.map { it.rowKey }}")
        assertEquals(listOf("hidden-1", "hidden-2"), hiddenRows.map { it.rowKey }, "in the order the broker listed them: active rows first, then the offline ones")
        assertEquals(setOf("sensors/a", "sensors/b"), hiddenRows.flatMap { it.subscriptions }.map { it.topic }.toSet())
        assertEquals("ordinary", rows.single { it.clientId != hidden }.rowKey)
    }

    @Test
    fun `an ordinary row is exactly what the pure parser gives`() {
        val connections = "[${connection("sensor-01")}]"
        val bindings = "[${binding("sensor-01", "telemetry.temperature")}]"
        val expected = (ManagementJson.parseMqttClients(connections, bindings, "/") as CatalogResult.Success).value
        val (rows, _) = list(listOf(connection("sensor-01")), listOf(binding("sensor-01", "telemetry.temperature")))
        assertEquals(expected, rows)
        assertEquals(0, rows.single().hiddenValues)
        assertEquals("sensor-01", rows.single().rowKey)
    }

    @Test
    fun `neither the token nor the held password is anywhere in the result, and the catalog still sends GET only`() {
        val (rows, seen) = list(
            listOf(connection(jwt, user = "u-$held", name = "token=zzz999"), connection("sensor-01")),
            listOf(binding(jwt, "t.$held"), binding("sensor-01", "token=qq88"), binding(jwt2, "off.line")),
        )
        val text = rows.toString()
        for (secret in listOf(jwt, jwt2, held, "zzz999", "qq88", "eyJ")) assertFalse(text.contains(secret), "$secret in $text")
        assertEquals(listOf("GET $connectionsPath", "GET $bindingsPath"), seen, "no new request, GET only")
    }

    // --- ruling 1 (architect, after step 2): the topic translation must not hide a JWT. The RAW routing key, it with %2E read as ".", and the translated topic are all scanned. ---

    private val dotted = jwt
    private val encoded = jwt.replace(".", "%2E")

    private fun topicsFor(routingKey: String): Pair<MqttClientRow, List<String>> {
        val (rows, seen) = list(listOf(connection("sensor-01")), listOf(binding("sensor-01", routingKey)))
        return rows.single() to seen
    }

    @Test
    fun `a JWT as the whole routing key is hidden, counted once, and nowhere in the result`() {
        val (row, _) = topicsFor(dotted)
        assertEquals(hidden, row.subscriptions.single().topic)
        assertTrue(row.subscriptions.single().hidden)
        assertEquals(1, row.subscriptions.single().qos)
        assertEquals(1, row.hiddenValues, "once, although the parser and the guard may both see it")
        assertFalse(row.toString().contains("eyJ"), row.toString())
    }

    @Test
    fun `a JWT as one part of a longer routing key is hidden`() {
        val (row, _) = topicsFor("devices.$dotted.status")
        assertEquals(hidden, row.subscriptions.single().topic)
        assertEquals(1, row.hiddenValues)
        assertFalse(row.toString().contains("eyJ"), row.toString())
    }

    @Test
    fun `a JWT with the dots encoded as percent 2E is hidden, whole or inside a longer key`() {
        for (key in listOf(encoded, "devices.$encoded.status")) {
            val (row, _) = topicsFor(key)
            assertEquals(hidden, row.subscriptions.single().topic, key)
            assertEquals(1, row.hiddenValues, key)
            assertFalse(row.toString().contains("eyJ"), row.toString())
        }
    }

    @Test
    fun `token equals in a routing key and a held password window in a routing key are hidden`() {
        val (row, _) = list(
            listOf(connection("sensor-01")),
            listOf(binding("sensor-01", "devices.token=abc123"), binding("sensor-01", "devices.x-$held-y", qos = 0), binding("sensor-01", "telemetry.temperature", qos = 2)),
        )
        val subs = row.single().subscriptions
        assertEquals(listOf(hidden, hidden, "telemetry/temperature"), subs.map { it.topic })
        assertEquals(listOf(true, true, false), subs.map { it.hidden })
        assertEquals(2, row.single().hiddenValues)
    }

    @Test
    fun `an ordinary routing key still becomes the topic and nothing is flagged`() {
        val (row, _) = topicsFor("telemetry.temperature")
        assertEquals(MqttSubscription("telemetry/temperature", 1), row.subscriptions.single())
        assertFalse(row.subscriptions.single().hidden)
        assertEquals(0, row.hiddenValues)
    }

    @Test
    fun `a heldSecret lambda that returns null still hides a JWT topic and counts it`() {
        val (rows, _) = list(listOf(connection("sensor-01")), listOf(binding("sensor-01", "devices.$dotted.status")), secret = null)
        val row = rows.single()
        assertEquals(hidden, row.subscriptions.single().topic)
        assertTrue(row.subscriptions.single().hidden)
        assertEquals(1, row.hiddenValues)
        assertFalse(row.toString().contains("eyJ"), row.toString())
    }

    @Test
    fun `a JWT topic of an offline client and an active one both count, end to end`() {
        val (rows, seen) = list(
            listOf(connection("sensor-01")),
            listOf(binding("sensor-01", "a.$dotted"), binding("offline-01", "b.$encoded")),
        )
        assertEquals(listOf(1, 1), rows.map { it.hiddenValues })
        assertEquals(listOf("GET $connectionsPath", "GET $bindingsPath"), seen)
        assertFalse(rows.toString().contains("eyJ"), rows.toString())
    }

    // --- step 4 exploratory: two different secret topics of one client with the same qos must stay two values (the parser dedupes equal subscriptions) ---

    @Test
    fun `two different secret topics of one client and one qos are counted as two values`() {
        val (rows, _) = list(
            listOf(connection("sensor-01")),
            listOf(binding("sensor-01", "a.token=one"), binding("sensor-01", "b.token=two"), binding("sensor-01", "ok.t")),
        )
        val row = rows.single()
        assertEquals(3, row.subscriptions.size, "three bindings are three subscriptions: ${row.subscriptions}")
        assertEquals(2, row.hiddenValues, "two topics were hidden")
    }
}
