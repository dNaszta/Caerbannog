package dev.caerbannog.datarabbit

import dev.caerbannog.core.access.AccessResult
import dev.caerbannog.core.connections.ConnectionFailureReason
import dev.caerbannog.core.connections.ConnectionProfile
import dev.caerbannog.core.connections.OpenResult
import dev.caerbannog.core.connections.SecretStore
import dev.caerbannog.core.streams.CatalogResult
import dev.caerbannog.core.streams.StreamListRequest
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Collections

/**
 * M10-10 part 2 step 2b (test developer), p2-1, no Docker. Spike S-L2 measured that a refused credential (wrong password, bad signature, garbage AND an expired token) is the byte-equal
 * 401 `{"error":"not_authorized","reason":"Not_Authorized"}` (American spelling, underscore), while every permission refusal has a British `not_authorised` body (`Not management user`,
 * `Not administrator user`, `Access refused.`) or is a 404. Owner decision D-B (2026-12-05): the app says "Sign-in refused" for the first and never "Token expired". Contract:
 *   ManagementErrors.map(status: Int, body: String, on404: CatalogResult.Failure): a 401 whose parsed `reason` is EXACTLY `Not_Authorized` is CatalogResult.SignInRefused; every other
 *   401 (also an unparsable or empty body) and every 403 stays NotAuthorised; 404 -> on404; 400 -> BadPaging; the rest Unexpected. The body is never kept.
 *   CatalogResult.SignInRefused and AccessResult.SignInRefused are data objects: no body text can sit in toString.
 *   ManagementStreamCatalog, ManagementTopologyCatalog and ManagementAccessGateway (read, andThen, asAccess, plugins) pass it on; the connect probe (RabbitMqConnectionGateway) is unchanged.
 * The bodies below are the ones recorded in `fixtures/m10-00/s-l2-matrix.txt`.
 */
class ManagementSignInRefusedTest {
    private val refused = """{"error":"not_authorized","reason":"Not_Authorized"}"""
    private val notManagementUser = """{"error":"not_authorised","reason":"Not management user"}"""
    private val notAdministrator = """{"error":"not_authorised","reason":"Not administrator user"}"""
    private val accessRefused = """{"error":"not_authorised","reason":"Access refused."}"""
    private val notFound = """{"error":"not_found","reason":"Not Found"}"""

    private val profile = ConnectionProfile(
        name = "prod", host = "broker.example", virtualHost = "/", username = "svc", managementPort = 15671, streamPort = 5551, tls = true,
    )

    private val methods: MutableList<HttpMethod> = Collections.synchronizedList(ArrayList())

    private fun engine(status: Int, body: String): MockEngine = MockEngine { request ->
        methods += request.method
        respond(body, HttpStatusCode.fromValue(status), headersOf("Content-Type", "application/json"))
    }

    private fun <T> http(status: Int, body: String, block: suspend (ManagementHttp, ManagementRequests) -> T): T =
        ManagementHttp(HttpClient(engine(status, body)), "svc", "pw").use { http ->
            runBlocking { block(http, ManagementRequests.forProfile(profile)) }
        }

    private fun streams(status: Int, body: String): CatalogResult<*> =
        http(status, body) { h, r -> ManagementStreamCatalog(h, r).listStreams(StreamListRequest(vhost = "/")) }

    private fun capabilities(status: Int, body: String): CatalogResult<*> =
        http(status, body) { h, r -> ManagementStreamCatalog(h, r).capabilities() }

    private fun topology(status: Int, body: String): CatalogResult<*> =
        http(status, body) { h, r -> ManagementTopologyCatalog(h, r).vhosts() }

    private fun access(status: Int, body: String, call: suspend (ManagementAccessGateway) -> AccessResult<*>): AccessResult<*> =
        http(status, body) { h, r -> call(ManagementAccessGateway(h, r, "4.4.1")) }

    // ---- ManagementErrors.map ----------------------------------------------------------------------------------

    @Test
    fun `a 401 whose reason is exactly Not_Authorized is SignInRefused`() =
        assertEquals(CatalogResult.SignInRefused, ManagementErrors.map(401, refused, CatalogResult.NotFound))

    @Test
    fun `every other 401 stays NotAuthorised, the safe existing side`() {
        val others = listOf(
            notManagementUser, notAdministrator, accessRefused,
            "", "not json", "{}", "[]", "null",
            """{"reason":"not_authorized"}""", """{"reason":"Not_authorized"}""", """{"reason":"not authorized"}""", """{"reason":"Not_Authorized "}""", """{"reason":" Not_Authorized"}""",
            """{"reason":"Not_Authorized!"}""", """{"reason":["Not_Authorized"]}""", """{"reason":null}""", """{"reason":5}""", """{"reason":{"x":"Not_Authorized"}}""",
            """{"error":"Not_Authorized"}""", """{"error":"not_authorized"}""", """{"Reason":"Not_Authorized"}""",
        )
        for (body in others) {
            assertEquals(CatalogResult.NotAuthorised, ManagementErrors.map(401, body, CatalogResult.NotFound), "body <$body>")
        }
    }

