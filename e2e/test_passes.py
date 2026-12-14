"""That the deploy's reading of recognition tells a pass that has caught up from one that has not.

Hermetic: every case here hands the reader lines of the form the backend logs and reads the
verdict back. It needs no account, no stack and no corpus, so it carries none of the markers and
runs in CI — which matters because the reader decides whether a deploy asks the cases that need
the derived layer, and a reader that called everything caught up would put back the red it exists
to prevent.
"""

import json

import passes


def _sweep(recognition: dict[str, int], stopped: tuple[str, ...] = ()) -> str:
    """One `pass-state` line as the backend writes it, with its logger's prefix."""
    stages = [
        {"stage": stage, "owed": owed, "stopped_by_the_day": stage in stopped}
        for stage, owed in recognition.items()
    ]
    return (
        "[worker-1] INFO backend.DerivedPasses - pass-state "
        + json.dumps({"pass": "recognition", "stages": stages})
    )


CAUGHT_UP = _sweep({"identity": 0, "inference": 0, "collapse": 0, "closure": 0})
BEHIND = _sweep({"identity": 0, "inference": 4, "collapse": 0, "closure": 0})
OUT_OF_ALLOWANCE = _sweep({"identity": 0, "inference": 4}, stopped=("inference",))


def test_a_sweep_owing_nothing_is_read_as_caught_up():
    assert passes.standing([BEHIND, CAUGHT_UP])[0] == passes.DRAINED


def test_one_sweep_owing_nothing_is_not_yet_believed():
    """The first sweep to end may have begun before the last records arrived."""
    verdict, why = passes.standing([CAUGHT_UP])
    assert verdict == passes.UNSEEN
    assert "one sweep" in why
    assert passes.standing([CAUGHT_UP, CAUGHT_UP])[0] == passes.DRAINED


def test_the_last_sweep_decides_and_not_an_earlier_one():
    """A pass that caught up and then fell behind is behind, which is a corpus still filling."""
    verdict, why = passes.standing([CAUGHT_UP, BEHIND])
    assert verdict == passes.OWED
    assert "inference owes 4" in why


def test_a_log_with_no_sweep_in_it_is_not_read_as_caught_up():
    """Nothing said is not nothing owed: a sweep that has not ended yet has reported no stage."""
    assert passes.standing([])[0] == passes.UNSEEN
    another = "[worker-1] INFO backend.DerivedPasses - indexing has caught up."
    assert passes.standing([another])[0] == passes.UNSEEN


def test_another_pass_s_state_is_not_read_as_recognition_s():
    other = "x - pass-state " + json.dumps({"pass": "index", "stages": []})
    assert passes.standing([other])[0] == passes.UNSEEN


def test_a_line_that_does_not_parse_is_passed_over():
    assert passes.standing(["x - pass-state {not json", BEHIND, CAUGHT_UP])[0] == passes.DRAINED
    assert passes.standing(["x - pass-state {not json"])[0] == passes.UNSEEN


def test_a_line_that_only_mentions_the_mark_is_not_a_sweep():
    """The backend logs an unreadable model reply verbatim, and one can carry the mark's text."""
    quoted = "x - the reply read: pass-state is what the sweep ends on"
    assert passes.standing([quoted])[0] == passes.UNSEEN


def test_a_stage_that_is_not_an_object_does_not_raise():
    odd = "x - pass-state " + json.dumps({"pass": "recognition", "stages": ["inference", 4]})
    assert passes.standing([odd, odd])[0] == passes.DRAINED
    assert passes.standing(["x - pass-state " + json.dumps({"pass": "recognition"})])[0] == (
        passes.UNSEEN
    )


def test_a_stage_the_allowance_stopped_twice_running_is_not_waited_for():
    assert passes.standing([OUT_OF_ALLOWANCE, OUT_OF_ALLOWANCE])[0] == passes.STOPPED


def test_a_stage_stopped_in_one_sweep_only_is_still_waited_for():
    """A sweep spanning midnight reports a stop the next one, on a fresh allowance, carries on."""
    assert passes.standing([BEHIND, OUT_OF_ALLOWANCE])[0] == passes.OWED


def test_every_verdict_has_an_exit_status_of_its_own():
    assert set(passes.EXITS) == {passes.DRAINED, passes.OWED, passes.UNSEEN, passes.STOPPED}
    assert len(set(passes.EXITS.values())) == len(passes.EXITS)
    assert passes.EXITS[passes.DRAINED] == 0


def test_no_verdict_shares_a_status_with_a_reader_that_failed():
    """One and two are what a crash and an interpreter that did not start leave behind."""
    assert not {1, 2}.intersection(passes.EXITS.values())
