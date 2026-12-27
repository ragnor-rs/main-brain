package io.github.ragnorrs.mainbrain.ingest

import io.github.ragnorrs.mainbrain.domain.FailureKind
import io.github.ragnorrs.mainbrain.domain.Pass
import io.github.ragnorrs.mainbrain.domain.record.Source
import io.github.ragnorrs.mainbrain.domain.record.SourceAccount
import io.github.ragnorrs.mainbrain.domain.record.UnknownWorkUnit
import io.github.ragnorrs.mainbrain.domain.record.WorkUnitId
import io.github.ragnorrs.mainbrain.ingest.config.TelegramAccount
import io.github.ragnorrs.mainbrain.ingest.source.telegram.ScriptedTelegramClient
import io.github.ragnorrs.mainbrain.ingest.source.telegram.TelegramClient
import io.github.ragnorrs.mainbrain.ingest.source.telegram.TelegramConversation
import io.github.ragnorrs.mainbrain.ingest.source.telegram.TelegramConversationKind
import io.github.ragnorrs.mainbrain.ingest.source.telegram.TelegramLimits
import io.github.ragnorrs.mainbrain.ingest.source.telegram.TelegramMessage
import io.github.ragnorrs.mainbrain.ingest.source.telegram.TelegramSession
import io.github.ragnorrs.mainbrain.ingest.source.telegram.TelegramSignInNeeded
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Instant
import kotlin.test.assertFailsWith
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Several accounts read at once, over scripted sessions and into one corpus.
 *
 * What is asserted is what the accounts owe each other: one corpus with one record for what the
 * platform numbers once, and nothing one account does or fails to do holding up another. What a
 * single account's reading does is the adapter's and the scheduler's own tests.
 */
class AccountReadingsTest {

    @TempDir
    lateinit var sessions: Path

    private val plan = PlanInMemory()
    private val state = IngestStateLog()
    private val log = CorpusLog()

    /** What opening each account's session does, by the account's name. */
    private val opening = mutableMapOf<String, () -> TelegramClient>()

    private fun account(name: String, signedIn: Boolean = true, excluded: Set<Long> = emptySet()): TelegramAccount {
        val session = TelegramSession(
            apiId = 1,
            apiHash = "a hash",
            phoneNumber = "+99500000000",
            directory = sessions.resolve(name),
        )
        if (signedIn) session.recordSignedIn()
        return TelegramAccount(SourceAccount(Source.TELEGRAM, name), session, excluded, onlyChats = emptySet())
    }

    private fun readings(vararg accounts: TelegramAccount) = AccountReadings(
        accounts = accounts.toList(),
        open = { session -> opening.getValue(session.directory.fileName.toString())() },
        plan = plan,
        state = state,
        corpus = BatchWriter(
            conversations = LoggingConversationRepository(log),
            messages = LoggingMessageRepository(log),
            persons = LoggingPersonRepository(log),
            documents = LoggingDocumentRepository(log),
            pictures = LoggingPictureRepository(log),
        ),
        limits = TelegramLimits(betweenPages = Duration.ZERO),
        idle = 10.milliseconds,
    )

    /** Runs the reading until [done], then stops it. A condition that never holds fails the test. */
    private fun AccountReadings.runUntil(done: () -> Boolean): Unit = runBlocking {
        val reading = launch { run() }
        withTimeout(10.seconds) { while (!done()) delay(5.milliseconds) }
        reading.cancelAndJoin()
    }

    private fun session(vararg chats: Long) = ScriptedTelegramClient(
        chats = chats.map {
            TelegramConversation(chatId = it, kind = TelegramConversationKind.GROUP, title = "a group")
        },
        archive = chats.associateWith { chat ->
            listOf(
                TelegramMessage(
                    chatId = chat,
                    messageId = 7,
                    topicId = null,
                    authorId = null,
                    sentAt = Instant.parse("2026-02-01T10:00:00Z"),
                    text = "a line",
                ),
            )
        },
    )

    private fun stored() = log.messages.flatMap { (_, messages) -> messages.map { it.externalId.nativeId } }

    private fun succeeded(name: String) = Pass.Succeeded in passes(name)

    private fun passes(name: String): List<Pass> = state.passesOf[SourceAccount(Source.TELEGRAM, name)].orEmpty()

    @Test
    fun `two accounts are read into one corpus, sharing what the platform numbers once`() {
        opening["main"] = { session(SUPERGROUP, BASIC_GROUP) }
        opening["second"] = { session(SUPERGROUP, BASIC_GROUP) }

        readings(account("main"), account("second"))
            .runUntil { stored().toSet().size >= 3 && stored().count { it == "$SUPERGROUP/7" } >= 2 }

        assertEquals(setOf("$SUPERGROUP/7", "$BASIC_GROUP/7", "$BASIC_GROUP/second/7"), stored().toSet())
        assertEquals(setOf("$SUPERGROUP", "$BASIC_GROUP"), log.conversations.map { it.externalId.nativeId }.toSet())
        assertEquals(setOf("main", "second"), state.accounts?.map { it.name }?.toSet())
    }

    @Test
    fun `what one account keeps out another still reads`() {
        opening["main"] = { session(SUPERGROUP, OTHER_SUPERGROUP) }
        opening["second"] = { session(SUPERGROUP) }

        readings(account("main", excluded = setOf(SUPERGROUP)), account("second"))
            .runUntil { "$SUPERGROUP/7" in stored() && "$OTHER_SUPERGROUP/7" in stored() }

        val main = SourceAccount(Source.TELEGRAM, "main")
        runBlocking {
            assertEquals(null, plan.planFor(main, WorkUnitId("$SUPERGROUP")))
            assertTrue(plan.planFor(main, WorkUnitId("$OTHER_SUPERGROUP")) != null)
        }
    }

