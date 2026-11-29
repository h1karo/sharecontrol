---
{
  "routing": "Block marks, inventory snapshots, stored formats, data migration or recovery",
  "scope": {
    "paths": [
      "**/src/**/{database,storage,profiles}/**",
      "core/src/main/kotlin/**/profiles/**"
    ],
    "contentPaths": ["**/src/**/*.{kt,java}"],
    "content": [
      "\\b(?:PersistentDataContainer|BlockMarks?|PlayerProfileStore|InventorySnapshot|ProfileTransition)\\b"
    ]
  },
  "includes": ["docs/architecture/README.md"]
}
---
# Storage and Profiles

Follow the [selected architecture](../../docs/architecture/README.md) for data ownership. On Paper, block marks belong to chunks, inactive profiles and transition state belong to players, and Minecraft owns the active inventory. Paper data-container access and codecs stay in the adapter. A secondary index may lag for search. A break decision needs authoritative state. The initial tree has an empty `:core` module and a minimal Paper entry point. Do not describe storage behavior as implemented until its source exists.

- Identify a position together with its world and identify a material with a stable key. Coordinate mark writes or moves with a confirmed world change. Distinguish a successfully read empty position, Creative origin, and unavailable data. On a read failure or unknown format, preserve the record for recovery and stop resource delivery that depends on it.
- For the inventory milestone, store each UUID's profile set and transition state separately. A snapshot carries empty slots, armor, offhand, selected slot, experience, and item data. Before switching, verify that the target profile is readable and temporary interface slots such as the cursor and crafting grid are empty. A cancelled switch leaves the original inventory in place. [Acceptance criteria](../../docs/release/criteria.md)
- After accepting a switch, save the unfinished transition data, apply the entire target set, and confirm the active profile after the game mode is confirmed. Close transfer paths while the mode and profile disagree. On join after a disconnect, reconcile the actual mode, transition number, and saved profiles. Reapplying a transition must produce the same items in the same slots. Preserve recovery data when the outcome is ambiguous.
- For marks, check chunk unload and server restart. For transitions, compare both players' state and check cancellation and recovery on both sides of the persistence boundary. Use the [release criteria](../../docs/release/criteria.md).
- Verify persistence at the real serialization boundary. A successful round trip between a new encoder and decoder can preserve the same shared mistake. Also read records in every supported format and malformed or unknown-version data. State whether a check exercised the production codec, PDC or disk storage, and a server restart.
