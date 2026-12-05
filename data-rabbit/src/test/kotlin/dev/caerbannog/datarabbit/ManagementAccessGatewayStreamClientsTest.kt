package dev.caerbannog.datarabbit

import dev.caerbannog.core.access.AccessResult
import dev.caerbannog.core.access.SecretGuard
import dev.caerbannog.core.access.StreamClientsRead
import dev.caerbannog.core.connections.ConnectionProfile
import dev.caerbannog.core.streams.ConsumerRow
import dev.caerbannog.core.streams.PublisherRow
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.ConnectException
import java.util.Collections

/**
 * M10-07 part A step 2 (test developer), no network: `AccessGateway.streamClients(vhost, stream)` of the real gateway over the answers CAPTURED for M2-06 (fixtures `m2-02/stream-publishers.json`,
 * `m2-02/stream-consumers.json`, `m2-02/plugin-missing-404.json`; the captured stream name is the placeholder `<name>`, replaced by `events` here, and said so). Hand-written: the settling
 * answer (`connection_details` is `{}`, the shape the M2-06 settling rule is built on), the hostile values, the envelope of the probe answers.
 *
 * What it pins (brief finding 1): the call reuses the EXISTING stream endpoints (`/api/stream/publishers/{vhost}/{stream}`, `/api/stream/consumers/{vhost}`, plus the plugin probe
 * `/api/stream/publishers` only on a 404), GET only, no other path (no queue message path, no `/api/consumers`, nothing outside `/api/stream/`), every text of a row through `SecretGuard` with the
 * held password and the hidden count in the result, `PluginMissing` as a Loaded value, 3.x sends nothing. Red until step 3 (today a stub that answers Unreachable and sends nothing).
 */
class ManagementAccessGatewayStreamClientsTest {
    private class Seen(val method: String, val path: String)

    private class Reply(val status: Int, val body: String)

    private val profile = ConnectionProfile(name = "prod", host = "broker.example", virtualHost = "/orders", username = "svc", managementPort = 15671, streamPort = 5551, tls = true)

    private fun fixture(name: String): String = FixtureFiles.text("m2-02/$name").replace("<name>", "events")

    private fun ok(body: String) = Reply(200, body)

    private val publishersPath = "/api/stream/publishers/%2F/events"
    private val consumersPath = "/api/stream/consumers/%2F"
    private val probePath = "/api/stream/publishers"

    private fun <T> withGateway(seen: MutableList<Seen>, version: String? = "4.4.1", secret: String? = null, script: (String) -> Reply, block: suspend (ManagementAccessGateway) -> T): T {
        val engine = MockEngine { request ->
            seen += Seen(request.method.value, request.url.encodedPath)
            val reply = script(request.url.encodedPath)
            respond(reply.body, HttpStatusCode.fromValue(reply.status), headersOf("Content-Type", "application/json"))
        }
        return ManagementHttp(HttpClient(engine), "svc", "pw").use { http ->
            runBlocking { block(ManagementAccessGateway(http, ManagementRequests.forProfile(profile), version) { secret }) }
        }
    }

    private fun read(script: (String) -> Reply, seen: MutableList<Seen> = Collections.synchronizedList(ArrayList()), secret: String? = null, version: String? = "4.4.1"): AccessResult<StreamClientsRead> =
        withGateway(seen, version, secret, script) { it.streamClients("/", "events") }

    private fun rows(result: AccessResult<StreamClientsRead>): StreamClientsRead.Rows {
        val loaded = result as? AccessResult.Loaded ?: throw AssertionError("expected a Loaded answer but got $result")
        return loaded.value as? StreamClientsRead.Rows ?: throw AssertionError("expected rows but got ${loaded.value}")
    }

    private fun serving(publishers: String, consumers: String): (String) -> Reply = { path ->
        when (path) {
            publishersPath -> ok(publishers)
            consumersPath -> ok(consumers)
            else -> Reply(404, """{"error":"not_found","reason":"Not Found"}""")
        }
    }

    // ---------------------------------------------------------------- the rows of the recorded answers

