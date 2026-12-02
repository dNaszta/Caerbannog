package dev.caerbannog.acceptance.mcpaccess

import dev.caerbannog.acceptance.accessview.StepText
import dev.caerbannog.acceptance.connections.FakeBrokerReachabilityChecker
import dev.caerbannog.acceptance.connections.InMemoryConnectionProfileRepository
import dev.caerbannog.core.access.AccessResult
import dev.caerbannog.core.access.AccessToolLimits
import dev.caerbannog.core.access.AccessToolTexts
import dev.caerbannog.core.access.SecretGuard
import dev.caerbannog.core.access.SignInTexts
import dev.caerbannog.core.access.fakes.FakeAccessGateway
import dev.caerbannog.core.access.fakes.HostileValues
import dev.caerbannog.core.access.fakes.ReadOnlyToolNames
import dev.caerbannog.core.connections.ConnectionNotes
import dev.caerbannog.core.connections.ConnectionProfile
import dev.caerbannog.core.connections.fakes.FakeStreamCatalog
import dev.caerbannog.core.connections.fakes.FakeStreamOffsets
import dev.caerbannog.core.connections.fakes.FakeTopologyCatalog
import dev.caerbannog.core.streams.StreamClientsTexts
import dev.caerbannog.mcp.McpServer
import io.cucumber.java.en.Given
import io.cucumber.java.en.Then
import io.cucumber.java.en.When
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * M10-08: the steps of `25_access_mcp.feature`. The app side is the real `McpServer` (and with it the real `AccessToolReads`); only the broker is the shared `FakeAccessGateway`.
 * Steps only arrange the fake, call the tool through `tools/call` and read what came back; the decisions are in core and are pinned by the unit tests.
 */
class McpAccessSteps {
    private val repo = InMemoryConnectionProfileRepository()
    private val fake = FakeAccessGateway().apply { user = "svc-orders"; tags = listOf("monitoring"); listedVhosts = listOf("/", "/orders") }
    private val providerCalls = java.util.Collections.synchronizedList(ArrayList<ConnectionProfile>())
    private val json = Json { ignoreUnknownKeys = true }

    private var toolNames: List<String> = emptyList()
    private var text: String = ""
    private var isError: Boolean = false

    private val server: McpServer by lazy {
        McpServer(
            profileRepository = repo, connectionChecker = FakeBrokerReachabilityChecker(),
            streamCatalogProvider = { _, _ -> FakeStreamCatalog() }, streamOffsetsProvider = { _, _ -> FakeStreamOffsets() }, topologyCatalogProvider = { _, _ -> FakeTopologyCatalog() },
            accessGatewayProvider = { profile -> providerCalls += profile; fake },
        )
    }

    private val result: JsonObject get() = try { json.parseToJsonElement(text).jsonObject } catch (e: Exception) { throw AssertionError("expected a JSON object (error=$isError) but the tool said: $text") }
    private fun requests(): List<String> = synchronized(fake.requests) { fake.requests.toList() }
    private fun JsonObject.arr(key: String): JsonArray = this[key] as? JsonArray ?: throw AssertionError("no array '$key' in $this")
    private fun JsonObject.obj(key: String): JsonObject = this[key] as? JsonObject ?: throw AssertionError("no object '$key' in $this")
    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.content?.toIntOrNull()
    private fun kind(value: String) = value.replace(' ', '_')

    // ---------------------------------------------------------------- the world

    @Given("the app holds a profile {string} for host {string} vhost {string} with TLS on")
    fun profileTlsOn(name: String, host: String, vhost: String) { repo.add(ConnectionProfile(name, host, vhost, "svc-orders", tls = true)) }

    @Given("the app holds a profile {string} for host {string} vhost {string} with TLS off")
    fun profileTlsOff(name: String, host: String, vhost: String) { repo.add(ConnectionProfile(name, host, vhost, "svc-orders", tls = false)) }

