package io.github.ragnorrs.mainbrain.domain.privacy

import io.github.ragnorrs.mainbrain.domain.language.NameCase

/** What a mark stands for, and the letter that says so. */
enum class MarkKind(val letter: Char) {
    PERSON('N'),
    EMAIL('E'),
    PHONE('T'),

    /** A link or a handle, told apart so that a model can keep to what it is asked about links. */
    LINK('L'),

    /** A word nothing shows to be ordinary, which may be a name. */
    WORD('W'),
}

enum class NamePart(val written: String) { GIVEN("given"), FAMILY("family") }

/**
 * What stands in a request where a person, an address, a number or an unknown word was: `[N1]`,
 * `[N1 given]`, `[N1 family:gen]`, `[W3]`.
 *
 * [cases] holds more than one where the form written could be either, and none for the nominative or
 * a name that does not decline.
 */
data class Mark(
    val kind: MarkKind,
    val number: Int,
    val part: NamePart? = null,
    val cases: List<NameCase> = emptyList(),
) {
    val written: String = buildString {
        append('[').append(kind.letter).append(number)
        part?.let { append(' ').append(it.written) }
        if (cases.isNotEmpty()) append(':').append(cases.joinToString("/") { it.written })
        append(']')
    }

    companion object {

        /**
         * A mark as a model may write one back: any letter case, spaces inside, a look-alike letter, and
         * anything after its number that is not part of a mark, which is passed over.
         */
        val PATTERN = Regex("\\[$INSIDE(?:[\\s:,/]$TAIL)?]", RegexOption.IGNORE_CASE)

        /** Several marks in one pair of brackets, which stand for each of them. */
        val JOINED = Regex("\\[$INSIDE(?:\\s*[,;]\\s*$INSIDE)+\\s*]", RegexOption.IGNORE_CASE)

        /** What is left of a mark where a reply was cut off inside one. */
        val CUT = Regex("\\[\\s*[$LETTERS]\\s*(?:\\d{1,$DIGITS}(?:[\\s:,/]$TAIL)?)?$", RegexOption.IGNORE_CASE)

        /** The same with a bracket lost, which is forgiven only in what a tool is asked with. */
        val LOOSE = Regex("\\[$INSIDE(?:\\s*])?|(?<![\\p{L}\\p{N}])$INSIDE\\s*]", RegexOption.IGNORE_CASE)

        /** The start of a mark that the next piece of a streamed reply may finish, or name a source with. */
        val OPENING = Regex(
            "\\[\\s*(?:[$LETTERS]\\s*(?:\\d{1,$DIGITS}(?:[\\s:,;/]$TAIL)?(?:](?:\\((?:$SCHEME)?)?)?)?)?$",
            RegexOption.IGNORE_CASE,
        )

        val SOURCE_NAME = Regex("\\[([^\\[\\]\\n]+)](?=\\($SCHEME:)")

        val EXACT = Regex(INSIDE, RegexOption.IGNORE_CASE)

        fun of(found: MatchResult): Mark {
            val said = found.groupValues.drop(1).chunked(GROUPS).first { it.first().isNotEmpty() }
            val (letter, number, part) = said
            return Mark(
                kind = MarkKind.entries.first { it.letter == LOOKALIKES[letter.uppercase()[0]] },
                number = number.toInt(),
                part = NamePart.entries.firstOrNull { it.written.equals(part, ignoreCase = true) },
                cases = said.last().lowercase().split('/').mapNotNull { case ->
                    NameCase.entries.firstOrNull { case.trim().startsWith(it.written) }
                        ?: NameCase.PREPOSITIONAL.takeIf { case.trim().startsWith("pre") }
                },
            )
        }
    }
}

/** Each letter a mark opens with, by every letter it may come back as: two have Cyrillic twins. */
private val LOOKALIKES = MarkKind.entries.associate { it.letter to it.letter } + mapOf('\u0415' to 'E', '\u0422' to 'T')

private val LETTERS = LOOKALIKES.keys.joinToString("")
private const val DIGITS = 5
private const val GROUPS = 4
private const val LONGEST_TAIL = 40
private const val TAIL = "[^\\[\\]\\n]{0,$LONGEST_TAIL}"

private const val SCHEME = "[A-Za-z][A-Za-z0-9+.-]*"

private val INSIDE = "\\s*([$LETTERS])\\s*(\\d{1,$DIGITS})(?:\\s+(given|family))?" +
    "(?:\\s*:\\s*([a-z]{3,13}(?:\\s*/\\s*[a-z]{3,13})*))?"
