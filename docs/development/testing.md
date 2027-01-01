# Testing conventions

All Kotlin/JVM modules use JUnit Jupiter. Put tests under the module's `src/test/kotlin`. Run `./gradlew test` for all modules or `./gradlew :paper:test` for the Paper adapter. [Release criteria](../release/criteria.md)

CI runs each selected adapter's `check` and verifies its JAR on the supported server. Shared changes and numbered candidate tags also run `:checkShared` once for the root and shared modules. Each Kotlin module's `check` runs JUnit, ktlint and detekt, including type-aware analysis of production and test code. Branch and PR CI also upload Kover HTML and XML coverage reports, scoped to the selected adapter or aggregated across modules when shared code changes. Run `./gradlew check` to check all modules, `./gradlew :koverHtmlReport :koverXmlReport` for combined coverage, or `./gradlew ktlintFormat` to apply formatting locally.

For a stage-readiness claim, compare evidence with every acceptance criterion in that stage. For an isolated change, cover the affected caller-visible contracts.

## Kover on Windows

Windows can lose non-ASCII characters in Java agent options. For a Windows test task with a non-ASCII temporary path, [the root build](../../build.gradle.kts) uses `useRelativeKoverSettingsOnWindows` to make the settings path relative to the test working directory. Kover 0.9.11 provides one `koverArgumentsProvider` with `-javaagent:<absolute jar>=file:<absolute settings>` when active and no arguments when disabled. Keep the settings file and the test working directory on the same drive so the relative path exists. If the build reports an unexpected provider or argument, check the plugin's current output before adapting the workaround.

Remove the workaround once a clean Windows checkout under a non-ASCII path passes without it. Run `.\gradlew.bat :core:koverXmlReport :core:koverHtmlReport :koverXmlReport :koverHtmlReport` there and in an ASCII checkout. Confirm that both module and combined reports show executed lines in `BlockRules.kt` after `WorldPolicyTest` runs. Compare with the same tasks on Linux using `./gradlew`.

## Choose evidence

Identify the caller-visible contract, a plausible consequential defect, and existing protection before adding a test. Add a case when it supplies a distinct signal. A new file, class, or production edit does not automatically need a test. Test mapping, validation, configured wiring, and lifecycle behavior when they express a project contract. Types and static checks establish only the guarantees they cover.

Use the lowest-cost stable seam that exercises the behavior truthfully. Choose an independent expected result from a requirement, invariant, known example, or literal. When no available seam provides useful evidence, record the material behavior that remains unverified and identify the validation or infrastructure it needs.

Preserve the production entry point and its guards. To check a permission denial, invoke the command with a sender who lacks permission and observe whether target lookup ran. A test-only constructor, flag or service locator that skips authorization would invalidate that check. Inject a collaborator such as a clock or store at the boundary where production code uses it.

### Tests during refactoring

Keep assertions tied to an agreed requirement or an observable behavior that must survive the change. Ask what could go wrong for a caller if an assertion were removed. Reuse an existing test when it already detects that failure. For a rename, move or extraction, update callers and run the relevant checks. Avoid permanent tests that merely confirm the old name, location or implementation has disappeared.

For example, suppose a result once exposed `version` and now exposes `projectVersion` and `serverVersion`. Give the two inputs distinct values and check that each reaches the right field. An assertion that `version` is absent adds value only if the current contract forbids it, such as a wire format that rejects extra keys.

Keep negative checks for prohibited effects. A denied inspection must skip target lookup, and a cancelled break must leave the block and its mark intact. When a supported older record must remain readable, keep a fixture that proves it still loads.

## Test levels

| Claim | Evidence and scope |
| --- | --- |
| A Kotlin rule's decision for known facts | A JVM test calls the rule or use case directly and checks ordinary inputs plus inputs that change the outcome. This covers the decision exercised by that call. |
| Plugin configuration or server behavior | Load the plugin through its manifest and configured modules on the target server build. Exercise the ordinary command or event entry point and check the final world, inventory, recipient, cancellation, or other visible effect. Record the server build and JAR version. |
| Persisted data and restart behavior | Exercise the production codec and storage boundary. Check a saved record from a supported version and malformed data. Reopen the store or restart through the relevant server boundary when the claim concerns durability. |

Calling a listener directly exercises its handler. To establish that Paper registered the listener and that cancellation by another plugin preserves a mark, trigger the event on the target build and inspect the block and mark afterwards. [Architecture](../architecture/README.md)

A round trip with a new encoder and decoder checks consistency between them. An independently saved record can expose a format mistake that both share.

