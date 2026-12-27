# Build and release

## Development builds

CI uses Eclipse Temurin 25. In IntelliJ IDEA, select JDK 25 as both the Project SDK and the Gradle JVM, use the Gradle Wrapper and delegate builds to Gradle. See the [build instructions](../../README.md#build-from-source) for the packaging command. The JAR filename includes the Minecraft version of the Paper API used to build it.

An ordinary build uses the highest stable vX.Y.Z version tagged in the history of the checked-out commit and increments its patch number. For example, after `v3.1.4` the development version is `3.1.5-dev`. Before the first qualifying tag, or in a source archive without Git history, the version is `3.0.0-dev`. Use a full Git checkout with tags to build against the complete release history.

## Adapter checks

Each entry in the [adapter matrix](../../platforms/adapters.json) names a Gradle project under `platforms/`, its output JAR, its Java version and the Minecraft versions to test. For each selected adapter, CI builds each plugin variant once and runs the same JAR on every listed version. Paper tests resolve the latest stable build for that exact Minecraft version through the [PaperMC Downloads Service](https://docs.papermc.io/misc/downloads-service/), verify its SHA-256 and record the build in the job log. The pinned compile-time Paper API in the [version catalogue](../../gradle/libs.versions.toml) sets the minimum API version in `plugin.yml`. Choose an API compatible with the oldest supported server when extending the matrix.

Changes to shared modules such as `core/`, `messages/`, `updates/` and `commands/`, or to common build infrastructure, select every adapter. Changes confined to an adapter select its own versions. Changes confined to `docs/` or the root README run only the repository checks. To add an adapter, register its Gradle project as `:<id>` in `platforms/<id>/` and list its JAR and supported versions in the matrix. Its `verifyOnServer` task builds the JAR and runs `scripts/release/check-<id>.mjs` on each supported server. CI shares the server build between both plugin versions through `SHARECONTROL_SERVER_CACHE`. On success, the verifier writes `sha256=<tested JAR digest>` to `SHARECONTROL_DIGEST_OUTPUT` when set.

For release verification, each adapter also writes JSON to `SHARECONTROL_EVIDENCE_OUTPUT` with the tested JAR's `file`, `sha256`, plugin `version` and `testedEnvironments`. Each environment identifies the exact Minecraft version, platform type and version, and JVM runtime. The catalog field `java` selects the test JDK. The artifact minimum Java feature, `minimumJava`, defaults to that value. Each advertised Minecraft and platform combination needs a successful run on the declared minimum. Additional runs can record newer JVMs. The platform type defaults to the adapter ID. An adapter may declare an explicit `platforms` allowlist, for example `["paper"]` for a second Paper JAR with a different project ID. The manifest advertises only the combinations recorded by successful runs. See the [selection contract](../specs/update-selection.md).

Different Paper JARs in one release can target different builds of the same
Minecraft version. Give each JAR its own server evidence. A server that qualifies
for both selects the one with the highest eligible tested build. Claiming the
same Minecraft version and Paper build for two different files is ambiguous and
stops publication. A single JAR may record several test runs.

### Local Paper checks

With JDK 25 and Node.js 24 on your path, run these commands from the repository root.

1. Run `./gradlew check :paper:verifyOnServer` to check all modules and verify that Paper enables the development JAR and shuts down cleanly.
2. Run `./gradlew -PreleaseVersion=3.0.0 :paper:verifyOnServer` to repeat the server check with a JAR built as version `3.0.0`.

See the [testing conventions](testing.md) for how CI selects module checks.

## Tagged releases

### Prepare the annotation

Use a new annotated tag pointing directly at a reviewed commit in the history of `release` with green push CI. Only canonical decimal components are accepted, starting at major 3. Check the exact commit, tag name and object with `git cat-file -p refs/tags/v3.0.0-rc.1` before pushing only that tag. Record the output of `git rev-parse refs/tags/v3.0.0-rc.1` before pushing. If the event identifies only the peeled commit, the workflow can pin the annotation only from its first fetch. Compare the pre-push object with the logged validated object, inventory and live tag before accepting a candidate. Stop on any difference. Use this message for candidate `v3.0.0-rc.1`

```text
ShareControl 3.0.0-rc.1

Configuration: current 1, supported 1
```

Include the configuration declaration exactly once. Check the current version in the [shipped template](../../platforms/paper/src/main/resources/config.yml) against the file extracted from the candidate. Check the entire supported set in [WorldPolicyConfigReader](../../platforms/paper/src/main/kotlin/ru/h1karo/sharecontrol/paper/config/WorldPolicyConfigReader.kt). Its integer equality check accepts only 1. Update the [declaration and validation](../../.github/scripts/release/qualification.mjs) and packaging check when that contract changes. The publisher checks the annotation against the expected line, includes it alongside the producer marker and generated notes, and validates the draft again on retry.

The [operator compatibility policy](../release/paper.md#configuration-compatibility) starts at 3.0.0. Freeze the accepted keys, meaning, validation and defaults of each published schema. Introduce the next consecutive number for any extension. Keep all schemas in the same major line. At a major boundary retain exactly the preceding line's current schema and add a new one if needed. Test a previous file unchanged, rejection of new keys by the old reader, omitted and explicit settings in the new reader, and rejection of the other schema's spelling on a rename.

### Retrieve a candidate

The Release workflow builds all adapters with the final numeric version. The RC number stays outside the JAR. A candidate has read-only access and never enters the publishing environment. It creates no GitHub Release. For Paper 26.3 the evidence run tests build 273 and the latest stable build resolved once for the job. If these coincide it tests one build. The evidence records launcher digests in `servers`, aligned with `testedEnvironments`. Only tested rows enter the schema 1 manifest. PRs rehearse 1.2.3 and check the development build. Push CI checks the development build. RC tags leave development version calculation unchanged.

Use a full checkout at the RC commit, Node 24, GitHub CLI with Actions read access, jq and Bash. Check the successful **Release** tag push in the original repository and explicitly choose its first attempt. Save the inventory job's summary JSON as `source.json` or extract its single `source.json=` log line. Compare the repository, workflow ID and path, event, run ID and attempt, tag, commit, tag object and each artifact ID, name, size, SHA-256 and expiry with the run and GitHub API. For example, from a clean checkout with an empty working directory outside the repository in `WORK` and the selected ID in `RUN`

```bash
set -euo pipefail
export GH_REPO=h1karo/sharecontrol
gh run view "$RUN" --attempt 1 --log | sed -n 's/^.*source\.json=\({.*}\)$/\1/p' |
  jq -es 'if length == 1 then .[0] else error("expected one inventory") end' > "$WORK/source.json"
gh api "repos/$GH_REPO/actions/runs/$RUN"
gh api "repos/$GH_REPO/actions/runs/$RUN/artifacts"
gh api "repos/$GH_REPO/actions/workflows/release.yml"
test "$(git rev-parse HEAD)" = "$(jq -r .commit "$WORK/source.json")"
test "$(git rev-parse "refs/tags/$(jq -r .tag "$WORK/source.json")")" = "$(jq -r .tagObject "$WORK/source.json")"
mkdir "$WORK/downloads"
for name in ShareControl-Paper26.3.jar{,.evidence.json,.manifest.json}; do
  id=$(jq -er --arg name "$name" '.artifacts[] | select(.name == $name) | .id' "$WORK/source.json")
  gh api "repos/$GH_REPO/actions/artifacts/$id/zip" > "$WORK/downloads/$name"
done
node qualification/report.mjs "$WORK/downloads" "$(git rev-parse HEAD)" 3.0.0 \
  --source "$WORK/source.json" > "$WORK/qualification.json"
```

These three uploads are raw files. The report tool checks each size and digest, validates the manifest and writes checksum and manifest companions locally. Keep a read-only copy of the original files and inventory. Record the earliest expiry. Never put private logs, credentials or world data in public artifacts.

### Require matching gameplay results

Follow the [qualification procedure](../../qualification/README.md) for every recorded environment. Review the primary evidence, the source inventory and every gate. Run the offline rehearsal before considering a stable tag. Reserve the `release-qualification` environment for the exact tag `v3.0.0` only. Require review by `h1karo` and allow self-review for single-maintainer operation. Review and change that tag policy before any later stable version. Keep `SHARECONTROL_QUALIFICATION` only at environment scope. Check for pending deployments and inspect any existing value before replacing it. Treat changes as release-sensitive. Store only the reviewed report below 48 KiB, verify it by read-back and keep detailed evidence separately.

### Workflow and retries

Only after a separate release decision, create the annotated stable tag `v3.0.0` on the same commit. Use the title `ShareControl 3.0.0`, a blank line, the same configuration declaration and the exact `Qualification-SHA256:` line printed by the successful report check. This binds the parsed JSON including key order and the full source inventory. Push only this tag. Record the stable tag object before pushing and compare it with the validated object in the preparation log and live ref before approving the protected job. It checks the successful source run, both live tags and release ancestry, downloads those IDs once, verifies the files and report, and rechecks the source before writes. No stable build runs. The draft includes generated notes, a link to the original checks, the tested JAR, checksum and combined manifest. Check the published downloads with `sha256sum --check ShareControl-Paper26.3.jar.sha256`.

Retry only the failed publication job with unchanged inputs. It resumes the same draft and preserves matching assets. Stop on any conflict. Never replace published bytes, move or reuse a tag, or rerun a candidate. If the run changes, an artifact expires or a correction is needed, qualify a fresh candidate such as `v3.0.0-rc.2` from the reviewed revision. If a stable tag already exists, stop for a new release decision. GitHub checks refs and writes releases in separate requests, so keep tags and the release branch protected throughout.
