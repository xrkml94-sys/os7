package com.originos.launcher

import android.content.Intent
import android.content.SharedPreferences
import android.graphics.drawable.Drawable
import org.json.JSONArray
import org.json.JSONObject

data class AppItem(val label: String, val pkg: String, val intent: Intent, val icon: Drawable)

sealed class Entry {
    data class App(val pkg: String) : Entry()
    data class Folder(var name: String, val pkgs: MutableList<String>) : Entry()
    data class Widget(val id: Int) : Entry()
}

class HomeStore(private val prefs: SharedPreferences) {
    val pages = mutableListOf<MutableList<Entry>>()
    val dock = mutableListOf<String>()

    val isFresh: Boolean get() = prefs.getString(KEY, null) == null

    fun load() {
        pages.clear()
        dock.clear()
        val raw = prefs.getString(KEY, null)
        if (raw != null) {
            try {
                val o = JSONObject(raw)
                val pa = o.getJSONArray("pages")
                for (i in 0 until pa.length()) {
                    val page = mutableListOf<Entry>()
                    val ea = pa.getJSONArray(i)
                    for (j in 0 until ea.length()) {
                        val e = ea.getJSONObject(j)
                        when (e.getString("t")) {
                            "app" -> page.add(Entry.App(e.getString("p")))
                            "folder" -> {
                                val l = mutableListOf<String>()
                                val a = e.getJSONArray("a")
                                for (k in 0 until a.length()) l.add(a.getString(k))
                                page.add(Entry.Folder(e.getString("n"), l))
                            }
                            "widget" -> page.add(Entry.Widget(e.getInt("id")))
                        }
                    }
                    pages.add(page)
                }
                val d = o.getJSONArray("dock")
                for (i in 0 until d.length()) dock.add(d.getString(i))
            } catch (e: Exception) {
                pages.clear()
                dock.clear()
            }
        }
        if (pages.isEmpty()) pages.add(mutableListOf())
    }

    fun save() {
        val o = JSONObject()
        val pa = JSONArray()
        for (page in pages) {
            val ea = JSONArray()
            for (e in page) {
                val j = JSONObject()
                when (e) {
                    is Entry.App -> j.put("t", "app").put("p", e.pkg)
                    is Entry.Folder -> j.put("t", "folder").put("n", e.name).put("a", JSONArray(e.pkgs))
                    is Entry.Widget -> j.put("t", "widget").put("id", e.id)
                }
                ea.put(j)
            }
            pa.put(ea)
        }
        o.put("pages", pa)
        o.put("dock", JSONArray(dock))
        prefs.edit().putString(KEY, o.toString()).apply()
    }

    fun prune(valid: Set<String>) {
        for (page in pages) {
            page.removeAll { it is Entry.App && it.pkg !in valid }
            for (e in page) if (e is Entry.Folder) e.pkgs.retainAll(valid)
            page.removeAll { it is Entry.Folder && it.pkgs.isEmpty() }
        }
        dock.retainAll(valid)
        if (pages.isEmpty()) pages.add(mutableListOf())
    }

    fun isOnHome(pkg: String): Boolean = pages.any { page ->
        page.any { (it is Entry.App && it.pkg == pkg) || (it is Entry.Folder && pkg in it.pkgs) }
    }

    companion object { const val KEY = "home_v2" }
}
