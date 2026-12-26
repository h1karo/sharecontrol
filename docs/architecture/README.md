# Architecture

ShareControl is designed for shared worlds where Creative builders and Survival players play together. The rules must keep Creative-supplied resources from entering Survival while preserving ordinary gameplay. Module and package descriptions define ownership. Passing the [release criteria](../release/criteria.md) establishes implementation and support evidence. The [roadmap](../../ROADMAP.md) owns platform and game-version support order.

## Build and startup boundary

Platform-independent Gradle projects live at the repository root. The current `:core`, `:command-api`, `:runtime-api`, `:messages`, and `:updates` projects live alongside each other. Server adapters live under `platforms/`, starting with `:paper` in `platforms/paper/`. The [product specifications](../specs/README.md) define the behavior shared across adapters.

The current build includes `:core`, `:command-api`, `:runtime-api`, `:messages`, `:updates`, and `:paper`, using Kotlin/JVM, the Gradle Wrapper, and JDK 25. The Paper entry point creates one Guice injector per enablement from the platform, runtime, command, and feature modules. It delegates startup and shutdown to `PluginRuntime`. `PaperModule` supplies the `JavaPlugin` and `Server` bindings. Paper registers one dispatcher under `/sc` and `/sharecontrol`. Base commands contribute help and version, and `:updates` contributes update. Paper 26.3 is the first server target.

`ConfigurationModule` loads world settings and message catalogs together. World policy, block listeners and locale selection read the current immutable snapshot, which `/sc reload` can replace as a unit. Invalid startup configuration selects protected block rules, suspends Creative admission and selects English. `WorldPolicyModule` provides the shared Paper access service and registers Creative admission. [World policy](../specs/world-policy.md)

`UpdatesModule` contributes the `update` command branch and `UpdatesLifecycle`. Both use the same asynchronous check service. Paper supplies the running server and plugin versions and its plugin logger. [Update selection](../specs/update-selection.md)

Startup proceeds through four stages. During `LOAD`, the configuration loader validates the bundled catalogs and publishes the initial settings and message snapshot. During `ASSEMBLE`, Paper resolves the singleton command dispatcher and its branches. During `ATTACH`, world policy and block origin register their permissions and listeners, and updates registers join notices and starts any enabled background checks. During `EXPOSE`, Paper registers the command and opens its reply session. A broken packaged catalog prevents branch construction, an assembly failure prevents attachment, and an attachment failure prevents command publication.

The release-selection milestone adds `:updates` without changing the gameplay milestone. The first server check loads the packaged plugin on the selected Paper 26.3 build with Java 25 and confirms clean shutdown. The first gameplay milestone follows that bootstrap. It adds Creative block marks, the two marked-block break policies, persisted inspection through `/sc inspect`, and the storage and rule code needed for those outcomes. Later milestones add structure integrity, profile transitions, restrictions and other gameplay policies.

## Rule and platform flow

Paper listeners and command adapters collect server facts and convert them into core values. Core operations return typed decisions and reasons. The Paper adapter applies decisions through the server API and coordinates persistence with confirmed world or inventory changes. Paper objects such as `Player`, `Block`, and `ItemStack` stay inside the adapter.

For block placement, record a mark only after the final event outcome accepts the placement and the resulting block matches the operation. A cancelled event leaves the previous world and mark state intact. For mining, keep a mark when another listener cancels the event. Remove it only after the marked block is actually removed. A protected break keeps the block and mark. A permitted dismantle suppresses both drops and experience.

## Module responsibilities and dependencies

The current project set contains `:core`, `:command-api`, `:runtime-api`, `:messages`, `:updates`, and `:paper`. The first gameplay milestone extends `:core` and `:paper` with block-mark behavior and inspection. The reusable command and lifecycle contracts are implemented now, while feature behavior remains in its owning module. The `:updates` project owns compatible release selection, the GitHub release client, command handling, background refresh, join notices and their Guice bindings. The shared `:messages` module validates and renders catalogs contributed by features. Features own their message keys, translations, and mapping from feature outcomes to messages.

| Module | Responsibility |
| --- | --- |
| `:core` | Owns world identity, block policies, material eligibility and action permission contracts. Later gameplay features add storage contracts and operation results. Its runtime dependencies stay within Kotlin and the JDK. |
| `:paper` | Implemented composition root and Paper adapter. The entry point installs platform, command, and lifecycle modules, starts `PluginRuntime`, and stops it at shutdown. `PaperModule` binds the plugin and server. Paper also owns platform command registration, sender adaptation, permission lookup, event conversion, configuration, world access, PDC codecs, message delivery, and server-thread scheduling as those features are added. |
| `:command-api` | Implemented shared command contracts and `/sc` root dispatcher in `ru.h1karo.sharecontrol.command`. `CommandBranch` describes a feature-owned branch. `CommandContext` checks permissions and accepts `Message` replies. `CommandAuthorizer` sends a denial before protected work can start. `CommandsModule` gathers branches by name. Paper registers the root command only when at least one branch is contributed. |
| `:runtime-api` | Implemented lifecycle contract and coordinator in `ru.h1karo.sharecontrol.runtime`. `RuntimeModule` gathers stage and provider bindings for `LifecycleComponent` contributions and provides `PluginRuntime`. The coordinator resolves each provider at its stage and stops the successfully started instances in reverse completion order on disable or a later resolution or startup failure. Components in the same stage are independent. A component that fails during its own `start` releases resources it acquired before throwing. |
| `:updates` | Owns release metadata, compatible artifact selection, the GitHub release client, and `UpdatesModule`. The module registers its command and lifecycle component and provides their shared check service. The service owns background requests for this enablement. |
| `:messages` | Loads and validates contributed catalogs at startup, selects a template per recipient, determines the prefix and renders plain log text. |

