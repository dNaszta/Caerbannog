package dev.caerbannog.datarabbit

import dev.caerbannog.core.json.UntrustedJson
import dev.caerbannog.core.json.parseUntrustedJson
import dev.caerbannog.core.streams.CatalogResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Maps a management API error status to a typed failure. The status decides, except for a 401: its parsed `reason` tells a refused credential
 * (`Not_Authorized`) from a missing tag or permission. The body is only parsed for that one field, never copied or passed on.
 */
internal object ManagementErrors {

    /** The 401 body is one small object; far below the reader's failure point near 10,000. */
    private const val MAX_ERROR_BODY_DEPTH = 64

    /** [on404] says what a 404 means for this call (the plugin probe: PluginMissing; a single stream: NotFound). */
    fun map(status: Int, body: String, on404: CatalogResult.Failure): CatalogResult.Failure = when (status) {
        400 -> CatalogResult.BadPaging
        401 -> if (isSignInRefused(body)) CatalogResult.SignInRefused else CatalogResult.NotAuthorised
        403 -> CatalogResult.NotAuthorised
        404 -> on404
        else -> CatalogResult.Unexpected
    }

    /**
     * True only for the 401 body whose `reason` is exactly `Not_Authorized` (the American spelling of a refused credential: an expired token,
     * a bad signature and a wrong password all give it, S-L2). The permission refusals use other reasons and stay NotAuthorised.
     */
    fun isSignInRefused(body: String): Boolean = reasonOf(body) == "Not_Authorized"

    /** True only for the 401 body whose `reason` is exactly `Not management user` (M2-03a): that is not a failed Connect. */
    fun isNotManagementUser(body: String): Boolean {
        return reasonOf(body) == "Not management user"
    }

    private fun reasonOf(body: String): String? {
        val root = (parseUntrustedJson(body, MAX_ERROR_BODY_DEPTH) as? UntrustedJson.Parsed)?.element
        val reason = (root as? JsonObject)?.get("reason") as? JsonPrimitive
        return reason?.takeIf { it.isString }?.content
    }
}
