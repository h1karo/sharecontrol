---
{
  "routing": "Choosing a stub, mock or fake, or deciding which interactions to verify",
  "scope": {
    "contentPaths": ["**/src/{test,integrationTest,serverTest}/**/*.{kt,java}"],
    "content": [
      "\\b(?:org\\.mockito|Mockito|mockk|Fake[A-Z]\\w*|Stub[A-Z]\\w*)\\b",
      "\\b(?:mock|spy|whenever|verifyNoInteractions)\\s*[<(]"
    ]
  },
  "includes": ["docs/development/testing.md#test-doubles"]
}
---
# Choosing test doubles on the JVM

When choosing a collaborator or reviewing interaction assertions, apply [Test doubles](../../docs/development/testing.md#test-doubles). Identify the observable result or the exact call that would violate the contract.
