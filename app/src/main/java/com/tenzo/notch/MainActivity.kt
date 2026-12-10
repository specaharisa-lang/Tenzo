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
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private val overlayPermissionReqCode = 4001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)

        val rootScrollView = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#000000"))
            isFillViewport = true
        }

        val mainLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 64, 36, 84)
        }
        rootScrollView.addView(mainLayout)
        setContentView(rootScrollView)

        val titleView = TextView(this).apply {
            text = "Tenzo"
            textSize = 28f
            setTextColor(Color.WHITE)
            paint.isFakeBoldText = true
            setPadding(4, 0, 0, 4)
        }
        mainLayout.addView(titleView)

        val subtitleView = TextView(this).apply {
            text = "iOS Live Activity • Notch Designs • Volumetric Weather"
            textSize = 13f
            setTextColor(Color.parseColor("#8E8E93"))
            setPadding(4, 0, 0, 28)
        }
        mainLayout.addView(subtitleView)

        // iOS Grouped Card 1: Overlay & Live Activity Toggle
        val overlayCard = createIosCard()
        val switchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val switchTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
        }
        val switchLabel = TextView(this).apply {
            text = "Notch & Live Activity"
            textSize = 16f
            setTextColor(Color.WHITE)
            paint.isFakeBoldText = true
        }
        val switchHint = TextView(this).apply {
            text = "Show live weather & island overlay on screen"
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
        overlayCard.addView(switchRow)
        mainLayout.addView(overlayCard)

        // iOS Grouped Card 2: Hardware Cutout Presets & Notch Designs
        mainLayout.addView(createSectionHeader("NOTCH DESIGN & DEVICE PRESET"))
        val designCard = createIosCard()

        val presetLabel = TextView(this).apply {
            text = "Device Cutout Preset"
            textSize = 13f
            setTextColor(Color.parseColor("#8E8E93"))
            setPadding(0, 0, 0, 8)
        }
        designCard.addView(presetLabel)

        val presets = arrayOf(
            "Custom Manual Tuned",
            "Samsung S21/S22/S23 Ultra",
            "Samsung S24/S25 Ultra",
            "Samsung S26/S27 Ultra Punch",
            "Google Pixel 6/7/8 Pro",
            "Google Pixel 9/10 Dynamic"
        )

        var widthSeek: SeekBar? = null
        var heightSeek: SeekBar? = null
        var widthValueText: TextView? = null
        var heightValueText: TextView? = null

        val presetSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, presets)
            background = createPillDrawable("#2C2C2E", 20f)
            setPadding(20, 18, 20, 18)
            setSelection(prefs.getInt("preset_index", 0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    prefs.edit().putInt("preset_index", position).apply()
                    val presetDims = when (position) {
                        1 -> Pair(220, 44)
                        2 -> Pair(200, 42)
                        3 -> Pair(180, 40)
                        4 -> Pair(210, 44)
                        5 -> Pair(260, 56)
                        else -> null
                    }
                    if (presetDims != null) {
                        prefs.edit()
                            .putInt("notch_width", presetDims.first)
                            .putInt("notch_height", presetDims.second)
                            .apply()
                        widthSeek?.progress = (presetDims.first - 120).coerceIn(0, 780)
                        heightSeek?.progress = (presetDims.second - 40).coerceIn(0, 220)
                        widthValueText?.text = "${presetDims.first} dp"
                        heightValueText?.text = "${presetDims.second} dp"
                        broadcastUpdate()
                    }
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        designCard.addView(presetSpinner)

        val styleLabel = TextView(this).apply {
            text = "Notch Style"
            textSize = 13f
            setTextColor(Color.parseColor("#8E8E93"))
            setPadding(0, 20, 0, 8)
        }
        designCard.addView(styleLabel)

        val styles = arrayOf("Dynamic Island", "iPhone Classic Notch", "Punch Hole Minimal", "Liquid Horizon")
        val styleRadios = RadioGroup(this).apply { orientation = LinearLayout.VERTICAL }
        styles.forEachIndexed { index, name ->
            val rb = RadioButton(this).apply {
                text = name
                textSize = 15f
                setTextColor(Color.WHITE)
                id = 1000 + index
                setPadding(12, 12, 12, 12)
                isChecked = (index == prefs.getInt("notch_style", 0))
            }
            styleRadios.addView(rb)
        }
        styleRadios.setOnCheckedChangeListener { _, checkedId ->
            val styleIdx = checkedId - 1000
            prefs.edit().putInt("notch_style", styleIdx).apply()
            broadcastUpdate()
        }
        designCard.addView(styleRadios)
        mainLayout.addView(designCard)

        // iOS Grouped Card 3: Size Calibration
        mainLayout.addView(createSectionHeader("DIMENSIONS"))
        val dimCard = createIosCard()

        val initW = prefs.getInt("notch_width", 380)
        val wPair = createIosSliderRow("Width", 120, 900, initW) { value ->
            prefs.edit().putInt("notch_width", value).putInt("preset_index", 0).apply()
            broadcastUpdate()
        }
        widthValueText = wPair.first
        widthSeek = wPair.second
        dimCard.addView(wPair.third)

        val initH = prefs.getInt("notch_height", 86)
        val hPair = createIosSliderRow("Height", 40, 260, initH) { value ->
            prefs.edit().putInt("notch_height", value).putInt("preset_index", 0).apply()
            broadcastUpdate()
        }
        heightValueText = hPair.first
        heightSeek = hPair.second
        dimCard.addView(hPair.third)

        mainLayout.addView(dimCard)

        // iOS Grouped Card 4: Weather Simulator
        mainLayout.addView(createSectionHeader("WEATHER LIVE ACTIVITY SIMULATOR"))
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
                    Toast.makeText(this@MainActivity, "Notch Weather: $weatherType", Toast.LENGTH_SHORT).show()
                }
            }
            val params = GridLayout.LayoutParams().apply {
                width = 0
                height = LinearLayout.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(8, 8, 8, 8)
            }
            weatherGrid.addView(btn, params)
        }
        weatherCard.addView(weatherGrid)
        mainLayout.addView(weatherCard)
    }

    private fun createSectionHeader(title: String): TextView {
        return TextView(this).apply {
            text = title
            textSize = 12f
            setTextColor(Color.parseColor("#8E8E93"))
            paint.isFakeBoldText = true
            setPadding(8, 24, 0, 10)
        }
    }

    private fun createIosCard(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = createPillDrawable("#1C1C1E", 28f)
            setPadding(28, 24, 28, 24)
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
            setPadding(0, 8, 0, 12)
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val lbl = TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 15f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
        }
        val valLbl = TextView(this).apply {
            text = "$initial dp"
            setTextColor(Color.parseColor("#0A84FF"))
            textSize = 14f
        }
        topRow.addView(lbl)
        topRow.addView(valLbl)

        val seekBar = SeekBar(this).apply {
            this.max = max - min
            progress = (initial - min).coerceIn(0, max - min)
            setPadding(0, 14, 0, 0)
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
