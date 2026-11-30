# Commit conventions

ShareControl uses [Conventional Commits 1.0.0](https://www.conventionalcommits.org/en/v1.0.0/) for new commits. Group changes by outcome so each commit can be reviewed or reverted on its own. Keep the implementation, tests and documentation for the same behavior together. For the topic branch and pull request workflow, see [Branches and worktrees](worktrees.md).

## Write the message

To check a message locally or reproduce the PR check, see [Developer tools](tools.md#check-commit-messages).

Start with a type, an optional scope in parentheses, a colon and a space, then the subject. For example, `docs: explain how to load the Paper plugin` and `fix(paper): preserve marks when a block break is cancelled` are complete messages.

- Choose a lowercase type from the table below. Add a lowercase noun as the scope when it identifies the affected module, subsystem or tool, such as `core`, `paper` or `gradle`.
- Write the subject in English. Start with a lowercase imperative verb and omit the final period. Keep the entire header, including the prefix, within 72 characters.
- Use the header alone by default. Add a body when reviewers need the reason for a choice, a constraint or a trade-off. Use the imperative when describing the change. Separate the body and any footers from the preceding section with a blank line. Wrap body and footer lines at 72 characters.
- In the body, count a Markdown link by its visible text. For example, `[release notes](https://example.org/releases)` contributes 13 characters to the line. Count bare URLs, code spans containing literal link syntax, and footer lines at their full source width.
- Put optional GitHub issue references in a footer, for example `Refs: #42`.
- Mark an incompatible change to an existing contract with `!` before the colon or a `BREAKING CHANGE:` footer, or both. Describe what breaks in the subject or footer. When users must migrate, give them the replacement command, configuration key or data conversion.

A permission rename could use the following message.

```text
feat(access)!: rename the block inspection permission

BREAKING CHANGE: replace sharecontrol.inspect with
  sharecontrol.blocks.inspect in permission grants.
```

## Choose a type

Choose the type from the purpose of the change. For example, a fix for a gameplay bug stays a `fix` when its commit also adds a regression test.

| Type | Use in ShareControl |
| --- | --- |
| `feat` | Add a capability to the plugin or an internal module, such as a new core decision for marked blocks. |
| `fix` | Correct existing behavior, such as losing a block mark on a cancelled event. |
| `perf` | Improve performance, such as reducing lookups on the block-break path. |
| `refactor` | Restructure existing code while preserving its behavior. |
| `build` | Change the Gradle build, toolchain, dependencies or packaging of the plugin JAR. |
| `ci` | Change GitHub Actions workflows or scripts used by CI. |
| `test` | Add or correct tests and fixtures as the primary change. |
| `docs` | Update contributor or user documentation, such as the server setup guide. |
| `chore` | Maintain the repository or development tooling. Use `chore(ai)` for agent instructions, metadata, skills and their supporting tools. |
| `style` | Change formatting while preserving meaning and behavior. |
| `revert` | Undo an earlier commit. Identify the reverted commit in the message. |
