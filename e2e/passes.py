"""Whether recognition has caught up, read off the backend's own account of its sweeps.

**What a deploy asks before it runs the cases that need the derived layer.** A request that names
nobody is answered from what recognition derived and from nothing else, so on a store recognition
has not reached it comes back as having nothing to answer from — the reply every failure on the
answer path renders as. The index pass being caught up says nothing about that: it writes spans,
and the commitments such a request reads are written by a different pass, a model call and often a
provider's batch turnaround later.

**Read from the `pass-state` line, which is the pass's own statement.** A sweep of recognition
ends by saying what each of its stages still owes, and a second definition of owed kept here is
how a working pass comes to look stalled. The caller hands over the backend's log from the moment
the index was seen caught up, so a sweep that ended before the corpus stopped growing is not read
as one that saw all of it.

Run as a script it reads that log on standard input, prints one line saying where recognition
stands, and exits with the status [EXITS] gives the verdict.
"""

import json
import sys

#: What opens the JSON a sweep ends on, in the backend's log line.
MARK = "pass-state "

#: Every stage of the last sweep owes nothing.
DRAINED = "drained"
#: A stage still owes work and nothing stops it, so a later sweep may find it done.
OWED = "owed"
#: A stage owes work the day's allowance will not let it do, in two sweeps running.
STOPPED = "stopped"
#: No sweep of recognition has ended in the log handed over.
UNSEEN = "unseen"

#: The exit status each verdict leaves, so a shell can branch without parsing the line.
EXITS = {DRAINED: 0, OWED: 1, UNSEEN: 3, STOPPED: 4}


def sweeps(lines) -> list[list[dict]]:
    """The stages each sweep of recognition ended on, oldest first.

    A line that carries the mark and does not parse is passed over rather than raised on: the log
    is the backend's, and one truncated line must not turn a wait into a failure.
    """
    found = []
    for line in lines:
        _, mark, state = line.partition(MARK)
        if not mark:
            continue
        try:
            sweep = json.loads(state)
        except ValueError:
            continue
        if isinstance(sweep, dict) and sweep.get("pass") == "recognition":
            found.append(sweep.get("stages") or [])
    return found


def standing(lines) -> tuple[str, str]:
    """Where recognition stands, and the detail a deploy prints beside it.

    **Stopped in two sweeps running, not one**, for the reason the evaluation corpus gives: a sweep
    is held to the day it began in, so one spanning midnight reports a stage stopped that the next
    sweep carries on with.
    """
    seen = sweeps(lines)
    if not seen:
        return UNSEEN, "no sweep of recognition has ended since the index caught up"
    last = seen[-1]
    owing = [stage for stage in last if stage.get("owed")]
    if not owing:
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
