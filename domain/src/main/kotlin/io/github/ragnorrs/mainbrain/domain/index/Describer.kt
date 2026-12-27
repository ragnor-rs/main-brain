package io.github.ragnorrs.mainbrain.domain.index

import io.github.ragnorrs.mainbrain.domain.EmbeddingKind
import io.github.ragnorrs.mainbrain.domain.EmbeddingProvider
import io.github.ragnorrs.mainbrain.domain.PictureCost
import io.github.ragnorrs.mainbrain.domain.PictureReader
import io.github.ragnorrs.mainbrain.domain.PictureReading
import io.github.ragnorrs.mainbrain.domain.answer.rethrowIfCancelled
import kotlin.time.Duration

/**
 * The pass that reads the pictures messages carried, and makes each reading findable.
 *
 * The most recent pictures first, because a reading takes the host seconds and a backlog may be an
 * archive's worth: what somebody is likely to ask about is read before what they are not.
 */
class Describer(
    private val reader: PictureReader,
    private val embeddings: EmbeddingProvider,
    private val depictions: Depictions,
    private val index: IndexRepository,
    private val batchSize: Int = DEFAULT_BATCH_SIZE,
) {

    init {
        require(batchSize > 0) { "A batch of $batchSize pictures is not a batch." }
    }

    suspend fun describeBatch(): Described {
        val version = reader.version()
        val pending = depictions.pending(version, batchSize)
        // Asked before any picture is read, so that an embedding service that is down is not counted
        // against the pictures.
        if (pending.isNotEmpty()) embeddings.version()
        val took = pending.map { undescribed ->
            val reading = attempted(undescribed)
            // Recorded last and one picture at a time. A failure before this leaves the picture
            // owed and its span is written again over itself; recorded first, a reading whose
            // span was never written would be one no search finds and nothing returns to.
            depictions.record(undescribed.picture, version, reading)
            reading
        }
        return Described(
            read = took.count { it.text != null },
            unreadable = took.count { it.text == null },
            took = took.fold(Duration.ZERO) { sum, reading: PictureReading -> sum + reading.cost.took },
            left = depictions.owed(version),
            typically = depictions.typically(version),
        )
    }

    suspend fun owed(): Int = depictions.owed(reader.version())

    /**
     * One picture read and made findable. A failure is counted and ends the batch, and the next batch
     * starts with the pictures that have failed least. At [MAX_FAILURES] the picture is settled as unreadable.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun attempted(undescribed: Undescribed): PictureReading = try {
        reader.read(undescribed.picture).also { reading -> reading.text?.let { makeFindable(undescribed, it) } }
    } catch (failure: Exception) {
        rethrowIfCancelled(failure)
        if (undescribed.failures + 1 < MAX_FAILURES) {
            depictions.failed(undescribed.picture.message)
            throw failure
        }
        PictureReading(text = null, cost = PictureCost(0, 0, Duration.ZERO))
    }

    private suspend fun makeFindable(undescribed: Undescribed, text: String) {
        val span = Span(
            id = SpanId.depictionOf(undescribed.picture.message),
            text = text,
            sourceTime = undescribed.sourceTime,
        )
        val embedding = embeddings.embed(EmbeddingKind.PASSAGE, listOf(text)).single()
        index.index(listOf(IndexEntry(span, embedding)))
    }

    companion object {
        /** Few, so that the figure for what is left moves while a backlog is read. */
        const val DEFAULT_BATCH_SIZE = 8

        const val MAX_FAILURES = 3
    }
}

/**
 * What one batch read, and what the rest would take.
 *
 * [left] times [typically] is the price of the backlog, which is the host's time and not a bill.
 */
data class Described(
    val read: Int,
    val unreadable: Int,
    val took: Duration,
    val left: Int,
    val typically: Duration?,
)
