package com.lumadynamicnotch.app

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

class MainActivity : AppCompatActivity() {

    private val overlayPermissionReqCode = 4001
    private val locationPermissionReqCode = 4002

    private var widthSeek: SeekBar? = null
    private var heightSeek: SeekBar? = null
    private var topMarginSeek: SeekBar? = null
    private var offsetXSeek: SeekBar? = null

    private var widthValText: TextView? = null
    private var heightValText: TextView? = null
    private var topMarginValText: TextView? = null
    private var offsetXValText: TextView? = null
    private var locationStatusText: TextView? = null
    private var notifAccessStatusText: TextView? = null
    private var globalCityStatusText: TextView? = null

    private val styleButtons = ArrayList<TextView>()
    private val presetButtons = ArrayList<TextView>()
    private val chargeModeButtons = ArrayList<TextView>()

    private val suggestionHandler = Handler(Looper.getMainLooper())
    private var pendingSuggestionRunnable: Runnable? = null
    private var lastSuggestedCities: List<CitySuggestion> = emptyList()

    data class CitySuggestion(
        val displayLabel: String,
        val subtitle: String,
        val lat: Double,
        val lon: Double,
        val score: Int
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            val prefs = getSharedPreferences("lumadynamicnotch_prefs", Context.MODE_PRIVATE)
            if (prefs.contains("force_golden_hour")) {
                prefs.edit().remove("force_golden_hour").apply()
            }

            val rootScrollView = ScrollView(this).apply {
                setBackgroundColor(Color.parseColor("#000000"))
                isFillViewport = true
            }

            val mainLayout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(36, 72, 36, 90)
            }
            rootScrollView.addView(mainLayout)
            setContentView(rootScrollView)

            val headerBadge = TextView(this).apply {
                text = "LUMADYNAMICNOTCH • BUILD 11"
                textSize = 11f
                setTextColor(Color.parseColor("#30D158"))
                paint.isFakeBoldText = true
                setPadding(4, 0, 0, 4)
            }
            mainLayout.addView(headerBadge)

            val titleView = TextView(this).apply {
                text = "LumaDynamicNotch"
                textSize = 30f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
                setPadding(4, 0, 0, 4)
            }
            mainLayout.addView(titleView)

            val subtitleView = TextView(this).apply {
                text = "Global Weather • Lunar Age • Heatwave • Mist/Fog • Media & Battery Care"
                textSize = 12.5f
                setTextColor(Color.parseColor("#8E8E93"))
                setPadding(4, 0, 0, 26)
            }
            mainLayout.addView(subtitleView)

            val masterCard = createIosCard()
            val switchRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val switchTextCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            val switchLabel = TextView(this).apply {
                text = "Enable Notch Overlay"
                textSize = 16f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
            }
            val switchHint = TextView(this).apply {
                text = "Tap notch for media controls, lunar phase, heatwave, weather & AQI"
                textSize = 12f
                setTextColor(Color.parseColor("#8E8E93"))
            }
            switchTextCol.addView(switchLabel)
            switchTextCol.addView(switchHint)

            val overlayToggle = IosToggleSwitch(this).apply {
                isChecked = prefs.getBoolean("overlay_enabled", false)
                setOnCheckedChangeListener { enabled ->
                    prefs.edit().putBoolean("overlay_enabled", enabled).apply()
                    if (enabled) {
                        if (checkOverlayPermission()) {
                            startNotchService()
                            ensureLocationPermission()
                        } else {
                            requestOverlayPermission()
                        }
                    } else {
                        stopNotchService()
                    }
                }
            }
            switchRow.addView(switchTextCol)
            switchRow.addView(overlayToggle)
            masterCard.addView(switchRow)

            masterCard.addView(createDivider())