    @Test
    fun `the recorded publishers and consumers become the rows of the stream, with connection and user`() {
        val result = rows(read(serving(fixture("stream-publishers.json"), fixture("stream-consumers.json"))))
        assertEquals(
            listOf(PublisherRow(connectionName = "192.168.65.1:42769 -> 172.17.0.4:5551", user = "guest", publisherId = 0, reference = "spike-pub", published = 10, confirmed = 10, errored = 0)),
            result.publishers,
        )
        val consumer = result.consumers.single()
        assertEquals("192.168.65.1:49661 -> 172.17.0.4:5551", consumer.connectionName)
        assertEquals("guest", consumer.user)
        assertEquals("spike-cons", consumer.name)
        assertEquals(1L, consumer.offsetLag)
        assertEquals(0, result.hidden)
    }

    @Test
    fun `a row whose connection details are still empty is returned as a row with an empty connection name, not as an error`() {
        val settling = """[{"connection_details":{},"confirmed":0,"errored":0,"published":0,"publisher_id":0,"queue":{"name":"events","vhost":"/"}}]"""
        val settlingConsumer = """[{"connection_details":{},"active":true,"consumed":0,"credits":0,"offset":0,"queue":{"name":"events","vhost":"/"},"subscription_id":0}]"""
        val result = rows(read(serving(settling, settlingConsumer)))
        val p: PublisherRow = result.publishers.single()
        assertEquals("", p.connectionName)
        assertEquals(null, p.user)
        val c: ConsumerRow = result.consumers.single()
        assertEquals("", c.connectionName)
        assertEquals(null, c.offsetLag, "no lag was sent: the view model shows updating, never 0")
    }

    @Test
    fun `an empty stream is a Loaded answer with no rows`() {
        val result = rows(read(serving("[]", "[]")))
        assertEquals(emptyList<PublisherRow>(), result.publishers)
        assertEquals(emptyList<ConsumerRow>(), result.consumers)
    }

    // ---------------------------------------------------------------- GET only, the existing endpoints only

    @Test
    fun `it sends GET requests to the stream endpoints only, the publishers of the stream and the consumers of the virtual host, and nothing else`() {
        val seen: MutableList<Seen> = Collections.synchronizedList(ArrayList())
        read(serving(fixture("stream-publishers.json"), fixture("stream-consumers.json")), seen)
        assertEquals(setOf("GET"), seen.map { it.method }.toSet(), "the request log has no other verb")
        assertEquals(setOf(publishersPath, consumersPath), seen.map { it.path }.toSet(), "asked: ${seen.map { it.path }}")
        assertTrue(seen.all { it.path.startsWith("/api/stream/") }, "nothing outside /api/stream/: ${seen.map { it.path }}")
        assertTrue(seen.none { it.path.contains("/get") || it.path.startsWith("/api/queues") || it.path.startsWith("/api/consumers") || it.path.startsWith("/api/connections") }, "no queue or message path: ${seen.map { it.path }}")
    }

    @Test
    fun `the virtual host and the stream are encoded as one path segment each, so a hostile name cannot add a segment`() {
        val seen: MutableList<Seen> = Collections.synchronizedList(ArrayList())
        withGateway(seen, script = { ok("[]") }) { it.streamClients("/a b", "x/../../api/queues") }
        assertTrue(seen.none { it.path.contains("/../") || it.path.startsWith("/api/queues") }, "asked: ${seen.map { it.path }}")
        assertTrue(seen.all { it.path.startsWith("/api/stream/") })
    }

    @Test
    fun `a known 3x broker is never asked`() {
        val seen: MutableList<Seen> = Collections.synchronizedList(ArrayList())
        val result = read(serving("[]", "[]"), seen, version = "3.13.7")
        assertEquals(AccessResult.NotOffered, result)
        assertEquals(0, seen.size, "no request to a 3.x broker, ever (AQ6)")
    }

    // ---------------------------------------------------------------- the guard with the held password

