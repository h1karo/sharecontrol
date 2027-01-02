# Release Criteria

These gates define the evidence required to accept and support the planned features. Record results from the actual packaged JAR and named server build. The [architecture](../architecture/README.md) defines ownership and call flow. The [roadmap](../../ROADMAP.md) determines platform and game-version support order.

## Bootstrap gate

- Confirm that the bootstrap contains an empty `:core` project and a `:paper` JAR with a `plugin.yml` descriptor and a `JavaPlugin` entry point that starts and stops the composed runtime.
- Build with the repository Gradle Wrapper on JDK 25. Record the wrapper command, build result, and produced JAR.
- Inspect the JAR to confirm the descriptor points to the intended entry point and the packaged Guice dependencies, Kotlin runtime and plugin resources are present.
- Install that JAR on the selected Paper 26.3 build with Java 25. Confirm successful enable and clean server shutdown. Record the exact Paper build, Java version, and JAR SHA-256.
- A passing result records startup compatibility for that exact Paper build and Java version.

## First gameplay gate

The first gameplay milestone tracks Creative placement and lets a moderator inspect a block after a restart. A world can keep a marked block in place or allow it to be dismantled without dropping items or experience. Inventory isolation and protection against indirect transfers are later milestones.

Use the [block mark specification](../specs/block-marks.md) for the player-visible outcomes.

Place eligible stone in Creative next to natural stone and diamond ore. Inspect its mark after saving, unloading the chunk, and restarting the server. The natural stone provides a same-material control and the ore provides a positive experience control.

- With the protected-break policy, a Survival player without bypass permission cannot remove the marked stone. The stone and mark remain in place.
- With the dismantle policy, an allowed Survival break removes the marked block and yields neither items nor experience. Mining the controls with the same ordinary iron pickaxe yields cobblestone from stone and a diamond and experience from ore.
- If another plugin cancels placement, no new mark is written. If another plugin cancels a break, the block and its mark remain.
- Replacing a marked block at the same position does not leave a stale mark. Identical coordinates in different worlds remain independent.
- At the inspection-command milestone, repeat the complete two-ore scenario with a Creative diamond ore and a naturally generated diamond ore once diamond ore has been verified for the eligible set.
- `/sc inspect` checks permission before crosshair target lookup and mark reads. A denied inspection sends one denial and performs neither read.
- An authorized `/sc inspect` reports marked, unmarked, material-mismatch, and unavailable states distinctly. It reads only and leaves the mark unchanged.

## Structure and world-mechanics gate

- Verify marks across chunk unload and a normal saved restart.
- Exercise multipart blocks, replacement, supported explosions, and supported piston movement. Check every affected position and compare marked blocks with ordinary blocks in the same operation.
- Try placing one Survival white bed with a diamond as its use remainder. Check that the player keeps the bed, receives no diamond and leaves both blocks and marks unchanged. Repeat with an ordinary bed and verify normal consumption.
- During native Survival white bed use, substitute two diamonds. Cancel or deny building at HIGH, after placement preparation and after ShareControl at MONITOR. Check that Paper spends one diamond and restores both positions. Expect exactly two diamonds after settlement and retries, with no remaining debt or drops. With an unchanged hand expect one bed. Replace one restored half or change its mark before settlement, including after a cancellation that skipped preparation. Expect the edit and debit to remain without credit.
- Allow a Survival player to dismantle a marked white bed. After removal of both halves is confirmed, fail the first cleanup write before either mark changes. Expect both positions to stay empty, both marks to remain pending cleanup and no items or experience. Let the retry succeed and verify that both marks are gone. Repeat with a replacement block and a newer mark at one position before the retry. Check that both survive and the other original mark is cleared. As a control, leave both positions empty and finish an allowed, uncancelled break without confirming removal. Expect both halves restored with their original marks.
- A mark follows a supported movement only after the world operation succeeds. A cancelled or failed operation preserves the source state. If a mechanic can move, transform, or grant a resource from protected state and its mark behavior is not implemented, reject that affected operation before a world change or resource grant. Unrelated world actions continue normally.
- Test chunk-boundary movement explicitly. If both chunks cannot be handled safely, the operation leaves the structure in place.
- Push overlapping marked and ordinary blocks and pull marked stone. Verify exact records after cancellation, interruption, replay and journal removal. Check ordinary and marked break-only payloads. Test TNT, creeper and block explosions against mixed targets under both mining policies, including a nearby bypass and a cancelled event.

## Profile and transfer gate

