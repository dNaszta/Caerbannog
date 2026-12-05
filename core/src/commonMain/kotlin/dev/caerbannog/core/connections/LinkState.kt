package dev.caerbannog.core.connections

/** What the app knows about the connection it holds (or tries to hold). One value, name and phase together. */
sealed interface LinkState {
    /** The profile this state is about; null only before anything was connected. */
    val name: String?

    /** Nothing is held. [note] explains why, when the app closed the connection on its own. */
    data class Disconnected(override val name: String? = null, val note: String? = null) : LinkState

    /** Permission check and opening of the clients are running. */
    data class Connecting(override val name: String) : LinkState

    /** The connection is held. */
    data class Connected(override val name: String) : LinkState

    /** Connect did not succeed; nothing is held. [reason] is plain text without secrets. */
    data class Failed(override val name: String, val reason: String) : LinkState {
        /**
         * The one shared predicate of "rows on screen stay, marked stale" (M10-10, widened in part 2): true for a lost connection, an expired token
         * and a refused sign-in (a bare mid-session 401). A failed connect has no rows, so the other reasons clear the data as before.
         */
        val keepsRowsStale: Boolean
            get() = reason == ConnectionFailureReason.CONNECTION_LOST ||
                reason == ConnectionFailureReason.TOKEN_EXPIRED ||
                reason == ConnectionFailureReason.SIGN_IN_REFUSED ||
                reason == ConnectionFailureReason.CREDENTIALS_REFUSED

        /**
         * The banner the stream list, Topology and clients screens show for a lost link: the reason for a lost connection, the frame 5 text of
         * `Main.dc.html` for an expired token. Null when the link keeps no rows.
         */
        val lostBanner: String?
            get() = when (reason) {
                ConnectionFailureReason.CONNECTION_LOST -> reason
                ConnectionFailureReason.TOKEN_EXPIRED -> ConnectionNotes.TOKEN_EXPIRED_BANNER
                ConnectionFailureReason.SIGN_IN_REFUSED -> "$reason. ${ConnectionNotes.SIGN_IN_REFUSED_DETAIL}"
                ConnectionFailureReason.CREDENTIALS_REFUSED -> reason
                else -> null
            }
    }
}

/** Plain-language reasons of [LinkState.Failed]; the texts are pinned by feature 13. */
object ConnectionFailureReason {
    const val BROKER_NOT_REACHABLE: String = "The broker could not be reached"
    const val CERTIFICATE_NOT_TRUSTED: String = "The certificate was not trusted"
    const val NO_PASSWORD_STORED: String = "No password is stored"
    const val CREDENTIALS_REFUSED: String = "Credentials were refused"

    /** M2-14c: shared with the Check text (`checkResultMessage`, TlsRefused). It only tells; it never switches TLS off. */
    const val NO_TLS_ANSWER: String =
        "The broker did not answer the TLS handshake. It may not use TLS; turn off 'Use TLS' in this connection's settings if that is intended."

    /** D2 (decided 2026-11-04): a data call found the broker unreachable while connected. */
    const val CONNECTION_LOST: String = "Connection lost"

    /** M10-10 (D-C, mockup `Main.dc.html` frame 1): a live connection the broker closed because its token expired (`credential expired`, code 320). Certain, so the chip may say so. */
    const val TOKEN_EXPIRED: String = "Token expired"

    /**
     * M10-10 (D-A (a), frame 3): a fresh connect the broker refused with 401 while the saved password is token-shaped (SecretGuard JWT shape, no decoding).
     * An expired token and a wrong one give the same 401, so the app never says "expired" here.
     */
    const val SIGN_IN_REFUSED: String = "Sign-in refused"

    // For an unexpected gateway failure; the exception text is never shown (it could carry a secret).
    internal const val UNEXPECTED: String = "The connection could not be opened"
}

/** Texts shown next to a connection; shared so core and screens cannot drift. */
object ConnectionNotes {
    /** The sentence the Access tabs show as their connection banner for an expired token (feature 23, Access.dc.html P12). */
    const val TOKEN_EXPIRED_CLOSED: String = "The broker closed the connection because the token expired."

    /** Main.dc.html frame 5: the banner of the stream list, Topology and clients for an expired token. */
    const val TOKEN_EXPIRED_BANNER: String =
        "Token expired. $TOKEN_EXPIRED_CLOSED The data below is the last that was read. " +
            "Get a new token and update the password in the connection settings, then Retry."

    /** M10-10 popup sentence under the chip row "Token expired" (frame 1, wording of Access.dc.html P12). */
    const val TOKEN_EXPIRED_DETAIL: String =
        "The broker closed the connection because the token expired. Get a new token and update the password in the connection settings, then Retry."

    /** M10-10 popup sentence under the chip row "Sign-in refused" (frame 3). */
    const val SIGN_IN_REFUSED_DETAIL: String =
        "The token may have expired or be wrong. Check the token saved as this connection's password in the connection settings."

    const val SETTINGS_CHANGED: String = "Connection settings changed. Connect again."
    const val HOST_NAME_NOT_VERIFIED: String = "Host name is not verified."

    /** M2-14: said wherever a connection with TLS off is shown (edit panel, chip, popup row). Same text everywhere. */
    const val NOT_ENCRYPTED: String = "Not encrypted"

    /** M8-02: the pill of a RabbitMQ 3.x connection (chip, card, popup row). */
    const val MIGRATION_SOURCE_PILL: String = "RabbitMQ 3.x: migration source only"

    const val MIGRATION_SOURCE_DETAIL: String =
        "This broker is read only for Caerbannog. Topology changes and test publishing are off; use Migrate from 3.x."

    fun migrationSourceHeadline(user: String, version: String): String = "$user is connected to RabbitMQ $version: migration source only."
}

/**
 * M2-14 / M5-05: the notes of the edit panel for the TLS switch position [tls] and hostname verification [verifyHostName].
 * [hostNameNotVerified] is [ConnectionNotes.HOST_NAME_NOT_VERIFIED] only with TLS on AND verifyHostName off;
 * [notEncrypted] is [ConnectionNotes.NOT_ENCRYPTED] only with TLS off, otherwise null. One pure rule, so the BDD
 * steps and the screen cannot drift.
 */
data class EditPanelNotes(val hostNameNotVerified: String?, val notEncrypted: String?)

fun editPanelNotes(tls: Boolean, verifyHostName: Boolean = false): EditPanelNotes = EditPanelNotes(
    hostNameNotVerified = if (tls && !verifyHostName) ConnectionNotes.HOST_NAME_NOT_VERIFIED else null,
    notEncrypted = if (tls) null else ConnectionNotes.NOT_ENCRYPTED,
)
