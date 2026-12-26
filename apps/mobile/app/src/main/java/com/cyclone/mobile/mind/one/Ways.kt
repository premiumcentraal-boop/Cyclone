package com.cyclone.mobile.mind.one

import com.cyclone.mobile.agent.contract.AgentPageCard
import com.cyclone.mobile.mind.MindRef
import com.cyclone.mobile.mind.MindToolCall
import com.cyclone.mobile.mind.mission.MindRedaction
import com.cyclone.mobile.mind.modes.InstantGrammar
import com.cyclone.mobile.mind.pilot.Pilot
import com.cyclone.mobile.policy.SearchBar
import org.json.JSONArray
import org.json.JSONObject

/**
 * Known ways, round 1: the way a task was done, written down so that Cyclone can walk it again without the AI.
 *
 * A way holds which button on which page led to which page. It holds no place on the screen, no typed words (those become a
 * blank), no text of a page and no request. It is only the way *to* the work: a step that did something instead of leading
 * somewhere, and everything after it, is left to the AI. That needs no list of dangerous words in every language; the known
 * dangerous words stop it too.
 */
enum class WayDo { OPEN_APP, OPEN_SETTINGS, OPEN_LINK, TAP, TYPE, ENTER, BACK, HOME }

/**
 * A page as a way knows it: fingerprints of its fixed parts. Two visits to one page never look exactly the same, so pages are
 * compared by how much of the known one is there again, not by one fingerprint of everything.
 */
class WayPage private constructor(val app: String, val identity: String, val signs: Set<Int>) {
    /** Whether [seen] is this page again. A page with too little on it is never recognised: then the AI looks. */
    fun fits(seen: WayPage): Boolean = app.isNotEmpty() && app == seen.app && (identity.isNotEmpty() && identity == seen.identity ||
        signs.size >= FEW && signs.count { it in seen.signs } * 10 >= signs.size * ENOUGH)

    /** Whether going from this page to [next] led somewhere: another page, or a menu that opened over this one. */
    fun ledTo(next: WayPage): Boolean = !fits(next) || (next.signs - signs).size >= FEW

    /** What is written down: a fixed choice of the signs, the same one for the same page. */
    fun kept() = WayPage(app, identity, signs.sorted().take(KEEP).toSet())

    fun json(): JSONObject = JSONObject().put("app", app).put("id", identity).put("signs", JSONArray(signs.sorted()))
    override fun equals(other: Any?) = other is WayPage && app == other.app && identity == other.identity && signs == other.signs
    override fun hashCode() = 31 * app.hashCode() + signs.hashCode()

    companion object {
        const val KEEP = 40
        const val FEW = 3
        /** Of every ten known signs, this many must be there again. */
        const val ENOUGH = 7
        private const val LONG = 30
        private val APP = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)*")

        /** [hidden]: words that were typed. What shows them is a different page part every time, so it is no sign. */
        fun of(card: AgentPageCard, refs: List<MindRef>, hidden: String? = null): WayPage {
            val nodes = card.controls.associateBy { it.elementId }
            fun path(ref: MindRef) = nodes[ref.elementId]?.evidence?.optString("rawPath").orEmpty().takeUnless { it == "null" }.orEmpty().trimEnd('/')
            val lists = refs.filter { nodes[it.elementId]?.evidence?.optBoolean("scrollable") == true }.map(::path).filter { it.isNotEmpty() }
            val signs = refs.mapNotNullTo(HashSet()) { ref ->
                val id = resource(nodes[ref.elementId]?.evidence)
                val name = WayNames.masked(ref.label)
                when {
                    id.isNotEmpty() -> sign("$id|${ref.role}")
                    // Without a name of its own a row in a list is content, which is something else next time.
                    name.length !in 1..LONG || WayNames.holds(ref.label, hidden) || lists.any { path(ref).startsWith("$it/") } -> null
                    else -> sign("|${ref.role}|$name")
                }
            }
            val identity = card.legacyPage?.screenIdentity.orEmpty().takeIf { hidden == null }.orEmpty()
            return WayPage(card.packageName, identity, signs)
        }

        fun of(json: JSONObject?): WayPage? {
            val app = json?.optString("app")?.takeIf { APP.matches(it) } ?: return null
            val list = json.optJSONArray("signs") ?: return null
            return WayPage(app, json.optString("id").takeIf { Regex("[0-9a-f]{0,64}").matches(it) } ?: return null,
                (0 until minOf(list.length(), KEEP)).map { list.optInt(it) }.toSet())
        }

