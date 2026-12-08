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

**Only survivors are read.** A finding merged into another names the one that survived and hands
it its evidence, so counting both would count one obligation twice — and call the second copy
invented wherever the survivor is the one carrying the listed turn.
"""

import json

import psycopg

import harness


def expected() -> dict:
    """The conversations scored and the turns that state a commitment, as written."""
    with open(harness.RECOGNITION_FILE, encoding="utf-8") as handle:
        return json.load(handle)


def found(conversations: list[str]) -> list[tuple[str, list[str]]]:
    """
    Every surviving commitment recognised in [conversations], as its claim and the turns behind it.

    Addressed by the conversation's native identifier alone: the fixture mints those and no two
    share one, so the source beside it would only be a second spelling to keep in step.
    """
    with psycopg.connect(harness.store_dsn(), autocommit=True) as connection:
        rows = connection.execute(
            """
            SELECT c.claim, array_agg(e.record_native_id ORDER BY e.source_time, e.record_native_id)
              FROM commitment c
              JOIN commitment_evidence e ON e.commitment = c.id
             WHERE c.superseded_by IS NULL
               AND c.conversation_native_id = ANY(%s)
             GROUP BY c.id, c.claim
             ORDER BY min(e.source_time), c.id
            """,
            (conversations,),
        ).fetchall()
    return [(claim, list(turns)) for claim, turns in rows]
