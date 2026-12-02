package dev.caerbannog.core.access

import dev.caerbannog.core.access.fakes.HostileValues
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * M10-08 part A step 2 (test developer): `AccessToolReads.check` (brief "Tool contracts" 2; scenarios of `25_access_mcp.feature`). Red until built (NotImplementedError).
 * The answer is the matcher's, unchanged; what the tool adds is the validation BEFORE any call, the permission read rules, and the redaction of the echoed input.
 */
class AccessToolReadsCheckTest {
    /** The default world of this file: the connection user is an administrator and "svc-orders" has write `^ex\..*` on "/orders". */
    private fun admin(extra: dev.caerbannog.core.access.fakes.FakeAccessGateway.() -> Unit = {}) = ToolRig {
        user = "ops-admin"; tags = listOf("administrator")
        setPermissions("svc-orders", "/orders", ".*", "^ex\\..*", "^q\\..*")
        extra()
    }

    private fun request(action: String? = "publish", vhost: String = "/orders", name: String? = "ex.orders", routingKey: String? = null, user: String? = "svc-orders") =
        CheckRequest(action, vhost, name, routingKey, user)

    // ---------------------------------------------------------------- answers

    @Test
    fun `publish to a matching exchange would match, with the pattern and the name it was applied to`() = runTest {
        val rig = admin()
        val r = rig.reads.check(request()).ok()
        assertEquals("svc-orders", r.user)
        assertEquals("/orders", r.vhost)
        assertEquals("publish", r.action)
        val answer = assertIs<AccessAnswer.WouldMatch>(r.answered())
        assertEquals(listOf(Hit(PatternKind.Write, DisplayPattern("^ex\\..*"), null, "ex.orders")), answer.hits)
        assertEquals(listOf("whoami", "permissions:svc-orders"), rig.requests(), "nothing else is sent: no publish, no read, no user list, no vhosts")
    }

    @Test
    fun `read and configure use the read and the configure pattern`() = runTest {
        val rig = admin()
        val read = assertIs<AccessAnswer.WouldMatch>(rig.reads.check(request(action = "read", name = "q.orders")).ok().answered())
        assertEquals(PatternKind.Read, read.hits.single().kind)
        val configure = assertIs<AccessAnswer.WouldMatch>(rig.reads.check(request(action = "configure", name = "anything")).ok().answered())
        assertEquals(PatternKind.Configure, configure.hits.single().kind)
    }

    @Test
    fun `a name the pattern does not match is no match, naming the deciding cell`() = runTest {
        val answer = assertIs<AccessAnswer.NoMatch>(admin().reads.check(request(name = "other.orders")).ok().answered())
        assertEquals(PatternKind.Write, answer.deciding.kind)
        assertEquals("other.orders", answer.deciding.checked)
        assertFalse(answer.noRowForVhost)
    }

    @Test
    fun `a virtual host without a row is no match with the no row flag`() = runTest {
        val answer = assertIs<AccessAnswer.NoMatch>(admin().reads.check(request(vhost = "/missing")).ok().answered())
        assertTrue(answer.noRowForVhost)
    }

    @Test
    fun `the empty pattern is reported by its flag and a real pattern spelled no permission is not flagged`() = runTest {
        val empty = ToolRig { user = "ops-admin"; tags = listOf("administrator"); setPermissions("svc-orders", "/orders", ".*", "", ".*") }
        val none = assertIs<AccessAnswer.NoMatch>(empty.reads.check(request()).ok().answered())
        assertTrue(none.deciding.pattern.noPermission, "the empty pattern is no permission")
        val spelled = ToolRig { user = "ops-admin"; tags = listOf("administrator"); setPermissions("svc-orders", "/orders", ".*", "no permission", ".*") }
        val match = assertIs<AccessAnswer.WouldMatch>(spelled.reads.check(request(name = "no permission")).ok().answered())
        val hit = match.hits.single()
        assertEquals("no permission", hit.pattern.text)
        assertFalse(hit.pattern.noPermission, "a pattern that is spelled like the words is a pattern; only the flag tells")
    }

