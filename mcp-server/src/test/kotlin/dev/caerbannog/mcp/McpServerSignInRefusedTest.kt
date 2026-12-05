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
import dev.caerbannog.core.streams.CatalogResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * M10-10 part 2 step 2b, p2-3 (brief (d)): the MCP server answers a refused credential (`CatalogResult.SignInRefused`, the 401 `Not_Authorized`) with the text "Sign-in refused"
 * and `isError`: no token claim ("expired"), no broker body, no password, nothing about permissions. `NotAuthorised` keeps its own text. No new tool, no new field.
 */
class McpServerSignInRefusedTest {
    private val json = Json { ignoreUnknownKeys = true }

    private class Repo(val profiles: MutableList<ConnectionProfile>) : ConnectionProfileRepository {
        override fun list(): List<ConnectionProfile> = profiles
        override fun add(profile: ConnectionProfile): SaveConnectionResult { profiles += profile; return SaveConnectionResult.Saved(profile) }
        override fun update(profile: ConnectionProfile): SaveConnectionResult = SaveConnectionResult.Saved(profile)
        override fun delete(name: String) { profiles.removeAll { it.name == name } }
    }

    private object Reachable : BrokerReachabilityChecker {
        override suspend fun check(profile: ConnectionProfile) = ConnectionCheckResult.BothReachable
    }

    private val streamCatalog = FakeStreamCatalog()
    private val mqttCatalog = FakeMqttCatalog()
    private val profile = ConnectionProfile(name = "mqtt-prof", host = "localhost", virtualHost = "/", username = "user", tls = true, mqttPort = 8883)

    private val server = McpServer(
        profileRepository = Repo(mutableListOf(profile)),
        connectionChecker = Reachable,
        streamCatalogProvider = { _, _ -> streamCatalog },
        streamOffsetsProvider = { _, _ -> FakeStreamOffsets() },
        topologyCatalogProvider = { _, _ -> FakeTopologyCatalog() },
        mqttCatalogProvider = { _, _ -> mqttCatalog },
    )

    private fun call(tool: String): Pair<Boolean, String> {
        val request = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$tool","arguments":{"profile":"mqtt-prof","vhost":"/"}}}"""
        val result = json.parseToJsonElement(server.handleRequest(request)!!).jsonObject["result"]!!.jsonObject
        val text = result["content"]!!.jsonArray.first().jsonObject["text"]!!.jsonPrimitive.content
        return (result["isError"]?.jsonPrimitive?.booleanOrNull == true) to text
    }

    private fun assertSaysSignInRefused(text: String) {
        assertTrue(text.contains("Sign-in refused"), "text was: $text")
        assertFalse(text.contains("expire", ignoreCase = true), "no token claim: $text")
        assertFalse(text.contains("Not_Authorized") || text.contains("not_authorized") || text.contains("SignInRefused") || text.contains("{"), "no body, no type name: $text")
        assertFalse(text.contains("Not authorized", ignoreCase = true) || text.contains("Not authorised", ignoreCase = true), "not the permission text: $text")
        assertFalse(text.contains("Failed to list"), "not the catch-all: $text")
    }

    @Test
    fun `list streams with a refused credential says Sign-in refused as an error`() {
        streamCatalog.signInRefused = true
        val (isError, text) = call("caerbannog_list_streams")
        assertTrue(isError)
        assertSaysSignInRefused(text)
    }

    @Test
    fun `list MQTT clients with a refused credential says Sign-in refused as an error`() {
        mqttCatalog.result = CatalogResult.SignInRefused
        val (isError, text) = call("caerbannog_list_mqtt_clients")
        assertTrue(isError)
        assertSaysSignInRefused(text)
    }

    @Test
    fun `a bare NotAuthorised keeps its own text`() {
        streamCatalog.failCall("listStreams", CatalogResult.NotAuthorised)
        val (isError, text) = call("caerbannog_list_streams")
        assertTrue(isError)
        assertEquals("Not authorized to list streams on '/'", text)

        mqttCatalog.result = CatalogResult.NotAuthorised
        assertEquals("Not authorised to list MQTT clients on vhost '/'", call("caerbannog_list_mqtt_clients").second)
    }
}
