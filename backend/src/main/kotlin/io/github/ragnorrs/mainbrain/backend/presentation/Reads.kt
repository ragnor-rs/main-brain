package io.github.ragnorrs.mainbrain.backend.presentation

import io.github.ragnorrs.mainbrain.contract.ContentKind
import io.github.ragnorrs.mainbrain.contract.ConversationRead
import io.github.ragnorrs.mainbrain.contract.EntityPage
import io.github.ragnorrs.mainbrain.contract.EntityView
import io.github.ragnorrs.mainbrain.contract.Failure
import io.github.ragnorrs.mainbrain.contract.MessageKey
import io.github.ragnorrs.mainbrain.contract.MessageView
import io.github.ragnorrs.mainbrain.contract.SearchHit
import io.github.ragnorrs.mainbrain.contract.SearchResult
import io.github.ragnorrs.mainbrain.domain.answer.Citation
import io.github.ragnorrs.mainbrain.domain.answer.Horizon
import io.github.ragnorrs.mainbrain.domain.answer.Lookup
import io.github.ragnorrs.mainbrain.domain.answer.Reach
import io.github.ragnorrs.mainbrain.domain.answer.Retrieval
import io.github.ragnorrs.mainbrain.domain.entity.Directory
import io.github.ragnorrs.mainbrain.domain.entity.Event
import io.github.ragnorrs.mainbrain.domain.index.SpanId
import io.github.ragnorrs.mainbrain.domain.record.Conversation
import io.github.ragnorrs.mainbrain.domain.record.ConversationKind
import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import io.github.ragnorrs.mainbrain.domain.record.RecordKind
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.response.respond
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import io.github.ragnorrs.mainbrain.domain.record.ContentKind as DomainKind

/** A conversation by its identifier: `?id=` and an optional `limit`. */
internal const val CONVERSATION = "/corpus/conversation"

/** One kind of entity, named in the path, with nobody named in the request. */
internal const val ENTITIES = "/entities/{kind}"

/** The index, ranked against `?q=`. */
internal const val SEARCH = "/index/search"

/**
 * What the read routes are given: the answer path's own reads, and nothing that writes.
 *
 * **The same [Retrieval] and [Lookup] the bot's answers are composed from**, so a fact read here and
 * one an answer cites are read by the same statement — what one surface sees the other sees. The
 * [directory] is the one read added for these routes, because nothing on the answer path starts
 * from nobody.
 *
 * [lookup] is nullable for the reason the runner is: a deployment with no embeddings sidecar cannot
 * rank, and says so as *cannot answer right now* rather than by having no route.
 *
 * [conversation] is the record a conversation identifier names, or `null` where the corpus holds
 * none — a function rather than the record port, which also writes. It is what tells a conversation
 * nobody holds from one holding no message this surface may show. [people] is how many are in one,
 * or `null` where its source has not said, and is a function for the same reason.
 *
 * [clock] places the event windows. A parameter so the suite can stand at a fixed instant.
 */
internal class Reads(
    val retrieval: Retrieval,
    val directory: Directory,
    val lookup: Lookup?,
    val conversation: suspend (ExternalId) -> Conversation?,
    val people: suspend (ExternalId) -> Int?,
    val clock: Clock = Clock.systemUTC(),
)

private val log = LoggerFactory.getLogger("io.github.ragnorrs.mainbrain.backend.presentation.Reads")

/**
 * The read-only surface a model client reaches through: the corpus, the entities and the index.
 *
 * **Installed beside [api] and behind the same secret.** The guard is on the application's
 * pipeline rather than on a route, so a route added here is refused without the header exactly as
 * the answer is — and the error contract is the same keyed body, because [api] installed it.
 *
 * Every route is a `GET`. Nothing here writes to the store or sends anything anywhere.
 */
internal fun Application.reads(reads: Reads) {
    routing {
        get(CONVERSATION) { readConversation(reads) }
        get(ENTITIES) { readEntities(reads) }
        get(SEARCH) { search(reads) }
    }
}

/**
 * The tail of one conversation, its messages oldest first.
 *
 * The identifier is a span identifier naming a conversation, which is how every other route here
 * writes one; a string that is not one, or names another kind of record, is malformed. One more
 * message than asked for is read so the reply can say whether there was anything before the page.
 *
 * **Not found means the corpus holds no such conversation**, read off the record rather than off the
 * messages: a conversation whose messages were all withdrawn, or that has none, is held, and comes
 * back with no messages. [name] is the one somebody chose, so a direct exchange carries none.
 */
