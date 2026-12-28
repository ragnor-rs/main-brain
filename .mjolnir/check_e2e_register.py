#!/usr/bin/env python3
# mjolnir-generated: e2e_register-checker
# edits here are overwritten; remove it with install.py remove
"""Hold a project's end-to-end register to its suite, and its change to both.

The rule is `plugins/mjolnir/config/schema.md § 15`, which states it and carries
the measurement behind it. Neither is restated here. ⛔ The two comparisons are:

  the register against the suite -- a case with no row is coverage nobody
  recorded, and a row naming no case that is there is a record of coverage that
  is gone, both directions held because neither shows from the output of the
  other;

  the change against both -- a change touching a judged tree carries a new
  case, a new row, or a written exemption, and one carrying none of the three
  fails naming which is missing. ⛔ Its rule, which is the whole idea: an
  uncovered change is allowed; an uncovered change nobody wrote down is not.

⛔ Every value is **read from the configuration**: the suite root, the glob a
case matches, the register and the heading its table sits under, the heading the
written-down gaps sit under, the trees a change is judged over, and the column
naming the trees a row covers where one is stated. Nothing of
any project is written in this file, and a project that carries no
`e2e_register` has no subject here -- which is reported as *no subject* rather
than as a verdict, because a check that holds nothing reports green.

⚠️ It needs no stack, no credential, no indexed material and no spend. That is
why it can run as a host check where the suite it describes cannot, and it is
the whole of what this file claims: **it never runs a case and never asks
whether one passes.**

What is deliberately not held is stated once, with the rule, in
docs/single-source-of-truth/21-the-end-to-end-register-against-the-suite.md#the-end-to-end-register-against-the-suite-and-the-change-against-both.

Usage:
    check_e2e_register.py                 hold the register and this change
    check_e2e_register.py --reaches [--base <branch>]
                                          print the scenarios this change reaches
                                          through the rows' covered trees, and
                                          every touched file reaching none
    check_e2e_register.py --self-test     assert each check reddens on each
                                          planted violation and stays green on
                                          each planted exemption, then stop
"""

from __future__ import annotations

import argparse
import fnmatch
import os
import re
import subprocess
import sys
from datetime import date
from typing import Callable, Dict, List, Optional, Union

# The shape of a facet as a rendered literal carries it, which is the shape the
# configuration reader's own `Value` and `Block` name. ⛔ Restated here rather
# than imported, because this half is the one a host runs in a checkout holding
# nothing of the toolkit: an import of the reader would be a gate that fails to
# start. The same union, so the reader's block is this half's facet.
FacetValue = Union[None, bool, int, float, str, date, List["FacetValue"], Dict[str, "FacetValue"]]
Facet = Dict[str, FacetValue]

# The facet this copy holds a change to. ⛔ `None` in the toolkit's own copy and
# rendered by the install step, which is what lets a host run this file in a
# checkout holding neither the toolkit nor the configuration.
STATED: Optional[Facet] = {'carrier': 'file',
 'suite': 'e2e',
 'cases': 'test_*.py',
 'register': 'e2e/README.md',
 'heading': 'What it covers today',
 'exemptions': 'What arrives with the rest of the build',
 'judged': ['backend', 'bot', 'contract']}

# Where the integration branch comes from when the run states no base. ⛔ `None`
# above the sentinel, so a rendered copy carries no derivation of its own and
# refuses rather than guessing; the toolkit's copy sets it below the sentinel to
# the claim carrier's, the one derivation of which branch that is.
DERIVE_BASE: Optional[Callable[[str], str]] = None

FACET = "e2e_register"

# A markdown heading, and a table row. ⚠️ A row whose cells are all dashes and
# colons is the separator the format requires rather than a record of anything.
HEADING = re.compile(r"^(?P<hashes>#{1,6})\s+(?P<title>.*?)\s*$")
SEPARATOR = re.compile(r"^\|[\s:|-]*\|?$")

# How a row names its case: a code span, or a link target. ⛔ Lexical, and the
# narrowness is the point -- a bare word read as a path turns every *Yes* in a
# cell into a file that is missing, so the contract § 15 states is that the row
# names its case the way a register already writes one. The run prints this
# limit in its own output rather than leaving a green to imply more.
CODE_SPAN = re.compile(r"`([^`\n]+)`")
LINK_TARGET = re.compile(r"\]\(([^)\s#]+)")

