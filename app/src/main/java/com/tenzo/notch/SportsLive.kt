package com.tenzo.notch

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.cos
import kotlin.math.sin

data class SportsTeam(
    val id: String,
    val abbr: String,
    val name: String,
    val logoUrl: String,
    val score: Int
)

data class SportsEvent(
    val minute: String,
    val teamId: String,
    val player: String,
    val isGoal: Boolean,
    val isPenalty: Boolean,
    val isOwnGoal: Boolean,
    val isYellow: Boolean,
    val isRed: Boolean,
    val key: String
)

data class SportsMatch(
    val id: String,
    val home: SportsTeam,
    val away: SportsTeam,
    val state: String,
    val clock: String,
    val events: List<SportsEvent>
)

data class FollowedTeam(
    val id: String,
    val name: String,
    val abbr: String,
    val logo: String,
    val leagues: List<String>
)

object SportsStore {
    const val PREF_FOLLOWED = "sports_followed"
    const val PREF_CATALOG = "sports_catalog"

    fun toJson(list: List<FollowedTeam>): String {
        val arr = JSONArray()
        for (t in list) {
            val o = JSONObject()
            o.put("id", t.id)
            o.put("name", t.name)
            o.put("abbr", t.abbr)
            o.put("logo", t.logo)
            val la = JSONArray()
            for (l in t.leagues) la.put(l)
            o.put("leagues", la)
            arr.put(o)
        }
        return arr.toString()
    }

    fun fromJson(raw: String?): List<FollowedTeam> {
        if (raw.isNullOrEmpty()) return emptyList()
        val out = ArrayList<FollowedTeam>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val la = o.optJSONArray("leagues")
                val leagues = ArrayList<String>()
                if (la != null) {
                    for (j in 0 until la.length()) leagues.add(la.optString(j))
                }
                out.add(
                    FollowedTeam(
                        o.optString("id", ""),
                        o.optString("name", ""),
                        o.optString("abbr", ""),
                        o.optString("logo", ""),
                        leagues
                    )
                )
            }
        } catch (ignored: Exception) {
        }
        return out
    }

    fun followed(prefs: SharedPreferences): List<FollowedTeam> {
        return fromJson(prefs.getString(PREF_FOLLOWED, ""))
    }

    fun summary(prefs: SharedPreferences): String {
        val list = followed(prefs)
        if (list.isEmpty()) return "No club or nation chosen yet"
        return "Following: " + list.joinToString(", ") { it.name }
    }
}

