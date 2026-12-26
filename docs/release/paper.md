# Operating ShareControl on Paper

The 3.0.0 candidate targets Paper 26.3 build 273 and Java 25. See the [candidate record](#candidate-record) for the scope of the checks. Use a matching published JAR and checksum when available. Stop Paper, back up all worlds and player files together with `plugins/ShareControl`, remove the previous plugin JAR from the server directory, install one copy and restart. Verify the version in the startup log and with `/sc version`. Never install qualification plugins on a live server.

## Configuration compatibility

A clean install generates `plugins/ShareControl/config.yml` and the English and Russian files in `locales/`. The [template](../../platforms/paper/src/main/resources/config.yml) and loader both use schema 1. Official compatibility starts with 3.0.0. Development snapshots can differ within schema 1. Compare their settings with the template before upgrading.

Each official schema fixes its keys, types, accepted values, validation, defaults and meaning. Comments may change. Even an optional key, renamed key or added enum value needs the next consecutive schema number. Several changes can share a new number. Read an existing file by its declared version and preserve the owner's file. Minor and patch releases retain every schema in that major line. At a major upgrade, carry forward exactly the previous line's current schema and add a new schema if needed. Numbering continues across major releases. Read the current and supported versions in the [release notes](../development/build-and-release.md#prepare-the-annotation).

Set `defaults.marked-block-break` to `protect` or `dismantle-without-rewards`. Configure eligible `creative-materials` explicitly. The default list excludes ores. Use [world overrides](../specs/world-policy.md) to narrow it. Check the console after `/sc reload`. Invalid settings retain the previous active snapshot during reload. At invalid startup the recovery policy restricts Creative access. Repair the file before reopening access. An unavailable update source does not suspend protection. Use [translation maintenance](../specs/commands-and-messages.md) for owner-supplied catalogs.

## Access and boundaries

| Area | Operator decision |
| --- | --- |
| [Mining](../specs/block-marks.md) | Grant `sharecontrol.creative.place` only to builders. Give moderators `sharecontrol.command.inspect` before considering separate mark and unmark rights. Unmarking can enable rewards. The protected-break bypass allows reward-free dismantling. An unreadable mark blocks delivery. |
| [Pistons and explosions](../specs/block-marks.md) | A marked move can be refused for a wall torch on a moving support. Checks cover six direct neighbors of source, destination and head. Distant redstone and physics cascades are outside this check. A blast veto protects the affected list. Its source may already be consumed. |
| [Profiles](../specs/player-profiles.md) | Personal denial checks Survival, Adventure and Spectator in that order. World-only Creative exclusion forces Survival. A refused session stays restricted even if another plugin cancels the kick. Never authorize transfers to bypass quarantine. |
| [Containers](../specs/container-access.md) | `sharecontrol.creative.container` can supply a shared machine. Keep it unassigned unless that transfer is intended. Item movement checks permission immediately. Paper has no cancellable empty crafter slot toggle. A revoked view closes at tick start, leaving a short window for setting changes. |
| [Production](../specs/production.md) | Attacking a filled frame to take an item requires both `sharecontrol.production.damage` and `sharecontrol.production.frame`. A protected half can block a whole double chest. A golem may keep its load. Cancel crafts before spending inputs. Vetoing only the later transfer can cost ingredients. No automatic refund covers that case. |
| [Administration](../specs/commands-and-messages.md) | Grant reload, locale check, sync and approval separately. `sharecontrol.command.update-check` permits manual checks. `sharecontrol.notify.update` controls cached join notices. The server owner installs updates. |

These guarantees depend on normal Paper events. Direct inventory or world writes, later plugins undoing cancellation, modifying private records or replacing the final item after checks, and third-party markets require separate validation. The bed adapter depends on `CraftItemStack.unwrap(ItemStack)`, the returned stack's `getItem()` and `BlockItem`. Recheck those against a new server build. Use a stopped restart to replace a plugin. Re-enabling a disabled instance with a closed class loader is unsupported.

## Recover a matching save

1. Keep the affected player offline. Stop the server, preserve the current files and logs, and identify the affected player, primary world, chunk coordinates, last confirmed save and inventory mode. Check free space and save errors.
2. On an isolated copy compare the complete primary-world player record, affected chunks, transition journal, pending returns and rollback evidence against a backup from one stopped checkpoint. The player and chunk writes are independent. An interruption between them can leave conflicting evidence. Do not infer a debt from a missing file.
3. Preserve unassigned menu input archives and ambiguous records. When inventory space is exhausted the return waits for a valid profile with room. Check the player, queue, ground and recipient before any manual credit. Follow [profile recovery](../operations/profile-recovery.md) for unmatched proofs. Never clear a record to unblock a player.
4. Restore the matching world, player data and plugin state as a set while stopped. Restore the matching plugin and configuration for rollback. Rehearse a join, mode cycle, inspection and second restart on the copy. Confirm each item appears once and unrelated profiles remain unchanged before applying the same recovery to the stopped server.

## Candidate record

The qualification run used `ShareControl-Paper26.3.jar` version 3.0.0 built from `e37de507d0706b4a4c09230d44c08838a674e350` with SHA-256 `e08decb2d777780230b1f466344e19b77f1fbc22a4c6cd77cd2f3d722edc5a0f`, Paper 26.3-273-main@f9a9898 and Temurin 25.0.5.1+2-LTS. This is a local rehearsal. A release must have its own [matching qualification](../../qualification/README.md).

The same bytes loaded schema 1, delivered console commands and survived a fresh plugin loader in one JVM and a separate process restart. The server probes exercised profile checkpoints on either side of a transition, nested items and XP, refused joins, conflicting credits, full menus, deaths, hopper and crafter transport, golem sorting, frame permissions and offline update selection. Controlled clicks, injected placement events, synthetic save failures and prepared journals establish the corresponding plugin decisions. They cannot establish every native client action or crash order. Earlier versions' native bed experiments, untested third-party integrations and other Paper or Java builds are outside this record.
