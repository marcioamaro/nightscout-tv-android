package app.nightscout.tv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayPolicyTest {
    @Test fun backgroundWindowKeepsPollingUntilClosed() {
        assertTrue(DisplayPolicy.needsPolling(true, false))
        assertTrue(DisplayPolicy.needsPolling(true, true))
        assertTrue(DisplayPolicy.needsPolling(false, true))
        assertFalse(DisplayPolicy.needsPolling(false, false))
    }

    @Test fun staleWarningIncludesAgeUntilNewReadingArrives() {
        val start = 1700000000000L
        for ((index, minutes) in listOf(10, 15, 20, 30, 45).withIndex()) {
            val deadline = start + minutes * 60000L
            assertFalse(DisplayPolicy.isStale(start, deadline, index))
            val stale = DisplayPolicy.isStale(start, deadline + 1, index)
            assertTrue(stale)
            assertTrue(DisplayPolicy.showAge(true, stale, false))
            assertFalse(DisplayPolicy.isStale(deadline, deadline + 1, index))
            assertFalse(DisplayPolicy.showAge(true, false, false))
        }
    }

    @Test fun regularUpdatesStayFreshForTwoHours() {
        val start = 1700000000000L
        for (minute in 0..120) {
            val now = start + minute * 60000L
            val reading = now - (minute % 5) * 60000L
            assertFalse(DisplayPolicy.isStale(reading, now, 2))
        }
    }
}
