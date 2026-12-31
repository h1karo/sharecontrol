#!/usr/bin/env bash
set -euo pipefail
: "${CANDIDATE:?absolute candidate JAR required}" "${ACTOR:?opaque actor required}" "${EULA:?accepted EULA file required}"
src="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
mkdir -p /work/beds
cd /work/beds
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
classpath="$CANDIDATE:/paper-dist/versions/26.3/paper-26.3.jar:$(find /paper-dist/libraries -name '*.jar' -printf '%p:')"
javac -proc:none -cp "$classpath" -d classes "$src/BedProbe.java"
printf 'name: BedProbe\nversion: 1.0\nmain: qualification.BedProbe\napi-version: "26.3"\ndepend: [ShareControl]\n' > classes/plugin.yml
mkdir server/plugins
jar cf server/plugins/probe.jar -C classes .
cp "$CANDIDATE" server/plugins/ShareControl.jar
mkdir server/plugins/ShareControl
(cd server/plugins/ShareControl && jar xf "$CANDIDATE" config.yml)
sed -i '/^    - smooth_stone$/a\    - white_bed' server/plugins/ShareControl/config.yml
printf '[{"name":"PlanEight","uuid":"d105274c-29f4-344a-9970-45ef2f328e26"}]\n' > server/whitelist.json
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
level-name=bed-qualification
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
cmp plugins/ShareControl.jar "$CANDIDATE"
sha256sum plugins/ShareControl.jar
timeout --kill-after=5s 160s java -Xmx1G -Dterminal.jline=false -jar paper.jar --nogui > ../server.log 2>&1 &
server_pid=$!
for ((i=0;i<115;i++)); do
    if grep -Fq 'Done (' ../server.log; then break; fi
    if ! kill -0 "$server_pid" 2>/dev/null; then tail -80 ../server.log; exit 1; fi
    sleep 1
done
grep -Fq 'Done (' ../server.log || { tail -80 ../server.log; exit 1; }
timeout --kill-after=5s 70s "$ACTOR" 31148 PlanEight < /dev/null > ../actor.log 2>&1 &
actor_pid=$!
wait "$server_pid" || { tail -80 ../server.log; exit 1; }
rc=0
wait "$actor_pid" || rc=$?
[[ "$rc" != 124 ]] || { cat ../actor.log; exit 1; }
grep -Fq 'BED PASS veto and ordinary cross-chunk placement' ../server.log || { tail -100 ../server.log; exit 1; }
check_server_log ../server.log
grep -Fq 'BED PASS native placement and bypass on both halves' ../server.log
grep -q 'Disabling ShareControl' ../server.log
grep -q 'All RegionFile I/O tasks to complete' ../server.log
grep -E 'Running Java|Paper version|BED (EVENT|FIXTURE|PASS)|ShareControl.*(Enabling|Disabling)' ../server.log
