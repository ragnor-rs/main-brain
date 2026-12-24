#!/usr/bin/env bash
#
# Deploy the Main Brain stack.
#
# Two environments: dev (this machine) and production (the office machine). Only dev is
# implemented — the remote target is separate work, and this script refuses it by name rather
# than half-attempting an ssh sequence. A deploy that partly works against a live host is
# worse than one that declines.
#
#   ./scripts/deploy.sh --env dev [--eval] [--all | --backend --bot --ingest --postgres --embeddings]
#   ./scripts/deploy.sh --env dev --try
#
# A full dev deploy is: build the fat jars, build the images, bring the stack up, wait for the
# index pass and then recognition to catch up with the corpus, then run the end-to-end suite — and,
# from a working tree rather than the main checkout, stop the main checkout's stack for the length
# of the deploy, bring the tree's own stack down again once it ends and start the main one. If
# the index has not caught up in time the suite still runs, less the tests that need material to
# answer from; if recognition has not, less the ones that need what it derives
# — so a stack that came up broken still fails rather than passing in silence. A selective one
# (--bot, --backend, ...) builds and starts only what was asked and runs no suite at all — they
# assert against the whole stack.
#
# A try start (--try) is the toolkit's try-it target: from a working tree it stands the whole stack
# up for a person to drive, the way a full deploy does, waits for the index within a bound shorter
# than the one the toolkit allows it, says whether the index caught up, and returns with the stack
# still up. It runs no suite and brings nothing down: the tree's teardown, `scripts/stack.sh down`,
# does that and hands the slot back.
#
# `--eval` additionally runs the evaluation set, which is by far the larger part of a deploy's
# model spend, nearly all of it the cases of the one shape that reads the open web; what a run
# costs is stated in eval/README.md. It is opt-in rather than default because a deploy happens many times a day and
# the budget is finite; ask for it when the change could move retrieval, answering or what recognition reads. The
# end-to-end suite spends too, a call for each question it puts to the stack: the cases that
# ask about a subject are what read the rendered message, and they run only where one is
# configured, which is most of what bounds an ordinary deploy. The exception sets its floor —
# the shape that reads the open web accepts no subject, so no setting gates it and it runs on
# every deploy that has an account, at the highest effort this build asks for.
# Nothing here touches the board, but a successful stack-wide deploy does finish cards: dev
# finishes versions 0.1 and 0.2, which run on this machine, and production finishes 1.0 and
# every later version, which run on the office machine. The sweep is the toolkit's deploy
# role's advance, configured in .claude/mjolnir.yaml, and so are the conditions that make it
# honest.

set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

# The interpreter the suites run under: the main checkout's virtual environment where it has one,
# shared by every tree, and whatever `python3` is first on the path otherwise. A deploy is run by
# a person's shell and by the toolkit's deploy role alike, and the two do not share a path.
MAIN_CHECKOUT="$(dirname "$(git rev-parse --path-format=absolute --git-common-dir)")"
PYTHON=python3
[[ -x $MAIN_CHECKOUT/.venv/bin/python3 ]] && PYTHON="$MAIN_CHECKOUT/.venv/bin/python3"

ENVIRONMENT=""
SERVICES=()
JVM_SERVICES=(backend bot ingest)

# How long to let the embeddings sidecar load its weights before giving up on it. Generous
# because the two cold cases differ by an order of magnitude: a recreate with the cache warm
# loads in about a minute, while a machine fetching the weights for the first time has taken
# over eight. Waiting the long case out costs a deploy nothing when the short one applies —
# the wait ends when the sidecar says it is ready, not when this elapses.
SIDECAR_READY_SECONDS=720

# How long to let the index pass catch up before the tests needing material are dropped.
#
# **Bounded by the sidecar's throughput, not by the cadence.** A sweep drains rather than doing
# one batch per interval — `DerivedPasses` says so, and indexing spends no model budget, so
# nothing stops a sweep short — which means a cold corpus is one sweep of however long the
# embeddings take, and the cadence only governs how soon that sweep starts. So this is a
# tolerance for how slowly the machine can embed, and a loaded machine running several sidecars
# at once is the case that makes it large. A redeploy onto a corpus already indexed ends on the
# first poll and pays none of it.
INDEX_DRAIN_SECONDS=1800

# How long to let recognition catch up, once the index has, before the tests needing what it
# derives are dropped.
#
# **Bounded by a provider's turnaround, which nothing here can hurry.** Inference hands its work
# to the batch endpoint and reads it back a sweep later, so a store filled from empty owes
# recognition for minutes after its index is whole. A redeploy onto a store recognition has
# already read ends on the second sweep written after the corpus was seen standing still, which
# is within two of recognition's cadences — and where two cadences do not fit inside this, the
# wait is not begun at all.
RECOGNITION_DRAIN_SECONDS=900

# How long to let the evaluation stack come up healthy before the evaluation set is refused. Set
# well past the point at which `backend-eval`'s own healthcheck in `docker-compose.yml` would have
# Compose call it unhealthy, so the bound only decides the case that healthcheck never decides: a
# backend restarting inside its start period. The wait ends when the backend is healthy, so a store
# already migrated pays seconds of it.
EVAL_BACKEND_READY_SECONDS=300

# How long a try start may take before it returns, counted from this script's start and so with the
# builds inside it. The toolkit's try-it carrier gives the start 900 seconds and stops waiting on it
# after that, so the sidecar and index waits are cut short at this instead, leaving the closing line
# room to be read. Overridable from the environment, which is how a start that fails is exercised.
TRY_START_SECONDS=${TRY_START_SECONDS:-840}

die() { printf '\n\033[31merror:\033[0m %s\n\n' "$*" >&2; exit 1; }
say() { printf '\n\033[36m==>\033[0m %s\n' "$*"; }