    @Given("the broker reports the connection user {string} with the tag {string}")
    fun connectionUser(user: String, tag: String) { fake.user = user; fake.tags = listOf(tag); fake.internalUser = true }

    @Given("the connection user is a token user {string} with the tag {string}")
    fun tokenUser(user: String, tag: String) { fake.user = user; fake.tags = listOf(tag); fake.internalUser = false }

    @Given("the connection user has only the tag {string}")
    fun onlyTag(tag: String) { fake.tags = listOf(tag) }

    @Given("the profile's password is a JWT")
    fun passwordIsJwt() { fake.heldSecret = HostileValues.HELD_JWT }

    @Given("{string} has on {string} write {string}")
    fun hasWrite(user: String, vhost: String, pattern: String) { fake.setPermissions(user, vhost, "", StepText.pattern(pattern), "") }

    @Given("the broker refuses the connection user's reads for lack of the management tag")
    fun refusesForTag() { fake.hasManagementTag = false }

    @Given("the profile {string} is a RabbitMQ 3.x connection")
    fun threeX(profile: String) { assertTrue(repo.list().any { it.name == profile }, "no profile $profile"); fake.notOffered = true }

    @Given("the broker has {int} connections")
    fun connections(count: Int) {
        fake.addConnections("svc-a", count * 12 / 23); fake.addConnections("svc-b", count * 8 / 23); fake.addConnections("svc-c", count - count * 12 / 23 - count * 8 / 23)
    }

    @Given("a connection whose {string} is a JWT and another whose client property holds {string}")
    fun hostileConnections(property: String, value: String) {
        fake.addConnection("svc-orders", clientProperties = mapOf(property to HostileValues.JWT.value))
        fake.addConnection("svc-orders", clientProperties = mapOf("product" to value))
    }

    @Given("the broker answers with an error body that contains the profile's password")
    fun errorBodyWithPassword() { fake.heldSecret = HostileValues.HELD_JWT; fake.whoamiFailure = AccessResult.Unexpected("HTTP 400 {\"reason\":\"bad credentials ${HostileValues.HELD_JWT}\"}") }

    @Given("the queue {string} has the consumer {string} by {string} on channel {int}")
    fun queueConsumer(queue: String, tag: String, user: String, channel: Int) {
        val connection = fake.addConnection(user)
        fake.addConsumer(queue, "/", tag = tag, user = user, connection = connection, channel = channel)
    }

    @Given("the broker reports detailed rates and {string} publishing to the exchange {string} bound to {string}")
    fun detailedRates(user: String, exchange: String, queue: String) { fake.detailedRates = true; fake.bind(exchange, queue, "/"); fake.publishesTo(exchange, user, "/") }

    @Given("the stream {string} has the publisher {string} by {string} and the consumer {string} by {string}")
    fun streamClients(stream: String, publisher: String, publisherUser: String, consumer: String, consumerUser: String) {
        fake.addStreamPublisher("/", stream, FakeStreamCatalog.publisher(publisher, published = 1234, user = publisherUser))
        fake.addStreamConsumer("/", stream, FakeStreamCatalog.consumer(consumer, offset = 40, lastOffset = 50, user = consumerUser))
    }

    @Given("the stream {string} has a publisher whose connection is still settling")
    fun settlingPublisher(stream: String) { fake.addStreamPublisher("/", stream, FakeStreamCatalog.publisher("ingest", connectionName = "", user = null)) }

    @Given("the broker has no stream management plugin")
    fun noPlugin() { fake.streamPluginMissing = true }

    @Given("the connection user has an MQTT 5 connection with the client id {string}")
    fun mqtt(clientId: String) { fake.addConnection(fake.user, protocol = "MQTT 5-0", clientProperties = mapOf("client_id" to clientId)) }

    // ---------------------------------------------------------------- the tool list