    @Test
    fun `an account waiting for a sign-in is reported as itself and holds nobody up`() {
        opening["second"] = { session(SUPERGROUP) }

        readings(account("main", signedIn = false), account("second")).runUntil { succeeded("second") }

        assertEquals(FailureKind.NEEDS_A_PERSON, (passes("main").single() as Pass.Failed).kind)
        assertTrue(passes("second").all { it == Pass.Succeeded })
    }

    @Test
    fun `an account whose session will not open is tried again beside one that reads`() {
        var attempts = 0
        opening["main"] = { if (++attempts < 3) error("the directory is held") else session(OTHER_SUPERGROUP) }
        opening["second"] = { session(SUPERGROUP) }

        readings(account("main"), account("second")).runUntil { succeeded("main") && succeeded("second") }

        assertEquals(
            List(2) { Pass.Failed(FailureKind.UNEXPECTED, "the directory is held") },
            passes("main").filterIsInstance<Pass.Failed>(),
        )
        assertFalse(passes("second").any { it is Pass.Failed })
    }

    @Test
    fun `an account signed out is closed, and read again once signed in, beside one that reads`() {
        val main = account("main")
        val signedOut = RefusedClient(times = Int.MAX_VALUE, session(OTHER_SUPERGROUP))
        val again = session(OTHER_SUPERGROUP)
        val sessions = ArrayDeque(listOf(signedOut, again))
        val openedOn = mutableListOf<String?>()
        opening["main"] = {
            openedOn += main.session.signIn()
            sessions.removeFirst()
        }
        opening["second"] = { session(SUPERGROUP) }

        readings(main, account("second")).runUntil {
            // Only once the first is closed, which is when a sign-in can have the directory.
            if (signedOut.closed && sessions.size == 1) main.session.recordSignedIn()
            succeeded("main") && succeeded("second")
        }

        assertTrue(passes("main").filterIsInstance<Pass.Failed>().all { it.kind == FailureKind.NEEDS_A_PERSON })
        assertEquals(2, openedOn.toSet().size, "The session was opened again on the sign-in that had stopped working.")
        assertFalse(again.closed)
        assertFalse(passes("second").any { it is Pass.Failed })
    }

    @Test
    fun `one refusal while a session connects closes nothing`() {
        val connecting = RefusedClient(times = 1, session(SUPERGROUP))
        opening["main"] = { connecting }

        readings(account("main")).runUntil { succeeded("main") }

        assertFalse(connecting.closed)
    }

    @Test
    fun `a deployment told not to read says so of every account`(): Unit = runBlocking {
        readings(account("main"), account("second")).reportUnread("switched off")

        listOf("main", "second").forEach {
            assertEquals(listOf<Pass>(Pass.Failed(FailureKind.NEEDS_A_PERSON, "switched off")), passes(it))
        }
    }

    @Test
    fun `a session that will not close leaves the others closed`() {
        val last = session(SUPERGROUP)
        val failures = mutableListOf<Exception>()

        closeEach(listOf(AutoCloseable { error("held") }, last), failures::add)

        assertTrue(last.closed)
        assertEquals(1, failures.size)
    }

    @Test
    fun `a store that takes no reports stops no account`() {
        state.fault = IllegalStateException("the store is away")
        opening["main"] = { error("the directory is held") }
        opening["second"] = { session(SUPERGROUP) }

        readings(account("main"), account("second")).runUntil { "$SUPERGROUP/7" in stored() }
    }

    @Test
    fun `a re-read reaches the accounts that list the conversation and opens no session`(): Unit = runBlocking {
        val main = SourceAccount(Source.TELEGRAM, "main")
        val second = SourceAccount(Source.TELEGRAM, "second")
        val shared = WorkUnitId("$SUPERGROUP")
        val own = WorkUnitId("77/second")
        listOf(main to shared, second to shared, second to own).forEach { (account, unit) ->
            plan.reportReached(account, unit, Instant.EPOCH, finished = true)
        }
        val readings = readings(account("main"), account("second"))

        assertEquals(listOf(second), readings.reread(own))
        assertFalse(plan.planFor(second, own)!!.finished)
        assertTrue(plan.planFor(main, shared)!!.finished)

        assertEquals(listOf(main, second), readings.reread(shared))
        assertFalse(plan.planFor(main, shared)!!.finished)
        assertFalse(plan.planFor(second, shared)!!.finished)

        assertFailsWith<UnknownWorkUnit> { readings.reread(WorkUnitId("404")) }
        assertEquals(listOf(main, second), readings.reread(null))
    }

    /** A session the platform refuses for the first [times] it is asked for its conversations. */
    private class RefusedClient(
        private var times: Int,
        private val session: ScriptedTelegramClient,
    ) : TelegramClient by session {
        val closed get() = session.closed

        override suspend fun conversations(): List<TelegramConversation> {
            if (times-- > 0) throw TelegramSignInNeeded("refused")
            return session.conversations()
        }
    }

    private companion object {
        const val BASIC_GROUP = -500L
        const val SUPERGROUP = -1_001_111_111_111L
        const val OTHER_SUPERGROUP = -1_002_222_222_222L
    }
}
