package com.tenzo.notch

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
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
            setBackgroundColor(Color.parseColor("#0F1115"))
            isFillViewport = true
        }

        val mainLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 60, 40, 80)
        }
        rootScrollView.addView(mainLayout)
        setContentView(rootScrollView)

        val titleView = TextView(this).apply {
            text = "TENZO BUILD 4"
            textSize = 24f
            setTextColor(Color.WHITE)
            paint.isFakeBoldText = true
            setPadding(0, 0, 0, 8)
        }
        mainLayout.addView(titleView)

        val subtitleView = TextView(this).apply {
            text = "Zero-Warning Pill Switch • Earpiece Grille • Volumetric Weather"
            textSize = 12f
            setTextColor(Color.parseColor("#8A8F9D"))
            setPadding(0, 0, 0, 36)
        }
        mainLayout.addView(subtitleView)

        val switchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 36)
        }
        val switchLabel = TextView(this).apply {
            text = "Enable Notch Overlay"
            textSize = 15f
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
        }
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
        switchRow.addView(switchLabel)
        switchRow.addView(overlayToggle)
        mainLayout.addView(switchRow)

        mainLayout.addView(createSectionHeader("HARDWARE CUTOUT PRESETS"))
        val presetSpinner = Spinner(this).apply {
            val presets = arrayOf(
                "Custom Manual Tuned",
                "Samsung S21/S22/S23 Ultra",
                "Samsung S24/S25 Ultra",
                "Samsung S26/S27 Ultra Punch",
                "Google Pixel 6/7/8 Pro",
                "Google Pixel 9/10 Dynamic"
            )
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, presets)
            setBackgroundColor(Color.parseColor("#1C1F26"))
            setPadding(24, 24, 24, 24)
        }
        mainLayout.addView(presetSpinner)

        mainLayout.addView(createSectionHeader("NOTCH GEOMETRY STYLE"))
        val styles = arrayOf("Dynamic Island", "iPhone Classic Notch", "Punch Hole Minimal", "Liquid Horizon")
        val styleRadios = RadioGroup(this).apply { orientation = LinearLayout.VERTICAL }
        styles.forEachIndexed { index, name ->
            val rb = RadioButton(this).apply {
                text = name
                setTextColor(Color.parseColor("#D5D8E0"))
                id = 1000 + index
                isChecked = (index == prefs.getInt("notch_style", 0))
            }
            styleRadios.addView(rb)
        }
        styleRadios.setOnCheckedChangeListener { _, checkedId ->
            val styleIdx = checkedId - 1000
            prefs.edit().putInt("notch_style", styleIdx).apply()
            broadcastUpdate()
        }
        mainLayout.addView(styleRadios)

        mainLayout.addView(createSectionHeader("DIMENSION CALIBRATION (WIDTH / HEIGHT)"))
        val widthSeek = createSlider("Width: ", 120, 900, prefs.getInt("notch_width", 380)) {
            prefs.edit().putInt("notch_width", it).apply()
            broadcastUpdate()
        }
        val heightSeek = createSlider("Height: ", 40, 260, prefs.getInt("notch_height", 86)) {
            prefs.edit().putInt("notch_height", it).apply()
            broadcastUpdate()
        }
        mainLayout.addView(widthSeek)
        mainLayout.addView(heightSeek)

        mainLayout.addView(createSectionHeader("VOLUMETRIC WEATHER SIMULATOR"))
        val weatherGrid = GridLayout(this).apply {
            columnCount = 3
            alignmentMode = GridLayout.ALIGN_BOUNDS
        }
        val weathers = arrayOf("Clear", "Clouds", "Rain", "Thunder", "Snow", "Fog", "Drizzle", "Hail", "Windy", "Dust", "Smoke", "Haze")
        weathers.forEach { weatherType ->
            val btn = Button(this).apply {
                text = weatherType
                textSize = 10.5f
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.parseColor("#262A34"))
                setOnClickListener {
                    prefs.edit().putString("forced_weather", weatherType.lowercase()).apply()
                    broadcastUpdate()
                    Toast.makeText(this@MainActivity, "Simulating: $weatherType", Toast.LENGTH_SHORT).show()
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
        mainLayout.addView(weatherGrid)
    }

    private fun createSectionHeader(title: String): TextView {
        return TextView(this).apply {
            text = title
            textSize = 11.5f
            setTextColor(Color.parseColor("#4B88FF"))
            paint.isFakeBoldText = true
            setPadding(0, 28, 0, 12)
        }
    }

    @SuppressLint("SetTextI18n")
    private fun createSlider(label: String, min: Int, max: Int, initial: Int, onProgress: (Int) -> Unit): LinearLayout {
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val lbl = TextView(this).apply {
            text = "$label $initial dp"
            setTextColor(Color.parseColor("#B0B4C3"))
            textSize = 12f
        }
        val seekBar = SeekBar(this).apply {
            this.max = max - min
            progress = initial - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val value = min + progress
                    lbl.text = "$label $value dp"
                    if (fromUser) onProgress(value)
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        container.addView(lbl)
        container.addView(seekBar)
        return container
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
