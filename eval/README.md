# The evaluation set

A demonstration is not a test. This turns the shipped request shapes into fixed inputs with
known-good answers, scored automatically, so that a change to retrieval or prompting cannot
quietly make answers worse.

```
pip install -r eval/requirements.txt
docker compose --profile eval up -d --build --wait --wait-timeout 300 backend-eval
MB_E2E_TARGET=dev python3 -m pytest eval/ -v -rs
```

A full `./scripts/deploy.sh --env dev --eval` does the second and third, after checking that the
first has been done. There is nothing to run by hand after one. The `--wait` returns only once the
backend reports healthy, which it does after migrating its store, so the third line starts against
a whole schema; a backend that is not healthy by the timeout fails the second line rather than the
suite's setup.

## Three scores, kept apart

Whether the right records came back is deterministic and assertable. Whether the prose is good is
not. One number covering both would hide a retrieval regression behind a fluent answer, so the run
reports three:

| Score | What it is | How it is judged |
| --- | --- | --- |
| **retrieval** | Did the material a case names come back, and did material from another subject stay out | Set comparison against the trace, reported per language |
| **citations** | Did every claim rest on something retrieved | Subset test, across every attempt |
| **answers** | Does the prose report what the corpus supports | Figures and organisation names, never wording |

Each is a fraction, reported with the number of cases it was taken over — a mean over four cases
and a mean over forty are not the same evidence. A dimension nothing graded says so rather than
reporting 1.0 for an empty mean. A case opts a dimension out by name —
`scores_retrieval`, `scores_citations`, `scores_answer` — and says why in its own note, so a run
reports what it did not measure instead of a smaller denominator reading as success.

**Retrieval is one figure per language of the material, never one mean over both.** The corpus
holds Russian and English conversations, and a pooled figure would let a regression in English hide
behind a strong Russian score or the reverse. A case is counted under the language of the spans it
requires — or, requiring none, of the spans it excludes — read off the fixture bodies rather than
declared. A case naming spans in both languages is refused before the run spends anything, because
its score would land in one line while measuring both.

**The language of the reply is asserted where a case states it**, in `answer.language`. An answer
is written in the language of the question, and a question that carries none — a command and a
name, which is how the bot most often asks — is answered in Russian, because that is what the reader
reads; either way English material does not make the answer English. Cases over English material
cover both arms: questions written in Russian, and a bare command naming an English subject. A
draft is the exception: it is a message sent into the thread, so a draft into an English thread is
written in English. The check counts scripts, not words, and figures and organisation names are
Latin in both languages, so a Russian answer naming an English organisation still reads as Russian.

**Routing is asserted rather than scored.** A request either bound to the shape its case names or
it did not, so a fraction would hide one wrong answer behind the ones beside it. It gets its own
check because the failure passes every other dimension: a request routed to the wrong shape
retrieves well — the wrong shape's retrieval works perfectly — cites what it retrieved, and
composes fluent prose answering a question nobody asked. A case whose `shape` is null names no
shape and is asserted the other way round: its subject resolves to a question, to nothing, or is
missing where the shape needs one, so what the check holds is that nothing answered at all.

## Recognition, counted apart

All three scores can be perfect over a derived layer that is wrong. An answer reporting a
commitment nobody made retrieves the turn it was read from, cites it, and says what the finding
says. So what recognition made of the corpus is read on its own, from the store rather than
through an answer, and reported under its own heading — never averaged into the three above:

| Count | What it is | Taken over |
| --- | --- | --- |
| **missed** | A turn that states a commitment, with no recognised commitment resting on it | The turns that state one |
| **invented** | A turn that states none, with a recognised commitment resting on it | The turns that state none |

They are two counts because either alone is gamed by the opposite fault: a pass that reports
nothing invents nothing, and one that reports every turn misses nothing. Both denominators are
the fixture's own, so neither is empty whatever the pass did.

