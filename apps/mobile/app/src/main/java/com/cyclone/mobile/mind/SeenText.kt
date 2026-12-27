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
    private data class Line(val where: String, val text: String, val before: String, val above: String = "")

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
        var higher = ""
        var before = ""
        for (text in texts) {
            if (lines.size >= MAX_LINES) return
            val line = Line(where, text.take(MAX_LINE), before.take(60), listOf(higher, before).filter { it.isNotBlank() }.joinToString(" / ") { it.take(40).trim() })
            higher = before
            before = text
            if (!known.add("$app\n$page\n${line.text}")) continue
            lines += line
            whole += same(line.text)
            for (figure in (figuresIn(line.text) + figuresIn(clocks(line.text))).distinct()) figures.getOrPut(figure.second) { mutableListOf() }.let { if (it.size < 12 && line !in it) it += line }
        }
    }

    /**
     * Every figure in [answer] was read on a screen by the phone itself, and at least one of them was not already in the owner's
     * own words ([goal]): what was asked was found out, not only repeated. An answer without such a figure is never settled here,
     * and neither is one with a lone digit in it ("open from 9, 25 euro"): a 9 stands on nearly every page, so nobody checked it.
     * With more than one figure each must also belong to what the answer says it belongs to: that both were read doesn't tell
     * which is which. One measure in two units, "322.4 m (1,058 ft)", is one figure when a page has it written in that same way,
     * and a length in words is the same as on a clock.
     */
    @Synchronized fun settles(said: String, goal: String): Boolean {
        val answer = clocks(said)
        listed(answer).takeIf { it.isNotEmpty() }?.let { items -> return items.all(::stoodWhole) }
        val asked = figuresIn(goal).map { it.second }.toSet()
        val told = figuresIn(answer).map { it.second }.distinct().filter { it !in asked }
        // A 5 alone says nothing; "5 million reviews" says itself what it is, and is looked for as such.
        if ((lone(AMOUNT.replace(answer) { m -> if (amountsIn(m.value).any(::named)) " " else m.value }) - lone(goal)).isNotEmpty()) return false
        if (told.isEmpty() || told.any { figures[it].isNullOrEmpty() }) return false
        val again = twice(answer).filter { pair -> figures[pair.first].orEmpty().any { pair in twice(it.text) } }.map { it.second }.toSet()
        val given = lone(goal)
        fun alone(text: String) = amountsIn(text).any { named(it) && figuresIn(it.shown).isEmpty() && (lone(it.shown) - given).isNotEmpty() }
        return (told - again).let { it.size == 1 && !alone(answer) || paired(answer, it, PART, ::alone) || paired(answer, it, SENTENCE, ::alone) || oneItem(answer, it) }
    }

    /**
     * All of it stands on one line, that of a single item, and every figure says itself what it is: "31 million views" is no
     * length and "2:25" no number of views, so nothing can have changed places. The line must be about what the answer names.
     */
    private fun oneItem(answer: String, told: List<String>): Boolean {
        val mine = kinds(answer, told) ?: return false
        val about = words(answer) - ofWhat(mine.keys)
        return figures[told.first()].orEmpty().any { line -> holds(line, mine) && words(line.text).count { it in about } >= 2 }
    }

    /** The figures of [text] by what they are of; null when one of [told] is a bare number, or when there are two of one kind. */
    private fun kinds(text: String, told: List<String>): Map<String, Set<String>>? = kindsIn(text).takeIf { mine ->
        mine.isNotEmpty() && mine.values.none { it.size > 1 } && figuresIn(text).map { it.second }.filter { it in told && ':' !in it }.all { f ->
            amountsIn(text).any { named(it) && f in figuresIn(it.shown).map { shown -> shown.second } } } }

    private fun holds(line: Line, mine: Map<String, Set<String>>): Boolean = kindsIn(clocks(line.text)).let { there -> mine.all { (kind, value) -> there[kind] == value } }

    /** Names in a numbered or quoted list are checked as they are: each one stood on a screen as a whole line of its own. */
    private fun stoodWhole(item: String): Boolean = same(item).let { it.isNotEmpty() && it in whole }
    private val whole = HashSet<String>()

    /**
     * Each figure stands on the screen beside a word that only its own part of the answer has, and beside no word of another part.
     * More figures in one part ("4.7 stars in 5 million reviews") must stand on one line, each with what it is of.
     */
    private fun paired(answer: String, told: List<String>, between: Regex, alone: (String) -> Boolean): Boolean {
        class Part(val figures: List<String>, val kinds: Map<String, Set<String>>?, val near: Set<String>)
        val parts = answer.split(between).mapNotNull { part ->
            val found = figuresIn(part).map { it.second }.filter { it in told }.distinct()
            if (found.isEmpty()) return@mapNotNull if (alone(part)) return false else null
            val kinds = if (found.size > 1 || alone(part)) kinds(part, told) ?: return false else null
            // What a figure is of ("views") names no thing.
            Part(found, kinds, near(part) - ofWhat(kinds?.keys.orEmpty()))
        }
        return parts.withIndex().all { (i, part) ->
            val others = parts.filterIndexed { j, other -> j != i && other.figures != part.figures }.flatMap { it.near }.toSet()
            val own = part.near - others
            val foreign = others - part.near
            own.isNotEmpty() && figures[part.figures.first()].orEmpty().any { line ->
                // In a table the name of a value is the line before it; a line with a name of its own needs no other.
                val said = near(line.text)
                val beside = if (said.any { it in own || it in foreign }) said else near(line.before)
                val page = near(line.where)
                (part.kinds == null || holds(line, part.kinds)) &&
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
        return out.values.toList() + twins(answer)
    }

    /**
     * An item of the answer that stood on one page in more than one place, each with what stood right above it. "The first that is
     * no advertisement" can carry the same name as the advertisement over it: told of one place only, the final check doubted a
     * right answer. An item is told apart by the words it begins with; a row and its own loose piece are one place.
     */
    private fun twins(answer: String): List<String> {
        val said = " " + same(answer) + " "
        fun title(text: String): String {
            val words = same(text.take(120)).split(" ")
            return (minOf(words.size, 12) downTo 2).map { words.take(it).joinToString(" ") }.firstOrNull { it.length >= 8 && " $it " in said }.orEmpty()
        }
        return lines.groupBy { it.where }.flatMap { (where, there) -> there.groupBy { title(it.text) }.filterKeys { it.isNotEmpty() }.map { (title, found) ->
            Triple(where, title, found.filter { a -> found.none { b -> b !== a && a.text != b.text && a.text in b.text } }) } }
            .filter { it.third.size in 2..4 }.sortedByDescending { it.second.length }.distinctBy { it.second }.take(2)
            .map { (where, title, found) -> "\"$title\": in ${found.size} places on one page ($where), in this order: " +
                found.joinToString("; ") { if (it.above.isBlank()) "at the top" else "below \"${it.above}\"" } }
    }

    /**
     * Where each amount in [answer] stands among the amounts of the same thing the phone read in the same app: how many there
     * were, which stood above it and what came next. "The most views of fifteen" can't be seen on any one page, and neither can
     * the one that had more and was left out. It says what was read, not whether the answer is right. Only where the owner or the
     * answer speaks of a first place: beside "how high are these two" the same count made a sure reader doubt a right answer.
     * And not where the owner named the contenders: of "Firefox, Brave and Opera" each figure is proven by itself, while every
     * other app on those pages with a higher one said nothing against the answer and still had it doubted.
     */
    @Synchronized fun standing(answer: String, goal: String = answer): List<String> = if (!ranks(goal) && !ranks(answer) || contenders(goal, answer)) emptyList() else amountsIn(answer).distinctBy { it.value to it.unit }.take(3).mapNotNull { told ->
        val home = lines.firstOrNull { l -> amountsIn(l.text).any { it.unit == told.unit && it.value.compareTo(told.value) == 0 } } ?: return@mapNotNull null
        val app = home.where.substringBefore(", ")
        val read = lines.filter { it.where.substringBefore(", ") == app }
            .flatMap { l -> amountsIn(l.text).filter { it.unit == told.unit }.distinctBy { it.value }.map { it to l.text } }
            .groupBy { it.first.value.stripTrailingZeros() }
            // The same item often stands there twice: whole, and as a loose piece of its own words.
            .flatMap { (_, same) -> same.distinctBy { it.second }.let { all -> all.filter { a -> all.none { b -> b !== a && b.second != a.second && a.second in b.second } } } }
        if (read.size < MIN_AMONG) return@mapNotNull null
        val above = read.filter { it.first.value > told.value }.sortedByDescending { it.first.value }
        val below = read.filter { it.first.value < told.value }.sortedByDescending { it.first.value }
        "${told.shown}: $AMONG ${read.size} amounts of this kind it read in $app during this task, " +
            (if (above.isEmpty()) "none is higher" else "${above.size} higher (" + above.take(2).joinToString("; ") { "\"${around(it.first.shown, it.second)}\"" } + ")") + ", " +
            (if (below.isEmpty()) "none is lower" else "${below.size} lower (the next is ${below.first().first.shown})")
    }

    private fun around(what: String, text: String): String {
        val at = text.indexOf(what).coerceAtLeast(0)
        return text.substring((at - 60).coerceAtLeast(0), (at + what.length + 60).coerceAtMost(text.length)).trim()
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
        const val AMONG = "by the phone's own count, of"
        /** Fewer than this is no list to be the most or the least of. */
        private const val MIN_AMONG = 3
        private const val MAX_LINES = 8_000
        private const val MAX_LINE = 600
        private const val MAX_CHECKED = 14
        private val ADDRESS = Regex("(?i)(?:https?://)?(?:[\\w-]+\\.)+[a-z]{2,}(?:/\\S*)?")
        private val FIGURE = Regex("\\d(?:[\\d.,:/\\u00a0\\u202f]*\\d)?")
        private val LIST_NUMBER = Regex("(?m)^\\s*\\d[.)]\\s")
        private val NAME = Regex("(?<![\\p{L}\\p{N}])\\p{Lu}[\\p{L}'-]{2,}(?:\\s\\p{Lu}[\\p{L}'-]+)*")

        /** Where one part of an answer ends and the next begins; not at the point or comma inside a figure. */
        private val PART = Regex("[;\\n]|[.,!?](?=\\s|$)|\\s(?:and|en|und|et|y|while|terwijl)\\s", RegexOption.IGNORE_CASE)

        private val SENTENCE = Regex("[;\\n]|[.!?](?=\\s|$)")

        /** "5 million reviews" and not "5 m": an amount with a word for what it is of. */
        private fun named(a: Amount): Boolean = a.unit.length > 1

        private fun ofWhat(units: Set<String>): Set<String> = if (units.isEmpty()) emptySet() else units + units.map { it + "s" } + SCALE.keys

        private fun kindsIn(text: String): Map<String, Set<String>> = (amountsIn(text).filter(::named).map { it.unit to it.value.stripTrailingZeros().toPlainString() } +
            figuresIn(text).filter { ':' in it.second }.map { "a clock" to it.second }).groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }

        /** Words that stand beside anything, so that they tell nothing apart. */
        private val SMALL = ("is in of at to by on an it as or be the has had have was were are for with from per and een de het van op om te en of is " +
            "heeft had was zijn met uit bij der die das den ist hat von mit im am el la los las le les des du est son un una une").split(' ').toSet()

        internal class Amount(val value: java.math.BigDecimal, val unit: String, val shown: String)

        private val AMOUNT = Regex("([€$£])?\\s?(?<![\\p{L}\\d.,:/])(\\d(?:[\\d.,\\u00a0\\u202f]*\\d)?)(?![\\d:/])(?:\\s?(K|M|B|bn|(?:mln|mrd|mio|thousand|million|billion|duizend|miljoen|miljard|tausend|millionen|milliarden|millions?|milliards?|millones)\\b\\.?)(?![\\p{Ll}]))?(?:\\s?(%|€|\\p{L}+))?")
        private val SCALE = mapOf("k" to 3, "thousand" to 3, "duizend" to 3, "tausend" to 3, "m" to 6, "mln" to 6, "mio" to 6, "million" to 6, "millions" to 6,
            "miljoen" to 6, "millionen" to 6, "millones" to 6, "b" to 9, "bn" to 9, "mrd" to 9, "billion" to 9, "miljard" to 9, "milliarden" to 9, "milliard" to 9, "milliards" to 9)
        private val MONEY = mapOf("euro" to "€", "euros" to "€", "eur" to "€", "dollar" to "$", "dollars" to "$", "usd" to "$", "pound" to "£", "pounds" to "£", "gbp" to "£")

        /** "1 hour, 12 minutes" is one length in two amounts, so parts of a time are never compared by themselves. */
        private val TIME = ("hour hours hr hrs h minute minutes min mins second seconds sec secs s day days week weeks month months year years am pm " +
            "uur uren minuut minuten seconde seconden dag dagen weken maand maanden jaar jaren stunde stunden sekunde sekunden tag tage woche wochen monat " +
            "monate jahr jahre heure heures seconde secondes jour jours semaine semaines mois an ans hora horas minutos segundos dia dias mes meses ano anos").split(' ').toSet()

        /** Amounts that say what they are of: "6.6 million views", "€ 12,50", "4.8 stars". A bare number is of nothing. */
        internal fun amountsIn(text: String): List<Amount> = AMOUNT.findAll(text).mapNotNull { m ->
            val (sign, figure, scale, word) = m.destructured
            val said = word.lowercase()
            val unit = when {
                sign.isNotEmpty() -> sign
                said in MONEY -> MONEY.getValue(said)
                said.isEmpty() || said in SMALL || said in TIME -> return@mapNotNull null
                said.length > 3 -> said.removeSuffix("s")
                else -> said
            }
            val value = plain(figure).toBigDecimalOrNull() ?: return@mapNotNull null
            Amount(value.movePointRight(SCALE[scale.lowercase().removeSuffix(".")] ?: 0), unit, m.value.trim())
        }.toList()

        private val FIRST_PLACE = Regex("(?<!\\p{L})(?:(?!(?:late|fore|inter|requ|hon|mod|harv|conqu|arr|prot|sugg|cont|dig|inv|man|laat|eer)(?:e?st|ste)(?!\\p{L}))\\p{L}{3,}(?:est|ste|sten|stes)|best|beste|most|least|" +
            "(?:le|la|les|el|los|las|il|i|gli)\\s(?:plus|moins|más|mas|menos|più|meno)|meilleure?s?|pire|mejor(?:es)?|peor(?:es)?|mayor|menor|top)(?!\\p{L})", RegexOption.IGNORE_CASE)

        /** Whether the words speak of the most, the cheapest, the highest of something. */
        internal fun ranks(words: String): Boolean = FIRST_PLACE.containsMatchIn(words)

        private val WORD = Regex("[\\p{L}\\p{N}]+(?:['’.-][\\p{L}\\p{N}]+)*")
        private val BESIDE = Regex("(?:[\\s,/&+]|(?<!\\p{L})(?:and|or|vs|versus|the|en|of|de|het|und|oder|der|die|das|et|ou|le|la|les|y|o|el|los|las)(?!\\p{L})\\.?)+", RegexOption.IGNORE_CASE)

        /**
         * Whether [goal] itself lists the things to choose from: two names or more, one right after the other ("Firefox, Brave and Opera",
         * "the Pixel 8 or the Pixel 9"), that the answer speaks of too. A name is what has a capital in either.
         */
        internal fun contenders(goal: String, answer: String): Boolean {
            fun tokens(s: String) = WORD.findAll(s).map { it.value.lowercase() }.toSet()
            val names = (namesIn(goal) + NAME.findAll(answer).map { it.value })
                .flatMap(::tokens).toSet() - SMALL
            val told = tokens(answer)
            // The words of the owner that name something, with a number behind it when there is one.
            val found = mutableListOf<IntRange>()
            for (word in WORD.findAll(goal)) {
                val w = word.value.lowercase()
                val joined = found.lastOrNull()?.takeIf { goal.substring(it.last + 1, word.range.first).isBlank() }
                val name = w in names && w in told
                if (joined != null && (name || w.all(Char::isDigit))) found[found.lastIndex] = joined.first..word.range.last
                else if (name) found += word.range
            }
            return found.zipWithNext().any { (a, b) ->
                BESIDE.matches(goal.substring(a.last + 1, b.first)) && goal.substring(a).lowercase() != goal.substring(b).lowercase()
            }
        }

        private val TWICE = Regex("(?<![\\p{L}\\d.,:/])(\\d(?:[\\d.,\\u00a0\\u202f]*\\d)?)[\\s\\u00a0\\u202f]?[\\p{L}°²³]{1,14}[\\s\\u00a0\\u202f]?\\((\\d(?:[\\d.,\\u00a0\\u202f]*\\d)?)[\\s\\u00a0\\u202f]?[\\p{L}°²³]{1,14}\\)")

        private const val AND = "[\\s\\u00a0,]*(?:(?:and|en|und|et|y|e)\\s)?\\s*"
        private val LENGTH = Regex("(?<![\\p{L}\\d.,:/])(?:(\\d{1,3})\\s?(?:h|hrs?|hours?|uur|uren|stunden?|heures?|horas?)\\b$AND)?(?:(\\d{1,2})\\s?(?:m|mins?|minutes?|minuut|minuten?|minutos?)\\b)(?:$AND(\\d{1,2})\\s?(?:s|secs?|seconds?|seconden?|sekunden?|secondes?|segundos?)\\b)?", RegexOption.IGNORE_CASE)

        /** "2 minutes, 25 seconds" is 2:25, and "1 hour, 28 minutes" is 1:28:00. A length of one part stays as it is. */
        internal fun clocks(text: String): String = LENGTH.replace(text) { m ->
            val (h, min, s) = m.destructured
            if (h.isEmpty() && s.isEmpty()) m.value
            else if (h.isEmpty()) "$min:${s.padStart(2, '0')}" else "$h:${min.padStart(2, '0')}:${s.padStart(2, '0')}"
        }

        /** "322.4 m (1,058 ft)": a figure, and the same measure once more in brackets. */
        private fun twice(text: String): List<Pair<String, String>> = TWICE.findAll(text).map { plain(it.groupValues[1]) to plain(it.groupValues[2]) }.filter { it.first != it.second }.toList()

        private fun near(s: String): Set<String> = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { w -> w.count(Char::isLetter) >= 2 && w !in SMALL }.toSet()

        /** Letters and figures only, so that a quote or a full stop makes no difference. */
        private fun same(s: String): String = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.joinToString(" ")

        private val ITEM = Regex("(?:^|[\\s:;,(])(\\d{1,2})[.)]\\s+")

        /**
         * The items of "1) one, 2) two, 3) three" when that is all the answer lists: numbered from one without a gap, short enough
         * for a name, and without amounts, which need a check of what they belong to. Empty for any other answer.
         */
        internal fun listed(answer: String): List<String> {
            val marks = ITEM.findAll(answer).toList()
            if (marks.size < 2 || marks.withIndex().any { (i, m) -> m.groupValues[1].toInt() != i + 1 }) return emptyList()
            val items = marks.mapIndexed { i, m ->
                val rest = answer.substring(m.range.last + 1, marks.getOrNull(i + 1)?.range?.first ?: answer.length)
                // After the last item the answer may go on with a sentence of its own.
                (if (i == marks.lastIndex) rest.split(Regex("[.;]\\s|\\n|[.;]$")).first() else rest).trim().trim(',', ';', '.', ' ', '"', '“', '”', '\'', '‘', '’')
            }
            return items.takeIf { all -> all.all { it.length in 1..90 && figuresIn(it).isEmpty() } }.orEmpty()
        }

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
