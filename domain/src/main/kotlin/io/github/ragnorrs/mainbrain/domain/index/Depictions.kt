package io.github.ragnorrs.mainbrain.domain.index

import io.github.ragnorrs.mainbrain.domain.PictureReading
import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import io.github.ragnorrs.mainbrain.domain.record.Picture
import java.time.Instant
import kotlin.time.Duration

/** What pictures were read as, and which are still to be read. */
interface Depictions {

    /** Up to [limit] pictures [version] has not read: those that failed least, then the most recent. */
    suspend fun pending(version: String, limit: Int): List<Undescribed>

    suspend fun owed(version: String): Int

    /**
     * Record what [version] made of [picture], and what that cost. Records nothing where the message
     * has been given another picture since, which leaves the new one owed.
     */
    suspend fun record(picture: Picture, version: String, reading: PictureReading)

    /** Count an attempt at the picture [message] carried that came to nothing. */
    suspend fun failed(message: ExternalId)

    /** What a picture has taken [version] on average, or null before it has read one. */
    suspend fun typically(version: String): Duration?
}

/** A picture to read, and when its message was sent, which is when a reading of it is dated. */
class Undescribed(val picture: Picture, val sourceTime: Instant, val failures: Int = 0)
