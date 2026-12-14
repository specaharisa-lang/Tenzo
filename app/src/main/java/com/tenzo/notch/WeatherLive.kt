package com.tenzo.notch

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

data class FavoriteWeatherLocation(
    val id: String,
    val name: String,
    val country: String,
    val admin1: String,
    val lat: Double,
    val lon: Double
) {
    fun displayLabel(): String {
        val region = admin1.trim()
        val ctry = country.trim()
        return when {
            region.isNotEmpty() && ctry.isNotEmpty() && !region.equals(ctry, ignoreCase = true) ->
                "$name, $region ($ctry)"
            ctry.isNotEmpty() -> "$name ($ctry)"
            else -> name
        }
    }
}

data class WeatherReading(
    val locationId: String,
    val cityName: String,
    val countryName: String,
    val tempC: Int,
    val conditionText: String,
    val windKmh: Int,
    val humidityPct: Int
)

object WeatherStore {
    const val PREF_ENABLED = "weather_mode_enabled"
    const val PREF_FAVORITES = "weather_favorite_locations"
    const val PREF_ACTIVE_ID = "weather_active_location_id"
    const val MAX_FAVORITES = 5

    val QUICK_CATALOG: List<FavoriteWeatherLocation> = listOf(
        FavoriteWeatherLocation("karachi_pk", "Karachi", "Pakistan", "Sindh", 24.8607, 67.0011),
        FavoriteWeatherLocation("islamabad_pk", "Islamabad", "Pakistan", "Islamabad", 33.6844, 73.0479),
        FavoriteWeatherLocation("lahore_pk", "Lahore", "Pakistan", "Punjab", 31.5204, 74.3587),
        FavoriteWeatherLocation("murree_pk", "Murree", "Pakistan", "Punjab", 33.9070, 73.3943),
        FavoriteWeatherLocation("skardu_pk", "Skardu", "Pakistan", "Gilgit-Baltistan", 35.2971, 75.6333),
        FavoriteWeatherLocation("dubai_ae", "Dubai", "United Arab Emirates", "Dubai", 25.2048, 55.2708),
        FavoriteWeatherLocation("riyadh_sa", "Riyadh", "Saudi Arabia", "Riyadh", 24.7136, 46.6753),
        FavoriteWeatherLocation("london_gb", "London", "United Kingdom", "England", 51.5072, -0.1276),
        FavoriteWeatherLocation("istanbul_tr", "Istanbul", "Turkey", "Istanbul", 41.0082, 28.9784),
        FavoriteWeatherLocation("tokyo_jp", "Tokyo", "Japan", "Tokyo", 35.6762, 139.6503)
    )

    fun isEnabled(prefs: SharedPreferences): Boolean {
        return prefs.getBoolean(PREF_ENABLED, false)
    }

    fun setEnabled(prefs: SharedPreferences, enabled: Boolean) {
        prefs.edit().putBoolean(PREF_ENABLED, enabled).apply()
    }

