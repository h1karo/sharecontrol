# Project overview

ShareControl protects Creative builds and keeps game-mode inventories separate on a shared Survival server. The [README](../../README.md) describes the player experience and implementation status.

The first release targets Paper 26.3. The bootstrap uses the Gradle Wrapper on JDK 25 and a loadable Paper entry point. The current build adds shared command and lifecycle contracts, platform-neutral world and permission contracts in `:core`, and a Guice composition root in `:paper`. Bootstrap acceptance covers the built JAR, enablement and a clean shutdown on the selected server build. `ConfigurationModule` loads settings and `WorldPolicyModule` registers Creative admission. The feature-owned `:updates` module provides compatible release selection. The next milestone adds placement, the two mining policies, persisted marks and inspection. Use the [technical release criteria](../../docs/release/criteria.md) for each milestone.

Work in one repository. Check the modules and tasks present at the target revision before describing an implemented feature. Follow the [code map](20-code-map.md) for ownership and the [release roadmap](../../ROADMAP.md) for the planned order of platform support. A support claim needs a tested JAR and server build.
