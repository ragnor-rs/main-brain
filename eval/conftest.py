"""Run-level wiring: the target guard, what an unconfigured run does, and one ask per case.

Three failures, handled three different ways on purpose.

A wrong or missing target is a hard exit for the whole run. It is the same guard the end-to-end
suite uses, reading the same variable, and a guard that degrades to a skip is not a guard.

A missing credential or store password is a skip, named. A run that cannot score must say what it
could not score rather than reporting green — an unrun gate is not a satisfied one.

A stack that cannot answer is a skip, named. A sidecar still loading its weights refuses every
call while reporting itself healthy, and that is the environment rather than the system — see the
`ready` fixture, which settles it once instead of letting it arrive as a red case apiece.

A case that cannot be asked while the stack *can* answer is a failure, not a skip. The suite is up
and configured by that point, so a request that will not go through is the thing being tested.

**Every case is asked once, here**, and a transient refusal is retried once — see `ask.answer`.
Four checks read that one answer: three scores and the routing assertion. Asking per check would
quadruple the model spend to learn nothing, because they are different readings of one request
rather than four requests.
"""

import json
import time
from datetime import date

import pytest

import ask
import corpus
import harness
import progress
import recognition
import results
import scoring
import stack


def pytest_configure(config):
    progress.attach(config)
    config.addinivalue_line("markers", "retrieval: scores whether the right material came back")
    config.addinivalue_line("markers", "citations: scores whether every claim rests on it")
    config.addinivalue_line("markers", "answers: scores what the prose says")
    config.addinivalue_line("markers", "routing: asserts which shape answered")
    config.addinivalue_line("markers", "recognition: counts commitments invented and missed")
    try:
        harness.cases_file()
    except harness.ConfigError as exc:
        # Before collection, which is the first thing to read the setting: refused once, in the
        # words the target guard uses, rather than as an error per module.
        pytest.exit(f"eval refuses to run: {exc}", returncode=2)


@pytest.fixture(scope="session", autouse=True)
def _target_guard():
    """
    Fail the whole run, once, if the target is not the local stack.

    Once rather than per test: the same missing variable failing every test reads as many
    problems, and the one line that matters scrolls away.
    """
    try:
        harness.target()
    except harness.ConfigError as exc:
        pytest.exit(f"eval refuses to run: {exc}", returncode=2)


@pytest.fixture(scope="session")
def configured():
    """The settings this suite needs, or a skip that names what is missing."""
    absent = harness.missing()
    if absent:
        pytest.skip(
            "Not configured, so retrieval was not scored in this run. "
            f"Missing: {', '.join(absent)}. "
            "The first two are in the repository .env for Compose; the model credential is what "
            "the answer path spends. See eval/README.md. Skipped rather than passed: a gate that "
            "did not run is not a gate that passed."
        )
    return harness


def cases() -> list[dict]:
    """The cases, as written. Read at collection time so that each one is its own test."""
    with open(harness.cases_file(), encoding="utf-8") as handle:
        stated = json.load(handle)["cases"]
    return [_as_asked(case) for case in stated] if _real() else stated


def _real() -> bool:
    """Whether this run is against real correspondence. Never raises: a refused setting is not."""
    try:
        return harness.real_cases_file() is not None
    except harness.ConfigError:
        return False


