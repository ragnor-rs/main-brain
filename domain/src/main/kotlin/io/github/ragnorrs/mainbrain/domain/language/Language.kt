package io.github.ragnorrs.mainbrain.domain.language

/** What one language knows of its words and its names. What it does not say of itself is the default. */
interface Language {

    val name: LanguageName

    /** About [word], in lower case. */
    fun about(word: String): WordFacts

    /** Whether a capital inside a sentence tells a name, so that how a word is written says something. */
    val capitalsTell: Boolean get() = true

    /** What may follow an apostrophe without being a word. */
    val contractions: Set<String> get() = emptySet()

    /** The months that are first names too, so that only a number beside one says which it is. */
    val monthsAlsoNames: Set<String> get() = emptySet()

    val givenNames: List<GivenName> get() = emptyList()

    val nameEndings: NameEndings get() = NameEndings()

    /** Whether names decline. */
    val declines: Boolean get() = false

    /** [word] of a name, given in the nominative, in [case], or as it is where it does not decline. */
    fun declined(word: String, role: NameRole, gender: Gender, case: NameCase): String = word
}

/** The languages a text is read by. A word is asked of the one its script belongs to. */
class Languages(private val all: List<Language>) {

    init {
        require(all.distinctBy { it.name.script }.size == all.size) {
            "Two languages share a script, and nothing here says which of them a word is in."
        }
    }

    val givenNames: List<GivenName> = all.flatMap { it.givenNames }

    /** The language of [word], or null where it mixes scripts or is in one no language here has. */
    fun of(word: String): Language? = all.firstOrNull { it.name.writes(word) }

    /** Whether [word] ends in one of [those] some language lists, whatever scripts it mixes. */
    fun ends(word: String, those: NameEndings.() -> List<String>): Boolean =
        all.any { language -> language.nameEndings.those().any(word::endsWith) }

    fun about(word: String): WordFacts = of(word)?.about(word) ?: WordFacts.UNKNOWN

    fun declined(word: String, role: NameRole, gender: Gender, case: NameCase): String =
        of(word)?.declined(word, role, gender, case) ?: word
}
