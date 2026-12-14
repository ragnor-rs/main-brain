package io.github.ragnorrs.mainbrain.backend

import io.github.ragnorrs.mainbrain.domain.Deriver
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The pass-state line, as `eval/`'s corpus wait and the deploy's `e2e/passes.py` parse it.
 *
 * A format test and not a logging test, for the reason [LoggedAnswerTraceTest] gives: the wait finds
 * the marker and reads three keys per stage, and a change to any of them breaks a gate that runs
 * nowhere near CI — so the string is asserted literally rather than rebuilt from the code under test.
 */
class PassStateTest {

    @Test
    fun `a sweep is one marked line naming every stage in the order it ran`() {
        val line = PassState.line(
            Deriver.RECOGNITION,
            listOf(
                StageEnded("inference", owed = 0, stoppedByTheDay = false),
                StageEnded("collapse", owed = 42, stoppedByTheDay = true),
                StageEnded("closure", owed = 29, stoppedByTheDay = false),
            ),
        )

        assertEquals(
            "pass-state {\"pass\":\"recognition\",\"stages\":[" +
                """{"stage":"inference","owed":0,"stopped_by_the_day":false},""" +
                """{"stage":"collapse","owed":42,"stopped_by_the_day":true},""" +
                """{"stage":"closure","owed":29,"stopped_by_the_day":false}""" +
                "]}",
            line,
        )
    }
}
