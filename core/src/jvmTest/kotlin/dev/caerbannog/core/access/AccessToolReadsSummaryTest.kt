package dev.caerbannog.core.access

import dev.caerbannog.core.access.fakes.FakeAccessGateway
import dev.caerbannog.core.access.fakes.HostileValues
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * M10-08 part A step 2 (test developer): `AccessToolReads.summary` (brief "Tool contracts" 1 and "Shared states"; scenarios of `25_access_mcp.feature`).
 * Red until built (NotImplementedError). Fakes only. The calls are pinned through `FakeAccessGateway.requests`: the gateway has GET reads only, so "nothing else" means nothing else in that list.
 */
class AccessToolReadsSummaryTest {
    private suspend fun ToolRig.summary(user: String? = null, permissions: Boolean = false) = reads.summary(user, permissions)

    // ---------------------------------------------------------------- what it holds

    @Test
    fun `the summary names the user, the tags, the virtual hosts and the sign-in method`() = runTest {
        val rig = ToolRig()
        val s = rig.summary().ok()
        assertEquals("svc-orders", s.user)
        assertEquals(listOf("monitoring"), s.tags)
        assertFalse(s.tokenUser)
        assertEquals(setOf("/", "/orders"), s.virtualHosts.toSet())
        assertEquals(0, s.omittedVirtualHosts)
        assertFalse(s.signIn.tokenUser)
        assertEquals(SignInTexts.HONESTY_SHOWS, s.honesty, "it says it shows what RabbitMQ resolved, not the identity provider's setup")
        assertNull(s.permissions, "not asked for: absent")
        assertEquals(0, s.hidden)
    }

    @Test
    fun `without includePermissions no permission is requested at all`() = runTest {
        val rig = ToolRig { tags = listOf("administrator") }
        rig.summary(permissions = false).ok()
        assertEquals(listOf("whoami", "vhosts", "plugins"), rig.requests())
    }

    // ---------------------------------------------------------------- the plugin line: same table as SignInViewModel

    @Test
    fun `plugins is asked only for administrator or monitoring, otherwise unknown with no request`() = runTest {
        val rig = ToolRig { tags = listOf("management") }
        val s = rig.summary().ok()
        assertEquals(listOf("whoami", "vhosts"), rig.requests())
        assertEquals(OAuthPluginReading.Unknown, s.signIn.oauth2Plugin)
        assertEquals(SignInTexts.PLUGIN_UNKNOWN, s.signIn.note)
    }

    @Test
    fun `the plugin reading is true, false or unknown and never claims the broker uses it`() = runTest {
        val loaded = ToolRig { plugins = OAuthPlugin.Loaded }.summary().ok()
        assertEquals(OAuthPluginReading.Loaded, loaded.signIn.oauth2Plugin)
        assertEquals(SignInTexts.PLUGIN_LOADED, loaded.signIn.note)
        val notLoaded = ToolRig { plugins = OAuthPlugin.NotLoaded }.summary().ok()
        assertEquals(OAuthPluginReading.NotLoaded, notLoaded.signIn.oauth2Plugin)
        assertEquals(SignInTexts.PLUGIN_NOT_LOADED, notLoaded.signIn.note)
    }

    @Test
    fun `a node list that is incomplete or refused is unknown, never not loaded, and not a failure of the tool`() = runTest {
        for (failure in listOf(AccessResult.Unexpected("nodes without enabled_plugins"), AccessResult.NotAuthorised, AccessResult.NotFound)) {
            val s = ToolRig { pluginsFailure = failure }.summary().ok()
            assertEquals(OAuthPluginReading.Unknown, s.signIn.oauth2Plugin, "for $failure")
            assertEquals(SignInTexts.PLUGIN_UNKNOWN, s.signIn.note)
        }
    }

    @Test
    fun `a token user is named by the token statement`() = runTest {
        val rig = ToolRig { internalUser = false }
        val s = rig.summary().ok()
        assertTrue(s.tokenUser)
        assertTrue(s.signIn.tokenUser)
        assertEquals(SignInTexts.TOKEN_STATEMENT, s.signIn.statement)
        val internal = ToolRig().summary().ok()
        assertEquals(SignInTexts.INTERNAL_STATEMENT, internal.signIn.statement)
    }

    // ---------------------------------------------------------------- permissions