    @When("the client requests the list of MCP tools")
    fun toolList() {
        val response = server.handleRequest("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")
        assertNotNull(response)
        toolNames = json.parseToJsonElement(response).jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
    }

    @Then("the tools list contains {string}")
    fun toolListed(name: String) { assertTrue(name in toolNames, "expected $name in $toolNames") }

    @Then("the tools list contains no tool that creates, edits or deletes a user, tag, permission, topic permission or virtual host")
    fun noAccessChange() = assertEquals(emptyList(), ReadOnlyToolNames.accessChanging(toolNames), "tools: $toolNames")

    @Then("the tools list contains no tool that closes a connection")
    fun noClose() = assertEquals(emptyList(), ReadOnlyToolNames.connectionClosing(toolNames), "tools: $toolNames")

    @Then("the tools list contains no tool that gets, consumes, acknowledges or purges queue messages")
    fun noMessages() = assertEquals(emptyList(), ReadOnlyToolNames.queueMessageTouching(toolNames), "tools: $toolNames")

    @Then("the tools list contains no tool that creates or removes a Shovel")
    fun noShovel() = assertEquals(emptyList(), ReadOnlyToolNames.shovelTouching(toolNames), "tools: $toolNames")

    // ---------------------------------------------------------------- calls

    private fun call(tool: String, arguments: String) {
        val response = server.handleRequest("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"$tool","arguments":$arguments}}""")
        assertNotNull(response)
        val res = json.parseToJsonElement(response).jsonObject["result"]?.jsonObject ?: throw AssertionError("a JSON-RPC error instead of a tool result: $response")
        isError = res["isError"]?.jsonPrimitive?.booleanOrNull ?: false
        text = res["content"]!!.jsonArray.first().jsonObject["text"]!!.jsonPrimitive.content
    }

    @When("the client calls {string} for {string}")
    fun callFor(tool: String, profile: String) = call(tool, """{"profile":"$profile"}""")

    @When("the client calls {string} for {string} with permissions")
    fun callWithPermissions(tool: String, profile: String) = call(tool, """{"profile":"$profile","includePermissions":true}""")

    @When("the client calls {string} for {string} with permissions for the user {string}")
    fun callWithPermissionsFor(tool: String, profile: String, user: String) = call(tool, """{"profile":"$profile","includePermissions":true,"user":"$user"}""")

    @When("the client calls {string} for {string} with the user {string}, the action {string}, the virtual host {string} and the exchange {string}")
    fun callCheck(tool: String, profile: String, user: String, action: String, vhost: String, exchange: String) =
        call(tool, """{"profile":"$profile","user":"$user","action":"$action","vhost":"$vhost","name":"$exchange"}""")

    @When("the client calls {string} for {string} with the user {string}, the action {string}, the virtual host {string} and a JWT as the exchange")
    fun callCheckJwtExchange(tool: String, profile: String, user: String, action: String, vhost: String) =
        call(tool, """{"profile":"$profile","user":"$user","action":"$action","vhost":"$vhost","name":"${HostileValues.JWT.value}"}""")

    @When("the client calls {string} for {string} with the action {string}, the virtual host {string} and the exchange {string}")
    fun callCheckNoUser(tool: String, profile: String, action: String, vhost: String, exchange: String) =
        call(tool, """{"profile":"$profile","action":"$action","vhost":"$vhost","name":"$exchange"}""")

    @When("the client calls {string} for {string} with the action {string}")
    fun callCheckAction(tool: String, profile: String, action: String) = call(tool, """{"profile":"$profile","action":"$action"}""")

    @When("the client calls {string} for {string} with the queue {string}")
    fun callQueue(tool: String, profile: String, queue: String) = call(tool, """{"profile":"$profile","queue":"$queue"}""")

    @When("the client calls {string} for {string} with the stream {string}")
    fun callStream(tool: String, profile: String, stream: String) = call(tool, """{"profile":"$profile","stream":"$stream"}""")

