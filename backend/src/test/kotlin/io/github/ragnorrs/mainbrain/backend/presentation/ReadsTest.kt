package io.github.ragnorrs.mainbrain.backend.presentation

import io.github.ragnorrs.mainbrain.contract.ConversationRead
import io.github.ragnorrs.mainbrain.contract.Derivation
import io.github.ragnorrs.mainbrain.contract.EntityPage
import io.github.ragnorrs.mainbrain.contract.EntityView
import io.github.ragnorrs.mainbrain.contract.Failure
import io.github.ragnorrs.mainbrain.contract.MessageKey
import io.github.ragnorrs.mainbrain.contract.SearchResult
import io.github.ragnorrs.mainbrain.data.SecureCredentials
import io.github.ragnorrs.mainbrain.domain.Embedding
import io.github.ragnorrs.mainbrain.domain.EmbeddingKind
import io.github.ragnorrs.mainbrain.domain.EmbeddingProvider
import io.github.ragnorrs.mainbrain.domain.access.SignIn
import io.github.ragnorrs.mainbrain.domain.answer.Channel
import io.github.ragnorrs.mainbrain.domain.answer.Citation
import io.github.ragnorrs.mainbrain.domain.answer.Closed
import io.github.ragnorrs.mainbrain.domain.answer.Horizon
import io.github.ragnorrs.mainbrain.domain.answer.Lookup
import io.github.ragnorrs.mainbrain.domain.answer.Reach
import io.github.ragnorrs.mainbrain.domain.answer.Retrieval
import io.github.ragnorrs.mainbrain.domain.answer.Subject
import io.github.ragnorrs.mainbrain.domain.answer.TextShare
import io.github.ragnorrs.mainbrain.domain.answer.Turn
import io.github.ragnorrs.mainbrain.domain.answer.shape.freeform.Found
import io.github.ragnorrs.mainbrain.domain.answer.shape.freeform.corpusReads
import io.github.ragnorrs.mainbrain.domain.entity.Client
import io.github.ragnorrs.mainbrain.domain.entity.Cluster
import io.github.ragnorrs.mainbrain.domain.entity.Commitment
import io.github.ragnorrs.mainbrain.domain.entity.Contact
import io.github.ragnorrs.mainbrain.domain.entity.Directory
import io.github.ragnorrs.mainbrain.domain.entity.EntityId
import io.github.ragnorrs.mainbrain.domain.entity.Event
import io.github.ragnorrs.mainbrain.domain.entity.Evidence
import io.github.ragnorrs.mainbrain.domain.entity.Origin
import io.github.ragnorrs.mainbrain.domain.entity.Predicate
import io.github.ragnorrs.mainbrain.domain.entity.Statement
import io.github.ragnorrs.mainbrain.domain.entity.Validity
import io.github.ragnorrs.mainbrain.domain.index.Hit
import io.github.ragnorrs.mainbrain.domain.index.IndexEntry
import io.github.ragnorrs.mainbrain.domain.index.IndexRepository
import io.github.ragnorrs.mainbrain.domain.index.Span
import io.github.ragnorrs.mainbrain.domain.index.SpanId
import io.github.ragnorrs.mainbrain.domain.record.ContentKind
import io.github.ragnorrs.mainbrain.domain.record.Conversation
import io.github.ragnorrs.mainbrain.domain.record.ConversationKind
import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import io.github.ragnorrs.mainbrain.domain.record.Message
import io.github.ragnorrs.mainbrain.domain.record.RecordKind
import io.github.ragnorrs.mainbrain.domain.record.Source
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertIs
import io.github.ragnorrs.mainbrain.contract.ContentKind as WireKind

/**
 * The read-only surface a model client reaches, served in-process against fakes.
 *
 * What this asserts is the surface's own work: that nothing is read without the secret, that every
 * entity leaves with its derivation, its evidence and its window, that the window a statement held
 * over is not flattened, and that a malformed or unanswerable request is refused with a key. Which
 * rows the store returns is the store's, and is asserted against Postgres where the store is.
 */
