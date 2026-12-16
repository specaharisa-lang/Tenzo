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
import android.text.TextPaint
import android.text.TextUtils
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

// Kind of a row in the forex list. Gold, silver and oil have their own icons.
enum class TradeKind { FX, GOLD, SILVER, OIL }

// One row the user can choose from the forex list. yahooSymbol is the symbol used to read its rate.
data class ForexPairItem(
    val key: String,
    val label: String,
    val yahooSymbol: String,
    val kind: TradeKind = TradeKind.FX,
    val fallbackSymbol: String = ""
)

// One crypto coin the user can choose. id is the CoinGecko id used to read its rate.
data class CryptoCoinItem(val id: String, val symbol: String, val name: String)

// One rate for one row. changePct is the change in percent, or null when it is not known.
data class TradingQuote(val price: Double, val changePct: Double?)

object TradingStore {
    const val PREF_ENABLED = "trading_mode_enabled"
    const val PREF_FOREX = "trading_forex_pairs"
    const val PREF_CRYPTO = "trading_crypto_ids"
    const val MAX_PICKS = 5

    // Rates are read again every 10 minutes.
    const val REFRESH_MS = 600000L

    // Minutes between two automatic rate updates. The user picks 1, 4 or 10 in More options; the default is 10.
    const val PREF_REFRESH = "trading_refresh_min"
    const val DEFAULT_REFRESH_MIN = 10

    // The pair that the collapsed notch shows. Set by tapping a row on the trading page.
    const val PREF_COMPACT = "trading_compact_key"

    // The pair the collapsed notch shows: the one the user tapped, or the first chosen row by default.
    fun compactKey(prefs: SharedPreferences): String {
        val valid = selectedForexKeys(prefs).map { "fx:$it" } + selectedCryptoIds(prefs).map { "cr:$it" }
        val saved = prefs.getString(PREF_COMPACT, "") ?: ""
        if (saved.isNotEmpty() && valid.contains(saved)) return saved
        return valid.firstOrNull() ?: ""
    }

    fun refreshMinutes(prefs: SharedPreferences): Int {
        val minutes = prefs.getInt(PREF_REFRESH, DEFAULT_REFRESH_MIN)
        return if (minutes == 1 || minutes == 4 || minutes == 10) minutes else DEFAULT_REFRESH_MIN
    }

    // Currency pairs first, then gold, silver and oil. The forex list has the same 5-pick limit.
    val forexCatalog: List<ForexPairItem> = listOf(
        ForexPairItem("EURUSD", "EUR/USD", "EURUSD=X"),
        ForexPairItem("GBPUSD", "GBP/USD", "GBPUSD=X"),
        ForexPairItem("USDJPY", "USD/JPY", "USDJPY=X"),
        ForexPairItem("AUDUSD", "AUD/USD", "AUDUSD=X"),
        ForexPairItem("USDCAD", "USD/CAD", "USDCAD=X"),
        ForexPairItem("USDCHF", "USD/CHF", "USDCHF=X"),
        ForexPairItem("NZDUSD", "NZD/USD", "NZDUSD=X"),
        ForexPairItem("EURGBP", "EUR/GBP", "EURGBP=X"),
        ForexPairItem("EURJPY", "EUR/JPY", "EURJPY=X"),
        ForexPairItem("GBPJPY", "GBP/JPY", "GBPJPY=X"),
        ForexPairItem("USDINR", "USD/INR", "USDINR=X"),
        ForexPairItem("USDPKR", "USD/PKR", "USDPKR=X"),
        ForexPairItem("USDAED", "USD/AED", "USDAED=X"),
        ForexPairItem("USDSAR", "USD/SAR", "USDSAR=X"),
        ForexPairItem("XAUUSD", "GOLD", "GC=F", TradeKind.GOLD, "XAUUSD=X"),
        ForexPairItem("XAGUSD", "SILVER", "SI=F", TradeKind.SILVER, "XAGUSD=X"),
        ForexPairItem("WTI", "WTI OIL", "CL=F", TradeKind.OIL),
        ForexPairItem("BRENT", "BRENT OIL", "BZ=F", TradeKind.OIL)
    )

