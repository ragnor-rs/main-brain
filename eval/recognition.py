"""What recognition made of the fixtures it is scored on, read back from the store.

**From the store, and not through `/answer`.** The answer path shows a commitment only where a
question retrieved it and a shape chose to report it, so a finding read there has been through
retrieval and a model's sense of emphasis on the way — and a commitment nobody stated that no
question happened to reach would not be seen at all. The derived layer is the thing being judged,
so it is read where it is kept. The suite already holds this connection: it seeds the corpus over
it and waits on the derivation marks through it.

**It costs nothing beyond the rebuild.** The fixtures are in the pinned corpus, so the sweep that
derives the corpus for the cases is the sweep that recognises these, and reading the result back
is one query.

**Every finding is read, merged or not, and what is read is the turns under them.** Findings go
on being merged after the pass has marked its records, and nothing the suite waits on says when
that has finished. Which turns carry a commitment is the same before a merge and after it — a
merge moves which finding a turn sits under, never whether it sits under one — so that is what
this returns, and why it does not ask which finding survived.
"""

import json

import psycopg

import corpus
import harness


def expected() -> dict:
    """The conversations scored and the turns that state a commitment, as written."""
    with open(harness.RECOGNITION_FILE, encoding="utf-8") as handle:
        return json.load(handle)


def silent(wanted: dict) -> list[str]:
    """
    The turns of the scored conversations that state no commitment.

    Derived from the corpus rather than listed beside the turns that do, so a turn added to a
    scored conversation is counted on one side or the other without a second list to keep in step.
    """
    stated = set(wanted["commitments"])
    return [
        message["native_id"]
        for message in corpus.load()["messages"]
        if message["conversation"] in wanted["conversations"]
        and message["native_id"] not in stated
    ]


def found(conversations: list[str]) -> list[tuple[str, str]]:
    """
    Every turn a recognised commitment rests on in [conversations], with that commitment's claim.

    Addressed by the conversation's native identifier alone: the fixture mints those and no two
    share one, so the source beside it would only be a second spelling to keep in step.
    """
    with psycopg.connect(harness.store_dsn(), autocommit=True) as connection:
        rows = connection.execute(
            """
            SELECT DISTINCT e.record_native_id, c.claim
              FROM commitment c
              JOIN commitment_evidence e ON e.commitment = c.id
             WHERE c.conversation_native_id = ANY(%s)
               AND c.retired_under IS NULL
             ORDER BY e.record_native_id, c.claim
            """,
            (conversations,),
        ).fetchall()
    return [(turn, claim) for turn, claim in rows]
