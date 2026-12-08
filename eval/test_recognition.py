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

**Each assertion is one model reading of one turn, and the counts are what two runs compare.** A
red names the turn, so it can be read against the instruction recognition was given; the printed
counts are what say whether a reading got worse between two runs.
"""

import pytest

import recognition


@pytest.mark.recognition
@pytest.mark.parametrize("turn", recognition.expected()["commitments"])
def test_stated_commitment_is_recognised(turn, recognised):
    assert turn not in recognised.missed, (
        f"{turn} states a commitment and no recognised commitment rests on it. Every answer that "
        "should report this obligation is now composed without it, and none of the three scores "
        "can see that: there is nothing wrong with what was retrieved, cited or written."
    )


@pytest.mark.recognition
def test_nothing_is_recognised_that_nobody_stated(recognised):
    assert not recognised.invented, (
        f"A commitment was read out of {len(recognised.invented)} of {recognised.silent} turn(s) "
        "that state none: "
        + "; ".join(recognised.invented)
        + ". Each reaches an answer as something somebody owes, fully cited."
    )
