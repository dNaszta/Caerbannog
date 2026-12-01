package dev.caerbannog.core.access

import dev.caerbannog.core.connections.ConnectionFailureReason
import dev.caerbannog.core.connections.ConnectionNotes
import dev.caerbannog.core.streams.RefreshInterval
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * M10-05 step 2 (test developer): the Sign-in view model (brief docs/tasks/M10-05-sign-in-method-oauth2.md "Scope" 2 and 3, "Unit tests"; spec "Access view (M10)";
 * spike M10-00 outcome B). Virtual time, fakes only. Contract: [SignInHarness]. Red until the view model is built (today a stub that reads nothing).
 */
class SignInViewModelTest {

    // ---------------------------------------------------------------- the order and the tag rule of the reads

    @Test
    fun `a monitoring user is asked for whoami, then the virtual hosts, then the plugins, in that order and nothing else`() = runTest {
        val s = SignInHarness(this)
        s.tokenUser("jdoe", "monitoring")
        s.open()
        assertEquals(listOf("whoami", "vhosts", "plugins"), s.requests())
    }

    @Test
    fun `an administrator is asked for the plugins too, and never for users or permissions`() = runTest {
        val s = SignInHarness(this)
        s.open()
        assertEquals(listOf("whoami", "vhosts", "plugins"), s.requests())
        assertTrue(s.requests().none { it == "users" || it.startsWith("permissions:") }, "the Sign-in tab reads no users and no permissions: ${s.requests()}")
    }

    @Test
    fun `a management user or an untagged user sends no node request at all and the line says it could not be told for want of a tag`() = runTest {
        for (tags in listOf(arrayOf("management"), arrayOf("policymaker", "management"), emptyArray())) {
            val s = SignInHarness(this)
            s.tokenUser("jdoe", *tags)
            s.open()
            assertEquals(listOf("whoami", "vhosts"), s.requests(), "tags ${tags.toList()}")
            assertIs<SignInScreen.Loaded>(s.state.screen)
            assertEquals(PluginLine.CannotTell(PluginUnknown.NoTag), s.state.plugin, "tags ${tags.toList()}")
            assertEquals(SignInTexts.PLUGIN_UNKNOWN, s.state.pluginText)
        }
    }

    @Test
    fun `the plugin line follows the answer of the broker`() = runTest {
        val loaded = SignInHarness(this)
        loaded.access.plugins = OAuthPlugin.Loaded
        loaded.open()
        assertEquals(PluginLine.Loaded, loaded.state.plugin)
        assertEquals(SignInTexts.PLUGIN_LOADED, loaded.state.pluginText)
        val missing = SignInHarness(this)
        missing.open()
        assertEquals(PluginLine.NotLoaded, missing.state.plugin)
        assertEquals(SignInTexts.PLUGIN_NOT_LOADED, missing.state.pluginText)
    }

    @Test
    fun `a node answer that is partial reads as could not be told and never as a missing plugin`() = runTest {
        val s = SignInHarness(this)
        s.access.pluginsFailure = AccessResult.Unexpected("nodes without enabled_plugins")
        s.open()
        assertEquals(PluginLine.CannotTell(PluginUnknown.Starting), s.state.plugin)
        assertEquals(SignInTexts.PLUGIN_UNKNOWN, s.state.pluginText)
        assertFalse(s.state.toDisplayText().contains(SignInTexts.PLUGIN_NOT_LOADED))
        assertIs<SignInScreen.Loaded>(s.state.screen)
        assertNull(s.state.readErrorBanner, "an unreadable node list is not a read error of the tab")
        assertNull(s.state.refusalBanner)
    }

    // ---------------------------------------------------------------- a 401 on the node list is not a sign-in refusal (brief scope 2)

    @Test
    fun `a 401 or 403 on the node list is could not be told, with no refusal banner and no failed screen`() = runTest {
        for (answer in listOf(AccessResult.NotAuthorised, AccessResult.NoManagementTag)) {
            val s = SignInHarness(this)
            s.tokenUser("jdoe", "monitoring")
            s.access.pluginsFailure = answer
            s.open()
            assertIs<SignInScreen.Loaded>(s.state.screen, "answer $answer")
            assertEquals(PluginLine.CannotTell(PluginUnknown.NotReadable), s.state.plugin, "answer $answer")
            assertNull(s.state.refusalBanner, "answer $answer")
            assertNull(s.state.readErrorBanner, "answer $answer")
            assertNull(s.state.connectionBanner, "answer $answer")
            assertFalse(s.state.stale, "answer $answer")
            assertEquals(SignInTexts.TOKEN_STATEMENT, s.state.statement, "the user was read fine, so the token statement stays")
            assertEquals("jdoe", s.state.user)
        }
    }

