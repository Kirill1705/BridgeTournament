#!/usr/bin/env bash
set -euo pipefail
export GH_PROMPT_DISABLED=1

fail() { printf '%s\n' "$*" >&2; exit 1; }

[[ $# -ge 1 && $# -le 2 ]] || fail "Usage: $0 \"commit title\" [pr-body.md]"
message=$1
[[ -n "${message//[[:space:]]/}" && "$message" != *$'\n'* ]] || fail 'Commit title must be a nonempty single line.'
for command in git gh; do
  command -v "$command" >/dev/null || fail "Required command not found: $command"
done

body_file=${2:-}
if [[ -n "$body_file" ]]; then
  [[ -f "$body_file" ]] || fail "PR description not found: $body_file"
  body_file=$(realpath -- "$body_file")
fi
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
cd -- "$(git rev-parse --show-toplevel)"
branch=$(git symbolic-ref --quiet --short HEAD) || fail 'A checked-out branch is required.'
base=main
[[ "$branch" != "$base" ]] || fail 'Run this script from a development branch, not main.'
[[ -z "$(git diff --name-only --diff-filter=U)" ]] || fail 'Resolve merge conflicts first.'
git diff --cached --check
repo=$(gh repo view --json nameWithOwner --jq '.nameWithOwner')
git fetch origin "$base"

if ! git diff --cached --quiet; then
  git commit -m "$message"
else
  printf 'Index is empty; continuing with existing commits.\n'
fi
revision=$(git rev-parse HEAD)
if git merge-base --is-ancestor "$revision" "origin/$base"; then
  printf 'Current commit is already in %s.\n' "$base"
  exit 0
fi
git push --set-upstream origin "$branch"

pr_url=$(gh pr list --repo "$repo" --base "$base" --head "$branch" --state open --json url --jq '.[0].url // empty')
if [[ -z "$pr_url" ]]; then
  if [[ -z "$body_file" ]]; then
    body_file=$(mktemp)
    trap 'rm -f -- "$body_file"' EXIT
    git log --reverse --format='- %s' "origin/$base..$revision" > "$body_file"
  fi
  pr_url=$(gh pr create --repo "$repo" --base "$base" --head "$branch" --title "$message" --body-file "$body_file")
fi
printf 'PR: %s\n' "$pr_url"

# GitHub may need a moment to register the checks for a newly pushed commit.
checks=0
for ((attempt = 0; attempt < 30; attempt++)); do
  checks=$(gh pr view "$pr_url" --repo "$repo" --json headRefOid,statusCheckRollup \
    --jq '.statusCheckRollup | length')
  ((checks > 0)) && break
  sleep 2
done
((checks > 0)) || fail "No CI checks appeared. PR remains open: $pr_url"
gh pr checks "$pr_url" --repo "$repo" --watch --interval 10 --fail-fast
gh pr merge "$pr_url" --repo "$repo" --merge --match-head-commit "$revision"
printf 'Merged: %s\n' "$pr_url"
