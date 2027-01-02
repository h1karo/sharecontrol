# Production and transfer checks

Use a disposable Paper 26.3 server matching [the qualification target](README.md#build-and-isolate-the-inputs) (build 273 in the rehearsal) with the candidate JAR, Java 25 and a second player. Keep the world, player data and logs outside the checkout. Record the JAR digest, server build, Java version and each result. Use Survival for the receiver and Creative for the builder. Keep the area ticking and within the players' simulation distance. Use a small test plugin with the public Bukkit/Paper APIs for the event cases below. Register any neighboring veto listener before running the relevant case. Record the event result separately from any effects applied by the test plugin. A dispatched event alone does not establish a native game outcome.

## Copper golem double chests

Set up three enclosed lanes. Coordinates below are absolute in the disposable overworld. For each lane choose `(x,dz)` from `(-14,0)`, `(18,0)`, `(2,42)`. Set stone at every `(x+i,90,z+dz)` for `i=-3..3` and `z=-19..-11`. Build a wall of stone at heights 91–93 on the perimeter of that rectangle. Leave the interior clear.

At `(x,91,-17+dz)` and `(x+1,91,-17+dz)` place copper chests. At `(x,91,-13+dz)` and `(x+1,91,-13+dz)` place ordinary chests. Use `Block.setBlockData(Bukkit.createBlockData("minecraft:copper_chest[type=left,facing=north]"), false)` on the first copper half and the corresponding `type=right` on the second. Use `minecraft:chest` with the same properties for the destination. Check `Chest.getInventory().getSize() == 54` on each pair. Use the far half's `getBlockInventory()` to place three amethyst shards in slot 0 of each source. The destinations start empty.

Seed the marked halves through the public chunk persistent data container. The key is `new NamespacedKey(shareControl, "block_mark_" + x + "_" + y + "_" + z)` and the type is `PersistentDataType.BYTE_ARRAY`. To create the supported attribution-only payload, write big-endian integers `0x5343424D` and `1`, a two-byte length followed by the UTF-8 material key without the namespace, then the two longs of the builder UUID. Use `copper_chest` or `chest` as appropriate. For an unreadable mark write version `99` in place of `1`. Record the bytes before the run.

- At `x=-14` put the unreadable mark on the far source half at `(-13,91,-17)`. The two source halves together must retain all three shards and the destination must stay empty.
- At `x=18` leave both pairs unmarked. The golem must deliver all three shards to the destination and hold none.
- At `x=2` put a valid mark on the far destination half at `(3,91,29)`. The source must empty, the destination must stay empty, and the golem must retain the three shards. Observe the denied destination validation.

Spawn one `CopperGolem` at each `(x+0.5,91,-14.5+dz)` with AI enabled. Keep the lanes loaded and ticking for 360 ticks. Record `ItemTransportingEntityValidateTargetEvent` and `ItemTransportingEntitySortEvent` results, both inventories and the golem's main hand. Inspect both halves, including the marked far half. Do not manually move the shards during this native AI check.

## What the rehearsal observes

The actors only log in. A server test plugin initiates each action. An accepted event alone cannot establish that the normal game interaction spends the item or pays a recipient.

| Action | Observed boundary |
| --- | --- |
| Mining and frame extraction | Paper handles player block breaks and attacks on the populated frame. Compare the resulting drops, surviving frame, marks and actual XP. The initial Creative block placement uses a dispatched event and a block set by the fixture. |
| Damage and death | Server damage calls exercise health, cancellation, death and drops. The fixture supplies the initial equipment and inventory. Compare player, observer, stored return and world before and after respawn. |
| Item use, buckets, crops, spawning, fishing, shearing, projectiles, feeding, frame insertion, interaction and equipment | Public events test authorization and cancellation. The fixture applies selected effects such as changing the block, setting an item, shearing the sheep or adding a catch and XP. These checks do not establish native use, launch, catch or delivery. |
| Shared windows, merchant, recipes and other players | Paper opens and closes supported views. Click, drag, purchase, recipe and equipment event decisions are observed separately. Where the fixture moves an accepted stack, only the decision and controlled balance are established. No native trade, enchanting or recipe-book action is claimed. |
| Dropping and picking up | Player drop and world pickup exercise the real inventory. Distinguish the original player recovering a dropped stack from a second player collecting machine output. |
| Crafting and collection | The fixture places one log only after an accepted input click. The server moves it through the hopper where applicable and processes the redstone pulse. Survival breaks the output barrels through the player API and picks up their drops. The test never credits planks to the player. |
| Automated transport | A redstone pulse, item pickup and AI sorting exercise the machines. Check inventories and entities after settlement. Manually dispatched validation events only test the listener. |

## Production permissions and effects

For each of `sharecontrol.production.item`, `bucket`, `fertilize`, `spawn`, `fish`, `shear`, `projectile`, `feed`, `frame`, `interact`, `damage` and `equipment`, verify the Survival default, then attach an explicit false and true for that node. Set the other relevant node to the opposite value when testing precedence. Use right-click-air `PlayerInteractEvent` with apple, water bucket, bone meal, cow spawn egg, fishing rod, shears and bow for the first seven. Use the matching public entity event for feed, frame, interact, damage and equipment. Assert the event verdict and unchanged input on denial. Remove the attachment after each case.

For a decision matrix, use a fresh Creative player, a Survival player and a third actor denied all four mode permissions on login. Cancel the third actor’s kick in the test plugin and confirm that the refused player stays connected with the original seven diamonds. For each of the twelve nodes above record these six separate cases.

| Actor and setting | Expected result |
| --- | --- |
| Creative with defaults | Denied |
| Survival with defaults | Allowed |
| Survival with only this node explicitly false | Denied |
| Refused session with this node true | Denied |
| Survival with a neighboring listener cancelling this event at LOWEST | Denied, verify the listener ran |
| Survival with the node true and no neighbor veto | Allowed |

Use the seven air interactions above and read `useItemInHand()`. For feed and interact use `PlayerInteractEntityEvent` on an adult cow with wheat and apple respectively. Use the same event with an apple on an empty frame and an armor stand for frame and equipment. For damage dispatch `PrePlayerAttackEntityEvent` with the cow as target and `willAttack` true. Check the cancellation result for these five events. Place five torches in the offhand before testing. Compare all actors’ full inventories, cursors and XP, entity identities, frame contents, stand equipment, target health and love mode before and after each dispatch. Do not apply any accepted effects in this matrix. Remove each permission attachment after checking. Record the separate game or fixture outcomes below.

For a real item-frame extraction, put one nether star in a frame with drop chance 1. Attack it once for each combination of `production.damage` and `production.frame` false/true. Only both true may remove the star and create one matching item; the frame must remain. Remove the test drop between cases. Compare Creative, permitted Survival and a denied player. Check equipment, feed, shear, bucket, crop and spawn outcomes against the event decision. If the test plugin applies an effect after a dispatched event, label it as a fixture-applied effect. Separately test native damage and verify health and drops or XP.

## Hopper and crafter

Place each source barrel at `(x,93,12)`, a downward hopper at `(x,92,12)`, a north-facing crafter at `(x,91,12)` with block data `minecraft:crafter[orientation=north_up]`, and a destination barrel at `(x,91,11)`. Put stone beneath the machines and keep the player nearby. Use `x=-5,-2,1,25,19,22`. Each input is one oak log. Test the source barrel at -5, 1 and 19 and the crafter directly at -2, 25 and 22.

At -5 and -2 use Creative with `sharecontrol.creative.container` unassigned. Verify opening is denied and the log remains with the player. At 1 and 25 use Survival with that node explicitly false. At 19 and 22 give Creative an explicit true. Open the target, dispatch a shift-click and apply the one-log transfer only if accepted. Close the view and remove the attachment. Wait 40 ticks. Record source, hopper and crafter counts. Power each crafter by placing a redstone block at `(x,91,13)` with normal physics. After 18 ticks require zero output at -5 and -2 and four planks at each positive lane. Creative with no container grant must be unable to open the destinations. Have the Survival receiver break the four output barrels in order at x=1, 25, 19 and 22. Wait 30 ticks for pickup at each barrel. Require the plank count to progress from 0 to 4, 8, 12 and 16 with no ground items after each pickup. Require 16 planks in the receiver, zero in Creative and no source, hopper, crafter or world leftovers.

The automated probe adds two directly supplied lanes with an explicit Creative grant. At x=7 cancel `CrafterCraftEvent` at HIGHEST. Require the log to remain in the crafter and the destination to stay empty. Keep x=10 unpowered until the receiver holds 16 and the ground is clear. Then pulse only that lane and cancel `InventoryMoveItemEvent` for the plank output. On build 273 the log was spent, the destination remained empty and one stack of four planks appeared in the world. Check the observer still has 16 and Creative has none. This neighbor veto happens after crafting and does not protect the ingredient. Empty-slot configuration without movement has no separate cancellable event on this build. Record that limit.

## Protected machines and automated pickup

Use a fresh world and the same four-block layout as the hopper and crafter test. Keep all chunks ticking. These lanes reuse coordinates from the previous test. Seed one oak log in the source barrel at each x. Use the chunk mark format above with the actual material key of the marked block. Wait 35 ticks, record every inventory, pulse each crafter at z=13, then check again 15 ticks later.

| x | Initial condition | Expected result |
| --- | --- | --- |
| 1 | No marks | Log reaches the crafter and becomes four planks in the output |
| 4 | Mark the source barrel | Log stays in source |
| 7 | Write an unreadable mark on the hopper | Log stays in source |
| 10 | Mark the crafter | Log stays in hopper. Before the pulse add a second log directly to the crafter. Both must remain |
| 13 | Write an unreadable mark on the output barrel | Log reaches the crafter and stays there |
| 16 | Cancel `CrafterCraftEvent` at HIGH | Log stays in the crafter |

All blocked lanes must have zero output. Count the two supplied logs separately at x=10. A direct fixture deposit tests crafting independently of automated insertion.

At (x,91,17) face each machine north and power it with a redstone block immediately south. Use a single item in slot zero. At x=1, 4 and 19 use dispensers with water buckets. Enclose the target at z=16 on both sides and at z=15 with stone and keep a solid floor. Leave 1 unmarked, mark 4 and cancel `BlockPreDispenseEvent` at HIGH for 19. Only 1 should leave an empty bucket and a water source. At 7 and 10 use droppers facing empty barrels with one gold ingot in each dropper. Leave 7 ordinary and write an unreadable mark on 10. Only 7 transfers its ingot.

Finally place downward hoppers at (1,91,21) and (4,91,21) with solid blocks beneath. Mark only the second. Drop one emerald centered 1.1 blocks above each hopper with zero velocity. Keep players away from the drops. After 50 ticks require one emerald in the first hopper, none in the second and exactly one emerald on the ground. Record the machine, destination and ground balances before resetting the world.

## Containers, lecterns and stale views

Check the six `sharecontrol.creative.` nodes `container`, `transfer`, `equipment`, `drop`, `pickup`, `trade` have false defaults. Test each independently with explicit false and true and an ordinary Survival control. Include chest, trapped chest, barrel, shulker box, hopper, dispenser, dropper, crafter, furnace, blast furnace, smoker, brewing stand, ender chest, storage minecart and hopper minecart. Put seven diamonds in the player's slot 0. Denied open must leave both inventories intact. With a grant, dispatch a shift-click, apply only the accepted move, then return the stack. Revoke the grant while the view is open and repeat. Check cursor, source, destination and observer. Place a hopper beneath the chest and confirm it receives no unauthorized player input.

For the six controls, use these separate cases.

- `container` opens block storage and ender chest. A grant does not open a player's inventory or a merchant. A horse's equipment inventory requires `equipment` instead. Test the horse with only equipment granted and then revoke it while open.
- `transfer` opens the other player's inventory. With only container granted, the peer view must be denied. With transfer granted, move a stack once and return it. Revoke transfer and require denial on the same view. A lower-inventory-only click or drag remains independent of equipment permission.
- `trade` opens a test merchant with one emerald for one flint. With container alone, the merchant must remain closed. With trade granted, dispatch `TradeSelectEvent` and `PlayerPurchaseEvent`. Replace the view in the purchase listener and require denial. Reopen, revoke trade and require both events to be denied without changing the offer.
- `drop` controls dropping seven diamonds from the hand. With no grant, the stack stays and no item appears. Grant drop and verify one world stack of seven. With pickup denied, place that stack at the player with pickup delay zero. Grant pickup and require one return to the same player. Check the observer never receives it.

Exercise left/right, shift, number key, offhand swap, double click, middle click, cursor swap, creative click, drag and drop from the open view. Cancel from a neighboring listener, and separately attempt to reopen a denied click at higher priority. Require unchanged balances. Replace the view before the scheduled close and verify the replacement survives. Revoke with two apples on the cursor, wait three ticks and check the view closes and the cursor returns once. Repeat across a world change with a replacement view opened during the change. A stale view must not transfer items.

Place a lectern with one writable book. Deny and grant container access, then dispatch `PlayerTakeLecternBookEvent` on the open lectern. Replace the view during the event and require denial with the book retained. Reopen, revoke, and repeat. With a fresh grant, apply a single accepted transfer and verify the book moves once. Include the same-view close/reopen and replacement checks for beacon effects.

## Recipes, death and recovery

For furnace, blast furnace and smoker, open the appropriate inventory with container permission. Place four beef or four raw iron in the player inventory and two apples on the cursor. Dispatch the matching `PlayerRecipeBookClickEvent` with both bulk settings. Use `minecraft:cooked_beef` for the furnace, `minecraft:iron_ingot_from_blasting_raw_iron` for the blast furnace and `minecraft:cooked_beef_from_smoking` for the smoker. Test neighbor cancellation, accepted transfer applied by the fixture, revocation during dispatch, view replacement and mode/world changes. A denied request leaves ingredients and cursor unchanged. For a successful controlled transfer, move the four ingredients from the player to the input slot only after the event is accepted, then reset both slots. When a neighbor revokes access during dispatch, preserve the four ingredients and two apples. Wait three ticks after revocation and check that the old view closed. Replace the view during dispatch in a separate case and check the new view survives. Compare the actual input and result slots when testing native crafting. Do not infer recipe consumption from the event verdict alone.

For a full Creative inventory, fill all 36 slots with 64 diamonds. Open a crafting menu, put 11 and 5 lapis in separate grid slots and three apples on the cursor. Start the builder at level 12 with zero progress toward the next level and grant Creative drops. Compare ordinary death, cancellation at HIGH and closing the menu during `PrepareItemCraftEvent` with `keepInventory` off (`death`, `nestedcancel`, `nested`) and on (`keepdeath`, `keepcancel`, `keepnested`). Check for item entities, XP orbs and any gain by the Survival observer throughout. A canceled death leaves the grid, cursor, 2,304 diamonds and builder XP intact. A normal death with keepInventory false clears them without drops or observer credit. With keepInventory true, expect 2,304 diamonds and a Creative queue containing the three original input stacks through respawn. Free three slots and verify 2,112 diamonds, 16 lapis, three apples and no recovery entries. After respawn, expect level 0 with retention off and level 12 with retention on, both with zero progress. Recheck builder XP and item balances after recovery and again after another slot change.

For `keepnestedfail`, use the same menu inputs, level and drop grant with `keepInventory` on. Empty the builder's inventory before death. While the first grid input clears, replace the five lapis in the second slot with two bricks and close the same view recursively. Expect one retention failure diagnostic with the changed input as cause and no unhandled event error. Death must be canceled without a respawn. After five ticks and again four ticks later, verify one manual archive containing three apples and 11 lapis, an empty automatic queue, an empty grid and empty inventories and cursors for both players. The same single item entity must hold two bricks within six blocks of the workbench. Check level 12 with zero progress, no XP orbs and no gain by the Survival observer.

For a nested close or failed clear, have a neighboring `PrepareItemCraftEvent` listener replace the first cleared grid slot with two bricks. Check the original 11 lapis in the unassigned recovery archive. For a failed death clear, verify death is canceled and the other inputs remain in the menu. For a close, verify the remaining inputs are held for Creative, with no world drop. Switch to Survival and confirm they cannot be claimed. Return to Creative, free three slots and verify exactly three apples, five lapis and two bricks return, 2,112 diamonds remain, and the archive bytes stay unchanged. Preserve the stopped player and world data if any balance differs.