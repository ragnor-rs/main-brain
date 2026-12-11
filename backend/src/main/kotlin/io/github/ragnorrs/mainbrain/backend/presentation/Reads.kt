package io.github.ragnorrs.mainbrain.backend.presentation

import io.github.ragnorrs.mainbrain.contract.ConversationRead
import io.github.ragnorrs.mainbrain.contract.EntityPage
import io.github.ragnorrs.mainbrain.contract.EntityView
import io.github.ragnorrs.mainbrain.contract.Failure
import io.github.ragnorrs.mainbrain.contract.MessageKey
import io.github.ragnorrs.mainbrain.contract.MessageView
import io.github.ragnorrs.mainbrain.contract.SearchHit
import io.github.ragnorrs.mainbrain.contract.SearchResult
import io.github.ragnorrs.mainbrain.domain.answer.Channel
import io.github.ragnorrs.mainbrain.domain.answer.Citation
import io.github.ragnorrs.mainbrain.domain.answer.Horizon
import io.github.ragnorrs.mainbrain.domain.answer.Lookup
import io.github.ragnorrs.mainbrain.domain.answer.Reach
import io.github.ragnorrs.mainbrain.domain.answer.Retrieval
import io.github.ragnorrs.mainbrain.domain.entity.Directory
import io.github.ragnorrs.mainbrain.domain.entity.Event
import io.github.ragnorrs.mainbrain.domain.index.SpanId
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
 * [clock] places the event windows. A parameter so the suite can stand at a fixed instant.
 */
internal class Reads(
    val retrieval: Retrieval,
    val directory: Directory,
    val lookup: Lookup?,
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
 */
private suspend fun RoutingContext.readConversation(reads: Reads) {
    val named = call.request.queryParameters["id"]
        ?.let { Citation.parse(it) }
        ?.takeIf { it.kind == RecordKind.CONVERSATION }
    val limit = pageAsked(call.request.queryParameters["limit"], CONVERSATION_PAGE, CONVERSATION_PAGE_MAX)
    if (named == null || limit == null) {
        return call.respond(HttpStatusCode.BadRequest, Failure(MessageKey.REQUEST_MALFORMED))
    }
    val read = reads.retrieval.recentMessages(listOf(named.record), limit + 1)
    if (read.isEmpty()) {
        return call.respond(HttpStatusCode.NotFound, Failure(MessageKey.RECORD_NOT_FOUND))
    }
    val page = read.takeLast(limit)
    val turns = reads.retrieval.turnsOf(page.map { it.externalId })
    val room = turns.values.firstNotNullOfOrNull { it.channel as? Channel.Room }
    log.info("Read {} message(s) of a conversation.", page.size)
    call.respond(
        ConversationRead(
            id = Citation.render(named),
            name = room?.name,
            messages = page.map { message ->
                MessageView(
                    id = Citation.render(SpanId(RecordKind.MESSAGE, message.externalId)),
                    sourceTime = message.sourceTime.toString(),
                    author = turns[message.externalId]?.author,
                    text = message.text,
                )
            },
            more = read.size > limit,
        ),
    )
}

/**
 * One kind of entity across the whole corpus.
 *
 * The kind is the path's last segment. Events also take `when` — `ahead`, `past` or `undated`, the
 * three reads the answer path makes — and `days`, the reach of a dated window from now; the other
 * kinds take neither. Anything this does not recognise is malformed rather than defaulted, so a
 * misspelt parameter is not answered as a read the caller did not ask for.
 */
private suspend fun RoutingContext.readEntities(reads: Reads) {
    val limit = pageAsked(call.request.queryParameters["limit"], ENTITY_PAGE, ENTITY_PAGE_MAX)
    val views = EntityViews(reads.retrieval)
    val page: EntityPage? = when (limit) {
        null -> null
        else -> when (call.parameters["kind"]) {
            "commitments" -> views.commitments(reads.retrieval.commitmentsOf(Reach.Everything, limit + 1), limit)
            "events" -> events(reads, limit)?.let { views.events(it, limit) }
            "statements" -> views.statements(reads.retrieval.statementsOf(Reach.Everything, limit + 1), limit)
            "contacts" -> views.humans(reads.directory.humans(limit + 1), limit)
            "clients" -> views.clients(reads.directory.clients(limit + 1), limit)
            else -> null
        }
    }
    if (page == null) {
        return call.respond(HttpStatusCode.BadRequest, Failure(MessageKey.REQUEST_MALFORMED))
    }
    log.info("Read {} {} entit(ies).", page.items.size, call.parameters["kind"])
    call.respond(page)
}

/** The events `when` and `days` ask for, one more than [limit], or `null` when either is refused. */
private suspend fun RoutingContext.events(reads: Reads, limit: Int): List<Event>? {
    val days = pageAsked(call.request.queryParameters["days"], EVENT_DAYS, EVENT_DAYS_MAX) ?: return null
    val now = reads.clock.instant()
    val reach = Duration.ofDays(days.toLong())
    return when (call.request.queryParameters["when"] ?: AHEAD) {
        AHEAD -> reads.retrieval.eventsAhead(Reach.Everything, Horizon(now, now + reach), limit + 1)
        PAST -> reads.retrieval.eventsPast(Reach.Everything, Horizon(now - reach, now), limit + 1)
        UNDATED -> reads.retrieval.eventsUndated(Reach.Everything, limit + 1)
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
