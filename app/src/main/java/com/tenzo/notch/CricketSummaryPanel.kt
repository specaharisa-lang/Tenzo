package com.tenzo.notch

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF

// The cricket match summary of the expanded notch, in its own file because CricketLive.kt is near the size limit.
// Layout: the series and the match state; the two teams with their scores; the state of the match; the batters at the
// crease on the left and the bowler now on the right; and this over's balls at the bottom.

// The summary of one match in the expanded notch: the series and the match state; the two teams with their scores;
// the state of the match; the batters at the crease on the left and the bowler now on the right; this over's balls.
internal fun CricketLive.drawCricketSummary(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, d: Float, m: CricketMatch) {
    val barTop = (bottom - 17f * d).coerceAtLeast(top + 40f * d)
    val limit = barTop - 4f * d
    val midX = left + (right - left) * 0.46f
    summaryBackRect.set(left, barTop, midX - 3f * d, bottom)
    googleLinkRect.set(midX + 3f * d, barTop, right, bottom)
    summaryBarPaint.color = Color.argb(65, 10, 132, 255)
    canvas.drawRoundRect(summaryBackRect, 8f * d, 8f * d, summaryBarPaint)
    canvas.drawRoundRect(googleLinkRect, 8f * d, 8f * d, summaryBarPaint)
    drawCricketText(canvas, "\u2039 All matches", summaryBackRect.centerX(), summaryBackRect.centerY() + 3.2f * d, 9.4f * d,
        Color.parseColor("#64D2FF"), true, true, summaryBackRect.width() - 6f * d)
    drawCricketText(canvas, "Google Summary \u2192", googleLinkRect.centerX(), googleLinkRect.centerY() + 3.2f * d, 9.4f * d,
        Color.parseColor("#64D2FF"), true, true, googleLinkRect.width() - 6f * d)

    val cached = cricketCards[m.id]
    if (cached == null || System.currentTimeMillis() - cached.loadedAt > 45_000L) {
        loadCricketCard(m)
    }

    // The batting side: the team of the current innings' batters, else the one flagged as batting.
    val cardTeam = cached?.battingTeamId.orEmpty()
    val batting = when {
        cardTeam.isNotBlank() && cardTeam == m.teamA.id -> m.teamA
        cardTeam.isNotBlank() && cardTeam == m.teamB.id -> m.teamB
        m.teamA.isBatting -> m.teamA
        m.teamB.isBatting -> m.teamB
        else -> m.teamA
    }
    val bowling = if (batting === m.teamA) m.teamB else m.teamA

    // Rows sit at fixed heights (dp from the top of the panel), so they never overlap. A row that does not fit is left out.
    fun at(dp: Float): Float = top + dp * d
    fun fits(dp: Float): Boolean = at(dp) <= limit

    val w = right - left
    val xL = left + 10f * d
    val xR = left + w * 0.58f
    val rightEdge = right - 10f * d
    val grey = Color.parseColor("#8E8E93")
    val soft = Color.parseColor("#E5E5EA")
    val gold = Color.parseColor("#FFD60A")
    val green = Color.parseColor("#30D158")

    // Row 1: the series and the session on the left; the match state on the right (LIVE in green while play goes on).
    val series = listOf(cached?.series.orEmpty(), cached?.sessionLine.orEmpty())
        .filter { it.isNotBlank() }
        .joinToString(" \u00B7 ")
        .ifBlank { m.league }
    drawSummaryText(canvas, series, xL, at(9f), 8.4f * d, grey, false, Paint.Align.LEFT, w * 0.6f - 10f * d)
    val state = when {
        m.isLive -> "LIVE"
        m.statusText.isNotBlank() && m.statusText.length <= 20 -> m.statusText
        else -> cricketStatusLine(m, cricketRank(m) == 2)
    }
    drawSummaryText(canvas, state, rightEdge, at(9f), 8.8f * d, if (m.isLive) green else soft, true,
        Paint.Align.RIGHT, w * 0.4f - 10f * d)

    // Rows 2 and 3: the two teams, the batting side first. Each shows every innings ESPN gives, else the scoreboard's score.
    if (fits(22f)) {
        drawSummaryTeamRow(canvas, batting, summaryTeamScore(batting, cached),
            batting.isBatting || cached?.battingTeamId == batting.id, xL, at(22f), rightEdge, d)
    }
    if (fits(33f)) {
        drawSummaryTeamRow(canvas, bowling, summaryTeamScore(bowling, cached),
            bowling.isBatting || cached?.battingTeamId == bowling.id, xL, at(33f), rightEdge, d)
    }

    // Row 4: the state of the match (the lead, the trail or the chase), in ESPN's wording when it has one.
    val total = cricketTotalOvers(m)
    val line = when {
        cached != null && cached.infoLine.isNotBlank() -> cached.infoLine
        total != null -> cricketChaseLine(m, batting, bowling)
        else -> cricketTrailText(batting, bowling)
    }
    if (line.isNotBlank() && fits(45f)) {
        drawSummaryText(canvas, line, xL, at(45f), 9.2f * d, gold, true, Paint.Align.LEFT, w - 20f * d)
    }

    // Two columns: the batters at the crease on the left, the bowler now on the right.
    val leftW = xR - xL - 12f * d
    val rightW = rightEdge - xR
    if (fits(57f)) {
        drawSummaryText(canvas, "BATTERS", xL, at(57f), 7.6f * d, grey, true, Paint.Align.LEFT, leftW)
        drawSummaryText(canvas, "BOWLER", xR, at(57f), 7.6f * d, grey, true, Paint.Align.LEFT, rightW)
    }

    val allBats = cached?.batting ?: emptyList<CricketBatLine>()
    val bats = allBats.filter { it.team == batting.id }.ifEmpty { allBats }
    val atCrease = bats.filter { it.onStrike || it.notOut }.ifEmpty { bats.takeLast(2) }.take(2)
    if (atCrease.isEmpty() && fits(68f)) {
        val note = if (cached == null) "Loading scorecard..." else "Batters not available yet"
        drawSummaryText(canvas, note, xL, at(68f), 8.6f * d, grey, false, Paint.Align.LEFT, leftW)
    }
    for ((index, b) in atCrease.withIndex()) {
        val dp = if (index == 0) 68f else 79f
        if (!fits(dp)) break
        val star = if (b.notOut) "*" else ""
        drawSummaryText(canvas, cricketShortPlayerName(b.name) + star, xL, at(dp), 9.4f * d,
            if (b.onStrike) Color.WHITE else soft, b.onStrike, Paint.Align.LEFT, leftW - 62f * d)
        drawSummaryText(canvas, b.runs + " (" + b.balls + ")", xR - 12f * d, at(dp), 9.4f * d,
            Color.WHITE, true, Paint.Align.RIGHT, 60f * d)
    }

    val allBowl = cached?.bowling ?: emptyList<CricketBowlLine>()
    val bowlers = allBowl.filter { it.team == bowling.id }.ifEmpty { allBowl }
    val current = cached?.currentBowler?.takeIf { it.isNotBlank() } ?: m.liveBowler
    val bowlNow = bowlers.firstOrNull { current.isNotBlank() && sameCricketName(it.name, current) }
    if (bowlNow != null && fits(68f)) {
        drawSummaryText(canvas, cricketShortPlayerName(bowlNow.name), xR, at(68f), 9.4f * d,
            Color.WHITE, true, Paint.Align.LEFT, rightW - 44f * d)
        drawSummaryText(canvas, "Econ " + bowlNow.econ, rightEdge, at(68f), 8.4f * d, grey, false,
            Paint.Align.RIGHT, 44f * d)
        if (fits(79f)) {
            val figures = bowlNow.overs + "-" + bowlNow.maidens + "-" + bowlNow.runs + "-" + bowlNow.wickets
            drawSummaryText(canvas, figures, xR, at(79f), 9f * d, soft, false, Paint.Align.LEFT, rightW)
        }
    } else if (current.isNotBlank() && fits(68f)) {
        drawSummaryText(canvas, cricketShortPlayerName(current), xR, at(68f), 9.4f * d,
            Color.WHITE, true, Paint.Align.LEFT, rightW)
    } else if (cached != null && fits(68f)) {
        drawSummaryText(canvas, "Not available yet", xR, at(68f), 8.6f * d, grey, false, Paint.Align.LEFT, rightW)
    }

    // This over: one chip per ball. The row is left out when there are no balls.
    val overBalls = if (cached != null && cached.overBalls.isNotEmpty()) {
        cached.overBalls
    } else {
        m.recentBalls.takeLast(6).map { CricketOverBall(it.key, it.label) }
    }
    if (overBalls.isNotEmpty() && at(90f) + 7f * d <= limit) {
        drawSummaryText(canvas, "This over", xL, at(90f) + 3f * d, 8.2f * d, grey, true, Paint.Align.LEFT, 46f * d)
        drawBallChips(canvas, overBalls, xL + 46f * d, at(90f), d, rightEdge)
    }
}

