package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.data.language.packagedLanguages
import io.github.ragnorrs.mainbrain.domain.answer.SubjectKind
import io.github.ragnorrs.mainbrain.domain.entity.FindingKind
import io.github.ragnorrs.mainbrain.domain.privacy.SafeWords
import io.github.ragnorrs.mainbrain.domain.record.RecordKind
import io.github.ragnorrs.mainbrain.domain.record.Source
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * That the rule for a word leaves this build's own wording as it is.
 *
 * Nothing marks which part of a prompt is wording and which is stored text, so the wording passes only
 * because its words are ordinary ones. The literals are read from the source, so a label added later
 * goes red here until its words are known, and one on a branch no test reaches is read as well.
 */
class BuildWordingTest {

    private val rule = SafeWords(packagedLanguages())

    private fun hiddenIn(text: String): List<String> = rule.hiddenIn(text, emptyList()).map { text.substring(it) }

    @Test
    fun `no word this build writes in a prompt is withheld`() {
        val sources = File(System.getProperty("mainbrain.promptSources"), "io/github/ragnorrs/mainbrain/domain")

        PROMPTS.forEach { (name, from) ->
            val code = File(sources, name).readText().substringAfter(from).withoutComments()
            val literals = LITERAL.findAll(code).map { it.groupValues[1] + it.groupValues[2] }
                .filterNot { DATE_PATTERN.matches(it) }.toList()

            assertTrue(literals.isNotEmpty(), "Nothing was read out of $name.")
            literals.forEach { literal ->
                val text = ESCAPE.replace(INTERPOLATED.replace(literal, "0").replace("\\n", "\n"), " ")
                assertEquals(emptyList(), hiddenIn(text), "$name writes this in a prompt: $literal")
            }
        }
    }

    @Test
    fun `no name of a kind or a source is withheld`() {
        val names = SubjectKind.entries.map { it.name } + FindingKind.entries.map { it.name } +
            RecordKind.entries.map { it.name } + Source.entries.map { it.name }

        names.forEach { assertEquals(emptyList(), hiddenIn("0 ($it) $it/0"), it) }
    }

    @Test
    fun `a heading's date and the calendar are left as they are`() {
        val heading = "[1] 2026-03-02 Mon 09:00 Z\nNow: 2026-03-02 Mon 09:00 +04:00, 2026-03-03 Tue"

        assertEquals(emptyList(), hiddenIn(heading))
    }

    private fun String.withoutComments() =
        replace(Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("(?m)^\\s*//.*$"), "")
            .replace(Regex("@Suppress\\([^)]*\\)"), "")

    private companion object {

        /** Each file that writes into a prompt, and what its wording starts after: the rest is a system prompt. */
        val PROMPTS = mapOf(
            "answer/Stages.kt" to "class Assemble",
            "answer/Material.kt" to "object Material",
            "answer/Moment.kt" to "object Moment",
            "answer/Reply.kt" to "fun sectioning",
            "answer/shape/freeform/CorpusReads.kt" to "fun corpusReads",
            "answer/shape/freeform/ReadLoop.kt" to "class ReadLoop",
            "recognition/Window.kt" to "class Window",
            "recognition/Admitter.kt" to "private fun asked",
        )

        val LITERAL = Regex("\"\"\"(.*?)\"\"\"|\"((?:\\\\.|[^\"\\\\\n])*)\"", RegexOption.DOT_MATCHES_ALL)
        val INTERPOLATED = Regex("\\$\\{[^}]*}|\\$\\w+")
        val ESCAPE = Regex("\\\\.")
        val DATE_PATTERN = Regex("[uMdHmXE' :-]+")
    }
}