def _as_asked(case: dict) -> dict:
    """
    A real case with every dimension nobody labelled marked as not graded.

    **A real question needs no label to be worth asking.** Which shape answered and whether every
    claim rests on something retrieved are read off the trace alone, so a case may be nothing but
    the request — and then retrieval and the prose are not graded, by the same opt-outs a fixture
    states by hand. A case somebody labelled carries `retrieval` and `answer` as a fixture does,
    plus the `language` of the material it grades, which cannot be read off bodies this run never
    sees.

    A command names its shape, so a commanded case asserts routing with no label either. One that
    states neither a shape nor a command was routed by a model call, and nothing here says where
    it should have gone: its routing is not asserted, and says so.
    """
    case = dict(case)
    case.setdefault("note", "it carries no label for this dimension")
    if "retrieval" not in case:
        case["scores_retrieval"] = False
    else:
        # Either half may be stated alone; the other is then empty rather than missing.
        case["retrieval"] = {"must_include": [], "must_exclude": [], **case["retrieval"]}
    if not {"must_mention", "must_not_mention"} & set(case.get("answer", {})):
        case["scores_answer"] = False
    answer = dict(case.get("answer", {}))
    answer.setdefault("outcome", None)
    answer.setdefault("must_mention", [])
    answer.setdefault("must_not_mention", [])
    case["answer"] = answer
    if "shape" not in case:
        case["shape"] = case.get("command")
        case["asserts_routing"] = case.get("command") is not None
    return case


def message_languages() -> dict[str, str | None]:
    """Each fixture message's language, by its native identifier."""
    return {
        message["native_id"]: scoring.language_of(message["body"])
        for message in corpus.load()["messages"]
    }


def corpus_languages() -> tuple[str, ...]:
    """Every language the fixture corpus holds material in, which the report names one by one."""
    return tuple(sorted({lang for lang in message_languages().values() if lang is not None}))


def material_language(case: dict, languages: dict[str, str | None]) -> str | None:
    """
    The language of the material [case] grades retrieval on, or None where it grades none.

    **Read off the spans the case requires, not declared beside them**, so the attribution cannot
    drift from the corpus: a span is `MESSAGE/<source>/<native id>#<chunk>`, and the message it
    names carries the body. A case requiring nothing and grading only what must stay out is read
    off the spans it excludes instead, since those are what its score is about.

    Three things are fixture defects and stop the run before anything is spent: spans in two
    languages, whose score would land in one language's line while measuring both; a span the
    corpus does not hold; and a graded case naming no span at all, which has no language to be
    reported under.
    """
    if not case.get("scores_retrieval", True):
        return None
    if harness.real_cases_file():
        # Declared, because the bodies are in a store this run reads nothing from.
        if not case.get("language"):
            raise ValueError(
                f"{case['id']} grades retrieval and states no `language` for its material, so "
                "there is no line to report its score under."
            )
        return case["language"]
    named = case["retrieval"]["must_include"] or case["retrieval"]["must_exclude"]
    if not named:
        raise ValueError(
            f"{case['id']} grades retrieval and names no span to require or exclude, so there is "
            "nothing to grade and no language to report it under."
        )
    found = set()
    for span in named:
        native = span.split("/", 2)[2].rsplit("#", 1)[0]
        if native not in languages:
            raise ValueError(
                f"{case['id']} names {span}, which the fixture corpus does not hold"
            )
        found.add(languages[native])
    if len(found) != 1 or None in found:
        raise ValueError(
            f"{case['id']} grades material in {sorted(map(str, found))}, so its retrieval score "
            "cannot be reported under one language. Split it into a case per language."
        )
    return found.pop()


