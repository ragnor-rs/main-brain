package io.github.ragnorrs.mainbrain.domain.answer.shape.freeform

import io.github.ragnorrs.mainbrain.domain.FakeModelProvider
import io.github.ragnorrs.mainbrain.domain.FakeModelProvider.Reply
import io.github.ragnorrs.mainbrain.domain.ModelUnavailable
import io.github.ragnorrs.mainbrain.domain.TokenUsage
import io.github.ragnorrs.mainbrain.domain.ToolCall
import io.github.ragnorrs.mainbrain.domain.ToolSpec
import io.github.ragnorrs.mainbrain.domain.answer.Answer
import io.github.ragnorrs.mainbrain.domain.answer.Assembled
import io.github.ragnorrs.mainbrain.domain.answer.Budget
import io.github.ragnorrs.mainbrain.domain.answer.Exchange
import io.github.ragnorrs.mainbrain.domain.answer.FakeGrouping
import io.github.ragnorrs.mainbrain.domain.answer.FakeRetrieval
import io.github.ragnorrs.mainbrain.domain.answer.Fault
import io.github.ragnorrs.mainbrain.domain.answer.Grouping
import io.github.ragnorrs.mainbrain.domain.answer.GroupingKey
import io.github.ragnorrs.mainbrain.domain.answer.Offer
import io.github.ragnorrs.mainbrain.domain.answer.Progress
import io.github.ragnorrs.mainbrain.domain.answer.Request
import io.github.ragnorrs.mainbrain.domain.answer.Unfolding
import io.github.ragnorrs.mainbrain.domain.index.Span
import io.github.ragnorrs.mainbrain.domain.record.ExternalId
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The fallback's loop: what it reads, what bounds the reading, and what it says when a bound bites.
 *
 * Every case drives the stage against a scripted model, because the property under test is what the
 * stage does between two turns — which no single reply shows. The script says what the model asks
 * for; the assertions read what it was answered with, since what the model is told is the only
 * thing here that decides whether a reader is told what could not be reached.
 */
class ReadLoopTest {

    @Test
    fun `a question the ranked read answers costs one call and reads nothing`(): Unit = runBlocking {
        val model = FakeModelProvider(listOf(Reply.of("[CLAIM] it was agreed at eight << 1")))
        val read = FakeRead()

        val settled = loop(model, Reading(reads = listOf(read))).settle()

        assertEquals(1, model.callCount)
        assertTrue(model.resumed.isEmpty(), "a turn was carried on though the model asked for nothing")
        assertTrue(read.asked.isEmpty())
        assertEquals(setOf(SEED.id), composed(settled).variants.single().claims.single().cites)
    }

    @Test
    fun `the reads are offered by the names they declare`(): Unit = runBlocking {
        val model = FakeModelProvider(listOf(Reply.of(DONE)))

        loop(model, Reading(reads = listOf(FakeRead("probe"), FakeRead("other")))).settle()

        assertEquals(listOf("probe", "other"), model.offered.single().map { it.name })
    }

    @Test
    fun `what a read returns is numbered on from the offer and may be cited`(): Unit = runBlocking {
        // The grounding gate compares a claim against the exchange the stage settles with, so a
        // span the model read for itself has to be both shown under a number and carried out.
        val found = span("7", "the second batch ships on Friday")
        val model = FakeModelProvider(
            listOf(Reply.calling("probe"), Reply.of("[CLAIM] the second batch ships on Friday << 2")),
        )

        val settled = loop(model, Reading(reads = listOf(FakeRead(pieces = listOf(Piece(found)))))).settle()

        val shown = model.resumed.single().results.single()
        assertTrue(shown.text.contains("[2]"), "the piece was not offered under the next number: ${shown.text}")
        assertTrue(shown.text.contains("the second batch ships on Friday"))
        assertEquals(setOf(found.id), composed(settled).variants.single().claims.single().cites)
        assertTrue(found.id in settled.exchange.retrieved.map { it.id })
    }

    @Test
    fun `whoever a read names is carried out as somebody the store has a name for`(): Unit = runBlocking {
        val model = FakeModelProvider(listOf(Reply.calling("probe"), Reply.of(DONE)))
        val settled = loop(model, Reading(reads = listOf(FakeRead(people = setOf("John Smith"))))).settle()
        assertEquals(setOf("John Smith"), settled.exchange.parties)
    }

