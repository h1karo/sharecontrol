---
{
  "routing": "Command input, permissions, catalogues, formatting or message delivery",
  "scope": {
    "paths": [
      "**/src/**/{command,commands,access,delivery}/**",
      "**/src/main/resources/messages/**",
      "**/src/main/resources/{plugin,paper-plugin}.yml",
      "command-api/**",
      "messages/**",
      "platforms/paper/src/main/kotlin/**/{command,access,delivery}/**",
      "core/src/main/kotlin/**/access/**",
      "platforms/paper/src/main/resources/messages/**"
    ],
    "contentPaths": ["**/src/**/*.{kt,java}"],
    "content": [
      "\\b(?:CommandSender|SimpleCommand|BasicCommand|InspectCommandHandler|sharecontrol\\.command\\.(?:inspect|update-check)|Component|Audience|Locale)\\b"
    ]
  }
}
---
# Commands, Permissions, and Messages

The bootstrap registers `/sc` when at least one feature contributes a command branch. The update feature contributes the `update` branch. The first gameplay milestone adds `/sc inspect` through `:paper`. Follow the [architecture](../../docs/architecture/README.md) and [release criteria](../../docs/release/criteria.md) for stage ownership. Features contribute their own handlers through `:command-api`. Paper adapts senders and delivers results. Trace each implemented registration, input, handler, and response path through the current source.

- Check permission for an action before target lookup, state reads, and service calls. A denied inspection leaves target lookup and mark access uncalled. A denied update check leaves its service and cache untouched. Use one permission for a command and any alternate entry into the same operation. Keep separate permissions for distinct operations as defined in the [permission design](../../docs/architecture/README.md).
- Keep input for a known command available to the common handler when the user should receive a localized denial. To verify it, run the real command as a player without permission and check that one response was sent and the operation stopped.
- Format a completed result for its cause and output channel. Follow the selected architecture for prefixes, localized denials, action-bar output, and operational logs.
- When localization is part of the selected stage, keep required keys and argument names aligned between catalogs. Select each recipient's language through the configured locale rules. Pass user input as text values. [Release criteria](../../docs/release/criteria.md)
- When a command alias or permission node changes, include platform registrations and alternate entry points such as inspection tools in the [consumer check](60-change-workflow.md).
