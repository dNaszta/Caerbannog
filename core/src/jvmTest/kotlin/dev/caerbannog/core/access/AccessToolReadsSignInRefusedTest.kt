package dev.caerbannog.core.access

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertIs

/**
 * M10-10 part 2 step 2b, p2-3 (brief (d)): a headless call has no history and must not claim expiry. `AccessResult.SignInRefused` AND `AccessResult.TokenExpired` both map to
 * `AccessToolResult.Refused` (the tool says "the broker refused the sign-in", `SecretGuard.REASON_REFUSED`), no longer to `Unreadable`. No new field, no new tool.
 * Every other shared state keeps its mapping.
 */
class AccessToolReadsSignInRefusedTest {
    private val check = CheckRequest("publish", "/orders", "ex.orders", null, "svc-orders")
    private val queueClients = ClientsRequest(null, "orders", null, "/orders", null)
    private val streamClients = ClientsRequest(null, null, "events", "/orders", null)

    @Test
    fun `asToolState maps SignInRefused and TokenExpired to Refused`() {
        assertIs<AccessToolResult.Refused>(AccessResult.SignInRefused.asToolState())
        assertIs<AccessToolResult.Refused>(AccessResult.TokenExpired.asToolState())
    }

    @Test
    fun `asToolState keeps the other mappings`() {
        assertIs<AccessToolResult.NotOffered>(AccessResult.NotOffered.asToolState())
        assertIs<AccessToolResult.NoManagementTag>(AccessResult.NoManagementTag.asToolState())
        assertIs<AccessToolResult.Refused>(AccessResult.NotAuthorised.asToolState())
        assertIs<AccessToolResult.Unreadable>(AccessResult.Unreachable.asToolState())
        assertIs<AccessToolResult.Unreadable>(AccessResult.NotFound.asToolState())
        assertIs<AccessToolResult.Unreadable>(AccessResult.Unexpected("HTTP 500").asToolState())
    }

    @Test
    fun `every tool read says Refused when the broker refuses the sign-in mid-call`() = runTest {
        val rig = ToolRig { signInRefused = true }
        assertIs<AccessToolResult.Refused>(rig.reads.summary(null, false))
        assertIs<AccessToolResult.Refused>(rig.reads.check(check))
        assertIs<AccessToolResult.Refused>(rig.reads.clients(ClientsRequest("svc", null, null, "/orders", null)))
        assertIs<AccessToolResult.Refused>(rig.reads.clients(queueClients))
        assertIs<AccessToolResult.Refused>(rig.reads.clients(streamClients))
    }

    @Test
    fun `every tool read also says Refused for a gateway that reports TokenExpired, never Unreadable`() = runTest {
        val rig = ToolRig { tokenExpired = true }
        assertIs<AccessToolResult.Refused>(rig.reads.summary(null, false))
        assertIs<AccessToolResult.Refused>(rig.reads.check(check))
        assertIs<AccessToolResult.Refused>(rig.reads.clients(queueClients))
    }

    @Test
    fun `the refused tool state carries no token claim and no body`() = runTest {
        val state = ToolRig { signInRefused = true }.reads.summary(null, false)
        assertIs<AccessToolResult.Refused>(state)
        assertFalse(state.toString().contains("expire", ignoreCase = true), state.toString())
        assertFalse(state.toString().contains("Not_Authorized"), state.toString())
    }
}
