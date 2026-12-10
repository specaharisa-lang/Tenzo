package com.tenzo.notch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.transition.TransitionManager
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat

class NotchOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var notchContainer: LinearLayout
    private lateinit var notchPill: LinearLayout
    private lateinit var titleLabel: TextView
    private lateinit var subLabel: TextView
    private var isExpanded = false

    override fun onCreate() {
        super.onCreate()
        startForegroundNotification()
        setupNotchOverlay()
    }

    private fun startForegroundNotification() {
        val channelId = "tenzo_notch_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Tenzo Dynamic Notch",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Tenzo Notch Active")
            .setContentText("Dynamic Notch is running")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .build()

        startForeground(1, notification)
    }

    private fun setupNotchOverlay() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        notchContainer = LinearLayout(this).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }

        val pillBackground = GradientDrawable().apply {
            setColor(Color.BLACK)
            cornerRadius = dp(24).toFloat()
            setStroke(dp(1), Color.parseColor("#27272A"))
        }

        notchPill = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = pillBackground
            setPadding(dp(16), dp(6), dp(16), dp(6))
        }

        titleLabel = TextView(this).apply {
            text = "Tenzo"
            setTextColor(Color.WHITE)
            textSize = 12f
            gravity = Gravity.CENTER
        }

        subLabel = TextView(this).apply {
            text = "Dynamic Notch Ready • Tap to collapse"
            setTextColor(Color.parseColor("#A1A1AA"))
            textSize = 11f
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(0, dp(4), 0, 0)
        }

        notchPill.addView(titleLabel)
        notchPill.addView(subLabel)
        notchContainer.addView(notchPill)

        updatePillSize(expanded = false)

        notchPill.setOnClickListener {
            TransitionManager.beginDelayedTransition(notchContainer)
            isExpanded = !isExpanded
            updatePillSize(isExpanded)
        }

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 0
        }

        windowManager.addView(notchContainer, params)
    }

    private fun updatePillSize(expanded: Boolean) {
        val lp = notchPill.layoutParams
        if (expanded) {
            lp.width = dp(280)
            lp.height = dp(76)
            subLabel.visibility = View.VISIBLE
        } else {
            lp.width = dp(126)
            lp.height = dp(32)
            subLabel.visibility = View.GONE
        }
        notchPill.layoutParams = lp
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::notchContainer.isInitialized) {
            windowManager.removeView(notchContainer)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