    @Test
    fun `secret-shaped connection names, users, references and consumer names are hidden and counted, nothing of them is kept`() {
        val jwt = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ4In0.c2ln"
        val publishers = """[{"connection_details":{"name":"$jwt","user":"Bearer abcdef0123456789"},"confirmed":1,"errored":0,"published":1,"publisher_id":0,"queue":{"name":"events","vhost":"/"},"reference":"amqps://svc:hunter2@broker.internal:5671"}]"""
        val consumers = """[{"connection_details":{"name":"token=abc123def456","user":"svc-ok"},"active":true,"consumed":1,"credits":1,"offset":1,"offset_lag":0,"properties":{"name":"$jwt"},"queue":{"name":"events","vhost":"/"},"subscription_id":0}]"""
        val result = rows(read(serving(publishers, consumers)))
        val p = result.publishers.single()
        assertEquals(listOf(SecretGuard.HIDDEN, SecretGuard.HIDDEN, SecretGuard.HIDDEN), listOf(p.connectionName, p.user, p.reference))
        val c = result.consumers.single()
        assertEquals(listOf(SecretGuard.HIDDEN, "svc-ok", SecretGuard.HIDDEN), listOf(c.connectionName, c.user, c.name))
        assertEquals(5, result.hidden)
        val everything = result.toString()
        for (fragment in listOf("eyJzdWIiOiJ4In0", "abcdef0123456789", "hunter2", "abc123def456")) assertFalse(everything.contains(fragment), "\"$fragment\" is in the result")
    }

    @Test
    fun `a part of the held password in a row is hidden, whichever field carries it`() {
        val held = "S3cret-PW-4711-xyz"
        val publishers = """[{"connection_details":{"name":"10.0.0.1:1 -> 10.0.0.5:5551","user":"svc"},"confirmed":0,"errored":0,"published":0,"publisher_id":0,"queue":{"name":"events","vhost":"/"},"reference":"app-4711-xyz-x"}]"""
        val result = rows(read(serving(publishers, "[]"), secret = held))
        assertEquals("app-4711-xyz-x".let { SecretGuard.redact(it, held).text }, result.publishers.single().reference)
        assertEquals(SecretGuard.HIDDEN, result.publishers.single().reference, "a window of 7 characters of the held password is enough")
        assertEquals(1, result.hidden)
    }

    // ---------------------------------------------------------------- failures, typed, no body

    @Test
    fun `a missing stream plugin is a Loaded PluginMissing, found by the 404 on the stream path and the 404 of the top-level probe`() {
        val seen: MutableList<Seen> = Collections.synchronizedList(ArrayList())
        val result = read({ Reply(404, """{"error":"not_found","reason":"Not Found"}""") }, seen)
        assertEquals(AccessResult.Loaded(StreamClientsRead.PluginMissing), result)
        assertTrue(seen.any { it.path == probePath }, "the top-level path tells a missing plugin from a missing stream: ${seen.map { it.path }}")
        assertEquals(setOf("GET"), seen.map { it.method }.toSet())
    }

    @Test
    fun `a stream that does not exist with the plugin present is NotFound, not PluginMissing`() {
        val result = read({ path -> if (path == probePath) ok("[]") else Reply(404, """{"error":"not_found","reason":"Not Found"}""") })
        assertEquals(AccessResult.NotFound, result)
    }

    @Test
    fun `a refused sign-in is NotAuthorised, a server error is Unexpected with a status text only, a dead broker is Unreachable`() {
        // M10-10 part 2 (changed ON PURPOSE): the `Not_Authorized` 401 is SignInRefused; permission bodies and garbage stay NotAuthorised.
        assertEquals(AccessResult.SignInRefused, read({ Reply(401, """{"error":"not_authorised","reason":"Not_Authorized"}""") }))
        for (body in listOf("""{"error":"not_authorised","reason":"Not administrator user"}""", """{"error":"not_authorised","reason":"Access refused."}""", "garbage", "")) {
            assertEquals(AccessResult.NotAuthorised, read({ Reply(401, body) }), "body <$body>")
        }
        val failed = read({ Reply(500, """{"error":"boom","reason":"hunter2 internal detail"}""") })
        assertTrue(failed is AccessResult.Unexpected, "got $failed")
        assertFalse(failed.toString().contains("hunter2"), "no body of the broker in a result: $failed")
        val engine = MockEngine { throw ConnectException("refused") }
        val dead = ManagementHttp(HttpClient(engine), "svc", "pw").use { http ->
            runBlocking { ManagementAccessGateway(http, ManagementRequests.forProfile(profile), "4.4.1") { null }.streamClients("/", "events") }
        }
        assertEquals(AccessResult.Unreachable, dead)
    }

    @Test
    fun `an answer that is not a list of rows is Unexpected, never a half answer`() {
        val result = read(serving("""{"not":"a list"}""", "[]"))
        assertTrue(result is AccessResult.Unexpected, "got $result")
    }
}