    fun getFavorites(prefs: SharedPreferences): List<FavoriteWeatherLocation> {
        val raw = prefs.getString(PREF_FAVORITES, "") ?: ""
        if (raw.isBlank()) return emptyList()
        val list = ArrayList<FavoriteWeatherLocation>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                val name = obj.optString("name", "").trim()
                if (id.isEmpty() || name.isEmpty()) continue
                list.add(
                    FavoriteWeatherLocation(
                        id = id,
                        name = name,
                        country = obj.optString("country", "").trim(),
                        admin1 = obj.optString("admin1", "").trim(),
                        lat = obj.optDouble("lat", 0.0),
                        lon = obj.optDouble("lon", 0.0)
                    )
                )
            }
        } catch (_: Exception) {
        }
        return list.take(MAX_FAVORITES)
    }

    fun saveFavorites(prefs: SharedPreferences, items: List<FavoriteWeatherLocation>) {
        val capped = items.distinctBy { it.id.lowercase(Locale.US) }.take(MAX_FAVORITES)
        val arr = JSONArray()
        for (item in capped) {
            val obj = JSONObject()
            obj.put("id", item.id)
            obj.put("name", item.name)
            obj.put("country", item.country)
            obj.put("admin1", item.admin1)
            obj.put("lat", item.lat)
            obj.put("lon", item.lon)
            arr.put(obj)
        }
        val activeId = prefs.getString(PREF_ACTIVE_ID, "") ?: ""
        val nextActive = if (capped.any { it.id.equals(activeId, ignoreCase = true) }) {
            activeId
        } else {
            capped.firstOrNull()?.id ?: ""
        }
        prefs.edit()
            .putString(PREF_FAVORITES, arr.toString())
            .putString(PREF_ACTIVE_ID, nextActive)
            .apply()
        syncNotchLocationPrefs(prefs, capped.firstOrNull { it.id.equals(nextActive, ignoreCase = true) })
    }

    fun removeFavorite(prefs: SharedPreferences, locationId: String) {
        val updated = getFavorites(prefs).filterNot { it.id.equals(locationId, ignoreCase = true) }
        saveFavorites(prefs, updated)
    }

    fun toggleFavorite(
        prefs: SharedPreferences,
        item: FavoriteWeatherLocation
    ): Pair<Boolean, String?> {
        val current = getFavorites(prefs).toMutableList()
        val existingIdx = current.indexOfFirst {
            it.id.equals(item.id, ignoreCase = true) ||
                (it.name.equals(item.name, ignoreCase = true) && it.country.equals(item.country, ignoreCase = true))
        }
        return if (existingIdx >= 0) {
            current.removeAt(existingIdx)
            saveFavorites(prefs, current)
            false to null
        } else {
            if (current.size >= MAX_FAVORITES) {
                false to "Max $MAX_FAVORITES cities/countries allowed. Unselect one first."
            } else {
                current.add(item)
                setActiveId(prefs, item.id)
                saveFavorites(prefs, current)
                true to null
            }
        }
    }

    fun addOrSelectFromNotchPlace(
        prefs: SharedPreferences,
        label: String,
        lat: Double,
        lon: Double
    ): FavoriteWeatherLocation {
        val cleanLabel = label.trim().ifBlank { "Selected Location" }
        val cityPart = cleanLabel.substringBefore(",").substringBefore("(").trim().ifBlank { cleanLabel }
        val countryPart = Regex("\\(([^)]+)\\)").find(cleanLabel)?.groupValues?.getOrNull(1)?.trim()
            ?: cleanLabel.substringAfter(",", "").substringBefore("(").trim()
        val normalizedId = "${cityPart}_${countryPart}"
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifBlank { "custom_place" }

        val catalogMatch = QUICK_CATALOG.firstOrNull {
            it.id.equals(normalizedId, ignoreCase = true) ||
                it.name.equals(cityPart, ignoreCase = true)
        }

        val loc = catalogMatch ?: FavoriteWeatherLocation(
            id = normalizedId,
            name = cityPart,
            country = countryPart,
            admin1 = "",
            lat = lat,
            lon = lon
        )

        val current = getFavorites(prefs).toMutableList()
        val existingIdx = current.indexOfFirst {
            it.id.equals(loc.id, ignoreCase = true) ||
                it.name.equals(loc.name, ignoreCase = true)
        }
        if (existingIdx >= 0) {
            current[existingIdx] = loc
        } else {
            if (current.size >= MAX_FAVORITES) {
                current.removeAt(0)
            }
            current.add(loc)
        }
        setActiveId(prefs, loc.id)
        saveFavorites(prefs, current)
        return loc
    }

    fun getActiveId(prefs: SharedPreferences): String {
        return prefs.getString(PREF_ACTIVE_ID, "") ?: ""
    }

    fun setActiveId(prefs: SharedPreferences, locationId: String) {
        prefs.edit().putString(PREF_ACTIVE_ID, locationId).apply()
        val active = getFavorites(prefs).firstOrNull { it.id.equals(locationId, ignoreCase = true) }
        syncNotchLocationPrefs(prefs, active)
    }

    fun syncNotchLocationPrefs(prefs: SharedPreferences, active: FavoriteWeatherLocation?) {
        val editor = prefs.edit()
        if (active != null && (active.lat != 0.0 || active.lon != 0.0)) {
            val label = active.displayLabel()
            editor.putBoolean("use_custom_city", true)
                .putString("custom_city_name", label)
                .putString("custom_city_lat", active.lat.toString())
                .putString("custom_city_lon", active.lon.toString())
                .putString("quick_loc_name", label)
                .putFloat("quick_loc_lat", active.lat.toFloat())
                .putFloat("quick_loc_lon", active.lon.toFloat())
        } else if (getFavorites(prefs).isEmpty()) {
            editor.putBoolean("use_custom_city", false)
                .remove("quick_loc_name")
                .remove("quick_loc_lat")
                .remove("quick_loc_lon")
        }
        editor.apply()
    }

    fun searchRemoteLocations(query: String): List<FavoriteWeatherLocation> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return QUICK_CATALOG

        val localMatches = QUICK_CATALOG.filter { item ->
            val hay = "${item.name} ${item.admin1} ${item.country}".lowercase(Locale.US)
            hay.contains(trimmed.lowercase(Locale.US))
        }

        val remoteMatches = ArrayList<FavoriteWeatherLocation>()
        var conn: HttpURLConnection? = null
        try {
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            val urlStr = "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=12&language=en&format=json"
            conn = URL(urlStr).openConnection() as HttpURLConnection
            conn.connectTimeout = 6000
            conn.readTimeout = 6000
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) TenzoNotch")
            if (conn.responseCode in 200..299) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val results = JSONObject(body).optJSONArray("results")
                if (results != null) {
                    for (i in 0 until results.length()) {
                        val r = results.optJSONObject(i) ?: continue
                        val name = r.optString("name", "").trim()
                        if (name.isEmpty()) continue
                        val country = r.optString("country", "").trim()
                        val admin1 = r.optString("admin1", "").trim()
                        val lat = r.optDouble("latitude", Double.NaN)
                        val lon = r.optDouble("longitude", Double.NaN)
                        if (lat.isNaN() || lon.isNaN()) continue
                        val rawId = "${name}_${country}_${r.optInt("id", i)}"
                            .lowercase(Locale.US)
                            .replace(Regex("[^a-z0-9]+"), "_")
                            .trim('_')
                        remoteMatches.add(
                            FavoriteWeatherLocation(
                                id = rawId,
                                name = name,
                                country = country,
                                admin1 = admin1,
                                lat = lat,
                                lon = lon
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }

        return (localMatches + remoteMatches).distinctBy {
            "${it.name.lowercase(Locale.US)}|${it.country.lowercase(Locale.US)}"
        }
    }
}

class WeatherLive(
    private val context: Context,
    private val onChange: () -> Unit,
    private val onFocusWeather: () -> Unit = {},
    private val isScreenActive: () -> Boolean = { true }
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    private var polling = false
    private var readings: Map<String, WeatherReading> = emptyMap()

    private val sansBold = Typeface.create("sans-serif-medium", Typeface.BOLD)
    private val sansNormal = Typeface.create("sans-serif", Typeface.NORMAL)
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!polling) return
            if (isScreenActive()) {
                fetchWeatherSafe()
            }
            mainHandler.postDelayed(this, 600000L)
        }
    }

    fun isEnabled(): Boolean = WeatherStore.isEnabled(prefs)

    fun hasFavorites(): Boolean = WeatherStore.getFavorites(prefs).isNotEmpty()

    fun refresh() {
        if (!isEnabled()) {
            stopPolling()
            readings = emptyMap()
            onChange()
            return
        }
        val favs = WeatherStore.getFavorites(prefs)
        if (favs.isEmpty()) {
            readings = emptyMap()
            onChange()
            return
        }
        if (!polling) {
            polling = true
            mainHandler.removeCallbacks(pollRunnable)
            mainHandler.post(pollRunnable)
        } else if (isScreenActive()) {
            fetchWeatherSafe()
        }
        onChange()
    }

    fun cycleFavoriteLocation() {
        val favs = WeatherStore.getFavorites(prefs)
        if (favs.size <= 1) return
        val activeId = WeatherStore.getActiveId(prefs)
        val idx = favs.indexOfFirst { it.id.equals(activeId, ignoreCase = true) }
        val next = favs[(idx + 1) % favs.size]
        WeatherStore.setActiveId(prefs, next.id)
        onFocusWeather()
        onChange()
    }

    fun getActiveReading(): WeatherReading? {
        val favs = WeatherStore.getFavorites(prefs)
        if (favs.isEmpty()) return null
        val activeId = WeatherStore.getActiveId(prefs)
        val target = favs.firstOrNull { it.id.equals(activeId, ignoreCase = true) } ?: favs.first()
        return readings[target.id] ?: WeatherReading(
            locationId = target.id,
            cityName = target.name,
            countryName = target.country,
            tempC = 0,
            conditionText = "Loading...",
            windKmh = 0,
            humidityPct = 0
        )
    }

    fun shutdown() {
        polling = false
        mainHandler.removeCallbacks(pollRunnable)
        try {
            executor.shutdownNow()
        } catch (_: Exception) {
        }
    }

    private fun fetchWeatherSafe() {
        val snapshot = WeatherStore.getFavorites(prefs)
        if (snapshot.isEmpty()) return
        try {
            executor.execute {
                val updated = HashMap<String, WeatherReading>()
                for (loc in snapshot) {
                    val reading = fetchSingleLocation(loc)
                    if (reading != null) {
                        updated[loc.id] = reading
                    }
                }
                mainHandler.post {
                    if (!polling) return@post
                    if (updated.isNotEmpty()) {
                        val merged = readings.toMutableMap()
                        merged.putAll(updated)
                        readings = merged
                    }
                    onChange()
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun fetchSingleLocation(loc: FavoriteWeatherLocation): WeatherReading? {
        var conn: HttpURLConnection? = null
        return try {
            val urlStr =
                "https://api.open-meteo.com/v1/forecast?latitude=${loc.lat}&longitude=${loc.lon}&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m"
            conn = URL(urlStr).openConnection() as HttpURLConnection
            conn.connectTimeout = 6500
            conn.readTimeout = 6500
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) TenzoNotch")
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val current = JSONObject(body).optJSONObject("current") ?: return null
            val tempC = current.optDouble("temperature_2m", 0.0).roundToInt()
            val humidity = current.optInt("relative_humidity_2m", 0)
            val wind = current.optDouble("wind_speed_10m", 0.0).roundToInt()
            val code = current.optInt("weather_code", 0)
            WeatherReading(
                locationId = loc.id,
                cityName = loc.name,
                countryName = loc.country,
                tempC = tempC,
                conditionText = weatherCodeToLabel(code),
                windKmh = wind,
                humidityPct = humidity
            )
        } catch (_: Exception) {
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    private fun weatherCodeToLabel(code: Int): String {
        return when (code) {
            0 -> "Clear"
            1, 2 -> "Partly Cloudy"
            3 -> "Overcast"
            45, 48 -> "Fog"
            51, 53, 55, 56, 57 -> "Drizzle"
            61, 63, 65, 66, 67 -> "Rain"
            71, 73, 75, 77, 85, 86 -> "Snow"
            80, 81, 82 -> "Showers"
            95, 96, 99 -> "Thunderstorm"
            else -> "Weather"
        }
    }

    private fun stopPolling() {
        polling = false
        mainHandler.removeCallbacks(pollRunnable)
    }

    fun drawCompact(canvas: Canvas, rect: RectF, d: Float) {
        val cy = rect.centerY()
        val padX = 10f * d
        val reading = getActiveReading()

        textPaint.typeface = sansBold
        textPaint.textSize = (11f * d).coerceIn(10f, rect.height() * 0.34f)
        val fm = textPaint.fontMetrics
        val baseY = cy - (fm.ascent + fm.descent) / 2f

        if (reading == null) {
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = Color.parseColor("#CBD5E1")
            canvas.drawText("No favorite city", rect.centerX(), baseY, textPaint)
            return
        }

        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.WHITE
        canvas.drawText(reading.cityName, padX, baseY, textPaint)

        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = Color.parseColor("#64D2FF")
        val rightLabel = if (reading.conditionText == "Loading...") {
            "..."
        } else {
            "${reading.tempC}°C • ${reading.conditionText}"
        }
        canvas.drawText(rightLabel, rect.right - padX, baseY, textPaint)
    }

    fun drawExpanded(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, d: Float) {
        val cardRect = RectF(left, top, right, bottom)
        bgPaint.color = Color.argb(65, 10, 18, 34)
        canvas.drawRoundRect(cardRect, 13f * d, 13f * d, bgPaint)

        val reading = getActiveReading()
        val pad = 10f * d
        if (reading == null) {
            textPaint.typeface = sansBold
            textPaint.textSize = 11.5f * d
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = Color.parseColor("#CBD5E1")
            canvas.drawText("Select up to 5 cities in Weather", cardRect.centerX(), cardRect.centerY() + 4f * d, textPaint)
            return
        }

        textPaint.typeface = sansBold
        textPaint.textSize = 12f * d
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.WHITE
        val titleStr = if (reading.countryName.isNotBlank()) {
            "${reading.cityName}, ${reading.countryName}"
        } else {
            reading.cityName
        }
        canvas.drawText(titleStr, left + pad, top + 16f * d, textPaint)

        textPaint.textSize = 13f * d
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = Color.parseColor("#64D2FF")
        val tempStr = if (reading.conditionText == "Loading...") "--°C" else "${reading.tempC}°C"
        canvas.drawText(tempStr, right - pad, top + 16f * d, textPaint)

        textPaint.typeface = sansNormal
        textPaint.textSize = 9.5f * d
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.parseColor("#E2E8F0")
        val detailStr = if (reading.conditionText == "Loading...") {
            "Updating weather..."
        } else {
            "${reading.conditionText}  •  Hum ${reading.humidityPct}%  •  Wind ${reading.windKmh} km/h"
        }
        canvas.drawText(detailStr, left + pad, top + 33f * d, textPaint)
    }
}
