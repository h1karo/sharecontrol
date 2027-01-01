# Qualify a Paper candidate

Use a fresh checkout, a disposable Linux container with only loopback networking, and one server at a time. Never point a probe at a live server or copy player data into it. These test plugins modify worlds, simulate failed saves, change permissions, reload the test server and shut it down. They do not belong in the distribution.

## Check process cleanup before qualification

In the disposable Linux environment, run `bash qualification/processes.test.sh` from the checkout root with Bash, GNU coreutils and JDK 25 (both `java` and `javac` on PATH). The check uses a temporary Java process and two local actor scripts. It needs no Paper distribution, network or EULA. Require all six cleanup checks to pass before starting server suites. They cover early exit, abort, server and actor timeouts, the expected crash and normal shutdown.

For the adapter checks, run `node --test scripts/release/check-paper.test.mjs` with Node 24 and the same JDK. [Adapter CI](../.github/scripts/release/verify.sh) uses this entry point on non-tag runs for runtime parsing, server downloads and cache, process supervision and evidence invalidation.

## Build and isolate the inputs

1. For a local rehearsal only, on JDK 25 run `./gradlew --version` and `./gradlew -PreleaseVersion=3.0.0 check :paper:shadowJar`. Save the commit from `git rev-parse HEAD`, the tree from `git rev-parse 'HEAD^{tree}'`, the test results and the SHA-256 of `platforms/paper/build/libs/ShareControl-Paper26.3.jar`. For an existing tag run **use its verified JAR** for every server check. Do not rebuild it.
2. For the local rehearsal use Temurin 25.0.5.1+2 and a read-only `/paper-dist` containing only Paper 26.3 build 273 as `paper.jar` (SHA-256 `2279e4e07120679c8847eee24565b37494b8189b7fd9f33767a3757f2f041364`), its populated `libraries`, `cache` and `versions`. Prepare these in an empty installation after accepting the Paper server EULA. Supply that accepted file separately. Use Bash, GNU coreutils, Node 24, Git, a writable empty work area under `/work`, 2 CPUs and 3 GiB memory. Mount the checkout as `/work/src`. Keep the three tag artifacts in `/work/downloads`. For a rehearsal put a copy of the local JAR there and create the evidence and manifest after the server checks. Keep logs and disposable state outside the checkout.
3. For player scenarios supply a local test actor executable accepting a loopback port and an offline test name. It must connect as that name after server readiness, stay connected without taking actions until shutdown and exit promptly. Run one instance per requested name in the same isolated namespace. The server-side test plugin drives the actions. The names are `PlanEight` and `ObserverNine`. A client is external test infrastructure. The messages probe runs without it. Never expose the offline-mode ports.

