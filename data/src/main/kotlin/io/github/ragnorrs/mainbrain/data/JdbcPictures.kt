package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.domain.PictureReading
import io.github.ragnorrs.mainbrain.domain.index.Depictions
import io.github.ragnorrs.mainbrain.domain.index.Undescribed
import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import io.github.ragnorrs.mainbrain.domain.record.Picture
import io.github.ragnorrs.mainbrain.domain.record.PictureRepository
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** The pictures messages carried: kept by ingestion, read and described by the backend. */
class JdbcPictures(private val database: Database) : PictureRepository, Depictions {

    override suspend fun keep(pictures: List<Picture>) {
        if (pictures.isEmpty()) return
        database.transaction { connection ->
            connection.prepareStatement(KEEP).use { statement ->
                pictures.forEach { picture ->
                    statement.bind {
                        string(picture.mediaType)
                        bytes(picture.bytes)
                        externalId(picture.message)
                    }
                    statement.addBatch()
                }
                statement.executeBatch()
            }
        }
    }

    override suspend fun pending(version: String, limit: Int): List<Undescribed> {
        require(limit > 0) { "A batch of $limit pictures is not a batch." }
        return database.query { connection ->
            connection.prepareStatement(PENDING).use { statement ->
                statement.bind {
                    string(version)
                    int(limit)
                }
                statement.executeQuery().use { rows ->
                    rows.collect {
                        Undescribed(
                            picture = Picture(
                                message = requireNotNull(it.externalId("source", "native_id")),
                                mediaType = it.getString("media_type"),
                                bytes = it.getBytes("bytes"),
                            ),
                            sourceTime = requireNotNull(it.instant("source_time")),
                            failures = it.getInt("failures"),
                        )
                    }
                }
            }
        }
    }

    override suspend fun owed(version: String): Int = database.query { connection ->
        connection.prepareStatement(OWED).use { statement ->
            statement.bind { string(version) }
            statement.executeQuery().use { rows ->
                rows.next()
                rows.getInt("owed")
            }
        }
    }

    override suspend fun record(picture: Picture, version: String, reading: PictureReading) {
        database.query { connection ->
            connection.prepareStatement(RECORD).use { statement ->
                statement.bind {
                    string(reading.text)
                    string(version)
                    long(reading.cost.inputTokens)
                    long(reading.cost.outputTokens)
                    long(reading.cost.took.inWholeMilliseconds)
                    externalId(picture.message)
                    bytes(picture.bytes)
                }
                statement.executeUpdate()
            }
        }
    }

    override suspend fun failed(message: ExternalId) {
        database.query { connection ->
            connection.prepareStatement(FAILED).use { statement ->
                statement.bind { externalId(message) }
                statement.executeUpdate()
            }
        }
    }

    override suspend fun setAside(messages: List<ExternalId>) {
        if (messages.isEmpty()) return
        database.transaction { connection ->
            connection.prepareStatement(SET_ASIDE).use { statement ->
                messages.forEach { message ->
                    statement.bind { externalId(message) }
                    statement.addBatch()
                }
                statement.executeBatch()
            }
        }
    }

    override suspend fun typically(version: String): Duration? = database.query { connection ->
        connection.prepareStatement(TYPICALLY).use { statement ->
            statement.bind { string(version) }
            statement.executeQuery().use { rows ->
                rows.next()
                rows.getLong("millis").takeUnless { rows.wasNull() }?.milliseconds
            }
        }
    }

    private companion object {

        /** The `WHERE` keeps an image that arrived again from losing the reading of it. */
        val KEEP = """
            INSERT INTO message_picture (message_id, media_type, bytes)
            SELECT m.id, ?, ? FROM message m WHERE m.source = ? AND m.native_id = ?
            ON CONFLICT (message_id) DO UPDATE SET
                media_type = EXCLUDED.media_type,
                bytes = EXCLUDED.bytes,
                kept_at = now(),
                description = NULL,
                described_by = NULL,
                described_at = NULL,
                input_tokens = NULL,
                output_tokens = NULL,
                took_millis = NULL,
                failures = 0,
                set_aside_at = NULL
            WHERE message_picture.bytes <> EXCLUDED.bytes OR message_picture.set_aside_at IS NOT NULL
        """.trimIndent()

        /** A withdrawn message's picture is not read: nothing may quote it, so reading it buys nothing. */
        const val UNREAD = """
            FROM message_picture p
            JOIN message m ON m.id = p.message_id
            WHERE p.described_by IS DISTINCT FROM ? AND m.withdrawn_at IS NULL AND p.set_aside_at IS NULL
        """

        val PENDING = """
            SELECT m.source, m.native_id, m.source_time, p.media_type, p.bytes, p.failures
            $UNREAD
            ORDER BY p.failures, m.source_time DESC, m.id DESC
            LIMIT ?
        """.trimIndent()

        val OWED = "SELECT count(*) AS owed $UNREAD"

        val RECORD = """
            UPDATE message_picture p
            SET description = ?, described_by = ?, described_at = now(),
                input_tokens = ?, output_tokens = ?, took_millis = ?, failures = 0
            FROM message m
            WHERE m.id = p.message_id AND m.source = ? AND m.native_id = ? AND p.bytes = ?
              AND p.set_aside_at IS NULL
        """.trimIndent()

        val FAILED = """
            UPDATE message_picture p SET failures = p.failures + 1
            FROM message m
            WHERE m.id = p.message_id AND m.source = ? AND m.native_id = ?
        """.trimIndent()

        val SET_ASIDE = """
            UPDATE message_picture p SET description = NULL, described_by = NULL, set_aside_at = now()
            FROM message m
            WHERE m.id = p.message_id AND m.source = ? AND m.native_id = ?
        """.trimIndent()

        const val TYPICALLY =
            "SELECT avg(took_millis)::bigint AS millis FROM message_picture " +
                "WHERE described_by = ? AND output_tokens > 0"
    }
}
