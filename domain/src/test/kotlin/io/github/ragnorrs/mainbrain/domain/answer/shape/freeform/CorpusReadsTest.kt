package io.github.ragnorrs.mainbrain.domain.answer.shape.freeform

import io.github.ragnorrs.mainbrain.domain.ToolParameter
import io.github.ragnorrs.mainbrain.domain.answer.FakeEmbeddings
import io.github.ragnorrs.mainbrain.domain.answer.FakeIndex
import io.github.ragnorrs.mainbrain.domain.answer.FakeRetrieval
import io.github.ragnorrs.mainbrain.domain.answer.Lookup
import io.github.ragnorrs.mainbrain.domain.answer.Reach
import io.github.ragnorrs.mainbrain.domain.entity.Client
import io.github.ragnorrs.mainbrain.domain.entity.Cluster
import io.github.ragnorrs.mainbrain.domain.entity.Contact
import io.github.ragnorrs.mainbrain.domain.entity.Directory
import io.github.ragnorrs.mainbrain.domain.entity.EntityId
import io.github.ragnorrs.mainbrain.domain.index.Span
import io.github.ragnorrs.mainbrain.domain.record.ContentKind
import io.github.ragnorrs.mainbrain.domain.record.Conversation
import io.github.ragnorrs.mainbrain.domain.record.ConversationKind
import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import io.github.ragnorrs.mainbrain.domain.record.RecordKind
import kotlinx.coroutines.runBlocking
import java.time.Clock
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The three reads the fallback's model may ask for.
 *
 * What is held here is each read's surface — what it takes, what it refuses and what it bounds —
 * and that what comes back is material a claim can be checked against: under the span that states
 * it, rendered as the other shapes' material is, with the conversation that lets one read lead to
 * the next.
 */
class CorpusReadsTest {

    @Test
    fun `the tool set is the three reads a client reaches the corpus by`() {
        assertEquals(
            listOf("read_conversation", "list_entities", "search_index"),
            reads().map { it.spec.name },
        )
    }

    @Test
    fun `each read declares what it takes, the required one marked`() {
        val takes = reads().associate { read ->
            read.spec.name to read.spec.parameters.map { it.name to it.required }
        }

        assertEquals(listOf("id" to true, "limit" to false), takes["read_conversation"])
        assertEquals(
            listOf("kind" to true, "limit" to false, "offset" to false, "when" to false, "days" to false),
            takes["list_entities"],
        )
        assertEquals(listOf("q" to true, "limit" to false), takes["search_index"])
    }

    @Test
    fun `the entity kinds and the event windows are closed sets the model is shown`() {
        val entities = reads().single { it.spec.name == "list_entities" }.spec.parameters.associateBy { it.name }

        assertEquals(
            listOf("commitments", "events", "statements", "contacts", "clients"),
            entities.getValue("kind").oneOf,
        )
        assertEquals(listOf("ahead", "past", "undated"), entities.getValue("when").oneOf)
        assertEquals(ToolParameter.Kind.INTEGER, entities.getValue("limit").kind)
    }

    // --- one conversation -----------------------------------------------------------------

    @Test
    fun `a conversation is read as its latest messages, each naming its author and its thread`(): Unit =
        runBlocking {
            val retrieval = FakeRetrieval(
                messages = listOf(
                    FakeRetrieval.message("1", "shall we say eight"),
                    FakeRetrieval.message("2", "agreed"),
                ),
                turns = mapOf(FakeRetrieval.record("2") to FakeRetrieval.turn("One Person")),
            )

            val held = held(read("read_conversation", retrieval).read(mapOf("id" to THREAD)))

            assertEquals(listOf("shall we say eight", "Sent by One Person: agreed"), held.pieces.map { it.span.text })
            assertTrue(held.pieces.all { it.thread == FakeRetrieval.CONVERSATION })
            assertTrue(held.pieces.all { it.span.id.kind == RecordKind.MESSAGE })
            assertEquals("These are all the messages the conversation holds.", held.trail)
        }

