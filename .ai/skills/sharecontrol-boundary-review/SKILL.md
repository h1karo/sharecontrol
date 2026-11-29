---
name: sharecontrol-boundary-review
description: Review source and configuration for a requested security audit of a ShareControl permission, data-access or update boundary.
---

# Review a security boundary

Identify the revision and the subsystem under review from the request. Identify the actor, the protected operation or data, and the rule granting access. For a broad request, identify which boundaries the review actually covers. Read the existing command, event, storage or update contract that owns the decision. [Command permissions](../../rules/33-commands-and-messages.md) · [Storage](../../rules/32-storage-and-profiles.md) · [Runtime and updates](../../rules/34-runtime-and-updates.md)

Trace the normal entry point through aliases, listeners or service calls to the sensitive effect. Check where the permission and target are resolved and where the state changes. A denial message alone does not establish that the command skipped the target lookup, update request or storage write. Check both the denied and allowed paths in the source and any existing tests.

Report a finding with its source location, reachable preconditions, affected actor and resource, observed gap and a defensive correction. Distinguish missing evidence from a confirmed defect. Identify which contracts and entry points were inspected and what additional benign regression check would establish the fix. For a saved audit use an independent report under `.local/reports/`. For findings tied to one PR use its review artifact. [Local artifacts](../../rules/65-local-artifact-storage.md)
