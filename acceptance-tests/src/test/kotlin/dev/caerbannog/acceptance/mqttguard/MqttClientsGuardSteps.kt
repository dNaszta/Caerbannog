package dev.caerbannog.acceptance.mqttguard

import dev.caerbannog.acceptance.connections.FakeBrokerReachabilityChecker
import dev.caerbannog.acceptance.connections.FakeSecretStore
import dev.caerbannog.acceptance.connections.InMemoryConnectionProfileRepository
import dev.caerbannog.acceptance.permissions.FakePermissionChecker
import dev.caerbannog.core.access.ClientsTexts
import dev.caerbannog.core.connections.ActiveConnection
import dev.caerbannog.core.connections.ConnectionProfile
import dev.caerbannog.core.connections.ConnectionSession
import dev.caerbannog.core.connections.TopologyControlLevel
import dev.caerbannog.core.connections.fakes.FakeAppSettings
import dev.caerbannog.core.connections.fakes.FakeConnectionGateway
import dev.caerbannog.core.mqtt.MqttClientGuard
import dev.caerbannog.core.mqtt.MqttClientRow
import dev.caerbannog.core.mqtt.MqttSubscription
import dev.caerbannog.core.streams.CatalogResult
import dev.caerbannog.core.streams.RefreshClock
import dev.caerbannog.core.topology.BindingsViewMode
import dev.caerbannog.core.topology.GraphNodeKind
import dev.caerbannog.core.topology.TopologyContext
import dev.caerbannog.core.topology.TopologyState
import dev.caerbannog.core.topology.TopologyTab
import dev.caerbannog.core.topology.TopologyViewModel
import dev.caerbannog.mcp.McpServer
import io.cucumber.java.After
import io.cucumber.java.Before
import io.cucumber.java.en.Given
import io.cucumber.java.en.Then
import io.cucumber.java.en.When
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import kotlin.test.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue

