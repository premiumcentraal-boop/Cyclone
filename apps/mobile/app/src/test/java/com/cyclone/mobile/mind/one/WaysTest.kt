package com.cyclone.mobile.mind.one

import com.cyclone.mobile.agent.contract.AgentElementCandidate
import com.cyclone.mobile.agent.contract.AgentPageCard
import com.cyclone.mobile.mind.MindRefBook
import com.cyclone.mobile.mind.MindToolCall
import com.cyclone.mobile.mind.modes.InstantGrammar
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Known ways, round 1: what is written down of a good run, and above all what is not. */
class WaysTest {
    private data class B(val name: String, val role: String = "button", val id: String = "", val editable: Boolean = false, val password: Boolean = false,
                         val focused: Boolean = false, val list: Boolean = false, val path: String = "", val box: List<Int>? = null)

    private var made = 0
    private fun page(app: String, vararg parts: B): AgentPageCard {
        val obs = "o${++made}"
        return AgentPageCard(obs, made.toLong(), true, 1, app, null, "page$made", "s", "c$made", "f", JSONObject(), JSONObject(), JSONObject(),
            parts.mapIndexed { i, b -> AgentElementCandidate("$obs:$i", obs, b.name, "", b.role, "semantic_supplement", 1.0, JSONObject()
                .put("resourceId", if (b.id.isEmpty()) "" else "$app:id/${b.id}").put("editable", b.editable).put("password", b.password)
                .put("focused", b.focused).put("scrollable", b.list).put("rawPath", b.path)
                .also { e -> b.box?.let { e.put("bounds", JSONObject().put("left", it[0]).put("top", it[1]).put("right", it[2]).put("bottom", it[3])) } }) }, JSONArray())
    }

    private val labels = mapOf("home" to "Launcher", "vid" to "Videos", "web" to "Browser", "chat" to "Chat", "bank" to "My Bank", "set" to "Settings")

    /** Plays a run: each step names the button and the page that came after it. */
    private inner class Run(val request: String, start: AgentPageCard) {
        private val book = MindRefBook()
        private var card = start.also { book.bind(it) }
        private val said = " ${InstantGrammar.normalize(request)} "
        val recorder = WayRecorder({ card }, { book.all() }, { labels[it] ?: it }) { w ->
            InstantGrammar.normalize(w).let { it.isNotEmpty() && said.split(" $it ").size == 2 }
        }
        fun does(tool: String, then: AgentPageCard = card, ok: Boolean = true, asked: Boolean = false, brief: String = tool, vararg args: Pair<String, Any>): Run {
            recorder.beginTurn()
            card = then; book.bind(then)
            recorder.moved(MindToolCall("c", tool, JSONObject(args.toMap()).toString()), brief, ok, asked)
            return this
        }
        fun ref(name: String) = book.all().first { it.label == name }.ref
        fun opens(app: AgentPageCard) = does("open_app", app, brief = "Opened ${labels[app.packageName]}. The screen changed.", args = arrayOf("app" to "x"))
        fun taps(name: String, then: AgentPageCard = card, ok: Boolean = true, asked: Boolean = false) = does("tap", then, ok, asked, args = arrayOf("ref" to ref(name)))
        fun types(text: String, box: String, then: AgentPageCard = card, enter: Boolean = false, ok: Boolean = true) =
            does("type_text", then, ok, args = arrayOf("ref" to ref(box), "text" to text, "press_enter" to enter))
        fun way() = recorder.way()
    }

    private val home = page("home", B("Videos"), B("Browser"), B("Phone"), B("Camera"))
    private fun start(vararg more: B) = page("vid", B("Search", id = "menu_search"), B("Library", id = "tab_library"), B("Home", id = "tab_home"), B("Create", id = "tab_create"), *more)
    private fun search(vararg more: B) = page("vid", B("Search Videos", "edit_text", "search_edit_text", editable = true, focused = true), B("Voice", id = "voice"), B("Navigate up", id = "up"), *more)
    private fun results(vararg rows: String) = page("vid", B("Search Videos", "edit_text", "search_edit_text", editable = true), B("Filters", id = "filters"),
        B("Navigate up", id = "up"), B("Results", "list", "results", list = true, path = "/0/3"), *rows.mapIndexed { i, r -> B(r, path = "/0/3/$i") }.toTypedArray())

    private fun searched(what: String, enter: Boolean = false) = Run("Search Videos for $what", home).opens(start()).taps("Search", search())
        .let { if (enter) it.types(what, "Search Videos", results("Nine lives", "Best of 2025"), enter = true)
            else it.types(what, "Search Videos").does("press_enter", results("Nine lives", "Best of 2025"), args = arrayOf("ref" to it.ref("Search Videos"))) }

