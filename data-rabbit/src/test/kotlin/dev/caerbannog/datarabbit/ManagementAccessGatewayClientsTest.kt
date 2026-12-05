package dev.caerbannog.datarabbit

import dev.caerbannog.core.access.AccessResult
import dev.caerbannog.core.access.ClientsColumns
import dev.caerbannog.core.access.ClientsLimits
import dev.caerbannog.core.access.ConnectionPage
import dev.caerbannog.core.access.ConsumerList
import dev.caerbannog.core.access.PublishesTo
import dev.caerbannog.core.access.QueuePublishers
import dev.caerbannog.core.access.SecretGuard
import dev.caerbannog.core.connections.ConnectionProfile
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.ConnectException
import java.util.Collections

/**
 * M10-06 part A step 2 (test developer), no network: `connections(page)`, `consumers()` and `queuePublishers()` of the access gateway on the answers CAPTURED by the spike M10-00
 * (fixtures `s-d-connections-A-sub-and-client-id`, `s-f-consumers-A`, `s-g-queue-A/B`, `s-g-exchange-A/B`, `s-n-connections-secret-shaped-names`, `s-o-*`).
 * Hand-written, and said so where it is used: the envelope around a captured plain list, the 2,300-style bulk lists, the error bodies, and the JWT that replaces the placeholder `<JWT>` of the
 * S-N capture (the capture stores the shape as text, the real shape is what the guard must catch). Red until the four calls are built (today stubs that answer Unreachable and send nothing).
 *
 * What it pins: GET only; `page` and `page_size=500` and the `columns` of [ClientsColumns] on the paged lists; no paging parameter on the consumers (S-O: the broker ignores them); the vhost and queue
 * names as one encoded path segment; no `/get`, no POST, no message path; everything through [SecretGuard]; no body of the broker in any result; 3.x sends nothing.
 */
class ManagementAccessGatewayClientsTest {
    private class Seen(val method: String, val path: String, val query: Map<String, String>)

    private class Reply(val status: Int, val body: String)

    private val tlsProfile = ConnectionProfile(name = "prod", host = "broker.example", virtualHost = "/orders", username = "svc", managementPort = 15671, streamPort = 5551, tls = true)

    private fun fixture(name: String): JsonObject = Json.parseToJsonElement(FixtureFiles.text("m10-00/$name.json")).jsonObject

    private fun body(name: String) = fixture(name).getValue("body")

    private fun ok(text: String) = Reply(200, text)

    /** A paged answer of the broker around [items]. */
    private fun envelope(items: List<kotlinx.serialization.json.JsonElement>, page: Int = 1, pageCount: Int = 1, total: Int = items.size): Reply = ok(
        JsonObject(
            mapOf(
                "total_count" to JsonPrimitive(total), "item_count" to JsonPrimitive(items.size), "filtered_count" to JsonPrimitive(total), "page" to JsonPrimitive(page),
                "page_size" to JsonPrimitive(ClientsLimits.PAGE_SIZE), "page_count" to JsonPrimitive(pageCount), "items" to JsonArray(items),
            ),
        ).toString(),
    )

    private class Rig(val seen: MutableList<Seen> = Collections.synchronizedList(ArrayList())) {
        /** The one request that was sent; an assertion failure (not a NoSuchElementException) when it was none or several. */
        fun only(): Seen = seen.toList().singleOrNull() ?: throw AssertionError("expected exactly one request but saw ${seen.map { "${it.method} ${it.path}" }}")
    }

    private fun <T> AccessResult<T>.value(): T = (this as? AccessResult.Loaded)?.value ?: throw AssertionError("expected a Loaded answer but got $this")

