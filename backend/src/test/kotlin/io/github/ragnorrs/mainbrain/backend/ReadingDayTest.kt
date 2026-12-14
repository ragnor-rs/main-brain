package io.github.ragnorrs.mainbrain.backend

import io.github.ragnorrs.mainbrain.backend.config.BackendConfig
import io.github.ragnorrs.mainbrain.domain.TokenUsage
import io.github.ragnorrs.mainbrain.domain.answer.shape.freeform.LoopAllowance
import kotlinx.coroutines.runBlocking
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What a day still allows a question to read, and what the day is told a question's reading cost.
 *
 * The answer path's one tie to a day. What is held is that the tie is as narrow as it is meant to
 * be: a figure of what is left, never negative, counted the way a pass's day is counted, and a
 * record that cannot cost the reader an answer already composed.
 */
class ReadingDayTest {

    private val noon: Clock = Clock.fixed(Instant.parse("2031-03-04T12:00:00Z"), ZoneOffset.UTC)

    private val allowance = DayAllowance(inputTokens = 1_000, outputTokens = 200)

    @Test
    fun `a day nothing has read on has the whole allowance left`(): Unit = runBlocking {
        assertEquals(LoopAllowance.Left(1_000, 200), ReadingDay(FakeSpendLedger(), allowance, noon).left())
    }

    @Test
    fun `what was written to cache counts on the input side, and what was read from it does not`(): Unit =
        runBlocking {
            // A loop reads its own prefix back on every round, so its spend sits in these two
            // counters: the write is dearer than fresh input and the read a tenth of it.
            val ledger = FakeSpendLedger().apply {
                readingBefore = TokenUsage(
                    inputTokens = 100,
                    outputTokens = 50,
                    cacheReadTokens = 5_000,
                    cacheWriteTokens = 300,
                )
            }

            assertEquals(LoopAllowance.Left(600, 150), ReadingDay(ledger, allowance, noon).left())
        }

    @Test
    fun `a day overspent has nothing left, never less than nothing`(): Unit = runBlocking {
        // The question that crosses the line is allowed to finish, so the day can be over.
        val ledger = FakeSpendLedger().apply { readingBefore = TokenUsage(inputTokens = 4_000, outputTokens = 900) }

        assertEquals(LoopAllowance.Left(0, 0), ReadingDay(ledger, allowance, noon).left())
    }

    @Test
    fun `a question's reading is charged to the reading account and then counted against the day`(): Unit =
        runBlocking {
            val ledger = FakeSpendLedger()
            val day = ReadingDay(ledger, allowance, noon)

            day.charge(TokenUsage(inputTokens = 400, outputTokens = 60))

            assertEquals(listOf(TokenUsage(inputTokens = 400, outputTokens = 60)), ledger.reading)
            assertTrue(ledger.charges.isEmpty(), "a question's reading was charged to a pass")
            assertEquals(LoopAllowance.Left(600, 140), day.left())
        }

    @Test
    fun `a question that spent nothing writes no row`(): Unit = runBlocking {
        val ledger = FakeSpendLedger()

        ReadingDay(ledger, allowance, noon).charge(TokenUsage.NONE)

        assertTrue(ledger.reading.isEmpty())
    }

    @Test
    fun `a store that refuses the charge does not cost the answer`(): Unit = runBlocking {
        // Called once the answer is composed. Raised, it would discard a reply already paid for to
        // protect a figure.
        val ledger = FakeSpendLedger().apply { failingCharge = IllegalStateException("the store went away") }

        ReadingDay(ledger, allowance, noon).charge(TokenUsage(inputTokens = 400, outputTokens = 60))

        assertTrue(ledger.reading.isEmpty())
    }

    @Test
    fun `a ledger that cannot be read leaves nothing to read by, rather than failing the question`(): Unit =
        runBlocking {
            // Asked before the model is. Raised, it would cost a question its answer over a figure;
            // answered as plenty, a day nobody could read would be a day with no bound.
            val ledger = FakeSpendLedger().apply { failingRead = IllegalStateException("the store went away") }

            assertEquals(LoopAllowance.Left(0, 0), ReadingDay(ledger, allowance, noon).left())
        }

    @Test
    fun `the reading's allowance is a share of the configured pair, strictly less than it`() {
        val configured = passes()

        val reading = BackendContainer.readingAllowance(configured)

        assertEquals(650_000, reading.inputTokens)
        assertEquals(180_000, reading.outputTokens)
        assertTrue(reading.inputTokens < configured.inputTokensPerDay)
        assertTrue(reading.outputTokens < configured.outputTokensPerDay)
    }

    @Test
    fun `a pair too small to share still yields an allowance rather than a refusal`() {
        val reading = BackendContainer.readingAllowance(passes(input = 1, output = 1))

        assertEquals(1, reading.inputTokens)
        assertEquals(1, reading.outputTokens)
    }

    /** A pass configuration read as a deployment's is, carrying the two figures this divides. */
    private fun passes(input: Long? = null, output: Long? = null) =
        BackendConfig.fromEnv(
            mapOf(
                "DATABASE_URL" to "jdbc:postgresql://postgres:5432/mainbrain",
                "DATABASE_USER" to "mainbrain",
                "DATABASE_PASSWORD" to "a password",
                "BACKEND_SECRET" to "a shared secret",
            ).let { required ->
                required +
                    listOfNotNull(
                        input?.let { "RECOGNITION_INPUT_TOKENS_PER_DAY" to it.toString() },
                        output?.let { "RECOGNITION_OUTPUT_TOKENS_PER_DAY" to it.toString() },
                    )
            }::get,
        ).passes
}
