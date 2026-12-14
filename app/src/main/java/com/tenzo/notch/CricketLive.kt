package com.tenzo.notch

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class CricketPlayerLine(
    val name: String,
    val runs: Int,
    val balls: Int,
    val isOnStrike: Boolean
) {
    val strikeRate: Double
        get() = if (balls > 0) (runs * 100.0) / balls.toDouble() else 0.0

    fun formatCompact(): String {
        val mark = if (isOnStrike) "*" else ""
        return if (balls > 0) {
            val srInt = strikeRate.roundToInt()
            "$name $runs$mark($balls) SR $srInt"
        } else {
            "$name $runs$mark"
        }
    }
}

data class CricketTeamScore(
    val id: String,
    val abbr: String,
    val name: String,
    val runs: Int,
    val wickets: Int,
    val oversText: String,
    val oversFloat: Double,
    val isBatting: Boolean,
    val hasScore: Boolean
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
    val title: String,
    val statusText: String,
    val isLive: Boolean,
    val teamA: CricketTeamScore,
    val teamB: CricketTeamScore,
    val batters: List<CricketPlayerLine>,
    val recentBalls: List<CricketBallEvent>,
    val latestWicketText: String
)

data class FollowedCricketTeam(
    val id: String,
    val name: String,
    val abbr: String,
    val leagues: List<String>
)

data class CricketTeamCatalogItem(
    val id: String,
    val name: String,
    val abbr: String,
    val category: String,
    val tags: List<String>
)

object CricketStore {
    const val PREF_FOLLOWED = "cricket_followed"
    const val PREF_ENABLED = "cricket_mode_enabled"
    const val PREF_SELECTED_MATCH_ID = "cricket_selected_match_id"

    val TEAM_CATALOG: List<CricketTeamCatalogItem> = listOf(
        // National / ICC / T20 / ODI / Test Teams
        CricketTeamCatalogItem("pak", "Pakistan", "PAK", "ICC • T20 • ODI • Test", listOf("pakistan", "pak", "men in green", "shaheens", "icc", "t20")),
        CricketTeamCatalogItem("ind", "India", "IND", "ICC • T20 • ODI • Test", listOf("india", "ind", "bharat", "team india", "icc", "t20")),
        CricketTeamCatalogItem("aus", "Australia", "AUS", "ICC • T20 • ODI • Test", listOf("australia", "aus", "baggy greens", "icc", "t20")),
        CricketTeamCatalogItem("eng", "England", "ENG", "ICC • T20 • ODI • Test", listOf("england", "eng", "three lions", "icc", "t20")),
        CricketTeamCatalogItem("rsa", "South Africa", "SA", "ICC • T20 • ODI • Test", listOf("south africa", "rsa", "sa", "proteas", "icc", "t20")),
        CricketTeamCatalogItem("nz", "New Zealand", "NZ", "ICC • T20 • ODI • Test", listOf("new zealand", "nz", "black caps", "icc", "t20")),
        CricketTeamCatalogItem("afg", "Afghanistan", "AFG", "ICC • T20 • ODI • Test", listOf("afghanistan", "afg", "blue tigers", "icc", "t20")),
        CricketTeamCatalogItem("ban", "Bangladesh", "BAN", "ICC • T20 • ODI • Test", listOf("bangladesh", "ban", "tigers", "icc", "t20")),
        CricketTeamCatalogItem("sl", "Sri Lanka", "SL", "ICC • T20 • ODI • Test", listOf("sri lanka", "sl", "lions", "icc", "t20")),
        CricketTeamCatalogItem("wi", "West Indies", "WI", "ICC • T20 • ODI • Test", listOf("west indies", "wi", "windies", "icc", "t20")),

        // PSL Teams
        CricketTeamCatalogItem("lq", "Lahore Qalandars", "LQ", "PSL • T20", listOf("lahore qalandars", "lahore", "lq", "psl", "t20")),
        CricketTeamCatalogItem("kk", "Karachi Kings", "KK", "PSL • T20", listOf("karachi kings", "karachi", "kk", "psl", "t20")),
        CricketTeamCatalogItem("iu", "Islamabad United", "IU", "PSL • T20", listOf("islamabad united", "islamabad", "iu", "psl", "t20")),
        CricketTeamCatalogItem("pz", "Peshawar Zalmi", "PZ", "PSL • T20", listOf("peshawar zalmi", "peshawar", "pz", "psl", "t20")),
        CricketTeamCatalogItem("ms", "Multan Sultans", "MS", "PSL • T20", listOf("multan sultans", "multan", "ms", "psl", "t20")),
        CricketTeamCatalogItem("qg", "Quetta Gladiators", "QG", "PSL • T20", listOf("quetta gladiators", "quetta", "qg", "psl", "t20")),

        // IPL & Deccan / Franchise Teams
        CricketTeamCatalogItem("kkr", "Kolkata Knight Riders", "KKR", "IPL • T20", listOf("kolkata knight riders", "kolkata", "kkr", "ipl", "t20")),
        CricketTeamCatalogItem("mi", "Mumbai Indians", "MI", "IPL • T20", listOf("mumbai indians", "mumbai", "mi", "ipl", "t20")),
        CricketTeamCatalogItem("csk", "Chennai Super Kings", "CSK", "IPL • T20", listOf("chennai super kings", "chennai", "csk", "ipl", "t20")),
        CricketTeamCatalogItem("rcb", "Royal Challengers Bengaluru", "RCB", "IPL • T20", listOf("royal challengers bengaluru", "bangalore", "bengaluru", "rcb", "ipl", "t20")),
        CricketTeamCatalogItem("srh", "Sunrisers Hyderabad", "SRH", "IPL • T20", listOf("sunrisers hyderabad", "hyderabad", "srh", "ipl", "t20")),
        CricketTeamCatalogItem("dc_hyd", "Hyderabad Deccan Chargers", "DEC", "IPL • T20", listOf("hyderabad deccan", "deccan chargers", "hyderabad", "deccan", "ipl", "t20")),
        CricketTeamCatalogItem("dc", "Delhi Capitals", "DC", "IPL • T20", listOf("delhi capitals", "delhi", "dc", "ipl", "t20")),
        CricketTeamCatalogItem("rr", "Rajasthan Royals", "RR", "IPL • T20", listOf("rajasthan royals", "rajasthan", "jaipur", "rr", "ipl", "t20")),
        CricketTeamCatalogItem("pbks", "Punjab Kings", "PBKS", "IPL • T20", listOf("punjab kings", "punjab", "pbks", "ipl", "t20")),
        CricketTeamCatalogItem("gt", "Gujarat Titans", "GT", "IPL • T20", listOf("gujarat titans", "gujarat", "gt", "ipl", "t20")),
        CricketTeamCatalogItem("lsg", "Lucknow Super Giants", "LSG", "IPL • T20", listOf("lucknow super giants", "lucknow", "lsg", "ipl", "t20")),

        // Big Bash League (Australia) • T20
        CricketTeamCatalogItem("as", "Adelaide Strikers", "AS", "BBL • T20", listOf("adelaide strikers", "adelaide", "strikers", "as", "bbl", "big bash", "t20")),
        CricketTeamCatalogItem("bh", "Brisbane Heat", "BH", "BBL • T20", listOf("brisbane heat", "brisbane", "heat", "bh", "bbl", "big bash", "t20")),
        CricketTeamCatalogItem("hh", "Hobart Hurricanes", "HH", "BBL • T20", listOf("hobart hurricanes", "hobart", "hurricanes", "hh", "bbl", "big bash", "t20")),
        CricketTeamCatalogItem("mr", "Melbourne Renegades", "MR", "BBL • T20", listOf("melbourne renegades", "melbourne", "renegades", "mr", "bbl", "big bash", "t20")),
        CricketTeamCatalogItem("mst", "Melbourne Stars", "MS", "BBL • T20", listOf("melbourne stars", "melbourne", "stars", "mst", "bbl", "big bash", "t20")),
        CricketTeamCatalogItem("ps", "Perth Scorchers", "PS", "BBL • T20", listOf("perth scorchers", "perth", "scorchers", "ps", "bbl", "big bash", "t20")),
        CricketTeamCatalogItem("ss", "Sydney Sixers", "SS", "BBL • T20", listOf("sydney sixers", "sydney", "sixers", "ss", "bbl", "big bash", "t20")),
        CricketTeamCatalogItem("st", "Sydney Thunder", "ST", "BBL • T20", listOf("sydney thunder", "sydney", "thunder", "st", "bbl", "big bash", "t20"))
    )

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

