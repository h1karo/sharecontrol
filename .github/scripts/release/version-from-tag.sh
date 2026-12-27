#!/usr/bin/env bash
set -euo pipefail

tag=${1:?expected a vX.Y.Z tag}
component='(0|[1-9][0-9]*)'
major='([3-9]|[1-9][0-9]+)'
if [[ ! $tag =~ ^v$major\.$component\.$component(-rc\.[1-9][0-9]*)?$ ]]; then
  echo "Invalid release tag: $tag (expected vX.Y.Z or vX.Y.Z-rc.N with a major version of 3 or higher)" >&2
  exit 1
fi

ref="refs/tags/$tag"
test "$(git cat-file -t "$ref")" = tag
test "$(git for-each-ref --format='%(tag)' "$ref")" = "$tag"
test "$(git cat-file tag "$ref" | sed -n '2p')" = 'type commit'
commit=$(git rev-parse --verify "$ref^{commit}")
if [[ "$commit" != "$(git rev-parse HEAD)" ]]; then
  echo "Tag $tag must point at the checked-out commit" >&2
  exit 1
fi

if ! git merge-base --is-ancestor "$commit" refs/remotes/origin/release; then
  echo "Commit $commit must be in the history of origin/release" >&2
  exit 1
fi

version=${tag#v}
echo "${version%-rc.*}"
