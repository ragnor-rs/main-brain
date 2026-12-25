package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.domain.SubmissionId
import io.github.ragnorrs.mainbrain.domain.language.Gender
import io.github.ragnorrs.mainbrain.domain.language.NameRole
import io.github.ragnorrs.mainbrain.domain.privacy.KeptMarks
import io.github.ragnorrs.mainbrain.domain.privacy.NameWord
import io.github.ragnorrs.mainbrain.domain.privacy.PersonName
import io.github.ragnorrs.mainbrain.domain.privacy.SubmittedMarks
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.sql.SQLException

/**
 * What the marks of each submission stand for, one row to a request.
 *
 * Whatever is older than a submission can be collected is cleared as the next one is kept, so there is
 * no removal for anybody else to call.
 */
class JdbcSubmittedMarks(private val database: Database) : SubmittedMarks {

    /**
     * A failure is told by its code alone, because the driver writes the row it could not keep into its
     * message, and that row says who every mark stands for.
     */
    override suspend fun keep(submission: SubmissionId, marks: Map<String, KeptMarks>) {
        try {
            write(submission, marks)
        } catch (failure: SQLException) {
            @Suppress("SwallowedException")
            error("The marks of a submission could not be kept: SQL state ${failure.sqlState}.")
        }
    }

    private suspend fun write(submission: SubmissionId, marks: Map<String, KeptMarks>) {
        database.transaction { connection ->
            connection.prepareStatement(CLEAR).use { it.executeUpdate() }
            connection.prepareStatement(KEEP).use { statement ->
                marks.forEach { (request, kept) ->
                    statement.bind {
                        string(submission.value)
                        string(request)
                        string(Json.encodeToString(StoredMarks.serializer(), kept.stored()))
                    }
                    statement.addBatch()
                }
                statement.executeBatch()
            }
        }
    }

    override suspend fun of(submission: SubmissionId): Map<String, KeptMarks> = database.query { connection ->
        connection.prepareStatement(READ).use { statement ->
            statement.bind { string(submission.value) }
            statement.executeQuery().use { rows ->
                rows.collect {
                    it.getString("request_key") to
                        Json.decodeFromString(StoredMarks.serializer(), it.getString("marks")).kept()
                }.toMap()
            }
        }
    }

    private companion object {
        const val CLEAR = "DELETE FROM model_submission_marks WHERE kept_at < now() - interval '7 days'"

        val KEEP = """
            INSERT INTO model_submission_marks (provider_ref, request_key, marks)
            VALUES (?, ?, ?::jsonb)
        """.trimIndent()

        const val READ = "SELECT request_key, marks FROM model_submission_marks WHERE provider_ref = ?"
    }
}

@Serializable
private data class StoredMarks(val shown: Map<String, String>, val people: Map<Int, StoredName>) {
    fun kept() = KeptMarks(
        shown = shown,
        people = people.mapValues { (_, name) ->
            PersonName(name.words.map { NameWord(it.text, it.role) }, name.gender)
        },
    )
}

@Serializable
private data class StoredName(val words: List<StoredWord>, val gender: Gender? = null)

@Serializable
private data class StoredWord(val text: String, val role: NameRole? = null)

private fun KeptMarks.stored() = StoredMarks(
    shown = shown,
    people = people.mapValues { (_, name) ->
        StoredName(name.words.map { StoredWord(it.text, it.role) }, name.gender)
    },
)