    private fun <T> withGateway(
        script: (String) -> Reply,
        rig: Rig = Rig(),
        version: String? = "4.4.1",
        secret: String? = null,
        block: suspend (ManagementAccessGateway) -> T,
    ): T {
        val engine = MockEngine { request ->
            rig.seen += Seen(request.method.value, request.url.encodedPath, request.url.parameters.entries().associate { it.key to it.value.first() })
            val reply = script(request.url.encodedPath)
            respond(reply.body, HttpStatusCode.fromValue(reply.status), headersOf("Content-Type", "application/json"))
        }
        return ManagementHttp(HttpClient(engine), "svc", "pw").use { http ->
            runBlocking { block(ManagementAccessGateway(http, ManagementRequests.forProfile(tlsProfile), version) { secret }) }
        }
    }

    private fun connections(reply: Reply, page: Int = 1, secret: String? = null, rig: Rig = Rig()): AccessResult<ConnectionPage> = withGateway({ reply }, rig, secret = secret) { it.connections(page) }

    private fun consumers(reply: Reply, rig: Rig = Rig(), secret: String? = null): AccessResult<ConsumerList> = withGateway({ reply }, rig, secret = secret) { it.consumers() }

    private fun loaded(result: AccessResult<ConnectionPage>): ConnectionPage = (result as? AccessResult.Loaded)?.value ?: throw AssertionError("expected a loaded page but got $result")

    private val jwt = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ4In0.c2ln"

    // ---------------------------------------------------------------- the request: GET, paging, columns

    @Test
    fun `the connection list is one GET with the page, page size 500 and exactly the columns of the contract`() {
        val rig = Rig()
        connections(envelope(emptyList()), page = 3, rig = rig)
        val sent = rig.only()
        assertEquals("GET", sent.method)
        assertEquals("/api/connections", sent.path)
        assertEquals("3", sent.query["page"])
        assertEquals("500", sent.query["page_size"], "the broker's maximum; 1000 answers 400 (S-O)")
        assertEquals(ClientsColumns.CONNECTIONS, sent.query["columns"]?.split(","), "the columns are the contract's, in order")
        assertEquals(setOf("page", "page_size", "columns"), sent.query.keys, "no other parameter (the name filter matches the ip:port name, not the client's, S-O)")
    }

    @Test
    fun `the columns are allow-listed fields only, client_properties only because the four properties live in it`() {
        val allowed = setOf(
            "name", "user", "vhost", "node", "state", "protocol", "peer_host", "peer_port", "connected_at", "channels", "auth_mechanism", "ssl", "user_provided_name", "client_properties",
        )
        assertTrue(allowed.containsAll(ClientsColumns.CONNECTIONS), "a column outside the allow-list: ${ClientsColumns.CONNECTIONS - allowed}")
        assertTrue(ClientsColumns.CONNECTIONS.containsAll(listOf("name", "user", "vhost")))
        assertFalse(ClientsColumns.CONNECTIONS.any { it in setOf("recv_oct", "send_oct", "garbage_collection", "peer_cert_subject", "peer_cert_issuer", "client_properties_all", "channel_max", "frame_max") })
        assertTrue(ClientsColumns.CONSUMERS.none { it in setOf("arguments", "ack_required", "exclusive", "consumer_timeout", "activity_status") })
    }

    @Test
    fun `the consumer list asks for its own columns and sends no paging parameter`() {
        val rig2 = Rig()
        consumers(ok("[]"), rig2)
        val c = rig2.only()
        assertEquals("GET", c.method)
        assertEquals("/api/consumers", c.path)
        assertEquals(ClientsColumns.CONSUMERS, c.query["columns"]?.split(","))
        assertEquals(setOf("columns"), c.query.keys, "the broker ignores paging on this list (S-O), so none is sent")
    }

    @Test
    fun `a page below 1 is not sent at all`() {
        val rig = Rig()
        val result = connections(envelope(emptyList()), page = 0, rig = rig)
        assertEquals(emptyList<Seen>(), rig.seen.toList(), "a bad page is the caller's bug, the broker is not asked")
        assertInstanceOf(AccessResult.Unexpected::class.java, result)
    }