    @Test
    fun `a span the ranking already offered keeps its number`(): Unit = runBlocking {
        // One piece of evidence offered two numbers is cited twice and shown to the reader twice.
        val model = FakeModelProvider(listOf(Reply.calling("probe"), Reply.of(DONE)))

        loop(model, Reading(reads = listOf(FakeRead(pieces = listOf(Piece(SEED)))))).settle()

        val shown = model.resumed.single().results.single().text
        assertTrue(shown.contains("[1]") && !shown.contains("[2]"), shown)
    }

    @Test
    fun `a piece names the conversation it is from, in the form the conversation read takes`(): Unit =
        runBlocking {
            val model = FakeModelProvider(listOf(Reply.calling("probe"), Reply.of(DONE)))
            val piece = Piece(span("7", "see the other thread"), thread = FakeRetrieval.CONVERSATION)

            loop(model, Reading(reads = listOf(FakeRead(pieces = listOf(piece))))).settle()

            assertTrue(
                model.resumed.single().results.single().text.contains("Thread: CONVERSATION/TELEGRAM/-100777#0"),
            )
        }

    @Test
    fun `the first request names the threads the ranked material is from`(): Unit = runBlocking {
        // A ranked span carries no conversation, so without this the model's first read can only be
        // a second search: it has nothing to hand the conversation read.
        val model = FakeModelProvider(listOf(Reply.of(DONE)))
        val retrieval = FakeRetrieval(turns = mapOf(SEED.id.record to FakeRetrieval.turn("One Person")))

        loop(model, Reading(reads = listOf(FakeRead())), retrieval).settle()

        assertTrue(
            model.requests.single().prompt.contains("- CONVERSATION/TELEGRAM/-100777#0: [1]"),
            model.requests.single().prompt,
        )
    }

    @Test
    fun `each thread is listed with the numbers its own material was offered under`(): Unit = runBlocking {
        // Two threads interleaved in the offer. Numbered by place within its own thread, every
        // thread would be listed as [1], [2] and the model sent to the wrong conversation.
        val other = FakeRetrieval.record("-100888")
        val seeds = listOf(span("1", "first thread"), span("2", "second thread"), span("3", "first thread again"))
        val retrieval = FakeRetrieval(
            turns = mapOf(
                seeds[0].id.record to FakeRetrieval.turn("One Person"),
                seeds[1].id.record to FakeRetrieval.turn("Another Person", conversation = other),
                seeds[2].id.record to FakeRetrieval.turn("One Person"),
            ),
        )
        val model = FakeModelProvider(listOf(Reply.of(DONE)))

        loop(model, Reading(reads = listOf(FakeRead())), retrieval).settle(seeds = seeds)

        val prompt = model.requests.single().prompt
        assertTrue(prompt.contains("- CONVERSATION/TELEGRAM/-100777#0: [1], [3]"), prompt)
        assertTrue(prompt.contains("- CONVERSATION/TELEGRAM/-100888#0: [2]"), prompt)
    }

    @Test
    fun `a store that cannot say which threads the material is from costs the list, not the question`(): Unit =
        runBlocking {
            val model = FakeModelProvider(listOf(Reply.of(DONE)))
            val retrieval = FakeRetrieval(turnsFault = IllegalStateException("the store went away"))

            val settled = loop(model, Reading(reads = listOf(FakeRead())), retrieval).settle()

            assertEquals(PROMPT, model.requests.single().prompt)
            assertIs<Answer.Composed>(settled.answer)
        }

    @Test
    fun `a read that came back and could not be shown is answered as a failed read`(): Unit = runBlocking {
        // Rendering reads the store too. Raised from there, a turn's calls would go unanswered and
        // the question would be lost to a read that had in fact been made.
        val model = FakeModelProvider(listOf(Reply.calling("probe"), Reply.of(DONE)))
        val failing = object : Grouping {
            override suspend fun of(records: List<ExternalId>): Map<ExternalId, GroupingKey> =
                if (records.any { it.nativeId == "7" }) error("the store went away") else emptyMap()
        }
        val read = FakeRead(pieces = listOf(Piece(span("7", "a turn"))))

        val settled = loop(model, Reading(listOf(read)), grouping = failing).settle()

        assertTrue(model.resumed.single().results.single().failed)
        assertIs<Answer.Composed>(settled.answer)
    }

