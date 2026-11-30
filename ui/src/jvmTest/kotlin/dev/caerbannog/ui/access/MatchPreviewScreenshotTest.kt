package dev.caerbannog.ui.access

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import dev.caerbannog.core.access.AccessScreen as Screen
import dev.caerbannog.core.access.AccessAnswer
import dev.caerbannog.core.access.AccessState
import dev.caerbannog.core.access.DisplayPattern
import dev.caerbannog.core.access.Hit
import dev.caerbannog.core.access.PatternKind
import dev.caerbannog.core.access.AccessTexts
import dev.caerbannog.core.access.MatchPreviewState
import dev.caerbannog.core.access.MatchPreviewTexts
import dev.caerbannog.core.access.MatchVerdictView
import dev.caerbannog.core.access.DeclarationView
import dev.caerbannog.core.access.TopicPermissionRow
import dev.caerbannog.core.access.UserOption
import dev.caerbannog.core.access.PatternCell
import dev.caerbannog.core.access.PatternReading
import dev.caerbannog.core.access.PermissionRow
import dev.caerbannog.core.access.PermissionsScreen
import dev.caerbannog.core.access.PermissionsState
import dev.caerbannog.core.access.PermissionsTexts
import dev.caerbannog.core.access.VerdictIcon
import dev.caerbannog.core.access.VhostRowView
import dev.caerbannog.core.access.VhostsStatus
import dev.caerbannog.core.connections.ChipIcon
import dev.caerbannog.core.connections.ChipState
import dev.caerbannog.core.connections.ConnectionChipState
import dev.caerbannog.core.connections.ConnectionControlEvents
import dev.caerbannog.core.connections.ConnectionControlState
import dev.caerbannog.core.connections.RefreshSectionState
import dev.caerbannog.core.streams.RefreshInterval
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File
import javax.imageio.ImageIO

/**
 * M10-04f point 1: opt-in screenshots (tag `screenshot`) of the Permissions tab with the match form, for a by-eye comparison with `docs/ux/Access.dc.html`.
 * PNGs go to the directory in the env var `CAERBANNOG_SHOT_DIR`, default `ui/build/screenshots/match-*.png`.
 */
@Tag("screenshot")
@OptIn(ExperimentalTestApi::class)
class MatchPreviewScreenshotTest {
    private val outDir = File(System.getenv("CAERBANNOG_SHOT_DIR") ?: File(System.getProperty("user.dir"), "build/screenshots").path)

    private class Perm : PermissionsEvents {
        override fun setShown(shown: Boolean) = Unit
        override fun refreshNow() = Unit
        override fun retry() = Unit
        override fun chooseUser(key: String) = Unit
        override fun setUserFilter(text: String) = Unit
        override fun setVhostFilter(text: String) = Unit
    }

    private val who = AccessState(
        screen = Screen.Loaded, message = null, readOnlyNote = AccessTexts.READ_ONLY_NOTE, user = "ops-admin", tags = listOf("administrator"),
        vhosts = listOf(VhostRowView("/orders", null)), vhostsStatus = VhostsStatus.Listed,
    )
    private val noop = object : ConnectionControlEvents {
        override fun connect(name: String) = Unit
        override fun disconnect(name: String) = Unit
        override fun retry(name: String) = Unit
        override fun setRefreshInterval(interval: RefreshInterval) = Unit
        override fun refreshNow() = Unit
        override fun openConnections() = Unit
    }
    private val control = ConnectionControlState(
        chip = ConnectionChipState(ChipState.NoConnection, ChipIcon.LinkOff, "No connection", null, null, null, "No connection. Open connection menu", false),
        rows = emptyList(), emptyText = null, refresh = RefreshSectionState(RefreshInterval.Every5, enabled = false, note = "Connect to refresh"),
    )
    private fun cell(t: String) = PatternCell(t, if (t.isEmpty()) PatternReading.NoPermission else PatternReading.HasPattern(t))
    private val loaded = PermissionsState(
        screen = PermissionsScreen.Loaded, message = null, heading = "Permissions of svc-orders", readLabel = PermissionsTexts.READ_FROM_BROKER, chosenUser = "svc-orders",
        canChooseUser = true, users = listOf(UserOption("svc-billing", "svc-billing", false), UserOption("svc-orders", "svc-orders", false)), userCountText = "2 users",
        topicRows = listOf(TopicPermissionRow("/orders", "amq.topic", cell("^orders\\..*"), cell("^orders\\..*")), TopicPermissionRow("/orders", "ex.events", cell(""), cell(".*"))),
        rows = listOf(PermissionRow("/orders", cell("^queue\\..*"), cell("^(ex|queue)\\..*"), cell(".*")), PermissionRow("/billing", cell(""), cell("^invoices$"), cell(".*"))),
    )
    private val locked = PermissionsState(screen = PermissionsScreen.Locked, message = PermissionsTexts.LOCKED_TITLE, detail = PermissionsTexts.lockedDetail("svc-explorer"),
        declaration = DeclarationView(PermissionsTexts.DECLARED_LABEL, PermissionsTexts.DECLARED_NO, PermissionsTexts.DECLARED_YES, PermissionsTexts.DECLARED_NOT_DECLARED, PermissionsTexts.DECLARED_NOTE))
    private val token = PermissionsState(screen = PermissionsScreen.TokenUser, message = PermissionsTexts.TOKEN_TITLE, detail = PermissionsTexts.tokenDetail("jdoe"), chosenUser = "jdoe")
    private val form = MatchPreviewState(vhosts = listOf("/billing", "/orders"), vhost = "/orders", name = "ex.orders", routingKey = "orders.created")
    private fun v(icon: VerdictIcon, title: String, sentence: String, source: String? = MatchPreviewTexts.SOURCE_BROKER) = MatchVerdictView(icon, title, sentence, source, MatchPreviewTexts.NOTE)
    private val notReadable = v(VerdictIcon.NotReadable, "Permissions not readable.", MatchPreviewTexts.LOCKED_SENTENCE, null)

