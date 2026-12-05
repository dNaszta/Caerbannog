package dev.caerbannog.datarabbit

import dev.caerbannog.core.access.AccessResult
import dev.caerbannog.core.access.OAuthPlugin
import dev.caerbannog.core.connections.ConnectionProfile
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.ConnectException
import java.util.Collections

/**
 * M10-05 step 2 (test developer), no network: `plugins()` of the access gateway (`GET /api/nodes`) on the answers CAPTURED by the spike M10-00 S-C (fixtures `s-c-nodes-A`,
 * 98 keys, the plugin listed; `s-c-nodes-D-as-t-admin`, 6 keys, the answer a node gives right after its start). The strict parse rule of the brief: Loaded only when EVERY node lists
 * `rabbitmq_auth_backend_oauth2`; a node without the key `enabled_plugins` is never read as "not loaded"; a 401 is NotAuthorised and never a sign-in refusal.
 * Hand-written, and said so where it is used: the NotLoaded and multi-node bodies (the captured answer edited), and the error bodies. The monitoring-tag answer was captured by M10-09 (G1, `s-c-nodes-monitoring-internal`:
 * the same 98 keys and the plugin listed, as for the administrator). Red until `ManagementAccessGateway.plugins()` is built (today a stub that answers Unreachable).
 */
class ManagementAccessGatewayNodesTest {
    private companion object {
        const val PLUGIN = "rabbitmq_auth_backend_oauth2"
    }

    private class Seen {
        val methods: MutableList<HttpMethod> = Collections.synchronizedList(ArrayList())
        val urls: MutableList<String> = Collections.synchronizedList(ArrayList())
    }

    private class Recorded(val status: Int, val body: String)

    private val tlsProfile = ConnectionProfile(name = "prod", host = "broker.example", virtualHost = "/orders", username = "svc", managementPort = 15671, streamPort = 5551, tls = true)
    private val plainProfile = tlsProfile.copy(tls = false, managementPort = 15672)

    private fun fixture(name: String): Recorded {
        val root = Json.parseToJsonElement(FixtureFiles.text("m10-00/$name.json")).jsonObject
        return Recorded(root.getValue("status").jsonPrimitive.int, root.getValue("body").toString())
    }

    private fun <T> withGateway(
        answer: Recorded,
        seen: Seen = Seen(),
        profile: ConnectionProfile = tlsProfile,
        version: String? = "4.4.1",
        block: suspend (ManagementAccessGateway) -> T,
    ): T {
        val engine = MockEngine { request ->
            seen.methods += request.method
            seen.urls += request.url.toString()
            respond(answer.body, HttpStatusCode.fromValue(answer.status), headersOf("Content-Type", "application/json"))
        }
        return ManagementHttp(HttpClient(engine), "svc", "pw").use { http ->
            runBlocking { block(ManagementAccessGateway(http, ManagementRequests.forProfile(profile), version) { null }) }
        }
    }

    private fun plugins(answer: Recorded, profile: ConnectionProfile = tlsProfile): AccessResult<OAuthPlugin> = withGateway(answer, profile = profile) { it.plugins() }

    private fun node(name: String, enabled: List<String>?, applications: List<String>? = null, extra: Map<String, String> = emptyMap()): String =
        JsonObject(
            buildMap {
                put("name", JsonPrimitive(name))
                enabled?.let { list -> put("enabled_plugins", JsonArray(list.map { JsonPrimitive(it) })) }
                // `applications` entries are objects {name, description, version} on the real broker (fixture s-c-nodes-A), not strings.
                applications?.let { list -> put("applications", JsonArray(list.map { JsonObject(mapOf("name" to JsonPrimitive(it), "version" to JsonPrimitive("4.4.1"))) })) }
                extra.forEach { (k, v) -> put(k, JsonPrimitive(v)) }
            },
        ).toString()

    private fun nodes(vararg items: String) = Recorded(200, items.joinToString(prefix = "[", postfix = "]", separator = ","))

    // ---------------------------------------------------------------- the captured answers

    @Test
    fun `the captured answer that lists the plugin is Loaded`() {
        assertEquals(AccessResult.Loaded(OAuthPlugin.Loaded), plugins(fixture("s-c-nodes-A")))
    }

    @Test
    fun `the captured answer of a monitoring user (M10-09 G1, same 98 keys as the administrator's) is Loaded`() {
        assertEquals(AccessResult.Loaded(OAuthPlugin.Loaded), plugins(fixture("s-c-nodes-monitoring-internal")))
    }

