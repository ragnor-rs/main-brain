package io.github.ragnorrs.mainbrain.data

import io.github.ragnorrs.mainbrain.domain.access.SignIn
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SecureCredentialsTest {

    private val credentials = SecureCredentials()

    @Test
    fun `a code is drawn from the alphabet at the declared length`() {
        repeat(100) {
            val code = credentials.code()
            assertEquals(SignIn.CODE_LENGTH, code.length)
            assertTrue(code.all(SignIn.CODE_ALPHABET::contains)) { "$code holds a character outside the alphabet." }
        }
    }

    @Test
    fun `tokens do not repeat and are long`() {
        val tokens = List(100) { credentials.token() }

        assertEquals(tokens.size, tokens.toSet().size)
        assertTrue(tokens.all { it.length >= 43 }) { "A token shorter than 256 bits encoded is a guessable one." }
    }

    @Test
    fun `a digest is stable, and is not the value`() {
        assertEquals(credentials.digest("abc"), credentials.digest("abc"))
        assertNotEquals("abc", credentials.digest("abc"))
        assertNotEquals(credentials.digest("abc"), credentials.digest("abd"))
    }
}
