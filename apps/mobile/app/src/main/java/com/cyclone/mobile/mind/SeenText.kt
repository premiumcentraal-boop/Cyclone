package com.cyclone.mobile.mind

/**
 * Driver 9.7: what stood on the screens of this run, so that an answer can be checked against it at the end.
 *
 * The final check sees one page, the last one. A task that looks up three things ends with two of them out of sight, and a right
 * answer was doubted, done over and reported as "please check". The phone read those pages itself, so it can say of every figure
 * and name in the answer where it stood, and also that one stood nowhere. Kept in memory for the run only; the caller never hands
 * over a page with a password on it.
 */
class SeenText {
    private data class Line(val where: String, val text: String, val before: String)

    private val lines = mutableListOf<Line>()
    private val known = HashSet<String>()
    private val figures = HashMap<String, MutableList<Line>>()
    private var address: Pair<String, String>? = null

    /** One screen: the app, what its fields hold (a browser's address is one of them) and its lines of text, top to bottom. */
    @Synchronized fun read(app: String, fields: Collection<String>, texts: List<String>) {
        (fields + texts).firstOrNull { ADDRESS.matches(it.trim()) }?.let { address = app to it.trim().removePrefix("https://").removePrefix("www.").take(90) }
        // A browser hides its address while the page scrolls: the last one seen still holds there.
        val page = address?.takeIf { it.first == app }?.second
        // Without an address the first words on the page tell best which one it is.
        val where = app + (page ?: texts.firstOrNull { t -> t.count(Char::isLetter) >= 3 }?.take(60)?.let { "page with \"$it\"" })?.let { ", $it" }.orEmpty()
        var before = ""
        for (text in texts) {
            if (lines.size >= MAX_LINES) return
            val line = Line(where, text.take(MAX_LINE), before.take(60))
            before = text
            if (!known.add("$app\n$page\n${line.text}")) continue
            lines += line
            for (figure in figuresIn(line.text)) figures.getOrPut(figure.second) { mutableListOf() }.let { if (it.size < 12 && line !in it) it += line }
        }
    }

    /**
     * Every figure in [answer] was read on a screen by the phone itself, and at least one of them was not already in the owner's
     * own words ([goal]): what was asked was found out, not only repeated. An answer without such a figure is never settled here,
     * and neither is one with a lone digit in it ("open from 9, 25 euro"): a 9 stands on nearly every page, so nobody checked it.
     * With more than one figure each must also belong to what the answer says it belongs to: that both were read doesn't tell
     * which is which.
     */
    @Synchronized fun settles(answer: String, goal: String): Boolean {
        val asked = figuresIn(goal).map { it.second }.toSet()
        val told = figuresIn(answer).map { it.second }.distinct().filter { it !in asked }
        if ((lone(answer) - lone(goal)).isNotEmpty()) return false
        if (told.isEmpty() || told.any { figures[it].isNullOrEmpty() }) return false
        return told.size == 1 || paired(answer, told)
    }

    /** Each figure stands on the screen beside a word that only its own part of the answer has, and beside no word of another part. */
    private fun paired(answer: String, told: List<String>): Boolean {
        val parts = answer.split(PART).map { part -> figuresIn(part).map { it.second }.filter { it in told } to near(part) }.filter { it.first.isNotEmpty() }
        if (parts.any { it.first.distinct().size > 1 }) return false
        return parts.withIndex().all { (i, part) ->
            val others = parts.filterIndexed { j, other -> j != i && other.first != part.first }.flatMap { it.second }.toSet()
            val own = part.second - others
            val foreign = others - part.second
            own.isNotEmpty() && figures[part.first.first()].orEmpty().any { line ->
                // In a table the name of a value is the line before it; a line with a name of its own needs no other.
                val said = near(line.text)
                val beside = if (said.any { it in own || it in foreign }) said else near(line.before)
                val page = near(line.where)
                beside.none { it in foreign } && (beside.any { it in own } || page.any { it in own } && page.none { it in foreign })
            }
        }
    }

    /** What of [answer] the phone read, one line for each figure and name; empty when there is nothing in it to check. */
    @Synchronized fun proof(answer: String, goal: String = ""): List<String> {
        val asked = figuresIn(goal).map { it.second }.toSet()
        val about = words(answer)
        // One figure can belong to two things (both rated 4.8), so the two places that fit the answer best are named.
        fun best(found: List<Line>): List<Line> = found.sortedByDescending { l -> words(l.where + " " + l.before + " " + l.text).count { it in about } }
            .distinctBy { it.where }.take(2)
        val out = LinkedHashMap<String, String>()
        for ((shown, key) in figuresIn(answer).take(MAX_CHECKED)) out.getOrPut(shown) {
            // The two numbers of a sum come from the owner; that no screen showed them says nothing against the answer.
            best(figures[key].orEmpty()).let { if (it.isEmpty() && key in asked) "$shown: $ASKED" else say(shown, it) }
        }
        for (name in namesIn(answer)) {
            if (out.size >= MAX_CHECKED) break
            val whole = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(name) + "(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
            // Only a name that was found is worth a line: the answer may well call something by another word than the page did.
            best(lines.filter { whole.containsMatchIn(it.text) || whole.containsMatchIn(it.where.replace('_', ' ')) }).take(1).takeIf { it.isNotEmpty() }?.let { out.getOrPut(name) { say(name, it) } }
        }
        return out.values.toList()
    }

