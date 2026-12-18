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
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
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
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

data class CityCandidate(
    val name: String,
    val region: String,
    val country: String,
    val lat: Double,
    val lon: Double,
    val population: Long,
    val score: Int
) {
    fun displayLabel(): String {
        val parts = ArrayList<String>()
        parts.add(name)
        if (region.isNotBlank() && !region.equals(name, ignoreCase = true)) parts.add(region)
        if (country.isNotBlank()) parts.add(country)
        return parts.joinToString(", ")
    }

    fun shortLocationText(): String {
        return if (country.isNotBlank()) "$name, $country" else name
    }
}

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
    private var cityModeStatusText: TextView? = null
    private var suggestionsContainer: LinearLayout? = null
    private var notifAccessStatusText: TextView? = null

    private val styleButtons = ArrayList<TextView>()
    private val presetButtons = ArrayList<TextView>()
    private var overlayStatusView: TextView? = null
    private var locationStatusView: TextView? = null
    private var mediaAppsContainer: LinearLayout? = null
    private val backgroundLocationReqCode = 4107
    private var batteryStatusView: TextView? = null
    private var cutoutStatusView: TextView? = null
    private val chargeModeButtons = ArrayList<TextView>()

    private val searchExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingSearchRunnable: Runnable? = null
    private val searchCache = HashMap<String, List<CityCandidate>>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android 13 and newer: the notch notification (live scores, summaries, notices) needs this permission.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4721)
        }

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
                text = "LUMA DYNAMIC NOTCH • BUILD 13"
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
                text = "Locked Notch Width • Lunar Age Moon • Mist vs Fog • Weather Alerts"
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
                text = "Tap notch to expand • Unexpanded width stays strictly locked"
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
                            if (!prefs.getBoolean("use_custom_city", false)) {
                                ensureLocationPermission()
                            }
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
                text = buildLocationSummary(prefs)
                textSize = 13f
                setTextColor(Color.parseColor("#30D158"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            locationStatusText = locTv

            val syncGpsBtn = TextView(this).apply {
                text = "Live GPS"
                textSize = 12.5f
                setTextColor(Color.WHITE)
                background = createPillDrawable("#0A84FF", 16f)
                setPadding(24, 14, 24, 14)
                paint.isFakeBoldText = true
                setOnClickListener {
                    prefs.edit()
                        .putBoolean("use_custom_city", false)
                        .putString("forced_weather", "")
                        .apply()
                    refreshLocationStatusUi(prefs)
                    ensureLocationPermission()
                    broadcastRefreshWeather()
                    Toast.makeText(this@MainActivity, "Switched to Live GPS weather", Toast.LENGTH_SHORT).show()
                }
            }
            gpsRow.addView(locTv)
            gpsRow.addView(syncGpsBtn)
            masterCard.addView(gpsRow)

            mainLayout.addView(masterCard)

            mainLayout.addView(createSectionHeader("WEATHER SELECTION (UP TO 5 FAVORITES)"))
            val weatherSelCard = createIosCard()
            val weatherSelRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val weatherSelCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            weatherSelCol.addView(TextView(this).apply {
                text = "Weather Mode"
                textSize = 15f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
            })
            weatherSelCol.addView(TextView(this).apply {
                text = "Choose up to 5 cities or countries for Notch; unselect & replace anytime."
                textSize = 11.5f
                setTextColor(Color.parseColor("#8E8E93"))
            })
            val weatherModeSwitch = IosToggleSwitch(this).apply {
                isChecked = WeatherStore.isEnabled(prefs)
                setOnCheckedChangeListener { enabled ->
                    WeatherStore.setEnabled(prefs, enabled)
                    broadcastRefreshWeather()
                    broadcastUpdate()
                }
            }
            weatherSelRow.addView(weatherSelCol)
            weatherSelRow.addView(weatherModeSwitch)
            weatherSelCard.addView(weatherSelRow)

            fun favoritesSummary(p: SharedPreferences): String {
                val favs = WeatherStore.getFavorites(p)
                return if (favs.isEmpty()) {
                    "Selected (0/${WeatherStore.MAX_FAVORITES}): None — tap More Selection"
                } else {
                    "Selected (${favs.size}/${WeatherStore.MAX_FAVORITES}): " +
                        favs.joinToString(", ") { it.name }
                }
            }

            val favSummaryTv = TextView(this).apply {
                text = favoritesSummary(prefs)
                textSize = 12f
                setTextColor(Color.parseColor("#64D2FF"))
                setPadding(0, 8, 0, 8)
            }
            weatherSelCard.addView(favSummaryTv)

            val weatherMoreRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            val uiDensity = resources.displayMetrics.density
            val moreSelectionBtn = Button(this).apply {
                text = "More Selection"
                textSize = 12f
                isAllCaps = false
                setTextColor(Color.parseColor("#64D2FF"))
                setPadding((14 * uiDensity).toInt(), 0, (14 * uiDensity).toInt(), 0)
                background = createPillDrawable("#2C2C2E", 17f)
                setOnClickListener {
                    WeatherDialog.open(this@MainActivity, null) {
                        weatherModeSwitch.isChecked = WeatherStore.isEnabled(prefs)
                        favSummaryTv.text = favoritesSummary(prefs)
                        broadcastRefreshWeather()
                        broadcastUpdate()
                    }
                }
            }
            weatherMoreRow.addView(
                moreSelectionBtn,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (34 * uiDensity).toInt())
            )
            weatherSelCard.addView(weatherMoreRow)
            mainLayout.addView(weatherSelCard)

            mainLayout.addView(createSectionHeader("MEDIA PILL APPS"))
            val mediaCard = createIosCard()
            val mediaList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            mediaAppsContainer = mediaList
            mediaCard.addView(mediaList)
            mainLayout.addView(mediaCard)

            mainLayout.addView(createSectionHeader("BACKGROUND SETUP (IMPORTANT)"))
            val setupCard = createIosCard()
            setupCard.addView(TextView(this).apply {
                text = "Phone: ${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE}"
                textSize = 13f
                setTextColor(Color.parseColor("#E5E5EA"))
            })
            val statusView = TextView(this).apply {
                textSize = 13f
                paint.isFakeBoldText = true
            }
            batteryStatusView = statusView
            setupCard.addView(statusView)
            val overlayStatus = TextView(this).apply {
                textSize = 13f
                paint.isFakeBoldText = true
            }
            overlayStatusView = overlayStatus
            setupCard.addView(overlayStatus)
            val locationStatus = TextView(this).apply {
                textSize = 13f
                paint.isFakeBoldText = true
            }
            locationStatusView = locationStatus
            setupCard.addView(locationStatus)
            setupCard.addView(TextView(this).apply {
                text = brandSetupSteps()
                textSize = 12f
                setTextColor(Color.parseColor("#8E8E93"))
            })
            setupCard.addView(createSetupButton("Allow unrestricted battery") { requestUnrestrictedBattery() })
            setupCard.addView(createSetupButton("Open autostart settings") { openAutostartSettings() })
            setupCard.addView(createSetupButton("Allow location all the time") { requestBackgroundLocation() })
            setupCard.addView(createSetupButton("Open app settings") { openAppDetailsSettings() })
            mainLayout.addView(setupCard)
            refreshBatteryStatus()

            // Forecast mode is removed: the notch always follows the phone's own location.
            prefs.edit().putBoolean("use_custom_city", false).apply()
            mainLayout.addView(createSectionHeader("CAMERA ALIGNMENT & SIZE"))
            val dimCard = createIosCard()

            val initW = prefs.getInt("notch_width", 225)
            val wRow = createIosSliderRow("Width (Locked Unexpanded)", 130, 340, initW) { v ->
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
                    "Notification Access: Tap Access to enable. On Android 13 or newer, if Access is greyed out, open App info, tap the three-dot menu, choose Allow restricted settings, then come back."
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
                    } catch (ignored: Exception) {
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

            val accessHint = TextView(this).apply {
                text = "Choose which app notifications the notch can show, in the phone's notification access page."
                textSize = 12f
                setTextColor(Color.parseColor("#8E8E93"))
                setPadding(0, 14, 0, 6)
            }
            liveCard.addView(accessHint)

            val accessBtn = TextView(this).apply {
                text = "Open notification access"
                textSize = 12.5f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = createPillDrawable("#0A84FF", 16f)
                setPadding(18, 16, 18, 16)
                paint.isFakeBoldText = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 10 }
                setOnClickListener { openNotificationAccessSettings() }
            }
            liveCard.addView(accessBtn)

            mainLayout.addView(liveCard)

            mainLayout.addView(createSectionHeader("NOTIFICATION TYPES (WHAT THE NOTCH SHOWS)"))
            val typesCard = createIosCard()
            val notifTypes = listOf(
                Triple("Calls", "Missed and incoming calls.", "notif_cat_calls"),
                Triple("Messages and email", "WhatsApp, SMS, Gmail and similar apps.", "notif_cat_messages"),
                Triple("Deliveries and rides", "Orders, riders and shipping updates.", "notif_cat_deliveries"),
                Triple("Money and OTP", "Bank and payment alerts. Digits are hidden on the notch.", "notif_cat_money"),
                Triple("Security", "Login and new device alerts. Digits are hidden.", "notif_cat_security"),
                Triple("Weather from other apps", "Weather warnings from other apps.", "notif_cat_weather"),
                Triple("Other apps", "Everything else. Off by default.", "notif_cat_other")
            )
            for ((typeTitle, typeDesc, typeKey) in notifTypes) {
                val typeRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val typeCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
                }
                typeCol.addView(TextView(this).apply {
                    text = typeTitle
                    textSize = 15f
                    setTextColor(Color.WHITE)
                    paint.isFakeBoldText = true
                })
                typeCol.addView(TextView(this).apply {
                    text = typeDesc
                    textSize = 11.5f
                    setTextColor(Color.parseColor("#8E8E93"))
                })
                val typeSwitch = IosToggleSwitch(this).apply {
                    isChecked = prefs.getBoolean(typeKey, typeKey != "notif_cat_other")
                    setOnCheckedChangeListener { enabled ->
                        prefs.edit().putBoolean(typeKey, enabled).apply()
                        broadcastUpdate()
                    }
                }
                typeRow.addView(typeCol)
                typeRow.addView(typeSwitch)
                typesCard.addView(typeRow)
            }
            mainLayout.addView(typesCard)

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

            mainLayout.addView(createSectionHeader("WEATHER PREFERENCES"))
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

            mainLayout.addView(createSectionHeader("CAMERA CUTOUT"))
            val cutoutCard = createIosCard()
            val cutoutStatus = TextView(this).apply {
                textSize = 13f
                setTextColor(Color.parseColor("#E5E5EA"))
            }
            cutoutStatusView = cutoutStatus
            cutoutCard.addView(cutoutStatus)
            cutoutCard.addView(createSetupButton("Detect camera position now") { detectCameraPosition(true) })
            cutoutCard.addView(createSetupButton("Set up again for this phone") { forceAutoSetupForThisPhone() })
            mainLayout.addView(cutoutCard)
            updateCutoutStatus()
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

            mainLayout.addView(createSectionHeader("LIVE SPORTS (FOOTBALL SCORES)"))
            val sportsCard = createIosCard()
            val sportsRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val sportsCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            sportsCol.addView(TextView(this).apply {
                text = "Sports Mode: live football scores"
                textSize = 15f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
            })
            sportsCol.addView(TextView(this).apply {
                text = "Nations and clubs live scores, goal fireworks and match timeline. Uses internet data."
                textSize = 11.5f
                setTextColor(Color.parseColor("#8E8E93"))
            })
            val sportsSwitch = IosToggleSwitch(this).apply {
                isChecked = prefs.getBoolean("sports_mode_enabled", false)
                setOnCheckedChangeListener { enabled ->
                    prefs.edit().putBoolean("sports_mode_enabled", enabled).apply()
                    broadcastUpdate()
                }
            }
            sportsRow.addView(sportsCol)
            sportsRow.addView(sportsSwitch)
            sportsCard.addView(sportsRow)
            val sportsSummary = TextView(this).apply {
                text = SportsPicker.summaryText(prefs)
                textSize = 12f
                setTextColor(Color.parseColor("#64D2FF"))
            }
            sportsCard.addView(sportsSummary)
            val moreRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            val sportsDensity = resources.displayMetrics.density
            val sportsMoreBtn = Button(this).apply {
                text = "Choose club / nation"
                textSize = 12f
                isAllCaps = false
                setTextColor(Color.parseColor("#64D2FF"))
                setPadding((14 * sportsDensity).toInt(), 0, (14 * sportsDensity).toInt(), 0)
                background = createPillDrawable("#2C2C2E", 17f)
                setOnClickListener {
                    SportsPicker.show(this@MainActivity, prefs) {
                        sportsSummary.text = SportsPicker.summaryText(prefs)
                        broadcastUpdate()
                    }
                }
            }
            moreRow.addView(
                sportsMoreBtn,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (34 * sportsDensity).toInt())
            )
            sportsCard.addView(moreRow)
            mainLayout.addView(sportsCard)

            mainLayout.addView(createSectionHeader("LIVE SPORTS (CRICKET SCORES)"))
            val cricketCard = createIosCard()
            val cricketRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val cricketCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            cricketCol.addView(TextView(this).apply {
                text = "Cricket Mode: live scores, flags & batters"
                textSize = 15f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
            })
            cricketCol.addView(TextView(this).apply {
                text = "Only selected nations & league clubs show in notch, with waving flags, runs & Google summary."
                textSize = 11.5f
                setTextColor(Color.parseColor("#8E8E93"))
            })
            val cricketSwitch = IosToggleSwitch(this).apply {
                isChecked = prefs.getBoolean(CricketStore.PREF_ENABLED, true)
                setOnCheckedChangeListener { enabled ->
                    prefs.edit().putBoolean(CricketStore.PREF_ENABLED, enabled).apply()
                    broadcastRefreshWeather()
                    broadcastUpdate()
                }
            }
            cricketRow.addView(cricketCol)
            cricketRow.addView(cricketSwitch)
            cricketCard.addView(cricketRow)

            fun cricketSelectionSummary(p: SharedPreferences): String {
                val list = CricketStore.followed(p)
                return if (list.isEmpty()) {
                    "Selected Teams: None (Tap Search & choose team)"
                } else {
                    "Selected (${list.size}): " + list.joinToString(", ") { "${it.name} (${it.abbr})" }
                }
            }

            val cricketSummary = TextView(this).apply {
                text = cricketSelectionSummary(prefs)
                textSize = 12f
                setTextColor(Color.parseColor("#64D2FF"))
                setPadding(0, 8, 0, 8)
            }
            cricketCard.addView(cricketSummary)

            val cricketMoreRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            val cricketSearchBtn = Button(this).apply {
                text = "Search & choose team"
                textSize = 12f
                isAllCaps = false
                setTextColor(Color.parseColor("#64D2FF"))
                setPadding((14 * sportsDensity).toInt(), 0, (14 * sportsDensity).toInt(), 0)
                background = createPillDrawable("#2C2C2E", 17f)
                setOnClickListener {
                    CricketSportsModeDialog.open(this@MainActivity, null) {
                        cricketSummary.text = cricketSelectionSummary(prefs)
                        broadcastRefreshWeather()
                        broadcastUpdate()
                    }
                }
            }
            cricketMoreRow.addView(
                cricketSearchBtn,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (34 * sportsDensity).toInt())
            )
            cricketCard.addView(cricketMoreRow)
            mainLayout.addView(cricketCard)

            mainLayout.addView(createSectionHeader("TRADING VIEW (FOREX & CRYPTO)"))
            val tradingCard = createIosCard()
            val tradingRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val tradingCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            tradingCol.addView(TextView(this).apply {
                text = "Trading View: forex & crypto rates"
                textSize = 15f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
            })
            tradingCol.addView(TextView(this).apply {
                text = "5 forex pairs and 5 crypto coins on the notch. Rates update every 10 minutes. Uses internet data."
                textSize = 11.5f
                setTextColor(Color.parseColor("#8E8E93"))
            })
            val tradingSwitch = IosToggleSwitch(this).apply {
                isChecked = prefs.getBoolean(TradingStore.PREF_ENABLED, false)
                setOnCheckedChangeListener { enabled ->
                    prefs.edit().putBoolean(TradingStore.PREF_ENABLED, enabled).apply()
                    broadcastUpdate()
                }
            }
            tradingRow.addView(tradingCol)
            tradingRow.addView(tradingSwitch)
            tradingCard.addView(tradingRow)
            val tradingSummary = TextView(this).apply {
                text = TradingPicker.summaryText(prefs)
                textSize = 12f
                setTextColor(Color.parseColor("#64D2FF"))
            }
            tradingCard.addView(tradingSummary)
            val tradingMoreRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            val tradingDensity = resources.displayMetrics.density
            val tradingMoreBtn = Button(this).apply {
                text = "More options"
                textSize = 12f
                isAllCaps = false
                setTextColor(Color.parseColor("#64D2FF"))
                setPadding((14 * tradingDensity).toInt(), 0, (14 * tradingDensity).toInt(), 0)
                background = createPillDrawable("#2C2C2E", 17f)
                setOnClickListener {
                    TradingPicker.show(this@MainActivity, prefs) {
                        tradingSummary.text = TradingPicker.summaryText(prefs)
                        broadcastUpdate()
                    }
                }
            }
            tradingMoreRow.addView(
                tradingMoreBtn,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, (34 * tradingDensity).toInt())
            )
            tradingCard.addView(tradingMoreRow)
            mainLayout.addView(tradingCard)

            mainLayout.addView(createSectionHeader("NOTCH COLOUR & LIVE ACTIVITIES"))
            val liveColourCard = createIosCard()
            val liveColourDensity = resources.displayMetrics.density
            val liveColourRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val liveColourText = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
            }
            liveColourText.addView(TextView(this).apply {
                text = "Live activities from other apps"
                textSize = 15f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
            })
            liveColourText.addView(TextView(this).apply {
                text = "Delivery and ride progress, timers and stopwatches from other apps show on the notch and as a summary on the lock screen."
                textSize = 11.5f
                setTextColor(Color.parseColor("#8E8E93"))
            })
            val liveColourSwitch = IosToggleSwitch(this).apply {
                isChecked = prefs.getBoolean(NotchLiveHub.PREF_ENABLED, true)
                setOnCheckedChangeListener { enabled ->
                    prefs.edit().putBoolean(NotchLiveHub.PREF_ENABLED, enabled).apply()
                    broadcastUpdate()
                }
            }
            liveColourRow.addView(liveColourText)
            liveColourRow.addView(liveColourSwitch)
            liveColourCard.addView(liveColourRow)

            liveColourCard.addView(TextView(this).apply {
                text = "Notch background colour"
                textSize = 15f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
                setPadding(0, (18 * liveColourDensity).toInt(), 0, (8 * liveColourDensity).toInt())
            })
            val liveColourNames = arrayOf("Auto (weather)", "Black", "Deep blue", "Graphite", "Plum", "Forest")
            val liveColourSwatches = arrayOf("#2C2C2E", "#0B0B0F", "#12407F", "#3A414B", "#4A1F5C", "#1F5C38")
            val liveColourChips = ArrayList<TextView>()
            var liveColourRowLayout: LinearLayout? = null
            for (liveColourIndex in 0 until 6) {
                if (liveColourIndex % 3 == 0) {
                    val newRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = (6 * liveColourDensity).toInt() }
                    }
                    liveColourCard.addView(newRow)
                    liveColourRowLayout = newRow
                }
                val chip = TextView(this).apply {
                    textSize = 11.5f
                    gravity = Gravity.CENTER
                    setPadding(0, (10 * liveColourDensity).toInt(), 0, (10 * liveColourDensity).toInt())
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f).apply {
                        marginEnd = if (liveColourIndex % 3 < 2) (6 * liveColourDensity).toInt() else 0
                    }
                }
                liveColourRowLayout?.addView(chip)
                liveColourChips.add(chip)
            }
            fun applyLiveColourChips(selected: Int) {
                for (chipIndex in liveColourChips.indices) {
                    val chip = liveColourChips[chipIndex]
                    chip.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 14f * liveColourDensity
                        setColor(Color.parseColor(liveColourSwatches[chipIndex]))
                        if (chipIndex == selected) setStroke((2 * liveColourDensity).toInt(), Color.WHITE)
                    }
                    chip.setTextColor(Color.WHITE)
                    chip.paint.isFakeBoldText = chipIndex == selected
                    chip.text = if (chipIndex == selected) "✓ " + liveColourNames[chipIndex] else liveColourNames[chipIndex]
                }
            }
            applyLiveColourChips(prefs.getInt("notch_theme", 0))
            liveColourChips.forEachIndexed { chipIndex, chip ->
                chip.setOnClickListener {
                    prefs.edit().putInt("notch_theme", chipIndex).apply()
                    applyLiveColourChips(chipIndex)
                    broadcastUpdate()
                }
            }
            mainLayout.addView(liveColourCard)

            mainLayout.addView(createSectionHeader("EXPANDED NOTCH INFO"))
            val infoCard = createIosCard()
            val infoOptions = listOf(
                Triple("Show air quality (AQI)", "Shows the US AQI next to Feels like in the expanded notch.", "show_aqi_expanded"),
                Triple("Show moon age at night", "Shows the moon day next to Feels like at night. The 3 dots always open the full list.", "show_moon_expanded")
            )
            for ((optTitle, optDesc, optKey) in infoOptions) {
                val infoRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val infoCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
                }
                infoCol.addView(TextView(this).apply {
                    text = optTitle
                    textSize = 15f
                    setTextColor(Color.WHITE)
                    paint.isFakeBoldText = true
                })
                infoCol.addView(TextView(this).apply {
                    text = optDesc
                    textSize = 11.5f
                    setTextColor(Color.parseColor("#8E8E93"))
                })
                val infoSwitch = IosToggleSwitch(this).apply {
                    isChecked = prefs.getBoolean(optKey, true)
                    setOnCheckedChangeListener { enabled ->
                        prefs.edit().putBoolean(optKey, enabled).apply()
                        broadcastUpdate()
                    }
                }
                infoRow.addView(infoCol)
                infoRow.addView(infoSwitch)
                infoCard.addView(infoRow)
            }
            mainLayout.addView(infoCard)

            mainLayout.addView(createSectionHeader("GOAL & FOOTBALL TEST"))
            val goalCard = createIosCard()
            val goalTestBtn = Button(this).apply {
                text = "Goal Celebration Test"
                textSize = 12.5f
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = createPillDrawable("#0A84FF", 18f)
                setOnClickListener {
                    prefs.edit().putLong("goal_test_ms", System.currentTimeMillis()).apply()
                    broadcastRefreshWeather()
                    Toast.makeText(this@MainActivity, "Playing goal animation on notch", Toast.LENGTH_SHORT).show()
                }
            }
            goalCard.addView(goalTestBtn)
            mainLayout.addView(goalCard)

            mainLayout.addView(createSectionHeader("TEST WEATHER CONDITIONS"))
            val weatherCard = createIosCard()
            val weatherGrid = GridLayout(this).apply {
                columnCount = 3
                alignmentMode = GridLayout.ALIGN_BOUNDS
            }
            val weathers = arrayOf(
                "Live GPS", "Sunny", "Partly Cloudy",
                "Golden Hour", "Night Clear", "Stargazing",
                "Clouds", "Rain", "Thunder",
                "Snow", "Drizzle", "Hail",
                "Fog", "Mist", "Haze", "Windy",
                "Dust"
            )
            weathers.forEach { weatherType ->
                val isLiveBtn = weatherType == "Live GPS"
                val isGoldenBtn = weatherType == "Golden Hour"
                val isSunnyBtn = weatherType == "Sunny"
                val isStargazingBtn = weatherType == "Stargazing"
                val bgHex = when {
                    isLiveBtn -> "#0A84FF"
                    isGoldenBtn -> "#5C3D06"
                    isSunnyBtn -> "#4D3B00"
                    isStargazingBtn -> "#142B3C"
                    else -> "#2C2C2E"
                }
                val txtColor = when {
                    isLiveBtn -> Color.WHITE
                    isGoldenBtn || isSunnyBtn -> Color.parseColor("#FFD60A")
                    isStargazingBtn -> Color.parseColor("#7CE0FF")
                    else -> Color.parseColor("#E5E5EA")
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
                                .putBoolean("use_custom_city", false)
                                .apply()
                            refreshLocationStatusUi(prefs)
                            ensureLocationPermission()
                            broadcastRefreshWeather()
                            Toast.makeText(this@MainActivity, "Live GPS Weather Active", Toast.LENGTH_SHORT).show()
                        } else {
                            val key = when (weatherType) {
                                "Golden Hour" -> "golden_hour"
                                "Partly Cloudy" -> "partly_cloudy"
                                "Night Clear" -> "night_clear"
                                "Stargazing" -> "stargazing"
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
        } catch (ignored: Exception) {
            Toast.makeText(this, "Unable to open settings safely", Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildLocationSummary(prefs: SharedPreferences): String {
        val useCustom = prefs.getBoolean("use_custom_city", false)
        val customName = prefs.getString("custom_city_name", "") ?: ""
        val savedArea = prefs.getString("detected_location_label", "") ?: ""
        return when {
            useCustom && customName.isNotEmpty() -> "City Forecast: $customName"
            savedArea.isNotEmpty() -> "GPS Location: $savedArea"
            hasLocationPermission() -> "GPS: Detecting Area..."
            else -> "GPS: Tap Live GPS to Allow"
        }
    }

    private fun buildCityModeText(prefs: SharedPreferences): String {
        val useCustom = prefs.getBoolean("use_custom_city", false)
        val customName = prefs.getString("custom_city_name", "") ?: ""
        return if (useCustom && customName.isNotEmpty()) {
            "Active Forecast Mode: Searched City ($customName)"
        } else {
            "Active Forecast Mode: Live GPS (Search any city with typo suggestions)"
        }
    }

    private fun refreshLocationStatusUi(prefs: SharedPreferences) {
        locationStatusText?.text = buildLocationSummary(prefs)
        cityModeStatusText?.text = buildCityModeText(prefs)
    }

    private fun scheduleCitySearch(rawQuery: String) {
        pendingSearchRunnable?.let { mainHandler.removeCallbacks(it) }
        val trimmed = rawQuery.trim()
        if (trimmed.length < 2) {
            suggestionsContainer?.removeAllViews()
            return
        }
        val r = Runnable {
            performSmartCitySearch(trimmed, autoSelectBestIfNeeded = false)
        }
        pendingSearchRunnable = r
        mainHandler.postDelayed(r, 320L)
    }

    private fun normalizeQuery(input: String): String {
        return input.lowercase(Locale.US)
            .replace("aa", "a")
            .replace("ee", "i")
            .replace("oo", "u")
            .replace("ph", "f")
            .replace("kh", "k")
            .replace("gh", "g")
            .replace("sh", "s")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun levenshteinDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val temp = dp[j]
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = min(min(dp[j] + 1, dp[j - 1] + 1), prev + cost)
                prev = temp
            }
        }
        return dp[b.length]
    }

    private fun generateFallbackSpellingVariants(query: String): List<String> {
        val variants = LinkedHashSet<String>()
        val clean = query.trim()
        if (clean.length >= 2) variants.add(clean)

        val norm = normalizeQuery(clean)
        if (norm.length >= 2) variants.add(norm)

        if (norm.length >= 4) {
            for (i in 0 until norm.length - 1) {
                val chars = norm.toCharArray()
                val tmp = chars[i]
                chars[i] = chars[i + 1]
                chars[i + 1] = tmp
                variants.add(String(chars))
            }
            for (v in listOf('a', 'i', 'u', 'e', 'o')) {
                for (i in 1..norm.length) {
                    variants.add(norm.substring(0, i) + v + norm.substring(i))
                }
            }
        }

        val typoHints = mapOf(
            "karchi" to "Karachi",
            "krachi" to "Karachi",
            "karach" to "Karachi",
            "islambad" to "Islamabad",
            "islamabd" to "Islamabad",
            "isb" to "Islamabad",
            "lahor" to "Lahore",
            "lhr" to "Lahore",
            "rawalpndi" to "Rawalpindi",
            "pindi" to "Rawalpindi",
            "peshawr" to "Peshawar",
            "quetta" to "Quetta",
            "multn" to "Multan",
            "faisalabd" to "Faisalabad",
            "dubai" to "Dubai",
            "abudhabi" to "Abu Dhabi",
            "riyadh" to "Riyadh",
            "jeddah" to "Jeddah",
            "makkah" to "Mecca",
            "madinah" to "Medina",
            "istnbul" to "Istanbul",
            "londn" to "London",
            "newyork" to "New York",
            "losangeles" to "Los Angeles",
            "sanfrancisco" to "San Francisco",
            "tornto" to "Toronto",
            "sydny" to "Sydney"
        )
        typoHints.forEach { (k, v) ->
            if (norm.contains(k) || k.contains(norm) || levenshteinDistance(norm, k) <= 2) {
                variants.add(v)
            }
        }

        return variants.take(6)
    }

    private fun scoreCandidate(query: String, name: String, region: String, country: String, pop: Long): Int {
        val qNorm = normalizeQuery(query)
        val nNorm = normalizeQuery(name)
        val fullNorm = normalizeQuery("$name $region $country")

        var score = 0
        if (nNorm == qNorm) score += 120
        else if (nNorm.startsWith(qNorm)) score += 90
        else if (nNorm.contains(qNorm)) score += 65
        else if (fullNorm.contains(qNorm)) score += 45

        val dist = levenshteinDistance(qNorm, nNorm.take(max(qNorm.length, nNorm.length)))
        score += when (dist) {
            0 -> 50
            1 -> 35
            2 -> 20
            3 -> 10
            else -> 0
        }

        if (pop > 2_000_000L) score += 18
        else if (pop > 500_000L) score += 12
        else if (pop > 100_000L) score += 6

        return score
    }

    private fun fetchGeocodingForTerm(term: String): List<CityCandidate> {
        return try {
            val encoded = URLEncoder.encode(term, "UTF-8")
            val urlStr = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=8&language=en&format=json"
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5500
                readTimeout = 5500
                requestMethod = "GET"
            }
            if (conn.responseCode != 200) {
                conn.disconnect()
                return emptyList()
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val root = JSONObject(body)
            val arr: JSONArray = root.optJSONArray("results") ?: return emptyList()
            val out = ArrayList<CityCandidate>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name", "").trim()
                if (name.isEmpty()) continue
                val lat = obj.optDouble("latitude", Double.NaN)
                val lon = obj.optDouble("longitude", Double.NaN)
                if (lat.isNaN() || lon.isNaN()) continue
                val region = obj.optString("admin1", "").trim()
                val country = obj.optString("country", "").trim()
                val pop = obj.optLong("population", 0L)
                val sc = scoreCandidate(term, name, region, country, pop)
                out.add(CityCandidate(name, region, country, lat, lon, pop, sc))
            }
            out
        } catch (ignored: Exception) {
            emptyList()
        }
    }

    private fun performSmartCitySearch(rawQuery: String, autoSelectBestIfNeeded: Boolean) {
        val cleaned = rawQuery.trim()
        if (cleaned.length < 2) return

        val cacheKey = normalizeQuery(cleaned)
        searchCache[cacheKey]?.let { cached ->
            renderCitySuggestions(cached)
            if (autoSelectBestIfNeeded && cached.isNotEmpty()) {
                selectCityCandidate(cached.first())
            }
            return
        }

        mainHandler.post {
            suggestionsContainer?.removeAllViews()
            suggestionsContainer?.addView(createStatusSuggestionRow("Searching & checking spelling suggestions..."))
        }

        searchExecutor.execute {
            val combinedMap = LinkedHashMap<String, CityCandidate>()
            val variants = generateFallbackSpellingVariants(cleaned)

            for (v in variants) {
                val found = fetchGeocodingForTerm(v)
                for (c in found) {
                    val key = "${c.name.lowercase(Locale.US)}_${c.country.lowercase(Locale.US)}_${String.format(Locale.US, "%.2f", c.lat)}"
                    val rescored = c.copy(score = max(c.score, scoreCandidate(cleaned, c.name, c.region, c.country, c.population)))
                    val existing = combinedMap[key]
                    if (existing == null || rescored.score > existing.score) {
                        combinedMap[key] = rescored
                    }
                }
                if (combinedMap.size >= 8 && v == variants.first()) break
            }

            val ranked = combinedMap.values
                .sortedWith(compareByDescending<CityCandidate> { it.score }.thenByDescending { it.population })
                .take(6)

            searchCache[cacheKey] = ranked

            mainHandler.post {
                renderCitySuggestions(ranked)
                if (autoSelectBestIfNeeded) {
                    if (ranked.isNotEmpty()) {
                        selectCityCandidate(ranked.first())
                    } else {
                        Toast.makeText(this@MainActivity, "No matching city found. Try another spelling.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun createStatusSuggestionRow(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 12f
            setTextColor(Color.parseColor("#8E8E93"))
            setPadding(12, 10, 12, 10)
        }
    }

    private fun renderCitySuggestions(list: List<CityCandidate>) {
        val container = suggestionsContainer ?: return
        container.removeAllViews()

        if (list.isEmpty()) {
            container.addView(createStatusSuggestionRow("No city match found. Check spelling or try nearby city name."))
            return
        }

        val header = TextView(this).apply {
            text = "Suggestions (Tap to set city & load forecast):"
            textSize = 11.5f
            setTextColor(Color.parseColor("#A1A1AA"))
            paint.isFakeBoldText = true
            setPadding(4, 2, 0, 6)
        }
        container.addView(header)

        list.forEachIndexed { index, candidate ->
            val chip = TextView(this).apply {
                val tag = if (index == 0) "★ Best Match • " else "• "
                text = "$tag${candidate.displayLabel()}"
                textSize = 12.5f
                setTextColor(if (index == 0) Color.WHITE else Color.parseColor("#E5E5EA"))
                background = createPillDrawable(if (index == 0) "#233A5A" else "#2C2C2E", 16f)
                setPadding(18, 14, 18, 14)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = 6
                }
                setOnClickListener {
                    selectCityCandidate(candidate)
                }
            }
            container.addView(chip)
        }
    }

    private fun selectCityCandidate(candidate: CityCandidate) {
        val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
        val shortName = candidate.shortLocationText()
        prefs.edit()
            .putBoolean("use_custom_city", true)
            .putString("custom_city_name", shortName)
            .putString("custom_city_lat", candidate.lat.toString())
            .putString("custom_city_lon", candidate.lon.toString())
            .putString("detected_location_label", shortName)
            .putString("forced_weather", "")
            .apply()

        refreshLocationStatusUi(prefs)
        broadcastRefreshWeather()
        Toast.makeText(this, "Forecast synced for $shortName", Toast.LENGTH_SHORT).show()
    }

    override fun onResume() {
        refreshBatteryStatus()
        autoSetupForThisPhone()
        refreshSetupStatusLines()
        refreshMediaAppsList()
        updateCutoutStatus()
        window.decorView.post {
            val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
            if (!prefs.getBoolean("camera_detected", false)) detectCameraPosition(false)
        }
        super.onResume()
        try {
            val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
            refreshLocationStatusUi(prefs)
            val granted = isNotificationListenerEnabled()
            notifAccessStatusText?.text = if (granted) {
                "Notification Access: Granted"
            } else {
                "Notification Access: Tap Access to enable. On Android 13 or newer, if Access is greyed out, open App info, tap the three-dot menu, choose Allow restricted settings, then come back."
            }
            notifAccessStatusText?.setTextColor(
                if (granted) Color.parseColor("#30D158") else Color.parseColor("#FF9F0A")
            )
        } catch (ignored: Exception) {
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        pendingSearchRunnable?.let { mainHandler.removeCallbacks(it) }
        searchExecutor.shutdown()
    }

    private fun isNotificationListenerEnabled(): Boolean {
        return try {
            val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            if (TextUtils.isEmpty(flat)) return false
            val target = ComponentName(this, NotchNotificationListenerService::class.java).flattenToString()
            flat.split(":").any { it.equals(target, ignoreCase = true) }
        } catch (ignored: Exception) {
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
        } catch (ignored: Exception) {
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        try {
            val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
            if (requestCode == locationPermissionReqCode && hasLocationPermission()) {
                refreshLocationStatusUi(prefs)
                broadcastRefreshWeather()
            }
        } catch (ignored: Exception) {
        }
    }

    private fun presetIndexForPhone(): Int {
        val brand = Build.MANUFACTURER.lowercase(Locale.US)
        val model = Build.MODEL.uppercase(Locale.US)
        return when {
            brand.contains("samsung") && (model.startsWith("SM-S92") || model.startsWith("SM-S93")) -> 1
            brand.contains("samsung") && (model.startsWith("SM-S90") || model.startsWith("SM-S91") || model.startsWith("SM-G99")) -> 0
            brand.contains("google") && model.startsWith("PIXEL") -> 2
            else -> 3
        }
    }

    private fun presetConfig(index: Int): IntArray = when (index) {
        0 -> intArrayOf(225, 44, 8, 0)
        1 -> intArrayOf(212, 42, 9, 0)
        2 -> intArrayOf(216, 44, 11, 0)
        else -> intArrayOf(230, 44, 9, 0)
    }

    private fun statusBarCenteredTopDp(notchHeightDp: Int): Int {
        val density = resources.displayMetrics.density
        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusBarDp = if (resId > 0) resources.getDimensionPixelSize(resId) / density else 24f
        return ((statusBarDp - notchHeightDp) / 2f).toInt().coerceIn(0, 50)
    }

    private fun forceAutoSetupForThisPhone() {
        getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE).edit().remove("device_key_applied").apply()
        autoSetupForThisPhone()
        detectCameraPosition(true)
        Toast.makeText(this, "Notch set again for this phone", Toast.LENGTH_SHORT).show()
    }

    private fun autoSetupForThisPhone() {
        val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
        val deviceKey = Build.MANUFACTURER + "|" + Build.MODEL
        if (prefs.getString("device_key_applied", "") == deviceKey) return
        val index = presetIndexForPhone()
        val cfg = presetConfig(index)
        applyCalibration(prefs, index, cfg[0], cfg[1], statusBarCenteredTopDp(cfg[1]), cfg[3])
        if (presetButtons.isNotEmpty()) updateChipSelection(presetButtons, index)
        prefs.edit()
            .putString("device_key_applied", deviceKey)
            .putBoolean("camera_detected", false)
            .apply()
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

    private fun updateCutoutStatus() {
        val statusView = cutoutStatusView ?: return
        val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
        statusView.text = if (prefs.getBoolean("camera_detected", false)) {
            "Camera position is set. Use the sliders below to change the width, height or position."
        } else {
            "Camera position not detected yet. Tap the button below."
        }
    }

    private fun detectCameraPosition(showMessage: Boolean) {
        val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
        val hole = findCameraHoleCenter()
        if (hole == null) {
            cutoutStatusView?.text = "No camera cutout found on this phone. Use the sliders below to place the notch."
            return
        }
        val density = resources.displayMetrics.density
        val notchHeightDp = prefs.getInt("notch_height", 44)
        val topDp = (hole.second / density - notchHeightDp / 2f).toInt().coerceIn(0, 50)
        val offsetDp = ((hole.first - resources.displayMetrics.widthPixels / 2f) / density).toInt().coerceIn(-60, 60)
        prefs.edit()
            .putInt("notch_top_margin", topDp)
            .putInt("notch_offset_x", offsetDp)
            .putBoolean("camera_detected", true)
            .apply()
        topMarginSeek?.progress = topDp
        topMarginValText?.text = "$topDp dp"
        offsetXSeek?.progress = offsetDp + 60
        offsetXValText?.text = "$offsetDp dp"
        broadcastUpdate()
        updateCutoutStatus()
        if (showMessage) {
            Toast.makeText(this, "Camera position set", Toast.LENGTH_SHORT).show()
        }
    }

    @Suppress("DEPRECATION")
    private fun findCameraHoleCenter(): Pair<Int, Int>? {
        return try {
            val cutout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                windowManager.currentWindowMetrics.windowInsets.displayCutout
            } else {
                window.decorView.rootWindowInsets?.displayCutout
            }
            val screenHeight = resources.displayMetrics.heightPixels
            val hole = cutout?.boundingRects
                ?.filter { it.width() > 0 && it.height() > 0 && it.top < screenHeight * 0.25f }
                ?.minByOrNull { it.top }
            if (hole == null) null else Pair(hole.centerX(), hole.centerY())
        } catch (ignored: Exception) {
            null
        }
    }

    private fun openNotificationAccessSettings() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (ignored: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun createSetupButton(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            paint.isFakeBoldText = true
            setPadding(16, 24, 16, 24)
            setBackgroundColor(Color.parseColor("#0A84FF"))
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 14 }
        }
    }

    private fun refreshBatteryStatus() {
        val view = batteryStatusView ?: return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            view.text = "Battery: Unrestricted (good)"
            view.setTextColor(Color.parseColor("#30D158"))
        } else {
            view.text = "Battery: Restricted. The notch may stop in the background."
            view.setTextColor(Color.parseColor("#FF453A"))
        }
    }

    private fun requestUnrestrictedBattery() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (ignored: Exception) {
            openSettingsSafely(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun openAppDetailsSettings() {
        openSettingsSafely(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun openAutostartSettings() {
        val brand = Build.MANUFACTURER.lowercase(Locale.US)
        val candidates = when {
            brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") -> listOf(
                ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
            )
            brand.contains("oppo") || brand.contains("realme") || brand.contains("oneplus") -> listOf(
                ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
                ComponentName("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity")
            )
            brand.contains("vivo") -> listOf(
                ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager")
            )
            brand.contains("huawei") || brand.contains("honor") -> listOf(
                ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")
            )
            else -> emptyList()
        }
        for (component in candidates) {
            try {
                startActivity(Intent().setComponent(component))
                return
            } catch (ignored: Exception) {
            }
        }
        openAppDetailsSettings()
    }

    private fun openSettingsSafely(intent: Intent) {
        try {
            startActivity(intent)
        } catch (ignored: Exception) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun refreshSetupStatusLines() {
        overlayStatusView?.text = if (Settings.canDrawOverlays(this)) {
            "Display over other apps: Allowed"
        } else {
            "Display over other apps: NOT allowed. Turn it ON for this app."
        }
        val backgroundLocationOn = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
        locationStatusView?.text = if (backgroundLocationOn) {
            "Location: Allow all the time (weather updates by itself)."
        } else {
            "Location: NOT on 'Allow all the time'. Weather will not update by itself."
        }
    }

    private fun requestBackgroundLocation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            openAppDetailsSettings()
            return
        }
        try {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
                    backgroundLocationReqCode
                )
            }
        } catch (ignored: Exception) {
        }
    }

    private fun refreshMediaAppsList() {
        val container = mediaAppsContainer ?: return
        val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
        container.removeAllViews()
        val seen = (prefs.getString("media_seen_pkgs", "") ?: "").split("|").filter { it.isNotBlank() }
        if (seen.isEmpty()) {
            container.addView(TextView(this).apply {
                text = "No media app yet. Play music or a video once, then it will show up here."
                textSize = 12f
                setTextColor(Color.parseColor("#8E8E93"))
            })
            return
        }
        seen.forEach { pkg ->
            val label = try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            } catch (ignored: Exception) {
                pkg
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(TextView(this).apply {
                text = label
                textSize = 14f
                setTextColor(Color.WHITE)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val hidden = (prefs.getString("media_hidden_pkgs", "") ?: "").split("|")
            row.addView(IosToggleSwitch(this).apply {
                isChecked = !hidden.contains(pkg)
                setOnCheckedChangeListener { isOn ->
                    val current = (prefs.getString("media_hidden_pkgs", "") ?: "")
                        .split("|").filter { it.isNotBlank() }.toMutableSet()
                    if (isOn) current.remove(pkg) else current.add(pkg)
                    prefs.edit().putString("media_hidden_pkgs", current.joinToString("|")).apply()
                }
            })
            container.addView(row)
        }
    }

    private fun brandSetupSteps(): String {
        val brand = Build.MANUFACTURER.lowercase(Locale.US)
        return when {
            brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") ->
                "1) Turn ON Autostart.\n2) Battery saver: No restrictions.\n3) Other permissions: Display pop-up windows while running in background: Allow.\n4) Open Recents and lock this app."
            brand.contains("oppo") || brand.contains("realme") || brand.contains("oneplus") ->
                "1) Turn ON Auto-launch / Startup.\n2) Battery: Allow background activity.\n3) Floating windows / Display pop-up: Allow.\n4) Open Recents and lock this app."
            brand.contains("vivo") ->
                "1) Turn ON Autostart.\n2) High background power consumption: allow.\n3) Show on top / background pop-up: Allow.\n4) Open Recents and lock this app."
            brand.contains("huawei") || brand.contains("honor") ->
                "1) App launch: Manage manually.\n2) Turn ON Auto-launch and Run in background.\n3) Display over other apps: Allow.\n4) Open Recents and lock this app."
            brand.contains("infinix") || brand.contains("tecno") || brand.contains("itel") ->
                "1) Turn ON Auto-launch / Startup.\n2) Battery: No restrictions, allow background activity.\n3) Display pop-up windows and Show on top: Allow.\n4) Open Recents and lock this app."
            brand.contains("samsung") ->
                "1) Battery: Unrestricted.\n2) Remove this app from Sleeping apps.\n3) Display over other apps: Allow.\n4) Open Recents and lock this app."
            else ->
                "1) Battery: Unrestricted.\n2) Allow background activity.\n3) Display over other apps and pop-up windows: Allow.\n4) Open Recents and lock this app."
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
        } catch (ignored: Exception) {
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
        } catch (ignored: Exception) {
        }
    }

    private fun stopNotchService() {
        try {
            stopService(Intent(this, NotchOverlayService::class.java))
        } catch (ignored: Exception) {
        }
    }

    private fun broadcastUpdate() {
        try {
            sendBroadcast(Intent("com.tenzo.notch.UPDATE_CONFIG").setPackage(packageName))
        } catch (ignored: Exception) {
        }
    }

    private fun broadcastRefreshWeather() {
        try {
            sendBroadcast(Intent("com.tenzo.notch.REFRESH_WEATHER").setPackage(packageName))
        } catch (ignored: Exception) {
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
