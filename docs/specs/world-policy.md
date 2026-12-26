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

If initial validation fails, the console identifies the configuration error. ShareControl keeps the file for correction and applies protection in every world. ShareControl checks the saved game mode before the player enters the world. A saved Creative player is refused even when the server forces Survival. A first-time player is refused if the server would start them in Creative. If the saved mode cannot be read, admission is also refused. During recovery on an online-mode server, a player whose save is still under their offline UUID is refused before Paper can rename that file. These checks leave the saved inventory and equipment intact. Switches into Creative are denied. For Survival, Adventure and Spectator, Paper applies its usual mode changes and forced login defaults. Correct the reported setting and run `/sc reload` or restart Paper. After a successful load, retry the switch and login. The corrected configuration controls admission again.
