# Material coverage

ReMatter uses reviewed, exact item IDs. The catalogue is maintained in [material_catalogue.json](../tools/data/material_catalogue.json); [generate_material_data.py](../tools/generate_material_data.py) reproduces the shipped item and fluid profiles, their separate synthesis permissions, the gas permissions, this page and its list. Tags help investigate candidates but never grant support at runtime.

The data catalogue contains **3051 item profiles** across **46 namespaces**, with **1098 explicit item synthesis outputs**. It also covers **19 fluids** (16 with synthesis) and **14 gas outputs**, and defines 99 substances in addition to the built-in core elements and compounds. Installing a supported mod does not imply that every item from it is supported. These are declared permissions before dependency filtering. Quartz gems and obsidian are disabled while Ender IO is loaded, unless a pack explicitly overrides them. Crystal-family outputs use the Material Synthesizer; every diamond form requires tier 2. The CSV includes dependency conditions, required machines, tiers and advancements.

## Quantities and material states

- One ordinary ingot or full dust uses a material batch of 1,000 units. Nine nuggets form one exact batch; individual nuggets are never rounded to 111 or 112 units. Every material family declares one exact batch, and each profile must hold a whole multiple of it. Where a recipe divides a constituent unevenly, the profile covers several items instead of rounding. Energy and duration scale with the same share, so a block costs as much as the ingots it contains.
- Nine Ender IO Ender Pearl Powder fragments contain the same constituents as one pearl. ReMatter's full powder and AE2 Ender Dust each contain a whole pearl's constituents. A JAOPCA pearl powder block can be made from nine tag ingredients of either size. ReMatter recovers one pearl equivalent and leaves its synthesis disabled.
- Four obsidian dusts contain the same silica and alumina as one natural obsidian block. A JAOPCA obsidian powder block contains nine dusts. Obsidian synthesis is disabled while Ender IO is loaded; the ReForging integration restores it with bonus-free milling and corrections to unsafe native return recipes.
- Compressed blocks use their reviewed recipe quantities. Quartz, Certus Quartz and uncharged Ember blocks use four crystals; ordinary metal storage blocks use nine ingots. JAOPCA powder blocks use their verified nine-powder recipe, not a ratio inferred from their name.
- Ores and raw metals are decomposition inputs only. Conservative recovery does not promise the yield of an external ore-processing chain.
- Crystalline silica remains distinct from sand and amorphous silica. Diamond and graphite are distinct carbon allotropes. No automatic conversion between these states is added.
- The Nether Quartz gem is disabled while Ender IO is loaded because grinding balls raise its milling output; ReForging restores it with bonus-free milling. Quartz dusts, nuggets and blocks remain synthesizable; a block mills into at most four gems.
- FTB Industrial Contraptions separates one Nether Quartz into three Silicon Gems. Its gems share the silicon ingredient tag with other mods. Oritech yields four silicon per sand with Silicon Wash, and ExtendedAE makes 24 from a blend batch containing six sand and additional quartz. Recovery uses 250 elemental silicon per interchangeable piece and 2,250 per nine-piece block. FTBIC's gem still requires its native Separator.
- Refined Obsidian dust retains the obsidian and diamond constituents of its infusion recipe. Refined Glowstone and Refined Obsidian ingots still require Mekanism compression. Decomposition recovers the constituents of the corresponding dust without recovering the machine's osmium reagent. Mystical essences and gemstones retain their tier identities.
- Uncharged Ember Crystal, corrupted Arcane Crystal, Stellarite and Dimensional Shard retain separate identities. Occultism's Gambler can produce Spirit-Attuned Gems from ordinary gems, so attuned gems and blocks are excluded from diamond recovery.
- Burnt Otherrock, Burnt Otherstone and Otherworld Ashes retain their processed states; they are not aliases for unburnt rock, logs or living wood.
- AppFlux insulating resin recovers only the one silicon item that every resin route uses, 250 silicon, because Applied Generators makes resin without glowstone and duplicates it. ReMatter models Oritech's finished plastic as polyethylene, `(C₂H₄)ₙ`. One polymer resin recovers four sheets' worth of carbon and molecular hydrogen, the best native centrifuge yield, so each sheet recovers a quarter of a resin. The block recovers nine sheets' worth. These profiles are for decomposition.
- Natural ice, packed ice and blue ice recover solid water. Each block equals one corresponding crushed item, and JAOPCA powder storage blocks contain nine. FTBIC and Refurbished Furniture compress both grades at 1:1, so recovery follows that lower bound, while synthesizing `minecraft:packed_ice` (`9,000` water) and `minecraft:blue_ice` (`81,000` water) charges full vanilla packing via `synthesis_matter`.
- ReMatter's diamond, emerald, lapis, amethyst and netherite powders recover the same amounts as their one-to-one grinding inputs.
- Netherite scrap and scrap dust both contain Netherium (`Nt`), a fictional constituent. Native routes make a Netherite Ingot from as little as one gold ingot and one scrap or one eighth of a gold dust and four scrap, so an ingot or dust recovers the smallest share of each, 500 gold and 1,000 Netherium, and none of them can be synthesized. Scrap storage blocks contain nine scrap batches. Ancient Debris provides one scrap batch through decomposition.
- Prismarine shards and crystals retain separate identities. Natural Prismarine contains four shards; the JAOPCA crystal block contains nine crystals. Ecologics Seashell Blocks contain nine shells; decorative shell tiles are outside this catalogue.
- `minecraft:coal`, `minecraft:coal_block`, `minecraft:charcoal`, graphite ingots/blocks (`64,000 FE` / `576,000 FE`), and `powah:uraninite` / `powah:uraninite_block` (`256,000 FE` / `2,304,000 FE`) may be synthesized at generator-safe FE costs, while coal/charcoal/uraninite ores, dusts, raw uraninite, and unreviewed combustible candidates remain decomposition-only. Nuclear fuel rods and isotope mixtures are outside these generic material profiles.
- Unenchanted damageable items with an explicit single-item profile may be decomposed in the Decomposer when item damage is their only nondefault component; recovered constituents scale strictly down by remaining durability, and zero-yield salvage is rejected. Empty ReMatter machines, Energy Cubes, Cell Transfer Stations, emptied unpartitioned Matter Cells and Matter Wrenches may also be decomposed into conservative floor shares of their crafting inputs while rejecting any stored items, fluids, energy, matter, fuel, partitions, links, active jobs, or unreadable data. All other nondefault item components are rejected. Machines, semi-finished metal parts (plates, gears, rods, wires), ore intermediates, and manufactured components remain strictly outside synthesis.
- Cross-mod duplicate synthesis outputs declare an explicit `synthesis_group` (e.g. `dust:copper`, `ingot:steel`). When `synthesis.unifyOutputs` is enabled in `rematter-common.toml` (default), the server collapses each group to a single canonical output according to `synthesis.modPriority` while the Decomposer and Analyzer continue accepting every variant.

