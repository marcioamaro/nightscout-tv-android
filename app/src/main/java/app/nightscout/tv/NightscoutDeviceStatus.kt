package app.nightscout.tv

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale

/** A reported value carries its own measurement time and source; never substitute upload time
 * for a newer measurement when an explicit measurement timestamp is present but invalid. */
internal data class TimedMetric<T>(val value: T, val timestamp: Long, val source: String) {
    fun fresh(now: Long, minutes: Int): TimedMetric<T>? =
        takeIf { timestamp > 0 && now - timestamp in 0..minutes * 60_000L }
}

internal data class BatteryMetric(val amount: Double, val unit: String)
internal data class ReservoirMetric(val amount: Double?, val display: String?)
internal data class TempBasal(val rate: Double, val durationMinutes: Double)
internal data class DeviceMetrics(
    val controllerIob: TimedMetric<Double>? = null,
    val pumpIob: TimedMetric<Double>? = null,
    val pumpBolusIob: TimedMetric<Double>? = null,
    val cob: TimedMetric<Double>? = null,
    val uploaderBattery: TimedMetric<BatteryMetric>? = null,
    val pumpBattery: TimedMetric<BatteryMetric>? = null,
    val reservoir: TimedMetric<ReservoirMetric>? = null,
    val tempBasal: TimedMetric<TempBasal>? = null,
    val pumpState: TimedMetric<String>? = null,
    val lastLoop: TimedMetric<String>? = null,
    val forecast: TimedMetric<Double>? = null
) {
    // Newer partial records must not erase unrelated valid measurements.
    fun merge(incoming: DeviceMetrics) = DeviceMetrics(
        newer(controllerIob, incoming.controllerIob), newer(pumpIob, incoming.pumpIob),
        newer(pumpBolusIob, incoming.pumpBolusIob), newer(cob, incoming.cob),
        newer(uploaderBattery, incoming.uploaderBattery), newer(pumpBattery, incoming.pumpBattery),
        newer(reservoir, incoming.reservoir), newer(tempBasal, incoming.tempBasal),
        newer(pumpState, incoming.pumpState), newer(lastLoop, incoming.lastLoop),
        newer(forecast, incoming.forecast)
    )

    fun activeTempBasal(now: Long): TimedMetric<TempBasal>? = tempBasal?.takeIf {
        it.timestamp <= now && it.value.durationMinutes > 0 &&
            now - it.timestamp < it.value.durationMinutes * 60_000
    }

    companion object {
        private fun <T> newer(old: TimedMetric<T>?, new: TimedMetric<T>?): TimedMetric<T>? =
            if (new != null && (old == null || new.timestamp >= old.timestamp)) new else old
    }
}

internal object NightscoutDeviceStatus {
    fun number(raw: Any?): Double? = when (raw) {
        is Number -> raw.toDouble()
        is String -> raw.trim().takeIf { it.matches(Regex("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?")) }?.toDoubleOrNull()
        else -> null
    }?.takeIf { it.isFinite() }

    fun timestamp(raw: Any?): Long? {
        val numeric = number(raw)
        if (numeric != null) {
            if (numeric != kotlin.math.floor(numeric) || numeric !in 1_000_000_000.0..9_999_999_999_999.0) return null
            return if (numeric < 10_000_000_000.0) numeric.toLong() * 1000 else numeric.toLong()
        }
        if (raw !is String) return null
        return runCatching { Instant.parse(raw).toEpochMilli() }
            .recoverCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
    }

    private fun time(obj: JSONObject?, fallback: Long?, vararg keys: String): Long? {
        if (obj == null) return fallback
        for (key in keys) if (obj.has(key) && !obj.isNull(key)) return timestamp(obj.opt(key))
        return fallback
    }

    private fun JSONObject.num(key: String): Double? = number(opt(key))
    private fun JSONObject.bool(key: String): Boolean? = opt(key) as? Boolean
    private fun JSONObject.str(key: String): String? = (opt(key) as? String)?.trim()?.takeIf { it.isNotEmpty() }