# How a row names one scenario rather than a whole case: a runner's node id, the
# case's path and the scenario's name joined by `::` (`path::name`, or
# `path::Class::name`). A parametrised id's `[…]` suffix names an instance of a
# scenario the source states once, so it is dropped before the comparison.
NODE_SEPARATOR = "::"
PARAMETERS = re.compile(r"\[.*\]$")


class Unreadable(RuntimeError):
    """Something this check needs could not be established.

    ⛔ Never a pass. A base it cannot find and a register it cannot open each
    leave both comparisons holding nothing, which is the one state a check may
    not report as green.
    """


# --- the subject -----------------------------------------------------------


def git(root: str, *args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["git", "-C", root, *args], capture_output=True, text=True, check=False
    )


def integration(root: str) -> str:
    """The branch this change is against.

    ⛔ The change's own base first, where the run states it: a host sending a
    pull-request event names the base branch in the environment, free and with
    no credential, so a change stacked on a sibling is held to its own base
    rather than to the default one. Where nothing states it, the claim carrier
    answers -- the one derivation of which branch that is, this surface carrying
    no key for it.
    """
    stated = os.environ.get("GITHUB_BASE_REF")
    if stated:
        return stated[len("refs/heads/"):] if stated.startswith("refs/heads/") else stated
    if DERIVE_BASE is None:
        raise Unreadable(
            "this run states no base branch and this copy carries no derivation of one. "
            "A rendered copy is run on a pull-request event, which states the base; run "
            "anywhere else it has no change to hold."
        )
    try:
        return DERIVE_BASE(root)
    except Exception as exc:  # the carrier names what it could not derive
        raise Unreadable(f"the integration branch could not be derived: {exc}") from exc


def merge_base(root: str, branch: str) -> str:
    """The merge base with that branch, or a refusal naming what it could not read."""
    head = git(root, "rev-parse", "HEAD").stdout.strip()
    for ref in (f"origin/{branch}", branch):
        if git(root, "rev-parse", "--verify", "--quiet", ref).returncode != 0:
            continue
        found = git(root, "merge-base", ref, "HEAD")
        base = found.stdout.strip()
        if found.returncode != 0 or not base:
            continue
        # ⛔ A base that **is** the head establishes no change at all, and the
        # change arm would then report green having read nothing. The reachable
        # way in is a checkout with no remote, where the carrier's last fallback
        # is this branch's own name.
        if base == head:
            raise Unreadable(
                f"the merge base with `{branch}` is this change's own head, so this change "
                "touches nothing and the rule would hold nothing. Name the base branch, or "
                "fetch one this branch actually diverges from."
            )
        return base
    raise Unreadable(
        f"no merge base against `{branch}` could be found, so what this change touches "
        "cannot be established. In a run, fetch the base branch with depth 0; by hand, "
        "fetch the remote."
    )


def under(path: str, root: str) -> bool:
    """Whether `path` is `root` itself or sits inside it."""
    root = root.strip().strip("/")
    return bool(root) and (path == root or path.startswith(f"{root}/"))


def matches(path: str, suite: str, glob: str) -> bool:
    """Whether a path is a case: inside the suite, and matching the glob under it.

    ⚠️ The glob is matched against the path **relative to the suite root**, with
    the shell's own wildcards -- where `*` crosses a directory separator, so
    `*.case` reaches a case in a subdirectory and the default `*` is every file
    the suite holds.
    """
    if not under(path, suite):
        return False
    relative = path[len(suite.strip().strip("/")) + 1:]
    return fnmatch.fnmatch(relative, glob)