        fun resource(evidence: JSONObject?): String = evidence?.optString("resourceId").orEmpty().takeUnless { it == "null" }.orEmpty().substringAfterLast('/')
        internal fun sign(text: String): Int = java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .take(4).fold(0) { n, b -> (n shl 8) or (b.toInt() and 0xff) }
    }
}

/**
 * The names of buttons. A number in a name changes ("See 39 tabs"), so names are compared with # for numbers. Only a
 * fingerprint of a name is written down: in a list of chats the button is called after a person.
 */
object WayNames {
    const val LONGEST = 40
    private val digits = Regex("\\p{Nd}+")
    private val spaces = Regex("\\s+")
    private val plain = Regex("""[\p{L}\p{M}\p{Nd}# .,&’'()+/:!?_…·-]+""")
    private val personal = Regex("""(?i)\b(approve|approved|approval|permission|password|passcode|secret|pin|otp|token|credential|allow|sign in|log in|login|inloggen|toestaan|wachtwoord)\b""")
    private val phone = Regex("""(?:\d[\s()+.-]*){7,}""")

    /** An address of a site or a person is content, not a button of the app. */
    private val address = Regex("""://|\bwww\.|[\p{L}\p{Nd}]\.\p{L}{2,}""")

    fun masked(name: String): String = digits.replace(spaces.replace(name, " ").trim().lowercase(), "#")

    /** What is written down of a name; 0 is no name. Whether the button is safe is judged again on its real name, when it is used. */
    fun sign(name: String): Int = if (name.isBlank()) 0 else WayPage.sign("name|" + masked(name)).let { if (it == 0) 1 else it }

    /** Whether [name] shows [words], compared without capitals, accents and punctuation. */
    fun holds(name: String, words: String?): Boolean {
        val wanted = InstantGrammar.normalize(words ?: return false)
        return wanted.isNotEmpty() && " ${InstantGrammar.normalize(name)} ".contains(" $wanted ")
    }

    /** Null when a button with this name may not be part of a way: it commits to something, or it says something private. */
    fun safe(name: String): String? {
        val shown = spaces.replace(name, " ").trim()
        if (shown.isEmpty() || shown.length > LONGEST || !plain.matches(shown) || shown.none { it.isLetter() }) return null
        if (Pilot.irreversible(shown) || personal.containsMatchIn(shown) || phone.containsMatchIn(shown) || address.containsMatchIn(shown) || MindRedaction.scrubText(shown) != shown) return null
        return masked(shown)
    }

    /** The app's own name for a control can say what its label doesn't ("btn_send"). */
    fun safeId(id: String): Boolean = id.replace(Regex("([a-z])([A-Z])"), "$1 $2").replace(Regex("[_.:-]"), " ")
        .let { !Pilot.irreversible(it) && !personal.containsMatchIn(it) }
}

/** A link that holds the words of the request, as a link with a blank. */
object WayLinks {
    private val shape = Regex("""(https?)://([A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+)(/[^?#]*)?(?:\?([^#]*))?""")
    private val key = Regex("[A-Za-z_]{1,20}")
    private val word = Regex("[A-Za-z_.-]{1,12}")
    private const val JOINS = "+%_-"
    /** A link that signs somebody in or proves who they are is never kept, whatever its words look like. */
    private val personal = Regex("(?i)token|key|sig|auth|sess|code|pass|reset|secret|user|account|mail|invite|login|sign")

    data class Blank(val link: String, val words: String?)