## Alloys, compounds and mixtures

Reviewed alloys use the ingredients and output counts of the reference mod recipes. Where shared tags allow brands to be exchanged, recovery uses the smallest verified common quantities (and for mixed-origin alloys such as Invar, Netherite, Brass, Electrum, Enderium, Soularium, Redstone Alloy, Refined Obsidian, Refined Glowstone, and Fluix, separate `synthesis_matter` charges worst-case synthesis inputs while keeping dusts and metal parts decomposition-only). Oritech's lowest-cost Adamant recipe uses one nickel ingot and one diamond. Recovery-only profiles keep native production required when the full composition cannot be verified. The catalogue records the recipe basis or identifies a native mineral's composition as a ReMatter model.

The explicit synthesis list accounts for progression and equivalent constituent recipes. Finished Rhevon, Lumivex and Virelite require firing. The powders and their fired forms decompose into exactly the substances of their ingredients; Virelite keeps sand silica, quartz and clay bound instead of releasing elemental silicon, aluminum or gases. Mystical Agriculture alloys and gemstones recover their actual base and same-tier ingredients. Selected vanilla catalysts (`minecraft:echo_shard`, `minecraft:nether_star`, `minecraft:heart_of_the_sea`, `minecraft:heavy_core`, `minecraft:dragon_breath`) require tier 2 synthesis after acquisition; special loot, boss trophies and top-tier progression intermediates remain recovery-only (`occultism:echo_dust`, `minecraft:wither_skeleton_skull`, `minecraft:sculk_catalyst`, Supremium, Insanium and Awakened Supremium, Deorum, Stellarite and corrupted Arcane Crystal). Ender pearls remain synthesizable as a renewable mob drop. Their distinct essence grades preserve native upgrading. Thaumaturge Void Metal stays outside material recovery until its seed and aspect chemistry has a supported model.

