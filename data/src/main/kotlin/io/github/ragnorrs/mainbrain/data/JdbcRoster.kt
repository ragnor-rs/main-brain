package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.domain.privacy.KnownPerson
import io.github.ragnorrs.mainbrain.domain.privacy.Roster

/**
 * Who the store knows, as SQL.
 *
 * Accounts linked into one human are one person here, whose first name is the head's. Somebody no pass
 * has recognised yet is a person all the same, and so is whoever a direct chat is titled after: what
 * the title says is a name, and the chat may hold nothing written by them.
 */
class JdbcRoster(private val database: Database) : Roster {

    override suspend fun people(): List<KnownPerson> = database.query { connection ->
        connection.prepareStatement(PEOPLE).use { statement ->
            statement.executeQuery().use { rows ->
                rows.collect { row ->
                    KnownPerson(row.getString("id"), row.strings("names"), row.strings("phones"))
                }
            }
        }
    }

    override suspend fun folded(words: Set<String>): Map<String, String> = database.query { connection ->
        connection.prepareStatement(FOLDED).use { statement ->
            statement.bind { strings(words.toList()) }
            statement.executeQuery().use { rows ->
                rows.collect { it.getString("word") to it.getString("folded") }.toMap()
            }
        }
    }

    private fun java.sql.ResultSet.strings(column: String): List<String> =
        (getArray(column).array as Array<*>).filterIsInstance<String>()

    private companion object {

        val PEOPLE = """
            WITH RECURSIVE down (member, head, depth) AS (
                SELECT c.id, c.id, 0
                FROM contact c
                WHERE NOT EXISTS (SELECT 1 FROM merge_link l WHERE l.merged = c.id)
                UNION ALL
                SELECT l.merged, down.head, down.depth + 1
                FROM merge_link l
                JOIN down ON l.canonical = down.member
                WHERE down.depth < 64
            ),
            account (person, at, name, source, native_id) AS (
                SELECT down.head::text, down.depth, c.display_name, c.record_source, c.record_native_id
                FROM down
                JOIN contact c ON c.id = down.member
                UNION ALL
                SELECT 'person:' || p.id, 0, p.display_name, p.source, p.native_id
                FROM person p
                WHERE NOT EXISTS (
                    SELECT 1 FROM contact c WHERE c.record_source = p.source AND c.record_native_id = p.native_id
                )
            ),
            known AS (
                SELECT a.person AS id,
                       coalesce(array_agg(a.name ORDER BY a.at, a.native_id)
                           FILTER (WHERE a.name IS NOT NULL), '{}') AS names,
                       ARRAY(
                           SELECT DISTINCT i.value
                           FROM account own
                           JOIN person p ON p.source = own.source AND p.native_id = own.native_id
                           JOIN identifier i ON i.record_kind = 'person' AND i.record_id = p.id
                           WHERE own.person = a.person AND i.type = 'PHONE'
                           ORDER BY i.value
                       ) AS phones
                FROM account a
                GROUP BY a.person
            )
            SELECT id, names, phones
            FROM known
            WHERE names <> '{}' OR phones <> '{}'
            UNION ALL
            SELECT 'conversation:' || min(v.id), ARRAY[v.name], '{}'::text[]
            FROM conversation v
            WHERE v.kind = 'DIRECT' AND v.name IS NOT NULL
              AND NOT EXISTS (SELECT 1 FROM account a WHERE lower(a.name) = lower(v.name))
            GROUP BY v.name
            ORDER BY id
        """.trimIndent()

        const val FOLDED = "SELECT w.word, name_fold(w.word) AS folded FROM unnest(?::text[]) AS w (word)"
    }
}
