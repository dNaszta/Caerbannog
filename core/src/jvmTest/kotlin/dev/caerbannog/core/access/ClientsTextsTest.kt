package dev.caerbannog.core.access

import dev.caerbannog.core.streams.StreamClientsTexts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** M10-06 part A step 2: the fixed sentences of the Clients tab and the number format (pure; green on the contract texts). Drawn texts are the mockup's (`cl-*` frames). */
class ClientsTextsTest {
    @Test
    fun `numbers are grouped by thousands`() {
        assertEquals(listOf("0", "7", "999", "1,000", "2,300", "12,345", "1,234,567"), listOf(0, 7, 999, 1000, 2300, 12345, 1234567).map { ClientsTexts.grouped(it) })
    }

    @Test
    fun `the total, the reading line, the cut line and the hidden line read as drawn`() {
        assertEquals("2,300 connections in total", ClientsTexts.total(2300))
        assertEquals("1 connection in total", ClientsTexts.total(1))
        assertEquals("0 connections in total", ClientsTexts.total(0))
        assertEquals("Reading connections: 1,500 of 2,300", ClientsTexts.reading(1500, 2300))
        assertEquals("Only the first 500 of 600 consumers are shown.", ClientsTexts.consumersCut(500, 600))
        assertTrue(ClientsTexts.hidden(1).startsWith("1 value was hidden because it looked like a secret"))
        assertTrue(ClientsTexts.hidden(3).startsWith("3 values were hidden because they looked like a secret"))
        assertTrue(ClientsTexts.hidden(1).endsWith("The value is not logged."))
    }

    @Test
    fun `the drawn sentences are the mockup's`() {
        assertEquals("This user cannot read connections.", ClientsTexts.LOCKED_TITLE)
        assertEquals("Ask for the management tag (own connections) or the monitoring tag (all).", ClientsTexts.LOCKED_DETAIL)
        assertEquals("Nothing is connected to this broker.", ClientsTexts.EMPTY)
        assertEquals("Not an error.", ClientsTexts.EMPTY_DETAIL)
        assertEquals("The publishers could not be told from the broker's data. No publisher is guessed from names.", ClientsTexts.PUBLISHERS_UNKNOWN)
        assertEquals("Showing only your own connections. The monitoring tag shows all.", StreamClientsTexts.OWN_CONNECTIONS_NOTICE)
    }
}
