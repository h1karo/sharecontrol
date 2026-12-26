# Build and release

## Development builds

CI uses Eclipse Temurin 25. In IntelliJ IDEA, select JDK 25 as both the Project SDK and the Gradle JVM, use the Gradle Wrapper and delegate builds to Gradle. See the [build instructions](../../README.md#build-from-source) for the packaging command. The JAR filename includes the Minecraft version of the Paper API used to build it.

An ordinary build uses the highest release version tagged in the history of the checked-out commit and increments its patch number. For example, after `v3.1.4` the development version is `3.1.5-dev`. Before the first qualifying tag, or in a source archive without Git history, the version is `3.0.0-dev`. Use a full Git checkout with tags to build against the complete release history.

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

Use an annotated tag pointing directly to the qualified commit. For `v3.0.0` the complete plain-text tag message is

```text
ShareControl 3.0.0

Configuration: current 1, supported 1
```

Include the configuration declaration exactly once. Check the current version in the [shipped template](../../platforms/paper/src/main/resources/config.yml) against the file extracted from the candidate. Check the entire supported set in [WorldPolicyConfigReader](../../platforms/paper/src/main/kotlin/ru/h1karo/sharecontrol/paper/config/WorldPolicyConfigReader.kt). Its integer equality check accepts only 1. Update the [declaration and validation](../../.github/scripts/release/qualification.mjs) and packaging check when that contract changes. The publisher checks the annotation against the expected line, includes it alongside the producer marker and generated notes, and validates the draft again on retry.

The [operator compatibility policy](../release/paper.md#configuration-compatibility) starts at 3.0.0. Freeze the accepted keys, meaning, validation and defaults of each published schema. Introduce the next consecutive number for any extension. Keep all schemas in the same major line. At a major boundary retain exactly the preceding line's current schema and add a new one if needed. Test a previous file unchanged, rejection of new keys by the old reader, omitted and explicit settings in the new reader, and rejection of the other schema's spelling on a rename.

### Require matching gameplay results

Before publication follow the [server procedure](../../qualification/README.md) on the exact candidate. A maintainer records the JSON report in the `SHARECONTROL_QUALIFICATION` variable of the `release-qualification` Actions environment. Treat write access to this variable as release approval. The report is a manual attestation. Keep its referenced evidence available for independent review. The workflow compares the report with the checked-out commit and the digest and environments in every downloaded adapter manifest. A missing result, failure, empty reference, skipped gate or mismatched build stops publication before any draft changes. If a tag build differs, qualify the downloaded artifacts, update the environment variable and rerun only the failed publication job with those artifacts. Keep the report below the [48 KB variable limit](https://docs.github.com/en/actions/reference/workflows-and-actions/variables#limits-for-configuration-variables) and store detailed logs separately.

### Workflow and retries

The release workflow accepts a `vX.Y.Z` tag starting at `v3.0.0` on a commit in the history of `release`. A pull request tests the development JAR and rehearses version `1.2.3` for each selected adapter in the same checkout.

CI checks commit messages, documentation and development builds on pull requests and pushes to `release`. A tag run validates the tag, verifies the full adapter matrix and prepares a marked draft with one tested JAR and checksum per adapter. After checking the complete asset set, it publishes the release with one `sharecontrol-release.json` covering all verified JARs. For Paper, download the JAR and checksum to the same directory and run `sha256sum --check ShareControl-Paper26.3.jar.sha256`.

The release notes list merged pull requests by title and link to the workflow run that verified the JARs.

If publication is interrupted, rerun the failed job to reuse the verified artifacts. The publisher checks the files already attached to the release, uploads missing files to that same release ID and preserves matching files. A checksum conflict stops the upload. A rerun uses the workflow from the original commit. To test a workflow fix, tag the commit containing the fix.

Keep the release tag on its original commit during publication. GitHub checks the tag and publishes the draft in separate requests.
