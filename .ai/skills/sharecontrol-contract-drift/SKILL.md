---
name: sharecontrol-contract-drift
description: Find mismatches across ShareControl configuration, command and message contracts, dependencies, CI, and documentation.
---

# Check ShareControl contract drift

Use this skill when a command, permission, message key, platform declaration, dependency, toolchain, artifact name, or support statement changes across files. It also fits a focused audit of an existing change. Use the [testing and review rules](../../rules/40-testing-and-review.md) to select behavioral checks after the affected consumers are known.

## Select the scope and authority

Use the changed files and their consumers unless the user requests a repository-wide audit. Identify the revision and milestone using the [code map](../../metadata/20-code-map.md). Check the build files for the actual modules, the architecture for ownership, and the release criteria for the target behavior. A roadmap entry describes planned support. A compatibility claim needs results from that server build.

For each value, record the intended authority and every place that declares, consumes, generates, packages, or documents it. Common surfaces include:

- `plugin.yml`, command handlers, aliases, permission checks, and permission declarations
- RU and EN catalogues, message calls, parameter names, and examples in documentation
- The Gradle version catalogue, Wrapper properties and module build scripts
- Paper API and server-provided dependencies, runtime packaging, `plugin.yml`, and the output JAR
- GitHub Actions commands, JDK versions, artifact paths, release metadata, and supported platform claims
- Project docs and metadata that repeat a version, key, command, compatibility range, or delivery promise

## Procedure

1. Build a small inventory with the exact path and field or line for each declaration and consumer. Follow aliases and derived values back to their source.
2. Distinguish the implemented behavior at that revision from the target contract. For example, a planned module can appear in the architecture before the build includes it.
3. Classify each mismatch as intentional with a source, unresolved with the missing decision or evidence named, or accidental with the canonical value identified. Distinguish a factual discrepancy from a recommendation.
4. Propose the smallest coherent reconciliation across affected consumers. Preserve server-provided API scope where the active design requires it. For a release or format contract, include the selection or loading path as well as the declaration.
5. Select checks from the active build and changed behavior. A green build establishes which configured jobs ran for a revision. Check contract compatibility with a specific consumer or server scenario when the build does not cover it. Follow the [build and release rules](../../rules/20-build-and-release.md) for the relevant milestone.

## Result

Summarize the audited revision and scope. List each drift item with the compared values and locations, the intended authority, its classification, evidence, impact, and the smallest reconciliation. State evidence gaps, open decisions, and checks that would confirm the affected consumers are aligned. For a standalone contract question, reply in chat unless the user requests a saved report. When this check supports a [PR review](../sharecontrol-pr-review/SKILL.md), include the findings in that review's deliverable. For an [upgrade](../sharecontrol-dependency-upgrade/SKILL.md), supply the affected declarations and consumers to the upgrade workflow.
