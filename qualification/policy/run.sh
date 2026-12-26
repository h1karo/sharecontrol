#!/usr/bin/env bash
set -euo pipefail
: "${CANDIDATE:?absolute candidate JAR required}" "${ACTOR:?opaque actor required}" "${EULA:?accepted EULA file required}"
src="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
mkdir -p /work/policy
cd /work/policy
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
javac -proc:none -cp "$classpath" -d classes "$src/PolicyProbe.java"
printf 'name: PolicyProbe\nversion: 1.0\nmain: qualification.PolicyProbe\napi-version: "26.3"\ndepend: [ShareControl]\n' > classes/plugin.yml
jar cf server/policy.jar -C classes .
mkdir server/plugins
mv server/policy.jar server/plugins/
cp "$CANDIDATE" server/plugins/ShareControl.jar
printf '[{"name":"PlanEight","uuid":"d105274c-29f4-344a-9970-45ef2f328e26"},{"name":"ObserverNine","uuid":"478d58a7-9b92-3480-b3f8-07834513fc06"}]\n' > server/whitelist.json
cat > server/server.properties <<'EOF'
server-ip=127.0.0.1
server-port=31140
online-mode=false
network-compression-threshold=-1
enforce-secure-profile=false
white-list=true
enforce-whitelist=true
force-gamemode=false
gamemode=survival
level-name=policy-world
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
mkfifo console
exec 3<> console
config=plugins/ShareControl/config.yml
save=policy-world/players/data/d105274c-29f4-344a-9970-45ef2f328e26.dat
for phase in seed invalid rejoin forced newcreative repaired; do
    case "$phase" in
      invalid)
        grep -qx '    - smooth_stone' "$config"
        sed -i '/^    - smooth_stone$/a\    - diamond_ore' "$config"
        cp "$config" ../valid.yml
        grep -qx '  marked-block-break: protect' "$config"
        sed -i 's/^  marked-block-break: protect$/  marked-block-break: [protect]/' "$config"
        cp "$config" ../invalid.yml
        ;;
      forced)
        sed 's/^config-version: 1$/config-version: 999/' ../valid.yml > "$config"
        cp "$config" ../unsupported.yml
        sed -i 's/^force-gamemode=.*/force-gamemode=true/' server.properties
        ;;
      newcreative)
        sed -i 's/^force-gamemode=.*/force-gamemode=false/; s/^gamemode=.*/gamemode=creative/; s/^level-name=.*/level-name=policy-fresh/' server.properties
        ;;
      repaired)
        sed -i 's/^force-gamemode=.*/force-gamemode=false/; s/^gamemode=.*/gamemode=survival/; s/^level-name=.*/level-name=policy-world/' server.properties
        cp ../valid.yml "$config"
        ;;
    esac
    cmp plugins/ShareControl.jar "$CANDIDATE"
    sha256sum plugins/ShareControl.jar
    if [[ "$phase" != seed ]]; then sha256sum --quiet -c ../builder.sha256; fi
    log="../$phase.log"
    timeout --kill-after=5s 160s java -Xmx1G -Dterminal.jline=false -Dterminal.ansi=false \
        -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=31149 -Dpolicy.phase="$phase" -jar paper.jar --nogui <&3 > "$log" 2>&1 &
    server_pid=$!
    for ((i=0;i<115;i++)); do
        if grep -Fq 'Done (' "$log"; then break; fi
        if ! kill -0 "$server_pid" 2>/dev/null; then tail -80 "$log"; exit 1; fi
        sleep 1
    done
    grep -Fq 'Done (' "$log" || { tail -80 "$log"; exit 1; }
    timeout --kill-after=5s 70s "$ACTOR" 31140 PlanEight < /dev/null > "../actor-builder-$phase.log" 2>&1 &
    builder_pid=$!
    timeout --kill-after=5s 70s "$ACTOR" 31140 ObserverNine < /dev/null > "../actor-observer-$phase.log" 2>&1 &
    observer_pid=$!
    if [[ "$phase" == repaired ]]; then
        for ((i=0;i<80;i++)); do
            if grep -Fq 'POLICY REJECTED' "$log"; then break; fi
            if ! kill -0 "$server_pid" 2>/dev/null; then tail -80 "$log"; exit 1; fi
            sleep 1
        done
        grep -Fq 'POLICY REJECTED' "$log" || { tail -80 "$log"; exit 1; }
        offset=$(wc -l < "$log")
        printf 'sc version\n' >&3
        for ((i=0;i<5;i++)); do
            if tail -n +"$((offset+1))" "$log" | grep -Fq 'Installed ShareControl version:'; then break; fi
            sleep 1
        done
        tail -n +"$((offset+1))" "$log" | grep -Fq 'Installed ShareControl version:' || { tail -80 "$log"; exit 1; }
        if tail -n +"$((offset+1))" "$log" | grep -Fq 'POLICY_VERSION_ES'; then exit 1; fi
        touch ../rejected.checked
        for ((i=0;i<40;i++)); do
            if grep -Fq 'POLICY REQUEST UPDATE' "$log"; then break; fi
            if ! kill -0 "$server_pid" 2>/dev/null; then tail -80 "$log"; exit 1; fi
            sleep 1
        done
        grep -Fq 'POLICY REQUEST UPDATE' "$log" || { tail -80 "$log"; exit 1; }
        offset=$(wc -l < "$log")
        printf 'sc update check\n' >&3
        for ((i=0;i<15;i++)); do
            if tail -n +"$((offset+1))" "$log" | grep -Fq 'ShareControl update check failed:'; then break; fi
            sleep 1
        done
        tail -n +"$((offset+1))" "$log" | grep -Fq 'ShareControl update check failed:' || { tail -80 "$log"; exit 1; }
        touch ../update.checked
        for ((i=0;i<80;i++)); do
            if grep -Fq 'POLICY RELOAD DONE' "$log"; then break; fi
            if ! kill -0 "$server_pid" 2>/dev/null; then tail -80 "$log"; exit 1; fi
            sleep 1
        done
        grep -Fq 'POLICY RELOAD DONE' "$log" || { tail -80 "$log"; exit 1; }
        printf 'sc version\n' >&3
        for ((i=0;i<4;i++)); do
            if grep -Fq 'POLICY_VERSION_ES' "$log"; then break; fi
            sleep 1
        done
        grep -Fq 'POLICY_VERSION_ES' "$log" || { tail -80 "$log"; exit 1; }
    fi
    wait "$server_pid" || { tail -100 "$log"; exit 1; }
    for pid in "$builder_pid" "$observer_pid"; do
        rc=0
        wait "$pid" || rc=$?
        [[ "$rc" != 124 ]] || { tail -60 "$log"; exit 1; }
    done
    grep -Fq "POLICY PASS $phase" "$log" || { tail -100 "$log"; exit 1; }
    check_server_log "$log"
    grep -q 'Disabling ShareControl' "$log"
    grep -q 'All RegionFile I/O tasks to complete' "$log"
    case "$phase" in
      seed) sha256sum "$save" > ../builder.sha256 ;;
      invalid|rejoin|forced|newcreative)
        if [[ "$phase" == forced || "$phase" == newcreative ]]; then
            grep -Fq '999' "$log"
            cmp "$config" ../unsupported.yml
        else
            grep -Fq 'marked-block-break' "$log"
            cmp "$config" ../invalid.yml
        fi
        if grep -Fq 'POLICY JOIN PlanEight' "$log"; then exit 1; fi
        sha256sum --quiet -c ../builder.sha256
        ;;
    esac
    grep -E 'Running Java|Paper version|POLICY (PASS|INPUT|JOIN|RELOAD)|ShareControl.*(Enabling|Disabling)' "$log"
done
exec 3>&-
