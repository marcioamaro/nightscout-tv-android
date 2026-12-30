package app.nightscout.tv

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.Context
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.View
import android.view.WindowManager
import android.widget.*
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlin.math.ceil

class MainActivity : Activity(), TvMonitor.Preview {
    private val monitor by lazy { TvMonitor.get(this) }
    private val prefs by lazy { getSharedPreferences("nightscout", MODE_PRIVATE) }
    private val updateIo = Executors.newSingleThreadExecutor()
    private var root: LinearLayout? = null
    private var glucoseText: TextView? = null
    private var trendText: TextView? = null
    private var detailText: TextView? = null
    private var readingStatusText: TextView? = null
    private var statusMessage: TextView? = null
    private var versionInfoText: TextView? = null
    private var updateDownloadButton: Button? = null
    private var latestRelease: LatestRelease? = null
    private var updateCheckInProgress = false
    private var downloadReceiverRegistered = false
    private var pendingOverlay = false
    private var pendingOverlayMovesTaskToBack = true

    private data class LatestRelease(val version: String, val apkUrl: String)

    private val downloadCompleteReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val expectedId = prefs.getLong("update_download_id", -1L)
            val completedId = intent?.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L) ?: -1L
            if (expectedId >= 0L && completedId == expectedId) openDownloadedUpdate(expectedId)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        render()
        registerDownloadReceiver()
        openAtLaunch = savedInstanceState == null && monitor.overlayView == null
    }

    private var openAtLaunch = false
    private var floatingButton: Button? = null

    override fun onStart() {
        super.onStart()
        monitor.subscribe(this)
    }

    override fun onStop() {
        monitor.unsubscribe(this)
        super.onStop()
    }

    private fun showFloatingWindow(moveActivityToBack: Boolean = true) {
        monitor.showFloatingWindow()
        updateReadingUi()
        if (moveActivityToBack && monitor.overlayView != null) moveTaskToBack(true)
    }

    private fun render() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP
            setPadding(dp(32), dp(16), dp(32), dp(12))
            setBackgroundColor(monitor.backgroundColor())
        }
        root = page
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val mark = TextView(this).apply {
            text = "NS"; textSize = 20f; gravity = Gravity.CENTER
            setTextColor(Color.rgb(5, 25, 42))
            setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(33, 139, 232), Color.rgb(84, 201, 238))).apply { cornerRadius = dp(12).toFloat() }
        }
        header.addView(mark, LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(14) })
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        brand.addView(TextView(this).apply {
            text = "Nightscout TV"; textSize = 23f
            setTextColor(Color.rgb(244, 248, 255)); setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
        })
        brand.addView(TextView(this).apply {
            text = "CONFIGURATION · ANDROID TV"; textSize = 11f; letterSpacing = .1f
            setTextColor(Color.rgb(149, 166, 187))
        })
        header.addView(brand, LinearLayout.LayoutParams(0, -2, 1f))
        val badge = TextView(this).apply {
            text = if (prefs.getLong("saved_at", 0L) > 0L) "SETTINGS SAVED ON THIS DEVICE" else "NIGHTSCOUT SETUP REQUIRED"
            textSize = 11f; gravity = Gravity.CENTER
            setTextColor(if (prefs.getLong("saved_at", 0L) > 0L) Color.rgb(185, 242, 210) else Color.rgb(255, 210, 120))
            background = GradientDrawable().apply {
                setColor(Color.rgb(18, 43, 60)); cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.rgb(45, 83, 109))
            }
            setPadding(dp(18), dp(10), dp(18), dp(10))
        }
        header.addView(badge)
        page.addView(header, LinearLayout.LayoutParams(-1, dp(64)).apply { bottomMargin = dp(12) })
        val divider = View(this).apply { setBackgroundColor(Color.rgb(35, 54, 75)) }
        page.addView(divider, LinearLayout.LayoutParams(-1, dp(1)).apply { bottomMargin = dp(14) })

        val readingRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        trendText = TextView(this).apply {
            text = monitor.trendArrow(monitor.latest?.direction); textSize = 50f; gravity = Gravity.CENTER
            setTextColor(monitor.readingColor(monitor.latest?.sgv))
            visibility = if (monitor.isGlucoseStale() || monitor.isGlucoseOutOfDisplayRange()) View.GONE else View.VISIBLE
        }
        glucoseText = TextView(this).apply {
            text = monitor.glucoseDisplayText()
            textSize = 58f
            gravity = Gravity.CENTER
            setTextColor(monitor.glucoseDisplayColor())
            setTypeface(android.graphics.Typeface.DEFAULT, if (monitor.isGlucoseStale()) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
        readingRow.addView(glucoseText, LinearLayout.LayoutParams(-2, -2))
        readingRow.addView(trendText, LinearLayout.LayoutParams(-2, -2))
        detailText = TextView(this).apply {
            text = monitor.detail()
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(monitor.detailColor())
            maxLines = 2
        }
        val readingSummary = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(18), dp(10), dp(18))
            background = GradientDrawable().apply {
                setColor(Color.rgb(5, 9, 15)); cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.rgb(37, 53, 72))
            }
        }
        readingSummary.addView(readingRow, LinearLayout.LayoutParams(-1, -2))
        readingStatusText = TextView(this).apply {
            text = if (monitor.isGlucoseStale()) "Reading is stale" else ""
            textSize = 15f; gravity = Gravity.CENTER
            setTextColor(Color.rgb(255, 133, 133))
            visibility = if (monitor.isGlucoseStale()) View.VISIBLE else View.GONE
        }
        readingSummary.addView(readingStatusText, params(top = 2))
        readingSummary.addView(detailText, LinearLayout.LayoutParams(-1, -2))
        val settingsContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.TOP }
        val settingsScroll = ScrollView(this).apply {
            isFillViewport = false
            clipToPadding = false
            addView(settingsContent)
        }
        addSettings(settingsContent, readingSummary)
        page.addView(settingsScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(page)
    }

    private fun addSettings(page: LinearLayout, readingSummary: View) {
        val versionCard = settingsCard()
        versionCard.addView(sectionLabel("05 · APP VERSION"), params(width = -1, bottom = 8))
        versionInfoText = TextView(this).apply {
            text = "Installed version: ${installedVersion()}\nChecking GitHub for the latest version..."
            textSize = 14f
            setTextColor(Color.rgb(210, 222, 235))
        }
        versionCard.addView(versionInfoText, params(width = -1, bottom = 4))
        updateDownloadButton = Button(this).apply {
            text = "Download and install"
            isAllCaps = false
            visibility = View.GONE
            applyButtonStyle(Color.rgb(20, 119, 210))
            setOnClickListener { latestRelease?.let(::downloadAndInstallUpdate) }
        }
        versionCard.addView(updateDownloadButton, params(width = -1, top = 4))
        versionCard.addView(sectionLabel("ABOUT THIS APP"), params(width = -1, top = 12, bottom = 4))
        versionCard.addView(TextView(this).apply {
            text = "Author: Marcio Amaro"
            textSize = 14f
            setTextColor(Color.rgb(210, 222, 235))
        }, params(width = -1, bottom = 4))
        val qrRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        fun qrPanel(title: String, imageResource: Int, description: String, url: String): LinearLayout {
            val panel = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(8), dp(6), dp(8), dp(6))
            }
            panel.addView(TextView(this).apply {
                text = title
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(Color.rgb(115, 185, 255))
                setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
            }, params(width = -1, bottom = 6))
            val qrImage = ImageView(this).apply {
                setImageResource(imageResource)
                contentDescription = description
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(4).toFloat() }
                setPadding(dp(4), dp(4), dp(4), dp(4))
                isFocusable = true
                applyFocusOutline()
                setOnClickListener { openExternalLink(url) }
            }
            panel.addView(qrImage, LinearLayout.LayoutParams(dp(164), dp(164)))
            panel.addView(TextView(this).apply {
                text = description
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(Color.rgb(210, 222, 235))
            }, params(width = -1, top = 6))
            return panel
        }
        qrRow.addView(
            qrPanel(
                "PROJECT REPOSITORY",
                R.drawable.nightscout_repository_qr,
                "github.com/marcioamaro/nightscout-tv-android",
                "https://github.com/marcioamaro/nightscout-tv-android"
            ),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        qrRow.addView(
            qrPanel(
                "MAKE A DONATION",
                R.drawable.nightscout_donation_qr,
                "Enjoying Nightscout TV? Support future improvements.\nbuymeacoffee.com/marcioamaro",
                "https://buymeacoffee.com/marcioamaro"
            ),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        versionCard.addView(qrRow, params(width = -1, top = 4))
        // Version card is built here so the update-check views exist, but it is
        // added at the bottom of the settings screen, at the end of addSettings().

        val floating = Button(this).apply {
            text = if (monitor.overlayView == null) "Open floating window" else "Close floating window"
            isAllCaps = false
            textSize = 16f
            applyButtonStyle(Color.rgb(20, 119, 210))
        }
        floatingButton = floating
        floating.setOnClickListener {
            if (monitor.overlayView == null) openFloatingWindow() else monitor.removeFloatingWindow()
            floating.text = if (monitor.overlayView == null) "Open floating window" else "Close floating window"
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
        columns.addView(connectionColumn, LinearLayout.LayoutParams(0, -2, .32f).apply { rightMargin = dp(8) })
        columns.addView(settingsColumn, LinearLayout.LayoutParams(0, -2, .68f).apply { leftMargin = dp(8) })
        page.addView(columns, LinearLayout.LayoutParams(-1, -2))
        val readingCard = settingsCard().apply {
            addView(sectionLabel("01 · READING PREVIEW"), params(width = -1, bottom = 12))
            addView(readingSummary, LinearLayout.LayoutParams(-1, -2))
            addView(floating, params(width = -1, top = 10))
        }
        connectionColumn.addView(readingCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val connectionCard = settingsCard()
        connectionCard.addView(sectionLabel("02 · NIGHTSCOUT CONNECTION"), params(width = -1, bottom = 12))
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
            applyButtonStyle(Color.rgb(38, 53, 72))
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
            applyButtonStyle(Color.rgb(38, 53, 72))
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
        controls.addView(sectionLabel("03 · UNITS AND GLUCOSE RANGES"), params(width = -1, bottom = 8))
        val unitRow = LinearLayout(this).apply { gravity = Gravity.CENTER; orientation = LinearLayout.HORIZONTAL }
        unitRow.addView(settingLabel("Units"), LinearLayout.LayoutParams(dp(130), dp(56)))
        val unit = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("mg/dL", "mmol/L"))
            setSelection(if (prefs.getString("unit", "mg") == "mmol") 1 else 0)
            applyFocusOutline()
        }
        unitRow.addView(unit, LinearLayout.LayoutParams(dp(160), dp(56)))
        controls.addView(unitRow)
        controls.addView(settingLabel("Color thresholds"), params(top = 6, bottom = 4))
        val thresholds = (0..3).map { index -> thresholdInput(index, unit.selectedItemPosition == 1) }
        val limits = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        val limitRows = listOf("Critical low", "Low", "High", "Critical high")
        val limitLine = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        limitRows.forEachIndexed { index, label ->
            val cell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
            cell.addView(TextView(this@MainActivity).apply {
                text = label; textSize = 12f; setTextColor(Color.LTGRAY); gravity = Gravity.CENTER
            })
            cell.addView(thresholds[index], LinearLayout.LayoutParams(-1, dp(48)))
            limitLine.addView(cell, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (index < limitRows.lastIndex) rightMargin = dp(8)
            })
        }
        limits.addView(limitLine, LinearLayout.LayoutParams(-1, -2))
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
            applyFocusOutline()
        }
        opacityControls.addView(opacity, LinearLayout.LayoutParams(0, dp(48), 1f))
        val preview = Button(this).apply {
            text = "Preview"; textSize = 12f; isAllCaps = false
            applyButtonStyle(Color.rgb(38, 53, 72))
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

        controls.addView(sectionLabel("04 · APPEARANCE AND FLOATING WINDOW"), params(top = 8, bottom = 4))
        val backgroundColors = listOf("Black", "Dark blue", "Dark gray")
        val textColors = listOf("By glucose range", "White", "Cyan", "Green", "Yellow", "Orange", "Red")
        val themeNames = listOf("Custom", "Night", "High contrast", "Midnight blue", "Soft gray")
        fun choiceRow(label: String, values: List<String>, preference: String, default: Int): Spinner {
            val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; orientation = LinearLayout.HORIZONTAL }
            row.addView(settingLabel(label), LinearLayout.LayoutParams(dp(112), dp(48)))
            val spinner = Spinner(this).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, values)
                setSelection(prefs.getInt(preference, default).coerceIn(values.indices))
                applyFocusOutline()
            }
            row.addView(spinner, LinearLayout.LayoutParams(0, dp(48), 1f))
            controls.addView(row)
            return spinner
        }
        val themeChoice = choiceRow("Theme", themeNames, "theme_index", 0)
        val backgroundChoice = choiceRow("Background", backgroundColors, "background_color", 0)
        val textChoice = choiceRow("Text color", textColors, "text_color", 0)
        val refreshChoice = choiceRow("Refresh every", listOf("1 minute", "2 minutes", "5 minutes", "10 minutes"), "refresh_interval", 0)
        val staleChoice = choiceRow("Show --- after", listOf("10 minutes", "15 minutes", "20 minutes", "30 minutes", "45 minutes"), "stale_after_index", 2)
        var themedColors: Pair<Int, Int>? = when (themeChoice.selectedItemPosition) {
            1 -> 0 to 0
            2 -> 0 to 1
            3 -> 1 to 2
            4 -> 2 to 1
            else -> null
        }
        themeChoice.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            private var initial = true
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (initial) { initial = false; return }
                if (position == 0) return
                val colors = when (position) {
                    1 -> 0 to 0
                    2 -> 0 to 1
                    3 -> 1 to 2
                    else -> 2 to 1
                }
                themedColors = colors
                backgroundChoice.setSelection(colors.first)
                textChoice.setSelection(colors.second)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        listOf(backgroundChoice, textChoice).forEach { spinner ->
            spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                private var initial = true
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (initial) { initial = false; return }
                    val selectedColors = backgroundChoice.selectedItemPosition to textChoice.selectedItemPosition
                    if (themedColors != null && selectedColors != themedColors) {
                        themedColors = null
                        themeChoice.setSelection(0)
                    }
                }
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }

        controls.addView(settingLabel("Floating window content"), params(top = 8, bottom = 2))
        fun contentToggle(label: String, key: String, default: Boolean = true): CheckBox {
            val check = CheckBox(this).apply {
                text = label
                isChecked = prefs.getBoolean(key, default)
                textSize = 14f
                setTextColor(Color.WHITE)
                buttonTintList = android.content.res.ColorStateList.valueOf(Color.rgb(115, 225, 255))
                applyFocusOutline()
            }
            controls.addView(check, LinearLayout.LayoutParams(-1, dp(44)))
            return check
        }
        val showTrend = contentToggle("Trend arrow", "overlay_show_trend")
        val showUnit = contentToggle("Unit", "overlay_show_unit")
        val showDelta = contentToggle("Glucose change (delta)", "overlay_show_delta")
        val showAge = contentToggle("Reading age", "overlay_show_age")
        val showIob = contentToggle("Insulin on board (IOB)", "overlay_show_iob", default = false)
        val showCob = contentToggle("Carbs on board (COB)", "overlay_show_cob", default = false)
        val showLoopUpdate = contentToggle("Last loop update", "overlay_show_loop_update", default = false)
        val showUploaderBattery = contentToggle(
            "Uploader Batt.", "overlay_show_uploader_battery",
            default = prefs.getBoolean("overlay_show_phone_battery", false)
        )
        val showPumpBattery = contentToggle("Pump battery", "overlay_show_pump_battery", default = false)
        val showReservoir = contentToggle("Pump reservoir", "overlay_show_reservoir", default = false)
        val showBasal = contentToggle("Confirmed temporary basal", "overlay_show_basal", default = false)
        val showPumpState = contentToggle("Pump status", "overlay_show_pump_state", default = false)
        val showForecast = contentToggle("Loop glucose forecast", "overlay_show_forecast", default = false)
        val openOnStartup = CheckBox(this).apply {
            text = "Open on startup"
            isChecked = prefs.getBoolean("open_on_startup", true)
            textSize = 14f
            setTextColor(Color.WHITE)
            buttonTintList = android.content.res.ColorStateList.valueOf(Color.rgb(115, 225, 255))
            applyFocusOutline()
        }
        controls.addView(openOnStartup, LinearLayout.LayoutParams(-1, dp(44)))
        val glucoseFontSize = prefs.getInt("overlay_glucose_font_dp", 48).coerceIn(8, 120)
        controls.addView(settingLabel("Floating glucose and trend font size (dp)"), params(top = 6, bottom = 0))
        val glucoseFontRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val glucoseFontValue = TextView(this).apply {
            text = "$glucoseFontSize dp"; textSize = 13f; gravity = Gravity.CENTER
            setTextColor(Color.rgb(115, 185, 255))
        }
        val glucoseFontSeek = SeekBar(this).apply {
            max = 56
            progress = (glucoseFontSize - 8) / 2
            applyFocusOutline()
        }
        glucoseFontRow.addView(glucoseFontSeek, LinearLayout.LayoutParams(0, dp(48), 1f))
        glucoseFontRow.addView(glucoseFontValue, LinearLayout.LayoutParams(dp(58), dp(48)))
        controls.addView(glucoseFontRow)
        glucoseFontSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val size = 8 + progress * 2
                glucoseFontValue.text = "$size dp"
                if (fromUser) {
                    prefs.edit().putInt("overlay_glucose_font_dp", size).apply()
                    monitor.refreshOverlayGeometry()
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        val detailFontSize = prefs.getInt("overlay_detail_font_sp", 10).coerceIn(1, 20)
        controls.addView(settingLabel("All details font size (dp)"), params(top = 4, bottom = 0))
        val detailFontRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val detailFontValue = TextView(this).apply {
            text = "$detailFontSize dp"; textSize = 13f; gravity = Gravity.CENTER
            setTextColor(Color.rgb(115, 185, 255))
        }
        val detailFontSeek = SeekBar(this).apply {
            max = 19
            progress = detailFontSize - 1
            applyFocusOutline()
        }
        detailFontRow.addView(detailFontSeek, LinearLayout.LayoutParams(0, dp(48), 1f))
        detailFontRow.addView(detailFontValue, LinearLayout.LayoutParams(dp(58), dp(48)))
        controls.addView(detailFontRow)
        detailFontSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val size = progress + 1
                detailFontValue.text = "$size dp"
                if (fromUser) {
                    prefs.edit().putInt("overlay_detail_font_sp", size).apply()
                    monitor.refreshOverlayGeometry()
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        val marginDp = prefs.getInt("overlay_margin_dp", 0).coerceIn(0, 30)
        controls.addView(settingLabel("Margin from border (dp, equal on all sides)"), params(top = 4, bottom = 0))
        val marginRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val marginValue = TextView(this).apply {
            text = "$marginDp dp"; textSize = 13f; gravity = Gravity.CENTER
            setTextColor(Color.rgb(115, 185, 255))
        }
        val marginSeek = SeekBar(this).apply {
            max = 30
            progress = marginDp
            applyFocusOutline()
        }
        marginRow.addView(marginSeek, LinearLayout.LayoutParams(0, dp(48), 1f))
        marginRow.addView(marginValue, LinearLayout.LayoutParams(dp(58), dp(48)))
        controls.addView(marginRow)
        marginSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                marginValue.text = "$progress dp"
                if (fromUser) {
                    prefs.edit().putInt("overlay_margin_dp", progress).apply()
                    monitor.refreshOverlayGeometry()
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        val positionChoice = choiceRow(
            "Window position",
            listOf("Top left", "Top right", "Bottom left", "Bottom right", "Free (drag)"),
            "overlay_position",
            3
        )
        val windowStyleChoice = choiceRow(
            "Window style",
            listOf("Standard", "No border (keep background)", "Text only (no background)"),
            "overlay_style",
            0
        )
        opacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, value: Int, fromUser: Boolean) {
                monitor.overlayView?.alpha = value.coerceIn(0, 100) / 100f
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
                        val mg = parseThresholdMg(field.text.toString(), currentMmol) ?: monitor.thresholdMg(i)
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
            applyButtonStyle(Color.rgb(20, 119, 210))
        }
        save.setOnClickListener {
            val enteredUrl = url.text.toString().trim()
            val base = monitor.normalizeNightscoutBase(enteredUrl)
            if (enteredUrl.isNotBlank() && !isValidNightscoutBase(base)) {
                statusMessage?.apply { text = "Enter a valid Nightscout address using http:// or https:// and a server name."; setTextColor(Color.rgb(255, 190, 70)) }
                return@setOnClickListener
            }
            val isMmol = unit.selectedItemPosition == 1
            val limitsMg = readThresholds(thresholds, isMmol)
            if (limitsMg == null) {
                statusMessage?.apply { text = "Invalid thresholds. Use positive values up to 1000 mg/dL, in order: critical low < low < high < critical high."; setTextColor(Color.rgb(255, 190, 70)) }
                return@setOnClickListener
            }
            val editor = prefs.edit().putString("url", base).putString("token", token.text.toString().trim())
                .putString("unit", if (isMmol) "mmol" else "mg")
                .putInt("opacity", opacity.progress)
                .putInt("background_color", backgroundChoice.selectedItemPosition)
                .putInt("text_color", textChoice.selectedItemPosition)
                .putInt("theme_index", themeChoice.selectedItemPosition)
                .putInt("refresh_interval", refreshChoice.selectedItemPosition)
                .putInt("stale_after_index", staleChoice.selectedItemPosition)
                .putBoolean("overlay_show_trend", showTrend.isChecked)
                .putBoolean("overlay_show_unit", showUnit.isChecked)
                .putBoolean("overlay_show_delta", showDelta.isChecked)
                .putBoolean("overlay_show_age", showAge.isChecked)
                .putBoolean("overlay_show_iob", showIob.isChecked)
                .putBoolean("overlay_show_cob", showCob.isChecked)
                .putBoolean("overlay_show_loop_update", showLoopUpdate.isChecked)
                .putBoolean("overlay_show_uploader_battery", showUploaderBattery.isChecked)
                .putBoolean("overlay_show_phone_battery", showUploaderBattery.isChecked)
                .putBoolean("overlay_show_pump_battery", showPumpBattery.isChecked)
                .putBoolean("overlay_show_reservoir", showReservoir.isChecked)
                .putBoolean("overlay_show_basal", showBasal.isChecked)
                .putBoolean("overlay_show_pump_state", showPumpState.isChecked)
                .putBoolean("overlay_show_forecast", showForecast.isChecked)
                .putBoolean("open_on_startup", openOnStartup.isChecked)
                .putInt("overlay_glucose_font_dp", glucoseFontSeek.progress * 2 + 8)
                .putInt("overlay_margin_dp", marginSeek.progress)
                .putInt("overlay_position", positionChoice.selectedItemPosition)
                .putInt("overlay_style", windowStyleChoice.selectedItemPosition)
                .putLong("saved_at", System.currentTimeMillis())
            limitsMg.forEachIndexed { i, value -> editor.putFloat(monitor.thresholdKey(i), value) }
            if (!editor.commit()) {
                statusMessage?.apply { text = "Could not save settings."; setTextColor(Color.rgb(255, 72, 72)) }
                Toast.makeText(this, "Failed to save settings", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            monitor.ensureSource()
            monitor.latestDeltaText = null
            // Keep the foreground service running while the layout is replaced.
            monitor.detachWindow()
            val overlayPermissionPending = !Settings.canDrawOverlays(this)
            if (overlayPermissionPending) {
                launchOverlaySettings(showAfter = true, moveActivityToBack = false)
            } else {
                showFloatingWindow(moveActivityToBack = false)
            }
            val overlayUpdateFailed = !overlayPermissionPending && monitor.overlayView == null
            if (monitor.overlayView == null) monitor.removeFloatingWindow()
            if (overlayUpdateFailed) {
                statusMessage?.apply {
                    text = "Settings were saved, but the floating window could not be updated. Close and reopen it."
                    setTextColor(Color.rgb(255, 190, 70))
                }
            }
            page.setBackgroundColor(monitor.backgroundColor())
            monitor.overlayView?.background = monitor.overlayPanelBackground(prefs.getInt("overlay_style", 0))
            updateReadingUi()
            monitor.overlayView?.post {
                updateReadingUi()
                monitor.refreshOverlayGeometry()
            }
            accessFields.visibility = View.GONE
            configureAccess.visibility = View.VISIBLE
            monitor.refreshData()
            monitor.refreshDeviceData()
            if (!overlayUpdateFailed) {
                statusMessage?.apply {
                    text = when {
                        overlayPermissionPending -> "Settings saved; allow display over other apps to open the floating window."
                        else -> "Settings saved; one floating window is open."
                    }
                    setTextColor(if (overlayPermissionPending) Color.rgb(255, 190, 70) else Color.rgb(112, 230, 165))
                }
            }
            val saveMessage = when {
                overlayUpdateFailed -> "Settings saved; could not reopen the floating window"
                overlayPermissionPending -> "Allow overlay permission to open the floating window"
                else -> "Settings saved; floating window opened"
            }
            Toast.makeText(this, saveMessage, Toast.LENGTH_SHORT).show()
        }
        actions.addView(save)
        val closeSettings = Button(this).apply {
            text = "Close settings"; isAllCaps = false
            applyButtonStyle(Color.rgb(65, 75, 90))
        }
        closeSettings.setOnClickListener { moveTaskToBack(true) }
        actions.addView(closeSettings)
        val closeWindow = Button(this).apply {
            text = "Close floating window"; isAllCaps = false
            applyButtonStyle(Color.rgb(65, 75, 90))
        }
        closeWindow.setOnClickListener {
            monitor.removeFloatingWindow()
            Toast.makeText(this, "Floating window closed", Toast.LENGTH_SHORT).show()
        }
        actions.addView(closeWindow)
        val openWindow = Button(this).apply {
            text = "Open floating window"; isAllCaps = false
            applyButtonStyle(Color.rgb(20, 119, 210))
        }
        openWindow.setOnClickListener {
            openFloatingWindow()
            updateReadingUi()
            monitor.overlayView?.post { updateReadingUi(); monitor.refreshOverlayGeometry() }
        }
        actions.addView(openWindow)
        settingsColumn.addView(actions)
        statusMessage = TextView(this).apply {
            text = if (prefs.getLong("saved_at", 0L) > 0L) "Settings saved on this device." else "Edit the options and save to keep your changes."
            textSize = 13f; gravity = Gravity.CENTER; setTextColor(Color.rgb(150, 162, 178))
        }
        settingsColumn.addView(statusMessage, params(top = 4))

        // 05 · App version and about, at the bottom of the settings screen.
        page.addView(versionCard, params(width = -1, top = 12))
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

    private fun Button.applyButtonStyle(normalColor: Int) {
        val states = arrayOf(
            intArrayOf(android.R.attr.state_focused),
            intArrayOf(android.R.attr.state_pressed),
            intArrayOf()
        )
        backgroundTintList = android.content.res.ColorStateList(
            states,
            intArrayOf(Color.rgb(105, 220, 255), Color.rgb(70, 190, 235), normalColor)
        )
        setTextColor(android.content.res.ColorStateList(
            states,
            intArrayOf(Color.rgb(5, 25, 42), Color.rgb(5, 25, 42), Color.WHITE)
        ))
        applyFocusOutline()
        isFocusable = true
        isFocusableInTouchMode = true
    }

    private fun View.applyFocusOutline() {
        val border = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            cornerRadius = dp(8).toFloat()
            setStroke(dp(3), Color.rgb(115, 225, 255))
        }
        val idle = GradientDrawable().apply { setColor(Color.TRANSPARENT) }
        foreground = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), border)
            addState(intArrayOf(android.R.attr.state_pressed), border)
            addState(intArrayOf(), idle)
        }
        isFocusable = true
    }

    private fun fieldBackground(focused: Boolean) = GradientDrawable().apply {
        setColor(if (focused) Color.rgb(20, 31, 45) else Color.rgb(16, 23, 33))
        cornerRadius = dp(8).toFloat()
        setStroke(dp(if (focused) 2 else 1), if (focused) Color.rgb(80, 165, 255) else Color.rgb(48, 64, 84))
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

    private fun thresholdInput(index: Int, mmol: Boolean) = EditText(this).apply {
        setSingleLine(true)
        inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        textSize = 18f; gravity = Gravity.CENTER
        setTextColor(Color.WHITE); setHintTextColor(Color.GRAY)
        setPadding(8, 4, 8, 4); setBackgroundColor(Color.rgb(28, 37, 52))
        setText(formatThreshold(monitor.thresholdMg(index), mmol))
    }

    private fun formatThreshold(mg: Float, mmol: Boolean): String = if (mmol)
        String.format(Locale.getDefault(), "%.1f", mg / 18.0182f) else mg.roundToInt().toString()

    private fun parseThresholdMg(text: String, mmol: Boolean): Float? = text.trim().replace(',', '.')
        .toFloatOrNull()?.let { if (mmol) it * 18.0182f else it }

    private fun readThresholds(fields: List<EditText>, mmol: Boolean): List<Float>? {
        val values = fields.map { parseThresholdMg(it.text.toString(), mmol) }
        if (values.any { it == null || !it.isFinite() || it <= 0f || it > 1000f }) return null
        val finiteValues = values.map { it!! }
        if (finiteValues.zipWithNext().any { (low, high) -> low >= high }) return null
        return finiteValues
    }

    private fun isValidNightscoutBase(base: String): Boolean = runCatching {
        val uri = URI(base)
        uri.isAbsolute && uri.scheme.lowercase(Locale.ROOT) in setOf("http", "https") &&
            !uri.host.isNullOrBlank() && uri.rawUserInfo == null && uri.port <= 65535
    }.getOrDefault(false)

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
                setTextColor(monitor.glucoseColor(valueMg, levels))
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
        if (monitor.overlayView != null) return
        if (!Settings.canDrawOverlays(this)) {
            launchOverlaySettings(true)
            return
        }
        showFloatingWindow()
    }

    private fun launchOverlaySettings(showAfter: Boolean, moveActivityToBack: Boolean = true) {
        pendingOverlay = showAfter
        pendingOverlayMovesTaskToBack = moveActivityToBack
        val settingsIntent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        runCatching { startActivity(settingsIntent) }.onFailure {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    override fun onResume() {
        super.onResume()
        if (openAtLaunch) {
            openAtLaunch = false
            if (prefs.getBoolean("open_on_startup", true)) openFloatingWindow()
            else promptOverlayPermissionOnFirstLaunch()
        }
        resumePendingUpdateDownload()
        checkForUpdates()
        if (pendingOverlay && Settings.canDrawOverlays(this)) {
            pendingOverlay = false
            showFloatingWindow(moveActivityToBack = pendingOverlayMovesTaskToBack)
            pendingOverlayMovesTaskToBack = true
            if (monitor.overlayView != null) {
                statusMessage?.apply {
                    text = "Settings saved; one floating window is open."
                    setTextColor(Color.rgb(112, 230, 165))
                }
            }
        }
    }

    private fun installedVersion(): String =
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "unknown"

    private fun openExternalLink(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { Toast.makeText(this, "Could not open the link", Toast.LENGTH_LONG).show() }
    }

    private fun checkForUpdates() {
        if (updateCheckInProgress || isFinishing || isDestroyed) return
        updateCheckInProgress = true
        val currentVersion = installedVersion()
        versionInfoText?.apply {
            text = "Installed version: $currentVersion\nChecking GitHub for the latest version..."
            setTextColor(Color.rgb(210, 222, 235))
        }
        updateIo.execute {
            try {
                val connection = (URL("https://github.com/marcioamaro/nightscout-tv-android/releases.atom")
                    .openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000
                    readTimeout = 10000
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/atom+xml")
                    setRequestProperty("User-Agent", "Nightscout-TV-Android")
                }
                val releaseFeed = try {
                    val code = connection.responseCode
                    if (code !in 200..299) throw java.io.IOException("GitHub returned HTTP $code")
                    connection.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    connection.disconnect()
                }
                val latestVersion = latestReleaseVersionFromAtom(releaseFeed)
                    ?: throw java.io.IOException("GitHub release feed has no version tag")
                val apkUrl = "https://github.com/marcioamaro/nightscout-tv-android/releases/download/v$latestVersion/nightscout-tv-android-v$latestVersion.apk"
                if (latestVersion.isBlank()) throw java.io.IOException("GitHub release has no version tag")
                runOnUiThread {
                    updateCheckInProgress = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    latestRelease = if (apkUrl.isNotBlank()) LatestRelease(latestVersion, apkUrl) else null
                    val isNewer = compareVersions(latestVersion, currentVersion) > 0
                    versionInfoText?.apply {
                        text = buildString {
                            append("Installed version: $currentVersion\nLatest version: $latestVersion\n")
                            append(when {
                                isNewer && apkUrl.isBlank() -> "Update found, but its APK is not attached to the release."
                                isNewer -> "A new version is available."
                                else -> "You are up to date."
                            })
                        }
                        setTextColor(if (isNewer) Color.rgb(255, 210, 120) else Color.rgb(185, 242, 210))
                    }
                    updateDownloadButton?.visibility = if (isNewer && apkUrl.isNotBlank()) View.VISIBLE else View.GONE
                    updateDownloadButton?.isEnabled = true
                }
            } catch (_: Exception) {
                runOnUiThread {
                    updateCheckInProgress = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    latestRelease = null
                    versionInfoText?.apply {
                        text = "Installed version: $currentVersion\nCould not check for updates. Check your internet connection."
                        setTextColor(Color.rgb(255, 190, 70))
                    }
                    updateDownloadButton?.visibility = View.GONE
                }
            }
        }
    }

    private fun latestReleaseVersionFromAtom(feed: String): String? = runCatching {
        val parser = org.xmlpull.v1.XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(feed.reader())
        var insideEntry = false
        var event = parser.eventType
        while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            when (event) {
                org.xmlpull.v1.XmlPullParser.START_TAG -> when (parser.name) {
                    "entry" -> insideEntry = true
                    "id" -> if (insideEntry) {
                        val id = parser.nextText()
                        Regex("/v([^/]+)$").find(id)?.groupValues?.get(1)?.let { return@runCatching it }
                    }
                }
                org.xmlpull.v1.XmlPullParser.END_TAG -> if (parser.name == "entry") insideEntry = false
            }
            event = parser.next()
        }
        null
    }.getOrNull()

    private fun compareVersions(first: String, second: String): Int {
        val firstParts = Regex("\\d+").findAll(first).mapNotNull { it.value.toIntOrNull() }.toList()
        val secondParts = Regex("\\d+").findAll(second).mapNotNull { it.value.toIntOrNull() }.toList()
        for (index in 0 until maxOf(firstParts.size, secondParts.size)) {
            val comparison = (firstParts.getOrNull(index) ?: 0).compareTo(secondParts.getOrNull(index) ?: 0)
            if (comparison != 0) return comparison
        }
        return 0
    }

    private fun registerDownloadReceiver() {
        if (downloadReceiverRegistered) return
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(downloadCompleteReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(downloadCompleteReceiver, filter)
        }
        downloadReceiverRegistered = true
    }

    private fun downloadAndInstallUpdate(release: LatestRelease) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            versionInfoText?.apply {
                text = "Allow installs from Nightscout TV in Android settings, then return here and choose Download and install."
                setTextColor(Color.rgb(255, 210, 120))
            }
            val settingsIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
            runCatching { startActivity(settingsIntent) }.onFailure {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
            return
        }
        try {
            val filename = "nightscout-tv-android-v${release.version}.apk"
            val request = DownloadManager.Request(Uri.parse(release.apkUrl))
                .setTitle("Nightscout TV ${release.version}")
                .setDescription("Downloading app update")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, filename)
            val downloadId = (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            prefs.edit().putLong("update_download_id", downloadId).apply()
            versionInfoText?.apply {
                text = "Downloading version ${release.version}... The Android installer will open when the download finishes."
                setTextColor(Color.rgb(210, 222, 235))
            }
            updateDownloadButton?.isEnabled = false
        } catch (_: Exception) {
            versionInfoText?.apply {
                text = "Could not start the update download. Check your internet connection and try again."
                setTextColor(Color.rgb(255, 190, 70))
            }
        }
    }

    private fun openDownloadedUpdate(downloadId: Long) {
        val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
        val cursor = manager.query(DownloadManager.Query().setFilterById(downloadId))
        val successful = cursor.use {
            it != null && it.moveToFirst() && it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL
        }
        prefs.edit().remove("update_download_id").apply()
        if (!successful) {
            versionInfoText?.apply {
                text = "The update download failed. Check your internet connection and try again."
                setTextColor(Color.rgb(255, 190, 70))
            }
            updateDownloadButton?.isEnabled = true
            return
        }
        val apkUri = manager.getUriForDownloadedFile(downloadId)
        if (apkUri == null) {
            versionInfoText?.apply {
                text = "The APK downloaded, but Android could not open the installer."
                setTextColor(Color.rgb(255, 190, 70))
            }
            updateDownloadButton?.isEnabled = true
            return
        }
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(installIntent) }.onFailure {
            versionInfoText?.apply {
                text = "Android could not start the package installer. Open the downloaded APK from Downloads."
                setTextColor(Color.rgb(255, 190, 70))
            }
            updateDownloadButton?.isEnabled = true
        }
    }

    private fun resumePendingUpdateDownload() {
        val downloadId = prefs.getLong("update_download_id", -1L)
        if (downloadId < 0L) return
        val cursor = (getSystemService(DOWNLOAD_SERVICE) as DownloadManager)
            .query(DownloadManager.Query().setFilterById(downloadId))
        val status = cursor.use {
            if (it != null && it.moveToFirst()) it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) else -1
        }
        if (status == DownloadManager.STATUS_SUCCESSFUL || status == DownloadManager.STATUS_FAILED) {
            openDownloadedUpdate(downloadId)
        }
    }

    override fun updateConnectionStatus() {
        val issue = monitor.connectionError ?: monitor.deviceError
        statusMessage?.apply {
            text = issue ?: "Connected to Nightscout."
            setTextColor(if (issue == null) Color.rgb(112, 230, 165) else Color.rgb(255, 190, 70))
        }
    }

    override fun updateReadingUi() {
        floatingButton?.text = if (monitor.overlayView == null) "Open floating window" else "Close floating window"
        glucoseText?.text = monitor.glucoseDisplayText()
        glucoseText?.setTextColor(monitor.glucoseDisplayColor())
        glucoseText?.setTypeface(android.graphics.Typeface.DEFAULT, if (monitor.isGlucoseStale()) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        trendText?.text = monitor.trendArrow(monitor.latest?.direction)
        trendText?.setTextColor(monitor.readingColor(monitor.latest?.sgv))
        trendText?.visibility = if (monitor.isGlucoseStale() || monitor.isGlucoseOutOfDisplayRange()) View.GONE else View.VISIBLE
        detailText?.text = monitor.detail()
        detailText?.setTextColor(if (monitor.connectionError != null) Color.rgb(255, 190, 70) else monitor.detailColor())
        readingStatusText?.text = if (monitor.isGlucoseStale()) "Reading is stale" else ""
        readingStatusText?.setTextColor(Color.rgb(255, 133, 133))
        readingStatusText?.visibility = if (monitor.isGlucoseStale()) View.VISIBLE else View.GONE
    }

    override fun onDestroy() {
        if (downloadReceiverRegistered) {
            runCatching { unregisterReceiver(downloadCompleteReceiver) }
            downloadReceiverRegistered = false
        }
        super.onDestroy()
        updateIo.shutdownNow()
    }
}