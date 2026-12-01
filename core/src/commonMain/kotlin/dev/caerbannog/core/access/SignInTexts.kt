package dev.caerbannog.core.access

/**
 * M10-05 contract (test developer, COMPILE-ONLY STUB: the words are final, the behaviour behind them is not built).
 * The words of the Sign-in tab as drawn in `docs/ux/Access.dc.html` (frames `sign-*`, P2, P9, P10, P11; approved by the owner 2026-11-25). The short stable ones are pinned
 * word for word by `SignInTextsTest`; the long explanatory ones are pinned by meaning only, because they are likely to be edited. [PLUGIN_STARTING_DETAIL] is NOT drawn
 * (the mockup has no frame for a node list that is still starting): the architect decides its words (see the report of step 2).
 */
object SignInTexts {
    const val TAB: String = "Sign-in"

    // P2: the honesty sentence, in every state that has data or is loading.
    const val HONESTY_SHOWS: String = "This view shows what RabbitMQ resolved for the user, not the identity provider's setup."
    const val HONESTY_NOT_SHOWN: String = "Clients, roles and mappers of the identity provider are not shown here."

    // P9 (token user) and P11 (internal user).
    const val TOKEN_STATEMENT: String = "This connection signs in with a token from an identity provider."
    const val TOKEN_EXPLANATION: String =
        "The user was not created on the broker: RabbitMQ resolved it from the token. The token has a lifetime set by the identity provider, and is never shown here."
    const val RESOLVED_LABEL: String = "Resolved by RabbitMQ from the token"
    const val PERMISSIONS_NOTE: String = "The permissions come from the token and are not stored on the broker. This view cannot list them."
    const val INTERNAL_STATEMENT: String = "This connection signs in as a user stored on the broker."

    // P10: the plugin line and its detail.
    const val PLUGIN_LOADED: String = "The OAuth 2 plugin is loaded on this broker."
    const val PLUGIN_LOADED_DETAIL: String = "This view cannot tell whether the broker uses it."
    const val PLUGIN_NOT_LOADED: String = "The OAuth 2 plugin is not in the list of plugins of this broker."
    const val PLUGIN_NOT_LOADED_DETAIL: String = "This view does not say which sign-in methods the broker uses."
    const val PLUGIN_UNKNOWN: String = "It could not be told whether the OAuth 2 plugin is loaded."
    const val PLUGIN_NOT_READABLE_DETAIL: String = "This user may not read the broker's node list. Nothing is guessed."
    const val PLUGIN_STARTING_DETAIL: String = "The broker's node list is not complete or not the same on every node. Nothing is guessed."

    // P7: loading and error.
    const val LOADING: String = "Reading the user and the plugin list"
    const val ERROR: String = "The sign-in method could not be read."
}