    // ---------------------------------------------------------------- parsing the captured answers

    @Test
    fun `the captured connection list of token users reads user, protocol, peer, channels, TLS and the client's own name`() {
        val items = body("s-d-connections-A-sub-and-client-id").jsonArray
        val page = loaded(connections(envelope(items.toList(), total = 4)))
        assertEquals(1, page.page)
        assertEquals(1, page.pageCount)
        assertEquals(4, page.totalCount)
        assertEquals(4, page.items.size)
        assertEquals(setOf("d-sub2"), page.items.map { it.user }.toSet(), "the user is what the broker reports (S-D)")
        val amqp = page.items.single { it.protocol == "AMQP 0-9-1" }
        assertEquals("192.168.65.1:60903 -> 172.17.0.3:5672", amqp.name)
        assertEquals("192.168.65.1:60903", amqp.peer)
        assertEquals("d-amqp-sub-and-client-id", amqp.connectionName)
        assertEquals(0, amqp.channels)
        assertFalse(amqp.tls)
        val mqtt = page.items.single { it.protocol.orEmpty().startsWith("MQTT") }
        assertEquals(0, mqtt.channels, "an MQTT connection has no channels field: that is 0, not an error")
        assertEquals(null, mqtt.connectionName, "an MQTT client has no connection_name")
        val stream = page.items.filter { it.protocol == "stream" }
        assertEquals(setOf("rabbitmq-stream-producer-0", "rabbitmq-stream-locator-0"), stream.map { it.connectionName }.toSet())
    }

    @Test
    fun `the captured paged envelope gives the page, the page count and the broker's total`() {
        val captured = body("s-o-connections-paged").jsonObject
        val page = loaded(connections(ok(captured.toString())))
        assertEquals(1, page.page)
        assertEquals(2, page.pageCount)
        assertEquals(4, page.totalCount)
        assertEquals(captured.getValue("items").jsonArray.size, page.items.size)
    }

    @Test
    fun `only the allow-listed client properties come through, a client property that is a password never does`() {
        val record = """{"name":"1.2.3.4:5 -> 6.7.8.9:5671","user":"svc","vhost":"/","client_properties":{"product":"Java client","version":"5.20","platform":"Linux","connection_name":"w-1","password":"hunter2","internal_note":"for ops only","note":"password=x"}}"""
        val page = loaded(connections(envelope(listOf(Json.parseToJsonElement(record)))))
        val c = page.items.single()
        assertEquals(listOf("Java client", "5.20", "Linux", "w-1"), listOf(c.product, c.version, c.platform, c.connectionName))
        assertFalse(c.toString().contains("hunter2") || c.toString().contains("for ops only") || c.toString().contains("password=x"), "dropped, not masked: $c")
        assertEquals(0, page.hidden, "a dropped property is not a hidden value")
    }

    @Test
    fun `the S-N capture with a real JWT and a URI with credentials is hidden whole and counted, nothing of it survives`() {
        val text = fixture("s-n-connections-secret-shaped-names").getValue("body").toString().replace("<JWT>", jwt)
        val page = loaded(connections(envelope(Json.parseToJsonElement(text).jsonArray.toList())))
        val byName = page.items.associateBy { it.name }
        assertEquals(SecretGuard.HIDDEN, byName.getValue("192.168.65.1:25971 -> 172.17.0.3:5672").connectionName)
        assertEquals(SecretGuard.HIDDEN, byName.getValue("192.168.65.1:50163 -> 172.17.0.3:5672").connectionName)
        assertEquals("plain-name-with-password-property", byName.getValue("192.168.65.1:55872 -> 172.17.0.3:5672").connectionName)
        assertEquals(4, page.hidden, "connection_name and user_provided_name of the two secret-shaped connections")
        val everything = page.toString()
        for (fragment in listOf("eyJzdWIiOiJ4In0", "spike-pw", "spike-user", "password=x")) assertFalse(everything.contains(fragment), "$fragment survived: $everything")
    }

