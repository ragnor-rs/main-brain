"""Whether recognition found the commitments that were stated, and only those.

**Apart from the three scores, because all three can be perfect over a derived layer that is
wrong.** An answer reporting a commitment nobody made retrieves the turn it was read from, cites
it, and says what the finding says — so retrieval, grounding and the prose each pass. What was
wrong happened before any question was asked, and this is the only check that reads it there.

**Two failures, asserted separately.** A stated commitment that was not recognised leaves an
obligation out of every answer that should carry it. A commitment read out of a turn that states
none puts one in, and sends a reader after work nobody undertook. Neither redeems the other, so
neither is averaged with it.

The fixtures hold both sides: conversations where undertakings sit among turns that state none,
and conversations that state none at all. Which turn is which is in `fixtures/recognition.json`
and nowhere the stack reads.

**Each count is held to an allowance and not to nought, because a reading is not the same twice.**
Two sweeps over these turns disagreed about the borderline ones, in both directions, so an
assertion per turn goes red on variance and says nothing about whether recognition got worse.
The allowance is the worst each count has been seen at, kept beside the labels; a run past it has
misread more than any sweep so far, which is the regression. Every misread turn is in the run's
summary whether or not the run fails, since which turns they were is what a reader acts on.
"""

import pytest


@pytest.mark.recognition
def test_stated_commitments_missed_within_allowance(recognised):
    assert len(recognised.missed) <= recognised.allowed_missed, (
        f"{len(recognised.missed)} of {recognised.stated} turn(s) that state a commitment have "
        f"none resting on them, past the {recognised.allowed_missed} allowed: "
        + ", ".join(recognised.missed)
        + ". Every answer that should report one of these obligations is composed without it, "
        "and none of the three scores can see that."
    )


@pytest.mark.recognition
def test_commitments_invented_within_allowance(recognised):
    assert len(recognised.invented) <= recognised.allowed_invented, (
        f"A commitment was read out of {len(recognised.invented)} of {recognised.silent} turn(s) "
        f"that state none, past the {recognised.allowed_invented} allowed: "
        + "; ".join(recognised.invented)
        + ". Each reaches an answer as something somebody owes, fully cited."
    )