class ReadsTest {

    // --- the secret ---------------------------------------------------------------------------

    @Test
    fun `every read route is refused without the secret, and nothing is read for it`(): Unit = testApplication {
        val corpus = Corpus()
        serving(corpus)

        val routes = listOf("$CONVERSATION?id=${conversationId(ROOM)}", "$SEARCH?q=anything") +
            listOf("commitments", "events", "statements", "contacts", "clients").map { "/entities/$it" }
        for (route in routes) {
            val response = jsonClient().get(route)
            assertEquals(HttpStatusCode.Unauthorized, response.status, route)
            assertEquals(MessageKey.REQUEST_UNAUTHORISED, response.body<Failure>().key, route)
        }
        assertEquals(0, corpus.reads, "A read was made on behalf of a request carrying no secret.")
    }

    // --- the corpus ---------------------------------------------------------------------------

    @Test
    fun `a conversation is read by its identifier, with who wrote each message`(): Unit = testApplication {
        serving(Corpus())

        val read = asked(CONVERSATION) { parameter("id", Citation.render(SpanId(RecordKind.CONVERSATION, ROOM))) }
            .body<ConversationRead>()

        assertEquals("A Room", read.name)
        assertEquals(
            listOf(said(1), said(2)).map { Citation.render(SpanId(RecordKind.MESSAGE, it)) },
            read.messages.map { it.id },
        )
        assertEquals(listOf("A Writer", "Another Writer"), read.messages.map { it.author })
        assertFalse(read.more)
    }

    @Test
    fun `a captionless attachment is read as what it carried, and the figure counts it`(): Unit = testApplication {
        serving(Corpus(photo = true))

        val read = asked(CONVERSATION) { parameter("id", Citation.render(SpanId(RecordKind.CONVERSATION, ROOM))) }
            .body<ConversationRead>()

        val photo = read.messages.single { it.id == Citation.render(SpanId(RecordKind.MESSAGE, said(3))) }
        assertEquals(null, photo.text)
        assertEquals(WireKind.PHOTO, photo.kind)
        assertEquals("A chart.", photo.depiction)
        assertEquals(listOf(3, 1, 1, 0), listOf(read.held, read.withoutText, read.attachments, read.unrecorded))
    }

    @Test
    fun `how many people a conversation holds is its source's number, absent where it gave none`(): Unit =
        testApplication {
            serving(Corpus())

            val room = asked(CONVERSATION) { parameter("id", conversationId(ROOM)) }.body<ConversationRead>()
            val quiet = asked(CONVERSATION) { parameter("id", conversationId(QUIET_ROOM)) }.body<ConversationRead>()

            assertEquals(5, room.people)
            assertNull(quiet.people)
        }

    @Test
    fun `a conversation longer than the page says there is more, and returns its tail`(): Unit = testApplication {
        serving(Corpus())

        val read = asked(CONVERSATION) {
            parameter("id", Citation.render(SpanId(RecordKind.CONVERSATION, ROOM)))
            parameter("limit", 1)
        }.body<ConversationRead>()

        assertEquals(listOf(Citation.render(SpanId(RecordKind.MESSAGE, said(2)))), read.messages.map { it.id })
        assertTrue(read.more)
    }

    @Test
    fun `a conversation the corpus holds nothing under is not found, which is not malformed`(): Unit = testApplication {
        serving(Corpus())

        val missing = asked(CONVERSATION) {
            parameter("id", Citation.render(SpanId(RecordKind.CONVERSATION, ExternalId(Source.TELEGRAM, "nowhere"))))
        }
        val malformed = asked(CONVERSATION) { parameter("id", Citation.render(SpanId(RecordKind.MESSAGE, said(1)))) }

        assertEquals(HttpStatusCode.NotFound, missing.status)
        assertEquals(MessageKey.RECORD_NOT_FOUND, missing.body<Failure>().key)
        assertEquals(HttpStatusCode.BadRequest, malformed.status)
        assertEquals(MessageKey.REQUEST_MALFORMED, malformed.body<Failure>().key)
    }