    /** Null when the link holds anything that is neither a plain word of the site itself nor the words of the request. */
    fun of(url: String, fromRequest: (String) -> Boolean): Blank? {
        val (scheme, host, path, query) = shape.matchEntire(url.trim())?.destructured ?: return null
        val places = path.split('/').filter { it.isNotEmpty() }
        val asked = if (query.isEmpty()) emptyList() else query.split('&').map {
            val pair = it.split('=', limit = 2)
            if (pair.size != 2 || !key.matches(pair[0]) || personal.containsMatchIn(pair[0])) return null
            pair[0] to pair[1]
        }
        if (places.isEmpty() && asked.isEmpty()) return Blank("$scheme://${host.lowercase()}/", null)
        fun read(piece: String): Pair<String, Char>? {
            val join = JOINS.firstOrNull { c -> piece.drop(1).dropLast(1).contains(c) && (c != '%' || piece.contains("%20")) } ?: '%'
            val text = runCatching { java.net.URLDecoder.decode(if (join in "_-") piece.replace(join, ' ') else piece, "UTF-8") }.getOrNull() ?: return null
            return (text to join).takeIf { fromRequest(text) }
        }
        val inQuery = asked.indexOfLast { read(it.second) != null }
        // In the path only the last part: "search" in site/search is a place, also when the request says "search".
        val inPath = if (inQuery < 0 && places.isNotEmpty() && read(places.last()) != null) places.size - 1 else -1
        if (inQuery < 0 && inPath < 0) return null
        val (words, join) = read(if (inQuery >= 0) asked[inQuery].second else places[inPath])!!
        if (places.withIndex().any { (i, s) -> i != inPath && personal.containsMatchIn(s) }) return null
        val blank = "{$join}"
        val p = places.mapIndexed { i, s -> if (i == inPath) blank else s.takeIf(word::matches) ?: return null }
        val q = asked.mapIndexed { i, (k, v) -> "$k=" + if (i == inQuery) blank else v.takeIf(word::matches) ?: return null }
        val link = "$scheme://${host.lowercase()}/" + p.joinToString("/") + (if (path.length > 1 && path.endsWith("/") && inPath < 0 && p.isNotEmpty()) "/" else "") +
            if (q.isEmpty()) "" else "?" + q.joinToString("&")
        return Blank(link, words)
    }

    fun fill(link: String, words: String): String = JOINS.fold(link) { text, join ->
        if ("{$join}" !in text) text else text.replace("{$join}",
            java.net.URLEncoder.encode(words.trim(), "UTF-8").replace("+", if (join == '%') "%20" else join.toString()))
    }

    private val kept = Regex("""https?://[a-z0-9-]+(?:\.[a-z0-9-]+)+/[A-Za-z_./?=&{}+%-]{0,160}""")
    fun valid(link: String): Boolean = kept.matches(link) && link.count { it == '{' } <= 1 && JOINS.sumOf { c -> link.split("{$c}").size - 1 } == link.count { it == '{' }
}

/**
 * One step. [name] is the fingerprint of the button's name (see [WayNames.sign]), [role] its kind, [id] the app's own name for it. [blank]: the
 * words go here (typed, in the link, or as the name of the button). [scroll]: which way the button was out of sight.
 */
data class WayStep(val act: WayDo, val to: WayPage, val name: Int = 0, val role: String = "", val id: String = "",
                   val detail: String = "", val blank: Boolean = false, val scroll: String = "") {
    fun json(): JSONObject = JSONObject().put("do", act.name).put("to", to.json()).put("name", name).put("role", role).put("id", id)
        .put("detail", detail).put("blank", blank).put("scroll", scroll)

    companion object {
        private val ID = Regex("[A-Za-z0-9_.:-]{0,80}")
        private val ROLE = Regex("[a-z ]{0,30}")
        private val PAGE = Regex("[a-z_]{1,40}")

        /** Reads one back. The file is checked as strictly as a new step: what a way may not hold, it can't get from a file. */
        fun of(json: JSONObject?): WayStep? {
            val act = WayDo.entries.firstOrNull { it.name == json?.optString("do") } ?: return null
            val to = WayPage.of(json!!.optJSONObject("to")) ?: return null
            val s = WayStep(act, to, json.opt("name") as? Int ?: return null, json.optString("role"), json.optString("id"), json.optString("detail"),
                json.optBoolean("blank"), json.optString("scroll"))
            val button = act == WayDo.TAP || act == WayDo.TYPE || act == WayDo.ENTER
            if (!ID.matches(s.id) || !WayNames.safeId(s.id) || !ROLE.matches(s.role)) return null
            if (s.scroll !in setOf("", "up", "down") || button && s.role.isEmpty()) return null
            if (act == WayDo.TAP && s.name == 0 && s.id.isEmpty() && !s.blank || act == WayDo.TYPE && !s.blank) return null
            return s.takeIf {
                when (act) {
                    WayDo.OPEN_SETTINGS -> PAGE.matches(s.detail)
                    WayDo.OPEN_LINK -> WayLinks.valid(s.detail) && s.blank == ('{' in s.detail)
                    else -> s.detail.isEmpty()
                }
            }
        }
    }
}

