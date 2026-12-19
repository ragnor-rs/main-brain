package io.github.ragnorrs.mainbrain.domain.record

/**
 * What a message carried, as its source named it.
 *
 * **Only what the source already states, and never what the file holds.** Nothing in this build
 * reads, fetches or transcribes an attachment, so the kind is the whole of what is kept about one —
 * enough to say that a photograph was sent and when, which a message with no text otherwise cannot.
 *
 * The kinds are the ones a chat platform distinguishes, not a taxonomy of file types: a document is
 * whatever the source calls a document, and a sticker is a sticker even though it is an image.
 */
enum class ContentKind {
    TEXT,
    PHOTO,
    VIDEO,
    ANIMATION,
    AUDIO,
    VOICE_NOTE,
    VIDEO_NOTE,
    DOCUMENT,
    STICKER,
    LOCATION,
    CONTACT,
    POLL,
    ;

    /** Whether the message carried something besides words: every kind but plain text. */
    val attachment: Boolean get() = this != TEXT
}