    @Test
    fun `a result too long to hand over is cut, says so, and numbers only what it showed`(): Unit = runBlocking {
        // A read is bounded in rows and a row is not bounded in size, and the loop's bounds are
        // read between rounds — so the cut is what keeps one round from outgrowing the exchange.
        val long = "x".repeat(50_000)
        val pieces = (10..15).map { Piece(span("$it", long)) }
        val model = FakeModelProvider(listOf(Reply.calling("probe"), Reply.of(DONE)))

        val settled = loop(model, Reading(listOf(FakeRead(pieces = pieces)))).settle()

        val shown = model.resumed.single().results.single().text
        assertTrue(shown.contains("you have the first 3 of 6 pieces"), shown.takeLast(300))
        assertTrue(!shown.contains("Nothing further."), "a cut result still said it was the whole")
        // The seed and the three shown: a piece that was cut has no number to be cited by.
        assertEquals(4, settled.exchange.retrieved.size)
    }

    @Test
    fun `a watcher is shown the answering turn as it is written`(): Unit = runBlocking {
        val drafts = mutableListOf<Answer.Composed>()
        val model = FakeModelProvider(listOf(Reply.calling("probe"), Reply.of(DONE)))

        withContext(Unfolding(drafted = { drafts += it })) {
            loop(model, Reading(listOf(FakeRead()))).settle()
        }

        assertEquals("what was found, and what could not be read", drafts.single().variants.single().prose)
    }

    @Test
    fun `what a turn drafted on its way to a read is withdrawn`(): Unit = runBlocking {
        // Which turn is the last is not known until it ends, so every turn is shown — and one that
        // turns out to be asking has shown something that stands for nothing.
        var drafted = 0
        var withdrawn = 0
        val asking = Reply.Calls(
            listOf(ToolCall("call-probe", "probe", emptyMap())),
            said = "[VARIANT]\nLet me look that up.",
        )
        val model = FakeModelProvider(listOf(asking, Reply.of(DONE)))

        withContext(Unfolding(drafted = { drafted++ }, withdrawn = { withdrawn++ })) {
            loop(model, Reading(listOf(FakeRead()))).settle()
        }

        assertEquals(2, drafted)
        assertEquals(1, withdrawn)
    }

    @Test
    fun `the reading stops at the step limit and the model is told which bound it was`(): Unit = runBlocking {
        // The round that reaches the limit is followed by a turn that cannot ask, rather than by a
        // turn spent composing calls that would only be refused.
        val model = FakeModelProvider(
            listOf(Reply.calling("probe"), Reply.calling("probe"), Reply.of(DONE)),
        )
        val read = FakeRead()
        val trace = RecordingTrace()

        val settled = loop(model, Reading(listOf(read), bounds(steps = 2), trace = trace)).settle()

        assertEquals(2, read.asked.size)
        assertNull(model.resumed[0].withdrawn, "the tools were withdrawn a round early")
        val told = requireNotNull(model.resumed[1].withdrawn)
        assertTrue(told.contains("every round of reads"), told)
        assertTrue(told.contains("what you set out to read and could not"), told)
        assertIs<Answer.Composed>(settled.answer)
        assertEquals(Stopped.STEPS, trace.stopped)
    }

    @Test
    fun `a call past the cost ceiling is withheld, answered as a failure, and named`(): Unit = runBlocking {
        // The second turn that asked has itself crossed the ceiling, so its calls are not made. Each
        // is still answered: a provider refuses a turn that leaves a call unanswered.
        val model = FakeModelProvider(
            listOf(
                Reply.calling("probe"),
                Reply.calling("probe", usage = TokenUsage(inputTokens = 500, outputTokens = 10)),
                Reply.of(DONE),
            ),
        )
        val read = FakeRead()

        loop(model, Reading(listOf(read), bounds(inputTokens = 400))).settle()

        assertEquals(1, read.asked.size, "a read was made past the ceiling")
        val resumed = model.resumed.last()
        assertTrue(resumed.results.single().failed)
        assertTrue(resumed.results.single().text.startsWith("Not read: "), resumed.results.single().text)
        assertTrue(requireNotNull(resumed.withdrawn).contains("what one question may spend on reading"))
    }

    @Test
    fun `what was written to cache counts against the ceiling as input does`(): Unit = runBlocking {
        // A loop reads its own prefix back from cache, so most of what it writes it writes there;
        // a ceiling reading fresh input alone would loosen as the caching started working.
        val cached = TokenUsage(inputTokens = 10, outputTokens = 10, cacheWriteTokens = 500)
        val model = FakeModelProvider(
            listOf(Reply.calling("probe"), Reply.calling("probe", usage = cached), Reply.of(DONE)),
        )
        val read = FakeRead()

        loop(model, Reading(listOf(read), bounds(inputTokens = 400))).settle()

        assertEquals(1, read.asked.size)
    }

