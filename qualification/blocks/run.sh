#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

fail() { printf 'BLOCK RUN FAIL %s\n' "$*" >&2; exit 1; }
verify() {
    local file="$1" digest="$2" actual
    [[ -f "$file" && ! -L "$file" ]] || fail "missing regular file $file"
    actual=$(sha256sum -- "$file" | awk '{print $1}')
    [[ "$actual" == "$digest" ]] || fail "SHA-256 mismatch for $file"
}

: "${CANDIDATE:?absolute candidate JAR required}"
: "${ACTOR:?approved local test actor executable required}"
: "${EULA:?accepted test EULA file required}"
[[ "$CANDIDATE" == /* && -x "$ACTOR" ]] || fail "invalid candidate or actor"
[[ -f "$EULA" ]] && grep -Fxq 'eula=true' < <(tr -d '\r' <"$EULA") || fail "accepted test EULA missing"
source "$(dirname "$0")/../environment.sh"
readonly paper_sha=$PAPER_SHA256
readonly candidate_sha=$(sha256sum -- "$CANDIDATE" | awk '{print $1}')
verify /paper-dist/paper.jar "$paper_sha"
version=$(timeout 10s java --version 2>&1)
script_dir=$(cd -- "$(dirname -- "$0")" && pwd)
root="/work/blocks/run-$(date +%s%N)-$$"
[[ ! -e "$root" && ! -L "$root" ]] || fail "run directory already exists"
mkdir -p -- /work/blocks
mkdir -- "$root" "$root/server" "$root/classes" "$root/logs"
server="$root/server"
cp -R --no-preserve=ownership /paper-dist/. "$server/"
chmod -R u+rwX "$server"
verify "$server/paper.jar" "$paper_sha"
for path in plugins world server.properties eula.txt; do
    [[ ! -e "$server/$path" ]] || fail "unexpected state in distribution: $path"
done
mkdir -- "$server/plugins" "$server/plugins/ShareControl"
cp -- "$CANDIDATE" "$server/plugins/ShareControl.jar"
verify "$server/plugins/ShareControl.jar" "$candidate_sha"
tr -d '\r' <"$EULA" >"$server/eula.txt"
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
shopt -s globstar nullglob
classpath=
for lib in "$server"/libraries/**/*.jar; do
    [[ -f "$lib" ]] || continue
    classpath="${classpath:+$classpath:}$lib"
done
[[ -n "$classpath" ]] || fail "Paper libraries missing"
javac -proc:none -classpath "$CANDIDATE:$classpath" -d "$root/classes" \
    "$script_dir/QualificationBlocks.java" "$script_dir/InspectProbe.java" "$script_dir/BlockStorageProbe.java"
jar --create --file "$server/plugins/QualificationBlocks.jar" \
    -C "$root/classes" . -C "$script_dir" plugin.yml
printf 'Candidate SHA-256 %s\nPaper SHA-256 %s\n%s\n' "$candidate_sha" "$paper_sha" "$version" \
    >"$root/logs/environment.txt"

server_pid=
actor_one=
actor_two=
stop_owned() {
    local pid="$1"
    if [[ -n "$pid" ]]; then
        kill "$pid" 2>/dev/null || true
        wait "$pid" 2>/dev/null || true
    fi
}
cleanup() {
    local status=$?
    trap - EXIT INT TERM
    stop_owned "$actor_one"
    stop_owned "$actor_two"
    stop_owned "$server_pid"
    printf 'Block qualification workspace %s\n' "$root"
    exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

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
    local phase="$1" log="$root/logs/$1.log" ready=0 status=0
    printf '%s\n' "$phase" >"$server/phase"
    verify "$CANDIDATE" "$candidate_sha"
    if [[ "$phase" != baseline ]]; then
        verify "$server/plugins/ShareControl.jar" "$candidate_sha"
    fi
    (
        cd "$server"
        exec timeout --signal=TERM --kill-after=10s 420s java -XX:ActiveProcessorCount=2 -Xmx1G \
            -Dterminal.jline=false -jar paper.jar --nogui
    ) </dev/null >"$log" 2>&1 &
    server_pid=$!
    for ((attempt=0;attempt<180;attempt++)); do
        if grep -Fq 'Done (' "$log"; then ready=1; break; fi
        if ! kill -0 "$server_pid" 2>/dev/null; then break; fi
        sleep 1
    done
    (( ready == 1 )) || fail "$phase did not start, see $log"
    timeout --signal=TERM --kill-after=5s 330s "$ACTOR" 31141 PlanEight \
        </dev/null >"$root/logs/$phase-actor-one.log" 2>&1 &
    actor_one=$!
    timeout --signal=TERM --kill-after=5s 330s "$ACTOR" 31141 ObserverNine \
        </dev/null >"$root/logs/$phase-actor-two.log" 2>&1 &
    actor_two=$!
    wait "$server_pid" || status=$?
    server_pid=
    stop_owned "$actor_one"; actor_one=
    stop_owned "$actor_two"; actor_two=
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
