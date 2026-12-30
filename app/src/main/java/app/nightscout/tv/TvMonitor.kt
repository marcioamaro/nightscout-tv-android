package app.nightscout.tv

import android.content.Intent
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.*
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlin.math.ceil

import android.view.ContextThemeWrapper

// Main-thread owner shared by the settings preview and the foreground service.
// The window must never inherit an Activity token or retain a destroyed screen.
internal class TvMonitor private constructor(context: Context) :
    ContextThemeWrapper(context, android.R.style.Theme_Material_NoActionBar) {
    companion object {
        private var instance: TvMonitor? = null
        fun get(context: Context): TvMonitor =
            instance ?: TvMonitor(context.applicationContext).also { instance = it }
        private const val MIN_WINDOW_WIDTH_DP = 30
        private const val DEVICE_REFRESH_MS = 5 * 60_000L
    }

    interface Preview {
        fun updateReadingUi()
        fun updateConnectionStatus()
    }

    private val previews = mutableSetOf<Preview>()
    private var running = false

    fun subscribe(preview: Preview) {
        previews.add(preview)
        startPolling()
        preview.updateReadingUi()
    }

    fun unsubscribe(preview: Preview) {
        previews.remove(preview)
        stopIfIdle()
    }

    fun startPolling() {
        if (running) return
        running = true
        refreshData()
        refreshDeviceData()
        scheduleAgeTick()
    }

    private fun stopIfIdle() {
        if (DisplayPolicy.needsPolling(previews.isNotEmpty(), overlayView != null)) return
        running = false
        refresh?.let { timer.removeCallbacks(it) }
        deviceRefresh?.let { timer.removeCallbacks(it) }
        ageTick?.let { timer.removeCallbacks(it) }
        // Ignore results from the previous session if reopened while requests finish.
        sourceGeneration++
    }

    private fun runOnUiThread(action: () -> Unit) {
        timer.post { action() }
    }

    private fun updateConnectionStatus() = previews.forEach { it.updateConnectionStatus() }

    private val prefs by lazy { getSharedPreferences("nightscout", MODE_PRIVATE) }
    private val io = Executors.newSingleThreadExecutor()
    private val deviceIo = Executors.newSingleThreadExecutor()
    private val timer = Handler(Looper.getMainLooper())
    private var glucoseInFlight = false
    private var deviceInFlight = false
    private var deviceRefresh: Runnable? = null
    var connectionError: String? = null
    var deviceError: String? = null
    private var activeSource: Pair<String, String>? = null
    private var sourceGeneration = 0L
    var overlayView: LinearLayout? = null
    private var overlayGlucose: TextView? = null
    private var overlayTrend: TextView? = null
    private var overlayDetail: TextView? = null
    private var overlayDetailScroll: ScrollView? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    var latest: Reading? = null
    var latestDeltaText: String? = null
    private var latestLoopMetrics = DeviceMetrics()
    private var refresh: Runnable? = null
    private var ageTick: Runnable? = null
    data class Reading(val sgv: Int, val timestamp: Long, val direction: String)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    fun thresholdKey(index: Int) = listOf("critical_low_mg", "low_mg", "high_mg", "critical_high_mg")[index]
    private fun thresholdDefault(index: Int) = floatArrayOf(55f, 70f, 180f, 250f)[index]
    fun thresholdMg(index: Int) = prefs.getFloat(thresholdKey(index), thresholdDefault(index))
    fun normalizeNightscoutBase(input: String): String {
        var base = input.trim().trimEnd('/')
        val suffixes = listOf("/api/v1/entries.json", "/api/v1/entries", "/api/v1")
        val suffix = suffixes.firstOrNull { base.endsWith(it, ignoreCase = true) }
        if (suffix != null) base = base.dropLast(suffix.length).trimEnd('/')
        return base
    }

    fun showFloatingWindow() {
        attachWindow()
        if (overlayView == null) return
        try {
            startForegroundService(Intent(this, OverlayService::class.java))
        } catch (_: RuntimeException) {
            removeFloatingWindow()
            Toast.makeText(this, "Android could not start the floating window service", Toast.LENGTH_LONG).show()
        }
    }

    fun attachWindow() {
        if (overlayView != null || overlayParams != null || !Settings.canDrawOverlays(this)) return
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            val marginPx = dp(prefs.getInt("overlay_margin_dp", 0).coerceIn(0, 30))
            setPadding(marginPx, marginPx, marginPx, marginPx)
            background = overlayPanelBackground(prefs.getInt("overlay_style", 0))
        }
        val readingRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        overlayTrend = TextView(this).apply {
            text = trendArrow(latest?.direction); textSize = 28f; gravity = Gravity.CENTER
            maxLines = 1; includeFontPadding = false; setPadding(0, 0, 0, 0)
            setTextColor(readingColor(latest?.sgv))
            setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
            paint.style = android.graphics.Paint.Style.FILL_AND_STROKE
            paint.strokeWidth = dp(1).toFloat()
            visibility = if (isGlucoseStale() || isGlucoseOutOfDisplayRange() || !prefs.getBoolean("overlay_show_trend", true)) View.GONE else View.VISIBLE
        }
        overlayGlucose = TextView(this).apply {
            text = glucoseDisplayText(); textSize = 24f; gravity = Gravity.CENTER
            maxLines = 1; includeFontPadding = false; setPadding(0, 0, 0, 0)
            setTextColor(glucoseDisplayColor())
            setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
        }
        // Wrap both values so the row can center them as one compact group.
        readingRow.addView(overlayGlucose, LinearLayout.LayoutParams(-2, -2))
        readingRow.addView(overlayTrend, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(3) })
        overlayDetail = TextView(this).apply {
            text = detail(overlay = true).trim()
            textSize = prefs.getInt("overlay_detail_font_sp", 10).coerceIn(1, 20).toFloat()
            gravity = Gravity.CENTER
            setTextColor(detailColor())
            includeFontPadding = false
            setPadding(0, 0, 0, 0); setLineSpacing(0f, 1f)
            setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
            visibility = if (text.isBlank()) View.GONE else View.VISIBLE
        }
        panel.addView(readingRow, LinearLayout.LayoutParams(-1, -2))
        val detailScroll = ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            isFocusable = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            setPadding(0, 0, 0, 0)
            addView(overlayDetail, FrameLayout.LayoutParams(-1, -2))
        }
        overlayDetailScroll = detailScroll
        panel.addView(detailScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val widthPx = fitOverlayWidthPx(resources.displayMetrics.widthPixels)
        val heightPx = requiredOverlayHeightPx(widthPx)
        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val savedX = prefs.getInt("overlay_x_dp", 24)
        val savedY = prefs.getInt("overlay_y_dp", -1)
        val position = prefs.getInt("overlay_position", 3).coerceIn(0, 4)
        val layout = WindowManager.LayoutParams(
            widthPx, heightPx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // Older versions stored X as a distance from the right edge.
            x = (screenWidth - widthPx - dp(savedX)).coerceIn(0, (screenWidth - widthPx).coerceAtLeast(0))
            y = (if (savedY >= 0) dp(savedY) else screenHeight - heightPx - dp(12))
                .coerceIn(0, (screenHeight - heightPx).coerceAtLeast(0))
        }
        updateFloatingWindowPosition(layout, position)
        overlayParams = layout
        overlayView = panel
        panel.alpha = prefs.getInt("opacity", 100) / 100f
        installWindowDrag(panel, layout)
        try {
            (getSystemService(WINDOW_SERVICE) as WindowManager).addView(panel, layout)
            persistFloatingWindowGeometry(layout)
        } catch (_: Exception) {
            detachWindow()
            Toast.makeText(this, "Could not open the floating window", Toast.LENGTH_LONG).show()
        }
    }

    private fun installWindowDrag(panel: View, layout: WindowManager.LayoutParams) {
        var startX = 0f; var startY = 0f; var originX = 0; var originY = 0
        panel.setOnTouchListener { _, event ->
            if (prefs.getInt("overlay_position", 3) != 4) return@setOnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { startX = event.rawX; startY = event.rawY; originX = layout.x; originY = layout.y; true }
                MotionEvent.ACTION_MOVE -> {
                    layout.x = (originX + (event.rawX - startX)).toInt()
                        .coerceIn(0, (resources.displayMetrics.widthPixels - layout.width).coerceAtLeast(0))
                    layout.y = (originY + (event.rawY - startY)).toInt()
                        .coerceIn(0, (resources.displayMetrics.heightPixels - layout.height).coerceAtLeast(0))
                    runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(overlayView, layout) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    persistFloatingWindowGeometry(layout)
                    true
                }
                else -> true
            }
        }
    }

    private fun updateOverlayTextSize(maxWidthPx: Int) {
        val marginPx = dp(prefs.getInt("overlay_margin_dp", 0).coerceIn(0, 30))
        val contentWidthPx = (maxWidthPx - marginPx * 2).coerceAtLeast(1)
        val desiredDp = prefs.getInt("overlay_glucose_font_dp", 48).coerceIn(8, 120).toFloat()
        overlayGlucose?.setTextSize(TypedValue.COMPLEX_UNIT_DIP, desiredDp)
        overlayTrend?.setTextSize(TypedValue.COMPLEX_UNIT_DIP, desiredDp * .75f)
        overlayDetail?.setTextSize(
            TypedValue.COMPLEX_UNIT_DIP,
            prefs.getInt("overlay_detail_font_sp", 10).coerceIn(1, 20).toFloat()
        )
        val readingWidth = (overlayGlucose?.paint?.measureText(overlayGlucose?.text?.toString().orEmpty()) ?: 0f) +
            if (overlayTrend?.visibility == View.VISIBLE) {
                (overlayTrend?.paint?.measureText(overlayTrend?.text?.toString().orEmpty()) ?: 0f) + dp(3)
            } else 0f
        if (readingWidth > contentWidthPx && readingWidth > 0f) {
            val fittedDp = desiredDp * contentWidthPx / readingWidth
            overlayGlucose?.setTextSize(TypedValue.COMPLEX_UNIT_DIP, fittedDp)
            overlayTrend?.setTextSize(TypedValue.COMPLEX_UNIT_DIP, fittedDp * .75f)
        }
    }

    private fun fitOverlayWidthPx(maxWidthPx: Int): Int {
        val screenWidthPx = maxOf(dp(MIN_WINDOW_WIDTH_DP), maxWidthPx)
        updateOverlayTextSize(screenWidthPx)
        var candidate = screenWidthPx
        repeat(5) {
            val measured = measureOverlayContentWidthPx(candidate)
            val next = maxOf(dp(MIN_WINDOW_WIDTH_DP), measured).coerceAtMost(screenWidthPx)
            if (next == candidate) return candidate
            candidate = next
        }
        return candidate
    }

    private fun measureOverlayContentWidthPx(availableWidthPx: Int): Int {
        val marginPx = dp(prefs.getInt("overlay_margin_dp", 0).coerceIn(0, 30))
        val contentWidthPx = (availableWidthPx - marginPx * 2).coerceAtLeast(1)
        val detailText = overlayDetail?.text?.toString()?.trim().orEmpty()
        val detailPaint = TextPaint(overlayDetail?.paint).apply {
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            textSize = prefs.getInt("overlay_detail_font_sp", 10).coerceIn(1, 20) * resources.displayMetrics.density
        }
        val detailLayout = if (detailText.isEmpty()) null else StaticLayout.Builder
            .obtain(detailText, 0, detailText.length, detailPaint, contentWidthPx)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .setLineSpacing(0f, 1f)
            .build()
        val detailWidth = detailLayout?.let { layout ->
            (0 until layout.lineCount).maxOfOrNull(layout::getLineWidth) ?: 0f
        } ?: 0f
        val readingWidth = (overlayGlucose?.paint?.measureText(overlayGlucose?.text?.toString().orEmpty()) ?: 0f) +
            if (overlayTrend?.visibility == View.VISIBLE) {
                (overlayTrend?.paint?.measureText(overlayTrend?.text?.toString().orEmpty()) ?: 0f) + dp(3)
            } else 0f
        val contentWidth = ceil(maxOf(detailWidth, readingWidth)).toInt()
        return contentWidth + marginPx * 2
    }

    private fun requiredOverlayHeightPx(widthPx: Int): Int {
        val density = resources.displayMetrics.density
        val marginPx = dp(prefs.getInt("overlay_margin_dp", 0).coerceIn(0, 30))
        val contentWidthPx = (widthPx - marginPx * 2).coerceAtLeast(1)
        val detailText = overlayDetail?.text?.toString()?.trim().orEmpty()
        overlayDetailScroll?.visibility = if (detailText.isEmpty()) View.GONE else View.VISIBLE
        val detailHeight = if (detailText.isEmpty()) 0 else {
            val paint = TextPaint(overlayDetail?.paint).apply {
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                textSize = prefs.getInt("overlay_detail_font_sp", 10).coerceIn(1, 20) * density
            }
            StaticLayout.Builder.obtain(detailText, 0, detailText.length, paint, contentWidthPx)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setIncludePad(false)
                .setLineSpacing(0f, 1f)
                .build()
                .height
        }
        val row = overlayGlucose?.parent?.let { it as? LinearLayout }
        row?.measure(
            View.MeasureSpec.makeMeasureSpec(contentWidthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val rowHeight = row?.measuredHeight ?: 0
        val required = rowHeight + detailHeight + marginPx * 2
        val screenHeight = resources.displayMetrics.heightPixels.coerceAtLeast(1)
        return required.coerceIn(1, screenHeight)
    }

    fun overlayPanelBackground(style: Int): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(8).toFloat()
        when (style.coerceIn(0, 2)) {
            1 -> setColor(backgroundColor())
            2 -> setColor(Color.TRANSPARENT)
            else -> {
                setColor(backgroundColor())
                setStroke(dp(1), Color.rgb(65, 91, 124))
            }
        }
    }

    private fun updateFloatingWindowPosition(layout: WindowManager.LayoutParams, position: Int) {
        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val maxX = (screenWidth - layout.width).coerceAtLeast(0)
        val maxY = (screenHeight - layout.height).coerceAtLeast(0)
        layout.gravity = Gravity.TOP or Gravity.START
        when (position.coerceIn(0, 4)) {
            0 -> { layout.x = 0; layout.y = 0 }
            1 -> { layout.x = maxX; layout.y = 0 }
            2 -> { layout.x = 0; layout.y = maxY }
            3 -> { layout.x = maxX; layout.y = maxY }
            else -> {
                layout.x = layout.x.coerceIn(0, maxX)
                layout.y = layout.y.coerceIn(0, maxY)
            }
        }
    }

    private fun persistFloatingWindowGeometry(layout: WindowManager.LayoutParams) {
        val density = resources.displayMetrics.density
        prefs.edit()
            .putInt("overlay_x_dp", ((resources.displayMetrics.widthPixels - layout.width - layout.x) / density).roundToInt().coerceAtLeast(0))
            .putInt("overlay_y_dp", (layout.y / density).roundToInt().coerceAtLeast(0))
            .apply()
    }

    fun removeFloatingWindow() {
        detachWindow()
        stopService(Intent(this, OverlayService::class.java))
    }

    fun detachWindow() {
        overlayView?.let { view -> runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeViewImmediate(view) } }
        overlayView = null; overlayGlucose = null; overlayTrend = null; overlayDetail = null
        overlayDetailScroll = null; overlayParams = null
        stopIfIdle()
        previews.forEach { it.updateReadingUi() }
    }

    private fun currentSource(): Pair<String, String> =
        normalizeNightscoutBase(prefs.getString("url", "").orEmpty()) to prefs.getString("token", "").orEmpty()

    fun ensureSource(): Pair<String, String> {
        val source = currentSource()
        if (source != activeSource) {
            activeSource = source
            sourceGeneration++
            latest = null
            latestDeltaText = null
            latestLoopMetrics = DeviceMetrics()
            connectionError = null
            deviceError = null
            updateReadingUi()
        }
        return source
    }

    fun refreshData() {
        if (!running) return
        val (base, token) = ensureSource()
        scheduleRefresh()
        if (base.isEmpty() || glucoseInFlight) return
        glucoseInFlight = true
        val generation = sourceGeneration
        io.execute {
            try {
                val array = readNightscoutArray(base, token, "entries.json?count=2")
                val values = (0 until array.length()).mapNotNull { i -> parseReading(array.optJSONObject(i)) }
                    .sortedByDescending { it.timestamp }
                val newestEntryTime = (0 until array.length()).mapNotNull { i ->
                    array.optJSONObject(i)?.takeIf { it.optString("type", "sgv").equals("sgv", true) }?.let(::readingTimestamp)
                }.maxOrNull()
                val newest = values.firstOrNull()
                val hasValidNewest = newest != null && (newestEntryTime == null || newest.timestamp >= newestEntryTime)
                runOnUiThread {
                    glucoseInFlight = false
                    if (!running) return@runOnUiThread
                    if (generation != sourceGeneration) { refreshData(); return@runOnUiThread }
                    if (newest != null && (latest == null || newest.timestamp >= latest!!.timestamp)) {
                        latest = newest
                        latestDeltaText = calculateGlucoKeeperDelta(values)
                    }
                    connectionError = if (hasValidNewest) null else "Latest glucose reading unavailable or invalid."
                    updateReadingUi()
                    updateConnectionStatus()
                }
            } catch (error: Exception) {
                val message = describeConnectionError(error)
                runOnUiThread {
                    glucoseInFlight = false
                    if (!running) return@runOnUiThread
                    if (generation != sourceGeneration) { refreshData(); return@runOnUiThread }
                    connectionError = message
                    updateReadingUi()
                    updateConnectionStatus()
                }
            }
        }
    }

    private fun hasDeviceMetricsEnabled(): Boolean = listOf(
        "overlay_show_iob", "overlay_show_cob", "overlay_show_loop_update",
        "overlay_show_pump_battery", "overlay_show_reservoir", "overlay_show_basal",
        "overlay_show_pump_state", "overlay_show_forecast"
    ).any { prefs.getBoolean(it, false) } ||
        prefs.getBoolean("overlay_show_uploader_battery", prefs.getBoolean("overlay_show_phone_battery", false))

    fun refreshDeviceData() {
        if (!running) return
        val (base, token) = ensureSource()
        deviceRefresh?.let { timer.removeCallbacks(it) }
        deviceRefresh = null
        if (base.isEmpty() || !hasDeviceMetricsEnabled()) {
            deviceError = null
            return
        }
        deviceRefresh = Runnable { refreshDeviceData() }
        timer.postDelayed(deviceRefresh!!, DEVICE_REFRESH_MS)
        if (deviceInFlight) return
        deviceInFlight = true
        val generation = sourceGeneration
        deviceIo.execute {
            try {
                val array = readNightscoutArray(base, token, "devicestatus.json?count=100")
                val parsed = NightscoutDeviceStatus.parse(array, System.currentTimeMillis())
                runOnUiThread {
                    deviceInFlight = false
                    if (!running) return@runOnUiThread
                    if (generation != sourceGeneration) { refreshDeviceData(); return@runOnUiThread }
                    latestLoopMetrics = latestLoopMetrics.merge(parsed)
                    deviceError = null
                    updateReadingUi()
                    updateConnectionStatus()
                }
            } catch (error: Exception) {
                val message = describeConnectionError(error)
                runOnUiThread {
                    deviceInFlight = false
                    if (!running) return@runOnUiThread
                    if (generation != sourceGeneration) { refreshDeviceData(); return@runOnUiThread }
                    // A revoked permission or missing endpoint must not continue displaying cached device information.
                    if (error is NightscoutHttpException && error.statusCode in listOf(401, 403, 404)) {
                        latestLoopMetrics = DeviceMetrics()
                    }
                    deviceError = "Device status: $message"
                    updateReadingUi()
                    updateConnectionStatus()
                }
            }
        }
    }

    private fun readNightscoutArray(base: String, token: String, endpoint: String): JSONArray {
        val conn = (URL("$base/api/v1/$endpoint").openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000; readTimeout = 10000; requestMethod = "GET"
            useCaches = false
            setRequestProperty("Accept", "application/json")
            if (token.isNotBlank()) {
                setRequestProperty("api-secret", sha1(token))
                setRequestProperty("Authorization", "Bearer $token")
            }
        }
        val body = try {
            val code = conn.responseCode
            if (code !in 200..299) throw NightscoutHttpException(code)
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally { conn.disconnect() }
        val response = body.trim().removePrefix("\uFEFF").trimStart()
        if (!response.startsWith("[")) {
            if (response.startsWith("<")) throw NightscoutResponseException("URL error: server returned HTML, not Nightscout JSON.")
            throw NightscoutResponseException("Unexpected Nightscout response: expected a JSON array.")
        }
        return JSONArray(response)
    }

    private class NightscoutHttpException(val statusCode: Int) : Exception()
    private class NightscoutResponseException(val diagnostic: String) : Exception()

    private fun describeConnectionError(error: Exception): String = when (error) {
        is NightscoutResponseException -> error.diagnostic
        is NightscoutHttpException -> when (error.statusCode) {
            401 -> "HTTP 401: invalid token or API secret."
            403 -> "HTTP 403: Nightscout denied access. Check the token permissions."
            404 -> "HTTP 404: route not found. Check the Nightscout base URL."
            429 -> "HTTP 429: too many requests. Try again shortly."
            else -> "Nightscout returned HTTP ${error.statusCode}."
        }
        is java.net.UnknownHostException -> "DNS error: server not found. Check the URL and TV network."
        is java.net.SocketTimeoutException -> "Timeout: Nightscout took too long to respond."
        is javax.net.ssl.SSLHandshakeException -> "TLS error: the server's HTTPS certificate could not be verified."
        is java.net.ConnectException -> "Connection refused by the Nightscout server."
        is java.net.MalformedURLException -> "Invalid URL. Use a base address starting with http:// or https://."
        else -> "Network error: ${error.localizedMessage ?: error.javaClass.simpleName}"
    }

    private fun readingTimestamp(obj: org.json.JSONObject): Long? {
        return NightscoutDeviceStatus.timestamp(obj.opt("date"))
            ?: NightscoutDeviceStatus.timestamp(obj.opt("dateString"))
    }

    private fun parseReading(obj: org.json.JSONObject?): Reading? {
        if (obj == null || !obj.has("sgv") || obj.isNull("sgv")) return null
        val type = obj.optString("type", "sgv")
        if (type.isNotEmpty() && !type.equals("sgv", ignoreCase = true)) return null
        val time = readingTimestamp(obj)?.takeIf { it in 1..System.currentTimeMillis() } ?: return null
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

    private fun calculateGlucoKeeperDelta(readings: List<Reading>): String? {
        val ordered = readings.filter { it.sgv > 0 }.sortedByDescending { it.timestamp }
        val latest = ordered.getOrNull(0) ?: return null
        val previous = ordered.getOrNull(1) ?: return null
        if (latest.sgv !in 40..399 || previous.sgv !in 40..399) return null
        val elapsed = latest.timestamp - previous.timestamp
        if (elapsed <= 0L || elapsed > 10 * 60_000L) return null

        val delta = latest.sgv - previous.sgv
        if (prefs.getString("unit", "mg") != "mmol") {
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

    private fun scheduleRefresh() {
        refresh?.let { timer.removeCallbacks(it) }
        if (!running) return
        refresh = Runnable { refreshData() }
        val minutes = listOf(1, 2, 5, 10)[prefs.getInt("refresh_interval", 0).coerceIn(0, 3)]
        timer.postDelayed(refresh!!, minutes * 60_000L)
    }

    fun updateReadingUi() {
        previews.forEach { it.updateReadingUi() }
        if (overlayView == null) return
        if (!Settings.canDrawOverlays(this)) {
            removeFloatingWindow()
            return
        }
        overlayGlucose?.text = glucoseDisplayText()
        overlayGlucose?.setTextColor(glucoseDisplayColor())
        overlayTrend?.text = trendArrow(latest?.direction)
        overlayTrend?.setTextColor(readingColor(latest?.sgv))
        overlayTrend?.visibility = if (isGlucoseStale() || isGlucoseOutOfDisplayRange() || !prefs.getBoolean("overlay_show_trend", true)) View.GONE else View.VISIBLE
        overlayDetail?.text = detail(overlay = true).trim()
        overlayDetail?.setTextColor(if (connectionError != null || deviceError != null) Color.rgb(255, 190, 70) else detailColor())
        overlayDetail?.visibility = if (overlayDetail?.text.isNullOrBlank()) View.GONE else View.VISIBLE
        refreshOverlayGeometry()
    }

    fun refreshOverlayGeometry() {
        val params = overlayParams ?: return
        val marginPx = dp(prefs.getInt("overlay_margin_dp", 0).coerceIn(0, 30))
        overlayView?.setPadding(marginPx, marginPx, marginPx, marginPx)
        params.width = fitOverlayWidthPx(resources.displayMetrics.widthPixels)
        params.height = requiredOverlayHeightPx(params.width)
        updateFloatingWindowPosition(params, prefs.getInt("overlay_position", 3))
        runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(overlayView, params) }
        persistFloatingWindowGeometry(params)
    }

    fun detail(overlay: Boolean = false): String {
        val reading = latest
        val now = System.currentTimeMillis()
        val stale = isGlucoseStale()
        val mmol = prefs.getString("unit", "mg") == "mmol"
        val unit = if (mmol) "mmol/L" else "mg/dL"
        val showUnit = reading != null && (!overlay || prefs.getBoolean("overlay_show_unit", true))
        val showDelta = reading != null && !stale && (!overlay || prefs.getBoolean("overlay_show_delta", true))
        val deltaText = latestDeltaText ?: "—"
        val unitAndDelta = when {
            showUnit && showDelta -> "$deltaText $unit"
            showUnit -> unit
            showDelta -> deltaText
            else -> null
        }
        val age = reading?.let {
            val minutes = ((now - it.timestamp).coerceAtLeast(0) + 30_000L) / 60_000L
            if (minutes < 60) "$minutes min ago" else "${minutes / 60} hr ${minutes % 60} min ago"
        }?.takeIf { DisplayPolicy.showAge(overlay, stale, prefs.getBoolean("overlay_show_age", true)) }
        val metrics = latestLoopMetrics
        fun format(value: Double, places: Int) = String.format(Locale.getDefault(), "%.${places}f", value)
        fun line(enabled: Boolean, label: String, value: String?) =
            if (overlay && enabled) "$label ${value ?: "—"}" else null
        fun enabled(key: String) = prefs.getBoolean("overlay_show_$key", false)
        fun battery(value: TimedMetric<BatteryMetric>?): String? = value?.fresh(now, 30)?.value?.let {
            "${format(it.amount, if (it.unit == "%") 0 else 2)}${if (it.unit == "%") "%" else " V"}"
        }
        val controller = metrics.controllerIob?.fresh(now, 30)
        val pumpIob = metrics.pumpIob?.fresh(now, 30)
        val bolusIob = metrics.pumpBolusIob?.fresh(now, 30)
        val iob = controller ?: pumpIob ?: bolusIob
        val iobLabel = if (controller != null) "IOB" else if (pumpIob != null) "Pump IOB" else if (bolusIob != null) "Bolus IOB" else "IOB"
        val loopAge = metrics.lastLoop?.fresh(now, 15)?.let {
            val m = (now - it.timestamp) / 60_000
            if (it.value == "error") "error (${m}m)" else if (m < 1) "now" else "${m}m"
        }
        val reservoir = metrics.reservoir?.fresh(now, 30)?.value?.let {
            it.display?.let { display -> if (display.endsWith("U", true)) display else "$display U" }
                ?: it.amount?.let { amount -> "${format(amount, 1)} U" }
        }
        val forecast = metrics.forecast?.fresh(now, 10)?.value?.let {
            if (mmol) "${format(it / 18.0156, 1)} mmol/L" else "${format(it, 0)} mg/dL"
        }
        val lines = listOfNotNull(
            line(enabled("iob"), iobLabel, iob?.value?.let { "${format(it, 2)} U" }),
            line(enabled("cob"), "COB", metrics.cob?.fresh(now, 10)?.value?.let { "${format(it, 1)} g" }),
            line(enabled("loop_update"), "Loop", loopAge),
            line(prefs.getBoolean("overlay_show_uploader_battery", prefs.getBoolean("overlay_show_phone_battery", false)),
                "Uploader Batt.", battery(metrics.uploaderBattery)),
            line(enabled("pump_battery"), "Pump batt", battery(metrics.pumpBattery)),
            line(enabled("reservoir"), "Reservoir", reservoir),
            line(enabled("basal"), "Temp basal", metrics.activeTempBasal(now)?.value?.let { "${format(it.rate, 3)} U/h" }),
            line(enabled("pump_state"), "Pump", metrics.pumpState?.fresh(now, 15)?.value),
            line(enabled("forecast"), "Forecast", forecast),
            connectionError, deviceError?.takeIf { overlay && hasDeviceMetricsEnabled() }
        )
        return (listOfNotNull(if (overlay && stale) "Reading is stale" else null, unitAndDelta, age) + lines).joinToString("\n")
            .ifBlank { if (!overlay && reading == null) "Configure Nightscout below" else "" }
    }

    fun isGlucoseStale(): Boolean = DisplayPolicy.isStale(
        latest?.timestamp, System.currentTimeMillis(), prefs.getInt("stale_after_index", 2)
    )

    private fun scheduleAgeTick() {
        ageTick?.let { timer.removeCallbacks(it) }
        if (!running) return
        ageTick = Runnable {
            updateReadingUi()
            scheduleAgeTick()
        }
        timer.postDelayed(ageTick!!, 60_000)
    }

    fun glucoseDisplayText(): String = when {
        latest == null -> "—"
        isGlucoseStale() -> "---"
        latest!!.sgv < 40 -> "LOW"
        latest!!.sgv > 399 -> "HIGH"
        else -> formatOverlayGlucose(latest!!)
    }

    fun isGlucoseOutOfDisplayRange(): Boolean = latest?.sgv?.let { it < 40 || it > 399 } == true

    fun glucoseDisplayColor(): Int = if (isGlucoseStale()) Color.RED else readingColor(latest?.sgv)

    fun readingColor(sgv: Int?): Int = when (prefs.getInt("text_color", 0)) {
        1 -> Color.WHITE
        2 -> Color.CYAN
        3 -> Color.rgb(112, 230, 165)
        4 -> Color.YELLOW
        5 -> Color.rgb(255, 190, 70)
        6 -> Color.RED
        else -> glucoseColor(sgv)
    }

    fun detailColor(): Int = when (prefs.getInt("text_color", 0)) {
        1 -> Color.WHITE
        2 -> Color.CYAN
        3 -> Color.rgb(112, 230, 165)
        4 -> Color.YELLOW
        5 -> Color.rgb(255, 190, 70)
        6 -> Color.RED
        else -> Color.LTGRAY
    }

    fun backgroundColor(): Int = when (prefs.getInt("background_color", 0)) {
        1 -> Color.rgb(8, 20, 38)
        2 -> Color.rgb(28, 28, 28)
        else -> Color.BLACK
    }

    private fun formatOverlayGlucose(reading: Reading): String = if (prefs.getString("unit", "mg") == "mmol")
        String.format(Locale.getDefault(), "%.1f", reading.sgv / 18.0182) else reading.sgv.toString()

    fun trendArrow(direction: String?): String = when (direction?.trim()?.lowercase(Locale.ROOT)) {
        "doubleup" -> "⇈"
        "singleup" -> "↑"
        "fortyfiveup" -> "↗"
        "flat" -> "→"
        "fortyfivedown" -> "↘"
        "singledown" -> "↓"
        "doubledown" -> "⇊"
        else -> ""
    }

    private fun sha1(value: String): String = MessageDigest.getInstance("SHA-1")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    fun glucoseColor(sgv: Int?): Int = when {
        sgv == null -> Color.WHITE
        else -> glucoseColor(sgv.toFloat(), (0..3).map(::thresholdMg))
    }

    fun glucoseColor(sgv: Float, thresholds: List<Float>): Int = when {
        sgv < thresholds[0] -> Color.rgb(255, 72, 72)
        sgv < thresholds[1] -> Color.rgb(255, 190, 70)
        sgv > thresholds[3] -> Color.rgb(255, 72, 72)
        sgv > thresholds[2] -> Color.rgb(255, 190, 70)
        else -> Color.rgb(112, 230, 165)
    }

}