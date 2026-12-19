---
{
  "routing": "Startup, shutdown, reload, background work, update requests or their cache",
  "scope": {
    "paths": [
      "**/src/**/{init,scheduler,updater}/**",
      "**/src/**/updates/**",
      "runtime-api/**",
      "updates/**",
      "**/src/**/ShareControlPlugin.kt"
    ],
    "contentPaths": ["**/src/**/*.{kt,java}"],
    "content": [
      "\\b(?:JavaPlugin|onEnable|onDisable|BukkitScheduler|ScheduledTask|AsyncScheduler|UpdateService|ReleaseClient)\\b"
    ]
  }
}
---
# Lifecycle and Updates

Paper creates one Guice injector per enablement and delegates startup and shutdown to `PluginRuntime`. The configuration lifecycle publishes the settings during `LOAD`. The world-policy lifecycle attaches Creative admission during `ATTACH`. Verify the actual entry point and lifecycle in the [code map](../metadata/20-code-map.md).

- Verify startup and clean shutdown on the exact target Paper 26.3 build with Java 25. The initial startup check covers the loadable entry point and descriptor. Do not infer command, configuration, listener, or gameplay behavior that is not present in source.
- When settings and catalogs are introduced, validate them before registering listeners, commands, and jobs. During `reload`, parse and validate candidate values before replacing the active set. On failure, retain the previous settings and data. A later successful call must leave exactly one registration for each handler. [Release criteria](../../docs/release/criteria.md)
- When version checks are implemented, run network requests with timeouts off the game thread. Share an in-flight fetch for matching compatibility inputs between scheduled and authorized manual checks. Pass values and a reply address into the asynchronous part of a command. The platform handles delivery, taking recipient departure and plugin shutdown into account. If the source is unavailable, protection of the game world continues to work.
- If update checks are introduced, distinguish the current version, a compatible update, the absence of a suitable file, and a source failure. Selection considers platform, game, JVM, and release channel. Check notification permission before reading cached state. A cache miss must not start a network request from a join event. Installation of a new file remains with an external server-owner manager. Follow the module boundaries in the [architecture](../../docs/architecture/README.md).

## Failures and background work

- At the boundary that handles a failure, record enough context for the administrator to distinguish its cause. Use the plugin's server logger. Preserve the cause and avoid logging the same exception again in each caller. Player replies and operational logs have different audiences.
- Before adding a thread, timer, executor, scheduled task, coroutine, or other background job, identify its lifecycle owner, shutdown or cancellation path, failure handling, and deterministic test seam. Keep server API access on its required server thread. Pass immutable values or stable identifiers across the asynchronous boundary, then return to the platform scheduler for server-bound delivery. Tests should cover cancellation or shutdown and prevent a delayed result from reaching an invalid recipient.