    @Test
    fun `a read that fails is told to the model as a failure, and the loop goes on`(): Unit = runBlocking {
        val model = FakeModelProvider(listOf(Reply.calling("probe"), Reply.calling("probe"), Reply.of(DONE)))
        val read = FakeRead(failing = IllegalStateException("the store went away"))
        val trace = RecordingTrace()

        val settled = loop(model, Reading(listOf(read), trace = trace)).settle()

        val first = model.resumed.first()
        assertTrue(first.results.single().failed)
        assertTrue(first.results.single().text.contains("rather than guessing at what it holds"))
        assertNull(first.withdrawn, "one failed read ended the reading")
        assertEquals(2, read.asked.size)
        assertEquals(listOf(LoopTrace.Came.FAILED, LoopTrace.Came.FAILED), trace.came)
        assertIs<Answer.Composed>(settled.answer)
    }

    @Test
    fun `arguments a read cannot use come back as a failure saying what it takes`(): Unit = runBlocking {
        val model = FakeModelProvider(listOf(Reply.calling("probe"), Reply.of(DONE)))
        val read = FakeRead(refusing = "limit is a whole number from 1 to 500.")

        loop(model, Reading(listOf(read))).settle()

        val result = model.resumed.single().results.single()
        assertTrue(result.failed)
        assertEquals("limit is a whole number from 1 to 500.", result.text)
    }

    @Test
    fun `a read nobody offered is refused by name rather than raised`(): Unit = runBlocking {
        val model = FakeModelProvider(listOf(Reply.calling("delete_everything"), Reply.of(DONE)))

        loop(model, Reading(listOf(FakeRead("probe")))).settle()

        val result = model.resumed.single().results.single()
        assertTrue(result.failed)
        assertTrue(result.text.contains("The reads on offer are probe"), result.text)
    }

    @Test
    fun `a day with nothing left offers no reads and still answers`(): Unit = runBlocking {
        // The property the answer path keeps from the passes: a spent day costs a question its
        // reading and never its answer.
        val model = FakeModelProvider(listOf(Reply.of("[CLAIM] it was agreed at eight << 1")))
        val day = FakeDay(left = LoopAllowance.Left(inputTokens = 0, outputTokens = 10_000))

        val settled = loop(model, Reading(listOf(FakeRead()), allowance = day)).settle()

        assertTrue(model.offered.isEmpty(), "reads were offered on a day with nothing left")
        val prompt = model.requests.single().prompt
        assertTrue(prompt.contains("today's allowance for reading beyond the first search is spent"), prompt)
        assertIs<Answer.Composed>(settled.answer)
    }

    @Test
    fun `the opening turn does not count against the ceiling, however large its prompt`(): Unit = runBlocking {
        // The opening call is the one the fallback made before it could read at all, and its prompt
        // is the ranked read: a ceiling on reading that counted it would be spent before any read.
        val opening = TokenUsage(inputTokens = 5_000, outputTokens = 10)
        val model = FakeModelProvider(listOf(Reply.calling("probe", usage = opening), Reply.of(DONE)))
        val read = FakeRead()

        loop(model, Reading(listOf(read), bounds(inputTokens = 400))).settle()

        assertEquals(1, read.asked.size, "the opening turn's own prompt was counted as reading")
    }

    @Test
    fun `a question that reads nothing costs the day nothing`(): Unit = runBlocking {
        // Or a day of ordinary questions would withdraw the reads from the one that needs them.
        val model = FakeModelProvider(listOf(Reply.of(DONE, usage = TokenUsage(inputTokens = 900, outputTokens = 80))))
        val day = FakeDay()

        loop(model, Reading(listOf(FakeRead()), allowance = day)).settle()

        assertEquals(listOf(TokenUsage.NONE), day.charged)
    }

    @Test
    fun `what the reading cost is charged to the day, the answering turn included`(): Unit = runBlocking {
        val model = FakeModelProvider(
            listOf(
                Reply.calling("probe", usage = TokenUsage(inputTokens = 100, outputTokens = 10)),
                Reply.of(DONE, usage = TokenUsage(inputTokens = 300, outputTokens = 50, cacheReadTokens = 90)),
            ),
        )
        val day = FakeDay()

        loop(model, Reading(listOf(FakeRead()), allowance = day)).settle()

        // Every turn after the opening one: the opening call is not reading, and the turn that
        // answers after a read is.
        assertEquals(
            listOf(TokenUsage(inputTokens = 300, outputTokens = 50, cacheReadTokens = 90)),
            day.charged,
        )
    }

