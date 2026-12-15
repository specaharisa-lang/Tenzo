package com.tenzo.notch

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

// The "More options" dialog of the Trading View card. The user picks up to 5 rows from the forex, gold, silver and
// oil list and up to 5 crypto coins, a search box filters both lists, and a refresh time (1, 4 or 10 minutes) is set.
object TradingPicker {

    // Short text for the settings card: which rows are chosen and how often they refresh.
    fun summaryText(prefs: SharedPreferences): String {
        val forex = TradingStore.selectedForexKeys(prefs).mapNotNull { TradingStore.forexItem(it)?.label }
        val crypto = TradingStore.selectedCryptoIds(prefs).mapNotNull { TradingStore.cryptoItem(it)?.symbol }
        val forexText = if (forex.isEmpty()) "none" else forex.joinToString(", ")
        val cryptoText = if (crypto.isEmpty()) "none" else crypto.joinToString(", ")
        val minutes = TradingStore.refreshMinutes(prefs)
        return "Forex: $forexText\nCrypto: $cryptoText\nRefresh: every $minutes min"
    }

    fun show(activity: Activity, prefs: SharedPreferences, onSaved: () -> Unit) {
        val density = activity.resources.displayMetrics.density
        val root = LinearLayout(activity)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding((16 * density).toInt(), (12 * density).toInt(), (16 * density).toInt(), 0)

        val info = TextView(activity)
        info.text = "Choose up to 5 forex, gold, silver or oil rows and up to 5 crypto coins. They show on the Trading View page."
        info.textSize = 13f
        info.setTextColor(Color.parseColor("#8E8E93"))
        root.addView(info)

        // How often the forex and crypto rates are read again. They also update by themselves at this time.
        val refreshLabel = TextView(activity)
        refreshLabel.text = "Refresh rates every"
        refreshLabel.textSize = 13f
        refreshLabel.setTextColor(Color.parseColor("#8E8E93"))
        refreshLabel.setPadding(0, (8 * density).toInt(), 0, 0)
        root.addView(refreshLabel)

        val refreshGroup = RadioGroup(activity)
        refreshGroup.orientation = RadioGroup.HORIZONTAL
        val currentMinutes = TradingStore.refreshMinutes(prefs)
        for (minutes in listOf(1, 4, 10)) {
            val option = RadioButton(activity)
            option.id = View.generateViewId()
            option.text = "$minutes min"
            option.textSize = 13f
            option.setTextColor(Color.WHITE)
            option.tag = minutes
            refreshGroup.addView(option)
            if (minutes == currentMinutes) refreshGroup.check(option.id)
        }
        root.addView(refreshGroup)

        val search = EditText(activity)
        search.hint = "Search forex, gold, oil or crypto"
        search.setSingleLine(true)
        root.addView(search)

        val status = TextView(activity)
        status.textSize = 12f
        status.setTextColor(Color.parseColor("#64D2FF"))
        root.addView(status)

        val listBox = LinearLayout(activity)
        listBox.orientation = LinearLayout.VERTICAL
        val scroll = ScrollView(activity)
        scroll.addView(listBox)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (300 * density).toInt()))

        val forexChosen = LinkedHashSet<String>(TradingStore.selectedForexKeys(prefs))
        val cryptoChosen = LinkedHashSet<String>(TradingStore.selectedCryptoIds(prefs))

        fun updateStatus() {
            status.text = "Forex, gold, oil: " + forexChosen.size + "/" + TradingStore.MAX_PICKS +
                "   Crypto: " + cryptoChosen.size + "/" + TradingStore.MAX_PICKS
        }

        fun addGroup(title: String, options: List<Pair<String, String>>, chosen: MutableSet<String>) {
            if (options.isEmpty()) return
            val header = TextView(activity)
            header.text = title
            header.textSize = 11f
            header.setTextColor(Color.parseColor("#64D2FF"))
            header.setPadding(0, (10 * density).toInt(), 0, (4 * density).toInt())
            listBox.addView(header)
            for (option in options) {
                val key = option.first
                val box = CheckBox(activity)
                box.text = option.second
                box.textSize = 15f
                box.setTextColor(Color.WHITE)
                box.isChecked = chosen.contains(key)
                box.setOnCheckedChangeListener { buttonView, checked ->
                    if (checked) {
                        if (chosen.size >= TradingStore.MAX_PICKS) {
                            buttonView.isChecked = false
                            Toast.makeText(activity, "You can choose up to 5", Toast.LENGTH_SHORT).show()
                        } else {
                            chosen.add(key)
                        }
                    } else {
                        chosen.remove(key)
                    }
                    updateStatus()
                }
                listBox.addView(box)
            }
        }

        // Rebuilds both lists with only the rows that match the search text.
        fun render() {
            listBox.removeAllViews()
            val query = search.text.toString().trim().lowercase()
            val forexOptions = TradingStore.forexCatalog
                .filter { query.isEmpty() || it.label.lowercase().contains(query) }
                .map { Pair(it.key, it.label) }
            val cryptoOptions = TradingStore.cryptoCatalog
                .filter {
                    query.isEmpty() || it.name.lowercase().contains(query) || it.symbol.lowercase().contains(query)
                }
                .map { Pair(it.id, it.symbol + "  " + it.name) }
            addGroup("FOREX, GOLD, SILVER & OIL", forexOptions, forexChosen)
            addGroup("CRYPTO COINS", cryptoOptions, cryptoChosen)
            if (forexOptions.isEmpty() && cryptoOptions.isEmpty()) {
                val none = TextView(activity)
                none.text = "No match"
                none.textSize = 13f
                none.setTextColor(Color.parseColor("#8E8E93"))
                listBox.addView(none)
            }
        }

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                render()
            }

            override fun afterTextChanged(s: Editable?) {
            }
        })
        render()
        updateStatus()

        AlertDialog.Builder(activity)
            .setTitle("Trading View: choose rows & coins")
            .setView(root)
            .setPositiveButton("Save") { _, _ ->
                val checkedId = refreshGroup.checkedRadioButtonId
                val checked = (0 until refreshGroup.childCount)
                    .map { refreshGroup.getChildAt(it) }
                    .firstOrNull { it.id == checkedId }
                val chosenMinutes = (checked?.tag as? Int) ?: TradingStore.DEFAULT_REFRESH_MIN
                prefs.edit()
                    .putString(TradingStore.PREF_FOREX, forexChosen.joinToString(","))
                    .putString(TradingStore.PREF_CRYPTO, cryptoChosen.joinToString(","))
                    .putInt(TradingStore.PREF_REFRESH, chosenMinutes)
                    .apply()
                onSaved()
            }
            .setNegativeButton("Cancel", null)
            .create()
            .show()
    }
}