    // ---- a good run -------------------------------------------------------------------------------------------------

    @Test fun `a search becomes a way with a blank`() {
        for (enter in listOf(false, true)) {
            val way = searched("cat videos", enter).way()!!
            assertEquals(listOf(WayDo.OPEN_APP, WayDo.TAP, WayDo.TYPE, WayDo.ENTER), way.steps.map { it.act })
            assertEquals(listOf(false, false, true, false), way.steps.map { it.blank })
            assertEquals("cat videos", way.words)
            assertEquals("the end", way.end)
            assertEquals("menu_search", way.steps[1].id)
            assertTrue("the last page is the page with the results", way.steps.last().to.fits(seen(results("Something else"))))
        }
    }

    private fun bound(card: AgentPageCard) = MindRefBook().bind(card)

    @Test fun `nothing that was typed asked or shown is in the file`() {
        val way = searched("cedar trail").does("scroll", brief = "Scrolled down").way()!!
        val file = way.json().toString().lowercase()
        for (word in listOf("cedar", "trail", "nine lives", "best of", "for ")) assertFalse(word, file.contains(word))
    }

    @Test fun `what is written is read back the same and a damaged file is refused`() {
        val way = searched("cat videos").way()!!
        val back = Way.of(JSONObject(way.json().toString()))!!
        assertEquals(way.copy(words = null), back)
        fun broken(change: (JSONObject) -> Unit) = Way.of(JSONObject(way.json().toString()).also { change(it.getJSONArray("steps").getJSONObject(1)) })
        assertNull(broken { it.put("do", "SWIPE") })
        assertNull(broken { it.put("name", "menu") })
        assertNull(broken { it.put("id", "btn_send") })
        assertNull(broken { it.put("to", JSONObject()) })
        assertNull(broken { it.put("detail", "x") })
        assertNull(broken { it.put("name", 0).put("id", "") })
        assertNull(Way.of(JSONObject()))
        assertNull(Way.of(null))
    }

    @Test fun `the icon on the Home screen is written down as opening the app`() {
        val way = Run("Open Videos and go to my library", home).taps("Videos", start()).taps("Library", page("vid", B("History", id = "history"), B("Lists", id = "lists"), B("Likes", id = "likes"))).way()!!
        assertEquals(listOf(WayDo.OPEN_APP, WayDo.TAP), way.steps.map { it.act })
        assertEquals(0, way.steps[0].name)
        assertNull(way.words)
        assertFalse(way.hasBlank)
    }

    @Test fun `a number in a name is no part of the name`() {
        val tabs = page("web", B("See 39 tabs", id = "tab_switcher"), B("More", id = "more"), B("Address", "edit_text", "url_bar", editable = true))
        val grid = page("web", B("New tab", id = "new_tab"), B("Close all", id = "close_all"), B("Incognito", id = "incognito"))
        val way = Run("Look something up", home).opens(tabs).taps("See 39 tabs", grid).way()!!
        assertEquals(WayNames.sign("See 7 tabs"), way.steps[1].name)
        assertFalse(way.steps[1].name == WayNames.sign("See tabs"))
    }

    @Test fun `a person's name on a button is not in the file`() {
        val chats = page("chat", B("New chat", id = "new"), B("Archived", id = "archived"), B("Settings", id = "settings"), B("Marieke Example", path = "/1/2"))
        val one = page("chat", B("Call", id = "call"), B("Emoji", id = "emoji"), B("Attach", id = "attach"))
        val way = Run("Open my newest chat", home).opens(chats).taps("Marieke Example", one).way()!!
        assertEquals(WayNames.sign("Marieke Example"), way.steps[1].name)
        val file = way.json().toString().lowercase()
        assertFalse(file.contains("marieke") || file.contains("example"))
    }

    @Test fun `loading is waited for before the next page is written down`() {
        val loading = page("vid", B("Loading", id = "spinner"))
        val way = Run("Open Videos and search", home).opens(loading).does("wait", start()).taps("Search", search()).way()!!
        assertTrue(way.steps[0].to.fits(seen(start())))
    }

    @Test fun `scrolling is kept as the way to look for the button`() {
        val far = start(B("Old downloads", id = "old"))
        val way = Run("Open my old downloads in Videos", home).opens(start()).does("scroll", far, brief = "Scrolled down").does("scroll", far, brief = "Scrolled down")
            .taps("Old downloads", search()).way()!!
        assertEquals(listOf(WayDo.OPEN_APP, WayDo.TAP), way.steps.map { it.act })
        assertEquals("down", way.steps[1].scroll)
    }

