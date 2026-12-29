# Code and design map

- [Gradle settings](../../settings.gradle.kts) include `:command-api`, `:core`, `:messages`, `:paper`, `:runtime-api` and `:updates`. Check the [root build](../../build.gradle.kts), module builds, [version catalog](../../gradle/libs.versions.toml) and Wrapper for tasks and dependencies.
- Follow [plugin.yml](../../platforms/paper/src/main/resources/plugin.yml) to [ShareControlPlugin](../../platforms/paper/src/main/kotlin/ru/h1karo/sharecontrol/paper/ShareControlPlugin.kt) and its installed modules. Use the [package map](../../docs/architecture/README.md#current-package-ownership) to find the feature, its shared contracts and its Paper adapters.
- Compare the [adapter workflow](../../.github/workflows/check-adapters.yml) and [qualification scenarios](../../qualification/README.md) with the actual run results and [release criteria](../../docs/release/criteria.md).
