package dev.caerbannog.ui.access

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import dev.caerbannog.core.access.ClientsState
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File
import javax.imageio.ImageIO

/**
 * M10-06 part B: opt-in screenshots (tag `screenshot`) of the Clients tab, one PNG per frame named as the mockup frame in `docs/ux/Access.dc.html` (`cl-users`, `cl-queue`, `cl-queue-unknown`,
 * `cl-mgmt`, `cl-filter`, `cl-paging`, `cl-empty`, `cl-locked`, `cl-stale`) plus `cl-users-narrow` and `cl-queue-narrow`; M10-07: `cl-stream`, `cl-mqtt`, `cl-noplugin`, `cl-stream-gone`, `cl-stream-narrow`, `cl-stream-long-narrow`, `cl-mqtt-narrow` at a 900 dp wide window and font scale 1.5, for the by-eye comparison recorded
 * in the brief. States come from [ClientsFixtures] (the real presenter). PNGs go to `CAERBANNOG_SHOT_DIR`, default `ui/build/screenshots/<frame>.png`. Run:
 * `./gradlew :ui:screenshotTest --tests '*ClientsTabScreenshot*'`.
 */
@Tag("screenshot")
@OptIn(ExperimentalTestApi::class)
class ClientsTabScreenshotTest {
    private val outDir = File(System.getenv("CAERBANNOG_SHOT_DIR") ?: File(System.getProperty("user.dir"), "build/screenshots").path)

    private class Who : AccessEvents {
        override fun setShown(shown: Boolean) = Unit
        override fun refreshNow() = Unit
        override fun retry() = Unit
    }

    private fun shot(name: String, state: ClientsState, width: Int = 1280, height: Int = 1000, fontScale: Float = 1f) = runDesktopComposeUiTest(width, height) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                AccessScreen(
                    SignInFixtures.who, ClientsFixtures.NOW - 5_000L, ClientsFixtures.NOW, Who(), SignInFixtures.control, SignInFixtures.noopControl,
                    clients = state, clientsEvents = NoClientsEvents, clientsQueues = ClientsFixtures.queues,
                )
            }
        }
        onNodeWithTag("accessTabClients").performClick()
        waitForIdle()
        outDir.mkdirs()
        val image = onAllNodes(isRoot())[0].captureToImage().toAwtImage()
        check(ImageIO.write(image, "png", File(outDir, "$name.png"))) { "no PNG writer for $name" }
    }

    @Test fun `cl-users`() = shot("cl-users", ClientsFixtures.usersExpanded)
    @Test fun `cl-queue`() = shot("cl-queue", ClientsFixtures.queueTold)
    @Test fun `cl-queue-unknown`() = shot("cl-queue-unknown", ClientsFixtures.queueUnknown)
    @Test fun `cl-mgmt`() = shot("cl-mgmt", ClientsFixtures.management)
    @Test fun `cl-filter`() = shot("cl-filter", ClientsFixtures.filtered)
    @Test fun `cl-paging`() = shot("cl-paging", ClientsFixtures.reading)
    @Test fun `cl-empty`() = shot("cl-empty", ClientsFixtures.empty)
    @Test fun `cl-locked`() = shot("cl-locked", ClientsFixtures.locked)
    @Test fun `cl-stale`() = shot("cl-stale", ClientsFixtures.stale)
    @Test fun `cl-users-narrow`() = shot("cl-users-narrow", ClientsFixtures.usersOpened, width = 900, height = 1800, fontScale = 1.5f)
    // M10-07 part B: the stream frames (a settling row and a no-user row in cl-stream), the MQTT section, the plugin-missing banner, a deleted stream, and the narrow ones for the new tables.
    @Test fun `cl-stream`() = shot("cl-stream", ClientsFixtures.streamRows)
    @Test fun `cl-mqtt`() = shot("cl-mqtt", ClientsFixtures.usersWithMqtt)
    @Test fun `cl-noplugin`() = shot("cl-noplugin", ClientsFixtures.streamPluginMissing)
    @Test fun `cl-stream-gone`() = shot("cl-stream-gone", ClientsFixtures.streamGone)
    @Test fun `cl-stream-narrow`() = shot("cl-stream-narrow", ClientsFixtures.streamRows, width = 900, height = 1800, fontScale = 1.5f)
    @Test fun `cl-stream-long-narrow`() = shot("cl-stream-long-narrow", ClientsFixtures.streamLong, width = 900, height = 1800, fontScale = 1.5f)
    @Test fun `cl-mqtt-narrow`() = shot("cl-mqtt-narrow", ClientsFixtures.usersWithMqtt, width = 900, height = 1800, fontScale = 1.5f)
    @Test fun `cl-queue-narrow`() = shot("cl-queue-narrow", ClientsFixtures.queueTold, width = 900, height = 1800, fontScale = 1.5f)
}
