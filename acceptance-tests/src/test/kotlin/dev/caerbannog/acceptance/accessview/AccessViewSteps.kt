package dev.caerbannog.acceptance.accessview

import dev.caerbannog.acceptance.connections.FakeSecretStore
import dev.caerbannog.acceptance.permissions.FakePermissionChecker
import dev.caerbannog.core.access.AccessAction
import dev.caerbannog.core.access.AccessAnswer
import dev.caerbannog.core.access.AccessContext
import dev.caerbannog.core.access.AccessGateway
import dev.caerbannog.core.access.AccessMatcher
import dev.caerbannog.core.access.AccessQuestion
import dev.caerbannog.core.access.AccessResult
import dev.caerbannog.core.access.AccessScreen
import dev.caerbannog.core.access.AccessState
import dev.caerbannog.core.access.AccessTexts
import dev.caerbannog.core.access.AccessViewModel
import dev.caerbannog.core.access.ClientsColumns
import dev.caerbannog.core.access.ClientsLimits
import dev.caerbannog.core.access.ClientsMode
import dev.caerbannog.core.access.ClientsQueueChoice
import dev.caerbannog.core.access.ClientsQueueLoader
import dev.caerbannog.core.access.ClientsScreen
import dev.caerbannog.core.access.ClientsState
import dev.caerbannog.core.access.ClientsTargetKind
import dev.caerbannog.core.access.ClientsTexts
import dev.caerbannog.core.access.ClientsViewModel
import dev.caerbannog.core.access.PublishersView
import dev.caerbannog.core.access.fakes.HostileValues
import dev.caerbannog.core.streams.StreamClientsTexts
import dev.caerbannog.core.access.MatchAction
import dev.caerbannog.core.access.MatchPreviewTexts
import dev.caerbannog.core.access.MatchPreviewViewModel
import dev.caerbannog.core.access.MatchVerdictView
import dev.caerbannog.core.access.OAuthPlugin
import dev.caerbannog.core.access.PatternKind
import dev.caerbannog.core.access.PatternReading
import dev.caerbannog.core.access.PermissionsScreen
import dev.caerbannog.core.access.PermissionsState
import dev.caerbannog.core.access.PermissionsTexts
import dev.caerbannog.core.access.PermissionsViewModel
import dev.caerbannog.core.access.PluginLine
import dev.caerbannog.core.access.SecretGuard
import dev.caerbannog.core.access.SignInScreen
import dev.caerbannog.core.access.SignInState
import dev.caerbannog.core.access.SignInTexts
import dev.caerbannog.core.access.SignInViewModel
import dev.caerbannog.core.access.StreamClientsView
import dev.caerbannog.core.access.VhostsStatus
import dev.caerbannog.core.access.fakes.FakeAccessGateway
import dev.caerbannog.core.connections.ActiveConnection
import dev.caerbannog.core.connections.ConnectionFailureReason
import dev.caerbannog.core.connections.ConnectionControlEvents
import dev.caerbannog.core.connections.ConnectionNotes
import dev.caerbannog.core.connections.ConnectionProfile
import dev.caerbannog.core.connections.ConnectionSession
import dev.caerbannog.core.connections.DeclaredPermissions
import dev.caerbannog.core.connections.LinkState
import dev.caerbannog.core.connections.fakes.FakeAppSettings
import dev.caerbannog.core.connections.fakes.FakeConnectionGateway
import dev.caerbannog.core.connections.fakes.FakeStreamCatalog
import dev.caerbannog.core.topology.QueueRow
import dev.caerbannog.core.streams.RefreshClock
import io.cucumber.java.After
import io.cucumber.java.Before
import io.cucumber.java.en.Given
import io.cucumber.java.en.Then
import io.cucumber.java.en.When
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import java.lang.reflect.Modifier

