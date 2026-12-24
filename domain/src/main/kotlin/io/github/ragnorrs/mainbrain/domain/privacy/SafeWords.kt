package io.github.ragnorrs.mainbrain.domain.privacy

/**
 * Which words of a text may be sent: the ones shown to be ordinary, and no other.
 *
 * Turned this way round because a name nobody has recorded cannot be looked up. What is not known goes
 * out as a mark and comes back as it was written, so the cost of an unknown word is that the model reads
 * less, and never that a reader does.
 *
 * What it lets through is a name that is also an ordinary word, written small or opening a sentence, and
 * whatever [CommonWords] allows. **[verdict] is the whole of the judgement**, so a milder rule is a
 * change to it and to nothing else.
 */
class SafeWords(private val words: Words, private val common: CommonWords = CommonWords.NONE) {

    /** Where [text] holds a word that may not be sent, leaving out what is inside [taken]. */
    fun hiddenIn(text: String, taken: List<IntRange>): List<IntRange> {
        val covered = taken + IDENTIFIER.findAll(text).map { it.range }
        val runs = WordRuns.of(text).filter { run -> covered.none { run.range.first in it } }.toList()
        return joined(text, runs).mapNotNull { word -> hidden(text, word) }
    }

    /** Runs with one hyphen or apostrophe between them, which are one word as a dictionary counts. */
    private fun joined(text: String, runs: List<Written>): List<List<Written>> {
        val words = mutableListOf<MutableList<Written>>()
        runs.forEach { run ->
            val last = words.lastOrNull()?.last()
            val joins = last != null && run.range.first == last.range.last + 2 &&
                text[last.range.last + 1] in JOINERS
            if (joins) words.last() += run else words += mutableListOf(run)
        }
        return words
    }

    private fun hidden(text: String, parts: List<Written>): IntRange? {
        val whole = parts.first().range.first..parts.last().range.last
        val apart = parts.filterIndexed { at, part -> at == 0 || !ends(text, part) }
        val written = Written(whole, text.substring(whole), parts.first().opens)
        return whole.takeIf {
            val known = parts.size > 1 && words.about(written.folded).ordinary && verdict(written)
            !known && !apart.all(::verdict)
        }
    }

    /** Whether [part] is what English writes after an apostrophe, which says nothing about anybody. */
    private fun ends(text: String, part: Written): Boolean =
        text[part.range.first - 1] in APOSTROPHES && part.folded in CONTRACTIONS

    /** Whether [word] may be sent. */
    fun verdict(word: Written): Boolean {
        val facts = words.about(word.folded)
        return when {
            word.written.length == 1 || word.written in PromptWords.exact -> true
            word.dated && word.written in NAMED_MONTHS -> true
            facts == WordFacts.UNKNOWN -> allowed(word)
            !facts.ordinary -> false
            word.style == Style.SMALL -> true
            word.style == Style.ALL_CAPITALS -> !facts.name
            !word.opens -> !facts.name && !facts.noun
            facts.given -> common.mostlySmall(word.folded)
            else -> true
        }
    }

    /**
     * Whether the stored messages show an unknown [word] to be ordinary. Never one with a surname's
     * ending, and never in Georgian, which has no capitals to tell a name by.
     */
    private fun allowed(word: Written): Boolean {
        val judged = WordRuns.isIn(word.folded, Character.UnicodeScript.CYRILLIC) ||
            WordRuns.isIn(word.folded, Character.UnicodeScript.LATIN)
        return judged && NameEndings.all.none(word.folded::endsWith) && common.allows(word.folded)
    }

    private companion object {

        const val APOSTROPHES = "'\u2019"
        const val JOINERS = "-\u2011$APOSTROPHES"

        /** The months that are first names too, so that only a number beside one says which it is. */
        val NAMED_MONTHS = setOf("March", "April", "May", "June", "August")

        val CONTRACTIONS = setOf("s", "t", "re", "ll", "ve", "d", "m")

        /** An identifier of this build's own, which holds letters and says nothing. */
        val IDENTIFIER = Regex("(?i)\\b[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\\b")
    }
}

/** The word lists this rule is given, each a resource because Kotlin here holds no Russian. */
internal object PromptWords {

    /** What this build itself writes in a prompt and no dictionary has, in the exact spelling. */
    val exact: Set<String> = linesOf("prompt-words.txt").toSet()
}

/** How a surname and a patronymic end, and which endings are a woman's or a man's. */
internal object NameEndings {

    private val byKind = linesOf("name-endings.txt").map { it.split('|') }.groupBy({ it.first() }, { it.last() })

    val patronymic: List<String> = byKind.getValue("patronymic")
    val woman: List<String> = byKind.getValue("woman")
    val man: List<String> = byKind.getValue("man")
    val all: List<String> = byKind.values.flatten().distinct()
}

/** The lines of a resource that are neither blank nor a comment. */
internal fun linesOf(resource: String): List<String> =
    requireNotNull(SafeWords::class.java.getResourceAsStream("/$resource")) { "$resource is not packaged." }
        .bufferedReader().useLines { lines ->
            lines.map(String::trim).filter { it.isNotEmpty() && !it.startsWith("#") }.toList()
        }
