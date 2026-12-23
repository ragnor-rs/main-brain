package io.github.ragnorrs.mainbrain.domain.answer.shape.freeform

import io.github.ragnorrs.mainbrain.domain.ModelOutcome
import io.github.ragnorrs.mainbrain.domain.ModelProvider
import io.github.ragnorrs.mainbrain.domain.ModelReplyUnreadable
import io.github.ragnorrs.mainbrain.domain.ModelRequest
import io.github.ragnorrs.mainbrain.domain.ModelUnavailable
import io.github.ragnorrs.mainbrain.domain.TokenUsage
import io.github.ragnorrs.mainbrain.domain.ToolCall
import io.github.ragnorrs.mainbrain.domain.ToolResult
import io.github.ragnorrs.mainbrain.domain.ToolTurn
import io.github.ragnorrs.mainbrain.domain.answer.Answer
import io.github.ragnorrs.mainbrain.domain.answer.Assembled
import io.github.ragnorrs.mainbrain.domain.answer.Budget
import io.github.ragnorrs.mainbrain.domain.answer.Exchange
import io.github.ragnorrs.mainbrain.domain.answer.Fault
import io.github.ragnorrs.mainbrain.domain.answer.Grouping
import io.github.ragnorrs.mainbrain.domain.answer.GroupingKey
import io.github.ragnorrs.mainbrain.domain.answer.Offer
import io.github.ragnorrs.mainbrain.domain.answer.Progress
import io.github.ragnorrs.mainbrain.domain.answer.Reply
import io.github.ragnorrs.mainbrain.domain.answer.Retrieval
import io.github.ragnorrs.mainbrain.domain.answer.Sizing
import io.github.ragnorrs.mainbrain.domain.answer.Stage
import io.github.ragnorrs.mainbrain.domain.answer.Unfolding
import io.github.ragnorrs.mainbrain.domain.answer.belonging
import io.github.ragnorrs.mainbrain.domain.answer.offered
import io.github.ragnorrs.mainbrain.domain.index.Span
import io.github.ragnorrs.mainbrain.domain.record.RecordKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.time.ZoneId

/**
 * What the fallback's model may read beyond the ranking it was handed, and what bounds the reading.
 *
 * One value rather than four parameters threaded through every constructor between a composition
 * root and the stage that reads them, because they are one decision: with no [reads] there is no
 * loop, and the other three bound a loop.
 *
 * The default is the fallback with nothing to read further by, which answers from its ranked read
 * in one call — what a process holding no read surface gets, and what every test not about the loop
 * constructs.
 */
data class Reading(
    val reads: List<CorpusRead> = emptyList(),
    val bounds: LoopBounds = LoopBounds.STANDARD,
    val allowance: LoopAllowance = LoopAllowance.UNBOUNDED,
    val trace: LoopTrace = LoopTrace.SILENT,
) {
    init {
        require(reads.distinctBy { it.spec.name }.size == reads.size) {
            "Two reads share a name, so a call naming it could not say which it meant."
        }
    }
}

/**
 * What one question may spend on reading further.
 *
 * **Two bounds, because a loop has two ways to run away.** [steps] counts rounds: a model that
 * keeps finding one more thing to look up is stopped by it however cheap each round is.
 * [inputTokens] and [outputTokens] count cost: every round re-reads the exchange so far, so a few
 * rounds over long conversations cost what many rounds over short ones do, and a count of rounds
 * says nothing about which. Either running out ends the reading and not the answer — see [ReadLoop].
 *
 * **Both token axes, for the reason a day's allowance has both.** The provider prices them apart,
 * and in a loop it is the input side that grows: the output of a round is a call a line long, while
 * its input is everything read so far. What writing a cache entry cost counts on the input side, as
 * it does for a day, since a prompt that caches well moves its spend into that counter.
 *
 * **Not configuration.** What a deployment turns is how much a day may spend, which caps this from
 * outside; these three are the code's, as a single call's ceiling is and for the same reason — a
 * bound lowered to save money buys answers that stop short and say so.
 */
data class LoopBounds(val steps: Int, val inputTokens: Long, val outputTokens: Long) {

    init {
        require(steps > 0) { "A loop allowed no round reads nothing, which is having no reads at all." }
        require(inputTokens > 0 && outputTokens > 0) { "A loop allowed no spend reads nothing." }
    }