    private fun shot(
        name: String, match: MatchPreviewState = form, permissions: PermissionsState = loaded, width: Int = 1280, height: Int = 1500, fontScale: Float = 1f,
        act: DesktopComposeUiTest.() -> Unit = {},
    ) = runDesktopComposeUiTest(width, height) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                AccessScreen(who, null, 10_000L, object : AccessEvents { override fun setShown(shown: Boolean) = Unit; override fun refreshNow() = Unit; override fun retry() = Unit }, control, noop,
                    permissions = permissions, permissionsEvents = Perm(), matchPreview = match)
            }
        }
        onNodeWithTag("accessTabPermissions").performClick()
        act()
        waitForIdle()
        outDir.mkdirs()
        // An open dropdown is a popup with its own root: draw every root over the first one.
        val roots = onAllNodes(isRoot()).fetchSemanticsNodes().indices.map { onAllNodes(isRoot())[it].captureToImage().toAwtImage() }
        val out = java.awt.image.BufferedImage(roots[0].width, roots[0].height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        out.createGraphics().apply { roots.forEach { drawImage(it, 0, 0, null) }; dispose() }
        check(ImageIO.write(out, "png", File(outDir, "match-$name.png")))
    }

    private val longKey = "orders." + "very.long.routing.key.segment.".repeat(8) + "created"
    private val longName = "ex.orders-with-an-extremely-long-exchange-name-that-keeps-going-" + "x".repeat(80)

    @Test fun `perm-admin`() = shot("perm-admin")
    @Test fun `verdict match`() = shot("verdict-match", form.copy(verdict = v(VerdictIcon.Match, "Would match.", "The write pattern ^(ex|queue)\\..* matches ex.orders on /orders.")))
    @Test fun `verdict no match`() = shot("verdict-nomatch", form.copy(vhost = "/billing", verdict = v(VerdictIcon.NoMatch, "Would not match.", "The write pattern ^invoices$ does not match ex.orders on /billing.")))
    /** A verdict built the way the view model builds it (the real title, icon and sentence functions), so a frame cannot drift from the product wording. */
    private fun verdictOf(answer: AccessAnswer, vhost: String, name: String, key: String?) = MatchVerdictView(
        MatchPreviewTexts.icon(answer), MatchPreviewTexts.title(answer), MatchPreviewTexts.sentence(answer, "svc-orders", vhost, name, key), MatchPreviewTexts.SOURCE_BROKER, MatchPreviewTexts.NOTE,
    )

    @Test fun `verdict empty pattern`() = shot(
        "verdict-empty",
        form.copy(
            vhost = "/billing", name = "ex.x",
            verdict = verdictOf(AccessAnswer.NoMatch(Hit(PatternKind.Write, DisplayPattern(PermissionsTexts.NO_PERMISSION, noPermission = true), null, "ex.x")), "/billing", "ex.x", "orders.created"),
        ),
    )
    @Test fun `verdict topic`() = shot("verdict-topic", form.copy(name = "amq.topic", verdict = v(VerdictIcon.Match, "Would match (topic permission).", "The topic write pattern ^orders\\..* of amq.topic matches the routing key orders.created.")))
    @Test fun `verdict unreadable`() = shot("verdict-unreadable", form.copy(verdict = v(VerdictIcon.Unreadable, "Pattern could not be read.", "The write pattern ([unclosed is not a pattern this app can apply. No answer is guessed.")))
    @Test fun `verdict no row`() = shot("verdict-norow", form.copy(vhost = "/other", verdict = v(VerdictIcon.NoMatch, "Would not match.", "svc-orders has no permission on /other.")))
    @Test fun `perm-locked`() = shot("perm-locked", form.copy(vhosts = listOf("/orders"), checkEnabled = false, verdict = notReadable), locked)
    @Test fun `perm-token`() = shot("perm-token", form.copy(vhosts = listOf("/orders"), checkEnabled = false, verdict = notReadable.copy(sentence = PermissionsTexts.tokenDetail("jdoe"))), token)
    @Test fun `narrow`() = shot("narrow", form.copy(verdict = v(VerdictIcon.Match, "Would match.", "The write pattern ^(ex|queue)\\..* matches ex.orders on /orders.")), width = 800, height = 1500)
    @Test fun `narrow font scale 1_5`() = shot("narrow-fs15", form.copy(verdict = v(VerdictIcon.Match, "Would match.", "The write pattern ^(ex|queue)\\..* matches ex.orders on /orders.")), width = 800, height = 2400, fontScale = 1.5f)
    @Test fun `stress 480 font scale 1_5`() = shot("stress-480-fs15", form.copy(verdict = v(VerdictIcon.Match, "Would match.", "The write pattern ^(ex|queue)\\..* matches ex.orders on /orders.")), width = 480, height = 3000, fontScale = 1.5f)
    @Test fun `host dropdown open`() = shot("dropdown") { onNodeWithTag("accessMatchVhost").performClick() }
    @Test fun `long key and name`() = shot("long", form.copy(name = longName, routingKey = longKey, verdict = v(VerdictIcon.Match, "Would match.", "The write pattern ^(ex|queue)\\..* matches $longName on /orders with the routing key $longKey.")))
    @Test fun `long key and name narrow`() = shot("long-narrow", form.copy(name = longName, routingKey = longKey, verdict = v(VerdictIcon.Match, "Would match.", "The write pattern ^(ex|queue)\\..* matches $longName on /orders with the routing key $longKey.")), width = 800, height = 1800)
}
