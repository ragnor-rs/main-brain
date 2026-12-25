package io.github.ragnorrs.mainbrain.domain.record

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.test.assertFailsWith

/**
 * What an account may be called, which is what keeps its name apart from everything beside it.
 *
 * The name goes into identifiers next to numbers and slashes, and into the names of settings, so a
 * name that could be read as either would make one of them ambiguous.
 */
class SourceAccountTest {

    @Test
    fun `a label of letters, digits and underscores names an account`() {
        listOf("main", "second_2").forEach { assertEquals(it, SourceAccount(Source.TELEGRAM, it).name) }
    }

    @Test
    fun `anything that could be read as a number, a path or nothing is refused`() {
        listOf("", "2nd", "Second", "a/b", "a-b", "+995555000000").forEach {
            assertFailsWith<IllegalArgumentException>("'$it' was accepted") { SourceAccount(Source.TELEGRAM, it) }
        }
    }
}
