---
{
  "routing": "Kotlin code, packages, module boundaries, failure contracts, state ownership or service wiring",
  "scope": {
    "paths": [
      "**/src/**/*.{kt,java}",
      "docs/development/kotlin.md",
      "docs/architecture/README.md"
    ]
  },
  "includes": ["docs/development/kotlin.md"]
}
---
# Kotlin and Module Boundaries

Read the [Kotlin conventions](../../docs/development/kotlin.md) before changing or reviewing code. Use the [code map](../metadata/20-code-map.md) to locate current sources, the [architecture](../../docs/architecture/README.md) for module and platform responsibilities, and the [release roadmap](../../ROADMAP.md) to identify the target stage.

The first root has an empty `:core` module and a minimal loadable `:paper` entry point with a plugin descriptor. It has no commands or gameplay configuration. Do not assume services or gameplay behavior exist until the current source provides them. For a change across modules, trace dependency direction and runtime calls separately. Check who owns each port, who implements it, and which consumers must handle a new result. Confirm Paper API behavior on the exact target Paper 26.3 build.
