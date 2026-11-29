#!/usr/bin/env bash
set -euo pipefail

libs="platforms/$ADAPTER/build/libs"
read -r -a versions <<< "${MINECRAFT_VERSIONS:?expected supported Minecraft versions}"
checks=(":$ADAPTER:check")
if [[ "$CHECK_SHARED" == true ]]; then
  checks+=(:checkShared)
fi

if [[ -f "scripts/release/check-$ADAPTER.test.mjs" ]]; then
  node --test "scripts/release/check-$ADAPTER.test.mjs"
fi

./gradlew "${checks[@]}" ":$ADAPTER:shadowJar"
development=$(./gradlew -q --console=plain ":$ADAPTER:properties" --property version | sed -n 's/^version: //p')
[[ "$development" == *-dev ]] || { echo "Expected a development version, got $development" >&2; exit 1; }
for minecraft in "${versions[@]}"; do
  node "scripts/release/check-$ADAPTER.mjs" "$libs/$JAR_NAME" "$development" \
    --minecraft "$minecraft" --cache-dir "$RUNNER_TEMP/sharecontrol-servers"
done
