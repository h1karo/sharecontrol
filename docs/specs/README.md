# Product specifications

These topics describe the agreed behavior of planned features. For their verification on a server, see the [release criteria](../release/criteria.md).

| Topic | Specification | Release evidence |
| --- | --- | --- |
| World policy, Creative admission and startup recovery | [World policy](world-policy.md) | [Configuration gate](../release/criteria.md#configuration-administration-messages-and-updates-gate) |
| Creative block origin, breaking, inspection, and supported world mechanics | [Block marks](block-marks.md) | [First gameplay gate](../release/criteria.md#first-gameplay-gate) |
| Inventories, trading, direct transfers and death drops | [Container access and transfers](container-access.md) | [Profile and transfer gate](../release/criteria.md#profile-and-transfer-gate) |
| Playable inventories, Spectator and interrupted switches | [Game-mode inventories](player-profiles.md) | [Profile and transfer gate](../release/criteria.md#profile-and-transfer-gate) |
| Entity interactions, item use and automatic output | [Resource production](production.md) | [Profile and transfer gate](../release/criteria.md#profile-and-transfer-gate) |
| Commands, permissions and localized replies | [Commands and messages](commands-and-messages.md) | [Commands gate](../release/criteria.md#configuration-administration-messages-and-updates-gate) |
| Compatible release checks | [Update selection](update-selection.md) | [Updates gate](../release/criteria.md#configuration-administration-messages-and-updates-gate) |

The release criteria also cover mode-specific player inventories, other item-transfer paths, configuration, administration, messages, and update checks. Those acceptance gates remain the source for their release evidence. Add a topic here when a durable behavior needs a separate public contract.
