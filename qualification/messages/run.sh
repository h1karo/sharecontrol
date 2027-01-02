#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 ShareControl
# SPDX-License-Identifier: GPL-3.0-or-later
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
work=/work/messages
test ! -e "$work" || { echo "Refusing to overwrite $work" >&2; exit 1; }
source "$here/../environment.sh"
export QUALIFICATION_VERSION=${QUALIFICATION_VERSION:-3.0.0}
[[ "$QUALIFICATION_VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || exit 1
mkdir -p "$work/server" "$work/classes"
server="$work/server"
prepare_server "$server"
sha256sum "$CANDIDATE" "$server/plugins/ShareControl.jar"
cmp "$CANDIDATE" "$server/plugins/ShareControl.jar"
cat > "$server/server.properties" <<'EOF'
server-ip=127.0.0.1
server-port=31142
online-mode=false
white-list=true
enforce-secure-profile=false
view-distance=3
simulation-distance=3
level-type=minecraft:flat
generator-settings={"layers":[{"height":1,"block":"minecraft:bedrock"},{"height":2,"block":"minecraft:dirt"},{"height":1,"block":"minecraft:grass_block"}],"biome":"minecraft:plains"}
enable-rcon=false
enable-query=false
EOF
classpath="$CANDIDATE:/paper-dist/versions/26.3/paper-26.3.jar:$(paper_libraries /paper-dist)"
javac -encoding UTF-8 -proc:none -classpath "$classpath" -d "$work/classes" \
    "$here/MessagesProbe.java" "$here/MessageFixture.java" "$here/CatalogUpgrade.java" "$here/PaperDelivery.java" \
    "$here/UpdateScenarios.java" "$here/ControlledUpdatePlatform.java" "$here/CachedUpdateNotices.java" \
    "$here/NoticeEligibility.java" "$here/QueuedUpdateReplies.java" \
    "$here/PaperJoinNotices.java" "$here/ScheduleRecovery.java" "$here/UpdateCommandReplies.java"
cp "$here/plugin.yml" "$work/classes/plugin.yml"
jar --create --file "$server/plugins/QualificationMessages.jar" -C "$work/classes" .
cd "$server"
run_server() {
  local log="$1"
  # Production HTTP requests fail locally. The client fixture uses an in-memory transport.
  start_server . "$log" 240s 10s -XX:ActiveProcessorCount=2 -Xms256M -Xmx1G \
    -Dfile.encoding=UTF-8 -Dterminal.jline=false -Dterminal.ansi=false \
    -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=31149 </dev/null
  finish_phase "$log"
}
run_server "$work/server.log"
log="$work/server.log"
check_server_log "$log"
grep -F 'Running Java 25' "$log"
grep -F 'PASS messages qualification complete' "$log"
grep -F 'PASS messages Paper drops reply after session invalidation' "$log"
grep -F 'PASS messages Paper drops reply after disconnect' "$log"
grep -F 'PASS messages Paper deferred reply uses current locale' "$log"
grep -F 'PASS messages cached notice delivered through Paper with prefix and locale' "$log"
test "$(grep -Fc 'PASS messages stop removed probe join handler' "$log")" = 2
grep -F 'PASS messages Paper join after queued delivery' "$log"
grep -F "Installed ShareControl version: $QUALIFICATION_VERSION" "$log"
grep -F "Version de prueba $QUALIFICATION_VERSION" "$log"
grep -F 'Ayuda de prueba' "$log"
grep -F 'ShareControl update check failed:' "$log"
test "$(sed -n '/BEGIN messages re-enabled command/,$p' "$log" | grep -Fc "Version de prueba $QUALIFICATION_VERSION")" -eq 1
grep -F 'base.version' "$log"
grep -F 'locale.mode' "$log"
grep -F 'Stopping server' "$log"
assert_reply() {
  local command="$1" needle="$2" occurrence="${3:-1}" count
  local replies
  replies=$(awk -v start="[QualificationMessages] BEGIN messages command $command" \
      -v end="[QualificationMessages] PASS messages dispatch $command" -v wanted="$occurrence" '
      {
        sub(/\r$/, "")
        if (substr($0, length($0)-length(start)+1) == start) { seen++; active=(seen == wanted); next }
        if (active && substr($0, length($0)-length(end)+1) == end) { active=0; next }
        if (active) print
      }' "$log")
  count=$(grep -Fc -- "$needle" <<< "$replies" || true)
  if [[ "$needle" == '[ShareControl] Permiso denegado' ]]; then
    [[ "$replies" != *$'\n'* && "$replies" == *"]: $needle" ]] || {
      echo "Expected only a localized denial for $command, got $replies" >&2
      exit 1
    }
  fi
  test "$count" = 1 || { echo "Unexpected reply count for $command: $count" >&2; exit 1; }
}
assert_reply 'sc locale sync es' 'Added 1, annotated 1'
assert_reply 'sc locale sync es' 'Added 0, annotated 0' 2
assert_reply 'sc locale check es' 'Awaiting translation'
assert_reply 'sc locale approve es --domain updates' 'Newly approved: 0'
assert_reply 'sc locale approve es --all' 'Awaiting translation: 1'
assert_reply 'sc locale approve es --all' 'Newly approved: 0' 2
assert_reply 'sc reload' 'settings and translations reloaded'
assert_reply 'sc reload' 'translation warnings' 2
assert_reply 'sc reload' '[ShareControl] Permiso denegado' 3
assert_reply 'sc locale sync de' '[ShareControl] Permiso denegado'
assert_reply 'sc version' "Version de prueba $QUALIFICATION_VERSION" 2
assert_reply 'sharecontrol version' "Version de prueba $QUALIFICATION_VERSION"
assert_reply 'sc help' 'Ayuda de prueba'
assert_reply 'sharecontrol help' 'Ayuda de prueba'
assert_reply 'sc version' '[ShareControl] Permiso denegado' 3
assert_reply 'sc help' '[ShareControl] Permiso denegado' 2
assert_reply 'sharecontrol version' '[ShareControl] Permiso denegado' 2
assert_reply 'sharecontrol help' '[ShareControl] Permiso denegado' 2
test "$(sed -n '/PASS messages dispatch sc update check/,/BEGIN messages command sc locale sync es/p' "$log" |
  grep -Fc ']: Could not check for ShareControl updates. Try again later.')" = 1
test "$(sed -n '/PASS messages dispatch sharecontrol update check/,/BEGIN messages command sc reload/p' "$log" |
  grep -Fc ']: Servicio no disponible')" = 1
if grep -F 'unsupported version 999' "$log"; then
  echo 'A denied reload read the invalid configuration' >&2
  exit 1
fi
grep -Fq 'BEGIN messages pending old reply' "$log"
if sed -n '/BEGIN messages pending old reply/,$p' "$log" |
  grep -E 'Servicio no disponible|Could not check for ShareControl updates|Cannot check for updates because|No compatible ShareControl update|ShareControl update [0-9]|Installed ShareControl .* is current for this server'; then
  echo 'An old update command delivered after reload began' >&2
  exit 1
fi
if grep -E 'FAIL messages|Error occurred while enabling|Could not pass event|Exception executing command' "$log"; then
  exit 1
fi
sha256sum "$server/plugins/ShareControl/locales/"*.properties
: > "$server/plugins/ShareControl/locales/ru.properties"
sha256sum "$server/plugins/ShareControl/locales/"*.properties | tee "$work/restart.sha256"
MESSAGES_RESTART=1 run_server "$work/restart.log"
check_server_log "$work/restart.log"
sha256sum -c "$work/restart.sha256"
sha256sum "$server/plugins/ShareControl/locales/"*.properties
grep -F 'PASS messages restart complete' "$work/restart.log"
grep -F 'Stopping server' "$work/restart.log"
if grep -E 'FAIL messages|Error occurred while enabling|Could not pass event|Exception executing command' "$work/restart.log"; then
  exit 1
fi
cmp "$CANDIDATE" "$server/plugins/ShareControl.jar"
echo 'PASS messages server and candidate unchanged'