## Regression evidence and isolation

Capture the regression's starting state, action, and final observable state. A reproduction claim needs an observed failure on the affected revision, followed by a pass on the fix. Confirm that the failure came from the intended defect. A realistic isolated mutation can demonstrate test sensitivity when the affected revision is unavailable. Report it as sensitivity evidence, without claiming reproduction on the affected revision. A green-only focused check confirms current behavior. New feature tests may begin green because the reproduction requirement applies to regression claims.

Tie evidence to the final tree. After the main case passes, consider nearby failures such as denial, cancellation, stale data, shutdown, or retries when they affect the same contract. For event-order regressions, check the final effect at the boundary that owns it. A negative case satisfies unrelated preconditions and distinguishes the reason for denial. Use an observer that would see the forbidden action. A positive control through that observer shows it can detect the action.

Keep tests for different players, worlds, and runs independent. Use explicit values that distinguish the scenario and disposable server or storage fixtures. Restore owned files, directories, timers, subscriptions, and process-wide state even when a test fails. Control asynchronous completion at its owning boundary. Use explicit dependent steps when costly setup is intentionally shared.

## Reviewing evidence

Identify the base and checked revisions or describe the local diff under review. For each finding, give its location, the conditions that reach it and the observable consequence. Distinguish checks you ran, reports you inspected and scenarios that still need verification. For a server run, record the server build and the plugin JAR tested. The [verification skill](../../.ai/skills/sharecontrol-verify/SKILL.md) helps choose checks.

When handing off a result for reuse, record the command, relevant environment and the content it tested. A commit SHA identifies a clean checkout. For uncommitted work, identify whether the check ran on an export of the index or on working files. Record a tree ID for the exported index or a content hash for the relevant working inputs, including new files, both sides of renames and which paths were absent. Before reusing the result, compare the command, environment and inputs. Rerun the affected check if they changed, cannot be identified or are more work to reconstruct than the check itself.

## Time and time zones

For timestamp or calendar decisions, inject a `Clock`, use a fixed instant and explicit zone, and derive related fixtures from it. In this test the expected dates are known independently. The clock reads January 1 in UTC while New York is still on December 31.

```kotlin
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

internal class ClockZoneTest {
    @Test
    fun datesUseTheClockZone() {
        val utc = Clock.fixed(Instant.parse("2025-01-01T00:30:00Z"), ZoneOffset.UTC)
        val newYork = utc.withZone(ZoneId.of("America/New_York"))

        assertEquals(LocalDate.of(2025, 1, 1), LocalDate.now(utc))
        assertEquals(LocalDate.of(2024, 12, 31), LocalDate.now(newYork))
    }
}
```

Compare stored timestamps and absolute deadlines as `Instant`s. Measure an in-process timeout with a monotonic source such as `System.nanoTime()`. Provide a controllable ticker at the owning boundary and advance it across the exact threshold in tests. Keep monotonic readings inside the process that produced them.

When daylight-saving rules affect local parsing or scheduling, test the zone's real rules. In `Europe/Berlin`, `2025-03-30T02:30` has zero valid offsets and `2025-10-26T02:30` has two. Inspect `zone.rules.getValidOffsets(localDateTime)` and assert the application's policy for a gap or overlap. A fixed offset does not exercise a transition.

If the behavior reads the JVM default zone, save `TimeZone.getDefault()` and restore it in `finally` after `TimeZone.setDefault(...)`. Coordinate parallel JUnit readers and writers of this process-wide value with `@ResourceLock(Resources.TIME_ZONE)` or isolate the test in its own JVM. An injected clock with an explicit zone avoids shared state.

## Test doubles

Choose collaborators from the claim the test makes. Keep the subject real and arrange only the dependencies the scenario exercises.

| Need | Choice | ShareControl example |
| --- | --- | --- |
| An ordinary deterministic value or fast implementation | Use the real object. | Pass an actual inspection result to the formatter and check the message it produces. |
| Known input from a collaborator | Stub its answer and assert the result or final state. | Supply a marked block from a store and check the origin returned by inspection. |
| A required or forbidden interaction | Observe the meaningful call through the ordinary entry point. | Deny `/sc update check` and verify that the command never reads the cache or starts an update request. |
| State across several actions | Use a small fake with explicit state. | An in-memory mark store can support a core decision scenario. Use the production codec and storage boundary for serialization or restart claims. |

Verify exact call counts or order when the requirement includes them, such as a forbidden lookup or exactly one delivery. For a value-returning workflow, assert its result or final state first.

