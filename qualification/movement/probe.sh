#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

fail() { printf 'MOVEMENT FAIL %s\n' "$*" >&2; exit 1; }
source "$(dirname "$0")/../environment.sh"
require_actor
script_dir=$(cd -- "$(dirname -- "$0")" && pwd)
expected=$candidate_sha
mkdir -p -- /work/movement
root="/work/movement/run-$(date +%s%N)-$$"
[[ ! -e "$root" && ! -L "$root" ]] || fail "probe directory already exists"
mkdir -- "$root" "$root/server" "$root/classes" "$root/logs"
server="$root/server"
prepare_server "$server" full
mkdir -- "$server/plugins/ShareControl"
printf 'ShareControl disposable movement probe\n' >"$server/.disposable-movement-probe"
cat >"$server/server.properties" <<'EOF'
server-ip=127.0.0.1
server-port=31147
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
level-seed=160273
generate-structures=false
generator-settings={"layers":[{"height":1,"block":"minecraft:bedrock"},{"height":2,"block":"minecraft:dirt"},{"height":1,"block":"minecraft:grass_block"}],"biome":"minecraft:plains"}
level-name=world
EOF
digest=$(printf 'OfflinePlayer:PlanEight' | md5sum | awk '{print $1}')
printf -v variant '%x' "$(( (16#${digest:16:1} & 3) | 8 ))"
uuid=$(printf '%s-%s-3%s-%s%s-%s' "${digest:0:8}" "${digest:8:4}" "${digest:13:3}" \
    "$variant" "${digest:17:3}" "${digest:20:12}")
printf '[{"uuid":"%s","name":"PlanEight"}]\n' "$uuid" >"$server/whitelist.json"
classpath=$(paper_libraries "$server")
javac -proc:none -classpath "$CANDIDATE:$classpath" -d "$root/classes" "$script_dir/../BlockMarkFixture.java" "$script_dir/Probe.java" \
    "$script_dir/../BatchFaults.java" "$script_dir/PartialTransfer.java" "$script_dir/JournalRetirement.java" "$script_dir/JournalCallbacks.java" \
    "$script_dir/MovementFixture.java" "$script_dir/EffectBoundaries.java" "$script_dir/PistonScenarios.java" \
    "$script_dir/MovementRecovery.java" "$script_dir/BlastScenarios.java" "$script_dir/TntRewards.java" "$script_dir/BedExplosion.java"
jar --create --file "$server/plugins/MovementProbe.jar" -C "$root/classes" . -C "$script_dir" plugin.yml
printf 'Candidate SHA-256 %s\nPaper SHA-256 %s\nJava %s\n' "$expected" "$PAPER_SHA256" "$JAVA_RUNTIME" \
    >"$root/logs/environment.txt"

workspace_label="Movement workspace $root"

stage() {
    local phase="$1" log="$root/logs/$1.log" status=0
    [[ ! -e "$log" ]] || fail "stage log already exists"
    printf '%s\n' "$phase" >"$server/phase"
    verify "$CANDIDATE" "$expected"
    verify "$server/plugins/ShareControl.jar" "$expected"
    start_server "$server" "$log" 420s 10s -XX:ActiveProcessorCount=2 -Xmx1G -Dterminal.jline=false </dev/null
    await_marker "$log" 'Done (' 180
    check_server_log "$log"
    if [[ "$phase" != crash ]]; then
        start_actor 31147 PlanEight 330s "$root/logs/$phase-actor.log"
    fi
    wait_server || status=$?
    stop_actors
    if [[ "$phase" == crash ]]; then
        (( status == 73 )) || fail "expected isolated probe halt, got $status"
        ! grep -Fq 'Stopping server' "$log" || fail "unexpected clean shutdown"
    else
        (( status == 0 )) || fail "$phase exited with $status, see $log"
        grep -Fq 'Stopping server' "$log" || fail "$phase did not stop cleanly"
    fi
    ! grep -Fq 'PROBE FAIL' "$log" || fail "$phase assertion failed, see $log"
    grep -Fq "PROBE COMPLETE $phase" "$log" || fail "$phase completion marker missing, see $log"
    check_server_log "$log"
    printf 'MOVEMENT STAGE PASS %s\n' "$phase"
}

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
  creative-materials: [stone, glass, cobblestone, oak_planks, white_bed]
worlds: {}
EOF
}
config protect
stage first
[[ -d "$server/world" && ! -L "$server/world" ]] || fail "first stage did not save its world"
cp -a -- "$server/world" "$root/backup"
stage crash
config dismantle-without-rewards
stage restart
verify "$CANDIDATE" "$expected"
printf 'MOVEMENT QUALIFICATION PASS SHA-256 %s\n' "$expected"
