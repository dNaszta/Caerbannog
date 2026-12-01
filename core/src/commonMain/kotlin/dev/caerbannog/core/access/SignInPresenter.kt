package dev.caerbannog.core.access

/**
 * M10-05 contract (test developer, COMPILE-ONLY STUB). The pure mapping of what was read to what the Sign-in tab shows: no coroutines, no clock, no I/O, so a table test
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
    ): SignInState = TODO("M10-05 part 1 step 3: SignInPresenter.present")
}
