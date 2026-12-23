package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.domain.Deriver
import io.github.ragnorrs.mainbrain.domain.entity.FindingKind
import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import java.sql.Connection

/**
 * Retire the findings of one kind that a reading of [settled] under [version] no longer produces.
 *
 * One statement for both kinds, as the collapse has, because the two tables differ in nothing this
 * reads and the rule must not hold for one of them alone. `CommitmentRepository.retire` states it.
 */
internal fun Connection.retire(kind: FindingKind, settled: List<ExternalId>, version: String): Int =
    prepareStatement(retireSql(kind.name.lowercase())).use { statement ->
        statement.bind {
            strings(settled.map { it.source.name })
            strings(settled.map { it.nativeId })
            string(version)
            string(version)
            string(Deriver.RECOGNITION.name.lowercase())
            string(version)
        }
        statement.executeUpdate()
    }

/**
 * Name [version] on the findings of one kind that [unusable] evidences, so [retire] passes them by.
 *
 * `CommitmentRepository.keep` states the rule.
 */
internal fun Connection.keep(kind: FindingKind, unusable: List<ExternalId>, version: String) {
    prepareStatement(keepSql(kind.name.lowercase())).use { statement ->
        statement.bind {
            string(version)
            strings(unusable.map { it.source.name })
            strings(unusable.map { it.nativeId })
        }
        statement.executeUpdate()
    }
}

private fun keepSql(table: String) = """
    UPDATE $table f
    SET derived_under = ?
    WHERE f.superseded_by IS NULL
      AND f.retired_under IS NULL
      AND f.id IN (
          SELECT e.$table
          FROM ${table}_evidence e
          JOIN unnest(?::text[], ?::text[]) AS s (source, native_id)
            ON s.source = e.record_source AND s.native_id = e.record_native_id
          WHERE e.record_kind = 'message'
      )
""".trimIndent()

/**
 * The rows evidenced by a settled record, last produced under another version, with no evidence
 * left unread under this one.
 *
 * A record counts as read where it is among the settled ones or already carries this version's
 * mark. The settled ones are named rather than looked up because their marks are written after this
 * runs. `IS DISTINCT FROM` because a row that names no version was produced under none that is
 * current.
 */
private fun retireSql(table: String) = """
    WITH settled AS (
        SELECT * FROM unnest(?::text[], ?::text[]) AS s (source, native_id)
    )
    UPDATE $table f
    SET retired_under = ?
    WHERE f.superseded_by IS NULL
      AND f.retired_under IS NULL
      AND f.derived_under IS DISTINCT FROM ?
      AND f.id IN (
          SELECT e.$table
          FROM ${table}_evidence e
          JOIN settled s ON s.source = e.record_source AND s.native_id = e.record_native_id
          WHERE e.record_kind = 'message'
      )
      AND NOT EXISTS (
          SELECT 1
          FROM ${table}_evidence e
          WHERE e.$table = f.id
            AND NOT EXISTS (
                SELECT 1 FROM settled s
                WHERE s.source = e.record_source AND s.native_id = e.record_native_id
            )
            AND NOT EXISTS (
                SELECT 1 FROM derivation d
                WHERE d.deriver = ?
                  AND d.record_kind = e.record_kind
                  AND d.record_source = e.record_source
                  AND d.record_native_id = e.record_native_id
                  AND d.version = ?
            )
      )
""".trimIndent()