For a local rehearsal skip target setup and use the pinned defaults. For a numbered candidate [retrieve and verify the downloads](../docs/development/build-and-release.md#retrieve-a-candidate) first. Preserve the originals and use copies. Keep `source.json` at `/work/source.json`. Run the full matrix separately for each row in the evidence. Use a fresh work area, matching Java runtime and dedicated read-only distribution per row. Set BUILD to the exact build number for this pass.

```bash
set -euo pipefail
export QUALIFICATION_TARGET=/work/target
QUALIFICATION_VERSION=$(node -p 'require("/work/downloads/ShareControl-Paper26.3.jar.evidence.json").version')
export QUALIFICATION_VERSION
node --input-type=module -e '
  import { readFileSync } from "node:fs"
  const { testedEnvironments, servers, sha256 } = JSON.parse(readFileSync(process.argv[1]))
  const rows = testedEnvironments.filter(row => row.platform.version === process.argv[2])
  const pins = servers.filter(pin => String(pin.id) === process.argv[2])
  if (rows.length !== 1 || pins.length !== 1) throw Error("Expected one verified target")
  console.log(rows[0].platform.version, pins[0].sha256, rows[0].javaRuntime, sha256)
' /work/downloads/ShareControl-Paper26.3.jar.evidence.json "${BUILD:?choose a verified Paper build}" > "$QUALIFICATION_TARGET"
```

Keep these variables exported throughout the checks. The suites reject mismatched server or plugin bytes, Java runtime and startup build. If the requested environment is unavailable, stop qualification.

```bash
set -euo pipefail
export DOWNLOADS=/work/downloads
export CANDIDATE="$DOWNLOADS/ShareControl-Paper26.3.jar"
export EULA=/work/eula.txt ACTOR=/work/actor
cd /work/src
sha256sum "$CANDIDATE" > /work/candidate.sha256
for suite in messages policy profiles pairs transfers beds blocks natural; do
    sha256sum -c /work/candidate.sha256
    bash "qualification/$suite/run.sh" 2>&1 | tee "/work/$suite-run.log"
    sha256sum -c /work/candidate.sha256
done
bash qualification/movement/probe.sh 2>&1 | tee /work/movement-run.log
sha256sum -c /work/candidate.sha256
```

Record the exact version, build, Java runtime and successful shutdown in each server log. Preserve failed attempts. Repeat from fresh directories after a fix. A timeout, missing final assertion, skipped case or failed load leaves that check open. Re-run all gates on different bytes. For a different Paper build or runtime, review the pinned checks and repeat the matrix for the new environment before declaring support.

### Manual joins from a fresh checkout

If you have no automated actor, use two ordinary 26.3 test clients with the indicated offline test names **inside the isolated network namespace**. Prepare both before starting the scripts. Use a disposable environment that can display the clients without forwarding the game ports. Use `install -m 755 qualification/manual-join.sh /work/actor` in the checkout and watch `tail -F /work/joins.log` from another terminal. The helper only announces when to connect and exits immediately. The server probes wait for the real player objects.

Connect within 20 seconds of each prompt. Profiles, movement and beds need only PlanEight. Blocks, natural, policy, pairs and transfers also need ObserverNine. Join the specified port again after each restart when prompted. Leave the clients idle with no commands, movement or inventory clicks until the server disconnects them. The refusal stage deliberately disconnects PlanEight early. In the policy suite, expect PlanEight to be denied before joining during invalid, rejoin and forced. Both first-time attempts must fail in newcreative. Look for both prelogin records and no player join for a refused account. Check each phase log for the requested names joining from loopback, the pass marker and disconnection. For example, `grep -E 'logged in with entity id|lost connection|PROFILE PASS' /work/profiles/first.log` must show PlanEight, a completed check and a disconnect. If either player fails to join, the scenario times out. Stop and start in fresh directories. Do not retry by connecting an outside client.

## Map observations to the [release criteria](../docs/release/criteria.md)

| Gate | Exercise and evidence to retain |
| --- | --- |
| installation | Inspect the JAR descriptor, entry point, Kotlin, Guice, all domain catalogs, configuration and license. Compare the generated configuration with the template on first start. Confirm command output, enable and clean shutdown in the messages log on 31142. Run [world policy recovery](../docs/development/testing.md#world-policy-on-paper) on 31140 with the policy suite. Keep the saved Creative player digest, settings files and six logs. Compare 17 emeralds and 11 offhand torches after repair. Check the malformed list and unsupported version separately. In the repaired run compare profile and mark bytes around both reloads. Confirm that only the valid one changes admission and language. After the failed update request break ordinary ore, then compare marked ore with and without the separate bypass grant. |
| mining | Run blocks on 31141 and natural on 31147. Blocks uses deliberately placed controls. Blocks, beds, movement, profiles, policy and natural compile [BlockMarkFixture](BlockMarkFixture.java) for chunk keys and v1/v2 examples independent of the plugin codec. Natural uses normal terrain with seed 31415926. It finds a generated diamond ore and adjacent stone before preparing the room, preserves those two blocks and compares them with Creative placements through protection, restart and dismantling. Record both coordinates, saved mark bytes, drop and XP counts. Check that the Nether twin at identical coordinates has no mark and an ordinary replacement clears stale data. Compare builder identity after chunk unload, reload and restart. A second player's iron pickaxe must leave protected or externally cancelled ore intact. Dismantling pays nothing. Verify zero rewards from dismantling the marked stone and one cobblestone from the adjacent unmarked stone with the same iron pickaxe. Record the ordinary diamond and XP balance. Check all eight root suggestions with empty input, `unmark` and `update` for `U`, only `mark` for `m` and only `inspect` for `in`, in any order. Compare visible English and Russian help hints with registered branches and dispatch each action to verify its permission against the descriptor. Dispatch `sc inspect` as the real player. For an observable reply, run the packaged command handler separately with the same target, stored marks, freshly loaded policy and an empty pending-change lookup. Compare the returned owner and block coordinates. Use BlockMarkCommandsTest to distinguish unreadable, mismatched and unmarked records without writing. Verify one denial with no target lookup using the controlled sender. The command unit test checks zero store reads. |
| structures | Record piston source, destination, wall attachments and mixed blast positions. Run movement on 31147. The isolated crash stage deliberately halts the disposable JVM after a flush with exit 73. Require a journal before restart and successful repair afterwards. In first and restart, match each reward TNT spawn UUID to its LOWEST event and compare final cancellation, blocks, items and XP. Check the [multipart and interruption cases](../docs/release/criteria.md#structure-and-world-mechanics-gate) separately, including normal and remainder-bearing beds. The profile probe verifies the adapter dependencies. The beds probe on 31148 first compares public placement events with test-applied world and inventory changes. It then uses the logged-in player’s server item-use path to check the veto and ordinary debit after 20 ticks. It places marked beds in Creative and breaks each half in Survival with and without bypass. |
| profiles | Run profiles on 31143 and pairs on 31148. In pairs, both players cycle through Survival, Creative, Adventure and Spectator. Require an empty Spectator and check six distinct playable inventories with armor, offhand, selected slot, empty space, nested stacks and XP. Repeat after restart without filling any slot. Save join outcomes, mode, XP, selected slot, equipment and nested stacks on each side of the prepared transition and after restart. Check fallback order, refusal and return, denial across a world change before the initial mode is confirmed, and cancellation of a kick followed by a world change. Observe the final single, multipart and break veto after an attempted cancellation reversal. The fixture restores staged blocks. |
| recovery | For beds, reconnect PlanEight on both restarts. Keep server.log, credit.log and placed.log. After each native Survival debit, require an offline owner before settlement. Replacing the head must leave one matching world rollback, then exactly one bed after restart and retries. An intact placement must leave matching placement proof, then no credit. Match debit IDs across logs and check proof retirement and no drops. Keep the three profiles credit logs. In each, check the separate Spectator quarantine for seven diamonds, XP and one effect. Compare the profile bytes on both restarts. In hold, verify registration of the placement listener, then call the placement port on a controlled queue with the synthetic owner offline. Compare placement proof and rollback keys separately. Reject a different debt with the same ID and compare the saved rollback bytes. In credit, check that the installed join handler retires placed proof for the synthetic player. The controlled listener drives profile eligibility, save failures and retries. Check one bed in slot 3 for the offline rollback and one in slot 1 for the separate full inventory case, including after reload. Confirm one credit after a failed checkpoint, preserved conflicting records and no duplicate on retry or restart. Compare with [operator recovery](../docs/operations/profile-recovery.md). Controlled player records and prepared journals model interruption without killing a server. |
| transfers | Run transfers on 31146. In machines, check four native pickups totalling 16 planks and a separate four-plank drop after the late move veto. In nestedclose, nestedcancel, nested and nestedfail, compare full inventory, grid, cursor, world entities, recipient and recovery archive across close, cancelled death and death. Follow [the additional control procedure](production.md) for both transfer and production gates. Also run [container controls](../docs/specs/container-access.md) for stale windows, both keepInventory settings, invalid profile and third-party cancellation. |
| production | For direct and hopper input compare unassigned Creative, explicit container grant and Survival with that node denied. Count every slot through a real pulse and all 16 planks at the receiver. Log controlled clicks separately. Repeat with protected and unreadable source, hopper, crafter and destination, then check [entity and machine controls](../docs/specs/production.md), including both halves of a double chest. |
| locales | Check both command names for help, version and manual updates. Require one translated denial for each denied help or version call. Save catalog hashes around check, approvals, sync, manual edits and restart. Retain console output and file hashes across auto, force, fallback, reload, approval, sync and restart. Include the [translation cases](../docs/specs/commands-and-messages.md) and denied and delayed replies. |
| updates | Compare the installed plugin digest before and after the compatible notice. Record offline client selection, incompatible and malformed manifests, startup and outage logs. Compare permitted and denied cached notices with request counts. The fixture controls the scheduler and transport, including an unavailable outcome for timeout. Test delayed delivery through the packaged Paper command with a controlled player. Run the shared update tests for shared requests, cache denial and late callbacks. Run the explicit generated-manifest test below. |
| lifecycle | Check one update listener, one enabled schedule, command response and no accumulated registrations across a fresh loader in one JVM. Full server reload is a disposable stress test. Record shutdown and restart separately. |
| registration | In blocks, require the failed attach, failed stop and re-enable marker. A separate injector registers real handlers under ShareControl and fails after the third registration. Verify the original handlers, protected settlement, unchanged journal bytes and both tickets released. In profiles, count one profile join handler before the actor joins. In messages, check one update handler and one permission read without a reply before and after the isolated server reload and on restart. Check the single translated version reply after reload and zero handlers and tasks after final disable. The denied join calls the installed registration with a synthetic player. The controlled lifecycle checks that denial skips the input needed for cache access. |
| performance | Compare the same stopped world with and without ShareControl. Record cold and warm batches of 64, tick samples and heap usage after each actual unload. Compare serialized chunk PDC bytes for unmarked, progressively cleared and unchanged dense chunks. Compare exact mark keys and bytes in chunk 33 after each batch. Unload and reload after the second batch and three times after the last batch, checking the same records each time. Without the plugin all 256 marks remain. With the plugin the batches leave 192, 128, 64 and 0 marks. Check that chunk 32 stays unmarked and that chunk 35 keeps all 256 original keys and bytes and the same PDC size across reloads. These sizes exclude the rest of the region file. Retain the profile reconciliation time and read count. Investigate sustained growth before signing off. |

Run the additional manual controls on the same bytes. Label states set by the fixture and events sent through the public API separately from native game outcomes. A previous version's logs cannot close a missing case.

### Legacy refund records

Use a stopped, disposable copy of a known unpaid refund with matching player and overworld data. Archive the originals. In separate copies include earlier queue records (formats 1, 2 and 3), a truncated record and one with an unknown version. Record the debt ID, SHA-256 and length of each file and the matching player and world entries before boot. Rejoin twice, including a clean restart. Compare every source record byte for byte after each stop. Check both profiles, both receipt keys, world drops and the observer for an unexpected credit. Neither a legacy file nor damaged or unknown data should trigger an automatic grant. Keep diagnostics and the unchanged evidence for [manual reconciliation](../docs/operations/profile-recovery.md).

### Independent bed observation

Keep the structures gate pending until a separate ordinary player placement has been observed on the same bytes. The public-event phase applies its own rollback or debit. Use the separate native placement marker and observations for actual consumption.

Start two fresh isolated servers in sequence with the same verified JAR, Java runtime and Paper build. Check the digest in each installed copy. Use one admitted Survival player. Place two bedrock supports at (111,69,100) and (112,69,100) on opposite sides of a chunk boundary in a disposable overworld. Put a valid mark on each support using [the mark fixture](production.md) with material key `bedrock`. Start with air and no marks at y=70. Record all four mark values. Use the same item setup as in [NativePlacement](beds/NativePlacement.java). Have an operator supply a Survival tester with exactly one white bed using the public item metadata setter in the probe, including its diamond use remainder. Keep the offhand and other slots empty. Observe a normal placement facing east on the first support. Use a read-only event observer. Do not synthesize the event, restore blocks, debit a stack or clear drops. Record both target blocks, support and target mark bytes, inventory, ground items and nearby recipients before the action and 20 ticks after settlement. The tester must keep the original bed, no diamond may appear and both blocks and all marks must remain unchanged. Repeat from the original setup with an ordinary bed. Require two correctly oriented halves and exactly one consumed bed. Save the operator observation and before/after state with the candidate identity. The build 273 rehearsal used the server’s normal item-use path on behalf of the logged-in player, with a read-only placement listener. A detached test player did not establish a placement.

## Verify the handoff

For publication, start with the verified candidate copies and inventory. Use the actual tag commit and version. Keep the report outside the downloads. For local rehearsal create the evidence file from the successful server logs in the [adapter evidence format](../docs/development/build-and-release.md) and use the manifest producer below. Skip the producer for downloaded manifests.

```bash
set -euo pipefail
cd /work/src
DOWNLOADS=/work/downloads
REPORT=/work/qualification.json
JAR="$DOWNLOADS/ShareControl-Paper26.3.jar"
VERSION=${QUALIFICATION_VERSION:-3.0.0}
COMMIT=$(git rev-parse HEAD)
SOURCE=(--source /work/source.json)
# For local rehearsal only, use SOURCE=() and generate the manifest before continuing
# node .github/scripts/release/manifest.mjs "$VERSION" "$JAR.evidence.json" "$JAR" "$JAR.manifest.json"
SHARECONTROL_RELEASE_MANIFEST="$JAR.manifest.json" \
SHARECONTROL_RELEASE_EVIDENCE="$JAR.evidence.json" SHARECONTROL_RELEASE_JAR="$JAR" \
  ./gradlew :updates:test --rerun --tests '*ReleasePlatformManifestTest.generatedReleaseManifestSelectsTheVerifiedJar'
node qualification/report.mjs "$DOWNLOADS" "$COMMIT" "$VERSION" "${SOURCE[@]}" > "$REPORT"
```

Check `updates/build/test-results/test/TEST-ru.h1karo.sharecontrol.updates.ReleasePlatformManifestTest.xml` for one executed test with zero skips. Save the original module reports under each module’s `build/test-results/test/` before rerunning a filtered task. For independent permissions retain PluginDescriptorTest, BlockMarkCommandsTest, BaseCommandsModuleTest, LocaleCommandsModuleTest, UpdatesModuleTest and UpdateCheckCommandTest. For concurrent edits and unreadable catalogs retain LocaleFilePublicationTest and LocaleMaintenanceTest. Use PaperMessageDeliveryTest and MessageServiceTest for repeated styled arguments in chat, the action bar and plain logs. The template starts every gate at `pending`. For each result, record failures and exclusions separately. Set a gate to `pass` only after verifying every applicable condition in every listed environment. Put a durable reference to a matrix of primary results for all builds in its `evidence` field. Keep raw logs separately. Keep the complete UTF-8 report below 36 KiB to fit the encoded secret. An exclusion cannot waive a required gate. Have a maintainer review the primary evidence and run

```bash
node qualification/report.mjs "$DOWNLOADS" "$COMMIT" "$VERSION" "${SOURCE[@]}" "$REPORT"
node --test .github/scripts/release/qualification.test.mjs .github/scripts/release/promotion.test.mjs
```

Only a source-bound report can be promoted. For an offline rehearsal, use the reviewed dispatcher checkout on `release`. Put copies of the three original downloads, the original `source.json`, the [RC timestamp](../docs/development/build-and-release.md#retrieve-a-candidate) in `tagger-date.txt` and the completed `qualification.json` together in a separate directory. Run `REHEARSE_DIRECTORY=/path/to/rehearsal node --test .github/scripts/release/promotion.test.mjs` from the checkout root. The test copies the downloads again, simulates GitHub in memory and checks tag creation, draft recovery, uploaded bytes and repeat publication. Without this variable it uses synthetic 3.0.0 bytes.

Follow the [environment and secret setup](../docs/development/build-and-release.md#require-matching-gameplay-results) for each reviewed candidate. Keep the raw report below 36 KiB for the encoded secret. Use [Promote RC](../docs/development/build-and-release.md#promote-a-candidate) to select a numbered tag from the current protected branch. Check the inventory before approval. A missing gate or different source, digest, build or Java runtime stops the job before stable tag creation. Follow the [recovery procedure](../docs/development/build-and-release.md#recover-an-interrupted-promotion) after an interruption.
