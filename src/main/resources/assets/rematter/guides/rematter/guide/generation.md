---
navigation:
  title: Crystal power
  icon: rematter:crystal_generator
  parent: index.md
  position: 19
item_ids:
  - rematter:crystal_generator
  - rematter:industrial_crystal_generator
---
# Consume loose crystals for power

Build your first Crystal Generator before powering a machine. In the Hand Preparator, mix a plain Matrix Crystal with redstone to make the **Ember Matrix Crystal**. At the crafting table, put the Ember crystal at the top center, a Machine Frame between two copper blocks in the middle, and a Control Circuit between two Structural Bars at the bottom.

Place the side or rear of the generator against an enabled power input. Insert a loose Matrix Crystal as fuel. A plain crystal provides **32,000 FE**. The Ember crystal built into the generator stays in place. Use Matter Cables when you want to reach more machines.

<RecipeFor id="rematter:crystal_generator" />
<RecipeFor id="rematter:industrial_crystal_generator" />

Standalone and ReForging definitions allow the base Matrix Crystal and all eight coloured Matrix Crystals, yielding **32,000 to 640,000 FE** depending on the pigment tier (`matrix_crystal` 32,000 FE, Ice 48,000 FE, Copper 64,000 FE, Amber 96,000 FE, Ember 128,000 FE, Violet 192,000 FE, Blue 256,000 FE, Leaf 384,000 FE, Mint 640,000 FE). Burning destroys the crystal completely with no matter recovery, and each tier rewards its material and preparation effort.

| Generator | Generation | Internal buffer | Energy per permitted crystal |
| --- | --- | --- | --- |
| Crystal Generator | 256 FE/t | 640,000 FE | 32,000 to 640,000 FE |
| Industrial Crystal Generator | 2,048 FE/t | 2,560,000 FE | 32,000 to 640,000 FE |

Insert permitted fuel and connect an enabled power output. The industrial model buys power per tick and buffer headroom, not better yield. Other FE sources remain usable.

Unspent crystal energy stays separate from the output buffer. A fresh crystal is only consumed once its full yield fits into free buffer space (or once the buffer is empty for oversized data-pack fuels). Full output pauses and never consumes another crystal, while any already-started balance stays safely paused across moves or reloads. A fuel reload does not reprice consumed fuel. No spent crystal remains to reclaim in addition to its FE.

**Primal Cells and Primal Crystals are not fuel.** Packs may override or disable individual fuel entries via `data/rematter/rematter/crystal_fuel/*.json`.
