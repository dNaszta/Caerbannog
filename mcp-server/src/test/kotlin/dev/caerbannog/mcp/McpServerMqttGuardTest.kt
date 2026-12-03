package dev.caerbannog.mcp

import dev.caerbannog.core.connections.BrokerReachabilityChecker
import dev.caerbannog.core.connections.ConnectionCheckResult
import dev.caerbannog.core.connections.ConnectionProfile
import dev.caerbannog.core.connections.ConnectionProfileRepository
import dev.caerbannog.core.connections.SaveConnectionResult
import dev.caerbannog.core.connections.fakes.FakeMqttCatalog
import dev.caerbannog.core.connections.fakes.FakeStreamCatalog
import dev.caerbannog.core.connections.fakes.FakeStreamOffsets
import dev.caerbannog.core.connections.fakes.FakeTopologyCatalog
import dev.caerbannog.core.mqtt.MqttClientRow
import dev.caerbannog.core.mqtt.MqttSubscription
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/**
 * M10-07c step 2 (test developer): `caerbannog_list_mqtt_clients` over a catalog that applies the guard (`FakeMqttCatalog.guardWithHeldSecret`, the same pure function the real catalog calls).
 * Contract: every existing key stays, one additive top-level key `hiddenValues` (Int, the sum over the rows, ALWAYS present, 0 when none); NO other new key (no hiddenNote: the helper of
 * M10-08 is private to `McpAccessTools`, brief decision 8). `McpServerTest` stays untouched. Red until step 3.
 */
class McpServerMqttGuardTest {
    private val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJkZXZpY2UtMDEifQ.c2lnbmF0dXJlLW5vdC1yZWFs"
    private val held = "correct-horse-battery"
    private val json = Json { ignoreUnknownKeys = true }

    private val profile = ConnectionProfile(name = "prod-eu", host = "prod-eu.example.com", virtualHost = "/", username = "guest", tls = true, mqttPort = 8883)
    private val catalog = FakeMqttCatalog().also { it.guardWithHeldSecret = { held } }

    private val server = McpServer(
        profileRepository = object : ConnectionProfileRepository {
            override fun list(): List<ConnectionProfile> = listOf(profile)
            override fun add(profile: ConnectionProfile) = SaveConnectionResult.Saved(profile)
            override fun update(profile: ConnectionProfile) = SaveConnectionResult.Saved(profile)
            override fun delete(name: String) {}
        },
        connectionChecker = object : BrokerReachabilityChecker {
            override suspend fun check(profile: ConnectionProfile): ConnectionCheckResult = ConnectionCheckResult.BothReachable
        },
        streamCatalogProvider = { _, _ -> FakeStreamCatalog() },
        streamOffsetsProvider = { _, _ -> FakeStreamOffsets() },
        topologyCatalogProvider = { _, _ -> FakeTopologyCatalog() },
        mqttCatalogProvider = { _, _ -> catalog },
    )

    private fun row(id: String, user: String = "svc-iot", subs: List<MqttSubscription> = emptyList()) = MqttClientRow(
        clientId = id, connectionName = "10.0.0.1:50000 -> 10.0.0.5:8883", vhost = "/", username = user, peerHost = "10.0.0.1", peerPort = 50000, protocol = "MQTT 5-0",
        connectedAt = 1000L, ssl = true, cleanSession = true, subscriptions = subs,
    )

    private fun call(): Pair<String, JsonObject> {
        val request = """{"jsonrpc":"2.0","id":9,"method":"tools/call","params":{"name":"caerbannog_list_mqtt_clients","arguments":{"profile":"prod-eu"}}}"""
        val answer = server.handleRequest(request)!!
        val text = json.parseToJsonElement(answer).jsonObject["result"]!!.jsonObject["content"]!!.jsonArray.first().jsonObject["text"]!!.jsonPrimitive.content
        return text to json.parseToJsonElement(text).jsonObject
    }

    private fun hidden(out: JsonObject): Int =
        (out["hiddenValues"] ?: org.junit.jupiter.api.Assertions.fail<Nothing>("the key hiddenValues is missing, keys: ${out.keys}")).jsonPrimitive.int

    @Test
    fun `a secret-shaped client id reads hidden and the token is nowhere in the result`() {
        catalog.clients += row(jwt, subs = listOf(MqttSubscription("sensors/temp", 1)))
        val (text, out) = call()
        val client = out["clients"]!!.jsonArray.single().jsonObject
        assertEquals("hidden", client["clientId"]!!.jsonPrimitive.content)
        assertEquals("sensors/temp", client["subscriptions"]!!.jsonArray.single().jsonObject["topic"]!!.jsonPrimitive.content)
        assertFalse(text.contains(jwt) || text.contains("eyJ"), text)
        assertEquals(1, hidden(out))
    }

    @Test
    fun `an ordinary client keeps every existing key and hiddenValues is 0, always present`() {
        catalog.clients += row("sensor-01", subs = listOf(MqttSubscription("sensors/temp", 1)))
        val (_, out) = call()
        assertEquals(setOf("profile", "vhost", "clientCount", "clients", "hiddenValues"), out.keys, "one additive key, nothing else")
        assertEquals(0, hidden(out))
        val client = out["clients"]!!.jsonArray.single().jsonObject
        assertEquals(setOf("clientId", "username", "peerHost", "peerPort", "protocol", "connected", "cleanSession", "subscriptions"), client.keys)
        assertEquals("sensor-01", client["clientId"]!!.jsonPrimitive.content)
    }

    @Test
    fun `no client at all still has hiddenValues 0`() {
        val (_, out) = call()
        assertEquals(0, out["clientCount"]!!.jsonPrimitive.int)
        assertEquals(0, hidden(out))
    }

    @Test
    fun `hiddenValues sums ids, users and topics over all clients and every client is still listed`() {
        catalog.clients += row(jwt, subs = listOf(MqttSubscription("sensors/a", 1)))
        catalog.clients += row("Bearer other-token", subs = listOf(MqttSubscription("sensors/b", 0)))
        catalog.clients += row("sensor-01", user = "token=abc", subs = listOf(MqttSubscription("t/$held", 1), MqttSubscription("ok/t", 0)))
        val (text, out) = call()
        assertEquals(3, out["clientCount"]!!.jsonPrimitive.int)
        assertEquals(1 + 1 + 2, hidden(out), "two ids, one user, one topic")
        val clients = out["clients"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("hidden", "hidden", "sensor-01"), clients.map { it["clientId"]!!.jsonPrimitive.content })
        assertEquals("hidden", clients[2]["username"]!!.jsonPrimitive.content)
        for (secret in listOf(jwt, "Bearer", "token=abc", held, "correct-horse")) assertFalse(text.contains(secret), "$secret in $text")
    }
}
