package io.github.ragnorrs.mainbrain.domain.privacy

import io.github.ragnorrs.mainbrain.domain.language.LanguageName
import io.github.ragnorrs.mainbrain.domain.language.Languages
import io.github.ragnorrs.mainbrain.domain.language.WordFacts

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
class SafeWords(private val languages: Languages, private val common: CommonWords = CommonWords.NONE) {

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
            val known = parts.size > 1 && languages.about(written.folded).ordinary && verdict(written)
            !known && !apart.all(::verdict)
        }
    }

    /** Whether [part] is what its language writes after an apostrophe, which says nothing about anybody. */
    private fun ends(text: String, part: Written): Boolean =
        text[part.range.first - 1] in APOSTROPHES && part.folded in languages.of(part.folded)?.contractions.orEmpty()

    /** Whether [word] may be sent. */
    fun verdict(word: Written): Boolean {
        val facts = languages.about(word.folded)
        return when {
            word.written.length == 1 || word.written in PromptWords.exact -> true
            word.dated && word.written in PromptWords.monthsAlsoNames -> true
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
     * ending, and never in a language with no capitals to tell a name by.
     */
    private fun allowed(word: Written): Boolean {
        val language = languages.of(word.folded)?.takeIf { it.capitalsTell } ?: return false
        return language.nameEndings.all.none(word.folded::endsWith) && common.allows(word.folded)
    }

    private companion object {

        const val APOSTROPHES = "'\u2019"
        const val JOINERS = "-\u2011$APOSTROPHES"

        /** An identifier of this build's own, which holds letters and says nothing. */
        val IDENTIFIER = Regex("(?i)\\b[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\\b")
    }
}

/** What this build itself writes in a prompt, which is in English whatever language the messages are in. */
internal object PromptWords {

    /** What no dictionary has, in the exact spelling. */
    val exact: Set<String> = LanguageName.ENGLISH.lines("prompt-words").toSet()

    /** The months that are first names too, so that only a number beside one says which it is. */
    val monthsAlsoNames: Set<String> = LanguageName.ENGLISH.lines("months-also-names").toSet()
}
