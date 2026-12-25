package io.github.ragnorrs.mainbrain.domain.privacy

/** The texts of `privacy.txt`, by the name each is kept under. */
internal object PrivacyText {

    private val lines = linesOf("privacy.txt").associate { it.substringBefore(" = ") to it.substringAfter(" = ") }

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

/** Declines the names of `privacy.txt`, and leaves every other as it is. */
internal object ListedDeclension : Declension {

    private val forms = listOf("given", "short", "family", "marina", "osokina", "tikhon", "zarechnev")
        .map { PrivacyText.words("forms.$it") }.associateBy { it.first() }

    override fun declined(word: String, role: NameRole, gender: Gender, case: NameCase): String =
        forms[word]?.get(case.ordinal) ?: word
}

/** A dictionary that holds the words of `privacy.txt` and the English a test names. */
internal class ListedWords(private vararg val english: String) : Words {

    private fun listed(word: String, name: String) = word in PrivacyText.words("words.$name")

    override fun about(word: String) = WordFacts(
        ordinary = listed(word, "ordinary") || word in english,
        noun = listed(word, "noun"),
        given = listed(word, "given"),
        surname = listed(word, "surname"),
        firstNameOf = if (listed(word, "first")) setOf(Gender.MASCULINE) else emptySet(),
    )
}

/** The masking the tests drive, over [people] and the words listed. */
internal fun maskingOf(vararg people: KnownPerson, words: Words = ListedWords()): Masking =
    Masking(KnownPeople(FakeRoster(*people), ListedDeclension, words), SafeWords(words))
