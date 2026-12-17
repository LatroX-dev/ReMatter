---
navigation:
  title: Primal Matter and cells
  icon: rematter:primal_cell_64k
  parent: index.md
  position: 15
item_ids:
  - rematter:primal_shard
  - rematter:deepslate_primal_ore
  - rematter:nether_primal_ore
  - rematter:end_primal_ore
  - rematter:primal_cell_16k
  - rematter:primal_cell_64k
  - rematter:primal_cell_256k
  - rematter:primal_cell_1m
  - rematter:primal_cell_4m
  - rematter:primal_converter
  - rematter:primal_crystal
  - rematter:primal_matrix_core
---
# A deliberately separate reserve

Primal Matter is a rare one-way resource, never a replacement silently pulled into ordinary manufacturing. Ordinary Matter Cells reject it; **Primal Cells hold only Primal Matter**. A Drive can hold both types, with separate totals. Ordinary processors see only ordinary stock.

| Source | Where it appears |
| --- | --- |
| Deepslate Primal Ore | New Overworld terrain, Deepslate at y −60 to −24 |
| Nether Primal Ore | New Nether terrain, Netherrack at y 16 to 96 |
| End Primal Ore | New outer End islands; the central island is excluded |

Mine with iron tools or better. One ore drops **one Shard** at base and benefits from **Fortune** (just like vanilla ores). **Silk Touch** keeps the ore block intact so you can crush it in a powered **Material Preparator** for **2 Primal Shards** or in a Precision 4 **Preparation Reactor** for **3 Primal Shards**. Each Primal Shard or Silk-Touch ore block loads **1,000 u** when loaded directly into a Primal Cell. Existing chunks are not refilled. Search time and actual find rates depend on terrain; different dimensions are not promised identical yields.

A Primal Cell has a moving Primal rail on its cartridge and mounted faceplate, beside its status lamp. The 16k and 64k recipes also show a separate static Violet crystal window; the 256k and 1M recipes use Primal Crystals instead.

## Load and transfer

<RecipeFor id="rematter:primal_cell_16k" />
<RecipeFor id="rematter:primal_cell_64k" />
<RecipeFor id="rematter:primal_cell_256k" />
<RecipeFor id="rematter:primal_cell_1m" />

The cells hold 16,000, 64,000, 256,000, 1,000,000, or 4,000,000 u. In the inventory, **right-click a Primal Cell with Shards, Silk-Touch ore or another Primal Cell**, or dock two Primal Cells in a **Cell Transfer Station**. Whole source items load only when they fit; cell transfer preserves the exact quantity and retains the empty source cell. Higher Primal Cell tiers upgrade from the previous tier in a crafting table, requiring empty, settled Primal Cells (transfer any stored Primal Matter into another cell first via right-click or a Cell Transfer Station so nothing can be lost).

Analyzer and Converter pay only from their own payment slot. Nearby Drive reserves are not automatically spent. Ordinary Decomposer profiles, AE2/RS crafting and chemical recipes cannot refill Primal from other matter.

## Explicit conversion

<RecipeFor id="rematter:primal_converter" />

Open the target picker and search by **name, symbol or stable ID**. Each allowed solid element shows its Primal-to-output ratio. Locked targets explain the missing research. Select a known target, choose a finite quantity, and Start. The flow runs from the payment Cell through the Converter to ordinary output storage; hover the destination to inspect the receiving **Drive position, Cell bay and free space**. Work waits for stock, energy, transfer work and output room. It creates no research and no finished machine or component.

One complete output batch must fit a single readable ordinary Cell whose substance and phase partition accepts it. Space split between Cells is insufficient for that batch. The displayed destination is the current first fit, not a reservation: the server checks again when committing. A missing destination leaves the payment Cell untouched.

| Target class | Primal for 1,000 u result | Base FE / duration |
| --- | --- | --- |
| Common | 1,000 u | 64,000 FE / 40 seconds |
| Scarce | 2,000 u | 96,000 FE / 50 seconds |
| Invented | 4,000 u | 128,000 FE / 60 seconds |

Type 250 to 8,000 u in steps of 250 and press **Enter** to check the price. You can also use the minus and plus buttons. Review the price before confirming. Splitting a batch does not improve the rate. There is no Repeat mode, external crafting pattern or automatic missing-ingredient replacement. Ordinary material never converts back into Primal.

## Making Primal Crystals

A Preparation Reactor with **Precision 4** stabilizes **1 Primal Shard** and **1 Matrix Crystal** into **1 Primal Crystal**. Read actual FE and duration in its preview. Primal Crystals support the [Discovery Lens](discovery.md), Primal upgrades, Primal Cables/Pipes, and [Entangled Links](links.md). They are not fuel or reclaimable Primal. Ordinary progression does not require them.
