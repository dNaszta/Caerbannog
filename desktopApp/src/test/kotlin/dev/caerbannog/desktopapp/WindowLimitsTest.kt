package dev.caerbannog.desktopapp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** M10-04h: the minimum window size is the owner's decision of 2026-11-30, 900 x 600 dp. No real window is opened. */
class WindowLimitsTest {
    @Test
    fun `the minimum window size is 900 x 600 dp`() {
        assertEquals(900, WindowLimits.MIN_WIDTH_DP, "minimum width in dp")
        assertEquals(600, WindowLimits.MIN_HEIGHT_DP, "minimum height in dp")
    }

    @Test
    fun `the default window size is not below the minimum`() {
        assertTrue(WindowLimits.DEFAULT_WIDTH_DP >= WindowLimits.MIN_WIDTH_DP)
        assertTrue(WindowLimits.DEFAULT_HEIGHT_DP >= WindowLimits.MIN_HEIGHT_DP)
    }
}