class Subject:
    """The file lists, the register at both ends of the change, and what it touched.

    In memory, so the plants below mutate a copy rather than a checkout: a
    self-test that wrote into the tree it ran in would leave the break behind on
    the first failure.
    """

    def __init__(
        self,
        facet: Facet,
        cases_before: set[str],
        cases_now: set[str],
        register_before: str | None,
        register_now: str | None,
        touched: set[str],
        suite_tracked: bool,
        root: Optional[str] = None,
        texts: Optional[Dict[str, Optional[str]]] = None,
        tracked: Optional[set[str]] = None,
    ):
        self.facet = facet
        self.cases_before = cases_before
        self.cases_now = cases_now
        self.register_before = register_before
        self.register_now = register_now
        self.touched = touched
        self.suite_tracked = suite_tracked
        # Where a case's source is read from, and what was already read. ⚠️ Read
        # only for a case a node-id row names, so a register of file rows reads
        # no case's text at all, as before.
        self.root = root
        self.texts: Dict[str, Optional[str]] = dict(texts or {})
        # Every tracked file now, which a covered tree is held against. `None`
        # where nothing read it, and then no covered tree is held.
        self.tracked = tracked

    def copy(self) -> "Subject":
        return Subject(
            dict(self.facet),
            set(self.cases_before),
            set(self.cases_now),
            self.register_before,
            self.register_now,
            set(self.touched),
            self.suite_tracked,
            self.root,
            dict(self.texts),
            None if self.tracked is None else set(self.tracked),
        )

    def source(self, case: str) -> Optional[str]:
        """The case's text, or None where it could not be read as text."""
        if case not in self.texts:
            text: Optional[str] = None
            if self.root is not None:
                try:
                    with open(os.path.join(self.root, case), encoding="utf-8") as handle:
                        text = handle.read()
                except (OSError, UnicodeDecodeError):
                    text = None
            self.texts[case] = text
        return self.texts[case]

    def scenarios(self, case: str) -> Optional[set[str]]:
        """The scenarios the case's source states, or None where it states none readably."""
        text = self.source(case)
        return None if text is None else scenarios_in(text)

    # -- what the configuration named ------------------------------------

    @property
    def suite(self) -> str:
        return str(self.facet["suite"]).strip().strip("/")

    @property
    def glob(self) -> str:
        return str(self.facet.get("cases") or "*")

    @property
    def register(self) -> str:
        return str(self.facet["register"])

    @property
    def heading(self) -> str:
        return str(self.facet["heading"])

    @property
    def exemptions(self) -> str:
        return str(self.facet["exemptions"])

    @property
    def judged(self) -> list[str]:
        trees = self.facet["judged"]
        return [str(tree) for tree in (trees if isinstance(trees, list) else [])]

    @property
    def covers(self) -> Optional[str]:
        """The header of the column naming the trees a row's scenario covers, where stated."""
        stated = self.facet.get("covers")
        return str(stated) if isinstance(stated, str) and stated.strip() else None

    # -- what the change touched -----------------------------------------

    def touched_judged(self) -> list[str]:
        return sorted(p for p in self.touched if any(under(p, t) for t in self.judged))

    def touched_unjudged(self) -> list[str]:
        return sorted(p for p in self.touched if not any(under(p, t) for t in self.judged))


def tracked_at(root: str, commit: str) -> set[str]:
    out = git(root, "ls-tree", "-r", "-z", "--name-only", commit)
    if out.returncode != 0:
        raise Unreadable(f"the file list at `{commit[:12]}` could not be read: {out.stderr.strip()}")
    return {path for path in out.stdout.split("\0") if path}


def tracked_now(root: str) -> set[str]:
    out = git(root, "ls-files", "-z")
    if out.returncode != 0:
        raise Unreadable(f"the tracked file list could not be read: {out.stderr.strip()}")
    return {path for path in out.stdout.split("\0") if path}


def text_at(root: str, commit: str, path: str) -> str | None:
    """The file's text at that commit, or None where it was not there."""
    out = git(root, "show", f"{commit}:{path}")
    return out.stdout if out.returncode == 0 else None


def read_subject(root: str, facet: Facet, base: str | None = None,
                 at: str | None = None) -> Subject:
    """Everything the two comparisons read, from git and the working tree.

    ⚠️ `base` is a parameter so the suite below can exercise this derivation
    against a repository it built itself: the plants are in memory and prove
    nothing about the plumbing, which is where a convincing false green lives.
    """
    base = base or merge_base(root, integration(root))
    suite = str(facet["suite"]).strip().strip("/")
    glob = str(facet.get("cases") or "*")

    at_base = tracked_at(root, base)
    now = tracked_now(root) if at is None else tracked_at(root, at)

    diff = git(root, "-c", "core.quotePath=false", "diff", "--name-only",
               "--diff-filter=ACMRD", base, *([] if at is None else [at]))
    if diff.returncode != 0:
        raise Unreadable(f"the diff against `{base[:12]}` could not be read: {diff.stderr.strip()}")

    register = str(facet["register"])
    register_now: str | None
    try:
        if at is None:
            with open(os.path.join(root, register), encoding="utf-8") as handle:
                register_now = handle.read()
        else:
            register_now = text_at(root, at, register)
    except FileNotFoundError:
        register_now = None
    except (OSError, UnicodeDecodeError) as exc:
        raise Unreadable(f"the register `{register}` could not be read: {exc}") from exc

    return Subject(
        facet=facet,
        cases_before={p for p in at_base if matches(p, suite, glob)},
        cases_now={p for p in now if matches(p, suite, glob)},
        register_before=text_at(root, base, register),
        register_now=register_now,
        touched={line for line in diff.stdout.splitlines() if line},
        suite_tracked=any(under(p, suite) for p in now),
        root=root,
        tracked=now,
    )