Observe the same operation that production code calls. For example, when a join notification should be silent, arrange an eligible cached update, deny notification permission and check delivery for that player. Grant permission in a control case and verify that the same observer sees exactly one notice.

## World policy on Paper

Use JDK 25 and Node from the build environment. Run the Wrapper checks and build the installable JAR. From the repository root, create a fresh disposable server using the same download and digest check as the release launcher.

```sh
./gradlew check :paper:shadowJar
node --input-type=module -e "import {mkdir,copyFile} from 'node:fs/promises'; import {getPaperJar} from './scripts/release/paper-server.mjs'; const dir='.local/tmp/world-policy-test'; await mkdir('.local/tmp',{recursive:true}); await mkdir(dir); await mkdir(dir+'/plugins'); console.log(await getPaperJar('26.3', dir+'/paper.jar')); await copyFile('platforms/paper/build/libs/ShareControl-Paper26.3.jar',dir+'/plugins/ShareControl.jar');"
```

In the new directory, accept the Minecraft EULA in `eula.txt` and set `server-ip=127.0.0.1`, an available `server-port`, `max-players=2` and `force-gamemode=false` in `server.properties`. Run `java -Xmx1G -jar paper.jar --nogui` there. Wait for readiness and allowlist two test accounts from the console.

1. With valid settings, join a builder and a Survival player. Switch the builder to Creative. Put 17 emeralds in a hotbar slot and 11 torches in the offhand. Record `data get entity <builder> Inventory` and `data get entity <builder> equipment`. Disconnect both and stop. Record the SHA-256 of the builder's `<level>/players/data/<uuid>.dat`.
2. Set `defaults.marked-block-break` to a list instead of a string. Restart and check that the console identifies the field and the file stays intact. The saved Creative player should be disconnected before play. Verify that the builder never joins the world and that the saved file hash stays the same. A Survival login should succeed. Request Creative for that player, then check the final mode with `execute if entity @a[name=<player>,gamemode=survival] run say still-survival`.
3. With the invalid file still installed, check Adventure and Spectator using a test player. Switch between those modes, disconnect and rejoin with `force-gamemode=false`. The saved mode should be restored. Stop the server, set `force-gamemode=true` and `gamemode=survival`, and repeat. The non-Creative player should enter Survival. The saved Creative player should still be denied before play. Also check a first-time login on a server with a Creative default.
4. Stop, restore the valid world policy and the Survival default, disable forced mode, and restart. Rejoin with the builder and compare the saved Creative mode, inventory and equipment with step 1. Confirm a fresh Survival-to-Creative switch succeeds.

For later block scenarios, use the same two players. Record block state with `execute if block`, item entities with `data get entity` on each nearby drop, player XP with `experience query`, and both inventories before and after the action. When testing cancellation, install a separate test plugin in the disposable server that cancels only the selected placement or break at HIGH priority. Repeat once with the listener disabled as a control. Keep the fixture plugin outside ShareControl's installable JAR.

## Creative block origin on Paper

Use the disposable two-player server above. Keep the world directory and plugin JAR across
runs. Use a Creative builder and a separate Survival miner with an ordinary iron pickaxe.
Select a natural stone block next to diamond ore, and use the neighboring air position for
the Creative stone. Record coordinates and the world UUID. Stone normally grants zero XP.
The ore supplies the positive XP control.

1. Place stone with the default Creative permission. Repeat at another position with an explicit
   grant, an explicit denial and a material outside the configured set. Inspect through
   `InspectBlockMark` with the chunk loaded. Only accepted stone placements should report marks.
2. Save, leave the chunk, confirm it unloads and return. Inspect the mark. Stop normally,
   restart and inspect again. With `protect` configured, the miner must leave both stone
   and mark intact. Grant the break bypass and verify removal without items or XP.
3. Restart once with an invalid configuration and an existing mark. Verify the protection
   survives. Restore valid settings with `dismantle-without-rewards` and remove marked stone
   without bypass. Check block, mark, nearby item entities, XP orbs and the miner’s inventory.
   Mine the two natural controls with the same tool. Expect cobblestone, a diamond and ore XP.
4. Register a separate cancellation listener after ShareControl at HIGHEST. Cancel a placement
   at an old mark and a permitted break. Check the original block and record after the tick.
   Allow an ordinary replacement and verify the old record clears. Set an unknown record
   version at one position and confirm mining preserves its bytes and adjacent mining works.
