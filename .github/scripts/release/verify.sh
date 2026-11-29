#!/usr/bin/env bash
set -euo pipefail

libs="platforms/$ADAPTER/build/libs"
read -r -a versions <<< "${MINECRAFT_VERSIONS:?expected supported Minecraft versions}"
checks=(":$ADAPTER:check")

verify_jar() {
  local plugin_version=$1
  local minecraft
  (cd "$libs" && sha256sum --binary "$JAR_NAME" > "$JAR_NAME.sha256")
  for minecraft in "${versions[@]}"; do
    node "scripts/release/check-$ADAPTER.mjs" "$libs/$JAR_NAME" "$plugin_version" \
      --minecraft "$minecraft" --cache-dir "$RUNNER_TEMP/sharecontrol-servers"
  done
  (cd "$libs" && sha256sum --check "$JAR_NAME.sha256")
}

if [[ "$GITHUB_REF_TYPE" != tag ]]; then
  if [[ "$CHECK_SHARED" == true ]]; then
    checks+=(:checkShared)
  fi
  if [[ -f "scripts/release/check-$ADAPTER.test.mjs" ]]; then
    node --test "scripts/release/check-$ADAPTER.test.mjs"
  fi
  if [[ "$ADAPTER" == paper ]]; then
    bash .github/scripts/release/dev-version.test.sh
  fi
  ./gradlew "${checks[@]}" ":$ADAPTER:shadowJar"
  development=$(./gradlew -q --console=plain ":$ADAPTER:properties" --property version | sed -n 's/^version: //p')
  [[ "$development" == *-dev ]] || { echo "Expected a development version, got $development" >&2; exit 1; }
  verify_jar "$development"
  checks=()
fi

if [[ "$GITHUB_REF_TYPE" == tag || "$GITHUB_EVENT_NAME" == pull_request ]]; then
  ./gradlew "-PreleaseVersion=${RELEASE_VERSION:?expected validated release version}" "${checks[@]}" ":$ADAPTER:shadowJar"
  verify_jar "$RELEASE_VERSION"
  read -r digest _ < "$libs/$JAR_NAME.sha256"
  echo "sha256=$digest" >> "$GITHUB_OUTPUT"
fi