The fixtures are conversations in the pinned corpus that no case asks about. Some hold
undertakings among turns that hold none; some hold none at all. What states a commitment is
decided by the definition recognition itself is instructed with — somebody is to do the thing,
whoever that is, and the thing is about the work — so a hedged undertaking, an instruction to
another participant and an undertaking passed on second hand each count as one. The turns that
state none are the ones a reading keyed on definite work gets wrong: work nobody is said to be
doing, a thing put off with nobody taking it on, a favour between colleagues, a report that
something was done, a question, a figure.

**The fixtures do not announce what they measure.** Which turn states a commitment is written in
`eval/fixtures/recognition.json`, which nothing seeds; the corpus file carries the turns and no
label, and no conversation, person or identifier is named for what it is scored on.
`scripts/check-docs.sh` holds both. What it cannot hold is the wording: the turns are written in
their own terms and not in the examples the recognition instruction quotes, which a reading could
match without applying the rule, and a reviewer is what keeps a new turn to that.

**Counted by turn, never by finding and never by wording.** A model restates a claim differently
on every run, so the claim is printed and not matched. And the stack goes on merging findings
after the pass has marked its records, so a count of findings would differ between a run that
rebuilt the snapshot and one that reused it. Which turns carry a commitment does not move when two
findings merge.

**A run fails past an allowance, not past nought.** Recognition is a model's reading, and two
sweeps over the same fixture turns disagreed about the borderline ones in both directions — a
passive obligation read as a commitment once, a second-hand undertaking missed once. An assertion
per turn goes red on that variance and says nothing about whether recognition got worse. So
each count is held to the worst it has been seen at, kept as `allowed` beside the labels, and a
run past it has misread more than any sweep so far. Every misread turn is printed either way. The
allowance is a measurement: it comes down when recognition is made steadier and never goes up to
turn a red run green, and `scripts/check-docs.sh` holds it under what each count is taken over.

It asks no question, so it adds nothing to what a run costs beyond its share of the recognition
sweep a rebuild already pays for.

## Why it cannot run in CI

Scoring retrieval needs real embeddings and answering needs a model credential. CI runs without
credentials of any kind, and keeping it that way is worth more than the coverage: nothing there
can leak a session file or an API key because none is reachable from it. An evaluation set running
there against a mocked embedding model would measure the mock.

So it runs where the end-to-end suite runs — a dev deploy, and the reviewing pass before it waits
on CI — but **it is asked for rather than automatic**: `./scripts/deploy.sh --env dev --eval`. It is
by far the largest spend of the model budget, and a deploy happens many times a day. Ask for it when the
change could have moved an answer or what recognition reads out of a turn; a deploy that skipped it says so, in those words, so a run that
measured nothing cannot read as a pass.

**What one run costs is measured, not estimated**, and kept with its scores: the repository's
`README.md` shows the last run's, against a budget that is finite. The set holds at least five
cases per shape. Each case is one request, and each request that reaches a shape makes one
generation call, with at most one retry; scoring is local and calls nothing. A case that settles in
resolution, or on an empty read, calls no model at all. An `ask` case is the exception to one call:
its answer is an exchange in which the model may ask to read further, so it makes one call and then
one more for each round of reads it takes, up to the round limit — nothing for a question its first
search answers, several for the cases written to need a listing. A `research` case costs far more
than any other: that shape runs at the highest effort, searches the open web inside its call, and is charged
again for every turn the search resumes. A run that rebuilds the corpus adds recognition's reading
of it, below; one that reuses the snapshot does not.

**A regression blocks the merge by convention rather than by a rail**, because branch protection
needs a paid plan the organisation does not have. That means a red has to be reported and acted
on, never noted and passed over.

## What a run keeps

