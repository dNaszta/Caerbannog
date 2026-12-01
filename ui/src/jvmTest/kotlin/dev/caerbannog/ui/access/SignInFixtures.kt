package dev.caerbannog.ui.access

import dev.caerbannog.core.access.AccessResult
import dev.caerbannog.core.access.AccessScreen as Screen
import dev.caerbannog.core.access.AccessState
import dev.caerbannog.core.access.AccessTexts
import dev.caerbannog.core.access.OAuthPlugin
import dev.caerbannog.core.access.SignInPresenter
import dev.caerbannog.core.access.SignInScreen
import dev.caerbannog.core.access.SignInState
import dev.caerbannog.core.access.SignInTexts
import dev.caerbannog.core.access.VhostsStatus
import dev.caerbannog.core.access.VhostRowView
import dev.caerbannog.core.access.WhoAmI
import dev.caerbannog.core.connections.ChipIcon
import dev.caerbannog.core.connections.ChipState
import dev.caerbannog.core.connections.ConnectionChipState
import dev.caerbannog.core.connections.ConnectionControlEvents
import dev.caerbannog.core.connections.ConnectionControlState
import dev.caerbannog.core.connections.ConnectionNotes
import dev.caerbannog.core.connections.RefreshSectionState
import dev.caerbannog.core.streams.RefreshInterval

/**
 * M10-05 part 2 step 2 (test developer): the states of the nine frames of `docs/ux/Access.dc.html` (`sign-token`, `sign-token-nonodes`, `sign-internal-loaded`,
 * `sign-internal-noplugin`, `sign-internal-nonodes`, `sign-loading`, `sign-error`, `sign-stale`, `sign-plain`), shared by `SignInTabUiTest` and the opt-in
 * `SignInTabScreenshotTest`. Built with the real [SignInPresenter] where it gives the state, so the texts are the product's.
 */
internal object SignInFixtures {
    /** A JWT-shaped password (fake, never a real one) that the held connection "has"; windows of it are embedded in some names below. */
    const val FAKE_JWT = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJqZG9lLWZha2UtdGVzdC10b2tlbiJ9.c2lnbmF0dXJlLW9mLXRoZS1mYWtlLXRva2Vu"

    private fun present(who: WhoAmI, plugin: AccessResult<OAuthPlugin>?, vhosts: List<String> = listOf("/orders"), home: String? = "/orders", secret: String? = null) =
        SignInPresenter.present(who, AccessResult.Loaded(vhosts), plugin, home, secret)

    val tokenUser: SignInState = present(WhoAmI("jdoe", listOf("monitoring"), isInternalUser = false), AccessResult.Loaded(OAuthPlugin.Loaded))
    val tokenNoNodes: SignInState = present(WhoAmI("jdoe", listOf("management"), isInternalUser = false), plugin = null)
    val internalLoaded: SignInState = present(WhoAmI("ops-admin", listOf("administrator", "monitoring"), isInternalUser = true), AccessResult.Loaded(OAuthPlugin.Loaded))
    val internalNoPlugin: SignInState = present(WhoAmI("ops-admin", listOf("administrator", "monitoring"), isInternalUser = true), AccessResult.Loaded(OAuthPlugin.NotLoaded))
    val internalNoNodes: SignInState = present(WhoAmI("ops-admin", listOf("management"), isInternalUser = true), plugin = null)
    val internalNotReadable: SignInState = present(WhoAmI("ops-admin", listOf("administrator"), isInternalUser = true), AccessResult.NotAuthorised)
    val internalStarting: SignInState = present(WhoAmI("ops-admin", listOf("administrator"), isInternalUser = true), AccessResult.Unexpected("nodes differ"))

    /** The first read is running: the honesty sentence and loading rows, no plugin line (it has no data to draw it from). */
    val loading: SignInState = SignInState(
        screen = SignInScreen.Loading, message = SignInTexts.LOADING, honesty = SignInTexts.HONESTY_SHOWS + " " + SignInTexts.HONESTY_NOT_SHOWN,
    )

    /** whoami could not be read at all: the failure message with the broker's mapped text and Retry, no honesty sentence, no plugin line. */
    val error: SignInState = SignInState(
        screen = SignInScreen.Failed("HTTP 500"), message = SignInTexts.ERROR, detail = AccessTexts.brokerText("HTTP 500"), action = AccessTexts.RETRY,
    )

    val locked: SignInState = SignInState(screen = SignInScreen.Locked, message = AccessTexts.LOCKED_TITLE, detail = AccessTexts.LOCKED_DETAIL)

    const val LOST = "The connection to prod-eu was lost"
    const val REFUSED = "The broker refused the sign-in."
    const val READ_ERROR = "The user could not be read."

    /** The last data kept after a lost link: dimmed, with the connection banner and its Retry. */
    val stale: SignInState = tokenUser.copy(stale = true, connectionBanner = LOST, action = AccessTexts.RETRY)
    val plain: SignInState = internalLoaded.copy(notEncrypted = ConnectionNotes.NOT_ENCRYPTED)

    /** The Who am I state under the tab row: the tab's own state decides the Sign-in frame, this one only has to let the tab row show. */
    val who = AccessState(
        screen = Screen.Loaded, message = null, readOnlyNote = AccessTexts.READ_ONLY_NOTE, user = "ops-admin", tags = listOf("administrator"),
        vhostsStatus = VhostsStatus.Listed, vhosts = listOf(VhostRowView("/orders", null)),
    )

    val noopControl = object : ConnectionControlEvents {
        override fun connect(name: String) = Unit
        override fun disconnect(name: String) = Unit
        override fun retry(name: String) = Unit
        override fun setRefreshInterval(interval: RefreshInterval) = Unit
        override fun refreshNow() = Unit
        override fun openConnections() = Unit
    }

    val control = ConnectionControlState(
        chip = ConnectionChipState(ChipState.NoConnection, ChipIcon.LinkOff, "No connection", null, null, null, "No connection. Open connection menu", false),
        rows = emptyList(),
        emptyText = null,
        refresh = RefreshSectionState(RefreshInterval.Every5, enabled = false, note = "Connect to refresh"),
    )

    /** Every frame by the mockup's name, for the screenshot test and for "every frame draws only state text". */
    val frames: Map<String, SignInState> = linkedMapOf(
        "sign-token" to tokenUser,
        "sign-token-nonodes" to tokenNoNodes,
        "sign-internal-loaded" to internalLoaded,
        "sign-internal-noplugin" to internalNoPlugin,
        "sign-internal-nonodes" to internalNotReadable,
        "sign-loading" to loading,
        "sign-error" to error,
        "sign-stale" to stale,
        "sign-plain" to plain,
    )
}
