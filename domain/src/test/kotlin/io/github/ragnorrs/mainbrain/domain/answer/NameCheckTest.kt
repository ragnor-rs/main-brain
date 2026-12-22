package io.github.ragnorrs.mainbrain.domain.answer

import io.github.ragnorrs.mainbrain.domain.Effort
import io.github.ragnorrs.mainbrain.domain.FakeModelProvider
import io.github.ragnorrs.mainbrain.domain.ModelOutcome
import io.github.ragnorrs.mainbrain.domain.TokenUsage
import io.github.ragnorrs.mainbrain.domain.index.SpanId
import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import io.github.ragnorrs.mainbrain.domain.record.RecordKind
import io.github.ragnorrs.mainbrain.domain.record.Source
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What an edit has to be before it touches an answer.
 *
 * Greek stands in for the corpus's own script, which Kotlin source does not hold: it declines names,
 * it is not Latin, and those are the two facts the check reads.
 */
class NameCheckTest {

    @Test
    fun `every word of a full name takes the ending its sentence needs`() {
        assertEquals(
            "Η Άννα ρώτησε τον Γιώργο Παππά, και ο Γιώργος Παππάς απάντησε",
            corrected(
                "Η Άννα ρώτησε τον Γιώργος Παππάς, και ο Γιώργος Παππάς απάντησε",
                "1: τον Γιώργος Παππάς => τον Γιώργο Παππά",
            ),
        )
    }

    @Test
    fun `a stored Latin name replaces a rendering of it and loses an ending it was given`() {
        assertEquals("ο John Smith, είπε", corrected("ο Τζον Σμιθ, είπε", "1: ο Τζον Σμιθ, => ο John Smith,"))
        assertEquals("του John Smith εδώ", corrected("του John Smithου εδώ", "1: John Smithου => John Smith"))
    }

    @Test
    fun `an edit that is not to a name is refused`() {
        val line = "ο Γιώργος Παππάς πλήρωσε 500 ευρώ στον Τζον."
        listOf(
            "1: πλήρωσε 500 => πλήρωσε 900",
            "1: πλήρωσε 500 ευρώ => οφείλει 500 ευρώ",
            // Another person, a name nobody stores, and a stored name cut short.
            "1: ο Γιώργος Παππάς => ο Νίκος Βέργος",
            "1: στον Τζον => στον Peter Brown",
            "1: στον Τζον => στον John",
            // A full name for another stored one, and a mark that goes with the name.
            "1: ο Γιώργος Παππάς => ο Άρης Ράλλης",
            "1: Τζον. => John Smith",
            // A line that is not there, and a phrase the line does not hold.
            "7: στον Τζον => στον John Smith",
            "1: στην Τζον => στην John Smith",
            "none",
        ).forEach { reply -> assertEquals(line, corrected(line, reply), "Applied: $reply") }
    }

    @Test
    fun `a stored name is restored around the words of it already right`() {
        assertEquals("ο John Smith εδώ", corrected("ο Τζον Smith εδώ", "1: ο Τζον Smith => ο John Smith"))
        assertEquals("ο Άρης Ράλλης εδώ", corrected("ο Αρούλης Ράλλης εδώ", "1: Αρούλης Ράλλης => Άρης Ράλλης"))
        assertEquals("η Maria de Silva", corrected("η Μαρία ντε Σίλβα", "1: η Μαρία ντε Σίλβα => η Maria de Silva"))
    }

    @Test
    fun `two people whose names begin alike are not two forms of one`() {
        assertFalse(NameForms.permitted("Άννα", "Άντων", emptySet()))
        assertFalse(NameForms.permitted("Όλγα", "Όλεγκ", emptySet()))
        assertFalse(NameForms.permitted("David Brown", "David Jones", setOf("John Smith")))
    }

    @Test
    fun `a hyphenated name, a particle and a very short name take their endings`() {
        listOf(
            "Παππάς-Ράλλης" to "Παππά-Ράλλη",
            "Λουδοβίκος βαν Μπετόβενος" to "Λουδοβίκο βαν Μπετόβενο",
            "Λέω Παππάς" to "Λου Παππά",
            "Γ.Παππάς" to "Γ.Παππά",
        ).forEach { (from, to) -> assertTrue(NameForms.permitted(from, to, emptySet()), "$from => $to") }
    }

    @Test
    fun `an unfinished reply changes nothing, and the call keeps to its room`(): Unit = runBlocking {
        val cut = ModelOutcome.Truncated("1: τον Γιώργος Παππάς => τον Γιώργο Παππά", TokenUsage.NONE)
        val model = FakeModelProvider(listOf(FakeModelProvider.Reply.Returns(cut)))
        val answer = Answer.Composed(listOf(Variant("ρώτησε τον Γιώργος Παππάς")))

        assertEquals(answer, NameCheck(model).corrected(answer, 5_000) { STORED })
        assertEquals(5_000, model.requests.single().maxTokens)
    }

    @Test
    fun `a phrase standing twice in its line is left alone`() {
        val line = "Γιώργος Παππάς και Γιώργος Παππάς"
        assertEquals(line, corrected(line, "1: Γιώργος Παππάς => Γιώργο Παππά"))
    }

    @Test
    fun `a finding is corrected in the body and in the claim, and keeps its citation`(): Unit = runBlocking {
        val cites = setOf(SpanId(RecordKind.MESSAGE, ExternalId(Source.TELEGRAM, "a message"), 0))
        val answer = Answer.Composed(
            listOf(Variant("Εισαγωγή", listOf(Claim("ρώτησε τον Γιώργος Παππάς", cites)))),
        )
        val model = FakeModelProvider(
            listOf(FakeModelProvider.Reply.of("2: τον Γιώργος Παππάς => τον Γιώργο Παππά")),
        )

        val variant = NameCheck(model).corrected(answer, ROOM) { STORED }.variants.single()

        val claim = Claim("ρώτησε τον Γιώργο Παππά", cites)
        assertEquals(listOf(claim), variant.claims)
        assertTrue(Piece.Cited(claim) in variant.body)
        assertEquals("Εισαγωγή", variant.prose)
        assertEquals(Effort.LOW, model.requests.single().effort)
    }

    @Test
    fun `an answer wholly in Latin script spends nothing`(): Unit = runBlocking {
        val model = FakeModelProvider()
        val answer = Answer.Composed(listOf(Variant("John Smith asked for the draft.")))

        assertEquals(answer, NameCheck(model).corrected(answer, ROOM) { STORED })
        assertEquals(0, model.callCount)
    }

    private fun corrected(line: String, reply: String): String = runBlocking {
        val model = FakeModelProvider(listOf(FakeModelProvider.Reply.of(reply)))
        NameCheck(model).corrected(Answer.Composed(listOf(Variant(line))), ROOM) { STORED }.variants.single().prose
    }

    private companion object {
        val STORED = setOf("Γιώργος Παππάς", "Άρης Ράλλης", "John Smith", "Maria de Silva")
        const val ROOM = 100_000
    }
}