    @Test
    fun `a provider failing part-way still charges what the turns before it were billed`(): Unit = runBlocking {
        val model = FakeModelProvider(
            listOf(
                Reply.calling("probe", usage = TokenUsage(inputTokens = 100, outputTokens = 10)),
                Reply.unavailable(usage = TokenUsage(inputTokens = 7, outputTokens = 0)),
            ),
        )
        val day = FakeDay()

        assertFailsWith<ModelUnavailable> { loop(model, Reading(listOf(FakeRead()), allowance = day)).settle() }

        assertEquals(listOf(TokenUsage(inputTokens = 7, outputTokens = 0)), day.charged)
    }

    @Test
    fun `a provider failing on the opening turn charges the request and not the day`(): Unit = runBlocking {
        // The failure is the only thing carrying what the turn was billed. It is taken, so the
        // request's own budget hears of it; it is the opening call's, so the day's reading does not.
        val billed = TokenUsage(inputTokens = 9, outputTokens = 3)
        val model = FakeModelProvider(listOf(Reply.unavailable(usage = billed)))
        val day = FakeDay()
        val trace = RecordingTrace()

        assertFailsWith<ModelUnavailable> {
            loop(model, Reading(listOf(FakeRead()), allowance = day, trace = trace)).settle()
        }

        assertEquals(listOf(TokenUsage.NONE), day.charged)
        assertEquals(billed, trace.spent)
    }

    @Test
    fun `every turn moves the request's own budget`(): Unit = runBlocking {
        val model = FakeModelProvider(
            listOf(
                Reply.calling("probe", usage = TokenUsage(inputTokens = 100, outputTokens = 10)),
                Reply.of(DONE, usage = TokenUsage(inputTokens = 300, outputTokens = 50)),
            ),
        )

        val settled = loop(model, Reading(listOf(FakeRead()))).settle()

        assertEquals(60, settled.exchange.budget.spent)
    }

    @Test
    fun `a request with little left keeps it for the answer`(): Unit = runBlocking {
        // Enough left to open with reads on offer, and too little once the first turn is paid for.
        val asking = TokenUsage(inputTokens = 100, outputTokens = Budget.FLOOR.toLong())
        val model = FakeModelProvider(listOf(Reply.calling("probe", usage = asking), Reply.of(DONE)))
        val read = FakeRead()
        val tight = Budget(ceiling = 6 * Budget.FLOOR, spent = (2 * Budget.FLOOR).toLong())

        loop(model, Reading(listOf(read))).settle(budget = tight)

        assertTrue(read.asked.isEmpty(), "the request's last tokens went on a read")
        assertTrue(requireNotNull(model.resumed.single().withdrawn).contains("what is left is for the answer"))
    }

    @Test
    fun `a turn still asking after the tools were withdrawn ends the loop rather than repeating it`(): Unit =
        runBlocking {
            // A provider does not return one, and a loop that answered it as withheld again would
            // have no bound left to stop on.
            val model = FakeModelProvider(listOf(Reply.calling("probe")))

            val settled = loop(model, Reading(listOf(FakeRead()), bounds(steps = 1))).settle()

            assertEquals(1, model.resumed.size)
            assertIs<Answer.InsufficientEvidence>(settled.answer)
            assertIs<Fault.Unreadable>(settled.fault)
        }

    @Test
    fun `a reply nothing could read settles as the answer an empty corpus gets, with the outcome`(): Unit =
        runBlocking {
            val model = FakeModelProvider(listOf(Reply.calling("probe"), Reply.truncated("cut off mid")))

            val settled = loop(model, Reading(listOf(FakeRead()))).settle()

            assertIs<Answer.InsufficientEvidence>(settled.answer)
            assertIs<Fault.Unreadable>(settled.fault)
        }

