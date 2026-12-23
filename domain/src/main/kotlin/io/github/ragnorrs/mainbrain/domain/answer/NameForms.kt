package io.github.ragnorrs.mainbrain.domain.answer

import java.text.Normalizer

/**
 * Whether one way of writing a person's name may replace another.
 *
 * Knows no language's grammar. What it holds is that an edit touches a name and nothing beside it,
 * and that the result is either the same words with other endings or a name the material stores.
 * **Who is meant is the model's to judge where the two are in different scripts, or where a short
 * form stood alone**: nothing here can tell a rendering of one name from a rendering of another.
 */
internal object NameForms {

    /**
     * What may stand in place of [written], given that the model would write [correct] and takes the
     * person for [stored], or null to leave the name alone.
     *
     * A stored name in a script that does not decline has one form, so it is taken from the store and
     * not from the model, which knows whose name it is more reliably than it copies it.
     */
    fun settled(written: String, correct: String, stored: String?): String? {
        val person = stored?.trim()?.split(BLANKS)
        val name = if (stored != null && stored.none { it.isLetter() && !isLatin(it) }) stored.trim() else correct
        val from = written.trim().split(BLANKS)
        val to = name.split(BLANKS)
        // A name goes wrong by being left as it is stored, so one that carries an ending keeps it.
        val undone = to == person && from != to && inflects(from, to) && !name.any(::isLatin)
        val ends = written.last().isLetter() && (name == stored?.trim() || name.last().isLetter())
        return name.takeIf {
            ends && nameAlone(from, to) && !undone &&
                (inflects(from, to) || (person != null && restores(person, from, to)))
        }
    }

    /**
     * Whether [from] is a name and nothing beside it: a word of the sentence taken along would be lost.
     * More words written small than the name has are the sentence's own.
     */
    private fun nameAlone(from: List<String>, to: List<String>): Boolean =
        from.size <= LONGEST && from.first().first().isUpperCase() && from.last().first().isUpperCase() &&
            from.count { it.first().isLowerCase() } <= to.count { it.first().isLowerCase() }

    /**
     * Whether [to] is the stored [name] whole, in any case where its script declines.
     *
     * Where what it replaces is a name of several words in the same script, one word at least has to be
     * the stored one, so that a full name never becomes one it shares nothing with.
     */
    private fun restores(name: List<String>, from: List<String>, to: List<String>): Boolean =
        (to == name || inflects(name, to)) &&
            (from.size < 2 || !sameScript(from, name) || from.any { a -> name.any { b -> kin(a, b) } })

    /** One word of two names being the same word, whatever ending either carries. */
    private fun kin(a: String, b: String): Boolean =
        a == b || inflectsTo(a, b) || (b.all(::isLatin) && b.length > SHORTEST_STEM && a.startsWith(b))

    private fun sameScript(a: List<String>, b: List<String>): Boolean =
        a.any { word -> word.any(::isLatin) } == b.any { word -> word.any(::isLatin) }

    /**
     * Whether [to] is [from] with other endings, in a script that declines.
     *
     * A word too short to be told from another by its stem counts only beside one that can be.
     */
    private fun inflects(from: List<String>, to: List<String>): Boolean {
        val changed = from.zip(to).filter { (a, b) -> a != b }
        return from.size == to.size &&
            changed.all { (a, b) -> a.first().isUpperCase() && b.first().isUpperCase() } &&
            changed.all { (a, b) -> inflectsTo(a, b) || (a.length <= SHORT && shares(a, b, stem = 1, cut = SHORT)) } &&
            (changed.isEmpty() || changed.any { (a, b) -> a.length > SHORTEST_STEM && inflectsTo(a, b) })
    }

    /** Part by part, so that each half of a hyphenated name takes an ending of its own. */
    private fun inflectsTo(from: String, to: String): Boolean {
        val a = PARTS.findAll(from).map { it.value }.toList()
        val b = PARTS.findAll(to).map { it.value }.toList()
        return a.size == b.size && a.zip(b).all { (x, y) ->
            x == y || shares(x, y, stem = SHORTEST_STEM, cut = 1) || shares(x, y, stem = SHORTEST_STEM + 1, cut = 2)
        }
    }

    /** Whether two words share [stem] letters or more, all but [cut] of the shorter one, and a short ending. */
    private fun shares(from: String, to: String, stem: Int, cut: Int): Boolean {
        if ((from + to).any { !it.isLetter() || isLatin(it) }) return false
        val a = folded(from)
        val b = folded(to)
        val shared = a.commonPrefixWith(b).length
        return shared >= maxOf(stem, minOf(a.length, b.length) - cut) && maxOf(a.length, b.length) - shared <= ENDING
    }

    /** Lower case and without marks, because an ending can cost a letter the mark it carried. */
    private fun folded(word: String): String =
        Normalizer.normalize(word.lowercase(), Normalizer.Form.NFD).filter { it.isLetter() }

    fun isLatin(letter: Char): Boolean =
        letter.isLetter() && Character.UnicodeScript.of(letter.code) == Character.UnicodeScript.LATIN

    private val BLANKS = Regex("\\s+")

    /** A word's runs of letters and the marks between them, each on its own. */
    private val PARTS = Regex("\\p{L}+|[^\\p{L}]+")

    /** The most words a name being corrected runs to. */
    private const val LONGEST = 4

    /** The fewest letters two forms of one word share, and the longest ending either may carry. */
    private const val SHORTEST_STEM = 2
    private const val ENDING = 3

    /** A name this short can lose all but its first letter to an ending. */
    private const val SHORT = 3
}
