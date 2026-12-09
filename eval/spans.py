"""Find the identifiers a hand-labelled real case names.

    python3 eval/spans.py <words that appear in the message> [<how many>]

A real case that grades retrieval states which spans must come back, and a span is named by an
identifier nobody knows by heart. This prints, for every indexed message whose body holds the
words, its identifier, its day, the conversation it is in and the start of its body — to the
terminal and nowhere else, so labelling a case leaves nothing of the material behind.

**Read inside the serving store's own container**, like the questions of such a run: that store
publishes no port, and this holds no password. `COMPOSE_PROJECT_NAME` names the stack where this
tree is not the one it was deployed from.
"""

import subprocess
import sys

import harness

STORE_SERVICE = "postgres"

# The words arrive as a psql variable and are quoted by psql, never spliced into the statement.
_QUERY = """
SELECT upper(s.record_kind) || '/' || s.record_source || '/' || s.record_native_id
           || '#' || s.ordinal,
       s.source_time::date,
       coalesce(c.name, ''),
       left(regexp_replace(s.body, '\\s+', ' ', 'g'), 120)
FROM span s
LEFT JOIN message m ON m.source = s.record_source AND m.native_id = s.record_native_id
LEFT JOIN conversation c ON c.id = m.conversation_id
WHERE s.body ILIKE '%' || :'words' || '%'
ORDER BY s.source_time DESC
LIMIT :'many'::int;
"""

_INSIDE = (
    'psql -X -q -t -A -F " | " -v ON_ERROR_STOP=1 -v words="$0" -v many="$1" '
    '-U "$POSTGRES_USER" -d "$POSTGRES_DB"'
)


def find(words: str, many: int = 20) -> str:
    """The lines for every indexed message holding [words], newest first, at most [many]."""
    result = subprocess.run(
        ["docker", "compose", "exec", "-T", STORE_SERVICE, "sh", "-c", _INSIDE, words, str(many)],
        cwd=harness.compose_project_dir(),
        input=_QUERY.encode("utf-8"),
        capture_output=True,
        check=False,
    )
    if result.returncode != 0:
        raise SystemExit(
            "Could not read the serving store: "
            + result.stderr.decode("utf-8", "replace").strip()
        )
    return result.stdout.decode("utf-8", "replace").strip()


if __name__ == "__main__":
    if len(sys.argv) not in (2, 3):
        raise SystemExit(__doc__)
    print(find(sys.argv[1], int(sys.argv[2]) if len(sys.argv) == 3 else 20))
