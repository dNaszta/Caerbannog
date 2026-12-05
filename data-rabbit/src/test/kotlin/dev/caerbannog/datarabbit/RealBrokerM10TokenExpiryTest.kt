package dev.caerbannog.datarabbit

import dev.caerbannog.core.access.AccessResult
import dev.caerbannog.core.access.WhoAmI
import dev.caerbannog.core.connections.ConnectionProfile
import dev.caerbannog.core.streams.CatalogResult
import dev.caerbannog.core.streams.StreamListRequest
import dev.caerbannog.core.streams.Visibility
import io.ktor.client.plugins.api.createClientPlugin
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.TestMethodOrder
import org.testcontainers.junit.jupiter.Testcontainers
import java.net.URI
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * M10-10 part 2 step 2b (test developer), p2-4, brief `docs/tasks/M10-10p2-token-expiry-live.md` (e) and scenario "A real broker refusing an expired token mid-session shows
 * Sign-in refused and never Token expired" (feature 13, tag @broker, @m10-10). Live regression half, NOT a spike and OUTSIDE the M10-09 gate (`RealBrokerM10GateTest` is untouched).
 * A real RabbitMQ 4.4.1 (`BrokerImages.CURRENT_4X`) with the OAuth 2 backend of the other M10 classes (`accessBroker`, `AccessSpike*`); a token that lives 25 s; bounded polling only.
 * Under test: the app's own `ManagementStreamCatalog`, `ManagementTopologyCatalog` and `ManagementAccessGateway` over ONE recording `ManagementHttp` per reader (every request of the class
 * goes into [allSeen]). The six pins of the brief:
 *   1. before expiry the app's calls answer (whoami 200, a data call 200);
 *   2. after expiry the SAME calls answer SignInRefused, never TokenExpired (the type is asserted);
 *   3. a wrong internal password, a bad signature, an unknown key and garbage give the same SignInRefused (the app cannot tell, by design: spike S-L2);
 *   4. the paths that stay: no management tag is NoManagementTag / NotAuthorised and never SignInRefused; `Not administrator user` is NotAuthorised; a missing permission (404) is NotFound;
 *   5. every request the class sent is a GET;
 *   6. no token, payload, key or password text in any result string (scanned with `AccessSecrets`); the class deletes its users.
 * Safety: the product only GETs; the spikes' raw `env.admin` calls are the TEST's own set-up and are never recorded as product requests.
 * Run: `./gradlew :data-rabbit:brokerTest --tests '*RealBrokerM10TokenExpiryTest*'`. Red until the typed SignInRefused is built (p2-1).
 */
