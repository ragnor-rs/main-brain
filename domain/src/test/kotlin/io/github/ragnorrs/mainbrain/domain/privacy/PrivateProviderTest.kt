package io.github.ragnorrs.mainbrain.domain.privacy

import io.github.ragnorrs.mainbrain.domain.BatchOutcome
import io.github.ragnorrs.mainbrain.domain.Collected
import io.github.ragnorrs.mainbrain.domain.FakeModelProvider
import io.github.ragnorrs.mainbrain.domain.ModelOutcome
import io.github.ragnorrs.mainbrain.domain.ModelProvider
import io.github.ragnorrs.mainbrain.domain.ModelRequest
import io.github.ragnorrs.mainbrain.domain.ModelUnavailable
import io.github.ragnorrs.mainbrain.domain.SubmissionId
import io.github.ragnorrs.mainbrain.domain.ToolResult
import io.github.ragnorrs.mainbrain.domain.ToolSpec
import io.github.ragnorrs.mainbrain.domain.ToolTurn
import io.github.ragnorrs.mainbrain.domain.record.withSecretsWithheldByLine
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * What a provider behind [PrivateProvider] is sent, and what comes back through it, for each way there
 * is of asking.
 */
class PrivateProviderTest {

    private val kept = mutableMapOf<SubmissionId, Map<String, KeptMarks>>()

    private val store = object : SubmittedMarks {
        override suspend fun keep(submission: SubmissionId, marks: Map<String, KeptMarks>) {
            kept[submission] = marks
        }

        override suspend fun of(submission: SubmissionId) = kept[submission].orEmpty()
    }

    private val counts = mutableListOf<Counted>()
    private val message = PrivacyText["message"]
    private val toMarina = PrivacyText.words("forms.marina")[2]
    private val pavel = PrivacyText.words("pavel")[0]

    private fun over(model: ModelProvider) =
        maskingOf(FakeRoster.PAVEL, FakeRoster.MARINA).let { masking ->
            PrivateProvider(model, masking, listedLanguages(), store) { counts += it }
        }

    private fun request(prompt: String = message, openWeb: Boolean = false, typedAt: IntRange? = null) =
        ModelRequest(system = "Rules.", prompt = prompt, maxTokens = 100, openWeb = openWeb, typedAt = typedAt)

    private fun answering(text: String) = FakeModelProvider(listOf(FakeModelProvider.Reply.of(text)))

    /** Nobody, no number and no unknown word of the message, in any part of what was sent. */
    private fun assertNobodyIn(sent: String) {
        val marina = PrivacyText.words("marina")[0].dropLast(1)
        val told = listOf(pavel, marina, PrivacyText["stranger"], "999", PrivacyText["unknown"])
        assertTrue(told.none { sent.contains(it, ignoreCase = true) }, sent)
    }

    @Test
    fun `a single call sends nobody and answers with everybody`(): Unit = runBlocking {
        val model = answering("[N2 given:dat] [N1] [W1] [T1]")

        val outcome = over(model).respond(request())

        val sent = model.requests.single()
        assertNobodyIn(sent.prompt)
        assertContains(sent.prompt, "[N1 given]")
        assertTrue(sent.system.startsWith("Rules.") && MarkRules.TEXT in sent.system)
        assertEquals(
            "$toMarina ${PrivacyText["pavel"]} ${PrivacyText["stranger"]} +7 999 000-11-22",
            assertIs<ModelOutcome.Answered>(outcome).text,
        )
        assertEquals(listOf(2, 0, 1, 0, 2), counts.single().replaced.values.toList())
        assertEquals(0, counts.single().unissued)
    }

    @Test
    fun `a streamed call shows no mark while it is written`(): Unit = runBlocking {
        val model = object : ModelProvider by answering("") {
            override suspend fun respond(request: ModelRequest, written: (String) -> Unit): ModelOutcome {
                listOf("a [N", "1", "] b [T1").forEach(written)
                return ModelOutcome.Answered("a [N1] b [T9]", FakeModelProvider.Reply.SAMPLE_USAGE)
            }
        }
        val shown = mutableListOf<String>()

        over(model).respond(request(), shown::add)

        assertEquals("a ${PrivacyText["pavel"]} b ", shown.joinToString(""))
        assertFalse(shown.any { '[' in it }, shown.toString())
        assertEquals(1, counts.single().unissued)
    }

    @Test
    fun `a tool is asked with the real name and its result is sent without one`(): Unit = runBlocking {
        val model = FakeModelProvider(
            listOf(
                FakeModelProvider.Reply.calling("search", mapOf("who" to "[N1 given")),
                FakeModelProvider.Reply.of("[N2]"),
            ),
        )
        val private = over(model)

        val asked = private.converse(request(PrivacyText["search"]), listOf(ToolSpec("search", "Reads.")), {})
        val turn = assertIs<ToolTurn.Calling>(asked)
        val answered = private.resume(turn.thread, listOf(ToolResult(turn.calls.single().id, message)), 100)

        assertEquals(PrivacyText.words("search").last().dropLast(1), turn.calls.single().arguments["who"])
        assertNobodyIn(model.resumed.single().results.single().text)
        assertEquals(listOf(1, 2), counts.map { it.replaced[MarkKind.PERSON] }, "Each turn counts its own.")
        assertEquals(
            PrivacyText["marina"],
            assertIs<ModelOutcome.Answered>(assertIs<ToolTurn.Finished>(answered).outcome).text,
        )
    }

