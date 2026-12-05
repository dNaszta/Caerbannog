package dev.caerbannog.datarabbit

import com.rabbitmq.stream.Address
import com.rabbitmq.stream.Environment
import com.rabbitmq.stream.OffsetSpecification
import com.rabbitmq.stream.Resource
import com.rabbitmq.stream.StreamException
import com.rabbitmq.stream.impl.Client
import dev.caerbannog.core.access.AccessResult
import dev.caerbannog.core.access.SecretGuard
import dev.caerbannog.core.browser.BrowseStart
import dev.caerbannog.core.connections.ConnectionProfile
import dev.caerbannog.core.streams.StreamListRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.AfterAll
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
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit

/**
 * M10-10 part 2, spike S-L2 (brief `docs/tasks/M10-10p2-token-expiry-live.md`, questions Q1 to Q6; Q7 is not measured): what the APP sees when a token expires, on a
 * real RabbitMQ 4.4.1 (`BrokerImages.CURRENT_4X`) with the OAuth 2 backend of the other M10 spikes. A measuring class: it records facts (`build/m10-00-facts.txt`,
 * fixtures `s-l2-*` when `RECORD_M10_00_FIXTURES` is set) and asserts only that no secret leaked and that the run reached the points it measures.
 * The app's own clients are used where the question is "what does the app see": `ManagementHttp`, `ManagementStreamCatalog`, `ManagementAccessGateway`, `StreamEnvironments`,
 * `RabbitMqStreamMessageReader`. The raw `java.net.http` call is only there to read the response headers, which the app's client does not keep.
 * Tokens live 25 s; every wait is bounded polling. Test code on a throwaway container, the product is not changed.
 * Run: `./gradlew :data-rabbit:brokerSpikeTest --tests '*RealBrokerM10SpikeTokenExpiryTest*'`.
 */
