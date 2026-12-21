package com.tenzo.notch

// The address of our cricket data proxy (a Google Apps Script web app). The Sportmonks token is kept on that server,
// never in this app. Replace PASTE_PROXY_URL_HERE with the web app address (it ends with /exec), keeping the quotes.
// While the placeholder is still here, the notch uses the ESPN data as before.
internal object CricketApiKey {
    const val PROXY_URL = "PASTE_PROXY_URL_HERE"
}
