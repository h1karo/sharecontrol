#!/usr/bin/env bash
# Run in the disposable JDK 25 slot. No Paper distribution or EULA needed.
set -euo pipefail
here=$(cd -- "$(dirname -- "$0")" && pwd)
if (( $# )); then
    source "$here/processes.sh"
    ACTOR=$PWD/actor
    limit=10s
    if [[ $1 == timeout ]]; then limit=4s; fi
    start_server . server.log "$limit" 1s -cp . Phase "$1" </dev/null
    await_marker server.log 'Done (' 5
    actor_limit=8s
    if [[ $1 == actor-timeout ]]; then actor_limit=2s; fi
    start_actor 31141 PlanEight "$actor_limit" first.log
    start_actor 31141 ObserverNine 8s second.log
    await_marker server.log connected 5
    case "$1" in
        abort) exit 42 ;;
        crash)
            status=0
            wait_server || status=$?
            stop_actors
            [[ $status == 73 ]]
            ;;
        *) finish_phase server.log ;;
    esac
    exit 0
fi

work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
cd "$work"
cat >Phase.java <<'JAVA'
import java.nio.file.Files;
import java.nio.file.Path;

class Phase {
    public static void main(String[] args) throws Exception {
        Files.writeString(Path.of("server.pid"), Long.toString(ProcessHandle.current().pid()));
        if (args[0].equals("early")) {
            System.exit(2);
        }

        System.out.println("Done (test)");
        while (!Files.exists(Path.of("PlanEight.pid")) || !Files.exists(Path.of("ObserverNine.pid"))) {
            Thread.sleep(10);
        }

        System.out.println("connected");
        switch (args[0]) {
            case "crash" -> System.exit(73);
            case "actor-timeout" -> {}
            case "abort", "timeout" -> Thread.sleep(20000);
            default -> Files.createFile(Path.of("stop"));
        }
    }
}
JAVA
javac Phase.java
cat >actor <<'SH'
#!/usr/bin/env bash
echo $$ > "$2.pid"
while [[ ! -f stop ]]; do sleep 0.05; done
SH
chmod +x actor

for scenario in early abort timeout actor-timeout crash success; do
    rm -f -- *.pid stop
    status=0
    bash "$here/processes.test.sh" "$scenario" || status=$?
    case "$scenario" in
        early|timeout|actor-timeout) [[ $status == 1 ]] ;;
        abort) [[ $status == 42 ]] ;;
        *) [[ $status == 0 ]] ;;
    esac

    test -s server.pid
    if [[ $scenario != early ]]; then
        test -s PlanEight.pid
        test -s ObserverNine.pid
        grep -Fxq connected server.log
    fi

    for file in *.pid; do
        if kill -0 "$(<"$file")" 2>/dev/null; then
            echo "Surviving child in $scenario: $file" >&2
            exit 1
        fi
    done
    echo "PASS process cleanup $scenario"
done