    @Test fun `going from page to page in Settings keeps every page`() {
        val storage = page("set", B("Free up space", id = "free"), B("Apps", id = "apps"), B("Images", id = "images"))
        val battery = page("set", B("Battery usage", id = "usage"), B("Battery health", id = "health"), B("Adaptive", id = "adaptive"))
        val way = Run("How full are my storage and battery", home).does("open_settings", storage, args = arrayOf("page" to "storage"))
            .does("back", home).does("open_settings", battery, args = arrayOf("page" to "battery")).way()!!
        assertEquals(listOf("storage", "", "battery"), way.steps.map { it.detail })
        assertEquals(WayDo.BACK, way.steps[1].act)
    }

    @Test fun `back and home at the edges are left out`() {
        val way = Run("Open Videos", start()).does("home", home).opens(start()).does("home", home).way()!!
        assertEquals(listOf(WayDo.OPEN_APP), way.steps.map { it.act })
        assertEquals("home", way.from.app)
    }

    @Test fun `a suggestion with exactly the typed words is a button named after the blank`() {
        val way = Run("Search Videos for cat videos", home).opens(start()).taps("Search", search())
            .types("cat videos", "Search Videos", search(B("Cat Videos", path = "/9"), B("cat videos funny", path = "/8"))).taps("Cat Videos", results("Nine lives")).way()!!
        assertTrue(way.steps.last().blank)
        assertEquals(0, way.steps.last().name)
        assertEquals("the end", way.end)
    }

    // ---- where a way ends -------------------------------------------------------------------------------------------

    private fun ends(why: String, steps: Int, run: Run) {
        val way = run.way()
        assertEquals(why, run.recorder.ended ?: "the end")
        assertEquals(steps, way?.steps?.size ?: 0)
        if (way != null) assertNotNull("what is kept can be read back", Way.of(way.json()))
    }

    private fun opened(vararg more: B, request: String = "Do it in Videos") = Run(request, home).opens(start(*more))

    @Test fun `a step that did something instead of leading somewhere ends the way`() {
        ends("a step that did something", 1, opened(B("Like")).taps("Like").taps("Search", search()))
        ends("a step that did something", 1, opened(B("Dark theme", "switch")).taps("Dark theme"))
        ends("a step that did something", 1, opened(B("Add")).taps("Add", start(B("Added"))).taps("Search", search()))
    }

    @Test fun `a menu that opens over the page counts as leading somewhere`() =
        ends("the end", 2, opened(B("More options")).taps("More options", start(B("More options"), B("Refresh"), B("Find in page"), B("History"))))

    @Test fun `a button that commits private names and codes end the way`() {
        for (name in listOf("Send", "Verstuur", "Place order", "Pay", "Delete", "Install", "Allow", "Sign in", "+31 6 1234 5678", "me@example.org", "https://x.test", "12:30", "€ 20"))
            ends("a button that commits or says something private", 1, opened(B(name)).taps(name, search()))
        ends("a button that commits", 1, opened(B("Go", id = "btn_send")).taps("Go", search()))
        ends("a button that commits", 1, opened(B("Go", id = "sendButton")).taps("Go", search()))
    }

    @Test fun `two buttons alike end the way and a button in its own frame does not`() {
        ends("two buttons alike", 1, opened(B("Open"), B("Open")).taps("Open", search()))
        ends("two buttons alike", 1, opened(B("Row 1"), B("Row 2")).taps("Row 1", search()))
        ends("the end", 2, opened(B("Open", box = listOf(0, 0, 100, 100)), B("Open", box = listOf(10, 10, 90, 90))).taps("Open", search()))
        ends("the end", 2, opened(B("Open", id = "a"), B("Open", id = "b")).taps("Open", search()))
    }

    @Test fun `private pages end the way before them`() {
        val secret = page("vid", B("Password", "edit_text", editable = true, password = true), B("Next"))
        ends("private page", 2, opened().taps("Search", search()).taps("Voice", secret))
        ends("private page", 0, Run("Open my bank", home).opens(page("bank", B("Accounts"))))
        ends("private page", 1, opened().taps("Search", search()).does("wait", secret).taps("Next", start()))
        ends("private page", 1, opened().taps("Search", secret))
    }

