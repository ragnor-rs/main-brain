package io.github.ragnorrs.mainbrain.domain.privacy

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

/** What is taken for an address or a number, and what only looks like one. */
class ContactablesTest {

    private fun found(text: String, vararg stored: String): List<Pair<MarkKind, String>> =
        Contactables(stored.toList()).reachedIn(text).map { it.kind to text.substring(it.range) }

    @Test
    fun `emails and telephone numbers are found in every form they are written in`() {
        assertEquals(listOf(MarkKind.EMAIL to "a.b+c@mail.example.org"), found("to a.b+c@mail.example.org."))
        listOf(
            "+995555123456",
            "+7 999 000-11-22",
            "+44 (20) 7946 0958",
            "8 (999) 000-11-22",
            "89990001122",
            "8-999-000-11-22",
            "7 999 000 11 22",
        ).forEach { number ->
            assertEquals(listOf(MarkKind.PHONE to number), found("call $number, please"), number)
        }
    }

    @Test
    fun `a stored number is found without its prefix`() {
        assertEquals(listOf(MarkKind.PHONE to "555 12-34-56"), found("call 555 12-34-56", "+995555123456"))
        assertEquals(emptyList(), found("call 555 12-34-57", "+995555123456"))
    }

    @Test
    fun `a number is found whatever punctuation touches it`() {
        val national = "89990001122"
        listOf("tel.$national", "tel:$national", "$national: call after six").forEach { text ->
            assertEquals(listOf(MarkKind.PHONE to national), found(text), text)
        }
        assertEquals(listOf(national, "89120003344"), found("$national,89120003344").map { it.second })
        listOf("x-$national", "id:$national/7", "#$national", "$national/1").forEach { text ->
            assertEquals(listOf(MarkKind.PHONE to national), found(text, "+79990001122"), text)
            assertEquals(emptyList(), found(text), text)
        }
    }

    @Test
    fun `identifiers, dates, times and amounts are not telephone numbers`() {
        listOf(
            "TELEGRAM:-1001234567890/4521",
            "7/89990001122",
            "7f9c24e8-3b12-4f6a-9d1e-0a1b2c3d4e5f",
            "2026-03-03T10:15:00Z",
            "2026-03-03 10:15",
            "10:15-11:45",
            "1 250 000",
            "12,500,000.00",
            "78 000 000",
            "No. 20260303-17",
            "8-10 days",
            "2024-2025",
        ).forEach { text -> assertEquals(emptyList(), found(text, "+995555123456"), text) }
    }

    @Test
    fun `links, bare domains and handles are found whole`() {
        listOf("https://example.org/a?b=c", "docs.example.com/x", "@some_handle").forEach { text ->
            assertEquals(listOf(MarkKind.LINK to text), found("see $text, ok"), text)
        }
        assertEquals(emptyList(), found("e.g. this. And that"))
    }
}
