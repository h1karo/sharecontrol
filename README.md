# ShareControl

ShareControl is a Minecraft server plugin for worlds where builders use Creative alongside Survival players. A builder should be able to place a bridge that others can use without turning its Creative blocks into Survival resources. Switching game modes should restore the player's inventory for that mode.

This repository covers ShareControl 3.0.0 and later.

## Development status

The bootstrap builds a loadable Paper plugin from the `:core` and `:paper` Gradle projects. CI checks that Paper enables and disables the plugin on each Minecraft version listed for the adapter. [Adapter matrix](platforms/adapters.json)

The first gameplay milestone tracks Creative placement and lets a moderator inspect a block after a restart. A world can keep a marked block in place or allow it to be dismantled without dropping items or experience. Inventory isolation and protection against indirect transfers are later milestones. [Release criteria](docs/release/criteria.md)

## Build and load the plugin

Install a JDK 25 and set `JAVA_HOME` to that JDK. CI uses Eclipse Temurin 25. In IntelliJ IDEA, select the same installation as the Project SDK and Gradle JVM, use the Gradle Wrapper and delegate builds to Gradle. Run the Wrapper from the repository root.

| Platform | Command |
| --- | --- |
| Linux or macOS | `./gradlew check :paper:shadowJar` |
| Windows PowerShell | `.\gradlew.bat check :paper:shadowJar` |

An ordinary build uses the highest release version tagged in the history of the checked-out commit and increments its patch number. For example, after `v3.1.4` the development version is `3.1.5-dev`. Before the first qualifying tag, or in a source archive without Git history, the version is `3.0.0-dev`. Use a full Git checkout with tags to build against the complete release history.

Copy `platforms/paper/build/libs/ShareControl-Paper26.3.jar` to the stopped Paper server's `plugins/` directory, replacing any previous ShareControl JAR. The filename includes the Minecraft version of the Paper API used to build the plugin. Start the server with Java 25 and check the plugin version on the `Enabling ShareControl` console line. Use `stop` in the server console for a clean shutdown.

## Adapter checks

Each entry in the [adapter matrix](platforms/adapters.json) names a Gradle project under `platforms/`, its output JAR, its Java version and the Minecraft versions to test. For each selected adapter, CI builds each plugin variant once and runs the same JAR on every listed version. Paper tests resolve the latest stable build for that exact Minecraft version through the [PaperMC Downloads Service](https://docs.papermc.io/misc/downloads-service/), verify its SHA-256 and record the build in the job log. The pinned compile-time Paper API in the [version catalogue](gradle/libs.versions.toml) sets the minimum API version in `plugin.yml`. Choose an API compatible with the oldest supported server when extending the matrix.

Changes to shared modules such as `core/`, `messages/`, `updates/` and `commands/`, or to common build infrastructure, select every adapter. Changes confined to an adapter select its own versions. Changes confined to `docs/` or the root README run only the repository checks. To add an adapter, register its Gradle project as `:<id>` in `platforms/<id>/` and list its JAR and supported versions in the matrix. Its `verifyOnServer` task builds the JAR and runs `scripts/release/check-<id>.mjs` on each supported server. CI shares the server build between both plugin versions through `SHARECONTROL_SERVER_CACHE`. On success, the verifier writes `sha256=<tested JAR digest>` to `SHARECONTROL_DIGEST_OUTPUT` when set.

## Tagged releases

The release workflow accepts a `vX.Y.Z` tag starting at `v3.0.0` on a commit in the history of `release`. A pull request tests the development JAR and sample release `3.0.0` for each selected adapter in the same checkout. To run the same Paper checks locally, use `./gradlew check :paper:verifyOnServer` for the development build and `./gradlew -PreleaseVersion=3.0.0 :paper:verifyOnServer` for the sample release. Both commands require JDK 25 and Node.js 24 on your path.

CI checks commit messages, documentation and development builds on pull requests and pushes to `release`. A tag run validates the tag, verifies the full adapter matrix and publishes one tested JAR and one SHA-256 file per adapter in the same GitHub Release. For Paper, download both files to the same directory and run `sha256sum --check ShareControl-Paper26.3.jar.sha256`.

The release notes list merged pull requests by title and link to the workflow run that verified the JARs.

If publication is interrupted, rerun the failed job to reuse the verified artifacts. The publisher checks the files already attached to the release, uploads missing files to that same release ID and preserves matching files. A checksum conflict stops the upload. A rerun uses the workflow from the original commit. To test a workflow fix, tag the commit containing the fix.

Keep the release tag on its original commit during publication. GitHub checks the tag and publishes the draft in separate requests.

## Project documents

- [Release roadmap](ROADMAP.md) — planned server platforms and versions.
- [Architecture](docs/architecture/README.md) — Gradle projects, game rules, platform adapters and command handling.
- [Product specifications](docs/specs/README.md) — agreed player and administrator behavior by topic.
- [Branches and worktrees](docs/development/worktrees.md) — topic branches, shared local files and pull requests.
- [Kotlin](docs/development/kotlin.md), [testing](docs/development/testing.md), [commit conventions](docs/development/commits.md) and [developer tools](docs/development/tools.md) — guidance for contributors.
