#!/usr/bin/env bash
set -euo pipefail
phases=(menus direct pickup machines nestedclose nestedcancel nested nestedfail death keepdeath keepcancel keepnested keepnestedfail)
if (( $# > 1 )); then
    echo "Usage: $0 [phase]" >&2
    exit 2
fi
if (( $# == 1 )); then
    selected=()
    for phase in "${phases[@]}"; do
        if [[ "$phase" == "$1" ]]; then selected+=("$phase"); fi
    done
    if (( ${#selected[@]} != 1 )); then
        printf 'Unknown transfer phase: %s\n' "$1" >&2
        exit 2
    fi
    phases=("${selected[@]}")
fi

src="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
mkdir -p /work/transfers
cd /work/transfers
test -z "$(ls -A .)"
source "$src/../environment.sh"
require_actor
sha256sum "$CANDIDATE"
mkdir classes server
prepare_server server
classpath="$CANDIDATE:/paper-dist/versions/26.3/paper-26.3.jar:$(paper_libraries /paper-dist)"
javac -proc:none -cp "$classpath" -d classes "$src/TransferProbe.java" \
    "$src/TransferScenario.java" "$src/MachineProduction.java" "$src/DirectItemUse.java" "$src/PendingPickup.java" \
    "$src/MenuLifecycle.java" "$src/MenuAuthorization.java"
printf 'name: TransferProbe\nversion: 1.0\nmain: qualification.TransferProbe\napi-version: "26.3"\ndepend: [ShareControl]\n' > classes/plugin.yml
jar cf server/plugins/probe.jar -C classes .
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
for phase in "${phases[@]}"; do
    sed -i '/^level-name=/d' server.properties
    printf 'level-name=transfer-%s\n' "$phase" >> server.properties
    cmp plugins/ShareControl.jar "$CANDIDATE"
    sha256sum plugins/ShareControl.jar
    log="../$phase.log"
    start_server . "$log" 160s 5s -Xmx1G -Dterminal.jline=false -Dtransfer.phase="$phase" </dev/null
    await_marker "$log" 'Done (' 115
    start_actor 31146 PlanEight 70s "../actor-$phase.log"
    sleep 1
    start_actor 31146 ObserverNine 70s "../observer-$phase.log"
    finish_phase "$log"
    grep -Fq "TRANSFER PASS $phase" "$log" || { tail -100 "$log"; exit 1; }
    check_server_log "$log"
    if [[ "$phase" == keepnestedfail ]]; then
        [[ $(grep -Fc "Cannot preserve temporary profile items" "$log") == 1 ]]
        [[ $(grep -Fc "A temporary input changed during retention" "$log") == 1 ]]
    fi
    grep -q 'Disabling ShareControl' "$log"
    grep -q 'All RegionFile I/O tasks to complete' "$log"
    grep -E 'Running Java|Paper version|TRANSFER PASS|ShareControl.*(Enabling|Disabling)' "$log"
done