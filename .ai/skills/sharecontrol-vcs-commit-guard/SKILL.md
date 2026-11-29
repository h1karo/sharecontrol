---
name: sharecontrol-vcs-commit-guard
description: Propose a commit split or message, or create and verify a requested ShareControl commit while preserving existing staging and working edits.
---

# Prepare or create a commit

## Inspect the change

From the intended checkout, use `git --no-optional-locks status --short --branch`, `git diff --cached`, `git diff` and `git ls-files --others --exclude-standard`. Read any new file proposed for inclusion. Identify the requested outcome, related tests or documentation and any unrelated work. For an amend, backport or series, establish the relevant parent, base and range first. [Version control](../../rules/61-vcs.md)

Use the target checkout's [commit conventions](../../../docs/development/commits.md) to group the changes and draft the complete message for each commit. Before creating the commit, run the [local commit message check](../../../docs/development/tools.md#check-commit-messages) on that text.

**For a proposal, stop after inspection.** Return each proposed message with its files or hunks. Explain any split that affects how the changes can be reviewed or reverted. Leave the index, refs and working files as found.

## Create an authorized local commit

For an unborn branch record that it has no starting commit. Review its first commit against the full `git diff --cached` and use the complete-index case below. For an existing branch record the starting `HEAD`, the changes that must remain staged and any later working edits to the same paths. Select the case that matches the request.

| Requested content | How to select it |
| --- | --- |
| The entire current index | Review the complete staged patch and commit from that index. A plain `git commit` includes every staged entry. |
| New changes, with no unrelated content in the index | Use `git add -- <paths>` for whole files or `git add -p -- <path>` for selected hunks. Inspect the staged patch and the unstaged remainder. |
| Complete working versions of specific tracked files, with other files already staged | Inspect the full difference from the starting commit for those paths. `git commit --only -m "<subject>" -- <paths>` uses their **working versions**, including unstaged hunks. |
| Already-staged versions of specific paths, with other files staged or later edits to those paths | Use the alternate-index procedure below. |

For the last case, for example, `world.md` contains a staged edit and a later working edit, and `notes.md` is also staged. To commit only the staged version of `world.md`:

1. From the normal index export `git diff --cached --binary --output=<patch-file> <old-head> -- world.md`. Keep the patch and the temporary index in an ignored, task-owned directory under `.local/tmp/`. Use an external temporary directory when the operation needs one. Git writes the patch bytes directly, including on PowerShell. [Local artifacts](../../rules/65-local-artifact-storage.md)
2. For the following Git commands only, set `GIT_INDEX_FILE` to an absolute, **unused** path in a task-owned temporary directory. Run `git read-tree <old-head>`, then `git apply --cached --binary <patch-file>`. Compare the complete alternate-index patch with the selection. For a request naming individual hunks, verify the selection at hunk level before applying it.
3. Complete the pre-commit checks below and run the commit with that same alternate index. Restore the normal Git environment for follow-up checks. Its original entry for `world.md` already matches the new commit. The later edit remains unstaged and `notes.md` remains staged.

Before committing, check the final message against the conventions and the complete effective patch. Run `git diff --cached --check` on the selected index (for a path-only commit, check `git diff --check <old-head> -- <paths>`). Check configured hooks for effects such as staging additional files or publishing. Resolve effects outside the request before invoking them. If overlapping edits cannot be isolated reliably, preserve the current state and explain which change needs a decision.

## Verify the result

Compare the recorded message (`git log -1 --format=%B`), parent and patch with the intended change. For a root commit, `git rev-list --parents -n 1 HEAD` prints only its own ID and `git diff-tree --root -r -p HEAD` shows the initial contents. For an ordinary commit use `git rev-list --parents -n 1 HEAD` and `git diff --binary <old-head> HEAD`. In the example, also check the committed `world.md` blob against the selected one. Inspect the normal index, working diff and untracked paths against the starting state. If a hook fails or a command is interrupted, inspect the resulting state before retrying. Report the verified commit ID, what it contains, relevant checks and any remaining work.
