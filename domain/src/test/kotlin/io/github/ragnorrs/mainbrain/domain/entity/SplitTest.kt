package io.github.ragnorrs.mainbrain.domain.entity

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SplitTest {

    private val a = id(1)
    private val b = id(2)
    private val c = id(3)
    private val d = id(4)

    @Test
    fun `two accounts joined directly are parted by their own link`() {
        val link = link(b, into = a)

        assertEquals(Split(link, setOf(b)), Split.between(listOf(link), a, b))
        assertEquals(Split(link, setOf(b)), Split.between(listOf(link), b, a))
    }

    @Test
    fun `two accounts joined through a third are parted at the weaker link`() {
        val strong = link(b, into = a, score = 1.4)
        val weak = link(c, into = a, score = 1.0)

        assertEquals(Split(weak, setOf(c)), Split.between(listOf(strong, weak), b, c))
    }

    @Test
    fun `a cut in the middle of a chain takes everything merged below it`() {
        val top = link(b, into = a, score = 1.0)
        val bottom = link(c, into = b, score = 1.4)
        val beside = link(d, into = b, score = 1.4)

        assertEquals(Split(top, setOf(b, c, d)), Split.between(listOf(top, bottom, beside), a, c))
    }

    @Test
    fun `a link off the path between the two is never the one cut`() {
        val weakest = link(d, into = a, score = 0.1)
        val direct = link(b, into = a, score = 1.4)

        assertEquals(Split(direct, setOf(b)), Split.between(listOf(weakest, direct), a, b))
    }

    @Test
    fun `a tie is settled by the smaller account, whichever is named first`() {
        val links = listOf(link(c, into = a), link(b, into = a))

        assertEquals(b, Split.between(links, b, c)?.cut?.merged)
        assertEquals(b, Split.between(links, c, b)?.cut?.merged)
    }

    @Test
    fun `an account joined later does not move the cut`() {
        val links = listOf(link(b, into = a, score = 1.0), link(c, into = b, score = 1.4))
        val before = Split.between(links, a, c)?.cut

        assertEquals(before, Split.between(links + link(a, into = d, score = 0.1), a, c)?.cut)
    }

    @Test
    fun `accounts not held as one human have nothing to cut`() {
        val links = listOf(link(b, into = a), link(d, into = c))

        assertNull(Split.between(links, b, d))
        assertNull(Split.between(links, a, a))
        assertNull(Split.between(emptyList(), a, b))
    }

    @Test
    fun `a cycle ends rather than being followed for ever`() {
        assertNull(Split.between(listOf(link(b, into = a), link(a, into = b)), a, c))
    }

    private fun id(low: Long) = EntityId(UUID(0, low))

    private fun link(merged: EntityId, into: EntityId, score: Double = 1.2) =
        MergeLink(merged = merged, canonical = into, score = score, signals = emptyList())
}
