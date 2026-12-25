package io.github.ragnorrs.mainbrain.domain.language

/**
 * The languages this build reads, each told by the [script] it is written in.
 *
 * **A language is a name here, a folder of lists of its own and one [Language] of its own.** The folder
 * holds `secret-words` and `phone-words` for every language, and beside them what its [Language] asks
 * for. The lists are in `language/<name>/` among this module's resources, whichever module
 * reads them, because Kotlin here holds no Russian and no Georgian.
 */
enum class LanguageName(val script: Character.UnicodeScript) {
    RUSSIAN(Character.UnicodeScript.CYRILLIC),
    ENGLISH(Character.UnicodeScript.LATIN),
    GEORGIAN(Character.UnicodeScript.GEORGIAN),
    ;

    /** The lines of [list] in this language's folder that are neither blank nor a comment. */
    fun lines(list: String): List<String> {
        val path = "/language/${name.lowercase()}/$list.txt"
        return requireNotNull(LanguageName::class.java.getResourceAsStream(path)) { "$path is not packaged." }
            .bufferedReader().useLines { lines ->
                lines.map(String::trim).filter { it.isNotEmpty() && !it.startsWith("#") }.toList()
            }
    }

    /** The given names listed for this language, whose short forms no rule of spelling gives. */
    fun givenNames(): List<GivenName> = lines("given-names").map { line ->
        val (gender, full, others) = (line.split('|') + "").map(String::trim)
        GivenName(
            gender = if (gender == "f") Gender.FEMININE else Gender.MASCULINE,
            full = full,
            others = others.split(',').map(String::trim).filter(String::isNotEmpty),
        )
    }

    /** How surnames and patronymics end in this language's script. */
    fun nameEndings(): NameEndings {
        val byKind = lines("name-endings").map { it.split('|') }.groupBy({ it.first() }, { it.last() })
        return NameEndings(
            patronymic = byKind["patronymic"].orEmpty(),
            woman = byKind["woman"].orEmpty(),
            man = byKind["man"].orEmpty(),
            either = byKind["either"].orEmpty(),
        )
    }

    /** Whether [word] has no letter of another script. */
    internal fun writes(word: String): Boolean =
        word.all { !it.isLetter() || Character.UnicodeScript.of(it.code) == script }
}
