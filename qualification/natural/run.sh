#!/usr/bin/env bash
set -euo pipefail
: "${CANDIDATE:?absolute candidate JAR required}" "${ACTOR:?opaque actor required}" "${EULA:?accepted EULA file required}"
src="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
mkdir -p /work/natural
cd /work/natural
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
javac -proc:none -cp "$classpath" -d classes "$src/NaturalProbe.java"
printf 'name: NaturalProbe\nversion: 1.0\nmain: qualification.NaturalProbe\napi-version: "26.3"\ndepend: [ShareControl]\n' > classes/plugin.yml
jar cf server/natural.jar -C classes .
mkdir server/plugins
mv server/natural.jar server/plugins/
cp "$CANDIDATE" server/plugins/ShareControl.jar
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
    timeout --kill-after=5s 210s java -Xmx1500m -Dterminal.jline=false -Dnatural.phase="$phase" \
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
        timeout --kill-after=5s 145s "$ACTOR" 31147 "$name" </dev/null > "../actor-$name-$phase.log" 2>&1 &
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
    grep -F "NATURAL PASS $phase" "$log" || { tail -80 "$log"; exit 1; }
    grep 'NATURAL INPUT' "$log"
done
