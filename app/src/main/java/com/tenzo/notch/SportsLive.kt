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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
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
    val events: List<SportsEvent>,
    val startMs: Long = 0L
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
        if (list.isEmpty()) return "No club or nation selected"
        return "Following: " + list.joinToString(", ") { it.name }
    }
}

// Football scores are read every minute.
private const val FOOTBALL_POLL_MS = 60000L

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
    private var rowRects: List<RectF> = emptyList()
    private var initialized = false
    private val seenGoalKeys = HashSet<String>()
    private val seenMatchIds = HashSet<String>()
    private var liveIds = HashSet<String>()
    private val logoCache = HashMap<String, Bitmap?>()
    private val logoPending = HashSet<String>()
    private val sharpBitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isFilterBitmap = true
    }
    private var focusMatchId = ""
    private var focusUntil = 0L
    // The football match the user picked on the expanded page. It stays until another one is picked.
    private var selectedFootballId = ""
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

    private val notchSansTypeface: Typeface =
        Typeface.create("sans-serif-medium", Typeface.BOLD)
    private val notchSansNormal: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private val density: Float = context.resources.displayMetrics.density
    private val googleLinkRect = RectF()
    // The match whose summary is open on the expanded page. Null means the list of matches is shown.
    private var summaryMatchId: String? = null
    private val summaryBackRect = RectF()
    private val summaryBarPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val summaryTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val googleLinkBg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val googleLinkText = Paint(Paint.ANTI_ALIAS_FLAG)

    // Scores are read every minute while a match is live, every two minutes when one starts soon, and every five minutes
    // otherwise: fewer network calls, so less battery.
    private fun footballIsLive(m: SportsMatch): Boolean = m.state == "in" || m.state.equals("live", ignoreCase = true)

    private fun footballPollDelayMs(): Long {
        if (matches.any { footballIsLive(it) }) return FOOTBALL_POLL_MS
        val now = System.currentTimeMillis()
        val startsSoon = matches.any { !footballIsLive(it) && it.startMs > now && it.startMs - now < 2L * 60 * 60 * 1000L }
        return if (startsSoon) 120000L else 300000L
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!polling) return
            if (isScreenActive()) fetchAll()
            mainHandler.postDelayed(this, footballPollDelayMs())
        }
    }

    fun isEnabled(): Boolean = prefs.getBoolean("sports_mode_enabled", false)

    fun refresh() {
        if (isEnabled()) {
            val list = SportsStore.followed(prefs)
            followedIds = HashSet(list.map { it.id })
            pollLeagues = withDomesticCups(list.flatMap { it.leagues }).distinct()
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

    // Manual refresh from the refresh icon: reads the scores at once and starts the 1-minute timer again.
    fun refreshNow() {
        if (!isEnabled()) return
        val list = SportsStore.followed(prefs)
        followedIds = HashSet(list.map { it.id })
        pollLeagues = withDomesticCups(list.flatMap { it.leagues }).distinct()
        polling = true
        mainHandler.removeCallbacks(pollRunnable)
        fetchAll()
        mainHandler.postDelayed(pollRunnable, FOOTBALL_POLL_MS)
    }

    // Domestic cups and the Europa Conference League are read next to the leagues of the followed clubs,
    // so their cup matches (for example Copa del Rey) show on the notch too.
    private fun withDomesticCups(leagues: List<String>): List<String> {
        val extra = ArrayList<String>()
        // The FIFA Intercontinental Cup (PSG, for example) is not in the league list of any club, so it is always read.
        extra.add("fifa.intercontinental_cup")
        for (league in leagues) {
            when (league) {
                "esp.1" -> extra.add("esp.copa_del_rey")
                "eng.1" -> {
                    extra.add("eng.fa")
                    extra.add("eng.league_cup")
                }
                "ita.1" -> extra.add("ita.coppa_italia")
                "ger.1" -> extra.add("ger.dfb_pokal")
                "fra.1" -> extra.add("fra.coupe_de_france")
                "uefa.champions", "uefa.europa" -> extra.add("uefa.europa.conf")
            }
        }
        return leagues + extra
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
        val sampleMatch = matches.firstOrNull { it.state == "in" } ?: matches.firstOrNull()
        bannerStartMs = System.currentTimeMillis()
        bannerMatchId = sampleMatch?.id ?: ""
        bannerTeam = sampleMatch?.home ?: SportsTeam("", "TST", "Test", "", 0)
        bannerSide = 0
        bannerName = "TEST PLAYER"
        bannerMinute = "00'"
        bannerPenalty = false
        bannerOwn = false
        onFocusSports()
        onChange()
    }

    // Reads every match of the followed clubs and nations (the last 3 days and the next 14 days) for each league.
    private fun fetchAll() {
        val leagueList = pollLeagues
        val ids = HashSet(followedIds)
        if (leagueList.isEmpty() || ids.isEmpty()) {
            matches = emptyList()
            rowRects = emptyList()
            onChange()
            return
        }
        val range = dateRange()
        try {
            executor.execute {
                val collected = ArrayList<SportsMatch>()
                var anyOk = false
                for (league in leagueList) {
                    val base = "https://site.api.espn.com/apis/site/v2/sports/soccer/$league/scoreboard"
                    // The date range brings past and coming matches. If it is refused, the plain list is used.
                    // A time stamp in the address stops any cached copy from being used, so the newest score comes back.
                    val stamp = System.currentTimeMillis()
                    val body = httpText("$base?dates=$range&t=$stamp") ?: httpText("$base?t=$stamp") ?: continue
                    anyOk = true
                    try {
                        for (m in parseLeague(body)) {
                            if (ids.contains(m.home.id) || ids.contains(m.away.id)) {
                                collected.add(m)
                            }
                        }
                    } catch (ignored: Exception) {
                    }
                }
                val ok = anyOk
                val result: List<SportsMatch> = collected.distinctBy { it.id }
                mainHandler.post {
                    if (polling && ok) applyMatches(result)
                }
            }
        } catch (ignored: Exception) {
        }
    }

    private fun httpText(urlStr: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(urlStr).openConnection() as HttpURLConnection
            conn.connectTimeout = 7000
            conn.readTimeout = 7000
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) TenzoNotch")
            if (conn.responseCode !in 200..299) {
                null
            } else {
                conn.inputStream.bufferedReader().use { it.readText() }
            }
        } catch (ignored: Exception) {
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (ignored: Exception) {
            }
        }
    }

    // Date window for the scoreboard: 7 days back to 30 days ahead, written as yyyyMMdd-yyyyMMdd.
    private fun dateRange(): String {
        val fmt = SimpleDateFormat("yyyyMMdd", Locale.US)
        val now = System.currentTimeMillis()
        val day = 86400000L
        return fmt.format(Date(now - 7 * day)) + "-" + fmt.format(Date(now + 30 * day))
    }

    // ESPN kick-off times look like 2026-12-16T15:00Z. Returns milliseconds, or 0 when the time is unknown.
    private fun parseIsoDate(raw: String): Long {
        if (raw.isBlank()) return 0L
        for (pattern in listOf("yyyy-MM-dd'T'HH:mm'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'")) {
            try {
                val fmt = SimpleDateFormat(pattern, Locale.US)
                fmt.timeZone = TimeZone.getTimeZone("UTC")
                val parsed = fmt.parse(raw)
                if (parsed != null) return parsed.time
            } catch (ignored: Exception) {
            }
        }
        return 0L
    }

    // Kick-off time in the phone's own time zone, for example "Sat 18:30".
    private fun startLabel(startMs: Long): String {
        if (startMs <= 0L) return "Upcoming"
        return SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(startMs))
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
                    parseDetails(comp.optJSONArray("details")),
                    parseIsoDate(ev.optString("date", ""))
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
        // A match seen for the first time: the goals it already has are remembered, and no celebration is shown for them.
        // Only a goal scored while the app is watching the match is celebrated.
        for (m in list) {
            if (seenMatchIds.add(m.id)) {
                for (e in m.events) {
                    if (e.isGoal) seenGoalKeys.add(m.id + "|" + e.key)
                }
            }
        }
        val liveNow = list.filter { it.state == "in" }
        val newLive = HashSet<String>()
        for (m in liveNow) {
            newLive.add(m.id)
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
        // Live matches first, then coming matches (earliest first), then finished ones (latest first).
        matches = list.sortedWith(Comparator { a, b ->
            val ra = stateRank(a.state)
            val rb = stateRank(b.state)
            when {
                ra != rb -> ra - rb
                ra == 2 -> b.startMs.compareTo(a.startMs)
                else -> a.startMs.compareTo(b.startMs)
            }
        })
        initialized = true
        onChange()
    }

    private fun stateRank(state: String): Int {
        return when (state) {
            "in" -> 0
            "pre" -> 1
            "post" -> 2
            else -> 3
        }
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

    // The match shown in the collapsed notch on the football page: the picked match, then a live match,
    // then the next match to come, then the latest result.
    private fun displayMatch(now: Long): SportsMatch? {
        matches.firstOrNull { it.id == selectedFootballId }?.let { return it }
        pickMatch(now)?.let { return it }
        return matches.filter { it.state == "pre" }.minByOrNull { it.startMs }
            ?: matches.filter { it.state == "post" }.maxByOrNull { it.startMs }
            ?: matches.firstOrNull()
    }

    private fun pickMatch(now: Long): SportsMatch? {
        val live = matches.filter { it.state == "in" }
        if (live.isEmpty()) return null
        if (now < focusUntil) {
            val focused = live.firstOrNull { it.id == focusMatchId }
            if (focused != null) return focused
        }
        return live.first()
    }

    private fun minuteLabel(m: SportsMatch): String {
        return if (m.clock.isNotBlank()) m.clock else "LIVE"
    }

    private fun emptyText(): String {
        return if (followedIds.isEmpty()) "CHOOSE A TEAM" else "No match found"
    }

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
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (ignored: Exception) {
            return null
        }
    }

    private fun drawLogo(canvas: Canvas, team: SportsTeam?, cx: Float, cy: Float, size: Float, fallback: Int) {
        val bmp = if (team == null) null else logoFor(team.logoUrl)
        val dst = RectF(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
        if (bmp != null && !bmp.isRecycled) {
            val aspect = bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()
            val fitted = if (aspect >= 1f) {
                val drawH = size / aspect
                RectF(dst.left, cy - drawH / 2f, dst.right, cy + drawH / 2f)
            } else {
                val drawW = size * aspect
                RectF(cx - drawW / 2f, dst.top, cx + drawW / 2f, dst.bottom)
            }
            canvas.drawBitmap(bmp, Rect(0, 0, bmp.width, bmp.height), fitted, sharpBitmapPaint)
            return
        }
        val circle = Paint(Paint.ANTI_ALIAS_FLAG)
        circle.color = fallback
        canvas.drawCircle(cx, cy, size / 2f, circle)
        val abbr = team?.abbr ?: ""
        drawCenteredText(canvas, abbr, cx, cy, size * 0.38f, Color.WHITE)
    }

    private fun drawCenteredText(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, normal: Boolean = false) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        p.textSize = size
        p.typeface = if (normal) notchSansNormal else notchSansTypeface
        p.textSkewX = 0f
        p.letterSpacing = 0.03f
        p.textAlign = Paint.Align.CENTER
        p.setShadowLayer(4f, 0f, 1.5f, Color.argb(210, 0, 0, 0))
        val fm = p.fontMetrics
        canvas.drawText(text, x, y - (fm.ascent + fm.descent) / 2f, p)
    }

    fun drawStrip(canvas: Canvas, rect: RectF) {
        val m = pickMatch(System.currentTimeMillis()) ?: return
        val h = rect.height()
        val cy = rect.centerY()
        val bg = Paint(Paint.ANTI_ALIAS_FLAG)
        bg.color = Color.argb(175, 12, 16, 26)
        canvas.drawRoundRect(rect, h / 2f, h / 2f, bg)
        drawLogo(canvas, m.home, rect.left + h * 0.72f, cy, h * 0.76f, Color.parseColor("#0A84FF"))
        drawLogo(canvas, m.away, rect.right - h * 0.72f, cy, h * 0.76f, Color.parseColor("#FF453A"))
        drawCenteredText(canvas, "${m.home.score} - ${m.away.score}", rect.centerX(), cy - h * 0.09f, (11.5f * density).coerceIn(10f, h * 0.34f), Color.WHITE)
        val sub = "${m.home.abbr} | ${minuteLabel(m)} | ${m.away.abbr}"
        drawCenteredText(canvas, sub, rect.centerX(), cy + h * 0.30f, (9.5f * density).coerceIn(8.8f, h * 0.28f), Color.parseColor("#64D2FF"))
    }

    fun drawCompactText(canvas: Canvas, rect: RectF, padX: Float) {
        val m = displayMatch(System.currentTimeMillis()) ?: return
        val h = rect.height()
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.WHITE
        p.textSize = (11.5f * density).coerceIn(10f, h * 0.34f)
        p.typeface = notchSansTypeface
        p.textSkewX = 0f
        p.letterSpacing = 0.03f
        p.setShadowLayer(5f, 0f, 1.5f, Color.argb(220, 0, 0, 0))
        val minute = if (m.clock.isNotBlank()) " ${m.clock}" else ""
        val text = "${m.home.abbr} ${m.home.score}-${m.away.score} ${m.away.abbr}$minute"
        val fm = p.fontMetrics
        canvas.drawText(text, rect.left + padX, rect.centerY() - (fm.ascent + fm.descent) / 2f, p)
    }

    fun drawScorecard(canvas: Canvas, rect: RectF) {
        val m = displayMatch(System.currentTimeMillis())
        if (m == null) {
            drawPlainCenteredText(canvas, emptyText(), rect.centerX(), rect.centerY(), (11f * density).coerceIn(10f, rect.height() * 0.33f), Color.WHITE)
            return
        }
        drawScoreBlocks(canvas, m, rect)
        drawCenteredText(canvas, minuteLabel(m), rect.centerX(), rect.top + rect.height() * 0.85f, (9.5f * density).coerceIn(8.8f, rect.height() * 0.28f), Color.parseColor("#64D2FF"))
    }

    private fun drawScoreBlocks(canvas: Canvas, m: SportsMatch, rect: RectF) {
        drawTeamBlock(canvas, m.home, rect.left + rect.width() * 0.13f, rect, true)
        drawTeamBlock(canvas, m.away, rect.right - rect.width() * 0.13f, rect, false)
    }

    private fun drawTeamBlock(canvas: Canvas, team: SportsTeam, flagX: Float, rect: RectF, isHome: Boolean) {
        val h = rect.height()
        val w = rect.width()
        val flagY = rect.top + h * 0.39f
        val size = (h * 0.48f).coerceAtLeast(22f)
        val fallback = if (isHome) Color.parseColor("#0A84FF") else Color.parseColor("#FF453A")
        drawLogo(canvas, team, flagX, flagY, size, fallback)
        drawScriptText(canvas, clubLabel(team), flagX, rect.top + h * 0.85f, (11.5f * density).coerceIn(10f, h * 0.34f), Color.WHITE)
        val scoreX = if (isHome) flagX + size / 2f + w * 0.03f else flagX - size / 2f - w * 0.03f
        drawSideText(canvas, team.score.toString(), scoreX, flagY, (11.5f * density).coerceIn(10f, h * 0.34f), Color.WHITE, isHome)
    }

    private fun clubLabel(team: SportsTeam): String {
        val abbr = team.abbr.trim().uppercase(Locale.ENGLISH)
        if (abbr.isNotEmpty() && abbr.length <= 4) return abbr
        val name = team.name.trim()
        if (name.isEmpty()) return abbr
        return if (name.length <= 10) name.uppercase(Locale.ENGLISH) else abbr
    }

    private fun drawScriptText(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        p.textSize = size
        p.typeface = notchSansTypeface
        p.textSkewX = 0f
        p.letterSpacing = 0.05f
        p.textAlign = Paint.Align.CENTER
        p.setShadowLayer(4f, 0f, 1.5f, Color.argb(210, 0, 0, 0))
        val fm = p.fontMetrics
        canvas.drawText(text, x, y - (fm.ascent + fm.descent) / 2f, p)
    }

    private fun drawSideText(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, leftAligned: Boolean) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        p.textSize = size
        p.typeface = notchSansTypeface
        p.textSkewX = 0f
        p.letterSpacing = 0.03f
        p.textAlign = if (leftAligned) Paint.Align.LEFT else Paint.Align.RIGHT
        p.setShadowLayer(4f, 0f, 1.5f, Color.argb(210, 0, 0, 0))
        val fm = p.fontMetrics
        canvas.drawText(text, x, y - (fm.ascent + fm.descent) / 2f, p)
    }

    fun drawBanner(canvas: Canvas, rect: RectF) {
        if (!isBannerActive()) return
        val elapsed = System.currentTimeMillis() - bannerStartMs
        val h = rect.height()
        val w = rect.width()
        val m = matches.firstOrNull { it.id == bannerMatchId && it.state == "in" }
        if (m != null) {
            drawScoreBlocks(canvas, m, rect)
        }
        if (elapsed < fireworksMs) {
            val flagX = if (bannerSide == 0) rect.left + w * 0.13f else rect.right - w * 0.13f
            drawFireworks(canvas, flagX, rect.top + h * 0.4f, h * 0.5f, elapsed)
        }
        val who = if (bannerName.isEmpty()) "" else " $bannerName"
        val penalty = if (bannerPenalty) " (P)" else ""
        val kind = if (bannerOwn) "OWN GOAL" else "GOAL"
        val label = (kind + who + penalty + " " + bannerMinute).trim()
        drawCenteredText(canvas, label, rect.centerX(), rect.top + h * 0.42f, (9.5f * density).coerceIn(8.8f, h * 0.28f), Color.parseColor("#FFD60A"))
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
                canvas.drawCircle(sx, sy, 2.2f * (1f - p * 0.5f) + 0.6f, paint)
            }
        }
    }

    fun drawExpanded(canvas: Canvas, rect: RectF) {
        // A match summary is open: it replaces the list until the back button is pressed.
        val openId = summaryMatchId
        val openMatch = if (openId == null) null else matches.firstOrNull { it.id == openId }
        if (openId != null && openMatch == null) summaryMatchId = null
        if (openMatch != null) {
            drawFootballSummary(canvas, rect, openMatch)
            return
        }
        // The Google bar sits at the bottom, with the same size and spacing as the cricket card.
        val linkH = 17f * density
        val mainBottom = (rect.bottom - linkH - 4f * density).coerceAtLeast(rect.top + 28f * density)
        drawGoogleLinkBar(canvas, rect.left, mainBottom + 2f * density, rect.right, rect.bottom)
        val listRect = RectF(rect.left, rect.top, rect.right, mainBottom)
        val message = when {
            !isEnabled() -> "SPORTS MODE IS OFF"
            followedIds.isEmpty() -> "CHOOSE A TEAM"
            matches.isEmpty() -> "No match found for your teams"
            else -> ""
        }
        if (message.isNotEmpty()) {
            rowRects = emptyList()
            drawPlainCenteredText(canvas, message, rect.centerX(), listRect.centerY(), 12f * density, Color.WHITE)
            return
        }
        // Every match of the followed clubs and nations: live first, then coming matches, then finished ones.
        val rows = matches.map { footballRow(it) }
        rowRects = SportsRows.draw(canvas, listRect, rows, density, notchSansTypeface, notchSansNormal)
    }

    // One football match as a row: the two clubs, the score or kick-off time in the middle, and the status line.
    private fun footballRow(m: SportsMatch): SportsRow {
        val live = m.state == "in"
        val finished = m.state == "post"
        return SportsRow(
            leftName = m.home.abbr.ifBlank { m.home.name.take(3).uppercase(Locale.ENGLISH) },
            rightName = m.away.abbr.ifBlank { m.away.name.take(3).uppercase(Locale.ENGLISH) },
            leftSub = "",
            rightSub = "",
            centerText = if (m.state == "pre") "vs" else "${m.home.score} - ${m.away.score}",
            centerIsScore = m.state != "pre",
            status = when {
                live -> minuteLabel(m)
                finished -> "FT"
                else -> startLabel(m.startMs)
            },
            statusColor = when {
                live -> Color.parseColor("#30D158")
                finished -> Color.parseColor("#8E8E93")
                else -> Color.parseColor("#64D2FF")
            },
            isLive = live,
            leftLogo = if (m.home.logoUrl.isBlank()) null else logoFor(m.home.logoUrl),
            rightLogo = if (m.away.logoUrl.isBlank()) null else logoFor(m.away.logoUrl),
            leftColor = Color.parseColor("#0A84FF"),
            rightColor = Color.parseColor("#FF453A")
        )
    }

    // Taps on the Google bar open the match summary. A tap on one match row opens the summary of that match.
    fun handleExpandedTap(x: Float, y: Float): Boolean {
        // A summary is open: back returns to the list, and the web button opens the summary in the browser.
        val openId = summaryMatchId
        if (openId != null) {
            if (summaryBackRect.width() > 0f && summaryBackRect.contains(x, y)) {
                summaryMatchId = null
                onChange()
                return true
            }
            if (googleLinkRect.width() > 0f && googleLinkRect.contains(x, y)) {
                matches.firstOrNull { it.id == openId }?.let { m ->
                    openGoogleQuery("${m.home.name} vs ${m.away.name} football match")
                }
            }
            return true
        }
        if (googleLinkRect.width() > 0f && googleLinkRect.contains(x, y)) {
            val m = pickMatch(System.currentTimeMillis())
            if (m != null) {
                openGoogleQuery("${m.home.name} vs ${m.away.name} football live score summary")
            } else {
                val names = SportsStore.followed(prefs).joinToString(" ") { it.name }.ifBlank { "football" }
                openGoogleQuery("$names live football score summary")
            }
            return true
        }
        val index = rowRects.indexOfFirst { it.contains(x, y) }
        if (index >= 0 && index < matches.size) {
            summaryMatchId = matches[index].id
            selectedFootballId = matches[index].id
            onChange()
            return true
        }
        return false
    }

    private fun openGoogleQuery(query: String) {
        try {
            GoogleSummaryActivity.open(context, query)
        } catch (ignored: Exception) {
        }
    }

    // Paints of the football summary: the dots and cards of the events, and their text.
    private val summaryDotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val eventTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    // Summary of one football match, drawn inside the notch the way Google shows it: the two clubs with their logos
    // and the score at the top, and under each club its own goals and cards (home on the left, away on the right).
    // The bottom bar goes back to the list (left) or opens the web summary (right).
    private fun drawFootballSummary(canvas: Canvas, rect: RectF, m: SportsMatch) {
        val d = density
        val barTop = (rect.bottom - 17f * d).coerceAtLeast(rect.top + 40f * d)
        val mainBottom = barTop - 4f * d
        val midX = rect.left + (rect.right - rect.left) * 0.46f
        summaryBackRect.set(rect.left, barTop, midX - 3f * d, rect.bottom)
        googleLinkRect.set(midX + 3f * d, barTop, rect.right, rect.bottom)
        summaryBarPaint.color = Color.argb(65, 10, 132, 255)
        canvas.drawRoundRect(summaryBackRect, 8f * d, 8f * d, summaryBarPaint)
        canvas.drawRoundRect(googleLinkRect, 8f * d, 8f * d, summaryBarPaint)
        drawSummaryBarLabel(canvas, summaryBackRect, "\u2039 All matches", d)
        drawSummaryBarLabel(canvas, googleLinkRect, "Google Summary \u2192", d)

        val cx = (rect.left + rect.right) / 2f
        val maxW = rect.width() - 16f * d
        val grey = Color.parseColor("#8E8E93")
        val homeName = m.home.abbr.ifBlank { m.home.name.take(3).uppercase(Locale.ENGLISH) }
        val awayName = m.away.abbr.ifBlank { m.away.name.take(3).uppercase(Locale.ENGLISH) }

        val status = when (m.state) {
            "in" -> minuteLabel(m)
            "post" -> "FT"
            else -> startLabel(m.startMs)
        }
        drawSummaryText(canvas, status, cx, rect.top + 11f * d, 9.4f * d, grey, false, true, maxW)

        // The logos on the two sides, the score between them, and the short names under the logos.
        val logoSize = 26f * d
        val logoTop = rect.top + 17f * d
        val logoCy = logoTop + logoSize / 2f
        val homeCx = rect.left + 12f * d + logoSize / 2f
        val awayCx = rect.right - 12f * d - logoSize / 2f
        drawLogo(canvas, m.home, homeCx, logoCy, logoSize, Color.parseColor("#0A84FF"))
        drawLogo(canvas, m.away, awayCx, logoCy, logoSize, Color.parseColor("#FF453A"))
        val scoreText = if (m.state == "pre") "vs" else m.home.score.toString() + "  -  " + m.away.score.toString()
        val scoreW = (maxW - (logoSize + 24f * d) * 2f).coerceAtLeast(40f * d)
        drawSummaryText(canvas, scoreText, cx, logoCy + 5f * d, 17f * d, Color.WHITE, true, true, scoreW)
        val nameW = (logoSize + 14f * d).coerceAtLeast(30f * d)
        drawSummaryText(canvas, homeName, homeCx, logoTop + logoSize + 10f * d, 9.2f * d, Color.WHITE, true, true, nameW)
        drawSummaryText(canvas, awayName, awayCx, logoTop + logoSize + 10f * d, 9.2f * d, Color.WHITE, true, true, nameW)

        // Goals and cards of each club, in its own column.
        val eventTop = logoTop + logoSize + 22f * d
        val lineStep = 12.5f * d
        val maxLines = ((mainBottom - eventTop) / lineStep).toInt().coerceAtLeast(0)
        val homeEvents = m.events.filter { it.teamId == m.home.id && (it.isGoal || it.isYellow || it.isRed) }
        val awayEvents = m.events.filter { it.teamId == m.away.id && (it.isGoal || it.isYellow || it.isRed) }
        if (homeEvents.isEmpty() && awayEvents.isEmpty()) {
            if (maxLines >= 1) {
                drawSummaryText(canvas, "No goals or cards yet", cx, eventTop + 9f * d, 9.4f * d, grey, false, true, maxW)
            }
            return
        }
        val colW = (rect.width() - 24f * d) / 2f
        drawEventsColumn(canvas, homeEvents, rect.left + 10f * d, eventTop, lineStep, maxLines, colW, d, false)
        drawEventsColumn(canvas, awayEvents, rect.right - 10f * d, eventTop, lineStep, maxLines, colW, d, true)
    }

    // One club's events in its own column: a dot for a goal, a small card for a yellow or red card, then the player and
    // the minute. The away column is right-aligned, so both columns face the middle.
    private fun drawEventsColumn(
        canvas: Canvas,
        events: List<SportsEvent>,
        edgeX: Float,
        top: Float,
        lineStep: Float,
        maxLines: Int,
        colW: Float,
        d: Float,
        rightAligned: Boolean
    ) {
        if (maxLines <= 0 || events.isEmpty()) return
        // When there are more events than lines, the latest ones are shown.
        val shown = if (events.size > maxLines) events.takeLast(maxLines) else events
        var y = top + 9f * d
        for (e in shown) {
            val iconX = if (rightAligned) edgeX - 4.5f * d else edgeX + 4.5f * d
            val textX = if (rightAligned) edgeX - 13f * d else edgeX + 13f * d
            if (e.isGoal) {
                summaryDotPaint.color = if (e.isOwnGoal) Color.parseColor("#FF453A") else Color.WHITE
                canvas.drawCircle(iconX, y - 3f * d, 4f * d, summaryDotPaint)
            } else if (e.isRed) {
                summaryDotPaint.color = Color.parseColor("#FF453A")
                canvas.drawRoundRect(RectF(iconX - 3f * d, y - 7f * d, iconX + 3f * d, y + 1f * d), 1.2f * d, 1.2f * d, summaryDotPaint)
            } else {
                summaryDotPaint.color = Color.parseColor("#FFD60A")
                canvas.drawRoundRect(RectF(iconX - 3f * d, y - 7f * d, iconX + 3f * d, y + 1f * d), 1.2f * d, 1.2f * d, summaryDotPaint)
            }
            val minute = e.minute.trim().let { if (it.isEmpty() || it.endsWith("'")) it else it + "'" }
            val tag = when {
                e.isOwnGoal -> " (OG)"
                e.isPenalty -> " (P)"
                else -> ""
            }
            val label = e.player.ifBlank { "Goal" } + "  " + minute + tag
            val color = when {
                e.isRed -> Color.parseColor("#FF9F9F")
                e.isYellow -> Color.parseColor("#FFE58A")
                else -> Color.WHITE
            }
            drawEventText(canvas, label, textX, y, 9.6f * d, color, rightAligned, colW - 14f * d)
            y += lineStep
        }
    }

    // Text for the events: left-aligned at x, or right-aligned so that its end sits at x.
    private fun drawEventText(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, rightAligned: Boolean, maxWidth: Float) {
        eventTextPaint.typeface = notchSansNormal
        eventTextPaint.textSize = size
        eventTextPaint.color = color
        eventTextPaint.textAlign = Paint.Align.LEFT
        val fitted = fitText(text, eventTextPaint, maxWidth.coerceAtLeast(20f))
        val w = eventTextPaint.measureText(fitted)
        canvas.drawText(fitted, if (rightAligned) x - w else x, y, eventTextPaint)
    }

    private fun drawSummaryText(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, bold: Boolean, center: Boolean, maxWidth: Float) {
        summaryTextPaint.typeface = if (bold) notchSansTypeface else notchSansNormal
        summaryTextPaint.textSize = size
        summaryTextPaint.textAlign = if (center) Paint.Align.CENTER else Paint.Align.LEFT
        summaryTextPaint.color = color
        val shown = fitText(text, summaryTextPaint, maxWidth.coerceAtLeast(4f))
        canvas.drawText(shown, x, y, summaryTextPaint)
    }

    // Shortens a line with "..." so that it fits in maxWidth. Works with a plain Paint.
    private fun fitText(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        val dots = "..."
        var end = text.length
        while (end > 0 && paint.measureText(text.substring(0, end) + dots) > maxWidth) {
            end--
        }
        return text.substring(0, end) + dots
    }

    private fun drawSummaryBarLabel(canvas: Canvas, rect: RectF, text: String, d: Float) {
        drawSummaryText(canvas, text, rect.centerX(), rect.centerY() + 3.2f * d, 9.4f * d, Color.parseColor("#64D2FF"), true, true, rect.width() - 6f * d)
    }

    // Same look as the cricket "Google Match Summary" bar.
    private fun drawGoogleLinkBar(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float) {
        googleLinkRect.set(left, top, right, bottom)
        googleLinkBg.color = Color.argb(65, 10, 132, 255)
        canvas.drawRoundRect(googleLinkRect, 8f * density, 8f * density, googleLinkBg)
        googleLinkText.typeface = notchSansTypeface
        googleLinkText.textSize = 9.4f * density
        googleLinkText.textAlign = Paint.Align.CENTER
        googleLinkText.color = Color.parseColor("#64D2FF")
        canvas.drawText("Google Match Summary →", googleLinkRect.centerX(), googleLinkRect.centerY() + 3.2f * density, googleLinkText)
    }

    // Plain bold text in the same style as the cricket "No live match" line (no shadow).
    private fun drawPlainCenteredText(canvas: Canvas, text: String, x: Float, centerY: Float, size: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        p.textSize = size
        p.typeface = notchSansTypeface
        p.textAlign = Paint.Align.CENTER
        val fm = p.fontMetrics
        canvas.drawText(text, x, centerY - (fm.ascent + fm.descent) / 2f, p)
    }

    private fun drawEventColumn(
        canvas: Canvas,
        events: List<SportsEvent>,
        x: Float,
        startY: Float,
        lineH: Float,
        minuteColor: Int,
        maxRows: Int
    ) {
        val minutePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        minutePaint.color = minuteColor
        minutePaint.textSize = 9.5f * density
        minutePaint.typeface = notchSansTypeface
        minutePaint.setShadowLayer(3f, 0f, 1f, Color.argb(200, 0, 0, 0))
        val namePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        namePaint.color = Color.WHITE
        namePaint.textSize = 9.5f * density
        namePaint.typeface = notchSansNormal
        namePaint.setShadowLayer(3f, 0f, 1f, Color.argb(200, 0, 0, 0))
        var y = startY
        for (e in events.take(maxRows)) {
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
            y += lineH * 1.28f
        }
    }
}
