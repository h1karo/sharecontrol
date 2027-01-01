#!/usr/bin/env bash
set -euo pipefail
src="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
mkdir -p /work/beds
cd /work/beds
test -z "$(ls -A .)"
source "$src/../environment.sh"
require_actor
sha256sum "$CANDIDATE"
mkdir classes server
prepare_server server
classpath="$CANDIDATE:/paper-dist/versions/26.3/paper-26.3.jar:$(paper_libraries /paper-dist)"
javac -proc:none -cp "$classpath" -d classes "$src/../BlockMarkFixture.java" "$src/BedProbe.java" \
    "$src/../BatchFaults.java" "$src/BedBatchRecovery.java" "$src/BedCleanupCallbacks.java" \
    "$src/BedFixture.java" "$src/SyntheticPlacement.java" "$src/NativeBedUse.java" \
    "$src/BedPlacementVeto.java" \
    "$src/NativePlacement.java" "$src/BedBreaks.java" "$src/PeriodicSettlement.java" "$src/OfflineSettlement.java"
printf 'name: BedProbe\nversion: 1.0\nmain: qualification.BedProbe\napi-version: "26.3"\ndepend: [ShareControl]\n' > classes/plugin.yml
jar cf server/plugins/probe.jar -C classes .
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
run_phase() {
    local phase=$1 log="../$1.log" actor_log=$2
    cmp plugins/ShareControl.jar "$CANDIDATE"
    sha256sum plugins/ShareControl.jar
    start_server . "$log" 160s 5s -Xmx1G -Dterminal.jline=false -Dbed.phase="$phase" -Dbed.rollback="${rollback:-}" </dev/null
    await_marker "$log" 'Done (' 115
    start_actor 31148 PlanEight 70s "$actor_log"
    finish_phase "$log"
    check_server_log "$log"
    grep -q 'Disabling ShareControl' "$log"
    grep -q 'All RegionFile I/O tasks to complete' "$log"
    grep -E 'Running Java|Paper version|BED (EVENT|FIXTURE|OFFLINE|PASS)|ShareControl.*(Enabling|Disabling)' "$log"
}

run_phase server ../actor.log
grep -Fq 'BED PASS native placement veto balances' ../server.log
grep -Fq 'BED PASS veto and ordinary cross-chunk placement' ../server.log || { tail -100 ../server.log; exit 1; }
grep -Fq 'BED PASS native placement and bypass on both halves' ../server.log
rollback=$(awk '/BED PASS offline rollback / {print $NF}' ../server.log)
[[ "$rollback" =~ ^sharecontrol:bed_refund_debit_[a-f0-9-]{36}$ ]]

run_phase credit ../actor-credit.log
grep -Fq "BED PASS saved partial cleanup retires after record repair" ../credit.log
grep -Fq "BED PASS restart one credit $rollback" ../credit.log
placed=$(awk '/BED PASS offline commit / {print $NF}' ../credit.log)
[[ "$placed" =~ ^sharecontrol:bed_refund_debit_[a-f0-9-]{36}$ && "$placed" != "$rollback" ]]

run_phase placed ../actor-placed.log
grep -Fq "BED PASS restart no credit $placed" ../placed.log
grep -Fq "BED PASS retained original named credit $rollback" ../placed.log
grep -Fq "BED PASS native interrupted credit persisted=false " ../placed.log
grep -Fq "BED PASS native interrupted credit persisted=true " ../placed.log

grep -Fq "BED PASS periodic credit before journal retirement" ../placed.log
