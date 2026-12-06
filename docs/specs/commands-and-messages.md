# Commands and messages

Players and the server console can use either `/sc` or `/sharecontrol` with these subcommands.

| Subcommand | Reply | Permission | Default |
| --- | --- | --- | --- |
| `help` | Command syntax | `sharecontrol.command.help` | Everyone |
| `version` | Installed ShareControl version | `sharecontrol.command.version` | Everyone |
| `inspect` | Read the target's origin and break policy | `sharecontrol.command.inspect` | Operators |
| `mark` | Record Creative origin on one eligible target | `sharecontrol.command.mark` | Operators |
| `unmark` | Remove the target's origin record | `sharecontrol.command.unmark` | Operators |
| `update check` | Outcome of a compatible release check | `sharecontrol.command.update-check` | Operators |

Each permission can be granted or denied independently. A known command remains available for parsing when permission is denied. Its handler sends one localized denial before looking up protected state or starting a check. Startup also runs an update check and records its result in the plugin log. [Update selection](update-selection.md)

Set `server-locale` in `plugins/ShareControl/config.yml` to choose the console language and player fallback, for example `ru-RU`. The default is `en`.

For Norwegian, both `server-locale: no` and `server-locale: 'no'` work. Console replies fall back to English when a Norwegian translation is unavailable.

Each player receives the first available translation for the requested key in their exact locale, their base language, the configured server locale, its base language, or English, in that order. Console replies start with the server locale. Broadcasts use each recipient’s language.

Ordinary replies contain no prefix. Permission denials and standalone chat notices begin with `[ShareControl]` once. Action-bar messages have no prefix by default. The named plugin logger identifies the source of log messages. Names and other substituted values appear literally, including formatting syntax. Chat and action-bar replies display a section sign (`§`) inside an argument as the six characters `\u00A7`, so a value such as `A§aB` appears as `A\u00A7aB`. Log messages preserve the original value.

Catalog authors can color template text with the legacy codes `&0` through `&9` and `&a` through `&f`. Codes `&k` through `&o` apply text styles and `&r` resets the style. Codes are case-insensitive. For example, `&7Version: &9{version}&7.` shows the version in blue and the period in gray. A value containing `&a` displays those two characters in the style set by the template. Log entries omit template formatting.

Each feature declares its message keys and the arguments each key expects. At startup, ShareControl checks both UTF-8 catalogs and any regional overrides against that declaration. Regional overrides use well-formed BCP 47 tags with English (`en`) or Russian (`ru`) as their base language. Each translation must contain text or a named argument. Whitespace and formatting codes alone are invalid. Within a feature, each tag must produce a distinct Java `Locale.toLanguageTag()` value when compared without regard to case. Resource filenames use the spelling declared by the feature. A duplicate key, missing required translation, incorrect argument or malformed Unicode escape in a value reports the catalog path and key. If a value contains invalid UTF-8 bytes, the diagnostic includes the key when it can be decoded. Restart the server to load catalogs.
