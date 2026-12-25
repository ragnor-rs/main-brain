package io.github.ragnorrs.mainbrain.domain.privacy

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** The judgement of a word, row by row of the table it is stated by. */
class SafeWordsTest {

    private val english = setOf("we", "met", "in", "may", "will", "call", "don", "well", "known", "the", "plan")

    private val words = listedLanguages(english::contains)

    private fun hidden(text: String, common: CommonWords = CommonWords.NONE): List<String> =
        SafeWords(words, common).hiddenIn(text, emptyList()).map { text.substring(it) }

    private fun hiddenIn(name: String, common: CommonWords = CommonWords.NONE) = hidden(PrivacyText[name], common)

    @Test
    fun `an unknown word and a name are withheld in any letter case`() {
        assertEquals(listOf(PrivacyText["unknown"]), hiddenIn("unknown"))
        assertEquals(listOf("zorvex", "Zorvex", "ZORVEX"), hidden("zorvex, met Zorvex, call ZORVEX"))
        assertEquals(listOf(PrivacyText.words("small.name").last()), hiddenIn("small.name"))
    }

    @Test
    fun `a name that is also a word goes out only small, or where the messages mostly write it so`() {
        val name = PrivacyText.words("word.name.opens").first()
        val mostlySmall = object : CommonWords {
            override fun allows(word: String) = false
            override fun mostlySmall(word: String) = word == name.lowercase()
        }

        assertEquals(emptyList(), hiddenIn("word.name.small"))
        assertEquals(listOf(name), hiddenIn("word.name.inside"))
        assertEquals(listOf(name), hiddenIn("word.name.alone"), "Every other word of that sentence is a word.")
        assertEquals(listOf(name), hiddenIn("word.name.opens"))
        assertEquals(emptyList(), hiddenIn("word.name.opens", mostlySmall))
        assertEquals(listOf(name), hiddenIn("word.name.inside", mostlySmall))
    }

    @Test
    fun `a capital inside a sentence passes only on a word that names nothing`() {
        assertEquals(listOf(PrivacyText.words("noun.inside").last()), hiddenIn("noun.inside"))
        assertEquals(emptyList(), hiddenIn("verb.inside"))
        assertEquals(emptyList(), hiddenIn("note"), "A bullet opens the line it stands on.")
        assertEquals(listOf(PrivacyText.words("all.capitals").last()), hiddenIn("all.capitals"))
    }

    @Test
    fun `a compound is whole or not at all, and a contraction is judged by its stem`() {
        assertEquals(listOf(PrivacyText.words("hyphen").last()), hiddenIn("hyphen"))
        assertEquals(emptyList(), hidden("we don't, the well-known plan's"))
        assertEquals(listOf("Zorvex"), hidden("met Zorvex's").map { it.substringBefore('\'') })
    }

    @Test
    fun `a word of two scripts is withheld whatever it looks like`() {
        assertEquals(listOf(PrivacyText["mixed"]), hiddenIn("mixed"))
    }

    @Test
    fun `days pass, and a month that is a name passes beside a number`() {
        assertEquals(emptyList(), hidden("Mon 3 May, September"))
        assertEquals(listOf("June"), hidden("we met June"))
    }

    @Test
    fun `numbers, identifiers and what is already taken are left alone`() {
        assertEquals(emptyList(), hidden("7f9c24e8-3b12-4f6a-9d1e-0a1b2c3d4e5f, 1 250 000"))
        assertEquals(emptyList(), SafeWords(words).hiddenIn("Zorvex", listOf(0..5)))
    }

    @Test
    fun `a word the messages show to be ordinary passes, and never one that ends as a surname does`() {
        val everything = object : CommonWords {
            override fun allows(word: String) = true
            override fun mostlySmall(word: String) = true
        }

        assertEquals(emptyList(), hiddenIn("unknown", everything))
        assertEquals(listOf(PrivacyText["stranger"]), hiddenIn("stranger", everything))

        val georgian = "\u10D0\u10D1\u10D2"
        assertEquals(listOf(georgian), hidden(georgian, everything), "Georgian has no capitals.")
    }
}
