package com.tenzo.notch

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class CricketPlayerLine(
    val name: String,
    val runs: Int,
    val balls: Int,
    val isOnStrike: Boolean
)

data class CricketTeamScore(
    val id: String,
    val abbr: String,
    val name: String,
    val runs: Int,
    val wickets: Int,
    val oversText: String,
    val isBatting: Boolean,
    val logoUrl: String = ""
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
    val latestWicketText: String,
    val startMs: Long = 0L,
    val state: String = "",
    val leagueId: String = "",
    val liveBowler: String = ""
)

data class CricketBatLine(
    val team: String,
    val name: String,
    val runs: String,
    val balls: String,
    val fours: String,
    val sixes: String,
    val sr: String,
    val onStrike: Boolean = false,
    val notOut: Boolean = false
)

data class CricketBowlLine(
    val team: String,
    val name: String,
    val overs: String,
    val maidens: String,
    val runs: String,
    val wickets: String,
    val econ: String
)

// One ball of an over, for the chips: a key that stays the same while the ball is on screen, and its label (4, 6, W, a number or a dot).
data class CricketOverBall(val key: String, val label: String)

// The batters, bowlers and the current bowler of one match, read from ESPN's summary of that match. The note says what
// was found, so a missing part can be seen on the screen. The strikers are the batters at the crease.
data class CricketCard(
    val batting: List<CricketBatLine>,
    val bowling: List<CricketBowlLine>,
    val currentBowler: String,
    val loadedAt: Long,
    val note: String = "",
    val overBalls: List<CricketOverBall> = emptyList(),
    val strikers: List<String> = emptyList(),
    val infoLine: String = "",
    val sessionLine: String = "",
    val series: String = "",
    val battingTeamId: String = "",
    val inningsText: Map<String, String> = emptyMap()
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

    // The last list of matches the service read. The settings screen uses it when no notch module is attached.
    @Volatile
    var lastMatches: List<CricketMatch> = emptyList()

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
        CricketTeamCatalogItem("st", "Sydney Thunder", "ST", "BBL • T20", listOf("sydney thunder", "sydney", "thunder", "st", "bbl", "big bash", "t20")),
        CricketTeamCatalogItem("zim", "Zimbabwe", "ZIM", "ICC • T20 • ODI • Test", listOf("zimbabwe", "zim", "chevrons", "icc", "t20")),
        CricketTeamCatalogItem("ire", "Ireland", "IRE", "ICC • T20 • ODI • Test", listOf("ireland", "ire", "irl", "icc", "t20")),
        CricketTeamCatalogItem("sco", "Scotland", "SCO", "ICC • T20 • ODI", listOf("scotland", "sco", "icc", "t20")),
        CricketTeamCatalogItem("ned", "Netherlands", "NED", "ICC • T20 • ODI", listOf("netherlands", "ned", "holland", "icc", "t20")),
        CricketTeamCatalogItem("nep", "Nepal", "NEP", "ICC • T20 • ODI", listOf("nepal", "nep", "icc", "t20")),
        CricketTeamCatalogItem("uae", "United Arab Emirates", "UAE", "ICC • T20 • ODI", listOf("united arab emirates", "uae", "icc", "t20")),
        CricketTeamCatalogItem("oma", "Oman", "OMA", "ICC • T20 • ODI", listOf("oman", "oma", "icc", "t20")),
        CricketTeamCatalogItem("nam", "Namibia", "NAM", "ICC • T20 • ODI", listOf("namibia", "nam", "icc", "t20")),
        CricketTeamCatalogItem("usa", "United States", "USA", "ICC • T20", listOf("united states", "usa", "icc", "t20")),
        CricketTeamCatalogItem("can", "Canada", "CAN", "ICC • T20", listOf("canada", "can", "icc", "t20")),
        CricketTeamCatalogItem("png", "Papua New Guinea", "PNG", "ICC • T20", listOf("papua new guinea", "png", "icc", "t20")),
        CricketTeamCatalogItem("bar", "Barbados Royals", "BR", "CPL • T20", listOf("barbados royals", "barbados", "royals", "cpl", "t20")),
        CricketTeamCatalogItem("gaw", "Guyana Amazon Warriors", "GAW", "CPL • T20", listOf("guyana amazon warriors", "guyana", "warriors", "cpl", "t20")),
        CricketTeamCatalogItem("jt", "Jamaica Tallawahs", "JT", "CPL • T20", listOf("jamaica tallawahs", "jamaica", "tallawahs", "cpl", "t20")),
        CricketTeamCatalogItem("slk", "St Lucia Kings", "SLK", "CPL • T20", listOf("st lucia kings", "saint lucia", "lucia", "cpl", "t20")),
        CricketTeamCatalogItem("snp", "St Kitts & Nevis Patriots", "SNP", "CPL • T20", listOf("st kitts & nevis patriots", "st kitts and nevis patriots", "st kitts", "nevis", "patriots", "cpl", "t20")),
        CricketTeamCatalogItem("tkr", "Trinbago Knight Riders", "TKR", "CPL • T20", listOf("trinbago knight riders", "trinbago", "knight riders", "cpl", "t20")),
        CricketTeamCatalogItem("mict", "MI Cape Town", "MICT", "SA20 • T20", listOf("mi cape town", "cape town", "sa20", "t20")),
        CricketTeamCatalogItem("sec", "Sunrisers Eastern Cape", "SEC", "SA20 • T20", listOf("sunrisers eastern cape", "eastern cape", "sa20", "t20")),
        CricketTeamCatalogItem("dsg", "Durban's Super Giants", "DSG", "SA20 • T20", listOf("durban's super giants", "durban", "super giants", "sa20", "t20")),
        CricketTeamCatalogItem("jsk", "Joburg Super Kings", "JSK", "SA20 • T20", listOf("joburg super kings", "joburg", "johannesburg", "sa20", "t20")),
        CricketTeamCatalogItem("pr", "Paarl Royals", "PR", "SA20 • T20", listOf("paarl royals", "paarl", "sa20", "t20")),
        CricketTeamCatalogItem("pc", "Pretoria Capitals", "PC", "SA20 • T20", listOf("pretoria capitals", "pretoria", "sa20", "t20")),
        CricketTeamCatalogItem("akkr", "Abu Dhabi Knight Riders", "ADKR", "ILT20 • T20", listOf("abu dhabi knight riders", "abu dhabi", "ilt20", "t20")),
        CricketTeamCatalogItem("dv", "Desert Vipers", "DV", "ILT20 • T20", listOf("desert vipers", "vipers", "ilt20", "t20")),
        CricketTeamCatalogItem("dcp", "Dubai Capitals", "DCP", "ILT20 • T20", listOf("dubai capitals", "ilt20", "t20")),
        CricketTeamCatalogItem("gg", "Gulf Giants", "GG", "ILT20 • T20", listOf("gulf giants", "ilt20", "t20")),
        CricketTeamCatalogItem("mie", "MI Emirates", "MIE", "ILT20 • T20", listOf("mi emirates", "ilt20", "t20")),
        CricketTeamCatalogItem("sw", "Sharjah Warriorz", "SW", "ILT20 • T20", listOf("sharjah warriorz", "sharjah", "ilt20", "t20")),
        CricketTeamCatalogItem("oi", "Oval Invincibles", "OI", "The Hundred", listOf("oval invincibles", "invincibles", "the hundred", "hundred")),
        CricketTeamCatalogItem("mo", "Manchester Originals", "MO", "The Hundred", listOf("manchester originals", "originals", "the hundred", "hundred")),
        CricketTeamCatalogItem("ls", "London Spirit", "LS", "The Hundred", listOf("london spirit", "spirit", "the hundred", "hundred")),
        CricketTeamCatalogItem("ns", "Northern Superchargers", "NS", "The Hundred", listOf("northern superchargers", "superchargers", "the hundred", "hundred")),
        CricketTeamCatalogItem("tr", "Trent Rockets", "TR", "The Hundred", listOf("trent rockets", "rockets", "the hundred", "hundred")),
        CricketTeamCatalogItem("wf", "Welsh Fire", "WF", "The Hundred", listOf("welsh fire", "welsh", "the hundred", "hundred")),
        CricketTeamCatalogItem("bp", "Birmingham Phoenix", "BP", "The Hundred", listOf("birmingham phoenix", "phoenix", "the hundred", "hundred")),
        CricketTeamCatalogItem("sb", "Southern Brave", "SB", "The Hundred", listOf("southern brave", "brave", "the hundred", "hundred"))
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

// Cricket scores are read every minute.
private const val CRICKET_POLL_MS = 60000L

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
    private var cricketRowRects: List<RectF> = emptyList()
    private var lastDisplayedMatch: CricketMatch? = null

    private val sansBold = Typeface.create("sans-serif-medium", Typeface.BOLD)
    private val sansNormal = Typeface.create("sans-serif", Typeface.NORMAL)

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flagPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    // Scores are read every minute while a match is live, every two minutes when one starts soon, and every five minutes
    // otherwise: fewer network calls, so less battery.
    private fun cricketPollDelayMs(): Long {
        if (matches.any { it.isLive }) return CRICKET_POLL_MS
        val now = System.currentTimeMillis()
        val startsSoon = matches.any { !it.isLive && it.startMs > now && it.startMs - now < 2L * 60 * 60 * 1000L }
        return if (startsSoon) 120000L else 300000L
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!polling) return
            if (isScreenActive()) {
                fetchSafe()
            }
            mainHandler.postDelayed(this, cricketPollDelayMs())
        }
    }

    fun isEnabled(): Boolean = prefs.getBoolean(CricketStore.PREF_ENABLED, true)

    fun hasSelectedTeams(): Boolean = followedTeams.isNotEmpty()

    fun getAvailableMatches(): List<CricketMatch> = matches.toList()

    fun getSelectedMatchId(): String = CricketStore.getSelectedMatchId(prefs)

    fun selectMatchById(matchId: String) {
        CricketStore.setSelectedMatchId(prefs, matchId)
        onFocusCricket()
        onChange()
    }

    fun refresh() {
        try {
            if (!isEnabled()) {
                stopPolling()
                matches = emptyList()
                onChange()
                return
            }
            followedTeams = CricketStore.followed(prefs)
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

    // Manual refresh from the refresh icon: reads the scores at once and starts the 1-minute timer again.
    fun refreshNow() {
        try {
            if (!isEnabled()) return
            followedTeams = CricketStore.followed(prefs)
            polling = true
            mainHandler.removeCallbacks(pollRunnable)
            fetchSafe()
            mainHandler.postDelayed(pollRunnable, CRICKET_POLL_MS)
        } catch (_: Exception) {
        }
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

    // The match whose summary is open on the expanded page. Null means the list of matches is shown.
    private var summaryMatchId: String? = null
    private val summaryBackRect = RectF()
    private val summaryBarPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun handleExpandedTap(x: Float, y: Float): Boolean {
        // A summary is open: back returns to the list, and the web button opens the match summary in the browser.
        val openId = summaryMatchId
        if (openId != null) {
            if (summaryBackRect.width() > 0f && summaryBackRect.contains(x, y)) {
                summaryMatchId = null
                onChange()
                return true
            }
            if (googleLinkRect.width() > 0f && googleLinkRect.contains(x, y)) {
                matches.firstOrNull { it.id == openId }?.let { openGoogleSummary(it) }
            }
            return true
        }
        if (googleLinkRect.width() > 0f && googleLinkRect.contains(x, y)) {
            val m = pickMatch() ?: lastDisplayedMatch
            if (m != null) {
                openGoogleSummary(m)
            } else {
                openGeneralCricketSearch()
            }
            return true
        }
        // A tap on one match row opens that match's summary inside the notch. The row order is the same as on screen.
        val index = cricketRowRects.indexOfFirst { it.contains(x, y) }
        val ordered = cricketListOrder()
        if (index >= 0 && index < ordered.size) {
            summaryMatchId = ordered[index].id
            CricketStore.setSelectedMatchId(prefs, ordered[index].id)
            onChange()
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
        } catch (ignored: Exception) {
        }
    }

    // True when one of the two teams of the match is one of the followed teams.
    private fun isFollowedMatch(m: CricketMatch): Boolean {
        return teamMatchesFollowList(m.teamA.name, m.teamA.abbr, m.teamA.id, followedTeams) ||
            teamMatchesFollowList(m.teamB.name, m.teamB.abbr, m.teamB.id, followedTeams)
    }

    // A match belongs to a followed team only when one of its team names is exactly that team's name or one of
    // the aliases listed for it. Substring and short-code matching is not used: it let other teams into the list
    // (for example "Mumbai Indians" contains "india", and "MS" is the short code of more than one team).
    private fun teamMatchesFollowList(teamName: String, teamAbbr: String, teamId: String, followed: List<FollowedCricketTeam>): Boolean {
        if (followed.isEmpty()) return false
        val name = teamName.trim().lowercase(Locale.US)
        if (name.isEmpty()) return false
        return followed.any { f ->
            f.name.trim().lowercase(Locale.US) == name ||
                f.leagues.any { alias -> alias.trim().lowercase(Locale.US) == name }
        }
    }

    // Cricket series. The ESPN header lists some of them (three regions, refreshed every 15 minutes), and every
    // scoreboard response adds the leagues it lists. Each poll reads the generic scoreboard, the series that are live
    // and eight known series in turn, so ESPN is not asked for dozens of pages at once.
    private val cricketKnownIds = LinkedHashSet<String>()
    private val cricketLiveIds = HashSet<String>()
    private var cricketRotation = 0
    private var cricketHeaderAt = 0L
    private var cricketHeaderEvents = JSONArray()
    private var cricketPollCount = 0
    // Batters, bowlers and the current bowler of each match, read from ESPN's summary in the background.
    private val cricketCards = HashMap<String, CricketCard>()
    private val cricketCardPending = HashSet<String>()
    // When each ball was first drawn, so a new ball grows in once.
    private val ballSeenAt = HashMap<String, Long>()
    // Note about the last read ("series read, known, events, for your teams"), shown when no match is found.
    @Volatile
    private var cricketReadNote = ""
    // True while a read is running, so reads never pile up on the single worker thread.
    @Volatile
    private var cricketFetchRunning = false

    private fun learnLeagueIds(body: String) {
        try {
            val leagues = JSONObject(body).optJSONArray("leagues") ?: return
            for (i in 0 until leagues.length()) {
                val id = leagues.optJSONObject(i)?.optString("id", "") ?: ""
                if (id.isNotBlank() && id.all { it.isDigit() }) {
                    cricketKnownIds.add(id)
                }
            }
        } catch (_: Exception) {
        }
    }


    private fun fetchSafe() {
        // Read the followed teams again, so a team picked in settings is used at the very next refresh.
        followedTeams = CricketStore.followed(prefs)
        val followedSnapshot = followedTeams.toList()
        if (cricketFetchRunning) return
        cricketFetchRunning = true
        try {
            executor.execute {
                try {
                    val parsed = ArrayList<CricketMatch>()
                    var seriesRead = 0
                    var eventsRead = 0
                    cricketPollCount++
                    val now = System.currentTimeMillis()
                    // The header lists the series playing today, with their numeric ids and events. ESPN serves it from the web
                    // host first; the app host is the second try. It is read every 15 minutes, and again a minute later when the
                    // last read failed.
                    var headerOk = false
                    if (now - cricketHeaderAt > 15 * 60 * 1000L) {
                        val zone = java.util.TimeZone.getDefault().id
                        val fresh = JSONArray()
                        for (region in listOf("in", "us", "gb")) {
                            for (host in listOf("https://site.web.api.espn.com", "https://site.api.espn.com")) {
                                val url = host + "/apis/personalized/v2/scoreboard/header?sport=cricket&region=" +
                                    region + "&tz=" + zone + "&t=" + now
                                val body = httpGetText(url) ?: continue
                                var node: Any? = null
                                try {
                                    node = JSONObject(body)
                                } catch (_: Exception) {
                                }
                                if (node == null) continue
                                val found = LinkedHashSet<String>()
                                collectCricketLeagueIds(node, found)
                                if (found.isNotEmpty()) {
                                    cricketKnownIds.addAll(found)
                                    collectCricketEvents(node, fresh)
                                    headerOk = true
                                    break
                                }
                            }
                        }
                        if (headerOk) {
                            cricketHeaderEvents = fresh
                            cricketHeaderAt = now
                        } else {
                            cricketHeaderAt = now - 14 * 60 * 1000L
                        }
                    } else {
                        headerOk = true
                    }
                    val headerEvents = cricketHeaderEvents

                    // The poll reads the generic scoreboard, the live series, and eight known series in turn.
                    val range = dateRange()
                    val known = cricketKnownIds.toList()
                    val scan = LinkedHashSet<String>()
                    scan.addAll(cricketLiveIds)
                    if (known.isNotEmpty()) {
                        val start = cricketRotation % known.size
                        for (k in 0 until minOf(8, known.size)) {
                            scan.add(known[(start + k) % known.size])
                        }
                        cricketRotation = (start + 8) % known.size
                    }
                    val urls = ArrayList<Pair<String, String>>()
                    for (id in scan) {
                        urls.add(Pair(id, "https://site.api.espn.com/apis/site/v2/sports/cricket/$id/scoreboard"))
                    }
                    val liveNow = HashSet<String>()
                    for (pair in urls) {
                        val leagueId = pair.first
                        val base = pair.second
                        val stamp = System.currentTimeMillis()
                        val body = httpGetText("$base?dates=$range&t=$stamp") ?: httpGetText("$base?t=$stamp") ?: continue
                        seriesRead++
                        learnLeagueIds(body)
                        val events = parseCricketScoreboard(body).map { if (it.leagueId.isBlank()) it.copy(leagueId = leagueId) else it }
                        eventsRead += events.size
                        if (leagueId.isNotBlank() && events.any { cricketRank(it) == 0 }) {
                            liveNow.add(leagueId)
                        }
                        parsed.addAll(events)
                    }
                    cricketLiveIds.clear()
                    cricketLiveIds.addAll(liveNow)

                    if (headerEvents.length() > 0) {
                        try {
                            parsed.addAll(parseCricketScoreboard(JSONObject().put("events", headerEvents).toString()))
                        } catch (_: Exception) {
                        }
                    }
                    // Every match read today, from the header and from the series scoreboards. The list puts followed teams first.
                    val allMatches = parsed.distinctBy { it.id }
                    val readOk = headerOk || seriesRead > 0
                    cricketReadNote = if (readOk) "" else "Couldn't reach ESPN. Check your internet."
                    android.util.Log.d("TenzoCricket", "header " + headerOk + ", known " + cricketKnownIds.size +
                        ", scoreboards " + seriesRead + ", events " + eventsRead + ", matches " + allMatches.size)
                    mainHandler.post {
                        if (!polling) return@post
                        applyMatches(allMatches)
                    }
                } catch (_: Exception) {
                    cricketReadNote = "Read failed, retrying on the next refresh"
                } finally {
                    cricketFetchRunning = false
                }
            }
        } catch (_: Exception) {
            cricketFetchRunning = false
        }
    }

    // Reads ESPN's summary of one match in the background. The league is tried first; the match id alone and the web
    // version of the summary follow while the batters, bowlers or the balls of the over are still missing.
    private fun loadCricketCard(m: CricketMatch) {
        if (m.id.isBlank()) return
        if (!cricketCardPending.add(m.id)) return
        try {
            executor.execute {
                var best: CricketCard? = null
                try {
                    val query = "/summary?event=" + m.id + "&lang=en&region=in"
                    val urls = ArrayList<String>()
                    if (m.leagueId.isNotBlank()) {
                        urls.add("https://site.api.espn.com/apis/site/v2/sports/cricket/" + m.leagueId + query)
                    }
                    urls.add("https://site.api.espn.com/apis/site/v2/sports/cricket/summary?event=" + m.id + "&lang=en&region=in")
                    if (m.leagueId.isNotBlank()) {
                        urls.add("https://site.web.api.espn.com/apis/site/v2/sports/cricket/" + m.leagueId + query)
                    }
                    for (url in urls) {
                        val result = httpGetWithCode(url)
                        val body = result.second
                        if (body == null) {
                            android.util.Log.d("TenzoCricket", "summary HTTP " + result.first + " " + url)
                            continue
                        }
                        val card = parseCricketCard(body) ?: continue
                        val current = best
                        if (current == null || card.batting.size + card.overBalls.size > current.batting.size + current.overBalls.size) {
                            best = card
                        }
                        val chosen = best
                        if (chosen != null && chosen.batting.isNotEmpty() && chosen.overBalls.isNotEmpty()) {
                            break
                        }
                    }
                } catch (_: Exception) {
                }
                val got = best
                mainHandler.post {
                    cricketCardPending.remove(m.id)
                    cricketCards[m.id] = got ?: CricketCard(emptyList(), emptyList(), "", System.currentTimeMillis())
                    onChange()
                }
            }
        } catch (_: Exception) {
            cricketCardPending.remove(m.id)
        }
    }

    private fun httpGetWithCode(urlStr: String): Pair<Int, String?> {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(urlStr).openConnection() as HttpURLConnection
            conn.connectTimeout = 6500
            conn.readTimeout = 6500
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) TenzoNotch")
            val code = conn.responseCode
            if (code !in 200..299) {
                Pair(code, null)
            } else {
                Pair(code, conn.inputStream.bufferedReader().use { it.readText() })
            }
        } catch (_: Exception) {
            Pair(-1, null)
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    // The name of a player: the athlete's display name, else the player's own display name or name.
    private fun cricketPlayerName(p: JSONObject): String {
        val fromAthlete = p.optJSONObject("athlete")?.optString("displayName", "") ?: ""
        if (fromAthlete.isNotBlank()) return fromAthlete
        val display = p.optString("displayName", "")
        if (display.isNotBlank()) return display
        return p.optString("name", "")
    }

    // The first list of players under one of the given keys (for example "batsmen" or "batters").
    private fun playerArray(obj: JSONObject, vararg keys: String): JSONArray? {
        for (k in keys) {
            val arr = obj.optJSONArray(k)
            if (arr != null) return arr
        }
        return null
    }

    // A value of a player: a direct field such as "runs": 65, otherwise one of the stats.
    private fun fieldValue(p: JSONObject, vararg keys: String): String {
        for (k in keys) {
            val text = when (val raw = p.opt(k)) {
                is String -> raw
                is Number -> raw.toString()
                else -> ""
            }
            if (text.isNotBlank()) return text
        }
        return statValue(p, *keys)
    }

    // A stat of a player when the stats come as a list of {name, text, value} or as an object keyed by name.
    private fun statValue(p: JSONObject, vararg keys: String): String {
        val list = p.optJSONArray("stats") ?: p.optJSONArray("statistics")
        if (list != null) {
            for (i in 0 until list.length()) {
                val s = list.optJSONObject(i) ?: continue
                val nm = s.optString("name", "")
                val tx = s.optString("text", "")
                if (keys.any { it.equals(nm, ignoreCase = true) || it.equals(tx, ignoreCase = true) }) {
                    val v = s.optString("value", "").ifBlank { s.optString("displayValue", "") }
                    if (v.isNotBlank()) return v
                }
            }
            return ""
        }
        val obj = p.optJSONObject("stats") ?: p.optJSONObject("statistics") ?: return ""
        val names = obj.keys()
        while (names.hasNext()) {
            val k = names.next()
            val raw = obj.opt(k)
            val tx = if (raw is JSONObject) raw.optString("text", "") else ""
            if (keys.any { it.equals(k, ignoreCase = true) || it.equals(tx, ignoreCase = true) }) {
                val v = when (raw) {
                    is JSONObject -> raw.optString("value", "")
                    is String -> raw
                    is Number -> raw.toString()
                    else -> ""
                }
                if (v.isNotBlank()) return v
            }
        }
        return ""
    }

    // A batter who is not out: ESPN marks it with a flag, or says so in the text of the dismissal.
    private fun isNotOutBatter(p: JSONObject): Boolean {
        if (p.optBoolean("notOut", false) || p.optBoolean("isNotOut", false) || p.optBoolean("notout", false)) return true
        for (k in listOf("dismissal", "dismissalText", "status", "outText", "howOut")) {
            if (p.optString(k, "").contains("not out", ignoreCase = true)) return true
        }
        return false
    }

    // The batters of one innings, in batting order.
    private fun readInningsBatters(inn: JSONObject): List<CricketBatLine> {
        val out = ArrayList<CricketBatLine>()
        val list = playerArray(inn, "batsmen", "batters", "batting") ?: return out
        for (i in 0 until list.length()) {
            val p = list.optJSONObject(i) ?: continue
            val name = cricketPlayerName(p)
            if (name.isBlank()) continue
            val runs = fieldValue(p, "runs", "R")
            val balls = fieldValue(p, "balls", "ballsFaced", "B")
            if (runs.isBlank() && balls.isBlank()) continue
            out.add(CricketBatLine(team = "", name = name, runs = runs, balls = balls,
                fours = fieldValue(p, "fours", "4s"), sixes = fieldValue(p, "sixes", "6s"),
                sr = fieldValue(p, "strikeRate", "SR"), onStrike = false, notOut = isNotOutBatter(p)))
        }
        return out
    }

    // The bowlers of one innings: their overs, maidens, runs, wickets and economy. A value is taken from the field with its
    // usual name, or else from the field whose name contains the word (for example "oversBowled").
    private fun readInningsBowlers(inn: JSONObject): List<CricketBowlLine> {
        val out = ArrayList<CricketBowlLine>()
        val list = playerArray(inn, "bowlers", "bowling") ?: return out
        for (i in 0 until list.length()) {
            val p = list.optJSONObject(i) ?: continue
            val name = cricketPlayerName(p)
            if (name.isBlank()) continue
            val overs = fuzzyValue(p, listOf("overs", "O"), "over")
            if (overs.isBlank()) continue
            out.add(CricketBowlLine("", name, overs,
                fuzzyValue(p, listOf("maidens", "M"), "maiden"),
                fuzzyValue(p, listOf("conceded", "runs", "R"), "conced"),
                fuzzyValue(p, listOf("wickets", "W"), "wicket"),
                fuzzyValue(p, listOf("economy", "economyRate", "ECON"), "econ")))
        }
        return out
    }

    // A value of a player: the first of the given names, else the first field whose name contains the word.
    private fun fuzzyValue(p: JSONObject, names: List<String>, word: String): String {
        val exact = fieldValue(p, *names.toTypedArray())
        if (exact.isNotBlank()) return exact
        val keys = p.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k.contains(word, ignoreCase = true)) {
                val text = when (val raw = p.opt(k)) {
                    is String -> raw
                    is Number -> raw.toString()
                    else -> ""
                }
                if (text.isNotBlank()) return text
            }
        }
        return ""
    }

    // Adds a player's name to the list, once.
    private fun addCricketName(name: String, out: MutableList<String>) {
        if (name.isNotBlank() && !out.contains(name)) {
            out.add(name)
        }
    }

    // Collects the player names under the given keys anywhere in the given node (a single player or a list of them).
    private fun collectCricketRoleNames(node: Any?, roles: Set<String>, out: MutableList<String>, depth: Int) {
        if (depth > 12) return
        when (node) {
            is JSONObject -> {
                val keys = node.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val child = node.opt(k)
                    if (roles.contains(k)) {
                        if (child is JSONObject) {
                            addCricketName(cricketPlayerName(child), out)
                        } else if (child is JSONArray) {
                            for (i in 0 until child.length()) {
                                val p = child.optJSONObject(i) ?: continue
                                addCricketName(cricketPlayerName(p), out)
                            }
                        }
                    }
                    collectCricketRoleNames(child, roles, out, depth + 1)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectCricketRoleNames(node.opt(i), roles, out, depth + 1)
                }
            }
        }
    }

    // Collects every over of the answer: an object that has a list of comments.
    private fun collectCricketOvers(node: Any?, out: MutableList<JSONObject>, depth: Int) {
        if (depth > 12) return
        when (node) {
            is JSONObject -> {
                if (node.optJSONArray("comments") != null) {
                    out.add(node)
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    collectCricketOvers(node.opt(k), out, depth + 1)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectCricketOvers(node.opt(i), out, depth + 1)
                }
            }
        }
    }

    // The first list under the given key anywhere in the answer.
    private fun findArrayByKey(node: Any?, key: String, depth: Int): JSONArray? {
        if (depth > 12) return null
        when (node) {
            is JSONObject -> {
                val direct = node.optJSONArray(key)
                if (direct != null) return direct
                val keys = node.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val found = findArrayByKey(node.opt(k), key, depth + 1)
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findArrayByKey(node.opt(i), key, depth + 1)
                    if (found != null) return found
                }
            }
        }
        return null
    }

    // The label of one ball from its commentary: W, 4, 6, Wd, Nb, the runs, or a dot for no run.
    private fun cricketBallLabel(c: JSONObject): String {
        val t = c.optString("text", "").lowercase(Locale.US)
        val dismissal = c.optString("dismissalText", "")
        return when {
            dismissal.isNotBlank() || t.contains(" out") || t.contains("wicket") -> "W"
            t.contains("no ball") -> "Nb"
            t.contains("wide") -> "Wd"
            t.contains("six") -> "6"
            t.contains("four") -> "4"
            else -> {
                val runMatch = Regex("(\\d)\\s*run").find(t)
                if (runMatch != null) runMatch.groupValues[1] else "\u2022"
            }
        }
    }

    // The balls of the latest over. Each comment that reads "X to Y, ..." is one ball; without over lists, the flat commentary is used.
    private fun readCricketOverBalls(root: JSONObject): List<CricketOverBall> {
        val overs = ArrayList<JSONObject>()
        collectCricketOvers(root, overs, 0)
        if (overs.isEmpty()) {
            val flat = findArrayByKey(root, "commentary", 0) ?: return emptyList()
            val lines = ArrayList<JSONObject>()
            for (i in 0 until flat.length()) {
                val o = flat.optJSONObject(i) ?: continue
                if (o.optString("text", "").contains(" to ")) lines.add(o)
            }
            return lines.takeLast(6).mapIndexed { i, o ->
                CricketOverBall(o.optString("id", "").ifBlank { o.optString("text", "").take(20) + i }, cricketBallLabel(o))
            }
        }
        var latest: JSONObject? = null
        var latestSeq = Long.MIN_VALUE
        for (ov in overs) {
            val cs = ov.optJSONArray("comments") ?: continue
            for (i in 0 until cs.length()) {
                val c = cs.optJSONObject(i) ?: continue
                val seq = c.optLong("commSeq", Long.MIN_VALUE)
                if (seq > latestSeq && c.optString("text", "").isNotBlank()) {
                    latestSeq = seq
                    latest = ov
                }
            }
        }
        val cs = (latest ?: overs.last()).optJSONArray("comments") ?: return emptyList()
        val deliveries = ArrayList<Pair<Long, JSONObject>>()
        val anyText = ArrayList<Pair<Long, JSONObject>>()
        for (i in 0 until cs.length()) {
            val c = cs.optJSONObject(i) ?: continue
            val text = c.optString("text", "")
            if (text.isBlank()) continue
            val item = Pair(c.optLong("commSeq", i.toLong()), c)
            anyText.add(item)
            if (text.contains(" to ")) deliveries.add(item)
        }
        val chosen = if (deliveries.isNotEmpty()) deliveries else anyText
        chosen.sortBy { it.first }
        return chosen.takeLast(6).map { CricketOverBall(it.first.toString(), cricketBallLabel(it.second)) }
    }

    // Reads the summary of one match: the batters and bowlers (from ESPN's match cards when they are there, otherwise from
    // the current innings), the balls of the latest over, ESPN's own trail and session wording, and the bowler and the
    // batters at the crease from the match situation.
    private fun parseCricketCard(body: String): CricketCard? {
        return try {
            val root = JSONObject(body)
            // The innings in ESPN's order. The current one is the latest that still has a batter not out or at the crease.
            val innings = ArrayList<JSONObject>()
            collectCricketInnings(root.optJSONArray("matchcards") ?: root, innings, 0)
            val atCrease = ArrayList<String>()
            val situation = root.optJSONObject("situation")
            if (situation != null) {
                collectCricketRoleNames(situation, setOf("batsmen", "batters", "batsman", "batter", "striker", "strikers"), atCrease, 0)
            }
            var inn: JSONObject? = null
            for (i in innings.indices.reversed()) {
                val bats = readInningsBatters(innings[i])
                if (bats.any { b -> b.notOut || atCrease.any { sameCricketName(it, b.name) } }) {
                    inn = innings[i]
                    break
                }
            }
            if (inn == null) inn = innings.lastOrNull()
            // The players of the current innings only; each one carries the team that ESPN gives him.
            val players = ArrayList<Pair<String, JSONObject>>()
            if (inn != null) CricketHelpers.collectAthletes(inn, "", players, 0)
            val cardBat = ArrayList<CricketBatLine>()
            val cardBowl = ArrayList<CricketBowlLine>()
            for (pair in players) {
                val p = pair.second
                val name = cricketPlayerName(p)
                if (name.isBlank()) continue
                val overs = fieldValue(p, "overs", "O")
                if (overs.isNotBlank()) {
                    cardBowl.add(CricketBowlLine(pair.first, name, overs, fieldValue(p, "maidens", "M"),
                        fieldValue(p, "conceded", "runs", "R"), fieldValue(p, "wickets", "W"), fieldValue(p, "economy", "economyRate", "ECON")))
                } else {
                    val runs = fieldValue(p, "runs", "R")
                    val balls = fieldValue(p, "balls", "ballsFaced", "B")
                    if (runs.isNotBlank() || balls.isNotBlank()) {
                        cardBat.add(CricketBatLine(pair.first, name, runs, balls, fieldValue(p, "fours", "4s"),
                            fieldValue(p, "sixes", "6s"), fieldValue(p, "strikeRate", "SR"), false, isNotOutBatter(p)))
                    }
                }
            }
            val batting = if (cardBat.isNotEmpty()) cardBat else if (inn != null) readInningsBatters(inn) else emptyList<CricketBatLine>()
            val bowling = if (cardBowl.isNotEmpty()) cardBowl else if (inn != null) readInningsBowlers(inn) else emptyList<CricketBowlLine>()
            // The team batting now: the team of this innings' batters.
            val battingTeamId = cardBat.map { it.team }.filter { it.isNotBlank() }
                .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
                ?: (if (inn != null) cricketInningsTeam(inn) else "")
            // Every innings' score for each team, in ESPN's order ("384 & 25/0 (9)").
            val totals = LinkedHashMap<String, MutableList<String>>()
            for (one in innings) {
                val team = cricketInningsTeam(one)
                val text = cricketInningsText(one, one === inn)
                if (team.isNotBlank() && text.isNotBlank()) totals.getOrPut(team) { ArrayList() }.add(text)
            }
            val overBalls = readCricketOverBalls(root)
            val infoLine = CricketHelpers.findText(root, listOf("trail by"), 90, 0)
                .ifBlank { CricketHelpers.findText(root, listOf("lead by"), 90, 0) }
            val sessionLine = CricketHelpers.findText(root, listOf("session", "day"), 90, 0)
            CricketCard(
                batting = batting.map { b -> if (atCrease.any { sameCricketName(it, b.name) }) b.copy(onStrike = true) else b },
                bowling = bowling,
                currentBowler = "",
                loadedAt = System.currentTimeMillis(),
                overBalls = overBalls,
                strikers = atCrease,
                infoLine = infoLine,
                sessionLine = sessionLine,
                series = Regex("Test \\d+ of \\d+").find(body)?.value ?: "",
                battingTeamId = battingTeamId,
                inningsText = totals.mapValues { entry -> entry.value.joinToString(" & ") }
            )
        } catch (_: Exception) {
            null
        }
    }

    // The innings of the match in ESPN's order: each object with batters and bowlers.
    private fun collectCricketInnings(node: Any?, out: MutableList<JSONObject>, depth: Int) {
        if (depth > 10) return
        when (node) {
            is JSONObject -> {
                if (playerArray(node, "batsmen", "batters", "batting") != null && playerArray(node, "bowlers", "bowling") != null) {
                    out.add(node)
                    return
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    collectCricketInnings(node.opt(keys.next()), out, depth + 1)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectCricketInnings(node.opt(i), out, depth + 1)
                }
            }
        }
    }

    // The team that batted in an innings: the team that ESPN gives most of its batters.
    private fun cricketInningsTeam(inn: JSONObject): String {
        val players = ArrayList<Pair<String, JSONObject>>()
        CricketHelpers.collectAthletes(inn, "", players, 0)
        val teams = players.filter { fieldValue(it.second, "overs", "O").isBlank() }.map { it.first }.filter { it.isNotBlank() }
        return teams.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            ?: inn.optJSONObject("team")?.optString("id", "").orEmpty()
    }

    // The extras of an innings ("10", or "10 (b 2, lb 5)"), when ESPN gives them.
    private fun cricketExtrasOf(inn: JSONObject): Int? {
        for (key in listOf("extras", "extra", "extrasRuns")) {
            val text = when (val raw = inn.opt(key)) {
                is Number -> raw.toString()
                is String -> raw
                is JSONObject -> listOf("value", "runs", "displayValue").map { raw.optString(it, "") }.firstOrNull { it.isNotBlank() }.orEmpty()
                else -> ""
            }
            val digits = Regex("^\\s*(\\d+)").find(text)?.groupValues?.get(1)
            if (digits != null) return digits.toInt()
        }
        return null
    }

    // An innings as Google writes it: "384" when it is over, "25/0 (9)" for the innings being played. Empty when the extras are unknown.
    private fun cricketInningsText(inn: JSONObject, current: Boolean): String {
        val extras = cricketExtrasOf(inn) ?: return ""
        val bats = readInningsBatters(inn)
        val runs = bats.sumOf { it.runs.toIntOrNull() ?: 0 } + extras
        val wickets = bats.count { !it.notOut && it.balls.isNotBlank() }
        if (!current) return if (wickets >= 10) runs.toString() else runs.toString() + "/" + wickets.toString()
        val balls = readInningsBowlers(inn).sumOf { b ->
            val parts = b.overs.trim().split(".")
            (parts.getOrNull(0)?.toIntOrNull() ?: 0) * 6 + (parts.getOrNull(1)?.toIntOrNull() ?: 0)
        }
        val fraction = if (balls % 6 == 0) "" else "." + (balls % 6).toString()
        val score = runs.toString() + (if (wickets >= 10) "" else "/" + wickets.toString())
        return score + " (" + (balls / 6).toString() + fraction + ")"
    }

    // The status in words: the detail that says more than "Live" (Lunch, Stumps, End of Day 3), else the short one.
    private fun pickCricketStatus(t: JSONObject): String {
        val options = listOf(t.optString("detail", ""), t.optString("shortDetail", ""), t.optString("description", ""))
            .map { it.trim() }.filter { it.isNotBlank() }
        return options.firstOrNull { !it.equals("live", ignoreCase = true) && !it.equals("in progress", ignoreCase = true) }
            ?: options.firstOrNull().orEmpty()
    }

    // Walks the whole header response and keeps the league ids: "leagueId" values and the "id" of every league.
    private fun collectCricketLeagueIds(node: Any?, out: MutableSet<String>) {
        when (node) {
            is JSONObject -> {
                val keys = node.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = node.opt(key)
                    if (key == "leagueId" && value != null) addDigitsId(value.toString(), out)
                    if (key == "leagues" && value is JSONArray) {
                        for (j in 0 until value.length()) {
                            val league = value.optJSONObject(j) ?: continue
                            addDigitsId(league.opt("id")?.toString() ?: "", out)
                        }
                    }
                    collectCricketLeagueIds(value, out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectCricketLeagueIds(node.opt(i), out)
                }
            }
        }
    }

    private fun addDigitsId(text: String, out: MutableSet<String>) {
        if (text.isNotEmpty() && text.all { it.isDigit() }) out.add(text)
    }

    // Collects the event objects (the ones with competitions) that the header already carries.
    private fun collectCricketEvents(node: Any?, out: JSONArray) {
        when (node) {
            is JSONObject -> {
                if (node.has("competitions") && node.has("id")) {
                    out.put(node)
                    return
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    collectCricketEvents(node.opt(keys.next()), out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectCricketEvents(node.opt(i), out)
                }
            }
        }
    }

    // Date window for the scoreboard: 14 days back to 30 days ahead, written as yyyyMMdd-yyyyMMdd.
    private fun dateRange(): String {
        val fmt = SimpleDateFormat("yyyyMMdd", Locale.US)
        val now = System.currentTimeMillis()
        val day = 86400000L
        return fmt.format(Date(now - 14 * day)) + "-" + fmt.format(Date(now + 30 * day))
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
            val rootLeague = root.optJSONArray("leagues")?.optJSONObject(0)
            val defaultLeague = rootLeague?.optString("abbreviation", "CRICKET") ?: "CRICKET"
            val rootLeagueId = rootLeague?.optString("id", "") ?: ""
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
                val state = statusObj?.optJSONObject("type")?.optString("state", "") ?: ""
                val shortDetail = statusObj?.optJSONObject("type")?.let { t -> pickCricketStatus(t) } ?: ""
                val isLive = state == "in"

                val leagueLabel = ev.optJSONObject("season")?.optString("slug", "")
                    ?.takeIf { it.isNotBlank() }?.uppercase(Locale.US)
                    ?: defaultLeague.uppercase(Locale.US)
                val evLeagueId = ev.optJSONObject("league")?.optString("id", "")?.takeIf { it.isNotBlank() } ?: rootLeagueId

                val tA = parseCompetitor(c0, fallbackId = "a_$i", fallbackAbbr = "TM1")
                val tB = parseCompetitor(c1, fallbackId = "b_$i", fallbackAbbr = "TM2")
                val batters = parseBatters(c0, c1)
                val balls = parseRecentBalls(comp)
                val latestWicket = balls.lastOrNull { it.isWicket }?.let {
                    "Wicket at ${it.overBall} (${it.label})"
                } ?: ""

                val liveBowlerNames = ArrayList<String>()
                collectCricketRoleNames(ev, setOf("bowler"), liveBowlerNames, 0)
                out.add(
                    CricketMatch(
                        id = id,
                        league = leagueLabel,
                        title = title,
                        statusText = shortDetail.ifBlank { if (isLive) "LIVE" else "MATCH" },
                        isLive = isLive,
                        teamA = tA,
                        teamB = tB,
                        batters = batters,
                        recentBalls = balls,
                        latestWicketText = latestWicket,
                        startMs = parseIsoMs(ev.optString("date", "")),
                        state = state,
                        leagueId = evLeagueId,
                        liveBowler = liveBowlerNames.firstOrNull() ?: ""
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    // The competitor as parsed, plus the team logo that ESPN gives for it.
    private fun parseCompetitor(c: JSONObject, fallbackId: String, fallbackAbbr: String): CricketTeamScore {
        val base = parseCompetitorBase(c, fallbackId, fallbackAbbr)
        val teamObj = c.optJSONObject("team") ?: JSONObject()
        var logo = teamObj.optString("logo", "")
        if (logo.isBlank()) {
            logo = teamObj.optJSONArray("logos")?.optJSONObject(0)?.optString("href", "") ?: ""
        }
        return base.copy(logoUrl = logo)
    }

    private fun parseCompetitorBase(c: JSONObject, fallbackId: String, fallbackAbbr: String): CricketTeamScore {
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

        // "108/2 (41.0 ov)" or "372 (93.2 ov)": the runs, the wickets (when given) and the overs are read from the text.
        val scoreMatch = Regex("(\\d+)(?:\\s*/\\s*(\\d+))?(?:\\s*\\(([\\d.]+))?").find(scoreRaw)
        if (scoreMatch != null) {
            runs = scoreMatch.groupValues[1].toIntOrNull() ?: 0
            wickets = scoreMatch.groupValues[2].toIntOrNull() ?: 0
            if (scoreMatch.groupValues[3].isNotBlank()) oversText = scoreMatch.groupValues[3] + " Ov"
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

    private fun parseBatters(c0: JSONObject, c1: JSONObject): List<CricketPlayerLine> {
        val out = ArrayList<CricketPlayerLine>()
        try {
            val sources = listOf(c0, c1)
            for (src in sources) {
                val leaders = src.optJSONArray("leaders") ?: continue
                for (i in 0 until leaders.length()) {
                    val lObj = leaders.optJSONObject(i) ?: continue
                    val lArr = lObj.optJSONArray("leaders") ?: continue
                    for (j in 0 until lArr.length()) {
                        val item = lArr.optJSONObject(j) ?: continue
                        val ath = item.optJSONObject("athlete") ?: continue
                        val pName = ath.optString("shortName", ath.optString("displayName", "")).trim()
                        if (pName.isBlank()) continue
                        val runs = item.optDouble("value", 0.0).toInt()
                        out.add(
                            CricketPlayerLine(
                                name = pName,
                                runs = runs,
                                balls = 0,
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
        matches = list.sortedWith(compareBy<CricketMatch>({ cricketRank(it) }, { if (cricketRank(it) == 2) -it.startMs else it.startMs }))
        CricketStore.lastMatches = matches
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
        if (matches.isEmpty()) return null
        val selectedId = getSelectedMatchId()
        if (selectedId.isNotBlank()) {
            matches.firstOrNull { it.id == selectedId }?.let { return it }
        }
        // Without a chosen match, the collapsed pill follows the followed teams only: a live match first, then the next
        // fixture, then the latest result.
        val mine = matches.filter { isFollowedMatch(it) }
        if (mine.isEmpty()) return null
        return mine.firstOrNull { it.isLive }
            ?: mine.filter { cricketRank(it) == 1 }.minByOrNull { it.startMs }
            ?: mine.filter { cricketRank(it) == 2 }.maxByOrNull { it.startMs }
            ?: mine.firstOrNull()
    }

    private fun battingAndBowlingPair(m: CricketMatch): Pair<CricketTeamScore, CricketTeamScore> {
        return when {
            m.teamA.isBatting && !m.teamB.isBatting -> Pair(m.teamA, m.teamB)
            m.teamB.isBatting && !m.teamA.isBatting -> Pair(m.teamB, m.teamA)
            m.teamB.runs > 0 && m.teamB.runs < m.teamA.runs -> Pair(m.teamB, m.teamA)
            else -> Pair(m.teamA, m.teamB)
        }
    }


    private fun leagueOrTeamPalette(key: String): Pair<Int, Int> {
        return when {
            key.contains("mumbai") || key == "mi" -> Color.parseColor("#004BA0") to Color.parseColor("#D1AB3E")
            key.contains("chennai") || key == "csk" -> Color.parseColor("#F9CD05") to Color.parseColor("#0081E9")
            key.contains("bangalore") || key == "rcb" -> Color.parseColor("#EC1C24") to Color.parseColor("#111111")
            key.contains("kolkata") || key == "kkr" -> Color.parseColor("#3A225D") to Color.parseColor("#B3995D")
            key.contains("deccan") || key.contains("hyderabad") || key == "srh" -> Color.parseColor("#0F2342") to Color.parseColor("#FF822A")
            key.contains("lahore") || key == "lq" -> Color.parseColor("#1B8A3D") to Color.parseColor("#97D700")
            key.contains("karachi") || key == "kk" -> Color.parseColor("#0053A0") to Color.parseColor("#E31837")
            key.contains("islamabad") || key == "iu" -> Color.parseColor("#E31837") to Color.parseColor("#F7941D")
            key.contains("peshawar") || key == "pz" -> Color.parseColor("#FFC20E") to Color.parseColor("#1C1C1C")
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

        val (batTeam, bowlTeam) = battingAndBowlingPair(m)
        val flagW = 20f * d
        val flagH = 13f * d
        val flagRect = RectF(padX, cy - flagH / 2f, padX + flagW, cy + flagH / 2f)
        CricketMarks.drawMark(canvas, flagRect, batTeam.name, batTeam.abbr, d)

        textPaint.typeface = sansBold
        textPaint.textSize = (11.5f * d).coerceIn(10f, rect.height() * 0.34f)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.WHITE
        val fm = textPaint.fontMetrics
        val baseY = cy - (fm.ascent + fm.descent) / 2f
        canvas.drawText("${batTeam.abbr} ${batTeam.runs}/${batTeam.wickets}", flagRect.right + 6f * d, baseY, textPaint)

        val animActive = isAnimActive()
        textPaint.textSize = (9.5f * d).coerceIn(8.8f, rect.height() * 0.28f)
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = when {
            animActive && animKind == 1 -> Color.parseColor("#FF453A")
            animActive && (animKind == 2 || animKind == 3) -> Color.parseColor("#30D158")
            else -> Color.parseColor("#64D2FF")
        }
        val rightStr = if (animActive) "${bowlTeam.oversText} • $animBallText" else "${bowlTeam.abbr} ${bowlTeam.oversText}"
        canvas.drawText(rightStr, rect.right - padX, baseY, textPaint)
    }

    fun drawExpanded(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, d: Float) {
        // A match summary is open: it replaces the list until the back button is pressed.
        val openId = summaryMatchId
        val openMatch = if (openId == null) null else matches.firstOrNull { it.id == openId }
        if (openId != null && openMatch == null) summaryMatchId = null
        if (openMatch != null) {
            drawCricketSummary(canvas, left, top, right, bottom, d, openMatch)
            return
        }
        // The Google bar sits at the bottom, with the same size as before.
        val linkH = 17f * d
        val mainBottom = (bottom - linkH - 4f * d).coerceAtLeast(top + 28f * d)
        drawGoogleLinkBar(canvas, left, mainBottom + 2f * d, right, bottom, d)
        val listRect = RectF(left, top, right, mainBottom)
        val message = when {
            !isEnabled() -> "CRICKET MODE IS OFF"
            matches.isEmpty() -> "No cricket match today"
            else -> ""
        }
        if (message.isNotEmpty()) {
            // The note tells what the last read found, so it is clear that the series were checked.
            if (matches.isEmpty() && cricketReadNote.isNotEmpty()) {
                drawCricketText(canvas, cricketReadNote, listRect.centerX(), listRect.centerY() + 16f * d, 8.5f * d,
                    Color.parseColor("#CBD5E1"), false, true, listRect.width() - 20f * d)
            }
            cricketRowRects = emptyList()
            textPaint.typeface = sansBold
            textPaint.textSize = 12f * d
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = Color.WHITE
            val fm = textPaint.fontMetrics
            canvas.drawText(message, listRect.centerX(), listRect.centerY() - (fm.ascent + fm.descent) / 2f, textPaint)
            return
        }
        // Every match of the followed teams: live first, then matches still to come, then finished ones.
        val rows = cricketListOrder().map { cricketRow(it) }
        cricketRowRects = SportsRows.draw(canvas, listRect, rows, d, sansBold, sansNormal)
    }

    // Team logo from ESPN, loaded once in the background and kept in a cache. Null until it has loaded.
    private val cricketLogoCache = HashMap<String, android.graphics.Bitmap?>()
    private val cricketLogoPending = HashSet<String>()

    private fun cricketLogoFor(url: String): android.graphics.Bitmap? {
        if (url.isEmpty()) return null
        if (cricketLogoCache.containsKey(url)) return cricketLogoCache[url]
        if (cricketLogoPending.add(url)) {
            try {
                executor.execute {
                    val bmp = fetchCricketLogo(url)
                    mainHandler.post {
                        cricketLogoPending.remove(url)
                        cricketLogoCache[url] = bmp
                        onChange()
                    }
                }
            } catch (_: Exception) {
                cricketLogoPending.remove(url)
            }
        }
        return null
    }

    private fun fetchCricketLogo(url: String): android.graphics.Bitmap? {
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 7000
            conn.readTimeout = 7000
            val bytes = conn.inputStream.use { it.readBytes() }
            conn.disconnect()
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) {
            null
        }
    }

    // A steady colour for a team without a logo, so each team keeps the same dot.
    private fun teamBadgeColor(abbr: String): Int {
        val palette = intArrayOf(
            Color.parseColor("#0A84FF"),
            Color.parseColor("#30D158"),
            Color.parseColor("#FF9F0A"),
            Color.parseColor("#BF5AF2"),
            Color.parseColor("#FF453A"),
            Color.parseColor("#64D2FF")
        )
        return palette[Math.abs(abbr.hashCode()) % palette.size]
    }

    // Converts overs written as "12.4" (12 overs and 4 balls) into balls.
    private fun oversToBalls(overs: String): Int {
        val parts = (overs.trim().split(" ").firstOrNull() ?: "").split(".")
        val whole = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: 0
        val extra = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 0
        return whole * 6 + extra
    }

    // The line under the status. While chasing: the target, the runs and balls still needed, and the required run rate.
    // In the first innings: the balls left and the current run rate. Tests (no fixed overs) show nothing here.
    private fun cricketChaseLine(m: CricketMatch, batting: CricketTeamScore, other: CricketTeamScore): String {
        val total = cricketTotalOvers(m) ?: return ""
        val bowledBalls = oversToBalls(batting.oversText)
        val ballsLeft = (total * 6 - bowledBalls).coerceAtLeast(0)
        val otherBatted = other.oversText.isNotBlank() && other.oversText.trim() != "0" && (other.runs > 0 || other.wickets > 0)
        if (otherBatted) {
            val target = other.runs + 1
            val need = target - batting.runs
            if (need <= 0) return "Target " + target + "  \u2022  target reached"
            if (ballsLeft <= 0) return "Target " + target + "  \u2022  need " + need + "  \u2022  overs finished"
            val rrr = need * 6.0 / ballsLeft
            return "Target " + target + "  \u2022  need " + need + " off " + ballsLeft + " balls  \u2022  RRR " + String.format(Locale.US, "%.2f", rrr)
        }
        if (bowledBalls <= 0) return "1st innings  \u2022  " + total + " overs"
        val crr = batting.runs * 6.0 / bowledBalls
        return "1st innings  \u2022  " + ballsLeft + " balls left  \u2022  CRR " + String.format(Locale.US, "%.2f", crr)
    }

    // True when two names are the same player, written in full or short (for example "Kohli" and "Virat Kohli").
    private fun sameCricketName(a: String, b: String): Boolean {
        if (a.isBlank() || b.isBlank()) return false
        return a.equals(b, ignoreCase = true) || a.contains(b, ignoreCase = true) || b.contains(a, ignoreCase = true)
    }

    // A side's score the way Google writes it: 108/2 (41), or 384 (131.3) when the side has no wickets down or is all out.
    private fun cricketSideScoreText(team: CricketTeamScore): String {
        val overs = cricketOversLabel(team.oversText)
        if (team.runs == 0 && overs.isBlank()) return "Yet to bat"
        val runs = if (team.wickets == 0 || team.wickets >= 10) team.runs.toString() else team.runs.toString() + "/" + team.wickets.toString()
        return if (overs.isBlank()) runs else runs + " (" + overs + ")"
    }

    // Overs as Google writes them: "41.0 Ov" becomes "41", and "131.3 Ov" stays "131.3".
    private fun cricketOversLabel(raw: String): String {
        val token = raw.trim().split(" ").firstOrNull() ?: ""
        return if (token.endsWith(".0")) token.dropLast(2) else token
    }

    // A short name the way the cards write it: "Travis Head" becomes "T. Head".
    private fun cricketShortPlayerName(name: String): String {
        val parts = name.trim().split(" ").filter { it.isNotBlank() }
        if (parts.size < 2) return name.trim()
        return parts.first().take(1) + ". " + parts.last()
    }

    // For a Test (no fixed overs): how far the batting side is behind or ahead, once both sides have batted.
    private fun cricketTrailText(batting: CricketTeamScore, other: CricketTeamScore): String {
        if (other.runs <= 0 || batting.runs == other.runs) return ""
        val name = batting.abbr.ifBlank { batting.name }
        return if (batting.runs < other.runs) {
            name + " trail by " + (other.runs - batting.runs) + " runs"
        } else {
            name + " lead by " + (batting.runs - other.runs) + " runs"
        }
    }

    // The summary of one match in the expanded notch, laid out like Google's cricket card: the status, the trail or chase
    // line and the session at the top; the batting side on the left (score, the batters at the crease, * when not out);
    // the bowling side on the right (score, bowlers as wickets/runs (overs), the bowler now first); this over's balls below.
    private fun drawCricketSummary(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, d: Float, m: CricketMatch) {
        val barTop = (bottom - 17f * d).coerceAtLeast(top + 40f * d)
        val mainBottom = barTop - 4f * d
        val midX = left + (right - left) * 0.46f
        summaryBackRect.set(left, barTop, midX - 3f * d, bottom)
        googleLinkRect.set(midX + 3f * d, barTop, right, bottom)
        summaryBarPaint.color = Color.argb(65, 10, 132, 255)
        canvas.drawRoundRect(summaryBackRect, 8f * d, 8f * d, summaryBarPaint)
        canvas.drawRoundRect(googleLinkRect, 8f * d, 8f * d, summaryBarPaint)
        drawCricketText(canvas, "\u2039 All matches", summaryBackRect.centerX(), summaryBackRect.centerY() + 3.2f * d, 9.4f * d, Color.parseColor("#64D2FF"), true, true, summaryBackRect.width() - 6f * d)
        drawCricketText(canvas, "Google Summary \u2192", googleLinkRect.centerX(), googleLinkRect.centerY() + 3.2f * d, 9.4f * d, Color.parseColor("#64D2FF"), true, true, googleLinkRect.width() - 6f * d)

        val cached = cricketCards[m.id]
        if (cached == null || System.currentTimeMillis() - cached.loadedAt > 45_000L) {
            loadCricketCard(m)
        }

        // The side batting now: the team of the current innings' batters, else the one flagged as batting.
        val cardTeam = cached?.battingTeamId.orEmpty()
        val battingTeam = when {
            cardTeam.isNotBlank() && cardTeam == m.teamA.id -> m.teamA
            cardTeam.isNotBlank() && cardTeam == m.teamB.id -> m.teamB
            m.teamA.isBatting -> m.teamA
            m.teamB.isBatting -> m.teamB
            else -> null
        }
        val leftTeam = battingTeam ?: m.teamA
        val rightTeam = if (leftTeam === m.teamA) m.teamB else m.teamA
        val grey = Color.parseColor("#8E8E93")
        val soft = Color.parseColor("#E5E5EA")
        val gold = Color.parseColor("#FFD60A")
        val green = Color.parseColor("#30D158")
        val centerX = (left + right) / 2f
        val mid = left + (right - left) * 0.5f
        val leftX = left + 10f * d
        val leftW = mid - leftX - 8f * d
        val rightX = mid + 6f * d
        val rightW = right - rightX - 10f * d
        val step = 12.5f * d
        val chipsY = mainBottom - 13f * d

        // Status (green while play goes on), then the trail or chase line and the session, in ESPN's own wording when it has one.
        val status = if (m.statusText.isNotBlank()) m.statusText else cricketStatusLine(m, cricketRank(m) == 2)
        drawCricketText(canvas, status, centerX, top + 10f * d, 9f * d, if (m.isLive) green else grey, true, true, right - left - 12f * d)
        val total = cricketTotalOvers(m)
        val line = if (cached != null && cached.infoLine.isNotBlank()) cached.infoLine else if (total != null) cricketChaseLine(m, leftTeam, rightTeam) else cricketTrailText(leftTeam, rightTeam)
        if (line.isNotBlank()) {
            drawCricketText(canvas, line, centerX, top + 22f * d, 9.2f * d, gold, true, true, right - left - 14f * d)
        }
        // The match line: the test of the series and the session, as far as ESPN gives them, else the match title.
        val matchLine = listOf(cached?.series ?: "", cached?.sessionLine ?: "").filter { it.isNotBlank() }.joinToString(" · ").ifBlank { m.title }
        if (matchLine.isNotBlank()) {
            drawCricketText(canvas, matchLine, centerX, top + 33f * d, 8.4f * d, grey, false, true, right - left - 14f * d)
        }

        // Team heads: the batting side on the left; the bowling side on the right, with its score only when it is known.
        val headY = top + 45f * d
        drawCricketTeamHead(canvas, leftTeam, leftX, headY, leftW, d, summaryScoreText(leftTeam, cached, true))
        drawCricketTeamHead(canvas, rightTeam, rightX, headY, rightW, d, summaryScoreText(rightTeam, cached, false))
        val colY = headY + 30f * d
        drawCricketText(canvas, "BATTING", leftX, colY, 8f * d, grey, true, false, leftW)
        drawCricketText(canvas, "BOWLING", rightX, colY, 8f * d, grey, true, false, rightW)

        // The batters at the crease (not out) on the left, the bowlers on the right, the bowler now first.
        val listTop = colY + 12f * d
        val allBats = cached?.batting ?: emptyList<CricketBatLine>()
        val bats = allBats.filter { it.team == leftTeam.id }.ifEmpty { allBats }
        val atCrease = bats.filter { it.onStrike || it.notOut }.ifEmpty { bats.takeLast(2) }
        val allBowl = cached?.bowling ?: emptyList<CricketBowlLine>()
        val bowlers = allBowl.filter { it.team == rightTeam.id }.ifEmpty { allBowl }
        if (atCrease.isEmpty() && bowlers.isEmpty()) {
            val note = if (cached == null) "Loading scorecard..." else "Scorecard not available yet"
            drawCricketText(canvas, note, leftX, listTop, 9f * d, grey, false, false, right - leftX - 10f * d)
        }
        var ly = listTop
        for (b in atCrease.take(4)) {
            if (ly + step > chipsY - 6f * d) break
            val star = if (b.notOut) "*" else ""
            drawCricketText(canvas, cricketShortPlayerName(b.name) + " " + b.runs + star + " (" + b.balls + ")", leftX, ly, 9.6f * d, Color.WHITE, b.onStrike, false, leftW)
            ly += step
        }
        val current = cached?.currentBowler?.takeIf { it.isNotBlank() } ?: m.liveBowler
        var ry = listTop
        if (current.isNotBlank() && bowlers.none { sameCricketName(it.name, current) }) {
            drawCricketText(canvas, cricketShortPlayerName(current), rightX, ry, 9.6f * d, Color.WHITE, true, false, rightW)
            ry += step
        }
        for (b in bowlers.sortedByDescending { sameCricketName(it.name, current) }.take(4)) {
            if (ry + step > chipsY - 6f * d) break
            val now = current.isNotBlank() && sameCricketName(b.name, current)
            drawCricketText(canvas, cricketShortPlayerName(b.name) + " " + b.wickets + "/" + b.runs + " (" + b.overs + ")", rightX, ry, 9.6f * d, if (now) Color.WHITE else soft, now, false, rightW)
            ry += step
        }

        // This over: one chip per ball, growing in as it arrives. The row is left out when there are no balls.
        val overBalls = if (cached != null && cached.overBalls.isNotEmpty()) cached.overBalls else m.recentBalls.takeLast(6).map { CricketOverBall(it.key, it.label) }
        if (overBalls.isNotEmpty()) {
            drawCricketText(canvas, "This over", leftX, chipsY + 3f * d, 8.6f * d, grey, true, false, leftW)
            drawBallChips(canvas, overBalls, leftX + 58f * d, chipsY, d, right - 8f * d)
        }
    }

    // A side's score under its name: its innings from ESPN's scorecards ("384 & 25/0 (9)") when known; else, for the side
    // batting now, the scoreboard's score. A side that has not batted shows "Yet to bat"; otherwise nothing is shown.
    private fun summaryScoreText(team: CricketTeamScore, cached: CricketCard?, battingNow: Boolean): String {
        val fromCard = cached?.inningsText?.get(team.id).orEmpty()
        if (fromCard.isNotBlank()) return fromCard
        if (battingNow && team.runs > 0) return cricketSideScoreText(team)
        return if (team.runs == 0 && (team.oversText.isBlank() || team.oversText.startsWith("0"))) "Yet to bat" else ""
    }

    // A small team head: the flag of a national team (or the logo, or a coloured dot for a club), the short name, and a line under it.
    private fun drawCricketTeamHead(canvas: Canvas, team: CricketTeamScore, x: Float, y: Float, maxW: Float, d: Float, subtitle: String) {
        val code = CricketHelpers.flagCode(team.name, team.abbr)
        val emoji = CricketHelpers.flagEmoji(code)
        val nameX: Float
        if (code == "ENG") {
            CricketHelpers.drawEngland(canvas, x, y + 1f * d, d)
            nameX = x + 20f * d
        } else if (emoji.isNotEmpty() && CricketMarks.hasFlagGlyph(emoji)) {
            drawCricketText(canvas, emoji, x, y, 12f * d, Color.WHITE, false, false, 16f * d)
            nameX = x + 20f * d
        } else {
            val logo = cricketLogoFor(team.logoUrl)
            if (logo != null) {
                canvas.drawBitmap(logo, null, RectF(x, y - 11f * d, x + 14f * d, y + 3f * d), null)
            } else {
                summaryBarPaint.color = teamBadgeColor(team.abbr)
                canvas.drawCircle(x + 7f * d, y - 4f * d, 7f * d, summaryBarPaint)
            }
            nameX = x + 18f * d
        }
        drawCricketText(canvas, team.abbr.ifBlank { team.name }, nameX, y, 11f * d, Color.WHITE, true, false, maxW - (nameX - x))
        if (subtitle.isNotBlank()) {
            drawCricketText(canvas, subtitle, x, y + 12f * d, 9f * d, Color.parseColor("#E5E5EA"), false, false, maxW)
        }
    }

    // The balls of this over as chips: a four is blue, a six purple, a wicket red. A new ball grows from a small dot to
    // full size over a quarter of a second.
    private fun drawBallChips(canvas: Canvas, balls: List<CricketOverBall>, startX: Float, cy: Float, d: Float, maxRight: Float) {
        val now = System.currentTimeMillis()
        var animating = false
        var x = startX + 7f * d
        for (b in balls) {
            if (x + 7f * d > maxRight) break
            val seen = ballSeenAt.getOrPut(b.key) { now }
            val t = ((now - seen).toFloat() / 260f).coerceIn(0f, 1f)
            if (t < 1f) animating = true
            summaryBarPaint.color = when (b.label) {
                "W" -> Color.parseColor("#FF453A")
                "6" -> Color.parseColor("#BF5AF2")
                "4" -> Color.parseColor("#0A84FF")
                else -> Color.parseColor("#3A3A3C")
            }
            canvas.drawCircle(x, cy, 6.6f * d * (0.25f + 0.75f * t), summaryBarPaint)
            drawCricketText(canvas, b.label, x, cy + 3f * d, 8.4f * d, Color.WHITE, true, true, 12f * d)
            x += 15.5f * d
        }
        if (animating) {
            onChange()
        }
    }

    private fun drawCricketText(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, bold: Boolean, center: Boolean, maxWidth: Float) {
        textPaint.typeface = if (bold) sansBold else sansNormal
        textPaint.textSize = size
        textPaint.textAlign = if (center) Paint.Align.CENTER else Paint.Align.LEFT
        textPaint.color = color
        val shown = fitText(text, textPaint, maxWidth.coerceAtLeast(4f))
        canvas.drawText(shown, x, y, textPaint)
    }

    // Total overs of the match, from its league or title. Null when the format is not known.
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

    private fun cricketTotalOvers(m: CricketMatch): Int? {
        val text = (m.league + " " + m.title).lowercase(Locale.US)
        return when {
            text.contains("odi") -> 50
            text.contains("t20") -> 20
            else -> null
        }
    }


    // The list shows at most five matches: live ones first, then the next fixtures (soonest first),
    // then recent results (latest first).
    // Followed teams first, then the rest. Live first, then matches still to come, then finished ones.
    private fun cricketListOrder(): List<CricketMatch> {
        val followedFirst = compareBy<CricketMatch>({ if (isFollowedMatch(it)) 0 else 1 })
        val live = matches.filter { cricketRank(it) == 0 }.sortedWith(followedFirst)
        val upcoming = matches.filter { cricketRank(it) == 1 }.sortedWith(followedFirst.thenBy { it.startMs })
        val recent = matches.filter { cricketRank(it) == 2 }.sortedWith(followedFirst.thenByDescending { it.startMs })
        return (live + upcoming + recent).take(5)
    }

    // Converts an ESPN time such as 2026-12-16T08:30Z to milliseconds. Returns 0 when it cannot be read.
    private fun parseIsoMs(text: String): Long {
        if (text.isBlank()) return 0L
        for (pattern in listOf("yyyy-MM-dd'T'HH:mm'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'")) {
            try {
                val fmt = SimpleDateFormat(pattern, Locale.US)
                fmt.timeZone = java.util.TimeZone.getTimeZone("UTC")
                val parsed = fmt.parse(text)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
            }
        }
        return 0L
    }

    // Live matches first, then matches still to come, then finished ones.
    private fun cricketRank(m: CricketMatch): Int {
        if (m.isLive) return 0
        // ESPN marks a finished match "post" and a match still to come "pre"; the status words are the fallback.
        if (m.state == "post") return 2
        if (m.state == "pre") return 1
        val s = m.statusText.lowercase(Locale.US)
        val finished = s.contains("won") || s.contains("draw") || s.contains("tied") || s.contains("no result")
        return if (finished) 2 else 1
    }

    // Status line of a row: a live match says LIVE, an upcoming match shows its date and time, and a finished
    // match shows its date and time before the result. ESPN's own status text is the fallback.
    private fun cricketStatusLine(m: CricketMatch, finished: Boolean): String {
        if (m.isLive) return if (m.statusText.isNotBlank() && m.statusText != "LIVE") "LIVE • ${m.statusText}" else "LIVE"
        if (m.startMs <= 0L) return m.statusText.ifBlank { "Upcoming" }
        val when1 = SimpleDateFormat("EEE d MMM • h:mm a", Locale.US).format(Date(m.startMs))
        return if (finished) "$when1 • ${m.statusText}" else when1
    }

    // One cricket match as a row: the two teams with their score and overs, "v" in the middle, and the status.
    private fun cricketRow(m: CricketMatch): SportsRow {
        val a = m.teamA
        val b = m.teamB
        val finished = cricketRank(m) == 2
        return SportsRow(
            leftName = a.abbr.ifBlank { a.name.take(3).uppercase(Locale.US) },
            rightName = b.abbr.ifBlank { b.name.take(3).uppercase(Locale.US) },
            leftSub = cricketScoreText(a),
            rightSub = cricketScoreText(b),
            centerText = "v",
            centerIsScore = false,
            status = cricketStatusLine(m, finished),
            statusColor = when {
                m.isLive -> Color.parseColor("#30D158")
                finished -> Color.parseColor("#8E8E93")
                else -> Color.parseColor("#64D2FF")
            },
            isLive = m.isLive,
            leftLogo = null,
            rightLogo = null,
            leftColor = leagueOrTeamPalette(a.name.lowercase(Locale.US)).first,
            rightColor = leagueOrTeamPalette(b.name.lowercase(Locale.US)).first
        )
    }

    // "145/3 (18.2)" once a team has batted, or nothing before its innings.
    private fun cricketScoreText(t: CricketTeamScore): String {
        if (t.runs == 0 && t.wickets == 0 && t.oversText.isBlank()) return ""
        return "${t.runs}/${t.wickets} (${t.oversText})"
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

}
