package io.github.ragnorrs.mainbrain.domain.access

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertNotNull

class SignInTest {

    private var now: Instant = Instant.parse("2031-01-01T00:00:00Z")

    private val store = InMemoryAccessStore()

    private val person = Person("421")

    private val admitted = mutableSetOf(person, Person("422"))

    private val signIn = SignIn(store, CountingCredentials(), admitted = { it in admitted }, clock = { now })

    @Test
    fun `a code is traded once for a session that names its person`(): Unit = runBlocking {
        val issued = assertNotNull(signIn.code(person))

        val session = assertNotNull(signIn.redeem(issued.code))

        assertEquals(person, session.person)
        assertEquals(person, signIn.holder(session.token))
        assertNull(signIn.redeem(issued.code)) {
            "A code that worked once must not work again, or one read over a shoulder is a second way in."
        }
    }

    @Test
    fun `a code is read the way a person types it`(): Unit = runBlocking {
        val issued = assertNotNull(signIn.code(person))
        val typed = issued.code.lowercase().chunked(4).joinToString("-")

        assertNotNull(signIn.redeem(typed))
    }

    @Test
    fun `a code past its lifetime is refused`(): Unit = runBlocking {
        val issued = assertNotNull(signIn.code(person))
        now = now.plus(SignIn.CODE_LIFETIME)

        assertNull(signIn.redeem(issued.code))
    }

    @Test
    fun `a code nobody issued gets nothing, and neither does one that cannot be a code`(): Unit = runBlocking {
        assertNull(signIn.redeem("ABCDEFGH"))
        assertNull(signIn.redeem(""))
        assertNull(signIn.redeem("0O1IL0O1"))
    }

    @Test
    fun `the store keeps digests and never the code or the token`(): Unit = runBlocking {
        val issued = assertNotNull(signIn.code(person))
        val session = assertNotNull(signIn.redeem(issued.code))

        assertFalse(issued.code in store.codes.keys)
        assertFalse(session.token in store.sessions.keys)
    }

    @Test
    fun `a session past its lifetime, or signed out, has no holder`(): Unit = runBlocking {
        val first = assertNotNull(signIn.redeem(assertNotNull(signIn.code(person)).code))
        val second = assertNotNull(signIn.redeem(assertNotNull(signIn.code(person)).code))
        assertNotEquals(first.token, second.token)

        assertTrue(signIn.signOut(first.token))
        assertNull(signIn.holder(first.token))
        assertEquals(person, signIn.holder(second.token)) {
            "Signing out on one device ends that session and no other."
        }
        assertFalse(signIn.signOut(first.token)) { "There is no live session left to end." }

        now = now.plus(SignIn.SESSION_LIFETIME)
        assertNull(signIn.holder(second.token))
    }

    @Test
    fun `nobody outside the admitted set is issued a code`(): Unit = runBlocking {
        assertNull(signIn.code(Person("999")))
        assertTrue(store.codes.isEmpty())
    }

    @Test
    fun `a person taken off the admitted set holds a session that admits nothing`(): Unit = runBlocking {
        val session = assertNotNull(signIn.redeem(assertNotNull(signIn.code(person)).code))

        admitted -= person

        assertNull(signIn.holder(session.token))
    }

    @Test
    fun `signing out everywhere ends every session of that person and nobody else's`(): Unit = runBlocking {
        val first = assertNotNull(signIn.redeem(assertNotNull(signIn.code(person)).code))
        val second = assertNotNull(signIn.redeem(assertNotNull(signIn.code(person)).code))
        val other = assertNotNull(signIn.redeem(assertNotNull(signIn.code(Person("422"))).code))

        assertEquals(2, signIn.signOutEverywhere(person))

        assertNull(signIn.holder(first.token))
        assertNull(signIn.holder(second.token))
        assertEquals(Person("422"), signIn.holder(other.token))
    }

    @Test
    fun `a blank token has no holder and ends nothing`(): Unit = runBlocking {
        assertNull(signIn.holder(""))
        assertFalse(signIn.signOut(""))
    }
}

/** Distinct valid codes and tokens in sequence, and a digest that is plainly not the value. */
class CountingCredentials : Credentials {

    private var issued = 0

    override fun code(): String {
        val n = ++issued
        return (0 until SignIn.CODE_LENGTH)
            .map { SignIn.CODE_ALPHABET[(n * SignIn.CODE_LENGTH + it) % SignIn.CODE_ALPHABET.length] }
            .joinToString("")
    }

    override fun token(): String = "token-${++issued}"

    override fun digest(value: String): String = "digest:" + value.reversed()
}

/** The store as a pair of maps, holding exactly what the real one holds. */
class InMemoryAccessStore : AccessStore {

    data class Kept(val person: Person, val expiresAt: Instant, var closedAt: Instant? = null)

    val codes = mutableMapOf<String, Kept>()

    val sessions = mutableMapOf<String, Kept>()

    override suspend fun keepCode(digest: String, person: Person, expiresAt: Instant) {
        codes[digest] = Kept(person, expiresAt)
    }

    override suspend fun redeemCode(digest: String, at: Instant): Person? =
        codes[digest]?.takeIf { it.closedAt == null && at < it.expiresAt }?.also { it.closedAt = at }?.person

    override suspend fun keepSession(digest: String, person: Person, expiresAt: Instant) {
        sessions[digest] = Kept(person, expiresAt)
    }

    override suspend fun sessionHolder(digest: String, at: Instant): Person? =
        sessions[digest]?.takeIf { it.closedAt == null && at < it.expiresAt }?.person

    override suspend fun endSession(digest: String, at: Instant): Boolean =
        sessions[digest]?.takeIf { it.closedAt == null }?.also { it.closedAt = at } != null

    override suspend fun endSessionsOf(person: Person, at: Instant): Int =
        sessions.values.filter { it.person == person && it.closedAt == null }.onEach { it.closedAt = at }.size
}
