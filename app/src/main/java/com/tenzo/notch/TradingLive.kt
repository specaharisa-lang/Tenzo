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
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

// One forex pair the user can choose. yahooSymbol is the symbol used to read its rate.
data class ForexPairItem(val key: String, val label: String, val yahooSymbol: String)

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
        ForexPairItem("USDSAR", "USD/SAR", "USDSAR=X")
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

    // Pairs the user saved, or the defaults until the user saves a choice.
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

    // Keys look like "fx:EURUSD" for forex and "cr:bitcoin" for crypto.
    private val quotes = HashMap<String, TradingQuote>()
    private var polling = false
    private var lastSignature = ""

    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linkRect = RectF()

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!polling) return
            if (isScreenActive()) fetchAll()
            mainHandler.postDelayed(this, TradingStore.REFRESH_MS)
        }
    }

    fun isEnabled(): Boolean = prefs.getBoolean(TradingStore.PREF_ENABLED, false)

    // Called when settings change or the service starts.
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
            // Runs now, and then again every 10 minutes.
            mainHandler.post(pollRunnable)
        } else if (changed && isScreenActive()) {
            fetchAll()
        }
        onChange()
    }

    fun stop() {
        polling = false
        mainHandler.removeCallbacks(pollRunnable)
        quotes.clear()
        lastSignature = ""
    }

    fun shutdown() {
        stop()
    }

    private fun selectionSignature(): String {
        val forex = TradingStore.selectedForexKeys(prefs).joinToString(",")
        val crypto = TradingStore.selectedCryptoIds(prefs).joinToString(",")
        return "$forex|$crypto"
    }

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
                    val quote = fetchForexQuote(item.yahooSymbol)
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

    // Forex rate from Yahoo Finance public chart data. The change is measured from the previous close.
    private fun fetchForexQuote(yahooSymbol: String): TradingQuote? {
        val body = httpGetText("https://query1.finance.yahoo.com/v8/finance/chart/$yahooSymbol?range=1d&interval=1d")
            ?: return null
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

    // Draws the Trading View page: a dark card with forex on the left and crypto on the right,
    // and a TradingView bar at the bottom, in the same style as the Google bars.
    fun drawExpanded(canvas: Canvas, rect: RectF) {
        val d = density
        linkRect.setEmpty()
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
        // Text gets a little smaller when the columns are narrow.
        val scale = (colW / (170f * d)).coerceIn(0.84f, 1f)

        val leftX = card.left + pad
        val rightX = leftX + colW + colGap
        drawColumnTitle(canvas, "FOREX", leftX, card.top + pad, scale)
        drawColumnTitle(canvas, "CRYPTO", rightX, card.top + pad, scale)

        val forexKeys = TradingStore.selectedForexKeys(prefs)
        val cryptoIds = TradingStore.selectedCryptoIds(prefs)
        if (forexKeys.isEmpty()) drawEmptyNote(canvas, "No pairs chosen", leftX, colW, firstRowTop, scale)
        if (cryptoIds.isEmpty()) drawEmptyNote(canvas, "No coins chosen", rightX, colW, firstRowTop, scale)

        for (i in 0 until TradingStore.MAX_PICKS) {
            val top = firstRowTop + i * (rowH + rowGap)
            if (i < forexKeys.size) {
                TradingStore.forexItem(forexKeys[i])?.let { item ->
                    val box = RectF(leftX, top, leftX + colW, top + rowH)
                    drawRow(canvas, box, item.label, quotes["fx:" + item.key], true, scale)
                }
            }
            if (i < cryptoIds.size) {
                TradingStore.cryptoItem(cryptoIds[i])?.let { coin ->
                    val box = RectF(rightX, top, rightX + colW, top + rowH)
                    drawRow(canvas, box, coin.symbol, quotes["cr:" + coin.id], false, scale)
                }
            }
        }

        drawLinkBar(canvas, rect.left, mainBottom + 2f * d, rect.right, rect.bottom)
    }

    // One pair or coin in its own small transparent box: name on the left, rate and change on the right.
    private fun drawRow(
        canvas: Canvas,
        box: RectF,
        name: String,
        quote: TradingQuote?,
        isForex: Boolean,
        scale: Float
    ) {
        val d = density
        rowPaint.color = Color.argb(40, 255, 255, 255)
        canvas.drawRoundRect(box, 7f * d, 7f * d, rowPaint)

        val inset = 6f * d
        val baseline = box.centerY() + 3.4f * d * scale

        textPaint.typeface = sansBold
        textPaint.textSize = 9.6f * d * scale
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.WHITE
        canvas.drawText(name, box.left + inset, baseline, textPaint)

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

        val priceText = if (quote == null) "--" else formatPrice(quote.price, isForex)
        textPaint.typeface = sansNormal
        textPaint.textSize = 9.4f * d * scale
        textPaint.color = Color.parseColor("#E5E5EA")
        canvas.drawText(priceText, box.right - inset - changeWidth - 6f * d, baseline, textPaint)
    }

    private fun formatPrice(price: Double, isForex: Boolean): String {
        if (isForex) {
            return if (price >= 10.0) {
                String.format(Locale.US, "%.3f", price)
            } else {
                String.format(Locale.US, "%.5f", price)
            }
        }
        return when {
            price >= 1000.0 -> String.format(Locale.US, "%,.2f", price)
            price >= 1.0 -> String.format(Locale.US, "%.3f", price)
            else -> String.format(Locale.US, "%.5f", price)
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
        return false
    }
}