/**
 * Steps for the `@m10-02` scenarios of tests/bdd/features/22_access_who_am_i_and_permissions.feature (M10-02 step 2, written test-first: red until
 * `AccessViewModel` and the wiring of `StreamSource.access` exist). The app side is real core code (`ActiveConnection`, `ConnectionSession`,
 * `AccessViewModel`); only the broker is fake (`FakeConnectionGateway` with its `FakeAccessGateway`). Time is VIRTUAL: "60 seconds pass" advances a
 * test scheduler, no sleeps. Contract of the view model: core jvmTest `AccessHarness`.
 *
 * What a step is thinner than its wording (stated plainly, so nobody reads more into a green run than is there):
 *  - "I see ..." reads `AccessState` (what the screen is told to draw), not pixels. The Compose half (test tags per state) is the UI test of the
 *    screen step, written when the composable exists.
 *  - "there is no control ..." is structural here: the gateway interface has only the two reads and the view model has no method that changes
 *    anything. The drawn screen is checked by the Compose test (no button with those meanings).
 *  - "I am on the Connections screen" reads `AccessState.leaveNotice`: the app frame navigates when it is set.
 *  - "every request used the profile's own management port and scheme" checks the profile the gateway was opened with (TLS off, its own port); the
 *    HTTP scheme and port themselves are pinned by `ManagementAccessGatewayTest` in data-rabbit.
 *  - "the user ... has permissions on ... only" belongs to the Permissions slice (M10-03); it is only recorded here, because the feature's
 *    Background has it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AccessViewSteps {

    private companion object {
        const val PASSWORD = "S3cret-PW-4711"
        const val HOME_VHOST = "/orders"
        const val TOKEN_NAME = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ1c2VyIn0.c2lnbmF0dXJl"
        val PROFILE_NAMES = listOf("prod-eu", "prod-plain", "legacy-3x")
    }

    private lateinit var gateway: FakeConnectionGateway
    private lateinit var secretStore: FakeSecretStore
    private lateinit var active: ActiveConnection
    private lateinit var settings: FakeAppSettings
    private lateinit var test: TestScope
    private lateinit var vm: AccessViewModel
    private lateinit var permissions: PermissionsViewModel
    private lateinit var signIn: SignInViewModel
    private lateinit var profiles: Map<String, ConnectionProfile>
    private val context = MutableStateFlow<AccessContext?>(null)
    private var held: String? = null
    private var gate: dev.caerbannog.core.connections.fakes.CallGate? = null
    private var requestsNoted = -1
    private var reconnectCalls = 0
    private val permissionsRecorded = mutableListOf<String>()

    // M10-03: what the Given steps set on the fake broker, to compare with what the tab shows ("exactly as the broker returned them").
    private class Triple3(val configure: String, val write: String, val read: String)
    private val setPatterns = mutableMapOf<Pair<String, String>, Triple3>()
    private val setTopics = mutableMapOf<Triple<String, String, String>, Pair<String, String>>()
    private var chosen: String? = null

    // M10-04 part B: the form (lazy: a scenario of another slice never touches it) and what the last "I ask whether" produced.
    private val preview: MatchPreviewViewModel by lazy {
        MatchPreviewViewModel(permissions.matchInput, test.backgroundScope, heldSecret = { held?.let { accessOf(it).heldSecret } })
    }
    private var matcherAnswer: AccessAnswer? = null
    private var requestsAtCheck = -1
    private var hiddenText: String? = null

    // M10-05: the JWT the scenario made the held password, and the scopes inside it (for the "never shown" checks).
    private var signInJwt: String? = null
    private var signInScopes: String? = null

    // M10-06: the Clients tab (created per scenario in reset), what the Given steps put on the fake broker, and what the last steps noted.
    private lateinit var clients: ClientsViewModel
    private val clientUsers = linkedMapOf<String, Int>() // user -> connections added to the fake broker, to top up "has N connections"
    private var clientsFragment: String? = null
    private var clientsHostileValue: String? = null
    private var clientRequestsNoted = -1

    // M10-07: the queue picker (lazy: only the picker scenario creates it), the names the Background declared (the picker offers what the broker has), the broker name of each stream user's connection.
    private var pickerLoader: ClientsQueueLoader? = null
    private val declaredQueues = linkedSetOf<String>()
    private val declaredStreams = linkedSetOf<String>()
    private val streamConnections = linkedMapOf<String, String>()

    private val state: AccessState get() = vm.state.value
    private val pstate: PermissionsState get() = permissions.state.value

    @Before
    fun reset() {
        gateway = FakeConnectionGateway()
        val secrets = FakeSecretStore().also { store -> PROFILE_NAMES.forEach { store.store(it, PASSWORD) } }
        secretStore = secrets
        val session = ConnectionSession(FakePermissionChecker(), secrets)
        active = ActiveConnection(session, gateway)
        settings = FakeAppSettings()
        test = TestScope()
        profiles = mapOf(
            "prod-eu" to profile("prod-eu", tls = true),
            "prod-plain" to profile("prod-plain", tls = false),
            "legacy-3x" to profile("legacy-3x", tls = true),
        )
        context.value = null
        held = null
        gate = null
        requestsNoted = -1
        reconnectCalls = 0
        permissionsRecorded.clear()
        setPatterns.clear()
        setTopics.clear()
        chosen = null
        matcherAnswer = null
        requestsAtCheck = -1
        hiddenText = null
        signInJwt = null
        signInScopes = null
        clientUsers.clear()
        clientsFragment = null
        clientsHostileValue = null
        clientRequestsNoted = -1
        pickerLoader = null
        declaredQueues.clear()
        declaredStreams.clear()
        streamConnections.clear()
        clients = ClientsViewModel(
            active = active,
            settings = settings,
            scope = test.backgroundScope,
            clock = RefreshClock { test.testScheduler.currentTime },
            reconnect = { name ->
                active.connect(profiles.getValue(name))
                publishContext(name)
            },
            context = context,
        )
        permissions = PermissionsViewModel(
            active = active,
            settings = settings,
            scope = test.backgroundScope,
            clock = RefreshClock { test.testScheduler.currentTime },
            reconnect = { name ->
                active.connect(profiles.getValue(name))
                publishContext(name)
            },
            context = context,
        )
        signIn = SignInViewModel(
            active = active,
            settings = settings,
            scope = test.backgroundScope,
            clock = RefreshClock { test.testScheduler.currentTime },
            reconnect = { name ->
                active.connect(profiles.getValue(name))
                publishContext(name)
            },
            context = context,
            heldSecret = { held?.let { accessOf(it).heldSecret } },
        )
        vm = AccessViewModel(
            active = active,
            settings = settings,
            scope = test.backgroundScope,
            clock = RefreshClock { test.testScheduler.currentTime },
            reconnect = { name ->
                reconnectCalls++
                active.connect(profiles.getValue(name))
                publishContext(name)
            },
            context = context,
        )
    }

    @After
    fun closeEverything() {
        vm.close()
        permissions.close()
        signIn.close()
        clients.close()
        pickerLoader?.close()
        active.close()
    }

    private fun profile(name: String, tls: Boolean) = ConnectionProfile(
        name = name, host = "$name.example.com", virtualHost = HOME_VHOST, username = "svc", managementPort = if (tls) 15671 else 15672, tls = tls,
    )

    private fun settle() = test.runCurrent()

    private fun pass(seconds: Int) {
        test.advanceTimeBy(seconds * 1000L)
        test.runCurrent()
    }

    private fun publishContext(name: String) {
        context.value = AccessContext(profiles.getValue(name))
    }

    private fun accessOf(name: String): FakeAccessGateway = gateway.accessOf(name)

    private val current: FakeAccessGateway get() = accessOf(checkNotNull(held) { "no connection is held in this scenario step" })

    private fun allRequests(): Int = PROFILE_NAMES.sumOf { accessOf(it).requests.size }

    private fun connect(name: String) {
        runBlocking { active.connect(profiles.getValue(name)) }
        held = name
        publishContext(name)
        settle()
    }

    // --- background ---

    @Given("the connection {string} is the held connection")
    fun theConnectionIsHeld(name: String) = connect(name)

    @Given("the connection user is {string} with the tag {string}")
    fun theConnectionUserIs(user: String, tag: String) {
        current.user = user
        current.tags = listOf(tag)
        current.internalUser = true
        current.addUser(user) // an internal user is listed by GET /api/users (M10-03)
    }

    @Given("the broker has the virtual hosts {string}, {string} and {string}")
    fun theBrokerHasTheVirtualHosts(a: String, b: String, c: String) {
        current.listedVhosts = listOf(a, b, c)
    }

    @Given("the user {string} has permissions on {string} only")
    fun theUserHasPermissionsOnOnly(user: String, vhost: String) {
        permissionsRecorded += "$user:$vhost"
        setPermission(user, vhost, ".*", ".*", ".*") // M10-03: the Permissions tab reads it; nothing of the Who am I tab does
    }

    // --- opening and reading the view ---

    @When("I open the Access view")
    fun iOpenTheAccessView() {
        vm.setShown(true)
        settle()
    }

    @When("I leave the Access view")
    fun iLeaveTheAccessView() {
        vm.setShown(false)
        settle()
    }

    @Then("I see the connection user {string}")
    fun iSeeTheConnectionUser(user: String) {
        assertEquals(user, state.user, "connection user on screen; screen is ${state.screen}, message ${state.message}")
    }

    @Then("I do not see the connection user {string}")
    fun iDoNotSeeTheConnectionUser(user: String) {
        assertTrue(state.user != user, "the user \"$user\" is still on screen")
    }

    @Then("I see the tag {string}")
    fun iSeeTheTag(tag: String) {
        assertTrue(tag in state.tags, "tags on screen: ${state.tags}")
    }

    @Then("I see the virtual hosts the broker lists for this user")
    fun iSeeTheVirtualHosts() {
        assertEquals(VhostsStatus.Listed, state.vhostsStatus)
        assertEquals(current.listedVhosts.toSet(), state.vhosts.map { it.name }.toSet(), "the rows are exactly what the broker listed")
    }

    @Then("I see which virtual host the connection itself uses")
    fun iSeeWhichVhostTheConnectionUses() {
        val own = state.vhosts.filter { it.note == AccessTexts.CONNECTION_VHOST_NOTE }
        assertEquals(listOf(HOME_VHOST), own.map { it.name }, "the one row marked as the connection's own")
        assertEquals(HOME_VHOST, state.vhosts.first().name, "the connection's own virtual host comes first")
    }

    // --- no management tag ---

    @Given("the connection user has no management tag")
    fun theConnectionUserHasNoManagementTag() {
        current.hasManagementTag = false
    }

    @Then("I see a message that the management tag is needed")
    fun iSeeTheLockMessage() {
        assertTrue(state.screen is AccessScreen.Locked, "screen is ${state.screen}")
        assertEquals(AccessTexts.LOCKED_TITLE, state.message)
        assertEquals(AccessTexts.LOCKED_DETAIL, state.detail)
    }

    @Then("no virtual host, permission or client is listed")
    fun noDataIsListed() {
        assertNull(state.user)
        assertEquals(emptyList<String>(), state.tags)
        assertEquals(emptyList<Any>(), state.vhosts)
    }

    // --- read only ---

    @Then("there is no control to edit or delete a user, a tag, a permission or a virtual host")
    fun noControlToEdit() = assertOnlyReads()

    @Then("there is no control to close a connection or a channel")
    fun noControlToClose() = assertOnlyReads()

    @Then("there is no control that gets, consumes or purges queue messages")
    fun noControlForQueueMessages() = assertOnlyReads()

    private fun assertOnlyReads() {
        val gatewayMethods = AccessGateway::class.java.methods.map { it.name }.toSet()
        assertEquals(setOf("whoAmI", "virtualHosts", "users", "permissionsOf", "plugins", "connections", "consumers", "queuePublishers", "streamClients"), gatewayMethods, "the access gateway has reads only; a new method needs a decision")
        val allowed = setOf("getState", "getUpdatedAtMillis", "setShown", "refreshNow", "retry", "noticeShown", "close")
        val own = AccessViewModel::class.java.methods.filter { !Modifier.isStatic(it.modifiers) && it.declaringClass == AccessViewModel::class.java }.map { it.name }
        assertTrue(own.all { it in allowed }, "unexpected public methods on the Access view model: ${own.filter { it !in allowed }}")
        // M10-06 / M10-07 (`chooseStream` is a choice of target, like `chooseQueue`): the Clients view model reads, filters and navigates; nothing in it closes a connection or touches a queue message.
        val clientsAllowed = setOf("getState", "getUpdatedAtMillis", "setShown", "refreshNow", "retry", "setUserFilter", "toggleUser", "openConnection", "chooseQueue", "chooseStream", "showUsers", "close")
        val clientsOwn = ClientsViewModel::class.java.methods.filter { !Modifier.isStatic(it.modifiers) && it.declaringClass == ClientsViewModel::class.java }.map { it.name }
        assertTrue(clientsOwn.all { it in clientsAllowed }, "unexpected public methods on the Clients view model: ${clientsOwn.filter { it !in clientsAllowed }}")
        assertTrue(state.readOnlyNote == null || state.readOnlyNote == AccessTexts.READ_ONLY_NOTE)
    }

    // --- nothing before the connection is chosen ---

    @Given("no connection is held")
    fun noConnectionIsHeld() {
        runBlocking { active.disconnect() }
        held = null
        settle()
    }

    @Then("I see that no connection is held")
    fun iSeeThatNoConnectionIsHeld() {
        assertTrue(state.screen is AccessScreen.NotConnected, "screen is ${state.screen}")
        assertEquals(AccessTexts.NOT_CONNECTED, state.message)
    }

    @Then("no request was sent to any broker")
    fun noRequestWasSent() {
        assertEquals(0, allRequests(), "requests: ${PROFILE_NAMES.associateWith { accessOf(it).requests.toList() }}")
    }

    // --- TLS off ---

    @Given("the held connection {string} has {string} switched off")
    fun theHeldConnectionHasTlsOff(name: String, switch: String) {
        assertEquals("Use TLS", switch)
        assertFalse(profiles.getValue(name).tls, "the scenario's profile must have TLS off")
        connect(name)
    }

    @Then("I see {string} on the view")
    fun iSeeOnTheView(text: String) {
        assertEquals(ConnectionNotes.NOT_ENCRYPTED, text)
        assertEquals(text, state.notEncrypted)
    }

    @Then("every request used the profile's own management port and scheme")
    fun everyRequestUsedTheProfilesOwnPortAndScheme() {
        val asked = gateway.openedProfiles.last()
        val own = profiles.getValue(asked.name)
        assertEquals(own.tls, asked.tls, "the connection was opened with the profile's own TLS switch")
        assertEquals(own.managementPort, asked.managementPort, "the profile's own management port")
        assertTrue(current.requests.isNotEmpty(), "the view must have read something for this to mean anything")
    }

    // --- lost connection ---

    @Given("the Access view showed the virtual hosts")
    fun theAccessViewShowedTheVirtualHosts() {
        iOpenTheAccessView()
        assertEquals(VhostsStatus.Listed, state.vhostsStatus, "precondition: the virtual hosts were shown")
    }

    @When("the connection to the broker is lost")
    fun theConnectionIsLost() {
        current.unreachable = true
        pass(5)
    }

    @Then("the last data stays on screen marked as stale")
    fun theLastDataStaysStale() {
        assertTrue(state.stale, "stale")
        assertNotNull(state.user, "the last data must stay")
        assertTrue(state.vhosts.isNotEmpty(), "the last virtual hosts must stay")
    }

    @Then("I see the {string} banner")
    fun iSeeTheBanner(text: String) {
        assertEquals(ConnectionFailureReason.CONNECTION_LOST, text)
        assertEquals(text, state.connectionBanner)
    }

    @When("{int} minutes pass")
    fun minutesPass(minutes: Int) = pass(minutes * 60)

    @When("{int} seconds pass")
    fun secondsPass(seconds: Int) = pass(seconds)

    @Then("the app did not connect again by itself")
    fun theAppDidNotConnectAgain() {
        assertEquals(0, reconnectCalls)
        assertEquals(1, gateway.openCalls.size, "opens: ${gateway.openCalls}")
        assertTrue(active.state.value is LinkState.Failed, "link is ${active.state.value}")
    }

    @When("the broker is back and I choose Retry")
    fun theBrokerIsBackAndIChooseRetry() {
        current.unreachable = false
        vm.retry()
        settle()
    }

    @Then("the connection is held again")
    fun theConnectionIsHeldAgain() {
        assertEquals(LinkState.Connected(checkNotNull(held)), active.state.value)
        assertEquals(1, reconnectCalls)
    }

    @Then("the data is no longer marked as stale")
    fun theDataIsNoLongerStale() {
        assertFalse(state.stale)
        assertNull(state.connectionBanner)
    }

    // --- virtual host list errors ---

    @Given("the broker answers the virtual host list with an error")
    fun theBrokerAnswersVhostsWithAnError() {
        current.vhostsFailure = AccessResult.Unexpected("HTTP 500")
    }

    // --- M10-02b: unreadable user while data is shown ---

    @When("the broker answers the user with an error")
    fun theBrokerAnswersTheUserWithAnError() {
        current.whoamiFailure = AccessResult.Unexpected("HTTP 500")
    }

    @Then("I see that the user could not be read, with the broker's reason, and a Retry")
    fun iSeeTheUserCouldNotBeRead() {
        val banner = state.readErrorBanner
        assertTrue(
            banner != null && AccessTexts.USER_ERROR in banner && AccessTexts.brokerText("HTTP 500") in banner,
            "expected the read-error banner with the broker's reason, state was: readErrorBanner=$banner",
        )
        assertEquals(AccessTexts.RETRY, state.action)
    }

    @When("the broker answers the user again and I choose Retry")
    fun theBrokerAnswersTheUserAgainAndIChooseRetry() {
        current.whoamiFailure = null
        vm.retry()
        settle()
    }

    @Then("I no longer see that the user could not be read")
    fun iNoLongerSeeTheReadError() {
        assertNull(state.readErrorBanner)
    }

    @Then("I still see the connection user and the tags")
    fun iStillSeeTheUserAndTags() {
        assertEquals(current.user, state.user)
        assertEquals(current.tags, state.tags)
    }

    @Then("I see that the virtual host list could not be read")
    fun iSeeTheVhostListCouldNotBeRead() {
        assertEquals(VhostsStatus.Unreadable, state.vhostsStatus)
        assertEquals(AccessTexts.VHOSTS_ERROR, state.vhostsMessage)
    }

    // --- 3.x (AQ6) ---

    @Given("the connection {string} is a RabbitMQ 3.x broker and is the held connection")
    fun theConnectionIsA3xBrokerAndHeld(name: String) {
        gateway.brokerRuns(name, "3.13.7")
        connect(name)
    }

    @Then("the drawer has no Access item")
    fun theDrawerHasNoAccessItem() {
        assertFalse(state.offered, "the Access item must be absent on a 3.x connection")
    }

    @Then("no request was sent to the 3.x broker")
    fun noRequestWasSentToThe3xBroker() {
        // Even if the screen were shown (a stale deep link, a tab restored): the view must not ask.
        vm.setShown(true)
        pass(60)
        assertEquals(emptyList<String>(), current.requests.toList(), "a request was sent to the 3.x broker")
        assertEquals(0, allRequests())
    }

    @Given("the Access view is open on the connection {string}")
    fun theAccessViewIsOpenOn(name: String) {
        if (held != name) connect(name)
        iOpenTheAccessView()
        assertEquals(current.user, state.user, "precondition: the view showed the user")
        requestsNoted = allRequests()
    }

    @When("the held connection becomes the RabbitMQ 3.x connection {string}")
    fun theHeldConnectionBecomes3x(name: String) {
        gateway.brokerRuns(name, "3.13.7")
        connect(name)
        pass(60)
    }

    @Then("I am on the Connections screen")
    fun iAmOnTheConnectionsScreen() {
        assertNotNull(state.leaveNotice, "the view must hand the app a reason to return to Connections")
    }

    @Then("I see the one-line notice {string}")
    fun iSeeTheNotice(text: String) {
        assertEquals(AccessTexts.NEEDS_4X, text, "the scenario quotes the approved notice")
        assertEquals(text, state.leaveNotice)
    }

    @Then("no request was sent to the 3.x broker by the Access view")
    fun noRequestWasSentToThe3xBrokerByTheView() {
        assertEquals(emptyList<String>(), accessOf("legacy-3x").requests.toList(), "a request was sent to the 3.x broker")
    }

    // --- new scenarios of this step ---

    @Given("the broker has not answered yet")
    fun theBrokerHasNotAnsweredYet() {
        gate = current.holdNext("whoami")
    }

    @Then("I see the loading text and loading rows, not a blank page")
    fun iSeeLoading() {
        assertTrue(state.screen is AccessScreen.Loading, "screen is ${state.screen}")
        assertEquals(AccessTexts.LOADING, state.message)
        assertEquals(VhostsStatus.Loading, state.vhostsStatus)
    }

    @Then("I see the note that this screen only reads")
    fun iSeeTheReadOnlyNote() {
        assertEquals(AccessTexts.READ_ONLY_NOTE, state.readOnlyNote)
    }

    @When("the broker answers")
    fun theBrokerAnswers() {
        checkNotNull(gate) { "no call was held" }.release()
        settle()
    }

    @Given("the broker lists no virtual host for this user")
    fun theBrokerListsNoVirtualHost() {
        current.listedVhosts = emptyList()
    }

    @Then("I see that the broker lists no virtual host for this user")
    fun iSeeNoVirtualHostText() {
        assertEquals(VhostsStatus.Empty, state.vhostsStatus)
        assertEquals(AccessTexts.NO_VHOSTS, state.vhostsMessage)
    }

    @Given("the connection user is the token user {string} with the tag {string}")
    fun theConnectionUserIsATokenUser(user: String, tag: String) {
        current.user = user
        current.tags = listOf(tag)
        current.internalUser = false
    }

    @Then("I see that the name is as the broker reports it")
    fun iSeeTheNameIsAsTheBrokerReportsIt() {
        assertTrue(state.tokenUser, "a token user is flagged from is_internal_user = false")
        assertEquals("as the broker reports it", AccessTexts.TOKEN_USER_NOTE)
    }

    @Given("the broker refuses the sign-in")
    fun theBrokerRefusesTheSignIn() {
        current.refusesSignIn = true
    }

    @Then("I see that the broker refused the sign-in")
    fun iSeeTheSignInWasRefused() {
        assertEquals(AccessScreen.Failed(AccessTexts.SIGN_IN_REFUSED), state.screen)
        assertEquals(AccessTexts.RETRY, state.action)
    }

    @Then("no password and no token text is shown")
    fun noSecretIsShown() {
        val everything = listOf(state.toString(), active.state.value.toString(), gateway.log.toList().toString()).joinToString("\n")
        assertFalse(everything.contains(PASSWORD), "the password is visible somewhere the user or a log could see it")
        assertFalse(everything.contains("eyJ"), "token-shaped text is visible")
    }

    @Then("the connection is not reported as lost")
    fun theConnectionIsNotReportedLost() {
        assertEquals(LinkState.Connected(checkNotNull(held)), active.state.value)
        assertNull(state.connectionBanner)
    }

    @Given("the Access view is not open")
    fun theAccessViewIsNotOpen() {
        // The Background held the connection; the view was never shown.
        assertEquals(0, allRequests(), "precondition: nothing was read yet")
    }

    @Then("the broker was asked for the user and for the virtual hosts")
    fun theBrokerWasAsked() {
        assertEquals(setOf("whoami", "vhosts"), current.requests.toSet())
    }

    @When("the number of requests is noted")
    fun theNumberOfRequestsIsNoted() {
        requestsNoted = allRequests()
    }

    @Then("no further request was sent")
    fun noFurtherRequest() {
        assertEquals(requestsNoted, allRequests(), "the hidden view kept reading")
    }

    @Given("the connection {string} has the connection user {string} with the tag {string}")
    fun theOtherConnectionHasTheUser(name: String, user: String, tag: String) {
        val other = accessOf(name)
        other.user = user
        other.tags = listOf(tag)
        other.listedVhosts = listOf(HOME_VHOST)
    }

    @When("I choose the connection {string}")
    fun iChooseTheConnection(name: String) {
        connect(name)
        settle()
    }

    // ====================================================================================================================
    // M10-03 Permissions tab (`@m10-03`). The app side is the real `PermissionsViewModel` over the real `ActiveConnection`; only the broker is fake.
    // Thinner than the wording, stated plainly: "I see ..." reads `PermissionsState` (what the screen is told to draw), not pixels; the Compose half is
    // `PermissionsTabUiTest`. "every request ... was a GET" is structural here (the gateway interface has four reads and no write; the recorded names are those
    // reads); the real HTTP method of each call is pinned by `ManagementAccessGatewayPermissionsTest` in data-rabbit.
    // ====================================================================================================================

    private fun setPermission(user: String, vhost: String, configure: String, write: String, read: String) {
        current.setPermissions(user, vhost, configure, write, read)
        setPatterns[user to vhost] = Triple3(configure, write, read)
    }

    @Given("{string} has on {string} configure {string}, write {string} and read {string}")
    fun userHasOnConfigureWriteRead(user: String, vhost: String, configure: String, write: String, read: String) =
        setPermission(user, vhost, StepText.pattern(configure), StepText.pattern(write), StepText.pattern(read))

    @Given("{string} has the topic permission on {string} for the exchange {string} with write {string} and read {string}")
    fun userHasTopicPermission(user: String, vhost: String, exchange: String, write: String, read: String) {
        setTopic(user, vhost, exchange, StepText.pattern(write), StepText.pattern(read))
    }

    private fun setTopic(user: String, vhost: String, exchange: String, write: String, read: String) {
        current.setTopicPermissions(user, vhost, exchange, write, read)
        setTopics[Triple(user, vhost, exchange)] = write to read
    }

    @Given("the broker has the users {string} and {string}")
    fun theBrokerHasTheUsers(a: String, b: String) {
        current.addUser(a)
        current.addUser(b)
    }

    @Given("the broker has the user {string} with no permission on any virtual host")
    fun theBrokerHasAnIdleUser(user: String) = current.addUser(user)

    @Given("the broker has the user {string} with permissions on {string}")
    fun theBrokerHasAUserWithPermissionsOn(user: String, vhost: String) = setPermission(user, vhost, "^queue\\..*", "^ex\\..*", ".*")

    @Given("the broker has a user whose name is a token")
    fun theBrokerHasAUserNamedLikeAToken() = current.addUser(TOKEN_NAME)

    @Given("the profile {string} declares configure {string} and write {string}")
    fun theProfileDeclares(name: String, configure: String, write: String) {
        profiles = profiles + (name to profiles.getValue(name).copy(declaredPermissions = DeclaredPermissions(configure == "yes", write == "yes")))
        publishContext(name)
    }

    @Given("the broker could not be asked for permissions")
    fun theBrokerCouldNotBeAsked() {
        // The only way the broker is not asked is the lock (ruling 1): the connection user is not an administrator. Nothing else is set.
        if ("administrator" in current.tags) current.tags = listOf("monitoring")
    }

    @Given("whoami reports the connection user as not an internal user")
    fun whoamiReportsATokenUser() = becomesTokenUser()

    // A token user is not an internal user: the broker does not list it (measured, S-B). The Background gave the connection user "svc-orders" a row, which a
    // token user cannot have, so the fake forgets it as an internal user.
    private fun becomesTokenUser() {
        current.internalUser = false
        current.internalUsers = current.internalUsers - current.user
    }

    @Given("whoami reports the connection user as not an internal user with the tag {string}")
    fun whoamiReportsATokenUserWithTag(tag: String) {
        becomesTokenUser()
        current.tags = listOf(tag)
    }

    @Given("the broker answers 404 for the permissions of that user")
    fun theBrokerAnswers404() {
        // A token user is not an internal user, so the honest fake already answers 404 (measured, S-B). Nothing to set; the step pins the premise.
        assertFalse(current.user in current.internalUsers, "the token user must not be an internal user of the broker")
        current.addUser("svc-billing") // the broker has internal users besides the token user (the chooser offers them)
    }

    @Given("I have chosen the user {string} on the Permissions tab")
    fun iHaveChosenTheUser(user: String) = iChooseTheUser(user)

    @When("I open the Permissions tab")
    fun iOpenThePermissionsTab() {
        permissions.setShown(true)
        settle()
    }

    @When("I choose the user {string} on the Permissions tab")
    fun iChooseTheUser(user: String) {
        iOpenThePermissionsTab()
        permissions.chooseUser(user)
        settle()
        chosen = user
    }

    @When("the next read of the permissions answers HTTP 500")
    fun theNextReadAnswers500() {
        current.permissionsFailure = AccessResult.Unexpected("HTTP 500")
        permissions.refreshNow()
        settle()
    }

    private fun expectedFor(vhost: String): Triple3 =
        checkNotNull(setPatterns[checkNotNull(chosen) { "no user was chosen" } to vhost]) { "the scenario set no patterns for $chosen on $vhost" }

    @Then("I see for {string} the three patterns exactly as the broker returned them")
    fun iSeeTheThreePatterns(vhost: String) {
        val expected = expectedFor(vhost)
        val row = pstate.rows.singleOrNull { it.vhost == vhost }
        assertNotNull(row, "no row for $vhost; screen is ${pstate.screen}, rows ${pstate.rows.map { it.vhost }}")
        assertEquals(expected.configure, row!!.configure.text)
        assertEquals(expected.write, row.write.text)
        assertEquals(expected.read, row.read.text)
    }

    @Then("the patterns are labelled as read from the broker")
    fun thePatternsAreLabelled() {
        assertEquals(PermissionsTexts.READ_FROM_BROKER, pstate.readLabel)
        assertNull(pstate.declaration)
    }

    @Then("the {string} permission on {string} reads as {string}")
    fun thePermissionReadsAs(kind: String, vhost: String, reading: String) {
        val row = pstate.rows.single { it.vhost == vhost }
        val cell = when (kind) { "configure" -> row.configure; "write" -> row.write; "read" -> row.read; else -> error("unknown kind $kind") }
        when (reading) {
            "no permission" -> assertEquals(PatternReading.NoPermission, cell.reading, "$kind on $vhost")
            "has a pattern" -> assertTrue(cell.reading is PatternReading.HasPattern, "$kind on $vhost reads ${cell.reading}")
            else -> error("unknown reading $reading")
        }
    }

    @Then("I see the exchange {string} with its write pattern and read pattern for {string}")
    fun iSeeTheTopicRow(exchange: String, vhost: String) {
        val expected = checkNotNull(setTopics[Triple(checkNotNull(chosen), vhost, exchange)]) { "the scenario set no topic permission" }
        val row = pstate.topicRows.singleOrNull { it.vhost == vhost && it.exchange == exchange }
        assertNotNull(row, "topic rows: ${pstate.topicRows}")
        assertEquals(expected.first, row!!.write.text)
        assertEquals(expected.second, row.read.text)
    }

    @Then("I see that only an administrator can read permissions")
    fun iSeeOnlyAnAdministratorCanRead() {
        assertTrue(pstate.screen is PermissionsScreen.Locked, "screen is ${pstate.screen}")
        assertEquals(PermissionsTexts.LOCKED_TITLE, pstate.message)
    }

    @Then("no permission pattern is shown")
    fun noPermissionPatternIsShown() {
        assertEquals(emptyList<Any>(), pstate.rows)
        assertEquals(emptyList<Any>(), pstate.topicRows)
    }

    @Then("nothing is guessed from other calls")
    fun nothingIsGuessed() {
        val asked = current.requests.toList().filter { it == "users" || it.startsWith("permissions:") }
        assertEquals(emptyList<String>(), asked, "a user or permission request was sent without the administrator tag")
    }

    @Then("I see the declaration labelled as declared by me and not confirmed by the broker")
    fun iSeeTheDeclaration() {
        val declaration = pstate.declaration
        assertNotNull(declaration, "screen ${pstate.screen}")
        assertEquals(PermissionsTexts.DECLARED_LABEL, declaration!!.label)
        assertEquals("no", declaration.configure)
        assertEquals("yes", declaration.write)
        assertEquals(PermissionsTexts.DECLARED_NOT_DECLARED, declaration.read)
    }

    @Then("it does not use the wording or style of a broker-read result")
    fun itDoesNotUseTheBrokerWording() {
        assertNull(pstate.readLabel, "a declaration must not carry the broker-read label")
        assertTrue(PermissionsTexts.READ_FROM_BROKER !in (pstate.declaration?.label.orEmpty()))
        assertEquals(emptyList<Any>(), pstate.rows, "the declaration is not a pattern table")
    }

    @Then("I can choose either user")
    fun iCanChooseEither() {
        assertTrue(pstate.canChooseUser)
        val names = pstate.users.map { it.name }
        assertTrue("svc-orders" in names && "svc-billing" in names, "chooser offers $names")
        assertTrue(pstate.users.none { it.hidden })
    }

    @Then("the list of users shows no password and no password hash")
    fun theListShowsNoSecret() {
        val shown = pstate.users.toString().lowercase()
        for (word in listOf("password", "hash")) assertFalse(word in shown, "'$word' in the chooser: $shown")
    }

    @Then("{string} is shown with no permission for {string}")
    fun vhostShownWithNoPermission(vhost: String, user: String) {
        assertEquals(user, pstate.chosenUser)
        val row = pstate.rows.singleOrNull { it.vhost == vhost }
        assertNotNull(row, "rows: ${pstate.rows.map { it.vhost }}")
        for (cell in listOf(row!!.configure, row.write, row.read)) assertEquals(PatternReading.NoPermission, cell.reading)
    }

    @Then("I see that {string} has no permissions on any virtual host")
    fun iSeeNoPermissionsOnAnyVhost(user: String) {
        assertTrue(pstate.screen is PermissionsScreen.Empty, "screen is ${pstate.screen}")
        assertEquals(PermissionsTexts.empty(user), pstate.message)
    }

    @Then("I do not see an error")
    fun iDoNotSeeAnError() {
        assertFalse(cstate.screen is ClientsScreen.Failed, "Clients screen is ${cstate.screen}")
        assertNull(cstate.readErrorBanner)
        assertNull(cstate.refusalBanner)
        assertNull(cstate.connectionBanner)
        assertFalse(pstate.screen is PermissionsScreen.Failed, "screen is ${pstate.screen}")
        assertNull(pstate.action, "an error offers Retry")
        assertNull(pstate.readErrorBanner)
        assertNull(pstate.refusalBanner)
        assertNull(pstate.connectionBanner)
    }

    @Then("I see that the permissions of this user come from the token and are not stored on the broker")
    fun iSeeTheTokenText() {
        assertTrue(pstate.screen is PermissionsScreen.TokenUser, "screen is ${pstate.screen}")
        assertEquals(PermissionsTexts.tokenDetail(current.user), pstate.detail)
    }

    @Then("the chosen user is the connection user")
    fun theChosenUserIsTheConnectionUser() = assertEquals(current.user, pstate.chosenUser)

    @Then("the list of users offers the connection user besides the internal users")
    fun theListOffersTheConnectionUser() {
        val names = pstate.users.map { it.name }
        assertTrue(current.user in names, "chooser offers $names")
        assertTrue(names.any { it != current.user }, "the internal users are offered too: $names")
    }

    @Then("the list of users shows that name as hidden and I cannot choose it")
    fun theHiddenNameCannotBeChosen() {
        val hidden = pstate.users.filter { it.hidden }
        assertEquals(1, hidden.size, "options: ${pstate.users}")
        assertEquals(SecretGuard.HIDDEN, hidden.single().name)
        val before = pstate.chosenUser
        val asked = current.requests.toList().count { it.startsWith("permissions:") }
        permissions.chooseUser(hidden.single().key)
        settle()
        assertEquals(before, pstate.chosenUser, "a hidden option was chosen")
        assertEquals(asked, current.requests.toList().count { it.startsWith("permissions:") }, "a request was sent for a hidden name")
    }

    @Then("the token text appears nowhere on the screen")
    fun theTokenTextAppearsNowhere() {
        assertFalse(pstate.toString().contains("eyJ") || pstate.toString().contains(TOKEN_NAME), "the token text is on the state")
    }

    @Then("the last patterns stay on screen, marked as stale")
    fun theLastPatternsStay() {
        assertTrue(pstate.screen is PermissionsScreen.Loaded, "screen is ${pstate.screen}")
        assertTrue(pstate.stale, "stale")
        assertTrue(pstate.rows.any { it.configure.reading is PatternReading.HasPattern }, "the last patterns must stay")
    }

    @Then("I see that the permissions could not be read with a Retry button")
    fun iSeeThePermissionsCouldNotBeRead() {
        val banner = pstate.readErrorBanner
        assertTrue(banner != null && PermissionsTexts.ERROR in banner && AccessTexts.brokerText("HTTP 500") in banner, "banner was $banner")
        assertEquals(AccessTexts.RETRY, pstate.action)
    }

    @Then("every request sent to the broker was a GET")
    fun everyRequestWasAGet() {
        val gatewayMethods = AccessGateway::class.java.methods.map { it.name }.toSet()
        assertEquals(setOf("whoAmI", "virtualHosts", "users", "permissionsOf", "plugins", "connections", "consumers", "queuePublishers", "streamClients"), gatewayMethods, "the gateway has reads only")
        val allowed = Regex("whoami|vhosts|users|permissions:.+")
        val sent = current.requests.toList()
        assertTrue(sent.any { it.startsWith("permissions:") }, "the scenario must have read permissions: $sent")
        assertTrue(sent.all { allowed.matches(it) }, "requests: $sent")
    }

    @Then("no request carried a password hash")
    fun noRequestCarriedAHash() {
        assertTrue(current.requests.toList().none { "hash" in it.lowercase() || "password" in it.lowercase() }, "requests: ${current.requests}")
        assertFalse("hash" in pstate.toString().lowercase())
    }

    // ====================================================================================================================
    // M10-04 part B Match preview (`@m10-04`): the real `PermissionsViewModel`, `MatchPreviewViewModel` and `AccessMatcher` over the fake broker.
    // Thinner than the wording, stated plainly: "the answer ..." reads `MatchPreviewState.verdict` (what the form is told to draw), not pixels; the Compose half is
    // `MatchPreviewUiTest`. Binding is not offered by the form (PD-1): its steps ask `AccessMatcher` directly with the permissions the tab handed over
    // (`PermissionsViewModel.matchInput`) and read the hits. The gate scenario (`@broker`) is `RealBrokerAccessMatchTest` and has no step here. Every pattern in a
    // step text goes through `StepText.pattern` (doubled backslashes), never its own replace.
    // ====================================================================================================================

    @Given("{string} has on {string} write {string}")
    fun userHasOnWrite(user: String, vhost: String, write: String) = setPermission(user, vhost, ".*", StepText.pattern(write), ".*")

    @Given("{string} has on {string} read {string}")
    fun userHasOnRead(user: String, vhost: String, read: String) = setPermission(user, vhost, ".*", ".*", StepText.pattern(read))

    @Given("{string} has on {string} configure {string}")
    fun userHasOnConfigure(user: String, vhost: String, configure: String) = setPermission(user, vhost, StepText.pattern(configure), ".*", ".*")

    @Given("{string} has on {string} write {string} and read {string}")
    fun userHasOnWriteAndRead(user: String, vhost: String, write: String, read: String) =
        setPermission(user, vhost, ".*", StepText.pattern(write), StepText.pattern(read))

    // The guard replaces a secret-looking pattern by the word "hidden" (measured in M10-03); the fake applies the same guard.
    @Given("{string} has on {string} a write pattern that the guard hid")
    fun userHasAHiddenWritePattern(user: String, vhost: String) {
        hiddenText = "hunter2"
        setPermission(user, vhost, ".*", "password=$hiddenText", ".*")
    }

    @Given("{string} has the topic permission on {string} for the exchange {string} with write {string}")
    fun userHasTopicWrite(user: String, vhost: String, exchange: String, write: String) = setTopic(user, vhost, exchange, StepText.pattern(write), ".*")

    // A token user is not an internal user; as the connection user with the administrator tag it lands on its own name, which the broker answers with 404.
    @Given("{string} is a token user")
    fun userIsATokenUser(user: String) {
        current.user = user
        current.tags = listOf("administrator")
        becomesTokenUser()
    }

    @Given("the connection password is {string}")
    fun theConnectionPasswordIs(secret: String) {
        current.heldSecret = secret
    }

    // The only source of patterns in the app is the gateway read; a declaration is drawn in the locked frame only, never as a preview source.
    @Given("the permissions were read from the broker")
    fun thePermissionsWereReadFromTheBroker() {
        assertNull(context.value?.profile?.declaredPermissions, "premise: no declaration stands in for the broker's patterns")
    }

    @When("the broker now returns for {string} on {string} the write pattern {string}")
    fun theBrokerNowReturns(user: String, vhost: String, write: String) = setPermission(user, vhost, ".*", StepText.pattern(write), ".*")

    @When("I read the permissions again")
    fun iReadThePermissionsAgain() {
        permissions.refreshNow()
        settle()
    }

    private fun ask(action: MatchAction, user: String, name: String, vhost: String, key: String?) {
        iChooseTheUser(user)
        matcherAnswer = null
        preview.chooseAction(action)
        preview.chooseVhost(vhost)
        preview.setName(name)
        if (key != null) preview.setRoutingKey(key)
        settle()
        requestsAtCheck = current.requests.size
        preview.check()
        settle()
    }

    @When("I ask(ed) whether {string} can publish to the exchange {string} on {string}")
    fun iAskPublish(user: String, exchange: String, vhost: String) = ask(MatchAction.Publish, user, exchange, vhost, null)

    @When("I ask(ed) whether {string} can publish to the exchange {string} on {string} with the routing key {string}")
    fun iAskPublishWithKey(user: String, exchange: String, vhost: String, key: String) = ask(MatchAction.Publish, user, exchange, vhost, key)

    @When("I ask(ed) whether {string} can publish to the exchange {string} on {string} without a routing key")
    fun iAskPublishWithoutKey(user: String, exchange: String, vhost: String) = ask(MatchAction.Publish, user, exchange, vhost, "")

    @When("I ask(ed) whether {string} can publish to the default exchange on {string}")
    fun iAskPublishDefault(user: String, vhost: String) = ask(MatchAction.Publish, user, "", vhost, null)

    @When("I ask(ed) whether {string} can read from the queue {string} on {string}")
    fun iAskRead(user: String, queue: String, vhost: String) = ask(MatchAction.Read, user, queue, vhost, null)

    @When("I ask(ed) whether {string} can configure the queue {string} on {string}")
    fun iAskConfigure(user: String, queue: String, vhost: String) = ask(MatchAction.Configure, user, queue, vhost, null)

    private fun askBind(user: String, queue: String, exchange: String, vhost: String, key: String?) {
        iChooseTheUser(user)
        requestsAtCheck = current.requests.size
        matcherAnswer = AccessMatcher().check(permissions.matchInput.value.source, AccessQuestion(AccessAction.BindQueue(exchange), vhost, queue, key))
    }

    @When("I ask whether {string} can bind the queue {string} to the exchange {string} on {string}")
    fun iAskBind(user: String, queue: String, exchange: String, vhost: String) = askBind(user, queue, exchange, vhost, null)

    @When("I ask whether {string} can bind the queue {string} to the exchange {string} on {string} with the routing key {string}")
    fun iAskBindWithKey(user: String, queue: String, exchange: String, vhost: String, key: String) = askBind(user, queue, exchange, vhost, key)

    @When("I choose the action {string} in the preview form")
    fun iChooseTheAction(action: String) {
        preview.chooseAction(MatchAction.valueOf(action.replaceFirstChar { it.uppercase() }))
        settle()
    }

    private val verdict: MatchVerdictView get() = checkNotNull(preview.state.value.verdict) { "no answer is shown; form is ${preview.state.value}" }

    /** What the last question answered, in the words of the scenarios. */
    private fun answered(): String = matcherAnswer?.let {
        when (it) {
            is AccessAnswer.WouldMatch -> "would match"
            is AccessAnswer.NoMatch -> "no match"
            is AccessAnswer.UnreadablePattern -> "pattern could not be read"
            is AccessAnswer.PermissionsNotReadable -> "permissions not readable"
        }
    } ?: when (verdict.title) {
        MatchPreviewTexts.TITLE_MATCH, MatchPreviewTexts.TITLE_MATCH_TOPIC -> "would match"
        MatchPreviewTexts.TITLE_NO_MATCH -> "no match"
        MatchPreviewTexts.TITLE_UNREADABLE -> "pattern could not be read"
        MatchPreviewTexts.TITLE_NOT_READABLE -> "permissions not readable"
        else -> "unknown verdict \"${verdict.title}\""
    }

    @Then("the answer is {string}")
    fun theAnswerIs(expected: String) = assertEquals(expected, answered(), "the answer; verdict ${preview.state.value.verdict}, matcher ${matcherAnswer}")

    @Then("the answer is {string} and names the {word} pattern {string}")
    fun theAnswerNamesThePattern(expected: String, kind: String, pattern: String) {
        theAnswerIs(expected)
        val named = StepText.pattern(pattern)
        assertTrue("The $kind pattern $named " in verdict.sentence, "the sentence must name the $kind pattern $named: ${verdict.sentence}")
    }

    @Then("the answer is {string} and names the topic permission")
    fun theAnswerNamesTheTopicPermission(expected: String) {
        theAnswerIs(expected)
        assertTrue(verdict.sentence.startsWith("The topic "), "the sentence must name the topic permission: ${verdict.sentence}")
        assertTrue("amq.topic" in verdict.sentence, "the sentence must name the exchange of the topic permission: ${verdict.sentence}")
        if (expected == "would match") assertEquals(MatchPreviewTexts.TITLE_MATCH_TOPIC, verdict.title)
    }

    private fun hitKinds(): List<PatternKind> = when (val a = checkNotNull(matcherAnswer) { "no bind question was asked" }) {
        is AccessAnswer.WouldMatch -> a.hits.map { it.kind }
        is AccessAnswer.NoMatch -> listOf(a.deciding.kind)
        else -> emptyList()
    }

    @Then("the answer is {string} and names the write pattern and the read pattern")
    fun theAnswerNamesWriteAndRead(expected: String) {
        theAnswerIs(expected)
        assertEquals(listOf(PatternKind.Write, PatternKind.Read), hitKinds())
    }

    @Then("the answer is {string} and names the topic read pattern")
    fun theAnswerNamesTheTopicRead(expected: String) {
        theAnswerIs(expected)
        assertEquals(listOf(PatternKind.TopicRead), hitKinds(), "the third check decides and must be named")
    }

    @Then("the answer is {string} and names the write pattern, the read pattern and the topic read pattern")
    fun theAnswerNamesAllThree(expected: String) {
        theAnswerIs(expected)
        assertEquals(listOf(PatternKind.Write, PatternKind.Read, PatternKind.TopicRead), hitKinds())
    }

    @Then("the answer does not use the name of the target queue")
    fun theAnswerDoesNotUseTheQueue() {
        assertTrue(MatchPreviewTexts.DEFAULT_EXCHANGE in verdict.sentence, "the sentence must name the default exchange by its broker name: ${verdict.sentence}")
        assertFalse("queue" in verdict.sentence, "the sentence names a queue: ${verdict.sentence}")
    }

    @Then("the exchange box shows {string}")
    fun theExchangeBoxShows(text: String) = assertEquals(text, preview.state.value.name)

    @Then("the name box is labelled {string}")
    fun theNameBoxIsLabelled(label: String) = assertEquals(label, preview.state.value.nameLabel)

    @Then("the routing key box is shown")
    fun theRoutingKeyBoxIsShown() = assertTrue(preview.state.value.showRoutingKey, "form ${preview.state.value}")

    @Then("the routing key box is not shown")
    fun theRoutingKeyBoxIsNotShown() = assertFalse(preview.state.value.showRoutingKey, "form ${preview.state.value}")

    @Then("the app does not fail")
    fun theAppDoesNotFail() {
        assertNotNull(preview.state.value.verdict, "Check must end in a verdict, not in silence")
    }

    @Then("no message was published and no queue was read")
    fun noMessageWasPublishedAndNoQueueWasRead() {
        val gatewayMethods = AccessGateway::class.java.methods.map { it.name }.toSet()
        assertEquals(setOf("whoAmI", "virtualHosts", "users", "permissionsOf", "plugins", "connections", "consumers", "queuePublishers", "streamClients"), gatewayMethods, "the gateway has reads of the Access view only")
        assertEquals(requestsAtCheck, current.requests.size, "Check sent a request: ${current.requests.toList().drop(requestsAtCheck)}")
    }

    @Then("no request was sent to the broker")
    fun noRequestWasSentToTheBroker() {
        assertTrue(requestsAtCheck >= 0, "no question was asked")
        assertEquals(requestsAtCheck, current.requests.size, "Check sent a request: ${current.requests.toList().drop(requestsAtCheck)}")
    }

    @Then("the answer is labelled as a prediction and says {string}")
    fun theAnswerIsLabelledAsAPrediction(note: String) {
        assertEquals(MatchPreviewTexts.NOTE, note, "the scenario quotes the approved note")
        assertEquals(note, verdict.note)
    }

    @Then("the answer says {string} has no permission on {string}")
    fun theAnswerSaysNoPermissionOn(user: String, vhost: String) = assertEquals("$user has no permission on $vhost.", verdict.sentence)

    @Then("the answer says {string}")
    fun theAnswerSays(sentence: String) = assertEquals(sentence, verdict.sentence)

    @Then("the answer says the patterns were read from the broker")
    fun theAnswerSaysWhereItCameFrom() = assertEquals(MatchPreviewTexts.SOURCE_BROKER, verdict.source)

    @Then("the answer does not show the hidden pattern")
    fun theAnswerDoesNotShowTheHiddenPattern() {
        val text = checkNotNull(hiddenText) { "the scenario did not set a hidden pattern" }
        assertFalse(text in verdict.toString(), "the hidden pattern's text is in the verdict: $verdict")
        assertTrue(SecretGuard.HIDDEN in verdict.sentence, "the verdict shows the hidden marker: ${verdict.sentence}")
    }

    @Then("the answer does not contain {string}")
    fun theAnswerDoesNotContain(text: String) = assertFalse(text in verdict.toString(), "the verdict echoes \"$text\": $verdict")

    @When("I change the name to {string}")
    fun iChangeTheNameTo(name: String) {
        preview.setName(name)
        settle()
    }

    @Then("Check is disabled")
    fun checkIsDisabled() = assertFalse(preview.state.value.checkEnabled, "Check is enabled on a frame that cannot be checked: ${preview.state.value}")

    @Then("no answer is shown")
    fun noAnswerIsShown() = assertNull(preview.state.value.verdict, "a stale answer is still shown")

    // ================================================================================================================================================
    // M10-05: the Sign-in tab (feature 23). The app side is the real SignInViewModel; only the broker is fake. "I see ..." reads SignInState (what the tab is told
    // to draw), like the other tabs; the Compose half is SignInTabUiTest (part 2). EVERY "I see" and "I do not see" step first checks that the tab was read
    // (screen Loaded): a tab that shows nothing would otherwise pass every "I do not see" step.
    // ================================================================================================================================================

    private val signInState: SignInState get() = signIn.state.value

    /** The state of a tab that was read; a tab that is Not connected, loading or failed fails the step with that screen named. */
    private fun readTab(): SignInState {
        val shown = signInState
        assertTrue(shown.screen is SignInScreen.Loaded, "the Sign-in tab was not read: screen ${shown.screen}, message ${shown.message}")
        return shown
    }

    private fun shownLines(): List<String> = readTab().toDisplayText().lines()

    private fun base64Url(text: String): String = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(text.toByteArray())

    private fun jwtWith(scopes: String?): String {
        val claims = buildString {
            append("{\"sub\":\"jdoe\",\"iss\":\"https://keycloak.example/realms/prod\",\"exp\":4102444800")
            if (scopes != null) append(",\"scope\":\"$scopes\"")
            append("}")
        }
        return base64Url("""{"alg":"RS256","typ":"JWT"}""") + "." + base64Url(claims) + "." + base64Url("signature-of-the-token-0123456789abcdef")
    }

    private fun holdJwt(scopes: String?) {
        val jwt = jwtWith(scopes)
        signInJwt = jwt
        signInScopes = scopes
        current.heldSecret = jwt
    }

    // --- Given: the broker and the connection user ---

    @Given("whoami reports the connection user as an internal user")
    fun whoamiReportsAnInternalUser() {
        current.internalUser = true
        current.addUser(current.user)
    }

    @Given("whoami reports the token user {string} with the tag {string}")
    fun whoamiReportsTheTokenUserWithTheTag(user: String, tag: String) {
        current.user = user
        becomesTokenUser()
        current.tags = listOf(tag)
    }

    @Given("the broker lists for this user the virtual hosts {string} only")
    fun theBrokerListsForThisUserTheVirtualHostsOnly(vhosts: String) {
        current.listedVhosts = listOf(vhosts)
    }

    @Given("the node list shows the OAuth 2 plugin as loaded")
    fun theNodeListShowsThePlugin() {
        current.plugins = OAuthPlugin.Loaded
    }

    @Given("the node list does not show the OAuth 2 plugin")
    fun theNodeListDoesNotShowThePlugin() {
        current.plugins = OAuthPlugin.NotLoaded
    }

    // 401 on /api/nodes although the user was read fine (S-C): the tab must read it as "could not be told", never as a refused sign-in.
    @Given("the connection user may not read the node list")
    fun theConnectionUserMayNotReadTheNodeList() {
        current.pluginsFailure = AccessResult.NotAuthorised
    }

    // The 6-key answer a node gives right after its start (S-C): the gateway reads it as Unexpected, the fake answers the same.
    @Given("the node list answers without the list of enabled plugins")
    fun theNodeListAnswersWithoutEnabledPlugins() {
        current.pluginsFailure = AccessResult.Unexpected("nodes without enabled_plugins")
    }

    @Given("the held password is a JWT")
    fun theHeldPasswordIsAJwt() = holdJwt(null)

    @Given("the held password is a JWT with the scopes {string}")
    fun theHeldPasswordIsAJwtWithScopes(scopes: String) = holdJwt(scopes)

    // --- M10-10 part 1 (features/23, @m10-10): a refused token and a token the broker closed the connection for. Brief docs/tasks/M10-10-chip-token-expired.md ---

    // D-A (a): the SHAPE of the saved password picks the text; the Background connected fine, so the connection is made again with the JWT and a refusing broker.
    @Given("the held password is a JWT that the broker refuses at connect")
    fun theHeldPasswordIsAJwtThatTheBrokerRefusesAtConnect() {
        val jwt = jwtWith(null)
        signInJwt = jwt
        secretStore.store("prod-eu", jwt)
        gateway.failWith("prod-eu", FakeConnectionGateway.Failure.CREDENTIALS_REFUSED)
        connect("prod-eu")
        assertEquals(ConnectionFailureReason.SIGN_IN_REFUSED, (active.state.value as? LinkState.Failed)?.reason, "precondition: the refused connect, state ${active.state.value}")
    }

    @Then("I see {string} and {string}")
    fun iSeeTwoTexts(first: String, second: String) {
        val shown = listOfNotNull(state.message, state.detail).joinToString("\n")
        assertTrue(first in shown, "\"$first\" is not on the Access view; it shows:\n$shown")
        assertTrue(second in shown, "\"$second\" is not on the Access view; it shows:\n$shown")
    }

    @Then("the message does not contain the token")
    fun theMessageDoesNotContainTheToken() {
        val jwt = checkNotNull(signInJwt) { "the scenario set no JWT" }
        val shown = listOfNotNull(state.message, state.detail, state.connectionBanner, state.refusalBanner, state.readErrorBanner).joinToString("\n")
        assertFalse(jwt in shown, "the token is on the view:\n$shown")
        val window = SecretGuard.MIN_HELD_SEGMENT
        val leaked = (0..jwt.length - window).map { jwt.substring(it, it + window) }.filter { it in shown }
        assertEquals(emptyList<String>(), leaked, "parts of the token are on the view:\n$shown")
        assertFalse(shown.contains("eyJ"), "a token shape is on the view:\n$shown")
    }

    // Both tabs the next steps read are shown with data: the Access view (Who am I) and the Sign-in tab ("I see" reads that one).
    @Given("the Access view showed data for a token user")
    fun theAccessViewShowedDataForATokenUser() {
        becomesTokenUser()
        current.plugins = OAuthPlugin.Loaded
        current.listedVhosts = listOf("/", HOME_VHOST)
        iOpenTheAccessView()
        signIn.setShown(true)
        settle()
        assertTrue(state.screen is AccessScreen.Loaded && state.tokenUser, "precondition: Who am I shows the token user; screen ${state.screen}")
        assertTrue(signInState.screen is SignInScreen.Loaded, "precondition: the Sign-in tab was read; screen ${signInState.screen}")
    }

    // The broker closes the live connection (credential expired, code 320): every call of the fake answers the typed TokenExpired; the next refresh finds it.
    @When("the broker closes the connection with {string}")
    fun theBrokerClosesTheConnectionWith(reason: String) {
        assertEquals("credential expired", reason, "the only close reason of this task")
        gateway.expireToken(checkNotNull(held))
        pass(5)
    }

    @Then("the chip says {string}")
    fun theChipSays(text: String) {
        val name = checkNotNull(held)
        val control = dev.caerbannog.core.connections.connectionControlState(
            profiles = profiles.values.toList(),
            current = dev.caerbannog.core.connections.CurrentConnection(name, null),
            link = active.stateOf(name),
            refreshInterval = dev.caerbannog.core.streams.RefreshInterval.Every5,
            updatedAtMillis = null,
            nowMillis = 0,
        )
        assertEquals(text, control.chip.reasonPill, "chip: ${control.chip}")
    }

    // --- When ---

    @When("I open the Sign-in tab of the Access view")
    fun iOpenTheSignInTab() {
        signIn.setShown(true)
        settle()
    }

    // --- Then: the statement, the honesty sentence, the plugin line ---

    @Then("I see {string}")
    fun iSeeText(text: String) = assertTrue(text in shownLines(), "\"$text\" is not a line of the tab; the tab shows:\n${signInState.toDisplayText()}")

    @Then("I see that the view shows what RabbitMQ resolved for the user")
    fun iSeeWhatTheViewShows() {
        val honesty = checkNotNull(readTab().honesty) { "the honesty sentence is missing" }
        assertTrue("RabbitMQ resolved" in honesty, "honesty sentence: $honesty")
    }

    @Then("I see that the identity provider's own setup, such as clients, roles and mappers, is not shown here")
    fun iSeeWhatTheViewDoesNotShow() {
        val honesty = checkNotNull(readTab().honesty) { "the honesty sentence is missing" }
        assertTrue("identity provider" in honesty && "not shown" in honesty, "honesty sentence: $honesty")
        for (word in listOf("clients", "roles", "mappers")) assertTrue(word in honesty.lowercase(), "'$word' is missing from: $honesty")
    }

    @Then("I see that the OAuth 2 plugin is loaded")
    fun iSeeThePluginIsLoaded() {
        assertEquals(PluginLine.Loaded, readTab().plugin)
        assertEquals(SignInTexts.PLUGIN_LOADED, signInState.pluginText)
    }

    @Then("I see that this view cannot tell whether the broker uses it")
    fun iSeeTheViewCannotTellWhetherTheBrokerUsesIt() {
        val detail = checkNotNull(readTab().pluginDetail) { "the plugin detail is missing" }
        assertTrue("cannot tell whether the broker uses it" in detail, "plugin detail: $detail")
    }

    @Then("I do not see the statement that tokens are in use")
    fun iDoNotSeeTheTokenStatement() {
        val shown = readTab()
        assertTrue(shown.statement != SignInTexts.TOKEN_STATEMENT, "the token statement is shown: ${shown.statement}")
        assertFalse("signs in with a token" in shown.toDisplayText(), "a token statement is on the tab:\n${shown.toDisplayText()}")
        assertNull(shown.tokenExplanation)
        assertNull(shown.resolvedLabel)
    }

    @Then("I do not see a statement that the broker uses only its own users")
    fun iDoNotSeeTheOnlyOwnUsersStatement() {
        val text = readTab().toDisplayText().lowercase()
        assertFalse("only" in text || "own users" in text, "a claim about the broker's own users is on the tab:\n$text")
    }

    @Then("I see that it could not be told whether the OAuth 2 plugin is loaded")
    fun iSeeItCouldNotBeTold() {
        assertTrue(readTab().plugin is PluginLine.CannotTell, "plugin line: ${signInState.plugin}")
        assertEquals(SignInTexts.PLUGIN_UNKNOWN, signInState.pluginText)
        assertTrue(SignInTexts.PLUGIN_UNKNOWN in signInState.toDisplayText().lines())
    }

    @Then("I see no guess")
    fun iSeeNoGuess() {
        val text = readTab().toDisplayText()
        assertTrue(signInState.plugin is PluginLine.CannotTell, "plugin line: ${signInState.plugin}")
        assertFalse(SignInTexts.PLUGIN_LOADED in text || SignInTexts.PLUGIN_NOT_LOADED in text, "the tab guesses:\n$text")
        assertFalse(text.lowercase().let { "only" in it || "own users" in it }, "the tab guesses:\n$text")
    }

    @Then("a token user is still told that the connection signs in with a token")
    fun aTokenUserIsStillTold() = assertEquals(SignInTexts.TOKEN_STATEMENT, readTab().statement)

    @Then("I do not see that the OAuth 2 plugin is not in the list of plugins")
    fun iDoNotSeeThePluginIsMissing() {
        val shown = readTab()
        assertTrue(shown.plugin != PluginLine.NotLoaded, "plugin line: ${shown.plugin}")
        assertFalse(SignInTexts.PLUGIN_NOT_LOADED in shown.toDisplayText(), "the tab says the plugin is missing:\n${shown.toDisplayText()}")
    }

    // --- Then: what RabbitMQ gives for a token user ---

    @Then("I see the user, the tag and the virtual hosts")
    fun iSeeTheUserTheTagAndTheVirtualHosts() {
        val shown = readTab()
        assertEquals(current.user, shown.user)
        assertEquals(current.tags, shown.tags)
        assertEquals(current.listedVhosts, shown.vhosts.map { it.name })
        val lines = shown.toDisplayText().lines()
        assertTrue(current.user in lines && current.tags.all { it in lines } && current.listedVhosts.all { host -> lines.any { it.startsWith(host) } }, "the tab shows:\n${shown.toDisplayText()}")
    }

    @Then("they are labelled as resolved by RabbitMQ from the token")
    fun theyAreLabelled() {
        assertEquals(SignInTexts.RESOLVED_LABEL, readTab().resolvedLabel)
        assertTrue(SignInTexts.RESOLVED_LABEL in signInState.toDisplayText().lines())
    }

    @Then("I see that the permissions come from the token and are not stored on the broker")
    fun iSeeThePermissionsComeFromTheToken() {
        val note = checkNotNull(readTab().permissionsNote) { "the permissions note is missing" }
        assertTrue("come from the token" in note && "not stored on the broker" in note, "permissions note: $note")
    }

    @Then("I see that this view cannot list them")
    fun iSeeTheViewCannotListThem() {
        val note = checkNotNull(readTab().permissionsNote) { "the permissions note is missing" }
        assertTrue("cannot list" in note, "permissions note: $note")
    }

    @Then("the Permissions tab does not show a pattern table for the token user")
    fun thePermissionsTabShowsNoTableForTheTokenUser() {
        readTab()
        permissions.setShown(true)
        settle()
        assertFalse(pstate.screen is PermissionsScreen.Loaded, "the Permissions tab shows a table: ${pstate.screen}")
        assertEquals(emptyList<Any>(), pstate.rows, "pattern rows are shown for a token user")
        assertEquals(emptyList<Any>(), pstate.topicRows, "topic pattern rows are shown for a token user")
    }

    // --- Then: secrets and hosts ---

    /** Windows of [SecretGuard.MIN_HELD_SEGMENT] characters of [secret] found in [where], with the place named. */
    private fun windowsIn(secret: String, where: String): List<String> =
        (0..secret.length - SecretGuard.MIN_HELD_SEGMENT).map { secret.substring(it, it + SecretGuard.MIN_HELD_SEGMENT) }.filter { it in where }

    private fun everythingTheAppShows(): String = listOf(
        readTab().toDisplayText(), signInState.toString(), active.state.value.toString(), gateway.log.toList().toString(), pstate.toString(),
    ).joinToString("\n")

    @Then("the token, and any part of it, is shown nowhere on the screen")
    fun theTokenIsShownNowhere() {
        val jwt = checkNotNull(signInJwt) { "the scenario did not set a JWT" }
        val shown = readTab().toDisplayText() + "\n" + signInState.toString()
        assertEquals(emptyList<String>(), windowsIn(jwt, shown), "a part of the token is on the tab")
        assertFalse("eyJ" in shown, "token-shaped text is on the tab")
    }

    @Then("it is absent from copied text, logs and error messages")
    fun itIsAbsentFromCopiedTextLogsAndErrors() {
        val jwt = checkNotNull(signInJwt) { "the scenario did not set a JWT" }
        // What is copied is what is shown (toDisplayText), the logs are the fake gateway's log, the errors are the message, the detail and the banners.
        val everything = everythingTheAppShows() + "\n" + listOfNotNull(signInState.message, signInState.detail, signInState.readErrorBanner, signInState.refusalBanner).joinToString("\n")
        assertEquals(emptyList<String>(), windowsIn(jwt, everything), "a part of the token is in the copied text, a log or an error")
        assertFalse("eyJ" in everything, "token-shaped text is somewhere the user or a log could see it")
    }

    @Then("the only requests made went to the profile's own broker")
    fun theOnlyRequestsWentToTheProfilesOwnBroker() {
        readTab()
        settle()
        val hosts = PROFILE_NAMES.flatMap { accessOf(it).requestedHosts.toList() }.toSet()
        assertEquals(setOf(profiles.getValue(checkNotNull(held)).host), hosts, "hosts that received a request (none at all would also fail: the tab must have asked)")
    }

    @Then("no scope read from the token is shown")
    fun noScopeIsShown() {
        val scopes = checkNotNull(signInScopes) { "the scenario set no scopes" }
        val shown = readTab().toDisplayText()
        assertFalse(scopes in shown, "the scopes of the token are on the tab:\n$shown")
        // Each scope and each half of a scope (before and after the colon); a short word such as the virtual host "orders" is not a scope, so the halves are not split further.
        for (part in scopes.split(' ', ':')) if (part.length >= 5) assertFalse(part in shown, "a part of the scopes ('$part') is on the tab:\n$shown")
    }

    @Then("the token itself is not shown")
    fun theTokenItselfIsNotShown() = theTokenIsShownNowhere()

    // =================================================================================================================================================================
    // M10-06 Clients tab (features/24, @m10-06). The app side is the real ClientsViewModel over the real ActiveConnection; only the broker is fake (FakeAccessGateway, whose records pass
    // the SAME SecretGuard as the real gateway). "I see" reads ClientsState (what the screen is told to draw); the Compose half is part B. "the log" is the fake connection gateway's log plus
    // the state: a scenario-wide capture of standard output is not possible here (the Cucumber console prints the scenario text, hostile examples included); that capture is the unit test
    // `ClientsViewModelTest` "the log and the standard streams of a run with hostile values hold none of them". The real `columns` of the request are pinned by
    // `ManagementAccessGatewayClientsTest` in data-rabbit; the step here checks the contract constant.
    // =================================================================================================================================================================

    private val cstate: ClientsState get() = clients.state.value

    private fun clientsShown(): String = cstate.toDisplayText()

    private fun <T : Any> need(value: T?, message: String): T = value ?: throw AssertionError(message)

    private fun clientGroup(user: String) = need(cstate.groups.firstOrNull { it.user == user }, "no group for \"$user\"; the tab shows ${cstate.groups.map { it.user }} (screen ${cstate.screen})")

    private fun openClients() {
        clients.setShown(true)
        settle()
    }

    private fun ensureClientsOpen() {
        if (cstate.screen == ClientsScreen.NotConnected) openClients()
    }

    private fun addUserConnections(user: String, count: Int, protocol: String = "AMQP 0-9-1"): List<String> {
        val names = (1..count).map { current.addConnection(user, clientProperties = mapOf("connection_name" to "$user-$it"), protocol = protocol) }
        clientUsers[user] = (clientUsers[user] ?: 0) + count
        return names
    }

    private fun anyConnectionOf(user: String): String {
        if ((clientUsers[user] ?: 0) == 0) return addUserConnections(user, 1).single()
        return "10.0.4.${clientUsers.keys.indexOf(user) + 1}:1 -> 10.0.0.5:5671"
    }

    // --- Given: the broker's connections, consumers, publishers ---

    @Given("the queue {string} on {string} has the consumer {string} on a channel of a connection of the user {string}")
    fun theQueueHasTheConsumer(queue: String, vhost: String, tag: String, user: String) {
        val connection = addUserConnections(user, 1).single()
        current.addConsumer(queue, vhost, tag, user, connection)
        declaredQueues += queue
    }

    // A stream's consumer is also in /api/consumers (S-F) (@m10-06); since M10-07 the stream endpoints are read too, so the publisher and the consumer are on those endpoints as well (rows of the user's connection).
    @Given("the stream {string} on {string} has a publisher and a consumer of the user {string}")
    fun theStreamHasAPublisherAndAConsumer(stream: String, vhost: String, user: String) {
        val connection = addUserConnections(user, 1, protocol = "stream").single()
        current.addConsumer(stream, vhost, "stream.subid-0", user, connection, channel = 0)
        current.addStreamPublisher(vhost, stream, FakeStreamCatalog.publisher("$user-pub", published = 100, connectionName = connection, user = user))
        current.addStreamConsumer(vhost, stream, FakeStreamCatalog.consumer("$user-cons", offset = 10, lastOffset = 12, connectionName = connection, user = user))
        streamConnections[user] = connection
        declaredStreams += stream
    }

    @Given("the user {string} has {int} connections and {string} has {int}")
    fun theUsersHaveConnections(first: String, firstCount: Int, second: String, secondCount: Int) {
        addUserConnections(first, maxOf(0, firstCount - (clientUsers[first] ?: 0)))
        addUserConnections(second, maxOf(0, secondCount - (clientUsers[second] ?: 0)))
    }

    @Given("the broker has {int} connections")
    fun theBrokerHasConnections(count: Int) {
        current.clearClients()
        clientUsers.clear()
        addUserConnections("svc-bulk", count)
    }

    @Given("the broker has no connections")
    fun theBrokerHasNoConnections() {
        current.clearClients()
        clientUsers.clear()
    }

    @Given("the broker has {int} consumers")
    fun theBrokerHasConsumers(count: Int) {
        current.clearClients()
        clientUsers.clear()
        val connection = addUserConnections("svc-orders", 1).single()
        repeat(count) { n -> current.addConsumer("orders", "/", "c$n", "svc-orders", connection) }
    }

    @Given("the broker reports the user {string} for {int} connections of different people")
    fun theBrokerReportsTheUserForConnections(user: String, count: Int) {
        current.clearClients()
        clientUsers.clear()
        addUserConnections(user, count)
    }

    @Given("the broker reports the connection user {string} for a client that signed in with a token")
    fun theBrokerReportsATokenConnectionUser(user: String) {
        current.clearClients()
        clientUsers.clear()
        addUserConnections(user, 1)
    }

    @Given("the broker runs with detailed rates")
    fun theBrokerRunsWithDetailedRates() {
        current.detailedRates = true
    }

    @Given("a channel of the user {string} publishes to the exchange {string}")
    fun aChannelPublishesToTheExchange(user: String, exchange: String) {
        current.publishesTo(exchange, user)
    }

    @Given("{string} is bound to the queue {string}")
    fun theExchangeIsBoundToTheQueue(exchange: String, queue: String) {
        current.bind(exchange, queue)
    }

    @Given("the broker runs with the default rates mode and lists no publisher for the exchange {string}")
    fun theBrokerRunsWithDefaultRates(exchange: String) {
        current.detailedRates = false
        current.publishesTo(exchange, "svc-orders") // the user publishes; the default mode just does not say so (S-G)
        current.bind(exchange, "orders")
    }

    @Given("a connection whose {string} is a JWT and whose {string} is the same text")
    fun aConnectionWithAJwtInBothNames(first: String, second: String) {
        val jwt = HostileValues.JWT
        clientsFragment = jwt.fragment
        val properties = mutableMapOf<String, String>()
        var userProvided: String? = null
        for (field in listOf(first, second)) if (field == "user_provided_name") userProvided = jwt.value else properties[field] = jwt.value
        current.addConnection("svc-hostile", clientProperties = properties, userProvidedName = userProvided)
        clientUsers["svc-hostile"] = (clientUsers["svc-hostile"] ?: 0) + 1
    }

    @Given("a connection whose {string} is {string}")
    fun aConnectionWhoseNameIs(field: String, value: String) {
        clientsHostileValue = value
        current.addConnection("svc-hostile", clientProperties = mapOf(field to value))
        clientUsers["svc-hostile"] = (clientUsers["svc-hostile"] ?: 0) + 1
    }

    @Given("a connection carries the client properties {string}, {string}, {string}, {string} and {string}")
    fun aConnectionCarriesTheClientProperties(a: String, b: String, c: String, d: String, e: String) {
        val properties = listOf(a, b, c, d, e).associateWith { name -> "value-of-$name" }
        current.addConnection("svc-props", name = "10.9.9.9:1000 -> 10.0.0.5:5671", clientProperties = properties)
        clientUsers["svc-props"] = 1
    }

    @Given("a connection carries a client property that contains a part of that JWT")
    fun aConnectionCarriesAPartOfTheJwt() {
        val jwt = need(signInJwt, "the scenario did not set a JWT")
        val part = jwt.substring(jwt.length / 2, jwt.length / 2 + 12)
        clientsFragment = part
        current.addConnection("svc-hostile", clientProperties = mapOf("connection_name" to "worker-$part", "product" to "x$part"))
        clientUsers["svc-hostile"] = 1
    }

    // --- When ---

    @When("I open the Clients tab of the Access view")
    fun iOpenTheClientsTab() = openClients()

    @When("I choose the queue {string} on {string} on the Clients tab")
    fun iChooseTheQueueOnTheVhost(queue: String, vhost: String) {
        ensureClientsOpen()
        clients.chooseQueue(vhost, queue)
        settle()
    }

    @When("I choose the queue {string} on the Clients tab")
    fun iChooseTheQueue(queue: String) = iChooseTheQueueOnTheVhost(queue, "/")

    @When("I open the details of that connection")
    fun iOpenTheDetailsOfThatConnection() {
        ensureClientsOpen()
        clientGroup("svc-props")
        clients.toggleUser("svc-props")
        settle()
        clients.openConnection(clientGroup("svc-props").rows.single().connection.name)
        settle()
    }

    @When("I filter the Clients tab by the user {string}")
    fun iFilterByTheUser(user: String) {
        ensureClientsOpen()
        clients.setUserFilter(user)
        settle()
    }

    @When("I clear the filter and filter by the queue {string}")
    fun iClearTheFilterAndFilterByTheQueue(queue: String) {
        clients.setUserFilter("")
        clients.chooseQueue("/", queue)
        settle()
    }

    @When("I leave the tab")
    fun iLeaveTheTab() {
        clients.setShown(false)
        settle()
    }

    // --- Then: grouping, queues, publishers ---

    @Then("I see the user {string} with {int} connection(s)")
    fun iSeeTheUserWithConnections(user: String, count: Int) {
        val group = cstate.groups.firstOrNull { it.user == user }
        assertNotNull(group, "no group for \"$user\"; the tab shows ${cstate.groups.map { it.user }} (screen ${cstate.screen})")
        assertEquals(count, group!!.connections, "connections of \"$user\"")
    }

    @Then("I see the user {string}")
    fun iSeeTheUser(user: String) {
        assertTrue(cstate.groups.any { it.user == user }, "no group for \"$user\"; the tab shows ${cstate.groups.map { it.user }}")
    }

    @Then("I see the consumer {string} with its channel, its connection and the user {string}")
    fun iSeeTheConsumer(tag: String, user: String) {
        val queue = need(cstate.queue, "no queue is chosen; mode ${cstate.mode}")
        val row = queue.consumers.firstOrNull { it.consumerTag == tag }
        assertNotNull(row, "no consumer \"$tag\"; the queue shows ${queue.consumers.map { it.consumerTag }}")
        assertEquals(user, row!!.user)
        assertTrue(row.channel.isNotBlank(), "the channel is missing")
        assertTrue(row.connection.isNotBlank(), "the connection is missing")
    }

    @Then("I see whether each consumer is active")
    fun iSeeWhetherEachConsumerIsActive() {
        val rows = need(cstate.queue, "no queue is chosen").consumers
        assertTrue(rows.isNotEmpty(), "no consumer is shown")
        assertTrue(rows.all { it.status == ClientsTexts.ACTIVE || it.status == ClientsTexts.NOT_ACTIVE }, "statuses: ${rows.map { it.status }}")
    }

    @Then("I see the user {string} as publishing to {string}, which routes to {string}")
    fun iSeeThePublisher(user: String, exchange: String, queue: String) {
        val told = cstate.queue?.publishers as? PublishersView.Told
        assertNotNull(told, "the publishers are ${cstate.queue?.publishers}")
        assertTrue(told!!.rows.any { it.user == user && it.exchange == exchange && it.routesTo == queue }, "rows: ${told.rows}")
    }

    @Then("I do not see it presented as a direct publisher of the queue")
    fun iDoNotSeeADirectPublisher() {
        val told = cstate.queue?.publishers as? PublishersView.Told
        assertNotNull(told, "the publishers are ${cstate.queue?.publishers}")
        assertEquals(ClientsTexts.PUBLISHERS_INDIRECT_NOTE, told!!.note)
        assertTrue(told.rows.all { it.exchange != cstate.queue?.name }, "a row names the queue itself as the thing published to: ${told.rows}")
    }

    @Then("I see that the publishers could not be told from the broker's data")
    fun iSeeThePublishersCouldNotBeTold() {
        assertEquals(PublishersView.Unknown(ClientsTexts.PUBLISHERS_UNKNOWN), cstate.queue?.publishers)
    }

    @Then("no publisher is guessed from names")
    fun noPublisherIsGuessed() {
        assertFalse(cstate.queue?.publishers is PublishersView.Told, "a publisher is shown although the broker did not say")
        assertFalse("orders-in" in clientsShown(), "an exchange or user is named although the broker did not say:\n${clientsShown()}")
    }

    // --- Then: shared names, token users, visibility ---

    @Then("I see a notice that the broker's user name may be shared by several people")
    fun iSeeTheSharedNameNotice() {
        assertEquals(ClientsTexts.SHARED_NAME_NOTICE, cstate.sharedNameNotice)
        assertTrue("may be shared by several people" in ClientsTexts.SHARED_NAME_NOTICE)
    }

    @Then("I do not see a name made up from anything else")
    fun iDoNotSeeAMadeUpName() {
        val users = cstate.groups.map { it.user }.toSet()
        val known = clientUsers.keys
        assertTrue(users.all { it in known }, "a user the broker did not report is shown: ${users - known}")
    }

    @Then("I see only the connections of {string}")
    fun iSeeOnlyTheConnectionsOf(user: String) {
        assertEquals(listOf(user), cstate.groups.map { it.user }, "screen ${cstate.screen}")
    }

    @Then("I see a fixed notice that this user sees only their own connections")
    fun iSeeTheOwnConnectionsNotice() {
        assertEquals(StreamClientsTexts.OWN_CONNECTIONS_NOTICE, cstate.visibilityNotice)
    }

    @Then("I see the connections of every user the broker lists")
    fun iSeeTheConnectionsOfEveryUser() {
        assertEquals(clientUsers.filterValues { it > 0 }.keys, cstate.groups.map { it.user }.toSet())
        assertNull(cstate.visibilityNotice)
    }

    // --- Then: filter, paging, empty, refresh ---

    @Then("I see only the connections and consumers of {string}")
    fun iSeeOnlyTheConnectionsAndConsumersOf(user: String) {
        assertEquals(listOf(user), cstate.groups.map { it.user })
        assertTrue((cstate.groups.singleOrNull()?.consumers ?: 0) >= 1, "the consumers of \"$user\" are counted: ${cstate.groups.single()}")
    }

    @Then("I see only the consumers of {string}")
    fun iSeeOnlyTheConsumersOf(queue: String) {
        val view = need(cstate.queue, "no queue is chosen")
        assertEquals(queue, view.name)
        assertTrue(view.consumers.isNotEmpty(), "no consumer is shown")
        assertEquals(ClientsMode.Queue, cstate.mode)
    }

    @Then("the app reads them in pages of at most 500")
    fun theAppReadsThemInPages() {
        val pages = current.requests.filter { it.startsWith("connections:") }
        val total = clientUsers.values.sum()
        assertEquals((1..((total + ClientsLimits.PAGE_SIZE - 1) / ClientsLimits.PAGE_SIZE)).map { "connections:$it" }, pages, "one request per page of at most ${ClientsLimits.PAGE_SIZE}")
        assertEquals(total, cstate.groups.sumOf { it.connections }, "every connection is counted")
    }

    @Then("the screen stays responsive while the pages arrive")
    fun theScreenStaysResponsive() {
        // A second read with the first page held: the data of the first read stays on screen, the filter works, nothing blocks (virtual time, no sleeps).
        val before = cstate.groups.sumOf { it.connections }
        val gate = current.holdNext("connections")
        clients.refreshNow()
        settle()
        assertEquals(ClientsScreen.Loaded, cstate.screen, "the screen is usable while a page is outstanding")
        clients.setUserFilter("svc")
        settle()
        assertEquals(before, cstate.groups.sumOf { it.connections }, "the data of the earlier read stays and the filter still works")
        clients.setUserFilter("")
        gate.release()
        settle()
    }

    @Then("the screen says how many connections there are in total")
    fun theScreenSaysTheTotal() {
        assertEquals(ClientsTexts.total(clientUsers.values.sum()), cstate.totalLine)
    }

    @Then("the consumers are read in one call and bounded on arrival")
    fun theConsumersAreReadInOneCall() {
        assertEquals(1, current.requests.count { it == "consumers" }, "requests: ${current.requests}")
        assertTrue(cstate.groups.sumOf { it.consumers } <= ClientsLimits.MAX_CONSUMERS)
    }

    @Then("the screen says when the list was cut")
    fun theScreenSaysTheListWasCut() {
        assertEquals(ClientsTexts.consumersCut(ClientsLimits.MAX_CONSUMERS, 600), cstate.consumersCutNotice)
    }

    @Then("I see that nothing is connected")
    fun iSeeNothingIsConnected() {
        assertEquals(ClientsScreen.Empty, cstate.screen)
        assertEquals(ClientsTexts.EMPTY, cstate.message)
        assertEquals(ClientsTexts.EMPTY_DETAIL, cstate.detail)
    }

    @Then("the lists refresh at the app-wide refresh interval")
    fun theListsRefreshAtTheInterval() {
        val interval = settings.streamListRefresh.seconds
        assertTrue(interval > 0, "the default refresh interval is off in this setup")
        val before = current.requests.count { it.startsWith("connections:") }
        pass(interval)
        assertEquals(before + 1, current.requests.count { it.startsWith("connections:") }, "one more read after one interval of $interval s")
    }

    @Then("no further request is sent")
    fun noFurtherRequestIsSent() {
        val before = allRequests()
        pass(300)
        assertEquals(before, allRequests(), "the tab kept reading after it was left")
    }

    // --- Then: redaction ---

    @Then("I see {string}, {string}, {string} and {string}")
    fun iSeeTheFourProperties(a: String, b: String, c: String, d: String) {
        val details = need(clientGroup("svc-props").rows.singleOrNull()?.details, "the connection is not opened; the group is ${cstate.groups.map { it.user }}")
        assertEquals(listOf(a, b, c, d), details.map { it.label }, "details: $details")
    }

    @Then("I do not see {string}")
    fun iDoNotSeeText(text: String) {
        assertFalse(text in clientsShown(), "\"$text\" is on the tab:\n${clientsShown()}")
        assertFalse("value-of-$text" in clientsShown(), "the value of \"$text\" is on the tab:\n${clientsShown()}")
    }

    @Then("the connection is shown with the name replaced by {string}")
    fun theConnectionIsShownWithTheNameReplaced(replacement: String) {
        ensureClientsOpen()
        clients.toggleUser("svc-hostile")
        settle()
        assertEquals(replacement, clientGroup("svc-hostile").rows.single().label)
        assertNotNull(cstate.hiddenNotice, "no notice says a value was hidden")
    }

    private fun assertNowhere(fragment: String) {
        val everything = listOf(clientsShown(), cstate.toString(), gateway.log.toList().toString(), active.state.value.toString()).joinToString("\n")
        assertFalse(fragment in everything, "\"$fragment\" reached the screen, the copied text or the log")
    }

    @Then("the JWT appears nowhere on the screen, in the copied text or in the log")
    fun theJwtAppearsNowhere() {
        assertNowhere(HostileValues.JWT.fragment)
        assertNowhere(HostileValues.JWT.value)
    }

    @Then("{string} appears nowhere on the screen, in the copied text or in the log")
    fun theFragmentAppearsNowhere(fragment: String) {
        assertNowhere(fragment)
        clientsHostileValue?.let { assertNowhere(it) }
    }

    @Then("that part appears nowhere on the screen, in the copied text or in the log")
    fun thatPartAppearsNowhere() {
        val part = need(clientsFragment, "the scenario set no part")
        ensureClientsOpen()
        clientGroup("svc-hostile") // the connection was read and listed: "nowhere" is only worth something when the tab shows the data
        clients.toggleUser("svc-hostile")
        settle()
        assertNowhere(part.take(7))
    }

    // =================================================================================================================================================================
    // M10-07 Clients tab: streams and MQTT (features/24, @m10-07). Same world as M10-06: the real ClientsViewModel (and for the picker the real ClientsQueueLoader) over the real ActiveConnection,
    // only the broker is fake. The stream rows come from `FakeAccessGateway.streamClients` (the same SecretGuard as the real gateway); the picker reads the fake topology and stream catalogs.
    // =================================================================================================================================================================

    private val streamTarget get() = need(cstate.stream, "the tab shows no stream (mode ${cstate.mode}, queue ${cstate.queue}, screen ${cstate.screen})")

    private val streamRows: StreamClientsView.Rows
        get() = streamTarget.clients as? StreamClientsView.Rows ?: throw AssertionError("expected stream rows but the stream shows ${streamTarget.clients}")

    @Given("a stream publisher attached a moment ago and its connection is not yet reported")
    fun aSettlingStreamPublisher() {
        current.addStreamPublisher("/", "events", FakeStreamCatalog.publisher(reference = null, connectionName = "", user = null, publisherId = 7))
    }

    @Given("a stream publisher whose connection name looks like a token")
    fun aStreamPublisherWithATokenName() {
        val jwt = HostileValues.JWT
        clientsFragment = jwt.fragment
        clientsHostileValue = jwt.value
        current.addStreamPublisher("/", "events", FakeStreamCatalog.publisher("tok-pub", published = 1, connectionName = jwt.value, user = "svc-events", publisherId = 8))
    }

    @Given("the stream {string} on {string} has a publisher of the user {string}")
    fun theStreamHasAPublisherOfTheUser(stream: String, vhost: String, user: String) {
        val connection = addUserConnections(user, 1, protocol = "stream").single()
        current.addStreamPublisher(vhost, stream, FakeStreamCatalog.publisher("$user-pub", published = 5, connectionName = connection, user = user, publisherId = 9))
        streamConnections[user] = connection
    }

    @Given("the broker has no stream management plugin")
    fun theBrokerHasNoStreamPlugin() {
        current.streamPluginMissing = true
    }

    @Given("an MQTT client {string} connected as the user {string}")
    fun anMqttClient(clientId: String, user: String) {
        // The protocol text of an MQTT 5 connection on 4.4.1 is measured by the spike S-Q (step 0); "MQTT 5-0" is the working assumption until then (the presenter matches on the prefix MQTT only).
        current.addConnection(user, clientProperties = mapOf("client_id" to clientId), protocol = "MQTT 5-0")
        clientUsers[user] = (clientUsers[user] ?: 0) + 1
    }

    @Given("I chose the stream {string} on {string} on the Clients tab")
    fun iChoseTheStream(stream: String, vhost: String) = iChooseTheStream(stream, vhost)

    @When("I choose the stream {string} on {string} on the Clients tab")
    fun iChooseTheStream(stream: String, vhost: String) {
        ensureClientsOpen()
        clients.chooseStream(vhost, stream)
        settle()
    }

    @When("I open the queue picker of the Clients tab")
    fun iOpenTheQueuePicker() {
        val connection = need(held, "no connection is held")
        seedPickerCatalogs(connection)
        val loader = ClientsQueueLoader(active, test.backgroundScope).also { pickerLoader = it }
        settle()
        loader.open()
        settle()
    }

    // Fixture setup, not behaviour: the Background declares its queue and stream on "/", but the picker reads the held profile's OWN virtual host (HOME_VHOST), so the declared names are
    // put into the fake topology and stream catalogs under that host. The host chip is M10-06c.
    private fun seedPickerCatalogs(connection: String) {
        val own = profiles.getValue(connection).virtualHost
        for (queue in declaredQueues) gateway.topologyOf(connection).addQueue(QueueRow(queue, own, "quorum", 0, 0, 0, null, emptyList(), emptyList(), null, "running"))
        for (stream in declaredStreams) gateway.catalogOf(connection).addStream(FakeStreamCatalog.stream(stream, own))
    }

    @Then("I see the publisher with its connection and the user {string}")
    fun iSeeThePublisherWithItsConnection(user: String) {
        val row = need(streamRows.publishers.firstOrNull { it.user == user }, "no publisher of \"$user\"; the stream shows ${streamRows.publishers}")
        assertEquals(need(streamConnections[user], "the scenario put no stream connection on the broker for \"$user\""), row.connection)
        assertFalse(row.settling, "a publisher with a known connection is not settling")
    }

    @Then("I see the consumer with its connection and the user {string}")
    fun iSeeTheConsumerWithItsConnection(user: String) {
        val row = need(streamRows.consumers.firstOrNull { it.user == user }, "no consumer of \"$user\"; the stream shows ${streamRows.consumers}")
        assertEquals(need(streamConnections[user], "the scenario put no stream connection on the broker for \"$user\""), row.connection)
        assertFalse(row.settling)
    }

    @Then("the publisher is shown as settling and not as an error")
    fun thePublisherIsSettling() {
        val row = need(streamRows.publishers.singleOrNull { it.settling }, "expected exactly one settling publisher; the stream shows ${streamRows.publishers}")
        assertEquals(StreamClientsTexts.UNKNOWN, row.connection)
        assertEquals(StreamClientsTexts.UPDATING, row.user)
        assertEquals(StreamClientsTexts.UPDATING, row.published, "never 0")
        assertNull(cstate.readErrorBanner); assertNull(cstate.refusalBanner); assertNull(cstate.connectionBanner)
        assertEquals(ClientsScreen.Loaded, cstate.screen)
        assertTrue(StreamClientsTexts.UPDATING in clientsShown(), "the copied text says updating:\n${clientsShown()}")
    }

    @Then("I see the client {string} under the user {string}")
    fun iSeeTheMqttClient(clientId: String, user: String) {
        val client = cstate.mqtt.firstOrNull { it.label == clientId && it.user == user }
        assertNotNull(client, "no MQTT client \"$clientId\" of \"$user\"; the tab shows ${cstate.mqtt} (screen ${cstate.screen})")
        assertTrue(cstate.groups.any { it.user == user }, "the user \"$user\" is also a group of the by-user list")
        assertTrue(clientId in clientsShown(), "the client id is in the copied text:\n${clientsShown()}")
    }

    @Then("the picker offers the queue {string} and the stream {string}")
    fun thePickerOffers(queue: String, stream: String) {
        val own = profiles.getValue(need(held, "no connection is held")).virtualHost
        val options = need(pickerLoader, "the picker was not opened").options.value
        assertTrue(ClientsQueueChoice(own, queue, ClientsTargetKind.Queue) in options, "the picker has no queue \"$queue\": $options")
        assertTrue(ClientsQueueChoice(own, stream, ClientsTargetKind.Stream) in options, "the picker has no stream \"$stream\": $options")
    }

    @Then("the publisher is shown with the connection name replaced by {string}")
    fun thePublisherIsShownHidden(replacement: String) {
        val row = need(streamRows.publishers.firstOrNull { it.reference == "tok-pub" }, "the token publisher is not shown; the stream shows ${streamRows.publishers}")
        assertEquals(replacement, row.connection)
        assertNotNull(cstate.hiddenNotice, "no notice says a value was hidden")
    }

    @Then("the token is nowhere in the text of the Clients tab")
    fun theTokenIsNowhereInTheText() {
        // "nowhere" is worth something only when the stream rows ARE in the text: the other publisher of the stream and the hidden marker are there.
        assertTrue("tok-pub" in clientsShown() && SecretGuard.HIDDEN in clientsShown(), "the stream rows are not in the copied text:\n${clientsShown()}")
        assertNowhere(HostileValues.JWT.fragment)
        assertNowhere(HostileValues.JWT.value)
    }

    @Then("I see the publisher of the user {string}")
    fun iSeeThePublisherOfTheUser(user: String) {
        assertTrue(streamRows.publishers.any { it.user == user }, "no publisher of \"$user\"; the stream shows ${streamRows.publishers}")
    }

    @Then("I do not see the publisher of the user {string}")
    fun iDoNotSeeThePublisherOfTheUser(user: String) {
        assertTrue(streamRows.publishers.none { it.user == user }, "the publisher of \"$user\" is shown: ${streamRows.publishers}")
        assertFalse(user in clientsShown(), "\"$user\" is in the copied text:\n${clientsShown()}")
    }

    @Then("I see that publishers and consumers of streams are not available on this broker")
    fun iSeeThePluginIsMissing() {
        // The scenario's plain-language line paraphrases the constant of M2-06 (brief finding 6): the test pins the constant itself.
        assertEquals(StreamClientsView.PluginMissing(StreamClientsTexts.PLUGIN_MISSING), streamTarget.clients)
        assertTrue(StreamClientsTexts.PLUGIN_MISSING in clientsShown(), "the sentence is in the copied text:\n${clientsShown()}")
    }

    @Then("the queue lists are still shown")
    fun theQueueListsAreStillShown() {
        assertEquals(ClientsScreen.Loaded, cstate.screen)
        assertNull(cstate.readErrorBanner); assertNull(cstate.refusalBanner); assertNull(cstate.connectionBanner)
        clients.chooseQueue("/", "orders")
        settle()
        assertEquals(listOf("c1"), need(cstate.queue, "the queue mode shows no queue").consumers.map { it.consumerTag }, "the queue mode still lists the consumers of the queue")
        clients.showUsers()
        settle()
        assertTrue(cstate.groups.isNotEmpty(), "By user still lists the connections")
    }

    @Then("the connections request names the columns it needs")
    fun theConnectionsRequestNamesTheColumns() {
        assertTrue(ClientsColumns.CONNECTIONS.isNotEmpty() && "name" in ClientsColumns.CONNECTIONS && "user" in ClientsColumns.CONNECTIONS, "columns: ${ClientsColumns.CONNECTIONS}")
        assertTrue(current.requests.any { it.startsWith("connections:") }, "no connections request was made")
    }

    @Then("the client properties are not among them unless an allow-listed field needs them")
    fun theClientPropertiesAreNotAmongThem() {
        val allowed = setOf("name", "user", "vhost", "node", "state", "protocol", "peer_host", "peer_port", "connected_at", "channels", "auth_mechanism", "ssl", "user_provided_name", "client_properties")
        assertTrue(allowed.containsAll(ClientsColumns.CONNECTIONS), "a column outside the allow-list: ${ClientsColumns.CONNECTIONS - allowed}")
        // client_properties is asked for only because product, version, platform and connection_name live inside it.
        assertTrue(ClientsColumns.CONSUMERS.none { it == "client_properties" })
    }

    @Then("there is no control to get, consume, acknowledge or purge a queue message")
    fun thereIsNoControlForQueueMessages() {
        assertOnlyReads()
        assertDrawnClientsScreenHasNoForbiddenControl()
    }

    // M10-06 part B: the scenario "No control closes a connection or reads a queue message" at the DRAWN screen: the real AccessScreen with the state the view model produced, the Clients tab
    // selected through its tag, every text of every node scanned; the events interface of the screen has only reads. Red until `ClientsPage` is built.
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    private fun assertDrawnClientsScreenHasNoForbiddenControl() {
        val ownEvents = dev.caerbannog.ui.access.ClientsEvents::class.java.methods.filter { !Modifier.isStatic(it.modifiers) }.map { it.name }.toSet()
        // M10-07 part B adds `chooseStream` (the stream choice of the picker); it is a choice, not an action on the broker, so it is allowed here and nothing else is.
        assertEquals(setOf("setShown", "refreshNow", "retry", "setUserFilter", "toggleUser", "openConnection", "chooseQueue", "chooseStream", "showUsers", "queueModeChosen"), ownEvents, "the Clients tab events read, filter and navigate only")
        val forbidden = Regex("close|disconnect|stop|delete|purge|acknowledge|\\back\\b|reject|requeue|get message|consume message|kill", RegexOption.IGNORE_CASE)
        val chip = dev.caerbannog.core.connections.ConnectionControlState(
            chip = dev.caerbannog.core.connections.ConnectionChipState(
                dev.caerbannog.core.connections.ChipState.Connected, dev.caerbannog.core.connections.ChipIcon.Link, "prod-eu", null, null, null, "Connection prod-eu, Connected. Open connection menu", false,
            ),
            rows = emptyList(), emptyText = null,
            refresh = dev.caerbannog.core.connections.RefreshSectionState(dev.caerbannog.core.streams.RefreshInterval.Every5, enabled = true, note = "Not loaded yet"),
        )
        val noControl = object : ConnectionControlEvents {
            override fun connect(name: String) = Unit
            override fun disconnect(name: String) = Unit
            override fun retry(name: String) = Unit
            override fun setRefreshInterval(interval: dev.caerbannog.core.streams.RefreshInterval) = Unit
            override fun refreshNow() = Unit
            override fun openConnections() = Unit
        }
        val noAccess = object : dev.caerbannog.ui.access.AccessEvents {
            override fun setShown(shown: Boolean) = Unit
            override fun refreshNow() = Unit
            override fun retry() = Unit
        }
        // The Who am I state only has to let the tab row show (the Clients tab draws its own state).
        val loadedWho = AccessState(screen = AccessScreen.Loaded, message = null, readOnlyNote = AccessTexts.READ_ONLY_NOTE, user = "ops-admin", tags = listOf("administrator"), vhostsStatus = VhostsStatus.Listed)
        val shown = cstate
        androidx.compose.ui.test.runDesktopComposeUiTest(1280, 900) {
            setContent { dev.caerbannog.ui.access.AccessScreen(loadedWho, null, 0L, noAccess, chip, noControl, clients = shown) }
            onNodeWithTag("accessTabClients").performClick()
            waitForIdle()
            onNodeWithTag("clientsScreen", useUnmergedTree = true).assertExists("the Clients tab draws nothing for the state ${shown.screen}")
            val texts = onAllNodes(androidx.compose.ui.test.isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { root ->
                fun walk(n: androidx.compose.ui.semantics.SemanticsNode): List<String> =
                    listOfNotNull(n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString("") { it.text }) + n.children.flatMap(::walk)
                walk(root)
            }
            assertEquals(emptyList<String>(), texts.filter { forbidden.containsMatchIn(it) }, "the drawn Clients tab has a control or text for a forbidden action")
        }
    }
}
