package com.tenzo.notch

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.util.Calendar
import java.util.Locale

// Forecast events for the open notch: rain, snow or a thunderstorm that is expected in the next hours.
// Each event shows once as a banner in the expanded notch. A tap on the banner moves the event to the Alerts tab,
// where it stays. The events come from the hourly forecast the notch already fetches, so no extra network call is needed.
object WeatherPeriodSummary {

    private const val PREFS_NAME = "tenzo_notch_prefs"
    private const val SEEN_KEY = "forecast_seen_keys"
    private const val MAX_SEEN_KEYS = 60
    private const val LOOK_AHEAD_HOURS = 12

    class ForecastEvent(val key: String, val title: String, val detail: String)

    private val pillRect = RectF()
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    private var seenLoaded = false
    private val seenKeys = LinkedHashSet<String>()
    private var bannerActive = false
    private var bannerKey = ""

    // The events are worked out again only when the forecast list or the hour changes, not on every frame.
    private var cachedSlots: List<HourlySlot>? = null
    private var cachedHour = -1
    private var cachedEvents: List<ForecastEvent> = emptyList()

    private fun loadSeen(context: Context) {
        if (seenLoaded) return
        seenLoaded = true
        val raw = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(SEEN_KEY, "") ?: ""
        raw.split("|").filter { it.isNotBlank() }.forEach { seenKeys.add(it) }
    }

    private fun saveSeen(context: Context) {
        val joined = seenKeys.toList().takeLast(MAX_SEEN_KEYS).joinToString("|")
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(SEEN_KEY, joined)
            .apply()
    }

    // A wet hour: a high chance of rain, or a storm or snow with a fair chance.
    private fun isWetSlot(slot: HourlySlot): Boolean {
        val condition = slot.condition.lowercase(Locale.US)
        val special = condition.contains("thunder") || condition.contains("snow")
        return slot.precipProb >= 40 || (special && slot.precipProb >= 30)
    }

    private fun eventType(slot: HourlySlot): String {
        val condition = slot.condition.lowercase(Locale.US)
        return when {
            condition.contains("thunder") -> "thunder"
            condition.contains("snow") -> "snow"
            else -> "rain"
        }
    }

    private fun buildEvents(slots: List<HourlySlot>): List<ForecastEvent> {
        val events = ArrayList<ForecastEvent>()
        val limit = minOf(slots.size, LOOK_AHEAD_HOURS + 1)
        var previousWet = false
        for (i in 0 until limit) {
            val slot = slots[i]
            val wet = isWetSlot(slot)
            if (wet && !previousWet) {
                // The run of wet hours that starts here: its highest chance is the one that is shown.
                var peak = slot.precipProb
                var j = i + 1
                while (j < limit && isWetSlot(slots[j])) {
                    peak = maxOf(peak, slots[j].precipProb)
                    j++
                }
                val type = eventType(slot)
                val at = Calendar.getInstance()
                at.add(Calendar.HOUR_OF_DAY, i)
                val day = String.format(
                    Locale.US,
                    "%04d%02d%02d",
                    at.get(Calendar.YEAR),
                    at.get(Calendar.MONTH) + 1,
                    at.get(Calendar.DAY_OF_MONTH)
                )
                // A run that is already going on is shown once a day. A later run is keyed by its start, in blocks of three hours.
                val key = if (i == 0) "$type-now-$day" else "$type-$day-${at.get(Calendar.HOUR_OF_DAY) / 3}"
                val name = when (type) {
                    "thunder" -> "Thunderstorm"
                    "snow" -> "Snow"
                    else -> "Rain"
                }
                val title = when (i) {
                    0 -> "$name expected now"
                    1 -> "$name expected in 1 hour"
                    else -> "$name expected in $i hours"
                }
                val detail = "Chance up to $peak% • " + (if (i == 0) "now" else "from ${slot.hourLabel}")
                events.add(ForecastEvent(key, title, detail))
                if (events.size == 3) break
            }
            previousWet = wet
        }
        return events
    }

    private fun eventsFor(slots: List<HourlySlot>): List<ForecastEvent> {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (slots !== cachedSlots || hour != cachedHour) {
            cachedEvents = buildEvents(slots)
            cachedSlots = slots
            cachedHour = hour
        }
        return cachedEvents
    }

    // The first event that the person has not seen yet, if there is one.
    private fun pendingEvent(slots: List<HourlySlot>): ForecastEvent? {
        return eventsFor(slots).firstOrNull { it.key !in seenKeys }
    }

    // Whether the banner should be shown now: an event is coming and the person has not tapped it yet.
    fun hasBanner(context: Context, slots: List<HourlySlot>): Boolean {
        if (slots.isEmpty()) return false
        loadSeen(context)
        return pendingEvent(slots) != null
    }

    fun clearBanner() {
        bannerActive = false
    }

    // Draws the banner as a rounded pill, from left to right, at the given top and height (in pixels).
    fun draw(
        context: Context,
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        height: Float,
        slots: List<HourlySlot>,
        d: Float
    ) {
        loadSeen(context)
        val event = pendingEvent(slots)
        if (event == null || height <= 0f || right <= left) {
            bannerActive = false
            return
        }
        bannerActive = true
        bannerKey = event.key
        pillRect.set(left, top, right, top + height)
        pillPaint.color = Color.argb(88, 10, 132, 255)
        canvas.drawRoundRect(pillRect, height / 2f, height / 2f, pillPaint)
        textPaint.color = Color.WHITE
        textPaint.textSize = 9f * d
        val maxWidth = pillRect.width() - 14f * d
        val measured = textPaint.measureText(event.title)
        if (measured > maxWidth && measured > 0f) {
            textPaint.textSize = textPaint.textSize * maxWidth / measured
        }
        canvas.drawText(event.title, pillRect.centerX(), pillRect.centerY() + textPaint.textSize * 0.36f, textPaint)
    }

    // True when a touch lands on the banner that is on screen now.
    fun hitBanner(x: Float, y: Float): Boolean = bannerActive && pillRect.contains(x, y)

    // The banner's event is marked as seen. It stays in the Alerts tab from now on.
    fun dismissBanner(context: Context) {
        if (!bannerActive) return
        seenKeys.add(bannerKey)
        saveSeen(context)
        bannerActive = false
    }

    // Every forecast event of the next hours, for the Alerts tab.
    fun forecastAlerts(context: Context, slots: List<HourlySlot>): List<WeatherAlertItem> {
        loadSeen(context)
        return eventsFor(slots).map {
            WeatherAlertItem(
                code = "forecast",
                title = it.title,
                detail = it.detail,
                severityColor = Color.parseColor("#64D2FF")
            )
        }
    }
}