The implemented dependency graph is:

```text
:command-api -> :messages (API), Guice
:runtime-api -> Guice
:messages -> :runtime-api, Guice
:updates -> :messages, :command-api, :runtime-api, Gson, Guice
:paper -> :messages, :core, :command-api, :runtime-api, :updates, Guice, Paper API
```

The command and runtime modules depend on Guice for multibindings. `:updates` uses Guice to provide its release client as a singleton. Paper composes these modules into one injector per enablement. The root dispatcher invokes the branch registered under the first command argument. Paper creates `CommandContext` from the sender and delegates permission checks and reply delivery through it. A feature module that contributes a command or lifecycle component can be installed in the same injector without adding feature-specific registration code to `ShareControlPlugin`.

Paper supplies a platform-neutral update environment. The feature captures the compatibility inputs before handing them to the background service. Command and lifecycle contributions use the contracts in `:command-api` and `:runtime-api`.

## Current package ownership

The implemented foundation uses these Kotlin package names:

```text
command-api: ru.h1karo.sharecontrol.command
runtime-api: ru.h1karo.sharecontrol.runtime
updates:     ru.h1karo.sharecontrol.updates and ru.h1karo.sharecontrol.updates.guice
paper:       ru.h1karo.sharecontrol.paper
```

The `:core` project includes the `access`, `blocks`, and `context` packages. World-policy wiring and lifecycle belong to `ru.h1karo.sharecontrol.paper.worldpolicy`. Paper-specific code stays under `ru.h1karo.sharecontrol.paper`; feature-specific command and lifecycle behavior stays in that feature's Gradle project and package.

## Commands and permissions

The first gameplay milestone exposes `/sc inspect` through Paper and the shared root dispatcher. Paper checks `sharecontrol.command.inspect` before looking up the player's crosshair target or reading the mark. The command passes the block's world, position, and material to the inspection operation. Its result distinguishes a mark, no mark, a material mismatch, and unavailable data. The platform also handles the no-player and no-target cases.

`/sc update check` checks `sharecontrol.command.update-check` before obtaining the server environment or requesting a check. The feature passes a message key and literal values back through the command context when the check completes.

As gameplay is implemented, the permission catalog in `:core` names actions and their defaults. Paper resolves the actual grant through `CommandContext` or its event adapter. Check permission before target lookup, state reads, cache access, or any service with side effects. Inspection, mark editing, protected-break bypass, update checks, and update notifications have separate permissions. A denied command returns a typed result for the required denial formatting. Its operation remains uncalled.

## Messages and output

`CommandContext.reply(Message)` carries the feature key, named arguments, cause and channel. Paper schedules off-thread replies on the server thread and checks the plugin session and recipient before delivery. Only then does it read the player's current locale and resolve the message against the active catalog. A successful reload therefore uses the new translation for its own reply. A rejected reload retains the previous translation.

For chat, action bars and broadcasts, Paper normalizes catalog formatting codes and deserializes the template with Adventure. It replaces named arguments in one pass over the styled component tree. Values inherit the surrounding style and remain literal. The shared `:messages` module strips template formatting for logs and preserves raw values.

Select the installed language once per recipient using the configured mode, client locale and player default. Console and service logs use the configured console language. A defective entry in the selected file falls back directly to packaged English. Broadcasts resolve each recipient separately.

Standalone chat notices and command permission denials receive one ShareControl prefix. Ordinary command replies and default action-bar output are unprefixed. Operational logs identify the plugin through its named logger. Paper delivers formatted results through Adventure. Other adapters can use their native text API.

## State and asynchronous work

On Paper, block marks are stored with chunks in PDC. Inactive player profiles and transition state are stored with players in PDC. Minecraft owns the active inventory. PDC access and codecs stay in `:paper`. Core ports distinguish a successfully read empty position from unavailable or unknown-format data. Preserve records that cannot be interpreted. Stop any resource-granting action that depends on them.

The runtime lifecycle coordinator owns start and stop calls for registered components. Registered components are independent at this level. Guice multibinding iteration order does not define feature startup order. A feature lifecycle component owns its feature's scheduled work and cancels it during stop. Guice modules only declare bindings and contributions. They do not perform I/O, register listeners, or start jobs while constructing the object graph. When startup ordering is required inside a feature, that feature's lifecycle component performs the dependent steps itself.

The current `GitHubReleaseClient` applies request limits and timeouts while selecting a compatible release. The update service performs network I/O off the game thread and shares the in-flight request for matching selection inputs. `UpdatesLifecycle` owns automatic checks and cancellation. Paper supplies server-thread timer and join registrations. A validated change of refresh settings replaces the schedule and invalidates pending and completed results. The join handler checks permission before reading the completed result for the full selection input. A cache miss starts no request. Async work passes detached values and returns delivery to the Paper scheduler, which checks plugin and recipient state before sending. ShareControl selects and reports compatible files. The server owner's update process manages installation and restart.
