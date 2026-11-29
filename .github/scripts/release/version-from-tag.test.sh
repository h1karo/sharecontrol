#!/usr/bin/env bash
set -euo pipefail

version_from_tag() { bash .github/scripts/release/version-from-tag.sh "$@"; }

expect_rejection() {
  if version_from_tag "$@"; then
    echo "Unexpectedly accepted $*" >&2
    exit 1
  fi
}

base=refs/remotes/origin/release
test "$(version_from_tag v10.0.0 "$base")" = 10.0.0
expect_rejection v3.0 "$base"
expect_rejection v2.99.99 "$base"

# Create an unrelated commit without moving a branch or creating a tag.
outside=$(git -c user.name=CI -c user.email=ci@example.invalid commit-tree 'HEAD^{tree}' -m 'Release ancestry check')
expect_rejection v3.0.0 "$outside"
