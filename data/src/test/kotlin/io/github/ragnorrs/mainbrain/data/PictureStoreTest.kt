package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.domain.Deriver
import io.github.ragnorrs.mainbrain.domain.Embedding
import io.github.ragnorrs.mainbrain.domain.PictureCost
import io.github.ragnorrs.mainbrain.domain.PictureReading
import io.github.ragnorrs.mainbrain.domain.TokenUsage
import io.github.ragnorrs.mainbrain.domain.index.IndexEntry
import io.github.ragnorrs.mainbrain.domain.index.Span
import io.github.ragnorrs.mainbrain.domain.index.SpanId
import io.github.ragnorrs.mainbrain.domain.record.ContentKind
import io.github.ragnorrs.mainbrain.domain.record.Conversation
import io.github.ragnorrs.mainbrain.domain.record.ConversationKind
import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import io.github.ragnorrs.mainbrain.domain.record.Message
import io.github.ragnorrs.mainbrain.domain.record.Picture
import io.github.ragnorrs.mainbrain.domain.record.RecordKind
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.time.Duration.Companion.seconds

/**
 * Pictures and what they were read as, against a real Postgres.
 *
 * The rig's store is shared, so a case asks under a version of its own and reads only its own
 * messages out of what comes back: under a version nobody used, every picture stored is owed.
 */
class PictureStoreTest {

    private val pictures = JdbcPictures(StoreRig.database)
    private val messages = JdbcMessageRepository(StoreRig.database)
    private val index = JdbcIndexRepository(StoreRig.database)

    @Test
    fun `a picture is owed until this version has read it, and what it cost is kept`(): Unit = runBlocking {
        val sent = photo()
        pictures.keep(listOf(Picture(sent, JPEG, byteArrayOf(1, 2))))
        val version = "reads-${sent.nativeId}"
        val owed = pictures.owed(version)

        val pending = pictures.pending(version, ALL).single { it.picture.message == sent }
        assertEquals(listOf<Byte>(1, 2), pending.picture.bytes.toList())
        assertNull(pictures.typically(version))

        pictures.record(picture(sent, 1, 2), version, PictureReading("A chart.", PictureCost(700, 60, 4.seconds)))

        assertEquals(owed - 1, pictures.owed(version))
        assertEquals(4.seconds, pictures.typically(version))
        assertEquals("A chart.", messages.messages(listOf(sent)).single().depiction)
        assertEquals(owed, pictures.owed("another-$version")) { "Another model has read none of them." }
        assertEquals(listOf(700L, 60L, 4_000L), costOf(sent))
    }

    @Test
    fun `the same picture arriving again keeps its reading, and another one is owed`(): Unit = runBlocking {
        val sent = photo()
        val version = "again-${sent.nativeId}"
        pictures.keep(listOf(Picture(sent, JPEG, byteArrayOf(1))))
        pictures.record(picture(sent, 1), version, READING)

        pictures.keep(listOf(Picture(sent, JPEG, byteArrayOf(1))))
        assertEquals("A chart.", messages.messages(listOf(sent)).single().depiction)

        pictures.keep(listOf(Picture(sent, JPEG, byteArrayOf(2))))
        assertNull(messages.messages(listOf(sent)).single().depiction)
        assertEquals(1, pictures.pending(version, ALL).count { it.picture.message == sent })
    }

    @Test
    fun `a withdrawn message's picture is not read`(): Unit = runBlocking {
        val sent = photo()
        pictures.keep(listOf(Picture(sent, JPEG, byteArrayOf(1))))
        messages.markWithdrawn(listOf(sent))

        assertEquals(0, pictures.pending("withdrawn", ALL).count { it.picture.message == sent })
    }

    @Test
    fun `a reading of a picture replaced while it was being read is not recorded`(): Unit = runBlocking {
        val sent = photo()
        val version = "raced-${sent.nativeId}"
        pictures.keep(listOf(picture(sent, 1)))
        pictures.keep(listOf(picture(sent, 2)))

        pictures.record(picture(sent, 1), version, READING)

        assertNull(messages.messages(listOf(sent)).single().depiction)
        assertEquals(1, pictures.pending(version, ALL).count { it.picture.message == sent })
    }

    @Test
    fun `a picture that failed is offered after the ones that did not`(): Unit = runBlocking {
        val first = photo()
        val second = photo()
        pictures.keep(listOf(picture(first, 1), picture(second, 1)))
        val mine = setOf(first, second)
        suspend fun offered() = pictures.pending("failing", ALL).filter { it.picture.message in mine }
        val leading = offered().first().picture.message

        pictures.failed(leading)

        assertEquals(leading, offered().last().picture.message)
        assertEquals(listOf(0, 1), offered().map { it.failures })
    }

