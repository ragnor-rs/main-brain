package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import io.github.ragnorrs.mainbrain.domain.record.Membership
import io.github.ragnorrs.mainbrain.domain.record.MembershipPeriod
import io.github.ragnorrs.mainbrain.domain.record.SourceAccount
import java.sql.Connection

// Who is in a conversation, as SQL. Beside the conversation repository rather than inside it, as
// the matching reads are beside the person repository.

/** Record what [membership] says of the conversation behind [conversationId]. */
internal fun Connection.recordMembership(conversationId: Long, membership: Membership) {
    prepareStatement(SIZE).use { statement ->
        statement.bind {
            long(conversationId)
            string(membership.account.name)
            int(membership.people)
        }
        statement.executeUpdate()
    }
    if (membership.members.isEmpty()) return
    prepareStatement(SEEN).use { statement ->
        statement.bind {
            long(conversationId)
            string(membership.account.name)
            people(membership.members)
        }
        statement.executeUpdate()
    }
    if (!membership.complete) return
    prepareStatement(LEFT).use { statement ->
        statement.bind {
            long(conversationId)
            string(membership.account.name)
            people(membership.members)
        }
        statement.executeUpdate()
    }
}

/** Every period anybody was in [conversation], the earliest seen first. */
internal fun Connection.membershipOf(conversation: ExternalId): List<MembershipPeriod> =
    prepareStatement(PERIODS).use { statement ->
        statement.bind { externalId(conversation) }
        statement.executeQuery().use { rows ->
            rows.collect {
                MembershipPeriod(
                    person = requireNotNull(it.externalId("person_source", "person_native_id")),
                    account = SourceAccount(conversation.source, it.getString("account")),
                    firstSeenAt = requireNotNull(it.instant("first_seen_at")),
                    lastSeenAt = requireNotNull(it.instant("last_seen_at")),
                    endedAt = it.instant("ended_at"),
                )
            }
        }
    }

/** How many people [conversation] holds, or `null` where its source has not said. */
internal fun Connection.peopleIn(conversation: ExternalId): Int? =
    prepareStatement(PEOPLE).use { statement ->
        statement.bind { externalId(conversation) }
        statement.executeQuery().use { rows -> if (rows.next()) rows.getInt("people") else null }
    }

private fun Binder.people(members: Set<ExternalId>) {
    val listed = members.toList()
    strings(listed.map { it.source.name })
    strings(listed.map { it.nativeId })
}

private val SIZE = """
    INSERT INTO conversation_size (conversation_id, account, people)
    VALUES (?, ?, ?)
    ON CONFLICT (conversation_id, account) DO UPDATE SET people = EXCLUDED.people, seen_at = now()
""".trimIndent()

private val SEEN = """
    INSERT INTO conversation_member (conversation_id, account, person_source, person_native_id)
    SELECT ?, ?, listed.source, listed.native_id
    FROM unnest(?::text[], ?::text[]) AS listed (source, native_id)
    ON CONFLICT (conversation_id, person_source, person_native_id, account) WHERE ended_at IS NULL
    DO UPDATE SET last_seen_at = now()
""".trimIndent()

/** Closes the open periods this account recorded for anybody its whole list no longer names. */
private val LEFT = """
    UPDATE conversation_member
    SET ended_at = now()
    WHERE conversation_id = ? AND account = ? AND ended_at IS NULL
      AND (person_source, person_native_id) NOT IN (
          SELECT listed.source, listed.native_id
          FROM unnest(?::text[], ?::text[]) AS listed (source, native_id)
      )
""".trimIndent()

private val PERIODS = """
    SELECT cm.person_source, cm.person_native_id, cm.account, cm.first_seen_at, cm.last_seen_at, cm.ended_at
    FROM conversation_member cm
    JOIN conversation cv ON cv.id = cm.conversation_id
    WHERE cv.source = ? AND cv.native_id = ?
    ORDER BY cm.first_seen_at, cm.person_source, cm.person_native_id, cm.account
""".trimIndent()

/** The latest statement wins: two accounts reading one group are told the same number at different times. */
private val PEOPLE = """
    SELECT cs.people
    FROM conversation_size cs
    JOIN conversation cv ON cv.id = cs.conversation_id
    WHERE cv.source = ? AND cv.native_id = ?
    ORDER BY cs.seen_at DESC
    LIMIT 1
""".trimIndent()
