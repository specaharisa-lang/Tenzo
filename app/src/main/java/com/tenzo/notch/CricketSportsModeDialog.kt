package com.tenzo.notch

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckedTextView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

object CricketSportsModeDialog {

    fun open(activity: Activity, cricketLive: CricketLive?, onUpdated: () -> Unit = {}) {
        val prefs = activity.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(10))
            setBackgroundColor(Color.parseColor("#111827"))
        }

        val enableSwitch = Switch(activity).apply {
            text = "Cricket Sports Mode Active"
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean(CricketStore.PREF_ENABLED, true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(CricketStore.PREF_ENABLED, checked).apply()
                cricketLive?.refresh()
                onUpdated()
            }
        }
        root.addView(enableSwitch)

        val selectedSummary = TextView(activity).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#64D2FF"))
            setPadding(0, dp(6), 0, dp(6))
        }

        fun refreshSummaryText() {
            val selected = CricketStore.followed(prefs)
            selectedSummary.text = if (selected.isEmpty()) {
                "Selected Teams: None (Select teams to show in Notch)"
            } else {
                "Selected (${selected.size}): " + selected.joinToString(", ") { it.name }
            }
        }
        refreshSummaryText()
        root.addView(selectedSummary)

        val searchInput = EditText(activity).apply {
            hint = "Search team, club, IPL, PSL, ICC, T20..."
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1E293B"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isSingleLine = true
        }
        root.addView(
            searchInput,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        )

        var filteredList: List<CricketTeamCatalogItem> = CricketStore.TEAM_CATALOG

        val listView = ListView(activity).apply {
            choiceMode = ListView.CHOICE_MODE_MULTIPLE
            setBackgroundColor(Color.parseColor("#1E293B"))
            cacheColorHint = Color.parseColor("#1E293B")
            divider = ColorDrawable(Color.parseColor("#334155"))
            dividerHeight = dp(1)
        }

        fun buildRowLabels(items: List<CricketTeamCatalogItem>): List<String> {
            return items.map { item ->
                "${item.name} (${item.abbr}) • ${item.category}"
            }
        }

        val adapter = object : ArrayAdapter<String>(
            activity,
            android.R.layout.simple_list_item_multiple_choice,
            buildRowLabels(filteredList).toMutableList()
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getView(position, convertView, parent)
                val checkedView = view as? CheckedTextView ?: (view as? TextView)
                val isChecked = listView.isItemChecked(position)
                view.setBackgroundColor(
                    if (isChecked) Color.parseColor("#0F2942") else Color.parseColor("#1E293B")
                )
                checkedView?.setTextColor(Color.WHITE)
                checkedView?.textSize = 13f
                return view
            }
        }
        listView.adapter = adapter

        fun syncCheckedStates() {
            val followedSet = CricketStore.followed(prefs).map { it.id.lowercase(Locale.US) }.toSet()
            for (i in filteredList.indices) {
                listView.setItemChecked(i, followedSet.contains(filteredList[i].id.lowercase(Locale.US)))
            }
            adapter.notifyDataSetChanged()
        }
        syncCheckedStates()

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position in filteredList.indices) {
                val chosen = filteredList[position]
                val added = CricketStore.toggleTeam(prefs, chosen)
                refreshSummaryText()
                syncCheckedStates()
                cricketLive?.refresh()
                onUpdated()
                Toast.makeText(
                    activity,
                    if (added) "Added ${chosen.name}" else "Removed ${chosen.name}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filteredList = CricketStore.searchCatalog(s?.toString().orEmpty())
                adapter.clear()
                adapter.addAll(buildRowLabels(filteredList))
                syncCheckedStates()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        root.addView(
            listView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(260))
        )

        val connectMatchBtn = Button(activity).apply {
            text = "Connect Active Match"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#0A84FF"))
            setOnClickListener {
                val available = cricketLive?.getAvailableMatches() ?: CricketStore.lastMatches
                if (available.isEmpty()) {
                    Toast.makeText(activity, "No match found yet. Check the team choice first.", Toast.LENGTH_SHORT).show()
                } else {
                    val labels = available.map { m ->
                        val tag = if (m.isLive) "LIVE" else if (m.startMs > 0L) java.text.SimpleDateFormat("EEE d MMM • h:mm a", java.util.Locale.US).format(java.util.Date(m.startMs)) else m.statusText
                        "${m.teamA.name} vs ${m.teamB.name} ($tag)"
                    }.toTypedArray()
                    AlertDialog.Builder(activity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                        .setTitle("Select Match")
                        .setItems(labels) { _, which ->
                            val picked = available[which]
                            CricketStore.setSelectedMatchId(prefs, picked.id)
                            cricketLive?.selectMatchById(picked.id)
                            Toast.makeText(activity, "Connected: ${picked.title}", Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton("Close", null)
                        .show()
                }
            }
        }
        root.addView(
            connectMatchBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        )

        AlertDialog.Builder(activity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle("Cricket Sports Mode")
            .setView(root)
            .setPositiveButton("Done") { _, _ ->
                cricketLive?.refresh()
                onUpdated()
            }
            .show()
    }
}