/**
 * The known part of one good run. [from] is the page it started on. [words] are what stood in the blank: only for finding the
 * pattern of the request, and never written down. [end] says why the known part stops there.
 */
data class Way(val from: WayPage, val steps: List<WayStep>, val words: String?, val end: String) {
    val hasBlank: Boolean get() = steps.any { it.blank }

    fun json(): JSONObject = JSONObject().put("from", from.json()).put("steps", JSONArray(steps.map { it.json() })).put("end", end)

    companion object {
        const val LONGEST = 25

        /** Null when any step can't be read: a way with a hole in it leads somewhere else. */
        fun of(json: JSONObject?): Way? {
            val from = WayPage.of(json?.optJSONObject("from")) ?: return null
            val rows = json!!.optJSONArray("steps") ?: return null
            if (rows.length() !in 1..LONGEST) return null
            val steps = (0 until rows.length()).map { WayStep.of(rows.optJSONObject(it)) ?: return null }
            return Way(from, steps, null, json.optString("end").takeIf { Regex("[a-z' ]{0,60}").matches(it) } ?: return null)
        }
    }
}

/**
 * Writes down the way of the running task while the AI finds it. It only listens. [fromRequest] says whether words can be a
 * blank of this request. The first step that can't be repeated ends the known part; what came before it stays.
 */
