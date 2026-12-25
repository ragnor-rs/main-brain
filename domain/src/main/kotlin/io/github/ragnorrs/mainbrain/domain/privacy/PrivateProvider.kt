package io.github.ragnorrs.mainbrain.domain.privacy

import io.github.ragnorrs.mainbrain.domain.BatchOutcome
import io.github.ragnorrs.mainbrain.domain.Collected
import io.github.ragnorrs.mainbrain.domain.ModelOutcome
import io.github.ragnorrs.mainbrain.domain.ModelProvider
import io.github.ragnorrs.mainbrain.domain.ModelRequest
import io.github.ragnorrs.mainbrain.domain.ModelUnavailable
import io.github.ragnorrs.mainbrain.domain.SubmissionId
import io.github.ragnorrs.mainbrain.domain.ToolResult
import io.github.ragnorrs.mainbrain.domain.ToolSpec
import io.github.ragnorrs.mainbrain.domain.ToolThread
import io.github.ragnorrs.mainbrain.domain.ToolTurn
import io.github.ragnorrs.mainbrain.domain.language.Languages
import kotlinx.coroutines.CancellationException

/**
 * A [ModelProvider] that sends no name, address, number or unknown word, and hands back a reply with
 * every one of them in place.
 *
 * Everything that reaches a model goes through one of these, so no caller has to remember to. **Where
 * the people the store knows cannot be read, nothing is sent**: the call fails as a provider that
 * could not be reached, which every caller already survives.
 */
class PrivateProvider(
    private val model: ModelProvider,
    private val masking: Masking,
    private val languages: Languages,
    private val submitted: SubmittedMarks,
    private val counted: (Counted) -> Unit = {},
) : ModelProvider {

    /** The model's own, because what a derivation found does not change with how it was asked. */
    override fun version(): String = model.version()

    override suspend fun respond(request: ModelRequest): ModelOutcome {
        val marks = Marks(languages)
        val sent = held { masking.masked(request, marks) }
        return model.respond(sent).restored(marks).also { count(marks) }
    }

    override suspend fun respond(request: ModelRequest, written: (String) -> Unit): ModelOutcome {
        val marks = Marks(languages)
        val sent = held { masking.masked(request, marks) }
        val stream = StreamedMarks(marks, written)
        val outcome = model.respond(sent, stream::feed)
        stream.flush()
        return outcome.restored(marks).also { count(marks) }
    }

    override suspend fun converse(
        request: ModelRequest,
        tools: List<ToolSpec>,
        written: (String) -> Unit,
    ): ToolTurn {
        val marks = Marks(languages)
        val sent = held { masking.masked(request, marks) }
        val stream = StreamedMarks(marks, written)
        val turn = model.converse(sent, tools, stream::feed)
        stream.flush()
        return turn.restored(marks).also { count(marks) }
    }

    override suspend fun resume(
        thread: ToolThread,
        results: List<ToolResult>,
        maxTokens: Int,
        withdrawn: String?,
        written: (String) -> Unit,
    ): ToolTurn {
        val held = thread as? PrivateThread ?: error("A thread this provider did not hand out cannot be resumed by it.")
        val texts = held { masking.masked(results.map { it.text } + listOfNotNull(withdrawn), held.marks) }
        val stream = StreamedMarks(held.marks, written)
        val turn = model.resume(
            thread = held.thread,
            results = results.zip(texts) { result, text -> result.copy(text = text) },
            maxTokens = maxTokens,
            withdrawn = withdrawn?.let { texts.last() },
            written = stream::feed,
        )
        stream.flush()
        return turn.restored(held.marks).also { count(held.marks) }
    }

    override suspend fun submit(requests: Map<String, ModelRequest>): SubmissionId {
        val marked = requests.mapValues { (_, request) ->
            val marks = Marks(languages)
            held { masking.masked(request, marks) } to marks
        }
        val id = model.submit(marked.mapValues { (_, sent) -> sent.first })
        held { submitted.keep(id, marked.mapValues { (_, sent) -> sent.second.kept() }) }
        counted(marked.values.map { it.second.counted() }.reduceOrNull(Counted::plus) ?: Counted(emptyMap(), 0))
        return id
    }

    /** A reply whose marks were not kept was sent before there were any, and is handed on as it is. */
    override suspend fun collect(submission: SubmissionId): Collected {
        val collected = model.collect(submission) as? Collected.Ready ?: return Collected.Waiting
        val kept = held { submitted.of(submission) }
        return Collected.Ready(
            collected.replies.mapValues { (key, reply) ->
                val marks = kept[key]?.let { Marks(languages, it) }
                if (reply is BatchOutcome.Replied && marks != null) {
                    BatchOutcome.Replied(reply.outcome.restored(marks))
                } else {
                    reply
                }
            },
        )
    }

    private fun count(marks: Marks) = counted(marks.counted())

    private fun ToolTurn.restored(marks: Marks): ToolTurn = when (this) {
        is ToolTurn.Finished -> ToolTurn.Finished(outcome.restored(marks))
        is ToolTurn.Calling -> copy(
            calls = calls.map { call ->
                call.copy(arguments = call.arguments.mapValues { (_, said) -> marks.restored(said, loose = true) })
            },
            thread = PrivateThread(thread, marks),
        )
    }

    /** Runs what a request may not be sent without, so that its failure sends nothing. */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun <T> held(read: suspend () -> T): T = try {
        read()
    } catch (failure: CancellationException) {
        throw failure
    } catch (failure: Exception) {
        throw ModelUnavailable("What may not be sent could not be told, so nothing was.", failure)
    }
}

/** An exchange of turns and the marks every turn of it shares. */
private class PrivateThread(val thread: ToolThread, val marks: Marks) : ToolThread

private fun ModelOutcome.restored(marks: Marks): ModelOutcome = when (this) {
    is ModelOutcome.Answered -> copy(text = marks.restoredReply(text))
    is ModelOutcome.Truncated -> copy(partial = marks.restoredReply(partial))
    is ModelOutcome.Paused -> copy(partial = marks.restoredReply(partial))
    is ModelOutcome.Refused -> this
}

/** How much was replaced in what was sent, by kind, and how many marks came back that nobody issued. */
data class Counted(val replaced: Map<MarkKind, Int>, val unissued: Int) {
    operator fun plus(other: Counted) = Counted(
        replaced = MarkKind.entries.associateWith { (replaced[it] ?: 0) + (other.replaced[it] ?: 0) },
        unissued = unissued + other.unissued,
    )
}

/**
 * What the marks of a submission stand for, kept for as long as its replies may take.
 *
 * In the store and not in memory, because a submission is collected by whichever process is running
 * when it lands.
 */
interface SubmittedMarks {

    suspend fun keep(submission: SubmissionId, marks: Map<String, KeptMarks>)

    /** By request key, and empty for a submission none were kept for. */
    suspend fun of(submission: SubmissionId): Map<String, KeptMarks>
}
