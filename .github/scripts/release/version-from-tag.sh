#!/usr/bin/env bash
set -euo pipefail

tag=${1:?expected a vX.Y.Z tag}
commit=${2:-}
component='(0|[1-9][0-9]*)'
major='([3-9]|[1-9][0-9]+)'
if [[ ! $tag =~ ^v$major\.$component\.$component$ ]]; then
  echo "Invalid release tag: $tag (expected vX.Y.Z with a major version of 3 or higher)" >&2
  exit 1
fi

# A PR validates its base with a sample tag. A release validates the tag on HEAD.
if [[ -z "$commit" ]]; then
  commit=$(git rev-parse --verify "refs/tags/$tag^{commit}")
  if [[ "$commit" != "$(git rev-parse HEAD)" ]]; then
    echo "Tag $tag must point at the checked-out commit" >&2
    exit 1
  fi
fi

if ! git merge-base --is-ancestor "$commit" refs/remotes/origin/release; then
  echo "Commit $commit must be in the history of origin/release" >&2
  exit 1
fi

echo "${tag#v}"
