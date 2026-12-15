#!/usr/bin/env bash
# The Compose stacks of this repository's trees, for the toolkit: the four commands of a tree's
# removal — `branch_model.teardown`, `resource_up`, `resources_running` and `resource_stop` in
# `.claude/mjolnir.yaml`, which the toolkit runs at the main checkout with the tree in
# `MJOLNIR_TREE` and, for `stop`, the stack in `MJOLNIR_RESOURCE` — and the stack cap's probe,
# `count`, which it runs from the tree a claiming call is made in.
#
#   stack.sh down     bring the tree's stacks down              (teardown)
#   stack.sh up       print each of the tree's stacks still up  (resource_up)
#   stack.sh list     print every tree's running stack          (resources_running)
#   stack.sh stop     bring one stack down                      (resource_stop)
#   stack.sh count    print how many other trees hold the slot  (the stack cap's `probe`)
#   stack.sh pause    stop the main checkout's Telegram services (a deploy from a tree)
#   stack.sh resume   start them again once no tree's stack is up
#
# `count` is what the stack cap in `branch_model.exclusive_resources` compares against its cap of
# one, run from the tree a claiming call is made in. A working tree holds the slot while its stack
# is up, and any tree — the main checkout included — while a deploy is in flight from it, since the
# deploy role starts the script detached and no lease follows it. The calling tree is left out, so a
# redeploy is never held back by its own stack.
#
# **The main checkout's standing stack does not hold the slot.** It is always up, so counting it
# kept every working tree out for good. What two stacks cannot share is the Telegram side — the
# ingest's one session and the bot's one token — so a deploy from a working tree pauses those two
# services of the main checkout's stack instead (`pause`), and they start again once no working
# tree's stack is up (`resume`): when the deploy gives the slot back, or when the tree's stack is
# dropped. The main checkout's store and backend keep running throughout.
#
# A stack is identified by its containers' `working_dir` label, never by a name derived from the
# directory: a deploy may override the project name, and a stack nobody can name cannot be dropped.
# Two spellings of a directory are accepted — as given, and with symlinks resolved — and nothing
# looser, since a suffix match would reach another clone's identically named tree.
#
# Three guards matter more than the action:
#   - NEVER `-v`. The volume is that tree's store, and `down` without it is undone by `up`.
#     Deleting a dev database is a separate cleanup and stays a person's to ask for.
#   - NEVER the main checkout's stack, by directory or by project name. It holds the corpus and its
#     ingest must keep reading. A tree deployed under the main checkout's project name is that same
#     stack, so it is reported and the removal is held rather than the stack dropped.
#   - An unreachable daemon is "cannot tell", never "nothing is up". The services restart unless
#     stopped, so containers may come back with the daemon, and removing the tree would delete the
#     compose file from under them. Every subcommand exits nonzero on it, which keeps the tree.
set -uo pipefail

WORKTREE_MARK="/.claude/worktrees/"

fail() { printf '%s\n' "$*" >&2; exit 1; }

have_docker() { docker version --format '{{.Server.Version}}' >/dev/null 2>&1; }

main_checkout() {
  local common
  common=$(git rev-parse --path-format=absolute --git-common-dir 2>/dev/null) || return 1
  dirname "$common"
}

# Every running stack as `<working_dir><TAB><project>`, one per line.
running() {
  docker ps \
    --format '{{.Label "com.docker.compose.project.working_dir"}}	{{.Label "com.docker.compose.project"}}' \
    | awk -F'\t' '$1 != "" && $2 != ""' | sort -u
}

stacks_of() {
  local dir="$1" phys listing
  phys=$(cd "$dir" 2>/dev/null && pwd -P) || phys="$dir"
  listing=$(running) || return 1
  printf '%s\n' "$listing" | awk -F'\t' -v d1="$dir" -v d2="$phys" '$1 == d1 || $1 == d2 {print $2}'
}

project_is_up() {
  [[ -n $(docker ps --filter "label=com.docker.compose.project=$1" --format '{{.Names}}') ]]
}

# Bring one project down, from the tree while it is still there — its compose file is the one the
# stack was brought up from, and a service only its branch declares is one the main checkout's file
# does not know — and from the main checkout once the tree is gone. The project name comes from the
# containers themselves.
drop() {
  local project="$1" root="$2"
  local from="$root" primary_project
  primary_project=$(basename "$root" | tr '[:upper:]' '[:lower:]')
  if [[ $project == "$primary_project" ]]; then
    fail "left $project up: it is the main checkout's stack, whose ingest must keep reading. Bringing it down is a person's decision."
  fi
  [[ -f $MJOLNIR_TREE/docker-compose.yml ]] && from="$MJOLNIR_TREE"
  ( cd "$from" && docker compose -p "$project" down ) >/dev/null 2>&1
  if project_is_up "$project"; then
    fail "stack $project still has containers up; bring it down with: docker compose -p $project down"
  fi
  printf 'dropped the stack %s (containers only; its volumes are kept)\n' "$project"
  resume "$root"
}

# The main checkout's services that reach Telegram: the ingest holds the one session and the bot
# the one token, so neither can run beside a working tree's.
TELEGRAM_SERVICES=(ingest bot)

