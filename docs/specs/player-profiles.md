# Game-mode inventories

Survival, Creative and Adventure each have a separate set of inventory slots, equipment, offhand, selected hotbar slot and experience. On first login the server-assigned playable mode keeps the player's current items and experience. The other sets start empty. Spectator has no inventory profile. A first login in Spectator with existing items, experience or effects requires operator recovery.

A change into a mode requires its corresponding permission. The four nodes are `sharecontrol.mode.survival`, `sharecontrol.mode.creative`, `sharecontrol.mode.adventure` and `sharecontrol.mode.spectator`. All default to allowed. Paper and other plugins continue to control access to the game-mode command.

Empty the cursor and crafting grid before switching. A blocked or cancelled change preserves the current inventory, experience and effects. A confirmed switch between playable modes or into Spectator clears active effects. If another plugin prevents effect removal, ShareControl retains the journal and quarantines the player for recovery. Health and hunger remain with the player. A player entering a world that excludes Creative switches to Survival through the same inventory transition.

When the saved transition agrees with the player's mode and inventory, ShareControl reconciles it on login. An unreadable record or a disagreement blocks profile-dependent actions and places the player in quarantine. Operators can restore the affected player's complete record from a verified backup. [Profile recovery](../operations/profile-recovery.md)
