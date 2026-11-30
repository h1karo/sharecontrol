---
{
  "routing": "Planning or implementing a milestone, investigating a regression, preparing a PR or writing a branch handoff",
  "scope": {
    "paths": [
      "ROADMAP.md",
      "docs/release/criteria.md",
      "docs/specs/**",
      ".local/{plans,briefs}/**",
      ".github/PULL_REQUEST_TEMPLATE*"
    ]
  },
  "includes": ["docs/development/worktrees.md#write-the-pull-request"]
}
---
# Change Workflow

1. Establish the behavior the user wants and the version it applies to. For an active feature, find its registration point, one real consumer, and an observable result. For a new feature, check its stage and acceptance criteria. The selected task defines the scope. [Release roadmap](../../ROADMAP.md) · [Acceptance criteria](../../docs/release/criteria.md)
2. In a plan, connect the game action, affected project parts, and check. During diagnosis, trace the path from event to state, record the observed discrepancy, and choose a check that distinguishes its plausible causes. For a narrow edit, describe this in chat.
3. During implementation, keep a feature's decision, application, and check together. Before continuing an older plan, compare its recorded progress with the working tree and completed checks. Preserve user changes, including staged changes.
4. For a requested branch brief, inspect the actual diff against the intended base. Summarize delivered player or operator behaviour and material compatibility effects. Keep plans separate from delivered features. Use the [branch brief skill](../skills/sharecontrol-branch-brief/SKILL.md) for the audience and output format. The [local artifact rule](65-local-artifact-storage.md) covers saved plans, task drafts, briefs and cleanup.
5. For review or PR preparation, identify the base from the request or actual target branch. Include new files that belong to the task. Explain the change in observable behavior and attach check results for that tree state. When release publication is requested, use the verified artifact under the [delivery rules](20-build-and-release.md).
6. When a shared identifier changes, trace its declarations and consumers, including persisted records, catalogs, fixtures, tests and documentation. Use the [contract drift procedure](../skills/sharecontrol-contract-drift/SKILL.md) when a value crosses files or modules. For a regression, record a reproducible final-state check against the reported starting conditions. If a concurrency or persistence boundary is involved, identify the lifecycle or serialization boundary that the evidence exercised.
7. For gameplay or administrator-facing changes, select the relevant topic and follow the [product specifications rule](10-product-specifications.md).
8. When creating or updating a PR, write its title and description from the full diff against its target. Follow the [pull request format](../../docs/development/worktrees.md#write-the-pull-request).
