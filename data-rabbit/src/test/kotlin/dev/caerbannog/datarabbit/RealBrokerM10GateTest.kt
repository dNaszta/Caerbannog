package dev.caerbannog.datarabbit

import com.rabbitmq.client.ConnectionFactory
import com.rabbitmq.client.DefaultConsumer
import com.rabbitmq.stream.Address
import com.rabbitmq.stream.Environment
import com.rabbitmq.stream.OffsetSpecification
import dev.caerbannog.core.access.AccessAnswer
import dev.caerbannog.core.access.AccessResult
import dev.caerbannog.core.access.AccessToolReads
import dev.caerbannog.core.access.AccessToolResult
import dev.caerbannog.core.access.AccessToolTexts
import dev.caerbannog.core.access.CheckOutcome
import dev.caerbannog.core.access.CheckRequest
import dev.caerbannog.core.access.ClientsByUser
import dev.caerbannog.core.access.ClientsQueue
import dev.caerbannog.core.access.ClientsRequest
import dev.caerbannog.core.access.ClientsStream
import dev.caerbannog.core.access.ClientsColumns
import dev.caerbannog.core.access.OAuthPlugin
import dev.caerbannog.core.access.OAuthPluginReading
import dev.caerbannog.core.access.PermissionsPart
import dev.caerbannog.core.access.PublishesTo
import dev.caerbannog.core.access.SecretGuard
import dev.caerbannog.core.access.StreamClientsView
import dev.caerbannog.core.access.ToolPermissionsUnavailable
import dev.caerbannog.core.access.fixtures.AccessMatchCase
import dev.caerbannog.core.access.fixtures.AccessMatchCases
import dev.caerbannog.core.access.fixtures.BrokerAnswer
import dev.caerbannog.core.access.fixtures.CaseOperation
import dev.caerbannog.core.access.fixtures.MatcherExpectation
import dev.caerbannog.core.connections.ConnectionProfile
import dev.caerbannog.core.streams.CatalogResult
import io.ktor.client.plugins.api.createClientPlugin
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.eclipse.paho.mqttv5.client.MqttClient
import org.eclipse.paho.mqttv5.client.MqttConnectionOptions
import org.eclipse.paho.mqttv5.client.persist.MemoryPersistence
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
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
 * M10-09, gate M10 (`@gate-M10 @broker`), step 2 (test developer): the Access reads of the PRODUCT code on a real RabbitMQ 4.4.1 broker (`BrokerImages.CURRENT_4X`), one container for
 * the class, built as the spikes build it (`accessBroker`: OAuth 2 backend with a static signing key, internal users, stream, MQTT, `management.rates_mode = detailed`).
 * Brief `docs/tasks/M10-09-gate-access-on-a-real-broker.md`, scenarios G1 to G8 (features `23`, `24` and `27_access_gate.feature`); the test names are the scenario names.
 * Under test: `ManagementAccessGateway`, `ManagementMqttCatalog` and the core `AccessToolReads` (summary, check, clients; their result is scanned as text, the stdio server is not part of the
 * gate), all over ONE request-recording `ManagementHttp` layer per reader (every request of every reader also goes into [allSeen], which G8 checks).
 * The spikes' raw `AccessHttp`/`env.admin` calls are the TEST's own side (set-up, expected values, statistics polling) and are never recorded as product requests.
 * Safety: the product only GETs; the AMQP clients here are test code on a throwaway container (publish N messages, hold a consumer for G4), the product never reads a queue message.
 * Scenario 22 ("The preview agrees with a real broker for a table of cases") is `RealBrokerAccessMatchTest`'s; G5 asks a handful of its rows through the core reads.
 * Run: `./gradlew :data-rabbit:brokerTest --tests '*RealBrokerM10GateTest*'`.
 */
