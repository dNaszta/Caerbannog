package dev.caerbannog.desktopapp

/**
 * Window sizes in dp (M10-04h). The owner decided on 2026-11-30 that the window cannot be dragged below 900 x 600 dp; `Main.kt` applies [MIN_WIDTH_DP] and
 * [MIN_HEIGHT_DP] to the window. The default size is the one the mockups are drawn for.
 */
object WindowLimits {
    const val MIN_WIDTH_DP = 900
    const val MIN_HEIGHT_DP = 600
    const val DEFAULT_WIDTH_DP = 1280
    const val DEFAULT_HEIGHT_DP = 800
}
