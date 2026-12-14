package com.tenzo.notch

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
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
import java.util.concurrent.Executors

object WeatherDialog {

    private fun notifyNotchRefresh(activity: Activity, weatherLive: WeatherLive?, onUpdated: () -> Unit) {
        weatherLive?.refresh()
        try {
            activity.sendBroadcast(
                Intent("com.tenzo.notch.REFRESH_WEATHER").setPackage(activity.packageName)
            )
        } catch (_: Exception) {
        }
        onUpdated()
    }

    fun open(activity: Activity, weatherLive: WeatherLive?, onUpdated: () -> Unit = {}) {
        val prefs = activity.getSharedPreferences("tenzo_notch_prefs", Context.MODE_PRIVATE)
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
            setBackgroundColor(Color.parseColor("#111827"))
        }

        val enableSwitch = Switch(activity).apply {
            text = "Weather Mode"
            setTextColor(Color.WHITE)
            isChecked = WeatherStore.isEnabled(prefs)
            setOnCheckedChangeListener { _, checked ->
                WeatherStore.setEnabled(prefs, checked)
                notifyNotchRefresh(activity, weatherLive, onUpdated)
            }
        }
        root.addView(enableSwitch)

        val favCounterView = TextView(activity).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#64D2FF"))
            setPadding(0, dp(8), 0, dp(6))
        }

        val favListView = ListView(activity).apply {
            setBackgroundColor(Color.parseColor("#1E293B"))
            cacheColorHint = Color.parseColor("#1E293B")
            divider = ColorDrawable(Color.parseColor("#334155"))
            dividerHeight = dp(1)
        }

        fun refreshFavoritesSection() {
            val favs = WeatherStore.getFavorites(prefs)
            val activeId = WeatherStore.getActiveId(prefs)
            favCounterView.text = "Notch Favorites (${favs.size}/${WeatherStore.MAX_FAVORITES}) • Tap to set active / manage"

            val labels = if (favs.isEmpty()) {
                listOf("No cities/countries selected yet. Tap More Selection.")
            } else {
                favs.map { loc ->
                    val activeTag = if (loc.id.equals(activeId, ignoreCase = true)) " [Active]" else ""
                    "${loc.displayLabel()}$activeTag"
                }
            }

            favListView.adapter = object : ArrayAdapter<String>(
                activity,
                android.R.layout.simple_list_item_1,
                labels
            ) {
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                    val view = super.getView(position, convertView, parent) as TextView
                    val isActive = position in favs.indices &&
                        favs[position].id.equals(WeatherStore.getActiveId(prefs), ignoreCase = true)
                    view.setBackgroundColor(
                        if (isActive) Color.parseColor("#0F2942") else Color.parseColor("#1E293B")
                    )
                    view.setTextColor(if (favs.isEmpty()) Color.parseColor("#94A3B8") else Color.WHITE)
                    view.textSize = 13f
                    return view
                }
            }
        }
        refreshFavoritesSection()

        favListView.setOnItemClickListener { _, _, position, _ ->
            val favs = WeatherStore.getFavorites(prefs)
            if (position in favs.indices) {
                val chosen = favs[position]
                AlertDialog.Builder(activity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                    .setTitle(chosen.name)
                    .setMessage("Show ${chosen.displayLabel()} in Notch or unselect it from favorites?")
                    .setPositiveButton("Set Active") { _, _ ->
                        WeatherStore.setActiveId(prefs, chosen.id)
                        refreshFavoritesSection()
                        notifyNotchRefresh(activity, weatherLive, onUpdated)
                        Toast.makeText(activity, "Active: ${chosen.name}", Toast.LENGTH_SHORT).show()
                    }
                    .setNeutralButton("Unselect") { _, _ ->
                        WeatherStore.removeFavorite(prefs, chosen.id)
                        refreshFavoritesSection()
                        notifyNotchRefresh(activity, weatherLive, onUpdated)
                        Toast.makeText(activity, "Unselected ${chosen.name}", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }

        root.addView(favCounterView)
        root.addView(
            favListView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(190))
        )

        val moreSelectionBtn = Button(activity).apply {
            text = "More Selection (Add City / Country)"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#0A84FF"))
            setOnClickListener {
                openMoreSelectionDialog(activity, prefs, weatherLive) {
                    refreshFavoritesSection()
                    onUpdated()
                }
            }
        }
        root.addView(
            moreSelectionBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        )

        AlertDialog.Builder(activity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle("Weather")
            .setView(root)
            .setPositiveButton("Done") { _, _ ->
                notifyNotchRefresh(activity, weatherLive, onUpdated)
            }
            .show()
    }

    private fun openMoreSelectionDialog(
        activity: Activity,
        prefs: SharedPreferences,
        weatherLive: WeatherLive?,
        onChanged: () -> Unit
    ) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()
        val mainHandler = Handler(Looper.getMainLooper())
        val searchExecutor = Executors.newSingleThreadExecutor()

        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(10))
            setBackgroundColor(Color.parseColor("#111827"))
        }

        val statusTv = TextView(activity).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#64D2FF"))
            setPadding(0, 0, 0, dp(6))
        }

        val searchEdit = EditText(activity).apply {
            hint = "Search city or country..."
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1E293B"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            isSingleLine = true
        }
        box.addView(
            searchEdit,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        )
        box.addView(statusTv)

        var candidates: List<FavoriteWeatherLocation> = WeatherStore.QUICK_CATALOG

        val resultsList = ListView(activity).apply {
            choiceMode = ListView.CHOICE_MODE_MULTIPLE
            setBackgroundColor(Color.parseColor("#1E293B"))
            cacheColorHint = Color.parseColor("#1E293B")
            divider = ColorDrawable(Color.parseColor("#334155"))
            dividerHeight = dp(1)
        }

        fun updateStatusLabel() {
            val count = WeatherStore.getFavorites(prefs).size
            statusTv.text = "Selected: $count / ${WeatherStore.MAX_FAVORITES} (Tap item to select / unselect)"
        }
        updateStatusLabel()

        fun buildLabels(items: List<FavoriteWeatherLocation>): List<String> {
            return items.map { it.displayLabel() }
        }

        val adapter = object : ArrayAdapter<String>(
            activity,
            android.R.layout.simple_list_item_multiple_choice,
            buildLabels(candidates).toMutableList()
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getView(position, convertView, parent)
                val checkedView = view as? CheckedTextView ?: (view as? TextView)
                val checked = resultsList.isItemChecked(position)
                view.setBackgroundColor(
                    if (checked) Color.parseColor("#0F2942") else Color.parseColor("#1E293B")
                )
                checkedView?.setTextColor(Color.WHITE)
                checkedView?.textSize = 13f
                return view
            }
        }
        resultsList.adapter = adapter

        fun syncChecks() {
            val favs = WeatherStore.getFavorites(prefs)
            val favKeys = favs.map {
                "${it.name.lowercase(Locale.US)}|${it.country.lowercase(Locale.US)}"
            }.toSet()
            for (i in candidates.indices) {
                val item = candidates[i]
                val key = "${item.name.lowercase(Locale.US)}|${item.country.lowercase(Locale.US)}"
                val isFav = favKeys.contains(key) ||
                    favs.any { it.id.equals(item.id, ignoreCase = true) }
                resultsList.setItemChecked(i, isFav)
            }
            adapter.notifyDataSetChanged()
        }
        syncChecks()

        resultsList.setOnItemClickListener { _, _, position, _ ->
            if (position in candidates.indices) {
                val chosen = candidates[position]
                val (nowAdded, errMsg) = WeatherStore.toggleFavorite(prefs, chosen)
                if (errMsg != null) {
                    Toast.makeText(activity, errMsg, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(
                        activity,
                        if (nowAdded) "Added ${chosen.name}" else "Unselected ${chosen.name}",
                        Toast.LENGTH_SHORT
                    ).show()
                    notifyNotchRefresh(activity, weatherLive, onChanged)
                }
                updateStatusLabel()
                syncChecks()
            }
        }

        var pendingSearch: Runnable? = null
        searchEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString().orEmpty()
                pendingSearch?.let { mainHandler.removeCallbacks(it) }
                val task = Runnable {
                    searchExecutor.execute {
                        val found = WeatherStore.searchRemoteLocations(q)
                        mainHandler.post {
                            candidates = found
                            adapter.clear()
                            adapter.addAll(buildLabels(candidates))
                            syncChecks()
                        }
                    }
                }
                pendingSearch = task
                mainHandler.postDelayed(task, 220L)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        box.addView(
            resultsList,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(260))
        )

        AlertDialog.Builder(activity, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle("More Selection")
            .setView(box)
            .setPositiveButton("Done") { _, _ ->
                pendingSearch?.let { mainHandler.removeCallbacks(it) }
                searchExecutor.shutdownNow()
                notifyNotchRefresh(activity, weatherLive, onChanged)
            }
            .setOnDismissListener {
                pendingSearch?.let { mainHandler.removeCallbacks(it) }
                searchExecutor.shutdownNow()
            }
            .show()
    }
}
