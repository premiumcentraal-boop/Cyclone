package com.cyclone.mobile.fastpath

import com.cyclone.mobile.UiNodeSnapshot
import org.json.JSONArray

/** Fresh IDs and fingerprints must describe the same execution surface at dispatch. */
object MutationGrounding {
    fun matches(requestedId: String, currentId: String?, observedFingerprint: String?, liveFingerprint: String?,
        expectedSession: String, expectedDisplay: Int, actualSession: String?, actualDisplay: Int?): Boolean =
        requestedId.isNotBlank() && requestedId == currentId &&
            expectedSession == actualSession && expectedDisplay == actualDisplay &&
            !observedFingerprint.isNullOrBlank() && observedFingerprint == liveFingerprint

    /**
     * A scroll may go on when only something on the page moved on, such as a running clock: it presses nothing, and its area is
     * looked up again on the live screen. The observation must still be the current one, of the same app and surface.
     */
    fun scrollMatches(requestedId: String, currentId: String?, observedPackage: String?, livePackage: String?,
        expectedSession: String, expectedDisplay: Int, actualSession: String?, actualDisplay: Int?): Boolean =
        requestedId.isNotBlank() && requestedId == currentId &&
            expectedSession == actualSession && expectedDisplay == actualDisplay &&
            !observedPackage.isNullOrBlank() && observedPackage == livePackage

    /**
     * A drawn line may go on when only words moved on, such as a clock or a score: every control must still be where it was
     * in the picture the line was drawn on. What lies under the line is judged on the live screen either way.
     */
    fun sameLayout(observed: JSONArray?, live: List<UiNodeSnapshot>): Boolean {
        observed ?: return false
        val then = (0 until observed.length()).mapNotNull { observed.optJSONObject(it) }
            .filter { it.optBoolean("visibleToUser") && (it.optBoolean("clickable") || it.optBoolean("scrollable") || it.optBoolean("editable")) }
            .map { node -> node.optString("class") + (node.optJSONObject("bounds")?.let { b ->
                listOf("left", "top", "right", "bottom").joinToString(",", "@") { b.optInt(it).toString() } } ?: "@?") }
        val now = live.filter { it.visibleToUser && (it.clickable || it.scrollable || it.editable) }
            .map { "${it.className}@${it.bounds.left},${it.bounds.top},${it.bounds.right},${it.bounds.bottom}" }
        return then == now
    }

    fun verifiedTransition(executed: Boolean, changed: Boolean?, expectationVerified: Boolean = false): Boolean =
        executed && (expectationVerified || changed == true)

    /**
     * Planner landings (open_app / launch_intent / home / wait) change the foreground
     * package. Requiring the pre-launch observation ID turns launcher churn into
     * STALE_OBSERVATION and skips the launch. UI tools still need a fresh target.
     */
    fun requiredFor(tool: String): Boolean =
        FastPathSurface.roleForPhoneTool(tool) == FastPathToolRole.UI
}
