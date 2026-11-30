package dev.caerbannog.desktopapp

/**
 * Window sizes in dp (M10-04h). The owner decided on 2026-11-30 that the window cannot be dragged below 900 x 600 dp; `Main.kt` applies [MIN_WIDTH_DP] and
 * [MIN_HEIGHT_DP] to the window. The default size is the one the mockups are drawn for.
 */
object WindowLimits {
    // Contract stub (test developer): the real numbers, 900 and 600, come with the build step.
    const val MIN_WIDTH_DP = 0
    const val MIN_HEIGHT_DP = 0
    const val DEFAULT_WIDTH_DP = 1280
    const val DEFAULT_HEIGHT_DP = 800
}
