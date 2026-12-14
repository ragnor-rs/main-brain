package io.github.ragnorrs.mainbrain.backend

import io.github.ragnorrs.mainbrain.domain.SpendLedger
import io.github.ragnorrs.mainbrain.domain.TokenUsage
import io.github.ragnorrs.mainbrain.domain.answer.shape.freeform.LoopAllowance
import io.github.ragnorrs.mainbrain.domain.answer.shape.freeform.LoopTrace
import io.github.ragnorrs.mainbrain.domain.answer.shape.freeform.Stopped
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import org.slf4j.LoggerFactory
import java.time.Clock

private val log = LoggerFactory.getLogger("io.github.ragnorrs.mainbrain.backend.ReadingDay")

/**
 * What today still allows a question to read, taken from the ledger the passes' days are taken from.
 *
 * **The answer path's one tie to a day, and it is tied here rather than in a shape.** A shape is
 * handed how much reading is left and nothing else, so the most a spent day can do is send a
 * question back to its ranked read — never leave it unanswered, which is the property the answer
 * path keeps from the passes. The calendar and the figures are this module's for the reason they
 * are the driver's: a day is a clock and a zone, and an allowance is a deployment's decision.
 *
 * The day is the UTC one a sweep is charged to — see [Day] — so a question and a pass that spend in
 * the same hour are charged to the same day.
 *
 * [allowance] is this account's own, a share of what a deployment configured: see
 * `BackendContainer.readingAllowance`.
 */
internal class ReadingDay(
    private val ledger: SpendLedger,
    private val allowance: DayAllowance,
    private val clock: Clock = Clock.systemUTC(),
) : LoopAllowance {

    /**
     * What is left of the day on each axis, floored at nothing.
     *
     * **Never raised**, for the reason [charge] is not: this is asked before the model is, and a
     * ledger that did not answer would otherwise cost a question its answer over a figure. Nothing
     * is what it says instead.
     *
     * What writing a cache entry cost counts on the input side, as [DayAllowance] counts it: a loop
     * reads its own prefix back from cache on every round, so most of what it writes it writes
     * there, and a figure reading fresh input alone would call a day barely touched that was spent.
     */
    @Suppress("TooGenericExceptionCaught")
    override suspend fun left(): LoopAllowance.Left {
        val day = Day.around(clock.instant())
        val spent = try {
            ledger.readingSpentBetween(day.from, day.until)
        } catch (failure: Exception) {
            rethrowIfCancelled(failure)
            // Nothing left rather than everything: a day nobody could read is not a day with room,
            // and the cost of being wrong this way is a question answered from its first search.
            log.warn(
                "What today's reading has cost could not be read, so this question is offered no " +
                    "reads beyond its first search.",
                failure,
            )
            return LoopAllowance.Left(0, 0)
        }
        return LoopAllowance.Left(
            inputTokens = (allowance.inputTokens - spent.inputTokens - spent.cacheWriteTokens).coerceAtLeast(0),
            outputTokens = (allowance.outputTokens - spent.outputTokens).coerceAtLeast(0),
        )
    }

    /**
     * Record what one question's reading was billed.
     *
     * **Never raised.** This is called once the answer is composed, so a store that refused the row
     * would otherwise cost the reader an answer already paid for, to protect a figure. What is lost
     * instead is one question's share of the day's total, and the line below is what says so.
     */
    @Suppress("TooGenericExceptionCaught")
    override suspend fun charge(usage: TokenUsage) {
        if (usage == TokenUsage.NONE) return
        try {
            ledger.chargeReading(usage)
        } catch (failure: Exception) {
            rethrowIfCancelled(failure)
            log.warn(
                "A question's reading was billed {} in / {} out, {} written to cache, and could not " +
                    "be recorded against the day, so today's reading allowance is that much looser.",
                usage.inputTokens,
                usage.outputTokens,
                usage.cacheWriteTokens,
                failure,
            )
        }
    }
}

/** Let a real cancellation keep travelling, where a store failure is logged and swallowed. */
private suspend fun rethrowIfCancelled(failure: Throwable) {
    if (failure is CancellationException && !currentCoroutineContext().isActive) throw failure
}

/**
 * What a question's loop did, written where an operator reads.
 *
 * A line per call and one per loop. The model's own calls are logged where every call passes; what
 * nothing else says is which read was asked for, how it ended, and which bound cut the reading
 * short — the fact the answer tells its reader and a log otherwise would not hold.
 */
internal object LoggedLoopTrace : LoopTrace {

    override fun read(step: Int, tool: String, came: LoopTrace.Came) {
        log.info("reading round {}: {} {}.", step, tool, came.name.lowercase())
    }

    override fun ended(steps: Int, spent: TokenUsage, stopped: Stopped?) {
        if (steps == 0 && stopped == null) return
        log.info(
            "reading ended after {} round(s), {}: {} in / {} out, {} cache read / {} cache written.",
            steps,
            stopped?.let { "stopped on ${it.name.lowercase()}" } ?: "by the model",
            spent.inputTokens,
            spent.outputTokens,
            spent.cacheReadTokens,
            spent.cacheWriteTokens,
        )
    }
}
