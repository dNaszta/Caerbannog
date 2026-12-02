package dev.caerbannog.core.access

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** M10-06 part B step 2: the "Connected" age of a connection row (whole units, cut, never negative). Red until [ConnectedAge] is built. */
class ConnectedAgeTest {
    private val now = 1_800_000_000_000L
    private fun ago(millis: Long) = ConnectedAge.text(now, now - millis)

    private companion object {
        const val S = 1000L
        const val MIN = 60 * S
        const val H = 60 * MIN
        const val DAY = 24 * H
    }

    @Test
    fun `no connection time gives no text`() = assertNull(ConnectedAge.text(now, null))

    @Test
    fun `seconds, minutes, hours and days, each at its boundary`() {
        assertEquals("0 s ago", ago(0))
        assertEquals("0 s ago", ago(999))
        assertEquals("59 s ago", ago(59 * S))
        assertEquals("1 min ago", ago(60 * S))
        assertEquals("59 min ago", ago(59 * MIN))
        assertEquals("1 h ago", ago(60 * MIN))
        assertEquals("23 h ago", ago(23 * H))
        assertEquals("1 day ago", ago(24 * H))
        assertEquals("2 days ago", ago(2 * DAY))
    }

    @Test
    fun `units are cut and not rounded`() {
        assertEquals("59 s ago", ago(59 * S + 999))
        assertEquals("1 min ago", ago(119 * S))
        assertEquals("59 min ago", ago(60 * MIN - 1))
        assertEquals("23 h ago", ago(24 * H - 1))
        assertEquals("1 day ago", ago(2 * DAY - 1))
        assertEquals("30 days ago", ago(30 * DAY + 5 * H))
    }

    @Test
    fun `a connection time in the future never reads negative`() {
        assertEquals("0 s ago", ConnectedAge.text(now, now + 5 * S))
        assertEquals("0 s ago", ConnectedAge.text(now, now + 3 * DAY))
    }
}
