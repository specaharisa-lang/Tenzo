package com.tenzo.notch

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.Button
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private val overlayPermissionReqCode = 4001

    private lateinit var widthSeek: SeekBar
    private lateinit var heightSeek: SeekBar
    private lateinit var topMarginSeek: SeekBar
    private lateinit var offsetXSeek: SeekBar

    private lateinit var widthValText: TextView
    private lateinit var heightValText: TextView
    private lateinit var topMarginValText: TextView
    private lateinit var offsetXValText: TextView

    private val styleButtons = ArrayList<TextView>()
    private val presetButtons = ArrayList<TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)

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
            text = "TENZO OS • BUILD 4"
            textSize = 11f
            setTextColor(Color.parseColor("#0A84FF"))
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
            text = "Calibrate camera cutout, notch style & live weather"
            textSize = 13f
            setTextColor(Color.parseColor("#8E8E93"))
            setPadding(4, 0, 0, 26)
        }
        mainLayout.addView(subtitleView)

        // Card 1: Master Switch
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
            text = "Tap notch on screen anytime to expand"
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
        mainLayout.addView(masterCard)

        // Card 2: iOS Notch Styles (2x2 Custom Pill Grid)
        mainLayout.addView(createSectionHeader("NOTCH STYLE"))
        val styleCard = createIosCard()
        val styleGrid = GridLayout(this).apply { columnCount = 2 }
        val styles = arrayOf("Dynamic Island", "iPhone Notch", "Split Island", "Mini Capsule")
        val savedStyle = prefs.getInt("notch_style", 0)

        styles.forEachIndexed { index, label ->
            val chip = TextView(this).apply {
                text = label
                textSize = 13.5f
                gravity = Gravity.CENTER
                setPadding(16, 26, 16, 26)
                paint.isFakeBoldText = true
                setOnClickListener {
                    prefs.edit().putInt("notch_style", index).apply()
                    updateChipSelection(styleButtons, index)
                    if (index == 1) {
                        // iPhone Classic Notch attaches to top edge
                        prefs.edit().putInt("notch_top_margin", 0).apply()
                        topMarginSeek.progress = 0
                        topMarginValText.text = "0 dp"
                    } else if (prefs.getInt("notch_top_margin", 10) == 0) {
                        prefs.edit().putInt("notch_top_margin", 10).apply()
                        topMarginSeek.progress = 10
                        topMarginValText.text = "10 dp"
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

        // Card 3: Phone Cutout Presets (Custom iOS Chips)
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
                        0 -> intArrayOf(190, 36, 9, 0)   // S21-S23 Ultra punch-hole aligned
                        1 -> intArrayOf(180, 34, 10, 0)  // S24-S27 Ultra smaller punch-hole
                        2 -> intArrayOf(185, 38, 12, 0)  // Pixel Pro lower camera ring
                        else -> intArrayOf(210, 38, 10, 0)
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

        // Card 4: Precision Alignment Sliders (Width, Height, Top Margin, Horizontal Offset)
        mainLayout.addView(createSectionHeader("CAMERA ALIGNMENT & SIZE"))
        val dimCard = createIosCard()

        val initW = prefs.getInt("notch_width", 190)
        val wRow = createIosSliderRow("Width", 110, 340, initW) { v ->
            prefs.edit().putInt("notch_width", v).apply()
            broadcastUpdate()
        }
        widthValText = wRow.first
        widthSeek = wRow.second
        dimCard.addView(wRow.third)

        val initH = prefs.getInt("notch_height", 36)
        val hRow = createIosSliderRow("Height", 24, 72, initH) { v ->
            prefs.edit().putInt("notch_height", v).apply()
            broadcastUpdate()
        }
        heightValText = hRow.first
        heightSeek = hRow.second
        dimCard.addView(hRow.third)

        val initTop = prefs.getInt("notch_top_margin", 9)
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

        // Card 5: Weather Live Activity Simulator
        mainLayout.addView(createSectionHeader("WEATHER EFFECTS"))
        val weatherCard = createIosCard()
        val weatherGrid = GridLayout(this).apply {
            columnCount = 3
            alignmentMode = GridLayout.ALIGN_BOUNDS
        }
        val weathers = arrayOf("Clear", "Clouds", "Rain", "Thunder", "Snow", "Fog", "Drizzle", "Hail", "Windy", "Dust", "Smoke", "Haze")
        weathers.forEach { weatherType ->
            val btn = Button(this).apply {
                text = weatherType
                textSize = 12f
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = createPillDrawable("#2C2C2E", 18f)
                setOnClickListener {
                    prefs.edit().putString("forced_weather", weatherType.lowercase()).apply()
                    broadcastUpdate()
                    Toast.makeText(this@MainActivity, "Weather: $weatherType", Toast.LENGTH_SHORT).show()
                }
            }
            val params = GridLayout.LayoutParams().apply {
                width = 0
                height = LinearLayout.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(7, 7, 7, 7)
            }
            weatherGrid.addView(btn, params)
        }
        weatherCard.addView(weatherGrid)
        mainLayout.addView(weatherCard)
    }

    private fun applyCalibration(
        prefs: android.content.SharedPreferences,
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

        widthSeek.progress = (w - 110).coerceIn(0, 230)
        heightSeek.progress = (h - 24).coerceIn(0, 48)
        topMarginSeek.progress = top.coerceIn(0, 50)
        offsetXSeek.progress = (offX + 60).coerceIn(0, 120)

        widthValText.text = "$w dp"
        heightValText.text = "$h dp"
        topMarginValText.text = "$top dp"
        offsetXValText.text = "$offX dp"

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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivityForResult(intent, overlayPermissionReqCode)
        }
    }

    private fun startNotchService() {
        val intent = Intent(this, NotchOverlayService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun stopNotchService() {
        stopService(Intent(this, NotchOverlayService::class.java))
    }

    private fun broadcastUpdate() {
        sendBroadcast(Intent("com.tenzo.notch.UPDATE_CONFIG").setPackage(packageName))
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
                animateToggle()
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