while [[ $# -gt 0 ]]; do
  case "$1" in
    # `shift 2` on a lone `--env` returns non-zero and `set -e` kills the script before the
    # error below is ever reached — so the one input that message exists for exits in
    # silence. Consume the flag, then the value only if there is one.
    --env)
      shift
      [[ $# -gt 0 ]] || die "--env needs a value. One of: dev, prod."
      ENVIRONMENT="$1"; shift
      ;;
    # Opt-in because it is the only part of a deploy that spends money. See the header.
    --eval) EVAL=1; shift ;;
    # The try-it target's start. See the header.
    --try) TRY=1; shift ;;
    # Does not clear SERVICES. Clearing it meant `--bot --all` erased the flag before the
    # exclusivity check below could see it, so one of the two orders still slipped through
    # as a silent full deploy — the exact order-dependence the check exists to remove.
    --all) ALL=1; shift ;;
    --postgres|--embeddings|--ingest|--backend|--bot) SERVICES+=("${1#--}"); shift ;;
    # Bounded by where the header stops rather than by a line number: print from line 2 while
    # the lines are comments, and stop at the first that is not. A hard upper bound has to be
    # re-counted every time the header grows, it truncates `--help` silently rather than
    # failing when it is not, and it has been left behind twice — once ending mid-sentence, and
    # once dropping the paragraph that says what a deploy does to the board.
    -h|--help) awk 'NR>1 { if (!/^#/) exit; sub(/^# ?/, ""); print }' "${BASH_SOURCE[0]}"; exit 0 ;;
    *) die "unknown argument: $1" ;;
  esac
done

