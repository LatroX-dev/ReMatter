---
navigation:
  title: Crystal power
  icon: rematter:crystal_generator
  parent: index.md
  position: 19
item_ids:
  - rematter:crystal_generator
  - rematter:industrial_crystal_generator
  - rematter:thermal_gradient_generator
  - rematter:photovoltaic_generator
  - rematter:wind_generator
  - rematter:resonance_generator
---
# Consume loose crystals for power

Build your first Crystal Generator before powering a machine. In the Hand Preparator, mix a plain Matrix Crystal with redstone to make the **Ember Matrix Crystal**. At the crafting table, put the Ember crystal at the top center, a Machine Frame between two copper blocks in the middle, and a Control Circuit between two Structural Bars at the bottom.

Place the side or rear of the generator against an enabled power input. Insert a loose Matrix Crystal as fuel. A plain crystal provides **64,000 FE**. The Ember crystal built into the generator stays in place. Use Matter Cables when you want to reach more machines.

<RecipeFor id="rematter:crystal_generator" />
<RecipeFor id="rematter:industrial_crystal_generator" />

Standalone and ReForging definitions allow the base Matrix Crystal and all eight coloured Matrix Crystals, yielding **64,000 to 1,280,000 FE** depending on the pigment tier (`matrix_crystal` 64,000 FE, Ice 96,000 FE, Copper 128,000 FE, Amber 192,000 FE, Ember 256,000 FE, Violet 384,000 FE, Blue 512,000 FE, Leaf 768,000 FE, Mint 1,280,000 FE). Burning destroys the crystal completely with no matter recovery, and each tier rewards its material and preparation effort.

| Generator | Generation | Internal buffer | Energy per permitted crystal |
| --- | --- | --- | --- |
| Crystal Generator | 256 FE/t | 2,048,000 FE | 64,000 to 1,280,000 FE |
| Industrial Crystal Generator | 2,048 FE/t | 8,192,000 FE | 64,000 to 1,280,000 FE |

Insert permitted fuel and connect an enabled power output. The industrial model buys power per tick and buffer headroom, not better yield. Other FE sources remain usable.

Unspent crystal energy stays separate from the output buffer. A fresh crystal is only consumed once its full yield fits into free buffer space (or once the buffer is empty for oversized data-pack fuels). Full output pauses and never consumes another crystal, while any already-started balance stays safely paused across moves or reloads. A fuel reload does not reprice consumed fuel. No spent crystal remains to reclaim in addition to its FE.

**Primal Cells and Primal Crystals are not fuel.** Packs may override or disable individual fuel entries via `data/rematter/rematter/crystal_fuel/*.json`.

## Passive environmental generators

For remote outposts, baseline network power, or fuel-free infrastructure, ReMatter provides four passive environmental generators. They consume and create zero matter and scale with placement, altitude, weather, or dimension instead of fuel throughput:

| Generator | Silhouette | Output | Buffer | Best environment |
| --- | --- | --- | --- | --- |
| Thermal Gradient Generator | 1×1 sculpted exchanger | 48–192 FE/t (up to 240 FE/t in the Nether) | 512,000 FE | Lava/Magma/Fire/Campfire below + Water/Snow/Ice/Packed Ice/Blue Ice above (up to ×2.0; shields direct light from below, though Packed or Blue Ice is recommended near ambient torches or side lava) |
| Photovoltaic Generator | 1×1 low-profile slab | up to 224 FE/t | 512,000 FE | Open sky in sunlit dimensions (clear noon peak, reduced in rain, 0 at night or in Nether/End; outputs cleanly from underneath for flush rooftop arrays) |
| Wind Generator | 1×3 tower + 3-blade rotor | 48–384 FE/t | 512,000 FE | Unobstructed 3×3 front airflow and at least 3 blocks base-to-base spacing (2 clear blocks between towers) in open sunlit atmosphere; scales linearly from Y=64 to Y=192+, boosted in rain (×1.25) and storms (×1.5) |
| Resonance Generator | 1×2 open harmonic pylon | 128–640 FE/t (up to 1,152 FE/t with 4 Efficiency Upgrades) | 2,048,000 FE | Projects harmonic beams to up to 5 natural Primal Ore blocks within 5 blocks (128 FE/t each) or siphons 512 FE/t over open Void in The End. Accepts up to 4 Efficiency Upgrades for compact range (up to 7 blocks), up to 9 linked ores, up to 768 FE/t End Void output, and an expanded buffer |

<RecipeFor id="rematter:thermal_gradient_generator" />
<RecipeFor id="rematter:photovoltaic_generator" />
<RecipeFor id="rematter:wind_generator" />
<RecipeFor id="rematter:resonance_generator" />

All four passive generators, both Crystal Generators, and the Energy Reactor include a built-in FE item charging slot for Portable Energy Cells and FE tools, along with standard ReMatter side-port configuration, Redstone control, Security modes, Matter Wrench rotation/dismantling, and live Terminal Monitor power telemetry.
