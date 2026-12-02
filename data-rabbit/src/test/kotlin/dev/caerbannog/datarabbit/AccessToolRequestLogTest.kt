package dev.caerbannog.datarabbit

import dev.caerbannog.core.access.AccessGateway
import dev.caerbannog.core.access.AccessResult
import dev.caerbannog.core.access.AccessToolReads
import dev.caerbannog.core.access.CheckRequest
import dev.caerbannog.core.access.ClientsLimits
import dev.caerbannog.core.access.ClientsRequest
import dev.caerbannog.core.connections.ConnectionProfile
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Collections

/**
 * M10-08 step 2 (test developer), no network: the REAL access gateway over a Ktor MockEngine that records every request, driven by the shaping of the three MCP tools
 * (`AccessToolReads`: summary, check, clients by user / queue / stream). The brief's request-log rule (finding 4): GET only, no `/get`, no `shovels`, no `DELETE`, `PUT`, `POST`,
 * the paths of the Access contract and nothing else; 2,300 connections are pages 1 to 5, each `page_size=500`; `check` reads at most the permissions of ONE user (two GETs).
 * The first test pins the scripted broker itself (it must answer the gateway as intended, otherwise a later failure would be the script's); it passes today.
 */
class AccessToolRequestLogTest {
    private class Seen(val method: String, val path: String, val query: Map<String, String>) {
        override fun toString() = "$method $path${if (query.isEmpty()) "" else "?" + query.entries.joinToString("&") { "${it.key}=${it.value}" }}"
    }

    private val profile = ConnectionProfile(name = "prod", host = "broker.example", virtualHost = "/orders", username = "svc", managementPort = 15671, streamPort = 5551, tls = true)

    private fun obj(vararg pairs: Pair<String, Any?>) = JsonObject(pairs.associate { (k, v) -> k to when (v) { is Int -> JsonPrimitive(v); is Long -> JsonPrimitive(v); is Boolean -> JsonPrimitive(v); is String -> JsonPrimitive(v); is JsonArray -> v; is JsonObject -> v; else -> JsonPrimitive(v?.toString()) } })

    private fun connectionItem(n: Int) = obj(
        "name" to "10.0.4.${n % 250}:${40_000 + n} -> 10.0.0.5:5671", "user" to "svc-${n % 3}", "vhost" to "/", "node" to "rabbit@n1", "state" to "running", "protocol" to "AMQP 0-9-1",
        "peer_host" to "10.0.4.${n % 250}", "peer_port" to 40_000 + n, "connected_at" to 1_795_598_146_143L, "channels" to 1, "auth_mechanism" to "PLAIN", "ssl" to true,
        "client_properties" to obj("connection_name" to "c-$n"),
    )

    /** A broker with [connections] connections, an administrator connection user, one stream and one queue. Answers by method and path; anything else is a 404 (and is recorded). */
    private fun script(seen: MutableList<Seen>, connections: Int, tags: List<String> = listOf("administrator")): MockEngine = MockEngine { request ->
        val path = request.url.encodedPath
        val query = request.url.parameters.entries().associate { it.key to it.value.first() }
        seen += Seen(request.method.value, path, query)
        fun json(text: String, status: Int = 200) = respond(text, HttpStatusCode.fromValue(status), headersOf("Content-Type", "application/json"))
        when {
            request.method.value != "GET" -> json("{}", 405)
            path == "/api/whoami" -> json(obj("name" to "svc-orders", "tags" to JsonArray(tags.map(::JsonPrimitive)), "is_internal_user" to true).toString())
            path == "/api/vhosts" -> json(JsonArray(listOf(obj("name" to "/"), obj("name" to "/orders"))).toString())
            path == "/api/nodes" -> json(JsonArray(listOf(obj("name" to "rabbit@n1", "enabled_plugins" to JsonArray(listOf(JsonPrimitive("rabbitmq_management"))), "applications" to JsonArray(emptyList())))).toString())
            path == "/api/users/svc-orders/permissions" -> json(JsonArray(listOf(obj("user" to "svc-orders", "vhost" to "/orders", "configure" to ".*", "write" to "^ex\\..*", "read" to ".*"))).toString())
            path == "/api/users/svc-orders/topic-permissions" -> json("[]")
            path == "/api/connections" -> {
                val page = query["page"]?.toIntOrNull() ?: 1
                val from = (page - 1) * ClientsLimits.PAGE_SIZE
                val items = (from until minOf(connections, from + ClientsLimits.PAGE_SIZE)).map { connectionItem(it) }
                val pageCount = maxOf(1, (connections + ClientsLimits.PAGE_SIZE - 1) / ClientsLimits.PAGE_SIZE)
                json(obj("total_count" to connections, "item_count" to items.size, "filtered_count" to connections, "page" to page, "page_size" to ClientsLimits.PAGE_SIZE, "page_count" to pageCount, "items" to JsonArray(items)).toString())
            }
            path == "/api/consumers" -> json("[]")
            path == "/api/queues/%2Forders/orders" -> json(obj("name" to "orders", "vhost" to "/orders", "incoming" to JsonArray(emptyList())).toString())
            path == "/api/stream/publishers/%2Forders/events" -> json("[]")
            path == "/api/stream/consumers/%2Forders" -> json("[]")
            else -> json("{}", 404)
        }
    }