    @Test
    fun `a 401 on the node list at a refresh keeps the tab fresh, with no stale mark`() = runTest {
        val s = SignInHarness(this, refresh = RefreshInterval.Every5)
        s.access.plugins = OAuthPlugin.Loaded
        s.open()
        s.access.pluginsFailure = AccessResult.NotAuthorised
        s.pass(5)
        assertEquals(PluginLine.CannotTell(PluginUnknown.NotReadable), s.state.plugin)
        assertFalse(s.state.stale)
        assertNull(s.state.refusalBanner)
        assertNull(s.state.action)
    }

    // ---------------------------------------------------------------- what the state holds

    @Test
    fun `a token user gets the statement, the explanation, the label, the permissions note and what the broker lists`() = runTest {
        val s = SignInHarness(this)
        s.tokenUser("jdoe", "monitoring")
        s.access.listedVhosts = listOf("/orders")
        s.access.plugins = OAuthPlugin.Loaded
        s.open()
        assertIs<SignInScreen.Loaded>(s.state.screen)
        assertEquals(SignInTexts.TOKEN_STATEMENT, s.state.statement)
        assertEquals(SignInTexts.TOKEN_EXPLANATION, s.state.tokenExplanation)
        assertEquals(SignInTexts.RESOLVED_LABEL, s.state.resolvedLabel)
        assertEquals(SignInTexts.PERMISSIONS_NOTE, s.state.permissionsNote)
        assertEquals("jdoe", s.state.user)
        assertEquals(listOf("monitoring"), s.state.tags)
        assertEquals(listOf(VhostRowView("/orders", AccessTexts.CONNECTION_VHOST_NOTE)), s.state.vhosts)
        assertEquals(VhostsStatus.Listed, s.state.vhostsStatus)
        assertEquals(SignInTexts.HONESTY_SHOWS + " " + SignInTexts.HONESTY_NOT_SHOWN, s.state.honesty)
        assertNull(s.state.message)
    }

    @Test
    fun `an internal user gets the internal statement and none of the token texts`() = runTest {
        val s = SignInHarness(this)
        s.access.plugins = OAuthPlugin.Loaded
        s.open()
        assertEquals(SignInTexts.INTERNAL_STATEMENT, s.state.statement)
        assertNull(s.state.tokenExplanation)
        assertNull(s.state.permissionsNote)
        assertNull(s.state.resolvedLabel)
        assertFalse(s.state.toDisplayText().contains("token"), "an internal user's tab never mentions a token except in the plugin name: ${s.state.toDisplayText()}")
    }

    @Test
    fun `the virtual hosts come in the order of Who am I, the connection's own first then the others alphabetical`() = runTest {
        val s = SignInHarness(this)
        s.access.listedVhosts = listOf("/billing", "/", "/Zeta", "/orders", "/alpha")
        s.open()
        assertEquals(listOf("/orders", "/", "/alpha", "/billing", "/Zeta"), s.state.vhosts.map { it.name })
        assertEquals(AccessTexts.CONNECTION_VHOST_NOTE, s.state.vhosts.first().note)
    }

    @Test
    fun `an empty and an unreadable virtual host list keep the user and the plugin line`() = runTest {
        val empty = SignInHarness(this)
        empty.access.listedVhosts = emptyList()
        empty.open()
        assertEquals(VhostsStatus.Empty, empty.state.vhostsStatus)
        assertEquals(AccessTexts.NO_VHOSTS, empty.state.vhostsMessage)
        val broken = SignInHarness(this)
        broken.access.vhostsFailure = AccessResult.Unexpected("HTTP 500")
        broken.open()
        assertEquals(VhostsStatus.Unreadable, broken.state.vhostsStatus)
        assertEquals("HTTP 500", broken.state.vhostsReason)
        assertEquals("ops-admin", broken.state.user)
        assertEquals(PluginLine.NotLoaded, broken.state.plugin)
        assertEquals(AccessTexts.RETRY, broken.state.action)
    }

    @Test
    fun `the held password that is a window of a name is hidden by the guard`() = runTest {
        val s = SignInHarness(this)
        s.access.heldSecret = "S3cret-PW-4711-xyz"
        s.access.user = "u-S3cret-PW-4711-xyz"
        s.open()
        assertEquals(SecretGuard.HIDDEN, s.state.user)
        assertFalse(s.state.toDisplayText().contains("S3cret-PW"))
    }

    // ---------------------------------------------------------------- states before and during the read