/**
 * Steps of `26_mqtt_clients_guard.feature` (M10-07c step 2, test first). Both halves of the feature share one world: ONE fake MQTT catalog (`gateway.mqttOf`) that applies [MqttClientGuard] with the
 * held password, read by the real `TopologyViewModel` (the tab and the Bindings graph) and by the real `McpServer` (the tool), exactly as production wires one `ManagementMqttCatalog`.
 *
 * What a step is thinner than its wording:
 *  - "the Topology screen ... is open on the MQTT tab" records the intent; the screen is opened (first load) by the first Then, after the Given steps put the clients on the broker, so no
 *    refresh timer is needed. The tab is the state of the view model (`TopologyState`), not a drawn screen; the drawn tab is `TopologyMqttGuardUiTest`.
 *  - "the text of the MQTT tab" is `state.toString()`: every row, the notice and the message in one string, so a secret anywhere in the state is found.
 *  - "the notice line is shown above the table only because the count is above 0": the state has the notice and the rows carry a count above 0; the position is `TopologyMqttGuardUiTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MqttClientsGuardSteps {

    private companion object {
        const val NAME = "prod-eu"
        const val JWT = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJkZXZpY2UtMDEifQ.c2lnbmF0dXJlLW5vdC1yZWFs"
        const val TOPIC_TOKEN = "abc123xyz"
        val CLIENT_KEYS = setOf("clientId", "username", "peerHost", "peerPort", "protocol", "connected", "cleanSession", "subscriptions")
    }

    private val json = Json { ignoreUnknownKeys = true }
    private lateinit var gateway: FakeConnectionGateway
    private lateinit var active: ActiveConnection
    private lateinit var session: ConnectionSession
    private lateinit var test: TestScope
    private lateinit var vm: TopologyViewModel
    private lateinit var profile: ConnectionProfile
    private lateinit var server: McpServer
    private val context = MutableStateFlow<TopologyContext?>(null)
    private val profiles = InMemoryConnectionProfileRepository()
    private var password = ""
    private var opened = false
    private val forbidden = mutableListOf<String>()
    private var toolText = ""
    private var toolJson: JsonObject? = null

    private val state: TopologyState get() = vm.state.value
    private val catalog get() = gateway.mqttOf(NAME)

    @Before
    fun reset() {
        gateway = FakeConnectionGateway()
        test = TestScope()
        opened = false
        forbidden.clear()
        toolText = ""
        toolJson = null
        context.value = null
    }

    @After
    fun closeEverything() {
        if (this::vm.isInitialized) vm.close()
        if (this::active.isInitialized) active.close()
    }

    private fun settle() = test.testScheduler.runCurrent()

    // --- background ---

    @Given("the app holds a profile {string} with MQTT port {int} and the password {string}")
    fun appHoldsProfile(name: String, port: Int, pw: String) {
        assertEquals(NAME, name, "the scenarios use the one profile $NAME")
        password = pw
        profile = ConnectionProfile(name = name, host = "$name.example.com", virtualHost = "/", username = "svc", mqttPort = port, topologyControlLevel = TopologyControlLevel.READ_ONLY)
        profiles.add(profile)
        gateway.topologyOf(NAME).declareVhost("/")
        catalog.guardWithHeldSecret = { password }
        val secrets = FakeSecretStore().also { it.store(NAME, pw) }
        session = ConnectionSession(FakePermissionChecker(), secrets)
        active = ActiveConnection(session, gateway)
        vm = TopologyViewModel(
            active = active, settings = FakeAppSettings(), scope = test.backgroundScope, clock = RefreshClock { test.testScheduler.currentTime },
            reconnect = { active.connect(profile) }, context = context, pageSize = 5,
        )
        runBlocking { active.connect(profile) }
        context.value = TopologyContext(profile, session.permissions(NAME))
        settle()
        server = McpServer(
            profileRepository = profiles,
            connectionChecker = FakeBrokerReachabilityChecker(),
            streamCatalogProvider = { _, _ -> gateway.catalogOf(NAME) },
            streamOffsetsProvider = { _, _ -> gateway.offsetsOf(NAME) },
            topologyCatalogProvider = { _, _ -> gateway.topologyOf(NAME) },
            mqttCatalogProvider = { _, _ -> catalog },
        )
    }

    @Given("the Topology screen of {string} is open on the MQTT tab")
    fun topologyOpenOnMqttTab(name: String) {
        assertEquals(NAME, name)
        vm.setTab(TopologyTab.Mqtt)
    }

    // --- clients on the broker ---

    private fun client(id: String, user: String = "svc-iot", subs: List<MqttSubscription> = emptyList()) = MqttClientRow(
        clientId = id, connectionName = "10.0.0.1:50000 -> 10.0.0.5:8883", vhost = "/", username = user, peerHost = "10.0.0.1", peerPort = 50000, protocol = "MQTT 5-0",
        connectedAt = 1_000L, ssl = true, cleanSession = true, subscriptions = subs, connected = true,
    )

    @Given("an MQTT client whose client id looks like a token is connected")
    fun clientWithTokenId() {
        forbidden += listOf(JWT, "eyJ")
        catalog.clients += client(JWT)
    }

    @Given("an MQTT client whose client id contains the profile password is connected")
    fun clientWithPasswordId() {
        forbidden += listOf(password, password.substring(0, 7))
        catalog.clients += client("device-$password-01")
    }

    @Given("two MQTT clients whose client ids look like tokens are connected, one subscribed to {string} and one to {string}")
    fun twoClientsWithTokenIds(first: String, second: String) {
        val other = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJkZXZpY2UtMDIifQ.b3RoZXItc2lnbmF0dXJl"
        forbidden += listOf(JWT, other, "eyJ")
        catalog.clients += client(JWT, subs = listOf(MqttSubscription(first, 1)))
        catalog.clients += client(other, subs = listOf(MqttSubscription(second, 1)))
    }

    @Given("an MQTT client {string} is subscribed to a topic that looks like a token")
    fun clientWithTokenTopic(id: String) {
        forbidden += TOPIC_TOKEN
        catalog.clients += client(id, subs = listOf(MqttSubscription("devices/token=$TOPIC_TOKEN", 1)))
    }

    @Given("an MQTT client {string} of the user {string} is connected and subscribed to {string}")
    fun ordinaryClient(id: String, user: String, topic: String) {
        catalog.clients += client(id, user = user, subs = listOf(MqttSubscription(topic, 1)))
    }

    @Given("the profile {string} has an active MQTT client whose client id looks like a token")
    fun profileHasTokenClient(name: String) {
        assertEquals(NAME, name)
        clientWithTokenId()
    }

    // --- the tab ---

    /** The first read of the tab, after the clients are on the broker. */
    private fun tab(): TopologyState {
        if (!opened) {
            vm.setShown(true)
            settle()
            opened = true
        }
        return state
    }

    private fun tabText(): String = tab().toString()

    @Then("the MQTT tab shows one client with the client id {string}")
    fun tabShowsOneClient(id: String) {
        assertEquals(listOf(id), tab().mqttClients.map { it.clientId }, "clients on the MQTT tab")
    }

    @Then("the MQTT tab shows two clients with the client id {string}")
    fun tabShowsTwoClients(id: String) {
        assertEquals(listOf(id, id), tab().mqttClients.map { it.clientId }, "clients on the MQTT tab")
        assertEquals(2, state.mqttClients.map { it.rowKey }.toSet().size, "two rows need two keys, got ${state.mqttClients.map { it.rowKey }}")
    }

    @Then("one of them shows the subscription {string} and the other {string}")
    fun oneShowsAndOtherShows(first: String, second: String) {
        assertEquals(listOf(first, second), tab().mqttClients.map { it.subscriptions.single().topic })
    }

    @Then("the Bindings graph shows two separate MQTT client nodes")
    fun graphShowsTwoNodes() {
        tab()
        vm.setTab(TopologyTab.Bindings)
        vm.setBindingsView(BindingsViewMode.Graph)
        settle()
        val graph = assertNotNull(state.graph, "the Bindings graph view has a graph")
        val nodes = graph.nodes.map { it.node }.filter { it.kind == GraphNodeKind.MqttClient }
        assertEquals(2, nodes.size, "MQTT client nodes: ${nodes.map { it.id }}")
        assertEquals(2, nodes.map { it.id }.toSet().size, "the two nodes have two ids: ${nodes.map { it.id }}")
    }

    @Then("the MQTT tab shows the client {string} with the subscription {string}")
    fun tabShowsClientWithSubscription(id: String, topic: String) {
        val row = tab().mqttClients.singleOrNull { it.clientId == id } ?: error("no client $id on the MQTT tab: ${state.mqttClients.map { it.clientId }}")
        assertEquals(listOf(topic), row.subscriptions.map { it.topic })
    }

    @Then("the MQTT tab shows the client {string} of the user {string} with the subscription {string}")
    fun tabShowsClientOfUser(id: String, user: String, topic: String) {
        val row = tab().mqttClients.singleOrNull { it.clientId == id } ?: error("no client $id on the MQTT tab: ${state.mqttClients.map { it.clientId }}")
        assertEquals(user, row.username)
        assertEquals(listOf(topic), row.subscriptions.map { it.topic })
    }

    @Then("the token is nowhere in the text of the MQTT tab")
    fun tokenNowhereOnTab() = nowhere(tabText(), "the text of the MQTT tab")

    @Then("the password is nowhere in the text of the MQTT tab")
    fun passwordNowhereOnTab() = nowhere(tabText(), "the text of the MQTT tab")

    private fun nowhere(text: String, where: String) {
        assertTrue(forbidden.isNotEmpty(), "the scenario named a secret")
        forbidden.forEach { assertFalse(text.contains(it), "\"$it\" is in $where: $text") }
    }

    @Then("no value of the MQTT tab is hidden")
    fun noValueHidden() {
        val rows = tab().mqttClients
        assertTrue(rows.isNotEmpty(), "there is a client on the tab")
        val values = rows.flatMap { listOf(it.clientId, it.username, it.connectionName) + it.subscriptions.map { s -> s.topic } }
        assertFalse(values.any { it == "hidden" }, "a value reads hidden: $rows")
    }

    @Then("the MQTT tab shows no notice line")
    fun noNotice() = assertNull(tab().mqttHiddenNotice, "notice line")

    @Then("the MQTT tab shows the notice line {string}")
    fun noticeLine(start: String) {
        val notice = assertNotNull(tab().mqttHiddenNotice, "the notice line")
        assertTrue(notice.startsWith(start), "notice: $notice")
        assertEquals(ClientsTexts.hidden(1), notice, "the approved sentence of the Clients tab")
    }

    @Then("the notice line is shown above the table only because the count is above 0")
    fun noticeBecauseCount() {
        val read = (runBlocking { catalog.listClients("/") } as CatalogResult.Success).value
        assertTrue(read.sumOf { it.hiddenValues } > 0, "the rows carry a count above 0: $read")
        assertNotNull(tab().mqttHiddenNotice, "the notice line")
    }

    @Then("the notice does not name the value")
    fun noticeDoesNotName() {
        val notice = assertNotNull(tab().mqttHiddenNotice, "the notice line")
        forbidden.forEach { assertFalse(notice.contains(it), "\"$it\" is in the notice: $notice") }
    }

    // --- the tool ---

    @When("the client calls MCP tool {string} with profile {string}")
    fun callTool(tool: String, profileName: String) {
        val request = """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"$tool","arguments":{"profile":"$profileName"}}}"""
        val response = assertNotNull(server.handleRequest(request), "the server answered")
        val result = json.parseToJsonElement(response).jsonObject["result"]!!.jsonObject
        assertFalse(result["isError"]?.jsonPrimitive?.content == "true", "the tool failed: $result")
        toolText = result["content"]!!.jsonArray.first().jsonObject["text"]!!.jsonPrimitive.content
        toolJson = json.parseToJsonElement(toolText).jsonObject
    }

    private fun toolClients(): List<JsonObject> = (toolJson ?: error("the tool was not called"))["clients"]!!.jsonArray.map { it.jsonObject }

    @Then("the tool result holds the client id {string}")
    fun toolHoldsClientId(id: String) {
        assertEquals(listOf(id), toolClients().map { it["clientId"]!!.jsonPrimitive.content }, "client ids in $toolText")
    }

    @Then("the token is nowhere in the tool result")
    fun tokenNowhereInTool() = nowhere(toolText, "the tool result")

    @Then("the tool result says that {int} value was hidden")
    fun toolSaysHidden(count: Int) {
        val value = assertNotNull(toolJson!!["hiddenValues"], "hiddenValues in $toolText")
        assertEquals(count, value.jsonPrimitive.content.toInt(), "hiddenValues in $toolText")
    }

    @Then("the tool result keeps the same keys as before for every client")
    fun toolKeepsKeys() {
        val clients = toolClients()
        assertTrue(clients.isNotEmpty(), "a client is listed: $toolText")
        clients.forEach { assertEquals(CLIENT_KEYS, it.keys, "keys of a client in $toolText") }
    }
}