    @Test
    fun `a reading whose picture is gone is no longer found, and its caption still is`(): Unit = runBlocking {
        val query = Embedding(dense = List(JdbcIndexRepository.DENSE_WIDTH) { 0.5f }, sparse = emptyMap())
        val gone: List<suspend (ExternalId) -> Unit> = listOf(
            { pictures.keep(listOf(picture(it, 2))) },
            { pictures.record(picture(it, 1), "later", PictureReading(null, PictureCost(0, 0, 0.seconds))) },
            { pictures.setAside(listOf(it)) },
        )
        gone.forEach { takeAway ->
            val sent = described(caption = "the plan")
            suspend fun found() = index.search(query, ALL).map { it.span.id }.filter { it.record == sent }.toSet()
            assertEquals(setOf(SpanId(RecordKind.MESSAGE, sent), SpanId.depictionOf(sent)), found())

            takeAway(sent)

            assertEquals(setOf(SpanId(RecordKind.MESSAGE, sent)), found())
            val around = index.neighbours(SpanId(RecordKind.MESSAGE, sent), before = 2, after = 2)
            assertEquals(listOf(SpanId(RecordKind.MESSAGE, sent)), around.map { it.id })
        }
    }

    @Test
    fun `a described picture takes one place among the messages around a span`(): Unit = runBlocking {
        val room = StoreRig.externalId("picture-room")
        val asked = photo(caption = "ready?", room = room)
        val shown = described(caption = "the plan", room = room, at = SENT.plusSeconds(1))
        val settled = photo(caption = "agreed", room = room, at = SENT.plusSeconds(2))
        index.index(listOf(asked, settled).map { entry(SpanId(RecordKind.MESSAGE, it), "words") })

        val around = index.neighbours(SpanId(RecordKind.MESSAGE, asked), before = 0, after = 2)

        assertEquals(
            listOf(
                SpanId(RecordKind.MESSAGE, asked),
                SpanId(RecordKind.MESSAGE, shown),
                SpanId.depictionOf(shown),
                SpanId(RecordKind.MESSAGE, settled),
            ),
            around.map { it.id },
        )
    }

    @Test
    fun `a picture set aside is not read until one arrives again`(): Unit = runBlocking {
        val sent = described(caption = "the plan")
        suspend fun offered() = pictures.pending("aside", ALL).count { it.picture.message == sent }

        pictures.setAside(listOf(sent))
        assertEquals(0, offered())

        pictures.keep(listOf(picture(sent, 1)))
        assertEquals(1, offered())
    }

    @Test
    fun `a failed describing sweep can be charged to its day`(): Unit = runBlocking {
        JdbcSpendLedger(StoreRig.database).charge(Deriver.DESCRIPTION, TokenUsage.NONE)
    }

    @Test
    fun `a caption and the reading of its picture are two spans, found around either`(): Unit = runBlocking {
        val sent = described(caption = "the plan")
        val caption = SpanId(RecordKind.MESSAGE, sent)
        val reading = SpanId.depictionOf(sent)

        listOf(caption, reading).forEach { hit ->
            val around = index.neighbours(hit, before = 2, after = 2)
            assertEquals(listOf(caption, reading), around.map { it.id }) { "Around $hit" }
        }
    }

    private fun picture(message: ExternalId, vararg bytes: Byte) = Picture(message, JPEG, bytes)

    private suspend fun described(
        caption: String,
        room: ExternalId = StoreRig.externalId("picture-room"),
        at: Instant = SENT,
    ): ExternalId {
        val sent = photo(caption, room, at)
        pictures.keep(listOf(picture(sent, 1)))
        pictures.record(picture(sent, 1), "a-reader", READING)
        val said = entry(SpanId(RecordKind.MESSAGE, sent), caption)
        index.index(listOf(said, entry(SpanId.depictionOf(sent), "A chart.")))
        return sent
    }

    private suspend fun photo(
        caption: String? = null,
        room: ExternalId = StoreRig.externalId("picture-room"),
        at: Instant = SENT,
    ): ExternalId {
        val sent = StoreRig.externalId("picture")
        JdbcConversationRepository(StoreRig.database)
            .upsert(Conversation(externalId = room, kind = ConversationKind.GROUP, name = "A Room"))
        messages.upsert(room, listOf(Message(sent, at, text = caption, kind = ContentKind.PHOTO)))
        return sent
    }

    private suspend fun costOf(sent: ExternalId): List<Long> = StoreRig.database.query { connection ->
        connection.prepareStatement(
            "SELECT input_tokens, output_tokens, took_millis FROM message_picture p " +
                "JOIN message m ON m.id = p.message_id WHERE m.native_id = ?",
        ).use { statement ->
            statement.setString(1, sent.nativeId)
            statement.executeQuery().use { rows ->
                rows.next()
                listOf("input_tokens", "output_tokens", "took_millis").map(rows::getLong)
            }
        }
    }

    private fun entry(id: SpanId, text: String) = IndexEntry(
        Span(id, text, SENT),
        Embedding(dense = List(JdbcIndexRepository.DENSE_WIDTH) { 0.5f }, sparse = emptyMap()),
    )

    private companion object {
        const val JPEG = "image/jpeg"
        const val ALL = 1_000
        val READING = PictureReading("A chart.", PictureCost(1, 1, 1.seconds))
        val SENT: Instant = Instant.parse("2026-02-01T10:00:00Z")
    }
}