class WayRecorder(private val screen: () -> AgentPageCard?, private val refs: () -> List<MindRef>, private val label: (String) -> String,
                  private val fromRequest: (String) -> Boolean) {
    private class Seen(val card: AgentPageCard, val refs: List<MindRef>)
    /** A step whose page isn't known yet: that is the page the next step starts from, when loading is over. */
    private class Open(val step: WayStep, val from: Seen, val mustLead: Boolean, val opened: String? = null, val text: String = "")
    /** A step with the button's real name, which stays in memory. */
    private class Kept(val step: WayStep, val text: String)
    private class Target(val name: String, val role: String, val id: String, val blank: Boolean, val editable: Boolean, val hint: String)

    private var now: Seen? = null
    private var first: Seen? = null
    private val steps = mutableListOf<Kept>()
    private var open: Open? = null
    private var words: String? = null
    private var scrolled = ""
    /** A typing step that failed: the box may hold half of it. Only typing in it again clears that. */
    private var halfTyped = false
    /** Why nothing more is written down; null while the way goes on. */
    var ended: String? = null
        private set

    private fun look(): Seen? = screen()?.let { Seen(it, refs()) }

    /** The AI has answered: what it acts on is the screen as it is now. */
    fun beginTurn() { now = look() }

    /** Something happened that no later run can repeat. */
    fun cut(why: String) {
        if (ended != null) return
        // The step before it is still good when its page is known.
        now?.let(::settleUnlessPrivate)
        stop(why)
    }

    private fun stop(why: String) { if (ended == null) { ended = why; open = null } }
    /** A step that led to a private page is no part of the way, and that page is not written down. */
    private fun settleUnlessPrivate(at: Seen) { if (hidden(at.card)) open = null else settle(at) }

    /** The AI used a tool. [asked]: the owner had a part in it. */
    fun moved(call: MindToolCall?, brief: String, ok: Boolean, asked: Boolean = false) {
        val source = now
        val after = look()
        now = after
        if (ended != null) return
        fun cut(why: String) { if (source != null) settleUnlessPrivate(source); stop(why) }
        val tool = call?.name ?: return cut("unknown step")
        if (asked) return cut("the owner was asked")
        if (tool in LOOKS) return
        if (source == null || after == null) return cut("no screen")
        if (hidden(source.card) || hidden(after.card)) return cut("private page")
        if (tool == "screen_find") { scrolled = "down"; return }
        if (tool == "scroll") { if (ok && scrolled != "down") scrolled = if (brief.startsWith("Scrolled up")) "up" else "down"; return }
        val args = call.argumentsJson() ?: JSONObject()
        if (!ok) {
            if (tool == "type_text") { halfTyped = true; return }
            return if (page(source).ledTo(page(after))) cut("a failed step") else Unit
        }
        if (halfTyped && tool != "type_text") return cut("typing failed")
        if (!settle(source)) return
        if (steps.size >= Way.LONGEST) return cut("long enough")
        if (first == null) first = source
        val page = page(after)
        when (tool) {
            "open_app" -> open = Open(WayStep(WayDo.OPEN_APP, page), source, false, brief.removePrefix("Opened ").substringBefore(". ").trimEnd('.'))
            "open_settings" -> if (args.optString("app").isNotBlank()) cut("settings of one app")
                else open = Open(WayStep(WayDo.OPEN_SETTINGS, page, detail = args.optString("page", "main").lowercase()), source, false)
            "open_link" -> {
                val link = WayLinks.of(args.optString("url").let { if (it.contains(':')) it else "https://$it" }, fromRequest) ?: return cut("a link of its own")
                if (link.words != null && !blank(link.words)) return
                open = Open(WayStep(WayDo.OPEN_LINK, page, detail = link.link, blank = link.words != null), source, false)
            }
            "back" -> open = Open(WayStep(WayDo.BACK, page), source, false)
            "home" -> open = Open(WayStep(WayDo.HOME, page), source, false)
            "tap" -> {
                val t = target(source, args.optString("ref")) ?: return
                open = Open(WayStep(WayDo.TAP, page, WayNames.sign(t.name), t.role, t.id, blank = t.blank, scroll = scrolled), source, !t.editable, text = t.name)
            }
            "type_text" -> {
                val typed = args.optString("text").trim()
                val t = target(source, args.optString("ref").ifBlank { focused(source) ?: return cut("no text box") }) ?: return
                if (!t.editable) return cut("no text box")
                if (!fromRequest(typed)) return cut("words of its own")
                if (!blank(typed)) return
                halfTyped = false
                val looksUp = SearchBar.onlyLooksUp(t.id, t.hint)
                // The same words again in the same box replace the first ones.
                steps.lastOrNull()?.let { if (it.step.act == WayDo.TYPE && it.step.id == t.id && (t.id.isNotEmpty() || it.text == t.name)) steps.removeAt(steps.size - 1) }
                val step = WayStep(WayDo.TYPE, page, WayNames.sign(t.name), t.role, t.id, blank = true, scroll = scrolled)
                if (!looksUp) { open = Open(step, source, false, text = t.name); settle(after); return cut("a box that is no search box") }
                if (args.optBoolean("press_enter")) {
                    // Between the two there was no look of its own; the box is still the page it was typed on.
                    steps += Kept(step.copy(to = page(source).kept()), t.name)
                    open = Open(step.copy(act = WayDo.ENTER, blank = false, scroll = ""), source, false, text = t.name)
                } else open = Open(step, source, false, text = t.name)
            }
            "press_enter" -> {
                val typed = steps.lastOrNull()?.takeIf { it.step.act == WayDo.TYPE } ?: return cut("enter without typing")
                val at = source.refs.firstOrNull { it.ref == com.cyclone.mobile.mind.MindRefBook.normalize(args.optString("ref")) }
                val box = typed.step
                // Without a name of its own from the app, the box is only sure to be the same when it is the only one.
                if (at == null || !at.editable || resource(source, at) != box.id || box.id.isEmpty() && source.refs.count { it.editable } > 1)
                    return cut("another text box")
                open = Open(box.copy(act = WayDo.ENTER, to = page, blank = false, scroll = ""), source, false, text = typed.text)
            }
            else -> cut("a step that can't be repeated")
        }
        scrolled = ""
    }

    /** The way so far. Null when there is nothing to repeat. */
    fun way(): Way? {
        (now ?: look())?.let { last ->
            if (ended == null && hidden(last.card)) { open = null; stop("private page") }
            if (ended == null) settle(last)
        }
        // Going back and home before anything was opened only left the place where the phone happened to be.
        val start = steps.indexOfFirst { it.step.act != WayDo.BACK && it.step.act != WayDo.HOME }
        if (start < 0) return null
        val opens = steps[start].step.act.let { it == WayDo.OPEN_APP || it == WayDo.OPEN_LINK || it == WayDo.OPEN_SETTINGS }
        // A button that showed the words before they were typed (an earlier search) belongs to those words only.
        val whole = if (opens) steps.drop(start) else steps.toList()
        val kept = whole.takeWhile { !WayNames.holds(it.text, words) }.map { it.step }
        if (kept.size < whole.size) ended = "a button with the words"
        val from = if (opens && start > 0) steps[start - 1].step.to else page(first ?: return null).kept()
        // Back or home at the very end only tidied up.
        val steps = kept.dropLastWhile { it.act == WayDo.BACK || it.act == WayDo.HOME }.ifEmpty { return null }
        return Way(from, steps, words.takeIf { steps.any { it.blank } }, ended ?: "the end")
    }

    /** Closes the last step with the page it turned out to lead to. False when that step ends the way. */
    private fun settle(at: Seen): Boolean {
        val last = open ?: return true
        open = null
        var step = last.step.copy(to = page(at).kept())
        val from = page(last.from)
        if (last.opened != null && !label(at.card.packageName).equals(last.opened, ignoreCase = true)) { stop("the app did not come"); return false }
        // The icon on the Home screen, or a button that is called after the app it opens: opening the app is the sure way.
        if (step.act == WayDo.TAP && at.card.packageName != last.from.card.packageName && last.text.isNotEmpty() &&
            WayNames.masked(label(at.card.packageName)) == last.text) step = WayStep(WayDo.OPEN_APP, step.to)
        else if (last.mustLead && !from.ledTo(page(at))) { stop("a step that did something"); return false }
        steps += Kept(step, last.text)
        return true
    }

    private fun page(at: Seen) = WayPage.of(at.card, at.refs, words)

    /** One way has one blank: other words than before end it. */
    private fun blank(found: String): Boolean {
        val known = words
        if (known != null && InstantGrammar.normalize(known) != InstantGrammar.normalize(found)) { stop("a second text"); return false }
        words = known ?: found
        return true
    }

    private fun focused(at: Seen): String? = at.refs.filter { it.editable && !it.password }
        .singleOrNull { ref -> at.card.controls.any { it.elementId == ref.elementId && it.evidence.optBoolean("focused") } }?.ref

    private fun resource(at: Seen, ref: MindRef) = WayPage.resource(at.card.controls.firstOrNull { it.elementId == ref.elementId }?.evidence)

    /** The button behind a ref, when its name and kind point at that one button only. Otherwise the way ends. */
    private fun target(at: Seen, given: String): Target? {
        fun no(why: String): Target? { stop(why); return null }
        val ref = at.refs.firstOrNull { it.ref == com.cyclone.mobile.mind.MindRefBook.normalize(given) } ?: return no("an unknown button")
        if (ref.password) return no("private page")
        val id = resource(at, ref)
        if (!WayNames.safeId(id)) return no("a button that commits")
        val shows = WayNames.holds(ref.label, words)
        val same = shows && InstantGrammar.normalize(ref.label) == InstantGrammar.normalize(words.orEmpty())
        if (shows && !same && !ref.editable) return no("a choice from the results")
        val name = if (shows || ref.editable && ref.label.isBlank()) "" else if (ref.editable) WayNames.safe(ref.label).orEmpty()
            else WayNames.safe(ref.label) ?: return no("a button that commits or says something private")
        val alike = at.refs.filter { it.role == ref.role && it.editable == ref.editable && resource(at, it) == id &&
            (if (same) InstantGrammar.normalize(it.label) == InstantGrammar.normalize(ref.label) else ref.editable && name.isEmpty() || WayNames.masked(it.label) == name) }
        if (alike.any { it !== ref && !nested(at, it, ref) }) return no("two buttons alike")
        return Target(name, ref.role, id.take(80), same && !ref.editable, ref.editable, ref.label)
    }

    /** The same thing twice in the page's tree: a frame and what it holds. */
    private fun nested(at: Seen, a: MindRef, b: MindRef): Boolean {
        fun box(ref: MindRef) = at.card.controls.firstOrNull { it.elementId == ref.elementId }?.evidence?.optJSONObject("bounds")
        val x = box(a) ?: return false
        val y = box(b) ?: return false
        fun inside(i: JSONObject, o: JSONObject) = i.optInt("left") >= o.optInt("left") && i.optInt("top") >= o.optInt("top") &&
            i.optInt("right") <= o.optInt("right") && i.optInt("bottom") <= o.optInt("bottom")
        return inside(x, y) || inside(y, x)
    }

    private fun hidden(page: AgentPageCard) = privatePage(page, label(page.packageName))

    companion object {
        /** Tools that only look, wait or keep a note: the phone stays as it is. */
        private val LOOKS = setOf("screen_read", "screen_look", "wait", "plan_update", "note", "recall", "apps_list", "abilities_find", "how_to_find",
            "task_finish", "task_give_up")
    }
}