    fun saveFollowed(prefs: SharedPreferences, teams: List<FollowedCricketTeam>) {
        prefs.edit().putString(PREF_FOLLOWED, toJson(teams.distinctBy { it.id.lowercase(Locale.US) })).apply()
    }

    fun toggleTeam(prefs: SharedPreferences, item: CricketTeamCatalogItem): Boolean {
        val current = followed(prefs).toMutableList()
        val idx = current.indexOfFirst {
            it.id.equals(item.id, ignoreCase = true) || it.name.equals(item.name, ignoreCase = true)
        }
        val added = if (idx >= 0) {
            current.removeAt(idx)
            false
        } else {
            current.add(
                FollowedCricketTeam(
                    id = item.id,
                    name = item.name,
                    abbr = item.abbr,
                    leagues = item.tags
                )
            )
            true
        }
        saveFollowed(prefs, current)
        return added
    }

    fun searchCatalog(query: String): List<CricketTeamCatalogItem> {
        val q = query.trim().lowercase(Locale.US)
        if (q.isEmpty()) return TEAM_CATALOG
        val tokens = q.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return TEAM_CATALOG.filter { item ->
            val hay = buildString {
                append(item.id.lowercase(Locale.US))
                append(' ')
                append(item.name.lowercase(Locale.US))
                append(' ')
                append(item.abbr.lowercase(Locale.US))
                append(' ')
                append(item.category.lowercase(Locale.US))
                append(' ')
                append(item.tags.joinToString(" ").lowercase(Locale.US))
            }
            tokens.all { tok -> hay.contains(tok) }
        }
    }

    fun getSelectedMatchId(prefs: SharedPreferences): String {
        return prefs.getString(PREF_SELECTED_MATCH_ID, "") ?: ""
    }

