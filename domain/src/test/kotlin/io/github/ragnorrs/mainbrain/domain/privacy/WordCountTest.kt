package io.github.ragnorrs.mainbrain.domain.privacy

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** When the stored messages show a word to be ordinary, and when they do not. */
class WordCountTest {

    private val word = PrivacyText["unknown"]

    private fun counted(conversations: Int, authors: Int, text: String = "x $word"): WordCount =
        WordCount(listedLanguages()).apply {
            repeat(maxOf(conversations, authors)) { add(text, (it % conversations).toLong(), "a${it % authors}") }
        }

    @Test
    fun `it takes five conversations and four authors`() {
        assertTrue(counted(5, 4).allows(word))
        assertFalse(counted(4, 4).allows(word))
        assertFalse(counted(5, 3).allows(word))
        assertFalse(WordCount(listedLanguages()).allows(word))
    }

    @Test
    fun `one capital in fewer than fifty uses is too many`() {
        fun with(small: Int) = counted(5, 4).apply {
            repeat(small - 5) { add("x $word", 0, "a0") }
            add("x ${word.replaceFirstChar(Char::uppercase)}", 0, "a0")
        }

        assertFalse(with(48).allows(word))
        assertTrue(with(49).allows(word))
    }

    @Test
    fun `a word that opens a sentence is not counted`() {
        assertFalse(counted(5, 4, word).allows(word))
        assertTrue(counted(5, 4).apply { add(word.uppercase(), 0, "a0") }.allows(word))
    }

    @Test
    fun `a name that is a word is mostly small where it is written small as often as not`() {
        val name = PrivacyText.words("word.name.opens").first().lowercase()
        val counted = counted(5, 1, "x $name")

        assertTrue(counted.mostlySmall(name))
        repeat(6) { counted.add("x ${name.replaceFirstChar(Char::uppercase)}", 0, null) }
        assertEquals(false, counted.mostlySmall(name))
    }
}
