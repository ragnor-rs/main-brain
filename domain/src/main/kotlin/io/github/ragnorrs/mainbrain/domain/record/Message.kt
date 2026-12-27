package io.github.ragnorrs.mainbrain.domain.record

import java.time.Instant

/**
 * One message, as its source presented it.
 *
 * **A message carries no conversation of its own.** It is written through the conversation it
 * belongs to — see [MessageRepository.upsert] — and read back by querying that conversation.
 * Binding it positionally rather than by a field is what makes a message without its
 * conversation unrepresentable, instead of an ordering mistake every write path has to
 * remember to avoid.
 *
 * The author is an [ExternalId] pointing at a person record, held rather than resolved for the
 * same reason a conversation's parent is: the person may not have been captured yet.
 *
 * [sourceTime] is the only one of the three axes a message cannot lack. Recency filters read
 * it, and a message is the one record kind whose source always timestamps it.
 *
 * **[kind] is what the message carried, and it is what tells silence from a picture.** A message
 * whose only content was a photograph has no [text] — a caption is the text, where there is one —
 * and without the kind it would read exactly like a message that carried nothing at all. `null`
 * is that second case: the source stated no content this build records, or the message was stored
 * before kinds were.
 *
 * [depiction] is what a model read in the picture the message carried, and never anything its author
 * wrote. It is set on a message read back from the store once its picture has been described, and on
 * no message a source hands over.
 */
data class Message(
    val externalId: ExternalId,
    val sourceTime: Instant,
    val author: ExternalId? = null,
    val text: String? = null,
    val identifiers: List<Identifier> = emptyList(),
    val kind: ContentKind? = null,
    val depiction: String? = null,
)