5. Push marked stone, ordinary glass and dirt in one chunk. Verify the head, each
   destination, the original mark bytes at the new stone and empty records elsewhere.
   Remove power from a sticky base and verify that the stone and mark return together.
   Repeat with and without a nearby break bypass under both policies. Put a torch at
   the end of an unmarked push. The torch breaks in place. Mark either the torch
   or the carried stone and verify that the whole push stops without a drop.
   Cancel an ordinary retract and remove its mature head at HIGHEST. Verify that
   restoration leaves the listener's edit intact.
   Cancel a pull at HIGHEST and inspect the extended base, sticky head, payload and mark.
   Repeat with a late cancellation after journaling. Cut power one tick after extension
   for both piston types. Check a retracted base, one matching mark and no journal.
   Queue a second push into the temporarily vacant head of a cancelled sticky pull
   in the same tick. The second piston must remain retracted.
   Repeat at a chunk boundary, with an unreadable record and with an immovable payload.
   Try a marked chain with a waterlogged fence and verify it never starts.
   Count one torch from the ordinary break and none from the vetoed attempt.
   Attach a wall torch to the side of extended stone and retract the sticky piston.
   Check the event list, support, journal, drops and XP. An unmarked pull drops
   one torch. Marked stone must stay put with its torch and yield nothing, even
   when a listener would interrupt the mark transfer after dispatch.
   Repeat with unmarked stone and a marked or unreadable attachment. Verify
   both records and the support stay intact. Check a pressure plate above the
   stone and an unloaded side chunk that must remain unloaded. A wall torch
   attached to another support must survive without blocking the pull.
   Attach a torch to an extended head. Test ordinary and sticky retraction
   with no payload. Verify one drop for an ordinary torch and no retraction
   or payout for a marked torch or one with an unknown record version.
   Repeat with a torch added at HIGHEST during sticky physics. Place a cactus
   beside an empty destination and verify that a marked push cannot break it.
   Put a dry sponge in a marked row with water beside its destination and
   verify that the row stays in place.
   Save and unload the chunk, reload it and restart. During another push replace a
   destination before settlement. Verify the journal and old records survive restart.
   Cut power immediately after reloading the incomplete chain and check that the
   actuator stays extended.
   Restore the exact destination and confirm one transfer and journal removal.
   Test delayed placement failure by making its record unreadable after event preflight. Inspect
   the restored world block, stored bytes and any rewards after the tick.

Paper 26.3 consumes the final cancellation, break reward fields and explosion block list
after event dispatch. ShareControl applies its final veto at MONITOR, after later HIGHEST
listeners have had a chance to change those values. Paper normally reserves MONITOR for
observation. An observer registered earlier at MONITOR may see the intermediate values.
Check the world and awarded rewards after the action completes.

For plugin interoperability, register a fixture listener at HIGHEST after ShareControl.

- Give one position of a proposed white bed an unknown mark version. Attempt placement
  in Creative and Survival, switching the unreadable half and the player locale. Check
  for one localized refusal, unchanged blocks and mark bytes, and no item consumption.
  Repeat with a listener reopening the event. A readable control should emit no refusal.
  Also make the counterpart unreadable after placement is accepted. Verify both
  positions roll back and each connected player receives one localized notice, even
  after waiting for retries. A Survival player gets the consumed bed back.
  Repeat the late failure with both records initially empty, within one chunk
  and across a chunk boundary. Allow an ordinary cross-chunk control unchanged.
- Set both the item-drop flag and a positive XP amount on a permitted marked break. Check
  the final block, stored mark, item entities, XP orbs and miner inventory. Repeat with a
  late cancellation. Mine adjacent ordinary stone and ore with the same tool.
- Clear an existing cancellation on a protected break, a denied Creative placement and
  guarded piston extension and retraction events. Verify the denied block and mark outcomes,
  the absence of break rewards and the final piston base, head and payload positions. Repeat
  with an earlier listener cancelling before ShareControl and a later listener reopening
  the event. Use ordinary controls and keep the checks after the tick.
- For both a block explosion and an entity explosion, start with an ordinary candidate.
  Append marked stone to the affected list in the fixture. Verify that only the marked
  block survives and its record is unchanged. Cancel a mixed blast and verify both blocks
  survive. Repeat with TNT and a creeper under both mining policies.
  At full explosion yield, verify one dirt item from ordinary dirt, no item from
  adjacent marked oak planks and zero XP. A cancelled blast must drop nothing.
- Leave a readable mark in the chunk after clearing the world block. Have another Creative
  player place first the same material and then a different eligible material in separate
  trials. Inspect the material and UUID after the tick. Compare the original PDC bytes when
  the placement is cancelled.