    companion object {

        /**
         * Eight rounds, and what eight rounds over ordinary threads come to with room to spare.
         *
         * The rounds are sized for the two questions the loop exists for: an aggregate, which is a
         * listing paged a few times, and a follow-up, which is a search, a thread, and a second
         * thread the first pointed at. The token figures are a ceiling and not an estimate: a round
         * reads its prefix from cache, so what a question is billed is well under them, and what
         * they stop is the question that reads five hundred messages eight times.
         */
        val STANDARD = LoopBounds(steps = 8, inputTokens = 400_000, outputTokens = 48_000)
    }
}

/**
 * What today still allows the loop, and where a loop's spend is recorded.
 *
 * **A port of the answer path's own, and deliberately not the spend ledger.** The answer path
 * answers on a day whose allowance is spent, and a shape handed the ledger could decide otherwise.
 * What this offers is narrower and cannot: how much reading the day has left, which bounds the
 * rounds a question may take and nothing else. With nothing left the fallback answers from its
 * ranked read, as it does with no reads at all.
 *
 * Which instants bound a day, and what the day is allowed, are whoever implements this to know:
 * `:domain` holds neither a calendar nor a deployment's figures.
 */
interface LoopAllowance {

    /** What the day has left for reading, on each axis. Nothing left is zero, never negative. */
    suspend fun left(): Left

    /**
     * Record that the provider billed [usage] for one question's reading.
     *
     * Every turn after the opening one, the turn that answers included: once a question has read
     * on, the rest of its exchange is what the reading cost, and a figure that left the last turn
     * out would let the day run over by a call per question. The opening turn is not in it. That
     * call is the one the fallback made before it could read at all, so a question that reads
     * nothing costs the day nothing, and a day of ordinary questions cannot withdraw the reads
     * from the one that needs them.
     */
    suspend fun charge(usage: TokenUsage)

    /** How much reading a day has left, as [LoopBounds] counts it. */
    data class Left(val inputTokens: Long, val outputTokens: Long)

    companion object {

        /** No day is consulted and nothing is recorded, which is a process with no ledger to read. */
        val UNBOUNDED: LoopAllowance = object : LoopAllowance {
            override suspend fun left() = Left(Long.MAX_VALUE, Long.MAX_VALUE)
            override suspend fun charge(usage: TokenUsage) = Unit
        }
    }
}

/**
 * Why a question's reading ended before the model was done with it.
 *
 * [said] is what the model is told, and it is a model instruction: nothing renders it to a person.
 */
enum class Stopped(internal val said: String) {
    STEPS("this question has used every round of reads one question is allowed"),
    CEILING("this question has reached what one question may spend on reading"),
    DAY("today's allowance for reading beyond the first search is spent"),
    BUDGET("this request has little left to spend, and what is left is for the answer"),
}

/**
 * Hears what a loop did, for whoever operates it.
 *
 * The answer says what it could not reach; this is the same fact for a reader of the log, who has
 * no answer in front of them. Two calls rather than a line per turn, because a model call already
 * logs its own cost where every call passes.
 */
interface LoopTrace {

    /** One call of round [step], and how it ended. */
    fun read(step: Int, tool: String, came: Came)

    /** The loop is over: how many rounds ran, what the stage spent, and what cut it short if anything did. */
    fun ended(steps: Int, spent: TokenUsage, stopped: Stopped?)

    /** How one call ended. */
    enum class Came { HELD, REFUSED, FAILED, WITHHELD }

    companion object {
        val SILENT: LoopTrace = object : LoopTrace {
            override fun read(step: Int, tool: String, came: Came) = Unit
            override fun ended(steps: Int, spent: TokenUsage, stopped: Stopped?) = Unit
        }
    }
}