    @Test
    fun `the reason is read as JSON, so a body that only contains the words is not the refusal`() {
        assertEquals(CatalogResult.NotAuthorised, ManagementErrors.map(401, "Not_Authorized", CatalogResult.NotFound), "bare text")
        assertEquals(CatalogResult.NotAuthorised, ManagementErrors.map(401, """{"note":"reason Not_Authorized"}""", CatalogResult.NotFound))
        assertEquals(CatalogResult.NotAuthorised, ManagementErrors.map(401, "[" .repeat(5000) + "]".repeat(5000), CatalogResult.NotFound), "deeply nested junk is not understood")
    }

    @Test
    fun `403 is NotAuthorised even with the refusal body, 404 follows on404, 400 and the rest are unchanged`() {
        assertEquals(CatalogResult.NotAuthorised, ManagementErrors.map(403, refused, CatalogResult.NotFound))
        assertEquals(CatalogResult.NotAuthorised, ManagementErrors.map(403, "", CatalogResult.NotFound))
        assertEquals(CatalogResult.NotFound, ManagementErrors.map(404, notFound, CatalogResult.NotFound))
        assertEquals(CatalogResult.PluginMissing, ManagementErrors.map(404, refused, CatalogResult.PluginMissing), "a 404 never becomes a refused sign-in")
        assertEquals(CatalogResult.BadPaging, ManagementErrors.map(400, refused, CatalogResult.NotFound))
        for (status in listOf(500, 502, 503, 504, 418, 302)) {
            assertEquals(CatalogResult.Unexpected, ManagementErrors.map(status, refused, CatalogResult.NotFound), "status $status with the refusal body")
        }
    }

    @Test
    fun `the status 200 range never yields SignInRefused whatever the body says`() {
        for (status in listOf(200, 201, 204)) {
            assertNotEquals(CatalogResult.SignInRefused, ManagementErrors.map(status, refused, CatalogResult.NotFound), "status $status")
        }
    }

    @Test
    fun `map never answers TokenExpired, whatever the status and body (the real app cannot observe an expiry)`() {
        val statuses = listOf(200, 400, 401, 403, 404, 500)
        val bodies = listOf(refused, notManagementUser, notAdministrator, accessRefused, """{"reason":"credential expired"}""", """{"reason":"token expired"}""", "Token expired", "")
        for (s in statuses) for (b in bodies) {
            assertNotEquals(CatalogResult.TokenExpired, ManagementErrors.map(s, b, CatalogResult.NotFound), "status $s body <$b>")
        }
    }

    @Test
    fun `map takes the status, the body and the meaning of a 404, in that order`() {
        val signature = ManagementErrors::class.java.declaredMethods.single { it.name == "map" }
        assertEquals(listOf(Int::class.javaPrimitiveType, String::class.java, CatalogResult.Failure::class.java), signature.parameterTypes.toList())
    }

    // ---- the three gateways over a stubbed ManagementHttp ---------------------------------------------------------

    @Test
    fun `the stream catalog answers SignInRefused for the refusal body on a data call and on capabilities`() {
        assertEquals(CatalogResult.SignInRefused, streams(401, refused))
        assertEquals(CatalogResult.SignInRefused, capabilities(401, refused), "the whoami of the capability call is a refused credential too")
    }

    @Test
    fun `the stream catalog keeps NotAuthorised for the permission bodies and a missing management tag stays visibility NONE`() {
        assertEquals(CatalogResult.NotAuthorised, streams(401, notAdministrator))
        assertEquals(CatalogResult.NotAuthorised, streams(401, accessRefused))
        assertEquals(CatalogResult.NotAuthorised, streams(401, notManagementUser))
        assertEquals(CatalogResult.NotAuthorised, streams(403, refused))
        assertEquals(CatalogResult.NotAuthorised, streams(401, ""))
        assertEquals(CatalogResult.NotAuthorised, streams(401, "garbage"))
        val tagless = capabilities(401, notManagementUser)
        assertTrue(tagless is CatalogResult.Success<*>, "Not management user at the capability call is still a successful answer (visibility NONE): $tagless")
    }

