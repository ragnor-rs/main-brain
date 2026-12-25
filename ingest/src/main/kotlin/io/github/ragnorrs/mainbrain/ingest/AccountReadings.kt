package io.github.ragnorrs.mainbrain.ingest

import io.github.ragnorrs.mainbrain.domain.BackfillPlanRepository
import io.github.ragnorrs.mainbrain.domain.FailureKind
import io.github.ragnorrs.mainbrain.domain.IngestStateRepository
import io.github.ragnorrs.mainbrain.domain.Pass
import io.github.ragnorrs.mainbrain.domain.record.Source
import io.github.ragnorrs.mainbrain.domain.record.SourceAccount
import io.github.ragnorrs.mainbrain.domain.record.UnknownWorkUnit
import io.github.ragnorrs.mainbrain.domain.record.WorkUnitId
import io.github.ragnorrs.mainbrain.ingest.config.TelegramAccount
import io.github.ragnorrs.mainbrain.ingest.source.telegram.ExcludedConversations
import io.github.ragnorrs.mainbrain.ingest.source.telegram.TelegramClient
import io.github.ragnorrs.mainbrain.ingest.source.telegram.TelegramLimits
import io.github.ragnorrs.mainbrain.ingest.source.telegram.TelegramSession
import io.github.ragnorrs.mainbrain.ingest.source.telegram.TelegramSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Every configured account, read at the same time into one corpus.
 *
 * **Each account has a coroutine, a session and a scheduler of its own.** An account waiting for a
 * sign-in, one sitting out a stated wait and one whose session will not open are each a reason for
 * that account to stand still and for no other to. One scheduler over all of them would ask them in
 * turn, so a request that hangs for one would hold up the rest.
 *
 * **What they share is the store.** They write through one [BatchWriter], which takes one batch at
 * a time, and each reports under its own [SourceAccount].
 *
 * [open] is handed in rather than named, so the isolation can be asserted without a session.
 */