    @Test
    fun `a pattern the guard hid is unreadable, never a regular expression`() = runTest {
        val rig = ToolRig { user = "ops-admin"; tags = listOf("administrator"); setPermissions("svc-orders", "/orders", ".*", HostileValues.JWT.value, ".*") }
        val answer = assertIs<AccessAnswer.UnreadablePattern>(rig.reads.check(request()).ok().answered())
        assertEquals(PatternKind.Write, answer.kind)
    }

    // ---------------------------------------------------------------- who is asked, and what is read

    @Test
    fun `the user defaults to the connection user`() = runTest {
        val rig = ToolRig { user = "svc-orders"; tags = listOf("administrator"); setPermissions("svc-orders", "/orders", ".*", "^ex\\..*", ".*") }
        val r = rig.reads.check(request(user = null)).ok()
        assertEquals("svc-orders", r.user)
        assertIs<AccessAnswer.WouldMatch>(r.answered())
        assertEquals(listOf("whoami", "permissions:svc-orders"), rig.requests())
    }

    @Test
    fun `without the administrator tag the permissions are not readable and no permission call goes out`() = runTest {
        val rig = ToolRig { tags = listOf("monitoring") }
        assertEquals(CheckOutcome.NotReadable(ToolPermissionsUnavailable.Locked), rig.reads.check(request()).ok().outcome)
        assertEquals(listOf("whoami"), rig.requests())
    }

    @Test
    fun `a token user is not readable as token user and no permission call goes out`() = runTest {
        val rig = ToolRig { internalUser = false; tags = listOf("monitoring") }
        assertEquals(CheckOutcome.NotReadable(ToolPermissionsUnavailable.TokenUser), rig.reads.check(request(user = null)).ok().outcome)
        assertEquals(listOf("whoami"), rig.requests())
    }

    @Test
    fun `a user the broker does not know is no such user, never not loaded`() = runTest {
        assertEquals(CheckOutcome.NotReadable(ToolPermissionsUnavailable.NoSuchUser), admin().reads.check(request(user = "nobody")).ok().outcome)
    }

    @Test
    fun `a token administrator asking about ANOTHER user reads that user's permissions`() = runTest {
        val rig = ToolRig { internalUser = false; user = "ops-token"; tags = listOf("administrator"); setPermissions("svc-orders", "/orders", ".*", "^ex\\..*", ".*") }
        assertIs<AccessAnswer.WouldMatch>(rig.reads.check(request(user = "svc-orders")).ok().answered())
        assertEquals(listOf("whoami", "permissions:svc-orders"), rig.requests())
        val own = ToolRig { internalUser = false; user = "ops-token"; tags = listOf("administrator") }
        assertEquals(CheckOutcome.NotReadable(ToolPermissionsUnavailable.TokenUser), own.reads.check(request(user = "ops-token")).ok().outcome)
        assertEquals(listOf("whoami"), own.requests(), "its own name: no call")
    }

    @Test
    fun `a token user without the administrator tag asking about another user gets only-administrator and no call`() = runTest {
        val rig = ToolRig { internalUser = false; tags = listOf("monitoring") }
        assertEquals(CheckOutcome.NotReadable(ToolPermissionsUnavailable.Locked), rig.reads.check(request(user = "svc-other")).ok().outcome)
        assertEquals(listOf("whoami"), rig.requests())
    }

    // ---------------------------------------------------------------- validation BEFORE any call

    @Test
    fun `an unknown action is bad input with the allowed actions and nothing was sent`() = runTest {
        for (asked in listOf("purge", "bind", "delete", "", "publish read", null)) {
            val rig = admin()
            val r = rig.reads.check(request(action = asked))
            val bad = assertIs<AccessToolResult.BadInput>(r, "for action $asked")
            assertEquals(AccessToolTexts.unknownAction(asked), bad.text)
            assertTrue(bad.text.contains("publish, read, configure"))
            assertEquals(emptyList(), rig.requests(), "for action $asked")
        }
    }

