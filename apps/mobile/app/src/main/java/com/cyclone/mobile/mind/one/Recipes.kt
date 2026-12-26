package com.cyclone.mobile.mind.one

import com.cyclone.mobile.agent.contract.AgentPageCard
import com.cyclone.mobile.mind.MindConversation
import com.cyclone.mobile.mind.MindMessage
import com.cyclone.mobile.mind.MindRefBook
import com.cyclone.mobile.mind.PhoneMindToolbox
import com.cyclone.mobile.mind.pilot.Pilot
import com.cyclone.mobile.mind.decide.Replay
import com.cyclone.mobile.mind.mission.MindRedaction
import org.json.JSONArray
import org.json.JSONObject

sealed interface BookEntry {
    val key: String
    val runs: Int
    val updatedAtMs: Long
}

data class Recipe(override val key: String, val goal: String, val plan: Plan, override val runs: Int,
                  override val updatedAtMs: Long) : BookEntry

/** Advice only. A route has no plan, arguments, selectors, coordinates or approval state. */
data class Route(override val key: String, val moves: List<RouteMove>, override val runs: Int,
                 override val updatedAtMs: Long) : BookEntry {
    fun note(): String = "This request worked before on this phone. The steps then were: " +
        moves.joinToString("; ") { it.describe() } + ". The screen decides; leave the route when it differs."
}

data class RouteMove private constructor(val tool: String, val app: String, val name: String, val role: String,
                                         val direction: String) {
    fun describe(): String = buildString {
        append(if (tool == "type_text") "typed the search words" else tool)
        if (direction.isNotEmpty()) append(" $direction")
        if (name.isNotEmpty()) append(" \"$name\"")
        if (role.isNotEmpty()) append(" ($role)")
        append(" in $app")
    }

    fun json(): JSONObject = JSONObject().put("tool", tool).put("app", app).put("name", name)
        .put("role", role).put("direction", direction)

    companion object {
        const val LIMIT = 25
        private val tools = setOf("open_app", "open_link", "open_settings", "back", "home", "go_to",
            "screen_read", "screen_find", "screen_look", "wait", "tap", "double_tap", "long_press",
            "type_text", "press_enter", "scroll", "swipe", "tap_point", "zoom", "drag")
        private val words = Regex("""[\p{L}\p{M} .&’'_-]{1,60}""")
        private val sensitive = Regex("""(?i)\b(approve|approved|approval|permission|password|secret|pin|otp|token|passcode|credential)\b""")

        private fun safe(s: String) = MindRedaction.scrubText(s).takeIf {
            it == s && it.isNotBlank() && words.matches(it) && !sensitive.containsMatchIn(it)
        }

        fun of(tool: String, app: String, name: String = "", role: String = "", direction: String = ""): RouteMove? {
            val action = MindRedaction.scrubText(tool).takeIf { it in tools } ?: return null
            val label = safe(app) ?: return null
            val target = if (name.isBlank()) "" else safe(name)?.takeUnless(Pilot::irreversible) ?: return null
            val kind = if (role.isBlank()) "" else safe(role) ?: return null
            val way = MindRedaction.scrubText(direction).takeIf { action == "scroll" && it in setOf("up", "down") }.orEmpty()
            return RouteMove(action, label, target, kind, way)
        }
    }
}

/** A sign-in, bank, code or other private page: nothing of it is ever written down. */
internal fun privatePage(page: AgentPageCard, appLabel: String): Boolean =
    page.packageName.isBlank() || Pilot.keepOff(page.packageName, appLabel) ||
        page.pageEvidence.optBoolean("private") || page.pageEvidence.optBoolean("secure") ||
        page.pageEvidence.optBoolean("sensitive") || page.legacyPage?.controls.orEmpty().any {
            it.selector.optBoolean("password") || it.role.contains("password", ignoreCase = true)
        } || page.controls.any { c ->
            c.evidence.optBoolean("password") || c.evidence.optBoolean("sensitive") ||
                c.role.contains("password", ignoreCase = true) ||
                (c.evidence.optBoolean("editable") && PhoneMindToolbox.sensitive(MindRefBook.label(c)))
        }

/** Uses only the already observed card. A result's quoted name must match an actual control on the source card. */
class RouteRecorder(private val screen: () -> AgentPageCard?, private val appLabel: (String) -> String) {
    private var before: AgentPageCard? = null
    private val saved = mutableListOf<RouteMove>()
    val moves: List<RouteMove> get() = saved.toList()
    private val labels = mutableMapOf<String, String>()
    private fun app(page: AgentPageCard) = labels.getOrPut(page.packageName) { appLabel(page.packageName) }