# `--all` with a service flag is a contradiction, and which one won used to depend on the
# order they were typed in.
if [[ "${ALL:-0}" -eq 1 && ${#SERVICES[@]} -gt 0 ]]; then
  die "--all and a service flag are mutually exclusive. Pass one or the other."
fi

# A try start stands the whole stack up for a person and runs no suite, so a service flag or the
# evaluation set beside it is a contradiction rather than a narrower start.
if [[ "${TRY:-0}" -eq 1 ]]; then
  [[ ${#SERVICES[@]} -eq 0 ]] || die "--try stands the whole stack up; it takes no service flag."
  [[ "${EVAL:-0}" -eq 0 ]] || die "--try runs no suite, so --eval beside it would run nothing.
       Deploy without --try to run the evaluation set."
fi

[[ -n "$ENVIRONMENT" ]] || die "--env is required. One of: dev, prod."

case "$ENVIRONMENT" in
  dev) ;;
  prod)
    die "production deploy is not implemented yet — see the production deploy issue on the
       board. It needs the ssh, rsync and secrets path, and improvising one by hand against
       the machine that holds the live corpus is exactly what that issue exists to prevent."
    ;;
  *) die "unknown environment: '$ENVIRONMENT'. One of: dev, prod." ;;
esac

# --- dev ---------------------------------------------------------------------------------

# Compose reads .env, and refuses to interpolate the file at all while a required variable is
# unset. Catching that here names the fix; Compose's own message names the variable but not
# where it comes from.
[[ -f .env ]] || die "no .env in the repository root. Copy .env.example and fill it in:
       cp .env.example .env"

# The source credential, checked here for the same reason as the libraries below: the ingest
# process reads these three at startup and stops without them, so a deploy that did not look
# would bring the whole stack up and leave one container restarting — and the stack check
# asserts all five are running, so it reads as a broken deploy rather than an unset variable.
# Read out of `.env` rather than the environment, because that is the file Compose will read.
# Only on a full deploy: a selective one may legitimately not touch ingest at all. And only where no
# other account is described: beside others this one may be left out, and what each needs is left to
# the process, which names the file and the variable it wanted.
accounts=${TELEGRAM_ACCOUNTS_HOST_PATH:-$(sed -n "s/^TELEGRAM_ACCOUNTS_HOST_PATH=//p" .env | tail -1)}
# As Compose reads it: a comment after the value and the quotes around it are no part of the path,
# and a leading `~` is the home directory.
accounts=${accounts%%[[:space:]]#*}
accounts=${accounts//[\"\']/}
accounts=${accounts%"${accounts##*[![:space:]]}"}
[[ $accounts == "~"* ]] && accounts=$HOME${accounts#"~"}
if [[ ${#SERVICES[@]} -eq 0 ]] && ! compgen -G "${accounts:-accounts}/*.env" >/dev/null; then
  for variable in TELEGRAM_API_ID TELEGRAM_API_HASH TELEGRAM_PHONE; do
    value=$(sed -n "s/^${variable}=//p" .env | tail -1)
    [[ -n ${value//[[:space:]]/} ]] || die "$variable is empty in .env, and the ingest process
       reads it at startup. Fill in all three of TELEGRAM_API_ID, TELEGRAM_API_HASH and
       TELEGRAM_PHONE — an application from https://my.telegram.org/apps, and the account the
       session signs in as."
  done
fi

# The shared secret on the one hop between the bot and the backend, checked for the same reason
# and in the same place. The backend reads it at startup and stops without it, so a deploy that
# did not look would leave that container restarting while the stack check reports a service
# down. Compose is deliberately not the thing that demands it — see the comment beside it in
# `docker-compose.yml` — so this is where an unset one is caught.
#
# Checked whenever either end of that hop is being deployed: a full deploy, or a selective one
# that names the backend or the bot. A selective deploy of postgres alone needs no secret.
needs_secret=false
if [[ ${#SERVICES[@]} -eq 0 ]]; then
  needs_secret=true
else
  for service in "${SERVICES[@]}"; do
    if [[ $service == backend || $service == bot ]]; then
      needs_secret=true
    fi
  done
fi
if [[ $needs_secret == true ]]; then
  value=$(sed -n "s/^BACKEND_SECRET=//p" .env | tail -1)
  [[ -n ${value//[[:space:]]/} ]] || die "BACKEND_SECRET is empty in .env, and the backend reads
       it at startup and refuses every request without it. Any long random string will do:
       openssl rand -hex 32"
fi

# The bot's own two, checked on the same principle and for the same reason: `BotConfig` reads
# both at startup and stops without either, so an unset one is a container in a restart loop
# behind a deploy that reported success. Compose defaults them empty rather than refusing, so
# that one unset secret cannot make the whole stack uninspectable — which is what leaves this
# as the place an empty one is caught.
#
# Only when the bot is actually being deployed. A selective deploy of the backend alone has no
# use for a Telegram token.
needs_bot=false
if [[ ${#SERVICES[@]} -eq 0 ]]; then
  needs_bot=true
else
  for service in "${SERVICES[@]}"; do
    if [[ $service == bot ]]; then
      needs_bot=true
    fi
  done
fi
if [[ $needs_bot == true ]]; then
  value=$(sed -n "s/^TELEGRAM_BOT_TOKEN=//p" .env | tail -1)
  [[ -n ${value//[[:space:]]/} ]] || die "TELEGRAM_BOT_TOKEN is empty in .env, and the bot reads
       it at startup and stops without it. Create a bot with @BotFather and paste the token it
       gives you."
  value=$(sed -n "s/^ALLOWED_TELEGRAM_IDS=//p" .env | tail -1)
  [[ -n ${value//[[:space:]]/} ]] || die "ALLOWED_TELEGRAM_IDS is empty in .env, and the bot
       refuses to start without it rather than admitting everyone. Comma-separated numeric
       Telegram user ids: ask @userinfobot for yours."
fi

# Checked before anything is built, not after, and only when the suites are actually going
# to run. A missing client library is a collection error rather than the skip the harness is
# designed around, so without this a full deploy on a clean machine brings the stack up and
# then dies on an import — which reads as a broken deploy rather than a missing dependency.
# A selective deploy runs no suite, so demanding the libraries there would refuse work that
# does not need them, and neither does a try start.
if [[ ${#SERVICES[@]} -eq 0 && "${TRY:-0}" -eq 0 ]]; then
  "$PYTHON" -c 'import pytest, telethon' || die "the end-to-end harness needs its client
       libraries, and importing them failed (the error is above). They are not optional on
       a full deploy: the suites are how it knows it worked.
       pip install -r e2e/requirements.txt"
  # The evaluation set's own, checked in the same breath and named separately. It talks to its
  # store over SQL to seed the fixtures, which is a library the other harness does not carry.
  "$PYTHON" -c 'import psycopg' || die "the evaluation set needs its store driver, and importing
       it failed (the error is above). It seeds the fixture corpus over SQL, so without this
       the one gate that detects a retrieval regression cannot run.
       pip install -r eval/requirements.txt"
fi

# **A full deploy from a working tree takes the stack slot over from the main checkout's stack and
# hands it back.** One stack of this project runs at a time, because every stack's ingest reaches
# for the one Telegram session and every bot for the one token. The main checkout's stack is up by
# default and never frees the slot by itself, so the stack cap in `.claude/mjolnir.yaml` does not
# count it against a working tree; this script is what keeps the two from running at once instead.
#
# - A full deploy stops the main checkout's running containers just before its own stack starts —
#   after the builds, so the bot and ingestion pause for as little of the deploy as can be — and
#   starts exactly those containers again once its own stack is down. The containers by their ids
#   rather than the project by Compose: a profile the main checkout's file is not asked for would
#   be left out of a project-wide stop, and a container that was stopped before would be started.
#   `stop` and `start` rather than `down` and `up`: the same containers come back, on the images
#   and configuration they ran on, and nothing is removed, the store least of all. A main
#   checkout's stack that was not up when the deploy began stays down.
# - The tree's own stack comes down once the suites have given their verdict, or once the deploy
#   stopped short of them, the build included. Containers only: its volumes are kept, as on every
#   teardown. Then the main checkout's containers start.
# - Every way out runs that, an interrupt included, and once it has begun a further interrupt is
#   ignored by the handler, so it cannot be cut short between the two halves; a `down` an
#   interrupt does stop is tried once more.
#   A tree stack that would not come down, or whose project cannot be read, keeps the main
#   checkout's stopped, since starting it would put two ingestions on one session, and the command
#   that starts it is printed.
# - A try start hands over in two halves, run by two scripts. It stops the main checkout's running
#   containers as a full deploy does and returns with its own stack up, setting no handler, so the
#   person drives the change; the tree's teardown, `scripts/stack.sh down`, brings that stack down
#   and starts exactly those containers again. It is refused while another tree holds the slot.
# - Which containers were stopped is kept in `build/main-paused` in the tree, written whole before
#   the stop, so that whichever script hands the slot back — this one's handler, or the teardown
#   after a try start, a failed one included — starts exactly those, and a later deploy from the
#   same tree adds to the record rather than losing it. The record goes once they have started, and
#   stays while the main checkout's stack is left stopped.
# - A selective deploy does not hand over: it keeps its stack and runs no suite, so it has no end
#   to hand back at. It is refused while the main checkout's stack is up, and while another tree
#   holds the slot, which is when that stack is paused for another tree's deploy.
# - A tree deployed under the main checkout's project name is that same stack, so it hands nothing
#   over and is never brought down here.
MAIN_PROJECT=$(basename "$MAIN_CHECKOUT" | tr '[:upper:]' '[:lower:]')
MAIN_PAUSED=()
PAUSED_RECORD=build/main-paused
# The recorded ids that still name a container, in their order and once each. A container gone since
# the record was written — the main checkout redeployed meanwhile — has nothing to start.
read_paused() {
  local container
  [[ -s $PAUSED_RECORD ]] || return 0
  while IFS= read -r container; do
    [[ -n $container && " ${MAIN_PAUSED[*]-} " != *" $container "* ]] || continue
    docker inspect --format '{{.Id}}' "$container" >/dev/null 2>&1 && MAIN_PAUSED+=("$container")
  done < "$PAUSED_RECORD"
  return 0
}
# Written to a file beside it and moved into place, so a reader sees the whole record or the old one.
write_paused() {
  mkdir -p "$(dirname "$PAUSED_RECORD")"
  printf '%s\n' "${MAIN_PAUSED[@]}" > "$PAUSED_RECORD.tmp"
  mv "$PAUSED_RECORD.tmp" "$PAUSED_RECORD"
}
# The store and the sidecar first, which the rest depend on: `docker start` takes them in this order
# and waits on no health, and a service that comes up before its store is restarted by its
# `unless-stopped` policy until the store answers.
main_running() {
  docker ps --filter "label=com.docker.compose.project=$MAIN_PROJECT" \
      --format '{{.Label "com.docker.compose.service"}} {{.ID}}' \
    | awk '{print ($1 ~ /^(postgres|embeddings)/ ? 0 : 1), $2}' | sort -k1,1 -s | cut -d' ' -f2
}
main_is_up() {
  [[ -n $(main_running) ]]
}
start_main_hint() {
  [[ ${#MAIN_PAUSED[@]} -gt 0 ]] || return 0
  printf 'the main checkout'"'"'s stack is stopped; once this tree'"'"'s stack is down, start it
    with: docker start %s\n' "${MAIN_PAUSED[*]}" >&2
}
release_slot() {
  local status=$? project
  trap '' INT TERM
  trap - EXIT
  read_paused
  project=$(docker compose config 2>/dev/null | sed -n 's/^name: //p') || project=""
  if [[ -z $project ]]; then
    printf 'could not read this tree'"'"'s Compose project, so its stack was not brought down; it
    holds the stack slot until: docker compose --profile eval down\n' >&2
    start_main_hint
    exit "$status"
  fi
  if [[ $project == "$MAIN_PROJECT" ]]; then
    printf 'left the stack up: its project is %s, the main checkout'"'"'s own, which a deploy from a
    tree only ever pauses.\n' "$project" >&2
    exit "$status"
  fi
  say "Bringing this tree's stack down to give the stack slot back (its volumes are kept)"
  # Twice at most. Compose installs its own interrupt handling, so the interrupt this handler
  # ignores still stops a `down` it reaches, half done: a terminal's Ctrl-C goes to the whole
  # foreground group. The second attempt finishes what the first left.
  if ! docker compose --profile eval down && ! docker compose --profile eval down; then
    printf 'could not bring the stack down; it still holds the slot until: docker compose --profile
    eval down\n' >&2
    start_main_hint
    exit "$status"
  fi
  if [[ ${#MAIN_PAUSED[@]} -gt 0 ]]; then
    say "Starting the main checkout's stack again"
    if docker start "${MAIN_PAUSED[@]}" >/dev/null; then
      rm -f "$PAUSED_RECORD"
    else
      printf 'could not start the main checkout'"'"'s stack again; start it with: docker start %s\n' \
        "${MAIN_PAUSED[*]}" >&2
    fi
  fi
  exit "$status"
}
if [[ "$(pwd -P)" == "$(cd "$MAIN_CHECKOUT" && pwd -P)" ]]; then
  [[ "${TRY:-0}" -eq 0 ]] || die "--try stands a working tree's stack up beside a paused main
       checkout; from the main checkout itself there is nothing to pause. Deploy without it."
else
  if [[ "${TRY:-0}" -eq 1 ]]; then
    # No handler: the stack stays up when this returns, and the teardown hands the slot back.
    [[ $(./scripts/stack.sh count) == 0 ]] || die "another tree holds the stack slot — its stack is
       up or its deploy is in flight, with the main checkout's stack paused for it — so this try
       start would start a second stack. Start again once it has ended."
  elif [[ ${#SERVICES[@]} -gt 0 ]]; then
    ! main_is_up || die "the main checkout's stack is up, and a selective deploy from a working
       tree does not take the stack slot over from it: two stacks would contend for the one
       Telegram session. Deploy the whole stack from here (--all), which hands the slot over and
       back, or deploy these services from the main checkout."
    [[ $(./scripts/stack.sh count) == 0 ]] || die "another tree holds the stack slot — its stack is
       up or its deploy is in flight, with the main checkout's stack paused for it — so this
       selective deploy would start a second stack. Deploy again once it has ended."
  else
    # The interrupt and the termination are routed through the exit, so that the one handler runs
    # on them too and runs once.
    trap release_slot EXIT
    trap 'exit 130' INT
    trap 'exit 143' TERM
  fi
fi

if [[ ${#SERVICES[@]} -eq 0 ]]; then
  say "Building the fat jars for every JVM service"
  ./gradlew :backend:shadowJar :bot:shadowJar :ingest:shadowJar
else
  # Only the selected JVM services, so redeploying the bot does not rebuild the backend.
  JAR_TASKS=()
  for service in "${SERVICES[@]}"; do
    for jvm in "${JVM_SERVICES[@]}"; do
      [[ "$service" == "$jvm" ]] && JAR_TASKS+=(":${service}:shadowJar")
    done
  done
  if [[ ${#JAR_TASKS[@]} -gt 0 ]]; then
    say "Building the fat jars for: ${JAR_TASKS[*]}"
    ./gradlew "${JAR_TASKS[@]}"
  fi
fi

# The embedding weights cache is declared `external` in Compose, so that one copy serves
# every worktree on this machine and no teardown of one stack can delete it. The price of
# `external` is that Compose will not create it: a missing one is a hard error at `up`, not
# a volume it makes. Creating it here is what keeps a machine that has never run the stack
# from needing a step somebody has to remember — this machine, note, not a remote host: the
# production path will run Compose over ssh, and the volume has to be created there too.
# Idempotent — `docker volume create` on an existing volume succeeds and changes nothing —
# and unconditional, because a selective deploy of `--embeddings` needs it just as much as
# a full one. The document gate asserts both the name and that this line stays at the top
# level, since an indented one would be a conditional create.
#
# This is also the script's first call to Docker, so it is where a stopped daemon surfaces.
# Unguarded it would print only that it cannot connect, which reads as a broken deploy.
say "Ensuring the shared weights cache exists"
docker volume create mainbrain-embeddings-models >/dev/null || die "could not create the
       shared weights volume (the error above is Docker's own). If the daemon is not
       running, start it and re-run."

# `"${SERVICES[@]}"` on an empty array is an unbound variable under `set -u` in the bash
# macOS ships (3.2), so an all-services deploy would abort before building anything. The
# `+` form expands to nothing at all when the array is empty, which is what Compose wants:
# no service arguments means every service.
say "Building images"
docker compose build ${SERVICES[@]+"${SERVICES[@]}"}

# The hand-over's first half, described beside `release_slot` above. The ids are kept before the
# stop, so that a stop failing partway still starts whatever it did stop. A tree whose project
# cannot be read is refused here rather than paused for: nothing could bring its stack down.
if [[ ${#SERVICES[@]} -eq 0 && "$(pwd -P)" != "$(cd "$MAIN_CHECKOUT" && pwd -P)" ]]; then
  OWN_PROJECT=$(docker compose config 2>/dev/null | sed -n 's/^name: //p') || OWN_PROJECT=""
  [[ -n $OWN_PROJECT ]] || die "could not read this tree's Compose project (docker compose config
       failed), so its stack could not be brought down again; nothing was paused or started."
  if [[ $OWN_PROJECT != "$MAIN_PROJECT" ]]; then
    read_paused
    STOPPING=()
    while IFS= read -r container; do
      [[ -n $container ]] || continue
      STOPPING+=("$container")
      [[ " ${MAIN_PAUSED[*]-} " == *" $container "* ]] || MAIN_PAUSED+=("$container")
    done < <(main_running)
    if [[ ${#STOPPING[@]} -gt 0 ]]; then
      write_paused
      if [[ "${TRY:-0}" -eq 1 ]]; then
        say "Stopping the main checkout's stack (it starts again when this tree's teardown brings this stack down)"
      else
        say "Stopping the main checkout's stack for the length of this deploy (it starts again when this one ends)"
      fi
      docker stop "${STOPPING[@]}" >/dev/null
    fi
  fi
fi

say "Starting the stack"
docker compose up -d ${SERVICES[@]+"${SERVICES[@]}"}

say "Container status"
docker compose ps

# The two tiers CI cannot run. They are part of the deploy rather than a thing to remember
# afterwards: a deploy that brought the stack up and never asked whether it works has
# verified that containers start, which is not the same claim.
#
# Only after a full deploy, though. `docker compose up -d bot` starts the bot and its
# dependency chain and nothing else, so `ingest` is legitimately absent — and the stack check
# asserts all five services are running. Running it anyway would fail a deploy that did
# exactly what was asked.
if [[ ${#SERVICES[@]} -gt 0 ]]; then
  say "Selective deploy of ${SERVICES[*]} — the suites did NOT run.
    They assert against the whole stack, and this deploy started part of it. Run a full
    deploy before trusting anything about the services you did not touch."
else
  # **Container health is not readiness, and for the sidecar that gap is deliberate.** It
  # answers `/health` with 200 while the weights are still loading, precisely so that a cold
  # start does not fail its healthcheck — and it reports `ready` in the same body so that a
  # caller who needs the stronger claim can have it. Until something reads that field, a
  # deploy runs the suites seconds after `up` against a sidecar that refuses every embed, and
  # the bot answers that it has nothing to answer from: the same reply as an empty index, so
  # the red names the wrong thing. Reached through `exec` because the service publishes no
  # host port.
  #
  # Waited for here rather than in the suite: whether the stack this script just started is
  # warm is a property of the deploy, not of the question being asked. A suite that skipped
  # on a cold sidecar would report nothing ran, which is a worse answer than waiting.
  say "Waiting for the embeddings sidecar to load its weights"
  ready=""
  deadline=$(( SECONDS + SIDECAR_READY_SECONDS ))
  sidecar_bound="within ${SIDECAR_READY_SECONDS}s"
  # A try start's waits end at its own budget, whichever comes first.
  if [[ "${TRY:-0}" -eq 1 ]] && (( deadline > TRY_START_SECONDS )); then
    (( SECONDS < TRY_START_SECONDS )) || die "the builds and the stack's start used the whole try
       start budget of ${TRY_START_SECONDS}s, builds included, before the sidecar was asked. The
       main checkout's containers are stopped; the tree's teardown (scripts/stack.sh down) starts
       them again. Start once more with the builds warm, or with TRY_START_SECONDS raised."
    deadline=$TRY_START_SECONDS
    sidecar_bound="by ${TRY_START_SECONDS}s into the try start, builds included"
  fi
  while (( SECONDS < deadline )); do
    ready=$(docker compose exec -T embeddings python -c \
      "import json, urllib.request
print(json.load(urllib.request.urlopen('http://localhost:8000/health'))['ready'])" \
      2>/dev/null | tr -d '[:space:]') || true
    if [[ $ready == "True" ]]; then
      break
    fi
    sleep 5
  done
  [[ $ready == "True" ]] || die "the embeddings sidecar did not report ready
       ${sidecar_bound}, so retrieval would have returned nothing, which reads as
       the answer path being broken. Its own log separates the two cases — still
       fetching, or a load that failed: docker compose logs embeddings."

  # **A sidecar that can embed is not a corpus that has been embedded, and the suite needs the
  # second.** The wait above ends when the sidecar says it holds a model; nothing yet says whether
  # anything has been put through it. A deploy onto a volume whose records are present but whose
  # spans are not — a fresh project, a restored archive, a stack that ingested and was then
  # stopped — asks the answer question against an empty index, retrieval returns nothing, and the
  # reply is the one *every* failure on the answer path renders as. So the suite reports the answer
  # path broken for a stack that had not finished starting, which is the reading this whole block
  # exists to prevent and which the sidecar half of it does not cover.
  #
  # **Asked as the pass's own definition of owed, not as a count of marks.** A mark says a record
  # was looked at — `Indexer` marks the stickers and captionless images too, so that they are not
  # handed back for ever — and it is kept at whatever version wrote it, updated in place. So marks
  # reaching records says neither that spans exist nor that the ones that do are current: change
  # the embedding model and every record carries a mark while the whole corpus is owed again, which
  # is the one state where retrieval returns nothing from a full-looking index. `owedFrom` in
  # `JdbcDerivationStateRepository` has the three branches that settle it — no mark, a mark at
  # another version, a mark older than the record — and says a second copy of that definition is
  # how a working pass comes to look stalled. This is that query with the pass's own version string,
  # read from the sidecar that would have written the marks. Its fourth clause, the horizon, is
  # omitted because indexing passes none.
  #
  # Narrower than `eval/corpus.py`, which waits on recognition's two marks as well: a body of work
  # is a conversation's label, and its fixture cases assert on sectioning. Here inference is
  # bounded by the model budget, so recognition may never drain — and the shapes a command selects
  # need none of it, reading message turns out of the index. The one request that does need it
  # names nobody, and it is waited for separately below, under a marker of its own.
  say "Waiting for the index pass to catch up with the corpus"
  # Read out of `.env` the way every other value here is, and defaulted the way `docker-compose.yml`
  # defaults them. Compose prefers a value exported in the shell to the one in the file, so this
  # agrees with the container for every deployment that keeps its settings where this script looks.
  pg_user=$(sed -n "s/^POSTGRES_USER=//p" .env | tail -1 | tr -d '[:space:]')
  pg_db=$(sed -n "s/^POSTGRES_DB=//p" .env | tail -1 | tr -d '[:space:]')
  # The version a current mark has to carry. Read from the sidecar rather than from the database,
  # because it is the sidecar's answer that decides what is stale — the backend compares the two
  # the same way. Passed to psql as a variable so that a version string carrying a slash or a
  # quote cannot change the query.
  index_version=$(docker compose exec -T embeddings python -c \
    "import json, urllib.request
print(json.load(urllib.request.urlopen('http://localhost:8000/health'))['version'])" \
    2>/dev/null | tr -d '[:space:]') || true
  [[ -n $index_version ]] || die "the embeddings sidecar reported ready but no version string, so
       there is nothing to tell a current mark from a stale one. Its /health body is what this
       reads: docker compose exec embeddings python -c \"import urllib.request;
       print(urllib.request.urlopen('http://localhost:8000/health').read())\""

  OWED="" RECORDS="" PROBE_OUT=""

  # How much the index still owes, and over how many records. Returns 0 when it owes nothing,
  # 1 when it owes something, and 2 when the store could not be read at all — three outcomes
  # because the caller has to act differently on each, and a read that failed is not a cold
  # corpus. One function rather than the comparison written at both places that need it.
  # `PROBE_OUT` keeps whatever came back, so the caller can put postgres's own complaint in the
  # message instead of guessing at the cause.
  corpus_owed() {
    local counts
    # **The statement goes in on stdin, not through `-c`.** psql interpolates `-v` variables only
    # for SQL it reads, never for `-c`, so the version would arrive as the literal text `:'version'`
    # and the query would fail on it — which this function would then report as an unreadable store.
    # Interpolated as `:'version'` rather than pasted in, so a version string carrying a quote
    # cannot change the query; the strings in use carry a slash and a plus already.
    counts=$(printf '%s\n' "SELECT (SELECT count(*)
                 FROM message r
                 LEFT JOIN derivation d
                        ON d.deriver = 'index'
                       AND d.record_kind = 'message'
                       AND d.record_source = r.source
                       AND d.record_native_id = r.native_id
                WHERE d.id IS NULL
                   OR d.version <> :'version'
                   OR d.derived_at < r.content_time),
              (SELECT count(*) FROM message)" \
      | docker compose exec -T postgres psql -qAt -v ON_ERROR_STOP=1 \
          -v version="$index_version" \
          -U "${pg_user:-mainbrain}" -d "${pg_db:-mainbrain}" 2>&1) \
      || { PROBE_OUT="$counts"; return 2; }
    PROBE_OUT="$counts"
    counts=$(printf '%s' "$counts" | tr -d '[:space:]')
    # **The whole read has to be two numbers, not each half separately.** Splitting a value that
    # carries no separator yields that value twice, which compares equal — the hole the first
    # version of this had. A psql notice on stdout, one column where two were asked for, or an
    # absent table on an old volume all land here rather than being read as a count.
    [[ $counts =~ ^([0-9]+)\|([0-9]+)$ ]] || return 2
    OWED=${BASH_REMATCH[1]}
    RECORDS=${BASH_REMATCH[2]}
    # Both numbers every poll rather than the total once, because ingestion runs throughout and
    # raises the target as it goes.
    (( RECORDS > 0 )) && (( OWED == 0 ))
  }

  caught_up=0
  last=""
  settled=""
  since=""
  deadline=$(( SECONDS + INDEX_DRAIN_SECONDS ))
  index_bound=$INDEX_DRAIN_SECONDS
  if [[ "${TRY:-0}" -eq 1 ]] && (( deadline > TRY_START_SECONDS )); then
    deadline=$TRY_START_SECONDS
    index_bound=$(( TRY_START_SECONDS > SECONDS ? TRY_START_SECONDS - SECONDS : 0 ))
  fi
  while :; do
    probe=0
    # Taken before the read, so the recognition wait below asks for the backend's log from a moment
    # no later than the one the index was seen caught up at.
    stamp=$(date -u +%Y-%m-%dT%H:%M:%SZ)
    corpus_owed || probe=$?
    # **A store this script cannot read is an environment fault and stops the deploy**, rather
    # than polling out the whole bound and then reporting a timing skip it has not established.
    # Every other unreachable dependency here dies at once for the same reason; psql's own
    # complaint is in the message because it is the one thing that tells the cases apart.
    if (( probe == 2 )); then
      die "could not read the index state out of postgres, so whether the corpus is indexed is
       unknown — which is not the same as it being cold, and this is the one failure that would
       otherwise wait ${index_bound}s and then report a skip. The query is the index
       pass's own definition of owed, so an unapplied migration reaches it as a missing column.
       What came back: ${PROBE_OUT:-nothing at all}"
    fi
    # **Owing nothing twice running over the same number of records, not once.** Ingestion runs
    # throughout and a store being filled from empty is drained between two of its batches again
    # and again, each time for a moment — so one reading of nothing owed says the pass is keeping
    # up, and the suite then asks its questions of a corpus a third of which has not arrived. The
    # count standing still across a poll is what says the corpus has stopped growing under it —
    # across one poll, so a pause in ingestion longer than that passes it, and the recognition
    # wait below counts again. A redeploy onto an indexed store pays one poll for this.
    if (( probe == 0 )); then
      if [[ $RECORDS == "$settled" ]]; then
        caught_up=1
        say "The index has caught up: $RECORDS record(s), none owed."
        break
      fi
      settled=$RECORDS
      since=$stamp
    else
      settled=""
    fi
    # Nothing ingested is answered at once rather than waited out: no sweep can make this true,
    # because there is nothing for one to do.
    if (( RECORDS == 0 )); then
      break
    fi
    # Checked after the poll, not before it, so a pass that drains during the last sleep is still
    # seen rather than reported as having run out of time.
    (( SECONDS < deadline )) || break
    if (( OWED > 0 )) && [[ "$OWED/$RECORDS" != "$last" ]]; then
      say "Indexing: $OWED of $RECORDS record(s) still owed."
    fi
    last="$OWED/$RECORDS"
    sleep 10
  done

  # **How much of the corpus carries no text, as a figure.** A message whose only content was an
  # attachment has no body and yields no span, so it is never retrieved; the share says how much of
  # the corpus that is, and how much of it is attachments the record names by kind, where otherwise
  # it would be a subtraction nobody thinks to make. Said and not judged: no share is a failure, and
  # a store this cannot read was already stopped on above.
  text_share=$(printf '%s\n' "SELECT count(*),
              count(*) FILTER (WHERE body IS NULL OR body ~ '^[[:space:]]*$'),
              count(*) FILTER (WHERE (body IS NULL OR body ~ '^[[:space:]]*$')
                                 AND content_kind IS NOT NULL AND content_kind <> 'TEXT'),
              count(*) FILTER (WHERE content_kind IS NULL)
         FROM message WHERE withdrawn_at IS NULL" \
    | docker compose exec -T postgres psql -qAt -v ON_ERROR_STOP=1 \
        -U "${pg_user:-mainbrain}" -d "${pg_db:-mainbrain}" 2>/dev/null | tr -d '[:space:]') || text_share=""
  if [[ $text_share =~ ^([0-9]+)\|([0-9]+)\|([0-9]+)\|([0-9]+)$ ]] && (( BASH_REMATCH[1] > 0 )); then
    say "Text: ${BASH_REMATCH[2]} of ${BASH_REMATCH[1]} message(s) carry none ($(( BASH_REMATCH[2] * 100 / BASH_REMATCH[1] ))%), ${BASH_REMATCH[3]} of them an attachment; ${BASH_REMATCH[4]} record no kind, which a re-read of the source fills in."
  fi

  # Why the index had not caught up, where it had not: said by the try start's closing line and by
  # the deselection below.
  why=""
  if (( caught_up == 0 )); then
    if (( RECORDS == 0 )); then
      why="the corpus holds no records at all, so nothing has been ingested and no sweep could
    have changed that — the ingest log says why"
    else
      why="the index still owes ${OWED} of ${RECORDS} record(s) after ${index_bound}s"
      # Nothing owed and still not caught up is the other way out of the wait: the pass kept up
      # and the count never stood still, which is ingestion's doing and not the index's.
      (( OWED > 0 )) || why="the record count was not seen standing still within ${index_bound}s:
    the index owed nothing at the last poll, but the ${RECORDS} record(s) it had read were not
    seen to be all of them"
    fi
  fi

  # **A try start ends here, on one line saying whether the index had caught up.** The stack stays
  # up for the person driving the change, the passes carry on in it, and the line is the last thing
  # printed, inside what the try-it carrier keeps of the output.
  if [[ "${TRY:-0}" -eq 1 ]]; then
    if (( caught_up == 1 )); then
      index_state="the index had caught up with this tree's store when the start returned (${RECORDS} record(s), none owed)"
    else
      index_state="the index had NOT caught up with this tree's store when the start returned: ${why}; a question needing material may be told there is nothing to answer from until it has"
    fi
    say "Try start complete: ${index_state}. No suite ran and nothing was scored, so this start
    is not evidence that the stack answers. The stack stays up and the passes carry on in it. The
    tree's teardown (scripts/stack.sh down) brings it down, its volumes kept, and starts again the
    main checkout's containers this start stopped."
    exit 0
  fi

  # **The tests that need material are dropped; the rest of the suite is not.** Each of them could
  # only have failed for want of something to answer from, and a red there on an index that is
  # still filling is a statement about this deploy's timing rather than about the build. The rest
  # is what says the stack came up at all — every service running, and the Telegram session still
  # authorised — and those are exactly the failures a deploy must not pass over in silence, so a
  # stack that is down still goes red here. The evaluation set below is unaffected either way: it
  # seeds and scores its own fixture corpus on its own stack and never reads this one.
  #
  # **Selected by marker and not by name.** Every such case carries `corpus`, so one added later is
  # covered by this rule; a list of node identifiers would leave it going red for a reason that is
  # about the deploy rather than the change. `conftest.py` registers the marker and says the same.
  # **An index that is whole is not a derived layer that is, and one case reads only the second.**
  # A request naming nobody is answered from what recognition derived — commitments, events and
  # what holds about a party, across everything — and from no ranked read of messages. On a store
  # recognition has not reached, that request is told there is nothing to answer from, which is
  # the reply this whole block exists to keep a deploy's timing from producing. The index pass
  # says nothing about it: recognition is another pass, a model call and usually a provider's
  # batch turnaround behind.
  #
  # **Asked of the pass itself, through the line each sweep ends on.** `e2e/passes.py` reads the
  # backend's log from the moment the corpus was seen standing still and says whether the last
  # sweep of recognition owed anything; a second definition of owed kept in SQL here is how a
  # working pass comes to look stalled. It wants two sweeps to have ended since that moment,
  # because a sweep says when it ended and not when it began: the first may have started before
  # the last records arrived.
  #
  # **Not waited for where it cannot come.** Two sweeps take two of recognition's cadences, and
  # the cadence is a setting whose default is far longer than a deploy can wait — so where twice
  # the configured cadence does not fit inside the bound the wait is not begun, and the sentence
  # below says which setting decides it. Nor is it waited out where a stage's daily allowance has
  # stopped it, which owes work no sweep will do today.
  #
  # **And the corpus is counted again once recognition answers.** The index wait above establishes
  # that the corpus stood still across one poll, which a pause in ingestion longer than a poll
  # also satisfies. Recognition takes minutes to answer, so a count unchanged at the end of it is
  # the stronger statement, and a count that moved means the sweeps read a corpus that was still
  # arriving.
  derived=0
  derived_why=""
  if (( caught_up == 1 )); then
    cadence=$(sed -n "s/^RECOGNITION_SECONDS_BETWEEN_SWEEPS=//p" .env | tail -1 | tr -d '[:space:]')
    # The backend's own default where the setting is absent or empty, which `.env.example` states.
    [[ $cadence =~ ^[0-9]+$ ]] || cadence=3600
    if (( 2 * cadence >= RECOGNITION_DRAIN_SECONDS )); then
      derived_why="recognition sweeps every ${cadence}s, and the two sweeps this needs do not fit
    in the ${RECOGNITION_DRAIN_SECONDS}s a deploy waits — RECOGNITION_SECONDS_BETWEEN_SWEEPS in
    .env is what sets it"
    else
      say "Waiting for recognition to catch up with the corpus"
      last=""
      deadline=$(( SECONDS + RECOGNITION_DRAIN_SECONDS ))
      while :; do
        # Read into a variable first, so that a log that could not be read is told from a reader
        # that answered: joined in one pipeline the two share an exit status.
        if ! backend_log=$(docker compose logs --no-log-prefix --since "$since" backend 2>&1); then
          derived_why="the backend's log could not be read: ${backend_log:-nothing came back}"
          break
        fi
        standing=0
        derived_why=$(printf '%s\n' "$backend_log" | "$PYTHON" e2e/passes.py) || standing=$?
        if (( standing == 0 )); then
          probe=0
          corpus_owed || probe=$?
          if (( probe == 0 )) && [[ $RECORDS == "$settled" ]]; then
            derived=1
            say "Recognition has caught up."
          else
            derived_why="the corpus was still arriving while recognition was waited for: it held
    ${settled} record(s) when the wait began and ${RECORDS:-an unread number} at its end"
          fi
          break
        fi
        # Ten and eleven are the two verdicts worth waiting on — work owed, and too few sweeps
        # yet. Twelve is a stage the allowance stopped, which no later sweep changes; anything
        # else is the reader itself failing, and neither is waited on.
        if (( standing != 10 && standing != 11 )); then
          (( standing == 12 )) \
            || derived_why="the reading of recognition's sweeps failed with status ${standing}"
          break
        fi
        (( SECONDS < deadline )) || break
        if [[ $derived_why != "$last" ]]; then
          say "Recognition: ${derived_why}."
        fi
        last=$derived_why
        sleep 10
      done
    fi
  fi

  if (( caught_up == 1 && derived == 1 )); then
    say "Running the end-to-end suite"
    MB_E2E_TARGET=dev "$PYTHON" -m pytest e2e/ -v -rs
  elif (( caught_up == 1 )); then
    say "Every test that needs what recognition derives is DESELECTED and this run is not evidence
    that a request naming nobody is answered: recognition had not caught up
    (${derived_why:-its state could not be read}). Such a test could only have failed for want of
    derived material, which reads identically to the answer path being broken. The tests that
    answer from the index still run. Deploy again once the pass has caught up; it reports itself
    each sweep in \`docker compose logs backend\`, on the line that begins \`pass-state\`."
    MB_E2E_TARGET=dev "$PYTHON" -m pytest e2e/ -v -rs -m "not derived"
  else
    say "Every test that needs material is DESELECTED and this run is not evidence that the stack
    answers: ${why}. Those tests could only have failed for want of material, which reads
    identically to the answer path being broken. The rest of the suite still runs, so a stack that
    came up broken still fails here. Deploy again once the pass has caught up: from the main
    checkout the stack stays up and the pass reports itself each sweep in \`docker compose logs
    backend\`; from a working tree the stack comes down when this deploy ends, keeping its store,
    so the pass carries on from there on the next deploy."
    MB_E2E_TARGET=dev "$PYTHON" -m pytest e2e/ -v -rs -m "not corpus"
  fi

  # **The evaluation set is opt-in, and a skip is announced rather than silent.** It is the only
  # part of a deploy that spends the model budget, and a deploy runs many times a day, so paying
  # for it by default spends a finite budget on changes that could not have moved an answer. A
  # tier that did not run must never read like one that passed — hence the message below, rather
  # than an absence of output that looks the same as success.
  if [[ "${EVAL:-0}" -eq 1 ]]; then
    # The evaluation set's own stack, which the `up` above did not start: its two services sit
    # behind a Compose profile so that nothing scored here is part of what the bot talks to.
    #
    # **`--build`, and it is load-bearing.** The build above runs without `--profile eval`, so
    # Compose skips this service entirely; and `backend-eval` declares a build context with no
    # `image:`, so its tag is its own rather than the serving backend's. Started without `--build`
    # it comes up on whatever image a previous deploy left behind — which is a gate reporting
    # green on code it never ran, the failure that makes every other number here meaningless.
    #
    # **`--wait`, and it is load-bearing too.** The backend applies its migrations before it
    # listens, so its healthcheck passing is what says the schema exists. Without the wait the
    # suite starts while a fresh store is still being migrated, and whether it scores anything
    # rests on the suite's own wait before its reseed. With it, the deploy does not start the suite
    # until the schema is whole, and a backend that never comes up stops here with its reason
    # rather than surfacing as every case erroring in setup.
    say "Starting the evaluation stack"
    docker compose --profile eval up -d --build --wait --wait-timeout "$EVAL_BACKEND_READY_SECONDS" \
      backend-eval || die "the evaluation stack did not come up healthy within
       ${EVAL_BACKEND_READY_SECONDS}s, so the evaluation set was not run. Compose's own error
       above says which part failed — the build, a port already taken, the store, or the backend
       itself — and each service's log says why: docker compose --profile eval logs."

    say "Running the evaluation set"
    # The gate is the fixture run. A shell that still exports EVAL_REAL_CASES from a reading
    # against real correspondence would turn this into that reading, so it is cleared here.
    env -u EVAL_REAL_CASES MB_E2E_TARGET=dev "$PYTHON" -m pytest eval/ -v -rs
  else
    say "Evaluation set skipped: it was not asked for. Nothing scored retrieval, grounding or
    the answers in this run, and nothing counted the commitments recognition missed or
    invented, so this deploy says nothing about whether any of them got worse. Pass
    --eval when the change could have moved them; eval/README.md states what a run spends."
  fi
fi

if [[ ${#SERVICES[@]} -gt 0 ]]; then
  say "Dev deploy complete. Selective, so it finishes no card: a sweep needs a stack-wide
    deploy, since rebuilding one service says nothing about a merged change to another."
else
  say "Dev deploy complete. Versions 0.1 and 0.2 run here, so a stack-wide dev deploy from
    a clean origin/main is what finishes their Merged cards whose change reaches an image;
    1.0 and every later version run on the office machine and wait for production."
fi
say "This script does not touch the board. The toolkit's deploy role sweeps it, and holds
    the conditions that make the sweep honest."
