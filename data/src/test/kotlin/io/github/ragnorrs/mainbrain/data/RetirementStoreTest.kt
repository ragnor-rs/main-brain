package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.domain.Derivation
import io.github.ragnorrs.mainbrain.domain.Deriver
import io.github.ragnorrs.mainbrain.domain.answer.Horizon
import io.github.ragnorrs.mainbrain.domain.answer.Reach
import io.github.ragnorrs.mainbrain.domain.entity.Commitment
import io.github.ragnorrs.mainbrain.domain.entity.EntityId
import io.github.ragnorrs.mainbrain.domain.entity.Event
import io.github.ragnorrs.mainbrain.domain.entity.Evidence
import io.github.ragnorrs.mainbrain.domain.entity.FindingKind
import io.github.ragnorrs.mainbrain.domain.entity.FindingPair
import io.github.ragnorrs.mainbrain.domain.index.SpanId
import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import io.github.ragnorrs.mainbrain.domain.record.RecordKind
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import kotlin.test.assertEquals

/**
 * What becomes of a finding whose messages were read again without finding it, against Postgres.
 *
 * Every case drives the order the pass writes in: the output, then the retirement, then the marks.
 * Each works in a conversation of its own, the rig being shared and never emptied.
 */
class RetirementStoreTest {

    private val commitments = JdbcCommitmentRepository(StoreRig.database)
    private val events = JdbcEventRepository(StoreRig.database)
    private val collapse = JdbcCollapseRepository(StoreRig.database)
    private val derivations = JdbcDerivationStateRepository(StoreRig.database)
    private val retrieval = JdbcRetrieval(StoreRig.database)

    @Test
    fun `a commitment no reading finds any more leaves every read`(): Unit = runBlocking {
        val where = conversation("gone")
        val said = evidence("gone")
        val stated = EntityId.mint()
        val finding = commitment("Someone gives a lift.", where, said, statedBy = stated)
        read(listOf(said), OLD, listOf(finding))
        assertEquals(listOf(finding.id), live(where), "the row has to be live before it can be retired")

        assertEquals(1, read(listOf(said), NEW))

        assertEquals(emptyList(), live(where))
        assertEquals(emptyList(), retrieval.commitmentsOf(Reach.ByContacts(listOf(stated)), limit = 50))
        assertEquals(
            emptyList(),
            retrieval.commitmentsOf(Reach.Everything, limit = 5_000).filter { it.id == finding.id },
        )
        assertEquals(emptyList(), commitments.of(listOf(said)))
    }

    @Test
    fun `an event no reading finds any more leaves every read`(): Unit = runBlocking {
        val where = conversation("event-gone")
        val dated = evidence("event-dated")
        val undated = evidence("event-undated")
        val stated = EntityId.mint()
        val written = listOf(
            event("The review happens.", where, dated, statedBy = stated, occursAt = STATED),
            event("Some day a review happens.", where, undated, statedBy = stated),
        )
        readEvents(listOf(dated, undated), OLD, written)
        assertEquals(written.map { it.id }.toSet(), liveEvents(where, stated), "live before they are retired")

        assertEquals(2, readEvents(listOf(dated, undated), NEW))

        assertEquals(emptySet(), liveEvents(where, stated))
        assertEquals(emptyList(), events.of(listOf(dated, undated)))
    }

    @Test
    fun `a finding found again keeps its identifier`(): Unit = runBlocking {
        val where = conversation("found-again")
        val said = evidence("found-again")
        val first = commitment("The quote is sent.", where, said)
        val firstEvent = event("The review happens.", where, said)
        read(listOf(said), OLD, listOf(first))
        readEvents(listOf(said), OLD, listOf(firstEvent))

        assertEquals(0, read(listOf(said), NEW, listOf(commitment("The quote is sent.", where, said))))
        assertEquals(0, readEvents(listOf(said), NEW, listOf(event("The review happens.", where, said))))

        assertEquals(listOf(first.id), live(where))
        assertEquals(listOf(firstEvent.id), events.of(listOf(said)).map { it.id })
    }

