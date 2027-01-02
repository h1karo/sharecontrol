# Block marks

Paper stores Creative placement marks in the owning chunk. [Release criteria](../release/criteria.md#first-gameplay-gate)

## Purpose

A mark records that a block was placed in Creative. The world can keep that block as part of a shared build, while mining rules prevent its Creative origin from supplying Survival resources. A moderator can inspect the mark without changing it.

## Placement and access

A player already in Creative may place a reviewed material enabled for that world with
`sharecontrol.creative.place`, granted by default. An explicit denial cancels the placement. If the record at a placement position is unreadable, ShareControl cancels the placement, preserves the record and sends the player one localized notice. This also applies to ordinary placement.
Survival placement uses ordinary building permissions. Grant `sharecontrol.bypass.protected-break`
(default false) to allow reward-free removal under protection.

## Mark lifecycle

- Record a mark only after placement is accepted and the resulting block matches the placement. A cancelled placement writes no new mark and does not overwrite prior state.
- Identify a mark by both world and position. The same coordinates in different worlds are independent.
- An accepted Creative replacement records its builder and material, including when the same material is placed again. An accepted ordinary replacement clears the previous mark.
- Preserve marks across chunk unload and a normal saved restart. Paper reads version 1 records in place and writes version 2 records with an identifier for each new mark. Deferred cleanup checks that identifier before removing a record.
- For supported movement or multi-part world operations, move or update marks only when the world operation succeeds. A cancelled or failed operation preserves the source state. If the operation cannot safely handle all affected chunks, leave the affected structure in place.

## Breaking marked blocks

World policy determines the result of a Survival break.

- Under **protected break**, a Survival player without the relevant bypass cannot break the marked block. The block and mark remain.
- Under **dismantle**, an allowed Survival break removes the marked block without dropping items or experience. An unmarked control mined under the same conditions retains its ordinary drops and experience.

When another plugin cancels placement or breaking, ShareControl preserves the previous block and mark state. During an allowed [bed break](#white-beds-and-transformations), this guarantee does not cover a plugin cancelling destruction of the other half after ShareControl observes it at `MONITOR`. If a supported mechanic could move, transform, or grant a resource from marked state but that mechanic's mark behavior is not implemented, reject the affected operation before the world changes or a resource is granted. Unrelated world actions continue normally.

## White beds and transformations

Administrators can add `white_bed` to a world's permitted Creative materials. Both halves must
fit in one chunk. They share the builder and placement revision. The break policy applies to
either half, and an allowed dismantle removes both halves without a bed item or experience.
Players cannot sleep in a marked bed or activate it in a dimension where beds explode.
Ordinary Survival beds may span a chunk boundary.
Survival placement of a white bed with a custom `minecraft:use_remainder` is
cancelled before the server grants that item. A later rollback cannot safely
recover it from the player.

When an allowed break of a marked bed finishes without cancellation,
ShareControl checks whether removal of both halves was confirmed. Without
confirmation, ShareControl restores the bed when each position still holds
its original half or is empty as expected. This applies when destruction of
the other half is already cancelled at ShareControl's `MONITOR` handler.
If another plugin cancels that event after ShareControl observes it at `MONITOR`,
restoration is not guaranteed. One half may remain without a mark.

Once removal is confirmed, the bed stays dismantled even if clearing its
marks fails. ShareControl retries removing only the original bed's marks,
preserving any replacement block and its newer mark.

If another block replaces a dismantled half while a record is unreadable, the server
keeps the replacement and saves the pending cleanup in that chunk. Once both records
are readable, it removes only records matching the dismantled bed. Cleanup resumes
when the chunk loads, including after a saved restart.

A white bed placement can be cancelled or denied building permission even after
ShareControl handles the event. Paper normally keeps the original bed in the hand.
If Paper already consumed a substituted item, return one matching item to the
debited profile only after confirming the saved debit and restoration of both
positions and their marks. This also applies if cancellation precedes the
placement checks. Preserve newer edits and withhold credit if restoration is uncertain.
This does not guarantee compatibility with arbitrary changes by other plugins.

If a bed placement fails after Paper accepts it, restore the previous blocks at positions
that still contain the expected bed parts. Preserve any newer world edit. If Paper consumed
an item from a Survival player for that placement, return one matching item to the debited
profile. The debt keeps its original owner through mode changes, disconnects and restarts.
This includes an item another plugin substituted in the hand during the interaction.
Release the block positions independently of delivery. The refund stays on disk until
the owning profile is active and usable and the credited inventory has been saved.
With a full inventory the item waits for space in that profile. No item appears in
the world. The player save must confirm the debit and the rollback must be known
before delivery. An older debt file or a missing credit receipt alone cannot establish
a debit. Ambiguous records require [operator recovery](../operations/profile-recovery.md).

If both records become unreadable and the complete bed still looks identical,
Paper cannot distinguish the placement from a replacement. ShareControl waits
up to 20 ticks for evidence of ownership. If neither record recovers, it keeps
the bed and both records, withholds the refund and logs the positions for
administrator recovery. Back up the world before repairing the chunk data.

A single-position edit cannot mark or unmark half a bed. Containers, other bed colors and
falling blocks remain ineligible for Creative marks. Survival chest placement and contents
follow ordinary server behavior.

Flow, growth, spread, formation and entity-driven block changes check affected positions before
the server applies the event. A pending change, a mark or unreadable origin data stops the
operation. This includes a falling block leaving its source and a tree replacing several blocks.

## Pistons and explosions

A piston can push ordinary and eligible marked blocks together or pull a marked
block with a sticky head. Each mark keeps its builder and revision. The base, head,
sources, destinations and blocks broken in place must fit in one loaded chunk.
A push can break a torch in place only if the entire operation is unmarked.
Paper can drop the torch before ShareControl can confirm a mark transfer, so a
break anywhere in a marked chain stops the push. A marked chain can carry the
reviewed single-block building materials and ordinary dirt. A sponge can change
material at its destination and a fence can change its connections
during movement. Either stops the push. Paper can also drop a wall torch when its
support moves, even if the torch is absent from the movement list. Each face of
a carried block in a marked chain must therefore border another affected position,
air, a piston component or a loaded solid block without gravity, break reaction or
block properties. Floor and wall torches attached to a different support
can stay beside the moving block. This conservative check can also stop moves beside unrelated
stateful blocks. For ordinary pushes and pulls an adjacent potential attachment
must be readable, unmarked, independent and free of pending edits. An unloaded
neighbor across a chunk edge stops the movement without loading that chunk.
The check covers the six direct neighbors of each source, destination and
piston head, including sticky retraction without an event. A new solid neighbor
can break a cactus beside an otherwise empty destination. The check does not
trace distant changes through redstone or other physics updates.
Multipart or block-entity payloads,
conflicting records and pending edits stop the whole chain. Neither the mining policy
nor a nearby player's bypass changes these decisions.

ShareControl saves an intent in the same chunk before allowing marked movement.
It transfers the marks only after every block matches the expected result. Cancellation
keeps the original marks. On a short pulse, the head may already have retracted
when the pushed blocks arrive. Their destination checks still apply.
During recovery, affected positions remain protected until
the full original or final state can be verified. Recovery resumes when the chunk loads.
If the state remains ambiguous, back up the world and compare the affected blocks
and records with the backup before repairing them offline. An unreadable movement
journal protects the whole chunk because its affected positions are unknown.
Keep a compatible reader installed until pending movements have settled.

For TNT, creepers and supported block explosions, marked blocks stay in the world
with their marks. Ordinary neighbors retain the server's explosion behavior.
An unavailable or mismatched record stops the blast's block changes. Cancelling
an explosion leaves the marks intact. These rules apply under both mining policies,
including when a nearby player has the protected-break bypass. Block-list filtering
was tested with an explosion created by the world API with no source block.
Other entities and explosions with a non-air source block retain the whole-operation
veto when they affect a marked block. This protects the affected list only. A source
such as a bed may already have been consumed before the explosion event.

## Inspection

Aim at a block and run `/sc inspect` to see its world, coordinates, observed material, recorded origin and break policy. While a placement or removal at that position is pending, inspection asks the moderator to retry after it settles. A position without a record may contain generated terrain or an ordinary placement. When a record describes a different material, inspection reports the mismatch and preserves the record.

Use `/sc mark` to mark an eligible block in the current world, or `/sc unmark` to clear its record. Removing a mark allows ordinary Survival rewards. A protected-break bypass only permits reward-free dismantling. Each command requires its own permission, granted to operators by default. ShareControl checks that permission before resolving the target. An authorized console sender receives a player-only reply.

Single-block edits preserve records for structures such as beds that span multiple positions. This also applies when the current block has replaced one part of a recorded structure. A double chest spans two positions. A standalone chest can have a stale single-block mark removed. Filled storage blocks are ineligible for marking.

An explicit edit can replace or clear a readable stale record. If the observed block is an ore that is ineligible for Creative placement in this world, `/sc unmark` preserves its mismatched record and mining stays blocked. If the material or record changes during the edit, inspect the block again before retrying. Repeating a successful edit preserves the current state. The server logs the actor, position and before/after state for a successful change. If the record is unreadable, back up the world and investigate the chunk data or restore a known-good backup with the server stopped. Unknown record versions require a compatible reader.

See the [first gameplay gate](../release/criteria.md#first-gameplay-gate) and [structure gate](../release/criteria.md#structure-and-world-mechanics-gate) for the server scenarios that verify these outcomes.