    @Test
    fun `the captured answer with the plugin taken out of both lists is NotLoaded (hand-edited capture)`() {
        val captured = Json.parseToJsonElement(fixture("s-c-nodes-A").body) as JsonArray
        val edited = captured.map { element ->
            val obj = element.jsonObject
            JsonObject(obj.mapValues { (key, value) ->
                if (key == "enabled_plugins" || key == "applications") JsonArray((value as JsonArray).filter { entry -> ((entry as? JsonObject)?.get("name") ?: entry).jsonPrimitive.content != PLUGIN }) else value
            })
        }
        assertEquals(AccessResult.Loaded(OAuthPlugin.NotLoaded), plugins(Recorded(200, JsonArray(edited).toString())))
    }

    @Test
    fun `the 6-key answer of a node right after its start is Unexpected, never NotLoaded`() {
        val result = plugins(fixture("s-c-nodes-D-as-t-admin"))
        assertInstanceOf(AccessResult.Unexpected::class.java, result)
        assertFalse(result == AccessResult.Loaded(OAuthPlugin.NotLoaded), "a partial answer must never read as a missing plugin")
    }

    // ---------------------------------------------------------------- the rule over nodes

    @Test
    fun `a plugin listed only in applications still counts, as long as the node has the enabled_plugins key`() {
        assertEquals(AccessResult.Loaded(OAuthPlugin.Loaded), plugins(nodes(node("rabbit@a", enabled = listOf("rabbitmq_management"), applications = listOf(PLUGIN)))))
    }

    @Test
    fun `a plugin with a similar name does not count, the name must be the exact one`() {
        for (similar in listOf("oauth2_client", "rabbitmq_auth_backend_oauth2_extra", "rabbitmq_auth_backend_oauth", "RABBITMQ_AUTH_BACKEND_OAUTH2")) {
            assertEquals(
                AccessResult.Loaded(OAuthPlugin.NotLoaded),
                plugins(nodes(node("rabbit@a", enabled = listOf(similar), applications = listOf(similar)))),
                similar,
            )
        }
    }

    @Test
    fun `every node lists it is Loaded, none lists it is NotLoaded`() {
        assertEquals(AccessResult.Loaded(OAuthPlugin.Loaded), plugins(nodes(node("rabbit@a", listOf(PLUGIN)), node("rabbit@b", listOf(PLUGIN, "rabbitmq_stream")))))
        assertEquals(AccessResult.Loaded(OAuthPlugin.NotLoaded), plugins(nodes(node("rabbit@a", listOf("rabbitmq_management")), node("rabbit@b", emptyList()))))
    }

    @Test
    fun `nodes that differ are Unexpected with the fixed reason nodes differ`() {
        val result = plugins(nodes(node("rabbit@a", listOf(PLUGIN)), node("rabbit@b", listOf("rabbitmq_management"))))
        assertEquals(AccessResult.Unexpected("nodes differ"), result)
    }

    @Test
    fun `one node without enabled_plugins makes the whole answer Unexpected, even when the others have no plugin`() {
        for (items in listOf(
            arrayOf(node("rabbit@a", listOf("rabbitmq_management")), node("rabbit@b", enabled = null)),
            arrayOf(node("rabbit@a", listOf(PLUGIN)), node("rabbit@b", enabled = null, applications = listOf(PLUGIN))),
            arrayOf(node("rabbit@a", enabled = null)),
        )) {
            val result = plugins(nodes(*items))
            assertInstanceOf(AccessResult.Unexpected::class.java, result, items.joinToString())
        }
    }

    @Test
    fun `an empty list, a body that is not a list of nodes and an enabled_plugins that is not a list are Unexpected`() {
        for (body in listOf("[]", "{}", """{"name":"rabbit@a"}""", "[1,2]", "null", "not json", """[{"name":"rabbit@a","enabled_plugins":"$PLUGIN"}]""", """[{"name":"rabbit@a","enabled_plugins":null}]""")) {
            val result = plugins(Recorded(200, body))
            assertInstanceOf(AccessResult.Unexpected::class.java, result, "body $body")
        }
    }

    @Test
    fun `the reason of an unexpected answer is fixed text and holds nothing of the body`() {
        val body = """[{"name":"rabbit@a","enabled_plugins":"password=hunter2 eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ1In0.c2ln","config_files":["/etc/secret.conf"]}]"""
        val unexpected = assertInstanceOf(AccessResult.Unexpected::class.java, plugins(Recorded(200, body)))
        for (leaked in listOf("hunter2", "eyJ", "secret.conf", "rabbit@a")) assertFalse(unexpected.reason.contains(leaked), "'$leaked' is in the reason: ${unexpected.reason}")
    }

