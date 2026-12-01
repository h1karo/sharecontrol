# Commands and messages

Players and the server console can use either `/sc` or `/sharecontrol` with these subcommands.

| Subcommand | Reply | Permission | Default |
| --- | --- | --- | --- |
| `help` | Command syntax | `sharecontrol.command.help` | Everyone |
| `version` | Installed ShareControl version | `sharecontrol.command.version` | Everyone |
| `update check` | Outcome of a compatible release check | `sharecontrol.command.update-check` | Operators |

Each permission can be granted or denied independently. A known command remains available for parsing when permission is denied. Its handler sends one localized denial before looking up protected state or starting a check. Startup also runs an update check and records its result in the plugin log. [Update selection](update-selection.md)

Set `server-locale` in `plugins/ShareControl/config.yml` to choose the console language and player fallback, for example `ru-RU`. The default is `en`.

Each player receives the first available translation for the requested key in their exact locale, their base language, the configured server locale, its base language, or English, in that order. Console replies start with the server locale. Broadcasts use each recipient’s language.

Ordinary replies contain no prefix. Permission denials and standalone chat notices begin with `[ShareControl]` once. Action-bar messages have no prefix by default. The named plugin logger identifies the source of log messages. Names and other substituted values appear literally, including formatting syntax.

Features supply UTF-8 catalogs with matching English and Russian keys and named arguments. Startup reports a catalog path and offending key for duplicate keys, missing translations or inconsistent arguments. Restart the server to load catalogs.