A run that asked every case appends one line to `eval/results.jsonl` and rewrites the scores in the
repository's `README.md` from it — both left in the tree for the change they measured to carry.
The line holds the commit the tree stood on, and whether the tree held changes beyond it; the date;
the case count; each score with the number of cases it was taken over; both recognition counts with
what each was counted over and its allowance; and what the run cost. **A score nothing graded is
kept as skipped**, never as zero and never as a pass, as the printed report says it.

**Only a whole run is kept.** One narrowed with `-k`, or to some of the modules, asked part of the
set or left recognition unread, and its figures do not compare with a whole run's; one against real
correspondence is a reading, kept below by hand. Each prints that it was not kept.

**The cost is measured, from the backend's log.** Every model call is logged with its model, its
tokens and the web searches it ran, and every batch with its model and tokens, so the lines the log
grew by during the run are what the run was billed for. `eval/results.py` prices them from a dated
table of rates, a batch at half the token rates and a cache write at the one-hour rate this build's
breakpoints use. A model the table holds no rate for leaves the figure unpriced and named. The cost
is kept as skipped where the log could not be read across the run, where its container was
recreated mid-run, or where it grew by no model call at all — the last meaning the line this reads
has changed shape, not that the run was free. `scripts/check-docs.sh` holds the README's table to
the last line.

## What a run says while it runs

A run writes its progress as it goes, one timestamped line at a time, past the runner's capture —
so the lines appear whether the run passes or fails, with no flag asked for. The waits for the
evaluation backend's migrations and for the corpus to be indexed and recognised write a line
whenever what they read changes and at least once a minute when it does not, giving the time waited
against the bound and, for the corpus, which count or which recognition stage is behind. The wait
for the embeddings sidecar writes one after every probe that went unanswered, with how long that
probe held, so its lines are at most a probe's timeout and the pause after it apart. Each case
writes a line before it is asked, with its position, its id and its shape, and one after, with the
outcome, the seconds it took and whether it was retried. Nothing is written while a case is being
answered, so the last line says which case is in flight and since when; whether that is a long
answer or a stuck one is read against the case's shape and, past the read timeout, from the line
that says it could not be asked.

## Its own stack, and its own corpus

The `eval` Compose profile adds two services: a store nothing else writes, and a second backend
pointed at it. Neither is part of the serving stack, and both are published on the loopback
address — which is why a host `pytest` can reach `/answer` at all while the serving backend stays
unreachable from outside the Compose network.

The corpus is **invented**, and it has to be: known-good answers are only knowable for material
somebody wrote, and this repository carries no correspondence. Organisations are fictional and
people appear as roles. Most bodies are Russian because the corpus this system reads is mostly
Russian, and retrieval over a multilingual embedding model is exactly what could regress unnoticed.
Two conversations are English, one direct and one a group, because material arrives in more than
one language, and a Russian question over English material is retrieval that only the vector half
can do.

**It is pinned.** The serving corpus mutates daily as ingestion runs, so a suite scored against it
would measure the corpus rather than the code. `eval/fixtures/corpus.json` is the snapshot; it is
rebuilt when that file changes or when it has aged past `EVAL_SNAPSHOT_MAX_AGE_HOURS`, and reused
otherwise. Fixtures are positioned in time relative to the moment they were seeded, because a
shape that reads what is coming filters on whether a date is ahead of now.

Records go in; the derived layer is produced by the stack. A span carries an embedding nobody can
hand-write, and both derived passes are code under test — seeding their output would score the
answer path against a derived layer this build had no part in making. Rebuilding therefore costs
recognition's reading of the fixtures, on top of what asking the cases costs — about half a dollar,
at batch rates. A run that finds the snapshot current spends nothing on it.

**No case is asked until every stage of recognition has caught up**, not only the first. Inference
marks every message it reads, but collapse merges what it found and closure closes what later
turns settled, and neither marks a record — so a corpus whose marks are complete can still hold
commitments no later stage has reached. The backend writes where each stage of a sweep ended on a
`pass-state` line, and the wait reads it: a sweep owing nothing in any stage releases the cases,
and a stage the evaluation backend's daily allowance stopped fails the run at once, naming the
setting that raises it. The allowance is sized to one measured rebuild with room, and
`docker-compose.yml` states the measurement.

