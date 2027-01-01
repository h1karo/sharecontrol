---
{
  "routing": "Changing agent instructions, metadata, skills, routing or validation",
  "scope": {
    "paths": ["AGENTS.md", ".ai/**", ".agents", ".agents/**", "docs/development/**"],
    "commands": [
      "^\\s*(?:&\\s+)?node(?:\\.exe)?\\s+(?:\\.[\\\\/])?\\.ai[\\\\/]tools[\\\\/](?:routing|check)\\.mjs(?:\\s|$)"
    ]
  }
}
---
# Maintaining agent instructions

| Material | Canonical location |
| --- | --- |
| A verifiable fact about the stack, sources or current tree | `.ai/metadata/`. Give implemented facts a revision or source. Label the target layout and acceptance criteria as planned until the corresponding milestone is verified. |
| A product or architecture decision a developer needs | The [public specifications](../../docs/specs/README.md) for behavior, the architecture and release criteria in `docs/` for ownership and verification, and the root `ROADMAP.md` for platform sequencing. Document the selected design and distinguish planned outcomes from verified behavior. Link to the decision from the rule that governs the work. |
| A development convention shared with contributors | `docs/development/`. Keep the full guidance there and link the applicable section from the agent rule and its `includes`. |
| An agent requirement with a specific trigger | The corresponding topic in `.ai/rules/`. Its metadata supplies the rule's entry in the [routing index](01-rule-routing.md). |
| A recurring procedure with a verifiable outcome | `.ai/skills/<name>/SKILL.md`. Set the YAML `name` to the directory name. Describe the outcome and trigger in `description`. Link the skill from the routing index. |
| Personal agent roles and model choices | The user's Codex profile. Paths, facts and procedures needed by every contributor belong in the repository. |

Create a skill when a repeatable outcome or a significant risk warrants a maintained procedure. Keep a one-off task in its plan. Give each skill a distinct trigger and link to the rules that own policy. When revising or retiring a skill, check its callers, nearby skills and active workflows for behaviour worth preserving. Update descriptions, routes and links together. Try one request that ought to select the skill and one nearby request that should take another route.

When an operational obstacle yields a reusable explanation or workaround, follow the [capture rule](74-agent-friction.md). Promote verified evidence into shared guidance when instruction maintenance is within scope. Keep machine-specific paths and raw logs out of shared guidance.

Write documentation, instructions, metadata and skill descriptions in English. Keep gameplay localization examples in the language they demonstrate. Keep background research in `.local/reference/`. Public guidance must stand on its own in a fresh checkout. Preserve a rule's trigger, required action and acceptance evidence when moving it. After adding or renaming a rule or skill, update its callers and the routing index in the same change.

The repository tracks `.agents` as a relative directory symlink to `.ai`. This gives Codex a discoverable `.agents/skills` directory while each skill has one source in `.ai/skills`. On Windows a checkout must materialize Git symlinks. For a fresh clone on a symlink-capable machine, use `git clone -c core.symlinks=true <repository-url>`.

## Maintaining rule selectors

The [router](../tools/routing.mjs) runs locally with Node.js 24. Each conditional rule starts with a JSON object between lines containing `---`. Place the rule's `# Title` immediately below the closing delimiter, allowing blank lines. The generator uses it as the link text. The two bootstrap rules are named in [AGENTS.md](../../AGENTS.md). For conditional rules, use these fields.

| Field | Meaning |
| --- | --- |
| `routing` | A one-line description of when the task or its consumers need this rule. This supplies the generated table. Keep it useful for planning before any files exist. |
| `scope.paths` | Repository-relative, slash-separated glob patterns. A matching path selects the rule even for a planned or deleted file. |
| `scope.contentPaths` and `scope.content` | Limit a JavaScript regular expression to eligible files. Match each file independently. Supply both fields together. Use source globs for markers that also appear in documentation or examples. The [time test rule](41-test-time-and-zones.md) shows the format. |
| `scope.commands` | JavaScript regular expressions matched against the supplied command text. Pass each intended command separately. |
| `includes` | Paths from the repository root to shared Markdown files or their `#heading` sections. Private artifacts belong in `.local/`. |

Any path, eligible content or command match selects the rule. Arrays list alternatives. With an empty `scope`, the rule is selected by task intent alone. Use forward slashes in globs and double the backslash for regular expressions inside JSON strings. The router reads existing eligible files up to 512 KiB. When content is unavailable or the proposed edit introduces a new concept, use the semantic index as well.

After changing rule metadata, regenerate the marked rules table with `node .ai/tools/routing.mjs index`. Edit the skill table and other prose directly. Use `node .ai/tools/routing.mjs index --check` for a read-only comparison. Run `node .ai/tools/check.mjs` to validate the index, rule metadata, skill discovery and local Markdown links and headings in the agent materials, README, ROADMAP and project documentation.

Run all repository tool tests from the checkout root with Node.js 24 after changing the checker, selectors or index generator. Use `node --test .ai/tools/*.test.mjs` in Bash (as in CI) or `node --test ".ai/tools/*.test.mjs"` in PowerShell. Put new suites directly under `.ai/tools/` with the suffix `.test.mjs` so both commands discover them. Follow one expected match and one nearby exclusion from the [entry point](../../AGENTS.md) to the rule and its evidence. A tracked instruction must be usable in a fresh checkout without private artifacts.