    fun beginTurn() { before = screen() }

    // A suggestion or a newly created row can echo a value typed earlier. Compare in memory only.
    fun forBook(conversation: MindConversation): List<RouteMove> {
        val inputs = conversation.all().filterIsInstance<MindMessage.Assistant>()
            .flatMap { it.toolCalls }.filter { it.name == "type_text" }
            .mapNotNull { it.argumentsJson()?.optString("text")?.trim()?.takeIf(String::isNotEmpty) }
        // A control's name is kept with single spaces, so what was typed is compared that way too.
        return saved.filterNot { move ->
            inputs.any { value -> plain(move.name).contains(plain(value), ignoreCase = true) }
        }
    }

    private fun plain(text: String) = text.replace(Regex("\\s+"), " ").trim()

    private fun privatePage(page: AgentPageCard): Boolean = privatePage(page, app(page))

    fun moved(tool: String, brief: String, ok: Boolean) {
        val source = before
        val after = screen()
        before = after
        if (!ok || saved.size >= RouteMove.LIMIT || source == null || after == null ||
            privatePage(source) || privatePage(after)) return
        val app = app(if (tool == "open_app") after else source)
        val move = when (tool) {
            "tap", "long_press", "double_tap", "press_enter", "type_text" -> {
                // Ref numbers can change after the action. Never infer a control from new page text or field values.
                val name = control.find(brief)?.groupValues?.get(1)
                val target = name?.let { label -> source.controls.singleOrNull {
                    it.observationId == source.observationId && MindRefBook.label(it) == label
                } }
                if (target == null && tool != "type_text") return
                val role = target?.let(MindRefBook::role) ?: "text field"
                // Editable labels can be the value itself. Only a separate, stable field hint may name such a control.
                val visible = if (target == null || target.evidence.optBoolean("editable") || tool == "type_text")
                    target?.evidence?.optString("hintText").orEmpty() else name.orEmpty()
                RouteMove.of(tool, app, visible, role)
            }
            "scroll" -> RouteMove.of(tool, app, direction = brief.removePrefix("Scrolled ").substringBefore(' '))
            else -> RouteMove.of(tool, app)
        } ?: return
        if (move.tool != "scroll" || saved.lastOrNull() != move) saved += move
    }

    private val control = Regex("""^(?:Tapped|Long-pressed|Double-tapped|Pressed Enter in|Typed \d+ characters into) e\d+ "([^"\r\n]{1,60})"""")
}

/**
 * Plan 69 §14 checkpoint 3: recipes, extending plan 65's [Replay] from one action to a whole plan.
 *
 * - A recipe is compiled only from a run that **passed its done check**, and never from a run the mind drove at the
 *   wheel (the plan would not hold what it did).
 * - It is found by the owner's own words, normalised as [Replay.keyOf] does, and starts automatically.
 * - The steps that ran are kept; steps the run skipped are kept only when a condition decided it (a branch), so the
 *   recipe still skips them when the condition holds and still does them when it doesn't.
 * - Approvals are never carried forward: a plan holds no approval, and every gated step stays gated.
 * - Any miss falls back to the mind, and the run that follows rewrites the recipe (or drops it if it fails).
 *
 * Pure: a book of recipes and its JSON.
 */
object Recipes {
    const val MAX = 200

    /**
     * Plan 75 alpha 148: a recipe is found by the goal's meaning-bearing words, so "open my profile" and "open the profile"
     * share one recipe. The filler words are dropped; the other words (including an app's name) still tell requests apart.
     */
    fun key(goal: String): String = Replay.keyOf(goal).split(' ').filter { it.isNotBlank() && it !in FILLER }.joinToString(" ")

    /**
     * Driver 9.7: a route is found by a fingerprint of the request. The request often holds what is typed ("search for ..."),
     * and a route promises to keep none of that; the fingerprint finds it again and can't be read.
     */
    fun routeKey(goal: String): String = routed(key(goal))
    private fun routed(key: String): String = if (key.isBlank() || key.startsWith(ROUTE)) key else ROUTE +
        java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
    private const val ROUTE = "route:"

    private val FILLER = setOf("my", "mijn", "the", "het", "de", "a", "an", "een", "please", "alstublieft", "to", "naar", "for", "voor",
        "on", "op", "in", "of", "van", "me", "mij")

