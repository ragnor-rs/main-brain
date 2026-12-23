package io.github.ragnorrs.mainbrain.domain.answer

/**
 * What [again] answers, or what was [written] first where asking again brings no answer.
 *
 * An answer that only reads badly is still an answer, so nothing the second call does can lose it, a
 * call that fails included.
 */
@Suppress("TooGenericExceptionCaught")
internal suspend fun reworded(again: suspend () -> Answer, written: suspend () -> Answer): Answer {
    val second = try {
        again()
    } catch (failure: Exception) {
        rethrowIfCancelled(failure)
        null
    }
    return second as? Answer.Composed ?: written()
}

/**
 * Whether this answer breaks off and corrects itself in front of the reader.
 *
 * **Read off an ellipsis, because that is what every such reply carried and no other reply did.** A
 * model that names a wrong date and notices has already written it, so it breaks off and goes on
 * with the right one. An answer has no other use for the mark outside words it is quoting, and a
 * reply wrongly caught costs one more call and nothing the reader sees.
 */
internal fun Answer.Composed.correctsItself(): Boolean = variants
    .flatMap { variant -> variant.prose.lines() + variant.claims.map { it.text } }
    .any { ELLIPSIS.containsMatchIn(it.replace(QUOTED, "")) }

private val ELLIPSIS = Regex("\\.{3}|\u2026")

/** Words the answer gives as somebody's own, in either of the marks it may put them in. */
private val QUOTED = Regex("\u00ab[^\u00bb]*\u00bb|\u201c[^\u201d]*\u201d|\u201e[^\u201c]*\u201c|\"[^\"]*\"")