    @Test
    fun `an email address is sent as a mark in every way there is of asking`(): Unit = runBlocking {
        val text = PrivacyText["phone.message"]
        val address = text.substringAfterLast(' ')
        val model = FakeModelProvider(
            listOf(
                FakeModelProvider.Reply.of("[E1]"),
                FakeModelProvider.Reply.calling("search", mapOf("who" to "[E1]")),
            ),
        ).apply { answering = { FakeModelProvider.Batched.of("[E1]") } }
        val private = over(model)

        val answered = private.respond(request(text))
        val asked = private.converse(request(text), listOf(ToolSpec("search", "Reads.")), {})
        val turn = assertIs<ToolTurn.Calling>(asked)
        private.submit(mapOf("a" to request(text)))

        assertEquals(address, assertIs<ModelOutcome.Answered>(answered).text)
        assertEquals(address, turn.calls.single().arguments["who"])
        val sent = model.requests + model.submissions.single().requests.values
        assertTrue(sent.none { address in it.prompt || "999" in it.prompt }, sent.toString())
    }

    @Test
    fun `a mark after a word for a password is not taken for one`(): Unit = runBlocking {
        val forms = listOf("[N1:gen/acc]", "[N12 given:gen/acc]", "[T1]", "[L1]", "[W12]")

        forms.map { "password for $it, password $it" }.forEach { sent ->
            assertEquals(sent, sent.withSecretsWithheldByLine())
        }
    }

    @Test
    fun `a batch submitted by one process is restored by another`(): Unit = runBlocking {
        val model = answering("").apply { answering = { FakeModelProvider.Batched.of("[N1 given:gen] $it") } }

        val id = over(model).submit(mapOf("a" to request()))
        val collected = assertIs<Collected.Ready>(over(model).collect(id))

        assertNobodyIn(model.submissions.single().requests.values.single().prompt)
        val outcome = assertIs<BatchOutcome.Replied>(collected.replies.getValue("a")).outcome
        assertEquals("${PrivacyText.words("forms.given")[1]} a", assertIs<ModelOutcome.Answered>(outcome).text)
    }

    @Test
    fun `a batch sent before there were marks is handed on as it stands`(): Unit = runBlocking {
        val model = answering("").apply { answering = { FakeModelProvider.Batched.of("[1] plain") } }
        val id = model.submit(mapOf("a" to request()))

        val collected = assertIs<Collected.Ready>(over(model).collect(id))

        assertEquals(FakeModelProvider.Batched.of("[1] plain"), collected.replies["a"])
    }

    @Test
    fun `nothing is sent where the people known cannot be read`(): Unit = runBlocking {
        val model = answering("")
        val broken = FakeRoster(failure = IllegalStateException("The store is away."))
        val masking = Masking(KnownPeople(broken, listedLanguages()), SafeWords(listedLanguages()))
        val private = PrivateProvider(model, masking, listedLanguages(), store)

        assertFailsWith<ModelUnavailable> { private.respond(request()) }
        assertFailsWith<ModelUnavailable> { private.submit(mapOf("a" to request())) }

        assertEquals(0, model.callCount + model.submissions.size)
    }

    @Test
    fun `a question put to the open web goes out as typed, and only there`(): Unit = runBlocking {
        val question = PrivacyText["search"].replace(PrivacyText.words("search").last(), pavel)
        val typed = "$question password: hunter2hunter2"
        val prompt = "[1]\n$typed\n$message"
        val typedAt = prompt.indexOf(typed).let { it until it + typed.length }
        val web = answering("")
        val shut = answering("")

        over(web).respond(request(prompt, openWeb = true, typedAt = typedAt))
        over(shut).respond(request(prompt, openWeb = false, typedAt = typedAt))

        val sent = web.requests.single().prompt
        assertContains(sent, question)
        assertFalse("hunter2" in sent, "A secret is withheld wherever it is typed.")
        assertNobodyIn(sent.replace(question, ""))
        assertNobodyIn(shut.requests.single().prompt)
    }

    @Test
    fun `two people who share a name are told of at the end and what is shared stays the same`(): Unit = runBlocking {
        val model = answering("")
        val private = PrivateProvider(
            model,
            maskingOf(FakeRoster.PAVEL, FakeRoster.OTHER_PAVEL),
            listedLanguages(),
            store,
        )
        val request = request(PrivacyText["search"]).copy(shared = PrivacyText["two"])

        private.respond(request)
        private.respond(request.copy(prompt = PrivacyText["three"]))

        val (first, second) = model.requests
        assertEquals(first.shared, second.shared)
        assertContains(first.prompt, "[N3] may be [N1] or [N2].")
    }

    @Test
    fun `a name two people share is put back as that name and as neither of them`(): Unit = runBlocking {
        val people = maskingOf(FakeRoster.PAVEL, FakeRoster.OTHER_PAVEL)
        val private = PrivateProvider(answering("[N1] [N1:dat]"), people, listedLanguages(), store)

        val outcome = private.respond(request(pavel))

        val (nominative, _, dative) = PrivacyText.words("forms.given")
        assertEquals("$nominative $dative", assertIs<ModelOutcome.Answered>(outcome).text)
    }

    @Test
    fun `stored text that looks like a mark is not one`(): Unit = runBlocking {
        val model = answering("[W1] [N1]")

        val outcome = over(model).respond(request("[N5] $pavel"))

        assertEquals("[W1] [N1 given]", model.requests.single().prompt)
        assertEquals("[N5] ${PrivacyText["pavel"]}", assertIs<ModelOutcome.Answered>(outcome).text)
    }
}
