package com.cyclone.mobile

/**
 * A question of Android itself in front of the app, almost always "Allow … to …?". Android keeps such a window from every app: its
 * words can't be read as text, a press sent by an app does nothing, and that is as it should be, because only the owner may say yes.
 * What Android does tell is that the window is there, where, and its title, which is the question. Without this Cyclone saw an empty
 * screen, waited ten seconds for it to fill and then pressed three times next to nothing.
 */
object AndroidAsks {
    data class Question(val windowId: Int, val title: String, val bounds: UiBounds,
        /** The app that was last read before the question came. */
        val behind: String = "")

    /**
     * The one app window in use, when nothing in it can be read ([unreadable]) and it has a title and is smaller than the screen. An app
     * that is only slow to start is unreadable for a moment too, but it fills the screen.
     */
    fun find(windows: List<UiWindowSnapshot>, unreadable: Boolean, width: Int, height: Int): Question? {
        if (!unreadable) return null
        val front = windows.singleOrNull { it.type == 1 && it.active && it.focused } ?: return null
        val area = (front.bounds.right - front.bounds.left).toLong() * (front.bounds.bottom - front.bounds.top)
        if (front.title.isBlank() || area <= 0 || area * 10 >= width.toLong() * height * 9) return null
        return Question(front.id, front.title.replace(Regex("\\s+"), " ").trim().take(160), front.bounds)
    }

    private var candidate = 0
    private var since = 0L
    private var lastApp = ""

    /**
     * One look says too little: the window of any app can be unreadable for a moment while it opens. Only one that is still
     * unreadable [STAYS_MS] later is Android's. [app] is the app this look could read.
     */
    @Synchronized fun look(found: Question?, app: String?, now: Long): Question? {
        if (!app.isNullOrBlank()) lastApp = app
        if (found == null) { candidate = 0; shown = null; return null }
        if (candidate != found.windowId) { candidate = found.windowId; since = now }
        return (if (now - since >= STAYS_MS) found.copy(behind = lastApp) else null).also { shown = it }
    }

    const val STAYS_MS = 500L

    /**
     * Whether the owner is done with [question] once its window is gone: the app it was about is in front again ([front], null
     * while the window in use can't be read). Another question or a picker that came in its place is still the owner's.
     */
    fun answered(question: Question, front: String?, label: String?): Boolean = !front.isNullOrBlank() && (front == question.behind ||
        !label.isNullOrBlank() && label.length > 1 && Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(label) + "(?![\\p{L}\\p{N}])").containsMatchIn(question.title))

    /** What the model is told instead of an empty screen. */
    fun words(title: String): String = "Android itself is asking something in front of the app: \"$title\". Android lets no app read or press " +
        "such a question, so tapping does nothing here, and only the owner may say yes. If the task can do without it, press back: that " +
        "closes it without a yes (open the app again if it closed too). If the task needs a yes, use owner_takeover and name the question."

    /** What still works while the question stands there. */
    fun mayGoOn(tool: String): Boolean = tool in setOf("phone.back", "phone.home", "phone.open_app", "phone.launch_intent", "phone.open_settings")

    /** The question that was in front at the last look, so that Cyclone's card can make room for its buttons. */
    @Volatile var shown: Question? = null
}
