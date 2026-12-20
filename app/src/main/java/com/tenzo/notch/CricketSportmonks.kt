package com.tenzo.notch

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToInt

// Full cricket scorecards from Sportmonks (API v2.0), used for a live match once a token is pasted in CricketApiKey.kt.
// The batters, the bowlers, the balls, the striker, the bowler now, the last wicket and the next batter all come from one
// call. A field the feed does not give is left empty, so the notch shows less but never a wrong number.
internal object CricketSportmonks {

    private const val BASE = "https://cricket.sportmonks.com/api/v2.0/"
    private const val INCLUDES = "localteam,visitorteam,league,runs,batting,bowling,lineup,balls"

    // The live list is kept for 40 seconds, so several matches on the screen share one download.
    private var cachedLive: JSONObject? = null
    private var cachedLiveAt = 0L

    fun isConfigured(): Boolean = CricketApiKey.TOKEN.trim().isNotEmpty()

    // The scorecard of one live match, or null when the feed does not have it yet or the call cannot be made.
    fun loadCard(m: CricketMatch): CricketCard? {
        val json = liveJson() ?: return null
        val data = json.optJSONArray("data") ?: return null
        for (i in 0 until data.length()) {
            val fixture = data.optJSONObject(i) ?: continue
            if (!fixtureIsMatch(fixture, m)) continue
            val card = build(fixture, m)
            return if (card.batting.isEmpty() && card.overBalls.isEmpty()) null else card
        }
        return null
    }

    @Synchronized
    private fun liveJson(): JSONObject? {
        val now = System.currentTimeMillis()
        val old = cachedLive
        if (old != null && now - cachedLiveAt < 40_000L) return old
        val fresh = getJson("livescores?api_token=" + CricketApiKey.TOKEN.trim() + "&include=" + INCLUDES)
        if (fresh != null) {
            cachedLive = fresh
            cachedLiveAt = now
            return fresh
        }
        // The feed did not answer: the last list is still used for up to two minutes.
        return if (old != null && now - cachedLiveAt < 120_000L) old else null
    }

