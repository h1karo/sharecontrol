# Commands and messages

Players and the server console can use either `/sc` or `/sharecontrol` with these subcommands.

| Subcommand | Reply | Permission | Default |
| --- | --- | --- | --- |
| `help` | Command syntax | `sharecontrol.command.help` | Everyone |
| `version` | Installed ShareControl version | `sharecontrol.command.version` | Everyone |
| `reload` | Apply settings and translations together | `sharecontrol.command.reload` | Operators |
| `locale check <tag>` | Inspect an installed translation | `sharecontrol.command.locale-check` | Operators |
| `locale sync <tag>` | Add missing entries and annotate obsolete ones | `sharecontrol.command.locale-sync` | Operators |
| `locale approve <tag> <key\|--domain domain\|--all>` | Confirm reviewed translations | `sharecontrol.command.locale-approve` | Operators |
| `inspect` | Read the target's origin and break policy | `sharecontrol.command.inspect` | Operators |
| `mark` | Record Creative origin on one eligible target | `sharecontrol.command.mark` | Operators |
| `unmark` | Remove the target's origin record | `sharecontrol.command.unmark` | Operators |
| `update check` | Outcome of a compatible release check | `sharecontrol.command.update-check` | Operators |

Each permission can be granted or denied independently. A known command remains available for parsing when permission is denied. Its handler sends one localized denial before looking up protected state or starting a check. When background checks are enabled, startup also runs an update check and records its result in the plugin log. [Update selection](update-selection.md)

## Selecting a language

In `plugins/ShareControl/config.yml`, configuration version 1 uses the following defaults.

```yaml
locale:
  console: en
  default: en
  mode: auto
```

With `auto`, players use an installed exact client tag, then its base language, then the configured default. With `force`, every player uses the configured default. Console senders and service logs use `locale.console`. Each broadcast recipient gets their own language. Delayed replies use the player’s language and active translations at delivery. Replies pending when the player disconnects or the plugin shuts down are discarded. Configured tags also match exact then base. An unavailable configured language produces a diagnostic and uses packaged English. Both bare and quoted Norwegian `no` are valid. Paper 26.3 can report `en-US` before a client supplies language information. ShareControl treats that value as English, just as it does for a client configured for `en-US`.

After selecting a language, a missing or defective entry in that file renders from the packaged English reference. Other valid translations in the file stay active. An unreadable file falls back across all domains.

Ordinary replies contain no prefix. Permission denials and standalone chat notices begin with `[ShareControl]` once. Action-bar messages have no prefix by default. The named plugin logger identifies the source of log messages. Names and other substituted values appear literally, including formatting syntax. Chat and action-bar replies display a section sign (`§`) inside an argument as the six characters `\u00A7`, so a value such as `A§aB` appears as `A\u00A7aB`. Log messages preserve the original value.

Catalog authors can color template text with the legacy codes `&0` through `&9` and `&a` through `&f`. Codes `&k` through `&o` apply text styles and `&r` resets the style. Codes are case-insensitive. For example, `&7Version: &9{version}&7.` shows the version in blue and the period in gray. A value containing `&a` displays those two characters in the style set by the template. Log entries omit template formatting.

Each feature declares its message keys and the arguments each key expects. At startup, ShareControl checks both UTF-8 catalogs and any regional overrides against that declaration. Regional overrides use well-formed BCP 47 tags with English (`en`) or Russian (`ru`) as their base language. Each translation must contain text or a named argument. Whitespace and formatting codes alone are invalid. Within a feature, each tag must produce a distinct Java `Locale.toLanguageTag()` value when compared without regard to case. Resource filenames use the spelling declared by the feature. A duplicate key, missing required translation, incorrect argument or malformed Unicode escape in a value reports the catalog path and key. If a value contains invalid UTF-8 bytes, the diagnostic includes the key when it can be decoded.


## Editing and reviewing translations

On first startup ShareControl exports `locales/en.properties` and `locales/ru.properties` in the plugin data directory. Each UTF-8 file contains every feature's keys, such as `base.usage` and `updates.usage`. Preserve the full key and named parameters when translating. Copy English to `locales/es.properties` to install Spanish. Use `es-MX.properties` for a regional translation. Startup, reload and locale commands accept any letter case in the `.properties` extension. New files use lowercase extensions. Startup uses hard links to publish new files after writing all of their entries. If another process creates the file during export, its version stays in place. Startup preserves existing files, including empty files.

