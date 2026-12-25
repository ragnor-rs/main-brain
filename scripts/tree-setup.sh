#!/usr/bin/env bash
# What a working tree needs before it can be deployed from, which `branch_model.mechanics` in
# `.claude/mjolnir.yaml` names and the starting role runs once the tree is cut and entered.
#
#   scripts/tree-setup.sh [<tree>]     the tree defaults to the one the call is made in
#
# The main checkout's git-ignored settings are linked into the tree: `.env`, which the deploy reads
# before it builds, and `e2e/.env.local`, which holds the end-to-end suite's Telegram account and
# which `e2e/config.py` reads from beside itself. A tree is cut without either, so the deploy
# refuses on its first precondition and the suite skips every case that drives Telegram. They are
# linked rather than copied so the machine holds one copy of each and an edit reaches every tree;
# a copy would drift, and would put a second copy of every secret on the disk.
#
# The files that describe accounts are not linked: a container is given their directory, and a link
# out of it leads nowhere there. ACCOUNTS_HOST_PATH in `.env` names one directory every checkout
# reads, and where it is unset this says so, because the tree then has no account to deploy with.
#
# A tree that already holds one of them, as a file or a link, keeps it, and the main checkout itself
# is never touched, so this is safe to run again.
set -uo pipefail

fail() { printf '%s\n' "$*" >&2; exit 1; }

tree=${1:-.}
top=$(git -C "$tree" rev-parse --show-toplevel 2>/dev/null) || fail "$tree is not inside a repository."
common=$(git -C "$tree" rev-parse --path-format=absolute --git-common-dir 2>/dev/null) \
  || fail "could not read the main checkout of $top."
main=$(dirname "$common")

if [[ $top == "$main" ]]; then
  printf 'nothing to set up: %s is the main checkout\n' "$top"
  exit 0
fi

# Links one file the main checkout holds into the tree. `required` decides whether its absence
# there is a failure: the deploy cannot build without `.env`, while a machine with no Telegram
# account for the suite still deploys, and the suite says what it skipped.
link() {
  local path=$1 required=$2
  if [[ -e $top/$path || -L $top/$path ]]; then
    printf 'left %s/%s as it is\n' "$top" "$path"
    return 0
  fi
  if [[ ! -f $main/$path ]]; then
    [[ $required == yes ]] && fail "the main checkout holds no $path to link; copy $path.example there first."
    printf 'the main checkout holds no %s, so none is linked\n' "$path"
    return 0
  fi
  ln -s "$main/$path" "$top/$path" || fail "could not link $main/$path into $top."
  printf 'linked %s/%s -> %s/%s\n' "$top" "$path" "$main" "$path"
}

link .env yes
link e2e/.env.local no

grep -qE '^ACCOUNTS_HOST_PATH=.' "$top/.env" \
  || printf 'ACCOUNTS_HOST_PATH is unset in .env, so this tree has no account to read and a full deploy refuses\n'
