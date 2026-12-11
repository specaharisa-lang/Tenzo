package com.tenzo.notch

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.AlertDialog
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
import android.text.InputType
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
    private var savedCitiesContainer: GridLayout? = null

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
                text = "Phase-Accurate Moon • Bright Lunar Glow • Saved Cities • Mist & Fog"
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
                text = "Tap notch for city time, alerts, hourly, 3-day & battery"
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
            val locTv = TextView(this).apply {
                text = buildLocationLabel(prefs)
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
                        .putFloat("debug_moon_age_override", -1f)
                        .putBoolean("use_custom_location", false)
                        .apply()
                    ensureLocationPermission()
                    locationStatusText?.text = buildLocationLabel(prefs)
                    broadcastRefreshWeather()
                    Toast.makeText(this@MainActivity, "Syncing live GPS weather...", Toast.LENGTH_SHORT).show()
                }
            }
            gpsRow.addView(locTv)
            gpsRow.addView(syncGpsBtn)
            masterCard.addView(gpsRow)
            mainLayout.addView(masterCard)

            mainLayout.addView(createSectionHeader("BATTERY OPTIMIZATION & EDGE GLOW"))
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
                text = "Charging Optimization Mode"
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

            mainLayout.addView(createSectionHeader("WORLD CITIES, FAVORITES & UNITS"))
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

            val cityActionRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 12, 0, 8)
            }
            val cityInfoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            cityInfoCol.addView(TextView(this).apply {
                text = "Search Any City or Country"
                textSize = 15f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
            })
            cityInfoCol.addView(TextView(this).apply {
                text = "Saves automatically & shows city local time"
                textSize = 11.5f
                setTextColor(Color.parseColor("#8E8E93"))
            })

            val citySearchBtn = TextView(this).apply {
                text = "Search City"
                textSize = 12.5f
                setTextColor(Color.WHITE)
                background = createPillDrawable("#30D158", 16f)
                setPadding(22, 14, 22, 14)
                paint.isFakeBoldText = true
                setOnClickListener {
                    showWorldCityWeatherDialog(prefs)
                }
            }
            cityActionRow.addView(cityInfoCol)
            cityActionRow.addView(citySearchBtn)
            weatherCtrlCard.addView(cityActionRow)

            val favLabel = TextView(this).apply {
                text = "Saved Favorite Cities (1-Tap Switch)"
                textSize = 12.5f
                setTextColor(Color.parseColor("#8E8E93"))
                paint.isFakeBoldText = true
                setPadding(0, 8, 0, 6)
            }
            weatherCtrlCard.addView(favLabel)

            val favGrid = GridLayout(this).apply { columnCount = 2 }
            savedCitiesContainer = favGrid
            rebuildSavedCitiesChips(prefs)
            weatherCtrlCard.addView(favGrid)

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

            mainLayout.addView(createSectionHeader("TEST WEATHER & MOON PHASES"))
            val weatherCard = createIosCard()
            val weatherGrid = GridLayout(this).apply {
                columnCount = 3
                alignmentMode = GridLayout.ALIGN_BOUNDS
            }
            val weathers = arrayOf(
                "Live GPS", "Sunny", "Partly Cloudy",
                "Golden Hour", "Night Clear", "Star Gazing",
                "1-Day Moon", "Full Moon", "Clouds",
                "Rain", "Thunder", "Snow",
                "Drizzle", "Hail", "Fog",
                "Mist", "Windy", "Dust"
            )
            weathers.forEach { weatherType ->
                val isLiveBtn = weatherType == "Live GPS"
                val isGoldenBtn = weatherType == "Golden Hour"
                val isSunnyBtn = weatherType == "Sunny"
                val isStarBtn = weatherType == "Star Gazing"
                val isMoonBtn = weatherType == "1-Day Moon" || weatherType == "Full Moon"
                val bgHex = when {
                    isLiveBtn -> "#0A84FF"
                    isMoonBtn -> "#1D2B53"
                    isGoldenBtn -> "#5C3D06"
                    isSunnyBtn -> "#4D3B00"
                    isStarBtn -> "#1E2248"
                    else -> "#2C2C2E"
                }
                val txtColor = when {
                    isMoonBtn -> Color.parseColor("#E6EEFF")
                    isGoldenBtn || isSunnyBtn -> Color.parseColor("#FFD60A")
                    isStarBtn -> Color.parseColor("#A5C8FF")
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
                            prefs.edit()
                                .putString("forced_weather", "")
                                .putFloat("debug_moon_age_override", -1f)
                                .putBoolean("use_custom_location", false)
                                .apply()
                            ensureLocationPermission()
                            locationStatusText?.text = buildLocationLabel(prefs)
                            rebuildSavedCitiesChips(prefs)
                            broadcastRefreshWeather()
                            Toast.makeText(this@MainActivity, "Live GPS Weather & Real Moon Active", Toast.LENGTH_SHORT).show()
                        } else if (weatherType == "1-Day Moon") {
                            prefs.edit()
                                .putString("forced_weather", "night_clear")
                                .putFloat("debug_moon_age_override", 1.2f)
                                .apply()
                            broadcastUpdate()
                            Toast.makeText(this@MainActivity, "Preview: 1-Day Crescent Moon", Toast.LENGTH_SHORT).show()
                        } else if (weatherType == "Full Moon") {
                            prefs.edit()
                                .putString("forced_weather", "night_clear")
                                .putFloat("debug_moon_age_override", 14.8f)
                                .apply()
                            broadcastUpdate()
                            Toast.makeText(this@MainActivity, "Preview: Full Moon", Toast.LENGTH_SHORT).show()
                        } else {
                            val key = when (weatherType) {
                                "Golden Hour" -> "golden_hour"
                                "Partly Cloudy" -> "partly_cloudy"
                                "Night Clear" -> "night_clear"
                                "Star Gazing" -> "star_gazing"
                                else -> weatherType.lowercase(Locale.US)
                            }
                            prefs.edit()
                                .putString("forced_weather", key)
                                .putFloat("debug_moon_age_override", -1f)
                                .apply()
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

    private fun loadSavedCities(prefs: SharedPreferences): ArrayList<JSONObject> {
        val list = ArrayList<JSONObject>()
        try {
            val raw = prefs.getString("saved_cities_json", "[]") ?: "[]"
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i)
                if (obj != null && obj.has("label") && obj.has("lat") && obj.has("lon")) {
                    list.add(obj)
                }
            }
        } catch (_: Exception) {
        }
        return list
    }

    private fun saveCityToFavorites(prefs: SharedPreferences, label: String, lat: Double, lon: Double) {
        val existing = loadSavedCities(prefs)
        val filtered = ArrayList<JSONObject>()
        filtered.add(
            JSONObject().apply {
                put("label", label)
                put("lat", lat)
                put("lon", lon)
            }
        )
        for (item in existing) {
            if (!item.optString("label", "").equals(label, ignoreCase = true) && filtered.size < 6) {
                filtered.add(item)
            }
        }
        val outArr = JSONArray()
        filtered.forEach { outArr.put(it) }
        prefs.edit().putString("saved_cities_json", outArr.toString()).apply()
        rebuildSavedCitiesChips(prefs)
    }

    private fun rebuildSavedCitiesChips(prefs: SharedPreferences) {
        val grid = savedCitiesContainer ?: return
        grid.removeAllViews()
        val cities = loadSavedCities(prefs)
        val isCustomActive = prefs.getBoolean("use_custom_location", false)
        val activeLabel = prefs.getString("custom_location_label", "") ?: ""

        val gpsChip = TextView(this).apply {
            text = "📍 Live GPS"
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(12, 16, 12, 16)
            paint.isFakeBoldText = true
            val selected = !isCustomActive
            background = createPillDrawable(if (selected) "#0A84FF" else "#2C2C2E", 16f)
            setTextColor(if (selected) Color.WHITE else Color.parseColor("#D1D1D6"))
            setOnClickListener {
                prefs.edit()
                    .putBoolean("use_custom_location", false)
                    .putString("forced_weather", "")
                    .apply()
                locationStatusText?.text = buildLocationLabel(prefs)
                rebuildSavedCitiesChips(prefs)
                broadcastRefreshWeather()
            }
        }
        grid.addView(
            gpsChip,
            GridLayout.LayoutParams().apply {
                width = 0
                height = LinearLayout.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(6, 6, 6, 6)
            }
        )

        cities.forEach { cityObj ->
            val label = cityObj.optString("label", "City")
            val lat = cityObj.optDouble("lat", 24.8607)
            val lon = cityObj.optDouble("lon", 67.0011)
            val selected = isCustomActive && label.equals(activeLabel, ignoreCase = true)
            val shortName = label.substringBefore(",").take(14)

            val chip = TextView(this).apply {
                text = shortName
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(12, 16, 12, 16)
                paint.isFakeBoldText = true
                background = createPillDrawable(if (selected) "#30D158" else "#2C2C2E", 16f)
                setTextColor(if (selected) Color.BLACK else Color.parseColor("#E5E5EA"))
                setOnClickListener {
                    prefs.edit()
                        .putBoolean("use_custom_location", true)
                        .putString("custom_location_label", label)
                        .putFloat("custom_lat", lat.toFloat())
                        .putFloat("custom_lon", lon.toFloat())
                        .putString("forced_weather", "")
                        .apply()
                    locationStatusText?.text = buildLocationLabel(prefs)
                    rebuildSavedCitiesChips(prefs)
                    broadcastRefreshWeather()
                    Toast.makeText(this@MainActivity, "Weather: $label", Toast.LENGTH_SHORT).show()
                }
            }
            grid.addView(
                chip,
                GridLayout.LayoutParams().apply {
                    width = 0
                    height = LinearLayout.LayoutParams.WRAP_CONTENT
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(6, 6, 6, 6)
                }
            )
        }
    }

    private fun buildLocationLabel(prefs: SharedPreferences): String {
        val customActive = prefs.getBoolean("use_custom_location", false)
        val customLabel = prefs.getString("custom_location_label", "") ?: ""
        if (customActive && customLabel.isNotEmpty()) {
            return "City: $customLabel"
        }
        val savedArea = prefs.getString("detected_location_label", "") ?: ""
        return when {
            savedArea.isNotEmpty() -> "GPS: $savedArea"
            hasLocationPermission() -> "GPS: Detecting Area..."
            else -> "GPS: Tap Sync to Allow"
        }
    }

    private fun showWorldCityWeatherDialog(prefs: SharedPreferences) {
        try {
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(48, 24, 48, 8)
            }
            val input = EditText(this).apply {
                hint = "e.g. Tokyo, London, Dubai, Istanbul, Lahore"
                setTextColor(Color.WHITE)
                setHintTextColor(Color.GRAY)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                val existing = prefs.getString("custom_location_query", "") ?: ""
                if (existing.isNotEmpty()) setText(existing)
            }
            container.addView(input)

            AlertDialog.Builder(this)
                .setTitle("World City / Country Weather")
                .setMessage("Kisi bhi shehar ya mulk ka naam likhein:")
                .setView(container)
                .setPositiveButton("Show Weather") { _, _ ->
                    val query = input.text?.toString()?.trim() ?: ""
                    if (query.isEmpty()) {
                        Toast.makeText(this, "Please enter a city or country name", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }
                    lookupAndApplyCityWeather(prefs, query)
                }
                .setNeutralButton("Use Live GPS") { _, _ ->
                    prefs.edit()
                        .putBoolean("use_custom_location", false)
                        .putString("forced_weather", "")
                        .apply()
                    locationStatusText?.text = buildLocationLabel(prefs)
                    rebuildSavedCitiesChips(prefs)
                    broadcastRefreshWeather()
                    Toast.makeText(this, "Switched back to Live GPS", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        } catch (_: Exception) {
        }
    }

    private fun lookupAndApplyCityWeather(prefs: SharedPreferences, rawQuery: String) {
        Toast.makeText(this, "Finding weather for \"$rawQuery\"...", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val encoded = URLEncoder.encode(rawQuery, "UTF-8")
                val geoUrl = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=en&format=json"
                val conn = (URL(geoUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 7000
                    readTimeout = 7000
                }
                val body = conn.inputStream.bufferedReader().readText()
                conn.disconnect()

                val json = JSONObject(body)
                val results = json.optJSONArray("results")
                if (results == null || results.length() == 0) {
                    runOnUiThread {
                        Toast.makeText(this, "City/country not found: $rawQuery", Toast.LENGTH_SHORT).show()
                    }
                    return@Thread
                }

                val first = results.getJSONObject(0)
                val lat = first.getDouble("latitude")
                val lon = first.getDouble("longitude")
                val placeName = first.optString("name", rawQuery)
                val country = first.optString("country", "")
                val admin1 = first.optString("admin1", "")
                val displayLabel = when {
                    placeName.isNotEmpty() && country.isNotEmpty() && !placeName.equals(country, true) -> "$placeName, $country"
                    placeName.isNotEmpty() && admin1.isNotEmpty() -> "$placeName, $admin1"
                    placeName.isNotEmpty() -> placeName
                    else -> rawQuery
                }

                prefs.edit()
                    .putBoolean("use_custom_location", true)
                    .putString("custom_location_query", rawQuery)
                    .putString("custom_location_label", displayLabel)
                    .putFloat("custom_lat", lat.toFloat())
                    .putFloat("custom_lon", lon.toFloat())
                    .putString("forced_weather", "")
                    .apply()

                runOnUiThread {
                    saveCityToFavorites(prefs, displayLabel, lat, lon)
                    locationStatusText?.text = buildLocationLabel(prefs)
                    broadcastRefreshWeather()
                    Toast.makeText(this, "Live Weather: $displayLabel", Toast.LENGTH_SHORT).show()
                }
            } catch (_: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Network error while searching city", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        try {
            val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
            locationStatusText?.text = buildLocationLabel(prefs)
            rebuildSavedCitiesChips(prefs)
        } catch (_: Exception) {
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
                val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
                locationStatusText?.text = buildLocationLabel(prefs)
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
