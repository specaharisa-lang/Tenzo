package com.tenzo.notch

import java.util.Calendar

// The sky events that the notch shows as "Stargazing". The stargazing look is used only on the nights of these events,
// and only when the sky is clear and it is night at the phone's place. Every other clear night shows the real weather
// ("Clear"). The meteor showers come back every year on about the same dates; a peak can move by a day from year to year.
object SkyEvents {

    private class Shower(val name: String, val month: Int, val day: Int)

    // The peak night of each major meteor shower (month 1 to 12).
    private val showers = listOf(
        Shower("Quadrantids", 1, 4),
        Shower("Lyrids", 4, 22),
        Shower("Eta Aquariids", 5, 6),
        Shower("Perseids", 8, 12),
        Shower("Orionids", 10, 21),
        Shower("Leonids", 11, 17),
        Shower("Geminids", 12, 14),
        Shower("Ursids", 12, 22)
    )

    // The answer is worked out once a day, so it is cheap to ask on every frame.
    private var cachedDay = -1
    private var cachedName: String? = null

    // The name of the sky event on the nights around now (its peak is within a day of today), or null when there is none.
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
}
