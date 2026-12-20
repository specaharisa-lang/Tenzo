package com.tenzo.notch

import androidx.core.view.WindowCompat

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout

// Shows the TradingView website inside this app. Some phones (for example Samsung Internet) refuse to open
// a link that is started from the notch, so the website is shown here instead.
class TradingViewActivity : Activity() {

    private var webView: WebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android 15 and later draw the app behind the status bar and the navigation bar. This keeps the content clear of them.
        WindowCompat.setDecorFitsSystemWindows(window, true)
        val view = WebView(this)
        view.setBackgroundColor(Color.parseColor("#0B0F1A"))
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = true
        view.webViewClient = WebViewClient()
        view.webChromeClient = WebChromeClient()
        val root = FrameLayout(this)
        root.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        webView = view
        view.loadUrl(TRADINGVIEW_URL)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        val view = webView
        if (view != null && view.canGoBack()) {
            view.goBack()
        } else {
            finish()
        }
    }

    override fun onDestroy() {
        webView?.destroy()
        webView = null
        super.onDestroy()
    }

    companion object {
        const val TRADINGVIEW_URL = "https://www.tradingview.com/"

        // Opens the TradingView website inside the app.
        fun open(context: Context) {
            val intent = Intent(context, TradingViewActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
