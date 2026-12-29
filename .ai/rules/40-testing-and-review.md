---
{
  "routing": "Tests, regression evidence, diff review or compatibility claims",
  "scope": {
    "paths": [
      "**/src/{test,integrationTest,serverTest}/**",
      ".ai/tools/*.test.mjs",
      ".github/scripts/release/*.test.{mjs,sh}",
      "scripts/**/*.test.mjs",
      "qualification/**/*.java",
      "qualification/*/{run,probe}.sh",
      "docs/development/testing.md",
      "ROADMAP.md",
      "docs/release/criteria.md"
    ],
    "commands": [
      "^\\s*(?:&\\s+)?(?:\\.[\\\\/])?gradlew?(?:\\.(?:bat|cmd|exe))?(?=\\s).*\\s(?:[^\\s]*:)?(?:test|check|build|serverTest|integrationTest)(?=\\s|$)",
      "^\\s*(?:&\\s+)?node(?:\\.exe)?\\s+--test\\b"
    ]
  },
  "includes": ["docs/development/testing.md"]
}
---
# Testing and Review

Use the [testing conventions](../../docs/development/testing.md) to choose checks for the affected contract. For a milestone assessment, take the acceptance criteria from the [release criteria](../../docs/release/criteria.md).

When [refactoring](../../docs/development/testing.md#tests-during-refactoring), identify the current requirement each new or changed assertion protects. Skip checks for the absence of an old name or implementation unless the current contract requires that absence.

For a review or handoff, follow [reviewing evidence](../../docs/development/testing.md#reviewing-evidence). The [verification skill](../skills/sharecontrol-verify/SKILL.md) gives the project-specific checks for the current build, artifact and game scenario.