@pytest.fixture(scope="session")
def ready(configured):
    """
    The sidecar answering, or a skip that names it.

    **Established once, before anything is asked, because otherwise it is indistinguishable from
    retrieval having got worse.** A cold embeddings sidecar reports itself healthy and refuses
    every call for minutes, and more than one copy on a machine makes a warm one slow enough to
    miss the backend's socket timeout — and the backend answers *cannot answer right now* either
    way, which reaches a case as a plain failure.

    A skip rather than a failure, for the reason every other skip here is one: nothing measured
    the system, so nothing can be concluded about it. The two local-tier skills both say to read
    the skip lines and treat a skipped evaluation set as *the gate did not run*.

    The probe's cost is printed rather than only checked. Two runs whose numbers differ are only
    comparable if both were taken under comparable conditions, and this is the one measurement
    that says whether they were.
    """
    up = stack.running()
    wanted = [stack.SERVICE, harness.backend_service()]
    absent = [service for service in wanted if service not in up]
    if absent and harness.real_cases_file():
        pytest.skip(
            f"The serving stack is not up — {', '.join(absent)} is not running, so nothing was "
            "scored in this run. A run against real correspondence asks the stack that holds it: "
            "bring that one up, and set `COMPOSE_PROJECT_NAME` to its project where this tree is "
            "not the one it runs from."
        )
    if absent:
        pytest.skip(
            f"The evaluation stack is not up — {', '.join(absent)} is not running, so nothing "
            "was scored in this run. Bring it up with "
            "`docker compose --profile eval up -d --build --wait --wait-timeout 300 backend-eval`, "
            "which a full dev deploy given `--eval` does for you. Answered at once rather than "
            "waited out: a container that does not exist is never going to load its weights."
        )
    latency = stack.await_embeddings()
    if latency is None:
        pytest.skip(
            "The embeddings sidecar never answered, so nothing was scored in this run. It loads "
            "several gigabytes of weights while reporting itself healthy, and a machine running "
            "one copy per worktree can leave it unable to answer at all — check "
            f"`docker compose --profile eval logs {stack.SERVICE}`. Skipped rather than failed: "
            "a stack that cannot answer says nothing about whether retrieval got worse."
        )
    if latency > stack.WORKABLE_SECONDS:
        pytest.skip(
            f"The sidecar embeds in {latency}s, over the {stack.WORKABLE_SECONDS}s this suite "
            "will score under. The backend's own client gives up sooner than that, so the cases "
            "would fail for the machine's reasons rather than the code's. Usually another "
            "worktree's stack is holding the processor — bring one down and re-run."
        )
    return latency


