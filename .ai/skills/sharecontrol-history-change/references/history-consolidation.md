# History Consolidation

Use this reference when the requested outcome reorganizes commits on a branch or a stacked delivery series.

## Analyze first

Keep analysis read-only. Resolve the requested comparison base, affected branch tips, and relevant delivery boundaries from the request and actual refs. Do not default to `develop`, infer a merge request from an arbitrary ancestor ref, or update remote refs. If a reliable base or segment ownership cannot be established, present the alternatives and their effect before rewriting.

Inspect the commit graph and each candidate patch oldest-first. If the range contains merge commits, do not flatten them implicitly. Classify candidate pairs as fixup, squash/reword, recompose, move between delivery segments, or keep. Combine only when the later change corrects or completes the earlier responsibility, the result has one honest purpose, both changes belong in the same segment, and combining preserves meaningful rollback, migration, compatibility, and rollout boundaries. Touching the same file or reducing commit count is not enough.

Return the exact base and tips, linear or nonlinear topology, evidence for any segment boundaries, a decision table with patch-level rationale, and the proposed final commits oldest-first. Do not rewrite refs in an advisory request.

## Execute an authorized rewrite

1. Record the old tip and every affected local delivery ref. Inspect status and linked worktrees for those refs and any checkout used for reconstruction. Require clean indexes and worktrees only for these affected checkouts. Unrelated worktrees need not be clean and must remain untouched. Do not stash or clean someone else's changes. Stop if an uncontrolled worktree has an affected branch checked out.
2. Preserve recovery points by creating uniquely named backup refs at the recorded old tips and verifying each object ID. Keep those backup refs after completion. Do not rewrite shared or published history unless the request clearly covers the named branch and rewrite. Do not push unless publication is separately requested.
3. Reconstruct the approved series in a temporary ref or isolated worktree, preserving meaningful merge boundaries, authorship, dates, and trailers where possible. Do not silently discard a source signature or merge. If a signed commit must be rewritten and signature handling is unresolved, stop before replacing refs.
4. Validate before moving delivery refs. For a history-only consolidation, verify tree equality at each history-only delivery boundary, including the final tip. Compare old and new commit series with `git range-diff`, check ancestry and segment order, run `git diff --check <base>..<new-tip>` against the rebuilt changes, inspect for conflict markers, and run only checks relevant to any changed behavior. For a requested code change, compare the final tree difference with the exact requested patch.
5. Only after validation, update all affected local refs atomically with their recorded old IDs as compare-and-swap guards (for example, one `git update-ref --stdin` transaction). Never update remote-tracking refs or tags during reconstruction. If the environment cannot perform the atomic update, define and verify a safe reconciliation plan before moving any ref. It must identify how to detect, finish, or roll back a partial update using the recorded old and new IDs. If an update partially succeeds, reconcile only affected refs under that plan, or stop and report the exact moved and unmoved refs and retained recovery state. If any tree, ancestry, or patch check differs unexpectedly, leave delivery refs untouched. Synchronize the task worktree only when it still matches its recorded pre-rewrite state. Never reset a dirty worktree.

Report old and new tips, recovery refs, segment changes, tree and `range-diff` results, checks and gaps, worktree state, and whether coordinated publication would be needed. State exactly which refs were moved. Do not imply a push occurred.
