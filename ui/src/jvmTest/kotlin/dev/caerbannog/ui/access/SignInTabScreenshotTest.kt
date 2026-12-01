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
import dev.caerbannog.core.access.SignInState
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File
import javax.imageio.ImageIO

/**
 * M10-05 part 2 item 11: opt-in screenshots (tag `screenshot`) of the Sign-in tab, one PNG per frame, named as the mockup frame in `docs/ux/Access.dc.html`
 * (`sign-token`, `sign-token-nonodes`, `sign-internal-loaded`, `sign-internal-noplugin`, `sign-internal-nonodes`, `sign-loading`, `sign-error`, `sign-stale`,
 * `sign-plain`), plus `sign-token-narrow` and `sign-internal-noplugin-narrow` at a 900 dp wide window and font scale 1.5. For a by-eye comparison.
 * The states are built with the real `SignInPresenter` where it gives the state (see `SignInFixtures`), so the texts are the product's.
 * PNGs go to the directory in the env var `CAERBANNOG_SHOT_DIR`, default `ui/build/screenshots/<frame>.png`. Run:
 * `./gradlew :ui:screenshotTest --tests '*SignInTabScreenshot*'`.
 */
@Tag("screenshot")
@OptIn(ExperimentalTestApi::class)
class SignInTabScreenshotTest {
    private val outDir = File(System.getenv("CAERBANNOG_SHOT_DIR") ?: File(System.getProperty("user.dir"), "build/screenshots").path)

    private class Sign : SignInEvents {
        override fun setShown(shown: Boolean) = Unit
        override fun refreshNow() = Unit
        override fun retry() = Unit
    }

    private class Who : AccessEvents {
        override fun setShown(shown: Boolean) = Unit
        override fun refreshNow() = Unit
        override fun retry() = Unit
    }

    private fun shot(name: String, state: SignInState, width: Int = 1280, height: Int = 1000, fontScale: Float = 1f) = runDesktopComposeUiTest(width, height) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                AccessScreen(SignInFixtures.who, 5_000L, 10_000L, Who(), SignInFixtures.control, SignInFixtures.noopControl, signIn = state, signInEvents = Sign())
            }
        }
        onNodeWithTag("accessTabSignIn").performClick()
        waitForIdle()
        outDir.mkdirs()
        val image = onAllNodes(isRoot())[0].captureToImage().toAwtImage()
        check(ImageIO.write(image, "png", File(outDir, "$name.png"))) { "no PNG writer for $name" }
    }

    @Test fun `sign-token`() = shot("sign-token", SignInFixtures.tokenUser)
    @Test fun `sign-token-nonodes`() = shot("sign-token-nonodes", SignInFixtures.tokenNoNodes)
    @Test fun `sign-internal-loaded`() = shot("sign-internal-loaded", SignInFixtures.internalLoaded)
    @Test fun `sign-internal-noplugin`() = shot("sign-internal-noplugin", SignInFixtures.internalNoPlugin)
    @Test fun `sign-internal-nonodes`() = shot("sign-internal-nonodes", SignInFixtures.internalNotReadable)
    @Test fun `sign-loading`() = shot("sign-loading", SignInFixtures.loading)
    @Test fun `sign-error`() = shot("sign-error", SignInFixtures.error)
    @Test fun `sign-stale`() = shot("sign-stale", SignInFixtures.stale)
    @Test fun `sign-plain`() = shot("sign-plain", SignInFixtures.plain)
    @Test fun `sign-token-narrow`() = shot("sign-token-narrow", SignInFixtures.tokenUser, width = 900, height = 1800, fontScale = 1.5f)
    @Test fun `sign-internal-noplugin-narrow`() = shot("sign-internal-noplugin-narrow", SignInFixtures.internalNoPlugin, width = 900, height = 1800, fontScale = 1.5f)
}