    @Test
    fun `a retired finding a later reading finds comes back as itself`(): Unit = runBlocking {
        val where = conversation("back")
        val said = evidence("back")
        val first = commitment("The quote is sent.", where, said)
        val firstEvent = event("The review happens.", where, said)
        read(listOf(said), OLD, listOf(first))
        readEvents(listOf(said), OLD, listOf(firstEvent))
        read(listOf(said), NEW)
        readEvents(listOf(said), NEW)
        assertEquals(emptyList(), live(where))

        read(listOf(said), NEWER, listOf(commitment("The quote is sent.", where, said)))
        readEvents(listOf(said), NEWER, listOf(event("The review happens.", where, said)))

        assertEquals(listOf(first.id), live(where))
        assertEquals(listOf(firstEvent.id), events.of(listOf(said)).map { it.id })
    }

    @Test
    fun `a finding with evidence still unread stays until that is read too`(): Unit = runBlocking {
        val where = conversation("half-read")
        val one = evidence("half-one")
        val other = evidence("half-other", STATED.plusSeconds(AN_HOUR))
        val finding = commitment("The quote is sent.", where, one).copy(evidence = setOf(one, other))
        val happening = event("The review happens.", where, one).copy(evidence = setOf(one, other))
        read(listOf(one, other), OLD, listOf(finding))
        readEvents(listOf(one, other), OLD, listOf(happening))

        // Both kinds before the mark, as the pass does it.
        assertEquals(0, commitments.retire(listOf(one.span.record), NEW))
        assertEquals(0, events.retire(listOf(one.span.record), NEW))
        mark(listOf(one), NEW)
        assertEquals(listOf(finding.id), live(where), "one unread message still states it")

        assertEquals(1, commitments.retire(listOf(other.span.record), NEW))
        assertEquals(1, events.retire(listOf(other.span.record), NEW))
        assertEquals(emptyList(), live(where))
        assertEquals(emptyList(), events.of(listOf(one)))
    }

    @Test
    fun `a finding whose message could not be read stays, and is judged by the next version`(): Unit = runBlocking {
        val where = conversation("unusable")
        val lost = evidence("unusable-lost")
        val other = evidence("unusable-other", LATER)
        val finding = commitment("The quote is sent.", where, lost).copy(evidence = setOf(lost, other))
        val happening = event("The review happens.", where, lost).copy(evidence = setOf(lost, other))
        read(listOf(lost, other), OLD, listOf(finding))
        readEvents(listOf(lost, other), OLD, listOf(happening))

        commitments.keep(listOf(lost.span.record), NEW)
        events.keep(listOf(lost.span.record), NEW)
        read(listOf(lost), NEW)
        // The other message is read in a later batch, when the lost one already carries the mark.
        assertEquals(0, read(listOf(other), NEW))
        assertEquals(0, readEvents(listOf(other), NEW))
        assertEquals(listOf(finding.id), live(where))
        assertEquals(listOf(happening.id), events.of(listOf(lost)).map { it.id })

        assertEquals(1, commitments.retire(listOf(lost, other).map { it.span.record }, NEWER))
        assertEquals(1, events.retire(listOf(lost, other).map { it.span.record }, NEWER))
        commitments.keep(listOf(lost.span.record), NEWER)
        assertEquals(emptyList(), live(where), "keeping brought a retired row back")
    }

    @Test
    fun `a finding none of the settled messages evidence is left alone`(): Unit = runBlocking {
        // What a message outside the horizon amounts to here: never settled, so never judged.
        val where = conversation("untouched")
        val said = evidence("untouched")
        val finding = commitment("The quote is sent.", where, said)
        read(listOf(said), OLD, listOf(finding))

        assertEquals(0, read(listOf(evidence("another")), NEW))

        assertEquals(listOf(finding.id), live(where))
    }

    @Test
    fun `a row naming no version is retired by the first reading that misses it`(): Unit = runBlocking {
        val where = conversation("unversioned")
        val said = evidence("unversioned")
        val finding = commitment("Someone gives a lift.", where, said)
        commitments.upsert(listOf(finding))
        StoreRig.database.query { connection ->
            connection.prepareStatement("UPDATE commitment SET derived_under = NULL WHERE id = ?").use {
                it.setObject(1, finding.id.value)
                it.executeUpdate()
            }
        }

        assertEquals(1, read(listOf(said), NEW))

        assertEquals(emptyList(), live(where))
    }