    @Test
    fun `a name that is only in user_provided_name is used and scanned like the connection name`() {
        val record = """{"name":"a -> b","user":"svc","vhost":"/","user_provided_name":"$jwt"}"""
        val c = loaded(connections(envelope(listOf(Json.parseToJsonElement(record))))).items.single()
        assertEquals(SecretGuard.HIDDEN, c.connectionName)
        val plain = loaded(connections(envelope(listOf(Json.parseToJsonElement("""{"name":"a -> b","user":"svc","vhost":"/","user_provided_name":"worker-1"}"""))))).items.single()
        assertEquals("worker-1", plain.connectionName)
    }

    @Test
    fun `the held password and any window of seven characters of it is hidden in any kept field`() {
        val secret = "aGVsZC1zaWduYXR1cmUtcGFydA"
        val record = """{"name":"a -> b","user":"u-$secret","vhost":"/","client_properties":{"product":"x${secret}y","connection_name":"fine"}}"""
        val page = loaded(connections(envelope(listOf(Json.parseToJsonElement(record))), secret = secret))
        val c = page.items.single()
        assertEquals(SecretGuard.HIDDEN, c.user)
        assertEquals(SecretGuard.HIDDEN, c.product)
        assertEquals("fine", c.connectionName)
        assertEquals(2, page.hidden)
    }

    @Test
    fun `a record that is not understood makes the whole answer Unexpected, never a half list and never a body`() {
        val cases = listOf(
            "not json at all, password=hunter2",
            """{"items":"nope"}""",
            """{"items":[1,2,3]}""",
            """{"items":[{"name":"a"}]}""", // no user
            """{"items":[{"user":"a"}]}""", // no name
            """{"items":[{"name":"a","user":"u","vhost":"/"},"junk"]}""", // one good, one junk
            """{"total_count":1,"page":1,"page_count":1}""", // no items
            "null",
        )
        for (text in cases) {
            val result = connections(ok(text))
            assertEquals(AccessResult.Unexpected("The answer was not understood."), result, text)
        }
    }

    @Test
    fun `a record with odd types is read without an exception`() {
        val odd = """{"items":[{"name":"a -> b","user":"u","vhost":"/","channels":"two","peer_port":"x","ssl":"yes","connected_at":"yesterday","client_properties":"flat"}],"page":1,"page_count":1,"total_count":1}"""
        val result = connections(ok(odd))
        assertTrue(result is AccessResult.Loaded || result is AccessResult.Unexpected, "never an exception: $result")
        if (result is AccessResult.Loaded) assertEquals(0, result.value.items.single().channels)
    }

    // ---------------------------------------------------------------- consumers

    @Test
    fun `the captured consumer list reads tag, queue, virtual host, channel, connection, user and active`() {
        val list = consumers(ok(body("s-f-consumers-A").toString())).value()
        assertEquals(10, list.total)
        assertFalse(list.cut)
        val mgmt = list.items.single { it.consumerTag == "consumer-imgmt" }
        assertEquals("q.imgmt", mgmt.queue)
        assertEquals("/orders", mgmt.vhost)
        assertEquals("1", mgmt.channel)
        assertEquals("192.168.65.1:25935 -> 172.17.0.3:5672", mgmt.connection)
        assertEquals("i-mgmt", mgmt.user)
        assertTrue(mgmt.active)
        val stream = list.items.first { it.consumerTag == "stream.subid-0" }
        assertEquals("st.iadmin", stream.queue)
        assertEquals("0", stream.channel, "a stream consumer has channel number 0 and an empty channel name")
        assertTrue(stream.connection.endsWith(":5552"))
    }

