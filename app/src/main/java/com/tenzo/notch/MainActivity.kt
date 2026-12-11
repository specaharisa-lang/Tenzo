package com.tenzo.notch

import android.Manifest
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences

    private lateinit var tvLocationStatus: TextView
    private lateinit var tvCitySourceBadge: TextView
    private lateinit var etCitySearch: EditText
    private lateinit var tvNotifPermissionStatus: TextView
    private lateinit var toggleMasterOverlay: IosToggleSwitch
    private lateinit var toggleMediaPill: IosToggleSwitch
    private lateinit var toggleCallTimerActivity: IosToggleSwitch
    private lateinit var toggleSmartNotificationPeek: IosToggleSwitch
    private lateinit var togglePauseWhenScreenOff: IosToggleSwitch
    private lateinit var toggleAutoHideLandscape: IosToggleSwitch
    private lateinit var toggleBatteryEdgeGlow: IosToggleSwitch
    private lateinit var toggleOptimizedCharging: IosToggleSwitch
    private lateinit var toggleFahrenheit: IosToggleSwitch
    private lateinit var etAllowedPeekApps: EditText

    private lateinit var btnChargeOptimized: Button
    private lateinit var btnChargeLimit80: Button

    private val notchStyleButtons = linkedMapOf<String, Button>()
    private val presetButtons = linkedMapOf<String, Button>()
    private val weatherButtons = linkedMapOf<String, Button>()

    private lateinit var tvWidthVal: TextView
    private lateinit var seekWidth: SeekBar

    private lateinit var tvHeightVal: TextView
    private lateinit var seekHeight: SeekBar

    private lateinit var tvTopMarginVal: TextView
    private lateinit var seekTopMargin: SeekBar

    private lateinit var tvOffsetXVal: TextView
    private lateinit var seekOffsetX: SeekBar

    private var isUpdatingFromPreset = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        updateLocationLabel()
        if (prefs.getBoolean("overlay_enabled", false) && Settings.canDrawOverlays(this)) {
            startOverlayServiceSafe()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("tenzo_prefs", Context.MODE_PRIVATE)

        setContentView(buildIosScreen())
        loadSavedValuesToUi()
        requestEssentialRuntimePermissionsIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        updateLocationLabel()
        updateNotificationListenerBadge()
        val overlayAllowed = Settings.canDrawOverlays(this)
        val wantOverlay = prefs.getBoolean("overlay_enabled", false)
        isUpdatingFromPreset = true
        toggleMasterOverlay.setCheckedAnimated(overlayAllowed && wantOverlay, animate = false)
        isUpdatingFromPreset = false
        if (overlayAllowed && wantOverlay) {
            startOverlayServiceSafe()
        }
    }

    private fun requestEssentialRuntimePermissionsIfNeeded() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.READ_PHONE_STATE)
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun isNotificationListenerEnabled(): Boolean {
        return try {
            val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
            flat.split(":").any { it.contains(packageName, ignoreCase = true) }
        } catch (_: Exception) {
            false
        }
    }

    private fun updateNotificationListenerBadge() {
        val granted = isNotificationListenerEnabled()
        tvNotifPermissionStatus.text = if (granted) {
            "Notification Access: Granted"
        } else {
            "Notification Access: Tap Access to enable"
        }
        tvNotifPermissionStatus.setTextColor(
            if (granted) Color.parseColor("#30D158") else Color.parseColor("#FF9F0A")
        )
    }

    private fun buildIosScreen(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#000000"))
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_ALWAYS
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(22), dp(16), dp(36))
        }

        val tvBuildTag = TextView(this).apply {
            text = "TENZO OS • BUILD 11"
            setTextColor(Color.parseColor("#64D2FF"))
            textSize = 11f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        root.addView(tvBuildTag)

        val tvTitle = TextView(this).apply {
            text = "Dynamic Notch"
            setTextColor(Color.WHITE)
            textSize = 30f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setPadding(0, dp(2), 0, dp(4))
        }
        root.addView(tvTitle)

        val tvSubtitle = TextView(this).apply {
            text = "Global Weather Search • Heatwave & Lunar Phase • Mist vs Fog • Grey Sky"
            setTextColor(Color.parseColor("#8E8E93"))
            textSize = 13f
            setPadding(0, 0, 0, dp(16))
        }
        root.addView(tvSubtitle)

        val masterCard = createCardContainer()
        val masterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val masterTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        masterTextCol.addView(TextView(this).apply {
            text = "Enable Notch Overlay"
            setTextColor(Color.WHITE)
            textSize = 16f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        })
        masterTextCol.addView(TextView(this).apply {
            text = "Live weather, global cities, lunar phase, media disc & notch styles"
            setTextColor(Color.parseColor("#8E8E93"))
            textSize = 12f
            setPadding(0, dp(2), 0, 0)
        })
        masterRow.addView(masterTextCol)

        toggleMasterOverlay = IosToggleSwitch(this) { checked ->
            if (!isUpdatingFromPreset) {
                handleMasterOverlayToggle(checked)
            }
        }
        masterRow.addView(toggleMasterOverlay)
        masterCard.addView(masterRow)

        val locRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        tvLocationStatus = TextView(this).apply {
            text = "Location: North Karachi, Karachi"
            setTextColor(Color.parseColor("#30D158"))
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnSyncLocation = Button(this).apply {
            text = "Live GPS"
            textSize = 12f
            setTextColor(Color.WHITE)
            background = createPillDrawable("#0A84FF", 10f)
            setPadding(dp(12), dp(4), dp(12), dp(4))
            minHeight = 0
            minimumHeight = 0
            setOnClickListener { syncGpsNow() }
        }
        locRow.addView(tvLocationStatus)
        locRow.addView(btnSyncLocation)
        masterCard.addView(locRow)

        tvCitySourceBadge = TextView(this).apply {
            text = "Source: Live GPS"
            setTextColor(Color.parseColor("#64D2FF"))
            textSize = 11f
            setPadding(0, dp(6), 0, dp(6))
        }
        masterCard.addView(tvCitySourceBadge)

        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        etCitySearch = EditText(this).apply {
            hint = "Search any city worldwide (e.g. Tokyo, London, Skardu)"
            setHintTextColor(Color.parseColor("#636366"))
            setTextColor(Color.WHITE)
            textSize = 12.5f
            inputType = InputType.TYPE_CLASS_TEXT
            background = createPillDrawable("#2C2C2E", 10f)
            setPadding(dp(11), dp(8), dp(11), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(8)
            }
        }
        val btnSearchCity = Button(this).apply {
            text = "Search"
            textSize = 12f
            setTextColor(Color.WHITE)
            background = createPillDrawable("#30D158", 10f)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            minHeight = 0
            minimumHeight = 0
            setOnClickListener { searchWorldCityNow() }
        }
        searchRow.addView(etCitySearch)
        searchRow.addView(btnSearchCity)
        masterCard.addView(searchRow)

        root.addView(masterCard)

        root.addView(createSectionHeader("LIVE MEDIA, CALL/TIMER & SMART PEEK"))
        val mediaCard = createCardContainer()

        toggleMediaPill = IosToggleSwitch(this) { checked ->
            prefs.edit().putBoolean("feature_media_pill", checked).apply()
            notifyOverlaySettingsChanged()
        }
        mediaCard.addView(
            createToggleRow(
                "Live Music / Media Pill",
                "Active playback only: spinning app/disc, equalizer, artist/album & touch controls",
                toggleMediaPill,
                addDividerBelow = true
            )
        )

        toggleCallTimerActivity = IosToggleSwitch(this) { checked ->
            prefs.edit().putBoolean("feature_call_timer_activity", checked).apply()
            notifyOverlaySettingsChanged()
        }
        mediaCard.addView(
            createToggleRow(
                "Call & Timer Live Activity",
                "Displays active call / charging / timer badge in island",
                toggleCallTimerActivity,
                addDividerBelow = true
            )
        )

        toggleSmartNotificationPeek = IosToggleSwitch(this) { checked ->
            prefs.edit().putBoolean("feature_smart_notif_peek", checked).apply()
            if (checked && !isNotificationListenerEnabled()) {
                Toast.makeText(this, "Tap Access to grant Notification Access for Smart Peek", Toast.LENGTH_LONG).show()
            }
            notifyOverlaySettingsChanged()
        }
        val notifHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val notifTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        notifTextCol.addView(TextView(this).apply {
            text = "Smart Notification Peek"
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        })
        tvNotifPermissionStatus = TextView(this).apply {
            text = "Notification Access: Checking..."
            setTextColor(Color.parseColor("#FF9F0A"))
            textSize = 11f
            setPadding(0, dp(2), 0, 0)
        }
        notifTextCol.addView(tvNotifPermissionStatus)

        val btnGrantNotifAccess = Button(this).apply {
            text = "Access"
            textSize = 11f
            setTextColor(Color.WHITE)
            background = createPillDrawable("#0A84FF", 10f)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            minHeight = 0
            minimumHeight = 0
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                } catch (_: Exception) {
                    Toast.makeText(this@MainActivity, "Open Notification Access in Settings", Toast.LENGTH_SHORT).show()
                }
            }
        }

        notifHeaderRow.addView(notifTextCol)
        notifHeaderRow.addView(btnGrantNotifAccess)
        notifHeaderRow.addView(
            toggleSmartNotificationPeek.apply {
                (layoutParams as? ViewGroup.MarginLayoutParams)?.leftMargin = dp(8)
            }
        )
        mediaCard.addView(notifHeaderRow)

        etAllowedPeekApps = EditText(this).apply {
            hint = "e.g. whatsapp, gmail, messages"
            setHintTextColor(Color.parseColor("#636366"))
            setTextColor(Color.WHITE)
            textSize = 13f
            inputType = InputType.TYPE_CLASS_TEXT
            background = createPillDrawable("#2C2C2E", 10f)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(8)
            layoutParams = lp
        }
        mediaCard.addView(
            TextView(this).apply {
                text = "Allowed Peek Apps (package keywords, comma-separated; blank = all)"
                setTextColor(Color.parseColor("#8E8E93"))
                textSize = 11f
                setPadding(0, dp(8), 0, 0)
            }
        )
        mediaCard.addView(etAllowedPeekApps)

        val btnSavePeekFilter = Button(this).apply {
            text = "Save Peek App Filter"
            textSize = 12f
            setTextColor(Color.WHITE)
            background = createPillDrawable("#3A3A3C", 10f)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            minHeight = 0
            minimumHeight = 0
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(8)
            layoutParams = lp
            setOnClickListener {
                prefs.edit().putString("smart_peek_allowed_apps", etAllowedPeekApps.text.toString().trim()).apply()
                notifyOverlaySettingsChanged()
                Toast.makeText(this@MainActivity, "Peek app filter saved", Toast.LENGTH_SHORT).show()
            }
        }
        mediaCard.addView(btnSavePeekFilter)
        root.addView(mediaCard)

        root.addView(createSectionHeader("SCREEN COMPATIBILITY & BATTERY GUARD"))
        val compatCard = createCardContainer()

        togglePauseWhenScreenOff = IosToggleSwitch(this) { checked ->
            prefs.edit().putBoolean("pause_when_screen_off", checked).apply()
            notifyOverlaySettingsChanged()
        }
        compatCard.addView(
            createToggleRow(
                "Pause Animation When Screen Off",
                "Stops animator loop when display turns off to save battery & heat",
                togglePauseWhenScreenOff,
                addDividerBelow = true
            )
        )

        toggleAutoHideLandscape = IosToggleSwitch(this) { checked ->
            prefs.edit().putBoolean("auto_hide_landscape", checked).apply()
            notifyOverlaySettingsChanged()
        }
        compatCard.addView(
            createToggleRow(
                "Auto-Hide in Landscape Mode",
                "Prevents overlap during landscape videos or gaming",
                toggleAutoHideLandscape,
                addDividerBelow = false
            )
        )
        root.addView(compatCard)

        root.addView(createSectionHeader("IPHONE BATTERY OPTIMIZATION & EDGE GLOW"))
        val batteryCard = createCardContainer()

        toggleBatteryEdgeGlow = IosToggleSwitch(this) { checked ->
            prefs.edit().putBoolean("battery_edge_glow", checked).apply()
            notifyOverlaySettingsChanged()
        }
        batteryCard.addView(
            createToggleRow(
                "Battery Edge Glow",
                "Green glow while charging • Red glow <= 20%",
                toggleBatteryEdgeGlow,
                addDividerBelow = true
            )
        )

        toggleOptimizedCharging = IosToggleSwitch(this) { checked ->
            prefs.edit().putBoolean("optimized_battery_charging", checked).apply()
            notifyOverlaySettingsChanged()
        }
        batteryCard.addView(
            createToggleRow(
                "Optimized Battery Charging",
                "Reduces aging by learning daily charging habits",
                toggleOptimizedCharging,
                addDividerBelow = false
            )
        )

        batteryCard.addView(
            TextView(this).apply {
                text = "Charging Optimization Mode (iPhone Style)"
                setTextColor(Color.parseColor("#AEAEB2"))
                textSize = 12f
                setPadding(0, dp(10), 0, dp(6))
            }
        )

        val chargeModeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        btnChargeOptimized = Button(this).apply {
            text = "Optimized Charging"
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(6) }
            setOnClickListener { setChargeLimitMode("optimized") }
        }
        btnChargeLimit80 = Button(this).apply {
            text = "80% Charge Limit"
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { leftMargin = dp(6) }
            setOnClickListener { setChargeLimitMode("limit_80") }
        }
        chargeModeRow.addView(btnChargeOptimized)
        chargeModeRow.addView(btnChargeLimit80)
        batteryCard.addView(chargeModeRow)
        root.addView(batteryCard)

        root.addView(createSectionHeader("WEATHER PREFERENCES"))
        val unitCard = createCardContainer()
        toggleFahrenheit = IosToggleSwitch(this) { checked ->
            prefs.edit().putBoolean("use_fahrenheit", checked).apply()
            notifyOverlaySettingsChanged()
        }
        unitCard.addView(
            createToggleRow(
                "Temperature in Fahrenheit (°F)",
                "Off = Celsius (°C) • On = Fahrenheit (°F)",
                toggleFahrenheit,
                addDividerBelow = false
            )
        )
        root.addView(unitCard)

        root.addView(createSectionHeader("NOTCH STYLE"))
        val styleCard = createCardContainer()
        val styleOptions = listOf(
            "dynamic_island" to "Dynamic Island",
            "iphone_notch" to "iPhone Notch",
            "split_island" to "Split Island",
            "mini_capsule" to "Mini Capsule",
            "pill_notch" to "Pill Notch",
            "edge_notch" to "Edge Notch"
        )
        styleCard.addView(createGrid(styleOptions, cols = 2, mapOut = notchStyleButtons) { key -> selectNotchStyle(key) })
        root.addView(styleCard)

        root.addView(createSectionHeader("PHONE CUTOUT PRESETS"))
        val presetCard = createCardContainer()
        val presetOptions = listOf(
            "s21_s23_ultra" to "S21 / S22 / S23 Ultra",
            "s24_s27_ultra" to "S24 / S25 / S27 Ultra",
            "pixel_pro" to "Google Pixel Pro",
            "center_punch" to "Center Punch Default"
        )
        presetCard.addView(createGrid(presetOptions, cols = 2, mapOut = presetButtons) { key -> applyDevicePreset(key) })
        root.addView(presetCard)

        root.addView(createSectionHeader("CAMERA ALIGNMENT & SIZE"))
        val sliderCard = createCardContainer()

        val wPair = createSliderRow("Width", 100, 340) { v ->
            tvWidthVal.text = "$v dp"
            if (!isUpdatingFromPreset) {
                prefs.edit().putInt("notch_width_dp", v).putString("device_preset", "custom").apply()
                refreshPresetSelection("custom")
                notifyOverlaySettingsChanged()
            }
        }
        tvWidthVal = wPair.first
        seekWidth = wPair.second
        sliderCard.addView(wPair.third)

        val hPair = createSliderRow("Height", 24, 90) { v ->
            tvHeightVal.text = "$v dp"
            if (!isUpdatingFromPreset) {
                prefs.edit().putInt("notch_height_dp", v).putString("device_preset", "custom").apply()
                refreshPresetSelection("custom")
                notifyOverlaySettingsChanged()
            }
        }
        tvHeightVal = hPair.first
        seekHeight = hPair.second
        sliderCard.addView(hPair.third)

        val yPair = createSliderRow("Top Position (Y)", 0, 60) { v ->
            tvTopMarginVal.text = "$v dp"
            if (!isUpdatingFromPreset) {
                prefs.edit().putInt("notch_top_margin_dp", v).putString("device_preset", "custom").apply()
                refreshPresetSelection("custom")
                notifyOverlaySettingsChanged()
            }
        }
        tvTopMarginVal = yPair.first
        seekTopMargin = yPair.second
        sliderCard.addView(yPair.third)

        val xPair = createSliderRow("Left / Right Offset (X)", -120, 120) { v ->
            tvOffsetXVal.text = "$v dp"
            if (!isUpdatingFromPreset) {
                prefs.edit().putInt("notch_offset_x_dp", v).putString("device_preset", "custom").apply()
                refreshPresetSelection("custom")
                notifyOverlaySettingsChanged()
            }
        }
        tvOffsetXVal = xPair.first
        seekOffsetX = xPair.second
        sliderCard.addView(xPair.third)

        root.addView(sliderCard)

        root.addView(createSectionHeader("TEST WEATHER CONDITIONS"))
        val weatherCard = createCardContainer()
        val weatherList = listOf(
            "auto" to "Live GPS",
            "sunny" to "Sunny",
            "partly_cloudy" to "Partly Cloudy",
            "golden_hour" to "Golden Hour",
            "heatwave" to "Heatwave",
            "night_clear" to "Night Clear",
            "star_gazing" to "Star Gazing",
            "clouds" to "Clouds",
            "grey_sky" to "Grey Sky",
            "rain" to "Rain",
            "thunder" to "Thunder",
            "snow" to "Snow",
            "drizzle" to "Drizzle",
            "hail" to "Hail",
            "fog" to "Fog",
            "mist" to "Mist",
            "windy" to "Windy",
            "dust" to "Dust"
        )

        weatherCard.addView(createGrid(weatherList, cols = 3, mapOut = weatherButtons) { code -> selectWeatherMode(code) })
        root.addView(weatherCard)

        scroll.addView(root)
        return scroll
    }

    private fun loadSavedValuesToUi() {
        isUpdatingFromPreset = true
        val style = prefs.getString("notch_style", "dynamic_island") ?: "dynamic_island"
        val preset = prefs.getString("device_preset", "s24_s27_ultra") ?: "s24_s27_ultra"
        val w = prefs.getInt("notch_width_dp", 212).coerceIn(100, 340)
        val h = prefs.getInt("notch_height_dp", 42).coerceIn(24, 90)
        val top = prefs.getInt("notch_top_margin_dp", 9).coerceIn(0, 60)
        val ox = prefs.getInt("notch_offset_x_dp", 0).coerceIn(-120, 120)
        val weatherMode = prefs.getString("weather_override_mode", "auto") ?: "auto"
        val chargeMode = prefs.getString("charge_limit_mode", "optimized") ?: "optimized"

        toggleMasterOverlay.setCheckedAnimated(prefs.getBoolean("overlay_enabled", false), animate = false)
        toggleMediaPill.setCheckedAnimated(prefs.getBoolean("feature_media_pill", true), animate = false)
        toggleCallTimerActivity.setCheckedAnimated(prefs.getBoolean("feature_call_timer_activity", true), animate = false)
        toggleSmartNotificationPeek.setCheckedAnimated(prefs.getBoolean("feature_smart_notif_peek", true), animate = false)
        togglePauseWhenScreenOff.setCheckedAnimated(prefs.getBoolean("pause_when_screen_off", true), animate = false)
        toggleAutoHideLandscape.setCheckedAnimated(prefs.getBoolean("auto_hide_landscape", true), animate = false)
        toggleBatteryEdgeGlow.setCheckedAnimated(prefs.getBoolean("battery_edge_glow", true), animate = false)
        toggleOptimizedCharging.setCheckedAnimated(prefs.getBoolean("optimized_battery_charging", true), animate = false)
        toggleFahrenheit.setCheckedAnimated(prefs.getBoolean("use_fahrenheit", false), animate = false)
        etAllowedPeekApps.setText(prefs.getString("smart_peek_allowed_apps", "") ?: "")
        etCitySearch.setText(prefs.getString("custom_city_query", "") ?: "")

        refreshNotchStyleSelection(style)
        refreshPresetSelection(preset)
        refreshChargeModeSelection(chargeMode)

        seekWidth.progress = w - 100
        tvWidthVal.text = "$w dp"

        seekHeight.progress = h - 24
        tvHeightVal.text = "$h dp"

        seekTopMargin.progress = top
        tvTopMarginVal.text = "$top dp"

        seekOffsetX.progress = ox + 120
        tvOffsetXVal.text = "$ox dp"

        refreshWeatherSelection(weatherMode)
        updateNotificationListenerBadge()
        isUpdatingFromPreset = false
    }

    private fun setChargeLimitMode(mode: String) {
        prefs.edit().putString("charge_limit_mode", mode).apply()
        refreshChargeModeSelection(mode)
        notifyOverlaySettingsChanged()
    }

    private fun refreshChargeModeSelection(selectedMode: String) {
        val activeBg = createPillDrawable("#0A84FF", 10f)
        val normalBg = createPillDrawable("#2C2C2E", 10f)
        btnChargeOptimized.background = if (selectedMode == "optimized") activeBg else normalBg
        btnChargeOptimized.setTextColor(Color.WHITE)
        btnChargeOptimized.typeface = Typeface.create(
            Typeface.SANS_SERIF,
            if (selectedMode == "optimized") Typeface.BOLD else Typeface.NORMAL
        )
        btnChargeLimit80.background = if (selectedMode == "limit_80") activeBg else normalBg
        btnChargeLimit80.setTextColor(Color.WHITE)
        btnChargeLimit80.typeface = Typeface.create(
            Typeface.SANS_SERIF,
            if (selectedMode == "limit_80") Typeface.BOLD else Typeface.NORMAL
        )
    }

    private fun handleMasterOverlayToggle(enable: Boolean) {
        if (enable) {
            if (!Settings.canDrawOverlays(this)) {
                isUpdatingFromPreset = true
                toggleMasterOverlay.setCheckedAnimated(false, animate = true)
                isUpdatingFromPreset = false
                Toast.makeText(this, "Please allow Display over other apps for Tenzo", Toast.LENGTH_LONG).show()
                try {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                }
                return
            }
            prefs.edit().putBoolean("overlay_enabled", true).apply()
            startOverlayServiceSafe()
        } else {
            prefs.edit().putBoolean("overlay_enabled", false).apply()
            stopOverlayServiceSafe()
        }
    }

    private fun startOverlayServiceSafe() {
        try {
            val intent = Intent(this, NotchOverlayService::class.java).apply {
                action = NotchOverlayService.ACTION_REFRESH_SETTINGS
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        } catch (_: Exception) {
        }
    }

    private fun stopOverlayServiceSafe() {
        try {
            stopService(Intent(this, NotchOverlayService::class.java))
        } catch (_: Exception) {
        }
    }

    private fun notifyOverlaySettingsChanged() {
        if (!prefs.getBoolean("overlay_enabled", false) || !Settings.canDrawOverlays(this)) return
        startOverlayServiceSafe()
    }

    private fun selectNotchStyle(style: String) {
        val topMargin = when (style) {
            "iphone_notch", "edge_notch" -> 0
            else -> prefs.getInt("notch_top_margin_dp", 9)
        }
        prefs.edit()
            .putString("notch_style", style)
            .putInt("notch_top_margin_dp", topMargin)
            .apply()
        isUpdatingFromPreset = true
        seekTopMargin.progress = topMargin.coerceIn(0, 60)
        tvTopMarginVal.text = "$topMargin dp"
        isUpdatingFromPreset = false
        refreshNotchStyleSelection(style)
        notifyOverlaySettingsChanged()
    }

    private fun applyDevicePreset(preset: String) {
        val (w, h, top, ox) = when (preset) {
            "s21_s23_ultra" -> listOf(188, 38, 8, 0)
            "s24_s27_ultra" -> listOf(212, 42, 9, 0)
            "pixel_pro" -> listOf(164, 38, 10, 0)
            "center_punch" -> listOf(156, 36, 8, 0)
            else -> listOf(212, 42, 9, 0)
        }
        val currentStyle = prefs.getString("notch_style", "dynamic_island") ?: "dynamic_island"
        val effectiveTop = if (currentStyle == "iphone_notch" || currentStyle == "edge_notch") 0 else top

        prefs.edit()
            .putString("device_preset", preset)
            .putInt("notch_width_dp", w)
            .putInt("notch_height_dp", h)
            .putInt("notch_top_margin_dp", effectiveTop)
            .putInt("notch_offset_x_dp", ox)
            .apply()

        isUpdatingFromPreset = true
        seekWidth.progress = (w - 100).coerceIn(0, 240)
        tvWidthVal.text = "$w dp"

        seekHeight.progress = (h - 24).coerceIn(0, 66)
        tvHeightVal.text = "$h dp"

        seekTopMargin.progress = effectiveTop.coerceIn(0, 60)
        tvTopMarginVal.text = "$effectiveTop dp"

        seekOffsetX.progress = (ox + 120).coerceIn(0, 240)
        tvOffsetXVal.text = "$ox dp"
        isUpdatingFromPreset = false

        refreshPresetSelection(preset)
        notifyOverlaySettingsChanged()
    }

    private fun selectWeatherMode(mode: String) {
        prefs.edit().putString("weather_override_mode", mode).apply()
        refreshWeatherSelection(mode)
        if (prefs.getBoolean("overlay_enabled", false) && Settings.canDrawOverlays(this)) {
            try {
                val intent = Intent(this, NotchOverlayService::class.java).apply {
                    action = NotchOverlayService.ACTION_SET_WEATHER_MODE
                    putExtra(NotchOverlayService.EXTRA_WEATHER_MODE, mode)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(intent)
                } else {
                    startService(intent)
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun refreshNotchStyleSelection(selected: String) {
        val activeBg = createPillDrawable("#0A84FF", 10f)
        val normalBg = createPillDrawable("#2C2C2E", 10f)
        notchStyleButtons.forEach { (key, btn) ->
            val isSel = key == selected
            btn.background = if (isSel) activeBg else normalBg
            btn.setTextColor(Color.WHITE)
            btn.typeface = Typeface.create(Typeface.SANS_SERIF, if (isSel) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun refreshPresetSelection(selected: String) {
        val activeBg = createPillDrawable("#0A84FF", 10f)
        val normalBg = createPillDrawable("#2C2C2E", 10f)
        presetButtons.forEach { (key, btn) ->
            val isSel = key == selected
            btn.background = if (isSel) activeBg else normalBg
            btn.setTextColor(Color.WHITE)
            btn.typeface = Typeface.create(Typeface.SANS_SERIF, if (isSel) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun refreshWeatherSelection(selected: String) {
        val activeBg = createPillDrawable("#0A84FF", 10f)
        val warmBg = createPillDrawable("#3A2E14", 10f)
        val alertBg = createPillDrawable("#3D1E10", 10f)
        val normalBg = createPillDrawable("#2C2C2E", 10f)
        weatherButtons.forEach { (key, btn) ->
            val isSel = key == selected
            btn.background = when {
                isSel -> activeBg
                key == "heatwave" -> alertBg
                key == "golden_hour" || key == "sunny" -> warmBg
                else -> normalBg
            }
            btn.setTextColor(
                when {
                    !isSel && key == "heatwave" -> Color.parseColor("#FF9F0A")
                    !isSel && (key == "golden_hour" || key == "sunny") -> Color.parseColor("#FFD60A")
                    else -> Color.WHITE
                }
            )
            btn.typeface = Typeface.create(Typeface.SANS_SERIF, if (isSel) Typeface.BOLD else Typeface.NORMAL)
        }
    }

    private fun searchWorldCityNow() {
        val query = etCitySearch.text.toString().trim()
        if (query.isEmpty()) {
            Toast.makeText(this, "Enter a city name first", Toast.LENGTH_SHORT).show()
            return
        }

        tvLocationStatus.text = "Location: Searching $query..."
        tvLocationStatus.setTextColor(Color.parseColor("#64D2FF"))

        lifecycleScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                var conn: HttpURLConnection? = null
                try {
                    val encoded = URLEncoder.encode(query, "UTF-8")
                    val url = URL("https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=en&format=json")
                    conn = (url.openConnection() as HttpURLConnection).apply {
                        connectTimeout = 8000
                        readTimeout = 8000
                        requestMethod = "GET"
                    }
                    if (conn.responseCode in 200..299) {
                        val body = conn.inputStream.bufferedReader().use { it.readText() }
                        val results = JSONObject(body).optJSONArray("results")
                        if (results != null && results.length() > 0) {
                            val item = results.getJSONObject(0)
                            val name = item.optString("name", query).trim()
                            val admin1 = item.optString("admin1", "").trim()
                            val country = item.optString("country", "").trim()
                            val lat = item.optDouble("latitude", Double.NaN)
                            val lon = item.optDouble("longitude", Double.NaN)
                            if (!lat.isNaN() && !lon.isNaN()) {
                                val label = when {
                                    country.isNotBlank() && !name.equals(country, ignoreCase = true) -> "$name, $country"
                                    admin1.isNotBlank() -> "$name, $admin1"
                                    else -> name
                                }
                                Triple(label, lat, lon)
                            } else {
                                null
                            }
                        } else {
                            null
                        }
                    } else {
                        null
                    }
                } catch (_: Exception) {
                    null
                } finally {
                    try {
                        conn?.disconnect()
                    } catch (_: Exception) {
                    }
                }
            }

            if (resolved != null) {
                val (label, lat, lon) = resolved
                prefs.edit()
                    .putBoolean("use_custom_city", true)
                    .putString("custom_city_query", query)
                    .putString("custom_city_label", label)
                    .putFloat("last_lat", lat.toFloat())
                    .putFloat("last_lon", lon.toFloat())
                    .putString("last_location_name", label)
                    .apply()

                updateLocationLabel()
                Toast.makeText(this@MainActivity, "Weather set to $label", Toast.LENGTH_SHORT).show()

                if (prefs.getBoolean("overlay_enabled", false) && Settings.canDrawOverlays(this@MainActivity)) {
                    try {
                        val intent = Intent(this@MainActivity, NotchOverlayService::class.java).apply {
                            action = NotchOverlayService.ACTION_FORCE_WEATHER_SYNC
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            startForegroundService(intent)
                        } else {
                            startService(intent)
                        }
                    } catch (_: Exception) {
                    }
                }
            } else {
                updateLocationLabel()
                Toast.makeText(this@MainActivity, "City not found. Try another city name.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun syncGpsNow() {
        prefs.edit().putBoolean("use_custom_city", false).apply()

        val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) {
            permissionLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
            return
        }

        tvLocationStatus.text = "Location: Syncing GPS..."
        tvLocationStatus.setTextColor(Color.parseColor("#64D2FF"))

        lifecycleScope.launch {
            val resultText = withContext(Dispatchers.IO) {
                try {
                    val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
                    var bestLoc: Location? = null
                    for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
                        try {
                            if (lm.isProviderEnabled(provider)) {
                                val l = lm.getLastKnownLocation(provider)
                                if (l != null && (bestLoc == null || l.accuracy < bestLoc!!.accuracy)) {
                                    bestLoc = l
                                }
                            }
                        } catch (_: SecurityException) {
                        }
                    }

                    val lat = bestLoc?.latitude ?: prefs.getFloat("last_lat", 24.9500f).toDouble()
                    val lon = bestLoc?.longitude ?: prefs.getFloat("last_lon", 67.0500f).toDouble()

                    var areaName = ""
                    var cityName = "Karachi"
                    try {
                        val geocoder = Geocoder(this@MainActivity, Locale.getDefault())
                        @Suppress("DEPRECATION")
                        val addresses = geocoder.getFromLocation(lat, lon, 1)
                        if (!addresses.isNullOrEmpty()) {
                            val addr = addresses[0]
                            areaName = addr.subLocality ?: addr.thoroughfare ?: ""
                            cityName = addr.locality ?: addr.subAdminArea ?: "Karachi"
                        }
                    } catch (_: Exception) {
                    }

                    val formatted = if (areaName.isNotBlank() && !areaName.equals(cityName, ignoreCase = true)) {
                        "$areaName, $cityName"
                    } else {
                        cityName
                    }

                    prefs.edit()
                        .putFloat("last_lat", lat.toFloat())
                        .putFloat("last_lon", lon.toFloat())
                        .putString("last_location_name", formatted)
                        .apply()

                    "Location: $formatted"
                } catch (_: Exception) {
                    val fallback = prefs.getString("last_location_name", "North Karachi, Karachi") ?: "North Karachi, Karachi"
                    "Location: $fallback"
                }
            }

            tvLocationStatus.text = resultText
            tvLocationStatus.setTextColor(Color.parseColor("#30D158"))
            tvCitySourceBadge.text = "Source: Live GPS"
            tvCitySourceBadge.setTextColor(Color.parseColor("#64D2FF"))

            if (prefs.getBoolean("overlay_enabled", false) && Settings.canDrawOverlays(this@MainActivity)) {
                try {
                    val intent = Intent(this@MainActivity, NotchOverlayService::class.java).apply {
                        action = NotchOverlayService.ACTION_FORCE_WEATHER_SYNC
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startForegroundService(intent)
                    } else {
                        startService(intent)
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun updateLocationLabel() {
        val usingCustom = prefs.getBoolean("use_custom_city", false)
        val saved = if (usingCustom) {
            prefs.getString("custom_city_label", prefs.getString("last_location_name", "North Karachi, Karachi"))
                ?: "North Karachi, Karachi"
        } else {
            prefs.getString("last_location_name", "North Karachi, Karachi") ?: "North Karachi, Karachi"
        }
        tvLocationStatus.text = "Location: $saved"
        tvLocationStatus.setTextColor(Color.parseColor("#30D158"))
        tvCitySourceBadge.text = if (usingCustom) "Source: Searched World City" else "Source: Live GPS"
        tvCitySourceBadge.setTextColor(if (usingCustom) Color.parseColor("#FFD60A") else Color.parseColor("#64D2FF"))
    }

    private fun createSectionHeader(title: String): TextView {
        return TextView(this).apply {
            text = title
            setTextColor(Color.parseColor("#8E8E93"))
            textSize = 12f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.06f
            setPadding(dp(4), dp(18), dp(4), dp(8))
        }
    }

    private fun createCardContainer(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = createPillDrawable("#1C1C1E", 16f)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
    }

    private fun createToggleRow(
        title: String,
        subtitle: String,
        toggle: IosToggleSwitch,
        addDividerBelow: Boolean
    ): LinearLayout {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        textCol.addView(TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        })
        textCol.addView(TextView(this).apply {
            text = subtitle
            setTextColor(Color.parseColor("#8E8E93"))
            textSize = 11f
            setPadding(0, dp(2), 0, 0)
        })
        row.addView(textCol)
        row.addView(toggle)
        wrapper.addView(row)

        if (addDividerBelow) {
            wrapper.addView(
                View(this).apply {
                    setBackgroundColor(Color.parseColor("#2C2C2E"))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                        topMargin = dp(12)
                        bottomMargin = dp(12)
                    }
                }
            )
        }
        return wrapper
    }

    private fun createGrid(
        items: List<Pair<String, String>>,
        cols: Int,
        mapOut: LinkedHashMap<String, Button>,
        onSelect: (String) -> Unit
    ): LinearLayout {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        var index = 0
        val rows = (items.size + cols - 1) / cols
        for (r in 0 until rows) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42))
                if (r > 0) lp.topMargin = dp(8)
                layoutParams = lp
            }
            for (c in 0 until cols) {
                val btn = Button(this).apply {
                    textSize = 11.5f
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                        if (c > 0) leftMargin = dp(5)
                        if (c < cols - 1) rightMargin = dp(5)
                    }
                }
                if (index < items.size) {
                    val (key, label) = items[index]
                    btn.text = label
                    btn.setOnClickListener { onSelect(key) }
                    mapOut[key] = btn
                    btn.visibility = View.VISIBLE
                } else {
                    btn.visibility = View.INVISIBLE
                }
                row.addView(btn)
                index++
            }
            col.addView(row)
        }
        return col
    }

    private fun createSliderRow(
        label: String,
        minVal: Int,
        maxVal: Int,
        onValueChanged: (Int) -> Unit
    ): Triple<TextView, SeekBar, LinearLayout> {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(8))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val tvName = TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvVal = TextView(this).apply {
            text = "$minVal dp"
            setTextColor(Color.parseColor("#0A84FF"))
            textSize = 14f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        header.addView(tvName)
        header.addView(tvVal)

        val seek = SeekBar(this).apply {
            max = (maxVal - minVal).coerceAtLeast(1)
            setPadding(0, dp(8), 0, 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    onValueChanged(minVal + progress)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }

        container.addView(header)
        container.addView(seek)
        return Triple(tvVal, seek, container)
    }

    private fun createPillDrawable(hexColor: String, radiusDp: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp.toInt()).toFloat()
            setColor(Color.parseColor(hexColor))
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

class IosToggleSwitch(
    context: Context,
    private val onCheckedChange: (Boolean) -> Unit
) : View(context) {

    private var checked = false
    private var thumbFraction = 0f
    private var animator: ValueAnimator? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        setShadowLayer(4f, 0f, 2f, Color.parseColor("#40000000"))
    }
    private val rect = RectF()

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        val w = dp(51)
        val h = dp(31)
        layoutParams = LinearLayout.LayoutParams(w, h)
        minimumWidth = w
        minimumHeight = h
        isClickable = true
        isFocusable = true
        setOnClickListener {
            setCheckedAnimated(!checked, animate = true)
            onCheckedChange(checked)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(dp(51), dp(31))
    }

    fun isChecked(): Boolean = checked

    fun setCheckedAnimated(newChecked: Boolean, animate: Boolean) {
        checked = newChecked
        val target = if (checked) 1f else 0f
        animator?.cancel()
        if (!animate) {
            thumbFraction = target
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(thumbFraction, target).apply {
            duration = 200L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                thumbFraction = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val r = h / 2f

        val offColor = Color.parseColor("#39393D")
        val onColor = Color.parseColor("#34C759")
        trackPaint.color = blendColor(offColor, onColor, thumbFraction)

        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, r, r, trackPaint)

        val pad = dp(2).toFloat()
        val thumbRadius = r - pad
        val minCx = pad + thumbRadius
        val maxCx = w - pad - thumbRadius
        val cx = minCx + (maxCx - minCx) * thumbFraction
        canvas.drawCircle(cx, r, thumbRadius, thumbPaint)
    }

    private fun blendColor(c1: Int, c2: Int, t: Float): Int {
        val clamped = t.coerceIn(0f, 1f)
        val a = (Color.alpha(c1) + (Color.alpha(c2) - Color.alpha(c1)) * clamped).toInt()
        val r = (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * clamped).toInt()
        val g = (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * clamped).toInt()
        val b = (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * clamped).toInt()
        return Color.argb(a, r, g, b)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