## How it sees retrieval

Through the log. `AnswerResponse` carries the outcome, the corpus freshness, the subjects that
lost, and each claim with the identifiers it rests on — but nothing about what was *retrieved*, or
about which attempt produced any of it. The split is what an interface could ever use: a citation
is something a reader can be taken to, so it goes on the wire; a retrieved set and an attempt
ordinal are facts about how the machinery ran, and putting those in `:contract` would be a shape
only this suite reads.

So the backend writes one line per attempt and this parses it. The marker `answer-trace` and its
six keys are a contract between `LoggedAnswerTrace` and `eval/ask.py`, pinned on the Kotlin side
by `LoggedAnswerTraceTest`. A refactor that renames them breaks a gate that runs nowhere near CI,
which is the cost of this choice and is stated here so it is not discovered later.

## What it does not cover

Named rather than left implicit, because a smaller denominator reported as success is worse than
an admitted gap:

- **`offer`** — offer and price reads the knowledge base, the knowledge base is corporate Drive,
  and Drive arrives with a later version. There is no shape to score.
- **Pictures** — the fixture corpus holds none and its stack runs no vision model, so neither the
  descriptions nor the answers resting on them are scored.
- **`research`'s retrieved set** — it answers from material the corpus never held, so a fixed
  corpus cannot pin what it retrieves. Its cases assert that it answers and that nothing it
  claims is ungrounded.
- **Everything about a recognised commitment except that it exists** — the counts above say
  whether a commitment was found where one was stated and nowhere else. They do not say whether
  its hedge marker is right, who it obliges, when it is due, whether the restated claim says more
  than the turn did, or whether it was closed by the right later turn. Events and attributes are
  not counted at all.
- **A rate on real correspondence** — the counts are taken over a few dozen invented turns written
  to be decidable. They catch a reading that got worse; they are not an estimate of how often
  recognition is wrong on the corpus it serves, where a turn is longer, vaguer and leans on more
  context than a fixture can carry.
- **The merge decision**, which is not waiting on this suite and should not: identity makes no
  model call, so the matcher owns a sample of read pairs asserted hermetically on every merge,
  where this tier would measure it only when somebody bought a run. A deterministic property owned
  by a tier that is asked for is a property nobody owns.
- **What bounds a free-text answer's reading** — the round limit, the cost ceiling, the day's
  allowance, and what the model is told when one of them stops it. None is meant to be provoked by
  a question over a corpus this size, and they are asserted hermetically, against a scripted
  model, on every merge. What the cases here hold is the other half: that an aggregate and a
  follow-up are answered at all, one of them by naming something no ranking can reach. **The day's
  allowance can still reach these cases**: the evaluation backend allows its reading half of the
  pair `docker-compose.yml` states, counted across every run of a day until a reseed. A run that
  finds it spent answers those cases from their first search, and they fail on the name they could
  not reach. The backend's log says which it was, as a reading that `stopped on day`, and that red
  is the setting's rather than the change's.
- **The inbox scope** — `status` asked with no subject reads entities across everything, which
  depends on what inference extracted from the fixtures rather than on the fixtures themselves.
- **Whether an answer's sections group the right things** — one case spans two bodies of work and
  one covers a body of work keeping two threads, and both assert only that each
  one's material and label reached the answer, which is as far as a figures-and-names check goes. A
  heading per body of work with the findings beneath it, and two labels naming one body of work
  sharing a heading, are read from the answer a run prints. The wire marks which parts are headings,
  so *how many* there are is countable; whether the right findings sit under each is the judgement,
  which is why the set is what holds it rather than a unit test.

## Against real correspondence

