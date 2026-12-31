package app.nightscout.tv

import org.json.JSONArray
import java.util.Locale

internal data class Reading(val sgv: Int, val timestamp: Long, val direction: String)

internal class GlucoseHistory {
    private var pair = emptyList<Reading>()
    val latest: Reading? get() = pair.firstOrNull()

    fun clear() { pair = emptyList() }

    // A partial refresh may repeat only the latest sample. Never count it twice.
    // Prefer the incoming value if Nightscout corrected an existing timestamp.
    fun accept(values: List<Reading>) {
        pair = (values + pair).distinctBy { it.timestamp }
            .sortedByDescending { it.timestamp }.take(2)
    }

    fun deltaText(mmol: Boolean): String? {
        val latest = pair.getOrNull(0) ?: return null
        val previous = pair.getOrNull(1) ?: return null
        if (latest.sgv !in 40..399 || previous.sgv !in 40..399) return null
        val elapsed = latest.timestamp - previous.timestamp
        if (elapsed <= 0L || elapsed > 10 * 60_000L) return null

        val delta = latest.sgv - previous.sgv
        if (!mmol) {
            return when {
                delta > 0 -> "+$delta"
                else -> delta.toString()
            }
        }

        val roundedMmol = String.format(Locale.US, "%.1f", delta / 18.0156).toDouble()
        return when {
            roundedMmol == 0.0 -> "0.0"
            roundedMmol > 0 -> "+" + String.format(Locale.US, "%.1f", roundedMmol)
            else -> String.format(Locale.US, "%.1f", roundedMmol)
        }
    }

    companion object {
        fun parse(array: JSONArray, now: Long): List<Reading> =
            (0 until array.length()).mapNotNull { parseReading(array.optJSONObject(it), now) }
                .sortedByDescending { it.timestamp }

        fun readingTimestamp(obj: org.json.JSONObject): Long? {
            return NightscoutDeviceStatus.timestamp(obj.opt("date"))
                ?: NightscoutDeviceStatus.timestamp(obj.opt("dateString"))
        }

        private fun parseReading(obj: org.json.JSONObject?, now: Long): Reading? {
            if (obj == null || !obj.has("sgv") || obj.isNull("sgv")) return null
            val type = obj.optString("type", "sgv")
            if (type.isNotEmpty() && !type.equals("sgv", ignoreCase = true)) return null
            val time = readingTimestamp(obj)?.takeIf { it in 1..now } ?: return null
            val raw = obj.opt("sgv")
            val sgv = when ((raw as? String)?.trim()?.uppercase(Locale.ROOT)) {
                "LOW" -> 39
                "HIGH" -> 400
                else -> NightscoutDeviceStatus.number(raw)?.takeIf {
                    it > 0 && it <= Int.MAX_VALUE && it == kotlin.math.floor(it)
                }?.toInt() ?: return null
            }
            // Legacy CGM error codes are not actual glucose readings.
            if (sgv in setOf(1, 2, 3, 5, 6, 9, 10, 12)) return null
            return Reading(sgv, time, obj.optString("direction", ""))
        }
    }
}
