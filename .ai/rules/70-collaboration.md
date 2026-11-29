---
{
  "routing": "Interpreting the requested outcome, coordinating edits, handing off work, reusing evidence or checking authorization",
  "scope": {}
}
---
# Collaboration and Authorization

## Work mode

- Carry a requested implementation through completion. Infer routine, reversible choices from the request, project decisions, and current evidence. Do not stop at a plan when implementation was requested.
- For a question, plan, or review, stay within that mode. Answer with evidence, present the plan, or report findings without applying changes unless the user also requests implementation.
- Treat a correction to work in progress as a request to repair the affected part when the repair is within scope. Preserve compatible requirements. Respect a request for explanation only, a pause, or a change of objective.
- Ask when an unresolved choice materially affects player-visible behavior, data safety, scope, access, or substantial cost. Explain the impact and the decision needed, and continue independent authorized work. Complete any authorized preparation that makes the decision concrete. If a rule requires a pause, point to the specific rule and explain how it applies.

## Ownership and sources

- Treat the current checkout, index, and untracked files as user-owned work. Follow the [change workflow](60-change-workflow.md) to preserve existing changes. Inspect the worktree before operations that could disturb it and edit only within the authorized scope.
- Do not clean, reset, discard, stash, overwrite, or switch branches as a convenience. If a requested operation could disturb existing work, inspect its exact effect and preserve that work. Ask only when a material choice remains outside the user's authorization.
- Check the intended version and the source that establishes its behaviour under the [source and scope rules](00-governance.md). When viable options have different consequences, explain the trade-off and recommend the one that best fits the stated goal.
- Keep the workflow usable by one developer. When delegating, give each worker a bounded question or write scope, the applicable instructions and the evidence needed for acceptance. Keep coupled changes under one owner. The lead checks the result before integration. If the user requests an independent review and the client cannot provide one, report that limitation. Role definitions and model choices belong in the user's profile.

## Commands and effects

- Carry out local edits and relevant checks covered by the request and applicable project rules. Do not turn workflow recommendations into extra approval gates or ask again for steps already authorized. Respect explicit limits and report checks that were omitted.
- Check the target and expected effects before a state-changing command. A requested local fix covers its in-scope file edits and relevant checks. Changing a live world, deleting player data, publishing a release or contacting another person requires authorization for that particular effect. A test world made for the task can be reset when its contents are known to be disposable.
- Before retrying a command with side effects, inspect whether its first attempt partly succeeded. Retry only when the remaining effect is understood and safe, and avoid repeating non-idempotent actions.
- Batch independent read-only work when practical. Keep dependent operations and mutations sequential. Reuse evidence for an unchanged tree and repeat checks when relevant changes or failures make earlier results insufficient.

## Handoff

- For sustained work, give concise progress updates. At completion, report the change, affected files, checks and their results, and any material gap. Distinguish what was inspected, run, inferred, and left unverified.
- If work remains blocked, tell the user which action is pending, why it matters and what would unblock it. Update an existing task plan when it is part of the deliverable. For a one-off task the handoff can stay in chat. When a concrete follow-up is deferred, record what remains, why and the condition for resuming it in the handoff or the existing plan. Link an existing issue when one already tracks that work.