    val cryptoCatalog: List<CryptoCoinItem> = listOf(
        CryptoCoinItem("bitcoin", "BTC", "Bitcoin"),
        CryptoCoinItem("ethereum", "ETH", "Ethereum"),
        CryptoCoinItem("solana", "SOL", "Solana"),
        CryptoCoinItem("binancecoin", "BNB", "BNB"),
        CryptoCoinItem("ripple", "XRP", "XRP"),
        CryptoCoinItem("cardano", "ADA", "Cardano"),
        CryptoCoinItem("dogecoin", "DOGE", "Dogecoin"),
        CryptoCoinItem("litecoin", "LTC", "Litecoin"),
        CryptoCoinItem("chainlink", "LINK", "Chainlink"),
        CryptoCoinItem("avalanche-2", "AVAX", "Avalanche"),
        CryptoCoinItem("polkadot", "DOT", "Polkadot"),
        CryptoCoinItem("tron", "TRX", "TRON"),
        CryptoCoinItem("the-open-network", "TON", "Toncoin"),
        CryptoCoinItem("shiba-inu", "SHIB", "Shiba Inu"),
        CryptoCoinItem("stellar", "XLM", "Stellar"),
        CryptoCoinItem("bitcoin-cash", "BCH", "Bitcoin Cash"),
        CryptoCoinItem("uniswap", "UNI", "Uniswap"),
        CryptoCoinItem("near", "NEAR", "NEAR Protocol"),
        CryptoCoinItem("sui", "SUI", "Sui"),
        CryptoCoinItem("pepe", "PEPE", "Pepe")
    )

    val defaultForex: List<String> = listOf("EURUSD", "GBPUSD", "USDJPY", "AUDUSD", "USDCAD")
    val defaultCrypto: List<String> = listOf("bitcoin", "ethereum", "solana", "binancecoin", "ripple")

    fun forexItem(key: String): ForexPairItem? = forexCatalog.firstOrNull { it.key == key }

    fun cryptoItem(id: String): CryptoCoinItem? = cryptoCatalog.firstOrNull { it.id == id }

    // Rows the user saved, or the defaults until the user saves a choice.
    fun selectedForexKeys(prefs: SharedPreferences): List<String> {
        if (!prefs.contains(PREF_FOREX)) return defaultForex
        return splitList(prefs.getString(PREF_FOREX, "")).filter { forexItem(it) != null }.take(MAX_PICKS)
    }

    // Coins the user saved, or the defaults until the user saves a choice.
    fun selectedCryptoIds(prefs: SharedPreferences): List<String> {
        if (!prefs.contains(PREF_CRYPTO)) return defaultCrypto
        return splitList(prefs.getString(PREF_CRYPTO, "")).filter { cryptoItem(it) != null }.take(MAX_PICKS)
    }

    private fun splitList(raw: String?): List<String> {
        return (raw ?: "").split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }
}

