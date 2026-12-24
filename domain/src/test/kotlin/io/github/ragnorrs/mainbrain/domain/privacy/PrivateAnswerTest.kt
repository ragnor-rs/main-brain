package io.github.ragnorrs.mainbrain.domain.privacy

import io.github.ragnorrs.mainbrain.domain.FakeModelProvider
import io.github.ragnorrs.mainbrain.domain.SubmissionId
import io.github.ragnorrs.mainbrain.domain.ToolSpec
import io.github.ragnorrs.mainbrain.domain.answer.Answer
import io.github.ragnorrs.mainbrain.domain.answer.CitationCheck
import io.github.ragnorrs.mainbrain.domain.answer.Exchange
import io.github.ragnorrs.mainbrain.domain.answer.FakeEmbeddings
import io.github.ragnorrs.mainbrain.domain.answer.FakeGrouping
import io.github.ragnorrs.mainbrain.domain.answer.FakeIndex
import io.github.ragnorrs.mainbrain.domain.answer.FakeRetrieval
import io.github.ragnorrs.mainbrain.domain.answer.Lookup
import io.github.ragnorrs.mainbrain.domain.answer.Progress
import io.github.ragnorrs.mainbrain.domain.answer.Request
import io.github.ragnorrs.mainbrain.domain.answer.shape.freeform.CorpusRead
import io.github.ragnorrs.mainbrain.domain.answer.shape.freeform.Found
import io.github.ragnorrs.mainbrain.domain.answer.shape.freeform.FreeformShape
import io.github.ragnorrs.mainbrain.domain.answer.shape.freeform.Piece
import io.github.ragnorrs.mainbrain.domain.answer.shape.freeform.Reading
import io.github.ragnorrs.mainbrain.domain.index.Span
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** A question answered end to end by the real stages, over a model that is sent no name. */
class PrivateAnswerTest {

    private val submitted = object : SubmittedMarks {
        override suspend fun keep(submission: SubmissionId, marks: Map<String, KeptMarks>) = Unit
        override suspend fun of(submission: SubmissionId): Map<String, KeptMarks> = emptyMap()
    }

    /** A read of the corpus that finds one message, and remembers what it was asked for. */
    private class Search(private val found: Span) : CorpusRead {
        val asked = mutableListOf<Map<String, String>>()
        override val spec = ToolSpec("search", "A read for a test.")
        override suspend fun read(arguments: Map<String, String>): Found {
            asked += arguments
            return Found.Held("Found.", listOf(Piece(found)))
        }
    }

    private fun span(id: String, text: String) =
        Span(FakeRetrieval.evidence(id).span, PrivacyText[text], FakeRetrieval.WHEN)

    @Test
    fun `the model reads and writes marks, the store and the reader see names`(): Unit = runBlocking {
        val seed = span("1", "answer.seed")
        val search = Search(span("2", "answer.read"))
        val model = FakeModelProvider(
            listOf(
                FakeModelProvider.Reply.calling("search", mapOf("who" to "[N1 given]")),
                FakeModelProvider.Reply.of(PrivacyText["answer.reply"].replace(" || ", "\n")),
            ),
        )
        val shape = FreeformShape(
            model = PrivateProvider(
                model,
                maskingOf(FakeRoster.PAVEL, FakeRoster.MARINA, words = Everyday),
                ListedDeclension,
                submitted,
            ),
            lookup = Lookup(FakeEmbeddings(), FakeIndex(hits = listOf(seed))),
            retrieval = FakeRetrieval(),
            grouping = FakeGrouping(),
            zone = ZoneOffset.UTC,
            clock = Clock.fixed(Instant.parse("2026-10-15T09:00:00Z"), ZoneOffset.UTC),
            reading = Reading(reads = listOf(search)),
        )

        var exchange = Exchange(Request(PrivacyText["answer.asked"]))
        var answer: Answer? = null
        shape.stages.forEach { stage ->
            when (val progress = stage.apply(exchange)) {
                is Progress.Carried -> exchange = progress.exchange
                is Progress.Settled -> {
                    exchange = progress.exchange
                    answer = progress.answer
                }
            }
        }

        val sent = model.requests.map { it.prompt } + model.resumed.flatMap { turn -> turn.results.map { it.text } }
        val told = PrivacyText.words("pavel") + PrivacyText.words("marina") + PrivacyText["stranger"] + "999"
        told.forEach { name -> assertTrue(sent.none { name in it }, "$name was sent: $sent") }
        assertEquals(PrivacyText.words("answer.asked").last().dropLast(1), search.asked.single()["who"])
        val variants = assertIs<Answer.Composed>(answer).variants
        assertEquals(
            listOf(PrivacyText["answer.first"], PrivacyText["answer.second"]),
            variants.single().claims.map { it.text },
        )
        assertEquals(emptySet(), CitationCheck().ungrounded(variants, exchange.retrieved.map { it.id }.toSet()))
    }

    /** The listed words, and every English one, since the build's own wording is judged elsewhere. */
    private object Everyday : Words {
        private val listed = ListedWords()
        override fun about(word: String): WordFacts =
            if (word.all { it in 'a'..'z' }) WordFacts(ordinary = true) else listed.about(word)
    }
}