    private fun <T> withGateway(seen: MutableList<Seen>, connections: Int = 3, tags: List<String> = listOf("administrator"), block: suspend (AccessGateway) -> T): T =
        ManagementHttp(HttpClient(script(seen, connections, tags)), "svc", "pw").use { http ->
            runBlocking { block(ManagementAccessGateway(http, ManagementRequests.forProfile(profile), "4.4.1") { "pw" }) }
        }

    private val allowedPaths = listOf(
        Regex("/api/whoami"), Regex("/api/vhosts"), Regex("/api/nodes"), Regex("/api/users/[^/]+/permissions"), Regex("/api/users/[^/]+/topic-permissions"),
        Regex("/api/connections"), Regex("/api/consumers"), Regex("/api/queues/[^/]+/[^/]+"), Regex("/api/exchanges/[^/]+/[^/]+"),
        Regex("/api/stream/publishers/[^/]+/[^/]+"), Regex("/api/stream/consumers/[^/]+"),
    )

    private fun assertReadOnly(seen: List<Seen>, what: String) {
        assertTrue(seen.isNotEmpty(), "$what: nothing was sent, the test would prove nothing")
        for (s in seen) {
            assertEquals("GET", s.method, "$what: a ${s.method} was sent: $s")
            assertFalse(s.path.endsWith("/get") || s.path.contains("/get/"), "$what: a message endpoint was asked: $s")
            assertFalse(s.path.contains("shovel", ignoreCase = true), "$what: a shovel endpoint was asked: $s")
            assertFalse(s.path.contains("/api/parameters"), "$what: $s")
            assertTrue(allowedPaths.any { it.matches(s.path) }, "$what: a path outside the Access contract was asked: $s")
        }
    }

    @Test
    fun `the scripted broker answers the real gateway as intended`() {
        val seen = Collections.synchronizedList(ArrayList<Seen>())
        withGateway(seen, connections = 2300) { gateway ->
            val page = (gateway.connections(1) as? AccessResult.Loaded)?.value ?: throw AssertionError("page 1 was not read")
            assertEquals(500, page.items.size); assertEquals(5, page.pageCount); assertEquals(2300, page.totalCount)
            assertTrue(gateway.whoAmI() is AccessResult.Loaded)
            assertTrue(gateway.permissionsOf("svc-orders") is AccessResult.Loaded)
            assertTrue(gateway.consumers() is AccessResult.Loaded)
        }
    }

    @Test
    fun `summary sends GET requests to whoami, vhosts, nodes and, with permissions, the two permission lists of one user`() {
        val seen = Collections.synchronizedList(ArrayList<Seen>())
        withGateway(seen) { AccessToolReads(it).summary(null, includePermissions = true) }
        assertReadOnly(seen, "summary")
        assertEquals(listOf("GET /api/whoami", "GET /api/vhosts", "GET /api/nodes", "GET /api/users/svc-orders/permissions", "GET /api/users/svc-orders/topic-permissions"), seen.map { "${it.method} ${it.path}" })
    }

    @Test
    fun `check sends GET requests to whoami and the permissions of one user, nothing else`() {
        val seen = Collections.synchronizedList(ArrayList<Seen>())
        withGateway(seen) { AccessToolReads(it).check(CheckRequest("publish", "/orders", "ex.orders", "k", "svc-orders")) }
        assertReadOnly(seen, "check")
        assertEquals(listOf("GET /api/whoami", "GET /api/users/svc-orders/permissions", "GET /api/users/svc-orders/topic-permissions"), seen.map { "${it.method} ${it.path}" })
    }

    @Test
    fun `clients by user reads 2300 connections as pages 1 to 5 of 500 and one consumer list`() {
        val seen = Collections.synchronizedList(ArrayList<Seen>())
        withGateway(seen, connections = 2300) { AccessToolReads(it).clients(ClientsRequest(null, null, null, "/orders", null)) }
        assertReadOnly(seen, "clients by user")
        val pages = seen.filter { it.path == "/api/connections" }
        assertEquals(listOf("1", "2", "3", "4", "5"), pages.map { it.query["page"] })
        assertTrue(pages.all { it.query["page_size"] == "500" }, "each page asks for page_size=500: $pages")
        assertEquals(1, seen.count { it.path == "/api/consumers" })
    }

    @Test
    fun `clients of a queue read the consumer list and the queue, never a message`() {
        val seen = Collections.synchronizedList(ArrayList<Seen>())
        withGateway(seen) { AccessToolReads(it).clients(ClientsRequest(null, "orders", null, "/orders", null)) }
        assertReadOnly(seen, "clients of a queue")
        assertTrue(seen.none { it.path == "/api/connections" }, "no connection page in queue mode: $seen")
    }

    @Test
    fun `clients of a stream read the two stream lists of the existing catalog`() {
        val seen = Collections.synchronizedList(ArrayList<Seen>())
        withGateway(seen) { AccessToolReads(it).clients(ClientsRequest(null, null, "events", "/orders", null)) }
        assertReadOnly(seen, "clients of a stream")
        assertTrue(seen.any { it.path == "/api/stream/publishers/%2Forders/events" } && seen.any { it.path == "/api/stream/consumers/%2Forders" }, "asked: $seen")
        assertTrue(seen.none { it.path == "/api/connections" || it.path == "/api/consumers" }, "no connection or queue consumer list in stream mode: $seen")
    }
}