private suspend fun RoutingContext.readConversation(reads: Reads) {
    val named = call.request.queryParameters["id"]
        ?.let { Citation.parse(it) }
        ?.takeIf { it.kind == RecordKind.CONVERSATION }
    val limit = pageAsked(call.request.queryParameters["limit"], CONVERSATION_PAGE, CONVERSATION_PAGE_MAX)
    if (named == null || limit == null) {
        return call.respond(HttpStatusCode.BadRequest, Failure(MessageKey.REQUEST_MALFORMED))
    }
    val held = reads.conversation(named.record)
        ?: return call.respond(HttpStatusCode.NotFound, Failure(MessageKey.RECORD_NOT_FOUND))
    val read = reads.retrieval.recentMessages(listOf(named.record), limit + 1)
    val page = read.takeLast(limit)
    val turns = if (page.isEmpty()) emptyMap() else reads.retrieval.turnsOf(page.map { it.externalId })
    val share = reads.retrieval.textShare(named.record)
    log.info("Read {} message(s) of a conversation.", page.size)
    call.respond(
        ConversationRead(
            id = Citation.render(named),
            name = held.name.takeIf { held.kind != ConversationKind.DIRECT },
            messages = page.map { message ->
                MessageView(
                    id = Citation.render(SpanId(RecordKind.MESSAGE, message.externalId)),
                    sourceTime = message.sourceTime.toString(),
                    author = turns[message.externalId]?.author,
                    text = message.text,
                    kind = message.kind?.let(::wireKind),
                )
            },
            more = read.size > limit,
            held = share.messages,
            withoutText = share.withoutText,
            attachments = share.attachments,
            unrecorded = share.unrecorded,
            people = reads.people(named.record),
        ),
    )
}

/** What a message carried, on the wire: declared again there, so mapped case by case and never by name. */
private fun wireKind(kind: DomainKind): ContentKind = when (kind) {
    DomainKind.TEXT -> ContentKind.TEXT
    DomainKind.PHOTO -> ContentKind.PHOTO
    DomainKind.VIDEO -> ContentKind.VIDEO
    DomainKind.ANIMATION -> ContentKind.ANIMATION
    DomainKind.AUDIO -> ContentKind.AUDIO
    DomainKind.VOICE_NOTE -> ContentKind.VOICE_NOTE
    DomainKind.VIDEO_NOTE -> ContentKind.VIDEO_NOTE
    DomainKind.DOCUMENT -> ContentKind.DOCUMENT
    DomainKind.STICKER -> ContentKind.STICKER
    DomainKind.LOCATION -> ContentKind.LOCATION
    DomainKind.CONTACT -> ContentKind.CONTACT
    DomainKind.POLL -> ContentKind.POLL
}

/**
 * One kind of entity across the whole corpus, a page at a time.
 *
 * The kind is the path's last segment. Every kind takes `limit` and `offset`, which walk the whole
 * of it: the order is total in the store, so consecutive pages neither repeat nor skip a row.
 * Events also take `when` — `ahead`, `past` or `undated`, the three reads the answer path makes —
 * and a dated window takes `days`, its reach from now.
 *
 * **A parameter this kind does not take is malformed, and so is a value it cannot use**, rather than
 * either being ignored: a misspelt name answered as the default read is a read the caller did not
 * ask for, and nothing in the reply would say so.
 */
private suspend fun RoutingContext.readEntities(reads: Reads) {
    val kind = call.parameters["kind"]
    val query = call.request.queryParameters
    val limit = pageAsked(query["limit"], ENTITY_PAGE, ENTITY_PAGE_MAX)
    val offset = offsetAsked(query["offset"])
    val takes = if (kind == EVENTS) EVENT_PARAMETERS else PAGE_PARAMETERS
    val views = EntityViews(reads.retrieval)
    val page: EntityPage? = if (limit == null || offset == null || !takes.containsAll(query.names())) {
        null
    } else {
        val wanted = limit + 1
        when (kind) {
            "commitments" -> views.commitments(reads.retrieval.commitmentsOf(Reach.Everything, wanted, offset), limit)
            EVENTS -> events(reads, wanted, offset)?.let { views.events(it, limit) }
            "statements" -> views.statements(reads.retrieval.statementsOf(Reach.Everything, wanted, offset), limit)
            "contacts" -> views.humans(reads.directory.humans(wanted, offset), limit)
            "clients" -> views.clients(reads.directory.clients(wanted, offset), limit)
            else -> null
        }
    }
    if (page == null) {
        return call.respond(HttpStatusCode.BadRequest, Failure(MessageKey.REQUEST_MALFORMED))
    }
    log.info("Read {} {} entit(ies).", page.items.size, call.parameters["kind"])
    call.respond(page)
}

/**
 * The events `when` and `days` ask for, [wanted] of them after [offset], or `null` when refused.
 *
 * `days` is a dated window's reach, so it is refused on the undated read rather than ignored there.
 */
