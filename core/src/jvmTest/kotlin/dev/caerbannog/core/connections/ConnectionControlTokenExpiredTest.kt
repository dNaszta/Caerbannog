package dev.caerbannog.core.connections

import dev.caerbannog.core.streams.RefreshInterval
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * M10-10 part 1 step 2 (test developer): the chip, the popup row and the panel line of the states that follow a refused or expired token, as drawn in
 * `docs/ux/Main.dc.html` section "Token expired and sign-in refused (M10-10)" (frames 1 to 4; owner approved the mockup 2026-12-03). The pure rule is
 * `connectionControlState` / `connectionPanelLine`; the Compose tests in `ui` pin that the screen draws it. D-C: Retry only, no new chip action.
 */
class ConnectionControlTokenExpiredTest {
    private val prod = ConnectionProfile(name = "prod-eu", host = "rabbit-prod.example.com", virtualHost = "/", username = "svc")
    private val plain = prod.copy(tls = false)
    private val unlocked = PermissionCheckStatus.Done(PermissionCheckResult.Checked(topologyUnlocked = true, publishingEnabled = true))

    private fun state(link: LinkState, profile: ConnectionProfile = prod) =
        connectionControlState(listOf(profile), CurrentConnection(profile.name, unlocked), link, RefreshInterval.Every5, null, 0)

    private val expired = LinkState.Failed("prod-eu", "Token expired")
    private val signInRefused = LinkState.Failed("prod-eu", "Sign-in refused")
    private val credentialsRefused = LinkState.Failed("prod-eu", "Credentials were refused")

    // ---- frame 1: Token expired ---------------------------------------------------------------------------

    @Test
    fun `Token expired chip is a red failed chip with the reason pill and no permission pill`() {
        val chip = state(expired).chip
        assertEquals(ChipState.Failed, chip.kind)
        assertTrue(chip.errorBorder)
        assertEquals("prod-eu", chip.text)
        assertEquals("Token expired", chip.reasonPill)
        assertNull(chip.pill, "nothing is held, the permission pill is not shown")
        assertEquals("Connection prod-eu, Token expired. Open connection menu", chip.accessibleLabel)
        assertEquals("Token expired", chip.tooltip)
    }

    @Test
    fun `Token expired popup row says Token expired with the sentence and offers Retry only`() {
        val row = state(expired).rows.single()
        assertEquals("Token expired", row.stateText, "no 'Failed:' prefix, as drawn")
        assertEquals(
            "The broker closed the connection because the token expired. Get a new token and update the password in the connection settings, then Retry.",
            row.detail,
        )
        assertEquals(RowAction.Retry, row.action, "D-C: Retry only, no new action")
        assertEquals(ChipIcon.KeyOff, row.icon, "frame 1: key_off")
        assertEquals(ChipIcon.KeyOff, state(expired).chip.icon)
        assertTrue(row.current)
    }

    @Test
    fun `Token expired panel line is Token expired`() {
        assertEquals("Token expired", connectionPanelLine(expired))
    }

    // ---- frame 2: not encrypted stays visible (D9a) -----------------------------------------------------------

    @Test
    fun `a plain profile with Token expired still says Not encrypted on the chip, in the label and in the row`() {
        val s = state(expired, plain)
        assertTrue(s.chip.notEncrypted)
        assertEquals("Token expired", s.chip.reasonPill)
        assertEquals("Connection prod-eu, Token expired, Not encrypted. Open connection menu", s.chip.accessibleLabel)
        assertTrue(s.rows.single().notEncrypted)
    }

    // ---- frame 3: Sign-in refused (fresh connect, token-shaped password) -----------------------------------------