    @Test
    fun `an administrator reads the permissions of the connection user by default, labelled as read from the broker`() = runTest {
        val rig = ToolRig { tags = listOf("administrator"); user = "ops-admin"; setPermissions("ops-admin", "/orders", "", "^ex\\..*", ".*") }
        val p = assertIs<PermissionsPart.Readable>(rig.summary(permissions = true).ok().permissions)
        assertEquals("ops-admin", p.user)
        val row = p.rows.single()
        assertEquals("/orders", row.vhost)
        assertEquals("^ex\\..*", row.write.text)
        assertEquals(PatternReading.HasPattern("^ex\\..*"), row.write.reading)
        assertEquals(PatternReading.NoPermission, row.configure.reading, "the empty pattern is flagged, the flag is what the tool reads")
        assertEquals(0, p.omittedRows)
        assertTrue("permissions:ops-admin" in rig.requests())
    }

    @Test
    fun `an administrator reads the permissions of another user with exactly that one permission call`() = runTest {
        val rig = ToolRig { tags = listOf("administrator"); user = "ops-admin"; setPermissions("svc-orders", "/orders", ".*", "^ex\\..*", ".*"); setTopicPermissions("svc-orders", "/orders", "amq.topic", "^a\\..*", ".*") }
        val p = assertIs<PermissionsPart.Readable>(rig.summary(user = "svc-orders", permissions = true).ok().permissions)
        assertEquals("svc-orders", p.user)
        assertEquals(1, p.rows.size)
        assertEquals("amq.topic", p.topicRows.single().exchange)
        assertEquals(listOf("whoami", "vhosts", "plugins", "permissions:svc-orders"), rig.requests(), "the user list is never read")
    }

    @Test
    fun `a user without the administrator tag gets not readable and NO permission call`() = runTest {
        val rig = ToolRig { tags = listOf("monitoring") }
        val p = assertIs<PermissionsPart.NotReadable>(rig.summary(permissions = true).ok().permissions)
        assertEquals(AccessToolTexts.ONLY_ADMINISTRATOR, p.reason)
        assertTrue(rig.requests().none { it.startsWith("permissions") || it == "users" }, "asked: ${rig.requests()}")
    }

    @Test
    fun `asking for another user without the administrator tag is not readable and sends no permission call`() = runTest {
        val rig = ToolRig { tags = listOf("monitoring") }
        val p = assertIs<PermissionsPart.NotReadable>(rig.summary(user = "someone-else", permissions = true).ok().permissions)
        assertEquals(AccessToolTexts.ONLY_ADMINISTRATOR, p.reason)
        assertTrue(rig.requests().none { it.startsWith("permissions") })
    }

    @Test
    fun `a token user's own permissions come from the token and no permission is requested, even with the administrator tag`() = runTest {
        for (tags in listOf(listOf("monitoring"), listOf("administrator"))) {
            val rig = ToolRig { internalUser = false; this.tags = tags }
            val s = rig.summary(permissions = true).ok()
            val p = assertIs<PermissionsPart.NotReadable>(s.permissions, "tags $tags")
            assertEquals(AccessToolTexts.TOKEN_USER_PERMISSIONS, p.reason)
            assertTrue(rig.requests().none { it.startsWith("permissions") || it == "users" }, "asked: ${rig.requests()}")
        }
    }

    @Test
    fun `a token administrator asking about ANOTHER user reads it, a token monitoring user gets only-administrator without a call`() = runTest {
        val admin = ToolRig { internalUser = false; user = "ops-token"; tags = listOf("administrator"); setPermissions("svc-orders", "/orders", ".*", ".*", ".*") }
        val p = assertIs<PermissionsPart.Readable>(admin.summary(user = "svc-orders", permissions = true).ok().permissions)
        assertEquals("svc-orders", p.user)
        assertTrue("permissions:svc-orders" in admin.requests())
        val monitoring = ToolRig { internalUser = false; tags = listOf("monitoring") }
        val n = assertIs<PermissionsPart.NotReadable>(monitoring.summary(user = "svc-other", permissions = true).ok().permissions)
        assertEquals(AccessToolTexts.ONLY_ADMINISTRATOR, n.reason)
        assertTrue(monitoring.requests().none { it.startsWith("permissions") })
    }

    @Test
    fun `an unknown user answers 404 and is not readable with its own words, not an error`() = runTest {
        val rig = ToolRig { tags = listOf("administrator") }
        val p = assertIs<PermissionsPart.NotReadable>(rig.summary(user = "nobody", permissions = true).ok().permissions)
        assertEquals(AccessToolTexts.NO_SUCH_USER, p.reason)
    }