@Tag("broker")
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class RealBrokerM10TokenExpiryTest {
    private lateinit var env: AccessEnv
    private val run = UUID.randomUUID().toString().take(8)
    private val rs = ACCESS_RESOURCE_SERVER
    private val fullScopes = listOf("$rs.tag:administrator", "$rs.configure:%2F/*", "$rs.write:%2F/*", "$rs.read:%2F/*")
    private val users = mutableListOf<String>()
    private var leaksAtStart = 0

    /** Every request of every reader of this class. */
    private val allSeen = CopyOnWriteArrayList<String>()

    /** Every result of the class as text, for pin 6. */
    private val resultTexts = CopyOnWriteArrayList<String>()

    private class RecorderConfig { var sink: (String) -> Unit = {} }

    private val recorder = createClientPlugin("m10-10p2-recorder", ::RecorderConfig) {
        val sink = pluginConfig.sink
        onRequest { request, _ -> sink("${request.method.value} ${URI(request.url.buildString()).rawPath.orEmpty()}") }
    }

    @BeforeAll
    fun start() {
        leaksAtStart = AccessSecrets.leaks.size // AccessSecrets is JVM-wide: other live classes (the M10-09 gate puts tokens into names on purpose) add to it
        env = AccessEnv("M10-10p2", accessBroker().also { it.start() })
    }

    @AfterAll
    fun stop() {
        if (::env.isInitialized) {
            users.asReversed().forEach { runCatching { env.deleteUser(it) } }
            runCatching { env.container.stop() }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------------------------- helpers

    /** One signed-in reader: the three product gateways over one recording [ManagementHttp] (plain listener of the throwaway broker, "Use TLS" off). */
    private inner class Rig(val user: String, val secret: String) : AutoCloseable {
        private val client = TlsSupport.buildHttpClient(BrokerTransport.Plain, 10_000, 30_000).config {
            install(recorder) { sink = { allSeen += it } }
        }
        val http = ManagementHttp(client, user, secret)
        private val profile = ConnectionProfile(
            name = "te", host = env.host, virtualHost = "/", username = user, streamPort = env.streamPort(), managementPort = env.container.getMappedPort(15672), tls = false,
        )
        val requests = ManagementRequests.forProfile(profile)
        val access = ManagementAccessGateway(http, requests, "4.4.1") { secret }
        val streams = ManagementStreamCatalog(http, requests)
        val topology = ManagementTopologyCatalog(http, requests)

        override fun close() = http.close()
    }

    /** One result per call of the three families that a screen or a tool makes mid-session, by name. */
    private class Answers(val streams: Map<String, CatalogResult<*>>, val topology: Map<String, CatalogResult<*>>, val access: Map<String, AccessResult<*>>) {
        fun all(): Map<String, Any> = streams.mapKeys { "stream:${it.key}" } + topology.mapKeys { "topology:${it.key}" } + access.mapKeys { "access:${it.key}" }
    }

    private fun ask(rig: Rig, permissionsOf: String = rig.user): Answers = runBlocking {
        Answers(
            streams = linkedMapOf(
                "listStreams" to rig.streams.listStreams(StreamListRequest(vhost = "/")),
                "streamDetail" to rig.streams.streamDetail("/", "te-no-such-stream"),
                "capabilities" to rig.streams.capabilities(),
            ),
            topology = linkedMapOf(
                "vhosts" to rig.topology.vhosts(),
                "queues" to rig.topology.queues("/", 1),
                "exchanges" to rig.topology.exchanges("/"),
            ),
            access = linkedMapOf(
                "whoAmI" to rig.access.whoAmI(),
                "virtualHosts" to rig.access.virtualHosts(),
                "users" to rig.access.users(),
                "plugins" to rig.access.plugins(),
                "permissionsOf" to rig.access.permissionsOf(permissionsOf),
            ),
        ).also { a -> a.all().forEach { (k, v) -> resultTexts += "$k=$v" } }
    }

    private fun assertNeverTokenExpired(answers: Answers, label: String) = answers.all().forEach { (call, result) ->
        assertFalse(result == CatalogResult.TokenExpired || result == AccessResult.TokenExpired, "$label $call: the real app never says Token expired, got $result")
    }

    private fun assertAllSignInRefused(answers: Answers, label: String) {
        assertNeverTokenExpired(answers, label)
        answers.streams.forEach { (call, r) -> assertEquals(CatalogResult.SignInRefused, r, "$label stream:$call") }
        answers.topology.forEach { (call, r) -> assertEquals(CatalogResult.SignInRefused, r, "$label topology:$call") }
        answers.access.forEach { (call, r) -> assertEquals(AccessResult.SignInRefused, r, "$label access:$call") }
    }

    private fun uniq(prefix: String) = "$prefix-$run"

    // ---------------------------------------------------------------------------------------------------------------------------------- pins 1 and 2

    @Test
    @Order(1)
    fun `a token that expires mid-session works before and is Sign-in refused after on every gateway, never Token expired`() {
        val sub = uniq("te-sub")
        val token = accessToken(sub, fullScopes, expiresInSeconds = 25)
        Rig(sub, token).use { rig ->
            // pin 1: before expiry
            val whoami = runBlocking { rig.http.get(rig.requests.whoami()) }
            assertTrue(whoami is ManagementReply.Response && whoami.status == 200, "before expiry whoami must be 200, got $whoami")
            val before = ask(rig)
            assertTrue(before.access.getValue("whoAmI") is AccessResult.Loaded<*>, "before expiry whoAmI: ${before.access["whoAmI"]}")
            assertTrue((before.access.getValue("whoAmI") as AccessResult.Loaded<*>).value.let { it is WhoAmI && !it.isInternalUser }, "a token user")
            assertTrue(before.streams.getValue("listStreams") is CatalogResult.Success<*>, "before expiry listStreams: ${before.streams["listStreams"]}")
            assertTrue(before.topology.getValue("vhosts") is CatalogResult.Success<*>, "before expiry vhosts: ${before.topology["vhosts"]}")
            assertTrue(before.topology.getValue("queues") is CatalogResult.Success<*>, "before expiry queues: ${before.topology["queues"]}")
            assertEquals(Visibility.FULL, (before.streams.getValue("capabilities") as CatalogResult.Success<*>).value.let { (it as dev.caerbannog.core.streams.Capabilities).visibility })
            assertNeverTokenExpired(before, "before expiry")

            // the end of the token: bounded polling on the app's own call, no fixed sleep
            awaitUntil("the management API to refuse the 25 s token", timeoutSeconds = 60) { runBlocking { rig.access.whoAmI() } !is AccessResult.Loaded<*> }

            // pin 2: the same calls now
            assertAllSignInRefused(ask(rig), "after expiry")
            val again = runBlocking { rig.http.get(rig.requests.whoami()) }
            assertTrue(again is ManagementReply.Response && again.status == 401, "after expiry whoami must be 401, got $again")
        }
    }

    // ---------------------------------------------------------------------------------------------------------------------------------- pin 3

    @Test
    @Order(2)
    fun `a wrong password, a bad signature, an unknown key, garbage and an unknown user all give the same Sign-in refused`() {
        val internal = uniq("te-int")
        env.addUser(internal, "administrator", "/"); users += internal
        val rigs = linkedMapOf(
            "wrong internal password" to Rig(internal, "wrong-password-$run"),
            "bad signature" to Rig(uniq("te-b"), accessToken(uniq("te-b"), fullScopes, signWith = AccessKeys.other)),
            "unknown kid" to Rig(uniq("te-c"), accessToken(uniq("te-c"), fullScopes, kid = "no-such-key")),
            "garbage text" to Rig(uniq("te-d"), "this-is-not-a-jwt-$run"),
            "user that does not exist" to Rig(uniq("te-nobody"), "wrong-$run"),
            "token minted already expired" to Rig(uniq("te-e"), accessToken(uniq("te-e"), fullScopes, expiresInSeconds = -60)),
        )
        try {
            rigs.forEach { (label, rig) -> assertAllSignInRefused(ask(rig), label) }
        } finally {
            rigs.values.forEach { it.close() }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------------------------- pin 4

    @Test
    @Order(3)
    fun `the paths that stay are not a refused sign-in, no management tag, Not administrator user and a missing permission`() {
        // an internal user without a management tag: 401 `Not management user`
        val notag = uniq("te-notag")
        env.addUser(notag, "", "/"); users += notag
        Rig(notag, ACCESS_PASSWORD).use { rig ->
            val a = ask(rig)
            assertNeverTokenExpired(a, "no tag")
            assertEquals(AccessResult.NoManagementTag, a.access.getValue("whoAmI"), "access whoAmI")
            assertEquals(CatalogResult.NotAuthorised, a.streams.getValue("listStreams"), "stream list of a user without the tag")
            assertEquals(CatalogResult.NotAuthorised, a.topology.getValue("vhosts"), "topology of a user without the tag")
            val caps = (a.streams.getValue("capabilities") as? CatalogResult.Success<*>)?.value as? dev.caerbannog.core.streams.Capabilities
            assertEquals(Visibility.NONE, caps?.visibility, "the capability probe still lets a user without the tag through (visibility NONE)")
            a.all().forEach { (call, r) -> assertTrue(r != CatalogResult.SignInRefused && r != AccessResult.SignInRefused, "$call must not be SignInRefused: $r") }
        }

        // a token user with the tag `management` and read on `/`: an administrator-only call is `Not administrator user`
        val mgmt = uniq("te-mgmt")
        Rig(mgmt, accessToken(mgmt, listOf("$rs.tag:management", "$rs.read:%2F/*"))).use { rig ->
            val a = ask(rig)
            assertNeverTokenExpired(a, "management tag")
            assertEquals(AccessResult.NotAuthorised, a.access.getValue("users"), "GET /api/users with the management tag only")
            assertTrue(a.access.getValue("whoAmI") is AccessResult.Loaded<*>, "whoami still works: ${a.access["whoAmI"]}")
            a.all().forEach { (call, r) -> assertTrue(r != CatalogResult.SignInRefused && r != AccessResult.SignInRefused, "$call must not be SignInRefused: $r") }
        }

        // a token user with the tag `management` and NO permission on `/`: the broker answers 404 for the vhost
        val noperm = uniq("te-noperm")
        Rig(noperm, accessToken(noperm, listOf("$rs.tag:management", "$rs.read:%2Fother-$run/*"))).use { rig ->
            val a = ask(rig)
            assertNeverTokenExpired(a, "no permission on /")
            assertEquals(CatalogResult.NotFound, a.topology.getValue("queues"), "queues of a vhost the token has no permission on")
            assertEquals(CatalogResult.NotFound, a.streams.getValue("streamDetail"), "stream detail in a vhost the token has no permission on")
            a.all().forEach { (call, r) -> assertTrue(r != CatalogResult.SignInRefused && r != AccessResult.SignInRefused, "$call must not be SignInRefused: $r") }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------------------------- pins 5 and 6

    @Test
    @Order(9)
    fun `every request of this class was a GET and no result text holds a token, a key or a password`() {
        assertTrue(allSeen.isNotEmpty(), "the earlier tests of this class must have sent requests (run the whole class)")
        val notGet = allSeen.filter { !it.startsWith("GET ") }
        assertTrue(notGet.isEmpty(), "the app must only GET, saw: $notGet")

        AccessSecrets.scan("M10-10p2 result texts", resultTexts.joinToString("\n"))
        val text = resultTexts.joinToString("\n")
        fun offending(vararg needles: String) = resultTexts.filter { line -> needles.any { it in line } }.map { it.take(160) }
        assertTrue(offending("eyJ").isEmpty(), "a token shape in a result text: ${offending("eyJ")}")
        assertTrue(offending(ACCESS_PASSWORD, "wrong-password-$run").isEmpty(), "a password in a result text: ${offending(ACCESS_PASSWORD, "wrong-password-$run")}")
        assertTrue(offending("Not_Authorized", "not_authorized", "Not management user", "{\"").isEmpty(), "a broker body in a result text: ${offending("Not_Authorized", "not_authorized", "Not management user", "{\"")}")
        assertTrue(AccessSecrets.leaks.drop(leaksAtStart).none { it.startsWith("M10-10p2") }, "leaks: ${AccessSecrets.leaks.drop(leaksAtStart)}")
    }
}
