package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.domain.access.Person
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

class AccessStoreTest {

    private val store = JdbcAccessStore(StoreRig.database)

    private val now: Instant = Instant.parse("2031-01-01T00:00:00Z")

    private val person = Person("421")

    /** The rig's store is shared and never emptied, so every case keeps digests of its own. */
    private fun digest() = UUID.randomUUID().toString()

    @Test
    fun `a code is redeemed once and names its person`(): Unit = runBlocking {
        val code = digest()
        store.keepCode(code, person, now.plus(5, ChronoUnit.MINUTES))

        assertEquals(person, store.redeemCode(code, now))
        assertNull(store.redeemCode(code, now)) { "A used code is marked, so it cannot be used again." }
    }

    @Test
    fun `two requests racing on one code get one session between them`(): Unit = runBlocking {
        val code = digest()
        store.keepCode(code, person, now.plus(5, ChronoUnit.MINUTES))

        val redeemed = List(8) { async { store.redeemCode(code, now) } }.awaitAll()

        assertEquals(1, redeemed.count { it != null })
    }

    @Test
    fun `an expired code and an unknown one are both refused`(): Unit = runBlocking {
        val code = digest()
        store.keepCode(code, person, now)

        assertNull(store.redeemCode(code, now)) { "A code is live strictly before its expiry." }
        assertNull(store.redeemCode(digest(), now))
    }

    @Test
    fun `ending every session of one person ends theirs and nobody else's`(): Unit = runBlocking {
        val leaving = Person("leaving-" + digest())
        val staying = Person("staying-" + digest())
        val first = digest()
        val second = digest()
        val other = digest()
        store.keepSession(first, leaving, now.plus(30, ChronoUnit.DAYS))
        store.keepSession(second, leaving, now.plus(30, ChronoUnit.DAYS))
        store.keepSession(other, staying, now.plus(30, ChronoUnit.DAYS))

        assertEquals(2, store.endSessionsOf(leaving, now))

        assertNull(store.sessionHolder(first, now))
        assertNull(store.sessionHolder(second, now))
        assertEquals(staying, store.sessionHolder(other, now))
        assertEquals(0, store.endSessionsOf(leaving, now)) { "Nothing is left to end." }
    }

    @Test
    fun `a session has a holder until it expires or is ended`(): Unit = runBlocking {
        val kept = digest()
        val ended = digest()
        store.keepSession(kept, person, now.plus(30, ChronoUnit.DAYS))
        store.keepSession(ended, person, now.plus(30, ChronoUnit.DAYS))

        assertTrue(store.endSession(ended, now))
        assertFalse(store.endSession(ended, now)) { "An ended session has nothing left to end." }

        assertNull(store.sessionHolder(ended, now))
        assertEquals(person, store.sessionHolder(kept, now)) { "Ending one session ends no other." }
        assertNull(store.sessionHolder(kept, now.plus(30, ChronoUnit.DAYS)))
    }
}
