#!/usr/bin/env bash
# Akatsuki fork: rebase the fork's patch stack onto the newest upstream release.
#
# The fork branch is upstream at the commit recorded in .akatsuki/upstream-base, plus the Akatsuki commits on top.
# When upstream publishes a release tag that is not yet contained in that base, the Akatsuki commits are replayed
# onto the tag. On a conflict nothing is pushed and the script exits with code 2 (the workflow opens an issue).
#
# The release workflow runs with the signing secrets, and so would any workflow upstream adds or changes that reads
# the same secret names. So the rebased branch's workflows and actions have to match .akatsuki/workflow-allowlist
# exactly; anything new or changed upstream takes the conflict path, for a person to review. After reviewing (or
# after changing our own workflows), stage the workflows, rewrite the list from the index with
# `.github/akatsuki/sync.sh --update-allowlist`, and commit the list with them.
#
# Env: UPSTREAM_URL (required), TAG_REGEX (default: plain vX.Y.Z), BRANCH (default: current branch).
# Writes "changed=true|false", "tag=<tag>" and, on conflict, "conflicts=<files>" to $GITHUB_OUTPUT when set.
set -euo pipefail

ALLOWLIST=.akatsuki/workflow-allowlist
# Every file that can run in a workflow, in commit $1: "<blob sha> <path>", sorted
workflow_files() { git ls-tree -r "$1" -- .github/workflows .github/actions | awk '{ print $3, $4 }' | LC_ALL=C sort; }

if [[ "${1:-}" == "--update-allowlist" ]]; then
  # The same lines, from the index, so the list can be committed together with the workflows it allows
  git ls-files -s -- .github/workflows .github/actions | awk '{ print $2, $4 }' | LC_ALL=C sort > "$ALLOWLIST"
  echo "Wrote $ALLOWLIST from the staged workflows; commit it with them."
  exit 0
fi

: "${UPSTREAM_URL:?UPSTREAM_URL is required}"
TAG_REGEX="${TAG_REGEX:-^v[0-9]+\.[0-9]+\.[0-9]+$}"
BRANCH="${BRANCH:-$(git rev-parse --abbrev-ref HEAD)}"
BASE_FILE=.akatsuki/upstream-base
OUT="${GITHUB_OUTPUT:-/dev/null}"

git config user.name "akatsuki-sync[bot]"
git config user.email "akatsuki-sync@users.noreply.github.com"

git remote get-url upstream >/dev/null 2>&1 || git remote add upstream "$UPSTREAM_URL"
# Upstream's tags go to a namespace of their own. In refs/tags they would share names with this repository's release
# tags (v3.N.n has the same vX.Y.Z shape): a clash would abort the fetch, or resolve to our commit instead.
git fetch --quiet --no-tags --prune upstream '+refs/tags/*:refs/upstream-tags/*'

base="$(cut -d' ' -f1 "$BASE_FILE")"
latest_tag="$(git for-each-ref --format='%(refname:strip=2)' refs/upstream-tags/ | { grep -E "$TAG_REGEX" || true; } | sort -V -r | head -n1)"
if [[ -z "$latest_tag" ]]; then
  echo "No upstream release tag matches $TAG_REGEX"
  echo "changed=false" >> "$OUT"
  exit 0
fi
latest_sha="$(git rev-list -n1 "refs/upstream-tags/$latest_tag")"

if git merge-base --is-ancestor "$latest_sha" "$base"; then
  echo "Up to date: $latest_tag is already part of the base ${base:0:12}"
  echo "changed=false" >> "$OUT"
  echo "tag=$latest_tag" >> "$OUT"
  exit 0
fi

# Some upstreams (Suwayomi) cut each release as a commit beside master, so a release tag is not always an
# ancestor of a newer master base. Never move the fork back onto a release older than its base: that would drop
# upstream commits the Akatsuki changes may rely on.
if (( $(git log -1 --format=%ct "$latest_sha") <= $(git log -1 --format=%ct "$base") )); then
  echo "Up to date: $latest_tag ($(git log -1 --format=%cs "$latest_sha")) is not newer than the base ${base:0:12} ($(git log -1 --format=%cs "$base"))"
  echo "changed=false" >> "$OUT"
  echo "tag=$latest_tag" >> "$OUT"
  exit 0
fi

before="$(git rev-parse "$BRANCH")"
echo "Rebasing $BRANCH from ${base:0:12} onto $latest_tag (${latest_sha:0:12})"
if ! git rebase --onto "$latest_sha" "$base" "$BRANCH"; then
  conflicts="$(git diff --name-only --diff-filter=U | tr '\n' ' ')"
  git rebase --abort || true
  echo "Conflict while rebasing onto $latest_tag: $conflicts"
  echo "changed=false" >> "$OUT"
  echo "tag=$latest_tag" >> "$OUT"
  echo "conflicts=$conflicts" >> "$OUT"
  exit 2
fi

# The list as committed on the rebased branch, not the working copy, which a checkout may have converted to CRLF.
# A branch without the list allows nothing.
allowed() { git show "HEAD:$ALLOWLIST" 2>/dev/null | tr -d '\r'; }
if ! diff -q <(workflow_files HEAD) <(allowed) >/dev/null; then
  changed_files="$({ diff <(workflow_files HEAD) <(allowed) || true; } | sed -nE 's/^[<>] [0-9a-f]+ //p' | LC_ALL=C sort -u | tr '\n' ' ')"
  git reset --quiet --hard "$before"
  echo "Upstream $latest_tag adds or changes workflows, which need a review first: $changed_files"
  echo "changed=false" >> "$OUT"
  echo "tag=$latest_tag" >> "$OUT"
  echo "conflicts=workflows to review: $changed_files" >> "$OUT"
  exit 2
fi

echo "$latest_sha $latest_tag" > "$BASE_FILE"
git add "$BASE_FILE"
git commit --quiet -m "Akatsuki: rebase onto upstream $latest_tag"
echo "changed=true" >> "$OUT"
echo "tag=$latest_tag" >> "$OUT"