If export fails and the file is still absent, startup logs the failure and uses the packaged catalog. On a filesystem without hard-link support, generate the files in a separate installation of the same ShareControl version on a filesystem that supports hard links. Copy the missing files into `locales/` before reloading. Run `/sc reload` to apply edits. Invalid main settings retain the previous settings and translations. The reload reply reports translation warnings when entries need fallback.

After updating the plugin, run `/sc locale check es`. This reads the exact file and compares it with the JAR. Missing, invalid and unknown entries include the affected path and key. Reference history distinguishes new keys, changed wording, changed arguments and confirmed removals when earlier references are available. Review the old and new English alongside your translation. A compatible translation remains active during review.

Run `/sc locale sync es` to append missing entries with packaged English values. A generated TODO identifies each untranslated addition. Edit its value, or remove that TODO if the translation should match English. Check lists untouched copies of current keys as awaiting translation. When a key is removed, check reports the removal and excludes its stub from the pending count. Sync annotates unknown keys and removes its own obsolete annotation if a key returns. Sync preserves existing values and owner comments, including the original bytes of a malformed value when its key and entry boundaries can be read. Other valid messages in that file remain active. Sync stages the replacement in the same directory and checks for external edits immediately before the atomic rename. Finish saving in your editor before running sync. An external save between the final check and rename can be overwritten.

After checking a wording change, use `/sc locale approve es updates.update-available`, `/sc locale approve es --domain updates`, or `/sc locale approve es --all`. Approval records the exact reference and local value for that locale. Editing the approved value reopens the review even when the English text has stayed the same. If an upgrade cannot write its reference history, check can still compare the previous readable reference with the current JAR. Invalid entries and untouched TODOs still require attention. Only reload or restart activates edited translations.

## Translation history and recovery

After successful startup ShareControl records the packaged English reference in `plugins/ShareControl/locale-history.properties`. A missing file starts a new v1 history. An unchanged reference leaves valid history untouched. Check only reads history. Sync edits the selected catalog. Approval writes history only when there are new approvals to save.

Reviews and removals require a previous reference. Review entries must refer to current keys and removal entries to keys absent from the current reference. Explicit approvals can exist even before the first reference change. Each `approval.<locale>.<key>` entry requires both parts and a fingerprint of 64 lowercase hexadecimal characters. Removing a catalog or editing its translation leaves a well-formed approval readable. An edited value still needs review. The v1 reader ignores unrelated extra properties.

If the history is malformed, inconsistent or from an unsupported version, startup or an approval that needs to save changes first saves its exact bytes beside it as `locale-history.<unique>.bak`. ShareControl flushes, closes and checks the temporary copy before giving it a backup name. It checks the named copy again before replacing the original. The warning gives the reason and backup path. The fresh reference carries no prior approvals. A successful approval includes only the translations just approved. Installed and active translations stay intact.

An unreadable file, symbolic link, other non-regular file, failed backup or verification, or a detected external edit prevents replacement. Startup remains usable and a failed approval records zero approvals. Check the warning, permissions and disk space before retrying. Completed backups survive failed publication. A retry reads the source again and uses a new backup name if necessary. ShareControl never prunes these copies. Avoid editing history during startup or approval. An external save between the final comparison and atomic rename can be overwritten.

If the first check fails, ShareControl publishes no backup. If the second fails, the warning identifies an `Unverified backup`. Leave that file and the original in place, resolve the reported problem and retry. A name collision also leaves the existing file intact.

For recovery, stop the test server and preserve its current files. Choose the exact path reported as `Original saved to` for that incident. A filename or timestamp alone cannot confirm a copy. Verification only covers the bytes read at the time. If the file may have changed, compare it with a preserved original or use a known-good backup. Keep the independent backup before any downgrade because an earlier plugin may silently replace unsupported history. In an isolated matching installation, copy the archived bytes to `locale-history.properties` with the server stopped. Use a reader that understands that version. Start it with the matching catalogs and verify pending reviews and approvals with `/sc locale check <tag>`. A corrupt copy preserves evidence but may require a known-good backup to restore review state.
