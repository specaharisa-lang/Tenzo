package com.tenzo.notch

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestNotificationPermissionIfNeeded()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0D0D12"))
            setPadding(64, 64, 64, 64)
        }

        val titleText = TextView(this).apply {
            text = "Tenzo"
            textSize = 34f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }

        val subtitleText = TextView(this).apply {
            text = "Dynamic Notch • Build 1"
            textSize = 14f
            setTextColor(Color.parseColor("#9E9EA7"))
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 48)
        }

        statusText = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.parseColor("#4ADE80"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 48)
        }

        val permBtn = Button(this).apply {
            text = "1. Grant Overlay Permission"
            setOnClickListener {
                if (!Settings.canDrawOverlays(applicationContext)) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                } else {
                    Toast.makeText(
                        applicationContext,
                        "Overlay permission already granted!",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        val startBtn = Button(this).apply {
            text = "2. Start Dynamic Notch"
            setOnClickListener {
                if (Settings.canDrawOverlays(applicationContext)) {
                    val serviceIntent = Intent(applicationContext, NotchOverlayService::class.java)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startForegroundService(serviceIntent)
                    } else {
                        startService(serviceIntent)
                    }
                    updateStatus()
                } else {
                    Toast.makeText(
                        applicationContext,
                        "Pehle Overlay Permission on karein!",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        val stopBtn = Button(this).apply {
            text = "3. Stop Dynamic Notch"
            setOnClickListener {
                stopService(Intent(applicationContext, NotchOverlayService::class.java))
                updateStatus()
            }
        }

        root.addView(titleText)
        root.addView(subtitleText)
        root.addView(statusText)
        root.addView(permBtn)
        root.addView(startBtn)
        root.addView(stopBtn)

        setContentView(root)
        updateStatus()
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    private fun updateStatus() {
        val hasOverlay = Settings.canDrawOverlays(applicationContext)
        statusText.text = if (hasOverlay) {
            "Overlay Permission: READY"
        } else {
            "Overlay Permission: REQUIRED"
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val permission = Manifest.permission.POST_NOTIFICATIONS
            if (ContextCompat.checkSelfPermission(this, permission)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(permission), 101)
            }
        }
    }
}
