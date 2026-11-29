---
{
  "routing": "JDK, dependencies, Gradle builds, Paper packaging, CI, compatibility or release delivery",
  "scope": {
    "paths": [
      "**/*.gradle",
      "**/*.gradle.kts",
      "gradle/**",
      "gradlew*",
      "gradle.properties",
      ".github/workflows/**",
      ".github/dependabot.yml",
      "**/src/main/resources/{plugin,paper-plugin}.yml",
      "ROADMAP.md"
    ],
    "commands": ["^\\s*(?:&\\s+)?(?:\\.[\\\\/])?gradlew?(?:\\.(?:cmd|bat|exe))?(?=\\s|$)"]
  }
}
---
# Build, Compatibility, and Release

The project uses Kotlin/JVM, Gradle and Java 25, with Paper 26.3 as its first server target. Use the [architecture](../../docs/architecture/README.md), [release roadmap](../../ROADMAP.md), and [release criteria](../../docs/release/criteria.md) to identify the intended design and stage. Verify every task against the current source and build files. A design note does not prove that a task, command, plugin entry point, or gameplay feature exists.

Choose commands for the shell and environment that will run them. A command copied from a Linux Actions job may need different quoting on local PowerShell. Verify the JVM selected by the build tool and distinguish local, CI and test-server results.

## Dependency and version changes

Use the [dependency and version workflow](../skills/sharecontrol-dependency-upgrade/SKILL.md) for a dependency update or to prepare a new plugin version. Select build and packaging checks from the current Gradle configuration. Release tags and publication follow the [VCS rules](61-vcs.md).

## Gradle and Paper

- Use the checked-in Gradle Wrapper (`./gradlew` or `.\gradlew.bat` on Windows). Check the JVM selected by `gradlew --version`, then inspect the projects and tasks available in the current checkout. The first root has an empty `:core` module and a minimal loadable `:paper` entry point with a plugin descriptor. It has no commands or gameplay configuration. Do not assume tasks such as `pluginJar` or `serverTest` exist until the build defines them.
- Verify startup and clean shutdown on the exact target Paper 26.3 build with Java 25. Record the Paper build, Java version, and JAR tested. Startup and shutdown evidence does not establish gameplay behavior. The first gameplay milestone follows the bootstrap and has its own [release criteria](../../docs/release/criteria.md).
- When changing JAR contents, inspect what the current build actually includes. Check the Kotlin runtime, Paper API scope, manifest, and resources only where the selected implementation defines them. Compile success alone does not establish that Paper can load the plugin.
- For a release, pass one built JAR from server verification through to publication. Claim compatibility only for platform, server build, and JVM combinations that were exercised. When changing a release manifest format, check how the current implementation selects a file and how its consumers handle the result. Use the [code map](../metadata/20-code-map.md) to locate current sources and consumers.
- Coordinate changes to persisted mark or profile formats, update manifests, or other public compatibility contracts across their full lifecycle. Identify supported readers, rollout order, and the recovery or migration path before changing a format. Record which stage the change targets.