    // ---------------------------------------------------------------- nothing else of the answer is kept

    @Test
    fun `no other field of the answer is kept, in the result, its text or the output`() {
        val body = nodes(
            node(
                "rabbit@leaky", enabled = listOf(PLUGIN),
                extra = mapOf("config_files" to "/etc/rabbitmq/secret-credentials.conf", "auth_mechanisms" to "PLAIN-SECRET-MECH", "os_pid" to "4711", "log_files" to "/var/log/x"),
            ),
        )
        val result = plugins(body)
        assertEquals(AccessResult.Loaded(OAuthPlugin.Loaded), result)
        val shown = result.toString()
        for (leaked in listOf("leaky", "secret-credentials", "PLAIN-SECRET-MECH", "4711", "/var/log", "rabbitmq_")) assertFalse(shown.contains(leaked), "'$leaked' is in $shown")
        for (type in listOf(OAuthPlugin.Loaded::class.java, OAuthPlugin.NotLoaded::class.java)) {
            assertTrue(type.declaredFields.none { !java.lang.reflect.Modifier.isStatic(it.modifiers) }, "${type.simpleName} has a field that could hold node data")
        }
    }

    // ---------------------------------------------------------------- the request

    @Test
    fun `the request is one GET on api nodes with the profile's TLS scheme and management port`() {
        val tls = Seen()
        withGateway(fixture("s-c-nodes-A"), seen = tls, profile = tlsProfile) { it.plugins() }
        assertEquals(listOf(HttpMethod.Get), tls.methods)
        assertEquals(listOf("https://broker.example:15671/api/nodes"), tls.urls)
        val plain = Seen()
        withGateway(fixture("s-c-nodes-A"), seen = plain, profile = plainProfile) { it.plugins() }
        assertEquals(listOf(HttpMethod.Get), plain.methods)
        assertEquals(listOf("http://broker.example:15672/api/nodes"), plain.urls)
    }

    @Test
    fun `a known 3x broker is NotOffered and nothing is sent`() {
        for (version in listOf("3.13.7", "3.12.0", "3.8.35-rc.1")) {
            val seen = Seen()
            val result = withGateway(fixture("s-c-nodes-A"), seen = seen, version = version) { it.plugins() }
            assertEquals(AccessResult.NotOffered, result, version)
            assertEquals(emptyList<String>(), seen.urls, "a request went to a $version broker")
        }
    }

    // ---------------------------------------------------------------- the error mapping

    @Test
    fun `401 and 403 are NotAuthorised, never a failure of the sign-in and never a plugin answer`() {
        val notAdministrator = Recorded(401, """{"error":"not_authorised","reason":"Not administrator user"}""")
        assertEquals(AccessResult.NotAuthorised, plugins(notAdministrator))
        // M10-10 part 2 (changed ON PURPOSE): the reason `Not_Authorized` is a refused credential, not a permission refusal; the other 401 bodies stay NotAuthorised.
        assertEquals(AccessResult.SignInRefused, plugins(Recorded(401, """{"error":"not_authorised","reason":"Not_Authorized"}""")))
        assertEquals(AccessResult.NotAuthorised, plugins(Recorded(401, """{"error":"not_authorised","reason":"Access refused."}""")))
        assertEquals(AccessResult.NotAuthorised, plugins(Recorded(401, """{"error":"not_authorised","reason":"Not management user"}""")))
        assertEquals(AccessResult.NotAuthorised, plugins(Recorded(401, "garbage")))
        assertEquals(AccessResult.NotAuthorised, plugins(Recorded(403, """{"error":"not_authorised","reason":"forbidden"}""")))
    }

    @Test
    fun `other statuses are Unexpected with the status text only, and an unreachable broker is Unreachable`() {
        assertEquals(AccessResult.Unexpected("HTTP 404"), plugins(Recorded(404, """{"error":"not_found","reason":"Not Found"}""")))
        assertEquals(AccessResult.Unexpected("HTTP 500"), plugins(Recorded(500, """{"error":"x","reason":"password=hunter2 eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ1In0.c2ln"}""")))
        val result = ManagementHttp(HttpClient(MockEngine { throw ConnectException("refused") }), "svc", "pw").use { http ->
            runBlocking { ManagementAccessGateway(http, ManagementRequests.forProfile(tlsProfile), "4.4.1") { null }.plugins() }
        }
        assertEquals(AccessResult.Unreachable, result)
    }
}
