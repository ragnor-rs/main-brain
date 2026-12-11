package io.github.ragnorrs.mainbrain.domain.access

import java.time.Duration
import java.time.Instant

/**
 * Who a session or a code belongs to: the identifier the interface that admitted them knows them by.
 *
 * Opaque here. The bot hands over the sender identifier it already admits, and nothing in this
 * package reads it — it is carried from the code to the session so that a session can say whose it
 * is, and so that a session can be ended without ending everybody's.
 */
@JvmInline
value class Person(val value: String) {
    init {
        require(value.isNotBlank()) { "A sign-in for nobody would be a session anybody holds." }
    }
}

/** A code handed to a person through an interface they are already admitted to. */
data class IssuedCode(val code: String, val expiresAt: Instant)

/** A session a code was traded for, which is what a client off the host presents from then on. */
data class IssuedSession(val token: String, val person: Person, val expiresAt: Instant)

/**
 * What sign-in keeps, and only ever by digest.
 *
 * **A digest rather than the value, for both codes and sessions.** A copy of the store is then not a
 * copy of anybody's way in: a token is a bearer credential, and one read out of a backup or a log of
 * a query would otherwise be usable as it stands.
 *
 * **Nothing is deleted.** A redeemed code and an ended session are marked and kept, which is the
 * rule every table in this store follows, and the one a later reading of who signed in when needs.
 */
interface AccessStore {

    suspend fun keepCode(digest: String, person: Person, expiresAt: Instant)

    /**
     * The person [digest]'s code was issued to, marking it used — or `null` when there is no such
     * code, it has expired, or it was already used.
     *
     * **One step, not a read and then a write.** Two clients presenting the same code at once must
     * not both come away with a session, so the check and the mark have to be one statement.
     */
    suspend fun redeemCode(digest: String, at: Instant): Person?

    suspend fun keepSession(digest: String, person: Person, expiresAt: Instant)

    /** Whose session [digest] is, or `null` when there is none, it has expired, or it was ended. */
    suspend fun sessionHolder(digest: String, at: Instant): Person?

    /** End the session [digest], returning whether there was a live one to end. */
    suspend fun endSession(digest: String, at: Instant): Boolean

    /** End every live session [person] holds, returning how many there were. */
    suspend fun endSessionsOf(person: Person, at: Instant): Int
}

/**
 * Where codes and tokens come from, and how they are digested.
 *
 * A port because both need a cryptographic library, which `:domain` does not hold.
 */
interface Credentials {

    /** [SignIn.CODE_LENGTH] characters drawn uniformly from [SignIn.CODE_ALPHABET]. */
    fun code(): String

    /** A bearer token, long and random, since nobody types it. */
    fun token(): String

    /** A one-way digest of [value], the same every time for the same value. */
    fun digest(value: String): String
}

/**
 * Signing a person in to a client that runs off the host, which therefore cannot hold the shared
 * secret.
 *
 * **The code comes through an interface that already knows who the person is.** The bot admits a
 * fixed set of senders, so a code it asks for is already tied to one of them; the client trades the
 * code for a session and presents the session from then on. There are no passwords to set, rotate
 * or leak, and nobody can sign in who could not already ask the bot.
 *
 * **A code is short-lived and single-use, and a session is long-lived and revocable.** The code is
 * typed by hand, so it is short — eight characters from an alphabet with no look-alikes, about forty
 * bits — and what keeps it safe is that it lives minutes and dies on first use. The session is never
 * typed, so it is long and random, and signing out ends it on the server rather than only in the
 * client.
 *
 * **Who is admitted is asked at every use, not only at sign-in.** [admitted] is the same set the
 * interface issuing codes admits by, so a person taken off it holds a session that admits nothing
 * from then on, and no code is issued for them; and a person can end every session they hold at
 * once, which is how a lost device is cut off.
 */
class SignIn(
    private val store: AccessStore,
    private val credentials: Credentials,
    private val admitted: (Person) -> Boolean,
    private val clock: () -> Instant = Instant::now,
) {

    /** Issue a code for [person], or `null` when they are not admitted. */
    suspend fun code(person: Person): IssuedCode? {
        if (!admitted(person)) return null
        val code = credentials.code()
        val expiresAt = clock().plus(CODE_LIFETIME)
        store.keepCode(credentials.digest(code), person, expiresAt)
        return IssuedCode(code, expiresAt)
    }

    /**
     * Trade [code] for a session, or `null` when it is not a live code.
     *
     * Read the way a person types it: case, spaces and dashes do not matter, which is what lets a
     * code be shown in groups and still be typed back as one word. Why a code was refused is not
     * said — unknown, expired and used all read alike to a caller, which tells somebody guessing
     * nothing.
     */
    suspend fun redeem(code: String): IssuedSession? =
        normalised(code)
            ?.let { store.redeemCode(credentials.digest(it), clock()) }
            ?.let { person -> session(person) }

    /** Whose live session [token] is, or `null` — including where its person is no longer admitted. */
    suspend fun holder(token: String): Person? =
        token.takeIf { it.isNotBlank() }
            ?.let { store.sessionHolder(credentials.digest(it), clock()) }
            ?.takeIf(admitted)

    /** End the session [token], returning whether there was a live one to end. */
    suspend fun signOut(token: String): Boolean =
        token.isNotBlank() && store.endSession(credentials.digest(token), clock())

    /** End every session [person] holds, on every device, returning how many there were. */
    suspend fun signOutEverywhere(person: Person): Int = store.endSessionsOf(person, clock())

    private suspend fun session(person: Person): IssuedSession {
        val token = credentials.token()
        val expiresAt = clock().plus(SESSION_LIFETIME)
        store.keepSession(credentials.digest(token), person, expiresAt)
        return IssuedSession(token, person, expiresAt)
    }

    companion object {

        /** No `0`/`O`, no `1`/`I`/`L`: a code is read off one screen and typed into another. */
        const val CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

        const val CODE_LENGTH = 8

        /** Long enough to switch to the app and type it, short enough that guessing has no time. */
        val CODE_LIFETIME: Duration = Duration.ofMinutes(5)

        /** A month, after which the person asks the bot for a code again. */
        val SESSION_LIFETIME: Duration = Duration.ofDays(30)

        private fun normalised(code: String): String? =
            code.uppercase().filterNot { it == ' ' || it == '-' }
                .takeIf { it.length == CODE_LENGTH && it.all(CODE_ALPHABET::contains) }
    }
}
