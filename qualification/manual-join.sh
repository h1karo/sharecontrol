#!/usr/bin/env bash
# A notification for a human-operated test client. The server verifies each join.
set -euo pipefail
[[ $1 =~ ^3114[0-9]$ && ( $2 == PlanEight || $2 == ObserverNine ) ]]
printf '%s Join 127.0.0.1:%s as %s now\n' "$(date -u +%T)" "$1" "$2" >> /work/joins.log