class SportsLive(
    private val context: Context,
    private val onChange: () -> Unit,
    private val onFocusSports: () -> Unit,
    private val isScreenActive: () -> Boolean
) {
    private val prefs = context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private var polling = false
    private var followedIds = HashSet<String>()
    private var pollLeagues: List<String> = emptyList()
    private var matches: List<SportsMatch> = emptyList()
    private var initialized = false
    private val seenGoalKeys = HashSet<String>()
    private var liveIds = HashSet<String>()
    private val logoCache = HashMap<String, Bitmap?>()
    private val logoPending = HashSet<String>()
    private var focusMatchId = ""
    private var focusUntil = 0L
    private var bannerStartMs = 0L
    private var bannerMatchId = ""
    private var bannerTeam: SportsTeam? = null
    private var bannerSide = 0
    private var bannerName = ""
    private var bannerMinute = ""
    private var bannerPenalty = false
    private var bannerOwn = false
    private val bannerMs = 4000L
    private val fireworksMs = 3000L

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!polling) return
            if (isScreenActive()) fetchAll()
            val live = matches.any { it.state == "in" }
            mainHandler.postDelayed(this, if (live) 90000L else 300000L)
        }
    }

    fun isEnabled(): Boolean = prefs.getBoolean("sports_mode_enabled", false)

    fun refresh() {
        if (isEnabled()) {
            val list = SportsStore.followed(prefs)
            followedIds = HashSet(list.map { it.id })
            pollLeagues = list.flatMap { it.leagues }.distinct()
            if (pollLeagues.isEmpty()) {
                stopPolling()
                matches = emptyList()
            } else if (!polling) {
                polling = true
                mainHandler.removeCallbacks(pollRunnable)
                mainHandler.post(pollRunnable)
            }
        } else {
            stop()
        }
        onChange()
    }

    private fun stopPolling() {
        polling = false
        mainHandler.removeCallbacks(pollRunnable)
    }

    fun stop() {
        stopPolling()
        matches = emptyList()
    }

    fun shutdown() {
        stop()
        executor.shutdownNow()
    }

    fun isBannerActive(): Boolean {
        if (bannerStartMs == 0L) return false
        return System.currentTimeMillis() - bannerStartMs < bannerMs
    }

    fun hasFollowedMatch(): Boolean {
        return isEnabled() && followedIds.isNotEmpty() && pickMatch(System.currentTimeMillis()) != null
    }

    fun testGoal() {
        val first = matches.firstOrNull()
        bannerStartMs = System.currentTimeMillis()
        bannerMatchId = first?.id ?: ""
        bannerTeam = first?.home ?: SportsTeam("", "TST", "Test", "", 0)
        bannerSide = 0
        bannerName = "TEST PLAYER"
        bannerMinute = "00'"
        bannerPenalty = false
        bannerOwn = false
        onFocusSports()
        onChange()
    }

    // ---------- network and parsing ----------

    private fun fetchAll() {
        val leagueList = pollLeagues
        val ids = HashSet(followedIds)
        if (leagueList.isEmpty() || ids.isEmpty()) {
            matches = emptyList()
            onChange()
            return
        }
        try {
            executor.execute {
                val collected = ArrayList<SportsMatch>()
                var anyOk = false
                for (league in leagueList) {
                    try {
                        val url = URL("https://site.api.espn.com/apis/site/v2/sports/soccer/" + league + "/scoreboard")
                        val conn = url.openConnection() as HttpURLConnection
                        conn.connectTimeout = 7000
                        conn.readTimeout = 7000
                        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) TenzoNotch")
                        val body = conn.inputStream.bufferedReader().use { it.readText() }
                        conn.disconnect()
                        for (m in parseLeague(body)) {
                            if (ids.contains(m.home.id) || ids.contains(m.away.id)) {
                                collected.add(m)
                            }
                        }
                        anyOk = true
                    } catch (ignored: Exception) {
                    }
                }
                val ok = anyOk
                val result: List<SportsMatch> = collected
                mainHandler.post {
                    if (polling && ok) applyMatches(result)
                }
            }
        } catch (ignored: Exception) {
        }
    }

    private fun parseLeague(body: String): List<SportsMatch> {
        val out = ArrayList<SportsMatch>()
        val events = JSONObject(body).optJSONArray("events") ?: return out
        for (i in 0 until events.length()) {
            val ev = events.optJSONObject(i) ?: continue
            val comp = ev.optJSONArray("competitions")?.optJSONObject(0) ?: continue
            val competitors = comp.optJSONArray("competitors") ?: continue
            var homeObj: JSONObject? = null
            var awayObj: JSONObject? = null
            for (j in 0 until competitors.length()) {
                val c = competitors.optJSONObject(j) ?: continue
                val side = c.optString("homeAway")
                if (side == "home") {
                    homeObj = c
                } else if (side == "away") {
                    awayObj = c
                }
            }
            val hc = homeObj ?: continue
            val ac = awayObj ?: continue
            val statusObj = comp.optJSONObject("status")
            val state = statusObj?.optJSONObject("type")?.optString("state", "") ?: ""
            val clock = statusObj?.optString("displayClock", "") ?: ""
            out.add(
                SportsMatch(
                    ev.optString("id", "m$i"),
                    parseTeam(hc),
                    parseTeam(ac),
                    state,
                    clock,
                    parseDetails(comp.optJSONArray("details"))
                )
            )
        }
        return out
    }

    private fun parseTeam(c: JSONObject): SportsTeam {
        val team = c.optJSONObject("team") ?: JSONObject()
        var logo = team.optString("logo", "")
        if (logo.isEmpty()) {
            logo = team.optJSONArray("logos")?.optJSONObject(0)?.optString("href", "") ?: ""
        }
        var abbr = team.optString("abbreviation", "")
        if (abbr.isEmpty()) {
            abbr = team.optString("shortDisplayName", "").take(3)
        }
        return SportsTeam(
            team.optString("id", ""),
            abbr.uppercase(Locale.ENGLISH),
            team.optString("displayName", ""),
            logo,
            c.optString("score", "0").toIntOrNull() ?: 0
        )
    }

    private fun parseDetails(arr: JSONArray?): List<SportsEvent> {
        val out = ArrayList<SportsEvent>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val d = arr.optJSONObject(i) ?: continue
            val goal = d.optBoolean("scoringPlay", false)
            val yellow = d.optBoolean("yellowCard", false)
            val red = d.optBoolean("redCard", false)
            if (!goal && !yellow && !red) continue
            val minute = d.optJSONObject("clock")?.optString("displayValue", "") ?: ""
            val teamId = d.optJSONObject("team")?.optString("id", "") ?: ""
            var player = d.optJSONArray("athletesInvolved")?.optJSONObject(0)?.optString("displayName", "") ?: ""
            if (player.isEmpty()) {
                player = d.optJSONArray("participants")?.optJSONObject(0)?.optJSONObject("athlete")?.optString("displayName", "") ?: ""
            }
            val kind = if (goal) "G" else if (yellow) "Y" else "R"
            out.add(
                SportsEvent(
                    minute,
                    teamId,
                    player,
                    goal,
                    d.optBoolean("penaltyKick", false),
                    d.optBoolean("ownGoal", false),
                    yellow,
                    red,
                    "$minute|$teamId|$player|$kind"
                )
            )
        }
        return out
    }

    private fun applyMatches(list: List<SportsMatch>) {
        val newLive = HashSet<String>()
        for (m in list) {
            if (m.state == "in") newLive.add(m.id)
            for (e in m.events) {
                if (!e.isGoal) continue
                val isNew = seenGoalKeys.add(m.id + "|" + e.key)
                if (isNew && initialized) {
                    val side = if (e.teamId == m.away.id && e.teamId != m.home.id) 1 else 0
                    startBanner(m, e, side)
                }
            }
        }
        liveIds = newLive
        matches = list
        initialized = true
        onChange()
    }

    private fun startBanner(m: SportsMatch, e: SportsEvent, side: Int) {
        bannerStartMs = System.currentTimeMillis()
        bannerMatchId = m.id
        bannerTeam = if (side == 0) m.home else m.away
        bannerSide = side
        bannerName = if (e.player.isBlank()) "" else e.player.uppercase(Locale.ENGLISH).take(14)
        bannerMinute = e.minute
        bannerPenalty = e.isPenalty
        bannerOwn = e.isOwnGoal
        focusMatchId = m.id
        focusUntil = System.currentTimeMillis() + 20000L
        onFocusSports()
        onChange()
    }

    // Only the chosen teams' matches are here. No rotation: live first, then the next match, then the last one.
    private fun pickMatch(now: Long): SportsMatch? {
        if (matches.isEmpty()) return null
        val live = matches.filter { it.state == "in" }
        if (live.isNotEmpty()) {
            if (now < focusUntil) {
                val focused = live.firstOrNull { it.id == focusMatchId }
                if (focused != null) return focused
            }
            return live.first()
        }
        val upcoming = matches.firstOrNull { it.state == "pre" }
        if (upcoming != null) return upcoming
        return matches.last()
    }

    private fun minuteLabel(m: SportsMatch): String {
        return when (m.state) {
            "in" -> if (m.clock.isNotBlank()) m.clock else "LIVE"
            "post" -> "FT"
            else -> "UPCOMING"
        }
    }

    private fun emptyText(): String {
        return if (followedIds.isEmpty()) "CHOOSE TEAM IN APP" else "NO MATCH TODAY"
    }

    // ---------- logos (flags for nations, crests for clubs) ----------

    private fun logoFor(url: String): Bitmap? {
        if (url.isEmpty()) return null
        if (logoCache.containsKey(url)) return logoCache[url]
        if (logoPending.add(url)) {
            try {
                executor.execute {
                    val bmp = fetchLogo(url)
                    mainHandler.post {
                        logoPending.remove(url)
                        logoCache[url] = bmp
                        onChange()
                    }
                }
            } catch (ignored: Exception) {
                logoPending.remove(url)
            }
        }
        return null
    }

    private fun fetchLogo(url: String): Bitmap? {
        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 7000
            conn.readTimeout = 7000
            val bytes = conn.inputStream.use { it.readBytes() }
            conn.disconnect()
            val full = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            return Bitmap.createScaledBitmap(full, 96, 96, true)
        } catch (ignored: Exception) {
            return null
        }
    }

    // ---------- drawing ----------

    private fun drawLogo(canvas: Canvas, team: SportsTeam?, cx: Float, cy: Float, size: Float, fallback: Int) {
        val bmp = if (team == null) null else logoFor(team.logoUrl)
        val dst = RectF(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
        if (bmp != null) {
            canvas.drawBitmap(bmp, Rect(0, 0, bmp.width, bmp.height), dst, null)
            return
        }
        val circle = Paint(Paint.ANTI_ALIAS_FLAG)
        circle.color = fallback
        canvas.drawCircle(cx, cy, size / 2f, circle)
        val abbr = team?.abbr ?: ""
        drawCenteredText(canvas, abbr, cx, cy, size * 0.34f, Color.WHITE)
    }

    private fun drawCenteredText(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        p.textSize = size
        p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        p.textAlign = Paint.Align.CENTER
        val fm = p.fontMetrics
        canvas.drawText(text, x, y - (fm.ascent + fm.descent) / 2f, p)
    }


    // Strip under the expanded notch: stays visible while music plays too.
    fun drawStrip(canvas: Canvas, rect: RectF) {
        val m = pickMatch(System.currentTimeMillis()) ?: return
        val h = rect.height()
        val cy = rect.centerY()
        val bg = Paint(Paint.ANTI_ALIAS_FLAG)
        bg.color = Color.argb(150, 12, 16, 26)
        canvas.drawRoundRect(rect, h / 2f, h / 2f, bg)
        drawLogo(canvas, m.home, rect.left + h * 0.7f, cy, h * 0.7f, Color.parseColor("#0A84FF"))
        drawLogo(canvas, m.away, rect.right - h * 0.7f, cy, h * 0.7f, Color.parseColor("#FF453A"))
        drawCenteredText(canvas, "${m.home.score} - ${m.away.score}", rect.centerX(), cy - h * 0.08f, h * 0.44f, Color.WHITE)
        val sub = "${m.home.abbr} | ${minuteLabel(m)} | ${m.away.abbr}"
        drawCenteredText(canvas, sub, rect.centerX(), cy + h * 0.32f, h * 0.2f, Color.parseColor("#64D2FF"))
    }

    // Compact pill while music plays: score on the left, the music icon is drawn by the view on the right.
    fun drawCompactText(canvas: Canvas, rect: RectF, padX: Float) {
        val m = pickMatch(System.currentTimeMillis()) ?: return
        val h = rect.height()
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.WHITE
        p.textSize = (h * 0.36f).coerceIn(16f, 34f)
        p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val minute = if (m.state == "in" && m.clock.isNotBlank()) " " + m.clock else ""
        val text = "${m.home.abbr} ${m.home.score}-${m.away.score} ${m.away.abbr}" + minute
        val fm = p.fontMetrics
        canvas.drawText(text, rect.left + padX, rect.centerY() - (fm.ascent + fm.descent) / 2f, p)
    }


    // Sports page of the notch: each team's flag, the club name written under the flag in an italic script,
    // and the score next to the flag. The middle part (camera area) stays free.
    fun drawScorecard(canvas: Canvas, rect: RectF) {
        val m = pickMatch(System.currentTimeMillis())
        if (m == null) {
            drawScriptText(canvas, emptyText(), rect.centerX(), rect.centerY(), rect.height() * 0.2f, Color.parseColor("#A1A1AA"))
            return
        }
        drawScoreBlocks(canvas, m, rect)
        drawCenteredText(canvas, minuteLabel(m), rect.centerX(), rect.top + rect.height() * 0.86f, rect.height() * 0.17f, Color.parseColor("#64D2FF"))
    }

    private fun drawScoreBlocks(canvas: Canvas, m: SportsMatch, rect: RectF) {
        drawTeamBlock(canvas, m.home, rect.left + rect.width() * 0.13f, rect, true)
        drawTeamBlock(canvas, m.away, rect.right - rect.width() * 0.13f, rect, false)
    }

    private fun drawTeamBlock(canvas: Canvas, team: SportsTeam, flagX: Float, rect: RectF, isHome: Boolean) {
        val h = rect.height()
        val w = rect.width()
        val flagY = rect.top + h * 0.4f
        val size = h * 0.42f
        val fallback = if (isHome) Color.parseColor("#0A84FF") else Color.parseColor("#FF453A")
        drawLogo(canvas, team, flagX, flagY, size, fallback)
        drawScriptText(canvas, clubLabel(team), flagX, rect.top + h * 0.86f, h * 0.2f, Color.parseColor("#F2F2F7"))
        val scoreX = if (isHome) flagX + size / 2f + w * 0.03f else flagX - size / 2f - w * 0.03f
        drawSideText(canvas, team.score.toString(), scoreX, flagY, h * 0.42f, Color.WHITE, isHome)
    }

    private fun clubLabel(team: SportsTeam): String {
        val name = team.name.trim()
        if (name.isEmpty()) return team.abbr
        return if (name.length <= 10) name else team.abbr
    }

    private fun drawScriptText(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        p.textSize = size
        p.typeface = Typeface.create("cursive", Typeface.ITALIC)
        p.textAlign = Paint.Align.CENTER
        val fm = p.fontMetrics
        canvas.drawText(text, x, y - (fm.ascent + fm.descent) / 2f, p)
    }

    private fun drawSideText(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, leftAligned: Boolean) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        p.textSize = size
        p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        p.textAlign = if (leftAligned) Paint.Align.LEFT else Paint.Align.RIGHT
        val fm = p.fontMetrics
        canvas.drawText(text, x, y - (fm.ascent + fm.descent) / 2f, p)
    }

    // Goal banner on the sports page: fireworks on the scoring team's flag and a small GOAL line in the middle.
    fun drawBanner(canvas: Canvas, rect: RectF) {
        if (!isBannerActive()) return
        val elapsed = System.currentTimeMillis() - bannerStartMs
        val h = rect.height()
        val w = rect.width()
        val m = matches.firstOrNull { it.id == bannerMatchId }
        if (m != null) {
            drawScoreBlocks(canvas, m, rect)
        }
        if (elapsed < fireworksMs) {
            val flagX = if (bannerSide == 0) rect.left + w * 0.13f else rect.right - w * 0.13f
            drawFireworks(canvas, flagX, rect.top + h * 0.4f, h * 0.5f, elapsed)
        }
        val who = if (bannerName.isEmpty()) "" else " " + bannerName
        val penalty = if (bannerPenalty) " (P)" else ""
        val kind = if (bannerOwn) "OWN GOAL" else "GOAL"
        val label = (kind + who + penalty + " " + bannerMinute).trim()
        drawCenteredText(canvas, label, rect.centerX(), rect.top + h * 0.42f, h * 0.2f, Color.parseColor("#FFD60A"))
    }


    private fun drawFireworks(canvas: Canvas, cx: Float, cy: Float, radius: Float, elapsedMs: Long) {
        val colors = intArrayOf(
            Color.parseColor("#FF453A"),
            Color.parseColor("#FFD60A"),
            Color.parseColor("#64D2FF"),
            Color.WHITE,
            Color.parseColor("#32D74B")
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (b in 0 until 4) {
            val bt = elapsedMs - b * 650L
            if (bt < 0L || bt > 1000L) continue
            val p = bt / 1000f
            val ox = cx + (b - 1.5f) * radius * 0.5f
            val oy = cy - radius * 0.25f * (b % 2)
            paint.color = colors[b % colors.size]
            paint.alpha = ((1f - p) * 255f).toInt().coerceIn(0, 255)
            val spread = radius * 1.2f * p
            for (k in 0 until 12) {
                val a = Math.toRadians(k * 30.0)
                val sx = ox + cos(a).toFloat() * spread
                val sy = oy + sin(a).toFloat() * spread
                canvas.drawCircle(sx, sy, 2f * (1f - p * 0.5f) + 0.6f, paint)
            }
        }
    }

    // Expanded notch, Match tab: score header and FIFA style events for both teams.
    fun drawExpanded(canvas: Canvas, rect: RectF) {
        val h = rect.height()
        val m = pickMatch(System.currentTimeMillis())
        if (m == null) {
            val text = if (isEnabled()) emptyText() else "SPORTS MODE OFF"
            drawCenteredText(canvas, text, rect.centerX(), rect.centerY(), h * 0.14f, Color.WHITE)
            return
        }
        val headH = h * 0.36f
        val logo = headH * 0.8f
        val top = rect.top
        drawLogo(canvas, m.home, rect.left + rect.width() * 0.14f, top + headH * 0.5f, logo, Color.parseColor("#0A84FF"))
        drawLogo(canvas, m.away, rect.right - rect.width() * 0.14f, top + headH * 0.5f, logo, Color.parseColor("#FF453A"))
        drawCenteredText(canvas, "${m.home.score} - ${m.away.score}", rect.centerX(), top + headH * 0.42f, headH * 0.42f, Color.WHITE)
        val sub = "${m.home.abbr}   ${minuteLabel(m)}   ${m.away.abbr}"
        drawCenteredText(canvas, sub, rect.centerX(), top + headH * 0.92f, h * 0.085f, Color.parseColor("#64D2FF"))
        val divY = top + headH + h * 0.02f
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        linePaint.color = Color.argb(90, 255, 255, 255)
        linePaint.strokeWidth = 1f
        canvas.drawLine(rect.left, divY, rect.right, divY, linePaint)
        val lineH = (h * 0.085f).coerceIn(11f, 18f)
        val colW = rect.width() / 2f
        val homeEvents = m.events.filter { it.teamId == m.home.id }
        val awayEvents = m.events.filter { it.teamId == m.away.id }
        drawEventColumn(canvas, homeEvents, rect.left + colW * 0.03f, divY + lineH * 1.2f, lineH, Color.parseColor("#64D2FF"))
        drawEventColumn(canvas, awayEvents, rect.left + colW * 1.03f, divY + lineH * 1.2f, lineH, Color.parseColor("#FFD60A"))
    }

    private fun drawEventColumn(
        canvas: Canvas,
        events: List<SportsEvent>,
        x: Float,
        startY: Float,
        lineH: Float,
        minuteColor: Int
    ) {
        val minutePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        minutePaint.color = minuteColor
        minutePaint.textSize = lineH * 0.8f
        minutePaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val namePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        namePaint.color = Color.WHITE
        namePaint.textSize = lineH * 0.8f
        var y = startY
        for (e in events.take(8)) {
            canvas.drawText(e.minute, x, y, minutePaint)
            var nameX = x + minutePaint.measureText(e.minute) + lineH * 0.45f
            if (e.isYellow || e.isRed) {
                val icon = Paint(Paint.ANTI_ALIAS_FLAG)
                icon.color = if (e.isRed) Color.parseColor("#FF453A") else Color.parseColor("#FFD60A")
                canvas.drawRect(nameX, y - lineH * 0.7f, nameX + lineH * 0.5f, y - lineH * 0.2f, icon)
                nameX += lineH * 0.7f
            }
            val penalty = if (e.isPenalty) " (P)" else ""
            val ownGoal = if (e.isOwnGoal) " (OG)" else ""
            val who = if (e.player.isBlank()) "-" else e.player
            canvas.drawText((who + penalty + ownGoal).take(20), nameX, y, namePaint)
            y += lineH * 1.25f
        }
    }
}
