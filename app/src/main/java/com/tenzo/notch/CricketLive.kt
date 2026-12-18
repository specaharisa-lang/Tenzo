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
    val onStrike: Boolean = false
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
    val strikers: List<String> = emptyList()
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

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!polling) return
            if (isScreenActive()) {
                fetchSafe()
            }
            mainHandler.postDelayed(this, CRICKET_POLL_MS)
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
            if (followedTeams.isEmpty()) {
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
        } catch (_: Exception) {
        }
        onChange()
    }

    // Manual refresh from the refresh icon: reads the scores at once and starts the 1-minute timer again.
    fun refreshNow() {
        try {
            if (!isEnabled()) return
            followedTeams = CricketStore.followed(prefs)
            if (followedTeams.isEmpty()) {
                matches = emptyList()
                onChange()
                return
            }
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

    private fun stringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            out.add(arr.optString(i, ""))
        }
        return out
    }

    private fun fetchSafe() {
        // Read the followed teams again, so a team picked in settings is used at the very next refresh.
        followedTeams = CricketStore.followed(prefs)
        val followedSnapshot = followedTeams.toList()
        if (followedSnapshot.isEmpty()) {
            mainHandler.post {
                matches = emptyList()
                cricketReadNote = ""
                onChange()
            }
            return
        }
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
                    val headerEvents = JSONArray()

                    // Every 15 minutes the header is read for three regions; its leagues join the known series.
                    if (cricketKnownIds.isEmpty() || now - cricketHeaderAt > 15 * 60 * 1000L) {
                        cricketHeaderAt = now
                        for (region in listOf("in", "us", "gb")) {
                            val body = httpGetText("https://site.api.espn.com/apis/personalized/v2/scoreboard/header?sport=cricket&region=$region&tz=Asia/Calcutta&t=$now") ?: continue
                            try {
                                val node: Any = try {
                                    JSONObject(body)
                                } catch (_: Exception) {
                                    JSONArray(body)
                                }
                                val found = LinkedHashSet<String>()
                                collectCricketLeagueIds(node, found)
                                cricketKnownIds.addAll(found)
                                collectCricketEvents(node, headerEvents)
                            } catch (_: Exception) {
                            }
                        }
                    }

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
                    urls.add(Pair("", "https://site.api.espn.com/apis/site/v2/sports/cricket/scoreboard"))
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
                    val strictFiltered = parsed
                        .filter { m ->
                            teamMatchesFollowList(m.teamA.name, m.teamA.abbr, m.teamA.id, followedSnapshot) ||
                                teamMatchesFollowList(m.teamB.name, m.teamB.abbr, m.teamB.id, followedSnapshot)
                        }
                        .distinctBy { it.id }
                    cricketReadNote = "Series read: " + seriesRead + "  \u2022  known: " + cricketKnownIds.size +
                        "  \u2022  events: " + eventsRead + "  \u2022  for your teams: " + strictFiltered.size
                    mainHandler.post {
                        if (!polling) return@post
                        applyMatches(strictFiltered)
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

    // Reads ESPN's summary of one match in the background: the batters and bowlers of the current innings, the bowler who
    // is bowling now, the batters at the crease, and the balls of the latest over. The result is kept per match, and the
    // notch redraws when it arrives. The summary is asked for with the match's league first; when the league is not known,
    // it is asked for with the match id alone.
    private fun loadCricketCard(m: CricketMatch) {
        if (m.id.isBlank()) return
        if (!cricketCardPending.add(m.id)) return
        try {
            executor.execute {
                var card: CricketCard? = null
                var failNote = ""
                try {
                    val urls = ArrayList<String>()
                    if (m.leagueId.isNotBlank()) {
                        urls.add("https://site.api.espn.com/apis/site/v2/sports/cricket/" + m.leagueId + "/summary?event=" + m.id + "&lang=en&region=in")
                    }
                    urls.add("https://site.api.espn.com/apis/site/v2/sports/cricket/summary?event=" + m.id + "&lang=en&region=in")
                    for (url in urls) {
                        val result = httpGetWithCode(url)
                        val body = result.second
                        if (body == null) {
                            failNote = "ESPN summary HTTP " + result.first + " for " + url.substringAfter("cricket/").substringBefore("?")
                            continue
                        }
                        card = parseCricketCard(body)
                        if (card == null) {
                            failNote = "ESPN summary: could not read the answer"
                        }
                        break
                    }
                } catch (_: Exception) {
                    failNote = "ESPN summary: read error"
                }
                val got = card
                mainHandler.post {
                    cricketCardPending.remove(m.id)
                    if (got != null) {
                        cricketCards[m.id] = got
                    } else {
                        cricketCards[m.id] = CricketCard(emptyList(), emptyList(), "", System.currentTimeMillis(), failNote)
                    }
                    onChange()
                }
            }
        } catch (_: Exception) {
            cricketCardPending.remove(m.id)
        }
    }

    // Like httpGetText, but also gives the HTTP status code, so the summary can say why ESPN did not answer.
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

    // The value of one stat of a player. The stats are either a list of {name, text, value} items, or an object keyed by
    // the stat name, where each item has a text label. The given keys are names or labels such as "runs" or "R".
    private fun statValue(p: JSONObject, vararg keys: String): String {
        val list = p.optJSONArray("stats")
        if (list != null) {
            for (i in 0 until list.length()) {
                val s = list.optJSONObject(i) ?: continue
                val nm = s.optString("name", "")
                val tx = s.optString("text", "")
                if (keys.any { it.equals(nm, ignoreCase = true) || it.equals(tx, ignoreCase = true) }) {
                    return s.optString("value", "")
                }
            }
            return ""
        }
        val obj = p.optJSONObject("stats") ?: return ""
        val names = obj.keys()
        while (names.hasNext()) {
            val k = names.next()
            val s = obj.optJSONObject(k) ?: continue
            val tx = s.optString("text", "")
            if (keys.any { it.equals(k, ignoreCase = true) || it.equals(tx, ignoreCase = true) }) {
                val v = s.optString("value", "")
                if (v.isNotBlank()) return v
            }
        }
        return ""
    }

    // The batters of one innings, in batting order, with their runs and balls.
    private fun readInningsBatters(inn: JSONObject): List<CricketBatLine> {
        val out = ArrayList<CricketBatLine>()
        val list = inn.optJSONArray("batsmen") ?: return out
        for (i in 0 until list.length()) {
            val p = list.optJSONObject(i) ?: continue
            val name = cricketPlayerName(p)
            if (name.isBlank()) continue
            val runs = statValue(p, "runs", "R", "RUNS")
            val balls = statValue(p, "ballsFaced", "B", "BF")
            if (runs.isBlank() && balls.isBlank()) continue
            out.add(CricketBatLine("", name, runs, balls, statValue(p, "fours", "4s", "4"), statValue(p, "sixes", "6s", "6"), statValue(p, "strikeRate", "SR", "S/R"), false))
        }
        return out
    }

    // The bowlers of one innings, with their overs, maidens, runs, wickets and economy.
    private fun readInningsBowlers(inn: JSONObject): List<CricketBowlLine> {
        val out = ArrayList<CricketBowlLine>()
        val list = inn.optJSONArray("bowlers") ?: return out
        for (i in 0 until list.length()) {
            val p = list.optJSONObject(i) ?: continue
            val name = cricketPlayerName(p)
            if (name.isBlank()) continue
            val overs = statValue(p, "overs", "O", "OV")
            if (overs.isBlank()) continue
            out.add(CricketBowlLine("", name, overs, statValue(p, "maidens", "M"), statValue(p, "conceded", "runs", "R"),
                statValue(p, "wickets", "W"), statValue(p, "economyRate", "economy", "ECON", "Econ")))
        }
        return out
    }

    // The innings of the scorecard: the one marked as current, or else the latest innings that has batters or bowlers.
    private fun pickCricketInnings(inn: JSONObject): JSONObject? {
        var best: JSONObject? = null
        var bestNumber = -1
        val keys = inn.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val item = inn.optJSONObject(k) ?: continue
            if (item.optJSONArray("batsmen") == null && item.optJSONArray("bowlers") == null) continue
            if (item.optBoolean("isCurrent", false)) return item
            val number = k.toIntOrNull() ?: 0
            if (number >= bestNumber) {
                bestNumber = number
                best = item
            }
        }
        return best
    }

    // Finds the scorecard's innings wherever it is in the answer: an "innings" object whose items hold batters or bowlers.
    private fun findCricketInnings(node: Any?, depth: Int): JSONObject? {
        if (depth > 12) return null
        when (node) {
            is JSONObject -> {
                val inn = node.optJSONObject("innings")
                if (inn != null) {
                    val picked = pickCricketInnings(inn)
                    if (picked != null) return picked
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val found = findCricketInnings(node.opt(k), depth + 1)
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findCricketInnings(node.opt(i), depth + 1)
                    if (found != null) return found
                }
            }
        }
        return null
    }

    // Walks the whole answer and reads every table of statistics: an object with column labels (or names) and an
    // "athletes" list. Used only when no innings is found.
    private fun walkCricketTables(node: Any?, team: String, batting: MutableList<CricketBatLine>, bowling: MutableList<CricketBowlLine>, depth: Int) {
        if (depth > 12) return
        when (node) {
            is JSONObject -> {
                val own = node.optJSONObject("team")?.optString("id", "")?.takeIf { it.isNotBlank() } ?: team
                val labels = stringList(node.optJSONArray("labels")).ifEmpty { stringList(node.optJSONArray("names")) }
                val athletes = node.optJSONArray("athletes")
                if (athletes != null && labels.isNotEmpty()) {
                    readCricketTable(labels, athletes, own, batting, bowling)
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    walkCricketTables(node.opt(k), own, batting, bowling, depth + 1)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    walkCricketTables(node.opt(i), team, batting, bowling, depth + 1)
                }
            }
        }
    }

    // A table with the columns R, B and SR is batting; a table with O and W is bowling.
    private fun readCricketTable(labels: List<String>, athletes: JSONArray, team: String, batting: MutableList<CricketBatLine>, bowling: MutableList<CricketBowlLine>) {
        val isBat = labels.any { it.equals("B", ignoreCase = true) } && labels.any { it.equals("R", ignoreCase = true) }
        val isBowl = labels.any { it.equals("O", ignoreCase = true) } && labels.any { it.equals("W", ignoreCase = true) }
        if (!isBat && !isBowl) return
        for (a in 0 until athletes.length()) {
            val entry = athletes.optJSONObject(a) ?: continue
            val ath = entry.optJSONObject("athlete") ?: continue
            val name = ath.optString("shortName", "").ifBlank { ath.optString("displayName", "") }.trim()
            if (name.isBlank()) continue
            val stats = stringList(entry.optJSONArray("stats"))
            // The value under the first of the given column labels, or an empty text.
            fun stat(vararg keys: String): String {
                for (k in keys) {
                    val idx = labels.indexOfFirst { it.equals(k, ignoreCase = true) }
                    if (idx >= 0 && idx < stats.size) return stats[idx]
                }
                return ""
            }
            if (isBat) {
                val runs = stat("R")
                val balls = stat("B")
                if (runs.isBlank() && balls.isBlank()) continue
                batting.add(CricketBatLine(team, name, runs, balls, stat("4s", "4"), stat("6s", "6"), stat("SR", "S/R"), false))
            } else {
                val overs = stat("O")
                if (overs.isBlank()) continue
                bowling.add(CricketBowlLine(team, name, overs, stat("M"), stat("R"), stat("W"), stat("ECON", "Econ", "E")))
            }
        }
    }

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

    // The label of a delivery, read from its commentary text: W for a wicket, 4 and 6 for the boundaries, Wd and Nb for
    // extras, the number of runs, and a dot for no run.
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

    // The balls of the latest over, read from ESPN's commentary: each comment of an over is one delivery ("X to Y, ...").
    private fun readCricketOverBalls(root: JSONObject): List<CricketOverBall> {
        val overs = ArrayList<JSONObject>()
        collectCricketOvers(root, overs, 0)
        if (overs.isEmpty()) return emptyList()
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
        val pick = latest ?: overs.last()
        val cs = pick.optJSONArray("comments") ?: return emptyList()
        val items = ArrayList<Pair<Long, JSONObject>>()
        for (i in 0 until cs.length()) {
            val c = cs.optJSONObject(i) ?: continue
            if (c.optString("text", "").contains(" to ")) {
                items.add(Pair(c.optLong("commSeq", i.toLong()), c))
            }
        }
        items.sortBy { it.first }
        return items.takeLast(6).map { CricketOverBall(it.first.toString(), cricketBallLabel(it.second)) }
    }

    // Reads the batters and bowlers of the current innings from ESPN's summary of a match, the balls of the latest over,
    // and the bowler and batters at the crease from the situation of the match.
    private fun parseCricketCard(body: String): CricketCard? {
        return try {
            val root = JSONObject(body)
            val inn = findCricketInnings(root, 0)
            var batting: List<CricketBatLine> = if (inn != null) readInningsBatters(inn) else emptyList()
            var bowling: List<CricketBowlLine> = if (inn != null) readInningsBowlers(inn) else emptyList()
            // Answers with labelled tables are read too, when no innings is found.
            if (batting.isEmpty() && bowling.isEmpty()) {
                val tb = ArrayList<CricketBatLine>()
                val tw = ArrayList<CricketBowlLine>()
                walkCricketTables(root, "", tb, tw, 0)
                batting = tb.groupBy { it.team + "|" + it.name }.values.map { it.last() }
                bowling = tw.groupBy { it.team + "|" + it.name }.values.map { it.last() }
            }
            // The situation of the match: the bowler who is bowling now, and the batters at the crease.
            val situation = root.optJSONObject("situation")
            val bowlerNames = ArrayList<String>()
            val atCrease = ArrayList<String>()
            if (situation != null) {
                collectCricketRoleNames(situation, setOf("bowler"), bowlerNames, 0)
                collectCricketRoleNames(situation, setOf("batsmen", "batters", "batsman", "batter", "striker", "strikers"), atCrease, 0)
            }
            if (bowlerNames.isEmpty()) {
                collectCricketRoleNames(root, setOf("bowler"), bowlerNames, 0)
            }
            val overBalls = readCricketOverBalls(root)
            val keyList = root.keys().asSequence().take(8).toList().joinToString(", ")
            val battersText = if (batting.isEmpty()) "not found" else batting.size.toString()
            val overText = if (overBalls.isEmpty()) "not found" else overBalls.size.toString()
            val innings = if (inn != null) "found" else "not found"
            val note = if (batting.isEmpty() || overBalls.isEmpty()) {
                "ESPN answer: innings " + innings + ", batters " + battersText + ", balls of this over " + overText + " (keys: " + keyList + ")"
            } else {
                ""
            }
            CricketCard(
                batting = batting.map { b -> if (atCrease.any { sameCricketName(it, b.name) }) b.copy(onStrike = true) else b },
                bowling = bowling,
                currentBowler = bowlerNames.firstOrNull() ?: "",
                loadedAt = System.currentTimeMillis(),
                note = note,
                overBalls = overBalls,
                strikers = atCrease
            )
        } catch (_: Exception) {
            null
        }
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
                val shortDetail = statusObj?.optJSONObject("type")?.optString("shortDetail", "") ?: ""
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
        if (followedTeams.isEmpty() || matches.isEmpty()) return null
        val selectedId = getSelectedMatchId()
        if (selectedId.isNotBlank()) {
            matches.firstOrNull { it.id == selectedId }?.let { return it }
        }
        // Without a chosen match: a live match first, then the next fixture, then the latest result.
        return matches.firstOrNull { it.isLive }
            ?: matches.filter { cricketRank(it) == 1 }.minByOrNull { it.startMs }
            ?: matches.filter { cricketRank(it) == 2 }.maxByOrNull { it.startMs }
            ?: matches.firstOrNull()
    }

    private fun battingAndBowlingPair(m: CricketMatch): Pair<CricketTeamScore, CricketTeamScore> {
        return when {
            m.teamA.isBatting && !m.teamB.isBatting -> Pair(m.teamA, m.teamB)
            m.teamB.isBatting && !m.teamA.isBatting -> Pair(m.teamB, m.teamA)
            m.teamB.runs > 0 && m.teamB.runs < m.teamA.runs -> Pair(m.teamB, m.teamA)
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
        drawWavingFlag(canvas, flagRect, batTeam.name, batTeam.abbr, d, 0f)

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
            followedTeams.isEmpty() -> "CHOOSE A TEAM"
            matches.isEmpty() -> "No match found for your teams"
            else -> ""
        }
        if (message.isNotEmpty()) {
            // The note tells what the last read found, so it is clear that the series were checked.
            if (matches.isEmpty() && cricketReadNote.isNotEmpty() && followedTeams.isNotEmpty()) {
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
        val parts = overs.trim().split(".")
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

    // Summary of one match, drawn inside the notch the way Google shows it. At the top: the status and the chase line
    // (target, runs and balls needed, required run rate). The batting side is on the left with its batters and their
    // scores; the batters at the crease are in bold. The bowling side is on the right with the bowler who is bowling now,
    // the other bowlers, and this over.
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

        // The batters, bowlers, this over and the bowler now come from ESPN's summary; it is asked again every 45 seconds.
        val cached = cricketCards[m.id]
        if (cached == null || System.currentTimeMillis() - cached.loadedAt > 45_000L) {
            loadCricketCard(m)
        }

        val battingTeam = if (m.teamA.isBatting) m.teamA else if (m.teamB.isBatting) m.teamB else null
        val leftTeam = battingTeam ?: m.teamA
        val rightTeam = if (leftTeam === m.teamA) m.teamB else m.teamA
        val grey = Color.parseColor("#8E8E93")
        val soft = Color.parseColor("#E5E5EA")
        val gold = Color.parseColor("#FFD60A")
        val mid = left + (right - left) * 0.5f
        val leftX = left + 10f * d
        val leftW = mid - leftX - 8f * d
        val rightX = mid + 6f * d
        val rightW = right - rightX - 10f * d
        val step = 12.5f * d
        val total = cricketTotalOvers(m)
        val bowled = leftTeam.oversText.ifBlank { "0" }

        // The status, then the chase line under it.
        drawCricketText(canvas, cricketStatusLine(m, cricketRank(m) == 2), (left + right) / 2f, top + 10f * d, 9f * d, grey, false, true, right - left - 12f * d)
        val chase = cricketChaseLine(m, leftTeam, rightTeam)
        if (chase.isNotBlank()) {
            drawCricketText(canvas, chase, (left + right) / 2f, top + 22f * d, 9.2f * d, gold, true, true, right - left - 14f * d)
        }

        // The team heads.
        val headY = top + 36f * d
        val leftSub = leftTeam.runs.toString() + "/" + leftTeam.wickets.toString() + (if (bowled != "0") "  (" + bowled + " ov)" else "")
        val rightSub = "Overs bowled: " + bowled + (if (total != null) " of " + total else "")
        drawCricketTeamHead(canvas, leftTeam, leftX, headY, leftW, d, leftSub)
        drawCricketTeamHead(canvas, rightTeam, rightX, headY, rightW, d, rightSub)

        // Left column: the batters of the innings with their runs and balls.
        var ly = headY + 30f * d
        val allBats = cached?.batting ?: emptyList()
        val bats = allBats.filter { it.team == leftTeam.id }.ifEmpty { allBats.filter { it.team.isBlank() } }
        if (bats.isNotEmpty()) {
            for (b in bats.take(6)) {
                if (ly + step > mainBottom) break
                drawCricketText(canvas, b.name + "  " + b.runs + " (" + b.balls + ")", leftX, ly, 9.6f * d, Color.WHITE, b.onStrike, false, leftW)
                ly += step
            }
        } else if (m.batters.isNotEmpty()) {
            for (b in m.batters.take(2)) {
                if (ly + step > mainBottom) break
                val mark = if (b.isOnStrike) " *" else ""
                drawCricketText(canvas, b.name + mark + "  " + b.runs + " (" + b.balls + ")", leftX, ly, 9.6f * d, Color.WHITE, b.isOnStrike, false, leftW)
                ly += step
            }
        } else {
            val note = if (cached == null) "Loading batters..." else "No batters in ESPN's answer yet"
            drawCricketText(canvas, note, leftX, ly, 9f * d, grey, false, false, leftW)
        }

        // Right column: the bowler who is bowling now with his figures, the other bowlers, then this over.
        var ry = headY + 30f * d
        val allBowl = cached?.bowling ?: emptyList()
        val bowlers = allBowl.filter { it.team == rightTeam.id }.ifEmpty { allBowl.filter { it.team.isBlank() } }
        val current = cached?.currentBowler?.takeIf { it.isNotBlank() } ?: m.liveBowler
        if (current.isNotBlank()) {
            val fig = bowlers.firstOrNull { sameCricketName(it.name, current) }
            val figText = if (fig != null) "  " + fig.overs + "-" + fig.maidens + "-" + fig.runs + "-" + fig.wickets else ""
            drawCricketText(canvas, "Bowling: " + current + figText, rightX, ry, 9.6f * d, Color.WHITE, true, false, rightW)
        } else {
            val note = if (cached == null) "Loading bowler..." else "Bowler: not named in ESPN's answer"
            drawCricketText(canvas, note, rightX, ry, 9f * d, grey, false, false, rightW)
        }
        ry += step
        for (b in bowlers.take(4)) {
            if (current.isNotBlank() && sameCricketName(b.name, current)) continue
            if (ry + step > mainBottom - 30f * d) break
            drawCricketText(canvas, b.name + "  " + b.overs + "-" + b.maidens + "-" + b.runs + "-" + b.wickets, rightX, ry, 9f * d, soft, false, false, rightW)
            ry += step
        }

        // This over: the balls of the latest over from ESPN's commentary; when that is missing, the balls of the scoreboard.
        if (ry + 30f * d <= mainBottom) {
            drawCricketText(canvas, "This over", rightX, ry + 2f * d, 8.6f * d, grey, true, false, rightW)
            val overBalls = if (cached != null && cached.overBalls.isNotEmpty()) cached.overBalls else m.recentBalls.takeLast(6).map { CricketOverBall(it.key, it.label) }
            if (overBalls.isEmpty()) {
                drawCricketText(canvas, "Waiting for ball-by-ball data", rightX, ry + 17f * d, 8.6f * d, grey, false, false, rightW)
            } else {
                drawBallChips(canvas, overBalls, rightX, ry + 16f * d, d, right - 8f * d)
            }
            ry += 30f * d
        }
        if (m.latestWicketText.isNotBlank() && ry + step <= mainBottom) {
            drawCricketText(canvas, "Last wicket: " + m.latestWicketText, rightX, ry, 8.8f * d, gold, false, false, rightW)
        }

        // The note says what ESPN's answer had when a part is missing.
        if (cached != null && cached.note.isNotBlank()) {
            drawCricketText(canvas, cached.note, leftX, mainBottom - 2f * d, 7.4f * d, grey, false, false, right - leftX - 10f * d)
        }
    }

    // A small team head: the logo (or a coloured dot), the short name, and a line under it.
    private fun drawCricketTeamHead(canvas: Canvas, team: CricketTeamScore, x: Float, y: Float, maxW: Float, d: Float, subtitle: String) {
        val logo = cricketLogoFor(team.logoUrl)
        if (logo != null) {
            canvas.drawBitmap(logo, null, RectF(x, y - 11f * d, x + 14f * d, y + 3f * d), null)
        } else {
            summaryBarPaint.color = teamBadgeColor(team.abbr)
            canvas.drawCircle(x + 7f * d, y - 4f * d, 7f * d, summaryBarPaint)
        }
        drawCricketText(canvas, team.abbr.ifBlank { team.name }, x + 18f * d, y, 11f * d, Color.WHITE, true, false, maxW - 18f * d)
        drawCricketText(canvas, subtitle, x, y + 12f * d, 9f * d, Color.parseColor("#E5E5EA"), false, false, maxW)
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

    // Overs in ESPN form ("15.2" means 15 overs and 2 balls) converted to balls.
    private fun ballsFromOvers(text: String): Int {
        val parts = text.trim().split('.')
        val overs = parts.getOrNull(0)?.toIntOrNull() ?: 0
        val balls = parts.getOrNull(1)?.toIntOrNull() ?: 0
        return overs * 6 + balls
    }

    // The list shows at most five matches: live ones first, then the next fixtures (soonest first),
    // then recent results (latest first).
    private fun cricketListOrder(): List<CricketMatch> {
        val live = matches.filter { cricketRank(it) == 0 }
        val upcoming = matches.filter { cricketRank(it) == 1 }.sortedBy { it.startMs }
        val recent = matches.filter { cricketRank(it) == 2 }.sortedByDescending { it.startMs }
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
