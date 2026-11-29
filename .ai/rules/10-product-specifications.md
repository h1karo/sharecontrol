---
{
  "routing": "Changing or implementing an agreed player- or administrator-visible product behavior",
  "scope": {
    "paths": ["docs/specs/**"]
  },
  "includes": ["docs/specs/README.md"]
}
---
# Product Specifications

For work that affects players or administrators, find the relevant topic in the [specification index](../../docs/specs/README.md). Use the existing contract when implementing or refactoring behavior.

If the agreed outcome changes, update its specification in the same PR. For a new behavior, add a topic and link it from the index. Describe who takes the action, the conditions and permissions, and what happens on success, denial or cancellation. Keep open decisions in the task until the behavior is agreed.

Record how to verify the behavior in the [release criteria](../../docs/release/criteria.md). Record private implementation steps under the [local artifact rule](65-local-artifact-storage.md).
