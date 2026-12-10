"""The line a run keeps, and the README section read from the last one.

**One line per whole run, in `eval/results.jsonl`, written by the run itself.** A score read off a
terminal is gone when the terminal is; kept beside the code it measured, a change in a score can be
traced to the commit that moved it. What a line holds is `line`'s, and `eval/README.md` states it.

**Only a whole fixture run is kept.** A run that asked part of the set, or left recognition unread,
measured less than a whole run and its figures do not compare with one; a run against real
correspondence is a dated reading over a corpus that changes, which `eval/README.md` records apart.
Each says it was not kept, rather than keeping a line nobody can compare.

**A score nothing graded is kept as skipped**, never as zero and never as a pass — the rule the
printed report follows, carried into the record.

**What the run cost is measured, not estimated**: the backend logs every model call and every
batch with its model and its usage, so the lines the log grew by during the run are what the run
was billed for, priced from the table below. A model the table holds no rate for leaves the figure
unpriced and named, rather than priced at a guess.

Run as a program it keeps the README section current: `render` rewrites it from the last line, and
`check` exits non-zero where the section and the file disagree, which `scripts/check-docs.sh` runs.
Standard library only, so the document gate can run it with nothing installed.
"""

import json
import re
import subprocess
import sys
from datetime import date
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RESULTS = ROOT / "eval" / "results.jsonl"
README = ROOT / "README.md"
START = "<!-- eval-results:start -->"
END = "<!-- eval-results:end -->"

# **Dollars per million tokens, as published on 2026-11-03**, and per search. A cache write is
# priced at the one-hour rate because every breakpoint this build places is an hour long. A batch
# is billed at half the token rates; a search costs the same either way, and no batch searches.
# A rate that moves is a line here and a commit, which is what makes an old figure explainable.
PRICES = {
    "claude-opus-5": {"in": 5.00, "out": 25.00, "cache_read": 0.50, "cache_write": 10.00},
    "claude-sonnet-5": {"in": 2.00, "out": 10.00, "cache_read": 0.20, "cache_write": 4.00},
}
BATCH_RATE = 0.5
PER_SEARCH = 0.01

# The two lines the provider writes. `pinned` holds them to the format strings in `ClaudeProvider`,
# and `check` runs it in the document gate: a line reworded on one side alone would drop its calls
# out of the figure while the other kept it looking measured.
PROVIDER = ROOT / "data/src/main/kotlin/io/github/ragnorrs/mainbrain/data/ClaudeProvider.kt"
_CALL = re.compile(
    r"model (\S+) at \w+ effort: (\d+) in / (\d+) out, (\d+) cache read / (\d+) cache written, "
    r"(\d+) web search\(es\)"
)
_BATCH = re.compile(
    r"model (\S+): batch \S+ ended with \d+ result\(s\): (\d+) in / (\d+) out, "
    r"(\d+) cache read / (\d+) cache written"
)
_FIELDS = ("in", "out", "cache_read", "cache_write")


def pinned(source: Path = PROVIDER) -> list[str]:
    """
    What keeps the two patterns from matching the provider's log lines, or nothing where both do.

    Each format string the provider logs a usage with is read out of its source, every placeholder
    filled with a figure, and held to the pattern for its kind: exactly one string per pattern, each
    matching it. Read from the source rather than from a sample written here, because a sample would
    be a second copy of the format that drifts with neither side.
    """
    found = re.findall(r'"(model \{\}[^"]*cache written[^"]*)"', source.read_text(encoding="utf-8"))
    problems = []
    for pattern, kind in ((_CALL, "a single call's"), (_BATCH, "a batch's")):
        matching = [text for text in found if pattern.search(text.replace("{}", "1"))]
        if len(matching) != 1:
            problems.append(
                f"{len(matching)} format string(s) in {source.name} match the pattern for {kind} "
                "usage line, where there has to be exactly one"
            )
    if len(found) != 2:
        problems.append(f"{source.name} logs {len(found)} usage line(s), where two are read")
    return problems


def cost(lines: list[str]) -> dict:
    """
    What the model calls and batches in [lines] were billed, per model and in dollars.

    `usd` is None where a model the lines name has no rate in [PRICES]; the models are listed
    under `unpriced`, and their tokens are still kept.
    """
    models: dict[str, dict] = {}
    for line in lines:
        for pattern, kind in ((_CALL, "calls"), (_BATCH, "batches")):
            match = pattern.search(line)
            if not match:
                continue
            entry = models.setdefault(match.group(1), {})
            tally = entry.setdefault(kind, {"count": 0, **dict.fromkeys(_FIELDS, 0)})
            tally["count"] += 1
            for name, value in zip(_FIELDS, match.groups()[1:5], strict=True):
                tally[name] += int(value)
            if kind == "calls":
                tally["searches"] = tally.get("searches", 0) + int(match.group(6))
    unpriced = sorted(model for model in models if model not in PRICES)
    usd = None
    if not unpriced:
        usd = 0.0
        for model, entry in models.items():
            for kind, rate in (("calls", 1.0), ("batches", BATCH_RATE)):
                tally = entry.get(kind)
                if tally:
                    usd += rate * sum(
                        tally[name] * PRICES[model][name] for name in _FIELDS
                    ) / 1_000_000
                    usd += tally.get("searches", 0) * PER_SEARCH
        usd = round(usd, 2)
    return {"usd": usd, "unpriced": unpriced, "models": models}


