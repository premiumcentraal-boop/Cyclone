package com.cyclone.mobile.ui.overlay

/**
 * Plan 27: the apps a task has worked in, in the order it last visited them, so the card can show them: the header's
 * stack shows the last three, the expanded strip all of them. Only the display remembers this (never stored); the
 * last [LIMIT] distinct apps, the current one last (a revisited app moves to the end).
 */
object TaskAppTrail {
    const val LIMIT = 12
    private val trails = LinkedHashMap<String, List<String>>()
    /** Tasks that say themselves where they work; nothing else adds to their trail. */
    private val told = mutableSetOf<String>()
    private val _changes = kotlinx.coroutines.flow.MutableStateFlow(0)
    /** Goes up with every change of a trail, for a card that is already on the screen. */
    val changes: kotlinx.coroutines.flow.StateFlow<Int> = _changes

    internal fun recent(old:List<String>,pkg:String,limit:Int)=(old.filter{it!=pkg}+pkg).takeLast(limit)

    /**
     * The task looked at this app itself. Guessed from the app in front, a finished answer about the clock carried the
     * browser's icon: opening an app does not always tell in time, and later the owner opens something else.
     */
    @Synchronized
    fun worked(taskId: String, packageName: String?): List<String> {
        told -= taskId
        val next = record(taskId, packageName)
        if (next.isNotEmpty()) told += taskId
        told.retainAll(trails.keys)
        return next
    }

    @Synchronized
    fun record(taskId: String, packageName: String?): List<String> {
        val current = trails[taskId].orEmpty()
        if (taskId in told) return current
        if (packageName.isNullOrBlank() || packageName == "com.cyclone.mobile") return current
        val next = recent(current,packageName,LIMIT)
        trails[taskId] = next
        if (next != current) _changes.value++
        while (trails.size > 8) trails.remove(trails.keys.first())
        return next
    }

    @Synchronized
    fun of(taskId: String): List<String> = trails[taskId].orEmpty()
}
