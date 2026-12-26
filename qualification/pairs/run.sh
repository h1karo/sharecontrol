#!/usr/bin/env bash
set -euo pipefail
: "${CANDIDATE:?absolute candidate JAR required}" "${ACTOR:?opaque actor required}" "${EULA:?accepted EULA file required}"
src="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
mkdir -p /work/pairs
cd /work/pairs
test -f "$CANDIDATE"
test -x "$ACTOR"
test -f "$EULA"
test -z "$(ls -A .)"
source "$src/../environment.sh"
mkdir classes server
cp -R /paper-dist/{paper.jar,libraries,cache,versions} server/
tr -d '\r' < "$EULA" > server/eula.txt
grep -qx 'eula=true' server/eula.txt
classpath="$CANDIDATE:$(find /paper-dist/libraries -name '*.jar' -printf '%p:')"
javac -proc:none -cp "$classpath" -d classes "$src/PairsProbe.java"
printf 'name: PairsProbe\nversion: 1.0\nmain: qualification.PairsProbe\napi-version: "26.3"\ndepend: [ShareControl]\n' > classes/plugin.yml
jar cf server/pairs.jar -C classes .
mkdir server/plugins
mv server/pairs.jar server/plugins/
cp "$CANDIDATE" server/plugins/ShareControl.jar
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
    timeout --kill-after=5s 160s java -Xmx1G -Dterminal.jline=false -Dpairs.phase="$phase" \
        -jar paper.jar --nogui </dev/null > "$log" 2>&1 &
    server_pid=$!
    for ((i=0;i<115;i++)); do
        if grep -Fq 'Done (' "$log"; then break; fi
        if ! kill -0 "$server_pid" 2>/dev/null; then tail -80 "$log"; exit 1; fi
        sleep 1
    done
    grep -Fq 'Done (' "$log"
    pids=()
    for name in PlanEight ObserverNine; do
        timeout --kill-after=5s 70s "$ACTOR" 31148 "$name" </dev/null > "../actor-$name-$phase.log" 2>&1 &
        pids+=("$!")
    done
    wait "$server_pid" || { tail -80 "$log"; exit 1; }
    for pid in "${pids[@]}"; do
        rc=0
        wait "$pid" || rc=$?
        [[ "$rc" != 124 ]] || exit 1
    done
    check_server_log "$log"
    grep -q 'All RegionFile I/O tasks to complete' "$log"
    grep -F "PAIRS PASS $phase" "$log" || { tail -80 "$log"; exit 1; }
    grep 'PAIRS INPUT' "$log"
done