@Tag("broker")
@Tag("spike")
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class RealBrokerM10SpikeTokenExpiryTest {
    private lateinit var env: AccessEnv
    private val run = UUID.randomUUID().toString().take(8)
    private val rs = ACCESS_RESOURCE_SERVER
    private val fullScopes = listOf("$rs.tag:administrator", "$rs.configure:%2F/*", "$rs.write:%2F/*", "$rs.read:%2F/*")
    private val lines = ConcurrentLinkedQueue<String>()
    private val cleanup = mutableListOf<() -> Unit>()

    private val http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()
    private val base get() = "http://${env.host}:${env.container.getMappedPort(15672)}"

    @BeforeAll
    fun start() {
        env = AccessEnv("S-L2", accessBroker().also { it.start() })
        val overview = env.http.get("/api/overview", env.guest).obj
        note("S-L2", "image=${BrokerImages.CURRENT_4X} rabbitmq=${overview?.field("rabbitmq_version")} erlang=${overview?.field("erlang_version")} date=2026-12-04")
    }

    @AfterAll
    fun stop() {
        cleanup.asReversed().forEach { runCatching(it) }
        if (::env.isInitialized) runCatching { env.container.stop() }
    }

    private fun note(item: String, line: String) {
        AccessFacts.note(item, line)
        lines += AccessSecrets.sanitise("[$item] $line")
    }

    // ------------------------------------------------------------------------------------------------------------------------------------------ helpers

    /** A raw reply with its headers (the app's client keeps only status and body). */
    private class Raw(val status: Int, val body: String, val headers: Map<String, List<String>>) {
        fun headerText(): String = headers.filterKeys { it != "date" }.toSortedMap().entries.joinToString("; ") { (k, v) -> "$k=${v.joinToString(",")}" }
        fun bodyOneLine(): String = body.replace(Regex("\\s+"), " ").take(200)
        /** What a user of the answer could tell apart: status, body and every header except the clock. */
        fun signature(): String = "$status|${bodyOneLine()}|${headers.filterKeys { it != "date" }.toSortedMap()}"
        override fun toString() = "$status ${bodyOneLine()} [${headerText()}]"
    }

    private fun raw(path: String, user: String, secret: String, method: String = "GET", body: String? = null): Raw {
        val auth = "Basic " + Base64.getEncoder().encodeToString("$user:$secret".toByteArray())
        val request = HttpRequest.newBuilder(URI(base + path)).header("Authorization", auth).header("Content-Type", "application/json")
            .method(method, if (body == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofString(body)).build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofString())
        val body = response.body().orEmpty()
        AccessSecrets.scan("GET $path", body)
        return Raw(response.statusCode(), body, response.headers().map().mapKeys { it.key.lowercase() })
    }

    private fun rawFixture(name: String, path: String, r: Raw) =
        AccessFacts.fixtureText("$name.json", "{\n  \"request\": \"GET $path (basic auth, headers recorded)\",\n  \"status\": ${r.status},\n  \"body\": ${JsonPrimitive(r.body)},\n  \"headers\": ${JsonPrimitive(r.headerText())}\n}\n")

    private fun profile(user: String) = ConnectionProfile(
        name = "s-l2", host = env.host, virtualHost = "/", username = user, streamPort = env.streamPort(), managementPort = env.container.getMappedPort(15672), tls = false,
    )

    private fun nowMs() = System.currentTimeMillis()

    private fun errorText(e: Throwable): String {
        val code = (e as? StreamException)?.code?.let { " code=$it" } ?: ""
        return "${e.javaClass.name}$code: ${e.message}".replace(Regex("\\s+"), " ").take(300)
    }

    // ------------------------------------------------------------------------------------------------------------------------------------------ Q1 to Q4, Q6

    @Test
    @Order(1)
    fun `S-L2 Q1 to Q4 and Q6 a token that expires while the app holds connections`() = runBlocking<Unit> {
        val leaksBefore = AccessSecrets.leaks.size
        val s = run
        val sub = "l2-sub-$s"
        val streamName = "l2-st-$s"
        val admin2 = "l2-owner-$s"
        // an owner (long token) makes the stream and one message, so the reads of the expiring user have something to read
        val ownerToken = accessToken(admin2, fullScopes, expiresInSeconds = 3600)
        cleanup += { env.deleteUser(sub) }
        var ownerEnv: Environment? = null
        try {
            ownerEnv = Environment.builder().host(env.host).port(env.streamPort()).username(admin2).password(ownerToken)
                .addressResolver { Address(env.host, env.streamPort()) }.build()
            ownerEnv.streamCreator().stream(streamName).create()
            ownerEnv.publishOne(streamName)
            val ownerEnvFinal = ownerEnv
            cleanup += { runCatching { ownerEnvFinal.deleteStream(streamName) }; runCatching { ownerEnvFinal.close() } }

            // the token under test
            val lifetime = 25L
            val token = accessToken(sub, fullScopes, expiresInSeconds = lifetime)
            val expMs = (token.split('.')[1].let { String(Base64.getUrlDecoder().decode(it)) }.let { Regex("\"exp\":(\\d+)").find(it)!!.groupValues[1].toLong() }) * 1000
            fun rel() = nowMs() - expMs

            val queues = "/api/queues/%2F"
            // ---- before expiry: the app's own clients and the raw call
            val before = raw("/api/whoami", sub, token)
            rawFixture("s-l2-whoami-before-expiry", "/api/whoami", before)
            val beforeQueues = raw(queues, sub, token)
            note("Q1", "before expiry (t=${rel()} ms rel. exp) whoami: ${before.status} ${before.bodyOneLine()}; data call $queues: ${beforeQueues.status} body-bytes=${beforeQueues.body.length}")

            val rig = ManagementHttp(TlsSupport.buildHttpClient(BrokerTransport.Plain, 10_000, 30_000), sub, token)
            val requests = ManagementRequests.forProfile(profile(sub))
            val gateway = ManagementAccessGateway(rig, requests, "4.4.1") { token }
            val catalog = ManagementStreamCatalog(rig, requests)
            val environments = StreamEnvironments(profile(sub), token, BrokerTransport.Plain)
            val reader = RabbitMqStreamMessageReader(environments, catalog)
            cleanup += { runCatching { rig.close() }; runCatching { environments.close() } }

            val appBefore = listOf(
                "whoami=" + (runBlocking { gateway.whoAmI() }.let { (it as? AccessResult.Loaded)?.value?.let { w -> "Loaded(internal=${w.isInternalUser})" } ?: it.javaClass.simpleName }),
                "listStreams=" + runBlocking { catalog.listStreams(StreamListRequest(vhost = "/")) }.javaClass.simpleName,
                "streamStats(firstOffset)=" + runCatching { environments.read("/", streamName) }.fold({ "ok($it)" }, { errorText(it) }),
                "browse=" + runBlocking { reader.readPage("/", streamName, BrowseStart.First, 10) }.javaClass.simpleName,
            )
            note("Q3", "app before expiry: $appBefore")

            // ---- connections that outlive the token: the app's Environment (locator), a producer and an unnamed consumer on it, and a bare stream client with a shutdown listener
            val events = ConcurrentLinkedQueue<String>()
            val environment = environments.environmentFor("/")
            val producer = environment.producerBuilder().stream(streamName)
                .listeners(Resource.StateListener { c -> events += "${rel()} producer ${c.previousState()} -> ${c.currentState()}" }).build()
            val consumer = environment.consumerBuilder().stream(streamName).offset(OffsetSpecification.first()).messageHandler { _, _ -> }
                .listeners(Resource.StateListener { c -> events += "${rel()} consumer ${c.previousState()} -> ${c.currentState()}" }).build()
            val bare = Client(
                Client.ClientParameters().host(env.host).port(env.streamPort()).username(sub).password(token).virtualHost("/")
                    .shutdownListener { c -> events += "${rel()} bare-client shutdown reason=${c.shutdownReason} unexpected=${c.isShutdownUnexpected}" },
            )
            cleanup += { runCatching { producer.close() }; runCatching { consumer.close() }; runCatching { bare.close() } }
            note("Q3", "opened: Environment (app's StreamEnvironments), producer, unnamed consumer, bare stream client, at t=${rel()} ms rel. exp")

            // ---- poll to the end of the token and beyond: management whoami (Q6), stream connections as the broker lists them (statistics lag about 5 s), events of the clients
            var lastOk = Long.MIN_VALUE
            var first401 = Long.MIN_VALUE
            var first401Raw: Raw? = null
            var streamConnsZeroAt = Long.MIN_VALUE
            val deadline = expMs + 45_000
            val timeline = StringBuilder()
            while (nowMs() < deadline) {
                val r = raw("/api/whoami", sub, token)
                val t = rel()
                if (r.status == 200) lastOk = t else if (first401 == Long.MIN_VALUE) { first401 = t; first401Raw = r }
                val conns = env.http.get("/api/stream/connections", env.guest).arr?.count { (it as? kotlinx.serialization.json.JsonObject)?.get("user")?.let { u -> (u as? JsonPrimitive)?.content == sub } == true } ?: -1
                timeline.append("t=$t whoami=${r.status} streamConnectionsListed=$conns\n")
                if (conns == 0 && streamConnsZeroAt == Long.MIN_VALUE && first401 != Long.MIN_VALUE) streamConnsZeroAt = t
                if (first401 != Long.MIN_VALUE && t > first401 + 20_000 && events.size >= 3) break
                TimeUnit.MILLISECONDS.sleep(500)
            }
            val ticks = timeline.lines().filter { it.isNotBlank() }
            // keep the fixture small: the lines around the change only
            AccessFacts.fixtureText("s-l2-timeline.txt", "exp = token exp claim; times in ms relative to exp\n" + ticks.filterIndexed { i, _ -> i % 4 == 0 }.joinToString("\n") + "\n--- events of the clients\n" + events.joinToString("\n") + "\n")
            note("Q6", "one measurement, token life ${lifetime}s: last whoami 200 at t=$lastOk ms, first whoami 401 at t=$first401 ms (relative to the exp claim, which has whole-second resolution)")
            note("Q3", "client events (ms rel. exp): ${events.toList()}")
            note("Q3", "broker-listed stream connections of the user reached 0 at t=$streamConnsZeroAt ms (statistics lag about 5 s; Long.MIN_VALUE = never within the wait)")

            // ---- after expiry: what the app and the raw client see
            val bareAfter = runCatching { bare.metadata(streamName) }.fold({ "metadata call answered" }, { errorText(it) })
            note("Q3", "bare client next command after expiry: $bareAfter; isOpen=${runCatching { bare.isOpen }.getOrNull()}")
            val appAfter = listOf(
                "whoami=" + runBlocking { gateway.whoAmI() }.let { it.javaClass.simpleName },
                "listStreams=" + runBlocking { catalog.listStreams(StreamListRequest(vhost = "/")) }.javaClass.simpleName,
                "http.get(whoami)=" + runBlocking { rig.get(requests.whoami()) }.let { (it as? ManagementReply.Response)?.let { r -> "Response(${r.status}, ${r.body.replace(Regex("\\s+"), " ")})" } ?: it.toString() },
                "streamStats(same Environment)=" + runCatching { environments.read("/", streamName) }.fold({ "ok($it)" }, { errorText(it) }),
                "browse(app reader)=" + runBlocking { reader.readPage("/", streamName, BrowseStart.First, 10) }.let { it.javaClass.simpleName + (it.toString().takeIf { t -> t.length < 200 } ?: "") },
            )
            note("Q3", "app after expiry: $appAfter")
            val newConsumer = runCatching {
                environment.consumerBuilder().stream(streamName).offset(OffsetSpecification.first()).messageHandler { _, _ -> }.build().close()
            }.fold({ "opened" }, { errorText(it) })
            note("Q3", "new unnamed consumer on the same Environment after expiry: $newConsumer")
            val freshEnv = StreamEnvironments(profile(sub), token, BrokerTransport.Plain)
            cleanup += { runCatching { freshEnv.close() } }
            val fresh = runCatching { freshEnv.read("/", streamName) }.fold({ "ok($it)" }, { errorText(it) })
            note("Q3", "fresh StreamEnvironments with the expired token: $fresh")
            val logs = env.container.logs
            // the log of the whole run holds one line per authentication (the polling above); keep what is not that: closes, errors and warnings that are not a refused sign-in of this test's own calls
            val noise = listOf("authenticated successfully", "JWT token has expired", "failed to authenticate", "invalid credentials")
            val relevant = logs.lines().filter { l -> (sub in l || "expired" in l.lowercase() || "credential" in l.lowercase() || "stream" in l.lowercase() || "closing" in l.lowercase()) && noise.none { it in l } }
                .map { it.replace(Regex("\\s+"), " ").take(260) }
            val refusedLogs = logs.lines().count { "JWT token has expired" in it }
            note("Q3", "broker log: ${refusedLogs} lines 'Provided JWT token has expired at timestamp ...' (one per refused call of this test, error level; the exp claim is in the text); lines about closes or streams: ${relevant.size}")
            note("Q3", "broker log lines about closes or streams: ${relevant.takeLast(20)}")
            AccessFacts.fixtureText("s-l2-broker-log-lines.txt", relevant.joinToString("\n") + "\n")

            // ---- Q1 and Q2: the same call, same endpoint, every refusal
            val a = raw(queues, sub, token)
            rawFixture("s-l2-queues-expired", queues, a)
            note("Q1", "after expiry $queues with the expired token: $a")
            val appStatus = runBlocking { rig.get(requests.queues("/", 1)) }
            note("Q1", "the app's ManagementHttp after expiry: " + ((appStatus as? ManagementReply.Response)?.let { "Response(${it.status}, ${it.body.replace(Regex("\\s+"), " ")})" } ?: appStatus.toString()) +
                "; ManagementErrors.map(401) = ${ManagementErrors.map(401, (appStatus as? ManagementReply.Response)?.body.orEmpty(), dev.caerbannog.core.streams.CatalogResult.Unexpected)}")

            val matrix = LinkedHashMap<String, Raw>()
            matrix["a expired token (the one above, same call)"] = a
            matrix["a2 token minted already expired (exp 60 s ago)"] = accessToken("l2-never-$s", fullScopes, expiresInSeconds = -60).let { raw(queues, "l2-never-$s", it) }
            matrix["b bad signature (other key)"] = accessToken("l2-b-$s", fullScopes, signWith = AccessKeys.other).let { raw(queues, "l2-b-$s", it) }
            matrix["c unknown kid"] = accessToken("l2-c-$s", fullScopes, kid = "no-such-key").let { raw(queues, "l2-c-$s", it) }
            matrix["d garbage text"] = raw(queues, "l2-d-$s", "this-is-not-a-jwt-$s")
            matrix["e user that does not exist, garbage password"] = raw(queues, "l2-nobody-$s", "wrong-$s")
            env.addUser("l2-int-$s", "administrator", "/"); cleanup += { env.deleteUser("l2-int-$s") }
            matrix["f internal user, wrong password"] = raw(queues, "l2-int-$s", "wrong-password")
            env.addUser("l2-notag-$s", "", "/"); cleanup += { env.deleteUser("l2-notag-$s") }
            matrix["g internal user without management tag (right password)"] = raw(queues, "l2-notag-$s", ACCESS_PASSWORD)
            matrix["h token user without management tag"] = accessToken("l2-h-$s", listOf("$rs.configure:%2F/*", "$rs.write:%2F/*", "$rs.read:%2F/*")).let { raw(queues, "l2-h-$s", it) }
            matrix["i valid token, tag management, no permission on /"] = accessToken("l2-i-$s", listOf("$rs.tag:management", "$rs.read:%2Fother-$s/*")).let { raw(queues, "l2-i-$s", it) }
            matrix["i2 valid token, tag management, read on /, an administrator-only endpoint (/api/users)"] = accessToken("l2-i2-$s", listOf("$rs.tag:management", "$rs.read:%2F/*")).let { raw("/api/users", "l2-i2-$s", it) }
            // the one write of the matrix, on a throwaway user's own (empty) permission: a declare without configure permission; never sent with a real token user's data
            matrix["i3 valid token, tag management, read only on /, PUT /api/queues/%2F/x (declare needs configure)"] = accessToken("l2-i3-$s", listOf("$rs.tag:management", "$rs.read:%2F/*")).let { raw("/api/queues/%2F/l2-x-$s", "l2-i3-$s", it, "PUT", "{}") }
            matrix["j valid token (control, fresh)"] = accessToken("l2-j-$s", fullScopes).let { raw(queues, "l2-j-$s", it) }
            val matrixText = matrix.entries.joinToString("\n") { (k, v) -> "$k => $v" }
            matrix.forEach { (k, v) -> note("Q2", "$k => ${v.status} ${v.bodyOneLine()} headers[${v.headerText()}]") }
            AccessFacts.fixtureText("s-l2-matrix.txt", "GET $queues, basic auth, one answer per row\n$matrixText\n")
            val refusedA = a.signature()
            val sameAs = matrix.filter { (k, v) -> !k.startsWith("a ") && v.signature() == refusedA }.keys
            note("Q2", "rows whose status+body+headers (without Date) equal row a (expired): $sameAs; rows that differ: ${matrix.keys.filter { !it.startsWith("a ") && it !in sameAs }}")

            AccessSecrets.scan("S-L2 notes", lines.joinToString("\n"))
            val leaks = AccessSecrets.leaks.drop(leaksBefore)
            note("S-L2", "leaks: ${if (leaks.isEmpty()) "none" else leaks.toString()}")
            assertTrue(leaks.isEmpty(), "leaks: $leaks")
            assertTrue(before.status == 200 && beforeQueues.status == 200, "before expiry the token must work: $before / $beforeQueues")
            assertTrue(first401 != Long.MIN_VALUE, "the management API never refused the token within the bounded wait (${timeline.takeLast(200)})")
        } finally {
            runCatching { ownerEnv?.close() }
        }
    }

    // ------------------------------------------------------------------------------------------------------------------------------------------ Q5

    @Test
    @Order(2)
    fun `S-L2 Q5 the token fact from whoami and the shape of the saved password`() = runBlocking<Unit> {
        val leaksBefore = AccessSecrets.leaks.size
        val s = run
        val personas = linkedMapOf(
            "token admin" to accessToken("l2q5-a-$s", fullScopes),
            "token management" to accessToken("l2q5-m-$s", listOf("$rs.tag:management", "$rs.read:%2F/*")),
            "token monitoring" to accessToken("l2q5-mo-$s", listOf("$rs.tag:monitoring", "$rs.read:%2F/*")),
            "token no tag" to accessToken("l2q5-n-$s", listOf("$rs.read:%2F/*")),
            "token multi-tag" to accessToken("l2q5-mt-$s", listOf("$rs.tag:administrator", "$rs.tag:monitoring", "$rs.read:%2F/*")),
            "token client_id only (no sub)" to accessToken(null, fullScopes, extra = mapOf("client_id" to "l2q5-c-$s")),
        )
        val lines5 = mutableListOf<String>()
        personas.forEach { (label, token) ->
            val user = "ignored-name"
            val r = raw("/api/whoami", user, token)
            val o = AccessReply(r.status, r.body).obj
            lines5 += "$label: status=${r.status} is_internal_user=${o?.field("is_internal_user")} tags=${o?.field("tags")} body-keys=${o?.keyList()} shaped=${SecretGuard.isTokenShaped(token)}"
            if (label == "token admin") rawFixture("s-l2-q5-whoami-token-admin", "/api/whoami", r)
            if (label == "token no tag") rawFixture("s-l2-q5-whoami-token-no-tag", "/api/whoami", r)
        }
        val internals = listOf("administrator" to "l2q5-i-adm-$s", "management" to "l2q5-i-mgmt-$s", "monitoring" to "l2q5-i-mon-$s", "" to "l2q5-i-none-$s")
        internals.forEach { (tag, name) ->
            env.addUser(name, tag, "/"); cleanup += { env.deleteUser(name) }
            val r = raw("/api/whoami", name, ACCESS_PASSWORD)
            val o = AccessReply(r.status, r.body).obj
            lines5 += "internal tag='$tag': status=${r.status} is_internal_user=${o?.field("is_internal_user")} body=${if (r.status == 200) "keys " + o?.keyList() else r.bodyOneLine()}"
            if (tag == "administrator") rawFixture("s-l2-q5-whoami-internal-admin", "/api/whoami", r)
        }
        // the false-positive case: an internal user whose password looks like a JWT (not a real token: made-up segments, never signed by the spike key)
        val shapedPassword = "eyJhbGciOiJub25lIn0.eyJmYWtlIjoidHJ1ZSJ9.ZmFrZXNpZw"
        val shapedUser = "l2q5-shaped-$s"
        val put = env.admin("PUT", "/api/users/$shapedUser", """{"password":"$shapedPassword","tags":"administrator"}""")
        cleanup += { env.deleteUser(shapedUser) }
        env.setPermissions(shapedUser, "/", ".*", ".*", ".*")
        val sr = raw("/api/whoami", shapedUser, shapedPassword)
        val so = AccessReply(sr.status, sr.body).obj
        lines5 += "internal user with a JWT-shaped password (created ${put.status}): whoami status=${sr.status} is_internal_user=${so?.field("is_internal_user")}; SecretGuard.isTokenShaped(password)=${SecretGuard.isTokenShaped(shapedPassword)}"
        // a non-JWT password for a token user cannot exist: the backend needs a signed JWT, so anything else is the garbage row of Q2
        val garbage = raw("/api/whoami", "l2q5-garbage-$s", "not-a-jwt")
        lines5 += "text that is not a JWT as password: ${garbage.status} ${garbage.bodyOneLine()}"
        lines5.forEach { note("Q5", it) }
        AccessFacts.fixtureText("s-l2-q5-table.txt", lines5.joinToString("\n") + "\n")
        AccessSecrets.scan("S-L2 Q5 notes", lines5.joinToString("\n"))
        val leaks = AccessSecrets.leaks.drop(leaksBefore)
        note("S-L2", "leaks (Q5): ${if (leaks.isEmpty()) "none" else leaks.toString()}")
        assertTrue(leaks.isEmpty(), "leaks: $leaks")
    }
}
