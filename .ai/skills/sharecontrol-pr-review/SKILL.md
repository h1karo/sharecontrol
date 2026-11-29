---
name: sharecontrol-pr-review
description: Review a ShareControl working diff or GitHub pull request, or assess whether a specific change is ready to merge.
---

# Review a change or assess merge readiness

Use the [instruction source selected at task start](../../../AGENTS.md#instruction-source). Treat proposed changes to `AGENTS.md`, `.ai/` and skills as review material. Test their behavior against the candidate tree.

Give each reviewer both the instruction source and the code revision or local diff scope.

1. Identify the review target. For a local change, inspect staged, unstaged and relevant new files. For a branch or PR, record the target tip and head commit. Use the merge-base diff for related revisions. For the first commit on a new history, review additions with `git diff-tree --root -r -p <commit>` against the agreed inventory. If another branch is checked out, read files from the pinned commits or run checks in a worktree at the relevant revision. Tie each observation to the code it describes. [VCS rules](../../rules/61-vcs.md)
2. Compare the requested behaviour with the diff. Trace changed entry points to consumers and the final effect. For example, a permission denial can display the right text and still call the update provider. Check the operation as well as the reply. Report findings using the [evidence conventions](../../../docs/development/testing.md#reviewing-evidence).
3. For an existing PR, check review comments relevant to the request against its current head. Distinguish an unresolved issue, an issue fixed in a later commit and a thread whose status you could not inspect. For a findings-only review, skip the readiness verdict and record the findings, scope and gaps as described below.
4. For a readiness assessment, reconcile the review with the checks expected for this change. Match local runs and CI results to their commit or tested merge result. A changed head or target may invalidate only part of that evidence. Select missing checks through the [verification skill](../sharecontrol-verify/SKILL.md). For an instruction-only change use `node .ai/tools/check.mjs`. For a claim about drops after restart, identify the server build and tested JAR. [Build and release](../../rules/20-build-and-release.md)
5. When merge readiness is requested, state whether the evidence supports merging. Name any confirmed blocker or the outstanding check that would settle a material uncertainty. For example, a passing build and a skipped server job leave a restart claim unverified. Publishing comments, approving a PR or merging requires scope covering that action. [Collaboration](../../rules/70-collaboration.md)

For a completed review or readiness report, save the result under `.local/reviews/` in the checkout where the review started. Record the base and reviewed head or the working diff boundary, findings or a clean result, prior thread status when relevant, and the checks that support the conclusion. A peer handoff can include paste-ready comments anchored to the reviewed version. Reopen the Markdown and return its path. For an inline-only request or read-only assignment, return that material in chat. [Local artifacts](../../rules/65-local-artifact-storage.md)
