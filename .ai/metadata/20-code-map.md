# Code and design map

The bootstrap builds shared modules and the Paper adapter. Use the build files at the revision under review to identify implemented modules. For later milestones, consult the architecture and release criteria.

| Question | Where to look |
| --- | --- |
| What builds? | `settings.gradle.kts` lists the included projects. The root and module `build.gradle.kts` files, version catalogue and Wrapper define the build. The build includes `:command-api`, `:runtime-api`, `:core`, `:updates` and `:paper`. Follow the main class in `platforms/paper/src/main/resources/plugin.yml` to `ShareControlPlugin` under `platforms/paper/src/main/kotlin/`. |
| What proves the JAR works? | Inspect the workflow under `.github/workflows/` at the target revision. Check the produced JAR, its descriptor and entry point on the selected Paper build. Use the [release criteria](../../docs/release/criteria.md) for startup, shutdown and the gameplay scenarios introduced by later milestones. |
| Who owns a feature? | `:core` owns game rules and storage contracts. `:paper` implements server ports and assembles the plugin. `ConfigurationModule` loads shared settings and selects the recovery snapshot. `WorldPolicyModule` provides permission access and Creative admission. Features contribute command branches and lifecycle components through the shared contracts. The `:updates` project owns release selection, the GitHub client, its command branch and startup check. Its Guice module connects both entry points to one service. See the [architecture](../../docs/architecture/README.md) for packages and dependency direction. |
| Which platforms are supported? | The [release roadmap](../../ROADMAP.md) defines the target order. Check published release notes and the matching server evidence for actual coverage. |