Certus Quartz uses silica chemistry and retains its crystal structure. Fluix recovery yields 250 units of Certus per crystal or dust, while synthesizing `ae2:fluix_crystal` (`ae2:fluix_block`) uses full worst-case vanilla AE2 inputs (`synthesis_matter`) with `ae2:fluix_dust` and JAOPCA blocks remaining decomposition-only. Charged Certus Quartz, Applied Flux Redstone Crystal and Charged Redstone retain distinct state-preserving identities rather than collapsing into uncharged Certus Quartz or ordinary Redstone; their synthesis stays disabled so native charging and crystal formation remain required, and a Charged Redstone Block recovers nine Charged Redstone units. ExtendedAE Entro Ingots recover the smallest verified common batch across native alloying and synthesizer routes: 500 Entro, 500 gold and 500 Lapis Lazuli, with synthesis disabled.

Stone, cobblestone, deepslate, andesite, diorite, granite, tuff, basalt and blackstone share silica, alumina and calcium oxide. Their proportions are simplified gameplay compositions with 3,000 oxide units per block. Basalt and blackstone use the same proportions because Hextale transmutes either block into the other. Sandstone uses the same amount of silica as its four sand inputs. The mineral blend process supplies the solid feedstock for lava from the same three ingredients.

End Stone adds a small amount of Enderion (`Edr`) to silica and calcium oxide. Ten blocks provide the Enderion required by one Ender Pearl. Netherrack adds Cinderium (`Cdr`) to silica and alumina. Fifty blocks supply the Cinderium for one Glowstone Dust. Redstone contains silica and Arcane Essence (`Arc`). Calcite yields calcium oxide and carbon dioxide.

Fictional constituents have element-like symbols that never duplicate a real element. Each is conserved like an element; normal processes do not create or convert them. The list names the substances that contain each one:

- **Arcanium** (`Arc`): Arcane Crystal, Awakened Supremium Essence, Burnt Otherrock, Burnt Otherstone, Charged Redstone, Corrupted Arcane Crystal, Echo Dust Material, Imperium Essence, Inferium Essence, Insanium Essence, Otherworld Ashes, Prosperity Shard Material, Prudentium Essence, Redstone Crystal, Supremium Essence, Tertium Essence; held directly by 200 item profiles.
- **Astrion** (`Ast`): Sky Stone, Stellarite, Void Condensate; held directly by 67 item profiles.
- **Cinderium** (`Cdr`): Corrupted Arcane Crystal, Ember Crystal Material, Soulium Dust Material; held directly by 170 item profiles.
- **Enderion** (`Edr`): Dimensional Shard Material, Void Condensate; held directly by 129 item profiles.
- **Netherium** (`Nt`): held directly by 79 item profiles.
- **Quantium** (`Qnt`): Dimensional Shard Material, Echo Dust Material, Entro Crystal, Fluxite; held directly by 27 item profiles.
- **Vitalium** (`Vt`): Awakened Supremium Essence, Imperium Essence, Inferium Essence, Insanium Essence, Prismarine Crystal Material, Prismarine Shard Material, Prosperity Shard Material, Prudentium Essence, Soulium Dust Material, Supremium Essence, Tertium Essence; held directly by 8 item profiles.

Lapis Lazuli uses a simplified lazurite model with sodium, calcium, aluminum, silicon, oxygen and sulfur. Real lapis lazuli contains several minerals with variable proportions.

A common tag or atom formula alone does not grant synthesis or make distinct compounds, allotropes or crystals interchangeable.

## Item profiles by namespace

