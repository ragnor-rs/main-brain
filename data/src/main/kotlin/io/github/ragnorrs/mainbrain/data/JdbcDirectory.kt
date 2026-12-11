package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.domain.entity.Client
import io.github.ragnorrs.mainbrain.domain.entity.Cluster
import io.github.ragnorrs.mainbrain.domain.entity.Directory

/**
 * The unscoped listing of humans and clients, as SQL.
 *
 * **Heads first, then their membership, in one connection.** A head is a contact no link merges into
 * another, so the page is bounded on heads — a human with five accounts costs one place on it, not
 * five — and the membership is then read through the same walk every other read resolves a cluster
 * by, so this cannot come to disagree with them about who is one person.
 */
class JdbcDirectory(private val database: Database) : Directory {

    override suspend fun humans(limit: Int, offset: Int): List<Cluster> = database.query { connection ->
        val heads = connection.prepareStatement(HEADS).use { statement ->
            statement.bind {
                int(limit)
                int(offset)
            }
            statement.executeQuery().use { rows -> rows.collect { requireNotNull(it.entityId("id")) } }
        }
        val membership = connection.clustersOf(heads)
        val members = connection.prepareStatement(CONTACTS).use { statement ->
            statement.bind { strings(membership.keys.map { it.value.toString() }) }
            statement.executeQuery().use { rows -> rows.collect { it.toContact() } }
        }.groupBy { membership.getValue(it.id) }
        heads.map { head -> Cluster(head = head, members = members[head].orEmpty()) }
    }

    override suspend fun clients(limit: Int, offset: Int): List<Client> = database.query { connection ->
        connection.prepareStatement(CLIENTS).use { statement ->
            statement.bind {
                int(limit)
                int(offset)
            }
            statement.executeQuery().use { rows -> rows.collect { it.toClient() } }
        }
    }

    private companion object {
        val HEADS = """
            SELECT c.id
            FROM contact c
            WHERE NOT EXISTS (SELECT 1 FROM merge_link l WHERE l.merged = c.id)
            ORDER BY c.display_name NULLS LAST, c.id
            LIMIT ? OFFSET ?
        """.trimIndent()

        val CONTACTS = """
            SELECT c.id, c.record_source, c.record_native_id, c.display_name
            FROM contact c
            WHERE c.id = ANY (?::uuid[])
            ORDER BY c.id
        """.trimIndent()

        val CLIENTS = """
            SELECT c.id, c.record_source, c.record_native_id, c.name
            FROM admitted_client c
            ORDER BY c.name, c.id
            LIMIT ? OFFSET ?
        """.trimIndent()
    }
}
