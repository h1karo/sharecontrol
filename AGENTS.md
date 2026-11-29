# Working on ShareControl

Write project documentation, agent rules and skills in English. Reply in the user's language.

## Instruction source

For a review, select the instruction source before loading repository rules, skills or tools. Use the checkout or revision designated for the task. For a PR without a designated source, pin the target branch tip to its commit ID. For a local diff, use the instructions already accepted for the session. If that source contains no project instructions, use the session instructions. Use the selected source for rules and routing throughout the review, including after a checkout change or interruption. The selector reads files in its own checkout. When the diff introduces a new content match, select the corresponding rule from the pinned routing index as well.

## Starting a task

1. Read the Markdown files in `.ai/metadata/` in filename order. Use the [project overview](.ai/metadata/10-project.md) and [code map](.ai/metadata/20-code-map.md) to identify the checkout, the requested milestone and its evidence. For work affecting players or administrators, use the [specification index](docs/specs/README.md) to find the relevant behavior and follow the [product specifications rule](.ai/rules/10-product-specifications.md).
2. Read the [source and scope rules](.ai/rules/00-governance.md) and the [routing index](.ai/rules/01-rule-routing.md). Select topics from the task and its consumers, including during planning and review. When files or commands are known, run `node .ai/tools/routing.mjs select` with one `--file <path>` or `--command '<command>'` per input. Read the union of the rules selected by intent and by the tool, their applicable linked conventions, and the relevant skill before acting. Revisit the selection as the scope changes. If Node is unavailable, use the index and follow its links.
3. For example, changing a mining policy involves the core decision, the final Paper event outcome, the stored mark and the drops received by another player. A wording change in an existing translation starts with the commands and messages rule.

Maintain agent materials under `.ai/`. Codex discovers the canonical skill files through the repository's relative directory symlink, `.agents → .ai`. See [instruction maintenance](.ai/rules/05-instruction-maintenance.md) for the layout and validation command.

Use a topic worktree and a pull request into `release` for changes. The main checkout owns the ignored `.local/` directory shared by linked worktrees. See the [worktree setup](docs/development/worktrees.md) and [local artifact rule](.ai/rules/65-local-artifact-storage.md).
