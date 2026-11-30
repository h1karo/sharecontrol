# Architecture

ShareControl is designed for shared worlds where Creative builders and Survival players play together. The rules must keep Creative-supplied resources from entering Survival while preserving ordinary gameplay. Module and package descriptions define ownership. Passing the [release criteria](../release/criteria.md) establishes implementation and support evidence. The [roadmap](../../ROADMAP.md) owns platform and game-version support order.

## Build and startup boundary

Platform-independent Gradle projects live at the repository root. The current `:core` project lives in `core/`. Server adapters live under `platforms/`, starting with `:paper` in `platforms/paper/`. The independent `:updates` project also lives at the root. The planned `:commands` and `:messages` projects will sit alongside it. The [product specifications](../specs/README.md) define the behavior shared across adapters.

The bootstrap project set is `:core` and `:paper`, built with Kotlin/JVM, the Gradle Wrapper, and JDK 25. `:core` starts empty. `:paper` contains a `plugin.yml` descriptor and a minimal `JavaPlugin` entry point. Its bootstrap behavior covers plugin enable and clean shutdown. As services arrive, the entry point will assemble them through constructors. Paper 26.3 is the first server target.

The first server check loads the packaged plugin on the selected Paper 26.3 build with Java 25 and confirms clean shutdown. The first gameplay milestone follows that bootstrap. It adds Creative block marks, the two marked-block break policies, persisted inspection through `/sc inspect`, and the storage and rule code needed for those outcomes. Later milestones add structure integrity, profile transitions, restrictions, configuration, localization, and update checks.

## Rule and platform flow

Paper listeners and command adapters collect server facts and convert them into core values. Core operations return typed decisions and reasons. The Paper adapter applies decisions through the server API and coordinates persistence with confirmed world or inventory changes. Paper objects such as `Player`, `Block`, and `ItemStack` stay inside the adapter.

For block placement, record a mark only after the final event outcome accepts the placement and the resulting block matches the operation. A cancelled event leaves the previous world and mark state intact. For mining, keep a mark when another listener cancels the event. Remove it only after the marked block is actually removed. A protected break keeps the block and mark. A permitted dismantle suppresses both drops and experience.

## Module responsibilities and dependencies

The bootstrap contains `:core` and `:paper`. The first gameplay milestone extends those modules with block-mark behavior and inspection. The `:updates` module supplies compatible release checks. The planned complete module set adds `:commands` and `:messages` for shared command behavior and localization.

| Module | Responsibility |
| --- | --- |
| `:core` | The initial project is empty. As gameplay arrives, it owns shared values, game rules, permission identifiers and defaults, storage contracts, and typed operation results. Its runtime dependencies stay within Kotlin and the JDK. |
| `:paper` | Plugin startup and shutdown, construction and registration, event conversion, permission lookup, configuration, world access, PDC codecs, message delivery, and server-thread scheduling. |
| `:commands` | Shared command tree and scenarios. It checks authorization before looking up targets or calling services, then passes results to message formatting. |
| `:messages` | Maps typed results to RU/EN catalog keys and formats them for an output context and recipient locale. |
| `:updates` | Reads release metadata and selects a compatible artifact. A later milestone adds request coalescing and caching. Its dependencies stay within the JDK and release-client libraries. |

The planned complete dependency graph appears below.

```text
:core                         (Kotlin/JDK only)
:updates                      (release selection and source client)
:messages -> :core, :updates  (formats supplied result types)
:commands -> :core, :updates, :messages
:paper -> :core, :commands, :messages, :updates
```

Dependency and invocation are separate. `:messages` imports typed results to format supplied values. A command handler in `:commands` invokes the relevant core operation or update service, then passes the completed result to `:messages`. `:paper` assembles implementations and supplies platform facts and delivery.

## Package sketch

Package names assign ownership as their scenarios are implemented.

```text
core:     context, access, blocks, profiles, restrictions
commands: execution, handler, brigadier
messages: presentation, catalog, format
updates:  release, check, source.github
paper:    bootstrap, config, command, access, world,
          event.blocks, event.profiles, event.restrictions,
          storage.blocks, storage.profiles, delivery, updates
```

`core.blocks` owns block-origin rules and the `BlockMarks` contract. `core.profiles` owns profile state and transition rules. `core.restrictions` decides whether items may cross a protected boundary. `paper.storage` implements those contracts and owns Paper-specific serialization. Platform packages convert real events and apply decisions without duplicating the rule.

## Commands and permissions

The first gameplay milestone exposes `/sc inspect` through Paper. Paper checks `sharecontrol.command.inspect` before looking up the player's crosshair target or reading the mark. The command passes the block's world, position, and material to the inspection operation. Its result distinguishes a mark, no mark, a material mismatch, and unavailable data. The platform also handles the no-player and no-target cases.

The planned `/sc update check` path checks `sharecontrol.command.update-check` before accessing the update cache or service. It returns one of four outcomes. They are compatible update available, current version, no compatible artifact, and source unavailable. Paper handles command registration, sender adaptation, permission lookup, target lookup, and delivery. Shared command behavior belongs in `:commands` when that module is added.

The permission catalog in `:core` names actions and their defaults. Paper resolves the actual grant. Check permission before target lookup, state reads, cache access, or any service with side effects. Inspection, mark editing, protected-break bypass, update checks, and update notifications have separate permissions. A denied command returns a typed result for the required denial formatting. Its operation remains uncalled.

## Messages and output

`messages` owns catalog lookup, named-argument formatting, and prefix rules. It selects a player's exact locale, then its base language, the configured server locale and its base language, then built-in English. Console output uses the configured server locale. Broadcasts resolve a locale for each recipient.

Standalone chat notices and command permission denials each receive one ShareControl prefix. Ordinary command replies have no prefix. Action-bar output has no prefix by default. Logs identify ShareControl through a named logger without adding a text prefix. Paper delivers formatted results through Adventure. Other adapters may use their native text API.

## State and asynchronous work

On Paper, block marks are stored with chunks in PDC. Inactive player profiles and transition state are stored with players in PDC. Minecraft owns the active inventory. PDC access and codecs stay in `:paper`. Core ports distinguish a successfully read empty position from unavailable or unknown-format data. Preserve records that cannot be interpreted. Stop any resource-granting action that depends on them.

The Paper lifecycle owns scheduled work and cancels it at shutdown. The update service performs network I/O away from the game thread, applies timeouts, and shares an in-flight check when release-selection inputs match. A join notification checks permission and reads a completed cached result. It starts no request. Async work passes detached values and returns delivery to the Paper scheduler, which checks plugin and recipient state before sending. ShareControl selects and reports compatible files. The server owner’s update process manages installation and restart.
