---
name: sharecontrol-verify
description: Select checks for ShareControl changes, review their evidence, and assess installable JAR readiness.
---

# Verify a ShareControl Change

Set the verification boundary from the request, current diff, and affected consumers. Include new files and working-tree changes when they are in scope. For a request to map test impact, identify which changed contract and consumer each proposed check covers and return the commands and gaps. Run them when execution is in scope. For review, trace the requirement from the ordinary entry point to the final effect. Use the table to select evidence for the changed behavior.

| Change | Evidence to collect |
| --- | --- |
| Mining decision | In a JVM test, check an ordinary block, creative blocks under both policies, and unavailable origin data. On Paper, have another player mine neighboring ordinary and creative blocks. Compare the world, items, experience, and mark. If another plugin cancels the event, confirm that both the block and mark remain. |
| Storage or profile transition | Check encoding and decoding, empty slots, and an unknown version. For a mark, unload the chunk and restart the server. For a profile, compare slots, armor, offhand, and experience before and after a game-mode change, rejoin, or interrupted transition. |
| Command, permission, or message | Exercise ordinary player input and the applicable console path. When `/sc inspect` is denied, target lookup must not run. When `/sc update check` is denied, the update service and its cache must remain untouched. For an allowed action, check the operation result. For both cases, verify the prefix and RU/EN parameters. |
| Build and delivery | Compare the JDK and packaging task with the checked branch. Inspect the manifest, entry point, resources, and dependencies in the JAR produced by that run. Verify loading and registration with that JAR on the named server build. |

When a check needs an isolated worktree, pin its revision, account for any intended uncommitted input and verify the actual build root and JAR source. For a server run use a task-owned world, storage and logs. Keep any evidence needed for a saved report before cleaning up the harness. [Local artifacts](../../rules/65-local-artifact-storage.md)


Use the checked-in Gradle Wrapper to inspect projects and tasks (`.\gradlew.bat projects` and `.\gradlew.bat tasks --all` on Windows, `./gradlew` elsewhere). For the bootstrap, run the configured checks and packaging task, inspect the descriptor, its entry point and Kotlin runtime in the installable JAR, then confirm enable and clean shutdown on the pinned Paper build. Once a gameplay milestone is in scope, exercise its acceptance criteria on a test world. Record the server build, JDK, JAR and observed outcome. [Milestone sources](../../metadata/20-code-map.md)

Use the [evidence conventions](../../../docs/development/testing.md#reviewing-evidence) when reporting checks or reusing a result from CI, a prior session or an uncommitted snapshot. If a required server or tool is unavailable, say which player or administrator outcome still needs verification.
