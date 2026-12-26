#!/usr/bin/env bash
set -Eeuo pipefail
umask 077

fail() { printf 'MOVEMENT FAIL %s\n' "$*" >&2; exit 1; }
: "${CANDIDATE:?absolute candidate JAR required}"
: "${ACTOR:?approved local test actor executable required}"
: "${EULA:?accepted test EULA file required}"
[[ "$CANDIDATE" == /* && -f "$CANDIDATE" && ! -L "$CANDIDATE" && -x "$ACTOR" ]] || fail "invalid inputs"
[[ -f "$EULA" ]] && grep -Fxq 'eula=true' < <(tr -d '\r' <"$EULA") || fail "accepted test EULA missing"
source "$(dirname "$0")/../environment.sh"

script_dir=$(cd -- "$(dirname -- "$0")" && pwd)
expected=$(sha256sum -- "$CANDIDATE" | awk '{print $1}')
verify() {
    local file="$1" digest="$2" actual
    [[ -f "$file" && ! -L "$file" ]] || fail "missing regular file $file"
    actual=$(sha256sum -- "$file" | awk '{print $1}')
    [[ "$actual" == "$digest" ]] || fail "digest mismatch for $file"
}
mkdir -p -- /work/movement
root="/work/movement/run-$(date +%s%N)-$$"
[[ ! -e "$root" && ! -L "$root" ]] || fail "probe directory already exists"
mkdir -- "$root" "$root/server" "$root/classes" "$root/logs"
server="$root/server"
cp -R --no-preserve=ownership /paper-dist/. "$server/"
chmod -R u+rwX "$server"
verify "$server/paper.jar" "$PAPER_SHA256"
for path in plugins world server.properties eula.txt whitelist.json .disposable-movement-probe; do
    [[ ! -e "$server/$path" && ! -L "$server/$path" ]] || fail "unexpected runtime state: $path"
done
mkdir -- "$server/plugins" "$server/plugins/ShareControl"
cp -- "$CANDIDATE" "$server/plugins/ShareControl.jar"
verify "$server/plugins/ShareControl.jar" "$expected"
tr -d '\r' <"$EULA" >"$server/eula.txt"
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
generator-settings={"layers":[{"height":1,"block":"minecraft:bedrock"},{"height":2,"block":"minecraft:dirt"},{"height":1,"block":"minecraft:grass_block"}],"biome":"minecraft:plains"}
level-name=world
EOF
digest=$(printf 'OfflinePlayer:PlanEight' | md5sum | awk '{print $1}')
printf -v variant '%x' "$(( (16#${digest:16:1} & 3) | 8 ))"
uuid=$(printf '%s-%s-3%s-%s%s-%s' "${digest:0:8}" "${digest:8:4}" "${digest:13:3}" \
    "$variant" "${digest:17:3}" "${digest:20:12}")
printf '[{"uuid":"%s","name":"PlanEight"}]\n' "$uuid" >"$server/whitelist.json"
shopt -s globstar nullglob
classpath=
for lib in "$server"/libraries/**/*.jar; do
    [[ -f "$lib" ]] || continue
    classpath="${classpath:+$classpath:}$lib"
done
[[ -n "$classpath" ]] || fail "missing Paper libraries"
javac -classpath "$classpath" -d "$root/classes" "$script_dir/Probe.java"
jar --create --file "$server/plugins/MovementProbe.jar" -C "$root/classes" Probe.class -C "$script_dir" plugin.yml
printf 'Candidate SHA-256 %s\nPaper SHA-256 %s\nJava %s\n' "$expected" "$PAPER_SHA256" "$JAVA_RUNTIME" \
    >"$root/logs/environment.txt"

server_pid=
actor_pid=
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
    stop_owned "$actor_pid"
    stop_owned "$server_pid"
    printf 'Movement workspace %s\n' "$root"
    exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

stage() {
    local phase="$1" log="$root/logs/$1.log" ready=0 status=0
    [[ ! -e "$log" ]] || fail "stage log already exists"
    printf '%s\n' "$phase" >"$server/phase"
    verify "$CANDIDATE" "$expected"
    verify "$server/plugins/ShareControl.jar" "$expected"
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
    (( ready == 1 )) || fail "$phase failed to start, see $log"
    check_server_log "$log"
    if [[ "$phase" != crash ]]; then
        timeout --signal=TERM --kill-after=5s 330s "$ACTOR" 31147 PlanEight \
            </dev/null >"$root/logs/$phase-actor.log" 2>&1 &
        actor_pid=$!
    fi
    wait "$server_pid" || status=$?
    server_pid=
    stop_owned "$actor_pid"; actor_pid=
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