    fun setSelectedMatchId(prefs: SharedPreferences, matchId: String) {
        prefs.edit().putString(PREF_SELECTED_MATCH_ID, matchId).apply()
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
    private var waveLoopRunning = false
    private var followedTeams: List<FollowedCricketTeam> = emptyList()
    private var matches: List<CricketMatch> = emptyList()
    private var initialized = false
    private val seenEventKeys = HashSet<String>()

    private var animStartMs = 0L
    private var animKind = 0 // 0=none, 1=wicket, 2=six, 3=four, 4=ball
    private var animBallText = ""
    private var animDetailText = ""
    private val animDurationMs = 3600L

    private val googleLinkRect = RectF()
    private var lastDisplayedMatch: CricketMatch? = null

    private val sansBold = Typeface.create("sans-serif-medium", Typeface.BOLD)
    private val sansNormal = Typeface.create("sans-serif", Typeface.NORMAL)

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flagPaint = Paint(Paint.ANTI_ALIAS_FLAG)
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
            mainHandler.postDelayed(this, if (anyLive) 30000L else 150000L)
        }
    }

    // Continuous smooth redraw loop (~30 FPS) for waving flags and wicket/boundary animations
    private val waveAnimRunnable = object : Runnable {
        override fun run() {
            if (!waveLoopRunning) return
            val shouldAnimate = isEnabled() &&
                isScreenActive() &&
                (pickMatch() != null || isAnimActive())
            if (shouldAnimate) {
                onChange()
                mainHandler.postDelayed(this, 34L)
            } else {
                waveLoopRunning = false
            }
        }
    }

    private fun ensureWaveLoop() {
        if (!waveLoopRunning && isEnabled() && isScreenActive() && (pickMatch() != null || isAnimActive())) {
            waveLoopRunning = true
            mainHandler.removeCallbacks(waveAnimRunnable)
            mainHandler.post(waveAnimRunnable)
        }
    }

    private fun stopWaveLoop() {
        waveLoopRunning = false
        mainHandler.removeCallbacks(waveAnimRunnable)
    }

    fun isEnabled(): Boolean = prefs.getBoolean(CricketStore.PREF_ENABLED, true)

    fun hasSelectedTeams(): Boolean = followedTeams.isNotEmpty()

    fun getAvailableMatches(): List<CricketMatch> = matches.toList()

    fun getSelectedMatchId(): String = CricketStore.getSelectedMatchId(prefs)

    fun selectMatchById(matchId: String) {
        CricketStore.setSelectedMatchId(prefs, matchId)
        onFocusCricket()
        ensureWaveLoop()
        onChange()
    }

    fun refresh() {
        try {
            if (!isEnabled()) {
                stopPolling()
                stopWaveLoop()
                matches = emptyList()
                onChange()
                return
            }
            followedTeams = CricketStore.followed(prefs)
            if (followedTeams.isEmpty()) {
                stopWaveLoop()
                matches = emptyList()
                onChange()
                return
            }

            if (!polling) {
                polling = true
                mainHandler.removeCallbacks(pollRunnable)
                mainHandler.post(pollRunnable)
            } else if (isScreenActive()) {
                fetchSafe()
            }
            ensureWaveLoop()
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
        stopWaveLoop()
        try {
            executor.shutdownNow()
        } catch (_: Exception) {
        }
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
        ensureWaveLoop()
        onChange()
    }

    fun handleExpandedTap(x: Float, y: Float): Boolean {
        if (googleLinkRect.width() > 0f && googleLinkRect.contains(x, y)) {
            val m = pickMatch() ?: lastDisplayedMatch
            if (m != null) {
                openGoogleSummary(m)
            } else {
                openGeneralCricketSearch()
            }
            return true
        }
        return false
    }

    fun openGoogleSummary(match: CricketMatch) {
        try {
            val query = "${match.teamA.name} vs ${match.teamB.name} cricket live score summary"
            openGoogleQuery(query)
        } catch (_: Exception) {
        }
    }

    fun openGeneralCricketSearch() {
        val names = followedTeams.joinToString(" ") { it.name }.ifBlank { "cricket live score" }
        openGoogleQuery("$names live cricket score summary")
    }

    private fun openGoogleQuery(query: String) {
        try {
            GoogleSummaryActivity.open(context, query)
        } catch (_: Exception) {
        }
    }

    private fun teamMatchesFollowList(
        teamName: String,
        teamAbbr: String,
        teamId: String,
        followed: List<FollowedCricketTeam>
    ): Boolean {
        if (followed.isEmpty()) return false
        val tHay = "${teamName.lowercase(Locale.US)} ${teamAbbr.lowercase(Locale.US)} ${teamId.lowercase(Locale.US)}"
        return followed.any { f ->
            val fName = f.name.lowercase(Locale.US).trim()
            val fAbbr = f.abbr.lowercase(Locale.US).trim()
            val fId = f.id.lowercase(Locale.US).trim()
            (fName.isNotEmpty() && tHay.contains(fName)) ||
                (fAbbr.length >= 2 && Regex("\\b${Regex.escape(fAbbr)}\\b").containsMatchIn(tHay)) ||
                (fId.length >= 2 && Regex("\\b${Regex.escape(fId)}\\b").containsMatchIn(tHay))
        }
    }

    private fun fetchSafe() {
        val followedSnapshot = followedTeams.toList()
        if (followedSnapshot.isEmpty()) {
            mainHandler.post {
                matches = emptyList()
                stopWaveLoop()
                onChange()
            }
            return
        }

        try {
            executor.execute {
                val parsed = ArrayList<CricketMatch>()
                try {
                    val urls = listOf(
                        "https://site.api.espn.com/apis/site/v2/sports/cricket/scoreboard",
                        "https://site.api.espn.com/apis/site/v2/sports/cricket/icc/scoreboard",
                        "https://site.api.espn.com/apis/site/v2/sports/cricket/ipl/scoreboard",
                        "https://site.api.espn.com/apis/site/v2/sports/cricket/psl/scoreboard",
                        "https://site.api.espn.com/apis/site/v2/sports/cricket/bbl/scoreboard"
                    )
                    for (u in urls) {
                        val body = httpGetText(u) ?: continue
                        parsed.addAll(parseCricketScoreboard(body))
                    }
                } catch (_: Exception) {
                }

                // Strictly keep matches involving ONLY user-selected teams, prioritizing live matches
                val strictFiltered = parsed
                    .filter { m ->
                        val aMatch = teamMatchesFollowList(m.teamA.name, m.teamA.abbr, m.teamA.id, followedSnapshot)
                        val bMatch = teamMatchesFollowList(m.teamB.name, m.teamB.abbr, m.teamB.id, followedSnapshot)
                        aMatch || bMatch
                    }
                    .distinctBy { it.id }
                    .sortedByDescending { if (it.isLive) 1 else 0 }

                mainHandler.post {
                    if (!polling) return@post
                    applyMatches(strictFiltered)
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

    private fun parseCricketScoreboard(body: String): List<CricketMatch> {
        val out = ArrayList<CricketMatch>()
        try {
            val root = JSONObject(body)
            val defaultLeague = root.optJSONArray("leagues")?.optJSONObject(0)
                ?.optString("abbreviation", "CRICKET") ?: "CRICKET"
            val events = root.optJSONArray("events") ?: return out

            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                val id = ev.optString("id", "cr_$i")
                val title = ev.optString("name", ev.optString("shortName", "Cricket Match"))
                val comp = ev.optJSONArray("competitions")?.optJSONObject(0) ?: continue
                val competitors = comp.optJSONArray("competitors") ?: continue
                if (competitors.length() < 2) continue

                val c0 = competitors.optJSONObject(0) ?: continue
                val c1 = competitors.optJSONObject(1) ?: continue

                val statusObj = comp.optJSONObject("status")
                val statusTypeObj = statusObj?.optJSONObject("type")
                val state = statusTypeObj?.optString("state", "") ?: ""
                val shortDetail = statusTypeObj?.optString("shortDetail", "")
                    ?.takeIf { it.isNotBlank() }
                    ?: statusTypeObj?.optString("detail", "")
                    ?: ""
                val isLive = state.equals("in", ignoreCase = true)

                val leagueLabel = ev.optJSONObject("season")?.optString("slug", "")
                    ?.takeIf { it.isNotBlank() }?.uppercase(Locale.US)
                    ?: defaultLeague.uppercase(Locale.US)

                val tA = parseCompetitor(c0, fallbackId = "a_$i", fallbackAbbr = "TM1")
                val tB = parseCompetitor(c1, fallbackId = "b_$i", fallbackAbbr = "TM2")
                val batters = parseBatters(comp, c0, c1)
                val balls = parseRecentBalls(comp)
                val latestWicket = balls.lastOrNull { it.isWicket }?.let {
                    "Wicket at ${it.overBall} (${it.label})"
                } ?: ""

                out.add(
                    CricketMatch(
                        id = id,
                        league = leagueLabel,
                        title = title,
                        statusText = shortDetail.ifBlank { if (isLive) "LIVE" else "UPCOMING" },
                        isLive = isLive,
                        teamA = tA,
                        teamB = tB,
                        batters = batters,
                        recentBalls = balls,
                        latestWicketText = latestWicket
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun parseCompetitor(c: JSONObject, fallbackId: String, fallbackAbbr: String): CricketTeamScore {
        val teamObj = c.optJSONObject("team") ?: JSONObject()
        val id = teamObj.optString("id", fallbackId)
        val name = teamObj.optString("displayName", teamObj.optString("name", fallbackAbbr))
        val rawAbbr = teamObj.optString("abbreviation", teamObj.optString("shortDisplayName", fallbackAbbr))
        val abbr = rawAbbr.trim().uppercase(Locale.US).take(4).ifBlank { fallbackAbbr }
        val isBatting = c.optBoolean("isBatting", false) ||
            c.optBoolean("active", false) ||
            c.optString("battingStatus", "").equals("batting", ignoreCase = true)

        val scoreRaw = c.optString("score", "").trim()
        var runs = 0
        var wickets = 0
        var oversFloat = -1.0
        var hasScore = false

        // Handle formats like "145/3", "145/3 (16.2 Ov)", "145-3", or "145"
        val scoreMatch = Regex("""(\d+)\s*[/\-]\s*(\d+)""").find(scoreRaw)
        if (scoreMatch != null) {
            runs = scoreMatch.groupValues[1].toIntOrNull() ?: 0
            wickets = scoreMatch.groupValues[2].toIntOrNull() ?: 0
            hasScore = true
        } else {
            val plainRuns = Regex("""^\d+""").find(scoreRaw)?.value?.toIntOrNull()
            if (plainRuns != null) {
                runs = plainRuns
                hasScore = true
            }
        }

        val inlineOversMatch = Regex("""\((\d+(?:\.\d+)?)\s*(?:ov|overs)?\)""", RegexOption.IGNORE_CASE).find(scoreRaw)
        if (inlineOversMatch != null) {
            oversFloat = inlineOversMatch.groupValues[1].toDoubleOrNull() ?: -1.0
        }

        val linescores = c.optJSONArray("linescores")
        if (linescores != null && linescores.length() > 0) {
            val last = linescores.optJSONObject(linescores.length() - 1)
            if (last != null) {
                val rVal = last.optInt("runs", -1)
                val wVal = last.optInt("wickets", -1)
                val oVal = last.optDouble("overs", -1.0)
                val dispVal = last.optString("displayValue", "")
                if (rVal >= 0) {
                    runs = rVal
                    hasScore = true
                }
                if (wVal >= 0) {
                    wickets = wVal
                }
                if (oVal >= 0.0) {
                    oversFloat = oVal
                } else if (dispVal.isNotBlank()) {
                    val dMatch = Regex("""(\d+)\s*[/\-]\s*(\d+)""").find(dispVal)
                    if (dMatch != null && !hasScore) {
                        runs = dMatch.groupValues[1].toIntOrNull() ?: runs
                        wickets = dMatch.groupValues[2].toIntOrNull() ?: wickets
                        hasScore = true
                    }
                    val oMatch = Regex("""\((\d+(?:\.\d+)?)""").find(dispVal)
                    if (oMatch != null) {
                        oversFloat = oMatch.groupValues[1].toDoubleOrNull() ?: oversFloat
                    }
                }
            }
        }

        val oversText = if (oversFloat >= 0.0) {
            String.format(Locale.US, "%.1f Ov", oversFloat)
        } else if (hasScore) {
            "Innings"
        } else {
            "Yet to bat"
        }

        return CricketTeamScore(
            id = id,
            abbr = abbr,
            name = name,
            runs = runs,
            wickets = wickets,
            oversText = oversText,
            oversFloat = oversFloat,
            isBatting = isBatting,
            hasScore = hasScore
        )
    }

    private fun parseBatters(comp: JSONObject, c0: JSONObject, c1: JSONObject): List<CricketPlayerLine> {
        val out = ArrayList<CricketPlayerLine>()
        try {
            // 1. Check competition-level situation / batters if present
            val situation = comp.optJSONObject("situation")
            val sitBatters = situation?.optJSONArray("batters") ?: situation?.optJSONArray("athletes")
            if (sitBatters != null) {
                for (i in 0 until sitBatters.length()) {
                    val bObj = sitBatters.optJSONObject(i) ?: continue
                    val ath = bObj.optJSONObject("athlete") ?: bObj
                    val pName = ath.optString("shortName", ath.optString("displayName", ath.optString("name", ""))).trim()
                    if (pName.isBlank()) continue
                    val runs = bObj.optInt("runs", bObj.optDouble("value", 0.0).toInt())
                    val balls = bObj.optInt("balls", bObj.optInt("ballsFaced", 0))
                    val onStrike = bObj.optBoolean("onStrike", bObj.optBoolean("isOnStrike", out.isEmpty()))
                    out.add(CricketPlayerLine(name = pName, runs = runs, balls = balls, isOnStrike = onStrike))
                    if (out.size >= 2) return out
                }
            }

            // 2. Fallback to competitor leaders (prioritizing active batting team first)
            val sources = if (c1.optBoolean("isBatting", false) && !c0.optBoolean("isBatting", false)) {
                listOf(c1, c0)
            } else {
                listOf(c0, c1)
            }

            for (src in sources) {
                val leaders = src.optJSONArray("leaders") ?: continue
                for (i in 0 until leaders.length()) {
                    val lObj = leaders.optJSONObject(i) ?: continue
                    val catName = lObj.optString("name", "").lowercase(Locale.US)
                    if (catName.contains("bowl") || catName.contains("wicket")) continue
                    val lArr = lObj.optJSONArray("leaders") ?: continue
                    for (j in 0 until lArr.length()) {
                        val item = lArr.optJSONObject(j) ?: continue
                        val ath = item.optJSONObject("athlete") ?: continue
                        val pName = ath.optString("shortName", ath.optString("displayName", "")).trim()
                        if (pName.isBlank()) continue
                        if (out.any { it.name.equals(pName, ignoreCase = true) }) continue

                        val runs = item.optDouble("value", 0.0).toInt()
                        val disp = item.optString("displayValue", "")
                        // Extract balls if displayValue looks like "42 (28)" or "42(28b)"
                        val ballsMatch = Regex("""\(\s*(\d+)\s*b?\s*\)""", RegexOption.IGNORE_CASE).find(disp)
                        val balls = ballsMatch?.groupValues?.get(1)?.toIntOrNull()
                            ?: item.optInt("balls", item.optInt("ballsFaced", 0))

                        out.add(
                            CricketPlayerLine(
                                name = pName,
                                runs = runs,
                                balls = balls,
                                isOnStrike = out.isEmpty()
                            )
                        )
                        if (out.size >= 2) return out
                    }
                }
            }
        } catch (_: Exception) {
        }
        return out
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
        ensureWaveLoop()
        onChange()
    }

    fun pickMatch(): CricketMatch? {
        if (followedTeams.isEmpty() || matches.isEmpty()) return null
        val selectedId = getSelectedMatchId()
        if (selectedId.isNotBlank()) {
            matches.firstOrNull { it.id == selectedId }?.let { return it }
        }
        return matches.firstOrNull { it.isLive } ?: matches.firstOrNull()
    }

    private fun battingAndBowlingPair(m: CricketMatch): Pair<CricketTeamScore, CricketTeamScore> {
        return when {
            m.teamA.isBatting && !m.teamB.isBatting -> Pair(m.teamA, m.teamB)
            m.teamB.isBatting && !m.teamA.isBatting -> Pair(m.teamB, m.teamA)
            // If Team B has started scoring (2nd innings chase) while Team A already has a score
            m.teamB.hasScore && m.teamA.hasScore && (m.teamB.runs > 0 || m.teamB.oversFloat > 0.0) -> Pair(m.teamB, m.teamA)
            // If only Team B has a score
            m.teamB.hasScore && !m.teamA.hasScore -> Pair(m.teamB, m.teamA)
            else -> Pair(m.teamA, m.teamB)
        }
    }

    fun drawWavingFlag(
        canvas: Canvas,
        rect: RectF,
        teamName: String,
        teamAbbr: String,
        d: Float,
        phaseOffset: Float = 0f
    ) {
        val key = "${teamName.lowercase(Locale.US)} ${teamAbbr.lowercase(Locale.US)}"
        val nowSec = (System.currentTimeMillis() / 1000.0) + phaseOffset
        val waveAmp = max(1.4f * d, rect.height() * 0.11f)
        val steps = 14

        val topPts = Array(steps + 1) { FloatArray(2) }
        val botPts = Array(steps + 1) { FloatArray(2) }
        for (i in 0..steps) {
            val t = i.toFloat() / steps.toFloat()
            val x = rect.left + t * rect.width()
            val wave = sin((t * 5.2 - nowSec * 5.5)).toFloat() * waveAmp * (0.25f + 0.75f * t)
            topPts[i][0] = x
            topPts[i][1] = rect.top + wave
            botPts[i][0] = x
            botPts[i][1] = rect.bottom + wave
        }

        val flagPath = Path()
        flagPath.moveTo(topPts[0][0], topPts[0][1])
        for (i in 1..steps) flagPath.lineTo(topPts[i][0], topPts[i][1])
        for (i in steps downTo 0) flagPath.lineTo(botPts[i][0], botPts[i][1])
        flagPath.close()

        canvas.save()
        canvas.clipPath(flagPath)

        when {
            key.contains("pakistan") || key == "pak" -> {
                val bandW = rect.width() * 0.25f
                flagPaint.color = Color.WHITE
                canvas.drawRect(rect.left, rect.top - waveAmp * 2f, rect.left + bandW, rect.bottom + waveAmp * 2f, flagPaint)
                flagPaint.color = Color.parseColor("#01411C")
                canvas.drawRect(rect.left + bandW, rect.top - waveAmp * 2f, rect.right, rect.bottom + waveAmp * 2f, flagPaint)
                val gx = rect.left + bandW + (rect.width() - bandW) * 0.52f
                val gy = rect.centerY() + sin((0.62 * 5.2 - nowSec * 5.5)).toFloat() * waveAmp * 0.7f
                val gr = min(rect.width(), rect.height()) * 0.24f
                flagPaint.color = Color.WHITE
                canvas.drawCircle(gx, gy, gr, flagPaint)
                flagPaint.color = Color.parseColor("#01411C")
                canvas.drawCircle(gx + gr * 0.28f, gy - gr * 0.16f, gr * 0.84f, flagPaint)
            }
            key.contains("india") || key == "ind" -> {
                val h3 = (rect.height() + waveAmp * 4f) / 3f
                val y0 = rect.top - waveAmp * 2f
                flagPaint.color = Color.parseColor("#FF9933")
                canvas.drawRect(rect.left, y0, rect.right, y0 + h3, flagPaint)
                flagPaint.color = Color.WHITE
                canvas.drawRect(rect.left, y0 + h3, rect.right, y0 + h3 * 2f, flagPaint)
                flagPaint.color = Color.parseColor("#138808")
                canvas.drawRect(rect.left, y0 + h3 * 2f, rect.right, y0 + h3 * 3f, flagPaint)
                strokePaint.color = Color.parseColor("#000080")
                strokePaint.strokeWidth = 1.2f * d
                canvas.drawCircle(rect.centerX(), rect.centerY(), min(rect.width(), rect.height()) * 0.14f, strokePaint)
            }
            key.contains("australia") || key == "aus" -> {
                flagPaint.color = Color.parseColor("#00008B")
                canvas.drawRect(rect.left, rect.top - waveAmp * 2f, rect.right, rect.bottom + waveAmp * 2f, flagPaint)
                flagPaint.color = Color.WHITE
                canvas.drawCircle(rect.left + rect.width() * 0.72f, rect.centerY(), min(rect.width(), rect.height()) * 0.14f, flagPaint)
            }
            key.contains("england") || key == "eng" -> {
                flagPaint.color = Color.WHITE
                canvas.drawRect(rect.left, rect.top - waveAmp * 2f, rect.right, rect.bottom + waveAmp * 2f, flagPaint)
                val thick = max(2.2f * d, rect.height() * 0.22f)
                flagPaint.color = Color.parseColor("#CE1124")
                canvas.drawRect(rect.centerX() - thick / 2f, rect.top - waveAmp * 2f, rect.centerX() + thick / 2f, rect.bottom + waveAmp * 2f, flagPaint)
                canvas.drawRect(rect.left, rect.centerY() - thick / 2f, rect.right, rect.centerY() + thick / 2f, flagPaint)
            }
            key.contains("south africa") || key == "rsa" || key == "sa" -> {
                flagPaint.color = Color.parseColor("#007749")
                canvas.drawRect(rect.left, rect.top - waveAmp * 2f, rect.right, rect.bottom + waveAmp * 2f, flagPaint)
                flagPaint.color = Color.parseColor("#E03C31")
                canvas.drawRect(rect.left, rect.top - waveAmp * 2f, rect.right, rect.centerY() - 1.5f * d, flagPaint)
                flagPaint.color = Color.parseColor("#001489")
                canvas.drawRect(rect.left, rect.centerY() + 1.5f * d, rect.right, rect.bottom + waveAmp * 2f, flagPaint)
            }
            key.contains("new zealand") || key == "nz" -> {
                flagPaint.color = Color.parseColor("#00247D")
                canvas.drawRect(rect.left, rect.top - waveAmp * 2f, rect.right, rect.bottom + waveAmp * 2f, flagPaint)
                flagPaint.color = Color.parseColor("#CC142B")
                canvas.drawCircle(rect.left + rect.width() * 0.72f, rect.top + rect.height() * 0.36f, 2.2f * d, flagPaint)
                canvas.drawCircle(rect.left + rect.width() * 0.72f, rect.bottom - rect.height() * 0.32f, 2.2f * d, flagPaint)
            }
            else -> {
                val (c1, c2) = leagueOrTeamPalette(key)
                flagPaint.color = c1
                canvas.drawRect(rect.left, rect.top - waveAmp * 2f, rect.right, rect.bottom + waveAmp * 2f, flagPaint)
                flagPaint.color = c2
                canvas.drawRect(rect.left, rect.centerY(), rect.right, rect.bottom + waveAmp * 2f, flagPaint)
            }
        }

        for (i in 0 until steps) {
            val t = i.toFloat() / steps.toFloat()
            val shade = sin((t * 5.2 - nowSec * 5.5)).toFloat()
            if (shade > 0f) {
                flagPaint.color = Color.argb((shade * 42f).toInt().coerceIn(0, 55), 255, 255, 255)
            } else {
                flagPaint.color = Color.argb(((-shade) * 52f).toInt().coerceIn(0, 65), 0, 0, 0)
            }
            canvas.drawRect(topPts[i][0], rect.top - waveAmp * 2f, topPts[i + 1][0], rect.bottom + waveAmp * 2f, flagPaint)
        }

        canvas.restore()

        strokePaint.color = Color.argb(95, 255, 255, 255)
        strokePaint.strokeWidth = 1.0f * d
        canvas.drawPath(flagPath, strokePaint)
    }

    private fun leagueOrTeamPalette(key: String): Pair<Int, Int> {
        return when {
            key.contains("mumbai") || key == "mi" -> Color.parseColor("#004BA0") to Color.parseColor("#D1AB3E")
            key.contains("chennai") || key == "csk" -> Color.parseColor("#F9CD05") to Color.parseColor("#0081E9")
            key.contains("bangalore") || key.contains("bengaluru") || key == "rcb" -> Color.parseColor("#EC1C24") to Color.parseColor("#111111")
            key.contains("kolkata") || key == "kkr" -> Color.parseColor("#3A225D") to Color.parseColor("#B3995D")
            key.contains("deccan") || key.contains("hyderabad") || key == "srh" -> Color.parseColor("#0F2342") to Color.parseColor("#FF822A")
            key.contains("lahore") || key == "lq" -> Color.parseColor("#1B8A3D") to Color.parseColor("#97D700")
            key.contains("karachi") || key == "kk" -> Color.parseColor("#0053A0") to Color.parseColor("#E31837")
            key.contains("islamabad") || key == "iu" -> Color.parseColor("#E31837") to Color.parseColor("#F7941D")
            key.contains("peshawar") || key == "pz" -> Color.parseColor("#FFC20E") to Color.parseColor("#1C1C1C")
            key.contains("multan") || key == "ms" -> Color.parseColor("#00A651") to Color.parseColor("#0072BC")
            key.contains("quetta") || key == "qg" -> Color.parseColor("#5C2D91") to Color.parseColor("#FDB913")
            else -> Color.parseColor("#0A84FF") to Color.parseColor("#1E293B")
        }
    }

    fun drawCompact(canvas: Canvas, rect: RectF, d: Float) {
        val m = pickMatch()
        val cy = rect.centerY()
        val padX = 10f * d

        if (m == null) {
            textPaint.typeface = sansBold
            textPaint.textSize = (11f * d).coerceIn(10f, rect.height() * 0.33f)
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = Color.parseColor("#CBD5E1")
            val fm = textPaint.fontMetrics
            canvas.drawText("No live match", rect.centerX(), cy - (fm.ascent + fm.descent) / 2f, textPaint)
            return
        }

        ensureWaveLoop()
        val (batTeam, bowlTeam) = battingAndBowlingPair(m)
        val flagW = 20f * d
        val flagH = 13f * d
        val flagRect = RectF(padX, cy - flagH / 2f, padX + flagW, cy + flagH / 2f)
        drawWavingFlag(canvas, flagRect, batTeam.name, batTeam.abbr, d, 0f)

        textPaint.typeface = sansBold
        textPaint.textSize = (11.5f * d).coerceIn(10f, rect.height() * 0.34f)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.WHITE
        val fm = textPaint.fontMetrics
        val baseY = cy - (fm.ascent + fm.descent) / 2f
        val scoreStr = if (batTeam.hasScore) {
            "${batTeam.abbr} ${batTeam.runs}/${batTeam.wickets}"
        } else {
            "${batTeam.abbr} vs ${bowlTeam.abbr}"
        }
        canvas.drawText(scoreStr, flagRect.right + 6f * d, baseY, textPaint)

        val animActive = isAnimActive()
        textPaint.textSize = (9.5f * d).coerceIn(8.8f, rect.height() * 0.28f)
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = when {
            animActive && animKind == 1 -> Color.parseColor("#FF453A")
            animActive && (animKind == 2 || animKind == 3) -> Color.parseColor("#30D158")
            else -> Color.parseColor("#64D2FF")
        }
        val rightStr = when {
            animActive -> "${batTeam.oversText} • $animBallText"
            batTeam.oversFloat >= 0.0 -> "${bowlTeam.abbr} • ${batTeam.oversText}"
            else -> m.statusText
        }
        canvas.drawText(rightStr, rect.right - padX, baseY, textPaint)
    }

    fun drawExpanded(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, d: Float) {
        googleLinkRect.setEmpty()
        val m = pickMatch()

        val pad = 8f * d
        val linkH = 17f * d
        val mainBottom = (bottom - linkH - 4f * d).coerceAtLeast(top + 28f * d)

        if (m == null) {
            val cardRect = RectF(left, top, right, mainBottom)
            bgPaint.color = Color.argb(65, 10, 18, 34)
            canvas.drawRoundRect(cardRect, 13f * d, 13f * d, bgPaint)

            textPaint.typeface = sansBold
            textPaint.textSize = 12f * d
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = Color.WHITE
            canvas.drawText("No live match", cardRect.centerX(), cardRect.centerY() + 4f * d, textPaint)

            drawGoogleLinkBar(canvas, left, mainBottom + 2f * d, right, bottom, d)
            return
        }

        ensureWaveLoop()
        lastDisplayedMatch = m
        val (batTeam, bowlTeam) = battingAndBowlingPair(m)
        val now = System.currentTimeMillis()
        val animActive = (animStartMs > 0L) && ((now - animStartMs) < animDurationMs)
        val progress = if (animActive) ((now - animStartMs).toFloat() / animDurationMs.toFloat()).coerceIn(0f, 1f) else 1f

        val cardRect = RectF(left, top, right, mainBottom)
        bgPaint.color = Color.argb(65, 10, 18, 34)
        canvas.drawRoundRect(cardRect, 13f * d, 13f * d, bgPaint)

        if (animActive) {
            val pulseAlpha = ((1f - progress) * 95f).toInt().coerceIn(0, 120)
            bgPaint.color = when (animKind) {
                1 -> Color.argb(pulseAlpha, 255, 69, 58)
                2, 3 -> Color.argb(pulseAlpha, 48, 209, 88)
                else -> Color.argb(pulseAlpha, 100, 210, 255)
            }
            canvas.drawRoundRect(cardRect, 13f * d, 13f * d, bgPaint)
        }

        val fW = 20f * d
        val fH = 13f * d
        val f1 = RectF(left + pad, top + 6f * d, left + pad + fW, top + 6f * d + fH)
        drawWavingFlag(canvas, f1, batTeam.name, batTeam.abbr, d, 0f)

        textPaint.typeface = sansBold
        textPaint.textSize = 11f * d
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.WHITE
        val batScoreText = if (batTeam.hasScore) {
            "${batTeam.abbr} ${batTeam.runs}/${batTeam.wickets} (${batTeam.oversText})"
        } else {
            "${batTeam.abbr} • ${batTeam.oversText}"
        }
        canvas.drawText(batScoreText, f1.right + 5f * d, f1.centerY() + 3.8f * d, textPaint)

        val bowlRightText = if (bowlTeam.hasScore) {
            "${bowlTeam.abbr} ${bowlTeam.runs}/${bowlTeam.wickets}"
        } else {
            bowlTeam.abbr
        }
        textPaint.textSize = 9.5f * d
        val rightTextW = textPaint.measureText(bowlRightText)
        val f2Right = (right - pad - rightTextW - 5f * d).coerceAtLeast(f1.right + 70f * d)
        val f2 = RectF(f2Right - fW, top + 6f * d, f2Right, top + 6f * d + fH)
        drawWavingFlag(canvas, f2, bowlTeam.name, bowlTeam.abbr, d, 1.3f)

        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = Color.parseColor("#FFD60A")
        canvas.drawText(bowlRightText, right - pad, f1.centerY() + 3.5f * d, textPaint)

        val playersY = f1.bottom + 12f * d
        textPaint.typeface = sansNormal
        textPaint.textSize = 9.2f * d
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.parseColor("#E2E8F0")
        val batterSummary = if (m.batters.isNotEmpty()) {
            m.batters.take(2).joinToString("  •  ") { it.formatCompact() }
        } else {
            "${batTeam.name} vs ${bowlTeam.name} • ${m.statusText}"
        }
        canvas.drawText(batterSummary, left + pad, playersY, textPaint)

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
        val pillSize = min(19f * d, ((right - left - pad * 2f) - pillGap * (ballsList.size - 1)) / max(1, ballsList.size))
        val pillY = playersY + 6f * d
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
            textPaint.textSize = 8.8f * d
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = Color.WHITE
            canvas.drawText(bEv.label, bRect.centerX(), bRect.centerY() + 3f * d, textPaint)
        }

        val statusY = pillY + pillSize + 11f * d
        if (animActive) {
            drawEventAnimationBadge(canvas, left + pad, statusY, right - pad, d, progress)
        } else {
            textPaint.typeface = sansNormal
            textPaint.textSize = 9f * d
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = if (m.latestWicketText.isNotBlank()) Color.parseColor("#FCA5A5") else Color.parseColor("#93C5FD")
            val msg = if (m.latestWicketText.isNotBlank()) m.latestWicketText else m.statusText
            canvas.drawText(msg, left + pad, min(statusY, mainBottom - 5f * d), textPaint)
        }

        drawGoogleLinkBar(canvas, left, mainBottom + 2f * d, right, bottom, d)
    }

    private fun drawGoogleLinkBar(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, d: Float) {
        googleLinkRect.set(left, top, right, bottom)
        bgPaint.color = Color.argb(65, 10, 132, 255)
        canvas.drawRoundRect(googleLinkRect, 8f * d, 8f * d, bgPaint)

        textPaint.typeface = sansBold
        textPaint.textSize = 9.4f * d
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = Color.parseColor("#64D2FF")
        canvas.drawText("Google Match Summary →", googleLinkRect.centerX(), googleLinkRect.centerY() + 3.2f * d, textPaint)
    }

    private fun drawEventAnimationBadge(
        canvas: Canvas,
        left: Float,
        baselineY: Float,
        right: Float,
        d: Float,
        progress: Float
    ) {
        val cx = right - 16f * d
        val cy = baselineY - 3f * d
        if (animKind == 1) {
            val r = (7f + 6f * sin(progress * Math.PI * 3.0).toFloat()) * d
            strokePaint.strokeWidth = 1.8f * d
            strokePaint.color = Color.argb(((1f - progress) * 230f).toInt().coerceIn(0, 255), 255, 69, 58)
            canvas.drawCircle(cx, cy, max(4f * d, r), strokePaint)
        } else if (animKind == 2 || animKind == 3) {
            val spread = (4f + 10f * progress) * d
            strokePaint.strokeWidth = 1.6f * d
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
        textPaint.textSize = 9.5f * d
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = if (animKind == 1) Color.parseColor("#FF453A") else Color.parseColor("#30D158")
        canvas.drawText(animDetailText, left, baselineY, textPaint)
    }
}
