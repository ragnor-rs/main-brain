# Process

How work is tracked, built, reviewed and shipped. The architecture it applies to
is in [`architecture.md`](architecture.md).

The process is deliberately heavier than a one-week prototype needs, for one
reason: the standing constraint on this project is that it must not depend on a
single undocumented developer (see the risk register in
[`decisions.md`](decisions.md)). Issues, pull requests, review and CI are what make
the work legible to someone who did not write it.

## Work tracking

**All work is GitHub issues.** No task lists in documents — a list in a document
goes stale the moment work starts.

| | |
|---|---|
| Issues | `github.com/ragnor-rs/main-brain/issues` |
| Board | [Main Brain](https://github.com/users/ragnor-rs/projects/2) — Kanban: `Todo → In Progress → Merged → Done` |
| Labels | Component: `ingest`, `backend`, `bot`, `embeddings`, `postgres`, `infra`, `docs` — one per container but `vision`, whose work is filed under `backend`, plus the two that are not containers. Process: `needs info`, `deferred`, `priority:top` |
| Types | `Task`, `Bug`, `Feature` |
| Version | A GitHub **milestone** titled by its number alone — `0.1`, `0.2`, `1.0`, `2.0`, `3.0` — so the title states the order with no second rule. A version is not a label — **exactly one applies**, and the platform enforces the ceiling. **Every issue carries one**, work that serves the build included: a CI workflow, the module graph or this document carries the version whose process it serves — the one in flight for work on the current build, and a later one for that version's own machinery, as the remote deploy path is. The field answers two questions: which increment an issue belongs to, and — for a card that waits on a deploy — which deploy finishes it, since the sweep selects on it and a card without one is finished by no deploy at all. Because process work is counted beside increment work, the progress bar says how much of a version's own backlog is left rather than how close the increment is to being shown |

**`Done` means nothing further is required for the change to be doing its job.**

A change that serves users is doing its job once it is running where its version runs, so
its card waits in `Merged` until a deploy to that environment. A change that serves the build —
documentation, a CI workflow, a test, an architecture rule, a deploy script — is
doing its job the moment it is on `main`, because that is where CI and the issue loop read it
from. Its card belongs in `Done`, and the bookkeeping pass is what puts it there.

**Which environment that is follows the version.** Versions 0.1 and 0.2 run on the
dev stack — one personal archive on the developer's machine — so a stack-wide dev
deploy is what puts a 0.1 or 0.2 change where it does its job, and its card is
`Done` once that deploy succeeds. Every later version runs on the office
machine, so its cards wait for production.

**The board tells the two apart by the paths the closing change touched.** `Done` has two
writers in `.claude/mjolnir.yaml`: the procedure, for a change whose every path is a file no image
is built from, and the deploy role, for everything else. The list leans one way, so a change it
misreads is a change that serves the build and still waits for the next stack-wide deploy to its
version's environment, never one that finishes before it ships. A scaffold is that case: it adds
Gradle modules, images and a Compose file, so by path it is deployable, though deploying it
starts processes that do nothing. For versions 0.1 and 0.2 the cost is a card that stays in
`Merged` until a dev deploy, which a session runs freely; a later version's card waits for
production, as every card of that version does.

⚠️ **A card that waits for production cannot leave `Merged` yet.** `scripts/deploy.sh`
refuses `prod` and the remote path is version 1.0, so a later version's card stays
where it is until that path exists. That is a queue rather than a stall: a sweep takes
every card of its version at once, so the backlog drains in one deploy whenever that
version runs.

A stack-wide deploy syncs the tree and rebuilds everything, so everything merged since
the last one goes live together. The move out of `Merged` is therefore a sweep rather
than a per-card judgement, over the cards whose version that environment serves. A
per-service deploy sweeps nothing — rebuilding the bot says nothing about a merged
change to the backend.

**The built-in workflow that fires when an item closes points at `Merged`.** It is what
moves a card, since every pull request carries `Closes #<n>`, and it points there
because the platform cannot read a diff and so cannot tell the two end states apart —
landing every close on `Merged` at least never claims something is live when it is not.
GitHub exposes project workflows for reading only, with no update mutation, so the
pointing is a web-interface setting and nothing in the repository can assert it; the
check that it holds is where a card lands when a pull request merges.

**Ordering is enforced by GitHub-native issue dependencies (`blocked_by`), not by
prose.** An issue with an open blocker cannot be started. This is what keeps the
build order — contract, then store, then retrieval, then frontend — from being
re-litigated every morning.

An issue is ready to start when it states the outcome, the acceptance check, and
which seam it touches. An issue that says only "add search" is not ready.

## The loop

**The loop's roles are the shared toolkit's, and what they read about this project is
`.claude/mjolnir.yaml`** — the board and its columns, the labels carrying type and priority, the
milestone carrying the version, the readiness gate, what this project counts as done, the
caps, the issue templates and the guards, each stated there once and read rather than copied. A
step restated here would be a second copy of it. The roles are invoked namespaced, the deploy
among them.

⚠️ **The configuration is committed and does not load from a clone alone.** It names blocks and
one path on the machine that it supplies from an untracked file, for the reason `.gitignore`
states beside that file, and reads them at load; the toolkit is installed per machine. So a clone carries the process in this
document and every rule the configuration states, and a session on a machine without the
toolkit and that file holds none of them — which reads exactly like a session where the rules do
not apply. A working tree carries no copy of that file; the toolkit reads it, and the person
map beside it, from the primary checkout.

**What a rule costs if it is only written down, it is not written down.** The rules that
protect the shared machine, the spend and the merge are hooks rather than prose, and every one
of them is the toolkit's, reading the facets above. Where a rule acts on something only this
project knows — the Compose stack a tree started — the facet names a project script,
`scripts/stack.sh`, and the toolkit runs it.

| Rule | What happens |
|---|---|
| At most two Gradle builds | the call is **refused** while every place is held; what unblocks it is a place coming back — a holder finishing, or its lease expiring |
| At most one project Compose stack, the main checkout's included | refused while another working tree's stack is up or another tree's deploy is in flight; the refusal names a wait that holds a place in line, served in the order the waits arrived. The main checkout's standing stack is handed over by the deploy, or by a try start and the tree's teardown, rather than waited on |
| A merge of any pull request | refused until the change itself carries a recorded approval of the merge, given in answer to the ask put immediately before it |
| A gate CI has already run green on this commit | declined locally, in its canonical form only, with `MB_LOCAL_GATE` as the one escape |
| A command that spends | refused outright: the deploy, and the evaluation set |
| After a merge | that tree's stack comes down before the tree is removed, containers only and never the main checkout's, whose containers a try start stopped then start again; a stack still up, or a Docker daemon that cannot be reached, keeps the tree and is reported |
| At every session start | a tree whose branch has landed is reaped the same way, and a stack whose tree is gone is brought down |
| Entering a working tree | the toolkit reads its untracked private file and person map from the primary checkout, where the tree carries neither |

**The build cap is held by a lease rather than by a count of what is running**, so a build
started outside a guarded call is not in its count, and a lease outliving the call that took it
pins the cap until it expires. Refusal rather than a queue is what the lease buys in exchange:
there is no slot to wait for when the count cannot see everything that holds one.

**The stack cap is held by what is running**, counted by `scripts/stack.sh count` from the tree
asking: every other working tree whose stack is up, and every other tree a deploy is in flight
from. A stack therefore holds the slot for as long as it is up, and a deploy the deploy role
started detached holds it from its first second, though no lease follows it. The asking tree is
left out, so a redeploy is never held back by its own stack. **The main checkout's standing stack
is not counted**, because it never frees the slot by itself: a full deploy from a working tree
hands the slot over instead, stopping the main checkout's stack before its own starts and
starting it again once its own is down, on every way out of the deploy. **A try start hands it
over in two halves.** The try-it target, `dev-try`, stands a tree's stack up for a person to
drive: it stops the main checkout's stack the same way, keeps which containers it stopped in the
tree's `build/main-paused`, says whether the index had caught up, and returns with its own stack
up. The tree's teardown, the same `scripts/stack.sh down` that runs after a merge, brings that
stack down with its volumes kept and starts exactly those containers again; one that cannot
bring the tree's stack down keeps the main checkout's stopped and prints the command that starts
it. The teardown runs at the main checkout, from its copy of the script, so the hand-back is the
main checkout's once its `main` is pulled, and the try start itself the tree's once its branch
carries it. While the tree's stack is up, a full deploy from another tree waits for the slot and a
selective one is refused. A selective deploy from
a working tree is refused while the main checkout's stack is up, and a stack started any other
way is refused to a session. Because the count sees every holder, a refused deploy can wait for
the slot, in line and for up to an hour, rather than only being refused; a wait that runs out
stops, saying how many hold the slot and not which.

**The merge question is answered on the change rather than in the session**, which is what
makes an answer outlive the window that gave it: the guard reads a recorded answer on the pull
request, and refuses the merge where there is none, where the change cannot be resolved to a
number, or where the host could not be asked — a merge is not undone, so an unread record is
not an empty one. **And the merge is read back afterwards**, because both outcomes are silent:
the command can merge while printing nothing, and a refusal prints nothing either, so the
state comes from the pull request or from the remote refs and never from the absence of
output.

```
/mjolnir:file-work-item → /mjolnir:start N → work → /mjolnir:finish → /mjolnir:review → merge
                                             └─ /mjolnir:save at the end of a session ──┘
```

**Starting takes an item named on the invocation, or the next one this board's own order makes
available** — `scripts/board-next.sh` is what states that order here: the starting column,
demonstration-visible first. Finishing and reviewing fall back to the branch when given no
argument, and a session that opens on work somebody already started reads where it stands with
`/mjolnir:load` rather than inferring it.

**The order of work is kept in the milestones**, one per version and taken in sequence, with
the dependencies between issues as relations. `/mjolnir:close-out`, run after a batch lands,
brings the backlog, those relations and the milestone back into agreement; the board is a view
of the same issues.

`/mjolnir:save` ends a working session: it brings the board current — including the cards a
merge already finished — and commits the branch HEAD is on. It never opens or merges a pull
request and never decides anything; anything that is a judgement call gets reported instead.
Releasing a merged branch's stack is not among its steps, because removing the branch's tree
brings its stack down first; what a save owes is to name a stack that is still up and why.
`/mjolnir:deploy` is separate, and refuses any target whose path is not implemented rather
than improvising one.

The loop runs per checkout, so several working trees can run it at once: each cuts its
branch from `origin/main` rather than holding `main`, and each names its own scratch
files. What stays shared is shared deliberately. The board is one board, and neither sweep
is confined to the cards of the checkout it runs from: a save takes the `Merged` cards its
own diff finished, a deploy takes those of the version it deployed for, and both reach
other people's work. Production is one machine, and a deploy asks for
approval before it touches it. Local `main` is nobody's job: no step of the loop moves
it, so a checkout that wants it current pulls it by hand.

⚠️ **A dev deploy writes `Done` to that shared board, so only the primary checkout sweeps.**
The dev stack is per checkout — see below — so a deploy in a worktree brings up a Compose
project of its own, and that stack is nobody's afterwards. A full deploy from a worktree brings
its stack down once its suites have given their verdict, or once it stops short of them, so
the slot frees without waiting for the merge, and starts the main checkout's stack again, which
it stopped for its length; a selective one leaves its stack up, and so does a try start, until
the tree's teardown brings it down and starts the main checkout's stack again. Retiring a merged worktree takes
its containers down first and then removes the directory, so what outlives it is the volume
holding that stack's store, which `docker volume rm` is for once the data is not wanted.
A card marked `Done` would then point at a stack that happens to exist rather than at
the machine's dev stack. The primary checkout is the repository root — the one a worktree's
`.claude/worktrees/` path sits under — and a deploy from anywhere else reports what it would
have swept instead of sweeping it.

**The dev stack is per checkout, with two exceptions.**
`docker-compose.yml` sets no project name, so Compose derives one from the directory and
each worktree gets its own containers, database and — bar the one volume below — volumes.
Both sides find the same project without being told — `scripts/deploy.sh` and
`e2e/config.py` each resolve the root from their own location — so a deploy and the suite
that checks it are always the same tree.

The local models' weights are the first exception: one cache for the machine, declared
`external` in Compose under a fixed name and created by `scripts/deploy.sh`, since Compose
will not create what it does not own. They are gigabytes; the embeddings
sidecar and the vision model fetch them once and then only read them, and which bytes they fetch
follows from the model each names alone. So a
copy per worktree costs disk and buys no isolation. Being external, the cache also outlives
`docker compose down -v` in any one worktree: tearing a dev stack down is bounded by that
stack.

The account is the second. The end-to-end suite plants real messages into one real
Telegram account, and there is only one. Two sessions running the suite at the same time
read each other's messages as their own, so that step is not safe to run concurrently:
check before starting.

### What this project adds to the roles

The steps are the roles' own. What follows is this build's, and is not derivable from the
configuration they read:

- **Ground a request in `docs/` before filing it.** Every issue traces to a requirement or a
  named gap, and a request contradicting a recorded decision gets raised rather than quietly
  filed. Findings, ideas and proposals are not work that appeared; they reach the board once
  somebody decides to act on them.
- **A prerequisite is a `blocked_by` edge and never a text mention**, because the edge is what
  the readiness gate reads and prose is what it cannot.
- **Which end state a change earns is read off the paths it touched**: a change inside the
  build's own files is `Done` on merge, and any other waits for a deploy to the environment its
  version runs on. See "Work tracking" above.
- **A test plan item has to be mechanically checkable**, and a box is ticked once its check has
  passed. For a documentation change that means greps and scripts against the actual files; a
  check worth keeping is added to `scripts/check-docs.sh` rather than left in a plan that is
  thrown away with the pull request.
- **The two tiers CI cannot run are the reviewing pass's**, and they run even where the review
  found nothing: a clean review says nothing about whether the suites pass. The report names
  which tiers actually ran.
- **Where a finding has more than one reasonable reading, raise it** rather than silently
  picking one.

### The deploy

`/mjolnir:deploy` runs it, against the targets `.claude/mjolnir.yaml` states. Two environments: **dev** on the developer's machine and **production** on the office
machine. Only dev is implemented; `scripts/deploy.sh` refuses production by name rather
than improvising an ssh sequence against a host that holds a live Telegram session. The
remote path is version 1.0, so this build runs on dev throughout, the demonstration
included.

A dev deploy builds the fat jars, builds the images, brings the stack up and — when it is
a full deploy — waits for the index pass and then recognition to catch up and runs the
end-to-end suite, with the
evaluation set behind `--eval`. A remote
deploy will instead build the jars
locally, sync the tree and jars to the host, and `docker compose build && up` there, so
the host needs no JDK. Migrations run on backend startup.

**Guardrail: a deploy to production replaces live containers.** Never run
it without explicit approval for that specific deploy; a session is refused it outright, and so
is a deploy that runs the evaluation set. A dev deploy needs no approval, and a session runs it
freely, but it does need capacity: it brings up a stack and builds the jars, both machine-wide,
so it **queues for a slot** when the caps below are full. A stack-wide one writes `Done` to the
shared board, so what it sweeps is bounded by the conditions the dev target holds — this
section's clean-tree requirement among them, and the primary-checkout one above — rather than
by how often it runs.

A successful stack-wide deploy then sweeps the `Merged` cards of the version that
environment serves — dev finishes versions 0.1 and 0.2, production finishes 1.0 and every version after it — and
nothing else finishes a card that waits on a deploy. A card whose change is inside the build's
own files is not the deploy's to move, and the sweep reports it for the bookkeeping pass. The sweep requires HEAD to have
been `origin/main` with a clean tree, because neither environment ships a commit: dev
builds the images from the working tree, and the remote path rsyncs it. From a feature
branch, a dirty tree, or a `main` left behind by a merge nobody has pulled, what is live
is not what is merged, and the board would be asserting something untrue. A
single-service deploy sweeps nothing, and neither does a deploy that left a card's own
version untouched.

#### Operating the dev stack

What follows is what the configuration cannot say: how to read a deploy and what to do with the
stack it leaves.

- **What a full deploy needs before it builds.** The memory and processors the
  [deployment budget](architecture.md#operational-constraints) states. A `.env` in the root it runs from — a tree holds
  the main checkout's as a link, made by `scripts/tree-setup.sh` when the tree is cut, beside a
  link to `e2e/.env.local`, without which the suite skips every case that drives Telegram. At least
  one account's file: a tree is cut without any, so `ACCOUNTS_HOST_PATH` in `.env` names a directory
  every checkout shares. And the suites' client libraries: `pip install -r e2e/requirements.txt` and the evaluation set's
  requirements file, into a virtual environment at the main checkout's `.venv`, which the script
  runs the suites under wherever it exists, or else into whichever `python3` comes first on the
  path. A deploy is run by a person's shell and by the deploy role alike, and only the first of
  those is the same path for both. The script checks all of
  it before building and names the fix. A selective deploy runs no suite and needs neither
  library.
- **What is actually up**, which the build cap's leases do not say: a lease is held by a call,
  not by what is running, so the two disagree in both directions. The stack cap counts what is
  running, and these are the readings behind it: the stacks that are up, of which every working
  tree's counts and the main checkout's does not, and the deploys in flight, each counting for
  the tree it runs from. A stack is identified by its `working_dir` label and never by its project
  name, a deploy by the directory its process runs in, and a build is the greater of the Gradle
  client count and the busy daemons, never their sum:

  ```bash
  docker ps --format '{{.Label "com.docker.compose.project.working_dir"}}\t{{.Label "com.docker.compose.project"}}' | sort -u
  for pid in $(pgrep -f "scripts/deploy[.]sh"); do lsof -a -p "$pid" -d cwd -Fn | sed -n 's/^n//p'; done | sort -u
  ps ax -o pid,etime,command | grep "[G]radleWrapperMain"
  ps ax -o pid,%cpu,command | grep "[G]radleDaemon"
  ```

  An unmerged tree's stack is another session's live work, and the main checkout's stack holds
  the archive: neither is a session's to take down by hand. The one exception is the deploy's
  own pause of the main checkout's stack, which a full deploy starts again when it ends and a try
  start leaves to the tree's teardown.
- **One `ingest` container per sessions directory.** It holds every account's session, at
  `<source>/<account>/`. `SESSIONS_HOST_PATH` is one path while `.env` is one shared file, so whichever `ingest` starts second fails on the session's lock indefinitely
  while the deploy looks green. The stack cap and the deploy together keep a second stack from
  starting, whether or not it would ingest: a worktree's deploy waits while another working
  tree's stack is up or another deploy is in flight, and a full one stops the main checkout's
  stack for its length and starts it again at its end, and a try start stops it until the tree's
  teardown, so the bot and ingestion pause while either runs. Where the worktree's own stack would not come down, the main checkout's stays stopped,
  and the deploy prints the command that starts it. `INGEST_ENABLED=false` switches one deployment's ingestion off and is set for one
  deploy, never in `.env`, which every tree reads.
- **Read a run by its skip lines, not its exit code.** Three things skip when unconfigured, and
  each names what it wanted: the cases that drive the interface, the cases that ask about a
  subject, and the whole evaluation set when its store password, shared secret or model
  credential is absent. An index that has not caught up deselects every case needing material,
  announced in a `==>` line rather than a skip line, so a run reporting fewer cases measured less
  than it looks. A stack that is down fails rather than skipping, and a wrong `MB_E2E_TARGET`
  exits the whole run non-zero. The evaluation set prints three scores and the case count behind
  each, and under them the commitments recognition missed and invented, each with what it was
  counted over; the numbers, not the colour, are what make one run comparable with the last.
- **Neither suite runs against production.** The end-to-end suite plants real messages into a
  real account, and the evaluation set seeds a fixture corpus of its own; `MB_E2E_TARGET` accepts
  only `dev`.
- **Healthy is not ready, for the embeddings sidecar.** Its healthcheck is liveness only, because
  it loads gigabytes of weights at startup and must not be restarted for being slow. Read its
  readiness instead, and its log if that stays false:
  `docker compose exec -T embeddings python -c "import urllib.request;print(urllib.request.urlopen('http://localhost:8000/health').read())"`.
  The backend's health is read from inside its container, since the one port it publishes is the app's:
  `docker compose exec -T backend curl -fsS http://localhost:8080/health`.
- **The vision model's first start downloads about 3 GB**, and a deploy does not wait for it: until
  it is up pictures wait undescribed and everything else works. `docker compose ps vision` says
  whether it is healthy.
- **What the pictures still owed will cost is read in the backend's log.** Describing a picture costs
  this machine's time and no money. Each batch says how many it read, how many are left and what
  those would take at the pace so far; what one picture cost is in its `message_picture` row. A
  picture the store does not hold arrives when its conversation is re-read from the source.
- **Ingestion connected is read in its log**, as a recent sync, not from the process being up.
  Two states read as up, quiet and reading nothing, and the log tells them apart: a deployment
  switched off by `INGEST_ENABLED`, which says so once at startup, and one waiting for a session
  to be minted.
- **Minting a session is a person's step, taken once per account on a machine.** `docker compose run
  --rm ingest login` reads a code from the console (remotely, `ssh -t`, because a plain `ssh` gives
  it no terminal), and sessions are refused it. Where several accounts are configured, the label of
  the one to sign in follows `login`. The stack can stay up meanwhile, and the accounts already
  signed in go on being read: a sign-in opens only its own account's session. An account whose
  session the platform stops accepting is closed and waited for in the same way, so its new sign-in
  needs no restart either, once the log asks for it. Two `ingest`
  containers reading one session directory cannot run together. Repeated sign-ins can soft-lock the
  account for about a day, so the service never initiates one, a session file is never copied
  between machines, and where the session lives is settled in `.env` before signing in.
- **An account is a file in the directory of its source**, called after it and copied from the
  example beside it: `accounts/telegram/sales.env` is the Telegram account `sales`. `docker compose
  restart ingest` reads it, and then it is signed in. Taking one out is removing its file and
  restarting, and what it captured stays. The files are git-ignored, and
  `ACCOUNTS_HOST_PATH` in `.env` points every checkout at one set of them. How each
  account stands is read from the store:

  ```bash
  docker compose exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "SELECT source, account, complete_through, last_success_at, last_failure_at, last_failure_kind, last_failure_note, backfill_complete, backfill_reached FROM ingest_state"'
  ```
- **A hole behind the front edge is a re-read, with the service stopped.** A corpus that has only
  fallen behind closes the gap itself on the next start. A page an interrupted pass skipped is
  `docker compose run --rm ingest reread`, or `… reread <conversation>` for one; it records the
  request and exits, opening no session. The service is stopped first because the beliefs a
  re-read clears are the running process's own memory, and started again afterwards, which is what
  spends the request.
- **A restarting `ingest` is an account's file missing, misplaced or incomplete**, most of the time;
  its log names the file, and the variable where one is wanted.
- **Volumes persist, and nothing in a deploy removes one.** The store holds years of re-ingested
  history, which costs days of rate-limited backfill to rebuild. The model weights are one
  external volume, `mainbrain-embeddings-models`, shared by every tree; removing it costs every
  tree a cold fetch of several gigabytes. A disk that fills mid-fetch can take the Docker daemon
  down with every call returning 500, which reads as a broken deploy and is not one: prune images
  and build cache first.
- **The remote path, when it is built,** must exclude `.claude/worktrees/` and the toolkit's two
  untracked files from what it syncs, since rsync reads no `.gitignore`; must create the shared
  weights volume on the host, where `up` fails without it; and must read the host's address from
  the environment rather than a default, the machine's address not being stable.

## Branches, commits, and merges

- `main` is always green and always deployable.
- **Everything goes through a pull request. Never push to `main` directly.** The
  platform cannot enforce this yet (see "Not yet decided"), which makes it a rule
  to keep rather than a rail to lean on — the PR is what leaves a reviewable record
  of why a change was made, and that record is the point.
- One issue, one branch, one PR. `feature/<n>-<slug>` or `bugfix/<n>-<slug>`, where
  `<n>` is the issue number and `<slug>` is its title lowercased with non-alphanumeric
  runs collapsed to `-`, trimmed to about fifty characters. `bugfix` when the issue's type is
  **`type:bug`**, `feature` for `type:feature` and `type:task` alike. The type is one of three
  `type:`-prefixed labels, exactly one per issue: a repository owned by a user account has no
  issue-type field, since types are defined per organisation, so the prefix convention carries
  it. An issue with no type label is unclassified, and starting stops on it rather than
  guessing a prefix.
  This is the canonical form: the starting pass derives the branch name from it, and the
  finishing and reviewing passes read the issue number back out of it whenever they are given
  no argument. A hand-made name silently misroutes them.
- Commit messages: a short imperative subject, then why rather than what. The diff
  already says what.
- Squash on merge; the PR is the unit of history.
- Never force-push a branch someone else may have pulled.

## Definition of done

An issue is done when all of these hold:

- [ ] Every item in the PR's test plan executed and ticked
- [ ] `./gradlew detekt test` green — this covers ingestion, and it covers the
      architecture rules; `ruff check embeddings/ e2e/ eval/ scripts/` and
      `pytest embeddings/` green
- [ ] `shellcheck --severity=warning scripts/*.sh` and `bash -n` green on
      each of them — a merge gate, so a shell change that skips it is caught in CI rather
      than here. Those scripts gate something: a deploy, a tree's setup, and the teardown
      before a tree is removed. The Python beside them is `ruff`'s, in the line above
- [ ] `./scripts/check-docs.sh` green — and read any SKIP line, which is an assertion that
      did not run rather than one that passed
- [ ] New behaviour covered by a test at the right layer (see the testing table in
      [`architecture.md`](architecture.md)) — store code against real Postgres, not a mock
- [ ] New behaviour has an end-to-end case, and a **dev** deploy ran the suite green.
      Only the readers its cases assert through run in CI, so nothing else will catch
      the absence of the case itself
- [ ] No new secret, session file, or build artefact in the diff
- [ ] Layering intact. The mechanical part needs no reading: the module graph is a
      compile error, with its arrows under "Layering rules" in
      [`architecture.md`](architecture.md), and `:archtest` asserts what the graph cannot
      say, listed in that document's testing table. `./gradlew test` is the check for both.
      What neither can reach has to be read for — a port carrying a method only one of
      its callers uses, a multi-statement write that is two transactions, every message
      key resolving in Russian, and a handler reaching the catalogue rather than a
      literal, which the character rule cannot see in a locale it does not read. Two more
      belong on that list because the capability travels without the name: a re-read
      handed to the scheduler as a function type, or carried on an adapter's concrete
      type, which no source rule can see for the reason `internal` visibility exists on
      the store seam; and automation against the professional network, of which a browser
      driver is only the form a package list can catch. A third is a repository function
      whose return type is inferred rather than declared — the rule that every one of them
      suspends or hands back a flow reads the declaration, and an expression body gives it
      nothing to read
- [ ] If it changes retrieval or answering: the evaluation set still passes, run locally —
      it is the only thing that detects a retrieval regression, and CI cannot run it
- [ ] Documentation updated where the change makes an existing statement wrong
- [ ] PR body contains `Closes #<n>`

That list is what a merge requires; the board's `Done` additionally waits on a deploy for any
change outside the build's own files.

## Quality gates

Gates in order of how early they catch things. Everything hermetic runs in CI; what
needs the real world runs on the dev stack.

| Gate | Runs | CI | Dev |
|---|---|---|---|
| Compile | the module graph is a compile error; `test` compiles everything | yes | yes |
| Static analysis | `./gradlew detekt`, `ruff check` over the paths `.github/workflows/ci.yml` names, `shellcheck` over the `*.sh` of `scripts/` | yes | yes |
| Documents | `./scripts/check-docs.sh` and `python3 .mjolnir/documents.py` — properties the documents must hold | yes | yes |
| Architecture | `./gradlew test` — the rules a module graph cannot express | yes | yes |
| Tests | `./gradlew test`, `pytest embeddings/` — store code against real Postgres | yes | yes |
| End-to-end | `pytest e2e/` — a real Telegram account against a running stack; the cases declaring no marker need neither and run in CI too | partly | yes |
| Evaluation set | `pytest eval/` — retrieval scored against fixed cases | no | yes |
| Review | every PR, before merge | — | — |

**Where CI has already answered for the commit in hand, that answer is the gate.** The static
analysis, documents, architecture and test rows run the same commands in both columns, so
re-running one locally on a commit CI has gone green on buys no information and costs a shared
machine a build or a test run. This is a rail rather than a habit: the guard declines such a
run, and it declines **the canonical form of each gate and nothing else** — the command as the
workflow runs it, which is the command `host.checks` in `.claude/mjolnir.yaml` names it by,
with every line of the call being one of them. The rows below name what each gate covers
rather than how it is spelled, and a variation is not the same work: CI lints exactly the path
list the workflow gives and nothing else, runs `ruff check` and never `ruff format`, and runs
`pytest` over
`embeddings/` and over the end-to-end cases that declare no marker — not over either
tree whole. **The path list is read from the workflow and never from here**, because a second
copy of it is a copy that goes stale while reading as current.

The dev column is what runs when CI has *not* answered, which is more often than it looks —

- the tree is dirty, so what would be checked was never pushed;
- no run exists for this commit, because the workflow triggers on a pull request and on
  pushes to the default branch only, so a branch with no pull request gets none — and a
  pull request with conflicts gets none either, reporting no checks rather than a failure;
- the run **started no job at all**. A suspended account fails every job in seconds having
  executed no steps, which presents as a full set of red checks and is not a verdict on the
  code. The number of steps a job executed is what separates the two, and nothing on the
  surface of the check does;
- the run is genuinely red, which is exactly when reproducing it locally is the point;
- the compile row, which a dev deploy repeats whatever CI said, because it builds the images
  from the working tree rather than from a commit.

A skipped gate is reported as skipped and never as passed, in either direction — "CI green on
this commit, so the mirrored jobs were not re-run" is an answer; silence about them is not.

The two local tiers are not alike, and the difference is money. The **end-to-end suite** is
mechanical: a **full dev** deploy waits for the index pass to catch up and then runs it, with no
judgement about whether this change needed it — and when the index has not caught up it runs
everything but the tests that need material to answer from, or when recognition has not, everything but the ones that need what it derives. The **evaluation set** is **asked for** — `--eval` on a deploy —
because it is by far the larger spend — `eval/README.md` states what a run costs — against a
budget that is finite and has been exhausted once already. A deploy happens many times a day
and most changes could not have moved an answer, so paying on every one of them buys nothing
and costs the budget that the runs which matter depend on.

**The end-to-end suite spends too, which is why what it asks is bounded.** Every case that puts
a question to the stack is a model call: one for the free-text question, and one for each shape
a command selects — the drafting one composing two or three alternatives in its single call.
Those shape cases are the only checks on what a reader is actually shown, and the ones asked about
somebody run only when a subject to ask about is configured, so leaving that unset is what keeps a
deploy's cost down. It is a fraction of the evaluation set either way, and unlike it the suite is
mechanical: nothing here is a judgement about whether this change needed it.

**What a deploy's floor is instead is one case that no setting gates, and it is the dearest call
the suite makes.** The shape that researches the open web accepts no subject, so a configured name
cannot gate it and nothing else about the deploy can either — it needs no indexed corpus to answer,
because its material is not the corpus. What bounds it is the question, which is fixed and narrow
in the case itself rather than open-ended. It runs at the highest effort and the largest ceiling
this build asks for, with the provider searching and reading on its own side, so it is slow as well
as dear: how long it takes varies several-fold between runs of the same question, which is why the
suite's window for it is derived from the interface's bound rather than from an observation. So a
deploy with no subject configured pays the most and reads the least.

The trade is what that case covers. The shape is answered over HTTP and scored by the evaluation
set, and neither of those reads the rendered message or waits under the interface's bound — the
evaluation set waits on the same fifteen minutes the interface does, which is where that figure was
derived, and the HTTP route waits on whatever its caller allows.

**Asking for it is the judgement; reporting that it did not run is not.** A deploy without
`--eval` names the tier it skipped and what that leaves unmeasured, so a run that scored
nothing never reads like one that scored everything. Pass `--eval` when the change could have
moved retrieval or answering — the answer path, the shapes, retrieval, the prompts, the
embedding model, the derived passes that feed them.

Two deploys run neither suite, for different reasons. A **selective** dev deploy (`--bot`,
`--backend`, …) starts only what was asked, so the stack check — which asserts all six
services — would fail work that did exactly what it should; it says so rather than running
them. A **production** deploy is refused them outright, because both suites plant real
messages into a real Telegram account.

**A cold index drops the tests that need material, and keeps the rest.** A stack can be up and able to embed
while nothing has been embedded yet — a new Compose project, a restored archive, a stack that
ingested and was then stopped. Asked a question then, retrieval returns nothing and the reply is
the one every failure on the answer path renders as, so the suite reports the answer path broken
for a stack that had not finished starting. So a full dev deploy first waits for the index pass
to catch up, asking the pass's own definition of owed — no mark, a mark at another embedding
version, a mark older than the record it covers — rather than counting marks, because a mark
says a record was looked at and keeps whatever version wrote it. When the pass has not caught up
in time, the deploy deselects the tests that need material and runs the others, so the checks
that say the stack came up at all still fail when it did not. Those tests are selected by the
marker each carries rather than by a list of their names, so one added later is covered by the
rule instead of going red for a reason that is about the deploy's timing. The pass counts as
caught up when it owes nothing twice running over the same number of records: ingestion runs
throughout, and a store being filled from empty is drained for a moment between two of its
batches, which is a pass keeping up and not a corpus that has arrived.

Recognition is waited for after it, and for one kind of case. A request that names nobody is
answered from what recognition derived and from no ranked read of messages, so on a store
recognition has not reached it is told there is nothing to answer from. The deploy reads the line
each sweep of recognition ends on, from the moment the corpus was seen standing still, and waits
until the second sweep since then owes nothing in any stage — the second, because a sweep says
when it ended and not when it began. It then counts the corpus again, and a count that moved
means the sweeps read a corpus that was still arriving. Three things end the wait without that:
twice recognition's cadence not fitting inside the bound, which is the case under the cadence's
default and is decided by `RECOGNITION_SECONDS_BETWEEN_SWEEPS`; a stage its daily allowance has
stopped; and the bound itself. In each the deploy deselects the tests marked `derived` and runs
the rest, which are answered out of spans, and says which it was in a `==>` line as the index's
wait does.

A store the deploy cannot read is not a cold corpus and does not wait: it stops the deploy and
reports what the store said, because the two have the same shape from outside and only one of
them is about timing. A deselected test says nothing about the build in either direction
— which is the one thing it must not be read as saying.

**The documents have a gate.** They are most of what this repository ships and the
first thing a second developer reads, so a contradiction between two of them is a defect
like any other — one saying the default locale is one language while the other says it is
another is not a wording problem. Two things hold them. The toolkit's documents facet —
`documents` in `.claude/mjolnir.yaml` — states the governed set, which document may name
which, the names no document may carry, and that links resolve, tables keep their shape and
box diagrams their edges; the toolkit's install renders it into `.mjolnir/documents.py`, run
by its own workflow. `scripts/check-docs.sh` holds what is about this project's own subject
matter, and the `docs` CI job runs it.

Not all of them are equally strong, and the file says which is which. **Computed** checks
derive the property and cannot be fooled by a reword. **Forbidding** checks assert a name
or pattern must not appear, and are sound while the thing forbidden is stable. Checks that
**quote a sentence** back at the file it came from catch a deletion and nothing subtler —
they go red on an innocent reword and green when the claim is reworded into its opposite.
Converting those is outstanding work, not a solved problem.

Three rules follow. **Write the violation before the assertion**, and confirm the gate goes
red on it: an assertion written first tends to match only the break its author imagined.
**When one goes red, the assertion is as likely to be wrong as the document** — read both
before editing either.

And **the undo for a deliberate break is a copy, never git.** `cp -p` the one file aside
immediately before breaking it and copy it back after, under a shell trap so an interrupted
run cannot leave the break in the tree. `git checkout` restores the last commit, so it cannot
tell the break from any other uncommitted edit to that file and takes both; against a file
git does not yet track it does nothing at all, and the break survives. The same holds for a
test deliberately broken to prove it bites. Whatever the undo, the loop ends with a run
against an unbroken tree: a battery can report every break caught while quietly holding work
the undo removed, because the assertions that passed were reading a file it never touched.

**Style is not a review topic; the linter owns it.** Review findings get fixed on the
branch, not filed as follow-ups, unless they are genuinely out of scope.

**Unit tests are a ceiling, not a floor.** A unit test earns its place when it covers a
decision — branching, ordering, parsing, a boundary — that is expensive to reach
end-to-end. A test that only re-asserts wiring is already covered and is bloat: it slows
the suite, and it has to be rewritten every time the wiring moves, which teaches people
to distrust a red. The list in the testing table of
[`architecture.md`](architecture.md) is the intended extent, not a menu to fill in.

**CI cannot run the two local tiers, so a person has to.** They need a live stack, a real
Telegram user account and a model credential; CI has none of them, and keeping it that way
is worth more than the coverage would be. The reviewing pass runs them on the dev stack before
a merge and the deploy runs them again on the next dev deploy, which is what makes the
definition of done checkable rather than aspirational.

**That is a convention, not a rail.** Nothing in the platform stops a merge whose end-to-end
case never ran — branch protection needs a paid plan the organisation does not have — so the
test plan on the pull request is where it is claimed, and an unticked box there is the only
signal anyone gets. **A production deploy does not close this gap.** It verifies what it
can — the containers are healthy, the backend answers, ingestion is still connected, and a
message to the bot gets a reply — but it runs neither suite, because both plant real
messages into a real Telegram account and production ingests into the live corpus. So a
production deploy that sets `Done` confirms the stack is alive, not that it is correct.
A full dev deploy runs the end-to-end suite, so for versions 0.1 and 0.2 the deploy that finishes
a card usually exercises it too — but not always, and not by itself: the evaluation set is
asked for rather than automatic, the Telegram cases skip when no account is configured, the
cases that ask about a subject skip when none is configured, and
a deploy whose index has not caught up deselects every test that needs material to answer
from. Each of those still exits zero. So a deploy may finish a card having measured less
than a green run suggests, which is why the sweep reads what actually ran rather than the
exit code.

**The evaluation set is the gate that detects a retrieval regression, and it binds by the
convention above rather than by a rail.** A red there is acted on and never noted and passed
over, which is the whole of what makes it a gate. It reports three numbers rather than one —
whether the right material came back, whether every claim rests on it, and what the prose said —
because a single figure lets a fluent answer hide a retrieval failure. A dimension nothing graded
says so instead of averaging to nothing, and a run that cannot score skips and names what is
missing. What recognition made of the corpus is counted beside those and never averaged with
them — commitments missed and commitments invented, over fixture conversations of its own —
because all three can hold over a commitment nobody stated.

**It is pinned to a corpus snapshot, and scores its own.** Ingestion runs daily and the serving
corpus mutates underneath it, so a suite scored against that measures the corpus rather than the
code. The fixtures are invented — known-good answers are only knowable for material somebody
wrote — and they go into a store nothing else writes, behind a Compose profile of its own.
Records are seeded and the derived layer is produced by the stack, because a span carries an
embedding nobody can hand-write and both derived passes are code under test. Refreshing the
snapshot is deliberate: it is rebuilt when the fixtures change or when it has aged out, which is
also the only part of a run that spends the model budget.

**What it does not cover is named rather than implied.** Offer and price has no shape to score
until Drive arrives; research answers from material the corpus never held, so a fixed corpus
cannot pin its retrieved set; and how well recognition reads the corpus is a decision waiting on
this suite rather than something it answers. A smaller denominator reported as success is worse
than an admitted gap.

## Handover

The constraint that shapes this whole process. Concretely:

- The repository lives in the client's own GitHub organisation, not a personal one.
- Architecture decisions that were not obvious live in `docs/`, with the reasoning,
  not just the outcome.
- Every operational secret has a documented location and a rotation path. Nothing
  is only in someone's terminal history.
- The deploy is a script, not a sequence of remembered commands.
- Anything a second developer would need to ask about is a documentation bug.

## Not yet decided

- **Branch protection — postponed, not skipped.** Branch protection and rulesets
  require a paid GitHub plan on a private repository; the organisation is on the
  free plan, and the API returns 403. Enable a rule requiring a green CI run before
  merge as soon as the plan allows. Until then the PR flow under "Branches, commits,
  and merges" is **convention, enforced by discipline rather than by the platform**.
- **Release tagging.** No versioning scheme yet. Not needed before there is
  something deployed to roll back to.
- **Monitoring.** No alerting on a stalled ingest or a failed nightly backup. A
  stalled cursor is the dangerous case: the worker stays up, answers stay plausible,
  and the corpus quietly stops moving. Needed before the system is relied on, not
  before the demo.