    @When("the client calls {string} for {string} with the queue {string} and the stream {string}")
    fun callBoth(tool: String, profile: String, queue: String, stream: String) = call(tool, """{"profile":"$profile","queue":"$queue","stream":"$stream"}""")

    @When("the client calls {string} for {string} with the limit {int}")
    fun callLimit(tool: String, profile: String, limit: Int) = call(tool, """{"profile":"$profile","limit":$limit}""")

    // ---------------------------------------------------------------- summary and permissions

    @Then("the result has the user {string}, the tag {string}, the virtual hosts and the sign-in method")
    fun summaryHolds(user: String, tag: String) {
        assertFalse(isError, text)
        assertEquals(user, result.obj("user").str("name"))
        assertTrue(result.obj("user").arr("tags").any { it.jsonPrimitive.content == tag }, "tags: $text")
        assertTrue(result.arr("virtualHosts").isNotEmpty(), "no virtual hosts: $text")
        assertTrue(result.obj("signIn").containsKey("oauth2PluginLoaded") && result.obj("signIn").containsKey("tokenUser"), "no sign-in method: $text")
    }

    @Then("the result says that it shows what RabbitMQ resolved and not the identity provider's setup")
    fun honesty() = assertEquals(SignInTexts.HONESTY_SHOWS, result.str("note"))

    @Then("the result says that only an administrator can read permissions")
    fun onlyAdmin() {
        assertEquals(false, result.obj("permissions").bool("readable"), text)
        assertEquals(AccessToolTexts.ONLY_ADMINISTRATOR, result.obj("permissions").str("reason"))
    }

    @Then("no pattern is returned")
    fun noPattern() {
        val p = result.obj("permissions")
        assertFalse(p.containsKey("rows") || p.containsKey("topicRows"), "patterns in $text")
    }

    @Then("the tool did not try another credential")
    fun noOtherCredential() {
        assertEquals(1, providerCalls.size, "one held connection and nothing else was opened: $providerCalls")
        assertTrue(requests().none { it.startsWith("permissions") || it == "users" }, "asked: ${requests()}")
    }

    @Then("the result has the write pattern {string} for {string} labelled as read from the broker")
    fun writePattern(pattern: String, vhost: String) {
        val p = result.obj("permissions")
        assertEquals("broker", p.str("source"))
        val row = p.arr("rows").map { it.jsonObject }.firstOrNull { it.str("vhost") == vhost } ?: throw AssertionError("no row for $vhost in $text")
        assertEquals(StepText.pattern(pattern), row.obj("write").str("text"))
    }

    @Then("the result says that the user signs in with a token")
    fun signsWithToken() {
        assertEquals(true, result.obj("signIn").bool("tokenUser"), text)
        assertTrue(text.contains(SignInTexts.TOKEN_STATEMENT), "the token statement is missing: $text")
    }

    @Then("the permissions are not readable because they come from the token")
    fun notReadableToken() {
        assertEquals(false, result.obj("permissions").bool("readable"), text)
        assertEquals(AccessToolTexts.TOKEN_USER_PERMISSIONS, result.obj("permissions").str("reason"))
    }

    @Then("no permission was requested from the broker")
    fun noPermissionCall() = assertTrue(requests().none { it.startsWith("permissions") || it == "users" }, "asked: ${requests()}")

    @Then("the result is not readable and says that the management tag is needed")
    fun notReadableTag() {
        assertFalse(isError, text)
        assertEquals(false, result.bool("readable"))
        assertEquals(SecretGuard.REASON_NO_MANAGEMENT_TAG, result.str("reason"))
    }

    // ---------------------------------------------------------------- check

    @Then("the result is {string} with the pattern")
    fun resultWithPattern(answer: String) {
        assertFalse(isError, text)
        assertEquals(kind(answer), result.str("result"), text)
        assertTrue(result.arr("hits").isNotEmpty(), "no hit: $text")
        assertTrue(result.arr("hits").all { it.jsonObject.obj("pattern").str("text").orEmpty().isNotEmpty() })
    }