@Suppress("LongParameterList")
internal class AccountReadings(
    private val accounts: List<TelegramAccount>,
    private val open: (TelegramSession) -> TelegramClient,
    private val plan: BackfillPlanRepository,
    private val state: IngestStateRepository,
    private val corpus: BatchWriter,
    private val limits: TelegramLimits,
    private val idle: Duration = Scheduler.DEFAULT_IDLE,
) {

    private val log = LoggerFactory.getLogger(AccountReadings::class.java)

    /**
     * Read every account until cancelled.
     *
     * An ordinary scope and not a supervising one. Each account catches its own exceptions, so what
     * is left to end this is an error of the virtual machine's — and the honest answer to one is a
     * process that ends and is started again, rather than one account silently dead beside others
     * that look well.
     */
    suspend fun run(): Unit = coroutineScope {
        bestEffort("which accounts are read") {
            state.reportAccounts(Source.TELEGRAM, accounts.map { it.account }.toSet())
        }
        accounts.forEach { account -> launch { read(account) } }
    }

    /**
     * Reopen [unit] for every account whose plan holds it, or everything when it is `null`.
     *
     * A conversation several accounts read is read again by each of them, because each may be the
     * one that can see what is missing. An account that never listed it is passed over; a unit no
     * account lists is refused, since the alternative is a re-read reported and never performed.
     *
     * @return the accounts that will read it again.
     */
    suspend fun reread(unit: WorkUnitId?): List<SourceAccount> {
        val asked = accounts.filter { account ->
            try {
                source(account, lazy { error("A re-read opens no session.") }).reread(unit)
                true
            } catch (ignored: UnknownWorkUnit) {
                false
            }
        }
        if (asked.isEmpty() && unit != null) throw UnknownWorkUnit(unit)
        return asked.map { it.account }
    }

    /** Say of every account that a person is needed, for a deployment told to read none of them. */
    suspend fun reportUnread(note: String) = accounts.forEach { report(it, FailureKind.NEEDS_A_PERSON, note) }

    /**
     * Read one account for as long as the process lives, over as many sign-ins as that takes.
     *
     * A session the platform stops accepting is closed and its next sign-in waited for, as the first
     * one was. Holding it open would hold the directory the sign-in needs, and the only way through
     * would be to stop the process — and with it every other account.
     */
    private suspend fun read(account: TelegramAccount) {
        var openedOn: String? = null
        while (true) {
            openedOn = awaitSignIn(account, openedOn)
            val client = opened(account)
            readUntilSignedOut(account, client)
            withContext(Dispatchers.IO) {
                closeEach(listOf(client)) { log.warn("Could not close the session of {}.", account.account, it) }
            }
        }
    }

    /**
     * Read until the platform has asked for a sign-in in two sweeps running.
     *
     * Two and not one, because a session that is still connecting can be refused once and be fine by
     * the next sweep, and closing it would ask a person for nothing. No batch is lost by leaving: the
     * source is asked only once its last one is stored.
     */
    private suspend fun readUntilSignedOut(account: TelegramAccount, client: TelegramClient) {
        val source = source(account, lazyOf(client))
        var refusals = 0
        Scheduler(streams = listOf(source), corpus = corpus, state = state, idle = idle).run {
            refusals = if (source.needsSignIn) refusals + 1 else 0
            refusals == REFUSALS_BEFORE_CLOSING
        }
    }

    private fun source(account: TelegramAccount, client: Lazy<TelegramClient>) = TelegramSource(
        account = account.account,
        client = client,
        plan = plan,
        state = state,
        excluded = ExcludedConversations(account.excludedChats, account.onlyChats),
        limits = limits,
    )

    /**
     * Wait until somebody has signed this account in, saying so once in both places that can be
     * read. A sign-in the account was already opened on, [previous], is one that has stopped working.
     *
     * Reported to the store as well as to the log, because the two are read by different people:
     * health is what a reader of the system asks, and the log is what whoever is at the machine
     * sees. Reported once rather than on every check — a row that says a person is needed does
     * not become truer for being written every five seconds.
     *
     * @return the sign-in to open the session on.
     */
    private suspend fun awaitSignIn(account: TelegramAccount, previous: String?): String {
        fun signIn() = account.session.signIn()?.takeIf { it != previous }
        signIn()?.let { return it }
        val name = account.account.name
        log.warn(
            "No working Telegram session for the account {}, so it is not being read. Mint one with " +
                "`docker compose run --rm ingest login {}`; its reading will start by itself when " +
                "it lands. Nothing here signs in, and nothing here holds its session directory " +
                "while it waits. A session already signed in but unrecorded here needs the same " +
                "command, which recognises it and spends no sign-in attempt.",
            name,
            name,
        )
        val note = if (previous == null) "no session has been signed in on this machine" else SIGNED_OUT
        report(account, FailureKind.NEEDS_A_PERSON, note)
        while (true) {
            signIn()?.let {
                log.info("The account {} has been signed in. Starting to read it.", name)
                return it
            }
            delay(minOf(SIGN_IN_POLL, idle))
        }
    }

    /**
     * This account's session, tried again until it opens.
     *
     * Off the event loop, because opening loads a compiled library and blocks. Tried again rather
     * than given up on: the likely causes are a directory another process still holds and a network
     * that is not up yet, and both end by themselves.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun opened(account: TelegramAccount): TelegramClient {
        while (true) {
            try {
                return withContext(Dispatchers.IO) { open(account.session) }
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                log.warn("Could not open the session of {}; trying again.", account.account, failure)
                report(account, FailureKind.UNEXPECTED, failure.message)
                delay(idle)
            }
        }
    }

    private suspend fun report(account: TelegramAccount, kind: FailureKind, note: String?) =
        bestEffort("the state of ${account.account}") { state.recordPass(account.account, Pass.Failed(kind, note)) }

    /**
     * Write a note about the reading, and carry on if the store will not take it.
     *
     * The rule the rest of the reporting follows: no account stops being read to protect a report
     * about it.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun bestEffort(what: String, write: suspend () -> Unit) {
        try {
            write()
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            log.warn("Could not record {}; the reading continues.", what, failure)
        }
    }

    private companion object {
        /**
         * How often to look for a session.
         *
         * A file check costs nothing, so this is about how long somebody waits after the sign-in
         * before the log says anything — not about load.
         */
        val SIGN_IN_POLL: Duration = 5.seconds

        /** See [readUntilSignedOut]. */
        const val REFUSALS_BEFORE_CLOSING = 2

        const val SIGNED_OUT = "the platform no longer accepts this session, and it has to be signed in again"
    }
}
