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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What an edit has to be before it touches an answer.
 *
 * Greek stands in for the corpus's own script, which Kotlin source does not hold: it declines names,
 * it is not Latin, and those are the two facts the check reads.
 */
class NameCheckTest {

    @Test
    fun `every word of a full name takes the ending its sentence needs, in the place that needs it`() {
        assertEquals(
            "Η Άννα ρώτησε τον Γιώργο Παππά, και ο Γιώργος Παππάς απάντησε",
            corrected(
                "Η Άννα ρώτησε τον Γιώργος Παππάς, και ο Γιώργος Παππάς απάντησε",
                """
                100: Άννα | - | nominative | Άννα
                100: Γιώργος Παππάς | Γιώργος Παππάς | accusative | Γιώργο Παππά
                100: Γιώργος Παππάς | Γιώργος Παππάς | nominative | Γιώργος Παππάς
                """.trimIndent(),
            ),
        )
    }

    @Test
    fun `a stored Latin name is written as stored, whatever form of it the reply gives`() {
        listOf("John Smith", "Τζον Σμιθ", "Τζον").forEach { given ->
            val whole = "100: Τζον Σμιθ | John Smith | n | $given"
            assertEquals("ο John Smith, είπε", corrected("ο Τζον Σμιθ, είπε", whole))
            assertEquals("στον John Smith.", corrected("στον Τζον.", "100: Τζον | John Smith | dative | $given"))
        }
        assertEquals("του John Smith", corrected("του John Smithου", "100: John Smithου | John Smith | n | John Smith"))
        assertEquals("ο A | B εδώ", corrected("ο Άλφα εδώ", "100: Άλφα | A | B | nominative | A | B"))
    }

    @Test
    fun `an edit that is not to a name is refused`() {
        val line = "ο Γιώργος Παππάς πλήρωσε 500 ευρώ στον Τζον."
        listOf(
            "100: πλήρωσε 500 | - | n | πλήρωσε 900",
            // A word or a mark of the sentence taken along with the name.
            "100: Γιώργος Παππάς πλήρωσε | John Smith | n | John Smith",
            "100: Τζον. | John Smith | n | John Smith",
            "100: Γιώργος Παππάς πλήρωσε 500 ευρώ στον Τζον | John Smith | n | John Smith",
            // Another person, a name nobody stores, and one stored person for another.
            "100: Γιώργος Παππάς | - | n | Νίκος Βέργος",
            "100: Τζον | Peter Brown | n | Peter Brown",
            "100: Γιώργος Παππάς | Άρης Ράλλης | n | Άρης Ράλλης",
            // A line that is not there, a name the line does not hold, and a part missing.
            "7: Τζον | John Smith | n | John Smith",
            "100: Τζονι | John Smith | n | John Smith",
            "100: Τζον => John Smith",
            "none",
        ).forEach { reply -> assertEquals(line, corrected(line, reply), "Applied: $reply") }
    }

    @Test
    fun `a stored name is restored over a short form, another spelling and another script`() {
        val restored = { from: String, to: String, stored: String ->
            assertEquals(to, NameForms.settled(from, to, stored))
        }
        restored("Αρούλης Ράλλης", "Άρης Ράλλης", "Άρης Ράλλης")
        restored("Γιώργη", "Γιώργο Παππά", "Γιώργος Παππάς")
        restored("Giorgos Pappas", "Γιώργο Παππά", "Γιώργος Παππάς")
        restored("Μαρία ντε Σίλβα", "Maria de Silva", "Maria de Silva")
        assertNull(NameForms.settled("Τζον και Μαρία", "John Smith", "John Smith"))
    }

    @Test
    fun `two people whose names begin alike are not two forms of one`() {
        assertNull(NameForms.settled("Άννα", "Άντων", null))
        assertNull(NameForms.settled("Όλγα", "Όλεγκ", null))
        assertNull(NameForms.settled("David Brown", "David Jones", null))
    }