# --- reading the register ---------------------------------------------------


def section(text: str, title: str) -> list[str] | None:
    """The lines under that heading, or None where the document carries no such heading.

    The extent runs to the next heading of the same level or higher, which is
    the document's own structure rather than a depth written down here.
    """
    wanted = " ".join(title.replace("`", "").split()).casefold()
    lines = text.splitlines()
    start, level = None, 0
    for index, line in enumerate(lines):
        found = HEADING.match(line)
        if not found:
            continue
        titled: str = found.group("title")
        hashes: str = found.group("hashes")
        here = " ".join(titled.replace("`", "").split()).casefold()
        if start is None:
            if here == wanted:
                start, level = index + 1, len(hashes)
            continue
        if len(hashes) <= level:
            return lines[start:index]
    return None if start is None else lines[start:]


def rows(lines: list[str]) -> list[str]:
    """The register's own rows: every table row under the heading, less the header.

    ⚠️ The first row is the table's header by the format's own rule, and a row
    of dashes is its separator. Everything else under that heading is a record
    of coverage, including the header of a second table written there -- which
    reddens as a row naming no case rather than being guessed at.
    """
    return table(lines)[1]


def table(lines: list[str]) -> tuple[list[str], list[str]]:
    """The table's header cells, and its rows less the header."""
    found = [l.strip() for l in lines if l.strip().startswith("|") and not SEPARATOR.match(l.strip())]
    return (cells(found[0]) if found else []), found[1:]


def cells(row: str) -> list[str]:
    """A table row's cells. ⚠️ A `|` inside a code span is the span's, not a cell boundary."""
    out: list[str] = []
    current: list[str] = []
    in_code = False
    for char in row.strip():
        if char == "`":
            in_code = not in_code
        if char == "|" and not in_code:
            out.append("".join(current))
            current = []
            continue
        current.append(char)
    out.append("".join(current))
    if out and not out[0].strip():
        out = out[1:]
    if out and not out[-1].strip():
        out = out[:-1]
    return out


def normalised(text: str) -> str:
    return " ".join(text.replace("`", "").split()).casefold()


def column(header: list[str], title: Optional[str]) -> Optional[int]:
    """Where the header carries that title, or None."""
    if title is None:
        return None
    wanted = normalised(title)
    for index, cell in enumerate(header):
        if normalised(cell) == wanted:
            return index
    return None


def case_names(row: str, covers_at: Optional[int]) -> list[str]:
    """What a row names as its case or scenario: every name outside the covered-trees cell.

    Where no covered-trees column is read, that is every name in the row, which
    is the reading a register of file rows has always had.
    """
    if covers_at is None:
        return named_in(row)
    return [
        name
        for index, cell in enumerate(cells(row))
        if index != covers_at
        for name in named_in(cell)
    ]


def covered_trees(row: str, covers_at: Optional[int]) -> list[str]:
    """The trees a row's covered-trees cell names, in the same two forms a case is named in."""
    if covers_at is None:
        return []
    found = cells(row)
    if covers_at >= len(found):
        return []
    return [tree.strip().strip("/") for tree in named_in(found[covers_at]) if tree.strip().strip("/")]


def node_id(named: str) -> tuple[str, Optional[str]]:
    """A name split into the case it is in and the scenario it names, None for a whole case."""
    if NODE_SEPARATOR not in named:
        return named, None
    path, scenario = named.split(NODE_SEPARATOR, 1)
    parts = scenario.split(NODE_SEPARATOR)
    parts[-1] = PARAMETERS.sub("", parts[-1])
    return path, NODE_SEPARATOR.join(parts)


