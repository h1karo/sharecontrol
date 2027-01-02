# World policy and startup recovery

On first startup ShareControl installs `plugins/ShareControl/config.yml`. After saving edits, run [`/sc reload`](commands-and-messages.md) with `sharecontrol.command.reload` to apply world settings and translations together. If validation of the main settings fails, the previous settings and translations stay active. Version 1 accepts a default policy and overrides keyed by Paper world name. Name matching ignores case and applies whenever a world is used, including worlds loaded after startup. Names differing only in case make the configuration ambiguous. Persisted block identities use the world's UUID.

The shipped default selects `protect` for marked builds. To select reward-free dismantling in a second world and narrow its Creative building materials, replace the empty `worlds` mapping in the generated file with the following.

```yaml
worlds:
  quarry:
    marked-block-break: dismantle-without-rewards
    creative-materials: [stone, cobblestone]
```

Omitted override fields inherit the defaults. The default material list accepts reviewed materials. To allow Creative diamond ore, add `diamond_ore` to `defaults.creative-materials`. A world's list can narrow it again. An empty list admits no materials. The world policy supplies these decisions to the block handlers as they are introduced. Each feature declares its actions separately, including permission defaults and eligible senders.

If initial validation fails, the console identifies the configuration error. ShareControl keeps the file for correction and applies protection in every world. ShareControl checks the saved game mode before the player enters the world. A saved Creative player is refused even when the server forces Survival. A first-time player is refused if the server would start them in Creative. If the saved mode cannot be read, admission is also refused. During recovery on an online-mode server, a player whose save is still under their offline UUID is refused before Paper can rename that file. These checks leave the saved inventory and equipment intact. Switches into Creative are denied. When Paper forces a different allowed mode on login, ShareControl reconciles the saved mode and profile first and applies the server request through the profile journal. Correct the reported setting and run `/sc reload` or restart Paper. After a successful load, retry the switch and login. The corrected configuration controls admission again.

## Forced Survival

Use `creative-admission: false` in a world's override to exclude Creative there. Omitted values inherit the default, which allows Creative in a valid configuration. A Creative player entering a restricted world switches to their Survival profile. If a mode change is already pending, ShareControl checks the player's current world again when it settles. If another plugin cancels the Survival fallback, item and world actions stay restricted until the player switches to Survival or leaves the restricted world. At login the forced Survival exception applies only when the player has the Creative permission. If the assigned Creative mode is personally denied, [login admission](player-profiles.md) checks permissions in order of Survival, Adventure and Spectator. A veto or no permitted alternative refuses entry and preserves the source profile.

After login, a world check belongs to one visit. If the player changes worlds while ShareControl stops item use or waits for an inventory action to finish, the previous check ends. A player returning to a world that permits Creative keeps Creative. Each new restricted visit gets its own check, even on a return to the same world. A veto on that visit stands when the earlier check resumes. If item cleanup ends the visit after the forced switch has been prepared, ShareControl cancels the switch while it can still observe the event. The original profile stays active and the new world check waits for settlement.

The world exception applies once per forced switch. It belongs to the first matching Survival event ShareControl observes for that player, even if another plugin has already cancelled it. Lifting the cancellation on that same event before ShareControl decides preserves the exception. A second request requires the player's own Survival permission. If the first event stays cancelled and the second lacks permission, the player remains in Creative with their inventory and experience intact and the world's restrictions in force.

Paper does not identify which call created a mode event. If another plugin starts an identical switch before ShareControl sees the original event, ShareControl can see the nested event first. The same one-use rule applies in that order.