    @Then("the result is {string} with the pattern {string} and no {string} flag")
    fun resultWithPatternAndNoFlag(answer: String, pattern: String, flag: String) {
        assertEquals(kind(answer), result.str("result"), text)
        val p = result.arr("hits").single().jsonObject.obj("pattern")
        assertEquals(pattern, p.str("text"))
        assertTrue(p[flag] == null || p[flag] == JsonPrimitive(false) || p[flag] is JsonNull, "the words are a pattern, the flag must not be set: $p")
    }

    @Then("the result is {string}")
    fun resultIs(answer: String) = assertEquals(kind(answer), result.str("result"), text)

    @Then("the result says that it is a prediction and the broker decides")
    fun prediction() {
        assertEquals(true, result.bool("prediction"), text)
        assertTrue(result.str("note").orEmpty().contains("the broker decides"), text)
    }

    @Then("no message was published")
    fun nothingPublished() = assertTrue(requests().all { it == "whoami" || it.startsWith("permissions:") }, "asked: ${requests()}")

    @Then("the result is an error that lists the allowed actions")
    fun allowedActions() {
        assertTrue(isError, text)
        assertTrue(text.contains("publish, read, configure"), text)
    }

    @Then("nothing was sent to the broker")
    fun nothingSent() {
        assertEquals(emptyList(), requests())
        // A 3.x profile has a held connection (the call is answered NotOffered, nothing goes out); any other "nothing sent" scenario is rejected before a connection is opened.
        if (!fake.notOffered) assertEquals(emptyList(), providerCalls.toList(), "no connection was opened")
    }

    // ---------------------------------------------------------------- shared states

    @Then("the result says that the Access view is not offered on a 3.x connection")
    fun notOffered() {
        assertFalse(isError, text)
        assertEquals(false, result.bool("available"))
        assertEquals(AccessToolTexts.NOT_OFFERED, result.str("reason"))
    }

    @Then("the request used the plain management port of the profile")
    fun plainPort() {
        val profile = providerCalls.singleOrNull() ?: throw AssertionError("expected one held connection, got $providerCalls")
        assertEquals("prod-plain", profile.name)
        assertEquals(false, profile.tls, "the profile's own TLS setting reaches the held connection: no fallback to TLS")
    }

    @Then("the result says that the connection is not encrypted")
    fun notEncrypted() {
        assertEquals(false, result.bool("encrypted"))
        assertEquals(ConnectionNotes.NOT_ENCRYPTED, result.str("encryptionNote"))
    }

    @Then("the result is a generic error without the body")
    fun genericError() {
        assertTrue(isError, text)
        assertEquals(AccessToolTexts.UNREADABLE, text)
        assertFalse(text.contains(HostileValues.HELD_JWT_PART))
    }

    @Then("the output contains no JWT, no part of the profile's password, no URI with credentials and no {string}")
    fun noSecret(word: String) {
        for (leak in listOf("eyJ", HostileValues.JWT.fragment, HostileValues.HELD_JWT, HostileValues.HELD_JWT_PART, "://svc:", word)) assertFalse(text.contains(leak), "the output holds '$leak': $text")
    }

    // ---------------------------------------------------------------- clients

    @Then("the result is grouped by user with counts")
    fun grouped() {
        val groups = result.arr("groups").map { it.jsonObject }
        assertTrue(groups.size >= 2, text.take(500))
        assertTrue(groups.all { it.str("user") != null && it.int("connections") != null })
        assertEquals(result.int("readConnections"), groups.sumOf { it.int("connections")!! }, "the counts cover everything read")
    }

    @Then("the result holds at most the documented number of rows and says how many were left out")
    fun boundedByDefault() = boundedBy(AccessToolLimits.DEFAULT_LIMIT)

