package io.github.ragnorrs.mainbrain.domain.privacy

import io.github.ragnorrs.mainbrain.domain.language.Gender
import io.github.ragnorrs.mainbrain.domain.language.Language
import io.github.ragnorrs.mainbrain.domain.language.LanguageName
import io.github.ragnorrs.mainbrain.domain.language.Languages
import io.github.ragnorrs.mainbrain.domain.language.NameCase
import io.github.ragnorrs.mainbrain.domain.language.NameEndings
import io.github.ragnorrs.mainbrain.domain.language.NameRole
import io.github.ragnorrs.mainbrain.domain.language.WordFacts

/** The texts of `privacy/invented-texts.txt`, by the name each is kept under. */
internal object PrivacyText {

    private val lines = requireNotNull(javaClass.getResourceAsStream("/privacy/invented-texts.txt"))
        .bufferedReader().readLines().filter { " = " in it }
        .associate { it.substringBefore(" = ") to it.substringAfter(" = ") }

    operator fun get(name: String): String = lines.getValue(name)

    fun words(name: String): List<String> = get(name).split(' ')
}

/** People a test names, and the store's folding as far as the test texts need it. */
internal class FakeRoster(vararg val known: KnownPerson, private val failure: Exception? = null) : Roster {

    private val letters = PrivacyText.words("fold").associate { it.first() to it.drop(2) }

    override suspend fun people(): List<KnownPerson> = failure?.let { throw it } ?: known.toList()

    override suspend fun folded(words: Set<String>): Map<String, String> = words.associateWith { word ->
        word.lowercase().map { letters[it] ?: it.toString() }.joinToString("").replace(Regex("(.)\\1+"), "$1")
    }

    companion object {
        val PAVEL = KnownPerson(
            "1",
            listOf(PrivacyText["pavel"], PrivacyText["pavel.latin"]),
            listOf("+79990001122"),
        )
        val OTHER_PAVEL = KnownPerson("2", listOf(PrivacyText["pavel.other"]))
        val MARINA = KnownPerson("3", listOf(PrivacyText["marina"]))
        val TIKHON = KnownPerson("5", listOf(PrivacyText["tikhon"]))
        val TEAM = KnownPerson("4", listOf(PrivacyText["team"]))
    }
}

/** One language that knows the words of the test texts, and [ordinary] beside them. */
private class ListedLanguage(override val name: LanguageName, private val ordinary: (String) -> Boolean) : Language {

    private val russian = name == LanguageName.RUSSIAN
    private val forms = listOf("given", "short", "family", "marina", "osokina", "tikhon", "zarechnev")
        .map { PrivacyText.words("forms.$it") }.associateBy { it.first() }

    override val capitalsTell = name != LanguageName.GEORGIAN
    override val declines = russian
    override val contractions = if (name == LanguageName.ENGLISH) setOf("s", "t") else emptySet()
    override val monthsAlsoNames = if (name == LanguageName.ENGLISH) setOf("May", "June") else emptySet()
    override val givenNames = if (russian) name.givenNames() else emptyList()
    override val nameEndings = if (russian) name.nameEndings() else NameEndings()

    override fun about(word: String) = WordFacts(
        ordinary = listed(word, "ordinary") || ordinary(word),
        noun = listed(word, "noun"),
        given = listed(word, "given"),
        surname = listed(word, "surname"),
        firstNameOf = if (listed(word, "first")) setOf(Gender.MASCULINE) else emptySet(),
    )

    override fun declined(word: String, role: NameRole, gender: Gender, case: NameCase): String =
        forms[word]?.get(case.ordinal) ?: word

    private fun listed(word: String, kind: String) = word in PrivacyText.words("words.$kind")
}

/** The languages the tests read by, in which the English words that are [english] are ordinary too. */
internal fun listedLanguages(english: (String) -> Boolean = { false }): Languages = Languages(
    LanguageName.entries.map { name -> ListedLanguage(name) { name == LanguageName.ENGLISH && english(it) } },
)

/** The masking the tests drive, over [people] and the words listed. */
internal fun maskingOf(vararg people: KnownPerson, languages: Languages = listedLanguages()): Masking =
    Masking(KnownPeople(FakeRoster(*people), languages), SafeWords(languages))