    @Test fun `the owner having a part in it ends the way`() {
        ends("the owner was asked", 1, opened().taps("Search", search(), asked = true))
        val run = opened(); run.recorder.cut("the owner said something")
        ends("the owner said something", 1, run)
    }

    @Test fun `typing ends the way unless it is the request in a search box`() {
        val chat = page("chat", B("Message", "edit_text", "entry", editable = true), B("Emoji"), B("Attach"))
        ends("a box that is no search box", 2, Run("Write hello there in Chat", home).opens(chat).types("hello there", "Message").does("press_enter", args = arrayOf("ref" to "e1")))
        val both = page("chat", B("Search or send a message", "edit_text", "search_box", editable = true), B("Emoji"), B("Attach"))
        ends("a box that is no search box", 2, Run("Write hello there in Chat", home).opens(both).types("hello there", "Search or send a message", enter = true))
        ends("words of its own", 2, Run("Find me something nice", home).opens(start()).taps("Search", search()).types("dogs", "Search Videos"))
        ends("a second text", 4, Run("Compare red shoes with blue shoes", home).opens(start()).taps("Search", search()).types("red shoes", "Search Videos", results(), enter = true)
            .types("blue shoes", "Search Videos", results(), enter = true))
    }

    @Test fun `typing the same again replaces it and half a text ends the way`() {
        val again = Run("Search Videos for cat videos", home).opens(start()).taps("Search", search())
        ends("the end", 3, again.types("cat videos", "Search Videos", ok = false).types("cat videos", "Search Videos").types("Cat videos", "Search Videos"))
        ends("typing failed", 2, Run("Search Videos for cat videos", home).opens(start()).taps("Search", search()).types("cat videos", "Search Videos", ok = false).taps("Voice", results()))
    }

    @Test fun `a button that showed the words before they were typed is not written down`() {
        val run = Run("Search Videos for cedar trail", home).opens(start(B("Cedar trail"))).taps("Cedar trail", search())
            .types("cedar trail", "Search Videos", results(), enter = true)
        ends("the end", 1, Run("Open Videos", home).opens(start()))
        val way = run.way()!!
        assertEquals(1, way.steps.size)
        assertEquals("a button with the words", way.end)
        assertFalse(way.json().toString().lowercase().contains("cedar"))
    }

    @Test fun `the same box is typed in once and two boxes without an id are not mixed up`() {
        val filled = page("vid", B("cat videos", "edit_text", "search_edit_text", editable = true, focused = true), B("Voice", id = "voice"), B("Navigate up", id = "up"))
        ends("the end", 3, Run("Search Videos for cat videos", home).opens(start()).taps("Search", search()).types("cat videos", "Search Videos", filled).types("Cat videos", "cat videos"))
        fun two(vararg more: B) = page("vid", B("Search videos", "edit_text", editable = true), B("Voice", id = "voice"), B("Navigate up", id = "up"), B("Mic", id = "mic"), *more)
        fun ran(card: AgentPageCard) = Run("Search Videos for cat videos", home).opens(card).types("cat videos", "Search videos").let {
            it.does("press_enter", results(), args = arrayOf("ref" to it.ref("Search videos"))) }
        ends("the end", 3, ran(two()))
        ends("another text box", 2, ran(two(B("Search music", "edit_text", editable = true))))
    }

    @Test fun `a choice from the results is left to the AI`() =
        ends("a choice from the results", 4, Run("Search Videos for cat videos", home).opens(start()).taps("Search", search())
            .types("cat videos", "Search Videos", results("Ten cat videos to watch"), enter = true).taps("Ten cat videos to watch", start()))

    @Test fun `failed steps are skipped when nothing happened and end the way when something did`() {
        ends("the end", 2, opened().taps("Library", ok = false).taps("Search", search()))
        ends("a failed step", 1, opened().taps("Library", search(), ok = false).taps("Voice", start()))
    }

    @Test fun `steps without a name end the way`() {
        for (tool in listOf("tap_point", "swipe", "tap_sequence", "drag", "zoom", "long_press", "go_to", "set_alarm", "reply_notification", "vault_fill", "owner_ask", "new_tool"))
            ends("a step that can't be repeated", 1, opened().does(tool, search()))
        val run = opened(); run.recorder.moved(null, "x", true)
        ends("unknown step", 1, run)
    }

    @Test fun `an app that did not come and settings of one app end the way`() {
        val other = Run("Open Chat", home).does("open_app", start(), brief = "Opened Chat. The screen changed.", args = arrayOf("app" to "Chat"))
        ends("the app did not come", 0, other)
        ends("settings of one app", 1, opened().does("open_settings", home, args = arrayOf("page" to "app_details", "app" to "Chat")))
    }

