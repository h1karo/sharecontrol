#!/usr/bin/env bash
set -euo pipefail
src="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
mkdir -p /work/pairs
cd /work/pairs
test -z "$(ls -A .)"
source "$src/../environment.sh"
require_actor
mkdir classes server
prepare_server server
classpath="$CANDIDATE:$(paper_libraries /paper-dist)"
javac -proc:none -cp "$classpath" -d classes "$src/PairsProbe.java"
printf 'name: PairsProbe\nversion: 1.0\nmain: qualification.PairsProbe\napi-version: "26.3"\ndepend: [ShareControl]\n' > classes/plugin.yml
jar cf server/pairs.jar -C classes .
mv server/pairs.jar server/plugins/
printf '[{"name":"PlanEight","uuid":"d105274c-29f4-344a-9970-45ef2f328e26"},{"name":"ObserverNine","uuid":"478d58a7-9b92-3480-b3f8-07834513fc06"}]\n' > server/whitelist.json
cat > server/server.properties <<'EOF'
server-ip=127.0.0.1
server-port=31148
online-mode=false
network-compression-threshold=-1
enforce-secure-profile=false
white-list=true
enforce-whitelist=true
force-gamemode=false
gamemode=survival
level-name=pairs-world
level-type=minecraft:flat
generator-settings={"layers":[{"height":1,"block":"minecraft:bedrock"},{"height":2,"block":"minecraft:dirt"},{"height":1,"block":"minecraft:grass_block"}],"biome":"minecraft:plains"}
generate-structures=false
view-distance=2
simulation-distance=2
spawn-protection=0
pause-when-empty-seconds=-1
difficulty=peaceful
max-players=2
EOF
cd server
for phase in prepare restore; do
    cmp plugins/ShareControl.jar "$CANDIDATE"
    sha256sum plugins/ShareControl.jar
    log="../$phase.log"
    start_server . "$log" 160s 5s -Xmx1G -Dterminal.jline=false -Dpairs.phase="$phase" </dev/null
    await_marker "$log" 'Done (' 115
    for name in PlanEight ObserverNine; do
        start_actor 31148 "$name" 70s "../actor-$name-$phase.log"
    done
    finish_phase "$log"
    check_server_log "$log"
    grep -q 'All RegionFile I/O tasks to complete' "$log"
    grep -F "PAIRS PASS $phase" "$log" || { tail -80 "$log"; exit 1; }
    grep 'PAIRS INPUT' "$log"
done
