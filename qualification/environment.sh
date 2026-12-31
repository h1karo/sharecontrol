# Source from the individual disposable Paper suites.
: "${CANDIDATE:?absolute candidate JAR required}" "${EULA:?accepted EULA file required}"
[[ "$CANDIDATE" == /* && -f "$CANDIDATE" && ! -L "$CANDIDATE" ]] || exit 1

# Accept the operator's single affirmative property, plus comments and blank lines.
# Buffer the checked lines so the copy cannot use a different read of the file.
accepted_eula() {
    [[ -f "$EULA" ]] || return 1
    awk '
        {
            sub(/\r$/, "")
            lines[NR] = $0
            if (/\r/) invalid = 1
            if (/^[[:blank:]]*([#!]|$)/) next
            if ($0 == "eula=true") accepted++
            else invalid = 1
        }
        END {
            if (invalid || accepted != 1) exit 1
            for (i = 1; i <= NR; i++) print lines[i]
        }
    ' <"$EULA"
}

accepted_eula >/dev/null || {
    echo 'Accepted test EULA missing or ambiguous' >&2
    exit 1
}

require_actor() {
    [[ -x "${ACTOR:?approved local test actor executable required}" ]] || exit 1
}

verify() {
    local file=$1 digest=$2 actual
    [[ -f "$file" && ! -L "$file" ]] || { echo "Missing regular file $file" >&2; exit 1; }
    actual=$(sha256sum -- "$file" | cut -d' ' -f1)
    [[ "$actual" == "$digest" ]] || { echo "SHA-256 mismatch for $file" >&2; exit 1; }
}

prepare_server() {
    local directory=$1 path
    if [[ ${2:-} == full ]]; then
        cp -R --no-preserve=ownership /paper-dist/. "$directory/"
        chmod -R u+rwX "$directory"
    else
        cp -R /paper-dist/{paper.jar,libraries,cache,versions} "$directory/"
    fi

    verify "$directory/paper.jar" "$PAPER_SHA256"
    for path in plugins world server.properties eula.txt whitelist.json .disposable-movement-probe; do
        if [[ -e "$directory/$path" || -L "$directory/$path" ]]; then
            echo "Unexpected runtime state: $path" >&2
            exit 1
        fi
    done
    accepted_eula >"$directory/eula.txt" || {
        echo 'Accepted test EULA missing or ambiguous during server preparation' >&2
        exit 1
    }
    mkdir "$directory/plugins"
    cp -- "$CANDIDATE" "$directory/plugins/ShareControl.jar"
    verify "$directory/plugins/ShareControl.jar" "$candidate_sha"
}

paper_libraries() {
    local directory=$1 lib
    local -a libraries=()
    shopt -s globstar nullglob
    for lib in "$directory"/libraries/**/*.jar; do
        if [[ -f "$lib" ]]; then
            libraries+=("$lib")
        fi
    done
    (( ${#libraries[@]} > 0 )) || return 1
    local IFS=:
    printf '%s' "${libraries[*]}"
}

source "$(dirname "${BASH_SOURCE[0]}")/processes.sh"
candidate_sha=$(sha256sum < "$CANDIDATE" | cut -d' ' -f1)
readonly candidate_sha

# For tag artifacts set all four values from the verified run.
if [[ -n ${QUALIFICATION_TARGET:-} ]]; then
    read -r PAPER_BUILD PAPER_SHA256 JAVA_RUNTIME PLUGIN_SHA256 extra < "$QUALIFICATION_TARGET"
    [[ -z "$extra" && "$PLUGIN_SHA256" =~ ^[0-9a-f]{64}$ ]] || exit 1
    [[ "$candidate_sha" == "$PLUGIN_SHA256" ]] || exit 1
else
    PAPER_BUILD=273
    PAPER_SHA256=2279e4e07120679c8847eee24565b37494b8189b7fd9f33767a3757f2f041364
    JAVA_RUNTIME=25.0.5.1+2-LTS
fi
[[ "$PAPER_BUILD" =~ ^[1-9][0-9]*$ && "$PAPER_SHA256" =~ ^[0-9a-f]{64}$ && "$JAVA_RUNTIME" == 25.* ]] || exit 1
export PAPER_BUILD PAPER_SHA256 JAVA_RUNTIME
echo "$PAPER_SHA256  /paper-dist/paper.jar" | sha256sum -c -
runtime=$(timeout --signal=KILL 10s java -XshowSettings:properties -version 2>&1 | awk '$1 == "java.runtime.version" { print $3 }')
[[ "$runtime" == "$JAVA_RUNTIME" ]] || { echo "Expected Java $JAVA_RUNTIME, found $runtime" >&2; exit 1; }
printf 'Paper 26.3-%s, Java %s\n' "$PAPER_BUILD" "$runtime"
sha256sum "$CANDIDATE"

check_server_log() {
    grep -Fq "Paper version 26.3-$PAPER_BUILD-" "$1" || { echo "Unexpected Paper build in $1" >&2; exit 1; }
    grep -Fq " $JAVA_RUNTIME;" "$1" || { echo "Unexpected Java in $1" >&2; exit 1; }
    if grep -Fi 'Accessing poi chunk off-main' "$1" >&2; then
        echo "Paper accessed a POI chunk off the main thread in $1" >&2
        exit 1
    fi

    if grep -Eq 'Could not pass event|Error occurred while enabling|Task .* generated an exception' "$1"; then
        echo "Unhandled plugin error in $1" >&2
        exit 1
    fi
}
