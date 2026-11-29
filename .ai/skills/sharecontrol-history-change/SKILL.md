---
name: sharecontrol-history-change
description: Assess or carry out a requested ShareControl commit backport or history consolidation while preserving target behavior, recovery points, and delivery boundaries.
---

# Transfer or Consolidate ShareControl History

Use this skill for moving selected commits to another ShareControl branch or checkout, or for reorganizing an existing commit series. For implementing a feature port, use [sharecontrol-plan](../sharecontrol-plan/SKILL.md).

Read the [version-control rules](../../rules/61-vcs.md), [change workflow](../../rules/60-change-workflow.md), and [collaboration rules](../../rules/70-collaboration.md). Establish the exact source and target revision before comparing code. Select the refs and Gradle toolchain declared at the target revision.

## Choose the mode

- **Assess or advise:** read repository and Git state only. Do not fetch, switch checkouts, create refs or branches, install dependencies, or run commands that update the worktree. Report stale or unavailable remote state as an evidence gap.
- **Execute:** act only when the request asks for the backport or consolidation itself. Before touching Git state, inspect the staged and unstaged patches, untracked files, current branch, and linked worktrees. Preserve user changes and use a separate worktree when needed to avoid disturbing an active checkout.

For a backport, read [backport transfer](references/backport-transfer.md). For consolidation, read [history consolidation](references/history-consolidation.md). A clearly requested execution may proceed after the proposal when the target, behavior, and boundaries are unambiguous. Ask only about a material unresolved choice. Publication and push require scope that covers them.

Use [sharecontrol-verify](../sharecontrol-verify/SKILL.md) to select evidence for transferred code, and [sharecontrol-vcs-commit-guard](../sharecontrol-vcs-commit-guard/SKILL.md) for new adaptation or manual-port commits. Check the build that exists at the pinned target revision using [build and release](../../rules/20-build-and-release.md).

Return the exact source and target revisions, strategy, changed files or rewritten commits, observable behavior checked, check results, and any unresolved compatibility or recovery state. If the user requests a saved private plan or report, follow the [local artifact storage rules](../../rules/65-local-artifact-storage.md). Otherwise report inline.
