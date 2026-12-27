package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.domain.language.Languages
import io.github.ragnorrs.mainbrain.domain.privacy.CommonWords
import io.github.ragnorrs.mainbrain.domain.privacy.WordCount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The words the stored messages show to be ordinary, counted over the indexed text.
 *
 * Counted in [scope] on first use and again once a day, and never waited for: until a count has
 * finished, and wherever one fails, nothing is allowed, so more is withheld and never less.
 */
class JdbcCommonWords(
    private val database: Database,
    private val languages: Languages,
    private val scope: CoroutineScope,
    private val clock: Clock = Clock.systemUTC(),
    private val failed: (Exception) -> Unit = {},
) : CommonWords {

    @Volatile
    private var counted: CommonWords = CommonWords.NONE

    @Volatile
    private var tried: Instant = Instant.MIN

    private val counting = AtomicBoolean()

    override fun allows(word: String): Boolean = current().allows(word)

    override fun mostlySmall(word: String): Boolean = current().mostlySmall(word)

    private fun current(): CommonWords {
        if (tried < clock.instant().minus(EVERY) && counting.compareAndSet(false, true)) {
            tried = clock.instant()
            scope.launch {
                try {
                    refresh()
                } finally {
                    counting.set(false)
                }
            }
        }
        return counted
    }

    /** Count now, keeping what was counted before where this fails. */
    @Suppress("TooGenericExceptionCaught")
    internal suspend fun refresh() {
        try {
            counted = count()
        } catch (failure: Exception) {
            failed(failure)
        }
    }

    /** In a transaction, because outside one the driver reads the whole result before the first row. */
    private suspend fun count(): WordCount = database.transaction { connection ->
        val count = WordCount(languages)
        connection.prepareStatement(TEXTS).use { statement ->
            statement.fetchSize = PAGE
            statement.executeQuery().use { rows ->
                while (rows.next()) {
                    count.add(rows.getString("body"), rows.getLong("conversation"), rows.getString("author"))
                }
            }
        }
        count
    }

    private companion object {
        val EVERY: Duration = Duration.ofDays(1)
        const val PAGE = 1000

        /** What people wrote: a model's reading of a picture is nobody's use of a word. */
        val TEXTS = """
            SELECT s.body, m.conversation_id AS conversation, m.author_source || ':' || m.author_native_id AS author
            FROM span s
            JOIN message m ON m.source = s.record_source AND m.native_id = s.record_native_id
            WHERE s.record_kind = 'message' AND s.ordinal = 0
        """.trimIndent()
    }
}
