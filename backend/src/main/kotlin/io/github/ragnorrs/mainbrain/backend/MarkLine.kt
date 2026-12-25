package io.github.ragnorrs.mainbrain.backend

import io.github.ragnorrs.mainbrain.domain.privacy.Counted
import io.github.ragnorrs.mainbrain.domain.privacy.MarkKind

/**
 * What was replaced in one call to the model, by kind, and nothing of what it was.
 *
 * A mark that came back and was never issued is said too, since the reader was shown a gap there.
 */
internal fun markLine(counted: Counted): String {
    val kinds = MarkKind.entries.joinToString { "${NAMES.getValue(it)} ${counted.replaced[it] ?: 0}" }
    return "Replaced before the model was asked: $kinds. Marks it returned that were never issued: ${counted.unissued}."
}

private val NAMES = mapOf(
    MarkKind.PERSON to "people",
    MarkKind.EMAIL to "emails",
    MarkKind.PHONE to "phones",
    MarkKind.LINK to "links",
    MarkKind.WORD to "unknown words",
)
