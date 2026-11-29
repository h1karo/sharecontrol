---
{
  "routing": "Game actions, event cancellation, drops, experience or indirect mechanics",
  "scope": {
    "paths": [
      "**/src/**/{blocks,restrictions}/**"
    ],
    "contentPaths": ["**/src/**/*.{kt,java}"],
    "content": [
      "\\b(?:Block(?:Break|Place|MultiPlace|DropItem|PistonExtend|PistonRetract|Explode)Event|Entity(?:Explode|ChangeBlock)Event|BlockBreakDecision)\\b"
    ]
  },
  "includes": ["docs/architecture/README.md"]
}
---
# Game Events and Outcomes

For a new mechanic, state what remains in the world after the action and what the player can receive. Check the selected stage in the [release roadmap](../../ROADMAP.md) and its [acceptance criteria](../../docs/release/criteria.md). Do not infer implemented gameplay from a design document or an empty module.

- Distinguish an attempt, a decision, and a confirmed world change. Follow the selected architecture and verify that the source implements it. For the Paper design, the adapter gathers server facts, the core decides the outcome, and the adapter applies it. After an accepted placement, verify the resulting block and update its mark. Cancellation by another plugin preserves the position's previous state.
- For another player's Survival break, the outcome depends on origin, world policy, and player permissions. An ordinary block keeps vanilla drops. Protection of a Creative block keeps the block and its mark in place. An allowed Creative-block break suppresses both items and experience. Remove the mark only after a confirmed break. Unavailable data needs an explicit decision that stops resource delivery.
- For explosions, pistons, or transformations, check every part of the object and every affected position, including positions on opposite sides of a chunk boundary. A mechanism can act without a player. Apply world policy and origin to it. Stop a supported movement before the world changes if it could lose a mark.
- During acceptance on the exact target Paper 26.3 build, perform the action and inspect the world, the mark, and the drops received by another player. Compare with a neighboring ordinary block. Separately check the outcome when another plugin cancels the operation. Do this only once the selected stage implements the mechanic.
- For a material or mechanic identifier, trace current declarations and consumers, including stored records, catalogs, fixtures, tests, and documentation. [Shared identifier changes](60-change-workflow.md)
