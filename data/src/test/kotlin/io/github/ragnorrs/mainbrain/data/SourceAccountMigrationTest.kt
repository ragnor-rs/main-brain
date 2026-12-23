package io.github.ragnorrs.mainbrain.data

import kotlinx.coroutines.runBlocking
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.sql.Connection
import javax.sql.DataSource

/**
 * What a store that already holds one account's progress reads as once state is kept per account.
 *
 * Losing it would not fail anything: the next pass would walk all of history again and look busy.
 */
class SourceAccountMigrationTest {

    @Test
    fun `progress held before accounts belongs to the first one afterwards`(): Unit = runBlocking {
        val store = StoreRig.unmigrated("before_accounts")
        store.migrate(upTo = "30")
        store.connection.use { connection ->
            connection.run(
                "INSERT INTO ingest_state (source, complete_through, last_success_at) " +
                    "VALUES ('TELEGRAM', '2026-01-02T03:04:05Z', now())",
            )
            connection.run(
                "INSERT INTO backfill_plan (source, unit, reached, finished) VALUES " +
                    "('TELEGRAM', 'walked', '2020-01-01T00:00:00Z', true), " +
                    "('TELEGRAM', 'halfway', '2024-01-01T00:00:00Z', false)",
            )
        }

        store.migrate(upTo = "latest")

        store.connection.use { connection ->
            assertEquals(
                listOf("main 1767323045"),
                connection.read(
                    "SELECT concat_ws(' ', account, extract(epoch FROM complete_through)::bigint) FROM ingest_state",
                ),
            )
            assertEquals(
                listOf("main halfway 1704067200 false", "main walked 1577836800 true"),
                connection.read(
                    "SELECT concat_ws(' ', account, unit, extract(epoch FROM reached)::bigint, finished::text) " +
                        "FROM backfill_plan ORDER BY unit",
                ),
            )
        }
    }

    private fun DataSource.migrate(upTo: String) {
        Flyway.configure().dataSource(this).locations("classpath:db/migration").target(upTo).load().migrate()
    }

    private fun Connection.run(sql: String) {
        createStatement().use { it.executeUpdate(sql) }
    }

    private fun Connection.read(sql: String): List<String> = createStatement().use { statement ->
        statement.executeQuery(sql).use { rows -> rows.collect { it.getString(1) } }
    }
}
