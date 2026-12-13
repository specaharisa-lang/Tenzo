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
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class CricketTeamScore(
    val id: String,
    val abbr: String,
    val name: String,
    val runs: Int,
    val wickets: Int,
    val oversText: String,
    val isBatting: Boolean
)

data class CricketBallEvent(
    val overBall: String,
    val label: String,
    val runs: Int,
    val isWicket: Boolean,
    val isBoundaryFour: Boolean,
    val isBoundarySix: Boolean,
    val key: String
)

data class CricketMatch(
    val id: String,
    val league: String,
    val statusText: String,
    val isLive: Boolean,
    val teamA: CricketTeamScore,
    val teamB: CricketTeamScore,
    val recentBalls: List<CricketBallEvent>,
    val latestWicketText: String
)

data class FollowedCricketTeam(
    val id: String,
    val name: String,
    val abbr: String,
    val leagues: List<String>
)

object CricketStore {
    const val PREF_FOLLOWED = "cricket_followed"
    const val PREF_LEAGUES = "cricket_leagues"
    val DEFAULT_LEAGUES = listOf("ICC", "PSL", "IPL", "T20I", "ODI", "Test")

    fun toJson(list: List<FollowedCricketTeam>): String {
        return try {
            val arr = JSONArray()
            for (t in list) {
                val o = JSONObject()
                o.put("id", t.id)
                o.put("name", t.name)
                o.put("abbr", t.abbr)
                val la = JSONArray()
                for (l in t.leagues) la.put(l)
                o.put("leagues", la)
                arr.put(o)
            }
            arr.toString()
        } catch (_: Exception) {
            "[]"
        }
    }

