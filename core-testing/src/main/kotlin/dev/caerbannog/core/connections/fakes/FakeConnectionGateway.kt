package dev.caerbannog.core.connections.fakes

import dev.caerbannog.core.browser.StreamMessageReader
import dev.caerbannog.core.connections.ConnectionFailureReason
import dev.caerbannog.core.connections.ConnectionGateway
import dev.caerbannog.core.connections.ConnectionProfile
import dev.caerbannog.core.connections.HeldConnection
import dev.caerbannog.core.connections.OpenResult
import dev.caerbannog.core.publish.MessagePublisher
import dev.caerbannog.core.streams.StreamCatalog
import dev.caerbannog.core.streams.StreamManager
import dev.caerbannog.core.streams.StreamOffsets
import dev.caerbannog.core.streams.Visibility
import dev.caerbannog.core.topology.TopologyCatalog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeout
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException

/**
 * M2-03 part 1 test double for [ConnectionGateway]. Lives in the `core-testing` module, so the unit tests and
 * the Gherkin steps use the same fake. No Docker, no network, no keychain.
 *
 * Honest by design: a failed open leaves nothing open; a cancelled open leaves nothing open; every opened
 * [Held] counts its close calls (a second close is not forgiven, it is counted, so a test can demand exactly
 * one); the order of everything is written to [log]. The fake only ever receives the [ConnectionProfile], never
 * a password, so nothing it exposes can contain one.
 */
