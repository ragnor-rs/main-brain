package io.github.ragnorrs.mainbrain.backend

import io.github.ragnorrs.mainbrain.domain.Deriver
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * Where one stage of a sweep ended: how much it still owes, and whether the day's allowance is what
 * stopped it.
 */
internal data class StageEnded(val label: String, val owed: Int, val stoppedByTheDay: Boolean) {

    companion object {

        /**
         * Where a drain left a stage that still owes [owed], on a day that [dayExhausted] says is
         * spent, with [awaiting] pieces of work left with the provider by its last batch.
         *
         * **Not stopped while work is with the provider.** Collecting a submission spends nothing,
         * so a later sweep reads it whatever the day holds; only what is owed once nothing is in
         * flight is work the day is keeping from being done.
         */
        fun after(label: String, owed: Int, dayExhausted: Boolean, awaiting: Int) =
            StageEnded(label, owed, stoppedByTheDay = owed > 0 && dayExhausted && awaiting == 0)
    }
}

/**
 * Where every stage of a pass ended in one sweep, as one line the evaluation set reads back.
 *
 * **Every stage, said every sweep, because the reader needs a state and not an event.** A stage
 * with nothing owed logs nothing of its own, so the stage lines alone cannot tell a stage that has
 * caught up from one that has not run yet, and the evaluation set's corpus wait has to tell exactly
 * those apart before it asks a case: the commitments a case reads are closed by the last stage of
 * recognition, not by the first. This line answers it the way the derivation marks answer it for
 * inference — whatever the sweep did, here is what is still owed.
 *
 * It is a contract with `eval/`, and with the deploy's own wait through `e2e/passes.py`, in the way
 * [LoggedAnswerTrace]'s line is a contract with its reader, and built the same way for
 * the same reasons: JSON assembled with [buildJsonObject] rather than a `@Serializable` class, which
 * would be a wire type outside the wire format, under a marker named once. [PassStateTest] pins the
 * string. Written only for a pass with a stage that spends — see the sweep — and at `info`, for the
 * reason the trace line is.
 */
internal object PassState {

    /** What both readers find the line by. Changing it breaks their waits, so it is named once. */
    const val MARKER = "pass-state"

    /** [ended], the stages of one sweep of [deriver]'s pass in the order they ran, as one line. */
    fun line(deriver: Deriver, ended: List<StageEnded>): String {
        val payload = buildJsonObject {
            put("pass", JsonPrimitive(deriver.name.lowercase()))
            put(
                "stages",
                JsonArray(
                    ended.map { stage ->
                        buildJsonObject {
                            put("stage", JsonPrimitive(stage.label))
                            put("owed", JsonPrimitive(stage.owed))
                            put("stopped_by_the_day", JsonPrimitive(stage.stoppedByTheDay))
                        }
                    },
                ),
            )
        }
        return "$MARKER $payload"
    }
}
