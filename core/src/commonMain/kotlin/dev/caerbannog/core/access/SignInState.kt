package dev.caerbannog.core.access

/**
 * M10-05 contract (test developer, COMPILE-ONLY STUB: the types are final, the presenter and the view model behind them are not built).
 * What the Sign-in tab shows, all as display text (what is shown is what is copied). Mockup: `docs/ux/Access.dc.html`, frames `sign-*`.
 * The state lives apart from [AccessState] and [PermissionsState]. No scope, claim or token text exists in it (AQ3).
 */
sealed interface SignInScreen {
    data object NotConnected : SignInScreen

    data object Connecting : SignInScreen

    /** The first read is running: the honesty sentence and loading rows, never a blank page. */
    data object Loading : SignInScreen

    /** whoami is known (the plugin line and the virtual hosts have their own status). */
    data object Loaded : SignInScreen

    /** No management tag: the lock text only, no honesty sentence, no plugin line. */
    data object Locked : SignInScreen

    /** whoami could not be read at all (refused sign-in, unexpected answer, lost link on the first read). [reason] is a mapped reason, never a body. */
    data class Failed(val reason: String) : SignInScreen
}

/** Why the plugin line says "could not be told". [Starting] is also what an `Unexpected` answer of the gateway (partial, empty, junk or differing nodes) maps to. */
enum class PluginUnknown { NoTag, NotReadable, Starting }

/** The plugin line (P10). No case says that the broker USES the plugin, or that it uses only its own users: S-C measured that this cannot be detected. */
sealed interface PluginLine {
    data object Loaded : PluginLine

    data object NotLoaded : PluginLine

    data class CannotTell(val reason: PluginUnknown) : PluginLine
}

data class SignInState(
    val screen: SignInScreen = SignInScreen.NotConnected,
    /** The one message of the screen when it has no data: not connected, connecting, loading, the lock title, the failure text. Null when data shows. */
    val message: String? = AccessTexts.NOT_CONNECTED,
    /** The lock explanation, or the broker text of a failure ([AccessTexts.brokerText]); null otherwise. */
    val detail: String? = null,
    /** P2: [SignInTexts.HONESTY_SHOWS] and [SignInTexts.HONESTY_NOT_SHOWN] joined by one space. Set when [screen] is Loaded or Loading, null otherwise; never collapsible. */
    val honesty: String? = null,
    /** [SignInTexts.TOKEN_STATEMENT] when whoami says the user is not an internal user, [SignInTexts.INTERNAL_STATEMENT] when it says it is; null without data. It never depends on the plugin result. */
    val statement: String? = null,
    /** [SignInTexts.TOKEN_EXPLANATION] for a token user; null otherwise. */
    val tokenExplanation: String? = null,
    /** [SignInTexts.PERMISSIONS_NOTE] for a token user; null otherwise. */
    val permissionsNote: String? = null,
    /** The connection user as whoami reports it, through the guard (a value that looks like a secret reads [SecretGuard.HIDDEN]). */
    val user: String? = null,
    /** The tags in the broker's order, through the guard. */
    val tags: List<String> = emptyList(),
    /** [SignInTexts.RESOLVED_LABEL] for a token user while the user, tags and hosts are shown; null for an internal user. */
    val resolvedLabel: String? = null,
    val vhostsStatus: VhostsStatus = VhostsStatus.None,
    /** The connection's own virtual host first, then the others alphabetical (case-insensitive): the rule of Who am I. Names go through the guard. */
    val vhosts: List<VhostRowView> = emptyList(),
    /** [AccessTexts.NO_VHOSTS] when [vhostsStatus] is Empty, [AccessTexts.VHOSTS_ERROR] when Unreadable, else null. */
    val vhostsMessage: String? = null,
    val vhostsReason: String? = null,
    /** Drawn in every state that has data (also while loading it is null: nothing is known yet). */
    val plugin: PluginLine? = null,
    /** [SignInTexts.PLUGIN_LOADED], [SignInTexts.PLUGIN_NOT_LOADED] or [SignInTexts.PLUGIN_UNKNOWN] for [plugin]; null when [plugin] is null. */
    val pluginText: String? = null,
    /** The detail line of [plugin]: loaded and not loaded have their drawn detail, NoTag and NotReadable [SignInTexts.PLUGIN_NOT_READABLE_DETAIL], Starting [SignInTexts.PLUGIN_STARTING_DETAIL]. */
    val pluginDetail: String? = null,
    /** [AccessTexts.RETRY] after a failure, an unreadable list or a lost link; else null. */
    val action: String? = null,
    val stale: Boolean = false,
    val connectionBanner: String? = null,
    val refusalBanner: String? = null,
    val readErrorBanner: String? = null,
    val notEncrypted: String? = null,
) {
    /**
     * Every text of the state, one per line, in the order it is drawn: what the screen shows and what a copy contains. A test that wants to know whether a text (a
     * token, a scope, a claim) is anywhere in the tab asks this and nothing else. Every String and every row of the state is in it; `SignInStateDisplayTextTest` guards that.
     */
    fun toDisplayText(): String = listOfNotNull(
        message, detail, honesty, statement, tokenExplanation, permissionsNote, user, tags.joinToString("\n").takeIf { tags.isNotEmpty() }, resolvedLabel,
        vhosts.joinToString("\n") { listOfNotNull(it.name, it.note).joinToString(" ") }.takeIf { vhosts.isNotEmpty() },
        vhostsMessage, vhostsReason, pluginText, pluginDetail, action, connectionBanner, refusalBanner, readErrorBanner, notEncrypted,
    ).joinToString("\n")
}