def scenarios_in(text: str) -> Optional[set[str]]:
    """The scenarios a case's source states, by the runner's default collection rule.

    ⛔ Read from the source and never from the runner's own collection: a
    collection imports the suite, and an end-to-end suite's imports are where
    the stack, the credential and the spend live. The rule read is pytest's
    default -- a `test`-prefixed function the module binds, and a `test`-prefixed
    method a `Test`-prefixed class defines or inherits, where neither it nor a
    base defines `__init__`, nested classes joined by `::`. A definition under a
    module-level `if`, `try` or `with` is read, both branches, and a
    `test`-prefixed name a `from … import` binds is a scenario.

    None where the text is not Python a parser reads, and where a scenario the
    module states is out of this file's sight: a base class or a `Test` class
    imported from elsewhere. A node-id row naming such a case has nothing it can
    be held against whole, so it is reported unreadable rather than held against
    a list that is short.
    """
    import ast
    try:
        module = ast.parse(text)
    except (SyntaxError, ValueError):
        return None

    class OutOfSight(Exception):
        """A scenario this source states and this file cannot read."""

    def statements(body: list[ast.stmt]) -> list[ast.stmt]:
        """Every statement a body binds names with, through `if`, `try` and `with` blocks."""
        out: list[ast.stmt] = []
        for node in body:
            if isinstance(node, ast.If):
                out += statements(node.body) + statements(node.orelse)
            # ⚠️ `TryStar` exists from 3.11, and a rendered copy runs on whatever
            # interpreter an adopter's runner carries.
            elif isinstance(node, ast.Try) or (
                sys.version_info >= (3, 11) and isinstance(node, ast.TryStar)
            ):
                out += statements(node.body) + statements(node.orelse) + statements(node.finalbody)
                for handler in node.handlers:
                    out += statements(handler.body)
            elif isinstance(node, (ast.With, ast.AsyncWith)):
                out += statements(node.body)
            else:
                out.append(node)
        return out

    top = statements(module.body)
    classes = {node.name: node for node in top if isinstance(node, ast.ClassDef)}

    def defines_init(cls: ast.ClassDef) -> bool:
        return any(
            isinstance(item, (ast.FunctionDef, ast.AsyncFunctionDef)) and item.name == "__init__"
            for item in statements(cls.body)
        )

    def read_class(cls: ast.ClassDef, seen: frozenset[str]) -> tuple[set[str], bool]:
        """The scenarios a class carries, own and inherited, and whether it has an `__init__`."""
        found: set[str] = set()
        has_init = defines_init(cls)
        for base in cls.bases:
            if isinstance(base, ast.Name) and base.id == "object":
                continue
            if not (isinstance(base, ast.Name) and base.id in classes and base.id not in seen):
                raise OutOfSight
            inherited, base_init = read_class(classes[base.id], seen | {base.id})
            found |= inherited
            has_init = has_init or base_init
        for node in statements(cls.body):
            if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)) and node.name.startswith("test"):
                found.add(node.name)
            elif isinstance(node, ast.ClassDef) and node.name.startswith("Test"):
                nested, nested_init = read_class(node, seen | {node.name})
                if not nested_init:
                    found |= {f"{node.name}{NODE_SEPARATOR}{name}" for name in nested}
        return found, has_init

    found: set[str] = set()
    try:
        for node in top:
            if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)) and node.name.startswith("test"):
                found.add(node.name)
            elif isinstance(node, ast.ClassDef) and node.name.startswith("Test"):
                scenarios, has_init = read_class(node, frozenset({node.name}))
                if not has_init:
                    found |= {f"{node.name}{NODE_SEPARATOR}{name}" for name in scenarios}
            elif isinstance(node, ast.ImportFrom):
                for alias in node.names:
                    bound = alias.asname or alias.name
                    if bound.startswith("Test"):
                        raise OutOfSight
                    if bound.startswith("test"):
                        found.add(bound)
    except OutOfSight:
        return None
    return found


def named_in(row: str) -> list[str]:
    """Every path a row names, in the two forms a register writes one."""
    named: list[str] = []
    for pattern in (CODE_SPAN, LINK_TARGET):
        for m in pattern.finditer(row):
            path: str = m.group(1)
            named.append(path.strip())
    return named


def resolved(named: str, suite: str) -> list[str]:
    """The paths a named case could be: repository-relative, or under the suite."""
    cleaned = named.strip().lstrip("./")
    return [cleaned, f"{suite}/{cleaned}"]


