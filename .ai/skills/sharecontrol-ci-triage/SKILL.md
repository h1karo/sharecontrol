---
name: sharecontrol-ci-triage
description: Diagnose failed ShareControl GitHub Actions jobs and choose a focused reproduction, fix, and rerun.
---

# Triage a ShareControl CI failure

Use this skill when a GitHub Actions job fails, an artifact is missing, or a local run disagrees with CI. For gameplay acceptance, regression scope, or JAR readiness, also use the [testing and review rules](../../rules/40-testing-and-review.md).

## Evidence to collect

- Pin the workflow run, branch, and commit SHA. Read the workflow and project files at that SHA, since current files may describe a different build stage.
- Inspect the complete relevant job log, including the command, exit code, tool versions, and first deterministic error. Record whether the evidence came from CI, a local command, or a supplied report.
- Note failed, canceled, skipped, and blocked jobs. Follow job dependencies to separate the first failure from later cascades.
- If the run or log is unavailable, use the smallest supplied log excerpt that shows the command and failure. State what cannot be established from it.

## Triage procedure

1. Read the workflow and module build scripts at the pinned SHA. Identify the failing job, its dependencies, conditions, invoked Wrapper tasks and artifact paths.
2. Find the first deterministic failure in dependency order. Capture the narrow log section that shows the failing command and cause. Keep subsequent failures as cascades unless they have an independent cause.
3. Classify each failure as source compilation, test assertion, lint or static analysis, dependency or toolchain, packaging or artifact path, release permission or upload, runner, or network. Treat an infrastructure explanation as a hypothesis until the log supports it.
4. Reproduce the first failure with the checked-in Wrapper, the same task arguments and the JDK used in CI. For Windows use `.\gradlew.bat` and for other platforms use `./gradlew`. Compare `--version` output when the local JVM may differ.
5. Compare the local environment with CI only where it can change the result. Check the selected JDK, Gradle version, dependency inputs, environment variables, and generated artifact. The [build and release rules](../../rules/20-build-and-release.md) describe packaging and release checks.
6. Rank the likely cause by evidence and confidence. State one observation that would disprove the leading explanation when the evidence is incomplete.
7. If a fix is in scope, change the smallest cause-related surface. Rerun the failed command first, then dependent jobs, then the full workflow when the change reaches shared build or release contracts.

Do not call a failure intermittent because a rerun passes. Look for runner or network evidence, timing sensitivity, or a repeatable pass and fail rate. Release, deployment, secret-bearing workflows, and external uploads require authorization within the user's request.

## Result

Report the pinned run and SHA, the evidence source, the first actionable failure, its classification and confidence, and any downstream cascades. List the local reproduction command and its result separately from CI evidence. For a fix, report changed files and the rerun order. Name missing logs, environment differences, or checks that remain unavailable.
