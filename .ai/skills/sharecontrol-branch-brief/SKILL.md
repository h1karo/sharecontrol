---
name: sharecontrol-branch-brief
description: Summarize what a ShareControl branch delivers for a handoff, PR description or release preparation.
---

# Write a branch brief

Resolve the requested branch and comparison base from the user, the PR target or its established parent. For stacked branches, summarize the contribution above the parent. For related branches, inspect the merge base, head, diff and changed entry points. For a parentless first commit, inspect its full tree and additions with `git diff-tree --root --no-commit-id --name-status -r <commit>`. Compare directly to an archived tree when that comparison is requested. Another branch can be read without switching checkouts. Include pending local work only if the request covers it, and identify it separately from committed behaviour. [VCS rules](../../rules/61-vcs.md)

Write for the intended reader. Lead with what the change enables or fixes. Group related changes by effect on players, operators or developers. Include compatibility, migration or deployment consequences when the diff supports them. Distinguish a new design document from a feature that can be run. Leave findings and merge decisions to the [PR review skill](../sharecontrol-pr-review/SKILL.md).

For a requested brief, save an English Markdown file under `.local/briefs/`, revising the same file when known. For a chat summary or an inline-only request, return it directly in the user's language. For a PR title or description, follow the [pull request format](../../../docs/development/worktrees.md#write-the-pull-request) and use the requested destination. Reopen a saved brief and check the scope, audience and delivered behaviour against the pinned diff. Return its path. [Local artifacts](../../rules/65-local-artifact-storage.md)
