---
name: sharecontrol-task-spec
description: Draft or revise a private implementation task specification or GitHub issue draft with observable acceptance criteria and explicit open decisions.
---

# Write a private technical task

1. Identify the intended reader, the problem they face, the affected version and any prior decision. For product behavior, read the [public specification index](../../../docs/specs/README.md), the applicable domain contract, and the related release criteria. Record what is observed, what is requested and which choices remain open. Check implementation status before describing a target contract as delivered. [Sources and scope](../../rules/00-governance.md)
2. Give the task a short outcome-oriented title. Describe the current and desired behaviour, dependencies and scope boundaries that a developer needs. Write acceptance criteria a reviewer could verify independently. For example, when another plugin cancels a mining event, specify what happens to the block, its mark and the drops. Use a build or operator result for tasks with no player-facing behaviour.
3. Retain the strength of the original request. Keep a suggested library, estimate, release target or priority as a proposal unless it is an agreed constraint. Identify decisions that would change acceptance. A delivery sequence belongs in the [planning skill](../sharecontrol-plan/SKILL.md) when requested.
4. Revise an existing private draft in place. For a requested implementation task specification or issue draft, use Markdown under `.local/plans/`, or the destination or inline format the user chose. Reopen a saved draft and check that its criteria cover the problem and can be verified from observable results. Report its path. Creating or editing a GitHub issue is a separate action. [Local artifacts](../../rules/65-local-artifact-storage.md)
5. An agreed, durable player or administrator outcome belongs in `docs/specs/`. Follow the [product specifications rule](../../rules/10-product-specifications.md) to read, update, or create that public contract in the same PR as a behavior change. Keep unresolved decisions in the task draft.
