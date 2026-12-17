package com.tenzo.notch

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

object SportsPicker {
    private val catalogLeagues = listOf(
        // International football
        "fifa.world", "fifa.worldq.uefa", "fifa.worldq.conmebol", "fifa.worldq.afc", "fifa.worldq.caf",
        "fifa.worldq.concacaf", "fifa.worldq.ofc", "fifa.friendly", "fifa.cwc", "fifa.intercontinental_cup",
        "uefa.nations", "uefa.euro", "conmebol.america", "concacaf.gold", "afc.asian.cup", "caf.nations",
        // Europe: club leagues and cups
        "eng.1", "eng.2", "eng.fa", "eng.league_cup", "esp.1", "esp.2", "esp.copa_del_rey",
        "ita.1", "ita.2", "ita.coppa_italia", "ger.1", "ger.2", "ger.dfb_pokal", "fra.1", "fra.2",
        "fra.coupe_de_france", "ned.1", "por.1", "bel.1", "tur.1", "sco.1",
        "uefa.champions", "uefa.europa", "uefa.europa.conf", "uefa.super_cup",
        // Americas
        "usa.1", "mex.1", "bra.1", "arg.1", "col.1",
        "conmebol.libertadores", "conmebol.sudamericana", "concacaf.champions",
        // Asia, Africa and Oceania
        "ksa.1", "uae.1", "qat.1", "jpn.1", "kor.1", "chn.1", "aus.1",
        "afc.champions", "caf.champions"
    )
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun summaryText(prefs: SharedPreferences): String {
        return SportsStore.summary(prefs)
    }

    fun show(activity: Activity, prefs: SharedPreferences, onSaved: () -> Unit) {
        val density = activity.resources.displayMetrics.density
        val root = LinearLayout(activity)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding((16 * density).toInt(), (12 * density).toInt(), (16 * density).toInt(), 0)

        val info = TextView(activity)
        info.text = "Choose clubs or nations. The notch will show only the matches of the chosen teams."
        info.textSize = 13f
        info.setTextColor(Color.parseColor("#8E8E93"))
        root.addView(info)

        val search = EditText(activity)
        search.hint = "Search club or nation"
        search.setSingleLine(true)
        root.addView(search)

        val status = TextView(activity)
        status.textSize = 12f
        status.setTextColor(Color.parseColor("#8E8E93"))
        root.addView(status)

        val listBox = LinearLayout(activity)
        listBox.orientation = LinearLayout.VERTICAL
        val scroll = ScrollView(activity)
        scroll.addView(listBox)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (340 * density).toInt()))

        val selected = LinkedHashMap<String, FollowedTeam>()
        for (t in SportsStore.followed(prefs)) selected[t.id] = t
        var catalog: List<FollowedTeam> = SportsStore.fromJson(prefs.getString(SportsStore.PREF_CATALOG, ""))

        fun render() {
            listBox.removeAllViews()
            val q = search.text.toString().trim().lowercase(Locale.ENGLISH)
            val filtered = catalog.filter {
                q.isEmpty() || it.name.lowercase(Locale.ENGLISH).contains(q) || it.abbr.lowercase(Locale.ENGLISH).contains(q)
            }
            val ordered = filtered.sortedByDescending { selected.containsKey(it.id) }
            val shown = ordered.take(if (q.isEmpty()) 60 else 150)
            for (t in shown) {
                val box = CheckBox(activity)
                box.text = t.name + " (" + t.abbr + ")"
                box.textSize = 15f
                box.setTextColor(Color.WHITE)
                box.isChecked = selected.containsKey(t.id)
                box.setOnCheckedChangeListener { _, checked ->
                    if (checked) {
                        selected[t.id] = t
                    } else {
                        selected.remove(t.id)
                    }
                    status.text = "Selected: " + selected.size
                }
                listBox.addView(box)
            }
            if (catalog.isEmpty()) {
                status.text = "Loading teams..."
            } else if (shown.isEmpty()) {
                status.text = "No team found"
            } else {
                status.text = "Selected: " + selected.size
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

        val dialog = AlertDialog.Builder(activity)
            .setTitle("Sports: choose club / nation")
            .setView(root)
            .setPositiveButton("Save") { _, _ ->
                val chosen = selected.values.toList()
                prefs.edit().putString(SportsStore.PREF_FOLLOWED, SportsStore.toJson(chosen)).apply()
                onSaved()
            }
            .setNegativeButton("Cancel", null)
            .create()
        dialog.show()
        render()

        executor.execute {
            val fresh = fetchCatalog()
            mainHandler.post {
                if (fresh.isNotEmpty()) {
                    catalog = fresh
                    prefs.edit().putString(SportsStore.PREF_CATALOG, SportsStore.toJson(fresh)).apply()
                    render()
                } else if (catalog.isEmpty()) {
                    status.text = "Could not load teams. Check internet."
                }
            }
        }
    }

    // Reads the team list of every league in catalogLeagues. A team that plays in several leagues keeps all of them.
    private fun fetchCatalog(): List<FollowedTeam> {
        val byId = LinkedHashMap<String, FollowedTeam>()
        for (league in catalogLeagues) {
            try {
                val conn = URL("https://site.api.espn.com/apis/site/v2/sports/soccer/" + league + "/teams")
                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 7000
                conn.readTimeout = 7000
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android) TenzoNotch")
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                val root = JSONObject(body)
                val teams = root.optJSONArray("sports")?.optJSONObject(0)
                    ?.optJSONArray("leagues")?.optJSONObject(0)
                    ?.optJSONArray("teams")
                    ?: root.optJSONArray("teams")
                    ?: continue
                for (i in 0 until teams.length()) {
                    val item = teams.optJSONObject(i) ?: continue
                    val t = item.optJSONObject("team") ?: item
                    val id = t.optString("id", "")
                    if (id.isEmpty()) continue
                    var logo = t.optString("logo", "")
                    if (logo.isEmpty()) {
                        logo = t.optJSONArray("logos")?.optJSONObject(0)?.optString("href", "") ?: ""
                    }
                    val abbr = t.optString("abbreviation", "").uppercase(Locale.ENGLISH)
                    val name = t.optString("displayName", "")
                    val leagues = ArrayList<String>()
                    byId[id]?.let { leagues.addAll(it.leagues) }
                    if (!leagues.contains(league)) leagues.add(league)
                    byId[id] = FollowedTeam(id, name, abbr, logo, leagues)
                }
            } catch (ignored: Exception) {
            }
        }
        return byId.values.sortedBy { it.name }
    }
}
