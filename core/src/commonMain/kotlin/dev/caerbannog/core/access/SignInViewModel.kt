package dev.caerbannog.core.access

import dev.caerbannog.core.connections.ActiveConnection
import dev.caerbannog.core.connections.ConnectionFailureReason
import dev.caerbannog.core.connections.LinkState
import dev.caerbannog.core.connections.StreamSource
import dev.caerbannog.core.connections.isMigrationSourceOnly
import dev.caerbannog.core.streams.AppSettings
import dev.caerbannog.core.streams.RefreshClock
import dev.caerbannog.core.streams.RefreshLoop
import dev.caerbannog.core.streams.RefreshTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * State holder of the Sign-in tab (M10-05; spec "Access view (M10)", spike M10-00 outcome B). Same shape and rules as [PermissionsViewModel] (every public method hops
 * onto [scope]; own shown flag; shared `RefreshLoop`; shared [AccessBanners]; D2 stale; D3 nothing asked while not shown; AQ6 nothing asked of a known 3.x broker).
 * Reads, in this order: `whoAmI()`, `virtualHosts()`, and `plugins()` only when the tags of whoami contain `administrator` or `monitoring` (otherwise no request at all).
 * Rules:
 * - Only whoami decides the lock. A later call that says "no management tag" is an unreadable list, not a lock.
 * - A 401 or 403 on `plugins()` is [PluginUnknown.NotReadable]: the user was read fine, so it is never a refusal banner, a stale mark or a failure.
 * - The result of a read is shown as a whole once all its calls have answered, so the plugin line never shows a value that belongs to an earlier read while the new one runs.
 * - It never reads users or permissions. Mapping to the state is [SignInPresenter].
 *
 * @param reconnect Retry on a lost link: connect the profile of that name again.
 * @param heldSecret the held password as the connection holder has it, asked per call and only given to the guard; never stored, never in a state.
 */
