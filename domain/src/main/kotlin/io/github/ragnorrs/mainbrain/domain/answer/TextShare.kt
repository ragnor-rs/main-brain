package io.github.ragnorrs.mainbrain.domain.answer

import io.github.ragnorrs.mainbrain.domain.record.Message

/**
 * How much of a conversation carries no words, as a figure rather than a subtraction.
 *
 * **The share is uneven, and that is why it is stated.** Where the work itself is pictures the
 * thread is mostly attachments, so a reading that offered only the turns with text would make that
 * thread look quiet. Stated beside the turns, the figure says how much of the conversation there
 * was to read in words at all.
 *
 * [withoutText] counts every message with no text. [attachments] is the part of it that carried an
 * attachment, and [unrecorded] the part that records no kind at all — stored before kinds were, or
 * carrying nothing the source names. Unrecorded is not absent: until a re-read of the source fills
 * kinds in, a photograph stored earlier is counted here and not as an attachment.
 */
data class TextShare(
    val messages: Int,
    val withoutText: Int,
    val attachments: Int,
    val unrecorded: Int,
) {
    init {
        require(
            messages >= 0 && withoutText in 0..messages && attachments >= 0 && unrecorded >= 0 &&
                attachments + unrecorded <= withoutText,
        ) { "A share counts within its whole: $attachments and $unrecorded of $withoutText of $messages." }
    }

    companion object {
        /** The figure over messages already read, counted as the store counts it: whitespace is no text. */
        fun of(messages: List<Message>): TextShare {
            val silent = messages.filter { it.text.isNullOrBlank() }
            return TextShare(
                messages = messages.size,
                withoutText = silent.size,
                attachments = silent.count { it.kind?.attachment == true },
                unrecorded = silent.count { it.kind == null },
            )
        }
    }
}