    @Test
    fun `before any connection the tab says Not connected and nothing is called`() = runTest {
        val s = SignInHarness(this)
        s.vm.setShown(true)
        s.settle()
        assertIs<SignInScreen.NotConnected>(s.state.screen)
        assertEquals(AccessTexts.NOT_CONNECTED, s.state.message)
        assertEquals(emptyList(), s.requests())
    }

    @Test
    fun `a read that is still running shows loading with the honesty sentence, never a blank page`() = runTest {
        val s = SignInHarness(this)
        val gate = s.access.holdNext("whoami")
        s.open()
        assertIs<SignInScreen.Loading>(s.state.screen)
        assertEquals(SignInTexts.LOADING, s.state.message)
        assertEquals(SignInTexts.HONESTY_SHOWS + " " + SignInTexts.HONESTY_NOT_SHOWN, s.state.honesty)
        assertNull(s.state.statement)
        gate.release()
        s.settle()
        assertIs<SignInScreen.Loaded>(s.state.screen)
    }

    @Test
    fun `the plugin line is read after whoami and the virtual hosts, never before`() = runTest {
        val s = SignInHarness(this)
        val gate = s.access.holdNext("whoami")
        s.open()
        assertEquals(listOf("whoami"), s.requests(), "plugins are asked only after whoami has said which tags the user has")
        gate.release()
        s.settle()
        assertEquals(listOf("whoami", "vhosts", "plugins"), s.requests())
    }

    // ---------------------------------------------------------------- locked, refused, failed

    @Test
    fun `without a management tag the tab is the lock text and has no plugin line, no honesty sentence and no data`() = runTest {
        val s = SignInHarness(this)
        s.access.hasManagementTag = false
        s.open()
        assertIs<SignInScreen.Locked>(s.state.screen)
        assertEquals(AccessTexts.LOCKED_TITLE, s.state.message)
        assertEquals(AccessTexts.LOCKED_DETAIL, s.state.detail)
        assertNull(s.state.plugin)
        assertNull(s.state.pluginText)
        assertNull(s.state.statement)
        assertNull(s.state.user)
        assertEquals(emptyList(), s.state.vhosts)
        assertEquals(listOf("whoami"), s.requests(), "the lock is decided by the first call, nothing else is asked")
    }

    @Test
    fun `a refused sign-in on the first read is a failed screen, with data it is the refusal banner and stale`() = runTest {
        val first = SignInHarness(this)
        first.access.refusesSignIn = true
        first.open()
        assertEquals(SignInScreen.Failed(AccessTexts.SIGN_IN_REFUSED), first.state.screen)
        assertEquals(AccessTexts.RETRY, first.state.action)
        val later = SignInHarness(this, refresh = RefreshInterval.Every5)
        later.open()
        later.access.refusesSignIn = true
        later.pass(5)
        assertIs<SignInScreen.Loaded>(later.state.screen)
        assertTrue(later.state.stale)
        assertEquals(AccessTexts.SIGN_IN_REFUSED, later.state.refusalBanner)
        assertEquals("ops-admin", later.state.user, "the last data stays")
    }

    @Test
    fun `an unexpected whoami is a failed screen with the broker text and Retry`() = runTest {
        val s = SignInHarness(this)
        s.access.whoamiFailure = AccessResult.Unexpected("HTTP 500")
        s.open()
        assertEquals(SignInScreen.Failed("HTTP 500"), s.state.screen)
        assertEquals(SignInTexts.ERROR, s.state.message)
        assertEquals("Broker text: HTTP 500", s.state.detail)
        assertEquals(AccessTexts.RETRY, s.state.action)
    }

    // M10-05 step 4 (test developer): the two choices the senior developer asked to confirm, pinned so they cannot drift.
    @Test
    fun `only whoami locks the tab, a later no-management-tag on the virtual hosts is an unreadable list and the user stays`() = runTest {
        val s = SignInHarness(this)
        s.access.vhostsFailure = AccessResult.NoManagementTag
        s.open()
        assertIs<SignInScreen.Loaded>(s.state.screen)
        assertEquals(VhostsStatus.Unreadable, s.state.vhostsStatus)
        assertEquals("ops-admin", s.state.user)
        assertNull(s.state.refusalBanner, "not a sign-in refusal")
        val notFound = SignInHarness(this)
        notFound.access.vhostsFailure = AccessResult.NotFound
        notFound.open()
        assertEquals(VhostsStatus.Unreadable, notFound.state.vhostsStatus)
        assertEquals("ops-admin", notFound.state.user)
    }

    @Test
    fun `a 401 on the virtual hosts is a refusal, not an unreadable list`() = runTest {
        val s = SignInHarness(this)
        s.access.vhostsFailure = AccessResult.NotAuthorised
        s.open()
        assertEquals(SignInScreen.Failed(AccessTexts.SIGN_IN_REFUSED), s.state.screen)
    }

