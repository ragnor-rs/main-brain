package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.domain.access.AccessStore
import io.github.ragnorrs.mainbrain.domain.access.Person
import java.time.Instant

/**
 * Sign-in codes and sessions, by digest.
 *
 * Redeeming and ending are each one conditional `UPDATE`, so two requests racing on one code or
 * one session cannot both succeed: whichever statement Postgres runs second finds the row already
 * marked and changes nothing.
 */
class JdbcAccessStore(private val database: Database) : AccessStore {

    override suspend fun keepCode(digest: String, person: Person, expiresAt: Instant) =
        insert(INSERT_CODE, digest, person, expiresAt)

    override suspend fun redeemCode(digest: String, at: Instant): Person? = database.transaction { connection ->
        connection.prepareStatement(REDEEM_CODE).use { statement ->
            statement.bind {
                instant(at)
                string(digest)
                instant(at)
            }
            statement.executeQuery().use { rows -> if (rows.next()) Person(rows.getString("person")) else null }
        }
    }

    override suspend fun keepSession(digest: String, person: Person, expiresAt: Instant) =
        insert(INSERT_SESSION, digest, person, expiresAt)

    override suspend fun sessionHolder(digest: String, at: Instant): Person? = database.query { connection ->
        connection.prepareStatement(SELECT_SESSION).use { statement ->
            statement.bind {
                string(digest)
                instant(at)
            }
            statement.executeQuery().use { rows -> if (rows.next()) Person(rows.getString("person")) else null }
        }
    }

    override suspend fun endSession(digest: String, at: Instant): Boolean = database.transaction { connection ->
        connection.prepareStatement(END_SESSION).use { statement ->
            statement.bind {
                instant(at)
                string(digest)
            }
            statement.executeUpdate() == 1
        }
    }

    override suspend fun endSessionsOf(person: Person, at: Instant): Int = database.transaction { connection ->
        connection.prepareStatement(END_SESSIONS_OF).use { statement ->
            statement.bind {
                instant(at)
                string(person.value)
            }
            statement.executeUpdate()
        }
    }

    private suspend fun insert(sql: String, digest: String, person: Person, expiresAt: Instant) {
        database.transaction { connection ->
            connection.prepareStatement(sql).use { statement ->
                statement.bind {
                    string(digest)
                    string(person.value)
                    instant(expiresAt)
                }
                statement.executeUpdate()
            }
        }
    }

    private companion object {

        val INSERT_CODE = """
            INSERT INTO sign_in_code (digest, person, expires_at) VALUES (?, ?, ?)
        """.trimIndent()

        val REDEEM_CODE = """
            UPDATE sign_in_code SET redeemed_at = ?
            WHERE digest = ? AND redeemed_at IS NULL AND expires_at > ?
            RETURNING person
        """.trimIndent()

        val INSERT_SESSION = """
            INSERT INTO app_session (digest, person, expires_at) VALUES (?, ?, ?)
        """.trimIndent()

        val SELECT_SESSION = """
            SELECT person FROM app_session
            WHERE digest = ? AND ended_at IS NULL AND expires_at > ?
        """.trimIndent()

        val END_SESSION = """
            UPDATE app_session SET ended_at = ? WHERE digest = ? AND ended_at IS NULL
        """.trimIndent()

        val END_SESSIONS_OF = """
            UPDATE app_session SET ended_at = ? WHERE person = ? AND ended_at IS NULL
        """.trimIndent()
    }
}
