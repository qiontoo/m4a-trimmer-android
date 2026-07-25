package cc.qint.m4atrimmer.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class DurationFormattingTest {
    @Test
    fun formatsShortAndLongDurations() {
        assertEquals("00:00", formatDuration(0L))
        assertEquals("26:17", formatDuration((26 * 60L + 17L) * 1_000_000L))
        assertEquals("1:02:03", formatDuration(3_723L * 1_000_000L))
    }

    @Test
    fun remainingDurationNeverBecomesNegative() {
        assertEquals(3_000_000L, estimatedRemainingDuration(5_000_000L, 2_000_000L))
        assertEquals(0L, estimatedRemainingDuration(5_000_000L, 8_000_000L))
    }
}