    @Test
    fun `a consumer list over the bound is cut on arrival and says so, a list exactly at the bound is not cut`() {
        fun list(n: Int) = JsonArray((1..n).map { i ->
            Json.parseToJsonElement("""{"consumer_tag":"c$i","active":true,"prefetch_count":0,"queue":{"name":"q","vhost":"/"},"channel_details":{"connection_name":"a -> b","name":"a -> b (1)","number":1,"user":"u"}}""")
        }).toString()
        val cut = consumers(ok(list(600))).value()
        assertEquals(ClientsLimits.MAX_CONSUMERS, cut.items.size)
        assertEquals(600, cut.total)
        assertTrue(cut.cut)
        assertEquals("c1", cut.items.first().consumerTag, "the first ones are kept, in the broker's order")
        val exact = consumers(ok(list(500))).value()
        assertEquals(500, exact.items.size)
        assertFalse(exact.cut)
    }

    @Test
    fun `a consumer whose tag looks like a secret is hidden and counted, a dropped field is not counted`() {
        val text = """[{"consumer_tag":"$jwt","active":true,"prefetch_count":1,"arguments":{"x":"password=y"},"queue":{"name":"q","vhost":"/"},"channel_details":{"connection_name":"a -> b","name":"n","number":2,"user":"u"}}]"""
        val list = consumers(ok(text)).value()
        assertEquals(SecretGuard.HIDDEN, list.items.single().consumerTag)
        assertEquals(1, list.hidden)
        assertFalse(list.toString().contains("eyJzdWIiOiJ4In0"))
    }

    @Test
    fun `a consumer answer that is not a list of consumers is Unexpected`() {
        for (text in listOf("""{"items":[]}""", "[1]", "[{\"consumer_tag\":\"c\"}]", "oops")) {
            assertEquals(AccessResult.Unexpected("The answer was not understood."), consumers(ok(text)), text)
        }
    }

    // ---------------------------------------------------------------- publishers: queue, then exchange (S-G)

    private val queueB = body("s-g-queue-B").toString()
    private val exchangeB = body("s-g-exchange-B").toString()
    private val queueA = body("s-g-queue-A").toString()
    private val exchangeA = body("s-g-exchange-A").toString()

    @Test
    fun `with detailed rates the exchange of a queue names the user who publishes to it, as publishes to the exchange which routes to the queue`() {
        val rig = Rig()
        val result = withGateway({ path -> if (path.startsWith("/api/queues/")) ok(queueB) else ok(exchangeB) }, rig) { it.queuePublishers("/", "q.tadmin") }
        assertEquals(AccessResult.Loaded(QueuePublishers.Told(listOf(PublishesTo("unknown", "x.tadmin", "q.tadmin")))), result)
        assertEquals(listOf("GET /api/queues/%2F/q.tadmin", "GET /api/exchanges/%2F/x.tadmin"), rig.seen.map { "${it.method} ${it.path}" })
    }

    @Test
    fun `with the default rates mode the broker lists no exchange for the queue, and that is could not be told after one request`() {
        val rig = Rig()
        val result = withGateway({ ok(queueA) }, rig) { it.queuePublishers("/", "q.tadmin") }
        assertEquals(AccessResult.Loaded(QueuePublishers.PublishersUnknown), result)
        assertEquals(1, rig.seen.size)
    }

    @Test
    fun `an exchange that lists nobody is could not be told, and so is a queue whose exchange vanished`() {
        val listed = withGateway({ path -> if (path.startsWith("/api/queues/")) ok(queueB) else ok(exchangeA) }) { it.queuePublishers("/", "q.tadmin") }
        assertEquals(AccessResult.Loaded(QueuePublishers.PublishersUnknown), listed)
        val vanished = withGateway({ path -> if (path.startsWith("/api/queues/")) ok(queueB) else Reply(404, """{"error":"Object Not Found","reason":"Not Found"}""") }) { it.queuePublishers("/", "q.tadmin") }
        assertEquals(AccessResult.Loaded(QueuePublishers.PublishersUnknown), vanished)
    }

