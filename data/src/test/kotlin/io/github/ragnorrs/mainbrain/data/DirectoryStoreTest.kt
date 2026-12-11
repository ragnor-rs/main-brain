package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.domain.entity.Admission
import io.github.ragnorrs.mainbrain.domain.entity.Client
import io.github.ragnorrs.mainbrain.domain.entity.Contact
import io.github.ragnorrs.mainbrain.domain.entity.EntityId
import io.github.ragnorrs.mainbrain.domain.entity.MergeLink
import io.github.ragnorrs.mainbrain.domain.entity.Signal
import io.github.ragnorrs.mainbrain.domain.entity.SignalKind
import io.github.ragnorrs.mainbrain.domain.entity.Standing
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The unscoped listing of humans and clients, against a real Postgres.
 *
 * **What is worth asserting is held by SQL**: that a merged account is not a human of its own, that
 * a head's membership is the same walk every other read resolves a cluster by, and that a client
 * judged a thematic track is withheld. The rig is shared and never emptied, so each case reads a
 * page wide enough to hold everything and narrows to the rows it minted.
 */
class DirectoryStoreTest {

    private val directory = JdbcDirectory(StoreRig.database)
    private val contacts = JdbcContactRepository(StoreRig.database)
    private val clients = JdbcClientRepository(StoreRig.database)
    private val admissions = JdbcAdmissionRepository(StoreRig.database)

    @Test
    fun `a human with two accounts is listed once, with both accounts`(): Unit = runBlocking {
        val head = Contact(EntityId.mint(), StoreRig.externalId("head"), "A Listed Human")
        val second = Contact(EntityId.mint(), StoreRig.externalId("second"), null)
        contacts.upsert(listOf(head, second))
        contacts.merge(listOf(MergeLink(second.id, head.id, 1.0, listOf(Signal(SignalKind.PHONE, 1.0)))))

        val minted = setOf(head.id, second.id)
        val listed = directory.humans(WHOLE_PAGE).filter { cluster -> cluster.members.any { it.id in minted } }

        assertEquals(1, listed.size, "A merged account was listed as a human of its own.")
        assertEquals(head.id, listed.single().head)
        assertEquals(setOf(head, second), listed.single().members.toSet())
    }

    @Test
    fun `a contact nothing has merged is a human of one`(): Unit = runBlocking {
        val alone = Contact(EntityId.mint(), StoreRig.externalId("alone"), "A Lone Human")
        contacts.upsert(listOf(alone))

        val listed = directory.humans(WHOLE_PAGE).single { it.head == alone.id }

        assertEquals(listOf(alone), listed.members)
    }

    @Test
    fun `the page is bounded in the store`(): Unit = runBlocking {
        contacts.upsert(List(3) { Contact(EntityId.mint(), StoreRig.externalId("bounded"), null) })
        clients.upsert(List(3) { Client(EntityId.mint(), StoreRig.externalId("bounded"), "A Bounded Client $it") })

        assertEquals(2, directory.humans(2).size)
        assertEquals(2, directory.clients(2).size)
    }

    @Test
    fun `consecutive pages of humans neither repeat nor skip one`(): Unit = runBlocking {
        contacts.upsert(List(3) { Contact(EntityId.mint(), StoreRig.externalId("paged"), null) })

        val whole = directory.humans(WHOLE_PAGE).map { it.head }
        val paged = (whole.indices step 2).flatMap { start -> directory.humans(2, start).map { it.head } }

        assertEquals(whole, paged)
    }

    @Test
    fun `a client judged a thematic track is withheld, and an unjudged one is listed`(): Unit = runBlocking {
        val track = Client(EntityId.mint(), StoreRig.externalId("track"), "A Thematic Track")
        val work = Client(EntityId.mint(), StoreRig.externalId("work"), "A Body Of Work")
        clients.upsert(listOf(track, work))
        admissions.record(listOf(Admission(track.conversation, Standing.THEMATIC_TRACK, "admission:v1")))

        val listed = directory.clients(WHOLE_PAGE).map { it.id }.toSet()

        assertTrue(work.id in listed, "An unjudged client was withheld.")
        assertTrue(track.id !in listed, "A client judged a thematic track was listed.")
    }

    private companion object {
        /** Wide enough for every row the shared rig holds, so a case can narrow to its own. */
        const val WHOLE_PAGE = 100_000
    }
}
