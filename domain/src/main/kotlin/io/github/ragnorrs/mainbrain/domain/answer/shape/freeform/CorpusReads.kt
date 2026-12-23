package io.github.ragnorrs.mainbrain.domain.answer.shape.freeform

import io.github.ragnorrs.mainbrain.domain.ToolParameter
import io.github.ragnorrs.mainbrain.domain.ToolSpec
import io.github.ragnorrs.mainbrain.domain.answer.Citation
import io.github.ragnorrs.mainbrain.domain.answer.Horizon
import io.github.ragnorrs.mainbrain.domain.answer.Lookup
import io.github.ragnorrs.mainbrain.domain.answer.Material
import io.github.ragnorrs.mainbrain.domain.answer.Reach
import io.github.ragnorrs.mainbrain.domain.answer.Retrieval
import io.github.ragnorrs.mainbrain.domain.answer.TextShare
import io.github.ragnorrs.mainbrain.domain.entity.Cluster
import io.github.ragnorrs.mainbrain.domain.entity.Commitment
import io.github.ragnorrs.mainbrain.domain.entity.Directory
import io.github.ragnorrs.mainbrain.domain.entity.EntityId
import io.github.ragnorrs.mainbrain.domain.entity.Event
import io.github.ragnorrs.mainbrain.domain.entity.Statement
import io.github.ragnorrs.mainbrain.domain.index.Span
import io.github.ragnorrs.mainbrain.domain.index.SpanId
import io.github.ragnorrs.mainbrain.domain.record.Conversation
import io.github.ragnorrs.mainbrain.domain.record.ConversationKind
import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import io.github.ragnorrs.mainbrain.domain.record.RecordKind
import java.time.Clock
import java.time.Duration
import java.time.ZoneId

/**
 * One read of the corpus the model may ask for while it answers.
 *
 * **The three of these are the three reads a model client reaches the corpus by** — one
 * conversation by its identifier, one kind of entity with nobody named, and the index ranked
 * against a question — taking the parameters those reads take and bounded as they are bounded, so
 * the answer path's own model and a client outside it are handed one tool set rather than two.
 * They are made through the ports those reads are made through and not through the surface that
 * serves a client: a request leaving the backend to come back into it would be a cycle.
 *
 * **What comes back is material and not a wire view, which is the one difference.** A client
 * outside is handed span identifiers and decides for itself what to show; an answer composed here
 * is held to citing what it asserts, and a citation is checked against the material the request
 * retrieved. So each read returns the spans it read, rendered the way every other shape's material
 * is — an inferred thing marked as inferred, a turn naming whoever wrote it — and the stage that
 * asked numbers them and adds them to what the answer may cite.
 */
interface CorpusRead {

    /** What the model is told this read is, and what it takes. */
    val spec: ToolSpec

    /** Make the read [arguments] asks for, or say why they could not be used. */
    suspend fun read(arguments: Map<String, String>): Found
}

/**
 * What one read came to.
 *
 * A read that could not be made as asked is its own case rather than an empty one, because the two
 * call for opposite things from the model: an empty page is a fact about the corpus, and arguments
 * nothing could use are a call to write again.
 */
sealed interface Found {

    /**
     * The read was made.
     *
     * [lead] says what was read, and carries whatever the read holds that is not material: the
     * names in a directory, which are what this system calls somebody and not something anybody
     * wrote. [pieces] is the material, in the order the read returned it. [trail] says whether the
     * corpus holds more than came back and how to ask for it, so a page is not read as the whole.
     * [people] is everybody the read names, as the store has them, for [Exchange.parties].
     */
    data class Held(
        val lead: String,
        val pieces: List<Piece> = emptyList(),
        val trail: String? = null,
        val people: Set<String> = emptySet(),
    ) : Found

    /** The arguments could not be used, and [why] says what would be. */
    data class Refused(val why: String) : Found
}

/**
 * One piece of material a read returned, and the conversation it was said in where there is one.
 *
 * [thread] is what lets a read lead to the next one: a finding or a search hit names the
 * conversation it came out of, and the conversation read takes that identifier.
 */
