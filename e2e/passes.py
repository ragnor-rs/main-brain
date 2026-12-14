"""Whether recognition has caught up, read off the backend's own account of its sweeps.

**What a deploy asks before it runs the cases that need the derived layer.** A request that names
nobody is answered from what recognition derived and from nothing else, so on a store recognition
has not reached it comes back as having nothing to answer from — the reply every failure on the
answer path renders as. The index pass being caught up says nothing about that: it writes spans,
and the commitments such a request reads are written by a different pass, a model call and often a
provider's batch turnaround later.

**Read from the `pass-state` line, which is the pass's own statement.** A sweep of recognition
ends by saying what each of its stages still owes, and a second definition of owed kept here is
how a working pass comes to look stalled. `PassState` in the backend is what writes the line and
`PassStateTest` pins its form; the evaluation set's corpus wait reads the same line for its own
store.

**Two sweeps, not one, because a sweep says when it ended and not when it began.** The caller hands
over the backend's log from the moment the corpus was seen standing still. Each stage reads what it
owes as it starts, so the first sweep to end after that moment may have begun before the last
records arrived and owe nothing for want of having seen them. The one after it began later than
the first ended, so it saw them all.

Run as a script it reads that log on standard input, prints one line saying where recognition
stands, and exits with the status [EXITS] gives the verdict.
"""

import json
import sys

#: What the backend's line carries ahead of its JSON, which is `PassState.MARKER`.
MARK = "pass-state"

#: How many sweeps have to have ended in the log before the last one is believed.
SWEEPS = 2

#: The last of at least [SWEEPS] sweeps owes nothing in any stage.
DRAINED = "drained"
#: A stage still owes work and nothing stops it, so a later sweep may find it done.
OWED = "owed"
#: A stage owes work the day's allowance will not let it do, in two sweeps running.
STOPPED = "stopped"
#: Too few sweeps of recognition have ended in the log handed over to say.
UNSEEN = "unseen"

#: The exit status each verdict leaves, so a shell can branch without parsing the line.
#:
#: **None of them is one or two**, which are what an interpreter that failed to start or a reader
#: that raised leaves behind. A caller waiting on [OWED] must not wait on a crash.
EXITS = {DRAINED: 0, OWED: 10, UNSEEN: 11, STOPPED: 12}


def sweeps(lines) -> list[list[dict]]:
    """The stages each sweep of recognition ended on, oldest first.

    **A line that merely contains the mark is not one**, for the reason the evaluation set's own
    reader gives: the backend logs an unreadable model reply verbatim, and a reply carrying the
    mark's text must not be parsed. Nor is a payload that does not parse raised on — the log is
    the backend's, and one truncated line must not turn a wait into a failure. A stage that is not
    an object is dropped for the same reason.
    """
    found = []
    for line in lines:
        _, mark, state = line.partition(MARK)
        state = state.lstrip()
        if not mark or not state.startswith("{"):
            continue
        try:
            sweep = json.loads(state)
        except ValueError:
            continue
        if isinstance(sweep, dict) and sweep.get("pass") == "recognition":
            stages = sweep.get("stages")
            found.append([stage for stage in stages if isinstance(stage, dict)]
                         if isinstance(stages, list) else [])
    return found


def standing(lines) -> tuple[str, str]:
    """Where recognition stands, and the detail a deploy prints beside it.

    **Stopped in two sweeps running, not one**, for the reason the evaluation corpus gives: a sweep
    is held to the day it began in, so one spanning midnight reports a stage stopped that the next
    sweep carries on with.
    """
    seen = sweeps(lines)
    if not seen:
        return UNSEEN, "no sweep of recognition has ended since the corpus stood still"
    last = seen[-1]
    owing = [stage for stage in last if stage.get("owed")]
    if not owing:
        if len(seen) < SWEEPS:
            return UNSEEN, (
                "one sweep of recognition has ended since the corpus stood still, and it may "
                "have begun before that"
            )
        return DRAINED, "every stage has caught up"
    detail = ", ".join(f"{stage.get('stage')} owes {stage.get('owed')}" for stage in owing)
    before = {
        stage.get("stage")
        for stage in (seen[-2] if len(seen) > 1 else [])
        if stage.get("stopped_by_the_day")
    }
    if any(stage.get("stopped_by_the_day") and stage.get("stage") in before for stage in owing):
        return STOPPED, f"{detail}, and the day's allowance has stopped it"
    return OWED, detail


if __name__ == "__main__":
    verdict, why = standing(sys.stdin)
    print(f"{verdict}: {why}")
    sys.exit(EXITS[verdict])
