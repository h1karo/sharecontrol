#!/usr/bin/env bash
set -euo pipefail

export SHARECONTROL_SERVER_CACHE="$RUNNER_TEMP/sharecontrol-servers"
checks=(":$ADAPTER:check")
if [[ "$CHECK_SHARED" == true ]]; then
  checks+=(:checkShared)
fi

if [[ "$GITHUB_REF_TYPE" != tag ]]; then
  if [[ -f "scripts/release/check-$ADAPTER.test.mjs" ]]; then
    node --test "scripts/release/check-$ADAPTER.test.mjs"
  fi
  if [[ "$ADAPTER" == paper ]]; then
    bash .github/scripts/release/dev-version.test.sh
  fi
  ./gradlew "${checks[@]}" ":$ADAPTER:verifyOnServer"
  checks=()
fi

if [[ "$GITHUB_REF_TYPE" == tag || "$GITHUB_EVENT_NAME" == pull_request ]]; then
  release_args=("-PreleaseVersion=${RELEASE_VERSION:?expected release version}")
  if [[ "$ADAPTER" == paper ]]; then
    export SHARECONTROL_EVIDENCE_OUTPUT="$RUNNER_TEMP/sharecontrol-evidence.json"
    if [[ "$GITHUB_EVENT_NAME" == pull_request ]]; then
      release_args+=(-PrehearseRelease=true)
    fi
  fi
  SHARECONTROL_DIGEST_OUTPUT="$GITHUB_OUTPUT" ./gradlew "${release_args[@]}" \
    "${checks[@]}" ":$ADAPTER:verifyOnServer"
fi