            val gpsRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 12, 0, 0)
            }
            val useCustomCity = prefs.getBoolean("use_custom_city", false)
            val customCityLabel = prefs.getString("custom_city_label", "") ?: ""
            val savedArea = prefs.getString("detected_location_label", "") ?: ""
            val locTv = TextView(this).apply {
                text = when {
                    useCustomCity && customCityLabel.isNotEmpty() -> "Global City: $customCityLabel"
                    savedArea.isNotEmpty() -> "GPS Location: $savedArea"
                    hasLocationPermission() -> "GPS: Detecting Area..."
                    else -> "GPS: Tap Sync to Allow"
                }
                textSize = 13f
                setTextColor(Color.parseColor("#30D158"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            locationStatusText = locTv

            val syncGpsBtn = TextView(this).apply {
                text = "Sync GPS"
                textSize = 12.5f
                setTextColor(Color.WHITE)
                background = createPillDrawable("#0A84FF", 16f)
                setPadding(24, 14, 24, 14)
                paint.isFakeBoldText = true
                setOnClickListener {
                    prefs.edit()
                        .putString("forced_weather", "")
                        .putBoolean("use_custom_city", false)
                        .apply()
                    globalCityStatusText?.text = "Mode: Live GPS Weather Active"
                    ensureLocationPermission()
                    broadcastRefreshWeather()
                    Toast.makeText(this@MainActivity, "Syncing live GPS weather...", Toast.LENGTH_SHORT).show()
                }
            }
            gpsRow.addView(locTv)
            gpsRow.addView(syncGpsBtn)
            masterCard.addView(gpsRow)
            mainLayout.addView(masterCard)

            mainLayout.addView(createSectionHeader("GLOBAL WEATHER ANYWHERE (WORLDWIDE CITY SEARCH)"))
            mainLayout.addView(buildGlobalCitySearchCard(prefs))

            mainLayout.addView(createSectionHeader("LIVE MEDIA, CALL/TIMER & SMART PEEK"))
            val liveCard = createIosCard()

            val mediaRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val mediaCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            mediaCol.addView(TextView(this).apply {
                text = "Live Music / Media Pill"
                textSize = 15f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
            })
            mediaCol.addView(TextView(this).apply {
                text = "Shows active track, equalizer, scrub bar & transport controls"
                textSize = 11.5f
                setTextColor(Color.parseColor("#8E8E93"))
            })
            val mediaToggle = IosToggleSwitch(this).apply {
                isChecked = prefs.getBoolean("media_pill_enabled", true)
                setOnCheckedChangeListener { enabled ->
                    prefs.edit().putBoolean("media_pill_enabled", enabled).apply()
                    broadcastUpdate()
                }
            }
            mediaRow.addView(mediaCol)
            mediaRow.addView(mediaToggle)
            liveCard.addView(mediaRow)

            liveCard.addView(createDivider())

            val callRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 12, 0, 0)
            }
            val callCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            callCol.addView(TextView(this).apply {
                text = "Call & Timer Live Activity"
                textSize = 15f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
            })
            callCol.addView(TextView(this).apply {
                text = "Displays active call / charging / timer badge in island"
                textSize = 11.5f
                setTextColor(Color.parseColor("#8E8E93"))
            })
            val callToggle = IosToggleSwitch(this).apply {
                isChecked = prefs.getBoolean("live_activity_enabled", true)
                setOnCheckedChangeListener { enabled ->
                    prefs.edit().putBoolean("live_activity_enabled", enabled).apply()
                    broadcastUpdate()
                }
            }
            callRow.addView(callCol)
            callRow.addView(callToggle)
            liveCard.addView(callRow)

            liveCard.addView(createDivider())

            val peekRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 12, 0, 0)
            }
            val peekCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            peekCol.addView(TextView(this).apply {
                text = "Smart Notification Peek"
                textSize = 15f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
            })
            val peekStatusTv = TextView(this).apply {
                text = if (isNotificationListenerEnabled()) {
                    "Notification Access: Granted"
                } else {
                    "Notification Access: Tap Access to enable"
                }
                textSize = 11.5f
                setTextColor(
                    if (isNotificationListenerEnabled()) Color.parseColor("#30D158")
                    else Color.parseColor("#FF9F0A")
                )
            }
            notifAccessStatusText = peekStatusTv
            peekCol.addView(peekStatusTv)

            val peekRightCol = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val grantBtn = TextView(this).apply {
                text = "Access"
                textSize = 12f
                setTextColor(Color.WHITE)
                background = createPillDrawable("#0A84FF", 15f)
                setPadding(18, 12, 18, 12)
                paint.isFakeBoldText = true
                setOnClickListener {
                    try {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    } catch (_: Exception) {
                    }
                }
            }
            val peekToggle = IosToggleSwitch(this).apply {
                isChecked = prefs.getBoolean("smart_peek_enabled", true)
                setOnCheckedChangeListener { enabled ->
                    prefs.edit().putBoolean("smart_peek_enabled", enabled).apply()
                    broadcastUpdate()
                }
            }
            peekRightCol.addView(grantBtn)
            peekRightCol.addView(View(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(14, 1)
            })
            peekRightCol.addView(peekToggle)

            peekRow.addView(peekCol)
            peekRow.addView(peekRightCol)
            liveCard.addView(peekRow)

            val filterLabel = TextView(this).apply {
                text = "Allowed Peek Apps (package keywords, comma-separated; blank = all)"
                textSize = 12f
                setTextColor(Color.parseColor("#8E8E93"))
                setPadding(0, 14, 0, 6)
            }
            liveCard.addView(filterLabel)

            val filterInput = EditText(this).apply {
                setText(prefs.getString("peek_allowed_apps", "") ?: "")
                hint = "e.g. whatsapp, gmail, messages"
                setTextColor(Color.WHITE)
                setHintTextColor(Color.parseColor("#636366"))
                textSize = 13f
                background = createPillDrawable("#2C2C2E", 16f)
                setPadding(20, 14, 20, 14)
            }
            liveCard.addView(filterInput)

            val saveFilterBtn = TextView(this).apply {
                text = "Save Peek App Filter"
                textSize = 12.5f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = createPillDrawable("#2C2C2E", 16f)
                setPadding(18, 14, 18, 14)
                paint.isFakeBoldText = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = 10
                }
                setOnClickListener {
                    val cleaned = filterInput.text.toString().trim()
                    prefs.edit().putString("peek_allowed_apps", cleaned).apply()
                    broadcastUpdate()
                    Toast.makeText(
                        this@MainActivity,
                        if (cleaned.isEmpty()) "Peek enabled for all apps" else "Saved peek filter: $cleaned",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            liveCard.addView(saveFilterBtn)
            mainLayout.addView(liveCard)

            mainLayout.addView(createSectionHeader("SCREEN COMPATIBILITY & BATTERY GUARD"))
            val guardCard = createIosCard()

            val screenGuardRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val screenGuardCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            screenGuardCol.addView(TextView(this).apply {
                text = "Pause Animation When Screen Off"
                textSize = 15f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
            })
            screenGuardCol.addView(TextView(this).apply {
                text = "Stops animator loop when display turns off to save battery & heat"
                textSize = 11.5f
                setTextColor(Color.parseColor("#8E8E93"))
            })
            val screenGuardToggle = IosToggleSwitch(this).apply {
                isChecked = prefs.getBoolean("pause_when_screen_off", true)
                setOnCheckedChangeListener { enabled ->
                    prefs.edit().putBoolean("pause_when_screen_off", enabled).apply()
                    broadcastUpdate()
                }
            }
            screenGuardRow.addView(screenGuardCol)
            screenGuardRow.addView(screenGuardToggle)
            guardCard.addView(screenGuardRow)

            guardCard.addView(createDivider())

            val landscapeRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 12, 0, 0)
            }
            val landscapeCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            landscapeCol.addView(TextView(this).apply {
                text = "Auto-Hide in Landscape Mode"
                textSize = 15f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
            })
            landscapeCol.addView(TextView(this).apply {
                text = "Prevents overlap during landscape videos or gaming"
                textSize = 11.5f
                setTextColor(Color.parseColor("#8E8E93"))
            })
            val landscapeToggle = IosToggleSwitch(this).apply {
                isChecked = prefs.getBoolean("hide_in_landscape", true)
                setOnCheckedChangeListener { enabled ->
                    prefs.edit().putBoolean("hide_in_landscape", enabled).apply()
                    broadcastUpdate()
                }
            }
            landscapeRow.addView(landscapeCol)
            landscapeRow.addView(landscapeToggle)
            guardCard.addView(landscapeRow)
            mainLayout.addView(guardCard)

            mainLayout.addView(createSectionHeader("IPHONE BATTERY OPTIMIZATION & EDGE GLOW"))
            val batteryCard = createIosCard()

            val glowRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val glowCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            glowCol.addView(TextView(this).apply {
                text = "Battery Edge Glow"
                textSize = 15f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
            })
            glowCol.addView(TextView(this).apply {
                text = "Green glow while charging • Red glow <= 20%"
                textSize = 11.5f
                setTextColor(Color.parseColor("#8E8E93"))
            })
            val glowToggle = IosToggleSwitch(this).apply {
                isChecked = prefs.getBoolean("battery_edge_glow", true)
                setOnCheckedChangeListener { enabled ->
                    prefs.edit().putBoolean("battery_edge_glow", enabled).apply()
                    broadcastUpdate()
                }
            }
            glowRow.addView(glowCol)
            glowRow.addView(glowToggle)
            batteryCard.addView(glowRow)

            batteryCard.addView(createDivider())

            val optRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 12, 0, 0)
            }
            val optCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            optCol.addView(TextView(this).apply {
                text = "Optimized Battery Charging"
                textSize = 15f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
            })
            optCol.addView(TextView(this).apply {
                text = "Reduces aging by learning daily charging habits"
                textSize = 11.5f
                setTextColor(Color.parseColor("#8E8E93"))
            })
            val optToggle = IosToggleSwitch(this).apply {
                isChecked = prefs.getBoolean("optimized_battery_charging", true)
                setOnCheckedChangeListener { enabled ->
                    prefs.edit().putBoolean("optimized_battery_charging", enabled).apply()
                    broadcastUpdate()
                }
            }
            optRow.addView(optCol)
            optRow.addView(optToggle)
            batteryCard.addView(optRow)

            batteryCard.addView(createDivider())

            val limitTitle = TextView(this).apply {
                text = "Charging Optimization Mode (iPhone Style)"
                textSize = 13.5f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
                setPadding(0, 12, 0, 8)
            }
            batteryCard.addView(limitTitle)

            val limitGrid = GridLayout(this).apply { columnCount = 2 }
            val chargeModes = arrayOf("Optimized Charging", "80% Charge Limit")
            val limitActive = prefs.getBoolean("charge_limit_80", false)
            val savedModeIdx = if (limitActive) 1 else 0

            chargeModeButtons.clear()
            chargeModes.forEachIndexed { idx, label ->
                val chip = TextView(this).apply {
                    text = label
                    textSize = 12.5f
                    gravity = Gravity.CENTER
                    setPadding(14, 20, 14, 20)
                    paint.isFakeBoldText = true
                    setOnClickListener {
                        val is80 = idx == 1
                        prefs.edit()
                            .putBoolean("charge_limit_80", is80)
                            .putString("charging_profile_mode", if (is80) "80_LIMIT" else "OPTIMIZED")
                            .apply()
                        updateChipSelection(chargeModeButtons, idx)
                        broadcastUpdate()
                        Toast.makeText(
                            this@MainActivity,
                            if (is80) "80% Charge Limit selected" else "Optimized Charging selected",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                val params = GridLayout.LayoutParams().apply {
                    width = 0
                    height = LinearLayout.LayoutParams.WRAP_CONTENT
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(8, 8, 8, 8)
                }
                chargeModeButtons.add(chip)
                limitGrid.addView(chip, params)
            }
            updateChipSelection(chargeModeButtons, savedModeIdx)
            batteryCard.addView(limitGrid)
            mainLayout.addView(batteryCard)

            mainLayout.addView(createSectionHeader("WEATHER PREFERENCES & LUNAR CONTROLS"))
            val weatherCtrlCard = createIosCard()

            val unitRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val unitCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            unitCol.addView(TextView(this).apply {
                text = "Temperature in Fahrenheit (°F)"
                textSize = 15f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
            })
            unitCol.addView(TextView(this).apply {
                text = "Off = Celsius (°C) • On = Fahrenheit (°F)"
                textSize = 11.5f
                setTextColor(Color.parseColor("#8E8E93"))
            })
            val unitSwitch = IosToggleSwitch(this).apply {
                isChecked = prefs.getBoolean("use_fahrenheit", false)
                setOnCheckedChangeListener { useF ->
                    prefs.edit().putBoolean("use_fahrenheit", useF).apply()
                    broadcastUpdate()
                }
            }
            unitRow.addView(unitCol)
            unitRow.addView(unitSwitch)
            weatherCtrlCard.addView(unitRow)

            weatherCtrlCard.addView(createDivider())

            val lunarCycleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 12, 0, 0)
            }
            val lunarCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            lunarCol.addView(TextView(this).apply {
                text = "Day-by-Day Moon Phase Cycle Demo"
                textSize = 15f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
            })
            lunarCol.addView(TextView(this).apply {
                text = "Animates Day 1 -> Day 2 -> Day 3 ... Full Moon -> Waning (Off = Live Lunar Age)"
                textSize = 11.5f
                setTextColor(Color.parseColor("#8E8E93"))
            })
            val lunarCycleSwitch = IosToggleSwitch(this).apply {
                isChecked = prefs.getBoolean("lunar_phase_cycle_demo", true)
                setOnCheckedChangeListener { enabled ->
                    prefs.edit().putBoolean("lunar_phase_cycle_demo", enabled).apply()
                    broadcastUpdate()
                }
            }
            lunarCycleRow.addView(lunarCol)
            lunarCycleRow.addView(lunarCycleSwitch)
            weatherCtrlCard.addView(lunarCycleRow)
            mainLayout.addView(weatherCtrlCard)

            mainLayout.addView(createSectionHeader("TOP NOTCH STYLES"))
            val styleCard = createIosCard()
            val styleGrid = GridLayout(this).apply { columnCount = 2 }
            val styles = arrayOf(
                "Dynamic Island",
                "iPhone Notch",
                "Split Island",
                "Mini Capsule",
                "Pill Notch",
                "Edge Notch"
            )
            val savedStyle = prefs.getInt("notch_style", 0)

            styleButtons.clear()
            styles.forEachIndexed { index, label ->
                val chip = TextView(this).apply {
                    text = label
                    textSize = 13.5f
                    gravity = Gravity.CENTER
                    setPadding(16, 24, 16, 24)
                    paint.isFakeBoldText = true
                    setOnClickListener {
                        prefs.edit().putInt("notch_style", index).apply()
                        updateChipSelection(styleButtons, index)
                        if (index == 1 || index == 5) {
                            prefs.edit().putInt("notch_top_margin", 0).apply()
                            topMarginSeek?.progress = 0
                            topMarginValText?.text = "0 dp"
                        } else if (prefs.getInt("notch_top_margin", 8) == 0) {
                            prefs.edit().putInt("notch_top_margin", 8).apply()
                            topMarginSeek?.progress = 8
                            topMarginValText?.text = "8 dp"
                        }
                        broadcastUpdate()
                    }
                }
                val params = GridLayout.LayoutParams().apply {
                    width = 0
                    height = LinearLayout.LayoutParams.WRAP_CONTENT
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(8, 8, 8, 8)
                }
                styleButtons.add(chip)
                styleGrid.addView(chip, params)
            }
            updateChipSelection(styleButtons, savedStyle)
            styleCard.addView(styleGrid)
            mainLayout.addView(styleCard)

            mainLayout.addView(createSectionHeader("PHONE CUTOUT PRESETS"))
            val presetCard = createIosCard()
            val presetGrid = GridLayout(this).apply { columnCount = 2 }
            val presets = arrayOf(
                "S21 / S22 / S23 Ultra",
                "S24 / S25 / S27 Ultra",
                "Google Pixel Pro",
                "Center Punch Default"
            )
            val savedPreset = prefs.getInt("preset_index", 0)

            presetButtons.clear()
            presets.forEachIndexed { index, label ->
                val chip = TextView(this).apply {
                    text = label
                    textSize = 12.5f
                    gravity = Gravity.CENTER
                    setPadding(14, 22, 14, 22)
                    paint.isFakeBoldText = true
                    setOnClickListener {
                        updateChipSelection(presetButtons, index)
                        val cfg = when (index) {
                            0 -> intArrayOf(225, 44, 8, 0)
                            1 -> intArrayOf(212, 42, 9, 0)
                            2 -> intArrayOf(216, 44, 11, 0)
                            else -> intArrayOf(230, 44, 9, 0)
                        }
                        applyCalibration(prefs, index, cfg[0], cfg[1], cfg[2], cfg[3])
                    }
                }
                val params = GridLayout.LayoutParams().apply {
                    width = 0
                    height = LinearLayout.LayoutParams.WRAP_CONTENT
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(8, 8, 8, 8)
                }
                presetButtons.add(chip)
                presetGrid.addView(chip, params)
            }
            updateChipSelection(presetButtons, savedPreset)
            presetCard.addView(presetGrid)
            mainLayout.addView(presetCard)

            mainLayout.addView(createSectionHeader("CAMERA ALIGNMENT & SIZE"))
            val dimCard = createIosCard()

            val initW = prefs.getInt("notch_width", 225)
            val wRow = createIosSliderRow("Width", 130, 340, initW) { v ->
                prefs.edit().putInt("notch_width", v).apply()
                broadcastUpdate()
            }
            widthValText = wRow.first
            widthSeek = wRow.second
            dimCard.addView(wRow.third)

            val initH = prefs.getInt("notch_height", 44)
            val hRow = createIosSliderRow("Height", 30, 72, initH) { v ->
                prefs.edit().putInt("notch_height", v).apply()
                broadcastUpdate()
            }
            heightValText = hRow.first
            heightSeek = hRow.second
            dimCard.addView(hRow.third)

            val initTop = prefs.getInt("notch_top_margin", 8)
            val tRow = createIosSliderRow("Top Position (Y)", 0, 50, initTop) { v ->
                prefs.edit().putInt("notch_top_margin", v).apply()
                broadcastUpdate()
            }
            topMarginValText = tRow.first
            topMarginSeek = tRow.second
            dimCard.addView(tRow.third)

            val initX = prefs.getInt("notch_offset_x", 0)
            val xRow = createIosSliderRow("Left / Right Offset (X)", -60, 60, initX) { v ->
                prefs.edit().putInt("notch_offset_x", v).apply()
                broadcastUpdate()
            }
            offsetXValText = xRow.first
            offsetXSeek = xRow.second
            dimCard.addView(xRow.third)

            mainLayout.addView(dimCard)

            mainLayout.addView(createSectionHeader("WEATHER CONDITIONS & SIMULATIONS"))
            val weatherCard = createIosCard()
            val weatherGrid = GridLayout(this).apply {
                columnCount = 3
                alignmentMode = GridLayout.ALIGN_BOUNDS
            }
            val weathers = arrayOf(
                "Live GPS", "Sunny", "Partly Cloudy",
                "Golden Hour", "Night Clear", "Star Gazing",
                "Clouds", "Grey Sky", "Mist",
                "Fog", "Heatwave", "Rain",
                "Thunder", "Snow", "Drizzle",
                "Hail", "Windy", "Dust"
            )
            weathers.forEach { weatherType ->
                val isLiveBtn = weatherType == "Live GPS"
                val isGoldenBtn = weatherType == "Golden Hour"
                val isSunnyBtn = weatherType == "Sunny"
                val isHeatBtn = weatherType == "Heatwave"
                val isMoonBtn = weatherType == "Night Clear" || weatherType == "Star Gazing"
                val isGreyBtn = weatherType == "Grey Sky" || weatherType == "Fog" || weatherType == "Mist"
                val bgHex = when {
                    isLiveBtn -> "#0A84FF"
                    isHeatBtn -> "#5E1F06"
                    isGoldenBtn -> "#5C3D06"
                    isSunnyBtn -> "#4D3B00"
                    isMoonBtn -> "#1D264A"
                    isGreyBtn -> "#3A3F47"
                    else -> "#2C2C2E"
                }
                val txtColor = when {
                    isHeatBtn -> Color.parseColor("#FF9F0A")
                    isGoldenBtn || isSunnyBtn -> Color.parseColor("#FFD60A")
                    isMoonBtn -> Color.parseColor("#D8E6FF")
                    else -> Color.WHITE
                }
                val btn = Button(this).apply {
                    text = weatherType
                    textSize = 11.2f
                    isAllCaps = false
                    setTextColor(txtColor)
                    background = createPillDrawable(bgHex, 18f)
                    setOnClickListener {
                        if (isLiveBtn) {
                            prefs.edit()
                                .putString("forced_weather", "")
                                .putBoolean("use_custom_city", false)
                                .apply()
                            globalCityStatusText?.text = "Mode: Live GPS Weather Active"
                            ensureLocationPermission()
                            broadcastRefreshWeather()
                            Toast.makeText(this@MainActivity, "Live GPS Weather Active", Toast.LENGTH_SHORT).show()
                        } else {
                            val key = when (weatherType) {
                                "Golden Hour" -> "golden_hour"
                                "Partly Cloudy" -> "partly_cloudy"
                                "Night Clear" -> "night_clear"
                                "Star Gazing" -> "star_gazing"
                                "Grey Sky" -> "grey_sky"
                                else -> weatherType.lowercase(Locale.US)
                            }
                            prefs.edit().putString("forced_weather", key).apply()
                            broadcastUpdate()
                            Toast.makeText(this@MainActivity, "Weather: $weatherType", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                val params = GridLayout.LayoutParams().apply {
                    width = 0
                    height = LinearLayout.LayoutParams.WRAP_CONTENT
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(6, 6, 6, 6)
                }
                weatherGrid.addView(btn, params)
            }
            weatherCard.addView(weatherGrid)
            mainLayout.addView(weatherCard)
        } catch (_: Exception) {
            Toast.makeText(this, "Unable to open settings safely", Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildGlobalCitySearchCard(prefs: SharedPreferences): LinearLayout {
        val globalCard = createIosCard()

        val globalStatus = TextView(this).apply {
            val useCustom = prefs.getBoolean("use_custom_city", false)
            val customCityLabel = prefs.getString("custom_city_label", "") ?: ""
            text = if (useCustom && customCityLabel.isNotEmpty()) {
                "Active Global City: $customCityLabel"
            } else {
                "Mode: Live GPS Weather Active"
            }
            textSize = 12.5f
            setTextColor(Color.parseColor("#64D2FF"))
            paint.isFakeBoldText = true
            setPadding(0, 0, 0, 10)
        }
        globalCityStatusText = globalStatus
        globalCard.addView(globalStatus)

        val suggestionsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = createPillDrawable("#252527", 16f)
            setPadding(12, 8, 12, 8)
            visibility = View.GONE
        }

        val cityInput = EditText(this).apply {
            val customCityLabel = prefs.getString("custom_city_label", "") ?: ""
            setText(customCityLabel)
            hint = "Type any city worldwide (e.g. Karachi, Tokyo, London)..."
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#636366"))
            textSize = 13.5f
            background = createPillDrawable("#2C2C2E", 16f)
            setPadding(22, 16, 22, 16)
        }
        globalCard.addView(cityInput)

        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 8)
        }
        globalCard.addView(spacer)
        globalCard.addView(suggestionsContainer)

        cityInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val typed = s?.toString()?.trim() ?: ""
                pendingSuggestionRunnable?.let { suggestionHandler.removeCallbacks(it) }

                if (typed.length < 2) {
                    suggestionsContainer.removeAllViews()
                    suggestionsContainer.visibility = View.GONE
                    return
                }

                pendingSuggestionRunnable = Runnable {
                    fetchCitySuggestionsWithSpellingMatch(prefs, cityInput, suggestionsContainer, typed)
                }
                suggestionHandler.postDelayed(pendingSuggestionRunnable!!, 260L)
            }
        })

        val cityBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 12, 0, 0)
        }

        val searchCityBtn = TextView(this).apply {
            text = "Set Global City"
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = createPillDrawable("#0A84FF", 16f)
            setPadding(18, 16, 18, 16)
            paint.isFakeBoldText = true
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f).apply {
                marginEnd = 8
            }
            setOnClickListener {
                val query = cityInput.text.toString().trim()
                if (query.isEmpty()) {
                    Toast.makeText(this@MainActivity, "Enter a city name first", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val bestMatch = lastSuggestedCities.firstOrNull()
                if (bestMatch != null) {
                    applySelectedCity(prefs, cityInput, suggestionsContainer, bestMatch)
                } else {
                    fetchCitySuggestionsWithSpellingMatch(prefs, cityInput, suggestionsContainer, query, autoSelectFirst = true)
                }
            }
        }

        val backToGpsBtn = TextView(this).apply {
            text = "Use Live GPS"
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = createPillDrawable("#2C2C2E", 16f)
            setPadding(18, 16, 18, 16)
            paint.isFakeBoldText = true
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f).apply {
                marginStart = 8
            }
            setOnClickListener {
                prefs.edit()
                    .putBoolean("use_custom_city", false)
                    .putString("forced_weather", "")
                    .apply()
                suggestionsContainer.removeAllViews()
                suggestionsContainer.visibility = View.GONE
                globalCityStatusText?.text = "Mode: Live GPS Weather Active"
                locationStatusText?.text = "GPS: Syncing..."
                ensureLocationPermission()
                broadcastRefreshWeather()
                Toast.makeText(this@MainActivity, "Switched back to Live GPS", Toast.LENGTH_SHORT).show()
            }
        }

        cityBtnRow.addView(searchCityBtn)
        cityBtnRow.addView(backToGpsBtn)
        globalCard.addView(cityBtnRow)
        return globalCard
    }

    private fun fetchCitySuggestionsWithSpellingMatch(
        prefs: SharedPreferences,
        cityInput: EditText,
        suggestionsContainer: LinearLayout,
        rawQuery: String,
        autoSelectFirst: Boolean = false
    ) {
        val candidates = ArrayList<CitySuggestion>()
        val seenKeys = HashSet<String>()

        Thread {
            try {
                val queriesToTry = buildSpellingVariants(rawQuery)
                for (variant in queriesToTry) {
                    val encoded = URLEncoder.encode(variant, "UTF-8")
                    val geoUrl = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=6&language=en&format=json"
                    val conn = (URL(geoUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 6000
                        readTimeout = 6000
                    }
                    val body = conn.inputStream.bufferedReader().readText()
                    conn.disconnect()

                    val results: JSONArray? = JSONObject(body).optJSONArray("results")
                    if (results != null) {
                        for (i in 0 until results.length()) {
                            val item = results.getJSONObject(i)
                            val name = item.optString("name", "").trim()
                            if (name.isEmpty()) continue
                            val admin1 = item.optString("admin1", "").trim()
                            val country = item.optString("country", "").trim()
                            val lat = item.getDouble("latitude")
                            val lon = item.getDouble("longitude")

                            val dedupeKey = "${name.lowercase(Locale.US)}|${country.lowercase(Locale.US)}|${String.format(Locale.US, "%.1f", lat)}|${String.format(Locale.US, "%.1f", lon)}"
                            if (seenKeys.contains(dedupeKey)) continue
                            seenKeys.add(dedupeKey)

                            val shortLabel = listOf(name, country)
                                .filter { it.isNotBlank() }
                                .distinct()
                                .joinToString(", ")

                            val detailSub = listOf(admin1, country, String.format(Locale.US, "%.2f°, %.2f°", lat, lon))
                                .filter { it.isNotBlank() }
                                .distinct()
                                .joinToString(" • ")

                            val score = computeSpellingMatchScore(rawQuery, name, country)
                            candidates.add(
                                CitySuggestion(
                                    displayLabel = shortLabel,
                                    subtitle = detailSub,
                                    lat = lat,
                                    lon = lon,
                                    score = score
                                )
                            )
                        }
                    }
                    if (candidates.size >= 6) break
                }

                val ranked = candidates.sortedByDescending { it.score }.take(6)
                lastSuggestedCities = ranked

                runOnUiThread {
                    if (autoSelectFirst && ranked.isNotEmpty()) {
                        applySelectedCity(prefs, cityInput, suggestionsContainer, ranked.first())
                        return@runOnUiThread
                    }
                    renderSuggestionRows(prefs, cityInput, suggestionsContainer, ranked, rawQuery)
                }
            } catch (_: Exception) {
                runOnUiThread {
                    suggestionsContainer.removeAllViews()
                    suggestionsContainer.visibility = View.GONE
                }
            }
        }.start()
    }

    private fun buildSpellingVariants(raw: String): List<String> {
        val clean = raw.trim()
        val variants = LinkedHashSet<String>()
        variants.add(clean)
        if (clean.length >= 4) {
            variants.add(clean.dropLast(1))
        }
        if (clean.endsWith("i", ignoreCase = true) && clean.length >= 4) {
            variants.add(clean + "e")
        }
        return variants.toList()
    }

    private fun computeSpellingMatchScore(query: String, cityName: String, country: String): Int {
        val q = query.lowercase(Locale.US).trim()
        val c = cityName.lowercase(Locale.US).trim()
        val ctr = country.lowercase(Locale.US).trim()

        if (c == q) return 1000
        if (c.startsWith(q)) return 850 - (c.length - q.length) * 8
        if (c.contains(q)) return 650 - (c.length - q.length) * 5

        val dist = levenshteinDistance(q, c)
        val maxLen = max(q.length, c.length).coerceAtLeast(1)
        val similarity = ((1.0 - (dist.toDouble() / maxLen.toDouble())) * 500.0).toInt()
        val countryBonus = if (ctr.contains(q)) 60 else 0
        return similarity + countryBonus
    }

    private fun levenshteinDistance(a: String, b: String): Int {
        val m = a.length
        val n = b.length
        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in 0..m) dp[i][0] = i
        for (j in 0..n) dp[0][j] = j
        for (i in 1..m) {
            for (j in 1..n) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[i][j] = min(
                    min(dp[i - 1][j] + 1, dp[i][j - 1] + 1),
                    dp[i - 1][j - 1] + cost
                )
            }
        }
        return dp[m][n]
    }

    private fun renderSuggestionRows(
        prefs: SharedPreferences,
        cityInput: EditText,
        suggestionsContainer: LinearLayout,
        items: List<CitySuggestion>,
        rawQuery: String
    ) {
        suggestionsContainer.removeAllViews()
        if (items.isEmpty()) {
            val emptyTv = TextView(this).apply {
                text = "No matching city found for \"$rawQuery\""
                textSize = 12.5f
                setTextColor(Color.parseColor("#FF9F0A"))
                setPadding(12, 10, 12, 10)
            }
            suggestionsContainer.addView(emptyTv)
            suggestionsContainer.visibility = View.VISIBLE
            return
        }

        items.forEachIndexed { index, sug ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(12, 10, 12, 10)
                background = createPillDrawable("#323236", 12f)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (index > 0) topMargin = 6
                }
                setOnClickListener {
                    applySelectedCity(prefs, cityInput, suggestionsContainer, sug)
                }
            }
            val titleTv = TextView(this).apply {
                text = sug.displayLabel
                textSize = 13.5f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
            }
            val subTv = TextView(this).apply {
                text = sug.subtitle
                textSize = 11f
                setTextColor(Color.parseColor("#A1A1A6"))
            }
            row.addView(titleTv)
            row.addView(subTv)
            suggestionsContainer.addView(row)
        }
        suggestionsContainer.visibility = View.VISIBLE
    }

    private fun applySelectedCity(
        prefs: SharedPreferences,
        cityInput: EditText,
        suggestionsContainer: LinearLayout,
        city: CitySuggestion
    ) {
        prefs.edit()
            .putBoolean("use_custom_city", true)
            .putString("custom_city_label", city.displayLabel)
            .putFloat("custom_city_lat", city.lat.toFloat())
            .putFloat("custom_city_lon", city.lon.toFloat())
            .putString("forced_weather", "")
            .apply()

        cityInput.setText(city.displayLabel)
        suggestionsContainer.removeAllViews()
        suggestionsContainer.visibility = View.GONE
        globalCityStatusText?.text = "Active Global City: ${city.displayLabel}"
        locationStatusText?.text = "Global City: ${city.displayLabel}"
        broadcastRefreshWeather()
        Toast.makeText(this, "Weather set for ${city.displayLabel}", Toast.LENGTH_SHORT).show()
    }

    override fun onResume() {
        super.onResume()
        try {
            val prefs = getSharedPreferences("lumadynamicnotch_prefs", Context.MODE_PRIVATE)
            val useCustom = prefs.getBoolean("use_custom_city", false)
            val customLabel = prefs.getString("custom_city_label", "") ?: ""
            val savedArea = prefs.getString("detected_location_label", "") ?: ""
            if (useCustom && customLabel.isNotEmpty()) {
                locationStatusText?.text = "Global City: $customLabel"
            } else if (savedArea.isNotEmpty()) {
                locationStatusText?.text = "GPS Location: $savedArea"
            }
            val granted = isNotificationListenerEnabled()
            notifAccessStatusText?.text = if (granted) {
                "Notification Access: Granted"
            } else {
                "Notification Access: Tap Access to enable"
            }
            notifAccessStatusText?.setTextColor(
                if (granted) Color.parseColor("#30D158") else Color.parseColor("#FF9F0A")
            )
        } catch (_: Exception) {
        }
    }

    private fun isNotificationListenerEnabled(): Boolean {
        return try {
            val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            if (TextUtils.isEmpty(flat)) return false
            val target = ComponentName(this, NotchNotificationListenerService::class.java).flattenToString()
            flat.split(":").any { it.equals(target, ignoreCase = true) }
        } catch (_: Exception) {
            false
        }
    }

    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private fun ensureLocationPermission() {
        try {
            if (!hasLocationPermission()) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                    locationPermissionReqCode
                )
            }
        } catch (_: Exception) {
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        try {
            if (requestCode == locationPermissionReqCode && hasLocationPermission()) {
                locationStatusText?.text = "GPS: Detecting Area..."
                broadcastRefreshWeather()
            }
        } catch (_: Exception) {
        }
    }

    private fun applyCalibration(
        prefs: SharedPreferences,
        presetIdx: Int,
        w: Int,
        h: Int,
        top: Int,
        offX: Int
    ) {
        prefs.edit()
            .putInt("preset_index", presetIdx)
            .putInt("notch_width", w)
            .putInt("notch_height", h)
            .putInt("notch_top_margin", top)
            .putInt("notch_offset_x", offX)
            .apply()

        widthSeek?.progress = (w - 130).coerceIn(0, 210)
        heightSeek?.progress = (h - 30).coerceIn(0, 42)
        topMarginSeek?.progress = top.coerceIn(0, 50)
        offsetXSeek?.progress = (offX + 60).coerceIn(0, 120)

        widthValText?.text = "$w dp"
        heightValText?.text = "$h dp"
        topMarginValText?.text = "$top dp"
        offsetXValText?.text = "$offX dp"

        broadcastUpdate()
    }

    private fun updateChipSelection(chips: List<TextView>, selectedIndex: Int) {
        chips.forEachIndexed { idx, tv ->
            if (idx == selectedIndex) {
                tv.background = createPillDrawable("#0A84FF", 18f)
                tv.setTextColor(Color.WHITE)
            } else {
                tv.background = createPillDrawable("#2C2C2E", 18f)
                tv.setTextColor(Color.parseColor("#D1D1D6"))
            }
        }
    }

    private fun createDivider(): View {
        return View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                setMargins(0, 18, 0, 4)
            }
            setBackgroundColor(Color.parseColor("#2C2C2E"))
        }
    }

    private fun createSectionHeader(title: String): TextView {
        return TextView(this).apply {
            text = title
            textSize = 11.5f
            setTextColor(Color.parseColor("#8E8E93"))
            paint.isFakeBoldText = true
            setPadding(8, 22, 0, 8)
        }
    }

    private fun createIosCard(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = createPillDrawable("#1C1C1E", 26f)
            setPadding(24, 22, 24, 22)
        }
    }

    private fun createPillDrawable(hexColor: String, radiusPx: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(Color.parseColor(hexColor))
        }
    }

    @SuppressLint("SetTextI18n")
    private fun createIosSliderRow(
        label: String,
        min: Int,
        max: Int,
        initial: Int,
        onProgress: (Int) -> Unit
    ): Triple<TextView, SeekBar, LinearLayout> {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 6, 0, 12)
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val lbl = TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
        }
        val valLbl = TextView(this).apply {
            text = "$initial dp"
            setTextColor(Color.parseColor("#0A84FF"))
            textSize = 13.5f
            paint.isFakeBoldText = true
        }
        topRow.addView(lbl)
        topRow.addView(valLbl)

        val seekBar = SeekBar(this).apply {
            this.max = max - min
            progress = (initial - min).coerceIn(0, max - min)
            setPadding(0, 12, 0, 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val value = min + progress
                    valLbl.text = "$value dp"
                    if (fromUser) onProgress(value)
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        container.addView(topRow)
        container.addView(seekBar)
        return Triple(valLbl, seekBar, container)
    }

    private fun checkOverlayPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(this)
        } else {
            true
        }
    }

    @Suppress("DEPRECATION")
    private fun requestOverlayPermission() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivityForResult(intent, overlayPermissionReqCode)
            }
        } catch (_: Exception) {
        }
    }

    private fun startNotchService() {
        try {
            val intent = Intent(this, NotchOverlayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        } catch (_: Exception) {
        }
    }

    private fun stopNotchService() {
        try {
            stopService(Intent(this, NotchOverlayService::class.java))
        } catch (_: Exception) {
        }
    }

    private fun broadcastUpdate() {
        try {
            sendBroadcast(Intent("com.lumadynamicnotch.app.UPDATE_CONFIG").setPackage(packageName))
        } catch (_: Exception) {
        }
    }

    private fun broadcastRefreshWeather() {
        try {
            sendBroadcast(Intent("com.lumadynamicnotch.app.REFRESH_WEATHER").setPackage(packageName))
        } catch (_: Exception) {
        }
    }
}

