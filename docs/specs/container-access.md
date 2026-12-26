# Container access and item transfers

A Creative player needs an explicit grant for each transfer below. All six permissions default to false, including for operators. A grant lets the action proceed through ordinary Paper and plugin checks. A cancellation still applies.

| Permission | Creative action |
| --- | --- |
| `sharecontrol.creative.container` | Open and use the shared storage and block menus listed below |
| `sharecontrol.creative.trade` | Open a merchant, select a trade and buy items |
| `sharecontrol.creative.transfer` | Exchange items through another player's inventory |
| `sharecontrol.creative.equipment` | Use a horse equipment menu |
| `sharecontrol.creative.drop` | Drop items into the world |
| `sharecontrol.creative.pickup` | Pick up items and arrows |

The container grant can make Creative resources available to Survival players. It includes chests, trapped chests, ender chests, barrels, shulker boxes, hoppers, dispensers, droppers, crafters, furnaces, blast furnaces, smokers, brewing stands, beacons and lecterns. Vehicle storage includes chest and hopper minecarts and chest boats. The rule covers player input through these menus. Automatic transfers and machine output are separate actions.

Direct exchanges require a usable profile for both players in the same world. Each Creative participant needs the transfer grant, even when the Survival player opens the view. The standard Paper player view exposes four rows of storage. It does not expose the other player’s equipment. Rearranging your own equipment within your profile needs neither grant. Mixed pack animal equipment and chest views are unsupported in Creative. ShareControl does not provide a command to open someone else's inventory or manage custom trade plugins.

The lectern rule covers opening a lectern that already holds a book and taking that book. Placing a book on an empty lectern is a separate direct interaction.

## Opening a chest

| Player | ShareControl behavior |
| --- | --- |
| Creative, without the chest-access bypass | Deny the open attempt. The chest interface stays closed. |
| Creative, with the bypass | Allow the open attempt to proceed through the usual server and plugin checks. |
| Survival | Leave the open attempt to the usual server and plugin checks. |

A settled Spectator can view storage under ordinary server rules. Item changes stay blocked. A pending or quarantined Spectator cannot open the view.

## While a menu is open

ShareControl checks the current world, [profile](player-profiles.md) and grants again when you act. This includes clicks in the lower inventory, dragging, shift-click, number keys, offhand swaps, double-click collection, Creative cloning and cursor actions. Dropping from a shared menu requires both the menu and drop grants. Unknown Creative actions and unrecognized views are denied.

Recipe book requests in furnaces, blast furnaces and smokers require the same container access as manual insertion. ShareControl records the open menu, game mode and world when it first receives the recipe request. It cancels the request if that menu closes or any of those values differ at the final check. Paper does not identify the original menu if another plugin replaced it before ShareControl received the event.

A denied transaction leaves the slots and cursor untouched. A denied shared transaction schedules the same view to close on the next tick. Changing worlds also invalidates a shared view. If the cursor and temporary inputs might overflow Creative storage on close, ShareControl queues them for the owning profile. They return when that profile has room. A replacement menu stays open. While a profile is unavailable, even an explicit grant cannot move items.

If another plugin changes a crafting slot while ShareControl saves overflow, displaced items may require [operator recovery](../operations/profile-recovery.md). ShareControl retries once with the remaining items in the same Creative menu. Repeated interference or a persistent storage failure can prevent recovery because Paper cannot cancel the close.

## Crafter slot settings

Paper 26.3 exposes an inventory action for moving items into a crafter. Switching an empty slot on or off is a separate setting that affects hopper routing. Paper provides no cancellable event for that switch. ShareControl rechecks open crafter menus at tick start and closes a view that lost access. A slot setting can still change after revocation before this check. Item transfers continue to require permission at the action itself.

## Death

With a usable Creative profile, death releases no inventory items or experience orbs even with the drop grant. The world's `keepInventory` setting still determines whether the player keeps the inventory, cursor and temporary inputs. With the setting enabled, temporary items return through the Creative profile queue. If an input changes while ShareControl is discarding items, it cancels the death and restores the original inputs where possible. Displaced items require operator recovery. Ordinary Survival and Adventure deaths follow server rules. [Protected death and profile recovery](player-profiles.md) take precedence while a profile is blocked.

See the [profile and transfer gate](../release/criteria.md#profile-and-transfer-gate) for verification.
