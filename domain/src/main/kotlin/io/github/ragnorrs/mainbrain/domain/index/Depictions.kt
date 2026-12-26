package io.github.ragnorrs.mainbrain.domain.index

import io.github.ragnorrs.mainbrain.domain.PictureReading
import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import io.github.ragnorrs.mainbrain.domain.record.Picture
import java.time.Instant
import kotlin.time.Duration

/** What pictures were read as, and which are still to be read. */
interface Depictions {

    /** Up to [limit] pictures [version] has not read, the most recent first. */
    suspend fun pending(version: String, limit: Int): List<Undescribed>

    suspend fun owed(version: String): Int

    /** Record what [version] made of the picture [message] carried, and what that cost. */
    suspend fun record(message: ExternalId, version: String, reading: PictureReading)

    /** What a picture has taken [version] on average, or null before it has read one. */
    suspend fun typically(version: String): Duration?
}

/** A picture to read, and when its message was sent, which is when a reading of it is dated. */
class Undescribed(val picture: Picture, val sourceTime: Instant)
