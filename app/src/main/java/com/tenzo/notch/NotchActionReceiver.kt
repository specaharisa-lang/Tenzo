package com.tenzo.notch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

// Handles the "Open notch" button of the notch notification. It is declared in the manifest, so the click still
// reaches the app when the system has stopped the notch service. In that case the service is started again.
class NotchActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val appContext = context ?: return
        if (intent?.action != ACTION_OPEN_NOTCH) return
        try {
            val serviceIntent = Intent(appContext, NotchOverlayService::class.java)
                .putExtra(NotchOverlayService.EXTRA_EXPAND_NOTCH, true)
            if (NotchOverlayService.isRunning) {
                appContext.startService(serviceIntent)
            } else {
                ContextCompat.startForegroundService(appContext, serviceIntent)
            }
        } catch (ignored: Exception) {
        }
    }

    companion object {
        const val ACTION_OPEN_NOTCH = "com.tenzo.notch.OPEN_NOTCH_FROM_NOTIFICATION"
    }
}
