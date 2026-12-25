package io.github.ragnorrs.mainbrain.backend

import io.github.ragnorrs.mainbrain.domain.privacy.Counted
import io.github.ragnorrs.mainbrain.domain.privacy.MarkKind
import kotlin.test.Test
import kotlin.test.assertEquals

/** The line each call to the model leaves: how much was replaced, by kind. */
class MarkLineTest {

    @Test
    fun `it says every kind, the ones there were none of included`() {
        val counted = Counted(mapOf(MarkKind.PERSON to 3, MarkKind.WORD to 12), unissued = 1)

        assertEquals(
            "Replaced before the model was asked: people 3, emails 0, phones 0, links 0, unknown words 12. " +
                "Marks it returned that were never issued: 1.",
            markLine(counted),
        )
    }
}
