package com.cyclone.mobile.policy

import com.cyclone.mobile.UiNodeSnapshot

/**
 * Driver 9.4: a search or address bar is a way to look something up. Its own arrow says "Submit" and its own cross "Clear",
 * and both were taken for sending a message and deleting something. Only the buttons of one bar, on a page that asks for
 * nothing else: with a second text box it is a form, and a form keeps asking the owner.
 */
object SearchBar {
    /** Not "address" or "url" alone: an e-mail address, a home address or the link of a profile is something a form asks for. */
    private val names = Regex("search|zoek|query|omnibox|(^|_)(url|address|location)_?(bar|box|view|field|edit|input)|^url$")
    private val asks = Regex("search|zoek")
    private val starts = setOf("submit", "go", "enter", "search", "ga", "zoek", "zoeken")
    private val clears = setOf("clear", "clear input", "clear text", "clear search", "clear query", "clear search query", "wissen", "invoer wissen", "tekst wissen")

    /** The app's own name for the box. What somebody typed in it says nothing: "can you find it?" is a message. */
    fun named(resourceId: String, hint: String = ""): Boolean =
        names.containsMatchIn(resourceId.lowercase().substringAfterLast('/').replace('-', '_')) || asks.containsMatchIn(hint.lowercase())

    /** An address that is not a place but a program to run in the page. */
    fun runsCode(text: String): Boolean = Regex("""^\s*(javascript|data|vbscript)\s*:.*""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).matches(text)

    /** The same, for something about to be typed: words after "javascript:" with a space are a sentence, not a program. */
    fun writesCode(text: String): Boolean = Regex("""^\s*javascript:\S.*\(.*""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).matches(text)

    /** Whether [control] only starts or empties the one search or address bar of its page. */
    fun owns(nodes: List<UiNodeSnapshot>, control: UiNodeSnapshot): Boolean {
        if (control.editable) return false
        val words = listOf(control.text, control.contentDescription).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (words.isEmpty() || words.any { it !in starts && it !in clears }) return false
        val box = nodes.filter { it.windowId == control.windowId && it.visibleToUser && it.editable }.singleOrNull() ?: return false
        if (box.password || !named(box.resourceId, box.hint)) return false
        if (runsCode(box.text) && words.any { it in starts }) return false // emptying it is always fine
        // Beside the box or right under it, not a button further down the page.
        val reach = (box.bounds.bottom - box.bounds.top).coerceAtLeast(120)
        return control.bounds.top < box.bounds.bottom + reach && control.bounds.bottom > box.bounds.top - reach
    }
}