def written_down(lines: list[str]) -> set[str]:
    """Each written exemption, as one normalised line.

    A heading inside the section is its own structure rather than an entry, and
    a blank line is nothing. What is left is what somebody wrote down.
    """
    return {
        " ".join(line.split())
        for line in lines
        if line.strip() and not HEADING.match(line)
    }


# --- the checks -------------------------------------------------------------


def check_the_register_and_the_suite_agree(subject: Subject) -> list[str]:
    """Both directions, and each half's absence reported as that half.

    ⛔ The cascade is what this must not do: an absent register makes every case
    rowless and an absent suite makes every row dangling, so a project carrying
    one half would have its whole content reported as broken with the one real
    fact buried in it (§ 15).
    """
    missing: list[str] = []
    if subject.register_now is None:
        missing.append(
            f"the register `{subject.register}` is not in the tree, so what the suite "
            "covers is recorded nowhere. That half is missing — the cases are not held "
            "to anything until it exists."
        )
    if not subject.cases_now:
        where = "holds no tracked file" if not subject.suite_tracked else (
            f"holds no tracked file matching `{subject.glob}`"
        )
        missing.append(
            f"the suite root `{subject.suite}` {where}, so there is no case list to "
            "compare. That half is missing — a register with rows and no suite is held "
            "to nothing."
        )
    if missing:
        return missing

    # ⚠️ Never None here, the absent register having returned above.
    lines = section(subject.register_now or "", subject.heading)
    if lines is None:
        return [
            f"`{subject.register}` carries no heading `{subject.heading}`, so the table "
            "this check reads is not there. The heading is configuration: either write "
            "it in the register, or state the one the register already uses."
        ]

    problems: list[str] = []
    header, body = table(lines)
    covers_at = column(header, subject.covers)
    if subject.covers is not None and covers_at is None:
        problems.append(
            f"{subject.register}: the table under `{subject.heading}` carries no column "
            f"`{subject.covers}`, which `{FACET}.covers` names as the trees a row covers. "
            "Either add the column, or state the header the table already uses."
        )
    # A case listed whole, and the scenarios of a case listed one by one.
    recorded: set[str] = set()
    by_scenario: dict[str, set[str]] = {}
    # A case a node-id row names whose source no parser reads: named, and
    # already reported as unreadable rather than a second time as unnamed.
    unread: set[str] = set()
    for row in body:
        shown = " ".join(row.split())[:70]
        candidates = case_names(row, covers_at)
        if not candidates:
            problems.append(
                f"{subject.register}: a row names no case at all: {shown}. A row names "
                "its case in a code span or a link target (§ 15) — a path written bare is "
                "not read, and a row about nothing is a record nothing can be missing from."
            )
            continue
        hit = False
        for named in candidates:
            path, scenario = node_id(named)
            found = [case for case in resolved(path, subject.suite) if case in subject.cases_now]
            if not found:
                continue
            hit = True
            if scenario is None:
                recorded.update(found)
                continue
            for case in found:
                stated = subject.scenarios(case)
                if stated is None:
                    unread.add(case)
                    problems.append(
                        f"{subject.register}: a row names the scenario `{named}`, and the "
                        f"scenarios of `{case}` cannot be read from its source: {shown}. A "
                        "node-id row is held against the scenarios the source states (§ 15), "
                        "so a case no parser reads, or one whose base class or `Test` class is "
                        "imported from elsewhere, can only be listed whole."
                    )
                elif scenario not in stated:
                    # The case is still named by scenario, so what else it
                    # states is held per scenario below, not as an unnamed case.
                    by_scenario.setdefault(case, set())
                    problems.append(
                        f"{subject.register}: a row names the scenario `{named}`, which "
                        f"`{case}` does not state: {shown}. A row naming a scenario that is "
                        "not there records coverage that is gone."
                    )
                else:
                    by_scenario.setdefault(case, set()).add(scenario)
        if not hit:
            problems.append(
                f"{subject.register}: a row names {', '.join(repr(c) for c in candidates)}, "
                f"which is no case under `{subject.suite}` matching `{subject.glob}`: {shown}. "
                "A row naming a file that is not there records coverage that is gone."
            )
        if subject.tracked is not None:
            for tree in covered_trees(row, covers_at):
                if not any(under(path, tree) for path in subject.tracked):
                    problems.append(
                        f"{subject.register}: a row covers `{tree}`, which holds no tracked "
                        f"file: {shown}. A covered tree that is gone makes every change "
                        "read as reaching no scenario."
                    )
    for case in sorted(subject.cases_now - recorded - set(by_scenario) - unread):
        problems.append(
            f"{case}: is a case and no row of `{subject.register}` under "
            f"`{subject.heading}` names it. Coverage nobody recorded reads as coverage "
            "nobody has."
        )
    # ⛔ A case some row lists by scenario and none lists whole is held per
    # scenario: one listed scenario must not stand for the rest of the file.
    for case in sorted(set(by_scenario) - recorded):
        for scenario in sorted((subject.scenarios(case) or set()) - by_scenario[case]):
            problems.append(
                f"{case}{NODE_SEPARATOR}{scenario}: is a scenario of a case `{subject.register}` "
                "lists by scenario, and no row names it. Coverage nobody recorded reads as "
                "coverage nobody has — name it, or list the case whole."
            )
    return problems