class SignInViewModel(
    private val active: ActiveConnection,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
    private val clock: RefreshClock,
    private val reconnect: suspend (String) -> Unit,
    private val context: StateFlow<AccessContext?>,
    private val heldSecret: () -> String? = { null },
) : AutoCloseable, RefreshTarget {
    private var link: LinkState = active.state.value
    private var source: StreamSource? = active.source
    // The connection's own virtual host, kept when the link is lost so the stale list keeps its order and mark.
    private var home: String? = source?.vhost
    private var shown = false
    private var closed = false

    private var read: Read? = null
    private var locked = false
    private var failure: Failure? = null
    private var gatewayRefused = false
    private val banners = AccessBanners()

    /** One complete read. [plugin] is null when it was not asked (no administrator or monitoring tag). */
    private class Read(val who: WhoAmI, val vhosts: AccessResult<List<String>>, val plugin: AccessResult<OAuthPlugin>?)

    private class Failure(val reason: String, val message: String)

    private val loop = RefreshLoop(
        scope = scope,
        active = active,
        isCurrent = { !closed && source === it },
        interval = { settings.streamListRefresh },
        loadOnce = ::loadOnce,
    )

    private val _state = MutableStateFlow(SignInState())
    val state: StateFlow<SignInState> = _state.asStateFlow()
    private val _updatedAt = MutableStateFlow<Long?>(null)
    override val updatedAtMillis: StateFlow<Long?> = _updatedAt.asStateFlow()

    private val following: Job
    private val followingContext: Job

    init {
        render()
        following = scope.launch {
            combine(active.state, active.sources) { l, s -> l to s }.collect { (l, s) -> onLink(l, s) }
        }
        followingContext = scope.launch { context.collect { render() } }
    }

    /** The Sign-in tab is shown or not; nothing is called while it is not. */
    fun setShown(shown: Boolean) = onScope {
        if (closed || this.shown == shown) return@onScope
        this.shown = shown
        if (shown) {
            if (canRun()) source?.let(loop::loadNow)
        } else {
            loop.cancel()
        }
    }

    override fun refreshNow() = onScope { refresh() }

    /** Failed link: connect again. Failed read: read again. */
    fun retry() = onScope {
        val current = link
        when {
            closed -> Unit
            current is LinkState.Failed -> scope.launch { reconnect(current.name) }
            else -> refresh()
        }
    }

    override fun close() {
        onScope {
            closed = true
            loop.cancel()
            following.cancel()
            followingContext.cancel()
        }
    }

    private fun onScope(block: () -> Unit) {
        scope.launch { block() }
    }

    private fun refresh() {
        if (canRun() && !loop.loading) source?.let(loop::loadNow)
    }

    private fun canRun(): Boolean = !closed && shown && link is LinkState.Connected && source != null && offered()

    private fun offered(): Boolean = !gatewayRefused && !isMigrationSourceOnly(source?.brokerVersion)

    private fun onLink(newLink: LinkState, newSource: StreamSource?) {
        if (closed || (newSource === source && newLink == link)) return
        link = newLink
        source = newSource
        loop.cancel()
        if (newLink is LinkState.Failed && newLink.reason == ConnectionFailureReason.CONNECTION_LOST) {
            // D2: the data of the last read stays, marked stale, with the banner.
            banners.connectionLost(newLink.reason, hasData = read != null)
        } else {
            clearData()
            home = newSource?.vhost
        }
        render()
        if (canRun()) source?.let(loop::loadNow)
    }

    private fun clearData() {
        read = null
        locked = false
        failure = null
        gatewayRefused = false
        banners.clear()
    }

    // --- loading -------------------------------------------------------------------------------------

    private suspend fun loadOnce(src: StreamSource) {
        if (read == null && !locked && failure != null) {
            failure = null
            render()
        }
        val who = when (val answer = ask(src) { src.access.whoAmI() } ?: return) {
            is AccessResult.Loaded -> answer.value
            AccessResult.NoManagementTag -> return lock()
            AccessResult.NotAuthorised -> return refused()
            AccessResult.NotFound -> return unreadable("HTTP 404")
            is AccessResult.Unexpected -> return unreadable(answer.reason)
            else -> return
        }
        val vhosts = ask(src) { src.access.virtualHosts() } ?: return
        if (vhosts is AccessResult.NotAuthorised) return refused()
        val plugin = if (who.tags.any { it in PLUGIN_TAGS }) ask(src) { src.access.plugins() } ?: return else null

        read = Read(who, vhosts, plugin)
        locked = false
        failure = null
        banners.succeeded(clock.nowMillis())
        render()
    }

    private suspend fun <T> ask(src: StreamSource, call: suspend () -> AccessResult<T>): AccessResult<T>? =
        askAccess(loop, active, src, onNotOffered = {
            loop.cancel()
            clearData()
            gatewayRefused = true
            render()
        }, call)

    // Only whoami decides the lock; what was shown may be stale, so it goes.
    private fun lock() {
        clearData()
        locked = true
        render()
    }

    private fun refused() {
        if (!banners.refused(hasData = read != null)) failure = Failure(AccessTexts.SIGN_IN_REFUSED, AccessTexts.SIGN_IN_REFUSED)
        render()
    }

    private fun unreadable(reason: String) {
        if (!banners.unreadable(hasData = read != null, banner = "${SignInTexts.ERROR} ${AccessTexts.brokerText(reason)}.")) {
            failure = Failure(reason, SignInTexts.ERROR)
        }
        render()
    }

    // --- rendering -----------------------------------------------------------------------------------

    private fun screen(): SignInScreen {
        val current = link
        return when {
            current is LinkState.Failed -> if (read != null) SignInScreen.Loaded else SignInScreen.Failed(current.reason)
            current is LinkState.Disconnected || !offered() -> SignInScreen.NotConnected
            current is LinkState.Connecting || source == null -> SignInScreen.Connecting
            locked -> SignInScreen.Locked
            read != null -> SignInScreen.Loaded
            failure != null -> SignInScreen.Failed(failure?.reason.orEmpty())
            else -> SignInScreen.Loading
        }
    }

    private fun render() {
        val screen = screen()
        val data = read
        _updatedAt.value = banners.lastSuccessMillis
        _state.value = if (screen is SignInScreen.Loaded && data != null) {
            SignInPresenter.present(data.who, data.vhosts, data.plugin, home, heldSecret()).copy(
                action = if (needsRetry(screen, data)) AccessTexts.RETRY else null,
                stale = banners.stale,
                connectionBanner = banners.connection,
                refusalBanner = banners.refusal,
                readErrorBanner = banners.readError,
                notEncrypted = notEncrypted(),
            )
        } else {
            SignInState(
                screen = screen,
                message = when (screen) {
                    SignInScreen.NotConnected -> AccessTexts.NOT_CONNECTED
                    SignInScreen.Connecting -> AccessTexts.CONNECTING
                    SignInScreen.Loading -> SignInTexts.LOADING
                    SignInScreen.Locked -> AccessTexts.LOCKED_TITLE
                    SignInScreen.Loaded -> null
                    is SignInScreen.Failed -> failure?.message ?: screen.reason
                },
                detail = when {
                    screen is SignInScreen.Locked -> AccessTexts.LOCKED_DETAIL
                    screen is SignInScreen.Failed && failure != null -> AccessTexts.brokerText(screen.reason).takeIf { screen.reason != failure?.message }
                    else -> null
                },
                honesty = if (screen is SignInScreen.Loading) SignInPresenter.honesty() else null,
                vhostsStatus = if (screen is SignInScreen.Loading) VhostsStatus.Loading else VhostsStatus.None,
                action = if (link is LinkState.Failed || screen is SignInScreen.Failed) AccessTexts.RETRY else null,
                notEncrypted = if (link is LinkState.Disconnected) null else notEncrypted(),
            )
        }
    }

    private fun needsRetry(screen: SignInScreen, data: Read): Boolean =
        link is LinkState.Failed || screen is SignInScreen.Failed ||
            data.vhosts !is AccessResult.Loaded || banners.stale || banners.any

    private fun notEncrypted(): String? = notEncryptedNote(context.value)

    private companion object {
        val PLUGIN_TAGS: Set<String> = setOf("administrator", "monitoring")
    }
}