@Tag("broker")
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class RealBrokerM10GateTest {
    private lateinit var env: AccessEnv
    private val admin = "g-admin-" + uniq()

    /** Every request of every product reader of this class. */
    private val allSeen = CopyOnWriteArrayList<Seen>()

    private data class Seen(val method: String, val path: String, val query: String?) {
        override fun toString() = "$method $path${query?.let { "?$it" } ?: ""}"
    }

    private class RecorderConfig { var sink: (Seen) -> Unit = {} }

    private val recorder = createClientPlugin("m10-09-recorder", ::RecorderConfig) {
        val sink = pluginConfig.sink
        onRequest { request, _ ->
            val uri = URI(request.url.buildString())
            sink(Seen(request.method.value, uri.rawPath.orEmpty(), uri.rawQuery))
        }
    }

    @BeforeAll
    fun start() {
        env = AccessEnv("M10-09", accessBroker(extraConf = "management.rates_mode = detailed\n").also { it.start() })
        val overview = env.http.get("/api/overview", env.guest).obj
        AccessFacts.note("M10-09", "image=${BrokerImages.CURRENT_4X} rabbitmq=${overview?.field("rabbitmq_version")} erlang=${overview?.field("erlang_version")}")
        env.addUser(admin, "administrator", "/")
    }

    @AfterAll
    fun stop() {
        if (::env.isInitialized) {
            runCatching { env.deleteUser(admin) }
            runCatching { env.container.stop() }
        }
    }

    // ------------------------------------------------------------------------------------------------------------------------------------------ helpers

    /** One signed-in reader: the product gateway, catalog and tool reads over one recording [ManagementHttp] (plain listener of the throwaway broker, a profile with "Use TLS" off). */
    private inner class Rig(val user: String, val secret: String) : AutoCloseable {
        val seen = CopyOnWriteArrayList<Seen>()
        private val client = TlsSupport.buildHttpClient(BrokerTransport.Plain, 10_000, 30_000).config {
            install(recorder) { sink = { seen += it; allSeen += it } }
        }
        private val http = ManagementHttp(client, user, secret)
        private val profile = ConnectionProfile(
            name = "gate", host = env.host, virtualHost = "/", username = user, streamPort = env.streamPort(), managementPort = env.container.getMappedPort(15672), tls = false,
        )
        private val requests = ManagementRequests.forProfile(profile)
        val gateway = ManagementAccessGateway(http, requests, "4.4.1") { secret }
        val catalog = ManagementMqttCatalog(http, requests) { secret }
        val tools = AccessToolReads(gateway)

        override fun close() = http.close()
        override fun toString() = "Rig(gateway=$gateway, catalog=$catalog)"
    }

    private fun internalRig(user: String) = Rig(user, ACCESS_PASSWORD)

    /** What is closed at the end of a test, in reverse order of adding. */
    private class Held : AutoCloseable {
        private val closers = mutableListOf<() -> Unit>()
        fun add(closer: () -> Unit) { closers += closer }
        override fun close() { closers.asReversed().forEach { runCatching(it) }; closers.clear() }
    }

    private fun Held.user(name: String, tags: String, vhost: String? = "/") {
        env.addUser(name, tags, vhost)
        add { env.deleteUser(name) }
    }

    /** An AMQP connection of [user] named [connectionName]. */
    private fun Held.amqp(user: String, connectionName: String): com.rabbitmq.client.Connection =
        accessAmqp(env, user, ACCESS_PASSWORD, "/", connectionName).also { conn -> add { conn.close() } }

    private fun Held.queue(name: String) {
        add { env.admin("DELETE", "/api/queues/%2F/$name") }
    }

    /** A stream with a publisher (one message) and a consumer of [user]. The stream is deleted at the end. */
    private fun Held.stream(user: String, stream: String) {
        val environment = Environment.builder().host(env.host).port(env.streamPort()).username(user).password(ACCESS_PASSWORD)
            .addressResolver { Address(env.host, env.streamPort()) }.build()
        add { environment.close() }
        environment.streamCreator().stream(stream).create()
        add { environment.deleteStream(stream) }
        val producer = environment.producerBuilder().stream(stream).build()
        add { producer.close() }
        producer.send(producer.messageBuilder().addData("gate".toByteArray()).build()) { }
        val consumer = environment.consumerBuilder().stream(stream).offset(OffsetSpecification.first()).messageHandler { _, _ -> }.build()
        add { consumer.close() }
    }

    private class Live(val queue: String, val exchange: String, val stream: String)

    /** A quorum queue with a consumer, an exchange publishing to it, a stream with a publisher and a consumer: all of [user]. */
    private fun Held.liveSet(user: String, s: String): Live {
        val live = Live("g-q-$s", "g-x-$s", "g-st-$s")
        queue(live.queue)
        val conn = amqp(user, "g-amqp-$s")
        val ch = conn.createChannel()
        ch.queueDeclare(live.queue, true, false, false, mapOf("x-queue-type" to "quorum"))
        ch.exchangeDeclare(live.exchange, "direct", false, true, null)
        ch.queueBind(live.queue, live.exchange, "k")
        ch.basicConsume(live.queue, true, "consumer-$s", object : DefaultConsumer(ch) {})
        val pub = conn.createChannel()
        pub.confirmSelect()
        pub.basicPublish(live.exchange, "k", null, "gate".toByteArray())
        pub.waitForConfirmsOrDie(5_000)
        stream(user, live.stream)
        return live
    }

    /** Test-side polling of a product read until [read] gives a value, bounded; statistics lag is about 5 s. */
    private fun <T : Any> awaitValue(what: String, seconds: Long = 60, read: suspend () -> T?): T {
        var value: T? = null
        awaitUntil(what, seconds) { value = runBlocking { read() }; value != null }
        return checkNotNull(value)
    }

    private fun <T> tool(result: AccessToolResult<T>): T = (result as? AccessToolResult.Ok)?.value ?: throw AssertionError("expected the tool to answer, got $result")

    private inline fun <reified T> loaded(result: AccessResult<T>): T = (result as? AccessResult.Loaded)?.value ?: throw AssertionError("expected Loaded, got $result")

    /** [text] must hold none of the minted tokens, their payloads, the internal password, key material (the spike scan) and none of [secrets]. Failure messages never print a secret. */
    private fun assertNoLeak(label: String, text: String, vararg secrets: String) {
        val before = AccessSecrets.leaks.size
        AccessSecrets.scan(label, text)
        val fresh = AccessSecrets.leaks.drop(before)
        assertTrue(fresh.isEmpty(), "$label leaks: $fresh")
        secrets.forEachIndexed { i, secret -> assertFalse(secret in text, "$label holds secret value number $i (${secret.length} characters)") }
    }

    /** Rows of a stream read with at least one publisher and one consumer and none still settling (the first read after an attach may hold `{}` connection details, S-Q). */
    private fun settled(read: ClientsStream): Boolean = (read.view as? StreamClientsView.Rows)?.let { r ->
        r.publishers.isNotEmpty() && r.consumers.isNotEmpty() && r.publishers.none { it.settling } && r.consumers.none { it.settling }
    } == true

    private fun intField(reply: AccessReply, name: String): Int? = reply.obj?.get(name)?.jsonPrimitive?.intOrNull

    // ------------------------------------------------------------------------------------------------------------------------------------------ G1

    @Test
    @Order(1)
    fun `A real broker with the OAuth 2 backend recognises the token user and no token leaks`() = runBlocking<Unit> {
        val s = uniq()
        val vhost = "/g1-$s"
        val form = "%2Fg1-$s"
        val rs = ACCESS_RESOURCE_SERVER
        val sub = "g1-sub-$s"
        val admins = listOf("$rs.tag:administrator", "$rs.configure:$form/*", "$rs.write:$form/*", "$rs.read:$form/*")
        val adminToken = accessToken(sub, admins)
        val clientOnly = accessToken(null, admins, extra = mapOf("client_id" to "g1-client-$s"))
        val both = accessToken("$sub-b", admins, extra = mapOf("client_id" to "g1-client-ignored-$s"))
        val scoped = accessToken("$sub-scoped", listOf("$rs.tag:management", "$rs.read:$form/*"))
        val tokens = arrayOf(adminToken, clientOnly, both, scoped)
        val before = AccessSecrets.leaks.size
        Held().use { held ->
            env.addVhost(vhost); held.add { env.admin("DELETE", "/api/vhosts/${env.encode(vhost)}") }
            held.user("g1-mon-$s", "monitoring")

            Rig(sub, adminToken).use { rig ->
                val who = loaded(rig.gateway.whoAmI())
                assertFalse(who.isInternalUser, "a token user is not an internal user (whoami.is_internal_user)")
                assertEquals(sub, who.name, "the user is the token's sub")
                assertTrue("administrator" in who.tags, "tags ${who.tags}")
                val plugin = awaitValue("the nodes answer lists every key (the first answer after a start has 6)") { (rig.gateway.plugins() as? AccessResult.Loaded)?.value }
                assertEquals(OAuthPlugin.Loaded, plugin, "an administrator token reads the plugin line from /api/nodes")
                val summary = tool(rig.tools.summary(null, includePermissions = true))
                assertTrue(summary.tokenUser)
                assertEquals(OAuthPluginReading.Loaded, summary.signIn.oauth2Plugin, "the plugin is loaded; it is never said to be in use")
                assertEquals(PermissionsPart.NotReadable(AccessToolTexts.TOKEN_USER_PERMISSIONS), summary.permissions, "a token user's permissions come from the token")
                assertNoLeak("G1 token administrator reads", listOf(who, plugin, summary, rig).joinToString("\n"), *tokens)
            }
            // basic auth with the token as the password works with any name (S-A): the user is still the token's sub
            Rig("someone-else-$s", adminToken).use { rig ->
                assertEquals(sub, loaded(rig.gateway.whoAmI()).name, "whoami ignores the basic user name for a token")
            }
            // user derivation: sub, then client_id
            Rig("x", clientOnly).use { rig ->
                val who = loaded(rig.gateway.whoAmI())
                assertEquals("g1-client-$s", who.name, "no sub: the user is the client_id claim")
                assertFalse(who.isInternalUser)
            }
            Rig("x", both).use { rig -> assertEquals("$sub-b", loaded(rig.gateway.whoAmI()).name, "sub wins over client_id") }
            // the scope notation for a vhost with a leading slash is %2F (S-J): the vhost list of a token with only that scope is that vhost
            Rig(sub, scoped).use { rig ->
                val vhosts = loaded(rig.gateway.virtualHosts())
                assertTrue(vhost in vhosts, "the scope $form/* gives the virtual host $vhost: $vhosts")
                assertFalse("/" in vhosts, "and not the default one: $vhosts")
                assertNoLeak("G1 scoped token reads", vhosts.toString(), *tokens)
            }
            // the raw answers of the broker (the spike's own client scans every body for the minted tokens)
            for (auth in listOf(AccessAuth.Basic(sub, adminToken), AccessAuth.Bearer(adminToken), AccessAuth.Basic("anyone", clientOnly))) {
                for (path in listOf("/api/whoami", "/api/vhosts", "/api/nodes")) env.http.get(path, auth)
            }

            // M10-05 owes a monitoring capture of /api/nodes: an internal user with only the monitoring tag
            val mon = AccessAuth.Basic("g1-mon-$s", ACCESS_PASSWORD)
            var nodes = AccessReply(0, "")
            awaitUntil("the nodes answer for the monitoring user has enabled_plugins", 45) {
                nodes = env.http.get("/api/nodes", mon)
                nodes.ok && (nodes.arr?.firstOrNull() as? JsonObject)?.containsKey("enabled_plugins") == true
            }
            AccessFacts.note("M10-09", "GET /api/nodes as internal monitoring user: status=${nodes.status} nodes=${nodes.arr?.size} keys of node 1=${(nodes.arr?.firstOrNull() as? JsonObject)?.keys?.size}")
            AccessFacts.fixture("s-c-nodes-monitoring-internal", "GET /api/nodes as an internal user with only the monitoring tag (M10-09 G1)", nodes)
            internalRig("g1-mon-$s").use { rig ->
                val plugin = awaitValue("the plugin line for a monitoring user") { (rig.gateway.plugins() as? AccessResult.Loaded)?.value }
                assertEquals(OAuthPlugin.Loaded, plugin, "a monitoring user reads the plugin line too")
            }
        }
        assertEquals(emptyList<String>(), AccessSecrets.leaks.drop(before), "a raw answer held a minted token or the internal password")
    }

    // ------------------------------------------------------------------------------------------------------------------------------------------ G2

    @Test
    @Order(2)
    fun `A real broker's clients are listed by user and nothing leaks`() = runBlocking<Unit> {
        val s = uniq()
        val (userA, userB, userC, userD) = listOf("g2a-$s", "g2b-$s", "g2c-$s", "g2d-$s")
        val consumerQueue = "g2cq-$s"
        val depthQueue = "g2dq-$s"
        val published = 5
        Held().use { held ->
            listOf(userA, userB, userC, userD).forEach { held.user(it, "") }
            held.queue(consumerQueue); held.queue(depthQueue)
            // A: AMQP consumer, B: AMQP publisher (N messages into a quorum queue nobody consumes), C: stream publisher, D: MQTT 5 client
            val chA = held.amqp(userA, "g2-consumer-$s").createChannel()
            chA.queueDeclare(consumerQueue, true, false, false, mapOf("x-queue-type" to "quorum"))
            chA.basicConsume(consumerQueue, true, "g2-consumer", object : DefaultConsumer(chA) {})
            val chB = held.amqp(userB, "g2-publisher-$s").createChannel()
            chB.queueDeclare(depthQueue, true, false, false, mapOf("x-queue-type" to "quorum"))
            chB.confirmSelect()
            repeat(published) { chB.basicPublish("", depthQueue, null, "gate-$it".toByteArray()) }
            chB.waitForConfirmsOrDie(10_000)
            held.stream(userC, "g2st-$s")
            val mqttId = "g2-mqtt-$s"
            val mqtt = MqttClient("tcp://${env.host}:${env.mqttPort()}", mqttId, MemoryPersistence())
            mqtt.connect(MqttConnectionOptions().apply { isCleanStart = true; userName = userD; password = ACCESS_PASSWORD.toByteArray() })
            held.add { runCatching { mqtt.disconnect() }; runCatching { mqtt.close(true) } }

            val depth = env.awaitJson("the queue holds $published messages", "/api/queues/%2F/$depthQueue") { intField(it, "messages") == published }
            assertEquals(0, intField(depth, "consumers"), "before the reads: nobody consumes the depth queue")

            internalRig(admin).use { rig ->
                val page = awaitValue("the four connections of the four users") {
                    (rig.gateway.connections(1) as? AccessResult.Loaded)?.value?.takeIf { p -> listOf(userA, userB, userC, userD).all { u -> p.items.any { it.user == u } } }
                }
                fun rowOf(user: String) = page.items.first { it.user == user }
                assertEquals("g2-consumer-$s", rowOf(userA).connectionName)
                assertEquals("g2-publisher-$s", rowOf(userB).connectionName)
                assertTrue(rowOf(userA).protocol.orEmpty().startsWith("AMQP"), "protocol ${rowOf(userA).protocol}")
                assertTrue(rowOf(userC).protocol.orEmpty().contains("stream", ignoreCase = true), "the stream client's protocol: ${rowOf(userC).protocol}")
                val mqttRow = rowOf(userD)
                assertTrue(mqttRow.protocol.orEmpty().startsWith("MQTT", ignoreCase = true), "protocol ${mqttRow.protocol}")
                assertEquals(mqttId, mqttRow.clientId, "the MQTT row's clientId is the client_id client property (S-Q)")
                assertEquals("none", mqttRow.authMechanism, "the MQTT auth_mechanism is none (S-Q)")
                val consumers = awaitValue("the AMQP consumer in the consumer list") {
                    (rig.gateway.consumers() as? AccessResult.Loaded)?.value?.takeIf { l -> l.items.any { it.queue == consumerQueue && it.user == userA } }
                }

                val byUser = tool(rig.tools.clients(ClientsRequest(null, null, null, "/", 500))) as ClientsByUser
                for (user in listOf(userA, userB, userC, userD)) assertTrue(byUser.rows.any { it.user == user }, "the tool lists a connection of $user")
                assertTrue(byUser.groups.map { it.user }.containsAll(listOf(userA, userB, userC, userD)), "one group per user: ${byUser.groups.map { it.user }}")
                assertTrue(byUser.mqtt.any { it.user == userD && it.label == mqttId }, "the MQTT client appears under its user with its client id")
                assertFalse(byUser.ownConnectionsOnly, "an administrator sees every connection")

                // columns keeps the client properties out (the request asks for named columns only, never the client properties of a hostile client)
                val asked = rig.seen.filter { it.path == "/api/connections" }
                assertTrue(asked.isNotEmpty() && asked.all { it.query.orEmpty().contains("columns=") && it.query.orEmpty().contains("page_size=500") }, "connection requests: $asked")
                assertEquals(ClientsColumns.CONNECTIONS.joinToString(","), java.net.URLDecoder.decode(asked.first().query.orEmpty().substringAfter("columns=").substringBefore('&'), Charsets.UTF_8))

                assertNoLeak("G2 clients", listOf(page, consumers, byUser).joinToString("\n"))
            }
            // the queue still holds every message and nobody consumed it: the product read nothing from it
            val after = env.awaitJson("the queue still holds $published messages", "/api/queues/%2F/$depthQueue") { intField(it, "messages") == published }
            assertEquals(0, intField(after, "consumers"), "the product attached no consumer to the queue")
            assertEquals(published, intField(after, "messages"), "the reads left the queue as it was")
        }
    }

    // ------------------------------------------------------------------------------------------------------------------------------------------ G3

    @Test
    @Order(3)
    fun `Hostile connection values on a real broker never reach a result`() = runBlocking<Unit> {
        val s = uniq()
        val user = "g3u-$s"
        val jwtName = accessToken("g3-conn-$s", listOf("$ACCESS_RESOURCE_SERVER.read:*/*"))
        val uri = "amqps://svc:hunter2@broker.internal"
        val heldName = "app-$ACCESS_PASSWORD-$s"
        Held().use { held ->
            held.user(user, "")
            held.amqp(user, jwtName)
            held.amqp(user, uri)                       // fallback of the brief: the URI in connection_name
            held.amqp(user, heldName)                  // the held password inside a connection name
            // a client PROPERTY with the URI (product is one the gateway reads: it keeps product, version and platform of client_properties)
            val factory = ConnectionFactory().apply {
                host = env.host; port = env.amqpPort(); username = user; password = ACCESS_PASSWORD; virtualHost = "/"
                isAutomaticRecoveryEnabled = false
                clientProperties = HashMap(clientProperties).apply { put("product", uri); put("platform", "p-$uri") }
            }
            val productConn = factory.newConnection("g3-product-$s")
            held.add { productConn.close() }
            val secrets = arrayOf(jwtName, uri, "hunter2", ACCESS_PASSWORD, jwtName.split('.')[1], "svc:hunter2")

            internalRig(admin).use { rig ->
                val page = awaitValue("the four hostile connections") {
                    (rig.gateway.connections(1) as? AccessResult.Loaded)?.value?.takeIf { p -> p.items.count { it.user == user } == 4 }
                }
                val mine = page.items.filter { it.user == user }
                AccessFacts.note("M10-09", "hostile product property: the gateway read product=${mine.singleOrNull { it.connectionName == "g3-product-$s" }?.product} (hidden means the URI in client_properties.product is read and replaced); hidden on the page=${page.hidden}")
                assertTrue(page.hidden >= 3, "the token-shaped name, the URI name and the held password name are counted as hidden, got ${page.hidden}")
                assertEquals(4, mine.size, "the rows still appear: hidden, not dropped")
                assertTrue(mine.count { it.connectionName == SecretGuard.HIDDEN } >= 3, "the three hostile names read hidden: ${mine.map { it.connectionName }}")
                assertTrue(mine.any { it.connectionName == "g3-product-$s" }, "the connection with the hostile client property keeps its harmless name")
                assertNoLeak("G3 gateway page", page.toString(), *secrets)

                val byUser = tool(rig.tools.clients(ClientsRequest(user, null, null, "/", 500))) as ClientsByUser
                assertTrue(byUser.hidden >= 3, "the tool counts the hidden values: ${byUser.hidden}")
                assertEquals(4, byUser.rows.size, "the tool still lists every row of the user")
                assertNoLeak("G3 tool result", byUser.toString(), *secrets)
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------------------------------------ G4

    @Test
    @Order(4)
    fun `A real queue's and a real stream's clients are listed, and a management user sees only its own`() = runBlocking<Unit> {
        val s = uniq()
        val (userQ, userS, userM) = listOf("g4q-$s", "g4s-$s", "g4m-$s")
        Held().use { held ->
            held.user(userQ, ""); held.user(userS, ""); held.user(userM, "management")
            val q = held.liveSet(userQ, "${s}q")        // quorum queue consumer of userQ, exchange publisher of userQ, and a stream of userQ
            val st = held.liveSet(userS, "${s}s")       // a stream publisher and consumer of userS (its queue set is the queue side of userS)
            val own = held.liveSet(userM, "${s}m")      // the management-only user's own queue and stream

            internalRig(admin).use { rig ->
                val queue = awaitValue("the consumer and the publisher of ${q.queue}") {
                    (rig.tools.clients(ClientsRequest(null, q.queue, null, "/", null)) as? AccessToolResult.Ok)?.value?.let { it as? ClientsQueue }
                        ?.takeIf { c -> c.consumers.any { it.user == userQ } && c.publishers.any { it.user == userQ } }
                }
                assertTrue(queue.found)
                assertEquals(listOf(userQ), queue.consumers.map { it.user }.distinct(), "the consumer appears under the user the broker reports")
                assertTrue(PublishesTo(userQ, q.exchange, q.queue) in queue.publishers, "the publisher appears as publishing to the exchange, which routes to the queue: ${queue.publishers}")
                assertFalse(queue.ownConnectionsOnly)

                val stream = awaitValue("settled stream rows of ${st.stream}") {
                    val c = (rig.tools.clients(ClientsRequest(null, null, st.stream, "/", null)) as? AccessToolResult.Ok)?.value as? ClientsStream
                    c?.takeIf { settled(it) }
                }
                val rows = stream.view as StreamClientsView.Rows
                assertEquals(listOf(userS), rows.publishers.map { it.user }.distinct(), "the stream publisher appears under the user the broker reports")
                assertEquals(listOf(userS), rows.consumers.map { it.user }.distinct(), "the stream consumer appears under the user the broker reports")
                assertNoLeak("G4 administrator reads", listOf(queue, stream).joinToString("\n"))
            }

            internalRig(userM).use { rig ->
                val ownStream = awaitValue("the management user's own stream rows, settled") {
                    val c = (rig.tools.clients(ClientsRequest(null, null, own.stream, "/", null)) as? AccessToolResult.Ok)?.value as? ClientsStream
                    c?.takeIf { settled(it) }
                }
                val ownRows = ownStream.view as StreamClientsView.Rows
                assertTrue(ownStream.ownConnectionsOnly, "the result says it lists the user's own connections only")
                assertEquals(listOf(userM), (ownRows.publishers.map { it.user } + ownRows.consumers.map { it.user }).distinct(), "its own stream rows")

                // another user's stream and queue: empty lists (S-Q: stream endpoints and consumers filter by user); the administrator read above proves the rows exist
                val foreign = tool(rig.tools.clients(ClientsRequest(null, null, st.stream, "/", null))) as ClientsStream
                val foreignRows = foreign.view as StreamClientsView.Rows
                assertTrue(foreign.ownConnectionsOnly)
                assertEquals(emptyList<Any>(), foreignRows.publishers + foreignRows.consumers, "another user's stream shows nothing to a management-only user")
                val foreignQueue = tool(rig.tools.clients(ClientsRequest(null, q.queue, null, "/", null))) as ClientsQueue
                assertTrue(foreignQueue.ownConnectionsOnly)
                assertEquals(emptyList<Any>(), foreignQueue.consumers, "another user's queue consumers are not listed to a management-only user")
                val byUser = tool(rig.tools.clients(ClientsRequest(null, null, null, "/", 500))) as ClientsByUser
                assertTrue(byUser.ownConnectionsOnly)
                assertTrue(byUser.rows.isNotEmpty() && byUser.rows.all { it.user == userM }, "by user: only its own connections: ${byUser.rows.map { it.user }.distinct()}")
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------------------------------------ G5

    @Test
    @Order(5)
    fun `The summary and the check agree with a real broker for an administrator`() = runBlocking<Unit> {
        val s = uniq()
        val user = "g5u-$s"
        val otherVhost = "g5v-$s"
        val pub = AccessMatchCases.all.filter {
            it.matcherApplies && it.operation == CaseOperation.PublishToExchange && it.topic == null && it.broker != BrokerAnswer.CannotBeSet && it.write != ".*" && it.configure == ".*" && it.read == ".*" &&
                it.question.name.let { n -> n.isNotEmpty() && n.length < 100 && n.all { c -> c.isLetterOrDigit() || c in "._-" } && !n.startsWith("amq.") }
        }
        val sample: List<AccessMatchCase> = pub.filter { it.expect == MatcherExpectation.WouldMatch }.take(3) + pub.filter { it.expect == MatcherExpectation.NoMatch }.take(3) +
            pub.filter { it.expect == MatcherExpectation.Unreadable }.take(2)
        assertTrue(sample.count { it.expect == MatcherExpectation.Unreadable } >= 1 && sample.count { it.expect == MatcherExpectation.WouldMatch } >= 1 && sample.count { it.expect == MatcherExpectation.NoMatch } >= 1, "the sample needs one row of each kind: ${sample.map { it.id }}")
        Held().use { held ->
            held.user(user, "")
            env.addVhost(otherVhost); held.add { env.admin("DELETE", "/api/vhosts/${env.encode(otherVhost)}") }
            check(amqpOp(env, "guest", "guest", "/") { ch -> sample.map { it.question.name }.distinct().forEach { ch.exchangeDeclare(it, "direct", false, true, null) } } == "allowed") { "exchanges not declared" }
            held.add { sample.map { it.question.name }.distinct().forEach { env.admin("DELETE", "/api/exchanges/%2F/$it") } }

            internalRig(admin).use { rig ->
                // the summary lists the rows the broker holds: two vhosts, a topic permission
                check(env.setPermissions(user, "/", "^cfg\\..*", "^ex\\..*", ".*").ok)
                check(env.setPermissions(user, otherVhost, ".*", "^ex\\..*", "^q\\..*").ok)
                check(env.setTopicPermissions(user, "/", "amq.topic", "^a\\..*", ".*").ok)
                val summary = tool(rig.tools.summary(user, includePermissions = true))
                val readable = summary.permissions as? PermissionsPart.Readable ?: throw AssertionError("expected readable permissions, got ${summary.permissions}")
                val brokerRows = env.admin("GET", "/api/users/$user/permissions").arr.orEmpty().map { it.jsonObject }
                val brokerTopics = env.admin("GET", "/api/users/$user/topic-permissions").arr.orEmpty().map { it.jsonObject }
                assertEquals(user, readable.user)
                assertEquals(
                    brokerRows.map { listOf(it.field("vhost"), it.field("configure"), it.field("write"), it.field("read")) }.sortedBy { it.first() },
                    readable.rows.map { listOf(it.vhost, it.configure.text, it.write.text, it.read.text) }.sortedBy { it.first() },
                    "the summary's permission rows are the broker's",
                )
                assertEquals(
                    brokerTopics.map { listOf(it.field("vhost"), it.field("exchange"), it.field("write"), it.field("read")) },
                    readable.topicRows.map { listOf(it.vhost, it.exchange, it.write.text, it.read.text) },
                    "the summary's topic permission rows are the broker's",
                )
                assertEquals(0, readable.omittedRows)
                assertNoLeak("G5 summary", summary.toString())

                // the check agrees with the real operation on a fresh connection, row by row of the sample
                val disagreements = mutableListOf<String>()
                for (case in sample) {
                    check(env.setPermissions(user, "/", case.configure, case.write, case.read).ok) { "permissions of ${case.id} not stored" }
                    env.admin("DELETE", "/api/topic-permissions/%2F/$user")
                    val q = case.question
                    val real = amqpOp(env, user, ACCESS_PASSWORD, "/") { it.publishConfirmed(q.name, q.routingKey.orEmpty()) }
                    val checked = tool(rig.tools.check(CheckRequest("publish", "/", q.name, q.routingKey, user)))
                    val answer = (checked.outcome as? CheckOutcome.Answered)?.answer
                    val said = when (answer) {
                        is AccessAnswer.WouldMatch -> MatcherExpectation.WouldMatch
                        is AccessAnswer.NoMatch -> MatcherExpectation.NoMatch
                        is AccessAnswer.UnreadablePattern -> MatcherExpectation.Unreadable
                        else -> null
                    }
                    if (said != case.expect) disagreements += "${case.describe}: the table expects ${case.expect}, the check said $answer"
                    if (real.startsWith("connect-failed")) disagreements += "${case.describe}: could not connect: $real"
                    if (said == MatcherExpectation.WouldMatch && real != "allowed") disagreements += "${case.describe}: the check said would match, the broker did: $real"
                    if (said == MatcherExpectation.NoMatch && !real.startsWith("refused")) disagreements += "${case.describe}: the check said no match, the broker did: $real"
                }
                assertEquals(emptyList<String>(), disagreements, "the check disagrees with the broker")
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------------------------------------ G6

    @Test
    @Order(6)
    fun `A user with only the management tag gets no permission request`() = runBlocking<Unit> {
        val s = uniq()
        val user = "g6m-$s"
        Held().use { held ->
            held.user(user, "management")
            internalRig(user).use { rig ->
                val summary = tool(rig.tools.summary(null, includePermissions = true))
                assertEquals(listOf("management"), summary.tags)
                assertEquals(PermissionsPart.NotReadable(AccessToolTexts.ONLY_ADMINISTRATOR), summary.permissions, "the summary says the permissions cannot be read")
                val checked = tool(rig.tools.check(CheckRequest("publish", "/", "ex.orders", "k", null)))
                assertEquals(CheckOutcome.NotReadable(ToolPermissionsUnavailable.Locked), checked.outcome, "the check says the permissions cannot be read")
                assertTrue(rig.seen.isNotEmpty(), "the reads sent something (whoami), the test would prove nothing otherwise")
                val forbidden = rig.seen.filter { it.path.startsWith("/api/users") || it.path.contains("permissions") }
                assertEquals(emptyList<Seen>(), forbidden, "no request for users or permissions was sent: the tag decides, not the broker's 401. Sent: ${rig.seen}")
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------------------------------------ G7

    @Test
    @Order(7)
    fun `A JWT-shaped MQTT client id and topic are hidden on a real broker`() = runBlocking<Unit> {
        val s = uniq()
        val user = "g7u-$s"
        val jwtId = accessToken("g7-client-$s", listOf("$ACCESS_RESOURCE_SERVER.read:*/*"))
        val jwtTopic = accessToken("g7-topic-$s", listOf("$ACCESS_RESOURCE_SERVER.write:*/*"))
        Held().use { held ->
            held.user(user, "")
            val client = MqttClient("tcp://${env.host}:${env.mqttPort()}", jwtId, MemoryPersistence())
            client.connect(MqttConnectionOptions().apply { isCleanStart = true; userName = user; password = ACCESS_PASSWORD.toByteArray() })
            held.add { runCatching { client.disconnect() }; runCatching { client.close(true) } }
            client.subscribe(jwtTopic, 1)
            internalRig(admin).use { rig ->
                val row = awaitValue("the MQTT client with its subscription") {
                    ((rig.catalog.listClients("/")) as? CatalogResult.Success)?.value?.firstOrNull { it.username == user && it.subscriptions.isNotEmpty() }
                }
                env.admin("GET", "/api/bindings/%2F").arr.orEmpty().map { it.jsonObject }.filter { it.field("destination").startsWith("mqtt-subscription-") && jwtId.take(20) in it.field("destination") }.forEach {
                    val key = it.field("routing_key")
                    AccessFacts.note("M10-09", "G7 raw binding: source=${it.field("source")} routing_key chars=${key.length} dots=${key.count { c -> c == '.' }} startsWithJwtHeader=${key.startsWith("eyJ")} slashes=${key.count { c -> c == '/' }} equalsTopic=${key == jwtTopic}")
                }
                AccessFacts.note("M10-09", "G7 product row: subscriptions=${row.subscriptions.size} hiddenValues=${row.hiddenValues}")
                assertEquals(SecretGuard.HIDDEN, row.clientId, "the client id shows as hidden")
                assertTrue(row.rowKey.startsWith("hidden-"), "a hidden row has a hidden key: ${row.rowKey}")
                assertEquals(listOf(SecretGuard.HIDDEN), row.subscriptions.map { it.topic }, "the topic shows as hidden")
                assertTrue(row.subscriptions.single().hidden)
                assertEquals(2, row.hiddenValues, "2 values are counted as hidden (client id and topic)")
                assertNoLeak("G7 MQTT row", row.toString(), jwtId, jwtTopic, jwtId.split('.')[1], jwtTopic.split('.')[1])
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------------------------------------ G8

    @Test
    @Order(8)
    fun `Every request of the Access reads on a real broker is a GET`() = runBlocking<Unit> {
        // The log is the one of the whole class; run one read of each kind first so the test never proves nothing when run on its own.
        internalRig(admin).use { rig ->
            tool(rig.tools.summary(null, includePermissions = true))
            tool(rig.tools.clients(ClientsRequest(null, null, null, "/", 10)))
        }
        val seen = allSeen.toList()
        assertTrue(seen.size >= 10, "the request log is empty or nearly: ${seen.size} requests")
        val allowed = listOf(
            Regex("/api/whoami"), Regex("/api/vhosts"), Regex("/api/nodes"), Regex("/api/users/[^/]+/permissions"), Regex("/api/users/[^/]+/topic-permissions"),
            Regex("/api/connections"), Regex("/api/consumers"), Regex("/api/queues/[^/]+/[^/]+"), Regex("/api/exchanges/[^/]+/[^/]+"),
            Regex("/api/stream/publishers/[^/]+/[^/]+"), Regex("/api/stream/consumers/[^/]+"),
            Regex("/api/bindings/[^/]+"), // the MQTT catalog's subscription join (M10-07c)
        )
        for (r in seen) {
            assertEquals("GET", r.method, "a ${r.method} was sent: $r")
            assertFalse(r.path.endsWith("/get") || r.path.contains("/get/"), "a message endpoint was asked: $r")
            assertFalse(r.path.contains("shovel", ignoreCase = true), "a shovel endpoint was asked: $r")
            assertFalse(r.path.contains("/api/parameters"), "a parameters endpoint was asked: $r")
            assertTrue(allowed.any { it.matches(r.path) }, "a path outside the Access contract and the MQTT catalog was asked: $r")
        }
        AccessFacts.note("M10-09", "request log of the class: ${seen.size} requests, paths: ${seen.map { it.path.replace(Regex("[0-9a-f]{8}"), "<id>") }.distinct().sorted()}")
    }

    private companion object {
        fun uniq(): String = UUID.randomUUID().toString().take(8)
    }
}
