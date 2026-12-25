package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.domain.record.Conversation
import io.github.ragnorrs.mainbrain.domain.record.ConversationKind
import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import io.github.ragnorrs.mainbrain.domain.record.Membership
import io.github.ragnorrs.mainbrain.domain.record.Message
import io.github.ragnorrs.mainbrain.domain.record.Source
import io.github.ragnorrs.mainbrain.domain.record.SourceAccount
import io.github.ragnorrs.mainbrain.domain.record.UnknownConversation
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

/** Who is in a conversation, against a real Postgres. */
class MembershipStoreTest {

    private val conversations = JdbcConversationRepository(StoreRig.database)
    private val messages = JdbcMessageRepository(StoreRig.database)

    @Test
    fun `a conversation states who is in it and how many, and writing changes neither`(): Unit = runBlocking {
        val room = aRoom()
        val (silent, author) = people(2)
        conversations.recordMembership(room, whole(silent, author))
        val before = conversations.membershipOf(room)

        messages.upsert(
            room,
            List(3) {
                Message(StoreRig.externalId("said"), Instant.EPOCH.plusSeconds(it.toLong()), author, "words")
            },
        )

        assertEquals(setOf(silent, author), before.map { it.person }.toSet())
        assertEquals(before, conversations.membershipOf(room))
        assertEquals(2, conversations.peopleIn(room))
    }

    @Test
    fun `somebody listed again keeps one period, seen later`(): Unit = runBlocking {
        val room = aRoom()
        val (member) = people(1)
        conversations.recordMembership(room, whole(member))
        val first = conversations.membershipOf(room).single()

        conversations.recordMembership(room, whole(member))

        val again = conversations.membershipOf(room).single()
        assertEquals(first.firstSeenAt, again.firstSeenAt)
        assertTrue(again.lastSeenAt.isAfter(first.lastSeenAt))
        assertNull(again.endedAt)
    }

    @Test
    fun `somebody a whole list drops stays readable with the period they were present`(): Unit = runBlocking {
        val room = aRoom()
        val (gone, stayed) = people(2)
        conversations.recordMembership(room, whole(gone, stayed))
        val present = conversations.membershipOf(room).single { it.person == gone }

        conversations.recordMembership(room, whole(stayed))

        val ended = conversations.membershipOf(room).single { it.person == gone }
        assertEquals(present.firstSeenAt, ended.firstSeenAt)
        assertEquals(present.lastSeenAt, ended.lastSeenAt)
        assertTrue(assertNotNull(ended.endedAt).isAfter(ended.lastSeenAt))
        assertNull(conversations.membershipOf(room).single { it.person == stayed }.endedAt)
    }

    @Test
    fun `somebody who comes back has a period for each stay`(): Unit = runBlocking {
        val room = aRoom()
        val (returning, stayed) = people(2)
        conversations.recordMembership(room, whole(returning, stayed))
        conversations.recordMembership(room, whole(stayed))
        conversations.recordMembership(room, whole(returning, stayed))

        val stays = conversations.membershipOf(room).filter { it.person == returning }

        assertEquals(listOf(true, false), stays.map { it.endedAt != null })
    }

    @Test
    fun `a list that is not whole adds people and ends nobody`(): Unit = runBlocking {
        val room = aRoom()
        val (known, met) = people(2)
        conversations.recordMembership(room, whole(known))

        conversations.recordMembership(room, Membership(MAIN, people = 40, members = setOf(met)))
        conversations.recordMembership(room, Membership(MAIN, people = 41))

        assertEquals(setOf(known, met), conversations.membershipOf(room).map { it.person }.toSet())
        assertTrue(conversations.membershipOf(room).all { it.endedAt == null })
        assertEquals(41, conversations.peopleIn(room))
    }

    @Test
    fun `one account's list ends nothing another account recorded`(): Unit = runBlocking {
        val room = aRoom()
        val (seenByBoth, seenByOne) = people(2)
        conversations.recordMembership(room, whole(seenByBoth, seenByOne))

        conversations.recordMembership(room, whole(seenByBoth).copy(account = SECOND))

        val periods = conversations.membershipOf(room)
        assertTrue(periods.all { it.endedAt == null })
        assertEquals(setOf(MAIN, SECOND), periods.filter { it.person == seenByBoth }.map { it.account }.toSet())
        assertEquals(listOf(MAIN), periods.filter { it.person == seenByOne }.map { it.account })
    }

    /**
     * Content time is what the derived layer reads a change off, so moving it here would put every
     * conversation back in front of recognition, and in front of the model that admits a client,
     * each time a list was read.
     */
    @Test
    fun `who is in a conversation is no change to the conversation`(): Unit = runBlocking {
        val room = aRoom()
        val before = conversations.timesOf(room)

        conversations.recordMembership(room, whole(*people(1).toTypedArray()))

        assertEquals(before, conversations.timesOf(room))
    }

    @Test
    fun `a conversation nothing was said about holds an unknown number and nobody`(): Unit = runBlocking {
        val room = aRoom()

        assertNull(conversations.peopleIn(room))
        assertTrue(conversations.membershipOf(room).isEmpty())
    }

    @Test
    fun `membership of a conversation the store has never seen is refused`(): Unit = runBlocking {
        assertFailsWith<UnknownConversation> {
            conversations.recordMembership(StoreRig.externalId("never-written"), whole(*people(1).toTypedArray()))
        }
    }

    private suspend fun aRoom(): ExternalId = StoreRig.externalId("members-room").also {
        conversations.upsert(Conversation(externalId = it, kind = ConversationKind.GROUP, name = "A Room"))
    }

    private fun people(count: Int) = List(count) { StoreRig.externalId("member") }

    private fun whole(vararg members: ExternalId) =
        Membership(MAIN, people = members.size, members = members.toSet(), complete = true)

    private companion object {
        val MAIN = SourceAccount(Source.TELEGRAM, SourceAccount.MAIN)
        val SECOND = SourceAccount(Source.TELEGRAM, "second")
    }
}