    @Test fun `a very long way stops at the limit`() {
        val run = opened()
        repeat(40) { if (it % 2 == 0) run.taps("Search", search()) else run.does("back", start()) }
        ends("long enough", Way.LONGEST - 1, run) // the last one was Back
    }

    // ---- pages ------------------------------------------------------------------------------------------------------

    private fun known(card: AgentPageCard, hidden: String? = null) = WayPage.of(card, bound(card), hidden).kept()
    private fun seen(card: AgentPageCard, hidden: String? = null) = WayPage.of(card, bound(card), hidden)

    @Test fun `a page is known again with other content and not by a page like it`() {
        assertTrue(known(results("Nine lives", "Best of 2025")).fits(seen(results("Two dogs", "News", "More"))))
        assertFalse(known(results("Nine lives")).fits(seen(start())))
        assertFalse(known(start()).fits(seen(page("web", B("Search", id = "menu_search"), B("Library", id = "tab_library"), B("Home", id = "tab_home"), B("Create", id = "tab_create")))))
        assertFalse("too little to know it by", known(page("vid", B("Next"), B("Back"))).fits(seen(page("vid", B("Next"), B("Back")))))
        val long = page("vid", *Array(200) { B("b$it", id = "id$it".replace(Regex("\\d")) { d -> "abcdefghij"[d.value.toInt()].toString() }) })
        assertEquals(WayPage.KEEP, known(long).signs.size)
        assertTrue(known(long).fits(seen(long)))
    }

    @Test fun `typed words are no sign of a page`() {
        fun shown(what: String) = page("web", B("Images"), B("Maps"), B("News"), B(what), B("$what pictures"))
        assertEquals(known(shown("cats"), "cats"), known(shown("dogs"), "dogs"))
    }

    // ---- links ------------------------------------------------------------------------------------------------------

    private fun link(url: String, vararg words: String) = WayLinks.of(url) { w -> words.any { InstantGrammar.normalize(it) == InstantGrammar.normalize(w) } }

    @Test fun `a link keeps the site and gets a blank for the words`() {
        val a = link("https://www.videos.test/results?search_query=cat+videos", "cat videos")!!
        assertEquals("https://www.videos.test/results?search_query={+}", a.link)
        assertEquals("https://www.videos.test/results?search_query=dogs+%26+caf%C3%A9", WayLinks.fill(a.link, "dogs & café"))
        assertEquals("https://en.pedia.test/wiki/{_}", link("https://en.pedia.test/wiki/Eiffel_Tower", "Eiffel tower")!!.link)
        assertEquals("https://en.pedia.test/wiki/Oresund_bridge", WayLinks.fill("https://en.pedia.test/wiki/{_}", "Oresund bridge"))
        assertEquals("https://shop.test/search?q={%}&sort=new", link("https://shop.test/search?q=red%20shoes&sort=new", "red shoes", "search")!!.link)
        assertEquals("https://game.test/", link("https://Game.test")!!.link)
        for (l in listOf(a.link, "https://game.test/", "https://en.pedia.test/wiki/{_}")) assertTrue(l, WayLinks.valid(l))
    }

    @Test fun `a link with anything else in it is not kept`() {
        for (url in listOf("https://videos.test/watch?v=dQw4w9WgXcQ", "https://pedia.test/wiki/Afsluitdijk", "https://x.test/find?token=abcdef&q=cats", "https://x.test/reset?q=cats", "https://x.test/find?q=cats&u=a1b2c3", "mailto:me@x.test",
            "https://user:pw@x.test/cats", "https://x.test:8080/cats", "https://x.test/a/12345/cats", "https://x.test/cats#part", "geo:52.1,4.3", "market://details?id=x")) assertNull(url, link(url, "cats"))
        for (bad in listOf("https://x.test/{+}{_}", "https://x.test/{x}", "javascript:alert", "https://x.test/a b", "https://x.test/123")) assertFalse(bad, WayLinks.valid(bad))
    }

    @Test fun `opening a link is one step with the words in it`() {
        val run = Run("Search Videos for cat videos", home).does("open_link", results("Nine lives"), args = arrayOf("url" to "https://videos.test/results?q=cat+videos"))
        val way = run.way()!!
        assertEquals("https://videos.test/results?q={+}", way.steps.single().detail)
        assertEquals("cat videos", way.words)
        ends("a link of its own", 1, opened().does("open_link", results(), args = arrayOf("url" to "https://videos.test/watch?v=dQw4w9WgXcQ")))
    }
}