data class Piece(val span: Span, val thread: ExternalId? = null)

/**
 * The three reads, over the ports the backend's own read surface is served from.
 *
 * [conversation] is the record a conversation identifier names, or `null` where the corpus holds
 * none — a function rather than the record port, which also writes.
 *
 * [clock] and [zone] place what the entity read says about time: which events are ahead, and the
 * calendar a commitment's standing is decided on. They are the ones every shape is handed, for the
 * reason `shapes` gives for handing them all one.
 */
// One parameter per port a read is made through and the two facts about time, as `shapes` takes
// them; a holder for the six would be a second name for the read surface.
@Suppress("LongParameterList")
fun corpusReads(
    retrieval: Retrieval,
    directory: Directory,
    lookup: Lookup,
    conversation: suspend (ExternalId) -> Conversation?,
    clock: Clock,
    zone: ZoneId,
): List<CorpusRead> = listOf(
    ConversationRead(retrieval, conversation),
    EntityRead(retrieval, directory, clock, zone),
    IndexSearch(lookup, retrieval),
)

/** The identifier a conversation is asked for by, in the form every span is written in. */
internal fun threadId(conversation: ExternalId): String =
    Citation.render(SpanId(RecordKind.CONVERSATION, conversation))

/**
 * The tail of one conversation, its messages oldest first.
 *
 * One more message than asked for is read, so the reply can say whether there was anything before
 * the page: a conversation is unbounded, and a model told nothing reads a page as the whole thread.
 */
private class ConversationRead(
    private val retrieval: Retrieval,
    private val conversation: suspend (ExternalId) -> Conversation?,
) : CorpusRead {

    override val spec = ToolSpec(
        name = "read_conversation",
        description = "Read the latest messages of one conversation, oldest first. Use it to read " +
            "around something a search or a finding pointed at: what was asked before an answer, " +
            "and what was said after a promise.",
        parameters = listOf(
            ToolParameter(
                name = ID,
                description = "The conversation's identifier, exactly as a Thread line gives it.",
                required = true,
            ),
            ToolParameter(
                name = LIMIT,
                description = "How many of the latest messages to read, 1 to $PAGE_MAX. $PAGE when left out.",
                kind = ToolParameter.Kind.INTEGER,
            ),
        ),
    )

    override suspend fun read(arguments: Map<String, String>): Found {
        val named = arguments[ID]?.let { Citation.parse(it) }?.takeIf { it.kind == RecordKind.CONVERSATION }
        val limit = bound(arguments[LIMIT], PAGE, 1..PAGE_MAX)
        val held = named?.let { conversation(it.record) }
        return when {
            unknown(arguments, spec) != null -> Found.Refused(unknown(arguments, spec).orEmpty())
            named == null -> Found.Refused("$ID is not a conversation's identifier. Copy one from a Thread line.")
            limit == null -> Found.Refused("$LIMIT is a whole number from 1 to $PAGE_MAX.")
            held == null -> Found.Refused("The corpus holds no conversation under that identifier.")
            else -> page(named.record, held, limit)
        }
    }

    private suspend fun page(id: ExternalId, held: Conversation, limit: Int): Found {
        val read = retrieval.recentMessages(listOf(id), limit + 1)
        val page = read.takeLast(limit)
        val turns = if (page.isEmpty()) emptyMap() else retrieval.turnsOf(page.map { it.externalId })
        val name = held.name?.takeIf { held.kind != ConversationKind.DIRECT }
        val pieces = page.mapNotNull { message ->
            Material.of(message, turns[message.externalId]?.author)?.let { Piece(it, id) }
        }
        val share = retrieval.textShare(id)
        return Found.Held(
            lead = buildString {
                append("Conversation ${threadId(id)}")
                name?.let { append(", named $it") }
                append(": its latest ${page.size} message(s), oldest first.")
                (page.size - pieces.size).takeIf { it > 0 }?.let {
                    append(" $it of them record neither text nor what they carried, and are not shown.")
                }
                append(" ${shared(share)}")
            },
            pieces = pieces,
            trail = if (read.size > limit) {
                "The conversation holds earlier messages than these. Ask with a larger $LIMIT to read further back."
            } else {
                "These are all the messages the conversation holds."
            },
        )
    }

    /**
     * The whole conversation's figure, so a thread conducted largely in attachments is said to be
     * one rather than read as a quiet stretch of the few turns that had words.
     */
    private fun shared(share: TextShare): String =
        "Of the ${share.messages} message(s) it holds, ${share.withoutText} carry no text: " +
            "${share.attachments} an attachment whose content is not in the record, and " +
            "${share.unrecorded} recording nothing of what they carried, which is not to say they carried nothing."

    private companion object {
        const val ID = "id"
        const val LIMIT = "limit"
        const val PAGE = 50
        const val PAGE_MAX = 500
    }
}

