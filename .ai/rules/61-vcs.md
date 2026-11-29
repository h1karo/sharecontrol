---
{
  "routing": "Git status or diff, branch and worktree changes, staging, commits, backports, history cleanup or publication",
  "scope": {
    "paths": [".gitignore", ".gitattributes", ".gitmodules", "docs/development/commits.md", "docs/development/worktrees.md", "scripts/hooks/**"],
    "commands": ["^\\s*(?:&\\s+)?git(?:\\.exe)?(?:\\s|$)", "^\\s*(?:&\\s+)?gh(?:\\.exe)?\\s+pr(?:\\s|$)"]
  },
  "includes": ["docs/development/commits.md", "docs/development/worktrees.md#create-or-repair-a-linked-worktree"]
}
---
# Version control

## Scope and ownership

- For a diff review, proposed commit split or message, inspect the checkout read-only. A request to create a local commit covers the staging needed for that commit. Amending an existing commit, changing published history and pushing each require scope covering that effect. [Collaboration](70-collaboration.md)
- Before changing Git state, inspect the branch, staged patch, unstaged patch and relevant untracked files. Treat each as separately owned. Preserve earlier staging and later edits, including when both affect the same file. Use the [commit guard](../skills/sharecontrol-vcs-commit-guard/SKILL.md) to choose what Git will actually commit.
- Follow the [commit conventions](../../docs/development/commits.md) when grouping changes or writing a message. Select checks for the affected behaviour. [Testing and review](40-testing-and-review.md)

## Branches and worktrees

Keep the main checkout on `release` and fast-forward it after merges. Develop each change in a separate topic branch and worktree based on the current `release`. Follow the [topic branch naming convention](../../docs/development/worktrees.md#create-or-repair-a-linked-worktree). Merge a pull request into `release` after the required CI build passes. For a PR review, take the base from its actual target. Check the refs and repository configuration before choosing a comparison base.

Before switching branches, check `git status --short --branch` and `git worktree list --porcelain`. A new worktree starts from a commit. If it needs an uncommitted change, select and verify the exact patch to transfer. Preserve other people's branches, checkouts and working files. For implementation in the new worktree, check that its revision contains the expected instructions and that `.agents/skills` resolves there. For a review handoff, pass the selected instruction source alongside the worktree revision. Use the shared `.local/` directory for private plans. See the [worktree setup and branch workflow](../../docs/development/worktrees.md). [Local artifacts](65-local-artifact-storage.md)

## Backports, history changes and publication

- For a requested backport, pin the source commit and target tip. Trace the fix against the target's actual API, dependencies and data format. Verify the affected behaviour on that version. If a prerequisite falls outside scope, identify the missing change and its effect.
- For a requested amend, rebase or squash, record the base, affected range and old tip. Keep a recoverable reference to the old tip and preserve meaningful branch and merge boundaries. For a history-only cleanup against the same base, compare the old and new tip trees for equality. Use `git range-diff` to review how the series changed. For a rebase onto a different base, account for the base's changes when comparing the result.
- Before an authorized push, verify the remote, destination ref and commits to be sent. An authorized force push needs a lease pinned to the observed remote object ID. Check what the workflows at that revision do for the destination ref. A tag that triggers publication requires scope covering that release.
