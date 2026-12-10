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
    private lateinit var styleSplitBtn: TextView
    private lateinit var styleCapsuleBtn: TextView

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
            setPadding(dp(20), dp(28), dp(20), dp(36))
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(20))
        }

        val titleText = TextView(this).apply {
            text = "Tenzo"
            textSize = 32f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }

        val subtitleText = TextView(this).apply {
            text = "Dynamic Island & Weather Live Activity • Build 2"
            textSize = 13f
            setTextColor(Color.parseColor("#8E8E93"))
            setPadding(0, dp(4), 0, 0)
        }

        headerRow.addView(titleText)
        headerRow.addView(subtitleText)
        root.addView(headerRow)

        // Card 1: Permissions & Island Power
        val powerCard = createIosCard()
        powerCard.addView(createSectionTitle("DYNAMIC ISLAND CONTROL"))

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

        val startBtn = createIosButton("Start Dynamic Island", "#0A84FF", Color.WHITE).apply {
            setOnClickListener {
                if (Settings.canDrawOverlays(this@MainActivity)) {
                    startOrUpdateOverlayService()
                    Toast.makeText(this@MainActivity, "Dynamic Island Started", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(
                        this@MainActivity,
                        "Please grant Overlay Permission first",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        val stopBtn = createIosButton("Stop Dynamic Island", "#2C2C2E", Color.parseColor("#FF453A")).apply {
            setOnClickListener {
                stopService(Intent(this@MainActivity, NotchOverlayService::class.java))
                Toast.makeText(this@MainActivity, "Dynamic Island Stopped", Toast.LENGTH_SHORT).show()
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

        // Card 2: iPhone Notch Design Styles
        val styleCard = createIosCard()
        styleCard.addView(createSectionTitle("IPHONE NOTCH DESIGN STYLE"))

        val styleDesc = TextView(this).apply {
            text = "Choose how the Dynamic Island sits around your front camera"
            textSize = 12f
            setTextColor(Color.parseColor("#8E8E93"))
            setPadding(0, dp(4), 0, dp(12))
        }
        styleCard.addView(styleDesc)

        val styleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            weightSum = 3f
        }

        styleClassicBtn = createStyleChip("Dynamic Pill", "classic")
        styleSplitBtn = createStyleChip("Split Island", "split")
        styleCapsuleBtn = createStyleChip("Mini Capsule", "capsule")

        styleRow.addView(styleClassicBtn)
        styleRow.addView(styleSplitBtn)
        styleRow.addView(styleCapsuleBtn)
        styleCard.addView(styleRow)
        root.addView(styleCard)
        root.addView(createSpacer(16))

        // Card 3: iOS Weather Live Activity Settings
        val weatherCard = createIosCard()
        weatherCard.addView(createSectionTitle("IOS WEATHER LIVE ACTIVITY"))

        val weatherSwitchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }

        val weatherLabel = TextView(this).apply {
            text = "Show Live Weather in Notch"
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

        val unitSwitchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(12))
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

        val refreshWeatherBtn = createIosButton("Sync Live Weather Now", "#1C1C1E", Color.parseColor("#30D158")).apply {
            setOnClickListener {
                val intent = Intent(this@MainActivity, NotchOverlayService::class.java).apply {
                    action = NotchOverlayService.ACTION_REFRESH_WEATHER
                }
                if (Settings.canDrawOverlays(this@MainActivity)) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startForegroundService(intent)
                    } else {
                        startService(intent)
                    }
                    Toast.makeText(this@MainActivity, "Syncing iOS Weather Live Activity...", Toast.LENGTH_SHORT).show()
                }
            }
        }
        weatherCard.addView(refreshWeatherBtn)
        root.addView(weatherCard)
        root.addView(createSpacer(16))

        // Card 4: Camera Cutout Alignment (S21-S27 Ultra, Pixel, Vivo, Infinix)
        val alignCard = createIosCard()
        alignCard.addView(createSectionTitle("CAMERA CUTOUT ALIGNMENT"))

        alignCard.addView(
            createSliderControl(
                title = "Notch Width",
                key = "notch_width",
                defaultVal = 176,
                minVal = 120,
                maxVal = 260
            )
        )

        alignCard.addView(
            createSliderControl(
                title = "Vertical Position (Top Margin)",
                key = "notch_y",
                defaultVal = 8,
                minVal = 0,
                maxVal = 60
            )
        )

        alignCard.addView(
            createSliderControl(
                title = "Horizontal Offset (Left / Right)",
                key = "notch_x",
                defaultVal = 0,
                minVal = -80,
                maxVal = 80
            )
        )

        root.addView(alignCard)

        scrollView.addView(root)
        setContentView(scrollView)

        refreshStyleChips()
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

    private fun createStyleChip(label: String, styleKey: String): TextView {
        return TextView(this).apply {
            text = label
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(10), dp(8), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(4), 0, dp(4), 0)
            }
            setOnClickListener {
                prefs.edit().putString("notch_style", styleKey).apply()
                refreshStyleChips()
                notifyOverlayRefresh()
            }
        }
    }

    private fun refreshStyleChips() {
        val selected = prefs.getString("notch_style", "classic") ?: "classic"
        val map = listOf(
            styleClassicBtn to "classic",
            styleSplitBtn to "split",
            styleCapsuleBtn to "capsule"
        )
        for ((btn, key) in map) {
            val isSelected = selected == key
            val bg = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (isSelected) Color.parseColor("#0A84FF") else Color.parseColor("#2C2C2E"))
            }
            btn.background = bg
            btn.setTextColor(if (isSelected) Color.WHITE else Color.parseColor("#AEAEB2"))
        }
    }

    private fun createSliderControl(
        title: String,
        key: String,
        defaultVal: Int,
        minVal: Int,
        maxVal: Int
    ): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(6))
        }

        val currentVal = prefs.getInt(key, defaultVal)
        val label = TextView(this).apply {
            text = "$title: $currentVal"
            textSize = 13f
            setTextColor(Color.parseColor("#E5E5EA"))
        }

        val seekBar = SeekBar(this).apply {
            max = maxVal - minVal
            progress = currentVal - minVal
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val value = minVal + progress
                    label.text = "$title: $value"
                    prefs.edit().putInt(key, value).apply()
                    notifyOverlayRefresh()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        box.addView(label)
        box.addView(seekBar)
        return box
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
