package io.github.ragnorrs.mainbrain.domain.privacy

import io.github.ragnorrs.mainbrain.domain.language.LanguageName

/** Something found in a text at [range], and the [key] two ways of writing it share. */
internal class Reached(val range: IntRange, val kind: MarkKind, val key: String)

/**
 * The email addresses, telephone numbers, links and handles in a text.
 *
 * [numbers] are the stored ones, each found in any punctuation and whatever stands beside it. Any other
 * run of digits is a telephone number only in a national or an international form, and never where it is joined to
 * something by a slash, a colon or a hyphen: this build writes its own identifiers and dates so.
 */
internal class Contactables(numbers: Collection<String> = emptyList()) {

    private val endings = numbers.map { it.filter(Char::isDigit).takeLast(OWN_DIGITS) }
        .filter { it.length == OWN_DIGITS }.toSet()

    fun reachedIn(text: String): List<Reached> = (emails(text) + links(text) + phones(text)).toList()

    private fun emails(text: String) = EMAIL.findAll(text)
        .map { Reached(it.range, MarkKind.EMAIL, it.value.lowercase()) }

    private fun links(text: String) = LINK.findAll(text).map { found ->
        val link = found.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '"', '\'', '\u00BB')
        Reached(found.range.first until found.range.first + link.length, MarkKind.LINK, link)
    }

    private fun phones(text: String) = PHONE.findAll(text)
        .map { Reached(it.range, MarkKind.PHONE, it.value.filter(Char::isDigit).takeLast(OWN_DIGITS)) } +
        DIGIT_RUN.findAll(text).mapNotNull { found ->
            found.value.filter(Char::isDigit).windowed(OWN_DIGITS).firstOrNull { it in endings }
                ?.let { Reached(found.range, MarkKind.PHONE, it) }
        }

    private companion object {

        /** The digits that are a subscriber's own, whatever prefix stands before them. */
        const val OWN_DIGITS = 9

        val EMAIL = Regex("[\\p{L}\\p{N}._%+-]+@[\\p{L}\\p{N}-]+(?:\\.[\\p{L}\\p{N}-]+)*\\.\\p{L}{2,}")

        /** A handle, an address with its scheme, or a bare domain under one of the usual endings. */
        val LINK = Regex(
            "(?<![\\p{L}\\p{N}@])@[A-Za-z][A-Za-z0-9_]{2,}|\\b[a-z][a-z0-9+.-]*://\\S+|" +
                "(?<![\\p{L}\\p{N}@.-])(?:[\\p{L}\\p{N}-]+\\.)+" +
                "(?:com|org|net|io|ru|ge|me|ai|dev|app|co|info|biz|eu|uk|de|\u0440\u0444)\\b(?:/\\S*)?",
            RegexOption.IGNORE_CASE,
        )

        val PHONE_WORDS = LanguageName.entries.flatMap { it.lines("phone-words") }.joinToString("|")

        /**
         * Nothing before a number that would make it part of something longer. A colon after a Latin
         * word is a source's identifier unless the word says a number follows, and after any other it
         * only introduces the number. A comma after a digit is an amount's, unless a whole number ends there.
         */
        val ALONE = "(?<![\\p{L}\\p{N}/#-])(?:(?<!\\d[.,])|(?<=\\d{10},))" +
            "(?:(?<![A-Za-z\\d]:)|(?<=(?:$PHONE_WORDS):))"
        const val ENDS = "(?![\\p{N}/#]|[.:-]\\d|,\\d(?!\\d{9}))"
        const val APART = "[ \u00A0-]?"
        const val GAP = "[ \u00A0().-]{0,2}"

        /** A plus and ten digits or more, or seven or eight and the groups a number is written in. */
        val PHONE = Regex(
            "\\+\\d(?:$GAP\\d){9,14}(?!\\d)|" +
                "(?i)$ALONE[78](?:\\d{10}|$APART\\(?\\d{3}\\)?$APART\\d{3}$APART\\d{2}$APART\\d{2})$ENDS",
        )

        /** Looked up among the stored numbers, so nothing beside it can make it something else. */
        val DIGIT_RUN = Regex("(?<!\\p{N})\\(?\\d(?:$GAP\\d){8,18}(?!\\p{N})")
    }
}
