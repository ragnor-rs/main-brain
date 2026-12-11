package io.github.ragnorrs.mainbrain.domain.answer

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Somebody watching an answer being written, rather than waiting for it whole.
 *
 * **Provisional, every time, and the answer the request returns is the only final one.** What
 * [drafted] hears is the reply read so far, before the grounding gate, the shape's own checks and
 * attribution have touched it: a claim it carries may be dropped, a variant may be removed, and the
 * whole attempt may be thrown away and rolled again. So a caller shows a draft as one and replaces
 * it with what [Runner.answer] returns, which has passed every check the unobserved path applies —
 * because it is the unobserved path, with a listener beside it.
 *
 * **Each draft is the whole reply so far, never a delta.** A reply is read as a structure — blocks,
 * claims, the citations they carry — and one more line can change what an earlier one was read as,
 * so a delta would be against a reading the next one revises. A snapshot can be dropped, too: a
 * caller slower than the model can keep only the latest and lose nothing, which a sequence of deltas
 * cannot afford.
 *
 * [withdrawn] says an attempt was rejected, so whatever was drafted from it stands for nothing. A
 * draft from the retry may follow it, or the request may end on the answer that says nothing could
 * be stood behind; either way the caller stops showing what it had.
 *
 * **A context element rather than a parameter**, because what it reaches is one stage of a pipeline
 * whose stages take an exchange and nothing else. Threading a listener through [Stage] would put it
 * on every stage for the sake of the one that calls the model, and on [Exchange], which is copied
 * and compared as a value. Absent, nothing is drafted and the model is asked exactly as it always is
 * — which is what keeps every other caller's path unchanged.
 *
 * Both are called from whichever thread the model's reply arrives on, and must not block.
 */
class Unfolding(
    val drafted: (Answer.Composed) -> Unit,
    val withdrawn: () -> Unit = {},
) : AbstractCoroutineContextElement(Unfolding) {

    /** The key [Generate] and [Runner] look a listener up by. */
    companion object Key : CoroutineContext.Key<Unfolding>
}
