# Commands and messages

Players and the server console can use either `/sc` or `/sharecontrol` with these subcommands.

| Subcommand | Reply | Permission | Default |
| --- | --- | --- | --- |
| `help` | Command syntax | `sharecontrol.command.help` | Everyone |
| `version` | Installed ShareControl version | `sharecontrol.command.version` | Everyone |
| `reload` | Apply settings and translations together | `sharecontrol.command.reload` | Operators |
| `inspect` | Read the target's origin and break policy | `sharecontrol.command.inspect` | Operators |
| `mark` | Record Creative origin on one eligible target | `sharecontrol.command.mark` | Operators |
| `unmark` | Remove the target's origin record | `sharecontrol.command.unmark` | Operators |
| `update check` | Outcome of a compatible release check | `sharecontrol.command.update-check` | Operators |

Each permission can be granted or denied independently. A known command remains available for parsing when permission is denied. Its handler sends one localized denial before looking up protected state or starting a check. Startup also runs an update check and records its result in the plugin log. [Update selection](update-selection.md)

## Selecting a language

In `plugins/ShareControl/config.yml`, configuration version 1 uses the following defaults.

```yaml
locale:
  console: en
  default: en
  mode: auto
```

With `auto`, players use an installed exact client tag, then its base language, then the configured default. With `force`, every player uses the configured default. Console senders and service logs use `locale.console`. Each broadcast recipient gets their own language. Configured tags also match exact then base. An unavailable configured language produces a diagnostic and uses packaged English. Both bare and quoted Norwegian `no` are valid. Paper 26.3 can report `en-US` before a client supplies language information. ShareControl treats that value as English, just as it does for a client configured for `en-US`.

After selecting a language, a missing or defective entry in that file renders from the packaged English reference. Other valid translations in the file stay active. An unreadable file falls back across all domains.

Ordinary replies contain no prefix. Permission denials and standalone chat notices begin with `[ShareControl]` once. Action-bar messages have no prefix by default. The named plugin logger identifies the source of log messages. Names and other substituted values appear literally, including formatting syntax. Chat and action-bar replies display a section sign (`§`) inside an argument as the six characters `\u00A7`, so a value such as `A§aB` appears as `A\u00A7aB`. Log messages preserve the original value.

Catalog authors can color template text with the legacy codes `&0` through `&9` and `&a` through `&f`. Codes `&k` through `&o` apply text styles and `&r` resets the style. Codes are case-insensitive. For example, `&7Version: &9{version}&7.` shows the version in blue and the period in gray. A value containing `&a` displays those two characters in the style set by the template. Log entries omit template formatting.

Each feature declares its message keys and the arguments each key expects. At startup, ShareControl checks both UTF-8 catalogs and any regional overrides against that declaration. Regional overrides use well-formed BCP 47 tags with English (`en`) or Russian (`ru`) as their base language. Each translation must contain text or a named argument. Whitespace and formatting codes alone are invalid. Within a feature, each tag must produce a distinct Java `Locale.toLanguageTag()` value when compared without regard to case. Resource filenames use the spelling declared by the feature. A duplicate key, missing required translation, incorrect argument or malformed Unicode escape in a value reports the catalog path and key. If a value contains invalid UTF-8 bytes, the diagnostic includes the key when it can be decoded.


## Editing translations

On first startup ShareControl exports `locales/en.properties` and `locales/ru.properties` in the plugin data directory. Each UTF-8 file contains every feature's keys, such as `base.usage` and `updates.usage`. Preserve the full key and named parameters when translating. Copy English to `locales/es.properties` to install Spanish. Use `es-MX.properties` for a regional translation. Startup uses hard links to publish new files after writing all of their entries. If another process creates the file during export, its version stays in place. Startup preserves existing files, including empty files.

If export fails and the file is still absent, startup logs the failure and uses the packaged catalog. On a filesystem without hard-link support, generate the files in a separate installation of the same ShareControl version on a filesystem that supports hard links. Copy the missing files into `locales/` before reloading. Run `/sc reload` to apply edits. Invalid main settings retain the previous settings and translations. The reload reply reports translation warnings when entries need fallback.
