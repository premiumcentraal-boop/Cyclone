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

    private val lookUp = Regex("^(search|zoek)")
    /** "Search messages" looks up; "Search or send a message" may send one. */
    private val talks = Regex("(\\b(or|and|of|en)\\b|[/,&|]).*(messag|bericht|chat|ask|vraag|comment|reactie|reply|post|send|stuur|tell|say|write|schrijf)")

    /** For a remembered way: Enter in this box can only look something up, as far as its own names say. */
    fun onlyLooksUp(resourceId: String, hint: String): Boolean = named(resourceId, hint) && !talks.containsMatchIn(hint.trim().lowercase())
    private val addressBar = Regex("(^|_)(url|address|location)_?bar$|omnibox")

    /**
     * Enter in this box only looks something up: the app or the page itself wrote "Search …" in it. A box in a web page has no
     * other name, so a search there asked the owner to approve a message nobody was sending. Not when it takes messages too,
     * and not beside another box to fill in, for then Enter sends a form. A browser's own address bar is no such box, and
     * neither is a box outside the search part the page itself marked off: a page of results has a second search box.
     */
    fun looksUp(nodes: List<UiNodeSnapshot>, box: UiNodeSnapshot): Boolean {
        val hint = box.hint.trim().lowercase()
        if (!box.editable || box.password || !lookUp.containsMatchIn(hint) || talks.containsMatchIn(hint)) return false
        val part = searchPart(nodes, box)
        return nodes.none { it.windowId == box.windowId && it.visibleToUser && it.editable && it.path != box.path && !isAddressBar(it) &&
            (part == null || it.path.startsWith("$part/")) }
    }

    /** The part of a page that holds [box] and that the page or the app marked as its search: Enter in it sends only that part. */
    private fun searchPart(nodes: List<UiNodeSnapshot>, box: UiNodeSnapshot): String? = nodes
        .filter { it.windowId == box.windowId && box.path.startsWith(it.path + "/") && it.className.substringAfterLast('.') == "SearchView" }
        .maxByOrNull { it.path.length }?.path

    private fun isAddressBar(node: UiNodeSnapshot) = addressBar.containsMatchIn(node.resourceId.lowercase().substringAfterLast('/'))

    /** An address that is not a place but a program to run in the page. */
    fun runsCode(text: String): Boolean = Regex("""^\s*(javascript|data|vbscript)\s*:.*""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).matches(text)

    /** The same, for something about to be typed: words after "javascript:" with a space are a sentence, not a program. */
    fun writesCode(text: String): Boolean = Regex("""^\s*javascript:\S.*\(.*""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).matches(text)

    /** Whether [control] only starts or empties the one search or address bar of its page. */
    fun owns(nodes: List<UiNodeSnapshot>, control: UiNodeSnapshot): Boolean {
        if (control.editable) return false
        val words = listOf(control.text, control.contentDescription).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (words.isEmpty() || words.any { it !in starts && it !in clears }) return false
        val boxes = nodes.filter { it.windowId == control.windowId && it.visibleToUser && it.editable }
        // A page's own search box stands under the browser's address bar.
        val box = boxes.singleOrNull() ?: boxes.filterNot(::isAddressBar).singleOrNull() ?: return false
        if (box.password || !named(box.resourceId, box.hint)) return false
        if (runsCode(box.text) && words.any { it in starts }) return false // emptying it is always fine
        // Beside the box or right under it, not a button further down the page.
        val reach = (box.bounds.bottom - box.bounds.top).coerceAtLeast(120)
        return control.bounds.top < box.bounds.bottom + reach && control.bounds.bottom > box.bounds.top - reach
    }
}