/**
 * The fallback's model call, with the corpus inside the loop.
 *
 * **It opens as the single call it replaces and goes further only where the model asks to.** The
 * prompt is the one assembly built from the ranked read, so a question that read answers costs one
 * call and reads as it always did. What is new is that the model may ask for a read, be handed what
 * it returned, and ask again — which is how an answer reaches what one ranking cannot: a count over
 * everything of a kind, or a second lookup that depends on what the first turned up.
 *
 * **What a read returns joins the retrieved material, numbered on from what was offered**, and the
 * exchange this settles with carries all of it. So a claim resting on something the model read for
 * itself is checked by the same gate, against the same kind of set, as one resting on the ranking —
 * the reason `Progress.Settled` carries an exchange at all.
 *
 * **Every bound ends the reading and none ends the answer.** A round limit, a cost ceiling, a day
 * with nothing left and a request with little left are one mechanism: the tools are withdrawn, the
 * calls already asked for are answered as withheld, and the model is told which bound it was and to
 * say what it could not read. The model is then asked once more with nothing to call, so the
 * exchange ends on prose. A read that fails is answered the same way, as a failure, and the loop
 * goes on. What the reader is owed in each case is the gap named rather than filled — which the
 * instruction asks for and nothing here can check, since a sentence about what was not read cites
 * nothing.
 *
 * **The one thing that does end the answer is the request's own budget running out under a turn
 * that asked.** A reserve is kept back for the turn that answers, and it is consulted between
 * turns; a single turn that spends through it leaves too little for a call worth making, so there
 * is nothing to ask the closing turn with. The request then settles as the runner settles any
 * request that has spent its budget, which is the bound every shape is under.
 *
 * **A retry runs the loop again from the ranked read.** The runner resumes at the first stage that
 * spends, which is this one, on the budget the first attempt left. The rounds and the cost
 * ceiling are counted per attempt, and the runner re-rolls at most once, so what one request may
 * read is bounded at twice either; the day is charged for both attempts and is read again before
 * the second.
 */