    private fun say(what: String, found: List<Line>): String =
        "$what: " + if (found.isEmpty()) NOWHERE else found.joinToString("; also ") { place(what, it) }

    private fun place(what: String, line: Line): String {
        val at = line.text.indexOf(what, ignoreCase = true).coerceAtLeast(0)
        val part = line.text.substring((at - 50).coerceAtLeast(0), (at + what.length + 50).coerceAtMost(line.text.length)).trim()
        // In a table the name of a value is the line before it.
        return "${line.where}: \"" + (if (part.length < 40 && line.before.isNotBlank()) "${line.before} / " else "") + "$part\""
    }

    companion object {
        const val NOWHERE = "on no screen the phone read as text (it can be worked out, rounded, or seen in a picture)"
        const val ASKED = "in the owner's own words for this task"
        private const val MAX_LINES = 8_000
        private const val MAX_LINE = 600
        private const val MAX_CHECKED = 14
        private val ADDRESS = Regex("(?i)(?:https?://)?(?:[\\w-]+\\.)+[a-z]{2,}(?:/\\S*)?")
        private val FIGURE = Regex("\\d(?:[\\d.,:/\\u00a0\\u202f]*\\d)?")
        private val LIST_NUMBER = Regex("(?m)^\\s*\\d[.)]\\s")
        private val NAME = Regex("(?<![\\p{L}\\p{N}])\\p{Lu}[\\p{L}'-]{2,}(?:\\s\\p{Lu}[\\p{L}'-]+)*")

        /** Where one part of an answer ends and the next begins; not at the point or comma inside a figure. */
        private val PART = Regex("[;\\n]|[.,!?](?=\\s|$)|\\s(?:and|en|und|et|y|while|terwijl)\\s", RegexOption.IGNORE_CASE)

        /** Words that stand beside anything, so that they tell nothing apart. */
        private val SMALL = ("is in of at to by on an it as or be the has had have was were are for with from per and een de het van op om te en of is " +
            "heeft had was zijn met uit bij der die das den ist hat von mit im am el la los las le les des du est son un una une").split(' ').toSet()

        private fun near(s: String): Set<String> = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { w -> w.count(Char::isLetter) >= 2 && w !in SMALL }.toSet()

        private fun words(s: String): Set<String> = s.lowercase().split(Regex("[^\\p{L}]+")).filter { it.length >= 4 }.toSet()

        /** Each figure of two digits or more: as it is written, and in one form for "4,805.59", "4.805,59" and "4805.59". */
        internal fun figuresIn(text: String): List<Pair<String, String>> = FIGURE.findAll(text).map { it.value }
            .filter { f -> f.count(Char::isDigit) >= 2 }.map { it to plain(it) }.distinct().toList()

        /** Digits that stand alone, apart from the numbers in front of the items of a list. */
        private fun lone(text: String): Set<String> = FIGURE.findAll(text.replace(LIST_NUMBER, "")).map { it.value }.filter { it.length == 1 }.toSet()

        internal fun plain(figure: String): String {
            val f = figure.replace("\u00a0", "").replace("\u202f", "")
            if (':' in f || '/' in f) return f
            val last = f.indexOfLast { it == '.' || it == ',' }
            if (last < 0) return f
            val kinds = f.filter { it == '.' || it == ',' }.toSet().size
            // Three digits after the only kind of separator: thousands. Otherwise the last one is the decimal point.
            val decimal = if (kinds == 1 && f.length - last - 1 == 3) -1 else last
            return buildString { f.forEachIndexed { i, c -> if (c.isDigit()) append(c) else if (i == decimal) append('.') } }
        }

        /** The same figures, and some: two answers that say the same. */
        fun sameFigures(one: String?, other: String?): Boolean {
            val a = figuresIn(one.orEmpty()).map { it.second }.toSet()
            return a.isNotEmpty() && a == figuresIn(other.orEmpty()).map { it.second }.toSet()
        }

        /** Words with a capital, but not a lone one that only begins a sentence. */
        internal fun namesIn(text: String): List<String> = NAME.findAll(text)
            .filter { m -> ' ' in m.value || text.take(m.range.first).trimEnd().let { it.isNotEmpty() && it.last() !in ".!?:\n" } }
            .map { it.value }.distinct().toList()
    }
}