Everything above is scored over an invented corpus, so it says whether a change made the system
worse and nothing about how it does on the material it serves. A second way of running the same
checks answers that, against the corpus ingestion wrote:

```
EVAL_REAL_CASES=<a cases file outside this repository> \
  MB_E2E_TARGET=dev python3 -m pytest eval/ -v -rs
```

The serving stack has to be up, with its index caught up. Run from a tree other than the one that
stack was deployed from, `COMPOSE_PROJECT_NAME` names its project. Nothing else may ask the
backend while it runs — the bot included — because an attempt is attributed to a case by counting
the trace lines the log grew by.

**Where the cases live is configuration, and the repository holds none of them.** The file is
named by `EVAL_REAL_CASES`, in the environment of the one run and never in a file this suite
loads — persisted, it would turn every later run into this one, and `scripts/deploy.sh` clears
it for the same reason. A path inside a checkout is refused. Questions somebody asked, identifiers of what they wrote and the figures an
answer should carry are all material this repository does not hold, so what is recorded here is
the method and the numbers.

**Setting it changes what is asked and of what, and a check only where a case states less.**
The cases come from that file. They are asked of
the serving backend, from inside its container, so no port is published and no secret leaves it.
Nothing is seeded, since the corpus is the one already there. Recognition is not read, because its
counts are taken over fixture turns and the serving corpus holds none; the run says so. The
credentials the fixture run needs are not asked for, since the serving backend holds its own.

**A case is the request, and whatever somebody labelled.** The file has the shape of
`eval/fixtures/cases.json`, with every part but the request optional:

| A case carrying | Is read for |
| --- | --- |
| `id`, `text`, and `command` and `subject_name` where the request had them | routing and citations, which need no known-good answer: a command names its shape, and grounding is read off the trace |
| `retrieval`, and the `language` of the material it names | retrieval, reported under that language |
| `answer` with `must_mention` or `must_not_mention` | the prose |

The identifiers a `retrieval` label names are looked up with
`python3 eval/spans.py <words that appear in the message>`, which prints each indexed message
holding the words — its identifier, its day, its conversation and the start of its body — to the
terminal and nowhere else.

A dimension a case carries no label for is skipped by name rather than passed, as an opted-out
dimension is in the fixtures. A request with no command was routed by a model call, so which shape
answered is printed and not asserted unless the case states a `shape`; and an outcome is asserted
only where a case states one.

**The numbers are a reading, not a gate.** The serving corpus changes every time ingestion runs,
so two runs are not taken over the same material and a difference between them is not a
regression. Each figure is recorded with what it was taken over and the day it was taken. What a
run costs follows the cases as it does above: a few cents each, and several dollars for each one
that reads the open web.

### The reading of 9 December 2026

Twelve cases: eight requests as they stand, and four carrying a hand-checked label.

| What | Reading | Taken over |
| --- | --- | --- |
| routing | 9 bound to the shape their command names | 10 commanded cases |
| citations | 0.92 — every claim rested on retrieved material in 11 | 12 cases |
| citations on the wire | 12 delivered what the runner let through | 12 cases |
| retrieval, Russian | 1.00 | 3 labelled cases |
| retrieval, English | not graded | — |
| answers | 1.00 | 4 labelled cases |
| recognition | not read | — |

One case accounts for both figures short of full: the stack put its question back to the reader
and no shape ran. A request that reaches no shape makes no claim, and scores zero on citations by
design. The two requests with no command were routed by a model call and are outside the routing
figure.

**What a label can carry is narrow.** The prose is checked by exact match, so a label holds a
literal token and nothing else, and four is a small set. The reading says that what was asked for
by name was found and reported; it says nothing about a question whose answer is a summary or a
judgement.

## An unconfigured run

Skips, and names what is missing. A suite that measured nothing must not exit looking like one
that measured everything — so read the skip lines, and treat a skip as *not run* rather than as
*passed*.
