package com.cyclone.mobile.gesture

import android.content.Context
import org.json.JSONObject

/**
 * What Cyclone's hand knows about the lists it scrolled: a few numbers for each app and kind of list, on this phone only.
 * Never a page, an address or a word that was on it.
 */
object ScrollFeelBook {
    private const val PREFS = "cyclone_scroll_feel"
    private const val MOST = 200
    private val pages = object : LinkedHashMap<String, ScrollFeel>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ScrollFeel>): Boolean = size > MOST
    }
    private var store: android.content.SharedPreferences? = null

    /** The app and the kind of list. An app has many lists that answer alike, so a new one starts from the app's last. */
    fun key(packageName: String?, resourceId: String, className: String): String =
        listOf(packageName.orEmpty(), resourceId.substringAfterLast('/').ifBlank { className.substringAfterLast('.') }).joinToString("|")

    @Synchronized fun of(context: Context?, key: String): ScrollFeel {
        load(context)
        pages[key]?.let { return it }
        val app = key.substringBefore('|') + "|"
        // Another list of the same app says how it rolls, not how sure that is, and never that it turns pages.
        return pages.entries.lastOrNull { it.key.startsWith(app) }?.value?.let { it.copy(known = minOf(it.known, 1), doubt = maxOf(it.doubt, 0.2f), whole = 0) } ?: ScrollFeel()
    }

    @Synchronized fun keep(key: String, feel: ScrollFeel) {
        pages[key] = feel
        runCatching {
            val all = JSONObject()
            pages.entries.toList().forEach { (k, v) -> all.put(k, v.toJson()) }
            store?.edit()?.putString("lists", all.toString())?.apply()
        }
    }

    /** Read, corrected and kept in one go, so that two scrolls that end together both count. */
    @Synchronized fun change(key: String, what: (ScrollFeel) -> ScrollFeel): ScrollFeel = what(of(null, key)).also { keep(key, it) }

    private fun load(context: Context?) {
        if (store != null || context == null) return
        val kept = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        store = kept
        runCatching {
            val all = JSONObject(kept.getString("lists", null) ?: return)
            all.keys().forEach { k -> if (k !in pages) all.optJSONObject(k)?.let { pages[k] = ScrollFeel.fromJson(it) } }
        }
    }

    @Synchronized internal fun forget() { pages.clear(); store = null }
}