@pytest.fixture(scope="session")
def graded(ready, request) -> dict[str, dict]:
    """
    Every case asked once, with all three dimensions scored and its routing recorded.

    Scored here rather than in each test module because every reading shares one request, and
    because the report at the end of the run has to cover every case whichever module failed
    first. A test then asserts against a number somebody else can read in the summary, which is
    what makes two runs comparable.
    """
    # Before the snapshot and before any case is asked, because both spend: a case that cannot be
    # attributed to one language is a fixture defect, and finding it after the run was paid for
    # would cost a run to learn nothing about retrieval.
    real = harness.real_cases_file() is not None
    languages = {} if real else message_languages()
    language = {case["id"]: material_language(case, languages) for case in cases()}
    # A real run reads the corpus the serving stack already holds, and seeds nothing over it.
    if not real:
        corpus.ensure()
    graded: dict[str, dict] = {}
    # **Only the cases a selected test reads are asked**, so `-k` narrows the spend and not only the
    # report. Asking is the whole cost of a run, and a deselected case is asked for nothing: no test
    # reads its result, and the summary's denominators are taken over what was asked.
    selected = {
        item.callspec.params["case"]["id"]
        for item in request.session.items
        if "case" in getattr(getattr(item, "callspec", None), "params", {})
    }
    asked = [case for case in cases() if case["id"] in selected]
    for position, case in enumerate(asked, start=1):
        # **A line before each case and one after it, shown live.** Every case is asked inside this
        # one fixture, so the runner writes nothing per case, and a long research case would look
        # the same as a hung stack without these.
        label = f"eval case {position}/{len(asked)} {case['id']}"
        progress.say(f"{label}: asking, shape {case.get('shape') or 'none stated'}")
        started = time.monotonic()
        # **One case that cannot be asked must not take the run down with it.** Raising here would
        # abort the fixture, error every test in every module, and lose the scores for the cases
        # that did answer — which is the report, on the run where it is most wanted. A backend
        # refusing one request is also the likeliest single failure: `/answer` answers 503 when
        # the sidecar or the model is unreachable, and that is one case's result rather than the
        # suite's.
        try:
            response, attempts, asking = ask.answer(case)
        except ask.AskError as exc:
            progress.say(
                f"{label}: could not be asked, after {time.monotonic() - started:.1f}s, "
                f"{'retried' if exc.retried else 'not retried'} — {exc}"
            )
            # **Every dimension a case opted out of stays ungraded here too.** A case that cannot
            # be asked fails on `error` whatever these say, so what the zeroes would move is the
            # headline mean the suite exists to compare between runs — a dimension the fixture
            # declares ungraded taking a 0.0 is the same arithmetic fault as one taking a free 1.0.
            scoring.record(
                scoring.Scored(
                    case=case["id"],
                    retrieval=None if not case.get("scores_retrieval", True) else 0.0,
                    citations=None if not case.get("scores_citations", True) else 0.0,
                    answer=None if not case.get("scores_answer", True) else 0.0,
                    notes=[f"could not be asked: {exc}"],
                    language=language[case["id"]],
                )
            )
            graded[case["id"]] = {
                "case": case,
                "response": {},
                "attempts": [],
                "prose": "",
                "retrieval": None if not case.get("scores_retrieval", True) else 0.0,
                "citations": None if not case.get("scores_citations", True) else 0.0,
                "answer": None if not case.get("scores_answer", True) else 0.0,
                "notes": [f"could not be asked: {exc}"],
                "delivered": False,
                "error": str(exc),
            }
            continue

        status = ask.status_key(response)
        progress.say(
            f"{label}: answered {ask.outcome_kind(response)}"
            + (f" ({status})" if status else "")
            + f", after {time.monotonic() - started:.1f}s, "
            + ("retried" if ask.RETRIED in asking else "not retried")
        )
        prose = ask.prose(response)
        grades_retrieval = case.get("scores_retrieval", True)
        retrieved = attempts[-1]["retrieved"] if attempts else []

        retrieval, retrieval_notes = (
            scoring.retrieval_score(
                retrieved,
                case["retrieval"]["must_include"],
                case["retrieval"]["must_exclude"],
            )
            if grades_retrieval
            else (None, [])
        )
        # Opted out the same way the other two dimensions are, for a case whose request makes no
        # claim to hold: one that never reaches a shape, or one whose shape settles on an empty read
        # before the model is called. Either has generated nothing and cited nothing, so there is
        # no grounding verdict to read — and the score for an unreported attempt is zero by design,
        # which for the first would be a case failing for having behaved correctly. The case says
        # which in its own `note`, as the others do.
        grades_citations = case.get("scores_citations", True)
        citations, citation_notes = (
            scoring.citation_score(attempts) if grades_citations else (None, [])
        )
        # Opted out the same way retrieval is, and for the same reason. A case naming no figure to
        # find and none to avoid has nothing for `answer_score` to weigh, and scoring it 1.0 would
        # be an assertion that cannot fail feeding a free mark into the headline mean — a run that
        # graded three cases reading as one that graded five.
        grades_answer = case.get("scores_answer", True)
        answer, answer_notes = (
            scoring.answer_score(
                prose,
                case["answer"]["must_mention"],
                case["answer"]["must_not_mention"],
            )
            if grades_answer
            else (None, [])
        )

        notes = asking + retrieval_notes + citation_notes + answer_notes
        # Reported whatever else is wrong with the case, because it explains the rest: a status
        # outcome means the request settled with no prose, and every other dimension then reads
        # as a failure of its own. Which of its several causes it was is only partly here: the key
        # beside it separates the ones that have a key of their own, and the trace carries no
        # fault, so the backend's fault line is what names the rest.
        # **What the wire offers a reader, against what the runner let through.** The two are
        # produced by different code — the trace by the runner, the claims by the presentation
        # mapping — so a divergence means the mapping dropped or mangled citations on their way
        # out, which nothing else here would notice: the grounding verdict is about what the model
        # wrote, not about what survived the trip to the interface.
        #
        # **Compared against what the runner says it kept, which it reports rather than leaving to
        # be derived.** On the survivable fault — some claims ungrounded, the rest standing — the
        # runner deliberately drops those claims on the way out, so the raw cited set would read
        # that repair as a mapping defect, on exactly the answers it handled correctly. Subtracting
        # the ungrounded set does not fix it either: a claim is dropped whole rather than stripped
        # of the citation that failed, so one resting on a retrieved span and an unretrieved takes
        # the good identifier with it, and `cited` is flat — nothing here can tell which of its
        # entries shared a claim. The runner reports `survived` for that reason.
        #
        # **Asked of every outcome, where it used to be asked only of a text answer.** The
        # exemption was there because a menu carried no claims at all, so the comparison had
        # nothing to read and passed every drafting case whatever the mapping did. An alternative
        # now carries its own, and an outcome that carries none compares two empty sets — which is
        # the answer that outcome should give rather than one it is excused from.
        wire = sorted(set(ask.cited(response)))
        survived = sorted(set(attempts[-1]["survived"])) if attempts else []
        delivered = wire == survived
        if not delivered:
            notes.append(f"let {survived} through but sent {wire} to the interface")
        if not case.get("asserts_routing", True):
            # Routed by a model call with nothing stated to hold it to, so what answered is
            # reported and not judged.
            notes.append(
                f"routed to {attempts[-1]['shape']}, unasserted" if attempts
                else "settled before any shape ran, unasserted"
            )
        elif case["shape"] is None:
            # A case naming no shape asserts the request settled before any ran, so the note is
            # the converse of the one below: what is wrong is that something answered at all.
            if attempts:
                notes.append(f"{attempts[-1]['shape']} answered, where no shape should have run")
        elif attempts and attempts[-1]["shape"] != case["shape"]:
            notes.append(f"bound to {attempts[-1]['shape']}, not {case['shape']}")
        wanted_outcome = case["answer"]["outcome"]
        if wanted_outcome is not None and ask.outcome_kind(response) != wanted_outcome:
            notes.append(
                f"outcome was {ask.outcome_kind(response)}"
                + (f" ({ask.status_key(response)})" if ask.status_key(response) else "")
                + f", not {case['answer']['outcome']}"
            )
        wanted_language = case["answer"].get("language")
        if wanted_language and scoring.language_of(prose) != wanted_language:
            notes.append(f"written in {scoring.language_of(prose)}, not {wanted_language}")
        scoring.record(
            scoring.Scored(
                case=case["id"],
                retrieval=retrieval,
                citations=citations,
                answer=answer,
                notes=notes,
                language=language[case["id"]],
            )
        )
        graded[case["id"]] = {
            "case": case,
            "response": response,
            "attempts": attempts,
            "prose": prose,
            "retrieval": retrieval,
            "citations": citations,
            "answer": answer,
            "notes": notes,
            "delivered": delivered,
            "error": None,
        }
    return graded


