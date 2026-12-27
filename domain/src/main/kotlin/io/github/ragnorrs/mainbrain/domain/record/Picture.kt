package io.github.ragnorrs.mainbrain.domain.record

/**
 * The image a message carried, as its source served it.
 *
 * Kept beside the message rather than on it: a message is read by every answer and every pass, and
 * the bytes are wanted by one of them. Not a data class, because equality over an image's bytes is
 * nothing any caller asks for.
 */
class Picture(val message: ExternalId, val mediaType: String, val bytes: ByteArray) {
    init {
        require(bytes.isNotEmpty()) { "A picture with no bytes is not one that arrived." }
    }
}

/** Where the images messages carried are kept as they were captured. */
interface PictureRepository {

    /**
     * Keep [pictures], each against its message, which has to be stored already.
     *
     * The same image arriving again changes nothing. A different one replaces what was held and
     * drops the reading of it, so the new image is read.
     */
    suspend fun keep(pictures: List<Picture>)

    /**
     * Stop taking any picture kept for [messages] for what they show. The image stays, unread, until
     * one arrives for its message again.
     */
    suspend fun setAside(messages: List<ExternalId>)
}
