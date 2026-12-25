package io.github.ragnorrs.mainbrain.domain.record

import io.github.ragnorrs.mainbrain.domain.language.LanguageName

/**
 * What `secret-words.txt` of every language lists under [group], one entry a line: the group, a space,
 * then the word.
 *
 * `password`: what follows is chosen by a person and may look like any word.
 * `short`: the same, but the word means other things too, so only a colon or `=` after it counts.
 * `digits`: only a short number after it is a secret, because the word is also a verb.
 * `phrase`: what follows is several words, so the rest of its line is the secret.
 * `key`: what follows is generated, so it is long and mixes letters with digits.
 * `link`: no secret follows it, but it joins such a word to its value.
 */
internal fun secretWords(group: String): List<String> = LanguageName.entries.flatMap { it.lines("secret-words") }
    .filter { it.startsWith("$group ") }.map { it.removePrefix("$group ").trim() }

/**
 * The words of one group as one pattern. A word matches with any ending, so a stem covers its cases,
 * and `=` before it asks for the word exactly; a space inside one also matches `_`, `-` or nothing.
 *
 * A number or another word joined by `_` may follow, which is how several accounts and a settings file
 * name theirs, and one may stand before it unseparated where a capital starts it, as in a program's own
 * names.
 */
internal fun secretWordPattern(group: String): Regex {
    val any = secretWords(group).joinToString("|") { word ->
        word.removePrefix("=").replace(" ", "[ _-]?") + if (word.startsWith("=")) "" else "\\p{L}*"
    }
    val starts = "(?:(?<![\\p{L}\\p{N}])|(?-i:(?<=\\p{Ll})(?=\\p{Lu})))"
    return anyCase("$starts(?:$any)(?:_?[0-9]{1,3}(?![0-9])|_\\p{L}+)*(?![\\p{L}\\p{N}])")
}
