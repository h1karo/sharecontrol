# ShareControl

ShareControl is a Minecraft plugin for servers where Creative builders and Survival players share a world. Its goal is to protect Creative builds and keep items earned in Survival separate from those obtained in Creative. This repository covers ShareControl 3.0.0 and later.

## Requirements

| Server platform | Minecraft version | Java version |
| --- | --- | --- |
| Paper | 26.3 | 25 |

The 3.0.0 candidate includes block protection, separate mode inventories, transfer controls, localized administration and compatible update checks. See the [Paper operating guide and tested scope](docs/release/paper.md) before installation and the [roadmap](ROADMAP.md) for planned platforms and versions.

## Installation

1. Back up the worlds, player files and plugin state together on a stopped server. Download `ShareControl-Paper26.3.jar` from [GitHub Releases](https://github.com/h1karo/sharecontrol/releases) or [build it from source](#build-from-source).
2. Run `stop` in the Paper server console. Once the server has stopped, copy the JAR into its `plugins/` directory, replacing any previous ShareControl JAR.
3. Start the server with Java 25 and wait for `Done` in the console. Check that the `Enabling ShareControl` line shows the expected plugin version and that no ShareControl errors appeared during startup.

Players and console senders can run `/sc help` for command syntax and `/sc version` for the installed version. Both commands also work under `/sharecontrol`. [Commands and languages](docs/specs/commands-and-messages.md)

Configure world overrides and recover from startup errors using the [world policy guide](docs/specs/world-policy.md). By default ShareControl checks for a compatible release at startup and every six hours. Operators receive a cached update notice on join. Operators can run `/sc update check` to check again. [Update checks](docs/specs/update-selection.md)

## Server languages

Edit `plugins/ShareControl/config.yml` to set `locale.console` and `locale.default`. In `auto` mode players use their client language when installed. Set `locale.mode` to `force` to give every player the default language. Copy `plugins/ShareControl/locales/en.properties` to `es.properties`, translate the values, then run `/sc locale check es` and `/sc reload`. After a plugin update, use `/sc locale sync es` to add missing entries and review the reported changes. [Translation maintenance](docs/specs/commands-and-messages.md#editing-and-reviewing-translations)

## Build from source

Install JDK 25 and set `JAVA_HOME` to its installation directory. From the repository root, run the included Gradle Wrapper to check the project and build the plugin.

| Platform | Command |
| --- | --- |
| Linux or macOS | `./gradlew check :paper:shadowJar` |
| Windows PowerShell | `.\gradlew.bat check :paper:shadowJar` |

The plugin JAR is written to `platforms/paper/build/libs/ShareControl-Paper26.3.jar`.

## Java and Kotlin integrations

ShareControl currently offers no supported Java or Kotlin API for third-party plugins or tools. Updates may break [source and binary compatibility](docs/architecture/README.md#java-and-kotlin-api-compatibility), even for code that uses `public` declarations.

## License

ShareControl is licensed under the GNU General Public License, version 3 or any later version (`GPL-3.0-or-later`). The full text is available in [LICENSE](LICENSE) and in the plugin JAR at `META-INF/LICENSE`.

## Project documents

- [Product specifications](docs/specs/README.md) and [release criteria](docs/release/criteria.md)
- [Architecture](docs/architecture/README.md) and [build and release guide](docs/development/build-and-release.md)
- [Branches and worktrees](docs/development/worktrees.md), [commit conventions](docs/development/commits.md) and [developer tools](docs/development/tools.md)
- [Kotlin conventions](docs/development/kotlin.md) and [testing](docs/development/testing.md)