Counts below describe the shipped exact-ID catalogue. Optional profiles load only with their owning mod; dynamically registered JAOPCA items also require their exact item to exist.

| Namespace | Profiles | Synthesis outputs |
| --- | ---: | ---: |
| `advanced_ae` | 3 | 0 |
| `ae2` | 18 | 9 |
| `ae2omnicells` | 1 | 1 |
| `alltheores` | 277 | 95 |
| `appflux` | 7 | 2 |
| `appgen` | 6 | 2 |
| `aquaculture` | 3 | 0 |
| `bakeries` | 1 | 1 |
| `biomesoplenty` | 25 | 24 |
| `botania` | 251 | 99 |
| `colossal_reactors` | 36 | 14 |
| `croptopia` | 2 | 1 |
| `ecologics` | 2 | 2 |
| `enderio` | 52 | 31 |
| `energizedpower` | 39 | 13 |
| `exdeorum` | 25 | 0 |
| `extendedae` | 5 | 1 |
| `farmersdelight` | 11 | 8 |
| `fluxnetworks` | 1 | 0 |
| `forbidden_arcanus` | 17 | 3 |
| `ftbic` | 163 | 48 |
| `hextale` | 18 | 6 |
| `infinity_nexus_mod` | 114 | 45 |
| `integrateddynamics` | 5 | 2 |
| `jaopca` | 66 | 17 |
| `justdirethings` | 12 | 0 |
| `mekanism` | 115 | 45 |
| `mekanism_extras` | 10 | 0 |
| `mekmm` | 13 | 4 |
| `minecraft` | 624 | 370 |
| `mysticalagradditions` | 11 | 0 |
| `mysticalagriculture` | 61 | 37 |
| `nautec` | 11 | 1 |
| `occultism` | 36 | 18 |
| `oritech` | 81 | 28 |
| `powah` | 15 | 4 |
| `productivebees` | 2 | 0 |
| `refinedstorage` | 3 | 1 |
| `refurbished_furniture` | 1 | 1 |
| `regions_unexplored` | 34 | 28 |
| `rematter` | 178 | 7 |
| `replication` | 5 | 0 |
| `resourceunified` | 646 | 117 |
| `rftoolsbase` | 4 | 1 |
| `stellaris` | 20 | 4 |
| `thaumaturge` | 21 | 8 |

The complete list of item, fluid and gas entries is [material-coverage.csv](material-coverage.csv). Its `batch` column counts items for item profiles and millibuckets for fluid profiles. A zero synthesis count still permits analysis and supported decomposition.

## Fluids and gases

Fluid profiles use exact source-fluid IDs and explicit amount ratios. Flowing variants are not additional resources. Gas permissions allow a stored gas to leave through a chemical adapter; see [Integrations](integrations.md) for chemical-tube support and the distinction between external fluids and gases.

| Fluid | Batch | Matter | Synthesis |
| --- | ---: | --- | --- |
| `mekanism:brine` | 1000 mB | rematter:brine[gas]=1000 | yes |
| `mekanism:chlorine` | 1000 mB | rematter:chlorine[gas]=1000 | yes |
| `mekanism:ethene` | 1000 mB | rematter:ethene[gas]=1000 | yes |
| `mekanism:hydrofluoric_acid` | 1000 mB | rematter:hydrofluoric_acid[gas]=1000 | yes |
| `mekanism:hydrogen` | 1000 mB | rematter:hydrogen[gas]=1000 | yes |
| `mekanism:hydrogen_chloride` | 1000 mB | rematter:hydrogen_chloride[gas]=2000 | yes |
| `mekanism:lithium` | 1000 mB | rematter:lithium[gas]=10000 | yes |
| `mekanism:oxygen` | 1000 mB | rematter:oxygen[gas]=1000 | yes |
| `mekanism:sodium` | 1000 mB | rematter:sodium[gas]=1000 | yes |
| `mekanism:sulfur_dioxide` | 1000 mB | rematter:sulfur_dioxide[gas]=1000 | yes |
| `mekanism:sulfur_trioxide` | 1000 mB | rematter:sulfur_trioxide[gas]=1000 | yes |
| `mekanism:sulfuric_acid` | 1000 mB | rematter:sulfuric_acid[gas]=1000 | yes |
| `minecraft:lava` | 1000 mB | rematter:mineral_mix[liquid]=1000 | yes |
| `minecraft:water` | 1000 mB | rematter:water[liquid]=1000 | yes |
| `oritech:still_biofuel` | 1000 mB | rematter:ethanol[liquid]=1000 | no |
| `oritech:still_oil` | 1000 mB | rematter:crude_hydrocarbon[liquid]=1000 | no |
| `stellaris:hydrogen` | 1000 mB | rematter:hydrogen[gas]=1000 | yes |
| `stellaris:oil` | 1000 mB | rematter:crude_hydrocarbon[liquid]=1000 | no |
| `stellaris:oxygen` | 1000 mB | rematter:oxygen[liquid]=1000 | yes |

