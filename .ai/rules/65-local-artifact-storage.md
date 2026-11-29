---
{
  "routing": "Retaining a private plan, brief, review or report, or managing disposable files and cleanup",
  "scope": {
    "paths": [".local/**"]
  }
}
---
# Local working artifacts

The main checkout owns the ignored `.local/` directory. In a linked worktree use the [shared directory](../../docs/development/worktrees.md). If the link is unavailable, use the known main-checkout path for private material. A fresh clone and CI build use tracked files alone. Keep temporary outputs in a directory unique to the task. Create subdirectories on first use and respect the requested destination.

| Intended use | Default location |
| --- | --- |
| Resumable implementation plan and progress | `.local/plans/` |
| Short handoff describing what a branch delivers | `.local/briefs/` |
| Findings, draft comments and evidence for one review | `.local/reviews/` |
| Standalone report for future analysis or separate follow-up | `.local/reports/` |
| Private reference material and unpublished design notes | `.local/reference/` |
| Records of recurring tool or workflow obstacles | `.local/agent-friction/` under the [capture rule](74-agent-friction.md) |
| Disposable scripts, logs, trial output and verification fixtures | `.local/tmp/<task>/` |

**Save and resume.** Reuse the known file when revising the same plan, brief or report. For a new one, use a descriptive filename, such as `20261129-143000-profile-recovery.md`, with a distinct name on collision. Keep retained evidence with the artifact that needs it. Write saved project documents in English unless the user requests another language for that deliverable. Reopen a saved deliverable, check it against the request and provide its path. When resuming in another checkout, use the explicitly identified source file and verify the referenced revision and current state.

**Temporary files and cleanup.** Prefer an inline command when it is sufficient. Use a fresh task directory for disposable work. An OS or tool-managed temporary directory is appropriate when the tool requires one or the probe needs to run outside the source tree. Preserve the result needed for the handoff before removing temporary evidence. On success, interruption or failure, remove only the known disposable files created for this task and its empty temporary directories. Check the resolved path and ownership before cleanup, especially around linked worktrees or mounts. Report a retained path and reason if cleanup is blocked. Preserve user files, stable artifacts and files still in use by other work.

**Shared material.** Keep reusable rules, metadata and skills in `.ai/`, agreed project documentation in `docs/`, and permanent tests and fixtures in their source locations. A fresh checkout must work without `.local/`. Keep secrets and raw private server data out of saved artifacts. The root [Git ignore rule](../../.gitignore) covers this checkout's private directory.