- Join without a mode event and deny the assigned mode. Check Survival, Adventure and Spectator fallback in order, then deny all three or cancel the transition. Verify refusal, restore permission and reconnect with the original inventory and experience. A populated first Spectator must remain quarantined even when its permission is denied.

- On separate cold starts, disable ShareControl during its login switch after ShareControl's LOWEST, after preparation and after its MONITOR listener. Also disable during active item cleanup before the world request and immediately after the checkpoint. With exhausted generations, verify the quarantine marker survives without a follow-up Spectator request. Check cancellation, unchanged source mode, slots, experience and effects, and no subsequent kick, notice or loader error. Compare journal bytes before shutdown and after saving, including an unprepared case. Reconnect with the source allowed and verify reconciliation. As a control, detach only the profile listeners after binding and verify the loaded plugin still settles that attempt.

- Change between the supported game modes with two players. Each player retains independent sets, including empty slots, armor, offhand, selected slot, experience, and item data.
- Grant Creative permission and deny Survival. Log in to a home world that permits Creative. Enter a restricted world in Creative while using an item. Return home when ShareControl stops item use. Verify that no Survival request occurs and that Creative mode, items, selected slot and experience remain unchanged with no pending journal. As a control, stay in the restricted world without a veto and verify one switch to the Survival profile.
- Repeat the trip home and reenter the same restricted world in two separate runs. In the first run, let the teleport home finish before teleporting back. In the second, have a LOWEST listener teleport the player back immediately, before ShareControl handles the arrival at home. In each run, veto the first Survival request on reentry. Verify exactly one request, no retry on the next tick, an unchanged Creative profile and no pending journal.
- Restart item use during the forced Survival request. Return home when ShareControl stops item use again after saving the PREPARED transition. Verify that the request is cancelled and the original profile remains active after settlement. Repeat with a return to the same restricted world during that second cleanup. Expect exactly one new request after settlement. Veto that request and verify that Creative remains active without a retry.
- In a world that excludes Creative, allow Creative personally and deny Survival. During [forced Survival](../specs/world-policy.md#forced-survival), cancel the first observed event and issue a second Survival request. Verify that Creative items and experience remain intact, the journal is clear and world actions stay restricted. Reopen the same event before the decision as a control. Only that event keeps the exception.
- A cancelled mode change leaves the original inventory in place. A change with an unreadable target profile or occupied temporary interface slots is rejected before inventory mutation.
- For each [production action](../specs/production.md), compare Creative, ordinary Survival, a denied permission, an unavailable profile and another plugin's cancellation. Check both hands, equipment, spawned entities, the world, drops, experience and the recipient. Distinguish event dispatch from a native action.
- Move a log from storage through a hopper into a crafter. Collect exactly four planks as a second player. Repeat with a marked source, an unreadable hopper, a marked crafter and an unreadable output. Check each slot before and after the redstone pulse. Compare dispenser buckets, dropper output, hopper pickup and automatic sorting against ordinary controls.
- Exercise logout and rejoin during a transition, death, and repeated application of the same transition. Reconciliation restores one consistent profile without duplicating or losing items. Ambiguous data stays available for recovery, and transfer remains blocked until it is resolved.
- Check every implemented transfer path, including drop, pickup, shared containers, and supported entity or mechanism interactions. A denied transfer leaves both source and destination in the expected state. Ordinary Survival-to-Survival transfers continue to work.
- On Paper, exercise the final profile veto for single and multi-block placement and dismantling. A late cancellation reversal must preserve the blocks, marks, inventory, drops and experience while the profile is pending or quarantined.
- Roll back a debited bed placement. Switch profiles before settlement, reconnect in the other mode, fill the owning inventory and restart twice. Check that no item spawns. Return to the owning profile, make room and verify exactly one saved credit. Repeat with an unavailable queue directory and a normal stop. Check a rollback after quit against a matching saved debit and against an older save without that debit. Only the matching save can receive the credit. Retry old, damaged and unknown debt formats and compare the preserved source bytes.
- Exercise each [inventory permission](../specs/container-access.md) separately, with a Creative player with and without the grant and a Survival control. Check opening and the next click or drag after revocation, world change and loss of profile access. Test single and bulk recipe book requests in furnaces, blast furnaces and smokers, including a replacement view. Compare both players, the cursor, equipment and container slots. Include a crafter, a chest above a hopper and an existing cancellation.
- Check independent merchant, other-player and equipment access. Try shift, number key, offhand, collection, clone, cursor, drop and pickup paths. Distinguish dispatched events from actual Paper transfers. For each value of `keepInventory`, check the player's inventory after respawn, nearby item entities and experience orbs, and a Survival observer.

## Configuration, administration, messages, and updates gate

- Check each permission’s grant, denial, and declared default. A denied command operation performs no target lookup, storage read, cache access, or service call. Inspection, setting a mark, removing a mark, protected-break bypass, update checks, and update notifications remain independently grantable.
- Boot with a valid world policy and save a Creative player with identifiable items. Restart with an invalid version or material. Check the console path, Survival login, denied Creative switch and refused Creative login. Repair the file, restart and verify the saved items and both admission paths. [Disposable server procedure](../development/testing.md#world-policy-on-paper)
- Validate settings and message catalogs before activating them. Invalid configuration leaves the current active values intact. A successful reload replaces validated values together and preserves existing marks and profiles.
- Run help, version and update check under both `/sc` and `/sharecontrol`. Deny help and version independently and check for a single localized denial before protected work. Confirm the startup update result in the plugin log.
- On Paper 26.3, inspect the domain-local resources in the JAR and verify that a clean server exports one file per language. Exercise exact, base and configured language selection in auto and force modes. Reject a bad setting while retaining the entire prior snapshot, then activate a valid policy and translation together.
- Upgrade a translation across changed and restored references. Compare file hashes before and after checks, approvals, repeated syncs and restarts. Verify TODOs, unknown markers, wording reviews, argument errors and domain-scoped approvals. Exercise unreadable files, conflicting writes and each independent permission.
- Exercise [translation history recovery](../specs/commands-and-messages.md#translation-history-and-recovery) with missing, saved v1, inconsistent, malformed and newer history. Compare exact source, backup and catalog bytes. Verify active replies, fresh review state, explicit approval and restart. Compare malformed approval identifiers and fingerprints with valid stale approvals after a catalog edit or removal. Check that failed startup, check, sync and no-op approval never reset history.
- Interrupt copying and fresh publication. Test a name collision, unreadable and symbolic sources and an editor save during staging. Damage the staged copy and verify that no new `.bak` appears. Damage a published copy and verify that the warning identifies its retained path as unverified. After each refusal compare the original byte for byte with the input. Verify refusal, a diagnostic without file contents, zero new approvals on failure, preserved evidence and successful retry. Use the path logged as `Original saved to` for the incident. Restore a known-good copy in isolation and confirm prior reviews and approvals.
- Check RU and EN catalogs for matching required keys and named arguments, locale fallback, per-recipient locale selection, and output formatting. Ordinary command replies have no prefix. A command permission denial and a standalone chat notice each have one prefix. Action-bar and log output follow their channel rules. Queue an update reply, change the client language and reload an edited catalog before delivery. Check the new translation and repeat with disconnect and shutdown to confirm silence. Verify repeated styled placeholders with literal formatting codes, braces and section signs in both display channels and in plain logs.
- `/sc update check` distinguishes an available compatible update, current version, no compatible artifact, and unavailable source. It selects against platform, game, JVM, and release channel. Concurrent requests with identical selection inputs share an in-flight request.
- Exercise an unavailable source and timeout while gameplay remains available. A join notification checks its separate permission and reads only a completed cached result. A cache miss starts no network request. Deliver asynchronous command replies on the server thread. Discard a delayed reply after the recipient leaves or the plugin stops.
- Overlap a scheduled refresh and a manual check. Verify one request, a log entry and one unprefixed reply. Check one prefixed localized join notice only for a permitted recipient with a cached update. Count zero requests on join and zero cache reads on denial. Replace, disable and re-enable the schedule through reload. Verify one timer when enabled, none when disabled, continued manual checks, rejection of late results and retention of the previous schedule on failure.
- Confirm update checks and notifications report compatible artifacts without installing them. Installation and restart follow the server owner’s update process.

## Release evidence

The first supported Paper release requires all applicable gates to pass. Keep one tested JAR as each release candidate through publication. Capture this evidence for every candidate.

- the platform implementation and exact server build exercised, plus the Java version.
- the candidate JAR filename and SHA-256.
- which acceptance gates and gameplay scenarios passed, with failures and exclusions.
- the compatible platform, game, JVM, and release-channel values encoded for artifact selection.
- storage recovery results for chunk data and profile transitions, where those features are included.

Publish a support claim for a platform, server build, and JVM combination after the same JAR bytes pass the applicable server checks. Gameplay compatibility requires those server checks for the claimed combination.
