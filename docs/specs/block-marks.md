# Block marks

Paper stores Creative placement marks in the owning chunk. [Release criteria](../release/criteria.md#first-gameplay-gate)

## Purpose

A mark records that a block was placed in Creative. The world can keep that block as part of a shared build, while mining rules prevent its Creative origin from supplying Survival resources. A moderator can inspect the mark without changing it.

## Placement and access

A player already in Creative may place a reviewed material enabled for that world with
`sharecontrol.creative.place`, granted by default. An explicit denial cancels the placement.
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

When another plugin cancels placement or breaking, ShareControl preserves the previous block and mark state. If a supported mechanic could move, transform, or grant a resource from marked state but that mechanic's mark behavior is not implemented, reject the affected operation before the world changes or a resource is granted. Unrelated world actions continue normally.

## Pistons and explosions

Until mark movement and explosion filtering are supported, an affected mark, mismatched
record or unavailable position cancels the entire operation. Unmarked operations continue.

## Inspection

The planned `/sc inspect` command uses a read-only check. Check its permission before looking up the crosshair target or reading mark data. On denial, return immediately. For an authorized check, report marked, unmarked, material-mismatch, and unavailable states distinctly. Inspection leaves the mark unchanged.

See the [first gameplay gate](../release/criteria.md#first-gameplay-gate) and [structure gate](../release/criteria.md#structure-and-world-mechanics-gate) for the server scenarios that verify these outcomes.