    @Test
    fun `two channels of one user on one exchange are one row, two users are two rows`() {
        val exchange = """{"name":"x","incoming":[{"channel_details":{"user":"a","name":"c1"}},{"channel_details":{"user":"a","name":"c2"}},{"channel_details":{"user":"b","name":"c3"}}]}"""
        val queue = """{"name":"q","incoming":[{"exchange":{"name":"x","vhost":"/"}}]}"""
        val result = withGateway({ path -> if (path.startsWith("/api/queues/")) ok(queue) else ok(exchange) }) { it.queuePublishers("/", "q") }
        assertEquals(AccessResult.Loaded(QueuePublishers.Told(listOf(PublishesTo("a", "x", "q"), PublishesTo("b", "x", "q")))), result)
    }

    private fun queueWith(vararg exchanges: String) =
        """{"name":"q","incoming":[${exchanges.joinToString(",") { """{"exchange":{"name":"$it","vhost":"/"}}""" }}]}"""

    private fun exchangeOf(user: String) = """{"name":"x","incoming":[{"channel_details":{"user":"$user","name":"c1"}}]}"""

    @Test
    fun `an empty incoming makes no exchange request and is could not be told`() {
        val rig = Rig()
        val result = withGateway({ ok(queueWith()) }, rig) { it.queuePublishers("/", "q") }
        assertEquals(AccessResult.Loaded(QueuePublishers.PublishersUnknown), result)
        assertEquals(listOf("GET /api/queues/%2F/q"), rig.seen.map { "${it.method} ${it.path}" })
    }

    @Test
    fun `21 exchanges in incoming read 20 and the result says it was cut`() {
        val rig = Rig()
        val names = (1..21).map { "x$it" }
        val result = withGateway({ path -> if (path.startsWith("/api/queues/")) ok(queueWith(*names.toTypedArray())) else ok(exchangeOf("u")) }, rig) { it.queuePublishers("/", "q") }
        val told = assertInstanceOf(QueuePublishers.Told::class.java, result.value())
        assertEquals(ClientsLimits.MAX_PUBLISHER_EXCHANGES, 20)
        assertEquals(names.take(20), told.rows.map { it.exchange }, "the first 20 in the broker's order")
        assertTrue(told.cut)
        assertEquals(20, rig.seen.count { it.path.startsWith("/api/exchanges/") }, "the 21st exchange is not requested")
        assertFalse(rig.seen.any { it.path.endsWith("/x21") })
        val exact = withGateway({ path -> if (path.startsWith("/api/queues/")) ok(queueWith(*names.take(20).toTypedArray())) else ok(exchangeOf("u")) }) { it.queuePublishers("/", "q") }
        assertFalse((exact.value() as QueuePublishers.Told).cut, "exactly 20 is not a cut")
    }

    @Test
    fun `the default exchange with an empty name is skipped and never put in a URL`() {
        val rig = Rig()
        val result = withGateway({ path -> if (path.startsWith("/api/queues/")) ok(queueWith("", "orders-in")) else ok(exchangeOf("svc")) }, rig) { it.queuePublishers("/", "q") }
        assertEquals(AccessResult.Loaded(QueuePublishers.Told(listOf(PublishesTo("svc", "orders-in", "q")))), result)
        assertEquals(listOf("/api/queues/%2F/q", "/api/exchanges/%2F/orders-in"), rig.seen.map { it.path }, "no request for the default exchange, whose URL would be /api/exchanges/%2F/")
        val only = Rig()
        assertEquals(AccessResult.Loaded(QueuePublishers.PublishersUnknown), withGateway({ ok(queueWith("")) }, only) { it.queuePublishers("/", "q") })
        assertEquals(1, only.seen.size)
    }

