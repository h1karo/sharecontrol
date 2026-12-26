# Source from the individual disposable Paper suites.
# For tag artifacts set all four values from the verified run.
if [[ -n ${QUALIFICATION_TARGET:-} ]]; then
    read -r PAPER_BUILD PAPER_SHA256 JAVA_RUNTIME PLUGIN_SHA256 extra < "$QUALIFICATION_TARGET"
    [[ -z "$extra" && "$PLUGIN_SHA256" =~ ^[0-9a-f]{64}$ ]] || exit 1
    [[ "$(sha256sum < "$CANDIDATE" | cut -d' ' -f1)" == "$PLUGIN_SHA256" ]] || exit 1
else
    PAPER_BUILD=273
    PAPER_SHA256=2279e4e07120679c8847eee24565b37494b8189b7fd9f33767a3757f2f041364
    JAVA_RUNTIME=25.0.5.1+2-LTS
fi
[[ "$PAPER_BUILD" =~ ^[1-9][0-9]*$ && "$PAPER_SHA256" =~ ^[0-9a-f]{64}$ && "$JAVA_RUNTIME" == 25.* ]] || exit 1
export PAPER_BUILD PAPER_SHA256 JAVA_RUNTIME
echo "$PAPER_SHA256  /paper-dist/paper.jar" | sha256sum -c -
runtime=$(timeout 10s java -XshowSettings:properties -version 2>&1 | awk '$1 == "java.runtime.version" { print $3 }')
[[ "$runtime" == "$JAVA_RUNTIME" ]] || { echo "Expected Java $JAVA_RUNTIME, found $runtime" >&2; exit 1; }
printf 'Paper 26.3-%s, Java %s\n' "$PAPER_BUILD" "$runtime"
sha256sum "$CANDIDATE"

check_server_log() {
    grep -Fq "Paper version 26.3-$PAPER_BUILD-" "$1" || { echo "Unexpected Paper build in $1" >&2; exit 1; }
    grep -Fq " $JAVA_RUNTIME;" "$1" || { echo "Unexpected Java in $1" >&2; exit 1; }
    if grep -Eq 'Could not pass event|Error occurred while enabling|Task .* generated an exception' "$1"; then
        echo "Unhandled plugin error in $1" >&2
        exit 1
    fi
}