    @Test
    fun `the topology catalog answers SignInRefused for the refusal body and keeps the other paths`() {
        assertEquals(CatalogResult.SignInRefused, topology(401, refused))
        assertEquals(CatalogResult.NotAuthorised, topology(401, notAdministrator))
        assertEquals(CatalogResult.NotAuthorised, topology(401, accessRefused))
        assertEquals(CatalogResult.NotAuthorised, topology(401, notManagementUser))
        assertEquals(CatalogResult.NotAuthorised, topology(403, refused))
        assertEquals(CatalogResult.NotAuthorised, topology(401, ""))
        assertNotEquals(CatalogResult.SignInRefused, topology(404, notFound))
    }

    @Test
    fun `the access gateway answers SignInRefused for the refusal body on every read`() {
        val reads: List<suspend (ManagementAccessGateway) -> AccessResult<*>> = listOf(
            { it.whoAmI() }, { it.virtualHosts() }, { it.users() }, { it.permissionsOf("svc") }, { it.plugins() }, { it.streamClients("/", "s") },
        )
        reads.forEachIndexed { i, call -> assertEquals(AccessResult.SignInRefused, access(401, refused, call), "read #$i") }
    }

    @Test
    fun `the access gateway keeps NoManagementTag, NotAuthorised and NotFound where they were`() {
        assertEquals(AccessResult.NoManagementTag, access(401, notManagementUser) { it.whoAmI() })
        assertEquals(AccessResult.NotAuthorised, access(401, notAdministrator) { it.users() })
        assertEquals(AccessResult.NotAuthorised, access(401, accessRefused) { it.users() })
        assertEquals(AccessResult.NotAuthorised, access(403, refused) { it.users() })
        assertEquals(AccessResult.NotAuthorised, access(401, "") { it.users() })
        assertEquals(AccessResult.NotAuthorised, access(401, "garbage") { it.users() })
        assertEquals(AccessResult.NotFound, access(404, notFound) { it.permissionsOf("svc") })
        assertEquals(AccessResult.NotAuthorised, access(401, notManagementUser) { it.plugins() }, "the node list rule: any 401 other than a refused credential is not readable")
    }

    @Test
    fun `no result carries body text or a token`() {
        val all = listOf(
            streams(401, refused), capabilities(401, refused), topology(401, refused),
            access(401, refused) { it.whoAmI() }, access(401, refused) { it.permissionsOf("svc") }, access(401, accessRefused) { it.users() },
        )
        for (result in all) {
            val text = result.toString()
            assertFalse(text.contains("Not_Authorized") || text.contains("not_authorized") || text.contains("Access refused") || text.contains("{"), "body text in: $text")
            assertFalse(text.contains("eyJ"), text)
            assertTrue(text.length < 40, "a typed object, not a text: $text")
        }
        assertEquals("SignInRefused", CatalogResult.SignInRefused.toString())
        assertEquals("SignInRefused", AccessResult.SignInRefused.toString())
    }

    @Test
    fun `only GET requests are sent`() {
        streams(401, refused); topology(401, refused); access(401, refused) { it.permissionsOf("svc") }
        assertTrue(methods.isNotEmpty())
        assertEquals(setOf(HttpMethod.Get), methods.toSet(), "methods seen: $methods")
    }

    // ---- the connect probe is unchanged ------------------------------------------------------------------------------

    private class Store : SecretStore {
        override fun store(profileName: String, password: String) = Unit
        override fun retrieve(profileName: String): String = "Hunter2-do-not-log-4711"
        override fun delete(profileName: String) = Unit
    }

    private fun connect(status: Int, body: String): OpenResult {
        val plain = profile.copy(name = "gw-plain", host = "127.0.0.1", tls = false, streamPort = 1)
        return PlainManagementServer(mapOf("/api/whoami" to (status to body))).use { server ->
            runBlocking { withTimeout(30_000) { RabbitMqConnectionGateway(Store()) {}.open(plain.copy(managementPort = server.port)) } }
        }
    }

    @Test
    fun `at connect the refusal body is still CREDENTIALS_REFUSED, Not management user still lets Connect through, other 401 and 403 unchanged`() {
        assertEquals(OpenResult.Failed(ConnectionFailureReason.CREDENTIALS_REFUSED), connect(401, refused))
        assertEquals(OpenResult.Failed(ConnectionFailureReason.CREDENTIALS_REFUSED), connect(401, notAdministrator))
        assertEquals(OpenResult.Failed(ConnectionFailureReason.CREDENTIALS_REFUSED), connect(401, ""))
        assertEquals(OpenResult.Failed(ConnectionFailureReason.CREDENTIALS_REFUSED), connect(403, refused))
    }
}
