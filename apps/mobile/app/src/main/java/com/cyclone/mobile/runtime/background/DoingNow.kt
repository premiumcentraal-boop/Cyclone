package com.cyclone.mobile.runtime.background

import org.json.JSONObject

/**
 * What Cyclone is doing right now, in a few plain words for the card. Made from the kind of action only: never from what the
 * model wrote, what is typed, or what a page shows, because the card stays on top of whatever is on the screen.
 */
object DoingNow {
    private val appName = Regex("[\\p{L}][\\p{L} .'-]{0,28}")

    fun line(tool: String, arguments: String): String? = when (tool) {
        "open_app" -> runCatching { JSONObject(arguments).optString("app") }.getOrDefault("").trim()
            .takeIf { it.matches(appName) && '.' !in it }?.let { "Opening $it" } ?: "Opening the app"
        "open_link", "open_url" -> "Opening the page"
        "open_settings", "settings_open" -> "Opening the settings"
        "tap", "tap_point", "double_tap" -> "Tapping"
        "tap_sequence" -> "Tapping, one after another"
        "long_press" -> "Pressing and holding"
        "type_text" -> "Typing"
        "press_enter" -> "Going on after typing"
        "swipe" -> "Swiping"
        "scroll" -> "Scrolling"
        "drag" -> "Dragging"
        "draw" -> "Drawing"
        "zoom" -> "Zooming"
        "back" -> "Going back"
        "home" -> "Going to the home screen"
        "wait" -> "Waiting for the page"
        "go_to" -> "Finding the way in the app"
        "screen_look", "screen_read" -> "Looking at the screen"
        "screen_find" -> "Looking for the right spot"
        "task_finish" -> "Checking the result"
        else -> null // notes and plans are not something you see happening: the last line stays
    }
}