// Text with its own alignment. A text longer than maxWidth is shortened with "...".
private fun CricketLive.drawSummaryText(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int, bold: Boolean,
                            align: Paint.Align, maxWidth: Float) {
    textPaint.typeface = if (bold) sansBold else sansNormal
    textPaint.textSize = size
    textPaint.textAlign = align
    textPaint.color = color
    canvas.drawText(fitText(text, textPaint, maxWidth.coerceAtLeast(4f)), x, y, textPaint)
}

// A side's score for its row: every innings ESPN gives, else the scoreboard's score, else "Yet to bat".
private fun CricketLive.summaryTeamScore(team: CricketTeamScore, cached: CricketCard?): String {
    val fromCard = cached?.inningsText?.get(team.id).orEmpty()
    if (fromCard.isNotBlank()) return fromCard
    if (team.runs > 0 || team.isBatting) return cricketSideScoreText(team)
    return if (team.oversText.isBlank() || team.oversText.trim().startsWith("0")) "Yet to bat" else cricketSideScoreText(team)
}

// One team's row: a blue dot while it is batting, the flag (or the logo, or a coloured badge for a club), the short
// name, and the score on the right.
private fun CricketLive.drawSummaryTeamRow(canvas: Canvas, team: CricketTeamScore, score: String, batNow: Boolean,
                               x: Float, y: Float, rightEdge: Float, d: Float) {
    if (batNow) {
        summaryBarPaint.color = Color.parseColor("#0A84FF")
        canvas.drawCircle(x + 3f * d, y - 3.5f * d, 2.8f * d, summaryBarPaint)
    }
    val flagX = x + 9f * d
    val code = CricketHelpers.flagCode(team.name, team.abbr)
    val emoji = CricketHelpers.flagEmoji(code)
    val nameX: Float
    if (code == "ENG") {
        CricketHelpers.drawEngland(canvas, flagX, y + 1f * d, d)
        nameX = flagX + 20f * d
    } else if (emoji.isNotEmpty() && CricketMarks.hasFlagGlyph(emoji)) {
        drawSummaryText(canvas, emoji, flagX, y, 11f * d, Color.WHITE, false, Paint.Align.LEFT, 16f * d)
        nameX = flagX + 19f * d
    } else {
        val logo = cricketLogoFor(team.logoUrl)
        if (logo != null) {
            canvas.drawBitmap(logo, null, RectF(flagX, y - 10f * d, flagX + 14f * d, y + 3f * d), null)
        } else {
            summaryBarPaint.color = teamBadgeColor(team.abbr)
            canvas.drawCircle(flagX + 7f * d, y - 4f * d, 6.5f * d, summaryBarPaint)
        }
        nameX = flagX + 18f * d
    }
    drawSummaryText(canvas, team.abbr.ifBlank { team.name }, nameX, y, 10.6f * d, Color.WHITE, true,
        Paint.Align.LEFT, 100f * d)
    val scoreColor = if (score == "Yet to bat") Color.parseColor("#8E8E93") else Color.WHITE
    drawSummaryText(canvas, score, rightEdge, y, 10.8f * d, scoreColor, true, Paint.Align.RIGHT,
        rightEdge - nameX - 104f * d)
}