    @Test
    fun `a queue or exchange name made only of dots can never form a dot segment of the path`() {
        val rig = Rig()
        withGateway({ path -> if (path.startsWith("/api/queues/")) ok(queueWith("..", "x")) else ok(exchangeOf("u")) }, rig) { it.queuePublishers("..", ".") }
        val paths = rig.seen.map { it.path }
        assertEquals("/api/queues/%2E%2E/%2E", paths.first())
        assertTrue(paths.none { p -> p.split("/").any { it == "." || it == ".." } }, "a dot segment reached the URL: $paths")
        assertTrue(paths.contains("/api/exchanges/%2E%2E/%2E%2E"), paths.toString())
    }

    @Test
    fun `an incoming that is malformed is Unexpected and never an exception, whatever else the answer holds`() {
        for (queue in listOf("""{"incoming":[1]}""", """{"incoming":[{"exchange":"x"}]}""", """{"incoming":[{"exchange":{"vhost":"/"}}]}""", "[]", "oops password=hunter2")) {
            val result = withGateway({ ok(queue) }) { it.queuePublishers("/", "q") }
            assertEquals(AccessResult.Unexpected("The answer was not understood."), result, queue)
        }
    }

    @Test
    fun `two different users that are both hidden stay two rows, the same hidden user on two channels is one row`() {
        val jwtA = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJhIn0.c2ln"
        val jwtB = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJiIn0.c2ln"
        val exchange = """{"name":"x","incoming":[{"channel_details":{"user":"$jwtA","name":"c1"}},{"channel_details":{"user":"$jwtB","name":"c2"}},{"channel_details":{"user":"$jwtA","name":"c3"}}]}"""
        val result = withGateway({ path -> if (path.startsWith("/api/queues/")) ok(queueWith("x")) else ok(exchange) }) { it.queuePublishers("/", "q") }
        val told = assertInstanceOf(QueuePublishers.Told::class.java, result.value())
        assertEquals(listOf(PublishesTo(SecretGuard.HIDDEN, "x", "q"), PublishesTo(SecretGuard.HIDDEN, "x", "q")), told.rows, "one row per different broker user, in the broker's order; the third channel repeats the first user")
        assertFalse(told.toString().contains("eyJhbGci"))
    }

    @Test
    fun `the same user on two exchanges is two rows, one per exchange`() {
        val queue = queueWith("x1", "x2")
        val result = withGateway({ path -> if (path.startsWith("/api/queues/")) ok(queue) else ok(exchangeOf("svc")) }) { it.queuePublishers("/", "q") }
        assertEquals(AccessResult.Loaded(QueuePublishers.Told(listOf(PublishesTo("svc", "x1", "q"), PublishesTo("svc", "x2", "q")))), result)
    }

    @Test
    fun `the virtual host and the names are one encoded path segment each, a name with a slash or a space cannot add a segment`() {
        val rig = Rig()
        withGateway({ ok(queueA) }, rig) { it.queuePublishers("my vhost/1", "a/b c") }
        assertEquals("/api/queues/my%20vhost%2F1/a%2Fb%20c", rig.only().path)
    }

    @Test
    fun `a queue that does not exist is NotFound, a refused read is NotAuthorised, the body of neither is kept`() {
        assertEquals(AccessResult.NotFound, withGateway({ Reply(404, "{}") }) { it.queuePublishers("/", "gone") })
        // M10-10 part 2 (changed ON PURPOSE): the `Not_Authorized` 401 is SignInRefused; permission bodies and garbage stay NotAuthorised.
        assertEquals(AccessResult.SignInRefused, withGateway({ Reply(401, """{"error":"not_authorized","reason":"Not_Authorized"}""") }) { it.queuePublishers("/", "q") })
        for (body in listOf("""{"error":"not_authorised","reason":"Not administrator user"}""", """{"error":"not_authorised","reason":"Access refused."}""", "garbage", "")) {
            assertEquals(AccessResult.NotAuthorised, withGateway({ Reply(401, body) }) { it.queuePublishers("/", "q") }, "body <$body>")
        }
    }

