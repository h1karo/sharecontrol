#!/usr/bin/env bash
set -euo pipefail
: "${CANDIDATE:?absolute candidate JAR required}" "${ACTOR:?opaque actor required}" "${EULA:?accepted EULA file required}"
src="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
mkdir -p /work/profiles
cd /work/profiles
test -f "$CANDIDATE"
test -x "$ACTOR"
test -f "$EULA"
test -z "$(ls -A .)"
source "$src/../environment.sh"
sha256sum "$CANDIDATE"
mkdir classes server
cp -R /paper-dist/{paper.jar,libraries,cache,versions} server/
tr -d '\r' < "$EULA" > server/eula.txt
grep -qx 'eula=true' server/eula.txt
classpath="$CANDIDATE:$(find /paper-dist/libraries -name '*.jar' -printf '%p:')"
javac -proc:none -cp "$classpath" -d classes "$src/ProfileProbe.java" "$src/CreditProbe.java"
mkdir server/plugins
printf 'name: ProfileProbe\nversion: 1.0\nmain: qualification.ProfileProbe\napi-version: "26.3"\ndepend: [ShareControl]\n' > classes/profile.yml
mkdir profile-jar
cp -R classes/qualification profile-jar/
cp classes/profile.yml profile-jar/plugin.yml
jar cf server/plugins/profile.jar -C profile-jar .
printf 'name: CreditProbe\nversion: 1.0\nmain: probe.CreditProbe\napi-version: "26.3"\ndepend: [ShareControl]\n' > classes/credit.yml
mkdir credit-jar
cp -R classes/probe credit-jar/
cp classes/credit.yml credit-jar/plugin.yml
cp "$CANDIDATE" server/plugins/ShareControl.jar
printf '[{"name":"PlanEight","uuid":"d105274c-29f4-344a-9970-45ef2f328e26"}]\n' > server/whitelist.json
cat > server/server.properties <<'EOF'
server-ip=127.0.0.1
server-port=31143
online-mode=false
network-compression-threshold=-1
enforce-secure-profile=false
white-list=true
enforce-whitelist=true
force-gamemode=false
gamemode=creative
level-name=profile14
level-type=minecraft:flat
generator-settings={"layers":[{"height":1,"block":"minecraft:bedrock"},{"height":2,"block":"minecraft:dirt"},{"height":1,"block":"minecraft:grass_block"}],"biome":"minecraft:plains"}
generate-structures=false
view-distance=2
simulation-distance=2
spawn-protection=0
pause-when-empty-seconds=-1
EOF
cd server
for phase in first source target dual spectator none rejoin worldonly cancelkick; do
    case "$phase" in
      dual|spectator|none|worldonly|cancelkick)
        sed -i "s/^level-name=.*/level-name=profile14-$phase/" server.properties
        mkdir -p plugins/ShareControl
        printf 'config-version: 1\ndefaults:\n  creative-admission: false\nworlds: {}\n' > plugins/ShareControl/config.yml
        if [[ "$phase" == cancelkick ]]; then
            sed -i 's/creative-admission: false/creative-admission: true/' plugins/ShareControl/config.yml
        fi
        ;;
    esac
    if [[ "$phase" == rejoin ]]; then sed -i 's/creative-admission: false/creative-admission: true/' plugins/ShareControl/config.yml; fi
    cmp plugins/ShareControl.jar "$CANDIDATE"
    sha256sum plugins/ShareControl.jar
    log="../$phase.log"
    timeout --kill-after=5s 160s java -Xmx1G -Dterminal.jline=false -Dprofile.phase="$phase" -jar paper.jar --nogui > "$log" 2>&1 &
    server_pid=$!
    for ((i=0;i<115;i++)); do
        if grep -Fq 'Done (' "$log"; then break; fi
        if ! kill -0 "$server_pid" 2>/dev/null; then tail -80 "$log"; exit 1; fi
        sleep 1
    done
    grep -Fq 'Done (' "$log" || { tail -80 "$log"; exit 1; }
    timeout --kill-after=5s 70s "$ACTOR" 31143 PlanEight < /dev/null > "../actor-$phase.log" 2>&1 &
    actor_pid=$!
    wait "$server_pid" || { tail -80 "$log"; exit 1; }
    rc=0
    wait "$actor_pid" || rc=$?
    [[ "$rc" != 124 ]] || { cat "../actor-$phase.log"; exit 1; }
    grep -Fq "PROFILE PASS $phase" "$log" || { tail -100 "$log"; exit 1; }
    check_server_log "$log"
    grep -q 'Disabling ShareControl' "$log"
    grep -q 'All RegionFile I/O tasks to complete' "$log"
    grep -E 'Running Java|Paper version|PROFILE (PASS|INPUT)|ShareControl.*(Enabling|Disabling)' "$log"
done
# Separate server state for the rollback persistence fixture.
mv plugins/profile.jar ../profile-disabled.jar
jar cf plugins/credit.jar -C ../credit-jar .
# Use a new primary world for the credit probe.
sed -i 's/^level-name=.*/level-name=profile-refunds/' server.properties
for stage in hold credit reload; do
    cmp plugins/ShareControl.jar "$CANDIDATE"
    timeout --kill-after=5s 160s java -Xmx1G -Dterminal.jline=false -Dprobe.stage="$stage" -jar paper.jar --nogui > "../credit-$stage.log" 2>&1 || { tail -80 "../credit-$stage.log"; exit 1; }
    grep -Fq "PROBE PASS $stage" "../credit-$stage.log" || { tail -100 "../credit-$stage.log"; exit 1; }
    check_server_log "../credit-$stage.log"
    grep -q 'Disabling ShareControl' "../credit-$stage.log"
    grep -q 'All RegionFile I/O tasks to complete' "../credit-$stage.log"
    grep -E 'Running Java|Paper version|PROBE (PASS|OK)|ShareControl.*(Enabling|Disabling)' "../credit-$stage.log"
done
