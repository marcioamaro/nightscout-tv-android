package app.nightscout.tv

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class GlucoseHistoryTest {
    private val now = 1700000000000L
    private val history = GlucoseHistory()
    private fun sample(value: Int, minutesAgo: Int) =
        Reading(value, now - minutesAgo * 60000L, "Flat")

    @Test fun preview74WithDuplicatesAndOtherEntries() {
        val entries = JSONArray("""[
            {"date":1699999700000,"sgv":74,"direction":"Flat"},
            {"date":1699999700000,"sgv":74},
            {"date":1699999690000,"type":"mbg","sgv":85},
            {"date":1699999680000,"sgv":3},
            {"date":1699999400000,"sgv":74},
            {"date":1699999100000,"sgv":70}
        ]""")
        history.accept(GlucoseHistory.parse(entries, now))
        assertEquals(74, history.latest?.sgv)
        assertEquals("0", history.deltaText(false))
        assertEquals("0.0", history.deltaText(true))
    }

    @Test fun flatArrowAndOneTimestampAreInsufficient() {
        history.accept(listOf(sample(74, 5), sample(74, 5)))
        assertNull(history.deltaText(false))
    }

    @Test fun partialRefreshAndSourceChange() {
        history.accept(listOf(sample(74, 10)))
        history.accept(listOf(sample(74, 5)))
        history.accept(listOf(sample(74, 5)))
        assertEquals("0", history.deltaText(false))
        history.clear()
        history.accept(listOf(sample(74, 5)))
        assertNull(history.deltaText(false))
    }

    @Test fun signedChangesAndTimestampCorrection() {
        history.accept(listOf(sample(71, 5), sample(74, 0)))
        assertEquals("+3", history.deltaText(false))
        history.accept(listOf(sample(69, 0)))
        assertEquals("-2", history.deltaText(false))
        assertEquals("-0.1", history.deltaText(true))
    }

    @Test fun tenMinuteLimitAndSpecialReadings() {
        history.accept(listOf(sample(74, 11), sample(74, 0)))
        assertNull(history.deltaText(false))
        history.accept(listOf(sample(74, 10)))
        assertEquals("0", history.deltaText(false))
        history.accept(listOf(sample(39, 5)))
        assertNull(history.deltaText(false))
        history.accept(listOf(sample(400, 0)))
        assertNull(history.deltaText(false))
    }
}
