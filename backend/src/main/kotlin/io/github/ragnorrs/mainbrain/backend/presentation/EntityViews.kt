package io.github.ragnorrs.mainbrain.backend.presentation

import io.github.ragnorrs.mainbrain.contract.Cited
import io.github.ragnorrs.mainbrain.contract.Derivation
import io.github.ragnorrs.mainbrain.contract.EntityPage
import io.github.ragnorrs.mainbrain.contract.EntityView
import io.github.ragnorrs.mainbrain.contract.Party
import io.github.ragnorrs.mainbrain.domain.answer.Citation
import io.github.ragnorrs.mainbrain.domain.answer.Reach
import io.github.ragnorrs.mainbrain.domain.answer.Retrieval
import io.github.ragnorrs.mainbrain.domain.entity.Client
import io.github.ragnorrs.mainbrain.domain.entity.Cluster
import io.github.ragnorrs.mainbrain.domain.entity.Commitment
import io.github.ragnorrs.mainbrain.domain.entity.EVIDENCE_ORDER
import io.github.ragnorrs.mainbrain.domain.entity.EntityId
import io.github.ragnorrs.mainbrain.domain.entity.Event
import io.github.ragnorrs.mainbrain.domain.entity.Evidence
import io.github.ragnorrs.mainbrain.domain.entity.Origin
import io.github.ragnorrs.mainbrain.domain.entity.Statement
import io.github.ragnorrs.mainbrain.domain.entity.firstStated
import io.github.ragnorrs.mainbrain.domain.index.SpanId
import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import io.github.ragnorrs.mainbrain.domain.record.Message
import io.github.ragnorrs.mainbrain.domain.record.RecordKind
import io.github.ragnorrs.mainbrain.contract.Validity as WireValidity

/**
 * The derived layer, mapped onto the wire with everything a reader needs to weigh it.
 *
 * **Nothing leaves without its derivation and its evidence**, and the evidence leaves attributed:
 * each span carries who wrote it and when, resolved through the same reads an answer's citations
 * are. A fact a client could not trace back, or could not tell inferred from stated, is the defect
 * these views exist to make unrepresentable.
 *
 * **Commitments and events carry a window the domain does not store, derived from their evidence.**
 * It opens at the first span that stated the thing; a commitment's closes at the message the corpus
 * records as discharging it — always that message's time, so the window and `closedBy` never
 * disagree — and stays open otherwise. Every commitment and event is a model's
 * reading of a message, so each is [Derivation.INFERRED]; a contact is read off a person record and a
 * client off a conversation's name, so both are [Derivation.LABELLED].
 *
 * Each kind is a fixed handful of round trips per page rather than per row, except a page of humans:
 * each human's statements are read on their own, with the authors and names behind them, so that
 * one person with a long record cannot starve the rest of the page of theirs. That is three store
 * reads per human, which is the cost of the bound being per person.
 */
internal class EntityViews(private val retrieval: Retrieval) {

    suspend fun commitments(read: List<Commitment>, limit: Int): EntityPage = read.paged(limit) { page ->
        val closures = retrieval.closuresOf(page.map { it.id }).associate { it.commitment to it.by }
        val authors = authorsOf(page.flatMap { it.evidence.messages() } + closures.values.map { it.externalId })
        val parties = partiesOf(page.flatMap { listOfNotNull(it.statedBy, it.obligedParty) })
        page.map { commitment ->
            val from = commitment.evidence.firstStated.sourceTime
            val closed = closures[commitment.id]
            EntityView.CommitmentView(
                id = commitment.id.value.toString(),
                claim = commitment.claim,
                conversation = conversationId(commitment.conversation),
                hedged = commitment.hedged,
                derivation = Derivation.INFERRED,
                validity = WireValidity(from = from.toString(), until = closed?.sourceTime?.toString()),
                evidence = commitment.evidence.cited(authors),
                due = commitment.due?.toString(),
                statedBy = commitment.statedBy?.let(parties::getValue),
                obligedParty = commitment.obligedParty?.let(parties::getValue),
                closedBy = closed?.cited(authors),
            )
        }
    }

    suspend fun events(read: List<Event>, limit: Int): EntityPage = read.paged(limit) { page ->
        val authors = authorsOf(page.flatMap { it.evidence.messages() })
        val parties = partiesOf(page.mapNotNull { it.statedBy })
        page.map { event ->
            EntityView.EventView(
                id = event.id.value.toString(),
                claim = event.claim,
                conversation = conversationId(event.conversation),
                hedged = event.hedged,
                derivation = Derivation.INFERRED,
                validity = WireValidity(from = event.evidence.firstStated.sourceTime.toString()),
                evidence = event.evidence.cited(authors),
                occursAt = event.occursAt?.toString(),
                statedBy = event.statedBy?.let(parties::getValue),
            )
        }
    }

