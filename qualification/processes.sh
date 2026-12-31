# One disposable server per phase. GNU timeout owns each command's process group.
server_pid=
actor_pids=()
workspace_label=

stop_child() {
    kill -TERM "$1" 2>/dev/null || true
    wait "$1" 2>/dev/null || true
}

stop_actors() {
    local pid
    while (( ${#actor_pids[@]} )); do
        pid=${actor_pids[0]}
        stop_child "$pid"
        actor_pids=("${actor_pids[@]:1}")
    done
}

cleanup_suite() {
    local status=$?
    trap - EXIT
    trap '' INT TERM
    stop_actors
    if [[ -n "$server_pid" ]]; then
        stop_child "$server_pid"
    fi
    if [[ -n "$workspace_label" ]]; then
        printf '%s\n' "$workspace_label"
    fi
    exit "$status"
}
trap cleanup_suite EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

start_server() {
    local directory=$1 log_file=$2 limit=$3 grace=$4
    shift 4
    [[ -z "$server_pid" && ${#actor_pids[@]} == 0 ]] || return 1
    (
        cd -- "$directory" || exit 1
        exec timeout --kill-after="$grace" "$limit" java "$@" -jar paper.jar --nogui
    ) <&9 >"$log_file" 2>&1 &
    server_pid=$!
} 9<&0

await_marker() {
    local log_file=$1 marker=$2 seconds=$3 attempt
    for ((attempt=0;attempt<seconds;attempt++)); do
        if grep -Fq "$marker" "$log_file"; then
            return 0
        fi
        if ! kill -0 "$server_pid" 2>/dev/null; then
            break
        fi
        sleep 1
    done
    grep -Fq "$marker" "$log_file" && return 0
    printf 'Missing %s in %s\n' "$marker" "$log_file" >&2
    tail -100 "$log_file" >&2
    return 1
}

start_actor() {
    local port=$1 name=$2 limit=$3 log_file=$4
    timeout --kill-after=5s "$limit" "$ACTOR" "$port" "$name" </dev/null >"$log_file" 2>&1 &
    actor_pids+=("$!")
}

wait_server() {
    local result=0
    wait "$server_pid" || result=$?
    server_pid=
    return "$result"
}

finish_phase() {
    local log_file=$1 pid result
    wait_server || { tail -100 "$log_file" >&2; return 1; }
    while (( ${#actor_pids[@]} )); do
        pid=${actor_pids[0]}
        result=0
        wait "$pid" || result=$?
        actor_pids=("${actor_pids[@]:1}")
        if (( result == 124 || result == 137 )); then
            printf 'Actor timed out or killed during %s\n' "$log_file" >&2
            return 1
        fi
    done
}
