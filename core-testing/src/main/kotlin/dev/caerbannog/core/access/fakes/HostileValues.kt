package dev.caerbannog.core.access.fakes

/**
 * M10-06: values a client can put in its own connection name or client properties that must never reach a screen, a copy, a log or an MCP answer (spike M10-00 S-N: the broker
 * returns them verbatim). Made up, none is a real token. Each pairs the value with a [Hostile.fragment] that must appear nowhere once the value is hidden.
 */
object HostileValues {
    class Hostile(val value: String, val fragment: String)

    val JWT = Hostile("eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ4In0.c2ln", "eyJzdWIiOiJ4In0")
    val BEARER = Hostile("Bearer abcdef0123456789", "abcdef0123456789")
    val URI_WITH_CREDENTIALS = Hostile("amqps://svc:hunter2@broker.internal:5671", "hunter2")
    val TOKEN_ASSIGNMENT = Hostile("token=abc123def456", "abc123def456")

    val ALL: List<Hostile> = listOf(JWT, BEARER, URI_WITH_CREDENTIALS, TOKEN_ASSIGNMENT)

    /** A held password that is a JWT, and a part of it (long enough to be a window of the guard, 7 or more characters) that a client property may carry. */
    const val HELD_JWT: String = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJoZWxkLXVzZXIifQ.aGVsZC1zaWduYXR1cmUtcGFydA"
    const val HELD_JWT_PART: String = "aGVsZC1zaWduYXR1cmUtcGFydA"
}
