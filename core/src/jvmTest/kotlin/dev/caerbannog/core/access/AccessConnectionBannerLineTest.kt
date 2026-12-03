package dev.caerbannog.core.access

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * M10-10 part 1 (architect ruling 4, 2026-12-03): the one pure function that turns the connection banner of an Access state into the text the tab draws, so the screen adds no
 * second full stop and the string match lives here, not in a composable. Access.dc.html P12 for the token sentence.
 */
class AccessConnectionBannerLineTest {
    private val closed = "The broker closed the connection because the token expired."

    @Test
    fun `Connection lost gets today's last-data sentence`() {
        assertEquals("Connection lost. The data below is the last that was read.", AccessTexts.accessConnectionBannerLine("Connection lost"))
    }

    @Test
    fun `the token expired sentence gets itself plus the dimmed and new token line, with a single full stop between`() {
        assertEquals(
            "$closed The last data below is dimmed. Get a new token and update the password in the connection settings, then Retry.",
            AccessTexts.accessConnectionBannerLine(closed),
        )
    }

    @Test
    fun `any other text is returned unchanged`() {
        listOf("Something else", "", "Sign-in refused", "The broker could not be reached").forEach {
            assertEquals(it, AccessTexts.accessConnectionBannerLine(it))
        }
    }

    @Test
    fun `no result has a doubled full stop, and a text that ends in one gets no second`() {
        listOf("Connection lost", closed, "Already ends in a stop.", "Other").forEach {
            val line = AccessTexts.accessConnectionBannerLine(it)
            assertEquals(false, line.contains(".."), "doubled full stop in: $line")
        }
        assertEquals("Already ends in a stop.", AccessTexts.accessConnectionBannerLine("Already ends in a stop."))
    }
}
