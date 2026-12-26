# Entity interactions and automatic production

ShareControl stops a Creative source before an item, entity, block or experience reward can enter a shared world. It does not label a spawned entity and try to recover its drops later. A denial at the source leaves the hand, target and recipient unchanged. A cancellation by another plugin stays in force. Cancel a recipe at the craft event to preserve its ingredients. Paper can still spend them when a plugin cancels only the later transfer after crafting has begun. ShareControl does not refund that later cancellation, which could duplicate a partial delivery.

A [usable profile](player-profiles.md) must match the player's current mode. An unfinished switch, a refused login even if another plugin cancels disconnection, a quarantine or a world that excludes the current Creative mode blocks production. Spectator has no producing profile. Changing worlds or modes during a permission check invalidates the decision. An accepted item action reserves the profile until the start of tick end while Paper finishes the operation.

## Player actions

Each suffix below names a separate player permission under `sharecontrol.production.`, for example `sharecontrol.production.frame`. All default to allowed. An explicit denial can restrict an ordinary player. A grant still requires a usable Survival or Adventure profile and the server's own checks. Even operators cannot authorize an unsupported Creative source with these permissions.

| Action | Paper decision point | Ordinary result preserved |
| --- | --- | --- |
| `equipment` | Entity interaction and armor stand manipulation | Exchange the held stack with a stand or mannequin slot |
| `frame` | Entity interaction and item frame change | Insert, rotate or remove the displayed item |
| `feed` | Animal interaction with breeding food and entry into love mode | Use the food and allow normal offspring and experience later |
| `shear` | Interaction and player shearing events | Shear wool or block products, or cut leash connections |
| `interact` | Other direct entity interactions | Apply the held item, attach or detach a lead, interact with an animal or board a boat |
| `damage` | Attack, damage, hanging break or vehicle damage | A player or a player's projectile can damage the target and cause drops and experience |
| `fish` | Rod use, casting and catch events | Cast, reel in an entity or obtain a catch and experience |
| `bucket` | Item use, filling, emptying and capturing an entity | Exchange bucket contents and change the fluid or entity |
| `fertilize` | Bone meal use and player fertilization | Consume the input and grow the plant |
| `spawn` | Spawn item use, entity and hanging placement | Consume a spawn egg, vehicle, frame, painting, end crystal or stand and create the entity |
| `projectile` | Projectile item use (including white, brown and blue thrown eggs), bow shot and launch | Spend the input and launch the projectile |
| `item` | Other held item use (including placeable eggs), consumption and direct block inputs | Apply the item or replace its stack, including pots, hotbar shelves, campfires, jukeboxes, candle cakes, composters and activating explosive beds or charged respawn anchors |

Removing an item by attacking a filled frame requires both `damage` for the attack and `frame` for the removal. Insertion and rotation use `frame` alone. A projectile hit checks `damage` separately from launch. A projectile with an unresolved shooter cannot supply a damage reward. An identified non-player shooter does not borrow a player's grant. Breeding checks the player at feeding time. A later birth has no new player input.

### Choosing the action

Paper can apply an item to a block before trying the item's own use. ShareControl checks those steps separately. Putting a bucket or egg into a decorated pot uses `item`. Emptying a bucket into a cauldron uses `bucket`. A full composter or occupied jukebox can release its contents with an unrelated tool in hand. Bone meal fertilizes a growing sweet berry bush. On a fully grown bush the same click harvests berries and requires `item`. Applying ink, dye or honeycomb to a sign uses `item`. Carving a pumpkin or shearing a hive checks `shear`. An axe that revives a plain copper golem statue requires `spawn`.

