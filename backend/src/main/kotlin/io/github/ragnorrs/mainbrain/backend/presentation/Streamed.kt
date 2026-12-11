package io.github.ragnorrs.mainbrain.backend.presentation

import io.github.ragnorrs.mainbrain.contract.AnswerEvent
import io.github.ragnorrs.mainbrain.contract.MessageKey
import io.github.ragnorrs.mainbrain.domain.EmbeddingsUnavailable
import io.github.ragnorrs.mainbrain.domain.ModelUnavailable
import io.github.ragnorrs.mainbrain.domain.answer.Answer
import io.github.ragnorrs.mainbrain.domain.answer.Runner
import io.github.ragnorrs.mainbrain.domain.answer.Unfolding
import io.ktor.http.ContentType
import io.ktor.server.response.respondBytesWriter
import io.ktor.server.routing.RoutingContext
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory

/** Where an answer is asked for to be shown as it is written. */
internal const val ANSWER_STREAM = "/answer/stream"

/** One JSON object per line, which a reader can act on as each line lands. */
internal val NDJSON = ContentType("application", "x-ndjson")

private val log = LoggerFactory.getLogger("io.github.ragnorrs.mainbrain.backend.presentation.streamed")

/**
 * Answer a request as a stream of [AnswerEvent]s, ending on the answer [ANSWER] would have given.
 *
 * **The same run as the unstreamed route, with somebody watching it.** The runner is asked exactly as
 * it is there and its answer is mapped by the same function, so the final line cannot differ from
 * that route's response by anything but the model's own variance.
 *
 * **Refused as the other routes refuse, before anything is written.** The acceptance is the shared
 * one, so a request either route would refuse is refused here with the same status and key; only
 * once the stream has begun does a failure have to travel as an event, because the status is gone.
 *
 * The channel is conflated, which [AnswerEvent] says a reader may rely on. The last line is sent
 * last and the channel closed behind it whatever ended the run, so conflation can drop a draft and
 * never the answer, and the stream cannot be left open with nothing more coming.
 */
internal suspend fun RoutingContext.streamAnswer(runner: Runner?) {
    val asking = accepted(runner) ?: return
    val command = asking.request.command ?: FREE_TEXT
    val events = Channel<AnswerEvent>(Channel.CONFLATED)
    val unfolding = Unfolding(
        drafted = { draft -> draft.asDraft()?.let(events::trySend) },
        withdrawn = { events.trySend(AnswerEvent.Withdrawn) },
    )
    call.respondBytesWriter(contentType = NDJSON) {
        // Written before the model is asked, because the engine abandons a response that has sent no
        // byte within its write timeout, and a model thinking before its first word outlasts it.
        writeStringUtf8(WIRE.encodeToString(AnswerEvent.serializer(), AnswerEvent.Begun) + "\n")
        flush()
        coroutineScope {
            launch(unfolding) {
                try {
                    events.send(settled(asking, command))
                } finally {
                    events.close()
                }
            }
            for (event in events) {
                writeStringUtf8(WIRE.encodeToString(AnswerEvent.serializer(), event) + "\n")
                flush()
            }
        }
    }
}

/**
 * The line a stream ends on: the answer, or the key a status would have carried.
 *
 * The keys are the ones the status pages give for the same failures, so a dependency that was down
 * reads the same whichever route asked. Cancellation travels only where it is this call being
 * cancelled — the caller having gone, with nobody left to write to. A cancellation raised from below
 * while this call is still active is a failure like any other, and is answered as one rather than
 * ending the stream with no last line.
 */
// Everything is caught because the status pages, which catch everything on the other routes, cannot
// reach a response that has already begun; a failure let through here would end the stream with no
// last line, which a caller cannot tell from a connection that dropped.
@Suppress("TooGenericExceptionCaught")
private suspend fun settled(asking: Asking, command: String): AnswerEvent = try {
    val answered = asking.runner.answer(asking.request)
    log.info("Answered {} as a stream: {}.", command, answered.asLogged())
    AnswerEvent.Final(answered.toResponse())
} catch (failure: EmbeddingsUnavailable) {
    log.warn("Could not stream {}: the embeddings provider is not answering.", command, failure)
    AnswerEvent.Failed(MessageKey.CANNOT_ANSWER_RIGHT_NOW)
} catch (failure: ModelUnavailable) {
    log.warn("Could not stream {}: the model is not reachable.", command, failure)
    AnswerEvent.Failed(MessageKey.CANNOT_ANSWER_RIGHT_NOW)
} catch (failure: CancellationException) {
    if (!currentCoroutineContext().isActive) throw failure
    unexpected(command, failure)
} catch (failure: Throwable) {
    unexpected(command, failure)
}

private fun unexpected(command: String, failure: Throwable): AnswerEvent {
    log.error("Unhandled failure streaming {}", command, failure)
    return AnswerEvent.Failed(MessageKey.UNEXPECTED_FAILURE)
}

/**
 * A reply read so far, as the outcome it would be sent as, or `null` if it cannot be one yet.
 *
 * A reply cut off mid-line can read as a block with nothing in it, which the wire refuses to carry —
 * an outcome that sends text carries text. That is a draft with nothing to show, not a failure, so it
 * is skipped and the next one shown instead.
 */
private fun Answer.Composed.asDraft(): AnswerEvent.Draft? = try {
    AnswerEvent.Draft(toResponse().outcome)
} catch (empty: IllegalArgumentException) {
    log.debug("Skipped a draft with nothing to show yet: {}", empty.message)
    null
}