Gases that may leave storage as gas:

- `rematter:brine` (with `mekanism`)
- `rematter:chlorine` (with `mekanism`)
- `rematter:ethene` (with `mekanism`)
- `rematter:hydrofluoric_acid` (with `mekanism`)
- `rematter:hydrogen`
- `rematter:hydrogen_chloride` (with `mekanism`)
- `rematter:lithium` (with `mekanism`)
- `rematter:osmium` (with `mekanism`)
- `rematter:oxygen`
- `rematter:sodium` (with `mekanism`)
- `rematter:sulfur_dioxide` (with `mekanism`)
- `rematter:sulfur_trioxide` (with `mekanism`)
- `rematter:sulfuric_acid` (with `mekanism`)
- `rematter:water`

## Boundaries and remaining work

This is a material catalogue, not complete chemical coverage of every item in a modpack. Unsupported items are rejected; they are never converted to a guessed fallback substance. In particular:

- Charged Certus Quartz, Redstone Crystal and Charged Redstone use explicit state-preserving substances with synthesis disabled; they never interchange with uncharged Certus Quartz or ordinary Redstone.
- FTB Industrial Contraptions plutonium blocks and raw plutonium blocks use their verified nine-unit block ratio; Powah energized steel ingots and blocks use full worst-case synthesis (`64,000 FE` / `576,000 FE`), while niotic/spirited crystals, Just Dire Things storage blocks/celestigem and AdvancedAE quantum alloy remain recovery-only so native progression stays intact.
- Beyond reviewed Copper, Iron and Golden equipment salvage, modded tools, progression-tier armor, machines, inventory containers, storage cells, data patterns, artifacts and manufactured parts remain excluded until each has a reviewed composition and trade-loop audit. No generic recipe inversion is enabled.
- Vanilla logs/stems, planks, sugar cane, cactus, paper, honeycombs and Productive Bees wax use explicit Cellulose (`(C₆H₁₀O₅)ₙ`, sawmill-safe 6:1 log-to-plank ratio, separate from charcoal/carbon) and Beeswax (`C₃₀H₆₂O₂`) models. Modded foods, crops, tree species and decorative building products are not assigned a universal biomass or stone substitute; their chains remain a separate coverage task.
- Other registered fluids, fuels, potion mixtures, experience fluids, molten magical materials and nuclear isotope chains need explicit identities, units and cycle reviews.
- Native integration checks and pack balancing are separate from data generation. A parsed profile alone is not evidence of a completed gameplay or balance test.

For a new material request, include its exact item or fluid ID, mod version, the expected material form, relevant manufacturing and recycling recipes, and any stored data. Report it through the repository's "Material coverage gap" issue template.

## Further material review

Unprofiled items are rejected without consumption or substitution. Current follow-up reviews cover [organic feedstock, fluids and crop crates](https://github.com/LatroX-dev/ReMatter/issues/1), [additional progression materials and distinct charged states](https://github.com/LatroX-dev/ReMatter/issues/2), and [remaining generated JAOPCA forms](https://github.com/LatroX-dev/ReMatter/issues/3). Their tags alone grant neither decomposition nor synthesis. Nuclear materials, upgraded fuels and manufactured components remain excluded without an explicit reviewed model.
