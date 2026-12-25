package io.github.ragnorrs.mainbrain.domain.privacy

import io.github.ragnorrs.mainbrain.domain.language.LanguageName
import io.github.ragnorrs.mainbrain.domain.language.NameCase
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** Who a mention is of: one person however they are written, and nobody where the store cannot say. */
class KnownPeopleTest {

    private fun mentions(text: String, vararg people: KnownPerson): List<Mention> = runBlocking {
        val texts = listOf(PrivacyText[text])
        KnownPeople(FakeRoster(*people), listedLanguages()).seenIn(texts).mentionsIn(texts.single())
    }

    @Test
    fun `one person in full, by a short name and in the other script is one key`() {
        val found = mentions("three", FakeRoster.PAVEL, FakeRoster.MARINA)

        assertEquals(listOf("1", "1", "1"), found.map { it.key })
        assertEquals(listOf(null, NamePart.GIVEN, null), found.map { it.part })
    }

    @Test
    fun `two people who share a first name stay two, and the name alone is neither`() {
        val found = mentions("two", FakeRoster.PAVEL, FakeRoster.OTHER_PAVEL)

        assertEquals(listOf("1", "2", "1|2"), found.map { it.key })
        assertEquals(listOf("1", "2"), found.last().among)
    }

    @Test
    fun `a label of ordinary words is found whole and its words are not`() {
        val found = mentions("label", FakeRoster.TEAM)

        assertEquals(listOf(PrivacyText["team"]), found.map { PrivacyText["label"].substring(it.range) })
    }

    @Test
    fun `a mention carries the case it stands in`() {
        val found = mentions("cases", FakeRoster.PAVEL, FakeRoster.MARINA)

        assertEquals(listOf("1", "3", "1"), found.map { it.key })
        assertEquals(listOf(NameCase.GENITIVE, NameCase.ACCUSATIVE), found[0].cases)
        assertEquals(NameCase.DATIVE, found[1].cases.first())
        assertEquals(listOf(NameCase.DATIVE), found[2].cases)
    }

    @Test
    fun `a given name only the dictionary knows is told from the surname, and both decline`() {
        val found = mentions("unlisted", FakeRoster.TIKHON)

        assertEquals(listOf("5", "5"), found.map { it.key })
        assertEquals(listOf(listOf(NameCase.DATIVE), listOf(NameCase.INSTRUMENTAL)), found.map { it.cases })
        assertEquals(
            PrivacyText["unlisted.genitive"],
            found.first().name.written(null, NameCase.GENITIVE, listedLanguages()),
        )
    }

    @Test
    fun `somebody is put back by the account that names them`() {
        val merged = KnownPerson("6", listOf("7", PrivacyText["pavel.latin"], PrivacyText["pavel"]))

        assertEquals(PrivacyText["pavel"], mentions("three", merged).first().name.words.joinToString(" ") { it.text })
    }

    @Test
    fun `a patronymic with a letter of another script is still told from the surname`() {
        val person = KnownPerson("8", listOf(PrivacyText["patronymic.mixed"]))

        assertEquals(listOf("8"), mentions("patronymic.surname", person).map { it.key })
    }

    @Test
    fun `no given name is listed twice`() {
        val names = LanguageName.RUSSIAN.givenNames().map { it.gender to it.full }

        assertEquals(names.distinct(), names)
    }
}