- After Paper accepts a Creative white bed but before tick end, replace both halves
  with identical block data and a distinct matching pair of mark records. Verify that
  rollback leaves the newer bed and both of its record byte arrays intact.
- Have a villager sleep on a newly placed Creative bed before settlement. Check that
  both halves become occupied. Wake the villager after settlement and verify that
  both records exist, match byte for byte and survive a saved restart.
- Place a Survival white bed over a replaceable block with a prior mark. Make the other
  record unreadable after preflight. Disconnect after Paper consumes the bed and before
  tick-end rollback. Check both restored blocks and the queued refund while offline.
  Reconnect through Paper's player data loader, then repeat after a saved restart. Verify
  exactly one matching bed across inventory and drops, and an empty refund queue.
- Repeat the failed placement with a stack of two beds. Restock one during the first
  physics callback after the debit, then repeat with restocking after placement returns.
  Expect three beds in either case. An independent decrement by a placement listener
  that prevents Paper's debit must receive no compensation.
- In a single white bed interaction, replace the hand with two red beds before
  placement. Repeat with two diamonds. Verify that Paper consumes one replacement
  item, then check for two matching items after rollback, no drops and no queue.
  Repeat with one red bed in the offhand and a full inventory. Fill the freed
  slot before settlement. Verify no world item appears and exactly one red bed
  returns when space becomes available across two saved restarts.
- Switch between Creative and Survival in both directions before the placement
  decision. Check that the placement is vetoed without changing the stack.
  Switch after the decision and verify that the marks and debit follow the original
  mode on success and the original item count is preserved on rollback.
- Switch modes in `BlockCanBuildEvent` after substituting the hand. Verify that
  veto leaves the two substituted items intact in either direction. In separate
  trials change the live item components there, with and without a hand replacement.
  Force a late rollback and check that both items carry the updated components.
  Repeat in the synchronous `GenericGameEvent` for `BLOCK_PLACE`, including a
  second hand replacement that leaves the consumed stack outside the inventory.
  Repeat with one and two sculk sensors in range. Make the same changes in the
  last `BlockReceiveGameEvent` and cancel vibration delivery. Verify that every
  receiver ran. The final inventory plus drops and outstanding refunds must
  equal the starting items adjusted only for independent additions and removals.
  Check components as well as counts.
  Click unlit redstone ore and add a diamond use remainder to a single white
  bed in the ore's `EntityChangeBlockEvent`. Verify that the player retains
  that modified bed and receives no diamond. Both positions and their original
  marks must survive. Also repeat a late rollback with an ordinary component
  edit and with a replacement stack during the ore interaction.
  Register a `LOWEST` buildability listener before ShareControl. Replace
  the current hand with a clone there, with and without a prior substitution
  at interaction. Test both a placement veto and a late rollback. Keep the
  initial two matching items without a drop or queued refund in all four cases.
  Start with two beds stacked to 16. Set the stack limit to 8 from the ore
  and then to 4 from a vibration receiver. After rollback verify two beds
  with limit 4. In a separate attempt select a slot with two diamonds from
  the ore callback and veto placement. Verify both beds and both diamonds.
  Cancel ore activation and replace the ore with stone in the same callback.
  Switch to a third slot during buildability. The new stone, both beds and
  both diamonds must survive the placement veto.
  Repeat with a second slot change or the second component edit in an
  earlier `LOWEST` buildability callback. Contrast this with a switch made
  only at buildability and an independent diamond spend before placement
  capture. In that case the veto must leave two beds and one diamond.
  Finally add a diamond use remainder only in the last vibration callback.
  Roll back the placement and count two beds, no diamonds and no pending debt.
- Refill a successfully mined position with water or ordinary stone before the tick ends.
  Verify the replacement stays and the mined mark clears. If a newer Creative placement has
  already written a record, verify its material and attribution survive.
- Dismantle a marked white bed. In a later `BlockDropItemEvent` listener that receives
  cancelled events, replace one half with stone without physics. Repeat with both positions
  refilled and with a newer mark on one replacement. After the tick, verify that the
  replacements and any newer record survive, neither original mark remains and no bed
  half, item or XP returns. Cancel destruction of the counterpart in a separate trial
  and verify that both original halves and their marks remain.
  Repeat the refill with an unreadable record for one tick, then supply a valid stone
  record. Also replace marked stone with glass while retaining its stone record. In both
  cases the newer record must survive and the empty position must lose its bed mark.
- Once both positions are visibly empty during the drops callback, write just the
  original head data back without physics. Repeat with just the foot. The new block
  must survive, both original marks must clear and no rewards may spawn.
  Run this both before and after ShareControl observes the drops callback.