@pytest.fixture(scope="session")
def recognised(ready) -> scoring.Recognised:
    """
    What recognition made of the conversations scored on it, read once.

    **It asks nothing, so it depends on nothing a case does.** The fixtures are part of the pinned
    corpus, and `corpus.ensure` returns only once every message carries a recognition mark — which
    the pass writes after the finding, so a marked corpus is one whose commitments are all in the
    store. A run that selects only these checks therefore spends the rebuild where one is due and
    not a single answer.

    Recorded for the report here rather than in a test, for the reason the cases are: the summary
    has to carry both counts whichever assertion failed first.
    """
    if harness.real_cases_file():
        pytest.skip(
            "Recognition is not read in a run against real correspondence: the counts are taken "
            "over fixture turns somebody labelled, and the serving corpus holds none of them."
        )
    corpus.ensure()
    wanted = recognition.expected()
    read = scoring.recognition_score(
        recognition.found(wanted["conversations"]),
        wanted["commitments"],
        recognition.silent(wanted),
        wanted["allowed"],
    )
    scoring.record_recognition(read)
    return read


# Which container the backend ran in when the run began and how many lines its log held, or None
# where either could not be read. What the run cost is the lines it grew by, for the reason
# `ask.answer` counts trace lines rather than reading timestamps.
_LOG_AT_START: list[tuple[str, int] | None] = [None]


