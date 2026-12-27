package io.github.ragnorrs.mainbrain.domain.privacy

import io.github.ragnorrs.mainbrain.domain.language.Gender
import io.github.ragnorrs.mainbrain.domain.language.NameRole
import io.github.ragnorrs.mainbrain.domain.record.WITHHELD
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What a mark is written as, what it is read back from, and what a reader is never shown. */
class MarksTest {

    private val marks = Marks(listedLanguages())
    private val name = PersonName(
        listOf(
            NameWord(PrivacyText.words("pavel")[0], NameRole.GIVEN),
            NameWord(PrivacyText.words("pavel")[1], NameRole.FAMILY),
        ),
        Gender.MASCULINE,
    )

    private fun issued() {
        marks.of("1", name, null, emptyList(), PrivacyText["pavel.latin"])
        marks.of(MarkKind.PHONE, "k", "+79990001122")
        marks.of(MarkKind.WORD, "w", "Zorvex")
    }

    @Test
    fun `a mark comes back as what the request showed`() {
        issued()

        assertEquals(
            "${PrivacyText["pavel.latin"]}, +79990001122, Zorvex [1]",
            marks.restored("[N1], [T1], [W1] [1]"),
            "A citation in brackets is not a mark and must be left alone.",
        )
    }

    @Test
    fun `a mark with a case comes back declined`() {
        issued()

        assertEquals(PrivacyText["answer.dative"].substringAfter(' '), marks.restored("[N1:dat]"))
        assertEquals(PrivacyText["answer.genitive"].substringAfter(' '), marks.restored("[N1 given:gen]"))
    }

    @Test
    fun `a mark is read whatever its letter case, spaces and look-alike letters`() {
        issued()

        listOf("[t1]", "[ T1 ]", "[T 1]", "[\u04221]", "[\u04421]").forEach {
            assertEquals("+79990001122", marks.restored(it), it)
        }
    }

    @Test
    fun `a lost bracket is forgiven only where a tool is asked`() {
        issued()

        assertEquals("Zorvex plan", marks.restored("[W1 plan", loose = true))
        assertEquals("Zorvex plan", marks.restored("W1] plan", loose = true))
        assertEquals("W1 plan", marks.restored("W1 plan", loose = true))
    }

    @Test
    fun `a mark nobody issued is withheld and counted`() {
        issued()

        val restored = marks.restored("[N7] and [E1]")

        assertEquals("$WITHHELD and $WITHHELD", restored)
        assertEquals(2, marks.unissued)
        assertFalse(Mark.PATTERN.containsMatchIn(restored))
    }

    @Test
    fun `a mark written with more than a mark holds is still put back`() {
        issued()
        marks.of(MarkKind.LINK, "l", "example.org")
        val full = PrivacyText["pavel.latin"]

        assertEquals(marks.restored("[N1:loc]"), marks.restored("[N1:prep]"))
        assertEquals(marks.restored("[N1:gen]"), marks.restored("[N1:genitive]"))
        assertEquals("$full, Zorvex and example.org", marks.restored("[N1, W1] and [L1, a link]"))
        assertEquals(0, marks.unissued)
    }

    @Test
    fun `a mark that names a source is put back inside its brackets`() {
        issued()

        assertEquals("[Zorvex](https://a.example)", marks.restored("[W1](https://a.example)"))
        assertEquals("[Zorvex](https://a.example)", marks.restored("[[W1]](https://a.example)"))
        assertEquals("[Zorvex plan](https://a.example)", marks.restored("[[W1] plan](https://a.example)"))
        assertEquals(
            "[${PrivacyText["pavel.latin"]}, Zorvex](https://a.example)",
            marks.restored("[N1, W1](https://a.example)"),
        )
        assertEquals("Zorvex (https://a.example)", marks.restored("[W1] (https://a.example)"))
        assertEquals("Zorvex(a note)", marks.restored("[W1](a note)"))
    }

    @Test
    fun `a source named like a mark keeps its name`() {
        issued()

        listOf("[N1 Info](https://a.example)", "[E24](https://a.example)", "[T3 news](https://a.example)").forEach {
            assertEquals(it, marks.restored(it))
        }
        assertEquals(0, marks.unissued)
    }

    @Test
    fun `a reply cut off inside a mark shows nothing of it`() {
        issued()

        listOf("[N1 giv", "[N1:", "[N1", "[N").forEach { assertEquals("to ", marks.restoredReply("to $it"), it) }
        assertEquals("a list [", marks.restoredReply("a list ["))
    }

    @Test
    fun `of two spellings the stored one is put back, whichever came first`() {
        val (full, short) = PrivacyText.words("forms.given")[0] to PrivacyText.words("forms.short")[0]
        val stored = PersonName(listOf(NameWord(short, NameRole.GIVEN)), Gender.MASCULINE)
        marks.of("1", stored, NamePart.GIVEN, emptyList(), full)
        marks.of("1", stored, NamePart.GIVEN, emptyList(), short)

        assertEquals(short, marks.restored("[N1 given]"))
    }

    @Test
    fun `another instance restores from what was kept`() {
        issued()

        val later = Marks(listedLanguages(), marks.kept())

        assertEquals(marks.restored("[N1:dat] [T1]"), later.restored("[N1:dat] [T1]"))
    }

    @Test
    fun `however a reply is cut into pieces, a reader sees the whole of it and no piece of a mark`() {
        issued()
        val reply = "a [N1:dat] b[1] [T1]\u0020[N9][W1] [W1](https://a.example) [not a mark] ["
        val whole = marks.restored(reply)

        for (first in 0..reply.length) {
            for (second in first..reply.length) {
                val pieces = mutableListOf<String>()
                val stream = StreamedMarks(marks) { pieces += it }
                listOf(reply.take(first), reply.substring(first, second), reply.drop(second)).forEach(stream::feed)
                stream.flush()

                assertEquals(whole, pieces.joinToString(""), "Cut at $first and $second.")
                assertTrue(pieces.none(Regex("\\[[NTW]\\d")::containsMatchIn), "Cut at $first and $second: $pieces")
            }
        }
    }
}
