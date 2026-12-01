# Architecture

ShareControl is designed for shared worlds where Creative builders and Survival players play together. The rules must keep Creative-supplied resources from entering Survival while preserving ordinary gameplay. Module and package descriptions define ownership. Passing the [release criteria](../release/criteria.md) establishes implementation and support evidence. The [roadmap](../../ROADMAP.md) owns platform and game-version support order.

## Build and startup boundary

Platform-independent Gradle projects live at the repository root. The current `:core`, `:command-api`, and `:runtime-api` projects live alongside each other. Server adapters live under `platforms/`, starting with `:paper` in `platforms/paper/`. Future feature modules such as `:updates` also belong at the root. The [product specifications](../specs/README.md) define the behavior shared across adapters.

The current build includes `:core`, `:command-api`, `:runtime-api`, and `:paper`, using Kotlin/JVM, the Gradle Wrapper, and JDK 25. The Paper entry point creates one Guice injector per enablement from the platform, runtime, command, and feature modules. It delegates startup and shutdown to `PluginRuntime`. `PaperModule` supplies the `JavaPlugin` and `Server` bindings. The command registry is empty. Paper 26.3 is the first server target.

`WorldPolicyModule` provides the shared Paper access service and the active world-policy settings. Its lifecycle component loads and validates the settings before registering Creative admission. Invalid configuration selects a protected recovery snapshot. The component unregisters its listener and releases permissions on shutdown. [World policy](../specs/world-policy.md)

The first server check loads the packaged plugin on the selected Paper 26.3 build with Java 25 and confirms clean shutdown. The first gameplay milestone follows that bootstrap. It adds Creative block marks, the two marked-block break policies, persisted inspection through `/sc inspect`, and the storage and rule code needed for those outcomes. Later milestones add structure integrity, profile transitions, restrictions, configuration, localization, and update checks.

## Rule and platform flow

Paper listeners and command adapters collect server facts and convert them into core values. Core operations return typed decisions and reasons. The Paper adapter applies decisions through the server API and coordinates persistence with confirmed world or inventory changes. Paper objects such as `Player`, `Block`, and `ItemStack` stay inside the adapter.

For block placement, record a mark only after the final event outcome accepts the placement and the resulting block matches the operation. A cancelled event leaves the previous world and mark state intact. For mining, keep a mark when another listener cancels the event. Remove it only after the marked block is actually removed. A protected break keeps the block and mark. A permitted dismantle suppresses both drops and experience.

## Module responsibilities and dependencies

The current project set contains `:core`, `:command-api`, `:runtime-api`, and `:paper`. The first gameplay milestone extends `:core` and `:paper` with block-mark behavior and inspection. The reusable command and lifecycle contracts are implemented now, while feature behavior remains in its owning module. A future `:updates` project can own its update command, Guice bindings, and lifecycle component. Any shared message-rendering module is conditional on a common facility being useful across features. It must not depend on feature result types. Features own their message keys, translations, and mapping from feature outcomes to messages.

| Module | Responsibility |
| --- | --- |
| `:core` | Owns world identity, block policies, material eligibility and action permission contracts. Later gameplay features add storage contracts and operation results. Its runtime dependencies stay within Kotlin and the JDK. |
| `:paper` | Implemented composition root and Paper adapter. The entry point installs platform, command, and lifecycle modules, starts `PluginRuntime`, and stops it at shutdown. `PaperModule` binds the plugin and server. Paper also owns platform command registration, sender adaptation, permission lookup, event conversion, configuration, world access, PDC codecs, message delivery, and server-thread scheduling as those features are added. |
| `:command-api` | Implemented shared command contracts and `/sc` root dispatcher in `ru.h1karo.sharecontrol.command`. `CommandBranch` describes a feature-owned branch. `CommandContext` carries the sender locale, permission check, and reply operation. `CommandsModule` gathers branches by name. Paper registers the root command only when at least one branch is contributed. |
| `:runtime-api` | Implemented lifecycle contract and coordinator in `ru.h1karo.sharecontrol.runtime`. `RuntimeModule` gathers `LifecycleComponent` contributions and provides `PluginRuntime`. The coordinator stops successfully started components in reverse start order, including cleanup after a later component fails to start. A component that fails during its own `start` releases resources it acquired before throwing. |
| `:updates` (future) | If the update feature is introduced, it owns release metadata, compatible artifact selection, the update service and cache, its `/sc update` branch, its Guice module, and its lifecycle component. Its module contributes the feature branch and lifecycle component to the shared registries and binds a single update service instance per plugin injector. It owns network work and cancellation. |
| `:messages` (conditional) | Add only if features need a shared locale-selection or message-rendering facility. It can provide generic rendering, but feature modules own their message keys, translated text, and mapping from feature outcomes to messages. It must not depend on feature result types. |

