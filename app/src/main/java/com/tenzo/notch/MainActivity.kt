package com.tenzo.notch

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var overlayBadge: TextView
    private lateinit var locationBadge: TextView

    private lateinit var styleClassicBtn: TextView
    private lateinit var styleIphoneNotchBtn: TextView
    private lateinit var styleSplitBtn: TextView
    private lateinit var styleCapsuleBtn: TextView

    private lateinit var widthSeekBar: SeekBar
    private lateinit var ySeekBar: SeekBar
    private lateinit var xSeekBar: SeekBar
    private lateinit var widthLabel: TextView
    private lateinit var yLabel: TextView
    private lateinit var xLabel: TextView

    private val weatherChipViews = mutableMapOf<String, TextView>()

    private val prefs by lazy {
        getSharedPreferences("tenzo_prefs", Context.MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestRuntimePermissions()

        val scrollView = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#000000"))
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(26), dp(18), dp(36))
        }

        // Header
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(18))
        }

        val titleText = TextView(this).apply {
            text = "Tenzo"
            textSize = 32f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }

        val subtitleText = TextView(this).apply {
            text = "iOS Notch, Dynamic Island & Animated Weather • Build 3"
            textSize = 13f
            setTextColor(Color.parseColor("#8E8E93"))
            setPadding(0, dp(4), 0, 0)
        }

        headerRow.addView(titleText)
        headerRow.addView(subtitleText)
        root.addView(headerRow)

        // Card 1: Control & Permissions
        val powerCard = createIosCard()
        powerCard.addView(createSectionTitle("NOTCH ENGINE CONTROL"))

        overlayBadge = TextView(this).apply {
            textSize = 13f
            setPadding(0, dp(6), 0, dp(2))
        }

        locationBadge = TextView(this).apply {
            textSize = 13f
            setPadding(0, dp(2), 0, dp(14))
        }

        val permBtn = createIosButton("Grant Overlay Permission", "#1C1C1E", Color.WHITE).apply {
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                } else {
                    Toast.makeText(
                        this@MainActivity,
                        "Overlay permission is already active",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        val startBtn = createIosButton("Start Tenzo Notch", "#0A84FF", Color.WHITE).apply {
            setOnClickListener {
                if (Settings.canDrawOverlays(this@MainActivity)) {
                    startOrUpdateOverlayService()
                    Toast.makeText(this@MainActivity, "Tenzo Notch Active", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(
                        this@MainActivity,
                        "Please grant Overlay Permission first",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        val stopBtn = createIosButton("Stop Tenzo Notch", "#2C2C2E", Color.parseColor("#FF453A")).apply {
            setOnClickListener {
                stopService(Intent(this@MainActivity, NotchOverlayService::class.java))
                Toast.makeText(this@MainActivity, "Tenzo Notch Stopped", Toast.LENGTH_SHORT).show()
            }
        }

        powerCard.addView(overlayBadge)
        powerCard.addView(locationBadge)
        powerCard.addView(permBtn)
        powerCard.addView(createSpacer(8))
        powerCard.addView(startBtn)
        powerCard.addView(createSpacer(8))
        powerCard.addView(stopBtn)
        root.addView(powerCard)
        root.addView(createSpacer(16))

        // Card 2: iPhone Notch Design Styles (Includes Classic Top-Bezel Notch)
        val styleCard = createIosCard()
        styleCard.addView(createSectionTitle("IPHONE NOTCH DESIGN"))

        val styleDesc = TextView(this).apply {
            text = "Select iPhone Classic Top-Bezel Notch or Dynamic Island styles"
            textSize = 12f
            setTextColor(Color.parseColor("#8E8E93"))
            setPadding(0, dp(4), 0, dp(12))
        }
        styleCard.addView(styleDesc)

        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 2f
        }
        styleIphoneNotchBtn = createStyleChip("iPhone Notch (Top)", "iphone_notch")
        styleClassicBtn = createStyleChip("Dynamic Pill", "classic")
        row1.addView(styleIphoneNotchBtn)
        row1.addView(styleClassicBtn)

        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 2f
            setPadding(0, dp(8), 0, 0)
        }
        styleSplitBtn = createStyleChip("Split Island", "split")
        styleCapsuleBtn = createStyleChip("Mini Capsule", "capsule")
        row2.addView(styleSplitBtn)
        row2.addView(styleCapsuleBtn)

        styleCard.addView(row1)
        styleCard.addView(row2)
        root.addView(styleCard)
        root.addView(createSpacer(16))

        // Card 3: Device Presets (S21-S27 Ultra & Google Pixel)
        val presetCard = createIosCard()
        presetCard.addView(createSectionTitle("DEVICE CUTOUT PRESETS"))

        val presetDesc = TextView(this).apply {
            text = "Auto-calibrate for Samsung Ultra series & Google Pixel cameras"
            textSize = 12f
            setTextColor(Color.parseColor("#8E8E93"))
            setPadding(0, dp(4), 0, dp(10))
        }
        presetCard.addView(presetDesc)

        val presetRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 2f
        }
        presetRow1.addView(createPresetButton("S24 - S27 Ultra", width = 196, yPos = 0, xPos = 0))
        presetRow1.addView(createPresetButton("S21 - S23 Ultra", width = 188, yPos = 0, xPos = 0))

        val presetRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 2f
            setPadding(0, dp(8), 0, 0)
        }
        presetRow2.addView(createPresetButton("Google Pixel Pro", width = 192, yPos = 2, xPos = 0))
        presetRow2.addView(createPresetButton("Vivo / Infinix", width = 180, yPos = 4, xPos = 0))

        presetCard.addView(presetRow1)
        presetCard.addView(presetRow2)
        root.addView(presetCard)
        root.addView(createSpacer(16))

        // Card 4: iOS Animated Weather & Test Simulator
        val weatherCard = createIosCard()
        weatherCard.addView(createSectionTitle("IOS ANIMATED WEATHER & SIMULATOR"))

        val weatherSwitchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(6))
        }

        val weatherLabel = TextView(this).apply {
            text = "Enable Animated Weather Effects"
            textSize = 15f
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val weatherSwitch = Switch(this).apply {
            isChecked = prefs.getBoolean("weather_enabled", true)
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("weather_enabled", isChecked).apply()
                notifyOverlayRefresh()
            }
        }
        weatherSwitchRow.addView(weatherLabel)
        weatherSwitchRow.addView(weatherSwitch)
        weatherCard.addView(weatherSwitchRow)

        val goldenSwitchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(6))
        }

        val goldenLabel = TextView(this).apply {
            text = "Auto Golden Hour Merge (Sunrise / Sunset)"
            textSize = 14f
            setTextColor(Color.parseColor("#FFD60A"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val goldenSwitch = Switch(this).apply {
            isChecked = prefs.getBoolean("auto_golden_hour", true)
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("auto_golden_hour", isChecked).apply()
                notifyOverlayRefresh()
            }
        }
        goldenSwitchRow.addView(goldenLabel)
        goldenSwitchRow.addView(goldenSwitch)
        weatherCard.addView(goldenSwitchRow)

        val unitSwitchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(12))
        }

        val unitLabel = TextView(this).apply {
            text = "Use Fahrenheit (°F) Instead of Celsius (°C)"
            textSize = 14f
            setTextColor(Color.parseColor("#D1D1D6"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val unitSwitch = Switch(this).apply {
            isChecked = prefs.getBoolean("use_fahrenheit", false)
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("use_fahrenheit", isChecked).apply()
                notifyOverlayRefresh()
            }
        }
        unitSwitchRow.addView(unitLabel)
        unitSwitchRow.addView(unitSwitch)
        weatherCard.addView(unitSwitchRow)

        val simTitle = TextView(this).apply {
            text = "TAP TO TEST SMOOTH WEATHER MERGE TRANSITIONS:"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#64D2FF"))
            setPadding(0, dp(4), 0, dp(8))
        }
        weatherCard.addView(simTitle)

        val weatherModes = listOf(
            listOf("Live Auto" to "auto", "Clear" to "clear", "Golden Hour" to "golden"),
            listOf("Cloudy" to "cloudy", "Rain" to "rain", "Hail" to "hail"),
            listOf("Thunderstorm" to "thunder", "Snow" to "snow", "Fog" to "fog"),
            listOf("Smoke" to "smoke", "Dusty" to "dusty", "Windy" to "windy")
        )

        for (rowItems in weatherModes) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                weightSum = 3f
                setPadding(0, 0, 0, dp(6))
            }
            for ((label, modeKey) in rowItems) {
                val chip = createWeatherTestChip(label, modeKey)
                weatherChipViews[modeKey] = chip
                row.addView(chip)
            }
            weatherCard.addView(row)
        }

        root.addView(weatherCard)
        root.addView(createSpacer(16))

        // Card 5: Fine-Tuning Sliders
        val alignCard = createIosCard()
        alignCard.addView(createSectionTitle("MANUAL FINE-TUNING"))

        val initW = prefs.getInt("notch_width", 196)
        widthLabel = TextView(this).apply {
            text = "Notch Width: $initW"
            textSize = 13f
            setTextColor(Color.parseColor("#E5E5EA"))
            setPadding(0, dp(10), 0, dp(2))
        }
        widthSeekBar = SeekBar(this).apply {
            max = 280 - 120
            progress = initW - 120
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val value = 120 + progress
                    widthLabel.text = "Notch Width: $value"
                    prefs.edit().putInt("notch_width", value).apply()
                    notifyOverlayRefresh()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        val initY = prefs.getInt("notch_y", 0)
        yLabel = TextView(this).apply {
            text = "Vertical Top Margin: $initY"
            textSize = 13f
            setTextColor(Color.parseColor("#E5E5EA"))
            setPadding(0, dp(10), 0, dp(2))
        }
        ySeekBar = SeekBar(this).apply {
            max = 60
            progress = initY
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    yLabel.text = "Vertical Top Margin: $progress"
                    prefs.edit().putInt("notch_y", progress).apply()
                    notifyOverlayRefresh()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        val initX = prefs.getInt("notch_x", 0)
        xLabel = TextView(this).apply {
            text = "Horizontal Offset: $initX"
            textSize = 13f
            setTextColor(Color.parseColor("#E5E5EA"))
            setPadding(0, dp(10), 0, dp(2))
        }
        xSeekBar = SeekBar(this).apply {
            max = 160
            progress = initX + 80
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val value = progress - 80
                    xLabel.text = "Horizontal Offset: $value"
                    prefs.edit().putInt("notch_x", value).apply()
                    notifyOverlayRefresh()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        alignCard.addView(widthLabel)
        alignCard.addView(widthSeekBar)
        alignCard.addView(yLabel)
        alignCard.addView(ySeekBar)
        alignCard.addView(xLabel)
        alignCard.addView(xSeekBar)

        root.addView(alignCard)

        scrollView.addView(root)
        setContentView(scrollView)

        refreshStyleChips()
        refreshWeatherChips()
        updateBadges()
    }

    override fun onResume() {
        super.onResume()
        updateBadges()
    }

    private fun startOrUpdateOverlayService() {
        val serviceIntent = Intent(this, NotchOverlayService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
    }

    private fun notifyOverlayRefresh() {
        if (Settings.canDrawOverlays(this)) {
            val intent = Intent(this, NotchOverlayService::class.java).apply {
                action = NotchOverlayService.ACTION_APPLY_SETTINGS
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        }
    }

    private fun createPresetButton(label: String, width: Int, yPos: Int, xPos: Int): TextView {
        return TextView(this).apply {
            text = label
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(10), dp(8), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#242428"))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor("#38383D"))
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(4), 0, dp(4), 0)
            }
            setOnClickListener {
                prefs.edit()
                    .putInt("notch_width", width)
                    .putInt("notch_y", yPos)
                    .putInt("notch_x", xPos)
                    .apply()

                widthSeekBar.progress = width - 120
                ySeekBar.progress = yPos
                xSeekBar.progress = xPos + 80
                notifyOverlayRefresh()
                Toast.makeText(this@MainActivity, "Applied $label Preset", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun createStyleChip(label: String, styleKey: String): TextView {
        return TextView(this).apply {
            text = label
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(11), dp(8), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(4), 0, dp(4), 0)
            }
            setOnClickListener {
                val editor = prefs.edit().putString("notch_style", styleKey)
                if (styleKey == "iphone_notch") {
                    editor.putInt("notch_y", 0)
                    ySeekBar.progress = 0
                }
                editor.apply()
                refreshStyleChips()
                notifyOverlayRefresh()
            }
        }
    }

    private fun refreshStyleChips() {
        val selected = prefs.getString("notch_style", "iphone_notch") ?: "iphone_notch"
        val map = listOf(
            styleIphoneNotchBtn to "iphone_notch",
            styleClassicBtn to "classic",
            styleSplitBtn to "split",
            styleCapsuleBtn to "capsule"
        )
        for ((btn, key) in map) {
            val isSelected = selected == key
            btn.background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (isSelected) Color.parseColor("#0A84FF") else Color.parseColor("#2C2C2E"))
            }
            btn.setTextColor(if (isSelected) Color.WHITE else Color.parseColor("#AEAEB2"))
        }
    }

    private fun createWeatherTestChip(label: String, modeKey: String): TextView {
        return TextView(this).apply {
            text = label
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(10), dp(6), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(3), 0, dp(3), 0)
            }
            setOnClickListener {
                prefs.edit().putString("weather_override", modeKey).apply()
                refreshWeatherChips()
                if (Settings.canDrawOverlays(this@MainActivity)) {
                    val intent = Intent(this@MainActivity, NotchOverlayService::class.java).apply {
                        action = NotchOverlayService.ACTION_SET_WEATHER_MODE
                        putExtra("mode", modeKey)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startForegroundService(intent)
                    } else {
                        startService(intent)
                    }
                }
            }
        }
    }

    private fun refreshWeatherChips() {
        val selected = prefs.getString("weather_override", "auto") ?: "auto"
        for ((key, btn) in weatherChipViews) {
            val isSelected = selected == key
            btn.background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(if (isSelected) Color.parseColor("#30D158") else Color.parseColor("#242428"))
            }
            btn.setTextColor(if (isSelected) Color.BLACK else Color.parseColor("#E5E5EA"))
        }
    }

    private fun createIosCard(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#141416"))
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), Color.parseColor("#262629"))
            }
        }
    }

    private fun createSectionTitle(textStr: String): TextView {
        return TextView(this).apply {
            text = textStr
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.08f
            setTextColor(Color.parseColor("#8E8E93"))
        }
    }

    private fun createIosButton(label: String, bgHex: String, textColor: Int): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(textColor)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(14).toFloat()
            }
        }
    }

    private fun createSpacer(heightDp: Int): View {
        return View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(heightDp)
            )
        }
    }

    private fun updateBadges() {
        val hasOverlay = Settings.canDrawOverlays(this)
        overlayBadge.text = if (hasOverlay) {
            "Overlay Permission: Active"
        } else {
            "Overlay Permission: Required"
        }
        overlayBadge.setTextColor(
            if (hasOverlay) Color.parseColor("#30D158") else Color.parseColor("#FF9F0A")
        )

        val hasLocation = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        locationBadge.text = if (hasLocation) {
            "Weather Location: GPS Active"
        } else {
            "Weather Location: Default City (Grant Location for Local)"
        }
        locationBadge.setTextColor(
            if (hasLocation) Color.parseColor("#64D2FF") else Color.parseColor("#8E8E93")
        )
    }

    private fun requestRuntimePermissions() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                needed.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), 202)
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }
}