    @Test
    fun `a user or an exchange name that looks like a secret is hidden in the publisher rows`() {
        val exchange = """{"name":"x","incoming":[{"channel_details":{"user":"$jwt","name":"c1"}}]}"""
        val queue = """{"name":"q","incoming":[{"exchange":{"name":"x","vhost":"/"}}]}"""
        val result = withGateway({ path -> if (path.startsWith("/api/queues/")) ok(queue) else ok(exchange) }) { it.queuePublishers("/", "q") }
        assertEquals(AccessResult.Loaded(QueuePublishers.Told(listOf(PublishesTo(SecretGuard.HIDDEN, "x", "q")))), result)
    }

    // ---------------------------------------------------------------- safety, statuses, version

    @Test
    fun `no call ever sends anything but a GET, and never a queue message path`() {
        val rig = Rig()
        withGateway({ path -> if (path.startsWith("/api/queues/")) ok(queueB) else if (path.startsWith("/api/exchanges/")) ok(exchangeB) else envelope(emptyList()) }, rig) { g ->
            g.connections(1); g.consumers(); g.queuePublishers("/", "q.tadmin")
        }
        assertTrue(rig.seen.isNotEmpty())
        assertTrue(rig.seen.all { it.method == "GET" }, "methods: ${rig.seen.map { it.method }}")
        assertTrue(rig.seen.none { it.path.endsWith("/get") || it.path.contains("/get/") || it.path.contains("/bindings") }, "paths: ${rig.seen.map { it.path }}")
    }

    @Test
    fun `statuses map to the typed results, with the broker's reason only for the management tag, and no body is kept`() {
        val noTag = Reply(401, """{"error":"not_authorized","reason":"Not management user"}""")
        val refused = Reply(401, """{"error":"not_authorized","reason":"Not_Authorized secret-body-hunter2"}""")
        assertEquals(AccessResult.NoManagementTag, connections(noTag))
        assertEquals(AccessResult.NotAuthorised, connections(refused))
        assertEquals(AccessResult.NotAuthorised, connections(Reply(403, "forbidden hunter2")))
        assertEquals(AccessResult.Unexpected("HTTP 500"), connections(Reply(500, "boom hunter2 eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ4In0.c2ln")))
        assertEquals(AccessResult.Unexpected("HTTP 400"), connections(Reply(400, "bad page_size")))
        assertEquals(AccessResult.NoManagementTag, consumers(noTag))
        assertEquals(AccessResult.Unexpected("HTTP 503"), consumers(Reply(503, "x")))
        assertEquals(AccessResult.NoManagementTag, withGateway({ noTag }) { it.queuePublishers("/", "q") })
    }

    @Test
    fun `a broker that does not answer is Unreachable for all three calls`() {
        val engine = MockEngine { throw ConnectException("refused") }
        ManagementHttp(HttpClient(engine), "svc", "pw").use { http ->
            val g = ManagementAccessGateway(http, ManagementRequests.forProfile(tlsProfile), "4.4.1") { null }
            runBlocking {
                assertEquals(AccessResult.Unreachable, g.connections(1))
                assertEquals(AccessResult.Unreachable, g.consumers())
                assertEquals(AccessResult.Unreachable, g.queuePublishers("/", "q"))
            }
        }
    }

    @Test
    fun `a known 3x broker is never asked, by any of the three calls`() {
        val rig = Rig()
        withGateway({ ok("[]") }, rig, version = "3.13.7") { g ->
            assertEquals(AccessResult.NotOffered, g.connections(1))
            assertEquals(AccessResult.NotOffered, g.consumers())
            assertEquals(AccessResult.NotOffered, g.queuePublishers("/", "q"))
        }
        assertEquals(0, rig.seen.size, "nothing is sent to a 3.x broker (GET included)")
        assertNotNull(rig)
    }
}
