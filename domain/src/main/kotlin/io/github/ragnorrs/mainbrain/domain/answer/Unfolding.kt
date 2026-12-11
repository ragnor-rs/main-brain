package io.github.ragnorrs.mainbrain.domain.answer

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Somebody watching an answer being written, rather than waiting for it whole.
 *
 * **Provisional, every time, and the answer the request returns is the only final one.** What
 * [drafted] hears is the whole reply read so far, before the grounding gate, the shape's own checks
 * and attribution have touched it; [Runner.answer] still returns the answer the unwatched path
 * returns, because it is that path with a listener beside it. [withdrawn] says an attempt was
 * rejected, so whatever was drafted from it stands for nothing.
 *
 * **A context element rather than a parameter**, because what it reaches is one stage of a pipeline
 * whose stages take an exchange and nothing else. Threading a listener through [Stage] would put it
 * on every stage for the sake of the one that calls the model, and on [Exchange], which is copied
 * and compared as a value. Absent, nothing is drafted and the model is asked exactly as it always is
 * — which is what keeps every other caller's path unchanged.
 *
 * Both are called from whichever thread the model's reply arrives on, and must not block. A draft
 * that fails is skipped rather than allowed to end the model call it was read from — see [Generate].
 */
class Unfolding(
    val drafted: (Answer.Composed) -> Unit,
    val withdrawn: () -> Unit = {},
) : AbstractCoroutineContextElement(Unfolding) {

    /**
     * This watcher, shown only drafts holding as many alternatives as the shape promises.
     *
     * A reply read part-way through holds fewer alternatives than it will, and the count is what
     * decides how an answer is rendered: one is a reply, several are a choice. So a drafting shape's
     * reply read after its first alternative would be shown as a reply, with the assertions written
     * beside that alternative folded into text somebody is about to copy. The runner holds a finished
     * answer to the promise; this holds a draft to the same one.
     */
    internal fun promising(variants: IntRange): Unfolding =
        Unfolding(drafted = { if (it.variants.size in variants) drafted(it) }, withdrawn = withdrawn)

    /** The key [Generate] and [Runner] look a listener up by. */
    companion object Key : CoroutineContext.Key<Unfolding>
}
