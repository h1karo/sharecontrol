# Architecture

ShareControl is designed for shared worlds where Creative builders and Survival players play together. The rules must keep Creative-supplied resources from entering Survival while preserving ordinary gameplay. Module and package descriptions define ownership. Passing the [release criteria](../release/criteria.md) establishes implementation and support evidence. The [roadmap](../../ROADMAP.md) owns platform and game-version support order.

## Java and Kotlin API compatibility

ShareControl currently maintains no third-party integrations through its Java or Kotlin classes and offers no source or binary compatibility guarantees to external callers. The `:command-api` and `:runtime-api` modules define contracts between ShareControl modules. The `public` modifier describes visibility only.

Any release may move, rename, change or remove types and members. External source code may need changes before it compiles again. A plugin compiled against an earlier version may fail to load or run. When changing a contract, update its callers, tests and qualification probes in this repository together.

This policy applies only to programmatic access to ShareControl code. The [product specifications](../specs/README.md), [configuration compatibility rules](../release/paper.md#configuration-compatibility) and [storage and recovery requirements](../release/criteria.md) continue to apply independently.

## Build and startup boundary

[Gradle settings](../../settings.gradle.kts) map five shared Kotlin/JVM projects to root directories and `:paper` to [platforms/paper](../../platforms/paper/build.gradle.kts). The build uses the Gradle Wrapper and JDK 25. Paper 26.3 is the first target.

[plugin.yml](../../platforms/paper/src/main/resources/plugin.yml) names [ShareControlPlugin](../../platforms/paper/src/main/kotlin/ru/h1karo/sharecontrol/paper/ShareControlPlugin.kt). Each enablement creates one Guice injector. `PaperModule` supplies the plugin, server, update adapters and command lifecycles. `RuntimeModule` provides `PluginRuntime`, `CommandsModule` collects command branches and `MessagesModule` provides catalog and rendering services. The runtime starts components in five stages.

| Stage | Work |
| --- | --- |
| `LOAD` | `ConfigurationModule` loads world policies, locales, update settings and contributed catalogs into one snapshot. Invalid startup configuration selects protected block rules, suspends Creative admission and selects English. A broken packaged catalog stops startup. |
| `ASSEMBLE` | `CommandAssemblyLifecycle` resolves the root dispatcher. `BaseCommandsModule` supplies help and version, `BlockMarkCommandsModule` inspect, mark and unmark, `ConfigCommandsModule` reload, `LocaleCommandsModule` locale and `UpdatesModule` update. |
| `REGISTER` | `AccessModule` provides `PaperAccess`. Its `PermissionLifecycle` registers feature contributions, including placement and protection bypass. It owns the active action index and releases newly added nodes in reverse order. The Bukkit registrar checks existing defaults and preserves descriptor permissions. |
| `ATTACH` | World policy attaches Creative admission. Profiles, transfers, block origin, production and update notices each register their own listeners through a separate `ListenerGroup`. The update module also starts enabled background checks. |
| `EXPOSE` | With branches present, `PaperCommandRegistrationLifecycle` opens a reply session and subscribes to Paper’s `LifecycleEvents.COMMANDS`. Each event publishes the same dispatcher under `/sc` and `/sharecontrol` while the session is active. Stopping invalidates the session. |

When checking an action, `PaperAccess` looks up its active registration and verifies the sender kind. Command checks also accept descriptor-only nodes, including update permissions. A failed check carries the provider exception. Command, join and gameplay adapters request a diagnostic before applying the denial. They share a limit of one warning per enablement. Disabled join notices skip permission lookup.

Each feature controls listener order and the cleanup of its own resources. A failed registration also detaches partially installed handlers. Cleanup continues after a failure and preserves secondary exceptions. The runtime stops completed components in reverse order and skips later stages.

The entry point uses `PaperStartup` to resolve and invoke `StartupCompletion` once after both `PluginRuntime.start()` and the first command registration succeed. The first event can be an initial load or a reload. Without command branches, runtime startup alone suffices. Failure during the first deferred publication stops the runtime and preserves cleanup failures on the original exception. Later command reloads do not repeat completion. `ConfigurationModule` supplies the messages implementation, `LocaleStartupCompletion`, which records the English reference through `LocaleMaintenance` and warns on I/O failure. Disable delegates to `PluginRuntime.stop()`.

During `LOAD`, `PaperConfiguration` initializes the active pair without resolving reload subscribers. At command assembly, `ConfigCommandsModule` receives `ReloadConfiguration`. After argument and permission checks, `/sc reload` invokes the same operation as a direct caller. It loads the candidate settings and catalogs, prepares the update schedule, publishes both snapshots through one volatile reference, activates the schedule and then notifies each subscriber in order. A preparation failure retains the old pair and skips notifications. The operation warns once and throws `ReloadConfiguration.RejectedException`, which the command turns into a localized reply. Success returns the catalog warning count. Failures during activation or notification propagate after publication. `ProfileModule.recoverTemporaryItemsOnReload` contributes a `ConfigurationReloadListener` that calls `ProfileTemporaryItems.schedule` for each online player.

## Rule and platform flow

Paper listeners and command adapters collect server facts and convert them into core values. Core operations return typed decisions and reasons. The Paper adapter applies decisions through the server API and coordinates persistence with confirmed world or inventory changes. Paper objects such as `Player`, `Block`, and `ItemStack` stay inside the adapter.

For block placement, record a mark only after the final event outcome accepts the placement and the resulting block matches the operation. A cancelled event leaves the previous world and mark state intact. For mining, keep a mark when another listener cancels the event. Remove it only after the marked block is actually removed. A protected break keeps the block and mark. A permitted dismantle suppresses both drops and experience.

## Module responsibilities and dependencies

Features own their message keys, translations and mappings from outcomes to messages. Server-specific features contribute through Paper modules.

| Module | Responsibility |
| --- | --- |
| `:core` | Owns world and permission contracts, block decisions and mark storage ports, player profiles and transitions, production and transfer rules. Runtime dependencies stay within Kotlin and the JDK. |
| `:paper` | Composes the plugin and implements server access, commands, configuration, event conversion, persistence, message delivery and scheduling. |
| `:command-api` | Shared command contracts and dispatcher for platform-independent branches in `ru.h1karo.sharecontrol.command`. `CommandBranch` describes a feature-owned branch. `CommandContext` checks permissions and accepts `Message` replies. `CommandAuthorizer` sends a denial before protected work can start. `CommandsModule` gathers branches by name. Paper registers the root command only when at least one branch is contributed. |
| `:runtime-api` | Implemented lifecycle contract and coordinator in `ru.h1karo.sharecontrol.runtime`. `RuntimeModule` gathers stage and provider bindings for `LifecycleComponent` contributions and provides `PluginRuntime`. The coordinator resolves each provider at its stage and stops the successfully started instances in reverse completion order on disable or a later resolution or startup failure. Components in the same stage are independent. A component that fails during its own `start` releases resources it acquired before throwing. |
| `:updates` | Owns release metadata, compatible artifact selection, the GitHub release client, and `UpdatesModule`. The module registers its command and lifecycle component and provides their shared check service. The service owns background requests for this enablement. |
| `:messages` | Loads and validates contributed catalogs at startup, selects a template per recipient, determines the prefix and renders plain log text. |

The module builds declare these project edges and principal libraries.

```text
:command-api -> :messages (API), Guice
:runtime-api -> Guice
:messages -> :runtime-api, Guice
:updates -> :messages, :command-api, :runtime-api, Gson, Guice
:paper -> :messages, :core, :command-api, :runtime-api, :updates, Guice, Adventure NBT, Paper API (compile only)
```

The command and runtime modules depend on Guice for multibindings. `:updates` uses Guice to provide its release client as a singleton. Paper composes these modules into one injector per enablement. The root dispatcher invokes the branch registered under the first command argument. Paper creates `CommandContext` from the sender and delegates permission checks and reply delivery through it. A feature module that contributes a command or lifecycle component can be installed in the same injector without adding feature-specific registration code to `ShareControlPlugin`.

In `paper.updates`, `PaperUpdateEnvironment` reads the installed version, JVM feature and Paper build on demand. `PaperBuildCompatibility` ranks tested builds and `PaperUpdatePlatform` adapts settings, timers, joins and server-thread delivery. The feature captures the compatibility inputs before handing them to the background service. Command and lifecycle contributions use the contracts in `:command-api` and `:runtime-api`.

## Current package ownership

Package names below are relative to `ru.h1karo.sharecontrol`. Start in the feature package and follow the binding in the entry point when a contract crosses modules.

| Package | Where to follow the operation |
| --- | --- |
| `command`, `runtime`, `messages` | `command` dispatches and authorizes requests. `runtime` coordinates stages. `messages` validates catalogs, maintains locales and renders messages. |
| `core.access`, `core.context` | Action permissions, world identity and `PlayerMode`. |
| `core.blocks.policy`, `core.blocks.actions` | `BlockRules` owns the mining policy and configured materials. Placement returns the original material denial. Both single-block and bed dismantling return the checked mark. Movement planning and whole-effect and selective destruction decisions use the same origin facts. |
| `core.blocks.marks`, `marks.edit`, `marks.batch` | World positions, mark values and the single-record port are shared by inspection, corrections and conditional batch operations. `CommitBlockMarkBatch` checks eligibility before writing a complete snapshot. |
| `core.profiles` | `ProfileMode` aliases `PlayerMode`. `ProfileRecord` owns record invariants, `ProfileRules` prepares transitions, `PlayerProfiles` stores records and `ProfileAccess` exposes live state. `ProfileState` distinguishes a matching usable profile from an admitted Spectator. `ModeAdmission` and `TransitionOutcome` describe mode changes. |
| `core.restrictions.interaction`, `core.restrictions.transfer` | `Producer` checks mode and profile readiness. `Producer.Decision` carries the permission denial when applicable. `MachineProduction` evaluates block origin independently of player permissions. `Transfer` defines endpoints and operations. `TransferRequest` snapshots grants and decides one participant’s action. |
| `updates`, `updates.guice`, `updates.command`, `updates.lifecycle` | `UpdatesModule` wires manual and automatic checks to one service. `UpdateMessages` owns the shared keys, factories and domain backed by `messages/updates/`. |
| `updates.release` | Release and environment values, product versions, compatibility policies and candidate ranking. |
| `updates.github` | Bounded HTTPS, pagination, strict JSON, uploaded assets and release manifest validation. |
| `paper`, `paper.command`, `paper.delivery` | The plugin and platform bindings sit in `paper`. `paper.command` owns dispatch, sender adaptation and reply sessions. `PaperMessageDelivery` renders for recipients. |
| `paper.command.registration` | The four Paper command modules contribute handlers, permissions and message domains. `CommandAssemblyLifecycle` resolves the dispatcher and `PaperCommandRegistrationLifecycle` publishes the root and alias. |
| `paper.command.blocks` | `PaperBlockTarget` resolves reach, material, ore status and actor. It combines the local vanilla ore classification with the server ore tag. `BlockMarkCommands` handles permission, inspection and replies. `EditTargetMark` selects the expected record and applies a conditional edit. |
| `paper.config` | `PluginConfigurationReader` checks the YAML root, schema and updates. `WorldPoliciesReader` and `LocaleSettingsReader` validate their sections. `PluginSettingsSnapshot` combines `WorldPolicies` (defaults, overrides and Creative admission), `LocaleSettings` and `UpdateSettings`. `PluginConfigurationException` identifies the YAML path. |
| `paper.config.runtime` | Startup recovery, settings and catalog publication, schedule preparation and activation, reload subscriptions. |
| `paper.worldpolicy`, `paper.bootstrap`, `paper.access` | World policy wiring, login admission and saved mode reads, permission registration and lookup. |
| `core.profiles.inventory` | `InventorySnapshot` preserves nullable slots and experience. `ItemData` owns encoded item bytes and `EffectSnapshot` holds saved potion effects. These values have no dependency on profile storage or transitions. |
| `paper.context`, `paper.storage` | `GameMode.playerMode()` maps all four modes. The profile and block mark codecs share strict UTF-8 decoding. Each format owns its framing, bounds, version codes and error classification. |
| `paper.event.profiles` | `ProfileModule` wires the profile adapters. `ProfileLifecycle` registers listeners and clears reservations on shutdown. `ProfileDeathListener` coordinates temporary inputs, restores experience and effects and resumes admission. |
| `paper.event.profiles.access` | `ProfileActionGuard` checks readiness for item, world and block actions. It shares the Creative world rule with admission. `ProfileItemGuard` and `ProfileWorldGuard` enforce the decision on events. `ProfileInventoryUses` reserves a player session until tick end or shutdown and records conflicting switch attempts. |
| `paper.event.profiles.admission` | `ProfileModeListener` pairs decisions with events. `ProfileAdmission` resumes login after join or respawn. `ModeRequests` distinguishes login, world fallback, ordinary and quarantine requests. `LoginAdmission` checks personal alternatives and defers refusal through death. `ProfileMessages` owns the profiles message domain. |
| `paper.event.profiles.transition` | `ProfileCoordinator` owns the switch from preparation to completion. `ProfileSession` tracks one live player and checkpoints records. `ProfileReconciliation` validates the journal against `LiveProfile` before applying or confirming a target. |
| `paper.event.profiles.temporary` | `TemporaryProfileInventory` captures personal slots and handles reentrant clearing and rollback. `ProfileTemporaryItems` owns active views, scheduled restores and inventory rollback. |
| `paper.storage.profiles` | `TemporaryItemStore` manages profile queues and manual archives. `ProtectedProfileDeath.kt` owns the raw experience marker. `PaperPlayerProfiles` and `PlayerProfileCodec` handle player records. `PlayerFiles` bounds each read. `SavedPlayerMode` tries offline identity and backups only on absence. `SavedPlayerEvidence` compares markers in one primary snapshot. `PlayerStorageDiagnostics` limits repeated warnings by player, operation, cause and rollback failure for one minute. |
| `paper.blocks` | During ATTACH, `BlockOriginLifecycle` starts the movement journal before registering placement, mining, bed refund, movement and transformation listeners. On shutdown or failed attachment it detaches listeners, finishes local changes under journal protection and then clears the in-memory journal. Unresolved records remain in chunk storage. |
| `paper.blocks.effects` | `BlockEffectOriginReader` reads pending positions, loaded chunks and both bed records. Whole-effect decisions ignore positions outside world height. `ExplosionListener` checks the final list at MONITOR and treats those positions as unavailable during selective filtering. `BlockTransformationGuard` checks final growth targets separately. |
| `paper.blocks.movement` | `PistonListener` tracks physics vetoes and restores unchanged actuators after cancellation. `PistonMovement` compares the original plan with the final event before journaling. `PistonMovementSafety` checks neighboring supports and `PistonIntentBuilder` predicts the actuator and payload states. |
| `paper.blocks.movement.journal` | `MovementIntent` owns ordered snapshots. `MovementCodec` validates version 1 records. `MovementJournal` confirms PDC writes, loads entries, reads live blocks and retries. `SettleBlockMovement` recognizes cancellation and completed transfers before attempting a conditional batch. The journal removes only settled entries. |
| `paper.blocks.placement`, `placement.items` | `BlockPlacementListener` and multipart placement share one `PlacementItemUses` per attachment. The tracker, interaction and debit attempt use the same `PlacementItemChecks` resolved by `PaperPlacementItemChecks` at startup. Native identity and pre-use value equality are separate checks. The tracker removes dispatch state before deferred work settles the captured attempt. |
| `paper.blocks.beds`, `beds.refunds` | `BedStructure` describes the pair. `BedOriginReader` checks both records for mining, interaction and movement. A pending half blocks use even when inspection finds no marks. Placement hands recorded debits and confirmed rollbacks to `SaveBedRefund` using one `PendingBedRefund` identity. Delivery can finish after the block reservation ends. |
| `beds.refunds.processing` | `BedRefundListener` forwards joins and periodic retries. `BedRefundQueue.load` recovers external debts before registration. The queue checks the recipient and owns retries and suspension. Closing stops delivery while final placement settlement can still publish a debt. `BedRefundDelivery` selects a slot, saves one item and its receipt together, and rolls back an unconfirmed credit. A retry reconciles an existing receipt. Only after confirmation and external removal does the queue retire the debt and request player evidence cleanup. |
| `beds.refunds.storage` | `BedRefundStore` preserves world rollback and placement proofs. `BedRefundEvidence` checks player debit and due markers. `BedRefundSaves` uses primary snapshots and defers read diagnostics through nested operations. `BedRefundLog` holds reentrant warnings while a slot is provisional. |
| `beds.refunds.codec` | The version 3 record and version 1 receipt share mode codes but validate original hand and credited storage slots separately. |
| `paper.blocks.mining` | `BlockMiningListener` tracks reward suppression and removal confirmation for a single break. `BedBlockMining` captures both states before the permission callback. Each attempt restores its own remaining targets or clears only the dismantled revision through `BedMarkCleanup`. |
| `paper.blocks.position` | Converts world-scoped block coordinates to chunk indices using floor division. Loaded-only checks keep probes from loading neighboring chunks. |
| `paper.blocks.changes.reservations`, `changes.events`, `changes.recovery` | `PendingBlockChanges` reserves positions and holds tickets on the original world. `BlockEventVeto` remembers the first dispatch result. Placement and mining share conditional mark cleanup and block restoration. `PendingBlockLookup` combines local work and the journal for commands, machines, edits and new reservations. |
| `paper.blocks.marks`, `marks.chunk` | `PaperBlockMarks` handles single records and checks pending edits. `PaperBlockMarkBatches` validates complete snapshots independently so the journal can settle its own reserved positions. Both adapters share the chunk key, codec and record access. Live block data identifies current shapes. Stored chest and piston keys alone cannot rule out a multi-position object. |
| `paper.blocks.diagnostics` | Bounds recurring mark, ticket and journal reports while retaining technical causes and rollback failures in logged exceptions. |
| `paper.event.restrictions` | `ProductionModule` contributes permissions and notices. `ProductionLifecycle` attaches item, entity, leash and machine listeners in that order. |
| `paper.event.restrictions.production` | `ProductionGuard` revalidates the actor after permission lookup. Each successful `authorizeAndReserve` holds the inventory until tick end, even after a later refusal. `MachineActions` and item handlers share `ProductionOrigins` for mark, pending change and loaded chest checks. |
| `production.entities` and `production.items` | Entity and leash handlers classify contact. `ItemActions` filters reviewed placements. `ItemUse` checks block activation before item fallback. `ItemTargets` resolves spawner and portal positions. `BookshelfInput` translates Paper hits to shelf slots. |
| `paper.event.restrictions.transfer` | `TransferModule` wires menu and item listeners. `TransferAccess` checks both participants before permissions and revalidates their profiles, modes and world after callbacks. Only the initiating Spectator can view storage without a playable profile. `MenuListener` translates events with `MenuTransfer`. One `ActiveMenus` instance owns dispatch state, view identity, crafter checks and deferred closes. `TransferLifecycle` clears it on detach. |

## Commands and permissions

`PaperCommands` combines the Paper branches in module order with the shared `RootCommand` branches, including update. Both use `CommandTable` to validate and retain an ordered snapshot. Assembly rejects conflicting names before publication. One Paper registration exposes `sc` and its alias `sharecontrol`. `paper.lifecycle.PaperStartup` coordinates the first publication with runtime startup. Stopping invalidates the registration session, including queued replies and obsolete publication callbacks.

`PaperCommandContext` checks access and delivers to the original sender using the active catalog and recipient language at delivery. The block registration passes a separate target lookup to the authorized handler. Other branches can execute without resolving a target.

The Paper dispatcher routes `/sc inspect` to the block handler. Paper checks `sharecontrol.command.inspect` before looking up the player's crosshair target or reading the mark. The command passes the block's world, position, and material to the inspection operation. Its result distinguishes a mark, no mark, a material mismatch, and unavailable data. The platform also handles the no-player and no-target cases.

`/sc update check` checks `sharecontrol.command.update-check` before obtaining the server environment or requesting a check. The feature passes a message key and literal values back through the command context when the check completes.

Core defines gameplay permissions and defaults. Paper command modules also contribute action permissions. Paper resolves the actual grant through `CommandContext` or its event adapter. Check permission before target lookup, state reads, cache access, or any service with side effects. Inspection, mark editing, protected-break bypass, update checks, and update notifications have separate permissions. A denied request sends one chat reply and returns `CommandAuthorizer.Result.Denied` without calling the protected operation. An allowed request returns its value in `CommandAuthorizer.Result.Allowed`.

## Messages and output

`Message.Cause` and `Message.Channel` describe the reply. `MessageSnapshotProvider` supplies the current `MessageCatalogSnapshot`, which applies `LocaleSettings.Mode` and selects the template. `ReferenceTemplate` and `MessageService` share the placeholder grammar in `TemplateSyntax.kt`. `ResolvedMessage` renders plain text.

`messages.guice.MessagesModule` provides the renderer and `messages.catalog.MessageCatalogStore` for configuration. In the catalog package, `BundledCatalogReader` validates the packaged reference and translations. At startup `ShippedCatalogExporter` publishes missing files. `InstalledCatalogReader` scans again so a file created during export wins over packaged fallback. The properties decoder in `catalog.properties` keeps physical spans and preserves malformed bytes when editing readable entries.

`EntryAssessment` groups translations by full key and records duplicates, problems and omissions. Within each file, runtime diagnostics start with entries whose keys could not be decoded. Present keys follow in order of first appearance, then missing keys in reference order. The `messages.maintenance` package sorts present and missing keys separately and uses history to distinguish additions and removals. A readable value with incorrect arguments can appear in review, but cannot be approved or used for delivery. `LocaleCommandsModule` parses the request before authorization and resolves `LocaleMaintenance` only for an allowed action.

`LocaleMaintenance` serializes checks, sync, approval and startup history updates on the same instance. Approval compares the reference and local value and reports success only after writing history. The `history` package owns reference snapshots, metadata and fingerprints. `LocaleCatalogSync` verifies edits before `files/LocaleFilePublication.kt` publishes the result. Maintenance leaves the active snapshot unchanged until reload or restart.

`CommandContext.reply(Message)` carries the feature key, named arguments, cause and channel. Paper schedules off-thread replies on the server thread and checks the plugin session and recipient before delivery. Only then does it read the player's current locale and resolve the message against the active catalog. A successful reload therefore uses the new translation for its own reply. A rejected reload retains the previous translation.

For chat, action bars and broadcasts, Paper normalizes catalog formatting codes and deserializes the template with Adventure. It replaces named arguments in one pass over the styled component tree. Values inherit the surrounding style and remain literal. The shared `:messages` module strips template formatting for logs and preserves raw values.

Select the installed language once per recipient using the configured mode, client locale and player default. Console and service logs use the configured console language. A defective entry in the selected file falls back directly to packaged English. Broadcasts resolve each recipient separately.

Standalone chat notices and command permission denials receive one ShareControl prefix. Ordinary command replies and default action-bar output are unprefixed. Operational logs identify the plugin through its named logger. Paper delivers formatted results through Adventure. Other adapters can use their native text API.

## State and asynchronous work

For single-position writes, `BlockMarks.Expected.Absent` requires a confirmed empty record. A replacement or removal compares the complete previous mark, including attribution and any revision, even for an unchanged edit. Paper checks the live material for placement and moderation. Cleanup after confirmed removal checks the record independently of the current block. A reservation, changed material or changed mark raises `BlockMarkConflictException`. Only storage unavailability triggers a cleanup retry. Failed writes retain their original cause and any rollback failure.

On Paper, block marks are stored with chunks in PDC. Inactive player profiles and transition state are stored with players in PDC. Minecraft owns the active inventory. PDC access and codecs stay in `:paper`. Core ports distinguish a successfully read empty position from unavailable or unknown-format data. Preserve records that cannot be interpreted. Stop any resource-granting action that depends on them.

The runtime lifecycle coordinator owns start and stop calls for registered components. Registered components are independent at this level. Guice multibinding iteration order does not define feature startup order. A feature lifecycle component owns its feature's scheduled work and cancels it during stop. Guice modules only declare bindings and contributions. They do not perform I/O, register listeners, or start jobs while constructing the object graph. When startup ordering is required inside a feature, that feature's lifecycle component performs the dependent steps itself.

`GitHubReleaseClient` reads up to ten pages through `GitHubTransport`. Each candidate carries its tag and a deferred manifest read. Selection orders all stable tags before opening any manifest. `ReleaseManifestReader` checks the marker, digests, version and uploaded artifacts. Invalid evidence stops selection. A valid incompatible release allows fallback within the 25-manifest budget. A unique best match leaves older manifests unread. The update service performs network I/O off the game thread and shares the in-flight request for matching selection inputs. `UpdatesLifecycle` owns automatic checks and cancellation. Paper supplies server-thread timer and join registrations. A validated change of refresh settings replaces the schedule and invalidates pending and completed results. The join handler checks permission before reading the completed result for the full selection input. A cache miss starts no request. Async work passes detached values and returns delivery to the Paper scheduler, which checks plugin and recipient state before sending. ShareControl selects and reports compatible files. The server owner's update process manages installation and restart.

## Paper qualification

The [suite launchers](../../qualification/README.md) select ports, actors, world settings, restart phases and required observations. [Environment setup](../../qualification/environment.sh) verifies the candidate, distribution, runtime and supplied EULA. [Process management](../../qualification/processes.sh) owns the server and actor timeouts, marker waits and cleanup. Movement accepts exit 73 only at its deliberate crash boundary. The block benchmark restores the same stopped snapshot for the run with ShareControl after its plugin-free control.

[QualificationBlocks](../../qualification/blocks/QualificationBlocks.java) orders mining, piston, explosion and measurement scenarios. They share the world, actors, tick scheduling and mark fixtures through [BlockFixture](../../qualification/blocks/BlockFixture.java). TNT checks identify the spawned entity at LOWEST before inspecting cancellation and settled blocks on a later tick. [MessagesProbe](../../qualification/messages/MessagesProbe.java) drives live reloads and delegates catalog upgrades, Paper delivery and controlled updates. Each update case owns a [typed platform](../../qualification/messages/ControlledUpdatePlatform.java) with a separate delivery queue and registration handles.

## Release verification and promotion

[The Paper verifier](../../scripts/release/check-paper.mjs) selects builds and owns their temporary directories. [Process supervision](../../scripts/release/paper-process.mjs) waits for exit and enforces the deadline. The signal parser validates the runtime, build and plugin lifecycle before the verifier records evidence.

[Adapter checks](../../.github/workflows/check-adapters.yml) produce a JAR, server evidence and a [validated manifest](../../.github/scripts/release/manifest.mjs) per adapter. The [synthetic rehearsal](../../.github/scripts/release/fixtures/rehearsal.mjs) supplies a separate single-version catalog to the same generator and exercises the Kotlin selector against sample bytes.

[Candidate verification](../../.github/scripts/release/candidate.mjs) binds the workflow run, tag, commit and download inventory. [Download preparation](../../.github/scripts/release/downloads.mjs) checks the files and assembles checksums, the combined manifest and the ordered asset list. The [qualification report](../../qualification/report.mjs) and [protected promotion](../../.github/scripts/release/promotion.mjs) each write missing companions after validation. Promotion rechecks the approved candidate and controls the stable tag. The [publisher](../../.github/scripts/release/publish.mjs) reconciles remote assets and publishes the verified draft. See the [release procedure](../development/build-and-release.md#retrieve-a-candidate) for workflow compatibility and recovery.