def pytest_sessionstart(session):
    """
    Count the backend log before anything is asked or rebuilt.

    Here rather than in a fixture, because the snapshot rebuild spends before the first case is
    asked and is part of what the run cost. A log that cannot be read leaves the cost unmeasured
    and changes nothing else: the stack being down is the `ready` fixture's to report.
    """
    if _real():
        return
    try:
        running = ask.container()
        _LOG_AT_START[0] = (running, len(ask.log_lines())) if running else None
    except (ask.AskError, OSError):
        _LOG_AT_START[0] = None


def pytest_terminal_summary(terminalreporter, exitstatus, config):
    """
    The run's three scores and what recognition made of its fixtures, printed pass or fail — and
    kept, where the run was a whole one.

    On failure as well, because a regression is read by comparing this run's numbers with the last
    one's — and a report that only appears on green is absent exactly when it is wanted.
    """
    real = _real()
    lines = scoring.report(languages=() if real else corpus_languages())
    terminalreporter.write_line("")
    if real:
        terminalreporter.write_line(
            "against real correspondence: cases from outside the repository, asked of the "
            "serving backend"
        )
    for line in lines:
        terminalreporter.write_line(line)
    terminalreporter.write_line(_keep(real))


def _keep(real: bool) -> str:
    """
    Keep this run's line where it asked the whole set, and say which happened.

    A real run and a narrowed one are said to be unkept rather than kept: see `results`.
    """
    if real:
        return "results: not kept — a run against real correspondence is a reading, not the gate."
    asked, total = len(scoring.recorded()), len(cases())
    if asked != total:
        return (
            f"results: not kept — this run asked {asked} of the {total} case(s), and only a whole "
            "run's figures compare with another's."
        )
    # **Recognition read as well, because it is the one reading no case carries.** A run narrowed
    # to the case-parametrised modules asks every case and still measured less than the set, so
    # counting cases alone would keep it as whole and render it over the last run that was.
    if scoring.recognition_read() is None:
        return (
            "results: not kept — this run did not read recognition, and only a whole run's "
            "figures compare with another's."
        )
    spent = _spent()
    head, dirty = results.commit()
    record = results.line(
        scoring.summary(corpus_languages()),
        scoring.recognition_read(),
        asked,
        spent,
        head,
        dirty,
        date.today(),
    )
    results.keep(record)
    results.render()
    cost = "unmeasured" if spent is None else (
        f"${spent['usd']:.2f}" if spent["usd"] is not None
        else f"not priced (no rate for {', '.join(spent['unpriced'])})"
    )
    return (
        f"results: kept in {results.RESULTS.relative_to(results.ROOT)} at {head}"
        f"{' with uncommitted changes' if dirty else ''}, cost {cost}; README.md updated."
    )


def _spent() -> dict | None:
    """
    What the run was billed, from the lines the backend log grew by, or None where unmeasured.

    Unmeasured where the log was unreadable at either end, where the backend now runs in another
    container than the one counted at the start — its log is a new one, so a count from the start
    lands somewhere inside it — or where it grew by no model call at all over a whole run, which is
    a log line this reads no longer matching rather than a run that cost nothing.
    """
    if _LOG_AT_START[0] is None:
        return None
    counted, start = _LOG_AT_START[0]
    try:
        if ask.container() != counted:
            return None
        grown = ask.log_lines()
    except (ask.AskError, OSError):
        return None
    if len(grown) < start:
        return None
    spent = results.cost(grown[start:])
    return spent if spent["models"] else None
