package io.github.ragnorrs.mainbrain.domain.index

import io.github.ragnorrs.mainbrain.domain.Embedding
import io.github.ragnorrs.mainbrain.domain.EmbeddingKind
import io.github.ragnorrs.mainbrain.domain.EmbeddingProvider
import io.github.ragnorrs.mainbrain.domain.PictureCost
import io.github.ragnorrs.mainbrain.domain.PictureReader
import io.github.ragnorrs.mainbrain.domain.PictureReaderUnavailable
import io.github.ragnorrs.mainbrain.domain.PictureReading
import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import io.github.ragnorrs.mainbrain.domain.record.Picture
import io.github.ragnorrs.mainbrain.domain.record.Source
import kotlinx.coroutines.runBlocking
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The describing pass, against fakes: what it writes, in which order, and what it says it cost. */
class DescriberTest {

    private val order = mutableListOf<String>()
    private val written = mutableListOf<Span>()
    private val recorded = mutableMapOf<ExternalId, PictureReading>()
    private val failed = mutableListOf<ExternalId>()
    private val waiting = mutableListOf(picture("a"), picture("b"), picture("c"))

    @Test
    fun `a reading is written as the message's second span, and only then recorded`(): Unit = runBlocking {
        val described = describer(batchSize = 1) { PictureReading("A chart.", COST) }.describeBatch()

        assertEquals(listOf("index", "record"), order)
        assertEquals(Span(SpanId.depictionOf(id("a")), "A chart.", SENT), written.single())
        assertEquals(1, written.single().id.ordinal)
        assertEquals(COST, recorded.getValue(id("a")).cost)
        assertEquals(Described(read = 1, unreadable = 0, took = 4.seconds, left = 2, typically = 4.seconds), described)
    }

    @Test
    fun `a picture the model cannot read is settled and leaves no span`(): Unit = runBlocking {
        val described = describer { PictureReading(null, COST) }.describeBatch()

        assertEquals(emptyList(), written)
        assertEquals(3, described.unreadable)
        assertEquals(0, described.left)
    }

    @Test
    fun `a model that stops answering keeps what it had read and leaves the rest owed`(): Unit = runBlocking {
        val describer = describer {
            if (it.message == id("b")) throw PictureReaderUnavailable("gone") else PictureReading("A page.", COST)
        }

        assertFailsWith<PictureReaderUnavailable> { describer.describeBatch() }

        assertEquals(setOf(id("a")), recorded.keys)
        assertEquals(2, describer.owed())
        assertEquals(listOf(id("b")), failed)
    }

    @Test
    fun `a picture that keeps failing is settled, and the ones after it are read`(): Unit = runBlocking {
        waiting[0] = picture("a", failures = Describer.MAX_FAILURES - 1)

        val described = describer {
            if (it.message == id("a")) throw PictureReaderUnavailable("gone") else PictureReading("A page.", COST)
        }.describeBatch()

        assertEquals(null, recorded.getValue(id("a")).text)
        assertEquals(2 to 1, described.read to described.unreadable)
        assertEquals(0, described.left)
    }

    private fun describer(batchSize: Int = 8, answer: (Picture) -> PictureReading) = Describer(
        reader = object : PictureReader {
            override suspend fun version() = "a-reader"
            override suspend fun read(picture: Picture) = answer(picture)
        },
        embeddings = object : EmbeddingProvider {
            override suspend fun version() = "a-model"
            override suspend fun embed(kind: EmbeddingKind, texts: List<String>) =
                texts.map { Embedding(dense = listOf(1.0f), sparse = emptyMap()) }
        },
        depictions = object : Depictions {
            override suspend fun pending(version: String, limit: Int) = waiting.take(limit)
            override suspend fun owed(version: String) = waiting.size
            override suspend fun typically(version: String): Duration? =
                recorded.values.map { it.cost.took }.maxOrNull()

            override suspend fun record(picture: Picture, version: String, reading: PictureReading) {
                order += "record"
                recorded[picture.message] = reading
                waiting.removeIf { it.picture.message == picture.message }
            }

            override suspend fun failed(message: ExternalId) {
                failed += message
            }
        },
        index = object : IndexRepository {
            override suspend fun index(entries: List<IndexEntry>) {
                order += "index"
                written += entries.map { it.span }
            }

            override suspend fun search(query: Embedding, limit: Int): List<Hit> = emptyList()
            override suspend fun neighbours(span: SpanId, before: Int, after: Int): List<Span> = emptyList()
        },
        batchSize = batchSize,
    )

    private companion object {
        val SENT: Instant = Instant.parse("2026-02-01T10:00:00Z")
        val COST = PictureCost(inputTokens = 700, outputTokens = 60, took = 4.seconds)

        fun id(label: String) = ExternalId(Source.TELEGRAM, label)

        fun picture(label: String, failures: Int = 0) =
            Undescribed(Picture(id(label), "image/jpeg", byteArrayOf(1)), SENT, failures)
    }
}
