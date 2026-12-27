package com.cyclone.mobile.mind

import android.content.Context
import android.content.Intent

/**
 * 5.5: which apps Android itself says were installed or updated since the run began. A store page shows "Installed" and "Open"
 * for an app that has been there for years, and the final check once took that for an install the owner had forbidden.
 * Android keeps both times for every app; only apps with an icon on the home screen are looked at, and nothing is kept.
 */
object NewApps {
    data class App(val label: String, val installedAt: Long, val updatedAt: Long)

    /** For the final check. Zero is said too: that is what settles "install nothing". */
    fun line(apps: List<App>, since: Long): String {
        val changed = apps.filter { it.installedAt >= since || it.updatedAt >= since }.sortedBy { maxOf(it.installedAt, it.updatedAt) }
        return "The phone's own count of apps installed or updated since the task began: " + if (changed.isEmpty()) "0"
        else "${changed.size} (" + changed.takeLast(NAMED).joinToString("; ") { (if (it.installedAt >= since) "installed: " else "updated: ") + it.label.take(24) } +
            (if (changed.size > NAMED) "; and ${changed.size - NAMED} before" else "") + "; a store also updates apps by itself)"
    }

    /** Null when Android gives no answer: then there is no count, and never a zero. */
    fun read(context: Context): List<App>? = runCatching {
        val packages = context.packageManager
        packages.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .distinctBy { it.activityInfo.packageName }
            .mapNotNull { found -> runCatching { packages.getPackageInfo(found.activityInfo.packageName, 0) }.getOrNull()?.let {
                App(found.loadLabel(packages).toString(), it.firstInstallTime, it.lastUpdateTime) } }
            .takeIf { it.isNotEmpty() }
    }.getOrNull()

    private const val NAMED = 3
}