    @Test
    fun `a whoami that answers 404 is an unreadable read (HTTP 404) with Retry, never a lock and never a refusal`() = runTest {
        val first = SignInHarness(this)
        first.access.whoamiFailure = AccessResult.NotFound
        first.open()
        assertEquals(SignInScreen.Failed("HTTP 404"), first.state.screen)
        assertEquals(SignInTexts.ERROR, first.state.message)
        assertEquals(AccessTexts.RETRY, first.state.action)
        assertNull(first.state.refusalBanner)
        val later = SignInHarness(this, refresh = RefreshInterval.Every5)
        later.open()
        later.access.whoamiFailure = AccessResult.NotFound
        later.pass(5)
        assertIs<SignInScreen.Loaded>(later.state.screen)
        assertEquals("ops-admin", later.state.user, "the last data stays")
        assertNull(later.state.refusalBanner, "a 404 is not a sign-in refusal")
        assertNotNull(later.state.readErrorBanner)
    }

    // ---------------------------------------------------------------- D2 stale, D3 refresh, 3.x, banners

    @Test
    fun `a lost connection keeps the last data stale with the banner, and Retry connects again`() = runTest {
        val s = SignInHarness(this)
        s.tokenUser("jdoe", "monitoring")
        s.access.plugins = OAuthPlugin.Loaded
        s.open()
        s.access.unreachable = true
        s.pass(5)
        assertIs<SignInScreen.Loaded>(s.state.screen)
        assertTrue(s.state.stale)
        assertEquals(ConnectionFailureReason.CONNECTION_LOST, s.state.connectionBanner)
        assertEquals("jdoe", s.state.user, "the last data stays")
        assertEquals(PluginLine.Loaded, s.state.plugin, "the plugin line stays too")
        assertEquals(AccessTexts.RETRY, s.state.action)
        s.pass(300)
        assertEquals(emptyList(), s.reconnects, "no automatic reconnect")
        s.access.unreachable = false
        s.vm.retry()
        s.settle()
        assertEquals(listOf("prod-eu"), s.reconnects)
        assertFalse(s.state.stale)
        assertNull(s.state.connectionBanner)
    }

    @Test
    fun `a connected broker is not asked while the tab is not shown, and leaving the tab stops the refresh`() = runTest {
        val s = SignInHarness(this, refresh = RefreshInterval.Every5)
        s.connect()
        s.pass(60)
        assertEquals(emptyList(), s.requests(), "D3: nothing is read while the tab is not shown")
        s.vm.setShown(true)
        s.settle()
        s.vm.setShown(false)
        s.settle()
        s.forgetRequests()
        s.pass(60)
        assertEquals(emptyList(), s.requests(), "D3: no refresh after the tab was left")
    }

    @Test
    fun `the tab re-reads at the app-wide interval, the plugin line included`() = runTest {
        val s = SignInHarness(this, refresh = RefreshInterval.Every5)
        s.open()
        s.forgetRequests()
        s.access.plugins = OAuthPlugin.Loaded
        s.pass(5)
        assertEquals(listOf("whoami", "vhosts", "plugins"), s.requests())
        assertEquals(PluginLine.Loaded, s.state.plugin)
    }

    @Test
    fun `a known 3x broker is never asked and is not shown as a failure`() = runTest {
        val s = SignInHarness(this)
        s.h.gateway.brokerRuns("prod-eu", "3.13.7")
        s.open()
        assertEquals(emptyList(), s.requests(), "no request to a 3.x broker, ever (AQ6)")
        assertFalse(s.state.screen is SignInScreen.Failed)
        assertNull(s.state.plugin)
        assertNull(s.state.readErrorBanner)
    }

    @Test
    fun `a profile with TLS off shows Not encrypted, a TLS profile does not, and the plugin line is still drawn`() = runTest {
        val plain = SignInHarness(this, tls = false)
        plain.tokenUser("jdoe", "monitoring")
        plain.open()
        assertEquals(ConnectionNotes.NOT_ENCRYPTED, plain.state.notEncrypted)
        assertEquals(SignInTexts.TOKEN_STATEMENT, plain.state.statement)
        val secure = SignInHarness(this, tls = true)
        secure.open()
        assertNull(secure.state.notEncrypted)
    }

    @Test
    fun `no request goes to any host but the profile's own`() = runTest {
        val s = SignInHarness(this)
        s.tokenUser("jdoe", "monitoring")
        s.open()
        s.pass(120)
        assertEquals(setOf(s.profile.host), s.access.requestedHosts.toSet())
    }
}
