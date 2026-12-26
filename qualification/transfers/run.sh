#!/usr/bin/env bash
set -euo pipefail
: "${CANDIDATE:?absolute candidate JAR required}" "${ACTOR:?opaque actor required}" "${EULA:?accepted EULA file required}"
src="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
mkdir -p /work/transfers
cd /work/transfers
test -z "$(ls -A .)"
test -f "$CANDIDATE"
test -x "$ACTOR"
test -f "$EULA"
source "$src/../environment.sh"
sha256sum "$CANDIDATE"
mkdir classes server
cp -R /paper-dist/{paper.jar,libraries,cache,versions} server/
tr -d '\r' < "$EULA" > server/eula.txt
grep -qx 'eula=true' server/eula.txt
classpath="$CANDIDATE:$(find /paper-dist/libraries -name '*.jar' -printf '%p:')"
javac -proc:none -cp "$classpath" -d classes "$src/TransferProbe.java"
printf 'name: TransferProbe\nversion: 1.0\nmain: qualification.TransferProbe\napi-version: "26.3"\ndepend: [ShareControl]\n' > classes/plugin.yml
mkdir server/plugins
jar cf server/plugins/probe.jar -C classes .
cp "$CANDIDATE" server/plugins/ShareControl.jar
printf '[{"name":"PlanEight","uuid":"d105274c-29f4-344a-9970-45ef2f328e26"},{"name":"ObserverNine","uuid":"478d58a7-9b92-3480-b3f8-07834513fc06"}]\n' > server/whitelist.json
cat > server/server.properties <<'EOF'
server-ip=127.0.0.1
server-port=31146
online-mode=false
network-compression-threshold=-1
enforce-secure-profile=false
white-list=true
enforce-whitelist=true
force-gamemode=false
gamemode=survival
level-type=minecraft:flat
generator-settings={"layers":[{"height":1,"block":"minecraft:bedrock"},{"height":2,"block":"minecraft:dirt"},{"height":1,"block":"minecraft:grass_block"}],"biome":"minecraft:plains"}
generate-structures=false
view-distance=2
simulation-distance=2
spawn-protection=0
pause-when-empty-seconds=-1
difficulty=peaceful
EOF
cd server
for phase in machines nestedclose nestedcancel nested nestedfail; do
    sed -i '/^level-name=/d' server.properties
    printf 'level-name=transfer-%s\n' "$phase" >> server.properties
    cmp plugins/ShareControl.jar "$CANDIDATE"
    sha256sum plugins/ShareControl.jar
    log="../$phase.log"
    timeout --kill-after=5s 160s java -Xmx1G -Dterminal.jline=false -Dtransfer.phase="$phase" -jar paper.jar --nogui > "$log" 2>&1 &
    server_pid=$!
    for ((i=0;i<115;i++)); do
        if grep -Fq 'Done (' "$log"; then break; fi
        if ! kill -0 "$server_pid" 2>/dev/null; then tail -80 "$log"; exit 1; fi
        sleep 1
    done
    grep -Fq 'Done (' "$log" || { tail -80 "$log"; exit 1; }
    timeout --kill-after=5s 70s "$ACTOR" 31146 PlanEight < /dev/null > "../actor-$phase.log" 2>&1 &
    first=$!
    sleep 1
    timeout --kill-after=5s 70s "$ACTOR" 31146 ObserverNine < /dev/null > "../observer-$phase.log" 2>&1 &
    second=$!
    wait "$server_pid" || { tail -80 "$log"; exit 1; }
    for pid in "$first" "$second"; do
        rc=0
        wait "$pid" || rc=$?
        [[ "$rc" != 124 ]] || { tail -80 "$log"; exit 1; }
    done
    grep -Fq "TRANSFER PASS $phase" "$log" || { tail -100 "$log"; exit 1; }
    check_server_log "$log"
    grep -q 'Disabling ShareControl' "$log"
    grep -q 'All RegionFile I/O tasks to complete' "$log"
    grep -E 'Running Java|Paper version|TRANSFER PASS|ShareControl.*(Enabling|Disabling)' "$log"
done