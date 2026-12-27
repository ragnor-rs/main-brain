package io.github.ragnorrs.mainbrain.domain

import io.github.ragnorrs.mainbrain.domain.record.Picture
import kotlin.time.Duration

/**
 * What says what a picture shows.
 *
 * **Not [ModelProvider], because a picture cannot be sent there.** Every request to that provider
 * leaves with marks in place of people, and nothing can put a mark over a face or a page in a
 * photograph. So a picture is read on the host the corpus is on.
 */
interface PictureReader {

    /** What is reading, as a string that changes whenever its descriptions would. */
    suspend fun version(): String

    /** What [picture] shows, or that it could not be read. Throws [PictureReaderUnavailable] where nothing answered. */
    suspend fun read(picture: Picture): PictureReading
}

/**
 * One picture read, with what reading it cost.
 *
 * [text] is null where the reader answered that it could not read this image, or said nothing of
 * it. That is a result about the picture and is kept, so it is not asked again until the reader changes.
 */
data class PictureReading(val text: String?, val cost: PictureCost)

/** What one picture took: the model's tokens either way, and the time the host spent on it. */
data class PictureCost(val inputTokens: Long, val outputTokens: Long, val took: Duration)

/** Nothing is there to read a picture now. The picture stays owed. */
open class PictureReaderUnavailable(detail: String, cause: Throwable? = null) : Exception(detail, cause)