/**
 * One kind of entity across the whole corpus, a page at a time.
 *
 * **Every finding comes back as the material it rests on**, rendered as the shapes that report
 * findings render one: marked as inferred, with its standing or its window in the text, under the
 * span that first stated it — so a count the model reports is a count of things it can cite.
 *
 * **A directory entry is the exception, and is not material.** A contact and a body of work are
 * names this system holds, read off a profile and off a conversation's label; nobody wrote either,
 * and neither carries a date an answer could be read against. They are listed in the lead, each
 * with what the model needs to read further — a body of work with its conversation, a contact with
 * the facts recorded about them, which are material and are cited as such.
 */
private class EntityRead(
    private val retrieval: Retrieval,
    private val directory: Directory,
    private val clock: Clock,
    private val zone: ZoneId,
) : CorpusRead {

    override val spec = ToolSpec(
        name = "list_entities",
        description = "List one kind of thing this system has recognised across every conversation, " +
            "a page at a time: commitments somebody made, events, statements about a contact, the " +
            "contacts themselves, or the clients — the bodies of work. Use it where the question " +
            "is about all of something rather than about one thread, and page through with " +
            "$OFFSET before reporting a count.",
        parameters = listOf(
            ToolParameter(name = KIND, description = "Which kind to list.", required = true, oneOf = KINDS),
            ToolParameter(
                name = LIMIT,
                description = "How many to read, 1 to $PAGE_MAX. $PAGE when left out.",
                kind = ToolParameter.Kind.INTEGER,
            ),
            ToolParameter(
                name = OFFSET,
                description = "How many to skip, for the page after one already read. 0 when left out.",
                kind = ToolParameter.Kind.INTEGER,
            ),
            ToolParameter(
                name = WHEN,
                description = "Events only: those $AHEAD of now, those $PAST, or those stating no " +
                    "date at all. $AHEAD when left out.",
                oneOf = listOf(AHEAD, PAST, UNDATED),
            ),
            ToolParameter(
                name = DAYS,
                description = "Events only, and not with $UNDATED: how many days from now the window " +
                    "reaches, 1 to $DAYS_MAX. $DAYS_STANDARD when left out.",
                kind = ToolParameter.Kind.INTEGER,
            ),
        ),
    )

    override suspend fun read(arguments: Map<String, String>): Found {
        val kind = arguments[KIND]
        val limit = bound(arguments[LIMIT], PAGE, 1..PAGE_MAX)
        val offset = bound(arguments[OFFSET], 0, 0..OFFSET_MAX)
        val eventOnly = arguments.keys.filter { it == WHEN || it == DAYS }
        return when {
            unknown(arguments, spec) != null -> Found.Refused(unknown(arguments, spec).orEmpty())
            kind !in KINDS -> Found.Refused("$KIND is one of ${KINDS.joinToString()}.")
            limit == null -> Found.Refused("$LIMIT is a whole number from 1 to $PAGE_MAX.")
            offset == null -> Found.Refused("$OFFSET is a whole number, 0 or more.")
            kind != EVENTS && eventOnly.isNotEmpty() ->
                Found.Refused("${eventOnly.joinToString()} applies to $EVENTS only, and $KIND is $kind.")
            else -> listed(kind.orEmpty(), arguments, Page(limit, offset))
        }
    }

    private suspend fun listed(kind: String, arguments: Map<String, String>, page: Page): Found = when (kind) {
        COMMITMENTS -> commitments(page.cut(retrieval.commitmentsOf(Reach.Everything, page.wanted, page.offset)), page)
        EVENTS -> events(arguments, page)
        STATEMENTS -> page.cut(retrieval.statementsOf(Reach.Everything, page.wanted, page.offset)).let { cut ->
            val names = retrieval.namesOf(cut.rows.map { it.subject }.distinct())
            Found.Held(page.lead(STATEMENTS, cut), statements(cut.rows, names), page.trail(cut), names.values.toSet())
        }
        CONTACTS -> contacts(page.cut(directory.humans(page.wanted, page.offset)), page)
        else -> page.cut(directory.clients(page.wanted, page.offset)).let { cut ->
            Found.Held(
                lead = page.lead(CLIENTS, cut) + NOT_MATERIAL + cut.rows.joinToString("") { client ->
                    "\n- ${client.name} — Thread: ${threadId(client.conversation)}"
                },
                trail = page.trail(cut),
            )
        }
    }

    /**
     * A page of commitments, each with the turn recorded as discharging it where there is one.
     *
     * The closing turn is offered beside the commitment because the commitment's own text says it
     * is: a standing that names a message as being in the material and is offered without it sends
     * the model to cite a turn it was never shown.
     */
    private suspend fun commitments(cut: Cut<Commitment>, page: Page): Found {
        val closed = retrieval.closuresOf(cut.rows.map { it.id }).associateBy { it.commitment }
        val names = retrieval.namesOf(cut.rows.flatMap { listOfNotNull(it.statedBy, it.obligedParty) }.distinct())
        val closers = closed.values.map { it.by.externalId }.distinct()
        val turns = if (closers.isEmpty()) emptyMap() else retrieval.turnsOf(closers)
        val now = clock.instant()
        return Found.Held(
            lead = page.lead(COMMITMENTS, cut),
            pieces = cut.rows.flatMap { commitment ->
                val closing = closed[commitment.id]
                listOfNotNull(
                    Material.of(
                        commitment = commitment,
                        party = commitment.statedBy?.let(names::get),
                        closed = closing,
                        now = now,
                        zone = zone,
                        owed = commitment.obligedParty?.let(names::get),
                    ),
                    closing?.let { Material.closing(it, turns[it.by.externalId]?.author, zone) },
                ).map { Piece(it, commitment.conversation) }
            },
            trail = page.trail(cut),
            people = names.values.toSet(),
        )
    }

    /** The events `when` and `days` ask for, or why the two could not be used together. */
    private suspend fun events(arguments: Map<String, String>, page: Page): Found {
        val asked = arguments[WHEN] ?: AHEAD
        val days = bound(arguments[DAYS], DAYS_STANDARD, 1..DAYS_MAX)
        val now = clock.instant()
        val reach = days?.let { Duration.ofDays(it.toLong()) }
        val read: List<Event>? = when {
            asked == UNDATED && arguments[DAYS] == null ->
                retrieval.eventsUndated(Reach.Everything, page.wanted, page.offset)
            asked == UNDATED || reach == null -> null
            asked == AHEAD ->
                retrieval.eventsAhead(Reach.Everything, Horizon(now, now + reach), page.wanted, page.offset)
            asked == PAST ->
                retrieval.eventsPast(Reach.Everything, Horizon(now - reach, now), page.wanted, page.offset)
            else -> null
        }
        return if (read == null) {
            Found.Refused(
                "$WHEN is one of $AHEAD, $PAST, $UNDATED; $DAYS is a whole number from 1 to $DAYS_MAX " +
                    "and is not given with $UNDATED.",
            )
        } else {
            val cut = page.cut(read)
            val names = retrieval.namesOf(cut.rows.mapNotNull { it.statedBy }.distinct())
            Found.Held(
                lead = page.lead("$EVENTS ($asked)", cut),
                pieces = cut.rows.map { event ->
                    Piece(Material.of(event, event.statedBy?.let(names::get), zone), event.conversation)
                },
                trail = page.trail(cut),
                people = names.values.toSet(),
            )
        }
    }

    /**
     * A page of contacts: each named in the lead, and the facts recorded about each as material.
     *
     * The facts are read per human rather than once for the page, so that one person with a long
     * record cannot take the whole of it — the bound the read surface keeps, kept here.
     */
    private suspend fun contacts(cut: Cut<Cluster>, page: Page): Found {
        val names = retrieval.namesOf(cut.rows.map { it.head })
        val called = cut.rows.associateWith { human ->
            names[human.head] ?: human.members.sortedBy { it.id }.firstNotNullOfOrNull { member ->
                member.displayName?.takeIf(String::isNotBlank)
            }
        }
        val held = cut.rows.associateWith { human ->
            retrieval.statementsOf(Reach.ByContacts(listOf(human.head)), STATEMENTS_PER_HUMAN + 1)
        }
        val stated = held.values.flatMap { it.take(STATEMENTS_PER_HUMAN) }
        val subjects = retrieval.namesOf(stated.map { it.subject }.distinct())
        return Found.Held(
            lead = page.lead(CONTACTS, cut) + NOT_MATERIAL + cut.rows.joinToString("") { human ->
                val more = if (held.getValue(human).size > STATEMENTS_PER_HUMAN) MORE_STATEMENTS else ""
                "\n- ${called[human] ?: UNNAMED}, ${human.members.size} account(s)$more"
            },
            pieces = statements(stated, subjects),
            trail = page.trail(cut),
            people = called.values.filterNotNull().toSet() + subjects.values,
        )
    }

    private fun statements(statements: List<Statement>, names: Map<EntityId, String>): List<Piece> =
        statements.map { Piece(Material.of(it, names[it.subject])) }

    /** A page asked for: how many, and where it starts. One more is read, to say whether it was cut. */
    private class Page(val limit: Int, val offset: Int) {
        val wanted: Int get() = limit + 1

        fun <T> cut(read: List<T>): Cut<T> = Cut(read.take(limit), more = read.size > limit)

        fun lead(what: String, cut: Cut<*>): String =
            "${cut.rows.size} of the $what this system holds, from the ${ordinal()} on, in the order the " +
                "store keeps them."

        fun trail(cut: Cut<*>): String = if (cut.more) {
            "More are held than these. Ask again with $OFFSET ${offset + limit} for the next page; " +
                "what you have read so far is a part and not the whole."
        } else {
            "Nothing further is held after these."
        }

        private fun ordinal(): String = "#${offset + 1}"
    }

    /** One page of rows, and whether the store holds more after it. */
    private class Cut<T>(val rows: List<T>, val more: Boolean)

    private companion object {
        const val KIND = "kind"
        const val LIMIT = "limit"
        const val OFFSET = "offset"
        const val WHEN = "when"
        const val DAYS = "days"

        const val COMMITMENTS = "commitments"
        const val EVENTS = "events"
        const val STATEMENTS = "statements"
        const val CONTACTS = "contacts"
        const val CLIENTS = "clients"
        val KINDS = listOf(COMMITMENTS, EVENTS, STATEMENTS, CONTACTS, CLIENTS)

        const val AHEAD = "ahead"
        const val PAST = "past"
        const val UNDATED = "undated"

        const val PAGE = 50
        const val PAGE_MAX = 500
        const val OFFSET_MAX = 10_000_000
        const val DAYS_STANDARD = 90
        const val DAYS_MAX = 3_650

        /** Statements read per human on a page of contacts, most recently evidenced first. */
        const val STATEMENTS_PER_HUMAN = 20

        // Prompt text, not display text: it reaches a model and no interface sees it.
        const val NOT_MATERIAL = " These are names this system holds, not material: they carry no " +
            "number, and what was said about or by one of them is cited from material that says it."
        const val MORE_STATEMENTS = ", with more recorded about them than is shown here"
        const val UNNAMED = "unnamed"
    }
}

