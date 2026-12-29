# ShareControl release roadmap

The [architecture guide](docs/architecture/README.md) describes the features currently wired into Paper. Use release evidence for the exact JAR, server build and Java runtime to determine tested support.

The stages below give the intended release order. Each release will list the server builds and Java versions on which its JAR passed the gameplay checks.

| Stage | Release target |
| --- | --- |
| 1. First working release | **Paper 26.3.** Protect Creative builds in a shared Survival world, keep player inventories separate across modes, and let moderators inspect block origin. See the [first-release acceptance criteria](docs/release/criteria.md). |
| 2. Previous Paper version | **Paper 26.2.** Extend support while keeping 26.3 covered. Test the same Paper JAR on both versions. |
| 3. Optional older Paper line | **Paper 26.1.x.** Evaluate **26.1.2** first. Add it to the supported set if the port is practical and the gameplay checks pass. PaperMC lists 26.1.1 and 26.1.2 in this line and has no 26.0 release. [Paper version catalogue](https://fill.papermc.io/v3/projects/paper) |
| 4. Spigot | Introduce a shared **Bukkit adapter**. Start with Spigot 26.3, then cover the older Minecraft versions accepted for Paper, in the same order. |
| 5. CraftBukkit | Test the same Bukkit JAR on CraftBukkit for those Minecraft versions. List each version in the release notes once it passes on CraftBukkit itself. |

Folia and Fabric remain possible future targets outside this release sequence.