The implemented dependency graph is:

```text
:command-api -> Guice
:runtime-api -> Guice
:paper -> :core, :command-api, :runtime-api, Guice, Paper API
```

The command and runtime modules depend on Guice for multibindings. Paper composes them into one injector per enablement. The root dispatcher invokes the branch registered under the first command argument. The current Paper command adapter creates `CommandContext` from the sender and delegates permission checks and reply delivery through it. A feature module that contributes a command or lifecycle component can be installed in the same injector without adding feature-specific registration code to `ShareControlPlugin`.

If `:updates` is introduced, it will depend on `:command-api` to contribute and implement its branch, and on `:runtime-api` to contribute its lifecycle component. A dependency on `:core` is needed only for shared core contracts the feature uses. A dependency on a future `:messages` is needed only if the feature uses its generic rendering facility. `:paper` then adds `:updates` to its module list. These edges are conditional on the corresponding module and behavior being introduced.

## Current package ownership

The implemented foundation uses these Kotlin package names:

```text
command-api: ru.h1karo.sharecontrol.command
runtime-api: ru.h1karo.sharecontrol.runtime
paper:       ru.h1karo.sharecontrol.paper
```

The `:core` project includes the `access`, `blocks`, and `context` packages. World-policy wiring and lifecycle belong to `ru.h1karo.sharecontrol.paper.worldpolicy`. Paper-specific code stays under `ru.h1karo.sharecontrol.paper`; feature-specific command and lifecycle behavior stays in that feature's Gradle project and package.

## Commands and permissions

The first gameplay milestone exposes `/sc inspect` through Paper and the shared root dispatcher. Paper checks `sharecontrol.command.inspect` before looking up the player's crosshair target or reading the mark. The command passes the block's world, position, and material to the inspection operation. Its result distinguishes a mark, no mark, a material mismatch, and unavailable data. The platform also handles the no-player and no-target cases.

The planned `/sc update check` path checks `sharecontrol.command.update-check` before accessing the update cache or service. It returns one of four outcomes. They are compatible update available, current version, no compatible artifact, and source unavailable. The command branch and handler belong to `:updates`, where the update result types and service are owned. `:command-api` provides the `/sc` root dispatcher and platform-neutral branch/context contracts. Paper registers the root command and adapts each sender into a context that performs permission checks and delivers replies. Installing `UpdatesModule` contributes the `update` branch to the root command registry.

As gameplay is implemented, the permission catalog in `:core` names actions and their defaults. Paper resolves the actual grant through `CommandContext` or its event adapter. Check permission before target lookup, state reads, cache access, or any service with side effects. Inspection, mark editing, protected-break bypass, update checks, and update notifications have separate permissions. A denied command returns a typed result for the required denial formatting. Its operation remains uncalled.

## Messages and output

The current `CommandContext` exposes the sender locale and accepts an already-formatted `String` reply. Paper captures a player's locale, uses English for console senders, and schedules off-thread replies through Paper after checking that the plugin and player are still available. The current adapter sends plain text. If a shared `:messages` module is introduced, it can provide locale selection and generic template rendering. Each feature still owns its message keys, translated text, and mapping from its result types to those messages. `:command-api` has no dependency on that optional facility.

When localized output is introduced, resolve a player's exact locale, its base language, the configured server locale, its base language, then built-in English. Console uses the configured server locale. Broadcasts resolve each recipient separately.

Standalone chat notices and command permission denials receive one ShareControl prefix. Ordinary command replies and default action-bar output are unprefixed. Operational logs identify the plugin through its named logger. Paper delivers formatted results through Adventure. Other adapters can use their native text API.

## State and asynchronous work

On Paper, block marks are stored with chunks in PDC. Inactive player profiles and transition state are stored with players in PDC. Minecraft owns the active inventory. PDC access and codecs stay in `:paper`. Core ports distinguish a successfully read empty position from unavailable or unknown-format data. Preserve records that cannot be interpreted. Stop any resource-granting action that depends on them.

The runtime lifecycle coordinator owns start and stop calls for registered components. Registered components are independent at this level. Guice multibinding iteration order does not define feature startup order. A feature lifecycle component owns its feature's scheduled work and cancels it during stop. Guice modules only declare bindings and contributions. They do not perform I/O, register listeners, or start jobs while constructing the object graph. When startup ordering is required inside a feature, that feature's lifecycle component performs the dependent steps itself.

When update checks are implemented, the update service performs network I/O away from the game thread, applies timeouts, and shares an in-flight check when release-selection inputs match. `UpdatesLifecycle` starts the automatic version check and owns its cancellation path. A join notification checks permission and reads a completed cached result without starting a request. Async work passes detached values and returns delivery to the Paper scheduler, which checks plugin and recipient state before sending. ShareControl selects and reports compatible files. The server owner's update process manages installation and restart.