    @Test
    fun `a fact the new version rewords keeps its identifier through the collapse`(): Unit = runBlocking {
        val where = conversation("reworded")
        val said = evidence("reworded")
        val first = commitment("The quote is sent.", where, said)
        // A later instant for the rewording, so the survivor is the retired row whatever the
        // identifiers are.
        val again = commitment("Someone sends the quote.", where, evidence("reworded-later", LATER))
        read(listOf(said), OLD, listOf(first))
        assertEquals(1, read(listOf(said) + again.evidence, NEW, listOf(again)))
        assertEquals(listOf(again.id), live(where), "the old wording is hidden while nothing has compared them")

        val pair = candidates(where).single()
        collapse.merge(pair)

        assertEquals(listOf(first.id), live(where), "the fact came back under another identifier, or not at all")
        assertEquals(0, read(listOf(said), NEW), "the merged row still names the version that lost it")
        assertEquals(listOf(first.id), live(where))
    }

    @Test
    fun `two retired readings are no pair`(): Unit = runBlocking {
        val where = conversation("both-retired")
        val one = evidence("both-one")
        val other = evidence("both-other", LATER)
        val written = listOf(
            commitment("Someone gives a lift.", where, one),
            commitment("A lift is given.", where, other),
        )
        read(listOf(one, other), OLD, written)
        assertEquals(1, candidates(where).size, "a pair while both are live")

        read(listOf(one, other), NEW)

        assertEquals(emptyList(), candidates(where))
        collapse.merge(FindingPair.of(FindingKind.COMMITMENT, written.first(), written.last()))
        assertEquals(emptyList(), live(where), "merging two retired readings brought one back")
    }

    /** One reading of [said] under [version] that found [found], in the order the pass writes. */
    private suspend fun read(said: List<Evidence>, version: String, found: List<Commitment> = emptyList()): Int {
        commitments.upsert(found, version)
        return commitments.retire(said.map { it.span.record }, version).also { mark(said, version) }
    }

    private suspend fun readEvents(said: List<Evidence>, version: String, found: List<Event> = emptyList()): Int {
        events.upsert(found, version)
        return events.retire(said.map { it.span.record }, version).also { mark(said, version) }
    }

    private suspend fun mark(said: List<Evidence>, version: String) = derivations.mark(
        Derivation(Deriver.RECOGNITION, version),
        RecordKind.MESSAGE,
        said.map { it.span.record },
        STATED,
    )

    private suspend fun live(where: ExternalId): List<EntityId> =
        retrieval.commitmentsOf(Reach.InConversations(listOf(where)), limit = 50).map { it.id }

    /** What every event read returns, the dated and the undated ones together. */
    private suspend fun liveEvents(where: ExternalId, stated: EntityId): Set<EntityId> {
        val window = Horizon(from = STATED.minusSeconds(AN_HOUR), until = STATED.plusSeconds(AN_HOUR))
        return listOf(Reach.InConversations(listOf(where)), Reach.ByContacts(listOf(stated)))
            .flatMap { reach ->
                retrieval.eventsAhead(reach, window, limit = 50) +
                    retrieval.eventsPast(reach, window, limit = 50) +
                    retrieval.eventsUndated(reach, limit = 50)
            }
            .map { it.id }
            .toSet()
    }

    private suspend fun candidates(where: ExternalId): List<FindingPair> =
        collapse.candidates(LIMIT, Duration.ofDays(7), "vectors", "adjudication")
            .filter { it.survivor.conversation == where }

    private fun commitment(claim: String, where: ExternalId, said: Evidence, statedBy: EntityId? = null) =
        Commitment(EntityId.mint(), claim, where, setOf(said), hedged = false, statedBy = statedBy)

    private fun event(
        claim: String,
        where: ExternalId,
        said: Evidence,
        statedBy: EntityId? = null,
        occursAt: Instant? = null,
    ) = Event(EntityId.mint(), claim, where, setOf(said), hedged = false, occursAt = occursAt, statedBy = statedBy)

    private fun evidence(label: String, at: Instant = STATED) = Evidence(
        span = SpanId(kind = RecordKind.MESSAGE, record = StoreRig.externalId("retired-$label")),
        sourceTime = at,
    )

    private fun conversation(label: String) = StoreRig.externalId("retirement-$label")

    private companion object {
        val STATED: Instant = Instant.parse("2026-03-02T10:00:00Z")
        val LATER: Instant = Instant.parse("2026-03-03T10:00:00Z")
        const val AN_HOUR = 60L * 60
        const val LIMIT = 512
        const val OLD = "inference:old"
        const val NEW = "inference:new"
        const val NEWER = "inference:newer"
    }
}