    @Test
    fun `an action that looks like a secret is not echoed`() = runTest {
        for (h in HostileValues.ALL) {
            val rig = admin()
            val bad = assertIs<AccessToolResult.BadInput>(rig.reads.check(request(action = h.value)))
            assertFalse(bad.text.contains(h.fragment), "the agent's own input is echoed through the guard: ${bad.text}")
            assertEquals(emptyList(), rig.requests())
        }
    }

    @Test
    fun `a name, a routing key, a virtual host or a user over 255 characters is bad input and nothing was sent`() = runTest {
        val long = "n".repeat(AccessLimits.MAX_NAME + 1)
        for (bad in listOf(request(name = long), request(routingKey = long), request(vhost = long), request(user = long))) {
            val rig = admin()
            assertIs<AccessToolResult.BadInput>(rig.reads.check(bad))
            assertEquals(emptyList(), rig.requests())
        }
        val edge = "n".repeat(AccessLimits.MAX_NAME)
        assertIs<AccessToolResult.Ok<CheckResult>>(admin().reads.check(request(name = edge, routingKey = edge)), "exactly 255 is allowed")
    }

    @Test
    fun `an empty name is allowed for publish only, meaning the default exchange`() = runTest {
        assertIs<AccessToolResult.Ok<CheckResult>>(admin().reads.check(request(action = "publish", name = "")))
        assertIs<AccessToolResult.Ok<CheckResult>>(admin().reads.check(request(action = "publish", name = null)))
        for (action in listOf("read", "configure")) {
            for (name in listOf("", null)) {
                val rig = admin()
                assertIs<AccessToolResult.BadInput>(rig.reads.check(request(action = action, name = name)), "$action with name $name")
                assertEquals(emptyList(), rig.requests())
            }
        }
    }

    // ---------------------------------------------------------------- redaction of the echoed input, matching on the real input

    @Test
    fun `the echoed name and routing key pass the guard but the match is made on the real name`() = runTest {
        for (h in HostileValues.ALL) {
            val rig = ToolRig { user = "ops-admin"; tags = listOf("administrator"); setPermissions("svc-orders", "/orders", ".*", ".*", ".*") }
            val r = rig.reads.check(request(name = h.value, routingKey = h.value)).ok()
            val answer = assertIs<AccessAnswer.WouldMatch>(r.answered())
            assertTrue(answer.hits.all { it.checked == SecretGuard.HIDDEN }, "checked echoes the input through the guard: ${answer.hits}")
            assertFalse(r.toString().contains(h.fragment), "${h.value} leaked into $r")
        }
    }

    @Test
    fun `a user that looks like a secret is hidden in the result`() = runTest {
        val r = admin().reads.check(request(user = HostileValues.JWT.value)).ok()
        assertEquals(SecretGuard.HIDDEN, r.user)
        assertFalse(r.toString().contains(HostileValues.JWT.fragment))
    }

    // ---------------------------------------------------------------- shared states

    @Test
    fun `the shared states are decided as for the summary`() = runTest {
        val threeX = ToolRig { notOffered = true }
        assertIs<AccessToolResult.NotOffered>(threeX.reads.check(request()))
        assertTrue(threeX.requests().size <= 1)
        assertIs<AccessToolResult.NoManagementTag>(ToolRig { hasManagementTag = false }.reads.check(request()))
        assertIs<AccessToolResult.NoManagementTag>(ToolRig { tags = listOf("policymaker") }.reads.check(request()))
        assertIs<AccessToolResult.Refused>(ToolRig { refusesSignIn = true }.reads.check(request()))
        assertIs<AccessToolResult.Refused>(admin { permissionsFailure = AccessResult.NotAuthorised }.reads.check(request()))
        assertIs<AccessToolResult.Unreadable>(ToolRig { unreachable = true }.reads.check(request()))
        assertIs<AccessToolResult.Unreadable>(admin { permissionsFailure = AccessResult.Unexpected("HTTP 500 hunter2") }.reads.check(request()))
        assertIs<AccessToolResult.Unreadable>(ToolRig { whoamiFailure = AccessResult.Unexpected("HTTP 500") }.reads.check(request()))
    }
}