    /** Only plans can be replayed. Wheel advice is compiled separately in after. */
    fun compile(score: Score, end: RunEnd, atMs: Long, previous: Recipe?): Recipe? {
        if (end != RunEnd.DONE) return null
        if (score.events.any { it.kind == "wheel" }) return null
        val plan = score.plan ?: return null
        val milestones = plan.milestones.mapNotNull { m ->
            val steps = m.steps.filter { it.state == StepState.DONE || it.state == StepState.SKIPPED && it.branches.isNotEmpty() }
                .map { s -> s.copy(state = StepState.TODO, note = null, args = s.args.mapValues { (_, v) -> MindRedaction.scrubText(v) }) }
            if (steps.isEmpty()) null else m.copy(state = MilestoneState.TODO, steps = steps)
        }
        if (milestones.isEmpty()) return null
        val k = key(score.goals.first().text)
        if (k.isBlank()) return null
        return Recipe(k, score.goals.first().text.take(300), Plan(1, milestones, plan.done), (previous?.runs ?: 0) + 1, atMs)
    }

    /** A wheel can advise a later run, but it can never supply an executable plan. */
    fun after(book: Map<String, BookEntry>, score: Score, end: RunEnd, atMs: Long, usedRecipe: Boolean,
              moves: List<RouteMove> = emptyList()): Map<String, BookEntry> {
        if (score.goals.size != 1) return book
        val goal = score.goals.single().text
        val plain = key(goal)
        val wheel = moves.isNotEmpty() || score.events.any { it.kind == "wheel" }
        val old = book[plain] ?: book[routeKey(goal)]
        val k = if (old is Route || old == null && wheel) routeKey(goal) else plain
        val next = if (wheel) {
            // Do not persist the original request in a route or normalize contact details into an unredacted key.
            if (end == RunEnd.DONE && moves.isNotEmpty() && plain.isNotBlank() && MindRedaction.scrubText(plain) == plain &&
                MindRedaction.scrubText(goal) == goal && '@' !in goal && !phone.containsMatchIn(goal))
                Route(routeKey(goal), moves.take(RouteMove.LIMIT), (old?.runs ?: 0) + 1, atMs)
            else null
        } else compile(score, end, atMs, old as? Recipe)
        return when {
            next != null -> (book - k + (next.key to next)).entries.sortedByDescending { it.value.updatedAtMs }
                .take(MAX).associate { it.key to it.value }
            old is Route -> if (usedRecipe && (end == RunEnd.FAILED || end == RunEnd.UNCONFIRMED)) book - k else book
            usedRecipe || end == RunEnd.FAILED || end == RunEnd.UNCONFIRMED -> book - k
            else -> book
        }
    }

    private val phone = Regex("""(?:\d[\s()+.-]*){7,}""")

    fun encode(book: Map<String, BookEntry>): JSONArray = JSONArray(book.values.map { r ->
        val o = JSONObject().put("key", r.key).put("runs", r.runs).put("at", r.updatedAtMs)
        when (r) {
            is Recipe -> o.put("kind", "plan").put("goal", r.goal).put("plan", ScoreCodec.plan(r.plan))
            is Route -> o.put("kind", "route").put("moves", JSONArray(r.moves.map { it.json() }))
        }
    })

    fun decode(a: JSONArray?): Map<String, BookEntry> = (0 until (a?.length() ?: 0)).mapNotNull { i ->
        val o = a!!.optJSONObject(i) ?: return@mapNotNull null
        val k = o.optString("key").takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val runs = o.optInt("runs", 1)
        val at = o.optLong("at")
        when (o.optString("kind", "plan")) {
            "plan" -> {
                val plan = o.optJSONObject("plan")?.let { ScoreCodec.plan(it) } ?: return@mapNotNull null
                k to Recipe(k, o.optString("goal"), plan, runs, at)
            }
            "route" -> {
                val rows = o.optJSONArray("moves") ?: return@mapNotNull null
                val moves = (0 until minOf(rows.length(), RouteMove.LIMIT)).mapNotNull row@{ j ->
                    val m = rows.optJSONObject(j) ?: return@row null
                    RouteMove.of(m.optString("tool"), m.optString("app"), m.optString("name"),
                        m.optString("role"), m.optString("direction"))
                }
                if (moves.isEmpty() || !k.startsWith(ROUTE) && (MindRedaction.scrubText(k) != k || '@' in k || phone.containsMatchIn(k))) null
                // One saved with the request in plain words (5.4.0-rc.2 to rc.6) gets its fingerprint here.
                else routed(k).let { it to Route(it, moves, runs, at) }
            }
            else -> null
        }
    }.toMap()
}