    // --- the entities -------------------------------------------------------------------------

    @Test
    fun `a commitment leaves with its evidence, how it was derived, and the window closure gives it`(): Unit =
        testApplication {
            serving(Corpus())

            val page = asked("/entities/commitments").body<EntityPage>()

            val commitments = page.items.filterIsInstance<EntityView.CommitmentView>()
            assertEquals(page.items.size, commitments.size, "A commitments page carried another kind.")
            val closed = commitments.single { it.id == CLOSED.value.toString() }
            assertEquals(Derivation.INFERRED, closed.derivation)
            assertEquals(listOf(Citation.render(SpanId(RecordKind.MESSAGE, said(1)))), closed.evidence.map { it.span })
            assertEquals("A Writer", closed.evidence.single().author)
            assertEquals(STATED.toString(), closed.validity.from)
            assertEquals(LATER.toString(), closed.validity.until)
            assertEquals(Citation.render(SpanId(RecordKind.MESSAGE, said(2))), closed.closedBy?.span)
            assertEquals("A Name", closed.statedBy?.name)
            assertEquals(Citation.render(SpanId(RecordKind.CONVERSATION, ROOM)), closed.conversation)

            val open = commitments.single { it.id == OPEN.value.toString() }
            assertNull(open.validity.until, "A commitment nothing recorded as closed was given an end.")
            assertNull(open.closedBy)
        }

