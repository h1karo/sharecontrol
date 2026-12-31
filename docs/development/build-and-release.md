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

Include the configuration declaration exactly once. Check the current version in the [shipped template](../../platforms/paper/src/main/resources/config.yml) against the file extracted from the candidate. Check the entire supported set in [PluginConfigurationReader](../../platforms/paper/src/main/kotlin/ru/h1karo/sharecontrol/paper/config/PluginConfigurationReader.kt). Its integer equality check accepts only 1. Update the [declaration and validation](../../.github/scripts/release/qualification.mjs) and packaging check when that contract changes. The publisher checks the annotation against the expected line, includes it alongside the producer marker and generated notes, and validates the draft again on retry.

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
gh api "repos/$GH_REPO/git/tags/$(jq -r .tagObject "$WORK/source.json")" --jq .tagger.date > "$WORK/tagger-date.txt"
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

Follow the [qualification procedure](../../qualification/README.md) for every recorded environment. Review the primary evidence, source inventory, exclusions and all eleven gates. Run the offline rehearsal and retain the printed `Qualification-SHA256` digest. The digest covers the parsed JSON including key order and the full source inventory. Keep private evidence outside the repository.

Configure the existing `release-qualification` environment with a selected **branch** rule for exactly `release`. Keep required reviewer `h1karo` and the single-maintainer self-review choice. When migrating from the old tag trigger, stop pending publications first. Keep selected rules enforced while replacing the old tag rule. Confirm there is no tag or wildcard grant before enabling promotion. A tag at an older commit can still run its historical workflow. Never approve that job or rerun the producer.

Store the reviewed file as the environment secret `SHARECONTROL_QUALIFICATION_B64`. Leave that secret unset at repository and organization scope. The historical `SHARECONTROL_QUALIFICATION` variable is unused. Do not copy new reports into it. Configuration variables can appear in Actions logs. The single-line standard Base64 transport avoids passing [structured secret data](https://docs.github.com/en/actions/reference/security/secure-use#use-secrets-for-sensitive-information) to the runner. GitHub encrypts the secret. Base64 alone provides no confidentiality.

For each approved report, check there are no pending deployments, confirm the destination environment and verify the exact UTF-8 file and its hash locally. Keep the encoded value off the terminal and command line. In Bash with GNU coreutils and an authorized GitHub CLI session, set or rotate the secret from the reviewed file.

```bash
set -euo pipefail
test -s "$WORK/qualification.json"
test "$(wc -c < "$WORK/qualification.json")" -lt 36864
base64 --wrap=0 < "$WORK/qualification.json" |
  gh secret set SHARECONTROL_QUALIFICATION_B64 --repo h1karo/sharecontrol --env release-qualification
gh secret list --repo h1karo/sharecontrol --env release-qualification
```

Keep the raw file below 36 KiB so its encoding fits the 48 KiB secret limit. GitHub returns the secret name and update time, never its value. Record the local file digest, qualification digest and installation time. Stop if uncertain about the source or a pending run. Do not change the secret during promotion or retry.

### Promote a candidate

1. After a separate release decision, open **Actions → Promote RC → Run workflow** on the protected default branch `release`. Enter just one tag such as `v3.0.0-rc.1`. The target is automatically `v3.0.0`. Create only numbered RC tags manually. Stable pushes cannot select the publication job in the current [Release workflow](../../.github/workflows/release.yml).
2. Inspect the read-only job summary. Compare the selected RC, tag object, commit, version, original successful Release push and attempt 1, workflow ID and path, artifact IDs, names, sizes, digests and expiry with the reviewed inventory. Check the dispatcher commit is the current protected tip and the candidate is in its history. Investigate any existing stable object. Confirm the installed report came from this qualification.
3. In **Review deployments**, choose `release-qualification`. Reject or cancel before approval on any discrepancy. This creates no stable tag or draft. A later RC on a different commit can still use the same version after fresh qualification, secret rotation and a new dispatch. Approve only when ready to publish immediately.
4. The [approved job](../../.github/workflows/promote-rc.yml) rechecks the selection and report, downloads the exact original IDs and validates all bytes, server evidence, manifests and checksums. Before any Git or release write, the first attempt saves an immutable `promotion-object.txt` artifact on this Promote RC run. This file stays outside the verified downloads. It contains a single SHA-256 digest binding the run ID, dispatcher commit, expected Git tag object ID and exact UTF-8 bytes of the approved report. After checking that record, the job creates the annotated tag object and ref on the RC commit, then verifies them and publishes in the same job. No candidate code runs with write credentials. There is no rebuild or dependency on a second tag event. The annotation contains `ShareControl 3.0.0`, a blank line, the configuration declaration and the exact qualification digest line.
5. Check the stable ref, annotation, original checks link and generated notes. Download the JAR, checksum and combined manifest. Run `sha256sum --check ShareControl-Paper26.3.jar.sha256` and compare with the accepted inventory.

### Recover an interrupted promotion

Only one promotion runs at a time. GitHub handles tag objects, refs, drafts, asset uploads and publication as separate requests. An interruption can leave an unreferenced object, a stable ref without a release, a partial draft or a published release whose response was lost. There is no rollback. Inspect live state and preserve the original report and tags.

After publication, the job checks the response and reads the release, complete asset list and Git refs again. If it reports a discrepancy, the release may already be public. Stop and compare the release ID, tag, channel, notes, file sizes and digests with the approved inventory. Reconcile the refs and release manually before considering a retry. The job makes no further writes and never repairs a published release.

The stable tag uses the Actions bot as tagger and copies the original RC tagger date in UTC (`candidateTaggedAt` in the summary). This lets every dispatch derive the same Git object ID for the same qualification. A different object with the same message is a conflict. For the actual approval and tag creation times, check the deployment review history and the protected Actions job. Check the release's `published_at` for publication time.

- **No stable ref.** A lost response from tag object creation can leave an unreachable object. A job retry stops even if the record exists. Reconcile outstanding requests, review the report and inventory again, then request a new dispatch and approval.
- **Exact stable ref present.** Retry only the failed publication job with unchanged inputs and a fresh review when requested. It requires the original Promote RC run's unexpired record to match the recomputed tag object and the live ref. It never uploads a new record on retry. It reuses the exact tag and draft, skips verified assets and leaves an already complete release alone.
- **Missing, expired or conflicting record.** Stop and investigate. A record from a different run cannot authorize a retry. Reconcile the original approval, report, live refs and release state before deciding on a new dispatch. Never replace published bytes, move or delete a tag, rerun a candidate or retarget an occupied stable version.

If `release` advances, start a new reviewed dispatch from its tip after reconciling prior writes. The built-in token [cannot publish a target that adds or changes workflow files](https://docs.github.com/en/rest/releases/releases#create-a-release) relative to that branch. Every workflow in the candidate must still exist at the same path with identical contents on `release`. Additional workflows on `release` are allowed. Changing an existing workflow, including a reusable adapter check, requires a fresh candidate before promotion. Only a live promotion can confirm GitHub's serialization of the tag object and permission to create the [ref on the earlier commit](https://docs.github.com/en/rest/git/refs#create-a-reference). Stop on a different object ID or denied write. Never change the target commit or broaden credentials to bypass a failure.

If the workflow comparison fails, the original run changes or an artifact expires, stop. Qualify a fresh numbered candidate when the stable name is still free. An occupied name requires a separate release decision.