def check_an_uncovered_change_is_written_down(subject: Subject) -> list[str]:
    """A change in a judged tree carries a case, a row, or a written exemption."""
    touched = subject.touched_judged()
    if not touched:
        return []

    new_cases = subject.cases_now - subject.cases_before
    rows_now = set(map(str.strip, rows(section(subject.register_now or "", subject.heading) or [])))
    rows_before = set(
        map(str.strip, rows(section(subject.register_before or "", subject.heading) or []))
    )
    new_rows = rows_now - rows_before
    exempt_now = written_down(section(subject.register_now or "", subject.exemptions) or [])
    exempt_before = written_down(
        section(subject.register_before or "", subject.exemptions) or []
    )
    new_exemptions = exempt_now - exempt_before

    if new_cases or new_rows or new_exemptions:
        return []
    return [
        f"this change touches {len(touched)} file(s) in a judged tree "
        f"({', '.join(touched[:5])}{', …' if len(touched) > 5 else ''}) and carries none "
        f"of the three: no new case under `{subject.suite}` matching `{subject.glob}`, no "
        f"new row under `{subject.heading}` of `{subject.register}`, and nothing new under "
        f"`{subject.exemptions}` there. An uncovered change is allowed; an uncovered change "
        "nobody wrote down is not (§ 15) — add the case, record the row, or write down what "
        "is not covered and why."
    ]


CHECKS = [
    ("the register and the suite agree", check_the_register_and_the_suite_agree),
    ("an uncovered change is written down", check_an_uncovered_change_is_written_down),
]


def run(subject: Subject) -> dict[str, list[str]]:
    return {name: check(subject) for name, check in CHECKS}


# --- what the run reports rather than holds ---------------------------------
#
# ⛔ Neither of these is a verdict, and both are § 15's: what is deliberately
# uncovered is readable in one place rather than inferred from an absence, and a
# tree the configuration does not judge is named rather than silently skipped.


def reported(subject: Subject) -> list[str]:
    out: list[str] = []
    lines = section(subject.register_now or "", subject.exemptions)
    if lines is None:
        out.append(
            f"no `{subject.exemptions}` heading in `{subject.register}` yet, so a change "
            "that cannot be covered has nowhere compliant to say so."
        )
    else:
        written = sorted(written_down(lines))
        before = written_down(section(subject.register_before or "", subject.exemptions) or [])
        if not written:
            out.append(f"`{subject.exemptions}`: nothing is written down as uncovered.")
        for entry in written:
            mark = " (new in this change)" if entry not in before else ""
            out.append(f"deliberately not covered{mark}: {entry[:110]}")

    judged = ", ".join(f"`{t}`" for t in subject.judged)
    out.append(f"judged: {judged} — a change outside these passes unremarked (§ 15).")
    unjudged = subject.touched_unjudged()
    if unjudged:
        shown = ", ".join(unjudged[:8]) + (", …" if len(unjudged) > 8 else "")
        out.append(
            f"touched and not judged: {len(unjudged)} file(s) — {shown}. A reviewer "
            "stands in for the judgement here."
        )
    out.append(
        "a row is read from a code span or a link target, and a case is a **tracked** "
        "file: an untracked case file is not a case, and a path written bare in a row "
        "names nothing."
    )
    body = rows(section(subject.register_now or "", subject.heading) or [])
    if any(NODE_SEPARATOR in name for row in body for name in named_in(row)):
        out.append(
            "a name holding `::` is one scenario, held against the scenarios the case's "
            "source states by pytest's default collection rule, read without running it: "
            "a scenario a project's own collection settings add is not seen, a "
            "parametrised id is held as the function it instantiates, and a case whose "
            "base class or `Test` class is imported from elsewhere is unreadable."
        )
    return out


