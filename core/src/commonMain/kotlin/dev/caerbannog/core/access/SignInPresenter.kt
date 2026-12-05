package dev.caerbannog.core.access

/**
 * M10-05: the pure mapping of what was read to what the Sign-in tab shows: no coroutines, no clock, no I/O, so a table test
 * and the MCP summary (M10-08) can use it. Spec "Access view (M10)", spike M10-00 outcome B.
 */
object SignInPresenter {
    /**
     * The state of a read tab: [SignInScreen.Loaded], banners and [SignInState.notEncrypted] at their defaults (the view model adds them with `copy`).
     *
     * @param plugin the answer of `plugins()`; null when it was NOT asked (the user has neither the `administrator` nor the `monitoring` tag): [PluginLine.CannotTell] with
     *  [PluginUnknown.NoTag]. [AccessResult.Loaded] of [OAuthPlugin.Loaded] is [PluginLine.Loaded], of [OAuthPlugin.NotLoaded] [PluginLine.NotLoaded];
     *  [AccessResult.NotAuthorised], [AccessResult.NoManagementTag] and [AccessResult.NotFound] are [PluginUnknown.NotReadable]; [AccessResult.Unexpected] is [PluginUnknown.Starting];
     *  every other result is also CannotTell, never NotLoaded.
     * @param vhosts [AccessResult.Loaded] with names: [VhostsStatus.Listed] (or Empty for an empty list); any other result is [VhostsStatus.Unreadable] (the reason of an
     *  `Unexpected` goes to [SignInState.vhostsReason]).
     * @param home the connection's own virtual host (first row, marked [AccessTexts.CONNECTION_VHOST_NOTE]).
     * @param heldSecret the held password, only to be given to `SecretGuard.redact` for every shown value (user, tags, virtual host names); never kept, never shown.
     */
    fun present(
        whoAmI: WhoAmI,
        vhosts: AccessResult<List<String>>,
        plugin: AccessResult<OAuthPlugin>?,
        home: String?,
        heldSecret: String? = null,
    ): SignInState {
        val token = !whoAmI.isInternalUser
        val rows = vhostRows(vhosts, home, heldSecret)
        val (line, text, detail) = pluginLine(plugin)
        return SignInState(
            screen = SignInScreen.Loaded,
            message = null,
            honesty = honesty(),
            statement = if (token) SignInTexts.TOKEN_STATEMENT else SignInTexts.INTERNAL_STATEMENT,
            tokenExplanation = SignInTexts.TOKEN_EXPLANATION.takeIf { token },
            permissionsNote = SignInTexts.PERMISSIONS_NOTE.takeIf { token },
            user = SecretGuard.redact(whoAmI.name, heldSecret).text,
            tags = whoAmI.tags.map { SecretGuard.redact(it, heldSecret).text },
            resolvedLabel = SignInTexts.RESOLVED_LABEL.takeIf { token },
            vhostsStatus = when {
                vhosts !is AccessResult.Loaded -> VhostsStatus.Unreadable
                vhosts.value.isEmpty() -> VhostsStatus.Empty
                else -> VhostsStatus.Listed
            },
            vhosts = rows,
            vhostsMessage = when {
                vhosts !is AccessResult.Loaded -> AccessTexts.VHOSTS_ERROR
                vhosts.value.isEmpty() -> AccessTexts.NO_VHOSTS
                else -> null
            },
            vhostsReason = (vhosts as? AccessResult.Unexpected)?.reason,
            plugin = line,
            pluginText = text,
            pluginDetail = detail,
        )
    }

    /** P2, set on every state that has data or is loading. */
    internal fun honesty(): String = SignInTexts.HONESTY_SHOWS + " " + SignInTexts.HONESTY_NOT_SHOWN

    // The connection's own host first, then the others alphabetical ignoring case (the rule of Who am I). Names go through the guard; a hidden name is never the home row.
    private fun vhostRows(vhosts: AccessResult<List<String>>, home: String?, heldSecret: String?): List<VhostRowView> {
        val names = (vhosts as? AccessResult.Loaded)?.value.orEmpty()
        val byName = compareBy<String, String>(String.CASE_INSENSITIVE_ORDER) { it }.thenBy { it }
        val ordered = names.filter { it == home }.take(1) + names.filter { it != home }.sortedWith(byName)
        return ordered.map { name ->
            val shown = SecretGuard.redact(name, heldSecret).text
            VhostRowView(shown, AccessTexts.CONNECTION_VHOST_NOTE.takeIf { name == home && shown == name })
        }
    }

    // Nothing but a full, matching node answer reads as Loaded or NotLoaded; every other result is "could not be told", never a claim.
    private fun pluginLine(plugin: AccessResult<OAuthPlugin>?): Triple<PluginLine, String, String> = when (plugin) {
        is AccessResult.Loaded -> when (plugin.value) {
            OAuthPlugin.Loaded -> Triple(PluginLine.Loaded, SignInTexts.PLUGIN_LOADED, SignInTexts.PLUGIN_LOADED_DETAIL)
            OAuthPlugin.NotLoaded -> Triple(PluginLine.NotLoaded, SignInTexts.PLUGIN_NOT_LOADED, SignInTexts.PLUGIN_NOT_LOADED_DETAIL)
        }
        null -> unknown(PluginUnknown.NoTag)
        AccessResult.NotAuthorised, AccessResult.NoManagementTag, AccessResult.NotFound, AccessResult.Unreachable, AccessResult.TokenExpired, AccessResult.SignInRefused, AccessResult.NotOffered ->
            unknown(PluginUnknown.NotReadable)
        is AccessResult.Unexpected -> unknown(PluginUnknown.Starting)
    }

    private fun unknown(reason: PluginUnknown): Triple<PluginLine, String, String> = Triple(
        PluginLine.CannotTell(reason),
        SignInTexts.PLUGIN_UNKNOWN,
        if (reason == PluginUnknown.Starting) SignInTexts.PLUGIN_STARTING_DETAIL else SignInTexts.PLUGIN_NOT_READABLE_DETAIL,
    )
}