    @Test
    fun `Sign-in refused chip and row carry the token hint, never Token expired`() {
        val s = state(signInRefused)
        assertEquals("Sign-in refused", s.chip.reasonPill)
        assertEquals(ChipIcon.Block, s.chip.icon, "frame 3: block")
        assertEquals(ChipIcon.Block, s.rows.single().icon)
        assertEquals("Connection prod-eu, Sign-in refused. Open connection menu", s.chip.accessibleLabel)
        val row = s.rows.single()
        assertEquals("Sign-in refused", row.stateText)
        assertEquals(
            "The token may have expired or be wrong. Check the token saved as this connection's password in the connection settings.",
            row.detail,
        )
        assertEquals(RowAction.Retry, row.action)
        assertFalse(listOfNotNull(s.chip.reasonPill, s.chip.tooltip, s.chip.accessibleLabel, row.stateText, row.detail).any { it.contains("Token expired") })
        assertEquals("Failed: Sign-in refused", connectionPanelLine(signInRefused))
    }

    // ---- frame 4: Credentials were refused (existing text, no mention of a token) ----------------------------------

    @Test
    fun `Credentials were refused says so on the chip and the row, with no detail and no mention of a token`() {
        val s = state(credentialsRefused)
        assertEquals("Credentials were refused", s.chip.reasonPill)
        assertEquals(ChipIcon.Error, s.chip.icon, "frame 4: the existing error icon")
        assertEquals(ChipIcon.Error, s.rows.single().icon)
        assertEquals("Connection prod-eu, Credentials were refused. Open connection menu", s.chip.accessibleLabel)
        val row = s.rows.single()
        assertEquals("Failed: Credentials were refused", row.stateText)
        assertNull(row.detail, "no token sentence for a password")
        assertEquals(RowAction.Retry, row.action)
        assertEquals("Failed: Credentials were refused", connectionPanelLine(credentialsRefused))
        val all = listOfNotNull(s.chip.reasonPill, s.chip.tooltip, s.chip.accessibleLabel, row.stateText, row.detail, connectionPanelLine(credentialsRefused))
        assertFalse(all.any { it.contains("token", ignoreCase = true) }, "no token wording for a refused password: $all")
    }

    // ---- everything else is unchanged ---------------------------------------------------------------------------

    @Test
    fun `other states keep their chip and row as today, no reason pill and no detail`() {
        listOf<LinkState>(
            LinkState.Connected("prod-eu"),
            LinkState.Connecting("prod-eu"),
            LinkState.Disconnected("prod-eu"),
            LinkState.Failed("prod-eu", "Connection lost"),
            LinkState.Failed("prod-eu", "The broker could not be reached"),
            LinkState.Failed("prod-eu", "No password is stored"),
        ).forEach { link ->
            val s = state(link)
            assertNull(s.chip.reasonPill, "reason pill for $link")
            assertNull(s.rows.single().detail, "detail for $link")
        }
        assertEquals("Failed: Connection lost", state(LinkState.Failed("prod-eu", "Connection lost")).rows.single().stateText)
        assertEquals(null, connectionPanelLine(LinkState.Connected("prod-eu")))
        assertEquals(null, connectionPanelLine(LinkState.Connecting("prod-eu")))
        assertEquals(null, connectionPanelLine(LinkState.Disconnected("prod-eu")))
        assertEquals("Failed: Connection lost", connectionPanelLine(LinkState.Failed("prod-eu", "Connection lost")))
    }

    @Test
    fun `the refresh section is off while the token is expired`() {
        val refresh = state(expired).refresh
        assertFalse(refresh.enabled)
        assertEquals("Connect to refresh", refresh.note)
    }

    @Test
    fun `a token is never shown whatever the reason text is`() {
        val token = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJkZW1vLXVzZXIifQ.c2lnbmF0dXJlLW5vdC1yZWFs"
        listOf(expired, signInRefused, credentialsRefused).forEach { link ->
            val s = state(link)
            val all = listOfNotNull(s.chip.reasonPill, s.chip.tooltip, s.chip.accessibleLabel, s.chip.text, s.rows.single().stateText, s.rows.single().detail, connectionPanelLine(link))
            assertFalse(all.any { it.contains(token) || it.contains("eyJ") }, "token shape in $all")
        }
    }
}