Reviewed building materials use the world's [placement policy and mark settlement](block-marks.md). Sneaking with an item bypasses block activation so a reviewed building block can be placed against a pot. ShareControl leaves ordinary placement available where Paper allows it. A shelf accepts direct exchanges from the front. On a chiseled bookshelf, inserting a book or selecting an occupied slot checks `item`. A side click or a building block aimed at an empty slot can proceed to placement. If Paper supplies no hit position, ShareControl treats a partly filled front as occupied. Putting a book on an empty lectern is a direct input. Reading or taking an existing book follows the inventory rules. Changing a spawner with a spawn egg checks the spawner even while sneaking. Before the final eye can complete an End portal, all nine positions inside the ring must be ordinary. Paper can destroy their contents before replacing them with portal blocks.

### Entities and menus

Sneaking or an occupied boat seat allows access to storage. Actual boarding checks `interact` even at the water's edge or with an unrelated tool in hand. A named tag can rename a mob before its menu opens. A matching spawn egg can produce offspring before trading or accessing storage. An unrelated egg still allows the menu to open. Secondary use can reach the menu check on a tamed adult horse without a passenger or a tamed adult nautilus. Adult camels and camel husks can reach that check even with a passenger. In Creative, the equipment menu grant covers only ordinary horses. It does not grant direct equipment changes or access to a pack animal’s combined equipment and storage.

Moving or removing a lead checks `interact`, including a new fence knot. Cutting a connection checks `shear`, including another entity attached to a boat. Idle shears still allow the menu to open. Feeding an axolotl a tropical fish in a bucket requires `feed`. Capturing it with water checks `bucket`. Milking a cow or goat checks the animal interaction independently of the block at its feet.

Opening a [container](container-access.md), a storage vehicle or a trading screen uses the inventory rules. The production guard can deny use of the held item while leaving a block menu available. A shared inventory exception can deliberately introduce items into ordinary storage. These items have no individual origin record.

Plugins that need to preserve the input should cancel the initial interaction. Paper can spend the food before the love mode event and consume a matching egg despite a later spawn cancellation. ShareControl preserves those cancellations and does not issue replacement items.

## Automatic mechanisms

The source is a machine or container position, never a nearby player or the person who placed it. Under both `protect` and `dismantle-without-rewards`, only ordinary positions with readable, empty records can deliver resources. A mark, a material mismatch, a pending change or an unreadable record stops the protected operation. The machine retains its inputs. Direct block inputs and bucket operations also check the affected position before allowing a reward. No machine is an eligible Creative building material.

| Mechanism | Control point and result |
| --- | --- |
| Hopper | Check both inventories at transfer preparation and movement, including both halves of a double chest. Check the collecting hopper before taking an item entity. Ordinary items move once. |
| Dispenser and dropper | Check the machine and facing position before dispensing. A bucket can empty and leave one empty bucket. A dropper can move one item into its output container. |
| Crafter | Check the crafter and facing position before crafting, while ingredients are still present. An ordinary recipe may output into storage or the world. |
| Item-transporting entity | Check both halves of a double chest during target selection and sorting. A copper golem may move items between ordinary pairs. An unloaded partner prevents approval. A missing owner during sorting requires a location that resolves to a live double chest of the same size. If no eligible receiver exists, the golem can retain an ordinary load. |

Paper checks a golem's source at target selection. It retains that container and checks that it still exists before taking items. There is no second source event at extraction. No Creative source can place or mark a chest. The guard cannot detect another plugin rewriting ShareControl's private records in place between those steps.

Storage vehicles have no block mark. Creative creation of a vehicle is denied at use. The checks apply to ordinary server event paths. Administrative grants, plugins writing inventory contents directly, external markets and servers suppressing the corresponding events are outside this contract.

A marked piston load cannot break a supported attachment or fill a cell that would destroy a neighboring cactus under the [movement rules](block-marks.md). Neither cactus nor a support-dependent crop is an admitted Creative source. A hopper collecting an ordinary harvest does not turn its neighboring support into an item source. Automatic collection does not infer a player's identity from the farm.

See the [profile and transfer gate](../release/criteria.md#profile-and-transfer-gate) for verification.