/**
 * The spans the index ranks highest for a question, with who wrote each and where.
 *
 * The ranked read the fallback opens with, asked again in the model's own words: a first ranking
 * is made against the question as it was typed, and what the model learns from it is often the word
 * the corpus actually uses.
 */
private class IndexSearch(
    private val lookup: Lookup,
    private val retrieval: Retrieval,
) : CorpusRead {

    override val spec = ToolSpec(
        name = "search_index",
        description = "Rank every indexed message against a question and return the best matches, " +
            "each with who wrote it and the conversation it is from. Use it to look for something " +
            "the material in front of you does not hold, in the words the corpus would use for it.",
        parameters = listOf(
            ToolParameter(name = QUERY, description = "What to look for.", required = true),
            ToolParameter(
                name = LIMIT,
                description = "How many matches to return, 1 to $PAGE_MAX. $PAGE when left out.",
                kind = ToolParameter.Kind.INTEGER,
            ),
        ),
    )

    override suspend fun read(arguments: Map<String, String>): Found {
        val question = arguments[QUERY]?.takeIf { it.isNotBlank() }
        val limit = bound(arguments[LIMIT], PAGE, 1..PAGE_MAX)
        return when {
            unknown(arguments, spec) != null -> Found.Refused(unknown(arguments, spec).orEmpty())
            question == null -> Found.Refused("$QUERY says what to look for, and was left blank.")
            limit == null -> Found.Refused("$LIMIT is a whole number from 1 to $PAGE_MAX.")
            else -> ranked(question, limit)
        }
    }

    private suspend fun ranked(question: String, limit: Int): Found {
        val spans = lookup.of(question, limit)
        val turns = retrieval.turnsOf(spans.filter { it.id.kind == RecordKind.MESSAGE }.map { it.id.record }.distinct())
        return Found.Held(
            lead = "The ${spans.size} span(s) the index ranks highest for that, best match first.",
            pieces = spans.map { span ->
                val turn = turns[span.id.record].takeIf { span.id.kind == RecordKind.MESSAGE }
                Piece(Material.authored(span, turn?.author), turn?.conversation)
            },
            trail = "A ranking returns what it was asked for however well it matches, and leaves the " +
                "rest of the corpus behind: these are a part of it.",
        )
    }

    private companion object {
        const val QUERY = "q"
        const val LIMIT = "limit"
        const val PAGE = 10
        const val PAGE_MAX = 100
    }
}

/**
 * A bound a call asked for, [standard] when it named none, or `null` when it cannot be used.
 *
 * Capped at both ends, as the read surface caps it: one row more than asked for is read, and a
 * bound at the integer ceiling would wrap.
 */
private fun bound(raw: String?, standard: Int, allowed: IntRange): Int? =
    if (raw == null) standard else raw.toIntOrNull()?.takeIf { it in allowed }

/**
 * Why [arguments] names something [spec] does not take, or `null` where it names nothing of the kind.
 *
 * **Refused rather than ignored, on every read.** The entity route refuses one for the same
 * reason; the conversation and search routes ignore one, as a stray key in a query string is
 * ignored, and this is the one place a read is stricter than its route. A misspelt parameter
 * answered as the default read is a read the model did not ask for, and nothing in the result
 * would say so — and a model, unlike a client's author, has no other way to learn it.
 */
private fun unknown(arguments: Map<String, String>, spec: ToolSpec): String? {
    val takes = spec.parameters.map { it.name }
    return (arguments.keys - takes.toSet()).takeIf { it.isNotEmpty() }?.let { extra ->
        "${spec.name} takes ${takes.joinToString()} and was given ${extra.joinToString()} as well."
    }
}