// One parameter per port the loop reaches and per decision a shape makes about it; `Reading`
// already folds the four that are one decision.
@Suppress("LongParameterList")
class ReadLoop(
    private val model: ModelProvider,
    private val reading: Reading,
    private val retrieval: Retrieval,
    private val grouping: Grouping,
    private val zone: ZoneId,
    private val sizing: Sizing = Sizing.ANSWERING,
) : Stage {

    override val spendsModel: Boolean get() = true

    override suspend fun apply(exchange: Exchange): Progress {
        val assembled = exchange.assembled
            ?: error(
                "The loop was reached with nothing assembled. It opens with the prompt assembly " +
                    "built from the ranked read, and a stage list without one has nothing to send.",
            )
        val run = Run(exchange, assembled, reading.allowance.left())
        return try {
            val outcome = run.drive()
            settled(run.ended, run.offer, outcome)
        } finally {
            // Whatever happened, including the request going away: every turn of reading before
            // this was billed, and a day that did not hear of it would allow the same spend again.
            withContext(NonCancellable) { reading.allowance.charge(run.read) }
            reading.trace.ended(run.steps, run.spent, run.stopped)
        }
    }

    /**
     * One request's loop: what it has spent, how far it has read, and what it has been offered.
     *
     * A class per request because the stage serves every request at once and may keep nothing; the
     * exchange is still what carries the result out, and this is gone when the stage returns.
     */
    private inner class Run(entry: Exchange, private val assembled: Assembled, private val left: LoopAllowance.Left) {

        var spent: TokenUsage = TokenUsage.NONE
            private set

        /** What the turns after the opening one were billed: the reading, as a day and a ceiling count it. */
        var read: TokenUsage = TokenUsage.NONE
            private set
        var steps: Int = 0
            private set
        var stopped: Stopped? = null
            private set

        private var current: Exchange = entry
        private val spans = assembled.offer.spans.toMutableList()
        private val retrieved = entry.retrieved.toMutableList()
        private val people = entry.parties.toMutableSet()
        private val bodies = mutableSetOf<GroupingKey>()
        private var sectioned = false
        private var withdrawn = false
        private var opened = false

        /** The exchange as it stands, carrying everything read so far. */
        val ended: Exchange get() = current.copy(retrieved = retrieved.toList(), parties = people.toSet())

        /** Every number offered so far, the ranked read's and each read's after it. */
        val offer: Offer get() = Offer(spans.toList())

        /** Ask, answer what is asked for, and go on until a turn finishes: that turn's outcome. */
        suspend fun drive(): ModelOutcome {
            val closed = if (reading.reads.isEmpty()) null else stop()
            val opening = when {
                reading.reads.isEmpty() -> request(null)
                closed != null -> request(NO_READS + closed.said + ANSWER_FROM_THIS)
                else -> request(threads())
            }
            val tools = if (closed == null) reading.reads.map { it.spec } else emptyList()
            var turn = taken(::charge, { offer }) { written -> model.converse(opening, tools, written) }
            while (true) {
                charge(turn.usage)
                opened = true
                turn = when (turn) {
                    is ToolTurn.Finished -> return turn.outcome
                    is ToolTurn.Calling -> answered(turn) ?: return ModelOutcome.Paused("", TokenUsage.NONE)
                }
            }
        }

        /**
         * The turn after [turn], its calls made or withheld, or `null` where nothing is left to ask with.
         *
         * **Asked twice whether the reading goes on, either side of the round.** Before it, because
         * the turn that asked has just been charged and may itself have crossed a bound; after it,
         * so that a round which was the last one allowed is followed by a turn that cannot ask —
         * otherwise the model spends a turn composing calls that are answered as withheld.
         */
        private suspend fun answered(turn: ToolTurn.Calling): ToolTurn? {
            // A turn asking after the tools were withdrawn has nothing to be answered with, and
            // answering it as withheld again would be a loop with no bound left to end it.
            if (withdrawn || !current.budget.worthSpending) return null
            val before = stop()
            val results = if (before == null) {
                steps++
                turn.calls.map { made(it) }
            } else {
                turn.calls.map { call ->
                    reading.trace.read(steps, call.name, LoopTrace.Came.WITHHELD)
                    ToolResult(call.id, WITHHELD + before.said + ".", failed = true)
                }
            }
            val closing = before ?: stop()
            withdrawn = closing != null
            val note = closing?.let { NO_FURTHER + it.said + ANSWER_NOW }
            return taken(::charge, { offer }) { written -> model.resume(turn.thread, results, ceiling, note, written) }
        }

        /** Why the reading may not go on, or `null` while it may. Remembered, for the trace. */
        private fun stop(): Stopped? {
            val input = read.inputTokens + read.cacheWriteTokens
            val why = when {
                left.inputTokens <= input || left.outputTokens <= read.outputTokens -> Stopped.DAY
                steps >= reading.bounds.steps -> Stopped.STEPS
                input >= reading.bounds.inputTokens || read.outputTokens >= reading.bounds.outputTokens ->
                    Stopped.CEILING
                current.budget.remaining < ANSWER_RESERVE -> Stopped.BUDGET
                else -> null
            }
            if (why != null) stopped = why
            return why
        }

        private fun charge(usage: TokenUsage) {
            spent += usage
            if (opened) read += usage
            current = current.spending(usage)
        }

        private val ceiling: Int get() = minOf(sizing.ceiling, current.budget.remaining)

        /** The reads on offer, by name, for a call that named none of them. */
        private val names: String get() = reading.reads.joinToString { it.spec.name }

        private fun request(appendix: String?): ModelRequest = ModelRequest(
            system = assembled.system,
            prompt = if (appendix.isNullOrBlank()) assembled.prompt else assembled.prompt + "\n" + appendix,
            maxTokens = ceiling,
            effort = sizing.effort,
        )

        /**
         * The conversations the ranked material is from, by the numbers it was offered under.
         *
         * What makes the first read a follow-up rather than a second search: the material the model
         * opens with is turns out of threads, and reading around one needs the thread's identifier,
         * which a ranked span does not carry. Also where the bodies of work behind that material are
         * learned, so that a read bringing a second one is what asks for sections.
         */
        @Suppress("TooGenericExceptionCaught")
        private suspend fun threads(): String? {
            val messages = spans.filter { it.kind == RecordKind.MESSAGE }
            if (messages.isEmpty()) return null
            // A courtesy to the first read and not what the answer rests on, so a store that fails
            // here costs the list and never the question: the model can still search for a thread.
            val byThread = try {
                val keys = grouping.of(spans.map { it.record }.distinct())
                bodies += keys.values
                sectioned = keys.values.distinct().size > 1
                val turns = retrieval.turnsOf(messages.map { it.record }.distinct())
                messages.groupBy { turns[it.record]?.conversation }
            } catch (failure: Exception) {
                rethrowIfCancelled(failure)
                emptyMap()
            }
            val lines = byThread.mapNotNull { (thread, said) ->
                // The number each was offered under, which is its place in the whole offer and not
                // in this thread's share of it.
                thread?.let { id ->
                    "- ${threadId(id)}: " + said.joinToString(", ") { span -> Offer.written(spans.indexOf(span) + 1) }
                }
            }
            return if (lines.isEmpty()) null else (listOf(THREADS) + lines).joinToString("\n")
        }

        /** One call, made, and what the model is to read of it. A failure is an answer, not an exception. */
        @Suppress("TooGenericExceptionCaught")
        private suspend fun made(call: ToolCall): ToolResult {
            val asked = reading.reads.firstOrNull { it.spec.name == call.name }
            // The rendering is inside the guard with the read, because it reads the store too: a
            // read that came back and could not be shown is one the model was not handed.
            val (result, came) = try {
                when (val found = asked?.read(call.arguments)) {
                    null -> ToolResult(call.id, NO_SUCH_READ + names + ".", failed = true) to LoopTrace.Came.REFUSED
                    is Found.Refused -> ToolResult(call.id, found.why, failed = true) to LoopTrace.Came.REFUSED
                    is Found.Held -> ToolResult(call.id, shown(found)) to LoopTrace.Came.HELD
                }
            } catch (failure: Exception) {
                rethrowIfCancelled(failure)
                ToolResult(call.id, FAILED, failed = true) to LoopTrace.Came.FAILED
            }
            reading.trace.read(steps, call.name, came)
            return result
        }

        /**
         * What a read returned, as the model is shown it: every piece under a number it can cite.
         *
         * Printed by the function assembly prints its material with, so a block reads the same
         * whether the ranking or a read brought it.
         */
        private suspend fun shown(found: Found.Held): String {
            people += found.people
            val keys = if (found.pieces.isEmpty()) {
                emptyMap()
            } else {
                grouping.of(found.pieces.map { it.span.id.record }.distinct())
            }
            return buildString {
                appendLine(found.lead)
                // Cut by size and not by count, because what a piece weighs is its text: a page of
                // one-line findings and a page of long turns are the same number of pieces. Only
                // what is shown is numbered, so nothing can be cited that the model was not handed.
                val fitting = found.pieces.takeWhile { piece ->
                    (length < RESULT_CHARS).also { fits ->
                        if (fits) {
                            append(offered(numbered(piece.span), piece.span, keys[piece.span.id.record], zone))
                            piece.thread?.let { appendLine("$THREAD ${threadId(it)}") }
                        }
                    }
                }
                appendLine()
                if (fitting.size < found.pieces.size) {
                    appendLine("$CUT ${fitting.size} of ${found.pieces.size}$CUT_ASK")
                } else {
                    found.trail?.let { appendLine(it) }
                }
                sectioning(keys.values)?.let {
                    appendLine()
                    appendLine(it)
                }
            }
        }

        /**
         * The number [span] is cited by: the one it already has, or the next.
         *
         * A span the ranking already offered keeps its number, so one piece of evidence is never two;
         * a finding read out of a turn already shown is printed under that turn's number, which is
         * the identifier they share.
         */
        private fun numbered(span: Span): String {
            retrieved += span
            val known = spans.indexOf(span.id)
            if (known < 0) spans += span.id
            return Offer.written(if (known < 0) spans.size else known + 1)
        }

        /**
         * The sectioning rule, the first time the material comes to span more than one body of work.
         *
         * Assembly states it where the ranked read already spans several, and says nothing where it
         * does not — so a read that brings a second body of work is where the rule first becomes
         * true, and this is where it is then said. Material offered before that carried no label,
         * having had nothing to be told apart from, so what it all belongs to is said with it.
         */
        private fun sectioning(keys: Collection<GroupingKey>): String? {
            val before = bodies.toSet()
            bodies += keys
            if (sectioned || bodies.size < 2) return null
            sectioned = true
            val earlier = before.singleOrNull()?.let { "\n\n$EARLIER ${belonging(it)}." }.orEmpty()
            return Reply.sectioning() + earlier
        }
    }

    /**
     * One turn asked of the model: shown to whoever is watching as it is written, and with what a
     * failed one had cost handed to [charge] before it leaves.
     *
     * **A watcher is shown every turn, because which turn is the last is not known until it ends.**
     * What a turn writes is read against [offer] as the finished reply will be, exactly as the
     * single call's drafts are, so a turn that turns out to be the answer was shown as it was
     * written. One that turns out to be asking for a read has shown, at most, a line on its way to
     * the call; whatever was drafted from it is withdrawn, the way a rejected attempt's is. Nobody
     * watching means the turn is asked as it would be unwatched.
     *
     * **A turn that fails was billed for what the provider read before it gave up**, and the
     * failure is the only thing carrying that figure, so it is taken here on every turn.
     */
    private suspend fun taken(
        charge: (TokenUsage) -> Unit,
        offer: () -> Offer,
        ask: suspend ((String) -> Unit) -> ToolTurn,
    ): ToolTurn {
        val watching = currentCoroutineContext()[Unfolding]
        val sofar = StringBuilder()
        var drafted = false
        val turn = try {
            ask { written ->
                if (watching != null) {
                    sofar.append(written)
                    // A courtesy, as it is for the single call: a draft that fails to read or to
                    // show is skipped, never let through to end the turn it was a preview of.
                    runCatching {
                        val variants = Reply.read(sofar.toString(), offer())
                        if (variants.isNotEmpty()) {
                            watching.drafted(Answer.Composed(variants))
                            drafted = true
                        }
                    }
                }
            }
        } catch (failure: ModelUnavailable) {
            charge(failure.usage)
            throw failure
        } catch (failure: ModelReplyUnreadable) {
            charge(failure.usage)
            throw failure
        }
        if (drafted && turn is ToolTurn.Calling) watching?.withdrawn?.invoke()
        return turn
    }

    /**
     * The answer [outcome] carries, read against everything [offer] numbered, settled with [ended].
     *
     * The reading `Generate` makes of its one call, made here of the last turn: only a finished
     * reply is read, and one that carried nothing readable settles as the answer an empty corpus
     * gets, with the outcome beside it for the runner to decide what the request says.
     */
    private fun settled(ended: Exchange, offer: Offer, outcome: ModelOutcome): Progress {
        val variants = when (outcome) {
            is ModelOutcome.Answered -> Reply.read(outcome.text, offer)
            is ModelOutcome.Truncated, is ModelOutcome.Refused, is ModelOutcome.Paused -> emptyList()
        }
        return if (variants.isEmpty()) {
            Progress.Settled(Answer.InsufficientEvidence(), ended, Fault.Unreadable(outcome))
        } else {
            Progress.Settled(Answer.Composed(variants), ended)
        }
    }

    private companion object {

        /**
         * What a request keeps back from reading, for the turn that answers.
         *
         * Thinking counts against a call's ceiling, so a last turn given whatever the reading left
         * spends it reasoning and returns a truncation — an answer lost to its own research. Several
         * times the smallest call worth making, because the last turn composes over everything read.
         */
        const val ANSWER_RESERVE = 4 * Budget.FLOOR

        // Prompt text, not display text: every line below reaches a model and no interface.
        const val THREADS = "Threads the material above is from, by number, for read_conversation:"
        const val THREAD = "Thread:"
        const val EARLIER = "Everything you were given before your first read belongs to one of them:"
        const val NO_READS = "No reads beyond the material above are available for this question: "
        const val ANSWER_FROM_THIS = ". Answer from the material above, and where it does not answer the " +
            "question say what you would have needed to read."
        const val NO_FURTHER = "No further reads are available: "
        const val ANSWER_NOW = ". Answer now from what you have. Say in a sentence of its own what you " +
            "set out to read and could not, and do not fill that gap with a guess."
        const val WITHHELD = "Not read: "
        const val FAILED = "This read failed and returned nothing: the store or the index did not answer. " +
            "What it would have returned is unknown. Ask once more if the answer depends on it; " +
            "otherwise say that this could not be read rather than guessing at what it holds."
        const val NO_SUCH_READ = "There is no such read. The reads on offer are "
        const val CUT = "This result was too long to hand over whole and was cut: you have the first"
        const val CUT_ASK = " pieces of it, so it is a part. Ask for a smaller page, or for the rest by its offset."

        /**
         * How much of one read's result the model is handed, in characters.
         *
         * A read is bounded in rows and a row is not bounded in size, so a page of long turns, or
         * several of them asked for in one round, could outgrow the exchange before any bound of
         * the loop is consulted — the bounds are read between rounds. Sized to a few tens of
         * thousands of tokens: several results that large still fit one round, and the ceiling
         * stops the question that asks for many.
         */
        const val RESULT_CHARS = 120_000
    }
}

/**
 * Let a real cancellation keep travelling, where a failed read is answered.
 *
 * A cancellation is the request going away rather than the corpus being unreadable, and answered
 * as a failed read it would keep a loop turning for nobody. Tested against the active context for
 * the reason the runner's own gives: a client library that reports its own timeout this way is a
 * failure rather than a cancellation, and a context still active says which.
 */
private suspend fun rethrowIfCancelled(failure: Throwable) {
    if (failure is CancellationException && !currentCoroutineContext().isActive) throw failure
}