// Reads forex and crypto rates and draws the Trading View page of the expanded notch.
class TradingLive(
    private val context: Context,
    private val onChange: () -> Unit,
    private val isScreenActive: () -> Boolean
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val density: Float = context.resources.displayMetrics.density
    private val sansBold: Typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    private val sansNormal: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)

    // Keys look like "fx:EURUSD" for rows of the forex list and "cr:bitcoin" for crypto rows.
    private val quotes = HashMap<String, TradingQuote>()
    private var polling = false
    private var lastSignature = ""

    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val linkRect = RectF()
    // Rows of the last drawn page, with the key of each row, so a tap can pick that pair.
    private val rowBoxes = ArrayList<Pair<RectF, String>>()

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!polling) return
            if (isScreenActive()) fetchAll()
            mainHandler.postDelayed(this, intervalMs())
        }
    }

    // Milliseconds between two automatic rate updates.
    private fun intervalMs(): Long = TradingStore.refreshMinutes(prefs) * 60000L
    private var scheduledIntervalMs = 0L

    fun isEnabled(): Boolean = prefs.getBoolean(TradingStore.PREF_ENABLED, false)

    // Called when settings change or the service starts. Starts the 10-minute cycle when the page is switched on.
    fun refresh() {
        if (!isEnabled()) {
            stop()
            onChange()
            return
        }
        val signature = selectionSignature()
        val changed = signature != lastSignature
        lastSignature = signature
        if (changed) quotes.clear()
        if (!polling) {
            polling = true
            mainHandler.removeCallbacks(pollRunnable)
            // Runs now, then again at the chosen interval.
            mainHandler.post(pollRunnable)
            scheduledIntervalMs = intervalMs()
        } else if (changed && isScreenActive()) {
            fetchAll()
        }
        // A new interval chosen in More options restarts the timer with the new gap.
        val newInterval = intervalMs()
        if (polling && newInterval != scheduledIntervalMs) {
            scheduledIntervalMs = newInterval
            mainHandler.removeCallbacks(pollRunnable)
            mainHandler.postDelayed(pollRunnable, newInterval)
        }
        onChange()
    }

    fun stop() {
        polling = false
        mainHandler.removeCallbacks(pollRunnable)
        quotes.clear()
        lastSignature = ""
    }

    // Manual refresh from the refresh icon: reads all rows at once and starts the timer again from now.
    fun refreshNow() {
        if (!isEnabled()) return
        polling = true
        mainHandler.removeCallbacks(pollRunnable)
        fetchAll()
        scheduledIntervalMs = intervalMs()
        mainHandler.postDelayed(pollRunnable, scheduledIntervalMs)
    }

    fun shutdown() {
        stop()
    }

    private fun selectionSignature(): String {
        val forex = TradingStore.selectedForexKeys(prefs).joinToString(",")
        val crypto = TradingStore.selectedCryptoIds(prefs).joinToString(",")
        return "$forex|$crypto"
    }

    // Reads all chosen rows on a background thread, then puts the results on the screen thread.
    private fun fetchAll() {
        if (!isEnabled()) return
        val forexItems = TradingStore.selectedForexKeys(prefs).mapNotNull { TradingStore.forexItem(it) }
        val cryptoIds = TradingStore.selectedCryptoIds(prefs)
        if (forexItems.isEmpty() && cryptoIds.isEmpty()) {
            quotes.clear()
            onChange()
            return
        }
        try {
            executor.execute {
                val fresh = HashMap<String, TradingQuote>()
                for (item in forexItems) {
                    val quote = fetchForexQuote(item.yahooSymbol) ?: (if (item.fallbackSymbol.isNotEmpty()) fetchForexQuote(item.fallbackSymbol) else null)
                    if (quote != null) fresh["fx:" + item.key] = quote
                }
                if (cryptoIds.isNotEmpty()) {
                    fresh.putAll(fetchCryptoQuotes(cryptoIds))
                }
                mainHandler.post {
                    if (polling) {
                        // Rows that could not be read this time keep their last value.
                        quotes.putAll(fresh)
                        onChange()
                    }
                }
            }
        } catch (ignored: Exception) {
        }
    }

    // Forex, gold, silver and oil from Yahoo Finance public chart data. The change is measured from the previous close.
    private fun fetchForexQuote(yahooSymbol: String): TradingQuote? {
        val url = "https://query1.finance.yahoo.com/v8/finance/chart/$yahooSymbol?range=1d&interval=1d"
        val body = httpGetText(url) ?: return null
        return try {
            val meta = JSONObject(body)
                .getJSONObject("chart")
                .getJSONArray("result")
                .getJSONObject(0)
                .getJSONObject("meta")
            val price = meta.optDouble("regularMarketPrice", Double.NaN)
            val previous = meta.optDouble("chartPreviousClose", meta.optDouble("previousClose", Double.NaN))
            when {
                price.isNaN() || price <= 0.0 -> null
                previous.isNaN() || previous <= 0.0 -> TradingQuote(price, null)
                else -> TradingQuote(price, (price - previous) / previous * 100.0)
            }
        } catch (ignored: Exception) {
            null
        }
    }

    // Crypto rates from CoinGecko public price data. The change is over the last 24 hours.
    private fun fetchCryptoQuotes(ids: List<String>): Map<String, TradingQuote> {
        val out = HashMap<String, TradingQuote>()
        val url = "https://api.coingecko.com/api/v3/simple/price?ids=" + ids.joinToString(",") +
            "&vs_currencies=usd&include_24hr_change=true"
        val body = httpGetText(url) ?: return out
        try {
            val root = JSONObject(body)
            for (id in ids) {
                val entry = root.optJSONObject(id) ?: continue
                val price = entry.optDouble("usd", Double.NaN)
                if (price.isNaN() || price <= 0.0) continue
                val change = entry.optDouble("usd_24h_change", Double.NaN)
                out["cr:" + id] = TradingQuote(price, if (change.isNaN()) null else change)
            }
        } catch (ignored: Exception) {
        }
        return out
    }

    private fun httpGetText(urlStr: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(urlStr).openConnection() as HttpURLConnection
            conn.connectTimeout = 7000
            conn.readTimeout = 7000
            conn.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
            )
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

    // Draws the Trading View page: a dark card with the forex list on the left and crypto on the right,
    // and a TradingView bar at the bottom in the same style as the Google bars.
    fun drawExpanded(canvas: Canvas, rect: RectF) {
        val d = density
        linkRect.setEmpty()
        rowBoxes.clear()
        val linkH = 17f * d
        val mainBottom = (rect.bottom - linkH - 4f * d).coerceAtLeast(rect.top + 60f * d)
        val card = RectF(rect.left, rect.top, rect.right, mainBottom)
        cardPaint.color = Color.argb(65, 10, 18, 34)
        canvas.drawRoundRect(card, 13f * d, 13f * d, cardPaint)

        val pad = 8f * d
        val colGap = 8f * d
        val colW = (card.width() - pad * 2f - colGap) / 2f
        val headerH = 13f * d
        val rowGap = 4f * d
        val firstRowTop = card.top + pad + headerH
        val rowH = ((card.bottom - pad - firstRowTop - rowGap * (TradingStore.MAX_PICKS - 1)) / TradingStore.MAX_PICKS)
            .coerceIn(14f * d, 30f * d)
        // Text and icons get a little smaller when the columns are narrow.
        val scale = (colW / (170f * d)).coerceIn(0.84f, 1f)

        val leftX = card.left + pad
        val rightX = leftX + colW + colGap
        drawColumnTitle(canvas, "FOREX", leftX, card.top + pad, scale)
        drawColumnTitle(canvas, "CRYPTO", rightX, card.top + pad, scale)

        val forexKeys = TradingStore.selectedForexKeys(prefs)
        val cryptoIds = TradingStore.selectedCryptoIds(prefs)
        if (forexKeys.isEmpty()) drawEmptyNote(canvas, "No rows chosen", leftX, colW, firstRowTop, scale)
        if (cryptoIds.isEmpty()) drawEmptyNote(canvas, "No coins chosen", rightX, colW, firstRowTop, scale)

        for (i in 0 until TradingStore.MAX_PICKS) {
            val top = firstRowTop + i * (rowH + rowGap)
            if (i < forexKeys.size) {
                TradingStore.forexItem(forexKeys[i])?.let { item ->
                    val box = RectF(leftX, top, leftX + colW, top + rowH)
                    val iconText = if (item.kind == TradeKind.FX) TradingIcons.glyphForPair(item.key) else ""
                    rowBoxes.add(Pair(box, "fx:" + item.key))
                    drawRow(canvas, box, item.label, quotes["fx:" + item.key], item.kind, iconText, rowH, scale)
                }
            }
            if (i < cryptoIds.size) {
                TradingStore.cryptoItem(cryptoIds[i])?.let { coin ->
                    val box = RectF(rightX, top, rightX + colW, top + rowH)
                    rowBoxes.add(Pair(box, "cr:" + coin.id))
                    drawRow(canvas, box, coin.name, quotes["cr:" + coin.id], null, coin.symbol, rowH, scale)
                }
            }
        }

        drawLinkBar(canvas, rect.left, mainBottom + 2f * d, rect.right, rect.bottom)
    }

    // One row in its own small transparent box: icon on the left, name next to it,
    // and the rate and the change with its arrow on the right.
    private fun drawRow(
        canvas: Canvas,
        box: RectF,
        name: String,
        quote: TradingQuote?,
        kind: TradeKind?,
        iconText: String,
        rowH: Float,
        scale: Float
    ) {
        val d = density
        rowPaint.color = Color.argb(40, 255, 255, 255)
        canvas.drawRoundRect(box, 7f * d, 7f * d, rowPaint)

        val inset = 6f * d
        val gap = 4f * d * scale
        val baseline = box.centerY() + 3.4f * d * scale

        // Icon on the left.
        val iconSize = (rowH * 0.8f).coerceIn(12f * d, 22f * d) * scale
        drawIcon(canvas, kind, iconText, box.left + inset + iconSize / 2f, box.centerY(), iconSize)

        // Change with its arrow, on the far right.
        val pct = quote?.changePct
        val changeText: String
        val changeColor: Int
        if (pct == null) {
            changeText = ""
            changeColor = Color.parseColor("#8E8E93")
        } else if (pct > 0.0) {
            changeText = "\u2191 " + String.format(Locale.US, "%+.2f%%", pct)
            changeColor = Color.parseColor("#30D158")
        } else if (pct < 0.0) {
            changeText = "\u2193 " + String.format(Locale.US, "%+.2f%%", pct)
            changeColor = Color.parseColor("#FF453A")
        } else {
            changeText = String.format(Locale.US, "%+.2f%%", pct)
            changeColor = Color.parseColor("#8E8E93")
        }
        textPaint.typeface = sansBold
        textPaint.textSize = 9.2f * d * scale
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = changeColor
        canvas.drawText(changeText, box.right - inset, baseline, textPaint)
        val changeWidth = textPaint.measureText(changeText)

        // Rate just left of the change.
        val priceText = if (quote == null) "--" else formatPrice(quote.price, kind)
        textPaint.typeface = sansNormal
        textPaint.textSize = 9.4f * d * scale
        textPaint.color = Color.parseColor("#E5E5EA")
        val priceRight = box.right - inset - changeWidth - 6f * d * scale
        canvas.drawText(priceText, priceRight, baseline, textPaint)
        val priceWidth = textPaint.measureText(priceText)

        // Name next to the icon, cut short if it would run into the rate.
        val nameX = box.left + inset + iconSize + gap
        val nameMaxWidth = (priceRight - priceWidth - 6f * d * scale) - nameX
        if (nameMaxWidth > 4f * d) {
            textPaint.typeface = sansBold
            textPaint.textSize = 9.6f * d * scale
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.color = Color.WHITE
            val shown = TextUtils.ellipsize(name, textPaint, nameMaxWidth, TextUtils.TruncateAt.END).toString()
            canvas.drawText(shown, nameX, baseline, textPaint)
        }
    }

    // Gold coin for forex pairs, gold bar for gold, silver bar for silver, oil drop for oil,
    // and a silver badge with the ticker for crypto.
    private fun drawIcon(canvas: Canvas, kind: TradeKind?, text: String, cx: Float, cy: Float, size: Float) {
        val r = size / 2f
        when (kind) {
            null -> TradingIcons.drawCryptoBadge(canvas, cx, cy, r, text)
            TradeKind.FX -> TradingIcons.drawGoldCoin(canvas, cx, cy, r, text)
            TradeKind.GOLD -> TradingIcons.drawGoldBar(canvas, cx, cy, size)
            TradeKind.SILVER -> TradingIcons.drawSilverBar(canvas, cx, cy, size)
            TradeKind.OIL -> TradingIcons.drawOilDrop(canvas, cx, cy, size)
        }
    }

    // Number format for a rate: forex pairs need more decimals, commodities use two decimals with grouping,
    // and crypto prices depend on their size.
    private fun formatPrice(price: Double, kind: TradeKind?): String {
        return when (kind) {
            TradeKind.GOLD, TradeKind.SILVER, TradeKind.OIL -> String.format(Locale.US, "%,.2f", price)
            TradeKind.FX -> if (price >= 10.0) {
                String.format(Locale.US, "%.3f", price)
            } else {
                String.format(Locale.US, "%.5f", price)
            }
            null -> when {
                price >= 1000.0 -> String.format(Locale.US, "%,.2f", price)
                price >= 1.0 -> String.format(Locale.US, "%.3f", price)
                else -> String.format(Locale.US, "%.5f", price)
            }
        }
    }

    private fun drawColumnTitle(canvas: Canvas, text: String, x: Float, y: Float, scale: Float) {
        textPaint.typeface = sansBold
        textPaint.textSize = 8f * density * scale
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.parseColor("#8E8E93")
        canvas.drawText(text, x, y + 9f * density, textPaint)
    }

    private fun drawEmptyNote(canvas: Canvas, text: String, x: Float, colW: Float, top: Float, scale: Float) {
        textPaint.typeface = sansNormal
        textPaint.textSize = 9f * density * scale
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = Color.parseColor("#8E8E93")
        canvas.drawText(text, x + colW / 2f, top + 12f * density, textPaint)
    }

    // Same look as the "Google Match Summary" bar.
    private fun drawLinkBar(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float) {
        linkRect.set(left, top, right, bottom)
        linkPaint.color = Color.argb(65, 10, 132, 255)
        canvas.drawRoundRect(linkRect, 8f * density, 8f * density, linkPaint)
        textPaint.typeface = sansBold
        textPaint.textSize = 9.4f * density
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = Color.parseColor("#64D2FF")
        canvas.drawText("TradingView \u2192", linkRect.centerX(), linkRect.centerY() + 3.2f * density, textPaint)
    }

    // Taps on the TradingView bar open the TradingView website. Returns true when the tap was used.
    fun handleExpandedTap(x: Float, y: Float): Boolean {
        if (linkRect.width() > 0f && linkRect.contains(x, y)) {
            try {
                TradingViewActivity.open(context)
            } catch (ignored: Exception) {
            }
            return true
        }
        // A tap on one row picks that pair for the collapsed notch.
        val hit = rowBoxes.firstOrNull { it.first.contains(x, y) }
        if (hit != null) {
            prefs.edit().putString(TradingStore.PREF_COMPACT, hit.second).apply()
            onChange()
            return true
        }
        return false
    }

    // Collapsed notch on the trading page: the icon of the chosen pair on the left, its rate on the right.
    fun drawCompact(canvas: Canvas, rect: RectF, d: Float) {
        val key = TradingStore.compactKey(prefs)
        if (key.isEmpty()) {
            textPaint.typeface = sansBold
            textPaint.textSize = (11f * d).coerceIn(10f, rect.height() * 0.33f)
            textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = Color.parseColor("#CBD5E1")
            val fm = textPaint.fontMetrics
            canvas.drawText("Choose a pair", rect.centerX(), rect.centerY() - (fm.ascent + fm.descent) / 2f, textPaint)
            return
        }
        val code = key.substringAfter(':')
        val item = if (key.startsWith("fx:")) TradingStore.forexItem(code) else null
        val coin = if (key.startsWith("cr:")) TradingStore.cryptoItem(code) else null
        val iconSize = (rect.height() * 0.56f).coerceIn(12f * d, 22f * d)
        val padX = 12f * d
        val cy = rect.centerY()
        if (item != null) {
            drawIcon(canvas, item.kind, TradingIcons.glyphForPair(item.key), rect.left + padX + iconSize / 2f, cy, iconSize)
        } else if (coin != null) {
            drawIcon(canvas, null, coin.symbol, rect.left + padX + iconSize / 2f, cy, iconSize)
        }
        // The rate on the right side.
        val quote = quotes[key]
        val kind: TradeKind? = item?.kind
        val priceText = if (quote == null) "--" else formatPrice(quote.price, kind)
        textPaint.typeface = sansBold
        textPaint.textSize = (rect.height() * 0.42f).coerceIn(10f * d, 16f * d)
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = Color.WHITE
        val fm = textPaint.fontMetrics
        canvas.drawText(priceText, rect.right - padX, cy - (fm.ascent + fm.descent) / 2f, textPaint)
    }
}