    @Test
    fun `what a picture shows is a block of its own, apart from its caption`(): Unit = runBlocking {
        val shown = "A chart of three bars."
        val retrieval = FakeRetrieval(
            messages = listOf(
                FakeRetrieval.message("1", "the plan").copy(kind = ContentKind.PHOTO, depiction = shown),
                FakeRetrieval.message("2", "")
                    .copy(text = null, kind = ContentKind.PHOTO, depiction = "A signed page."),
            ),
        )

        val held = held(read("read_conversation", retrieval).read(mapOf("id" to THREAD)))

        val read = "a photo. What it shows, as a model described it and not in the sender's words: "
        assertEquals(
            listOf(
                0 to "the plan",
                1 to "$read$shown",
                0 to "Sent a photo, with no caption; what it shows is in a block of its own.",
                1 to "${read}A signed page.",
            ),
            held.pieces.map { it.span.id.ordinal to it.span.text },
        )
    }

    @Test
    fun `a captionless attachment is a turn naming what was sent, and the lead states the figure`(): Unit =
        runBlocking {
            // A stretch conducted in pictures otherwise reads as silence, and an answer over it says
            // nothing was exchanged. A captioned attachment is its caption exactly, as the index reaches
            // it, so one span never carries two texts; a message recording neither text nor kind is
            // not offered, and the lead says so and counts it as unrecorded rather than empty.
            val retrieval = FakeRetrieval(
                messages = listOf(
                    FakeRetrieval.message("1", "words"),
                    FakeRetrieval.message("2", "").copy(text = null, kind = ContentKind.PHOTO),
                    FakeRetrieval.message("3", "the plan").copy(kind = ContentKind.DOCUMENT),
                    FakeRetrieval.message("4", "").copy(text = null),
                ),
            )

            val held = held(read("read_conversation", retrieval).read(mapOf("id" to THREAD)))

            assertEquals(
                listOf(
                    "words",
                    "Sent a photo, with no caption; its content is not in the record.",
                    "the plan",
                ),
                held.pieces.map { it.span.text },
            )
            assertTrue(held.lead.contains("1 of them record neither text nor what they carried"), held.lead)
            assertTrue(
                held.lead.contains(
                    "Of the 4 message(s) it holds, 2 carry no text: 1 an attachment, whose content is in the " +
                        "record only where a block describes it, and 1 recording nothing of what they carried",
                ),
                held.lead,
            )
        }

    @Test
    fun `a page that was cut says the conversation holds more`(): Unit = runBlocking {
        // A conversation is unbounded and a page is not; told nothing, a model reads the page as
        // the whole thread and reports what it did not see as absent.
        val retrieval = FakeRetrieval(messages = (1..3).map { FakeRetrieval.message("$it", "turn $it") })

        val held = held(read("read_conversation", retrieval).read(mapOf("id" to THREAD, "limit" to "2")))

        assertEquals(listOf("turn 2", "turn 3"), held.pieces.map { it.span.text })
        assertTrue(requireNotNull(held.trail).contains("holds earlier messages"), held.trail)
    }

    @Test
    fun `a conversation the corpus does not hold is refused, not returned empty`(): Unit = runBlocking {
        val refused = read("read_conversation", conversation = { null }).read(mapOf("id" to THREAD))

        assertTrue(assertIs<Found.Refused>(refused).why.contains("holds no conversation"))
    }

    @Test
    fun `an identifier that is not a conversation's is refused`(): Unit = runBlocking {
        val read = read("read_conversation")

        assertIs<Found.Refused>(read.read(mapOf("id" to "MESSAGE/TELEGRAM/-100777:5#0")))
        assertIs<Found.Refused>(read.read(mapOf("id" to "the wheat thread")))
        assertIs<Found.Refused>(read.read(emptyMap()))
    }

    // --- entities --------------------------------------------------------------------------

    @Test
    fun `a commitment comes back as the material it rests on, marked as inferred`(): Unit = runBlocking {
        // The count a model reports has to be a count of things it can cite, so a finding is
        // offered under the span that states it and not as a row.
        val promise = FakeRetrieval.commitment("send the revised contract", evidencedBy = "5")
        val retrieval = FakeRetrieval(commitments = listOf(promise))

        val held = held(read("list_entities", retrieval).read(mapOf("kind" to "commitments")))

        val piece = held.pieces.single()
        assertEquals(FakeRetrieval.evidence("5").span, piece.span.id)
        assertTrue(piece.span.text.startsWith("Inferred commitment"), piece.span.text)
        assertTrue(piece.span.text.endsWith(": send the revised contract"), piece.span.text)
        assertEquals(FakeRetrieval.CONVERSATION, piece.thread)
        assertEquals(Reach.Everything, retrieval.asked.filterIsInstance<FakeRetrieval.Ask.Commitments>().single().reach)
    }