# Stop them in the main checkout's stack, where it is up. Nothing else of that stack is touched.
pause() {
  local root="$1" project
  project=$(basename "$root" | tr '[:upper:]' '[:lower:]')
  project_is_up "$project" || return 0
  ( cd "$root" && docker compose -p "$project" stop "${TELEGRAM_SERVICES[@]}" ) >/dev/null 2>&1 \
    || fail "could not pause the main checkout's ${TELEGRAM_SERVICES[*]}; start nothing beside them."
  printf 'paused the main checkout'"'"'s %s while a working tree'"'"'s stack runs\n' "${TELEGRAM_SERVICES[*]}"
}

# Start them again, once no working tree's stack is up and no deploy runs from one. A tree still
# up holds them, and its own drop or slot release resumes them later. The calling tree is left out,
# since a deploy giving the slot back is still running when it asks.
resume() {
  local root="$1" project listing self
  project=$(basename "$root" | tr '[:upper:]' '[:lower:]')
  project_is_up "$project" || return 0
  self=$(git rev-parse --show-toplevel 2>/dev/null && true)
  listing=$(running) || fail "could not list the running containers; the main checkout's ${TELEGRAM_SERVICES[*]} stay paused."
  if { printf '%s\n' "$listing" | cut -f1; deploying; } \
    | awk -v m="$WORKTREE_MARK" -v s="$self" 'index($0, m) > 0 && $0 != s' | grep -q .; then
    printf 'left the main checkout'"'"'s %s paused: a working tree'"'"'s stack or deploy is still up\n' \
      "${TELEGRAM_SERVICES[*]}"
    return 0
  fi
  ( cd "$root" && docker compose -p "$project" start "${TELEGRAM_SERVICES[@]}" ) >/dev/null 2>&1 \
    || fail "could not start the main checkout's ${TELEGRAM_SERVICES[*]} again; start them with: docker compose -p $project start ${TELEGRAM_SERVICES[*]}"
  printf 'resumed the main checkout'"'"'s %s\n' "${TELEGRAM_SERVICES[*]}"
}

need_tree() {
  [[ -n ${MJOLNIR_TREE:-} ]] || fail "MJOLNIR_TREE is not set, so there is no tree to read."
}

need_docker() {
  have_docker || fail "Docker is unreachable, so what the tree still holds is unknown; the tree is kept."
}

# Every tree of this repository a deploy is running from, one directory per line: the script's own
# processes, placed by their working directory, which the script sets to its tree's root. Only a
# process that is the script — run directly or by a shell — and not one that names it, such as a
# search through it.
deploying() {
  local pid
  ps ax -o pid=,command= \
    | awk '{
        s = $2
        if (s ~ /(^|\/)(ba|z)?sh$/) { s = ""; for (i = 3; i <= NF; i++) if ($i !~ /^-/) { s = $i; break } }
      } s ~ /(^|\/)scripts\/deploy[.]sh$/ {print $1}' \
    | while IFS= read -r pid; do
        # A process gone between the listing and this read held nothing, so it is no failure:
        # the script's own subshells come and go throughout a deploy.
        { lsof -a -p "$pid" -d cwd -Fn 2>/dev/null || true; } | sed -n 's/^n//p'
      done
  return 0
}

# How many trees other than the calling one hold the slot, as one number.
count() {
  local root self listing
  root=$(main_checkout) || fail "not inside a repository, so the main checkout is unknown."
  root=$(cd "$root" && pwd -P)
  self=$(git rev-parse --show-toplevel 2>/dev/null) || fail "not inside a tree, so the caller is unknown."
  self=$(cd "$self" && pwd -P)
  listing=$(running) || fail "could not list the running containers."
  {
    printf '%s\n' "$listing" | cut -f1 | while IFS= read -r dir; do
      [[ -n $dir ]] || continue
      (cd "$dir" 2>/dev/null && pwd -P) || printf '%s\n' "$dir"
    done | awk -v m="$root$WORKTREE_MARK" 'index($0, m) == 1'
    deploying | awk -v r="$root" -v m="$root$WORKTREE_MARK" '$0 == r || index($0, m) == 1'
  } | awk -v s="$self" '$0 != s' \
    | sort -u | wc -l | tr -d ' '
}

case "${1:-}" in
  count)
    need_docker
    count
    ;;
  down)
    need_tree
    need_docker
    root=$(main_checkout) || fail "not inside a repository, so the main checkout is unknown."
    projects=$(stacks_of "$MJOLNIR_TREE") || fail "could not list the running containers."
    # The first stack that cannot be dropped ends the run nonzero, which keeps the tree; the
    # toolkit runs this again on the next removal, from the top.
    while IFS= read -r project; do
      [[ -n $project ]] || continue
      drop "$project" "$root"
    done <<< "$projects"
    ;;
  up)
    need_tree
    need_docker
    stacks_of "$MJOLNIR_TREE" || fail "could not list the running containers."
    ;;
  list)
    need_docker
    listing=$(running) || fail "could not list the running containers."
    printf '%s\n' "$listing" | awk -F'\t' -v m="$WORKTREE_MARK" 'index($1, m) > 0'
    ;;
  stop)
    need_tree
    [[ -n ${MJOLNIR_RESOURCE:-} ]] || fail "MJOLNIR_RESOURCE is not set, so there is no stack to stop."
    need_docker
    root=$(main_checkout) || fail "not inside a repository, so the main checkout is unknown."
    drop "$MJOLNIR_RESOURCE" "$root"
    ;;
  pause|resume)
    need_docker
    root=$(main_checkout) || fail "not inside a repository, so the main checkout is unknown."
    "$1" "$(cd "$root" && pwd -P)"
    ;;
  *)
    fail "usage: stack.sh down|up|list|stop|count|pause|resume"
    ;;
esac