class IosToggleSwitch @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var checked = false
    private var progress = 0.0f
    private var animator: ValueAnimator? = null
    private var listener: ((Boolean) -> Unit)? = null

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        setShadowLayer(4f, 0f, 2f, Color.parseColor("#40000000"))
    }
    private val boundsRect = RectF()

    var isChecked: Boolean
        get() = checked
        set(value) {
            if (checked != value) {
                checked = value
                progress = if (value) 1.0f else 0.0f
                invalidate()
            }
        }

    fun setOnCheckedChangeListener(l: (Boolean) -> Unit) {
        this.listener = l
    }

    init {
        @Suppress("DEPRECATION")
        setLayerType(LAYER_TYPE_SOFTWARE, thumbPaint)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val d = resources.displayMetrics.density
        setMeasuredDimension((52 * d).toInt(), (32 * d).toInt())
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            checked = !checked
            animateToggle()
            listener?.invoke(checked)
        }
        return true
    }

    private fun animateToggle() {
        animator?.cancel()
        val target = if (checked) 1.0f else 0.0f
        animator = ValueAnimator.ofFloat(progress, target).apply {
            duration = 200
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        boundsRect.set(0f, 0f, width.toFloat(), height.toFloat())
        val radius = height / 2f

        val activeColor = Color.parseColor("#34C759")
        val inactiveColor = Color.parseColor("#39393D")

        val r = (Color.red(inactiveColor) + progress * (Color.red(activeColor) - Color.red(inactiveColor))).toInt()
        val g = (Color.green(inactiveColor) + progress * (Color.green(activeColor) - Color.green(inactiveColor))).toInt()
        val b = (Color.blue(inactiveColor) + progress * (Color.blue(activeColor) - Color.blue(inactiveColor))).toInt()

        bgPaint.color = Color.rgb(r, g, b)
        canvas.drawRoundRect(boundsRect, radius, radius, bgPaint)

        val thumbRadius = radius - 3f
        val thumbLeft = 3f + progress * (width - height)
        canvas.drawCircle(thumbLeft + thumbRadius, radius, thumbRadius, thumbPaint)
    }
}