    @Test
    fun `a discharged commitment is offered with the turn recorded as closing it`(): Unit = runBlocking {
        // Its own text says that turn is in the material, so offered without it the model is sent
        // to cite something it was never shown.
        val promise = FakeRetrieval.commitment("send the revised contract", evidencedBy = "5")
        val retrieval = FakeRetrieval(
            commitments = listOf(promise),
            closures = mapOf(promise.id to FakeRetrieval.message("9", "sent it over this morning")),
        )

        val held = held(read("list_entities", retrieval).read(mapOf("kind" to "commitments")))

        assertEquals(2, held.pieces.size)
        assertTrue(held.pieces.first().span.text.contains("which is in this material"), held.pieces.first().span.text)
        assertEquals(FakeRetrieval.evidence("9").span, held.pieces.last().span.id)
    }

    @Test
    fun `a page of entities that was cut says so and names where the next begins`(): Unit = runBlocking {
        val promises = (1..3).map { FakeRetrieval.commitment("promise $it", evidencedBy = "$it") }
        val retrieval = FakeRetrieval(commitments = promises)

        val held = held(
            read("list_entities", retrieval).read(mapOf("kind" to "commitments", "limit" to "2", "offset" to "4")),
        )

        assertEquals(2, held.pieces.size)
        assertTrue(requireNotNull(held.trail).contains("offset 6"), held.trail)
        assertTrue(requireNotNull(held.trail).contains("a part and not the whole"), held.trail)
        // One more than asked for is read, which is the only way to say whether the page was cut.
        assertEquals(3, retrieval.asked.filterIsInstance<FakeRetrieval.Ask.Commitments>().single().limit)
    }

    @Test
    fun `a page that reached the end says nothing further is held`(): Unit = runBlocking {
        val retrieval = FakeRetrieval(commitments = listOf(FakeRetrieval.commitment("one", evidencedBy = "1")))

        val held = held(read("list_entities", retrieval).read(mapOf("kind" to "commitments")))

        assertEquals("Nothing further is held after these.", held.trail)
    }

    @Test
    fun `events are read ahead by default, and past or undated when asked`(): Unit = runBlocking {
        val retrieval = FakeRetrieval(
            ahead = listOf(FakeRetrieval.event("the audit", evidencedBy = "1")),
            past = listOf(FakeRetrieval.event("the kickoff", evidencedBy = "2")),
            undated = listOf(FakeRetrieval.event("a visit, no date given", evidencedBy = "3", occursAt = null)),
        )
        val read = read("list_entities", retrieval)

        fun claims(found: Found) = held(found).pieces.map { it.span.text.substringAfterLast(": ") }

        assertEquals(listOf("the audit"), claims(read.read(mapOf("kind" to "events"))))
        val past = read.read(mapOf("kind" to "events", "when" to "past", "days" to "30"))
        val undated = read.read(mapOf("kind" to "events", "when" to "undated"))
        assertEquals(listOf("the kickoff"), claims(past))
        assertEquals(listOf("a visit, no date given"), claims(undated))
    }

    @Test
    fun `a reach in days is refused on the undated read rather than ignored`(): Unit = runBlocking {
        val refused = read("list_entities").read(mapOf("kind" to "events", "when" to "undated", "days" to "30"))

        assertIs<Found.Refused>(refused)
    }

    @Test
    fun `an event window asked of another kind is refused, as a parameter nothing declares is`(): Unit =
        runBlocking {
            // A misspelt or misplaced parameter answered as the default read is a read the model did
            // not ask for, and nothing in the result would say so.
            val read = read("list_entities")

            assertIs<Found.Refused>(read.read(mapOf("kind" to "commitments", "when" to "past")))
            assertIs<Found.Refused>(read.read(mapOf("kind" to "commitments", "page" to "2")))
            assertIs<Found.Refused>(read.read(mapOf("kind" to "promises")))
            assertIs<Found.Refused>(read.read(mapOf("kind" to "commitments", "limit" to "0")))
            assertIs<Found.Refused>(read.read(mapOf("kind" to "commitments", "limit" to "501")))
            assertIs<Found.Refused>(read.read(mapOf("kind" to "commitments", "offset" to "-1")))
        }

