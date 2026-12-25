package io.github.ragnorrs.mainbrain.data.language

import io.github.ragnorrs.mainbrain.domain.language.Gender
import io.github.ragnorrs.mainbrain.domain.language.WordFacts
import io.github.ragnorrs.mainbrain.domain.privacy.CommonWords
import io.github.ragnorrs.mainbrain.domain.privacy.SafeWords
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the packaged dictionaries say, on which everything the rule lets through rests. */
class PackagedLanguagesTest {

    private val words = packagedLanguages()

    @Test
    fun `an ordinary word is one in every language`() {
        listed("ordinary").forEach { assertTrue(words.about(it).let { said -> said.ordinary && !said.name }, it) }
    }

    @Test
    fun `a first name and a surname are never only ordinary words`() {
        listed("names").forEach { word ->
            val said = words.about(word)
            assertFalse(said.ordinary && !said.name, "$word: $said")
        }
    }

    @Test
    fun `a first name says whose it is, and only as it stands`() {
        listed("man").forEach { assertEquals(setOf(Gender.MASCULINE), words.about(it).firstNameOf, it) }
        listed("woman").forEach { assertEquals(setOf(Gender.FEMININE), words.about(it).firstNameOf, it) }
        listed("ordinary").forEach { assertEquals(emptySet(), words.about(it).firstNameOf, it) }
        assertEquals(emptySet(), words.about(listed("names").first { it.endsWith('\u0443') }).firstNameOf)
    }

    @Test
    fun `a name that is also a word is known for both`() {
        listed("both").forEach { assertTrue(words.about(it).let { said -> said.ordinary && said.name }, it) }
    }

    @Test
    fun `what no dictionary holds is unknown`() {
        listed("unknown").forEach { assertEquals(WordFacts.UNKNOWN, words.about(it), it) }
    }

    @Test
    fun `an informal message loses its strangers and keeps its words`() {
        val rule = SafeWords(words, CommonWords.NONE)

        listed("message").forEach { line ->
            val (text, hidden) = line.split(" => ")
            assertEquals(
                hidden.split(',').filter(String::isNotEmpty),
                rule.hiddenIn(text, emptyList()).map { text.substring(it) },
                text,
            )
        }
    }

    /** The lines of `words-and-names.txt` under [kind], a line of single words being split into them. */
    private fun listed(kind: String): List<String> =
        requireNotNull(javaClass.getResourceAsStream("/language/words-and-names.txt")).bufferedReader().readLines()
            .filter { it.startsWith("$kind: ") }.map { it.substringAfter(": ") }
            .flatMap { if (kind == "message") listOf(it) else it.split(' ') }
            .also { check(it.isNotEmpty()) { "Nothing is listed as $kind." } }
}
