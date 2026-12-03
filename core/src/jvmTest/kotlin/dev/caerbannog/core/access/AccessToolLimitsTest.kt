package dev.caerbannog.core.access

import dev.caerbannog.core.access.fakes.HostileValues
import dev.caerbannog.core.streams.StreamClientsTexts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * M10-08 step 2 (test developer): the limits and the fixed words of the three Access tools (brief "Tool contracts", "Q-08-1 decided: default 100, maximum 500").
 * Red until `AccessToolLimits.clampLimit` and `AccessTagRules` are built (NotImplementedError).
 */
class AccessToolLimitsTest {
    @Test
    fun `the constants are the decided ones`() {
        assertEquals(100, AccessToolLimits.DEFAULT_LIMIT, "owner decision 2026-12-02")
        assertEquals(500, AccessToolLimits.MAX_LIMIT)
        assertEquals(100_000, AccessToolLimits.MAX_OUTPUT_CHARS)
        assertEquals(200, AccessToolLimits.MAX_SUMMARY_ROWS)
        assertEquals(200, AccessToolLimits.MAX_PROFILE_ECHO)
        assertEquals(500, ClientsLimits.PAGE_SIZE, "a limit above the broker's page size would not make the read bigger")
    }

    @Test
    fun `the limit is clamped, never an error`() {
        assertEquals(AccessToolLimits.DEFAULT_LIMIT, AccessToolLimits.clampLimit(null))
        assertEquals(1, AccessToolLimits.clampLimit(0))
        assertEquals(1, AccessToolLimits.clampLimit(-7))
        assertEquals(1, AccessToolLimits.clampLimit(Int.MIN_VALUE))
        assertEquals(1, AccessToolLimits.clampLimit(1))
        assertEquals(37, AccessToolLimits.clampLimit(37))
        assertEquals(AccessToolLimits.MAX_LIMIT, AccessToolLimits.clampLimit(AccessToolLimits.MAX_LIMIT))
        assertEquals(AccessToolLimits.MAX_LIMIT, AccessToolLimits.clampLimit(AccessToolLimits.MAX_LIMIT + 1))
        assertEquals(AccessToolLimits.MAX_LIMIT, AccessToolLimits.clampLimit(9999))
        assertEquals(AccessToolLimits.MAX_LIMIT, AccessToolLimits.clampLimit(Int.MAX_VALUE))
    }

    @Test
    fun `the fixed words are the ones of the brief and the screen`() {
        assertEquals("The Access view is not offered on a RabbitMQ 3.x connection (migration source only).", AccessToolTexts.NOT_OFFERED)
        assertEquals("The broker could not be read.", AccessToolTexts.UNREADABLE)
        assertEquals("Only an administrator can read permissions.", AccessToolTexts.ONLY_ADMINISTRATOR)
        assertEquals("Token user: permissions come from the token.", AccessToolTexts.TOKEN_USER_PERMISSIONS)
        assertEquals("The broker has no such user.", AccessToolTexts.NO_SUCH_USER)
        assertEquals("Prediction from the patterns above; the broker decides. Check sends nothing to the broker.", AccessToolTexts.CHECK_NOTE)
        assertEquals("Give either 'queue' or 'stream', not both.", AccessToolTexts.QUEUE_AND_STREAM)
        assertEquals("Unknown action 'purge'. Allowed: publish, read, configure.", AccessToolTexts.unknownAction("purge"))
        assertEquals("own connections only", AccessToolTexts.OWN_CONNECTIONS)
        assertEquals("all connections", AccessToolTexts.ALL_CONNECTIONS)
        assertEquals("The management tag is needed.", SecretGuard.REASON_NO_MANAGEMENT_TAG)
        assertEquals("The broker refused the sign-in.", SecretGuard.REASON_REFUSED)
        assertEquals("Showing only your own connections. The monitoring tag shows all.", StreamClientsTexts.OWN_CONNECTIONS_NOTICE)
    }

    @Test
    fun `a profile name in the not found text is cut to 200 characters`() {
        assertEquals("Profile 'prod' not found", AccessToolTexts.profileNotFound("prod"))
        val long = "x".repeat(5_000)
        val text = AccessToolTexts.profileNotFound(long)
        assertTrue(text.length < 300, "the agent's own input is echoed with a bound: ${text.length} characters")
        assertFalse(text.contains("x".repeat(201)))
    }

    @Test
    fun `a secret-shaped profile name is hidden whole, redacted before it is cut (M10-08c)`() {
        assertEquals("Profile 'hidden' not found", AccessToolTexts.profileNotFound(HostileValues.JWT.value))
        val straddling = AccessToolTexts.profileNotFound("x".repeat(195) + HostileValues.JWT.value)
        assertEquals("Profile 'hidden' not found", straddling, "the JWT starts at 195; cutting first would leave a piece of it")
        assertFalse(straddling.contains("eyJ"))
    }

    @Test
    fun `the read note says how many connections the counts cover`() {
        assertEquals("counts cover the first 50000 connections", AccessToolTexts.readNote(50_000))
    }
}
