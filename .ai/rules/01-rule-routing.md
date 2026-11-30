# Rule and skill routing

Select every row whose condition applies to the work or its consumers, including during review. If the user asks about the current implementation, the metadata and the relevant source file often suffice. Revisit this table if the investigation reaches a new contract.

For a file or command, use `node .ai/tools/routing.mjs select --file platforms/paper/src/main/resources/plugin.yml` or `node .ai/tools/routing.mjs select --command './gradlew check'`. Repeat or combine the options to cover several inputs. Read the matched rules and their listed documents alongside the topics identified from the request. The [code map](../metadata/20-code-map.md) identifies the intended build, module layout and release criteria.

<!-- BEGIN GENERATED RULES -->
| When the task concerns | Read |
| --- | --- |
| Changing agent instructions, metadata, skills, routing or validation | [Maintaining agent instructions](05-instruction-maintenance.md) |
| Changing or implementing an agreed player- or administrator-visible product behavior | [Product Specifications](10-product-specifications.md) |
| JDK, dependencies, Gradle builds, Paper packaging, CI, compatibility or release delivery | [Build, Compatibility, and Release](20-build-and-release.md) |
| Kotlin code and readability, packages, module boundaries, failure contracts, state ownership or service wiring | [Kotlin and Module Boundaries](30-kotlin-and-modules.md) |
| Game actions, event cancellation, drops, experience or indirect mechanics | [Game Events and Outcomes](31-game-events.md) |
| Block marks, inventory snapshots, stored formats, data migration or recovery | [Storage and Profiles](32-storage-and-profiles.md) |
| Command input, permissions, catalogues, formatting or message delivery | [Commands, Permissions, and Messages](33-commands-and-messages.md) |
| Startup, shutdown, reload, background work, update requests or their cache | [Lifecycle and Updates](34-runtime-and-updates.md) |
| Tests, regression evidence, diff review or compatibility claims | [Testing and Review](40-testing-and-review.md) |
| Time-dependent JVM tests, default zones, daylight-saving changes, expiry or timeouts | [Testing time and time zones on the JVM](41-test-time-and-zones.md) |
| Choosing a stub, mock or fake, or deciding which interactions to verify | [Choosing test doubles on the JVM](42-test-doubles.md) |
| Planning or implementing a milestone, investigating a regression, preparing a PR or writing a branch handoff | [Change Workflow](60-change-workflow.md) |
| Git status or diff, branch and worktree changes, staging, commits, backports, history cleanup or publication | [Version control](61-vcs.md) |
| Retaining a private plan, brief, review or report, or managing disposable files and cleanup | [Local working artifacts](65-local-artifact-storage.md) |
| Interpreting the requested outcome, coordinating edits, handing off work, reusing evidence or checking authorization | [Collaboration and Authorization](70-collaboration.md) |
| A tool or instruction obstacle with a verified remedy could affect later work, or a workflow retrospective is requested | [Recording a workflow obstacle](74-agent-friction.md) |
<!-- END GENERATED RULES -->

## Choosing a skill

| Requested outcome | Skill |
| --- | --- |
| Draft a technical task or GitHub issue with verifiable acceptance criteria | [sharecontrol-task-spec](../skills/sharecontrol-task-spec/SKILL.md) |
| Summarize the delivered behaviour of a branch for handoff or prepare a PR description | [sharecontrol-branch-brief](../skills/sharecontrol-branch-brief/SKILL.md) |
| Create, revise or execute an implementation plan, including a new version, feature, Paper port or agreed milestone | [sharecontrol-plan](../skills/sharecontrol-plan/SKILL.md) |
| Select and run checks, review acceptance evidence or assess an installable JAR | [sharecontrol-verify](../skills/sharecontrol-verify/SKILL.md) |
| Trace a failed GitHub Actions job to its first actionable error and select the relevant rerun | [sharecontrol-ci-triage](../skills/sharecontrol-ci-triage/SKILL.md) |
| Trace a shared key, version or artifact name across declarations, consumers and documentation | [sharecontrol-contract-drift](../skills/sharecontrol-contract-drift/SKILL.md) |
| Prepare or create a scoped Git commit or an explicitly requested amendment | [sharecontrol-vcs-commit-guard](../skills/sharecontrol-vcs-commit-guard/SKILL.md) |
| Review a local change or GitHub PR, follow up on review comments, or assess merge readiness | [sharecontrol-pr-review](../skills/sharecontrol-pr-review/SKILL.md) |
| Plan or execute a backport, squash or restructuring of a commit series | [sharecontrol-history-change](../skills/sharecontrol-history-change/SKILL.md) |
| Assess or apply a dependency upgrade batch or prepare the project for a new version | [sharecontrol-dependency-upgrade](../skills/sharecontrol-dependency-upgrade/SKILL.md) |
| Report GitHub PR activity over a period or assess effectiveness across past reviews | [sharecontrol-review-activity](../skills/sharecontrol-review-activity/SKILL.md) |
| Analyze recorded workflow obstacles or assess delegation outcomes for selected Codex work | [sharecontrol-workflow-retrospective](../skills/sharecontrol-workflow-retrospective/SKILL.md) |
| Review a security boundary in the source for permissions, data access or updates | [sharecontrol-boundary-review](../skills/sharecontrol-boundary-review/SKILL.md) |
| Plan or review a persisted-format transition including interruption, retry and rollback | [sharecontrol-storage-migration](../skills/sharecontrol-storage-migration/SKILL.md) |
| Diagnose an unclear or intermittent runtime or gameplay defect | [sharecontrol-diagnose](../skills/sharecontrol-diagnose/SKILL.md) |

For a requested new-version implementation plan, use the planning skill for the resumable deliverable and the dependency-upgrade skill for version and compatibility evidence. For a change to the version-check command, combine the command and runtime rules. Add the release rule if the release manifest changes. To verify a permission denial, use the verification skill and check whether the version provider was called.