def line(
    summary: dict[str, tuple[float, int] | None],
    recognised,
    cases: int,
    spent: dict | None,
    commit: str,
    dirty: bool,
    when: date,
) -> dict:
    """
    The record of one whole run.

    [summary] is `scoring.summary()`, [recognised] what recognition made of its fixtures or None,
    and [spent] what `cost` returned, or None where the log could not be read across the run.
    """
    scores = {
        label: {"skipped": True}
        if reading is None
        else {"score": round(reading[0], 4), "over": reading[1]}
        for label, reading in summary.items()
    }
    if recognised is None:
        recognition: dict = {"skipped": True}
    else:
        recognition = {
            "missed": {
                "count": len(recognised.missed),
                "over": recognised.stated,
                "allowed": recognised.allowed_missed,
            },
            "invented": {
                "count": len(recognised.invented),
                "over": recognised.silent,
                "allowed": recognised.allowed_invented,
            },
        }
    return {
        "commit": commit,
        "dirty": dirty,
        "date": when.isoformat(),
        "cases": cases,
        "scores": scores,
        "recognition": recognition,
        "cost": {"skipped": True} if spent is None else spent,
    }


def keep(record: dict, results: Path = RESULTS) -> None:
    """Append [record] to the results file as one line."""
    with results.open("a", encoding="utf-8") as handle:
        handle.write(json.dumps(record, ensure_ascii=False, sort_keys=True) + "\n")


def latest(results: Path = RESULTS) -> dict | None:
    """The last run kept, or None where none has been."""
    if not results.exists():
        return None
    kept = [text for text in results.read_text(encoding="utf-8").splitlines() if text.strip()]
    return json.loads(kept[-1]) if kept else None


def commit() -> tuple[str, bool]:
    """
    The commit the tree stands on, and whether it holds changes the commit does not.

    The results file and the README section are left out of the second answer: a run writes both,
    so a tree holding only an earlier run's line is the commit's code and nothing else.
    """
    head = subprocess.run(
        ["git", "rev-parse", "--short=12", "HEAD"],
        cwd=ROOT, capture_output=True, text=True, check=True,
    ).stdout.strip()
    status = subprocess.run(
        ["git", "status", "--porcelain", "--", ".",
         f":!{RESULTS.relative_to(ROOT)}", f":!{README.relative_to(ROOT)}"],
        cwd=ROOT, capture_output=True, text=True, check=True,
    ).stdout.strip()
    return head, bool(status)


def section(record: dict | None) -> str:
    """The README section for [record], between and including its markers."""
    if record is None:
        body = "No run has been kept yet."
    else:
        tree = " with uncommitted changes in the tree" if record["dirty"] else ""
        rows = ["| Reading | Value | Taken over |", "| --- | --- | --- |"]
        for label, reading in record["scores"].items():
            if reading.get("skipped"):
                rows.append(f"| {label} | skipped | — |")
            else:
                rows.append(f"| {label} | {reading['score']:.2f} | {reading['over']} case(s) |")
        recognition = record["recognition"]
        if recognition.get("skipped"):
            rows.append("| recognition | skipped | — |")
        else:
            for name, says in (("missed", "that state one"), ("invented", "that state none")):
                count = recognition[name]
                rows.append(
                    f"| recognition, {name} | {count['count']} (allowed {count['allowed']}) "
                    f"| {count['over']} turn(s) {says} |"
                )
        rows.append(_cost_row(record["cost"]))
        body = (
            f"The last run kept, at `{record['commit']}`{tree} on {record['date']}, over "
            f"{record['cases']} case(s):\n\n" + "\n".join(rows)
        )
    return f"{START}\n{body}\n{END}"


def _cost_row(spent: dict) -> str:
    if spent.get("skipped"):
        return "| cost | skipped | — |"
    calls = sum(entry.get("calls", {}).get("count", 0) for entry in spent["models"].values())
    batches = sum(entry.get("batches", {}).get("count", 0) for entry in spent["models"].values())
    searches = sum(entry.get("calls", {}).get("searches", 0) for entry in spent["models"].values())
    over = f"{calls} call(s), {batches} batch(es), {searches} web search(es)"
    if spent["usd"] is None:
        return f"| cost | not priced: no rate for {', '.join(spent['unpriced'])} | {over} |"
    return f"| cost | ${spent['usd']:.2f} | {over} |"


def render(readme: Path = README, results: Path = RESULTS) -> bool:
    """Rewrite the README section from the last run kept. True where the file changed."""
    text = readme.read_text(encoding="utf-8")
    updated = _replaced(text, section(latest(results)))
    if updated != text:
        readme.write_text(updated, encoding="utf-8")
    return updated != text


def _replaced(text: str, block: str) -> str:
    start, end = text.find(START), text.find(END)
    if start < 0 or end < start:
        raise ValueError(f"{README.name} carries no section between {START} and {END}")
    return text[:start] + block + text[end + len(END):]


def main(argv: list[str]) -> int:
    if argv == ["render"]:
        render()
        return 0
    if argv == ["check"]:
        failed = False
        text = README.read_text(encoding="utf-8")
        if _replaced(text, section(latest())) != text:
            print(
                f"{README.name}'s evaluation section does not match the last line of "
                f"{RESULTS.relative_to(ROOT)}; run `python3 eval/results.py render`.",
                file=sys.stderr,
            )
            failed = True
        for problem in pinned():
            print(problem, file=sys.stderr)
            failed = True
        return 1 if failed else 0
    print("usage: results.py render|check", file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
