#!/usr/bin/env bash
set -euo pipefail

repository=$(mktemp -d)
trap 'rm -rf -- "$repository"' EXIT
git clone --quiet --no-local --depth=1 --no-tags . "$repository"
git -C "$repository" tag --no-sign v3.1.0
git -C "$repository" tag --no-sign v9.0.0-rc.1
git -C "$repository" -c user.name=CI -c user.email=ci@example.invalid \
  commit --quiet --allow-empty --no-gpg-sign -m 'Build after v3.1.0'

./gradlew -q --project-dir "$repository" :paper:processResources
descriptor="$repository/platforms/paper/build/resources/main/plugin.yml"
if ! grep -Fx "version: '3.1.1-dev'" "$descriptor"; then
  echo 'Expected the development build after v3.1.0 to declare version 3.1.1-dev:' >&2
  cat "$descriptor" >&2
  exit 1
fi
