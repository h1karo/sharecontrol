#!/usr/bin/env bash
set -euo pipefail
src="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
mkdir -p /work/natural
cd /work/natural
test -z "$(ls -A .)"
source "$src/../environment.sh"
require_actor
mkdir classes server
prepare_server server
classpath="$CANDIDATE:$(paper_libraries /paper-dist)"
javac -proc:none -cp "$classpath" -d classes "$src/../BlockMarkFixture.java" "$src/NaturalProbe.java"
printf 'name: NaturalProbe\nversion: 1.0\nmain: qualification.NaturalProbe\napi-version: "26.3"\ndepend: [ShareControl]\n' > classes/plugin.yml
jar cf server/natural.jar -C classes .
mv server/natural.jar server/plugins/
printf '[{"name":"PlanEight","uuid":"d105274c-29f4-344a-9970-45ef2f328e26"},{"name":"ObserverNine","uuid":"478d58a7-9b92-3480-b3f8-07834513fc06"}]\n' > server/whitelist.json
cat > server/server.properties <<'EOF'
server-ip=127.0.0.1
server-port=31147
online-mode=false
network-compression-threshold=-1
enforce-secure-profile=false
white-list=true
enforce-whitelist=true
force-gamemode=false
gamemode=survival
level-name=natural-world
level-type=minecraft:normal
level-seed=31415926
generate-structures=false
view-distance=2
simulation-distance=2
spawn-protection=0
pause-when-empty-seconds=-1
difficulty=peaceful
max-players=2
EOF
cd server
mkdir -p plugins/ShareControl
for phase in prepare restore; do
    policy=protect
    if [[ "$phase" == restore ]]; then policy=dismantle-without-rewards; fi
    cat > plugins/ShareControl/config.yml <<EOF
config-version: 1
defaults:
  marked-block-break: $policy
  creative-materials: [stone, diamond_ore]
worlds: {}
EOF
    cmp plugins/ShareControl.jar "$CANDIDATE"
    sha256sum plugins/ShareControl.jar
    log="../$phase.log"
    start_server . "$log" 210s 5s -Xmx1500m -Dterminal.jline=false -Dnatural.phase="$phase" </dev/null
    await_marker "$log" 'Done (' 115
    for name in PlanEight ObserverNine; do
        start_actor 31147 "$name" 145s "../actor-$name-$phase.log"
    done
    finish_phase "$log"
    check_server_log "$log"
    grep -q 'All RegionFile I/O tasks to complete' "$log"
    grep -F "NATURAL PASS $phase" "$log" || { tail -80 "$log"; exit 1; }
    grep 'NATURAL INPUT' "$log"
done
