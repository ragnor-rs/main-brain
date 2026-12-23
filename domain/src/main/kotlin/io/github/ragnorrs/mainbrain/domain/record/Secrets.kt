package io.github.ragnorrs.mainbrain.domain.record

/**
 * What stands where a secret was.
 *
 * Neither prose nor any language's, because a reader may meet it in an answer: a word here would be
 * display text outside a catalogue. It holds nothing a rule below matches, so masking twice is
 * masking once.
 */
const val WITHHELD: String = "[•••]"

/**
 * This text with everything that reads as a secret replaced by [WITHHELD], and the rest untouched.
 *
 * **Applied wherever text leaves the store, and again on every request to the model provider.** The
 * stored record stays whole, so a false alarm is undone by changing a rule here and a secret already
 * captured is covered without being rewritten.
 *
 * **A false alarm is the cheaper error, but only where something says a secret is there.** It costs
 * one token of one message, while a miss sends a credential out. So a value after a word such as
 * *password* is masked on slight evidence, and a value with no such word is masked only in a shape
 * an issuer publishes. An identifier, a hash or a link on its own is none of these and stays: this
 * corpus is full of them, and they are what an answer cites.
 *
 * What it cannot see is therefore a password sent with nothing beside it that says so, and an
 * ordinary word given as one in the middle of a sentence.
 */
fun String.withSecretsWithheld(): String = withheld(acrossLines = true)

/**
 * The same for a text put together from many, one to a line, as a prompt is.
 *
 * A value is then looked for only on the line that announces it, because the next line is another
 * message's, and what stands first on it is that message's identifier. A secret laid out over
 * several lines is masked where its own message is read.
 */
fun String.withSecretsWithheldByLine(): String = withheld(acrossLines = false)

private fun String.withheld(acrossLines: Boolean): String {
    val shaped = withheldAt(SHAPES.flatMap { it.secretsIn(this) })
    return shaped.withheldAt(ANNOUNCERS.flatMap { it.secretsIn(shaped, acrossLines) })
}

/** This text with each of [places] replaced, and two that overlap replaced as one. */
private fun String.withheldAt(places: List<IntRange>): String {
    val source = this
    return buildString {
        var from = 0
        places.sortedBy { it.first }.forEach { place ->
            if (place.first >= from) append(source, from, place.first).append(WITHHELD)
            from = maxOf(from, place.last + 1)
        }
        append(source, from, source.length)
    }
}

/** A secret recognised by how it is written: [pattern], whose group `secret` is the part to withhold. */
private class Shape(private val pattern: Regex, private val holds: (String) -> Boolean = { true }) {

    fun secretsIn(text: String): List<IntRange> = pattern.findAll(text)
        .map { requireNotNull(it.groups["secret"]) }
        .filter { HIDDEN !in it.value && holds(it.value) }
        .map { it.range }
        .toList()
}

/** The shapes issuers publish for their own keys, each recognisable with nothing beside it. */
private val ISSUED = listOf(
    "sk-[A-Za-z0-9_-]{20,}",
    "(?:sk|rk|pk)_(?:live|test)_[A-Za-z0-9]{16,}",
    "gh[pousr]_[A-Za-z0-9]{30,}",
    "github_pat_[A-Za-z0-9_]{30,}",
    "glpat-[A-Za-z0-9_-]{20,}",
    "xox[abeoprs]-[A-Za-z0-9-]{10,}",
    "(?:AKIA|ASIA)[0-9A-Z]{16}",
    "AIza[A-Za-z0-9_-]{35}",
    "ya29\\.[A-Za-z0-9_-]{20,}",
    "hf_[A-Za-z0-9]{30,}",
    "npm_[A-Za-z0-9]{36}",
    "[0-9]{8,10}:[A-Za-z0-9_-]{35}",
    "eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{5,}",
)

/** The part of [WITHHELD] no trimming takes off, so what is already masked is known for it. */
internal val HIDDEN = WITHHELD.trim('[', ']')

private val SHAPES = listOf(
    Shape(Regex("(?<secret>-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?(?:-----END [A-Z ]*PRIVATE KEY-----|$))")),
    Shape(Regex("(?<![A-Za-z0-9_-])(?<secret>${ISSUED.joinToString("|")})(?![A-Za-z0-9_])")),
    // The password of an address that carries one, which is how a database is usually shared.
    Shape(anyCase("(?<![a-z0-9+.-])[a-z][a-z0-9+.-]*://[^\\s:/@]*:(?<secret>[^\\s/@]+)@")),
    // A key carried in a link's query, ended at the next parameter so the rest of the link stays.
    Shape(
        anyCase("[?&][a-z_-]*(?:token|key|secret|password|signature|sig)=(?<secret>[^\\s&#\"'`]{16,})"),
        String::mixesLettersAndDigits,
    ),
)

internal fun anyCase(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

internal fun String.mixesLettersAndDigits() = any(Char::isLetter) && any(Char::isDigit)