    fun parse(records: JSONArray, now: Long): DeviceMetrics {
        var result = DeviceMetrics()
        // Older first: explicit suggested block wins timestamp ties with enacted below.
        val sorted = (0 until records.length()).mapNotNull { records.optJSONObject(it) }
            .sortedBy { time(it, null, "created_at", "date", "dateString", "mills") ?: 0L }
        for (record in sorted) {
            val recordTime = time(record, null, "created_at", "date", "dateString", "mills")
            val device = record.str("device") ?: "unknown device"
            fun <T> metric(value: T?, measured: Long?, kind: String): TimedMetric<T>? =
                if (value != null && measured != null && measured in 1..now)
                    TimedMetric(value, measured, "$kind ($device)") else null
            val openaps = record.optJSONObject("openaps")
            val loop = record.optJSONObject("loop")
            val pump = record.optJSONObject("pump")
            val uploader = record.optJSONObject("uploader")
            val openIob = openaps?.optJSONObject("iob") ?: openaps?.optJSONArray("iob")?.optJSONObject(0)
            val loopIob = loop?.optJSONObject("iob")
            val pumpIob = pump?.optJSONObject("iob")
            val loopTime = time(loop, null, "timestamp")
            val pumpTime = time(pump, recordTime, "clock", "timestamp")
            val openIobTime = time(openIob, recordTime, "timestamp", "time")
            val loopIobTime = time(loopIob, loopTime ?: recordTime, "timestamp", "time")
            val pumpIobTime = time(pumpIob, pumpTime, "timestamp", "time")
            var next = DeviceMetrics(
                controllerIob = metric(openIob?.num("iob"), openIobTime, "OpenAPS"),
                pumpIob = metric(pumpIob?.num("iob"), pumpIobTime, "Pump IOB"),
                pumpBolusIob = metric(pumpIob?.num("bolusiob")?.takeIf { it >= 0 }, pumpIobTime, "Pump bolus IOB")
            )
            next = next.merge(DeviceMetrics(
                controllerIob = metric(loopIob?.num("iob"), loopIobTime, "Loop"),
                cob = metric(loop?.optJSONObject("cob")?.num("cob")?.takeIf { it >= 0 },
                    time(loop?.optJSONObject("cob"), loopTime ?: recordTime, "timestamp"), "Loop"),
                lastLoop = metric(if (loop != null) {
                    if (loop.str("failureReason") != null) "error" else "reported"
                } else null, loopTime, "Loop")
            ))
            val predictions = loop?.optJSONObject("predicted")
            val predictedValues = predictions?.optJSONArray("values")
            if (predictedValues != null && predictedValues.length() > 0) {
                val value = number(predictedValues.opt(predictedValues.length() - 1))?.takeIf { it > 0 }
                next = next.merge(DeviceMetrics(forecast = metric(value,
                    time(predictions, loopTime, "startDate", "timestamp"), "Loop")))
            }

            for (key in listOf("enacted", "suggested")) {
                val block = openaps?.optJSONObject(key) ?: continue
                val measured = time(block, recordTime, "timestamp", "time")
                next = next.merge(DeviceMetrics(
                    cob = metric(block.num("COB")?.takeIf { it >= 0 }, measured, "OpenAPS"),
                    forecast = metric(block.num("eventualBG")?.takeIf { it > 0 }, measured, "OpenAPS"),
                    lastLoop = metric("reported", measured, "OpenAPS")
                ))
            }
            // A recommendation is not delivered basal. A confirmed cancellation supersedes an older rate.
            for ((kind, block, fallback) in listOf(Triple("OpenAPS", openaps?.optJSONObject("enacted"), recordTime),
                Triple("Loop", loop?.optJSONObject("enacted"), loopTime))) {
                if (block == null || (block.bool("received") != true && block.bool("recieved") != true)) continue
                val rate = block.num("rate")?.takeIf { it >= 0 } ?: continue
                val duration = block.num("duration")?.takeIf { it >= 0 } ?: continue
                if (duration == 0.0 && rate != 0.0) continue
                next = next.merge(DeviceMetrics(tempBasal = metric(TempBasal(rate, duration),
                    time(block, fallback, "timestamp", "time"), kind)))
            }

            val battery = pump?.optJSONObject("battery")
            val pumpBattery = (battery?.num("percent") ?: pump?.num("batteryPercent"))
                ?.takeIf { it in 0.0..100.0 }?.let { BatteryMetric(it, "%") }
                ?: battery?.num("voltage")?.takeIf { it > 0 }?.let { BatteryMetric(it, "V") }
            val uploaderType = uploader?.str("type")?.uppercase(Locale.ROOT)
            val uploaderEligible = uploaderType == null || uploaderType == "PHONE"
            val uploaderBattery = if (uploaderEligible) {
                (uploader?.num("battery") ?: record.num("uploaderBattery"))?.takeIf { it in 0.0..100.0 }
                    ?.let { BatteryMetric(it, "%") }
                    ?: uploader?.num("batteryVoltage")?.takeIf { it > 0 }
                        ?.let { BatteryMetric(if (it > 1000) it / 1000 else it, "V") }
            } else null
            val reservoirNumber = pump?.num("reservoir")?.takeIf { it >= 0 }
            val reservoirOverride = pump?.str("reservoir_display_override")
                ?.takeIf { it.matches(Regex("[<>]?\\s*[0-9]+(?:[.,][0-9]+)?\\s*\\+?\\s*(?:[Uu])?")) }
            val reservoir = if (reservoirNumber != null || reservoirOverride != null)
                ReservoirMetric(reservoirNumber, reservoirOverride) else null
            val status = pump?.optJSONObject("status")
            val reportedStatus = status?.str("status")?.lowercase(Locale.ROOT)
            val state = when {
                status?.bool("suspended") == true -> "suspended"
                status?.bool("bolusing") == true -> "bolusing"
                reportedStatus in listOf("normal", "running", "active") -> "running"
                reportedStatus in listOf("suspended", "bolusing", "stopped", "error", "offline") -> reportedStatus
                status?.bool("suspended") == false -> "not suspended"
                else -> null
            }
            next = next.merge(DeviceMetrics(
                uploaderBattery = metric(uploaderBattery, time(uploader, recordTime, "timestamp"), "Uploader"),
                pumpBattery = metric(pumpBattery, time(battery, pumpTime, "timestamp"), "Pump"),
                reservoir = metric(reservoir, pumpTime, "Pump"),
                pumpState = metric(state, time(status, pumpTime, "timestamp"), "Pump")
            ))
            result = result.merge(next)
        }
        return result
    }
}
