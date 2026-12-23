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
 * What it cannot see is therefore a password sent with nothing beside it that says so.
 */
fun String.withSecretsWithheld(): String =
    RULES.fold(this) { text, rule -> rule.applyTo(text) }

/** One way a secret is recognised: [pattern], whose group `secret` is the part to withhold. */
private class Rule(private val pattern: Regex, private val holds: (String) -> Boolean = { true }) {

    fun applyTo(text: String): String = pattern.replace(text) { match ->
        val secret = requireNotNull(match.groups["secret"])
        if (WITHHELD in secret.value || !holds(secret.value)) {
            match.value
        } else {
            val from = secret.range.first - match.range.first
            match.value.replaceRange(from, from + secret.value.length, WITHHELD)
        }
    }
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

private const val SHORTEST_PASSWORD = 4
private const val SHORTEST_KEY = 8

/** Quotes a value may be wrapped in, which are not part of it. */
private const val QUOTES = "\"'`\u00AB\u00BB\u201C\u201D\u201E"

/** A value: no space or quote in it, and no sentence punctuation taken off its end. */
private const val VALUE = "(?<secret>[^\\s$QUOTES]*[^\\s$QUOTES.,;)])"

/** A colon or an equals sign, then the value on the same line or alone on the next. */
private const val SAID = "[ \\t]*[:=][ \\t$QUOTES]*(?:\\r?\\n[ \\t$QUOTES]*(?=\\S+[ \\t]*(?:\\r?\\n|$)))?"

/** Nothing but space, a dash or a linking word between the word and the value. */
private const val BESIDE = "[ \\t]*(?:[-\u2013\u2014]|is\\b|\u044D\u0442\u043E(?!\\p{L}))?[ \\t$QUOTES]+"

private val PASSWORDS = wordsOf("password")
private val KEYS = wordsOf("key")

private val RULES = listOf(
    Rule(Regex("(?<secret>-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?(?:-----END [A-Z ]*PRIVATE KEY-----|$))")),
    Rule(Regex("(?<![A-Za-z0-9_-])(?<secret>${ISSUED.joinToString("|")})(?![A-Za-z0-9_])")),
    // The password of an address that carries one, which is how a database is usually shared.
    Rule(Regex("[a-z][a-z0-9+.-]*://[^\\s:/@]*:(?<secret>[^\\s/@]+)@", RegexOption.IGNORE_CASE)),
    // A key carried in a link's query, ended at the next parameter so the rest of the link stays.
    Rule(
        Regex(
            "[?&][a-z_-]*(?:token|key|secret|password|signature|sig)=(?<secret>[^\\s&#$QUOTES]{16,})",
            RegexOption.IGNORE_CASE,
        ),
        String::mixesLettersAndDigits,
    ),
    // Said outright, with nothing between: whatever one word stands alone after it is the password.
    Rule(said("$PASSWORDS$SAID$VALUE(?=[$QUOTES.,;)]+(?:\\s|$)|[ \\t]*(?:\\r?\\n|$))")) {
        it.length >= SHORTEST_PASSWORD && !it.isLink()
    },
    // Said outright with a few words between, or with more after: the value has to look like one.
    Rule(said("$PASSWORDS(?:[ \\t][^\\n:=]{0,40})?$SAID$VALUE")) { it.looksChosen() },
    Rule(said("$PASSWORDS$BESIDE$VALUE")) { it.looksChosen() },
    Rule(said("$KEYS(?:[ \\t][^\\n:=]{0,40})?$SAID$VALUE")) { it.looksGenerated() },
    Rule(said("$KEYS$BESIDE$VALUE")) { it.looksGenerated() },
)

private fun said(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

private fun String.mixesLettersAndDigits() = any(Char::isLetter) && any(Char::isDigit)

private fun String.isLink() = "://" in this && WITHHELD !in this

/**
 * Whether a person might have chosen this as a password: letters with digits, digits alone, or a
 * symbol no word carries. An ordinary word is not one, so a sentence *about* a password is left
 * as it was written.
 */
private fun String.looksChosen(): Boolean = length >= SHORTEST_PASSWORD && !isLink() &&
    (mixesLettersAndDigits() || all(Char::isDigit) || dropLast(1).any { it in "!@#$%^&*+=_~|" })

private fun String.looksGenerated(): Boolean = length >= SHORTEST_KEY && !isLink() && mixesLettersAndDigits()

/** The words of one group in `secret-words.txt`, as one pattern. */
private fun wordsOf(group: String): String {
    val stream = requireNotNull(object {}.javaClass.getResourceAsStream("/secret-words.txt")) {
        "secret-words.txt is not on the class path, so nothing said to be a secret would be recognised."
    }
    val words = stream.bufferedReader().useLines { lines ->
        lines.filter { it.startsWith("$group ") }.map { it.removePrefix("$group ").trim() }.toList()
    }
    return words.joinToString("|", prefix = "(?<![\\p{L}\\p{N}])(?:", postfix = ")(?![\\p{L}\\p{N}])") { word ->
        word.removePrefix("=").replace(" ", "[ _-]?") + if (word.startsWith("=")) "" else "\\p{L}*"
    }
}