    @Test
    fun `a read that brings a second body of work is where the answer is first asked for sections`(): Unit =
        runBlocking {
            val found = span("7", "a batch for another client")
            val grouping = FakeGrouping(
                mapOf(
                    SEED.id.record to GroupingKey.OfBodyOfWork("Orchard"),
                    found.id.record to GroupingKey.OfBodyOfWork("Harbour"),
                ),
            )
            val model = FakeModelProvider(listOf(Reply.calling("probe"), Reply.calling("probe"), Reply.of(DONE)))
            val read = FakeRead(pieces = listOf(Piece(found)))

            loop(model, Reading(listOf(read)), grouping = grouping).settle()

            val first = model.resumed[0].results.single().text
            assertTrue(first.contains("(Body of work: Harbour)"), first)
            assertTrue(first.contains("Section the answer by them"), "nothing asks for sections: $first")
            assertTrue(first.contains("belongs to one of them: (Body of work: Orchard)"), first)
            assertTrue(
                !model.resumed[1].results.single().text.contains("Section the answer by them"),
                "the sectioning rule was said twice",
            )
        }

    @Test
    fun `with nothing to read by it is the single call it replaces`(): Unit = runBlocking {
        val model = FakeModelProvider(listOf(Reply.of("[CLAIM] it was agreed at eight << 1")))

        loop(model, Reading()).settle()

        assertTrue(model.offered.isEmpty())
        assertEquals(PROMPT, model.requests.single().prompt)
    }

    // --- doubles and fixtures -------------------------------------------------------------

    /** A read that returns what it was built with, and remembers what it was asked. */
    private class FakeRead(
        name: String = "probe",
        private val pieces: List<Piece> = emptyList(),
        private val refusing: String? = null,
        private val failing: Exception? = null,
        private val people: Set<String> = emptySet(),
    ) : CorpusRead {

        override val spec = ToolSpec(name, "A read for a test.")

        val asked = mutableListOf<Map<String, String>>()

        override suspend fun read(arguments: Map<String, String>): Found {
            asked += arguments
            failing?.let { throw it }
            return refusing?.let { Found.Refused(it) }
                ?: Found.Held("What was read.", pieces, "Nothing further.", people)
        }
    }

    private class FakeDay(
        private val left: LoopAllowance.Left = LoopAllowance.Left(Long.MAX_VALUE, Long.MAX_VALUE),
    ) : LoopAllowance {

        val charged = mutableListOf<TokenUsage>()

        override suspend fun left() = left

        override suspend fun charge(usage: TokenUsage) {
            charged += usage
        }
    }

    private class RecordingTrace : LoopTrace {
        val came = mutableListOf<LoopTrace.Came>()
        var stopped: Stopped? = null
        var spent: TokenUsage = TokenUsage.NONE

        override fun read(step: Int, tool: String, came: LoopTrace.Came) {
            this.came += came
        }

        override fun ended(steps: Int, spent: TokenUsage, stopped: Stopped?) {
            this.stopped = stopped
            this.spent = spent
        }
    }

    private companion object {

        const val PROMPT = "Asked:\nwhat did we agree"

        /** A reply in the form the reader takes, carrying nothing a case asserts on. */
        const val DONE = "[VARIANT]\nwhat was found, and what could not be read"

        /** The one span the ranked read offered, under the number one. */
        val SEED = span("1", "we agreed eight percent")

        fun span(nativeId: String, text: String) = Span(FakeRetrieval.evidence(nativeId).span, text, FakeRetrieval.WHEN)

        fun bounds(
            steps: Int = LoopBounds.STANDARD.steps,
            inputTokens: Long = LoopBounds.STANDARD.inputTokens,
            outputTokens: Long = LoopBounds.STANDARD.outputTokens,
        ) = LoopBounds(steps, inputTokens, outputTokens)

        fun loop(
            model: FakeModelProvider,
            reading: Reading,
            retrieval: FakeRetrieval = FakeRetrieval(),
            grouping: Grouping = FakeGrouping(),
        ) = ReadLoop(model, reading, retrieval, grouping, ZoneOffset.UTC)

        /** The stage run over an exchange holding the ranked read and the prompt built from it. */
        suspend fun ReadLoop.settle(
            budget: Budget = Budget(Budget.DEFAULT_CEILING),
            seeds: List<Span> = listOf(SEED),
        ): Progress.Settled =
            assertIs<Progress.Settled>(
                apply(
                    Exchange(
                        request = Request(text = "what did we agree"),
                        retrieved = seeds,
                        assembled = Assembled(
                            system = "Answer from the material.",
                            prompt = PROMPT,
                            offer = Offer(seeds.map { it.id }),
                        ),
                        budget = budget,
                    ),
                ),
            )

        fun composed(settled: Progress.Settled): Answer.Composed = assertIs<Answer.Composed>(settled.answer)
    }
}
