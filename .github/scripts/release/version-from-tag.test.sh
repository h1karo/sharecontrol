#!/usr/bin/env bash
set -euo pipefail

validator="$PWD/.github/scripts/release/version-from-tag.sh"
examples="$PWD/.github/scripts/release/fixtures/versions.txt"
repository=$(mktemp -d)
trap 'rm -rf -- "$repository"' EXIT
git init -q -b release "$repository"
cd "$repository"
git config user.name CI
git config user.email ci@example.invalid
git config commit.gpgSign false
git config tag.gpgSign false
git commit --allow-empty -qm 'First release commit'
while read -r kind version; do
  git tag -a "v$version" -m example
  git tag -a "v$version-rc.1" -m example
done < "$examples"
git tag -a v3.0.0-rc.2 -m nested v3.0.0-rc.1
git tag v3.0.0-rc.3
git tag v3.0.0-rc.4 v3.0.0-rc.1
for suffix in rc.0 rc.01 rc.-1 rc.1.2 RC.8 rc foo; do
  git tag -a "v3.0.0-$suffix" -m invalid
done
git commit --allow-empty -qm 'Next release commit'
git update-ref refs/remotes/origin/release HEAD
git switch --quiet --detach HEAD^

expect_rejection() {
  if bash "$validator" "$@"; then
    echo "Unexpectedly accepted $*" >&2
    exit 1
  fi
}

while read -r kind version; do
  if [[ $kind == release ]]; then
    test "$(bash "$validator" "v$version")" = "$version"
    test "$(bash "$validator" "v$version-rc.1")" = "$version"
  else
    expect_rejection "v$version-rc.1"
    if [[ $kind == candidate ]]; then
      test "$(bash "$validator" "v$version")" = "${version%-rc.*}"
    else
      expect_rejection "v$version"
    fi
  fi
done < "$examples"
for suffix in rc.2 rc.3 rc.4 rc.0 rc.01 rc.-1 rc.1.2 RC.8 rc foo; do
  expect_rejection "v3.0.0-$suffix"
done
expect_rejection v3.0.1 # missing tag

git switch --quiet release
expect_rejection v3.0.0 # tag points at the previous commit
git commit --allow-empty -qm 'Unmerged commit'
git tag -a v3.1.0 -m unrelated
expect_rejection v3.1.0 # HEAD is outside origin/release