class FakeConnectionGateway(
    /** Shared, ordered, thread-safe event log: "open:<name>", "opened:<name>#<n>", "close:<name>#<n>", "failed:<name>", "cancelled:<name>". Tests may append their own entries (e.g. "check:<name>"). */
    val log: MutableList<String> = Collections.synchronizedList(ArrayList()),
) : ConnectionGateway {

    /** What the broker does instead of letting the app in. Each maps to one reason text owned by core. */
    enum class Failure(val reason: String) {
        BROKER_NOT_REACHABLE(ConnectionFailureReason.BROKER_NOT_REACHABLE),
        CERTIFICATE_NOT_TRUSTED(ConnectionFailureReason.CERTIFICATE_NOT_TRUSTED),
        NO_PASSWORD_STORED(ConnectionFailureReason.NO_PASSWORD_STORED),
        CREDENTIALS_REFUSED(ConnectionFailureReason.CREDENTIALS_REFUSED),

        /** M2-14c: the broker did not answer the TLS handshake (a plain broker); the text is shared with the Check. */
        NO_TLS_ANSWER(ConnectionFailureReason.NO_TLS_ANSWER),
        ;

        /** True for the two reasons that can only come out of a TLS handshake; the real gateway never raises them for a TLS-off profile. */
        val needsTls: Boolean get() = this == CERTIFICATE_NOT_TRUSTED || this == NO_TLS_ANSWER

        /** True when the broker was reached and asked for the credentials: only then did the app send them. */
        val afterLogin: Boolean get() = this == CREDENTIALS_REFUSED
    }

    /** One open connection (the holder). [closeCalls] counts calls, so "closed once" is checkable. */
    class Held internal constructor(
        val profileName: String,
        val number: Int,
        /** False when the stream port of the profile did not answer: the connection is still usable (offsets unavailable). */
        val streamPortAnswers: Boolean,
        private val log: MutableList<String>,
        override val catalog: StreamCatalog,
        override val offsets: StreamOffsets,
        override val topology: TopologyCatalog,
        override val messages: StreamMessageReader = FakeStreamMessageReader(),
        override val publisher: MessagePublisher = FakeMessagePublisher(),
        override val manager: StreamManager = FakeStreamManager(),
        override val mqtt: dev.caerbannog.core.mqtt.MqttCatalog = FakeMqttCatalog(),
        override val queueInspector: dev.caerbannog.core.topology.QueueMessageInspector = dev.caerbannog.core.topology.UnavailableQueueMessageInspector,
        override val mqttPublisher: dev.caerbannog.core.mqtt.MqttMessagePublisher = FakeMqttMessagePublisher(),
        /** M5-08a: null like a 3.x connection (and like the interface default) unless a test sets one. */
        override val migrationExecutor: dev.caerbannog.core.migrations.TopologyMigrationExecutor? = null,
        override val migrationUnavailableReason: String? = null,
        /** M8-02a: the version text the broker's overview gave; null when unreadable. */
        override val brokerVersion: String? = null,
        /** M8-02a: the GET-only reads of a 3.x connection; null for every other connection. */
        override val threeXReads: dev.caerbannog.core.migrate3x.ThreeXReads? = null,
        /** M9-05: the read-only check of a 4.x connection; null exactly when [migrationExecutor] is null. */
        override val declareCheck: dev.caerbannog.core.migrations.DeclareCheck? = null,
        /** M10-02: the access gateway of the connection (whoami, virtual hosts). */
        override val access: dev.caerbannog.core.access.AccessGateway = dev.caerbannog.core.access.UnavailableAccessGateway,
        /** M10-05: the password the holder keeps for the redaction guard (set by [setHeldSecret], a test value, never a real secret); null when a test sets none. */
        private val secret: String? = null,
    ) : HeldConnection {
        override fun heldSecret(): String? = if (isClosed) null else secret

        private val closes = AtomicInteger()
        val closeCalls: Int get() = closes.get()
        val isClosed: Boolean get() = closes.get() > 0

        override fun close() {
            closes.incrementAndGet()
            log += "close:$profileName#$number"
        }
    }

    /** Makes the opens of one profile wait; [release] lets them (and every later open of that profile) through. */
    class Gate internal constructor() {
        internal val released = CompletableDeferred<Unit>()
        fun release() {
            released.complete(Unit)
        }
    }

    private val failures = ConcurrentHashMap<String, Failure>()
    @Volatile
    private var plainOnly = false

    /** True after [brokerOnlyOffersPlain]. */
    val onlyPlain: Boolean get() = plainOnly
    private val logins = AtomicInteger()
    private val silentStreamPort = ConcurrentHashMap.newKeySet<String>()
    private val gates = ConcurrentHashMap<String, Gate>()
    private val catalogs = ConcurrentHashMap<String, FakeStreamCatalog>()
    private val topologies = ConcurrentHashMap<String, FakeTopologyCatalog>()
    private val migrationReasons = ConcurrentHashMap<String, String>()
    private val migrationExecutors = ConcurrentHashMap<String, dev.caerbannog.core.migrations.TopologyMigrationExecutor>()
    private val declareChecks = ConcurrentHashMap<String, dev.caerbannog.core.migrations.DeclareCheck>()
    private val brokerVersions = ConcurrentHashMap<String, String>()
    private val threeXReadsByName = ConcurrentHashMap<String, dev.caerbannog.core.migrate3x.fakes.FakeThreeXReads>()
    private val overviews = AtomicInteger()
    private val offsetSources = ConcurrentHashMap<String, FakeStreamOffsets>()
    private val messageReaders = ConcurrentHashMap<String, FakeStreamMessageReader>()
    private val publishers = ConcurrentHashMap<String, FakeMessagePublisher>()
    private val managers = ConcurrentHashMap<String, FakeStreamManager>()
    private val mqttCatalogs = ConcurrentHashMap<String, FakeMqttCatalog>()
    private val mqttPublishers = ConcurrentHashMap<String, FakeMqttMessagePublisher>()
    private val queueInspectors = ConcurrentHashMap<String, FakeQueueMessageInspector>()
    private val accessGateways = ConcurrentHashMap<String, dev.caerbannog.core.access.fakes.FakeAccessGateway>()
    private val heldSecrets = ConcurrentHashMap<String, String>()
    private val numbers = AtomicInteger()
    private val started = Channel<String>(Channel.UNLIMITED)
    private val opened = Collections.synchronizedList(ArrayList<Held>())

    /** Profile names in the order [open] was called. */
    val openCalls: List<String> get() = synchronized(log) { log.filter { it.startsWith("open:") }.map { it.removePrefix("open:") } }

    private val profilesAsked = Collections.synchronizedList(ArrayList<ConnectionProfile>())

    /**
     * M2-14: every profile [open] was called with, in order, as the app passed it (so a test can see which TLS mode and which ports
     * the app asked the gateway for). Like every other value of this fake it never contains a password.
     */
    val openedProfiles: List<ConnectionProfile> get() = synchronized(profilesAsked) { profilesAsked.toList() }

    /** Called inside [open], before it answers; lets a step look at the app at the moment the broker is asked. */
    @Volatile
    var onOpen: ((ConnectionProfile) -> Unit)? = null

    /** Every connection ever opened, in order. */
    val everOpened: List<Held> get() = synchronized(opened) { opened.toList() }

    /** Connections opened and not closed: what the app still holds on the broker. */
    val heldNow: List<Held> get() = everOpened.filter { !it.isClosed }

    fun failWith(profileName: String, failure: Failure) {
        failures[profileName] = failure
    }

    /**
     * M2-14c: the broker has plain listeners only. A profile with TLS on gets no answer to its handshake ([Failure.NO_TLS_ANSWER]) and
     * nothing is sent; a profile with TLS off opens as usual. The fake never falls back: it only ever sees the profile it is asked with.
     */
    fun brokerOnlyOffersPlain() {
        plainOnly = true
    }

    /** How many opens got as far as the broker asking for the credentials (a TLS refusal or an unreachable broker never does). */
    val credentialsSent: Int get() = logins.get()

    fun succeed(profileName: String) {
        failures.remove(profileName)
    }

    /** The stream port of [profileName] does not answer: open still succeeds, its offsets read Unavailable. */
    fun streamPortSilent(profileName: String) {
        silentStreamPort += profileName
        offsetsOf(profileName).silent = true
    }

    /** The catalog every connection opened for [profileName] exposes; configure it before Connect. */
    /** M5-08a: the migration executor every connection opened for [profileName] exposes (none by default). */
    fun setMigrationExecutor(profileName: String, executor: dev.caerbannog.core.migrations.TopologyMigrationExecutor) { migrationExecutors[profileName] = executor }

    /** M9-05: the read-only check the connections opened for [profileName] bring (a 3.x or unreadable-version connection gets none, like its executor). */
    fun setDeclareCheck(profileName: String, check: dev.caerbannog.core.migrations.DeclareCheck) { declareChecks[profileName] = check }

    /** M5-08a R1: the connections opened for [profileName] have no executor and say why (like a 3.x broker or an unreadable version). */
    fun setMigrationUnavailable(profileName: String, reason: String) { migrationReasons[profileName] = reason }

    /**
     * M8-02a: the broker of [profileName] runs [version] (for example "3.13.7" or "4.1.0"). Like the real gateway, a 3.x broker gives no
     * migration executor and the fixed "migration source only" reason; a connection to it carries the reads of [threeXReadsOf]. Version "4.x"
     * keeps the profile's own executor setting.
     */
    fun brokerRuns(profileName: String, version: String) { brokerVersions[profileName] = version }

    /**
     * M8-02a: the version of [profileName] cannot be read (the overview failed or was not understood): no executor, the fixed "could not be
     * read" reason, no version on the connection, no reads.
     */
    fun versionCannotBeRead(profileName: String) {
        brokerVersions.remove(profileName)
        migrationReasons[profileName] = UNKNOWN_VERSION_REASON
        unreadable += profileName
    }
    private val unreadable = ConcurrentHashMap.newKeySet<String>()

    /** The GET-only reads every 3.x connection opened for [profileName] exposes. */
    fun threeXReadsOf(profileName: String): dev.caerbannog.core.migrate3x.fakes.FakeThreeXReads =
        threeXReadsByName.getOrPut(profileName) { dev.caerbannog.core.migrate3x.fakes.FakeThreeXReads() }

    /** M8-02a: how many times an open asked the broker for its overview (`GET /api/overview`). The version is read once per open, never again. */
    val overviewReads: Int get() = overviews.get()

    fun catalogOf(profileName: String): FakeStreamCatalog = catalogs.getOrPut(profileName) { FakeStreamCatalog() }

    /** M2-08b: the topology every connection opened for [profileName] exposes; configure it before Connect. */
    fun topologyOf(profileName: String): FakeTopologyCatalog = topologies.getOrPut(profileName) { FakeTopologyCatalog() }

    /** The first-offset source every connection opened for [profileName] exposes. */
    fun offsetsOf(profileName: String): FakeStreamOffsets = offsetSources.getOrPut(profileName) { FakeStreamOffsets() }

    /** M3-01: the stream message reader every connection opened for [profileName] exposes. */
    fun messagesOf(profileName: String): FakeStreamMessageReader = messageReaders.getOrPut(profileName) { FakeStreamMessageReader() }

    /** M5-01: the test message publisher every connection opened for [profileName] exposes. */
    fun publisherOf(profileName: String): FakeMessagePublisher = publishers.getOrPut(profileName) { FakeMessagePublisher() }

    /** M5-03: the stream manager every connection opened for [profileName] exposes. */
    fun managerOf(profileName: String): FakeStreamManager = managers.getOrPut(profileName) { FakeStreamManager(catalogOf(profileName)) }

    /** M6-02: the MQTT catalog every connection opened for [profileName] exposes. */
    fun mqttOf(profileName: String): FakeMqttCatalog = mqttCatalogs.getOrPut(profileName) { FakeMqttCatalog() }

    /** The MQTT publisher every connection opened for [profileName] holds. */
    fun mqttPublisherOf(profileName: String): FakeMqttMessagePublisher = mqttPublishers.getOrPut(profileName) { FakeMqttMessagePublisher() }

    /** The queue message inspector every connection opened for [profileName] holds. */
    fun queueInspectorOf(profileName: String): FakeQueueMessageInspector = queueInspectors.getOrPut(profileName) { FakeQueueMessageInspector() }

    /** M10-02: the access gateway every connection opened for [profileName] exposes; configure it before Connect. A 3.x connection gets it too, so a test sees whether a screen asked (the real gateway refuses and sends nothing). */
    fun accessOf(profileName: String): dev.caerbannog.core.access.fakes.FakeAccessGateway =
        accessGateways.getOrPut(profileName) { dev.caerbannog.core.access.fakes.FakeAccessGateway() }

    /**
     * M10-10: the broker closes the live connection of [profileName] because its token expired (`credential expired`, code 320): from now on
     * every call of its stream catalog, topology catalog and access gateway answers the typed TokenExpired result. Nothing else changes (the
     * connection stays open on the fake's side until the app closes it, like a broker that has just sent the close).
     */
    fun expireToken(profileName: String) {
        catalogOf(profileName).tokenExpired = true
        topologyOf(profileName).tokenExpired = true
        accessOf(profileName).tokenExpired = true
    }

    /** M10-05: the held password of the connections opened for [profileName] from now on, as the real holder keeps it for the guard (`heldSecret()`); a test value only. */
    /** M10-10: the user pasted a new token for [profileName]: the broker accepts the connections opened from now on (clears what [expireToken] set). */
    fun tokenRenewed(profileName: String) {
        catalogOf(profileName).tokenExpired = false
        topologyOf(profileName).tokenExpired = false
        accessOf(profileName).tokenExpired = false
    }

    /**
     * M10-10 part 2: the broker now refuses the credential of [profileName] on every data call (401 `Not_Authorized`: an expired token and a wrong password look the same):
     * every call of its stream catalog, topology catalog and access gateway answers the typed SignInRefused result, never TokenExpired. Which text the app picks is decided by
     * the held secret ([setHeldSecret]); the fake never says "expired".
     */
    fun refuseSignIn(profileName: String) {
        catalogOf(profileName).signInRefused = true
        topologyOf(profileName).signInRefused = true
        accessOf(profileName).signInRefused = true
    }

    /** M10-10 part 2: the user saved a good credential for [profileName]: clears what [refuseSignIn] set. */
    fun signInAccepted(profileName: String) {
        catalogOf(profileName).signInRefused = false
        topologyOf(profileName).signInRefused = false
        accessOf(profileName).signInRefused = false
    }

    fun setHeldSecret(profileName: String, secret: String) { heldSecrets[profileName] = secret }

    /** The broker answers 401 "Not management user" for the user of [profileName]: Connect still succeeds, visibility is NONE. */
    fun noManagementTag(profileName: String) {
        catalogOf(profileName).visibility = Visibility.NONE
        topologyOf(profileName).hasManagementTag = false
    }

    /** The broker of [profileName] answers only after [Gate.release]. Overlap and progress tests need no sleeps. */
    fun holdOpens(profileName: String): Gate = Gate().also { gates[profileName] = it }

    /** Suspends until the next held open (see [holdOpens]) has started waiting, in call order, and returns its profile name. Bounded. */
    suspend fun awaitOpenStarted(): String = withTimeout(TIMEOUT_MS) { started.receive() }

    override suspend fun open(profile: ConnectionProfile): OpenResult {
        val name = profile.name
        // What the broker's overview says is decided when the connection is asked for (before a held open answers), like the real read.
        val offered = brokerVersions[name]
        val version = offered?.let { dev.caerbannog.core.connections.displayableBrokerVersion(it) }
        val oddVersion = offered != null && version == null
        log += "open:$name"
        profilesAsked += profile
        onOpen?.invoke(profile)
        gates[name]?.let { gate ->
            started.trySend(name)
            try {
                gate.released.await()
            } catch (e: CancellationException) {
                log += "cancelled:$name"
                throw e
            }
        }
        if (plainOnly && profile.tls) {
            log += "failed:$name"
            return OpenResult.Failed(Failure.NO_TLS_ANSWER.reason)
        }
        failures[name]?.let {
            // Honest: without TLS there is no handshake to fail, so a scenario that asks for one is wrong, not the app.
            check(!it.needsTls || profile.tls) { "$it cannot happen to '$name': its TLS is off" }
            if (it.afterLogin) logins.incrementAndGet()
            log += "failed:$name"
            return OpenResult.Failed(it.reason)
        }
        logins.incrementAndGet()
        overviews.incrementAndGet()
        val threeX = version != null && dev.caerbannog.core.connections.isMigrationSourceOnly(version)
        val held = Held(
            profileName = name,
            number = numbers.incrementAndGet(),
            streamPortAnswers = name !in silentStreamPort,
            log = log,
            catalog = catalogOf(name),
            offsets = offsetsOf(name),
            topology = topologyOf(name),
            messages = messagesOf(name),
            publisher = publisherOf(name),
            manager = managerOf(name),
            mqtt = mqttOf(name),
            mqttPublisher = mqttPublisherOf(name),
            queueInspector = queueInspectorOf(name),
            migrationExecutor = if (threeX || oddVersion || name in unreadable) null else migrationExecutors[name],
            migrationUnavailableReason = if (threeX) THREE_X_REASON else if (oddVersion) UNKNOWN_VERSION_REASON else migrationReasons[name],
            brokerVersion = version,
            threeXReads = if (threeX) threeXReadsOf(name) else null,
            declareCheck = if (threeX || oddVersion || name in unreadable) null else declareChecks[name],
            // Also on a 3.x connection: the real gateway would refuse, but the fake's request log must show it if a screen asked at all.
            access = accessOf(name).also { it.host = profile.host },
            secret = heldSecrets[name],
        )
        opened += held
        log += "opened:$name#${held.number}"
        return OpenResult.Opened(held)
    }

    private companion object {
        const val FIRST_SUPPORTED_MAJOR = 4
        const val THREE_X_REASON = "This broker runs RabbitMQ 3.x: it is a migration source only"
        const val UNKNOWN_VERSION_REASON = "The broker version could not be read, so migrations are not offered"
        const val TIMEOUT_MS = 5_000L
    }
}