    @Then("the result used the limit {int}")
    fun usedLimit(limit: Int) = assertEquals(limit, result.int("limit"), text.take(300))

    @Then("the result holds at most {int} rows and says how many were left out")
    fun boundedBy(limit: Int) {
        val rows = result.arr("rows").size
        assertTrue(rows in 1..limit, "rows: $rows")
        assertEquals(result.int("totalConnections")!! - rows, result.int("omittedRows"), "omittedRows is the matching rows not returned")
    }

    @Then("the result lists the consumers with connection, channel and user")
    fun queueConsumers() {
        val consumer = result.arr("consumers").first().jsonObject
        assertTrue(consumer.str("connection").orEmpty().isNotEmpty(), text)
        assertEquals("3", consumer.str("channel"))
        assertEquals("svc-orders", consumer.str("user"))
    }

    @Then("the publishers are listed as far as the broker tells: stream publishers with the user, queue publishers only as the exchange they publish to and only on a broker with detailed rates")
    fun queuePublishers() {
        assertEquals(true, result.bool("publishersAvailable"), text)
        val publisher = result.arr("publishers").single().jsonObject
        assertEquals("ex.orders", publisher.str("exchange"))
        assertEquals("svc-producer", publisher.str("user"))
        assertFalse(publisher.containsKey("routesTo"), "a queue publisher is the exchange it publishes to, never a route")
    }

    @Then("the result lists the publisher with connection and user and the consumer with connection, user and offset")
    fun streamRows() {
        val pub = result.arr("publishers").single().jsonObject
        assertTrue(pub.str("connection").orEmpty().isNotEmpty() && pub.str("user") == "svc-orders", text)
        val con = result.arr("consumers").single().jsonObject
        assertTrue(con.str("connection").orEmpty().isNotEmpty() && con.str("user") == "svc-orders" && con["offset"] != null, text)
    }

    @Then("the publisher is flagged as settling with the value {string}")
    fun settling(value: String) {
        val pub = result.arr("publishers").single().jsonObject
        assertEquals(true, pub.bool("settling"), text)
        assertEquals(value, StreamClientsTexts.UPDATING)
        assertEquals(value, pub["published"]!!.jsonPrimitive.content)
    }

    @Then("no count of that row reads 0")
    fun noZero() {
        val pub = result.arr("publishers").single().jsonObject
        for ((key, value) in pub) if (key != "settling" && key != "userMissing") assertTrue(value.toString().trim('"').let { it.isNotEmpty() && it != "0" }, "$key reads $value")
    }

    @Then("the result says that the stream clients are not available and names the plugin")
    fun pluginMissing() {
        assertEquals(false, result.bool("streamClientsAvailable"), text)
        assertTrue(result.str("reason").orEmpty().contains("rabbitmq_stream_management"), text)
    }

    @Then("the result is not an error")
    fun notAnError() = assertFalse(isError, text)

    @Then("the MQTT clients list has {string} for the user")
    fun mqttClient(clientId: String) {
        val client = result.arr("mqtt").map { it.jsonObject }.firstOrNull { it.str("label") == clientId } ?: throw AssertionError("no MQTT client $clientId in $text")
        assertEquals("svc-orders", client.str("user"))
    }

    @Then("the subscriptions are not part of the result")
    fun noSubscriptions() = assertFalse(text.contains("subscription", ignoreCase = true), text)

    @Then("the result is an error that asks for either a queue or a stream")
    fun eitherQueueOrStream() {
        assertTrue(isError, text)
        assertEquals(AccessToolTexts.QUEUE_AND_STREAM, text)
    }

    @Then("the result says that it shows the user's own connections only")
    fun ownOnly() {
        assertEquals("own connections only", result.str("visibility"), text.take(300))
        assertEquals(StreamClientsTexts.OWN_CONNECTIONS_NOTICE, result.str("visibilityNote"))
    }
}
