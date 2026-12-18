package com.tenzo.notch

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

// Helpers of the cricket summary: the flags of the national teams, and searches through ESPN's answer.
internal object CricketHelpers {
    private val flagByName = mapOf(
        "south africa" to "ZA", "australia" to "AU", "new zealand" to "NZ", "india" to "IN", "pakistan" to "PK",
        "sri lanka" to "LK", "bangladesh" to "BD", "afghanistan" to "AF", "ireland" to "IE", "zimbabwe" to "ZW",
        "netherlands" to "NL", "nepal" to "NP", "united arab emirates" to "AE", "usa" to "US", "united states" to "US",
        "canada" to "CA", "namibia" to "NA", "oman" to "OM", "papua new guinea" to "PG", "hong kong" to "HK",
        "singapore" to "SG", "italy" to "IT", "kenya" to "KE", "uganda" to "UG", "germany" to "DE", "jersey" to "JE",
        "bermuda" to "BM", "denmark" to "DK", "england" to "ENG"
    )
    private val flagByAbbr = mapOf(
        "SA" to "ZA", "AUS" to "AU", "NZ" to "NZ", "IND" to "IN", "PAK" to "PK", "SL" to "LK", "BAN" to "BD",
        "AFG" to "AF", "IRE" to "IE", "ZIM" to "ZW", "NED" to "NL", "NEP" to "NP", "UAE" to "AE", "USA" to "US",
        "CAN" to "CA", "NAM" to "NA", "OMA" to "OM", "PNG" to "PG", "HK" to "HK", "SIN" to "SG", "ITA" to "IT",
        "KEN" to "KE", "UGA" to "UG", "GER" to "DE", "JER" to "JE", "BER" to "BM", "DEN" to "DK", "ENG" to "ENG"
    )
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    // The flag code of a national team: an ISO country code, or "ENG" for England. Empty when the team is not a country.
    fun flagCode(name: String, abbr: String): String {
        val byName = flagByName[name.trim().lowercase(Locale.US)]
        if (byName != null) return byName
        return flagByAbbr[abbr.trim().uppercase(Locale.US)] ?: ""
    }

    // The flag as emoji: two regional letters, which every phone draws as the flag of that country.
    // England is drawn by drawEngland, so it gives an empty text here.
    fun flagEmoji(code: String): String {
        if (code.length != 2 || code == "ENG") return ""
        val a = Character.toChars(0x1F1E6 + (code[0] - 'A'))
        val b = Character.toChars(0x1F1E6 + (code[1] - 'A'))
        return String(a) + String(b)
    }

    // England's flag (St George's cross), drawn as shapes. (x, y) is the bottom-left corner.
    fun drawEngland(canvas: Canvas, x: Float, y: Float, d: Float) {
        val w = 16f * d
        val h = 11f * d
        paint.color = Color.WHITE
        canvas.drawRect(x, y - h, x + w, y, paint)
        paint.color = Color.parseColor("#D00C1A")
        canvas.drawRect(x + w / 2f - 1.6f * d, y - h, x + w / 2f + 1.6f * d, y, paint)
        canvas.drawRect(x, y - h / 2f - 1.6f * d, x + w, y - h / 2f + 1.6f * d, paint)
    }

    // Every player entry of the answer (an object with an "athlete"), with the team it belongs to when the answer names one.
    fun collectAthletes(node: Any?, team: String, out: MutableList<Pair<String, JSONObject>>, depth: Int) {
        if (depth > 12) return
        when (node) {
            is JSONObject -> {
                val own = node.optJSONObject("team")?.optString("id", "")?.takeIf { it.isNotBlank() } ?: team
                if (node.optJSONObject("athlete") != null) {
                    out.add(Pair(own, node))
                    return
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    collectAthletes(node.opt(keys.next()), own, out, depth + 1)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectAthletes(node.opt(i), team, out, depth + 1)
                }
            }
        }
    }

    // The first text of the answer that holds all the given words (not case-sensitive) and is short enough to be one line.
    fun findText(node: Any?, words: List<String>, maxLength: Int, depth: Int): String {
        if (depth > 12) return ""
        when (node) {
            is String -> {
                if (node.length <= maxLength && words.all { node.contains(it, ignoreCase = true) }) return node.trim()
            }
            is JSONObject -> {
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findText(node.opt(keys.next()), words, maxLength, depth + 1)
                    if (found.isNotBlank()) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findText(node.opt(i), words, maxLength, depth + 1)
                    if (found.isNotBlank()) return found
                }
            }
        }
        return ""
    }
}