    @Test
    fun `clients are listed by name with the conversation each is read by, and carry no number`(): Unit =
        runBlocking {
            // A body of work is a name read off a conversation's label: nobody wrote it and it has
            // no date an answer could be read against, so it is not material.
            val directory = FakeDirectory(
                clients = listOf(Client(EntityId.mint(), FakeRetrieval.CONVERSATION, "Orchard Mills")),
            )

            val held = held(read("list_entities", directory = directory).read(mapOf("kind" to "clients")))

            assertTrue(held.pieces.isEmpty())
            assertTrue(held.lead.contains("- Orchard Mills — Thread: $THREAD"), held.lead)
            assertTrue(held.lead.contains("not material"), held.lead)
        }

    @Test
    fun `a contact is named in the lead and what is recorded about them is material`(): Unit = runBlocking {
        val human = EntityId.mint()
        val directory = FakeDirectory(
            humans = listOf(Cluster(human, listOf(Contact(human, FakeRetrieval.record("p1"), "One Person")))),
        )
        val retrieval = FakeRetrieval(
            statements = listOf(
                FakeRetrieval.statement("role", "head of procurement", evidencedBy = "4", subject = human),
            ),
            names = mapOf(human to "One Person"),
        )

        val held = held(read("list_entities", retrieval, directory).read(mapOf("kind" to "contacts")))

        assertTrue(held.lead.contains("- One Person, 1 account(s)"), held.lead)
        val fact = held.pieces.single()
        assertEquals(FakeRetrieval.evidence("4").span, fact.span.id)
        assertTrue(fact.span.text.contains("about One Person"), fact.span.text)
        assertNull(fact.thread)
    }

    // --- the index -------------------------------------------------------------------------

    @Test
    fun `a search ranks the corpus against the model's own words and names author and thread`(): Unit =
        runBlocking {
            val embeddings = FakeEmbeddings()
            val hit = Span(FakeRetrieval.evidence("7").span, "the certificate arrives on Friday", FakeRetrieval.WHEN)
            val retrieval = FakeRetrieval(turns = mapOf(FakeRetrieval.record("7") to FakeRetrieval.turn("One Person")))
            val read = read("search_index", retrieval, lookup = Lookup(embeddings, FakeIndex(hits = listOf(hit))))

            val held = held(read.read(mapOf("q" to "conformity certificate")))

            assertEquals("conformity certificate", embeddings.embedded.single().second)
            assertEquals("Sent by One Person: the certificate arrives on Friday", held.pieces.single().span.text)
            assertEquals(FakeRetrieval.CONVERSATION, held.pieces.single().thread)
            assertTrue(requireNotNull(held.trail).contains("a part of it"), held.trail)
        }

    @Test
    fun `a blank question and a bound out of range are refused`(): Unit = runBlocking {
        val read = read("search_index")

        assertIs<Found.Refused>(read.read(mapOf("q" to " ")))
        assertIs<Found.Refused>(read.read(emptyMap()))
        assertIs<Found.Refused>(read.read(mapOf("q" to "wheat", "limit" to "101")))
    }

    // --- doubles and fixtures -------------------------------------------------------------

    private class FakeDirectory(
        private val humans: List<Cluster> = emptyList(),
        private val clients: List<Client> = emptyList(),
    ) : Directory {
        override suspend fun humans(limit: Int, offset: Int) = humans
        override suspend fun clients(limit: Int, offset: Int) = clients
    }

    private companion object {

        /** The fixtures' one conversation, as the identifier the conversation read takes. */
        val THREAD = threadId(FakeRetrieval.CONVERSATION)

        val HELD = Conversation(FakeRetrieval.CONVERSATION, ConversationKind.DIRECT, name = null)

        fun reads(
            retrieval: FakeRetrieval = FakeRetrieval(),
            directory: Directory = FakeDirectory(),
            lookup: Lookup = Lookup(FakeEmbeddings(), FakeIndex()),
            conversation: suspend (ExternalId) -> Conversation? = { HELD },
        ) = corpusReads(
            retrieval,
            directory,
            lookup,
            conversation,
            Clock.fixed(FakeRetrieval.WHEN, ZoneOffset.UTC),
            ZoneOffset.UTC,
        )

        fun read(
            name: String,
            retrieval: FakeRetrieval = FakeRetrieval(),
            directory: Directory = FakeDirectory(),
            lookup: Lookup = Lookup(FakeEmbeddings(), FakeIndex()),
            conversation: suspend (ExternalId) -> Conversation? = { HELD },
        ) = reads(retrieval, directory, lookup, conversation).single { it.spec.name == name }

        fun held(found: Found): Found.Held = assertIs<Found.Held>(found)
    }
}
