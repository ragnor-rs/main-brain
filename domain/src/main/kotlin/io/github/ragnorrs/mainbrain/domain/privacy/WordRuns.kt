package io.github.ragnorrs.mainbrain.domain.privacy

import java.text.Normalizer

/** How a word is written. */
enum class Style { SMALL, CAPITAL, ALL_CAPITALS }

/** A word at [range] as it is [written], whether it [opens] a sentence, and whether a number is beside it. */
class Written(val range: IntRange, val written: String, val opens: Boolean, val dated: Boolean = false) {

    val style: Style = when {
        written.none(Char::isUpperCase) -> Style.SMALL
        written.length > 1 && written.none(Char::isLowerCase) -> Style.ALL_CAPITALS
        else -> Style.CAPITAL
    }

    val folded: String = Normalizer.normalize(written, Normalizer.Form.NFC).lowercase()
}

/** A text cut into words, which are its runs of letters. */
object WordRuns {

    fun of(text: String): Sequence<Written> =
        RUN.findAll(text).map { Written(it.range, it.value, opens(text, it.range.first), dated(text, it.range)) }

    /** Whether the only script [word] uses is [script]. */
    fun isIn(word: String, script: Character.UnicodeScript): Boolean =
        word.all { !it.isLetter() || Character.UnicodeScript.of(it.code) == script }

    /**
     * Whether what stands at [at] opens a sentence: the first thing on a line, or after a mark that
     * ends or introduces one. A dash or a bullet counts only where it opens the line itself.
     */
    private fun opens(text: String, at: Int): Boolean {
        var before = at - 1
        while (before >= 0 && text[before] in " \t\u00A0*_~") before--
        return before < 0 || text[before] in OPENERS || (text[before] in BULLETS && startsLine(text, before))
    }

    private fun startsLine(text: String, at: Int): Boolean =
        text.substring(0, at).substringAfterLast('\n').isBlank()

    private fun dated(text: String, at: IntRange): Boolean =
        isNumber(text, at.first - 1, -1) || isNumber(text, at.last + 1, 1)

    private fun isNumber(text: String, from: Int, step: Int): Boolean =
        text.getOrNull(from) == ' ' && text.getOrNull(from + step)?.isDigit() == true

    private val RUN = Regex("\\p{L}[\\p{L}\\p{M}]*")
    private const val OPENERS = "\n\r.!?\u2026:;([|"
    private const val BULLETS = "-\u2022\u2013\u2014#>"
}