class Reach:
    """What a change reaches: each scenario with the touched files that reach it, and the rest."""

    def __init__(self, reached: Dict[str, List[str]], unreached: List[str]):
        self.reached = reached
        self.unreached = unreached


def reaches(subject: Subject) -> Optional[Reach]:
    """The scenarios this change reaches, read off the rows' covered trees.

    A touched file reaches a row when it sits in a tree that row covers, or when
    it is the case that row names. ⛔ A touched file no row reaches is listed as
    reaching no scenario and never dropped: it is a file nobody recorded the
    coverage of, which is not the same as a file nothing needs to run for.
    None where the project names no covered-trees column, which is no subject.
    """
    if subject.covers is None:
        return None
    lines = section(subject.register_now or "", subject.heading)
    if lines is None:
        raise Unreadable(f"`{subject.register}` carries no heading `{subject.heading}`.")
    header, body = table(lines)
    covers_at = column(header, subject.covers)
    if covers_at is None:
        raise Unreadable(
            f"the table under `{subject.heading}` carries no column `{subject.covers}`."
        )
    reached: Dict[str, List[str]] = {}
    seen: set[str] = set()
    for row in body:
        targets: list[str] = []
        named_cases: set[str] = set()
        for named in case_names(row, covers_at):
            path, scenario = node_id(named)
            for case in resolved(path, subject.suite):
                if case in subject.cases_now:
                    named_cases.add(case)
                    targets.append(case if scenario is None else f"{case}{NODE_SEPARATOR}{scenario}")
        trees = covered_trees(row, covers_at)
        hits = sorted(
            path for path in subject.touched
            if path in named_cases or any(under(path, tree) for tree in trees)
        )
        # ⚠️ A row naming no case that is there reaches nothing runnable, so the
        # files it covers stay in the unreached list rather than vanishing.
        if not hits or not targets:
            continue
        seen.update(hits)
        for target in targets:
            reached.setdefault(target, [])
            reached[target] = sorted(set(reached[target]) | set(hits))
    return Reach(reached, sorted(subject.touched - seen))


def hold(root: str, facet: Facet) -> int:
    """Read one subject, run both comparisons, print the verdict, return the status.

    ⛔ One function for both callers -- the toolkit's own `main` below the
    sentinel and the vendored copy's `vendored_main` above it -- so the two
    cannot print different verdicts over the same change.
    """
    try:
        subject = read_subject(root, facet)
    except Unreadable as exc:
        print(f"nothing could be held: {exc}", file=sys.stderr)
        return 1

    results = run(subject)
    for name, found in results.items():
        print(f"  {'FAIL' if found else 'ok  '}  {name}")
    print("\nWhat this run reports rather than refuses:")
    for line in reported(subject):
        print(f"  - {line}")

    problems = [problem for found in results.values() for problem in found]
    if problems:
        print(f"\n{len(problems)} problem(s):\n")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print(
        f"\nEvery case under `{subject.suite}` has a row, every row names a case, and this "
        "change carries a case, a row, or a written exemption."
    )
    return 0


def vendored_main(argv: list[str]) -> int:
    """The rendered copy's entry point: the facet rendered in, the checkout read.

    ⛔ **It reads no configuration and imports nothing of the toolkit's**: the
    checkout holds this file, the suite and the register, and the event states
    the base -- nothing else is assumed to be there.
    """
    parser = argparse.ArgumentParser(
        description="Hold this repository's end-to-end register and this change to both.",
    )
    # ⛔ Strict: an argument this copy does not take is refused rather than
    # ignored, so a flag meant for the toolkit's copy is never read as a run.
    parser.parse_args(argv)
    if not STATED:
        print(
            "This copy holds no facet, so there is no register to hold. The facet is "
            "the project's own and is rendered in by the install step.",
            file=sys.stderr,
        )
        return 2
    return hold(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), STATED)


if __name__ == "__main__":
    sys.exit(vendored_main(sys.argv[1:]))
