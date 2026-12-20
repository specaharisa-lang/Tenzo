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
import java.net.URLEncoder

// Shows a Google search page inside this app. Some phones (for example Samsung Internet) refuse to open
// a link that is started from the notch, so the page is shown here instead.
class GoogleSummaryActivity : Activity() {

    private var webView: WebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android 15 and later draw the app behind the status bar and the navigation bar. This keeps the content clear of them.
        WindowCompat.setDecorFitsSystemWindows(window, true)
        val query = intent?.getStringExtra(EXTRA_QUERY).orEmpty().ifBlank { "live score summary" }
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
        val encoded = URLEncoder.encode(query, "UTF-8")
        view.loadUrl("https://www.google.com/search?q=$encoded")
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
        const val EXTRA_QUERY = "query"

        // Opens the Google search page for this query inside the app.
        fun open(context: Context, query: String) {
            val intent = Intent(context, GoogleSummaryActivity::class.java)
                .putExtra(EXTRA_QUERY, query)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }
}
