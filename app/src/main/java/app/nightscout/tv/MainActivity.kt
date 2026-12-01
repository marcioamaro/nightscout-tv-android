package app.nightscout.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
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

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("nightscout", MODE_PRIVATE) }
    private val io = Executors.newSingleThreadExecutor()
    private var root: LinearLayout? = null
    private var glucoseText: TextView? = null
    private var trendText: TextView? = null
    private var detailText: TextView? = null
    private var overlayView: LinearLayout? = null
    private var overlayGlucose: TextView? = null
    private var overlayTrend: TextView? = null
    private var overlayDetail: TextView? = null
    private var statusMessage: TextView? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var resizeEdges = 0
    private var resizeStartX = 0f
    private var resizeStartY = 0f
    private var resizeStartWidth = 0
    private var resizeStartHeight = 0
    private var resizeStartWindowX = 0
    private var resizeStartWindowY = 0
    private var latest: Reading? = null
    private var prior: Reading? = null
    private var refresh: Runnable? = null
    private var pendingOverlay = false

    data class Reading(val sgv: Int, val timestamp: Long, val direction: String)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        render()
        refreshData()
        promptOverlayPermissionOnFirstLaunch()
    }

    private fun render() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(12), dp(32), dp(12))
            setBackgroundColor(Color.BLACK)
        }
        root = page
        val readingRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        trendText = TextView(this).apply {
            text = trendArrow(latest?.direction); textSize = 82f; gravity = Gravity.CENTER
            setTextColor(glucoseColor(latest?.sgv))
        }
        glucoseText = TextView(this).apply {
            text = latest?.let(::formatOverlayGlucose) ?: "—"
            textSize = 96f
            gravity = Gravity.CENTER
            setTextColor(glucoseColor(latest?.sgv))
        }
        readingRow.addView(glucoseText, LinearLayout.LayoutParams(-2, -2))
        readingRow.addView(trendText, LinearLayout.LayoutParams(-2, -2))
        detailText = TextView(this).apply {
            text = detail()
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(Color.LTGRAY)
            maxLines = 2
        }
        val readingSummary = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        readingSummary.addView(readingRow, LinearLayout.LayoutParams(-1, -2))
        readingSummary.addView(detailText, LinearLayout.LayoutParams(-1, -2))
        val settingsContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        val settingsScroll = ScrollView(this).apply { addView(settingsContent) }
        addSettings(settingsContent, readingSummary)
        page.addView(settingsScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(page)
    }

    private fun addSettings(page: LinearLayout, readingSummary: View) {
        val floating = Button(this).apply {
            text = if (overlayView == null) "Open floating window" else "Close floating window"
            isAllCaps = false
            textSize = 16f
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(20, 119, 210))
        }
        floating.setOnClickListener {
            if (overlayView == null) openFloatingWindow() else removeFloatingWindow()
            floating.text = if (overlayView == null) "Open floating window" else "Close floating window"
        }
        val columns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        val connectionColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val settingsColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        columns.addView(connectionColumn, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
        columns.addView(settingsColumn, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        page.addView(columns, LinearLayout.LayoutParams(-1, -2))
        connectionColumn.addView(readingSummary, LinearLayout.LayoutParams(-1, -2))
        connectionColumn.addView(floating, params(width = -1, bottom = 12))

        val connectionCard = settingsCard()
        connectionCard.addView(sectionLabel("NIGHTSCOUT CONNECTION"), params(bottom = 12))
        val accessFields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        accessFields.addView(settingLabel("Server URL"), params(bottom = 4))

        val url = EditText(this).apply {
            setSingleLine(true)
            hint = "Nightscout URL (https://...)"
            setText(prefs.getString("url", ""))
            textSize = 15f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = fieldBackground(false)
        }
        url.imeOptions = EditorInfo.IME_ACTION_NEXT
        enableTvKeyboard(url)
        accessFields.addView(url, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(10) })
        accessFields.addView(settingLabel("Access token"), params(bottom = 4))

        val token = EditText(this).apply {
            setSingleLine(true)
            hint = "Token (optional)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_DONE
            setText(prefs.getString("token", ""))
            textSize = 15f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = fieldBackground(false)
        }
        enableTvKeyboard(token)
        val tokenRow = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.START }
        tokenRow.addView(token, LinearLayout.LayoutParams(-1, dp(48)))
        val visibility = Button(this).apply {
            text = "Show token"; isAllCaps = false; contentDescription = "Show or hide token"
            textSize = 12f
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(38, 53, 72))
        }
        visibility.setOnClickListener {
            val cursor = token.selectionStart.coerceAtLeast(0)
            val currentlyVisible = token.inputType == (android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)
            token.inputType = android.text.InputType.TYPE_CLASS_TEXT or if (currentlyVisible)
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD else android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            token.setSelection(cursor.coerceAtMost(token.text.length))
            visibility.text = if (currentlyVisible) "Show token" else "Hide token"
            token.requestFocus()
            requestKeyboard(token)
        }
        tokenRow.addView(visibility, LinearLayout.LayoutParams(dp(110), dp(40)).apply { topMargin = dp(6) })
        accessFields.addView(tokenRow, params(width = -1, bottom = 4))
        val configureAccess = Button(this).apply {
            text = "Configure access again"
            isAllCaps = false
            textSize = 14f
            this.visibility = if (prefs.getLong("saved_at", 0L) > 0L) View.VISIBLE else View.GONE
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(38, 53, 72))
        }
        configureAccess.setOnClickListener {
            accessFields.visibility = View.VISIBLE
            configureAccess.visibility = View.GONE
            url.requestFocus()
            requestKeyboard(url)
        }
        if (prefs.getLong("saved_at", 0L) > 0L) accessFields.visibility = View.GONE
        connectionCard.addView(accessFields, LinearLayout.LayoutParams(-1, -2))
        connectionCard.addView(configureAccess, params(width = -1, top = 6))
        connectionColumn.addView(connectionCard, LinearLayout.LayoutParams(-1, -2))

        val controls = settingsCard()
        controls.addView(sectionLabel("UNITS AND GLUCOSE RANGES"), params(bottom = 8))
        val unitRow = LinearLayout(this).apply { gravity = Gravity.CENTER; orientation = LinearLayout.HORIZONTAL }
        unitRow.addView(settingLabel("Units"), LinearLayout.LayoutParams(dp(130), dp(56)))
        val unit = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("mg/dL", "mmol/L"))
            setSelection(if (prefs.getString("unit", "mg") == "mmol") 1 else 0)
        }
        unitRow.addView(unit, LinearLayout.LayoutParams(dp(160), dp(56)))
        controls.addView(unitRow)
        controls.addView(settingLabel("Color thresholds"), params(top = 6, bottom = 4))
        val thresholds = (0..3).map { index -> thresholdInput(index, unit.selectedItemPosition == 1) }
        val limits = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        val limitRows = listOf("Critical low", "Low", "High", "Critical high")
        limitRows.chunked(2).forEachIndexed { row, labels ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            labels.forEachIndexed { col, label ->
                val i = row * 2 + col
                val cell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
                cell.addView(TextView(this@MainActivity).apply {
                    text = label; textSize = 12f; setTextColor(Color.LTGRAY); gravity = Gravity.CENTER
                })
                cell.addView(thresholds[i], LinearLayout.LayoutParams(dp(112), dp(48)))
                line.addView(cell, LinearLayout.LayoutParams(dp(124), -2))
            }
            limits.addView(line)
        }
        controls.addView(limits)
        val opacityControls = LinearLayout(this).apply { gravity = Gravity.CENTER; orientation = LinearLayout.HORIZONTAL }
        val opacityLabel = TextView(this).apply { text = "Opacity"; textSize = 14f; setTextColor(Color.LTGRAY); gravity = Gravity.CENTER }
        opacityControls.addView(opacityLabel, LinearLayout.LayoutParams(dp(82), dp(48)))
        val opacityValue = TextView(this).apply {
            text = "${prefs.getInt("opacity", 100)}%"; textSize = 12f
            setTextColor(Color.rgb(115, 185, 255)); gravity = Gravity.CENTER
        }
        opacityControls.addView(opacityValue, LinearLayout.LayoutParams(dp(40), dp(48)))
        val opacity = SeekBar(this).apply {
            max = 100
            progress = prefs.getInt("opacity", 100)
        }
        opacityControls.addView(opacity, LinearLayout.LayoutParams(0, dp(48), 1f))
        val preview = Button(this).apply {
            text = "Preview"; textSize = 12f; isAllCaps = false
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(38, 53, 72))
        }
        preview.setOnClickListener {
            val levels = readThresholds(thresholds, unit.selectedItemPosition == 1)
            if (levels == null) {
                statusMessage?.apply { text = "Check the thresholds before previewing."; setTextColor(Color.rgb(255, 190, 70)) }
                return@setOnClickListener
            }
            showRangePreview(levels, unit.selectedItemPosition == 1, opacity.progress)
        }
        opacityControls.addView(preview, LinearLayout.LayoutParams(dp(76), dp(44)))
        controls.addView(opacityControls)
        var windowWidthDp = prefs.getInt("overlay_width_dp", DEFAULT_WINDOW_SIZE_DP).coerceIn(MIN_WINDOW_SIZE_DP, MAX_WINDOW_SIZE_DP)
        var windowHeightDp = prefs.getInt("overlay_height_dp", DEFAULT_WINDOW_SIZE_DP).coerceIn(MIN_WINDOW_SIZE_DP, MAX_WINDOW_SIZE_DP)
        controls.addView(settingLabel("Window size"), params(top = 6, bottom = 2))
        val widthSeek = dimensionSliderRow(controls, "Width", windowWidthDp, "overlay_width_dp") { value ->
            windowWidthDp = value
            updateFloatingWindowSize(windowWidthDp, windowHeightDp)
        }
        val heightSeek = dimensionSliderRow(controls, "Height", windowHeightDp, "overlay_height_dp") { value ->
            windowHeightDp = value
            updateFloatingWindowSize(windowWidthDp, windowHeightDp)
        }
        opacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, value: Int, fromUser: Boolean) {
                overlayView?.alpha = value.coerceIn(0, 100) / 100f
                opacityValue.text = " ${value}%"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) { prefs.edit().putInt("opacity", seekBar?.progress ?: 100).apply() }
        })
        settingsColumn.addView(controls, LinearLayout.LayoutParams(-1, -2))
        unit.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            private var initial = true
            private var currentMmol = unit.selectedItemPosition == 1
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (initial) { initial = false; return }
                val newMmol = position == 1
                if (newMmol != currentMmol) {
                    thresholds.forEachIndexed { i, field ->
                        val mg = parseThresholdMg(field.text.toString(), currentMmol) ?: thresholdMg(i)
                        field.setText(formatThreshold(mg, newMmol))
                    }
                    currentMmol = newMmol
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER }
        val save = Button(this).apply {
            text = "Save changes"; isAllCaps = false
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(20, 119, 210))
        }
        save.setOnClickListener {
            val enteredUrl = url.text.toString().trim()
            val base = normalizeNightscoutBase(enteredUrl)
            if (enteredUrl.isNotBlank() && !base.startsWith("https://", ignoreCase = true) && !base.startsWith("http://", ignoreCase = true)) {
                statusMessage?.apply { text = "The URL must start with http:// or https://."; setTextColor(Color.rgb(255, 190, 70)) }
                return@setOnClickListener
            }
            val isMmol = unit.selectedItemPosition == 1
            val limitsMg = readThresholds(thresholds, isMmol)
            if (limitsMg == null) {
                statusMessage?.apply { text = "Invalid thresholds. Use: critical low < low < high < critical high."; setTextColor(Color.rgb(255, 190, 70)) }
                return@setOnClickListener
            }
            val editor = prefs.edit().putString("url", base).putString("token", token.text.toString().trim())
                .putString("unit", if (isMmol) "mmol" else "mg")
                .putInt("opacity", opacity.progress)
                .putInt("overlay_width_dp", widthSeek.progress + MIN_WINDOW_SIZE_DP)
                .putInt("overlay_height_dp", heightSeek.progress + MIN_WINDOW_SIZE_DP)
                .putLong("saved_at", System.currentTimeMillis())
            limitsMg.forEachIndexed { i, value -> editor.putFloat(thresholdKey(i), value) }
            if (!editor.commit()) {
                statusMessage?.apply { text = "Could not save settings."; setTextColor(Color.rgb(255, 72, 72)) }
                Toast.makeText(this, "Failed to save settings", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            overlayView?.alpha = opacity.progress / 100f
            accessFields.visibility = View.GONE
            configureAccess.visibility = View.VISIBLE
            refreshData()
            updateReadingUi()
            statusMessage?.apply { text = "Settings saved on this device."; setTextColor(Color.rgb(112, 230, 165)) }
            Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show()
        }
        actions.addView(save)
        settingsColumn.addView(actions)
        statusMessage = TextView(this).apply {
            text = if (prefs.getLong("saved_at", 0L) > 0L) "Settings saved on this device." else "Edit the options and save to keep your changes."
            textSize = 13f; gravity = Gravity.CENTER; setTextColor(Color.rgb(150, 162, 178))
        }
        settingsColumn.addView(statusMessage, params(top = 4))
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun settingsCard() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(22), dp(16), dp(22), dp(16))
        background = GradientDrawable().apply {
            setColor(Color.rgb(12, 17, 25)); cornerRadius = dp(16).toFloat()
            setStroke(dp(1), Color.rgb(38, 52, 70))
        }
    }

    private fun sectionLabel(text: String) = TextView(this).apply {
        this.text = text; textSize = 14f; letterSpacing = .12f
        setTextColor(Color.rgb(115, 185, 255)); gravity = Gravity.START or Gravity.CENTER_VERTICAL
    }

    private fun settingLabel(text: String) = TextView(this).apply {
        this.text = text; textSize = 14f; setTextColor(Color.rgb(180, 191, 205))
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
    }

    private fun fieldBackground(focused: Boolean) = GradientDrawable().apply {
        setColor(if (focused) Color.rgb(20, 31, 45) else Color.rgb(16, 23, 33))
        cornerRadius = dp(8).toFloat()
        setStroke(dp(if (focused) 2 else 1), if (focused) Color.rgb(80, 165, 255) else Color.rgb(48, 64, 84))
    }

    private fun dimensionSliderRow(
        parent: LinearLayout,
        label: String,
        currentDp: Int,
        preferenceKey: String,
        onChanged: (Int) -> Unit
    ): SeekBar {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(settingLabel(label), LinearLayout.LayoutParams(dp(92), dp(48)))
        val value = TextView(this).apply {
            text = "$currentDp dp"; textSize = 13f; gravity = Gravity.CENTER
            setTextColor(Color.rgb(115, 185, 255))
        }
        val seek = SeekBar(this).apply {
            max = MAX_WINDOW_SIZE_DP - MIN_WINDOW_SIZE_DP
            progress = currentDp.coerceIn(MIN_WINDOW_SIZE_DP, MAX_WINDOW_SIZE_DP) - MIN_WINDOW_SIZE_DP
        }
        row.addView(seek, LinearLayout.LayoutParams(0, dp(48), 1f))
        row.addView(value, LinearLayout.LayoutParams(dp(58), dp(48)))
        parent.addView(row)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val size = progress + MIN_WINDOW_SIZE_DP
                value.text = "$size dp"
                onChanged(size)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                prefs.edit().putInt(preferenceKey, (seekBar?.progress ?: 0) + MIN_WINDOW_SIZE_DP).apply()
            }
        })
        return seek
    }

    private fun enableTvKeyboard(field: EditText) {
        field.setShowSoftInputOnFocus(true)
        field.setOnFocusChangeListener { view, focused ->
            field.background = fieldBackground(focused)
            if (focused) view.postDelayed({ requestKeyboard(field) }, 180)
        }
        field.setOnClickListener { requestKeyboard(field) }
    }

    private fun requestKeyboard(field: EditText) {
        field.requestFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun params(width: Int = -2, top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(width, -2).apply {
        topMargin = top; bottomMargin = bottom
    }

    private fun thresholdKey(index: Int) = listOf("critical_low_mg", "low_mg", "high_mg", "critical_high_mg")[index]
    private fun thresholdDefault(index: Int) = floatArrayOf(55f, 70f, 180f, 250f)[index]
    private fun thresholdMg(index: Int) = prefs.getFloat(thresholdKey(index), thresholdDefault(index))

    private fun thresholdInput(index: Int, mmol: Boolean) = EditText(this).apply {
        setSingleLine(true)
        inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        textSize = 18f; gravity = Gravity.CENTER
        setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
        setPadding(8, 4, 8, 4); setBackgroundColor(Color.rgb(28, 37, 52))
        setText(formatThreshold(thresholdMg(index), mmol))
    }

    private fun formatThreshold(mg: Float, mmol: Boolean): String = if (mmol)
        String.format(Locale.getDefault(), "%.1f", mg / 18.0182f) else mg.roundToInt().toString()

    private fun parseThresholdMg(text: String, mmol: Boolean): Float? = text.trim().replace(',', '.')
        .toFloatOrNull()?.let { if (mmol) it * 18.0182f else it }

    private fun readThresholds(fields: List<EditText>, mmol: Boolean): List<Float>? {
        val values = fields.map { parseThresholdMg(it.text.toString(), mmol) }
        if (values.any { it == null || !it.isFinite() || it <= 0f }) return null
        val finiteValues = values.map { it!! }
        if (finiteValues.zipWithNext().any { (low, high) -> low >= high }) return null
        return finiteValues
    }

    private fun normalizeNightscoutBase(input: String): String {
        var base = input.trim().trimEnd('/')
        val suffixes = listOf("/api/v1/entries.json", "/api/v1/entries", "/api/v1")
        val suffix = suffixes.firstOrNull { base.endsWith(it, ignoreCase = true) }
        if (suffix != null) base = base.dropLast(suffix.length).trimEnd('/')
        return base
    }

    private fun showRangePreview(levels: List<Float>, mmol: Boolean, opacity: Int) {
        val samples = listOf(
            "Critical low" to (levels[0] - 5f).coerceAtLeast(1f),
            "Low" to ((levels[0] + levels[1]) / 2f),
            "In range" to ((levels[1] + levels[2]) / 2f),
            "High" to ((levels[2] + levels[3]) / 2f),
            "Critical high" to (levels[3] + 5f)
        )
        val previewCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.BLACK); cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.rgb(48, 64, 84))
            }
            alpha = opacity.coerceIn(0, 100) / 100f
        }
        samples.forEach { (label, valueMg) ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(this@MainActivity).apply {
                text = label; textSize = 15f; setTextColor(Color.LTGRAY)
            }, LinearLayout.LayoutParams(0, dp(48), 1f))
            row.addView(TextView(this@MainActivity).apply {
                text = if (mmol) String.format(Locale.getDefault(), "%.1f mmol/L", valueMg / 18.0182f)
                    else "${valueMg.roundToInt()} mg/dL"
                textSize = 18f; gravity = Gravity.END or Gravity.CENTER_VERTICAL
                setTextColor(glucoseColor(valueMg, levels))
            })
            previewCard.addView(row)
        }
        AlertDialog.Builder(this)
            .setTitle("Glucose range preview · ${opacity}%")
            .setView(previewCard)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun promptOverlayPermissionOnFirstLaunch() {
        if (Settings.canDrawOverlays(this) || prefs.getBoolean("overlay_prompted", false)) return
        prefs.edit().putBoolean("overlay_prompted", true).apply()
        AlertDialog.Builder(this)
            .setTitle("Allow floating window")
            .setMessage("To keep glucose visible over other TV apps, allow Nightscout TV to display over other apps.")
            .setPositiveButton("Open permission settings") { _, _ -> launchOverlaySettings(false) }
            .setNegativeButton("Not now", null)
            .show()
    }

    private fun openFloatingWindow() {
        if (!Settings.canDrawOverlays(this)) {
            launchOverlaySettings(true)
            return
        }
        showFloatingWindow()
    }

    private fun launchOverlaySettings(showAfter: Boolean) {
        pendingOverlay = showAfter
        val settingsIntent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        runCatching { startActivity(settingsIntent) }.onFailure {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    override fun onResume() {
        super.onResume()
        if (pendingOverlay && Settings.canDrawOverlays(this)) {
            pendingOverlay = false
            showFloatingWindow()
        }
    }

    private fun showFloatingWindow() {
        if (overlayView != null || !Settings.canDrawOverlays(this)) return
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 0)
            background = GradientDrawable().apply {
                setColor(Color.BLACK); cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.rgb(65, 91, 124))
            }
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val drag = TextView(this).apply {
            text = ""; gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(drag, LinearLayout.LayoutParams(-1, dp(14)))
        val readingRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        overlayTrend = TextView(this).apply {
            text = trendArrow(latest?.direction); textSize = 28f; gravity = Gravity.CENTER
            maxLines = 1; setTextColor(glucoseColor(latest?.sgv))
            setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
        }
        overlayGlucose = TextView(this).apply {
            text = latest?.let(::formatOverlayGlucose) ?: "—"; textSize = 24f; gravity = Gravity.CENTER
            maxLines = 1
            setTextColor(glucoseColor(latest?.sgv))
            setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
        }
        // Wrap both values so the row can center them as one compact group.
        readingRow.addView(overlayGlucose, LinearLayout.LayoutParams(-2, -2))
        readingRow.addView(overlayTrend, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(3) })
        overlayDetail = TextView(this).apply {
            text = detail(); textSize = 10f; gravity = Gravity.CENTER; setTextColor(Color.LTGRAY)
            maxLines = 2
            setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
        }
        panel.addView(readingRow, LinearLayout.LayoutParams(-1, -2))
        panel.addView(overlayDetail, LinearLayout.LayoutParams(-1, -2))

        val defaultWidth = prefs.getInt("overlay_width_dp", DEFAULT_WINDOW_SIZE_DP).coerceIn(MIN_WINDOW_SIZE_DP, MAX_WINDOW_SIZE_DP)
        val defaultHeight = prefs.getInt("overlay_height_dp", DEFAULT_WINDOW_SIZE_DP).coerceIn(MIN_WINDOW_SIZE_DP, MAX_WINDOW_SIZE_DP)
        val layout = WindowManager.LayoutParams(
            dp(defaultWidth), dp(defaultHeight),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(24)
            y = (resources.displayMetrics.heightPixels - dp(defaultHeight + 12)).coerceAtLeast(dp(8))
        }
        overlayParams = layout
        overlayView = panel
        panel.alpha = prefs.getInt("opacity", 100) / 100f
        updateOverlayTextSize(layout.width, layout.height)
        // Keep a narrow, invisible drag strip above the reading without adding labels or symbols.
        header.minimumHeight = dp(1)
        panel.setOnTouchListener { view, event -> handleResizeTouch(view, event, layout, forceCorner = false) }
        installResizeHandles(panel, layout)
        try {
            (getSystemService(WINDOW_SERVICE) as WindowManager).addView(panel, layout)
            moveTaskToBack(true)
        } catch (_: Exception) {
            overlayView = null; overlayParams = null
            Toast.makeText(this, "Could not open the floating window", Toast.LENGTH_LONG).show()
        }
    }

    private fun installDragHandle(handle: View, layout: WindowManager.LayoutParams) {
        var startX = 0f; var startY = 0f; var originX = 0; var originY = 0
        handle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { startX = event.rawX; startY = event.rawY; originX = layout.x; originY = layout.y; true }
                MotionEvent.ACTION_MOVE -> {
                    layout.x = (originX - (event.rawX - startX)).toInt().coerceAtLeast(0)
                    layout.y = (originY + (event.rawY - startY)).toInt().coerceAtLeast(0)
                    runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(overlayView, layout) }
                    true
                }
                else -> true
            }
        }
    }

    private fun installResizeHandles(panel: View, layout: WindowManager.LayoutParams) {
        panel.setOnTouchListener { view, event -> handleResizeTouch(view, event, layout, forceCorner = false) }
    }

    private fun handleResizeTouch(
        view: View,
        event: MotionEvent,
        layout: WindowManager.LayoutParams,
        forceCorner: Boolean
    ): Boolean {
        val minSize = dp(MIN_WINDOW_SIZE_DP)
        val maxWidth = minOf(dp(MAX_WINDOW_SIZE_DP), (resources.displayMetrics.widthPixels * .85f).toInt()).coerceAtLeast(minSize)
        val maxHeight = minOf(dp(MAX_WINDOW_SIZE_DP), (resources.displayMetrics.heightPixels * .85f).toInt()).coerceAtLeast(minSize)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resizeEdges = if (forceCorner) EDGE_RIGHT or EDGE_BOTTOM else hitResizeEdge(event.x, event.y, view.width, view.height)
                if (resizeEdges == 0) return false
                resizeStartX = event.rawX; resizeStartY = event.rawY
                resizeStartWidth = layout.width; resizeStartHeight = layout.height
                resizeStartWindowX = layout.x; resizeStartWindowY = layout.y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (resizeEdges == 0) return false
                val dx = (event.rawX - resizeStartX).toInt()
                val dy = (event.rawY - resizeStartY).toInt()
                if ((resizeEdges and EDGE_LEFT) != 0) {
                    layout.width = (resizeStartWidth - dx).coerceIn(minSize, maxWidth)
                } else if ((resizeEdges and EDGE_RIGHT) != 0) {
                    layout.width = (resizeStartWidth + dx).coerceIn(minSize, maxWidth)
                    layout.x = (resizeStartWindowX - (layout.width - resizeStartWidth)).coerceAtLeast(0)
                }
                if ((resizeEdges and EDGE_TOP) != 0) {
                    layout.height = (resizeStartHeight - dy).coerceIn(minSize, maxHeight)
                    layout.y = (resizeStartWindowY + (resizeStartHeight - layout.height)).coerceAtLeast(0)
                } else if ((resizeEdges and EDGE_BOTTOM) != 0) {
                    layout.height = (resizeStartHeight + dy).coerceIn(minSize, maxHeight)
                }
                runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(overlayView, layout) }
                updateOverlayTextSize(layout.width, layout.height)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val wasResizing = resizeEdges != 0
                resizeEdges = 0
                return wasResizing
            }
        }
        return resizeEdges != 0
    }

    private fun hitResizeEdge(x: Float, y: Float, width: Int, height: Int): Int {
        val edgeSize = dp(18)
        var edges = 0
        if (x <= edgeSize) edges = edges or EDGE_LEFT
        if (x >= width - edgeSize) edges = edges or EDGE_RIGHT
        if (y <= edgeSize) edges = edges or EDGE_TOP
        if (y >= height - edgeSize) edges = edges or EDGE_BOTTOM
        return edges
    }

    private fun updateOverlayTextSize(width: Int, height: Int) {
        val sideDp = minOf(width, height) / resources.displayMetrics.density
        overlayGlucose?.textSize = (sideDp * .28f).coerceIn(2f, 38f)
        overlayTrend?.textSize = (sideDp * .26f).coerceIn(2f, 36f)
        overlayDetail?.textSize = (sideDp * .10f).coerceIn(1f, 14f)
    }

    private fun updateFloatingWindowSize(widthDp: Int, heightDp: Int) {
        val params = overlayParams ?: return
        params.width = dp(widthDp.coerceIn(MIN_WINDOW_SIZE_DP, MAX_WINDOW_SIZE_DP))
        params.height = dp(heightDp.coerceIn(MIN_WINDOW_SIZE_DP, MAX_WINDOW_SIZE_DP))
        runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(overlayView, params) }
        updateOverlayTextSize(params.width, params.height)
    }

    private fun removeFloatingWindow() {
        overlayView?.let { view -> runCatching { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(view) } }
        overlayView = null; overlayGlucose = null; overlayTrend = null; overlayDetail = null; overlayParams = null
    }

    companion object {
        private const val EDGE_LEFT = 1
        private const val EDGE_TOP = 2
        private const val EDGE_RIGHT = 4
        private const val EDGE_BOTTOM = 8
        private const val MIN_WINDOW_SIZE_DP = 10
        private const val DEFAULT_WINDOW_SIZE_DP = 50
        private const val MAX_WINDOW_SIZE_DP = 300
    }

    private fun refreshData() {
        val base = normalizeNightscoutBase(prefs.getString("url", "").orEmpty())
        if (base.isEmpty()) { updateReadingUi(); scheduleRefresh(); return }
        io.execute {
            try {
                val token = prefs.getString("token", "").orEmpty()
                val conn = (URL("$base/api/v1/entries.json?count=2").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000; readTimeout = 10000; requestMethod = "GET"
                    setRequestProperty("Accept", "application/json")
                    if (token.isNotBlank()) {
                        // API v1 uses the SHA-1 of the Nightscout API secret; API v3 uses a bearer token.
                        setRequestProperty("api-secret", sha1(token))
                        setRequestProperty("Authorization", "Bearer $token")
                    }
                }
                val body = try {
                    val code = conn.responseCode
                    if (code !in 200..299) throw NightscoutHttpException(code)
                    conn.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    conn.disconnect()
                }
                val responseStart = body.trimStart().removePrefix("\uFEFF")
                if (!responseStart.startsWith("[")) {
                    if (responseStart.startsWith("<!doctype", ignoreCase = true) ||
                        responseStart.startsWith("<html", ignoreCase = true) || responseStart.startsWith("<")) {
                        throw NightscoutResponseException(
                            "URL error: the server returned HTML (DOCTYPE), not JSON. Enter the Nightscout base URL without an API route and make sure /api/v1/entries.json is accessible."
                        )
                    }
                    throw NightscoutResponseException("Unexpected response: the API did not return a JSON list of readings.")
                }
                val array = JSONArray(body)
                val values = (0 until array.length()).mapNotNull { i -> parseReading(array.optJSONObject(i)) }
                    .sortedByDescending { it.timestamp }
                runOnUiThread {
                    if (values.isNotEmpty()) {
                        latest = values[0]
                        prior = values.getOrNull(1)
                    }
                    updateReadingUi()
                    statusMessage?.apply { text = "Connected to Nightscout."; setTextColor(Color.rgb(112, 230, 165)) }
                }
            } catch (error: Exception) {
                val message = describeConnectionError(error)
                runOnUiThread {
                    detailText?.text = message
                    detailText?.setTextColor(Color.rgb(255, 190, 70))
                    overlayDetail?.text = message
                    overlayDetail?.setTextColor(Color.rgb(255, 190, 70))
                    statusMessage?.apply { text = message; setTextColor(Color.rgb(255, 190, 70)) }
                }
            }
        }
        scheduleRefresh()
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

    private fun parseReading(obj: org.json.JSONObject?): Reading? {
        if (obj == null || !obj.has("sgv")) return null
        val time = if (obj.has("date")) obj.optLong("date") else runCatching { java.time.Instant.parse(obj.optString("dateString")).toEpochMilli() }.getOrDefault(0)
        if (time <= 0) return null
        return Reading(obj.optInt("sgv"), time, obj.optString("direction", ""))
    }

    private fun scheduleRefresh() {
        refresh?.let { root?.removeCallbacks(it) }
        if (isFinishing || isDestroyed) return
        refresh = Runnable { refreshData() }
        root?.postDelayed(refresh!!, 60_000)
    }

    private fun updateReadingUi() {
        glucoseText?.text = latest?.let(::formatOverlayGlucose) ?: "—"
        glucoseText?.setTextColor(glucoseColor(latest?.sgv))
        trendText?.text = trendArrow(latest?.direction)
        trendText?.setTextColor(glucoseColor(latest?.sgv))
        detailText?.text = detail()
        detailText?.setTextColor(Color.LTGRAY)
        overlayGlucose?.text = latest?.let(::formatOverlayGlucose) ?: "—"
        overlayGlucose?.setTextColor(glucoseColor(latest?.sgv))
        overlayTrend?.text = trendArrow(latest?.direction)
        overlayTrend?.setTextColor(glucoseColor(latest?.sgv))
        overlayDetail?.text = detail()
        overlayDetail?.setTextColor(Color.LTGRAY)
    }

    private fun detail(): String {
        val now = latest ?: return "Configure Nightscout below"
        val delta = prior?.let { now.sgv - it.sgv }
        val deltaText = delta?.let { d ->
            if (prefs.getString("unit", "mg") == "mmol") String.format(Locale.getDefault(), "%+.1f", d / 18.0182)
            else String.format(Locale.getDefault(), "%+d", d)
        } ?: "—"
        val minutes = ((System.currentTimeMillis() - now.timestamp).coerceAtLeast(0) / 60_000)
        val age = when { minutes < 1 -> "now"; minutes < 60 -> "${minutes} min ago"; else -> "${minutes / 60} hr ${minutes % 60} min ago" }
        val unit = if (prefs.getString("unit", "mg") == "mmol") "mmol/L" else "mg/dL"
        return "$unit · Δ $deltaText\n$age"
    }

    private fun formatOverlayGlucose(reading: Reading): String = if (prefs.getString("unit", "mg") == "mmol")
        String.format(Locale.getDefault(), "%.1f", reading.sgv / 18.0182) else reading.sgv.toString()

    private fun trendArrow(direction: String?): String = when (direction?.trim()?.lowercase(Locale.ROOT)) {
        "doubleup" -> "⇈"
        "singleup" -> "↑"
        "fortyfiveup" -> "↗"
        "flat" -> "→"
        "fortyfivedown" -> "↘"
        "singledown" -> "↓"
        "doubledown" -> "⇊"
        else -> ""
    }

    private fun formatGlucose(reading: Reading): String {
        return if (prefs.getString("unit", "mg") == "mmol") {
            String.format(Locale.getDefault(), "%.1f mmol/L", reading.sgv / 18.0182)
        } else "${reading.sgv} mg/dL"
    }

    private fun sha1(value: String): String = MessageDigest.getInstance("SHA-1")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    private fun glucoseColor(sgv: Int?): Int = when {
        sgv == null -> Color.WHITE
        else -> glucoseColor(sgv.toFloat(), (0..3).map(::thresholdMg))
    }

    private fun glucoseColor(sgv: Float, thresholds: List<Float>): Int = when {
        sgv < thresholds[0] -> Color.rgb(255, 72, 72)
        sgv < thresholds[1] -> Color.rgb(255, 190, 70)
        sgv > thresholds[3] -> Color.rgb(255, 72, 72)
        sgv > thresholds[2] -> Color.rgb(255, 190, 70)
        else -> Color.rgb(112, 230, 165)
    }

    override fun onDestroy() {
        refresh?.let { root?.removeCallbacks(it) }
        refresh = null
        removeFloatingWindow()
        super.onDestroy()
        io.shutdownNow()
    }
}