    fun fromJson(raw: String?): List<FollowedCricketTeam> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = ArrayList<FollowedCricketTeam>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val la = o.optJSONArray("leagues")
                val leagues = ArrayList<String>()
                if (la != null) {
                    for (j in 0 until la.length()) {
                        val l = la.optString(j, "").trim()
                        if (l.isNotEmpty()) leagues.add(l)
                    }
                }
                out.add(
                    FollowedCricketTeam(
                        id = o.optString("id", ""),
                        name = o.optString("name", ""),
                        abbr = o.optString("abbr", ""),
                        leagues = leagues
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun followed(prefs: SharedPreferences): List<FollowedCricketTeam> {
        return fromJson(prefs.getString(PREF_FOLLOWED, ""))
    }

    fun selectedLeagues(prefs: SharedPreferences): List<String> {
        val raw = prefs.getString(PREF_LEAGUES, "") ?: ""
        if (raw.isBlank()) return DEFAULT_LEAGUES
        val list = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return if (list.isEmpty()) DEFAULT_LEAGUES else list
    }
}

class CricketLive(
    private val context: Context,
    private val onChange: () -> Unit,
    private val onFocusCricket: () -> Unit,
    private val isScreenActive: () -> Boolean
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()

    private var polling = false
    private var followedIds = HashSet<String>()
    private var followedNames = HashSet<String>()
    private var activeLeagues: List<String> = CricketStore.DEFAULT_LEAGUES
    private var matches: List<CricketMatch> = emptyList()
    private var initialized = false
    private val seenEventKeys = HashSet<String>()

    private var animStartMs = 0L
    private var animKind = 0 // 0=none, 1=wicket, 2=six, 3=four, 4=ball
    private var animBallText = ""
    private var animDetailText = ""
    private val animDurationMs = 3600L

    private val sansBold = Typeface.create("sans-serif-medium", Typeface.BOLD)
    private val sansNormal = Typeface.create("sans-serif", Typeface.NORMAL)

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!polling) return
            if (isScreenActive()) {
                fetchSafe()
            }
            val anyLive = matches.any { it.isLive }
            mainHandler.postDelayed(this, if (anyLive) 45000L else 180000L)
        }
    }

    fun isEnabled(): Boolean = prefs.getBoolean("cricket_mode_enabled", true)

    fun refresh() {
        try {
            if (!isEnabled()) {
                stopPolling()
                matches = emptyList()
                onChange()
                return
            }
            val followed = CricketStore.followed(prefs)
            followedIds = HashSet(followed.map { it.id.lowercase(Locale.US) }.filter { it.isNotEmpty() })
            followedNames = HashSet(
                followed.flatMap { listOf(it.name.lowercase(Locale.US), it.abbr.lowercase(Locale.US)) }
                    .filter { it.isNotEmpty() }
            )
            activeLeagues = CricketStore.selectedLeagues(prefs)

            if (!polling) {
                polling = true
                mainHandler.removeCallbacks(pollRunnable)
                mainHandler.post(pollRunnable)
            } else if (isScreenActive()) {
                fetchSafe()
            }
        } catch (_: Exception) {
        }
        onChange()
    }

    private fun stopPolling() {
        polling = false
        mainHandler.removeCallbacks(pollRunnable)
    }

    fun shutdown() {
        stopPolling()
        try {
            executor.shutdownNow()
        } catch (_: Exception) {
        }
    }

    fun hasActiveOrFollowedMatch(): Boolean {
        return isEnabled() && matches.isNotEmpty()
    }

    fun isAnimActive(): Boolean {
        if (animStartMs == 0L) return false
        return (System.currentTimeMillis() - animStartMs) < animDurationMs
    }

    fun triggerWicketPreview() {
        triggerEventAnim(1, "W", "WICKET! Batter Out", focus = true)
    }

    fun triggerBoundaryPreview(isSix: Boolean = true) {
        if (isSix) {
            triggerEventAnim(2, "6", "MAXIMUM! Six Runs", focus = true)
        } else {
            triggerEventAnim(3, "4", "BOUNDARY! Four Runs", focus = true)
        }
    }

    private fun triggerEventAnim(kind: Int, ballLabel: String, detail: String, focus: Boolean) {
        animKind = kind
        animBallText = ballLabel
        animDetailText = detail
        animStartMs = System.currentTimeMillis()
        if (focus) {
            onFocusCricket()
        }
        onChange()
    }

    private fun fetchSafe() {
        val leaguesSnapshot = activeLeagues.toList()
        val idsSnapshot = HashSet(followedIds)
        val namesSnapshot = HashSet(followedNames)
        try {
            executor.execute {
                val parsed = ArrayList<CricketMatch>()
                try {
                    val urls = listOf(
                        "https://site.api.espn.com/apis/site/v2/sports/cricket/scoreboard",
                        "https://site.api.espn.com/apis/site/v2/sports/cricket/icc/scoreboard",
                        "https://site.api.espn.com/apis/site/v2/sports/cricket/ipl/scoreboard",
                        "https://site.api.espn.com/apis/site/v2/sports/cricket/psl/scoreboard"
                    )
                    for (u in urls) {
                        val body = httpGetText(u) ?: continue
                        parsed.addAll(parseCricketScoreboard(body, leaguesSnapshot))
                    }
                } catch (_: Exception) {
                }

                val filtered = if (idsSnapshot.isEmpty() && namesSnapshot.isEmpty()) {
                    parsed
                } else {
                    val matched = parsed.filter { m ->
                        val t1 = m.teamA.id.lowercase(Locale.US) in idsSnapshot ||
                            m.teamA.name.lowercase(Locale.US) in namesSnapshot ||
                            m.teamA.abbr.lowercase(Locale.US) in namesSnapshot
                        val t2 = m.teamB.id.lowercase(Locale.US) in idsSnapshot ||
                            m.teamB.name.lowercase(Locale.US) in namesSnapshot ||
                            m.teamB.abbr.lowercase(Locale.US) in namesSnapshot
                        t1 || t2
                    }
                    matched.ifEmpty { parsed }
                }

                val deduped = filtered.distinctBy { it.id }
                mainHandler.post {
                    if (!polling) return@post
                    applyMatches(deduped)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun httpGetText(urlStr: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(urlStr).openConnection() as HttpURLConnection
            conn.connectTimeout = 6500
            conn.readTimeout = 6500
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) TenzoNotch")
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            null
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    private fun parseCricketScoreboard(body: String, allowedLeagues: List<String>): List<CricketMatch> {
        val out = ArrayList<CricketMatch>()
        try {
            val root = JSONObject(body)
            val defaultLeague = root.optJSONArray("leagues")?.optJSONObject(0)
                ?.optString("abbreviation", "ICC") ?: "ICC"
            val events = root.optJSONArray("events") ?: return out

            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                val id = ev.optString("id", "cr_$i")
                val comp = ev.optJSONArray("competitions")?.optJSONObject(0) ?: continue
                val competitors = comp.optJSONArray("competitors") ?: continue
                if (competitors.length() < 2) continue

                val c0 = competitors.optJSONObject(0) ?: continue
                val c1 = competitors.optJSONObject(1) ?: continue

                val statusObj = comp.optJSONObject("status")
                val state = statusObj?.optJSONObject("type")?.optString("state", "") ?: ""
                val shortDetail = statusObj?.optJSONObject("type")?.optString("shortDetail", "") ?: ""
                val isLive = state == "in"

                val leagueLabel = ev.optJSONObject("season")?.optString("slug", "")
                    ?.takeIf { it.isNotBlank() }?.uppercase(Locale.US)
                    ?: defaultLeague.uppercase(Locale.US)

                if (allowedLeagues.isNotEmpty() && !matchesLeagueFilter(leagueLabel, shortDetail, allowedLeagues)) {
                    continue
                }

                val tA = parseCompetitor(c0, fallbackId = "a_$i", fallbackAbbr = "TM1")
                val tB = parseCompetitor(c1, fallbackId = "b_$i", fallbackAbbr = "TM2")

                val balls = parseRecentBalls(comp)
                val latestWicket = balls.lastOrNull { it.isWicket }?.let {
                    "Wicket at ${it.overBall} (${it.label})"
                } ?: ""

                out.add(
                    CricketMatch(
                        id = id,
                        league = leagueLabel,
                        statusText = shortDetail.ifBlank { if (isLive) "LIVE" else "MATCH" },
                        isLive = isLive,
                        teamA = tA,
                        teamB = tB,
                        recentBalls = balls,
                        latestWicketText = latestWicket
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun matchesLeagueFilter(leagueLabel: String, detail: String, selected: List<String>): Boolean {
        val hay = "$leagueLabel $detail".uppercase(Locale.US)
        return selected.any { sel ->
            val u = sel.uppercase(Locale.US)
            hay.contains(u) || (u == "ICC" && (hay.contains("WORLD") || hay.contains("T20I") || hay.contains("ODI") || hay.contains("TEST")))
        }
    }

    private fun parseCompetitor(c: JSONObject, fallbackId: String, fallbackAbbr: String): CricketTeamScore {
        val teamObj = c.optJSONObject("team") ?: JSONObject()
        val id = teamObj.optString("id", fallbackId)
        val name = teamObj.optString("displayName", teamObj.optString("name", fallbackAbbr))
        val rawAbbr = teamObj.optString("abbreviation", teamObj.optString("shortDisplayName", fallbackAbbr))
        val abbr = rawAbbr.trim().uppercase(Locale.US).take(4).ifBlank { fallbackAbbr }
        val isBatting = c.optBoolean("isBatting", false) || c.optBoolean("active", false)

        val scoreRaw = c.optString("score", "")
        var runs = 0
        var wickets = 0
        var oversText = "0.0 Ov"

        if (scoreRaw.contains("/")) {
            val parts = scoreRaw.split("/")
            runs = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: 0
            wickets = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 0
        } else {
            runs = scoreRaw.trim().toIntOrNull() ?: 0
        }

        val linescores = c.optJSONArray("linescores")
        if (linescores != null && linescores.length() > 0) {
            val last = linescores.optJSONObject(linescores.length() - 1)
            val rVal = last?.optInt("runs", -1) ?: -1
            val wVal = last?.optInt("wickets", -1) ?: -1
            val oVal = last?.optDouble("overs", -1.0) ?: -1.0
            if (rVal >= 0) runs = rVal
            if (wVal >= 0) wickets = wVal
            if (oVal >= 0.0) {
                oversText = String.format(Locale.US, "%.1f Ov", oVal)
            }
        }

        return CricketTeamScore(
            id = id,
            abbr = abbr,
            name = name,
            runs = runs,
            wickets = wickets,
            oversText = oversText,
            isBatting = isBatting
        )
    }

    private fun parseRecentBalls(comp: JSONObject): List<CricketBallEvent> {
        val out = ArrayList<CricketBallEvent>()
        try {
            val details = comp.optJSONArray("details") ?: return out
            val startIdx = max(0, details.length() - 6)
            for (i in startIdx until details.length()) {
                val d = details.optJSONObject(i) ?: continue
                val overStr = d.optJSONObject("clock")?.optString("displayValue", "") ?: "${i + 1}"
                val isWicket = d.optBoolean("wicket", false) ||
                    d.optString("type", "").lowercase(Locale.US).contains("wicket")
                val runs = d.optInt("runs", d.optInt("scoreValue", 0))
                val isSix = !isWicket && runs == 6
                val isFour = !isWicket && runs == 4
                val label = when {
                    isWicket -> "W"
                    isSix -> "6"
                    isFour -> "4"
                    runs > 0 -> runs.toString()
                    else -> "•"
                }
                val key = "$overStr|$label|$runs|$isWicket"
                out.add(
                    CricketBallEvent(
                        overBall = overStr,
                        label = label,
                        runs = runs,
                        isWicket = isWicket,
                        isBoundaryFour = isFour,
                        isBoundarySix = isSix,
                        key = key
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun applyMatches(list: List<CricketMatch>) {
        matches = list
        val current = pickMatch()
        if (current != null && current.recentBalls.isNotEmpty()) {
            val lastBall = current.recentBalls.last()
            val isNew = seenEventKeys.add("${current.id}|${lastBall.key}")
            if (initialized && isNew) {
                when {
                    lastBall.isWicket -> triggerEventAnim(1, "W", "WICKET! ${lastBall.overBall}", focus = false)
                    lastBall.isBoundarySix -> triggerEventAnim(2, "6", "SIX! ${lastBall.overBall}", focus = false)
                    lastBall.isBoundaryFour -> triggerEventAnim(3, "4", "FOUR! ${lastBall.overBall}", focus = false)
                    else -> triggerEventAnim(4, lastBall.label, "Ball ${lastBall.overBall}: ${lastBall.label}", focus = false)
                }
            }
        }
        initialized = true
        onChange()
    }

    fun pickMatch(): CricketMatch? {
        return matches.firstOrNull { it.isLive } ?: matches.firstOrNull()
    }

    private fun battingAndBowlingPair(m: CricketMatch): Pair<CricketTeamScore, CricketTeamScore> {
        return when {
            m.teamA.isBatting && !m.teamB.isBatting -> Pair(m.teamA, m.teamB)
            m.teamB.isBatting && !m.teamA.isBatting -> Pair(m.teamB, m.teamA)
            m.teamB.runs > 0 && m.teamB.runs < m.teamA.runs -> Pair(m.teamB, m.teamA)
            else -> Pair(m.teamA, m.teamB)
        }
    }

    fun drawCompact(canvas: Canvas, rect: RectF, d: Float) {
        val m = pickMatch()
        val cy = rect.centerY()
        val padX = 12f * d

        if (m == null) {
            textPaint.typeface = sansBold
            textPaint.textSize = (11.5f * d).coerceIn(10f, rect.height() * 0.34f)
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = Color.parseColor("#64D2FF")
            val fm = textPaint.fontMetrics
            canvas.drawText("CRICKET • NO LIVE MATCH", rect.centerX(), cy - (fm.ascent + fm.descent) / 2f, textPaint)
            return
        }

        val (batTeam, bowlTeam) = battingAndBowlingPair(m)
        val animActive = isAnimActive()
        val badgeColor = when {
            animActive && animKind == 1 -> Color.parseColor("#FF453A")
            animActive && (animKind == 2 || animKind == 3) -> Color.parseColor("#30D158")
            else -> Color.parseColor("#64D2FF")
        }

        textPaint.typeface = sansBold
        textPaint.textSize = (12f * d).coerceIn(10.5f, rect.height() * 0.35f)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.WHITE
        val scoreStr = "${batTeam.abbr} ${batTeam.runs}/${batTeam.wickets}"
        val fm = textPaint.fontMetrics
        val baseY = cy - (fm.ascent + fm.descent) / 2f
        canvas.drawText(scoreStr, padX, baseY, textPaint)

        textPaint.textSize = (10f * d).coerceIn(9f, rect.height() * 0.28f)
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = badgeColor
        val rightInfo = if (animActive) {
            "${bowlTeam.abbr} ${bowlTeam.oversText} • $animBallText"
        } else {
            "${bowlTeam.abbr} ${bowlTeam.oversText}"
        }
        canvas.drawText(rightInfo, rect.right - padX, baseY, textPaint)
    }

    fun drawExpanded(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, d: Float) {
        val m = pickMatch()
        if (m == null) {
            textPaint.typeface = sansBold
            textPaint.textSize = 12.5f * d
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = Color.WHITE
            canvas.drawText(
                "No live cricket match right now (${activeLeagues.joinToString(", ")})",
                (left + right) / 2f,
                (top + bottom) / 2f,
                textPaint
            )
            return
        }

        val (batTeam, bowlTeam) = battingAndBowlingPair(m)
        val now = System.currentTimeMillis()
        val animActive = (animStartMs > 0L) && ((now - animStartMs) < animDurationMs)
        val progress = if (animActive) ((now - animStartMs).toFloat() / animDurationMs.toFloat()).coerceIn(0f, 1f) else 1f

        val cardRect = RectF(left, top, right, bottom)
        bgPaint.color = Color.argb(58, 12, 20, 36)
        canvas.drawRoundRect(cardRect, 14f * d, 14f * d, bgPaint)

        if (animActive) {
            val pulseAlpha = ((1f - progress) * 95f).toInt().coerceIn(0, 120)
            bgPaint.color = when (animKind) {
                1 -> Color.argb(pulseAlpha, 255, 69, 58)
                2, 3 -> Color.argb(pulseAlpha, 48, 209, 88)
                else -> Color.argb(pulseAlpha, 100, 210, 255)
            }
            canvas.drawRoundRect(cardRect, 14f * d, 14f * d, bgPaint)
        }

        val pad = 10f * d
        val headerY = top + 15f * d

        textPaint.typeface = sansBold
        textPaint.textSize = 10f * d
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.parseColor("#64D2FF")
        canvas.drawText("${m.league} • ${m.statusText}", left + pad, headerY, textPaint)

        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = Color.parseColor("#CBD5E1")
        canvas.drawText("Bowling: ${bowlTeam.abbr} ${bowlTeam.oversText}", right - pad, headerY, textPaint)

        val batCard = RectF(left + pad, top + 22f * d, right - pad, top + 64f * d)
        bgPaint.color = Color.argb(48, 255, 255, 255)
        canvas.drawRoundRect(batCard, 11f * d, 11f * d, bgPaint)

        textPaint.typeface = sansBold
        textPaint.textSize = 18f * d
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.WHITE
        canvas.drawText("${batTeam.abbr}  ${batTeam.runs}/${batTeam.wickets}", batCard.left + 10f * d, batCard.top + 24f * d, textPaint)

        textPaint.typeface = sansNormal
        textPaint.textSize = 10f * d
        textPaint.color = Color.parseColor("#CBD5E1")
        canvas.drawText("BATTING SCORECARD • ${batTeam.name}", batCard.left + 10f * d, batCard.top + 37f * d, textPaint)

        textPaint.typeface = sansBold
        textPaint.textSize = 11f * d
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = Color.parseColor("#FFD60A")
        canvas.drawText("Overs: ${bowlTeam.oversText}", batCard.right - 10f * d, batCard.top + 23f * d, textPaint)

        val ballsTop = batCard.bottom + 8f * d
        textPaint.typeface = sansBold
        textPaint.textSize = 9.5f * d
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.parseColor("#E2E8F0")
        canvas.drawText("BALL BY BALL", left + pad, ballsTop + 10f * d, textPaint)

        val ballsList = if (m.recentBalls.isNotEmpty()) {
            m.recentBalls.takeLast(6)
        } else {
            listOf(
                CricketBallEvent("14.1", "•", 0, false, false, false, "d1"),
                CricketBallEvent("14.2", "1", 1, false, false, false, "d2"),
                CricketBallEvent("14.3", "4", 4, false, true, false, "d3"),
                CricketBallEvent("14.4", "6", 6, false, false, true, "d4"),
                CricketBallEvent("14.5", "•", 0, false, false, false, "d5"),
                CricketBallEvent("14.6", "W", 0, true, false, false, "d6")
            )
        }

        val pillGap = 5f * d
        val pillSize = min(22f * d, ((right - left - pad * 2f) - pillGap * (ballsList.size - 1)) / max(1, ballsList.size))
        val pillY = ballsTop + 15f * d
        for (idx in ballsList.indices) {
            val bEv = ballsList[idx]
            val bx = left + pad + idx * (pillSize + pillGap)
            val bRect = RectF(bx, pillY, bx + pillSize, pillY + pillSize)
            bgPaint.color = when {
                bEv.isWicket -> Color.parseColor("#FF453A")
                bEv.isBoundarySix -> Color.parseColor("#30D158")
                bEv.isBoundaryFour -> Color.parseColor("#0A84FF")
                else -> Color.argb(65, 255, 255, 255)
            }
            canvas.drawRoundRect(bRect, pillSize / 2f, pillSize / 2f, bgPaint)

            textPaint.typeface = sansBold
            textPaint.textSize = 9.5f * d
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = Color.WHITE
            canvas.drawText(bEv.label, bRect.centerX(), bRect.centerY() + 3.4f * d, textPaint)
        }

        val statusLineY = pillY + pillSize + 15f * d
        if (animActive) {
            drawEventAnimationBadge(canvas, left + pad, statusLineY, right - pad, d, progress)
        } else {
            textPaint.typeface = sansNormal
            textPaint.textSize = 9.5f * d
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = if (m.latestWicketText.isNotBlank()) Color.parseColor("#FCA5A5") else Color.parseColor("#93C5FD")
            val msg = if (m.latestWicketText.isNotBlank()) m.latestWicketText else "Live ball-by-ball feed active"
            canvas.drawText(msg, left + pad, min(statusLineY, bottom - 6f * d), textPaint)
        }
    }

    private fun drawEventAnimationBadge(
        canvas: Canvas,
        left: Float,
        baselineY: Float,
        right: Float,
        d: Float,
        progress: Float
    ) {
        val cx = right - 18f * d
        val cy = baselineY - 3f * d
        if (animKind == 1) {
            // Wicket animation: flashing red badge + falling bail/stump ring
            val r = (8f + 7f * sin(progress * Math.PI * 3.0).toFloat()) * d
            strokePaint.strokeWidth = 2f * d
            strokePaint.color = Color.argb(((1f - progress) * 230f).toInt().coerceIn(0, 255), 255, 69, 58)
            canvas.drawCircle(cx, cy, max(4f * d, r), strokePaint)
        } else if (animKind == 2 || animKind == 3) {
            // Boundary animation: expanding burst rays
            val spread = (4f + 12f * progress) * d
            strokePaint.strokeWidth = 1.8f * d
            strokePaint.color = Color.argb(((1f - progress) * 230f).toInt().coerceIn(0, 255), 48, 209, 88)
            for (k in 0 until 6) {
                val a = k * (Math.PI / 3.0)
                canvas.drawLine(
                    cx + cos(a).toFloat() * (3f * d),
                    cy + sin(a).toFloat() * (3f * d),
                    cx + cos(a).toFloat() * spread,
                    cy + sin(a).toFloat() * spread,
                    strokePaint
                )
            }
        }

        textPaint.typeface = sansBold
        textPaint.textSize = 10f * d
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = if (animKind == 1) Color.parseColor("#FF453A") else Color.parseColor("#30D158")
        canvas.drawText(animDetailText, left, min(baselineY, cx + 8f * d), textPaint)
    }
}
