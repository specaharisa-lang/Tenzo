package com.tenzo.notch

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.service.notification.StatusBarNotification
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/**
 * One ongoing notification from another app that the notch shows as a live item:
 * a delivery or ride progress bar, a countdown timer, or a stopwatch.
 */
data class LiveActivityItem(
    val key: String,
    val pkg: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val shortText: String,
    val progress: Int,
    val progressMax: Int,
    val hasTimer: Boolean,
    val timerCountDown: Boolean,
    val timerBase: Long,
    val postedAt: Long
) {
    val hasProgress: Boolean
        get() = progressMax > 0

    fun headline(): String = if (title.isNotBlank()) title else appLabel
}

/**
 * Shared store of live items. The notification listener fills it, the notch view draws it,
 * and the foreground notification uses it for the lock-screen summary.
 */
object NotchLiveHub {
    const val PREF_ENABLED = "live_items_enabled"
    private const val PREF_FILE = "tenzo_notch_prefs"
    private const val ICON_SIZE_PX = 96

    private val items = LinkedHashMap<String, LiveActivityItem>()
    private val iconCache = HashMap<String, Bitmap?>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    /** Hit boxes of the rows on the expanded Live page, each paired with its app package. */
    val rowRects = ArrayList<Pair<RectF, String>>()

    /** Mirrors the settings switch. When false, snapshot() returns nothing. */
    @Volatile
    var enabled: Boolean = true

    fun isEnabledInPrefs(context: Context): Boolean {
        return context.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)
            .getBoolean(PREF_ENABLED, true)
    }

    fun addListener(listener: () -> Unit) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    @Synchronized
    fun snapshot(): List<LiveActivityItem> {
        if (!enabled) return emptyList()
        return items.values.sortedBy { it.postedAt }
    }

    fun remove(key: String) {
        val removed = synchronized(this) { items.remove(key) != null }
        if (removed) notifyChanged()
    }

    /**
     * Looks at one posted or updated notification and keeps it only while it is a live item.
     * Returns true when the notification is a live item now.
     */
    fun capture(context: Context, sbn: StatusBarNotification?): Boolean {
        val statusItem = sbn ?: return false
        enabled = isEnabledInPrefs(context)
        if (statusItem.packageName == context.packageName) return false

        val notification = statusItem.notification ?: return false
        val extras = notification.extras ?: return false
        val lowerPkg = statusItem.packageName.lowercase(Locale.US)
        val isCallApp = lowerPkg.contains("dialer") || lowerPkg.contains("incallui") ||
            lowerPkg.contains("telecom") || lowerPkg == "com.android.phone"
        val template = extras.getString("android.template") ?: ""
        val isMediaOrCall = template.contains("MediaStyle") || template.contains("CallStyle") || isCallApp
        val isOngoing = (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0
        val progressMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val progress = extras.getInt(Notification.EXTRA_PROGRESS, 0)
        val showTimer = extras.getBoolean("android.showChronometer", false)
        val countDown = extras.getBoolean("android.chronometerCountDown", false)
        val shortText = extras.getCharSequence("android.shortCriticalText")?.toString()?.trim() ?: ""

        val isLive = isOngoing && !isMediaOrCall && (progressMax > 0 || showTimer || shortText.isNotEmpty())
        if (!isLive) {
            remove(statusItem.key)
            return false
        }

        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim() ?: ""
        val appLabel = appLabelFor(context, statusItem.packageName)
        val base = if (notification.`when` > 0L) notification.`when` else statusItem.postTime

        val changed = synchronized(this) {
            val before = items[statusItem.key]
            val updated = LiveActivityItem(
                key = statusItem.key,
                pkg = statusItem.packageName,
                appLabel = appLabel,
                title = title,
                text = text,
                shortText = shortText,
                progress = progress,
                progressMax = progressMax,
                hasTimer = showTimer,
                timerCountDown = countDown,
                timerBase = base,
                postedAt = before?.postedAt ?: System.currentTimeMillis()
            )
            items[statusItem.key] = updated
            before != updated
        }
        if (changed) notifyChanged()
        return true
    }

    private fun appLabelFor(context: Context, pkg: String): String {
        return try {
            val info = context.packageManager.getApplicationInfo(pkg, 0)
            context.packageManager.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            pkg.substringAfterLast(".")
        }
    }

    /** The app's own icon as a small bitmap, cached per package. Null when the icon cannot be read. */
    fun iconFor(context: Context, pkg: String): Bitmap? {
        synchronized(iconCache) {
            if (iconCache.containsKey(pkg)) return iconCache[pkg]
        }
        val bitmap = try {
            val drawable = context.packageManager.getApplicationIcon(pkg)
            val out = Bitmap.createBitmap(ICON_SIZE_PX, ICON_SIZE_PX, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            drawable.setBounds(0, 0, ICON_SIZE_PX, ICON_SIZE_PX)
            drawable.draw(canvas)
            out
        } catch (_: Exception) {
            null
        }
        synchronized(iconCache) {
            iconCache[pkg] = bitmap
        }
        return bitmap
    }

    /** Time left on a countdown, or time run on a stopwatch, in milliseconds. */
    fun timerValueMs(item: LiveActivityItem, now: Long = System.currentTimeMillis()): Long {
        val value = if (item.timerCountDown) item.timerBase - now else now - item.timerBase
        return value.coerceAtLeast(0L)
    }

    fun formatClock(ms: Long): String {
        val total = (ms / 1000L).coerceAtLeast(0L)
        val hours = total / 3600L
        val minutes = (total % 3600L) / 60L
        val seconds = total % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun percentOf(item: LiveActivityItem): Int {
        if (item.progressMax <= 0) return 0
        val ratio = item.progress.toFloat() / item.progressMax.toFloat()
        return (ratio * 100f).toInt().coerceIn(0, 100)
    }

    /**
     * One line for the lock-screen summary. Timers show only that they run, because the
     * summary is not rebuilt every second.
     */
    fun summaryLine(): String {
        val list = snapshot()
        if (list.isEmpty()) return ""
        val first = list.first()
        val main = when {
            first.hasTimer -> first.headline() + (if (first.timerCountDown) " • timer running" else " • running")
            first.hasProgress -> first.headline() + " " + percentOf(first) + "%"
            else -> first.headline()
        }
        return if (list.size > 1) main + "  +" + (list.size - 1) + " more" else main
    }

    private fun notifyChanged() {
        for (listener in listeners) {
            try {
                listener.invoke()
            } catch (_: Exception) {
            }
        }
    }
}
