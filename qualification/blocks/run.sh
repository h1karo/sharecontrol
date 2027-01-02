#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

fail() { printf 'BLOCK RUN FAIL %s\n' "$*" >&2; exit 1; }
source "$(dirname "$0")/../environment.sh"
require_actor
readonly paper_sha=$PAPER_SHA256
version=$(timeout --signal=KILL 10s java --version 2>&1)
script_dir=$(cd -- "$(dirname -- "$0")" && pwd)
root="/work/blocks/run-$(date +%s%N)-$$"
[[ ! -e "$root" && ! -L "$root" ]] || fail "run directory already exists"
mkdir -p -- /work/blocks
mkdir -- "$root" "$root/server" "$root/classes" "$root/logs"
server="$root/server"
prepare_server "$server" full
mkdir -- "$server/plugins/ShareControl"
cat >"$server/server.properties" <<'EOF'
server-ip=127.0.0.1
server-port=31141
online-mode=false
white-list=true
enable-rcon=false
enable-query=false
network-compression-threshold=-1
enforce-secure-profile=false
pause-when-empty-seconds=-1
spawn-protection=0
view-distance=3
simulation-distance=3
level-type=minecraft:flat
generator-settings={"layers":[{"height":1,"block":"minecraft:bedrock"},{"height":2,"block":"minecraft:dirt"},{"height":1,"block":"minecraft:grass_block"}],"biome":"minecraft:plains"}
level-name=world
EOF
offline_uuid() {
    local name="$1" digest variant
    digest=$(printf 'OfflinePlayer:%s' "$name" | md5sum | awk '{print $1}')
    printf -v variant '%x' "$(( (16#${digest:16:1} & 3) | 8 ))"
    printf '%s-%s-3%s-%s%s-%s' "${digest:0:8}" "${digest:8:4}" "${digest:13:3}" \
        "$variant" "${digest:17:3}" "${digest:20:12}"
}
printf '[{"uuid":"%s","name":"PlanEight"},{"uuid":"%s","name":"ObserverNine"}]\n' \
    "$(offline_uuid PlanEight)" "$(offline_uuid ObserverNine)" >"$server/whitelist.json"
classpath=$(paper_libraries "$server")
javac -proc:none -classpath "$CANDIDATE:$classpath" -d "$root/classes" "$script_dir/../BlockMarkFixture.java" \
    "$script_dir/QualificationBlocks.java" "$script_dir/BlockFixture.java" \
    "$script_dir/MiningScenario.java" "$script_dir/PistonScenario.java" \
    "$script_dir/ExplosionScenario.java" "$script_dir/BlockMeasurements.java" \
    "$script_dir/../BatchFaults.java" "$script_dir/BatchStorageProbe.java" \
    "$script_dir/BlockEnablement.java" "$script_dir/RootCommandProbe.java" \
    "$script_dir/InspectProbe.java" "$script_dir/BlockStorageProbe.java"
jar --create --file "$server/plugins/QualificationBlocks.jar" \
    -C "$root/classes" . -C "$script_dir" plugin.yml
printf 'Candidate SHA-256 %s\nPaper SHA-256 %s\n%s\n' "$candidate_sha" "$paper_sha" "$version" \
    >"$root/logs/environment.txt"

workspace_label="Block qualification workspace $root"

config() {
    local policy="$1"
    cat >"$server/plugins/ShareControl/config.yml" <<EOF
config-version: 1
locale:
  mode: force
  default: en
  console: en
updates:
  background-checks: false
  interval-minutes: 360
  notify-on-join: false
defaults:
  marked-block-break: $policy
  creative-materials: [stone, glass, oak_planks, diamond_ore]
worlds: {}
EOF
}

stage() {
    local phase="$1" log="$root/logs/$1.log" status=0
    printf '%s\n' "$phase" >"$server/phase"
    verify "$CANDIDATE" "$candidate_sha"
    if [[ "$phase" != baseline ]]; then
        verify "$server/plugins/ShareControl.jar" "$candidate_sha"
    fi
    start_server "$server" "$log" 420s 10s -XX:ActiveProcessorCount=2 -Xmx1G -Dterminal.jline=false </dev/null
    await_marker "$log" 'Done (' 180
    start_actor 31141 PlanEight 330s "$root/logs/$phase-actor-one.log"
    start_actor 31141 ObserverNine 330s "$root/logs/$phase-actor-two.log"
    wait_server || status=$?
    stop_actors
    (( status == 0 )) || fail "$phase exited with $status, see $log"
    ! grep -Fq 'BLOCK QUALIFICATION FAIL' "$log" || fail "$phase assertion failed, see $log"
    grep -Fq "BLOCK COMPLETE $phase" "$log" || fail "$phase completion marker missing, see $log"
    check_server_log "$log"
    grep -F 'BLOCK METRIC ' "$log" || true
    printf 'BLOCK STAGE PASS %s\n' "$phase"
}

config protect
stage protect
config dismantle-without-rewards
stage dismantle

# Copy the stopped, disposable world and plugin data for both benchmark runs.
mkdir -- "$root/snapshot"
for world in world world_nether world_the_end; do
    if [[ -d "$server/$world" ]]; then cp -a -- "$server/$world" "$root/snapshot/$world"; fi
done
cp -a -- "$server/plugins/ShareControl" "$root/snapshot/ShareControl"
mv -- "$server/plugins/ShareControl.jar" "$root/ShareControl.jar"
stage baseline
for world in world world_nether world_the_end; do
    if [[ -d "$root/snapshot/$world" ]]; then
        mv -- "$server/$world" "$root/baseline-$world"
        cp -a -- "$root/snapshot/$world" "$server/$world"
    fi
done
mv -- "$server/plugins/ShareControl" "$root/baseline-plugin-data"
cp -a -- "$root/snapshot/ShareControl" "$server/plugins/ShareControl"
mv -- "$root/ShareControl.jar" "$server/plugins/ShareControl.jar"
stage performance
verify "$CANDIDATE" "$candidate_sha"
printf 'BLOCK QUALIFICATION PASS SHA-256 %s\n' "$candidate_sha"
