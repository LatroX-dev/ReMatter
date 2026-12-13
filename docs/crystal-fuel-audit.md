# Crystal fuel closed-cycle audit

`tools/audit_crystal_fuel.py` verifies the closed nine-crystal fuel set (`CrystalFuelData.ALLOWED`), every recipe producing a crystal core, the crystal-synthesis prohibition and base `rematter:matrix_crystal` clay-feedstock loop guard, and the audited fuel yields and generator rates.

## Generator throughput & closed-cycle safeguards (standalone)

- **Generator throughput & buffers:** Crystal Generator **`256 FE/t`** (`2,048,000 FE` buffer) · Industrial Crystal Generator **`2,048 FE/t`** (`8,192,000 FE` buffer, 8× faster) · Energy Reactor (`CRYSTAL` mode) **`16,384 FE/t` per Fuel Core**.
- **Audited burner yields:** **`64,000 FE` .. `1,280,000 FE` per crystal** (all enabled fuels exceed their full nominal preparation energy `6,000–16,000 FE`, stay within the `2,000,000 FE` ceiling, and keep Tier-1 strictly above Tier-0).
- **Why no base Crystal Fuel closed-cycle loop exists:** Burning consumes the crystal completely with zero matter recovery; `rematter:clay` (needed for `rematter:argil` and every `matrix_crystal`) has no environmental producer, and any active `rematter:clay` process must be Industrial Reactor gated (`min_field >= 4`, `requires_known_outputs: true`) with discounted process energy at least equal to the base `rematter:matrix_crystal` Crystal Generator burn yield implied by active `minecraft:clay_ball` / `minecraft:clay` synthesis batch ratios (coloured crystal variants additionally consume separate additive feedstocks); all nine crystals stay disabled in `rematter/synthesis`; and Energy Reactor efficiency multipliers stay `< 2.0x`.
- **Intentional late-game Energy Reactor location power (outside Crystal Fuel):** The Energy Reactor's `MATTER` mode intentionally supports two location-bound, renewable late-game power chains — End-void `rematter:void_condensate` (via `rematter:void_condensation` in `minecraft:the_end` over open void) and Overworld ocean `rematter:lithium` + `rematter:hydrogen` fusion (via `rematter:brine_pumping` over water, `rematter:saline_brine_refining`, and `rematter:water_electrolysis`) — both of which are net-positive at scale as dedicated late-game reactor power sources.

| Crystal fuel | Tier | Enabled | Burn yield | Full prep (nominal) | Net over prep | Burn time @ 256 / 2,048 FE/t |
| --- | ---: | :---: | ---: | ---: | ---: | ---: |
| `rematter:matrix_crystal` | 0 | yes | 64,000 FE | 6,000 FE | +58,000 FE | 250 t / 32 t |
| `rematter:ice_matrix_crystal` | 0 | yes | 96,000 FE | 12,000 FE | +84,000 FE | 375 t / 47 t |
| `rematter:copper_matrix_crystal` | 0 | yes | 128,000 FE | 14,000 FE | +114,000 FE | 500 t / 63 t |
| `rematter:amber_matrix_crystal` | 0 | yes | 192,000 FE | 14,000 FE | +178,000 FE | 750 t / 94 t |
| `rematter:ember_matrix_crystal` | 0 | yes | 256,000 FE | 10,000 FE | +246,000 FE | 1,000 t / 125 t |
| `rematter:violet_matrix_crystal` | 1 | yes | 384,000 FE | 14,000 FE | +370,000 FE | 1,500 t / 188 t |
| `rematter:blue_matrix_crystal` | 1 | yes | 512,000 FE | 14,000 FE | +498,000 FE | 2,000 t / 250 t |
| `rematter:leaf_matrix_crystal` | 1 | yes | 768,000 FE | 14,000 FE | +754,000 FE | 3,000 t / 375 t |
| `rematter:mint_matrix_crystal` | 1 | yes | 1,280,000 FE | 16,000 FE | +1,264,000 FE | 5,000 t / 625 t |

## Pack overlay status (`integrations/reforging/datapack`)

- **Enabled fuels:** `9` / `9` (`0` disabled).
- **External duplication safeguards:** All nine `rematter:*matrix_crystal` items are grouped in `#reforging:rematter/crystal_fuels`, excluded from Replication (`cant_be_scanned`, `cant_be_disintegrated`, `skip_calculation`), and assigned `emc: 0` by `integrations/reforging/merge_equivox.py` so external pack mods cannot duplicate crystal fuel for free FE.

## Auditing a custom modpack overlay

Run the audit script against any datapack directory before enabling or repricing crystal fuels:

```sh
python3 tools/audit_crystal_fuel.py --pack path/to/datapack
```

In addition to passing `--pack`, pack authors enabling crystal fuels alongside Replication, Equivox, Productive Bees, or Mystical Agriculture should verify that none of the nine `rematter:*matrix_crystal` items have an EMC value, Replication matter value, or zero-energy duplication route cheaper than their burner output.
