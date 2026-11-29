---
name: sharecontrol-storage-migration
description: Plan or review a persisted-format change, data migration or rollback for ShareControl block marks and player profiles.
---

# Check a persisted-format transition

Identify the exact store, source format and supported reader/writer versions from the request and implementation. Record which version first wrote the data and whether the format has shipped. A change to a design document can specify future acceptance checks. Converting existing worlds requires an agreed source and target. [Storage and profiles](../../rules/32-storage-and-profiles.md)

Map each changed key, record version or codec to the reader, writer and any secondary index. Work out what each supported binary would do with old, new, mixed and unknown records, including after a downgrade. State where the source data is retained, when conversion is considered complete and how interruption or a retry affects it. Account for concurrent world or player updates if conversion can overlap gameplay.

For an authorized implementation, start from representative saved inputs in a disposable fixture. Give the new reader an independently saved old-format record or bytes produced by the supported old writer. Check the decoded state through its consumer, such as empty inventory slots or the origin and position of a marked block after restart. Interrupt and retry at the write boundary. Check that unsupported or malformed records survive for recovery and that a retry cannot duplicate items. Verify the actual rollback or restore route on a copy when rollback is a requirement.

Return the supported transitions, evidence, remaining data risks and any operator action. For a plan or source review, label unrun cases explicitly. A conversion of live player or world data requires scope covering that environment. [Verification](../sharecontrol-verify/SKILL.md)