    @Test
    fun `an inferred fact never leaves without its derivation on the wire`(): Unit = testApplication {
        // Asserted on the body as sent rather than on a decoded value. A field with a default is
        // omitted from the wire when it holds the default, and a decoder would fill it back in — so a
        // derivation left to a default would read as present here and be absent for any other client.
        serving(Corpus())

        for (kind in listOf("commitments", "events", "statements", "contacts", "clients")) {
            val items = Json.parseToJsonElement(asked("/entities/$kind").bodyAsText()).jsonObject["items"]!!.jsonArray
            assertTrue(items.isNotEmpty(), "No $kind came back to check.")
            for (item in items) {
                assertTrue("derivation" in (item as JsonObject), "A $kind left without its derivation: $item")
            }
        }
        val commitment = Json.parseToJsonElement(asked("/entities/commitments").bodyAsText())
            .jsonObject["items"]!!.jsonArray.first().jsonObject
        assertEquals("INFERRED", commitment["derivation"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a value that changed comes back as two windows, so what held then is answerable`(): Unit = testApplication {
        serving(Corpus())

        val statements = asked("/entities/statements").body<EntityPage>()
            .items.filterIsInstance<EntityView.StatementView>()

        val earlier = statements.single { it.value == "an earlier employer" }
        val later = statements.single { it.value == "a later employer" }
        assertEquals(STATED.toString(), earlier.validity.from)
        assertEquals(LATER.toString(), earlier.validity.until)
        assertEquals(LATER.toString(), later.validity.from)
        assertNull(later.validity.until)
        assertEquals(Derivation.LABELLED, earlier.derivation)
        assertEquals(Derivation.INFERRED, later.derivation)
        assertEquals("A Name", earlier.subject.name)
    }

    @Test
    fun `events are read ahead, past or undated, placed against now`(): Unit = testApplication {
        val corpus = Corpus()
        serving(corpus)

        val ahead = asked("/entities/events").body<EntityPage>()
        asked("/entities/events") {
            parameter("when", "past")
            parameter("days", 7)
        }
        val undated = asked("/entities/events") { parameter("when", "undated") }.body<EntityPage>()

        assertEquals(
            listOf(Horizon(NOW, NOW.plusSeconds(90L * DAY)), Horizon(NOW.minusSeconds(7L * DAY), NOW)),
            corpus.horizons,
        )
        val event = assertIs<EntityView.EventView>(ahead.items.single())
        assertEquals(Derivation.INFERRED, event.derivation)
        assertEquals(STATED.toString(), event.validity.from)
        assertEquals(LATER.toString(), event.occursAt)
        assertEquals(1, undated.items.size)
    }

    @Test
    fun `a human is listed once with every account, a name and what holds about them`(): Unit = testApplication {
        serving(Corpus())

        val contact = assertIs<EntityView.ContactView>(asked("/entities/contacts").body<EntityPage>().items.single())

        assertEquals(WRITER.value.toString(), contact.id)
        assertEquals("A Name", contact.name)
        assertEquals(Derivation.LABELLED, contact.derivation)
        assertEquals(
            listOf(PERSON, OTHER_ACCOUNT).map { Citation.render(SpanId(RecordKind.PERSON, it)) }.sorted(),
            contact.records,
        )
        assertEquals(setOf("an earlier employer", "a later employer"), contact.statements.map { it.value }.toSet())
    }

    @Test
    fun `a client carries the conversation it was read off`(): Unit = testApplication {
        serving(Corpus())

        val client = assertIs<EntityView.ClientView>(asked("/entities/clients").body<EntityPage>().items.single())

        assertEquals(Derivation.LABELLED, client.derivation)
        assertEquals(Citation.render(SpanId(RecordKind.CONVERSATION, ROOM)), client.conversation)
    }

    @Test
    fun `a page says whether the store held more than it returned`(): Unit = testApplication {
        serving(Corpus())

        val page = asked("/entities/commitments") { parameter("limit", 1) }.body<EntityPage>()

        assertEquals(1, page.items.size)
        assertTrue(page.more)
    }

    @Test
    fun `an unknown kind, window or bound is refused rather than defaulted`(): Unit = testApplication {
        serving(Corpus())

        for (response in listOf(
            asked("/entities/everything"),
            asked("/entities/events") { parameter("when", "soon") },
            asked("/entities/commitments") { parameter("limit", 0) },
            asked("/entities/commitments") { parameter("limit", Int.MAX_VALUE) },
        )) {
            assertEquals(HttpStatusCode.BadRequest, response.status)
            assertEquals(MessageKey.REQUEST_MALFORMED, response.body<Failure>().key)
        }
    }

    @Test
    fun `a parameter the kind does not take is refused, rather than answered as the default read`(): Unit =
        testApplication {
            val corpus = Corpus()
            serving(corpus)

            val refused = listOf(
                asked("/entities/events") { parameter("wehn", "past") },
                asked("/entities/commitments") { parameter("days", 7) },
                asked("/entities/events") {
                    parameter("when", "undated")
                    parameter("days", 7)
                },
                asked("/entities/commitments") { parameter("offset", -1) },
            )
            val undated = asked("/entities/events") { parameter("when", "undated") }

            for (response in refused) {
                assertEquals(HttpStatusCode.BadRequest, response.status)
                assertEquals(MessageKey.REQUEST_MALFORMED, response.body<Failure>().key)
            }
            assertEquals(HttpStatusCode.OK, undated.status)
            assertTrue(corpus.horizons.isEmpty(), "A refused event read reached the store.")
        }

    @Test
    fun `a page starts where the caller asks, so every row of a kind is reachable`(): Unit = testApplication {
        val corpus = Corpus()
        serving(corpus)

        asked("/entities/commitments") { parameter("offset", 500) }
        asked("/entities/contacts") { parameter("offset", 3) }
        asked("/entities/commitments")

        assertEquals(listOf(500, 3, 0), corpus.offsets)
    }

    @Test
    fun `a commitment closed by a message no later than its statement keeps the two fields agreeing`(): Unit =
        testApplication {
            serving(Corpus())

            val atOnce = asked("/entities/commitments").body<EntityPage>().items
                .filterIsInstance<EntityView.CommitmentView>().single { it.id == AT_ONCE.value.toString() }

            assertEquals(atOnce.closedBy?.sourceTime, atOnce.validity.until)
            assertEquals(STATED.toString(), atOnce.validity.until)
        }

    @Test
    fun `a conversation the corpus holds with nothing to show is found, and comes back empty`(): Unit =
        testApplication {
            serving(Corpus())

            val quiet = asked(CONVERSATION) { parameter("id", conversationId(QUIET_ROOM)) }

            assertEquals(HttpStatusCode.OK, quiet.status)
            val read = quiet.body<ConversationRead>()
            assertTrue(read.messages.isEmpty())
            assertEquals("A Quiet Room", read.name)
            assertFalse(read.more)
        }

    @Test
    fun `a contact's statements say when the store holds more than were returned`(): Unit = testApplication {
        serving(Corpus(statements = 25))

        val contact = assertIs<EntityView.ContactView>(asked("/entities/contacts").body<EntityPage>().items.single())

        assertEquals(20, contact.statements.size)
        assertTrue(contact.moreStatements)
    }

    @Test
    fun `a human whose head carries no name takes an account's that does`(): Unit = testApplication {
        serving(Corpus(humanNamed = false))

        val contact = assertIs<EntityView.ContactView>(asked("/entities/contacts").body<EntityPage>().items.single())

        assertEquals("An Account", contact.name)
    }

    // --- the index ----------------------------------------------------------------------------

    @Test
    fun `a search returns ranked spans with who wrote each and where`(): Unit = testApplication {
        serving(Corpus())

        val hit = asked(SEARCH) { parameter("q", "a question naming nobody") }.body<SearchResult>().hits.single()

        assertEquals(Citation.render(SpanId(RecordKind.MESSAGE, said(1))), hit.span)
        assertEquals("A Writer", hit.author)
        assertEquals(Citation.render(SpanId(RecordKind.CONVERSATION, ROOM)), hit.conversation)
    }

    @Test
    fun `a blank question is malformed, and a backend with no index says it cannot answer`(): Unit = testApplication {
        serving(Corpus(), lookup = false)

        val blank = asked(SEARCH) { parameter("q", "  ") }
        val unindexed = asked(SEARCH) { parameter("q", "anything") }

        assertEquals(HttpStatusCode.BadRequest, blank.status)
        assertEquals(HttpStatusCode.ServiceUnavailable, unindexed.status)
        assertEquals(MessageKey.CANNOT_ANSWER_RIGHT_NOW, unindexed.body<Failure>().key)
    }

    // --- the same reads, offered to the answer path's own model ------------------------------

    @Test
    fun `the reads a model is offered accept and refuse exactly what these routes do`(): Unit = testApplication {
        // One tool set and not two: what a client outside reaches the corpus by is what an answer
        // composed here may read on by, parameter for parameter and bound for bound. The two are
        // written apart — a route parses a query string and a read parses a call — so what holds
        // them together is this, asked of both with the same arguments.
        //
        // Over what either declares. An argument neither declares is the one place they part: the
        // conversation and search routes ignore one, as a query string's stray key is ignored,
        // where a read refuses it — a model that wrote an argument meant something by it, and
        // answered as though it had not it would never learn the read took none.
        val corpus = Corpus()
        serving(corpus)
        val offered = corpusReads(
            retrieval = corpus,
            directory = corpus,
            lookup = Lookup(corpus, corpus),
            conversation = corpus::conversation,
            clock = Clock.fixed(NOW, ZoneOffset.UTC),
            zone = ZoneOffset.UTC,
        ).associateBy { it.spec.name }
        val room = Citation.render(SpanId(RecordKind.CONVERSATION, ROOM))
        val asked = listOf(
            "read_conversation" to mapOf("id" to room),
            "read_conversation" to mapOf("id" to room, "limit" to "500"),
            "read_conversation" to mapOf("id" to room, "limit" to "501"),
            "read_conversation" to mapOf("id" to room, "limit" to "0"),
            "read_conversation" to mapOf("id" to "not an identifier"),
            "read_conversation" to mapOf("id" to Citation.render(SpanId(RecordKind.MESSAGE, said(1)))),
            "list_entities" to mapOf("kind" to "commitments"),
            "list_entities" to mapOf("kind" to "statements", "limit" to "500"),
            "list_entities" to mapOf("kind" to "contacts", "limit" to "501"),
            "list_entities" to mapOf("kind" to "clients", "offset" to "10000000"),
            "list_entities" to mapOf("kind" to "clients", "offset" to "10000001"),
            "list_entities" to mapOf("kind" to "events"),
            "list_entities" to mapOf("kind" to "events", "when" to "past", "days" to "3650"),
            "list_entities" to mapOf("kind" to "events", "when" to "past", "days" to "3651"),
            "list_entities" to mapOf("kind" to "events", "when" to "undated"),
            "list_entities" to mapOf("kind" to "events", "when" to "undated", "days" to "7"),
            "list_entities" to mapOf("kind" to "events", "when" to "soon"),
            "list_entities" to mapOf("kind" to "commitments", "when" to "past"),
            "list_entities" to mapOf("kind" to "commitments", "days" to "7"),
            "list_entities" to mapOf("kind" to "statements", "wehn" to "past"),
            "list_entities" to mapOf("kind" to "everything"),
            "search_index" to mapOf("q" to "a question naming nobody"),
            "search_index" to mapOf("q" to "a question", "limit" to "100"),
            "search_index" to mapOf("q" to "a question", "limit" to "101"),
            "search_index" to mapOf("q" to "  "),
        )

        for ((tool, arguments) in asked) {
            val route = when (tool) {
                "read_conversation" -> CONVERSATION
                "search_index" -> SEARCH
                else -> "/entities/${arguments.getValue("kind")}"
            }
            val response = asked(route) {
                arguments.filterKeys { it != "kind" }.forEach { (name, value) -> parameter(name, value) }
            }
            val refused = offered.getValue(tool).read(arguments) is Found.Refused

            assertTrue(response.status == HttpStatusCode.OK || response.status == HttpStatusCode.BadRequest) {
                "$tool $arguments came back ${response.status} from the route, which this case does not cover."
            }
            assertEquals(response.status == HttpStatusCode.BadRequest, refused) {
                "$tool $arguments: the route answered ${response.status} and the read " +
                    (if (refused) "refused it" else "made it") + ", so the two take different things."
            }
        }
    }

    @Test
    fun `the reads a model is offered take the parameters these routes read, and no others`() {
        // The names, which the case above cannot hold on its own: a parameter one side had and the
        // other lacked would simply never be asked of both.
        val takes = corpusReads(
            retrieval = Corpus(),
            directory = Corpus(),
            lookup = Lookup(Corpus(), Corpus()),
            conversation = { null },
            clock = Clock.fixed(NOW, ZoneOffset.UTC),
            zone = ZoneOffset.UTC,
        ).associate { read -> read.spec.name to read.spec.parameters.map { it.name }.toSet() }

        assertEquals(setOf("id", "limit"), takes["read_conversation"])
        // The kind is the route's last path segment, and a parameter here.
        assertEquals(setOf("kind", "limit", "offset", "when", "days"), takes["list_entities"])
        assertEquals(setOf("q", "limit"), takes["search_index"])
    }

    // --- the application under test -----------------------------------------------------------

    private fun ApplicationTestBuilder.serving(corpus: Corpus, lookup: Boolean = true) {
        application {
            api(
                secret = SECRET,
                runner = null,
                serving = { true },
                samplingFloor = 0.0,
                unresolved = { _, _ -> emptyList() },
                signIn = SignIn(InMemoryAccessStore(), SecureCredentials(), admitted = { false }),
            )
            reads(
                Reads(
                    retrieval = corpus,
                    directory = corpus,
                    lookup = if (lookup) Lookup(corpus, corpus) else null,
                    conversation = corpus::conversation,
                    people = corpus::peopleIn,
                    clock = Clock.fixed(NOW, ZoneOffset.UTC),
                ),
            )
        }
    }

    private fun ApplicationTestBuilder.jsonClient() = createClient {
        install(ContentNegotiation) { json() }
    }

    private suspend fun ApplicationTestBuilder.asked(
        route: String,
        configure: HttpRequestBuilder.() -> Unit = {},
    ): HttpResponse = jsonClient().get(route) {
        header(SECRET_HEADER, SECRET)
        configure()
    }

    /**
     * One small corpus behind every port the routes read: a room of two messages and a room holding
     * none, one human with two accounts, a commitment closed later, one closed at the instant it was
     * stated and one not closed, an event, a statement whose value changed, a client.
     *
     * [reads] counts every read, so the secret's case can assert none was made. [offsets] records
     * where each paged read was asked to start, and [statements] and [humanNamed] shape the two
     * cases that need a longer record or an unnamed head.
     */
    private class Corpus(
        private val statements: Int = 2,
        private val humanNamed: Boolean = true,
        private val photo: Boolean = false,
    ) : Retrieval, Directory, EmbeddingProvider, IndexRepository {
        var reads = 0
        val horizons = mutableListOf<Horizon>()
        val offsets = mutableListOf<Int>()

        private val messages = listOf(
            Message(externalId = said(1), sourceTime = STATED, author = PERSON, text = "a first line"),
            Message(externalId = said(2), sourceTime = LATER, author = OTHER_ACCOUNT, text = "a second line"),
        ) + listOfNotNull(
            Message(externalId = said(3), sourceTime = LATER, author = PERSON, kind = ContentKind.PHOTO)
                .copy(depiction = "A chart.")
                .takeIf { photo },
        )
        private val turns = mapOf(
            said(1) to Turn(conversation = ROOM, channel = Channel.Room("A Room"), author = "A Writer"),
            said(2) to Turn(conversation = ROOM, channel = Channel.Room("A Room"), author = "Another Writer"),
        )
        private val first = Evidence(SpanId(RecordKind.MESSAGE, said(1)), STATED)
        private val second = Evidence(SpanId(RecordKind.MESSAGE, said(2)), LATER)

        /** The records the corpus holds, which the route is handed as its existence read. */
        suspend fun conversation(id: ExternalId): Conversation? {
            reads++
            return when (id) {
                ROOM -> Conversation(externalId = ROOM, kind = ConversationKind.GROUP, name = "A Room")
                QUIET_ROOM ->
                    Conversation(externalId = QUIET_ROOM, kind = ConversationKind.GROUP, name = "A Quiet Room")
                else -> null
            }
        }

        suspend fun peopleIn(id: ExternalId): Int? {
            reads++
            return 5.takeIf { id == ROOM }
        }

        override suspend fun recentMessages(conversations: List<ExternalId>, perConversation: Int): List<Message> {
            reads++
            return if (ROOM in conversations) messages.takeLast(perConversation) else emptyList()
        }

        override suspend fun textShare(conversation: ExternalId): TextShare {
            reads++
            return TextShare.of(if (conversation == ROOM) messages else emptyList())
        }

        override suspend fun turnsOf(messages: List<ExternalId>, subject: List<EntityId>): Map<ExternalId, Turn> {
            reads++
            return turns.filterKeys { it in messages }
        }

        override suspend fun commitmentsOf(reach: Reach, limit: Int, offset: Int): List<Commitment> {
            reads++
            offsets += offset
            assertEquals(Reach.Everything, reach)
            return listOf(
                Commitment(CLOSED, "a thing promised and done", ROOM, setOf(first), hedged = false, statedBy = WRITER),
                Commitment(OPEN, "a thing promised", ROOM, setOf(second), hedged = true),
                Commitment(AT_ONCE, "a thing promised and done at once", ROOM, setOf(second), hedged = false),
            ).take(limit)
        }

        override suspend fun closuresOf(commitments: List<EntityId>): List<Closed> {
            reads++
            return listOfNotNull(
                Closed(CLOSED, messages[1]).takeIf { CLOSED in commitments },
                Closed(AT_ONCE, messages[0]).takeIf { AT_ONCE in commitments },
            )
        }

        override suspend fun eventsAhead(reach: Reach, horizon: Horizon, limit: Int, offset: Int): List<Event> {
            reads++
            horizons += horizon
            return listOf(
                Event(EntityId.mint(), "a meeting", ROOM, setOf(first), hedged = false, occursAt = LATER),
            )
        }

        override suspend fun eventsPast(reach: Reach, horizon: Horizon, limit: Int, offset: Int): List<Event> {
            reads++
            horizons += horizon
            return emptyList()
        }

        override suspend fun eventsUndated(reach: Reach, limit: Int, offset: Int): List<Event> {
            reads++
            return listOf(Event(EntityId.mint(), "a meeting at no stated time", ROOM, setOf(first), hedged = true))
        }

        override suspend fun statementsOf(reach: Reach, limit: Int, offset: Int): List<Statement> {
            reads++
            val employer = Predicate.of("works at")
            val earlier = Validity(STATED, LATER)
            val changed = listOf(
                Statement(WRITER, employer, "an earlier employer", earlier, Origin.LABELLED, setOf(first)),
                Statement(WRITER, employer, "a later employer", Validity(LATER), Origin.INFERRED, setOf(second)),
            )
            val more = List((statements - changed.size).coerceAtLeast(0)) {
                Statement(WRITER, Predicate.of("knows"), "a fact $it", Validity(STATED), Origin.INFERRED, setOf(first))
            }
            return (changed + more).take(limit)
        }

        override suspend fun namesOf(parties: List<EntityId>): Map<EntityId, String> {
            reads++
            return if (humanNamed) mapOf(WRITER to "A Name").filterKeys { it in parties } else emptyMap()
        }

        override suspend fun ownAmong(parties: List<EntityId>): Set<EntityId> = emptySet()

        override suspend fun humans(limit: Int, offset: Int): List<Cluster> {
            reads++
            offsets += offset
            val head = Contact(WRITER, PERSON, "A Name".takeIf { humanNamed })
            val other = Contact(EntityId.mint(), OTHER_ACCOUNT, "An Account")
            return listOf(Cluster(head = WRITER, members = listOf(head, other)))
        }

        override suspend fun clients(limit: Int, offset: Int): List<Client> {
            reads++
            return listOf(Client(EntityId.mint(), ROOM, "A Client"))
        }

        override suspend fun embed(kind: EmbeddingKind, texts: List<String>): List<Embedding> {
            reads++
            return texts.map { Embedding(dense = listOf(1f)) }
        }

        override suspend fun search(query: Embedding, limit: Int): List<Hit> {
            reads++
            return listOf(Hit(Span(SpanId(RecordKind.MESSAGE, said(1)), "a first line", STATED), score = 1.0))
        }

        override suspend fun version(): String = "a version"

        override suspend fun index(entries: List<IndexEntry>) = error("The read surface writes nothing.")

        override suspend fun neighbours(span: SpanId, before: Int, after: Int): List<Span> = emptyList()

        override suspend fun conversationsOf(subject: Subject, threads: Int) =
            error("Nothing here starts from a subject.")

        override suspend fun silentIn(subject: Subject, conversations: List<ExternalId>) =
            error("Nothing here starts from a subject.")
    }

    private companion object {
        const val SECRET = "the-secret-for-this-test"
        const val DAY = 86_400L

        val NOW: Instant = Instant.parse("2026-06-01T00:00:00Z")
        val STATED: Instant = Instant.parse("2026-01-01T00:00:00Z")
        val LATER: Instant = Instant.parse("2026-03-01T00:00:00Z")

        val ROOM = ExternalId(Source.TELEGRAM, "a-room")
        val QUIET_ROOM = ExternalId(Source.TELEGRAM, "a-quiet-room")
        val PERSON = ExternalId(Source.TELEGRAM, "a-person")
        val OTHER_ACCOUNT = ExternalId(Source.TELEGRAM, "another-account")

        val WRITER = EntityId.mint()
        val CLOSED = EntityId.mint()
        val OPEN = EntityId.mint()
        val AT_ONCE = EntityId.mint()

        fun said(n: Int) = ExternalId(Source.TELEGRAM, "a-room-message-$n")

        fun conversationId(id: ExternalId) = Citation.render(SpanId(RecordKind.CONVERSATION, id))
    }
}