    @Test
    fun `a permission read that fails is a shared state, not a half summary`() = runTest {
        assertIs<AccessToolResult.Refused>(ToolRig { tags = listOf("administrator"); permissionsFailure = AccessResult.NotAuthorised }.summary(permissions = true))
        assertIs<AccessToolResult.Unreadable>(ToolRig { tags = listOf("administrator"); permissionsFailure = AccessResult.Unexpected("HTTP 500") }.summary(permissions = true))
    }

    // ---------------------------------------------------------------- caps

    @Test
    fun `virtual hosts are cut at 200 and the rest is counted`() = runTest {
        val rig = ToolRig { listedVhosts = (1..250).map { "/vh-$it" } }
        val s = rig.summary().ok()
        assertEquals(AccessToolLimits.MAX_SUMMARY_ROWS, s.virtualHosts.size)
        assertEquals(50, s.omittedVirtualHosts)
        val exact = ToolRig { listedVhosts = (1..200).map { "/vh-$it" } }.summary().ok()
        assertEquals(200, exact.virtualHosts.size)
        assertEquals(0, exact.omittedVirtualHosts)
    }

    @Test
    fun `rows and topic rows together are cut at 200, rows first, and the rest is counted`() = runTest {
        val rig = ToolRig {
            tags = listOf("administrator"); user = "ops-admin"
            repeat(150) { setPermissions("ops-admin", "/vh-$it", ".*", ".*", ".*") }
            repeat(100) { setTopicPermissions("ops-admin", "/vh-$it", "ex-$it", ".*", ".*") }
        }
        val p = assertIs<PermissionsPart.Readable>(rig.summary(permissions = true).ok().permissions)
        assertEquals(150, p.rows.size)
        assertEquals(50, p.topicRows.size)
        assertEquals(50, p.omittedRows)
        assertEquals(AccessToolLimits.MAX_SUMMARY_ROWS, p.rows.size + p.topicRows.size)
    }

    // ---------------------------------------------------------------- shared states

    @Test
    fun `a 3_x connection is not offered and nothing but the first call goes out`() = runTest {
        val rig = ToolRig { notOffered = true }
        assertIs<AccessToolResult.NotOffered>(rig.summary(permissions = true))
        assertTrue(rig.requests().size <= 1, "asked: ${rig.requests()}")
    }

    @Test
    fun `no management tag is not readable with the management tag reason, whether the broker says 401 or the tags are none of the three`() = runTest {
        assertIs<AccessToolResult.NoManagementTag>(ToolRig { hasManagementTag = false }.summary())
        val rig = ToolRig { tags = listOf("policymaker") }
        assertIs<AccessToolResult.NoManagementTag>(rig.summary())
        assertEquals(listOf("whoami"), rig.requests(), "the tags decided: nothing else is asked")
        assertIs<AccessToolResult.NoManagementTag>(ToolRig { tags = emptyList() }.summary())
    }

    @Test
    fun `a refused sign-in is refused and no other credential is tried`() = runTest {
        val rig = ToolRig { refusesSignIn = true }
        assertIs<AccessToolResult.Refused>(rig.summary())
        assertEquals(listOf("whoami"), rig.requests())
    }

    @Test
    fun `an unreachable or unreadable broker is unreadable`() = runTest {
        assertIs<AccessToolResult.Unreadable>(ToolRig { unreachable = true }.summary())
        assertIs<AccessToolResult.Unreadable>(ToolRig { whoamiFailure = AccessResult.Unexpected("HTTP 500 password=hunter2") }.summary())
        assertIs<AccessToolResult.Unreadable>(ToolRig { vhostsFailure = AccessResult.Unexpected("HTTP 500") }.summary())
    }

    // ---------------------------------------------------------------- input and secrets

    @Test
    fun `a user longer than 255 characters is rejected before any call`() = runTest {
        val rig = ToolRig { tags = listOf("administrator") }
        val r = rig.summary(user = "u".repeat(AccessLimits.MAX_NAME + 1), permissions = true)
        assertIs<AccessToolResult.BadInput>(r)
        assertEquals(emptyList(), rig.requests())
    }

    @Test
    fun `a name that looks like a secret is hidden whole, in the user, the tags and the virtual hosts, and no fragment survives`() = runTest {
        for (h in HostileValues.ALL) {
            val rig = ToolRig { user = h.value; tags = listOf("monitoring", h.value); listedVhosts = listOf("/", h.value) }
            val s = rig.summary().ok()
            assertEquals(SecretGuard.HIDDEN, s.user)
            assertTrue(s.tags.contains(SecretGuard.HIDDEN))
            assertTrue(s.virtualHosts.contains(SecretGuard.HIDDEN))
            assertFalse(s.toString().contains(h.fragment), "${h.value} leaked into $s")
        }
    }
}
