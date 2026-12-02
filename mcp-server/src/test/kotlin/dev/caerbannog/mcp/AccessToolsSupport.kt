package dev.caerbannog.mcp

import dev.caerbannog.core.access.AccessGateway
import dev.caerbannog.core.access.fakes.FakeAccessGateway
import dev.caerbannog.core.connections.BrokerReachabilityChecker
import dev.caerbannog.core.connections.ConnectionCheckResult
import dev.caerbannog.core.connections.ConnectionProfile
import dev.caerbannog.core.connections.ConnectionProfileRepository
import dev.caerbannog.core.connections.SaveConnectionResult
import dev.caerbannog.core.connections.fakes.FakeStreamCatalog
import dev.caerbannog.core.connections.fakes.FakeStreamOffsets
import dev.caerbannog.core.connections.fakes.FakeTopologyCatalog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * M10-08 step 2: the world of the three Access tool tests. A real `McpServer` with the Access gateway provider over `FakeAccessGateway` (core-testing), the same fake the core tests and the
 * Gherkin steps use. [providerCalls] records which profile the held connection was asked for, so a test can say "no connection was opened" (validation first) and "the profile's own TLS
 * setting reached the connection" (no fallback).
 */
internal class AccessToolsWorld(
    val fake: FakeAccessGateway = FakeAccessGateway(),
    val providerFails: Throwable? = null,
    withProvider: Boolean = true,
    val gateway: AccessGateway? = null,
) {
    private class Repo(val list: MutableList<ConnectionProfile>) : ConnectionProfileRepository {
        override fun list(): List<ConnectionProfile> = list
        override fun add(profile: ConnectionProfile): SaveConnectionResult { list += profile; return SaveConnectionResult.Saved(profile) }
        override fun update(profile: ConnectionProfile): SaveConnectionResult = SaveConnectionResult.Saved(profile)
        override fun delete(name: String) { list.removeAll { it.name == name } }
    }

    private object Reachable : BrokerReachabilityChecker {
        override suspend fun check(profile: ConnectionProfile) = ConnectionCheckResult.BothReachable
    }

    val prodEu = ConnectionProfile("prod-eu", "broker.internal", "/", "svc-orders", tls = true)
    val prodPlain = ConnectionProfile("prod-plain", "prod.internal", "/", "svc-orders", tls = false)
    val orders = ConnectionProfile("orders-eu", "broker.internal", "/orders", "svc-orders", tls = true)
    val providerCalls: MutableList<ConnectionProfile> = java.util.Collections.synchronizedList(ArrayList())

    val server = McpServer(
        profileRepository = Repo(mutableListOf(prodEu, prodPlain, orders)), connectionChecker = Reachable,
        streamCatalogProvider = { _, _ -> FakeStreamCatalog() }, streamOffsetsProvider = { _, _ -> FakeStreamOffsets() }, topologyCatalogProvider = { _, _ -> FakeTopologyCatalog() },
        accessGatewayProvider = if (withProvider) ({ p: ConnectionProfile -> providerCalls += p; providerFails?.let { throw it }; (gateway ?: fake) as AccessGateway }) else null,
    )

    init {
        fake.user = "svc-orders"
        fake.tags = listOf("monitoring")
        fake.listedVhosts = listOf("/", "/orders")
    }

    class Result(val isError: Boolean, val text: String) {
        /** The text as JSON; an assertion failure (not a parse exception) when it is not. */
        val json: JsonObject get() = try { Json.parseToJsonElement(text).jsonObject } catch (e: Exception) { throw AssertionError("expected a JSON object but the tool said (error=$isError): $text") }
    }

    fun call(tool: String, args: String): Result {
        val request = """{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"$tool","arguments":$args}}"""
        val response = server.handleRequest(request) ?: throw AssertionError("no response")
        val root = Json.parseToJsonElement(response).jsonObject
        val result = root["result"]?.jsonObject ?: throw AssertionError("a JSON-RPC error instead of a tool result: $response")
        val text = result["content"]!!.jsonArray.first().jsonObject["text"]!!.jsonPrimitive.content
        return Result(result["isError"]?.jsonPrimitive?.booleanOrNull ?: false, text)
    }

    fun toolList(): List<JsonObject> =
        Json.parseToJsonElement(server.handleRequest("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")!!).jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray.map { it.jsonObject }

    /** One listed tool, or an assertion failure that says which names are listed (never a NoSuchElementException). */
    fun tool(name: String): JsonObject = toolList().firstOrNull { it.str("name") == name } ?: throw AssertionError("tool $name is not listed: ${toolList().map { it.str("name") }}")

    fun requests(): List<String> = synchronized(fake.requests) { fake.requests.toList() }

    companion object {
        const val SUMMARY = "caerbannog_get_access_summary"
        const val CHECK = "caerbannog_check_access"
        const val CLIENTS = "caerbannog_list_clients"
    }
}

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.content?.toIntOrNull()
internal fun JsonObject.arr(key: String): JsonArray = this[key] as? JsonArray ?: throw AssertionError("no array '$key' in $this")
internal fun JsonObject.obj(key: String): JsonObject = this[key] as? JsonObject ?: throw AssertionError("no object '$key' in $this")
internal fun JsonElement.o(): JsonObject = this as? JsonObject ?: throw AssertionError("not an object: $this")
