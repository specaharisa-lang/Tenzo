package com.tenzo.notch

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
import android.provider.Settings
import android.text.TextUtils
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
import java.util.Locale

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
    private var savedPlacesContainer: LinearLayout? = null

    private val styleButtons = ArrayList<TextView>()
    private val presetButtons = ArrayList<TextView>()
    private val chargeModeButtons = ArrayList<TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        try {
            val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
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
                text = "TENZO OS • BUILD 12"
                textSize = 11f
                setTextColor(Color.parseColor("#30D158"))
                paint.isFakeBoldText = true
                setPadding(4, 0, 0, 4)
            }
            mainLayout.addView(headerBadge)

            val titleView = TextView(this).apply {
                text = "Dynamic Notch"
                textSize = 30f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
                setPadding(4, 0, 0, 4)
            }
            mainLayout.addView(titleView)

            val subtitleView = TextView(this).apply {
                text = "Heat Wave • Rain Countdown • Sunrise/Sunset • Media Pill • Battery Care"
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
                text = "Tap notch for media controls, live activity, weather & AQI"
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
            val activePlace = prefs.getString("manual_location_label", "") ?: ""
            val savedArea = prefs.getString("detected_location_label", "") ?: ""
            val locTv = TextView(this).apply {
                text = when {
                    activePlace.isNotEmpty() -> "Location: $activePlace (Pinned)"
                    savedArea.isNotEmpty() -> "Location: $savedArea"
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
                        .putString("manual_location_label", "")
                        .apply()
                    rebuildSavedPlacesChips(prefs)
                    ensureLocationPermission()
                    broadcastRefreshWeather()
                    Toast.makeText(this@MainActivity, "Syncing exact area weather...", Toast.LENGTH_SHORT).show()
                }
            }
            gpsRow.addView(locTv)
            gpsRow.addView(syncGpsBtn)
            masterCard.addView(gpsRow)
            mainLayout.addView(masterCard)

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
                text = "Shows active track + Prev / Play-Pause / Next controls"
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

            mainLayout.addView(createSectionHeader("WEATHER PREFERENCES & SAVED PLACES"))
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

            weatherCtrlCard.addView(TextView(this).apply {
                text = "Saved Locations (comma-separated, e.g. Islamabad, Nathia Gali)"
                textSize = 12f
                setTextColor(Color.parseColor("#8E8E93"))
                setPadding(0, 12, 0, 6)
            })

            val placesInput = EditText(this).apply {
                setText(prefs.getString("saved_weather_places", "Islamabad, Nathia Gali") ?: "")
                hint = "e.g. Islamabad, Nathia Gali, Lahore"
                setTextColor(Color.WHITE)
                setHintTextColor(Color.parseColor("#636366"))
                textSize = 13f
                background = createPillDrawable("#2C2C2E", 16f)
                setPadding(20, 14, 20, 14)
            }
            weatherCtrlCard.addView(placesInput)

            val savePlacesBtn = TextView(this).apply {
                text = "Save Places"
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
                    val cleanedPlaces = placesInput.text.toString().trim()
                    prefs.edit().putString("saved_weather_places", cleanedPlaces).apply()
                    rebuildSavedPlacesChips(prefs)
                    Toast.makeText(this@MainActivity, "Saved places updated", Toast.LENGTH_SHORT).show()
                }
            }
            weatherCtrlCard.addView(savePlacesBtn)

            val placesBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = 10
                }
            }
            savedPlacesContainer = placesBox
            weatherCtrlCard.addView(placesBox)
            rebuildSavedPlacesChips(prefs)

            mainLayout.addView(weatherCtrlCard)

            mainLayout.addView(createSectionHeader("NOTCH STYLE"))
            val styleCard = createIosCard()
            val styleGrid = GridLayout(this).apply { columnCount = 2 }
            val styles = arrayOf("Dynamic Island", "iPhone Notch", "Split Island", "Mini Capsule")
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
                        if (index == 1) {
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

            mainLayout.addView(createSectionHeader("TEST WEATHER CONDITIONS"))
            val weatherCard = createIosCard()
            val weatherGrid = GridLayout(this).apply {
                columnCount = 3
                alignmentMode = GridLayout.ALIGN_BOUNDS
            }
            val weathers = arrayOf(
                "Live GPS", "Sunny", "Partly Cloudy",
                "Golden Hour", "Night Clear", "Heat Wave",
                "Clouds", "Rain", "Thunder",
                "Snow", "Drizzle", "Hail",
                "Fog", "Mist", "Windy",
                "Dust"
            )
            weathers.forEach { weatherType ->
                val isLiveBtn = weatherType == "Live GPS"
                val isGoldenBtn = weatherType == "Golden Hour"
                val isSunnyBtn = weatherType == "Sunny"
                val isHeatBtn = weatherType == "Heat Wave"
                val bgHex = when {
                    isLiveBtn -> "#0A84FF"
                    isHeatBtn -> "#691B09"
                    isGoldenBtn -> "#5C3D06"
                    isSunnyBtn -> "#4D3B00"
                    else -> "#2C2C2E"
                }
                val txtColor = when {
                    isHeatBtn -> Color.parseColor("#FF6B4A")
                    isGoldenBtn || isSunnyBtn -> Color.parseColor("#FFD60A")
                    else -> Color.WHITE
                }
                val btn = Button(this).apply {
                    text = weatherType
                    textSize = 11.5f
                    isAllCaps = false
                    setTextColor(txtColor)
                    background = createPillDrawable(bgHex, 18f)
                    setOnClickListener {
                        if (isLiveBtn) {
                            prefs.edit().putString("forced_weather", "").apply()
                            ensureLocationPermission()
                            broadcastRefreshWeather()
                            Toast.makeText(this@MainActivity, "Live GPS Weather Active", Toast.LENGTH_SHORT).show()
                        } else {
                            val key = when (weatherType) {
                                "Golden Hour" -> "golden_hour"
                                "Partly Cloudy" -> "partly_cloudy"
                                "Night Clear" -> "night_clear"
                                "Heat Wave" -> "heat_wave"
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

    private fun rebuildSavedPlacesChips(prefs: SharedPreferences) {
        val box = savedPlacesContainer ?: return
        box.removeAllViews()

        val pinned = prefs.getString("manual_location_label", "") ?: ""
        val rawPlaces = prefs.getString("saved_weather_places", "Islamabad, Nathia Gali") ?: ""
        val places = rawPlaces.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val gpsChip = TextView(this).apply {
            val selected = pinned.isEmpty()
            text = "Live GPS"
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(16, 12, 16, 12)
            paint.isFakeBoldText = true
            setTextColor(Color.WHITE)
            background = createPillDrawable(if (selected) "#0A84FF" else "#2C2C2E", 15f)
            setOnClickListener {
                prefs.edit().putString("manual_location_label", "").apply()
                rebuildSavedPlacesChips(prefs)
                onResume()
                broadcastRefreshWeather()
                Toast.makeText(this@MainActivity, "Switched to Live GPS", Toast.LENGTH_SHORT).show()
            }
        }
        row.addView(gpsChip)

        places.take(2).forEach { placeName ->
            val selected = pinned.equals(placeName, ignoreCase = true)
            val placeChip = TextView(this).apply {
                text = placeName
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(16, 12, 16, 12)
                paint.isFakeBoldText = true
                setTextColor(Color.WHITE)
                background = createPillDrawable(if (selected) "#0A84FF" else "#2C2C2E", 15f)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    leftMargin = 10
                }
                setOnClickListener {
                    prefs.edit().putString("manual_location_label", placeName).apply()
                    locationStatusText?.text = "Location: $placeName (Pinned)"
                    locationStatusText?.setTextColor(Color.parseColor("#30D158"))
                    rebuildSavedPlacesChips(prefs)
                    broadcastRefreshWeather()
                    Toast.makeText(this@MainActivity, "Pinned location: $placeName", Toast.LENGTH_SHORT).show()
                }
            }
            row.addView(placeChip)
        }
        box.addView(row)
    }

    override fun onResume() {
        super.onResume()
        try {
            val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
            val pinned = prefs.getString("manual_location_label", "") ?: ""
            val savedArea = prefs.getString("detected_location_label", "") ?: ""
            if (pinned.isNotEmpty()) {
                locationStatusText?.text = "Location: $pinned (Pinned)"
            } else if (savedArea.isNotEmpty()) {
                locationStatusText?.text = "Location: $savedArea"
            }
            rebuildSavedPlacesChips(prefs)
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
            sendBroadcast(Intent("com.tenzo.notch.UPDATE_CONFIG").setPackage(packageName))
        } catch (_: Exception) {
        }
    }

    private fun broadcastRefreshWeather() {
        try {
            sendBroadcast(Intent("com.tenzo.notch.REFRESH_WEATHER").setPackage(packageName))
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
