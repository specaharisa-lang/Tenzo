package com.tenzo.notch

import java.util.Calendar
import kotlin.math.PI
import kotlin.math.cos

// The stargazing look is shown only when all of these are true at the phone's place:
// 1. A major meteor shower is at its peak (Quadrantids, Perseids or Geminids: the ones the news reports).
// 2. It is night, the sky is clear, there is no rain chance, the air is not humid or smoky, the visibility is good,
//    and the moon is dim enough for the stars to show.
// Every other night shows the real weather ("Clear", with its stars and the moon).
object SkyEvents {

    private class Shower(val name: String, val month: Int, val day: Int)

    // The peak night of each major meteor shower (month 1 to 12). Smaller showers are left out on purpose.
    private val showers = listOf(
        Shower("Quadrantids", 1, 4),
        Shower("Perseids", 8, 12),
        Shower("Geminids", 12, 14)
    )

    // The answer is worked out once a day, so it is cheap to ask on every frame.
    private var cachedDay = -1
    private var cachedName: String? = null

    // The name of the major shower whose peak is within a day of today, or null when there is none.
    fun activeNow(): String? {
        val today = Calendar.getInstance()
        val dayKey = today.get(Calendar.YEAR) * 1000 + today.get(Calendar.DAY_OF_YEAR)
        if (dayKey == cachedDay) return cachedName
        today.set(Calendar.HOUR_OF_DAY, 0)
        today.set(Calendar.MINUTE, 0)
        today.set(Calendar.SECOND, 0)
        today.set(Calendar.MILLISECOND, 0)
        val year = today.get(Calendar.YEAR)
        var found: String? = null
        for (shower in showers) {
            for (y in year - 1..year + 1) {
                val peak = Calendar.getInstance()
                peak.clear()
                peak.set(y, shower.month - 1, shower.day, 0, 0, 0)
                val days = Math.round(Math.abs(peak.timeInMillis - today.timeInMillis) / 86_400_000.0)
                if (days <= 1L && found == null) found = shower.name
            }
        }
        cachedDay = dayKey
        cachedName = found
        return found
    }

    // True when the stargazing look should be shown now: a major shower is at its peak, and the sky really is good here.
    fun isStargazing(snap: WeatherSnapshot): Boolean {
        if (snap.isDay) return false
        if (snap.condition != "night_clear") return false
        if (snap.precipChance >= 10) return false
        if (snap.humidity >= 80) return false
        if (snap.visibilityKm > 0.0 && snap.visibilityKm < 10.0) return false
        if (snap.aqiUs >= 100) return false
        if (moonIllumination(snap.lunarAgeDays) >= 0.35) return false
        return activeNow() != null
    }

    // How much of the moon is lit (0 = dark, 1 = full), from the moon's age in days. An unknown age counts as dark.
    private fun moonIllumination(lunarAgeDays: Double): Double {
        if (lunarAgeDays <= 0.0) return 0.0
        val phase = 2.0 * PI * (lunarAgeDays / 29.53)
        return (1.0 - cos(phase)) / 2.0
    }
}