private suspend fun RoutingContext.events(reads: Reads, wanted: Int, offset: Int): List<Event>? {
    val query = call.request.queryParameters
    val asked = query["when"] ?: AHEAD
    val days = pageAsked(query["days"], EVENT_DAYS, EVENT_DAYS_MAX)
    val now = reads.clock.instant()
    val reach = days?.let { Duration.ofDays(it.toLong()) }
    return when {
        asked == UNDATED && query["days"] == null -> reads.retrieval.eventsUndated(Reach.Everything, wanted, offset)
        reach == null -> null
        asked == AHEAD -> reads.retrieval.eventsAhead(Reach.Everything, Horizon(now, now + reach), wanted, offset)
        asked == PAST -> reads.retrieval.eventsPast(Reach.Everything, Horizon(now - reach, now), wanted, offset)
        else -> null
    }
}

/**
 * The spans the index ranks highest for `q`, with who wrote each and where.
 *
 * The ranked read the free-form answer makes, and nothing composed over it. A blank question is
 * malformed rather than an empty result: there is no vector for one, and an empty list would read
 * as a corpus that holds nothing relevant.
 */
private suspend fun RoutingContext.search(reads: Reads) {
    val question = call.request.queryParameters["q"]?.takeIf { it.isNotBlank() }
    val limit = pageAsked(call.request.queryParameters["limit"], SEARCH_PAGE, SEARCH_PAGE_MAX)
    val lookup = reads.lookup
    when {
        question == null || limit == null ->
            call.respond(HttpStatusCode.BadRequest, Failure(MessageKey.REQUEST_MALFORMED))

        lookup == null -> call.respond(HttpStatusCode.ServiceUnavailable, Failure(MessageKey.CANNOT_ANSWER_RIGHT_NOW))

        else -> {
            val spans = lookup.of(question, limit)
            val turns = reads.retrieval.turnsOf(spans.filter { it.id.kind == RecordKind.MESSAGE }.map { it.id.record })
            log.info("Searched the index: {} hit(s).", spans.size)
            call.respond(
                SearchResult(
                    spans.map { span ->
                        val turn = turns[span.id.record].takeIf { span.id.kind == RecordKind.MESSAGE }
                        SearchHit(
                            span = Citation.render(span.id),
                            text = span.text,
                            sourceTime = span.sourceTime.toString(),
                            author = turn?.author,
                            conversation = turn?.conversation?.let {
                                Citation.render(SpanId(RecordKind.CONVERSATION, it))
                            },
                        )
                    },
                ),
            )
        }
    }
}

/**
 * A bound a caller asked for, [standard] when they named none, or `null` when it is refused.
 *
 * Capped at both ends, for the reason the advisory read's page is: one row more than asked for is
 * read, and a bound at the integer ceiling would wrap.
 */
private fun pageAsked(raw: String?, standard: Int, max: Int): Int? =
    if (raw == null) standard else raw.toIntOrNull()?.takeIf { it in 1..max }

/** Where a page starts, `0` when the caller named nowhere, or `null` when it is refused. */
private fun offsetAsked(raw: String?): Int? =
    if (raw == null) 0 else raw.toIntOrNull()?.takeIf { it in 0..OFFSET_MAX }

/** Messages of one conversation per read, when the caller names no bound. */
private const val CONVERSATION_PAGE = 50
private const val CONVERSATION_PAGE_MAX = 500

/** Entities per read, when the caller names no bound. */
private const val ENTITY_PAGE = 50
private const val ENTITY_PAGE_MAX = 500

/** How far a dated event window reaches from now, in days, when the caller names no reach. */
private const val EVENT_DAYS = 90
private const val EVENT_DAYS_MAX = 3_650

/** Spans per search, when the caller names no bound. */
private const val SEARCH_PAGE = 10
private const val SEARCH_PAGE_MAX = 100

/**
 * The furthest a page may start.
 *
 * Far past any corpus this build holds, and low enough that the one more row read past a page can
 * never wrap: the store adds nothing to it, but the bound keeps the request's arithmetic honest.
 */
private const val OFFSET_MAX = 10_000_000

private const val EVENTS = "events"

/** What every entity kind takes. */
private val PAGE_PARAMETERS = setOf("limit", "offset")

/** What events take beside a page. */
private val EVENT_PARAMETERS = PAGE_PARAMETERS + setOf("when", "days")

private const val AHEAD = "ahead"
private const val PAST = "past"
private const val UNDATED = "undated"

/**
 * The page and whether it was cut, from a read of one more than [limit].
 *
 * Shared by every entity kind, so *more* means the same thing on each.
 */
internal inline fun <T> List<T>.paged(limit: Int, view: (List<T>) -> List<EntityView>): EntityPage =
    EntityPage(items = view(take(limit)), more = size > limit)