    private fun getJson(path: String): JSONObject? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(BASE + path).openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 12_000
            conn.requestMethod = "GET"
            conn.setRequestProperty("Accept", "application/json")
            if (conn.responseCode != 200) {
                null
            } else {
                JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun normal(s: String): String = s.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    // True when a feed team is one of our teams: by its full name, its short code, or a name that contains ours.
    private fun sameTeam(team: JSONObject?, ours: CricketTeamScore): Boolean {
        if (team == null) return false
        val name = normal(team.optString("name", ""))
        val code = normal(team.optString("code", ""))
        val ourName = normal(ours.name)
        val ourAbbr = normal(ours.abbr)
        if (name.isNotEmpty() && (name == ourName || name == ourAbbr)) return true
        if (code.isNotEmpty() && (code == ourAbbr || code == ourName)) return true
        return name.length >= 4 && ourName.length >= 4 && (name.contains(ourName) || ourName.contains(name))
    }

    private fun fixtureIsMatch(f: JSONObject, m: CricketMatch): Boolean {
        val local = f.optJSONObject("localteam")
        val visitor = f.optJSONObject("visitorteam")
        val straight = sameTeam(local, m.teamA) && sameTeam(visitor, m.teamB)
        val swapped = sameTeam(local, m.teamB) && sameTeam(visitor, m.teamA)
        return straight || swapped
    }

    // Our id for a feed team: the id of teamA or teamB of the match, or empty when it is neither.
    private fun ourTeamId(team: JSONObject?, m: CricketMatch): String {
        return when {
            sameTeam(team, m.teamA) -> m.teamA.id
            sameTeam(team, m.teamB) -> m.teamB.id
            else -> ""
        }
    }

    private fun build(f: JSONObject, m: CricketMatch): CricketCard {
        val local = f.optJSONObject("localteam")
        val visitor = f.optJSONObject("visitorteam")
        // The feed's team id -> the id of that team in our match.
        val teamIds = HashMap<Int, String>()
        val localOurs = ourTeamId(local, m)
        val visitorOurs = ourTeamId(visitor, m)
        if (local != null && localOurs.isNotEmpty()) teamIds[local.optInt("id", -1)] = localOurs
        if (visitor != null && visitorOurs.isNotEmpty()) teamIds[visitor.optInt("id", -1)] = visitorOurs

        val battingArr = f.optJSONArray("batting") ?: JSONArray()
        val bowlingArr = f.optJSONArray("bowling") ?: JSONArray()
        val ballsArr = f.optJSONArray("balls") ?: JSONArray()
        val runsArr = f.optJSONArray("runs") ?: JSONArray()
        val lineupArr = f.optJSONArray("lineup") ?: JSONArray()

        // The players' names by the feed's player id; the lineup lists every player of both XIs.
        val names = HashMap<Int, String>()
        for (i in 0 until lineupArr.length()) {
            val p = lineupArr.optJSONObject(i) ?: continue
            names[p.optInt("id", -1)] = p.optString("fullname", p.optString("name", ""))
        }

        // The innings in play: the scoreboard of the batter at the crease, else the latest scoreboard that has batting.
        var board = ""
        for (i in 0 until battingArr.length()) {
            val b = battingArr.optJSONObject(i) ?: continue
            if (b.optBoolean("active", false)) board = b.optString("scoreboard", "")
        }
        if (board.isEmpty()) {
            for (i in 0 until battingArr.length()) {
                val s = battingArr.optJSONObject(i)?.optString("scoreboard", "") ?: ""
                if (boardRank(s) > boardRank(board)) board = s
            }
        }

        // The batters of this innings, and the balls they faced.
        val batters = ArrayList<JSONObject>()
        for (i in 0 until battingArr.length()) {
            val b = battingArr.optJSONObject(i) ?: continue
            if (b.optString("scoreboard", "") == board) batters.add(b)
        }
        val batterIds = HashSet<Int>()
        for (b in batters) batterIds.add(b.optInt("batsman_id", -1))
        val balls = ArrayList<JSONObject>()
        for (i in 0 until ballsArr.length()) {
            val b = ballsArr.optJSONObject(i) ?: continue
            if (batterIds.contains(b.optInt("batsman_id", -1))) balls.add(b)
        }
        balls.sortBy { it.optDouble("ball", 0.0) }
        val lastBall = balls.lastOrNull()
        val haveBalls = balls.isNotEmpty()

        // Who is out, and the last wicket.
        val outIds = HashSet<Int>()
        var lastWicket: JSONObject? = null
        for (b in balls) {
            if (b.optJSONObject("score")?.optBoolean("is_wicket", false) == true) {
                outIds.add(b.optInt("batsman_id", -1))
                lastWicket = b
            }
        }

        // The batters at the crease, and the one on strike. After an over is finished the strike has changed hands.
        val atCrease = ArrayList<Int>()
        for (b in batters) {
            if (b.optBoolean("active", false)) atCrease.add(b.optInt("batsman_id", -1))
        }
        var striker = atCrease.firstOrNull() ?: -1
        if (lastBall != null && atCrease.size == 2) {
            val ballNo = lastBall.optDouble("ball", 0.0)
            val ballInOver = ((ballNo - floor(ballNo)) * 10.0).roundToInt()
            val facedLast = lastBall.optInt("batsman_id", -1)
            striker = if (ballInOver == 6) {
                atCrease.firstOrNull { it != facedLast } ?: atCrease[0]
            } else if (atCrease.contains(facedLast)) {
                facedLast
            } else {
                atCrease[0]
            }
        }
        val strikerNames = atCrease.map { names[it] ?: "" }

        // The bowler now is the bowler of the latest ball.
        val bowlerNow = lastBall?.optInt("bowler_id", -1) ?: -1
        val currentBowler = names[bowlerNow] ?: ""

        // This over's balls, for the chips.
        val chips = ArrayList<CricketOverBall>()
        if (lastBall != null) {
            val overNo = floor(lastBall.optDouble("ball", 0.0))
            for (b in balls) {
                val ball = b.optDouble("ball", 0.0)
                if (floor(ball) == overNo) chips.add(CricketOverBall(ball.toString(), ballLabel(b.optJSONObject("score"))))
            }
        }

        // The batting side: the team of the batters of this innings.
        val firstTeam = batters.firstOrNull()?.optInt("team_id", -1) ?: -1
        val battingTeam = teamIds[firstTeam] ?: ""

        // The batters of this innings, with their figures.
        val batLines = ArrayList<CricketBatLine>()
        for (b in batters) {
            val team = teamIds[b.optInt("team_id", -1)] ?: continue
            val id = b.optInt("batsman_id", -1)
            val runs = b.optInt("score", 0)
            val faced = b.optInt("ball", 0)
            val sr = when {
                b.has("rate") -> fmt1(b.optDouble("rate", 0.0))
                faced > 0 -> fmt1(runs * 100.0 / faced)
                else -> "0.0"
            }
            val notOut = if (haveBalls) !outIds.contains(id) else b.optBoolean("active", false)
            batLines.add(
                CricketBatLine(
                    team = team,
                    name = names[id]?.takeIf { it.isNotBlank() } ?: "Batter",
                    runs = runs.toString(),
                    balls = faced.toString(),
                    fours = b.optInt("four_x", 0).toString(),
                    sixes = b.optInt("six_x", 0).toString(),
                    sr = sr,
                    onStrike = id == striker,
                    notOut = notOut
                )
            )
        }

        // The bowlers of this innings, with their figures.
        val bowlLines = ArrayList<CricketBowlLine>()
        for (i in 0 until bowlingArr.length()) {
            val b = bowlingArr.optJSONObject(i) ?: continue
            if (b.optString("scoreboard", "") != board) continue
            val team = teamIds[b.optInt("team_id", -1)] ?: continue
            val id = b.optInt("bowler_id", -1)
            val overs = b.optDouble("overs", 0.0)
            val bowled = floor(overs).toInt() * 6 + ((overs - floor(overs)) * 10.0).roundToInt()
            val runs = b.optInt("runs", 0)
            val econ = when {
                b.has("rate") -> fmt2(b.optDouble("rate", 0.0))
                bowled > 0 -> fmt2(runs * 6.0 / bowled)
                else -> "0.00"
            }
            bowlLines.add(
                CricketBowlLine(
                    team = team,
                    name = names[id]?.takeIf { it.isNotBlank() } ?: "Bowler",
                    overs = oversText(overs),
                    maidens = b.optInt("medians", b.optInt("maidens", 0)).toString(),
                    runs = runs.toString(),
                    wickets = b.optInt("wickets", 0).toString(),
                    econ = econ
                )
            )
        }

        // The next batter: the first player of this innings listed with no balls faced, not out and not at the crease.
        // Only when the balls are known, so that a batter who is out is never named as the next one.
        var nextBatter = ""
        if (haveBalls) {
            for (b in batters) {
                val id = b.optInt("batsman_id", -1)
                if (b.optInt("ball", 0) != 0 || b.optBoolean("active", false) || outIds.contains(id)) continue
                nextBatter = names[id]?.takeIf { it.isNotBlank() } ?: ""
                if (nextBatter.isNotEmpty()) break
            }
        }

        // The last wicket: the batter, his score and balls, for the summary.
        var lastOut = ""
        val wicket = lastWicket
        if (wicket != null) {
            val outId = wicket.optInt("batsman_id", -1)
            val rec = batters.firstOrNull { it.optInt("batsman_id", -1) == outId }
            val outName = names[outId]?.takeIf { it.isNotBlank() } ?: ""
            if (rec != null && outName.isNotEmpty()) {
                lastOut = "Out: " + shortName(outName) + " " + rec.optInt("score", 0) + "(" + rec.optInt("ball", 0) + ")"
            }
        }

        // The score of each side, every innings: "325 & 120/3 (39.2)".
        val perTeam = HashMap<String, ArrayList<Pair<Int, String>>>()
        for (i in 0 until runsArr.length()) {
            val r = runsArr.optJSONObject(i) ?: continue
            if (r.optString("type", "") != "total") continue
            val team = teamIds[r.optInt("team_id", -1)] ?: continue
            val sb = r.optString("scoreboard", "")
            val wickets = r.optInt("wickets", 0)
            var text = r.optInt("total", 0).toString()
            if (wickets in 0..9) text += "/" + wickets.toString()
            val overs = r.optDouble("overs", 0.0)
            if (sb == board && overs > 0.0) text += " (" + oversText(overs) + ")"
            perTeam.getOrPut(team) { ArrayList() }.add(Pair(boardRank(sb), text))
        }
        val inningsText = HashMap<String, String>()
        for ((team, list) in perTeam) {
            inningsText[team] = list.sortedBy { it.first }.joinToString(" & ") { it.second }
        }

        val league = f.optJSONObject("league")?.optString("name", "") ?: ""
        val status = f.optString("status", "")
        return CricketCard(
            batting = batLines,
            bowling = bowlLines,
            currentBowler = currentBowler,
            loadedAt = System.currentTimeMillis(),
            note = "Sportmonks",
            overBalls = chips,
            strikers = strikerNames,
            infoLine = f.optString("note", ""),
            sessionLine = if (status.equals("live", ignoreCase = true)) "" else status,
            series = league,
            battingTeamId = battingTeam,
            inningsText = inningsText,
            lastOut = lastOut,
            nextBatter = nextBatter
        )
    }

    private fun boardRank(s: String): Int = s.removePrefix("S").toIntOrNull() ?: 0

    // "Kane Williamson" becomes "K Williamson", to fit the summary.
    private fun shortName(full: String): String {
        val parts = full.trim().split(" ").filter { it.isNotBlank() }
        if (parts.size < 2) return full.trim()
        return parts.first().take(1) + " " + parts.last()
    }

    // The label of one ball on the chips: W for a wicket, 6 and 4 for boundaries, the runs, or a dot.
    private fun ballLabel(score: JSONObject?): String {
        if (score == null) return "\u2022"
        if (score.optBoolean("is_wicket", false)) return "W"
        if (score.optBoolean("six", false)) return "6"
        if (score.optBoolean("four", false)) return "4"
        val runs = score.optInt("runs", 0)
        return if (runs == 0) "\u2022" else runs.toString()
    }

    // Overs the cricket way: 34.2 means 34 overs and 2 balls.
    private fun oversText(overs: Double): String {
        if (overs <= 0.0) return "0"
        return if (overs == floor(overs)) overs.toInt().toString() else String.format(Locale.US, "%.1f", overs)
    }

    private fun fmt1(v: Double): String = String.format(Locale.US, "%.1f", v)

    private fun fmt2(v: Double): String = String.format(Locale.US, "%.2f", v)
}
