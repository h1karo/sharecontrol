---
{
  "routing": "Tests, regression evidence, diff review or compatibility claims",
  "scope": {
    "paths": [
      "**/src/{test,integrationTest,serverTest}/**",
      ".ai/tools/*.test.mjs",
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

For a review or handoff, follow [reviewing evidence](../../docs/development/testing.md#reviewing-evidence). The [verification skill](../skills/sharecontrol-verify/SKILL.md) gives the project-specific checks for the current build, artifact and game scenario.