    suspend fun statements(read: List<Statement>, limit: Int): EntityPage =
        read.paged(limit) { page -> statementViews(page) }

    suspend fun humans(read: List<Cluster>, limit: Int): EntityPage = read.paged(limit) { page ->
        val names = retrieval.namesOf(page.map { it.head })
        page.map { human ->
            val held = retrieval.statementsOf(Reach.ByContacts(listOf(human.head)), STATEMENTS_PER_HUMAN + 1)
            EntityView.ContactView(
                id = human.head.value.toString(),
                // The head's name, or its human's through the merge, and failing both any account of
                // theirs that carries one: the cluster is in hand, so a member's name costs nothing.
                name = names[human.head] ?: human.members.sortedBy { it.id }.firstNotNullOfOrNull { member ->
                    member.displayName?.takeIf { it.isNotBlank() }
                },
                derivation = Derivation.LABELLED,
                records = human.members.map { Citation.render(SpanId(RecordKind.PERSON, it.record)) }.sorted(),
                statements = statementViews(held.take(STATEMENTS_PER_HUMAN)),
                moreStatements = held.size > STATEMENTS_PER_HUMAN,
            )
        }
    }

    fun clients(read: List<Client>, limit: Int): EntityPage = read.paged(limit) { page ->
        page.map { client ->
            EntityView.ClientView(
                id = client.id.value.toString(),
                name = client.name,
                derivation = Derivation.LABELLED,
                conversation = conversationId(client.conversation),
            )
        }
    }

    private suspend fun statementViews(statements: List<Statement>): List<EntityView.StatementView> {
        val authors = authorsOf(statements.flatMap { it.evidence.messages() })
        val parties = partiesOf(statements.map { it.subject })
        return statements.map { statement ->
            EntityView.StatementView(
                subject = parties.getValue(statement.subject),
                predicate = statement.predicate.name,
                value = statement.value,
                derivation = statement.origin.toWire(),
                validity = WireValidity(
                    from = statement.validity.from.toString(),
                    until = statement.validity.until?.toString(),
                ),
                evidence = statement.evidence.cited(authors),
            )
        }
    }

    /** Who wrote each of [messages] that has a name, keyed by the message. */
    private suspend fun authorsOf(messages: List<ExternalId>): Map<ExternalId, String> =
        if (messages.isEmpty()) {
            emptyMap()
        } else {
            retrieval.turnsOf(messages.distinct()).mapNotNull { (id, turn) -> turn.author?.let { id to it } }.toMap()
        }

    /** Every one of [contacts] as a party, named where the corpus names it. */
    private suspend fun partiesOf(contacts: List<EntityId>): Map<EntityId, Party> {
        if (contacts.isEmpty()) return emptyMap()
        val names = retrieval.namesOf(contacts.distinct())
        return contacts.associateWith { Party(id = it.value.toString(), name = names[it]) }
    }

    private companion object {
        /** Statements read per human on a page of contacts, most recently evidenced first. */
        const val STATEMENTS_PER_HUMAN = 20
    }
}

/** The messages among these spans, which are the ones with an author to name. */
private fun Set<Evidence>.messages(): List<ExternalId> =
    filter { it.span.kind == RecordKind.MESSAGE }.map { it.span.record }

/** Every span, earliest first, with who wrote it where the corpus names them. */
private fun Set<Evidence>.cited(authors: Map<ExternalId, String>): List<Cited> =
    sortedWith(EVIDENCE_ORDER).map { evidence ->
        Cited(
            span = Citation.render(evidence.span),
            sourceTime = evidence.sourceTime.toString(),
            author = authors[evidence.span.record].takeIf { evidence.span.kind == RecordKind.MESSAGE },
        )
    }

/** A closing message, cited as any other span is. */
private fun Message.cited(authors: Map<ExternalId, String>): Cited = Cited(
    span = Citation.render(SpanId(RecordKind.MESSAGE, externalId)),
    sourceTime = sourceTime.toString(),
    author = authors[externalId],
)

/** A conversation, in the identifier form [CONVERSATION] reads back. */
private fun conversationId(conversation: ExternalId): String =
    Citation.render(SpanId(RecordKind.CONVERSATION, conversation))

private fun Origin.toWire(): Derivation = when (this) {
    Origin.INFERRED -> Derivation.INFERRED
    Origin.LABELLED -> Derivation.LABELLED
    Origin.CONFIRMED -> Derivation.CONFIRMED
}