    @Test
    fun `a name that carries an ending is not put back as it is stored`() {
        assertNull(NameForms.settled("Γιώργο Παππά", "Γιώργος Παππάς", "Γιώργος Παππάς"))
    }

    @Test
    fun `a hyphenated name, a particle and a very short name take their endings`() {
        listOf(
            "Παππάς-Ράλλης" to "Παππά-Ράλλη",
            "Λουδοβίκος βαν Μπετόβενος" to "Λουδοβίκο βαν Μπετόβενο",
            "Λέω Παππάς" to "Λου Παππά",
            "Γ.Παππάς" to "Γ.Παππά",
        ).forEach { (from, to) -> assertEquals(to, NameForms.settled(from, to, null)) }
    }

    @Test
    fun `an unfinished reply changes nothing, and the call keeps to its room`(): Unit = runBlocking {
        val cut = ModelOutcome.Truncated("100: Γιώργος Παππάς | - | accusative | Γιώργο Παππά", TokenUsage.NONE)
        val model = FakeModelProvider(listOf(FakeModelProvider.Reply.Returns(cut)))
        val answer = Answer.Composed(listOf(Variant("ρώτησε τον Γιώργος Παππάς")))

        assertEquals(answer, NameCheck(model).corrected(answer, 10_000) { STORED })
        assertEquals(listOf(5_000, 5_000), model.requests.map { it.maxTokens })
    }

    @Test
    fun `a name one reading passes over is taken from the other`() {
        val line = "ο Τζον Smith ρώτησε τον Γιώργος Παππάς"
        val right = "100: Τζον Smith | John Smith | n | John Smith"
        val partial = "100: Τζον | John Smith | n | John Smith\n100: Γιώργος Παππάς | - | accusative | Γιώργο Παππά"
        listOf(listOf(right, partial), listOf(partial, right)).forEach { (first, second) ->
            assertEquals("ο John Smith ρώτησε τον Γιώργο Παππά", corrected(line, first, second))
        }
        val given = "100: Γιώργος Παππάς | - | accusative | Γιώργο Παππά"
        assertEquals("τον Γιώργο Παππά", corrected("τον Γιώργος Παππάς", "none", given))
    }

    @Test
    fun `half of a name listed alone does not say the other half twice`() {
        val given = "100: Τζον | John Smith | n | John Smith"
        val surname = "100: Σμιθ | John Smith | n | John Smith"
        listOf("ο Τζον Smith είπε", "ο John Σμιθ είπε", "ο Τζον Σμιθ είπε").forEach { line ->
            assertEquals(line, corrected(line, "$given\n$surname"))
        }
        val greek = "τον Γιώργος Παππάς"
        assertEquals(greek, corrected(greek, "100: Γιώργος | Γιώργος Παππάς | accusative | Γιώργο Παππά"))
    }

    @Test
    fun `a stray blank costs nothing, and a stored name may end in a mark`() {
        assertEquals("ο John Smith είπε", corrected("ο Τζον είπε", "100:  Τζον  |  John Smith | n | John Smith"))
        val role = "100: Τζον Σμιθ | Ann Lee (HR) | n | Ann Lee (HR)"
        assertEquals("η Ann Lee (HR) είπε", corrected("η Τζον Σμιθ είπε", role))
        val whole = "η Ann Lee (HR) είπε"
        assertEquals(whole, corrected(whole, "100: Ann Lee | Ann Lee (HR) | n | Ann Lee (HR)"))
    }

    @Test
    fun `a call too small to finish is not made`(): Unit = runBlocking {
        val model = FakeModelProvider()
        val answer = Answer.Composed(listOf(Variant("ρώτησε τον Γιώργος Παππάς")))
        assertEquals(answer, NameCheck(model).corrected(answer, Budget.FLOOR) { STORED })
        assertEquals(0, model.callCount)
    }

    @Test
    fun `the prose and the body are corrected alike whatever blanks stand around a line`(): Unit = runBlocking {
        val line = "ρώτησε τον Γιώργος Παππάς"
        val answer = Answer.Composed(listOf(Variant(prose = line, body = listOf(Piece.Prose("  $line ")))))
        val reply = FakeModelProvider.Reply.of("100: Γιώργος Παππάς | - | accusative | Γιώργο Παππά")
        val variant = NameCheck(FakeModelProvider(listOf(reply))).corrected(answer, ROOM) { STORED }.variants.single()
        assertEquals("ρώτησε τον Γιώργο Παππά", variant.prose)
        assertEquals(listOf<Piece>(Piece.Prose("  ρώτησε τον Γιώργο Παππά ")), variant.body)
    }

    @Test
    fun `a stored name already beside its short form is not said twice`() {
        assertEquals(
            "στον John Smith, είπε",
            corrected("στον Τζον (John Smith), είπε", "100: Τζον | John Smith | dative | John Smith"),
        )
    }

    @Test
    fun `a name standing more often than it is listed is left alone`() {
        val line = "Γιώργος Παππάς και Γιώργος Παππάς"
        assertEquals(line, corrected(line, "100: Γιώργος Παππάς | - | accusative | Γιώργο Παππά"))
    }

    @Test
    fun `a given name alone is told from the same one inside a full name`() {
        assertEquals(
            "ο Άρης Ράλλης και τον Άρη",
            corrected(
                "ο Άρης Ράλλης και τον Άρης",
                "100: Άρης Ράλλης | Άρης Ράλλης | n | Άρης Ράλλης\n100: Άρης | - | accusative | Άρη",
            ),
        )
    }

    @Test
    fun `a finding is corrected in the body and in the claim, and keeps its citation`(): Unit = runBlocking {
        val cites = setOf(SpanId(RecordKind.MESSAGE, ExternalId(Source.TELEGRAM, "a message"), 0))
        val answer = Answer.Composed(
            listOf(Variant("Εισαγωγή", listOf(Claim("ρώτησε τον Γιώργος Παππάς", cites)))),
        )
        val model = FakeModelProvider(
            listOf(FakeModelProvider.Reply.of("477: Γιώργος Παππάς | - | accusative | Γιώργο Παππά")),
        )

        val variant = NameCheck(model).corrected(answer, ROOM) { STORED }.variants.single()

        val claim = Claim("ρώτησε τον Γιώργο Παππά", cites)
        assertEquals(listOf(claim), variant.claims)
        assertTrue(Piece.Cited(claim) in variant.body)
        assertEquals("Εισαγωγή", variant.prose)
        assertTrue(model.requests.all { it.effort == Effort.MEDIUM })
    }

    @Test
    fun `no two lines are called the same, and none is called by its place`(): Unit = runBlocking {
        val model = FakeModelProvider()
        val lines = (1..1_000).map { "γραμμή $it" }
        NameCheck(model).corrected(Answer.Composed(listOf(Variant(lines.joinToString("\n")))), ROOM) { STORED }

        val called = Regex("(?m)^(\\d+): γραμμή").findAll(model.requests.first().prompt).map { it.groupValues[1] }
        assertEquals(1_000, called.toSet().size)
        assertTrue(called.zipWithNext().none { (one, next) -> next.toInt() == one.toInt() + 1 })
    }

    @Test
    fun `an answer wholly in Latin script spends nothing`(): Unit = runBlocking {
        val model = FakeModelProvider()
        val answer = Answer.Composed(listOf(Variant("John Smith asked for the draft.")))

        assertEquals(answer, NameCheck(model).corrected(answer, ROOM) { STORED })
        assertEquals(0, model.callCount)
    }

    private fun corrected(line: String, vararg replies: String): String = runBlocking {
        val model = FakeModelProvider(replies.map { FakeModelProvider.Reply.of(it) })
        NameCheck(model).corrected(Answer.Composed(listOf(Variant(line))), ROOM) { STORED }.variants.single().prose
    }

    private companion object {
        val STORED = setOf("Γιώργος Παππάς", "Άρης Ράλλης", "John Smith", "Maria de Silva", "A | B", "Ann Lee (HR)")
        const val ROOM = 100_000
    }
}
