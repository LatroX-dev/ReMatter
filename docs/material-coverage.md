# Material coverage

ReMatter uses reviewed, exact item IDs. The catalogue is maintained in [material_catalogue.json](../tools/data/material_catalogue.json); [generate_material_data.py](../tools/generate_material_data.py) reproduces the shipped item and fluid profiles, their separate synthesis permissions, the gas permissions, this page and its list. Tags help investigate candidates but never grant support at runtime.

The data catalogue contains **23858 item profiles** across **181 namespaces**, with **1557 explicit item synthesis outputs**. It also covers **19 fluids** (16 with synthesis) and **14 gas outputs**, and defines 99 substances in addition to the built-in core elements and compounds. Installing a supported mod does not imply that every item from it is supported. These are declared permissions before dependency filtering. Quartz gems and obsidian are disabled while Ender IO is loaded, unless a pack explicitly overrides them. Crystal-family outputs use the Material Synthesizer; every diamond form requires tier 2. The CSV includes dependency conditions, required machines, tiers and advancements.

## Quantities and material states

- Only ingredients consumed by the recipe count towards recovery. For example, Croptopia bacon returns the protein and water from pork. The knife stays in the crafting grid, so it contributes no iron or cellulose. The same rule applies to returned food presses and Botania pattern placeholders.

The [coverage list](material-coverage.csv) shows what a batch returns in `matter` and what it costs to make in `synthesis_matter`. If the list names mods in `synthesis_matter_requires_mods`, the higher price applies only when all of them are present. Otherwise the base batch in `matter` is charged. A blank cost on an item or fluid means that synthesis is disabled. Gas rows describe direct exports from storage.

- Wild blossoms from supported mods yield 200 units of cellulose and 400 units of pigment per item. These recovery amounts are independent of flower height and external dye recipes. Leaves and mushrooms return one foliage share, saplings return two. Seeds and grains return starch. Selected fruits and vegetables return the same constituents as small fruit and root crops.
- Synthesis has its own list of approved plants. A small wild blossom costs 200 cellulose and 2,400 pigment, a large one costs 400 cellulose and 4,800 pigment. These costs account for dye extraction. Selected leaves cost 800 cellulose to cover sapling and stick drops. Some crops and seeds require extra material to cover cutting or processing.
- A flower tag can also contain leaves, crops or functional blocks. Only the listed IDs are accepted. Selected Botania flowers such as the Pure Daisy and Endoflame return only the cellulose from their petals. A diamond cane from Growable Ores returns 200 cellulose. It yields no diamond. None of these plants can be synthesized.

- One ordinary ingot or full dust uses a material batch of 1,000 units. Nine nuggets form one exact batch; individual nuggets are never rounded to 111 or 112 units. Every material family declares one exact batch, and each profile must hold a whole multiple of it. Where a recipe divides a constituent unevenly, the profile covers several items instead of rounding. Energy and duration scale with the same share, so a block costs as much as the ingots it contains.
- Nine Ender IO Ender Pearl Powder fragments contain the same constituents as one pearl. ReMatter's full powder and AE2 Ender Dust each contain a whole pearl's constituents. A JAOPCA pearl powder block can be made from nine tag ingredients of either size. ReMatter recovers one pearl equivalent and leaves its synthesis disabled.
- Four obsidian dusts contain the same silica and alumina as one natural obsidian block. A JAOPCA obsidian powder block contains nine dusts. Obsidian synthesis is disabled while Ender IO is loaded; the ReForging integration restores it with bonus-free milling and corrections to unsafe native return recipes.
- Compressed blocks use their reviewed recipe quantities. Quartz, Certus Quartz and uncharged Ember blocks use four crystals; ordinary metal storage blocks use nine ingots. JAOPCA powder blocks use their verified nine-powder recipe, not a ratio inferred from their name.
- Selected AE2, Refined Storage and Cable Tiers parts return the materials shared by their supported crafting routes. A red smart dense cable gives 500 Certus Quartz and 1,000 silica. Dye and interchangeable coatings add no credit. Empty devices and clear stored settings before recycling.
- Frame batches use the wood in their shared frame. Four pyramids or two slabs account for one cube. Very small pieces need larger batches. A rice bag from Farmer's Delight returns the starch of nine rice grains. Glass doors retain their glass even when recolored.
- Ores and raw metals are decomposition inputs only. Conservative recovery does not promise the yield of an external ore-processing chain.
- Hold Shift to preview a whole-batch recovery example. The example uses explicit synthesis permissions and full synthesis costs. The Route Finder lists any intermediate process and focus catalyst. A field of four supports discharging Certus Quartz or Hextech, separating Redstone crystals and recovering four Imperium from one Supremium. Carbon can be crystallized into graphite if a graphite output is available.
- High-field reclamation costs 1,600,000 FE per cycle and requires Field 12, a reusable Primal Matrix Core and a known product. Ember, Entro, Stellarite, Fluxite and corrupted Arcane Crystal each yield only silica. Insanium and Awakened Supremium each yield one Imperium. Two Life Essences supply one batch of amethyst. These conversions discard the original special properties.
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
- [Equipment components](../tools/data/equipment_components.json) and [assembly components](../tools/data/assembly_components.json) list additional recovery inputs. A supported tool or weapon returns its listed materials in proportion to remaining durability. Each amount rounds down separately. A half-worn iron sword returns 1,000 iron plus 50 cellulose, or 10 cellulose with Mekanism. A brush also returns the feather's protein and its handle.
- Wooden heads count 100 cellulose per plank. Stone heads count 500 each of silica, alumina and calcium oxide per stone. Each wooden stick adds 100 cellulose, reduced to 20 with Mekanism. Only the handle share changes when the head is wooden too. Steel has a common iron share. Iron handles add their iron separately.
- A Netherite upgrade retains the diamond core and adds 500 gold and 1,000 Netherium per ingot. The template gives no additional credit. With Apotheosis, alternate recipes cap iron, gold or diamond armor at four pieces of the corresponding material. The cap carries through to upgraded diamond armor. Unenchanted gear of identical condition returns the same amount regardless of its origin, including trades and loot. Stored repair costs prevent salvage. A grindstone can remove that history.
- Eight Powah dielectric rods return 1,125 iron and 250 clay in either orientation. Each supported Supplementaries way sign returns the share paid for a single signpost piece. The Route Finder suggests the original log, stem or bamboo block when it is on the synthesis list and the returned materials can cover its cost. The Decomposer also accepts selected crop crates, seed bags, Botania armor and Mystical Agriculture tools. Craft replacement equipment using its regular recipes.
- A batch of 32 blue XNet cables returns 3,000 Arcanium, 3,000 silica and 1,000 protein. Recoloring does not add dye. Nine empty red cans from Stellaris return 5,000 iron. A titanium pickaxe recovers its titanium and handle in proportion to remaining durability.
- Supported dishes use the ingredients shared by their recipes. A reusable pan or a returned container earns no material credit. A bowl of beetroot soup returns 600 starch, 300 sucrose and 300 water.
- A batch of eight Basic Logistical Transporters returns 2,000 iron and 1,000 osmium. Machines with cheaper upgrade paths only return materials shared by those paths. Empty sinks return clay and iron. Returned buckets and recoloring dyes add nothing.
- Three blue bioshroom fences return 600 cellulose, or 440 with Mekanism. Only the two sticks receive the reduction. Six blue iridescent slabs return the wood in three matching planks.
- An assembly is processed as a whole recipe lot. Nested ingredients include their own material contributions. For example, a redstone repeater contains two redstone torches, one additional redstone dust and three stone blocks. A recipe with interchangeable parts can use a smaller common share. Only identified materials are included. Some unknown, reusable or stateful parts are excluded.
- Unenchanted damageable items with an explicit single-item profile may be decomposed in the Decomposer when item damage is their only nondefault component; recovered constituents scale strictly down by remaining durability, and zero-yield salvage is rejected. Empty ReMatter machines, Energy Cubes, Cell Transfer Stations, emptied unpartitioned Matter Cells and Matter Wrenches may also be decomposed into conservative floor shares of their crafting inputs while rejecting any stored items, fluids, energy, matter, fuel, partitions, links, active jobs, or unreadable data. New Quantum Energy Controllers and Connectors qualify for recovery. A dropped Quantum device carries network data and cannot be decomposed, even when discharged. No Primal Crystal is recovered. All other nondefault item components are rejected. Machines, semi-finished metal parts (plates, gears, rods, wires), ore intermediates, and manufactured components remain strictly outside synthesis.
- Cross-mod duplicate synthesis outputs declare an explicit `synthesis_group` (e.g. `dust:copper`, `ingot:steel`). When `synthesis.unifyOutputs` is enabled in `rematter-common.toml` (default), the server collapses each group to a single canonical output according to `synthesis.modPriority` while the Decomposer and Analyzer continue accepting every variant.

- Ender IO glass keeps its glass or quartz base through recoloring and changes to the entity filter. Dark and light variants also retain their amethyst or glowstone. Filters and dyes add no credit.
- Beds and banners can be made from other fibers or polymers and then recolored. They return only the shared wood portion. Flint and steel returns flint because another recipe replaces the iron. Empty bundles and shulker boxes can be recycled. Remove their contents first.
- Furniture and storage blocks use the ingredients shared by the supported recipes. Alternate planks can contribute a smaller wood share. The ingredient lists never credit reusable tools or the contents of containers.

## Alloys, compounds and mixtures

Reviewed alloys use the ingredients and output counts of the reference mod recipes. Where shared tags allow brands to be exchanged, recovery uses the smallest verified common quantities (and for mixed-origin alloys such as Invar, Netherite, Brass, Electrum, Enderium, Soularium, Redstone Alloy, Refined Obsidian, Refined Glowstone, and Fluix, separate `synthesis_matter` charges worst-case synthesis inputs while keeping dusts and metal parts decomposition-only). Oritech's lowest-cost Adamant recipe uses one nickel ingot and one diamond. Recovery-only profiles keep native production required when the full composition cannot be verified. The catalogue records the recipe basis or identifies a native mineral's composition as a ReMatter model.

The explicit synthesis list accounts for progression and equivalent constituent recipes. Finished Rhevon, Lumivex and Virelite require firing. The powders and their fired forms decompose into exactly the substances of their ingredients; Virelite keeps sand silica, quartz and clay bound instead of releasing elemental silicon, aluminum or gases. Mystical Agriculture alloys and gemstones recover their actual base and same-tier ingredients. Selected vanilla catalysts (`minecraft:echo_shard`, `minecraft:nether_star`, `minecraft:heart_of_the_sea`, `minecraft:heavy_core`, `minecraft:dragon_breath`) require tier 2 synthesis after acquisition; special loot, boss trophies and top-tier progression intermediates remain recovery-only (`occultism:echo_dust`, `minecraft:wither_skeleton_skull`, `minecraft:sculk_catalyst`, Supremium, Insanium and Awakened Supremium, Deorum, Stellarite and corrupted Arcane Crystal). Ender pearls remain synthesizable as a renewable mob drop. Their distinct essence grades preserve native upgrading. Thaumaturge Void Metal stays outside material recovery until its seed and aspect chemistry has a supported model.

Certus Quartz uses silica chemistry and retains its crystal structure. Fluix recovery yields 250 units of Certus per crystal or dust, while synthesizing `ae2:fluix_crystal` (`ae2:fluix_block`) uses full worst-case vanilla AE2 inputs (`synthesis_matter`) with `ae2:fluix_dust` and JAOPCA blocks remaining decomposition-only. Charged Certus Quartz, Applied Flux Redstone Crystal and Charged Redstone retain distinct state-preserving identities rather than collapsing into uncharged Certus Quartz or ordinary Redstone; their synthesis stays disabled so native charging and crystal formation remain required, and a Charged Redstone Block recovers nine Charged Redstone units. ExtendedAE Entro Ingots recover the smallest verified common batch across native alloying and synthesizer routes: 500 Entro, 500 gold and 500 Lapis Lazuli, with synthesis disabled.

Stone, cobblestone, deepslate, andesite, diorite, granite, tuff, basalt and blackstone share silica, alumina and calcium oxide. Their proportions are simplified gameplay compositions with 3,000 oxide units per block. Basalt and blackstone use the same proportions because Hextale transmutes either block into the other. Sandstone uses the same amount of silica as its four sand inputs. The mineral blend process supplies the solid feedstock for lava from the same three ingredients.

End Stone adds a small amount of Enderion (`Edr`) to silica and calcium oxide. Ten blocks contain the Enderion in one Ender Pearl. With Ender IO, ReSource Unified and AE2 together, one pearl can produce nine fragments that some storage recipes unpack as nine whole dusts. Synthesis then charges nine pearl shares. Netherrack adds Cinderium (`Cdr`) to silica and alumina. Fifty blocks supply the Cinderium for one Glowstone Dust. Redstone contains silica and Arcane Essence (`Arc`). Calcite yields calcium oxide and carbon dioxide.

Fictional constituents have element-like symbols that never duplicate a real element. Each is conserved like an element; normal processes do not create or convert them. The list names the substances that contain each one:

- **Arcanium** (`Arc`): Arcane Crystal, Awakened Supremium Essence, Burnt Otherrock, Burnt Otherstone, Charged Redstone, Corrupted Arcane Crystal, Echo Dust Material, Imperium Essence, Inferium Essence, Insanium Essence, Otherworld Ashes, Prosperity Shard Material, Prudentium Essence, Redstone Crystal, Supremium Essence, Tertium Essence; held directly by 2664 item profiles.
- **Astrion** (`Ast`): Sky Stone, Stellarite, Void Condensate; held directly by 186 item profiles.
- **Cinderium** (`Cdr`): Corrupted Arcane Crystal, Ember Crystal Material, Soulium Dust Material; held directly by 1490 item profiles.
- **Enderion** (`Edr`): Dimensional Shard Material, Void Condensate; held directly by 885 item profiles.
- **Netherium** (`Nt`): held directly by 628 item profiles.
- **Quantium** (`Qnt`): Dimensional Shard Material, Echo Dust Material, Entro Crystal, Fluxite; held directly by 61 item profiles.
- **Vitalium** (`Vt`): Awakened Supremium Essence, Imperium Essence, Inferium Essence, Insanium Essence, Prismarine Crystal Material, Prismarine Shard Material, Prosperity Shard Material, Prudentium Essence, Soulium Dust Material, Supremium Essence, Tertium Essence; held directly by 42 item profiles.

Lapis Lazuli uses a simplified lazurite model with sodium, calcium, aluminum, silicon, oxygen and sulfur. Real lapis lazuli contains several minerals with variable proportions.

A common tag or atom formula alone does not grant synthesis or make distinct compounds, allotropes or crystals interchangeable.

## Item profiles by namespace

Counts below describe the shipped exact-ID catalogue. Optional profiles load only with their owning mod; dynamically registered JAOPCA items also require their exact item to exist.

| Namespace | Profiles | Synthesis outputs |
| --- | ---: | ---: |
| `advanced_ae` | 56 | 0 |
| `ae2` | 223 | 9 |
| `ae2importexportcard` | 3 | 0 |
| `ae2netanalyser` | 1 | 0 |
| `ae2omnicells` | 74 | 1 |
| `ae2wtlib` | 2 | 0 |
| `agritechevolved` | 46 | 0 |
| `agritechtwo` | 35 | 0 |
| `alexsmobs` | 33 | 1 |
| `alltheores` | 277 | 95 |
| `amendments` | 1 | 0 |
| `animal_pen` | 22 | 0 |
| `apotheosis` | 27 | 0 |
| `apothic_enchanting` | 37 | 0 |
| `appex` | 3 | 0 |
| `appflux` | 20 | 2 |
| `appgen` | 40 | 2 |
| `applied_oritech` | 9 | 0 |
| `appliedbotanicalmachinery` | 71 | 0 |
| `appliedcooking` | 1 | 0 |
| `appliedflowanalytics` | 3 | 0 |
| `appliedthaumaturge` | 23 | 0 |
| `appmek` | 1 | 0 |
| `aquaculture` | 60 | 6 |
| `arcadia_pets` | 1 | 0 |
| `archers` | 31 | 0 |
| `armory_rpgs` | 1 | 0 |
| `bakeries` | 66 | 4 |
| `beyonddimensions` | 23 | 0 |
| `biomesoplenty` | 406 | 82 |
| `botania` | 927 | 99 |
| `buildinggadgets2` | 6 | 0 |
| `buildinggadgetsextra` | 1 | 0 |
| `cabletiers` | 291 | 0 |
| `camera` | 3 | 0 |
| `cargoboats` | 11 | 0 |
| `chefsforblockheads` | 1 | 0 |
| `chunkloaders` | 2 | 0 |
| `colossal_reactors` | 57 | 14 |
| `comforts` | 32 | 0 |
| `connectedglass` | 119 | 0 |
| `cookingforblockheads` | 142 | 0 |
| `cp_lib` | 10 | 0 |
| `croptopia` | 405 | 125 |
| `decorative_blocks` | 50 | 0 |
| `dimdungeons` | 1 | 0 |
| `drinkbeer` | 11 | 0 |
| `easy_mob_farm` | 27 | 0 |
| `easy_villagers` | 7 | 0 |
| `ecologics` | 126 | 8 |
| `elevatorid` | 16 | 0 |
| `embers_of_extinction` | 7 | 0 |
| `embersquesting` | 3 | 0 |
| `enderdrives` | 7 | 0 |
| `enderio` | 874 | 31 |
| `energizedpower` | 292 | 13 |
| `entangled` | 2 | 0 |
| `essenceindustry` | 93 | 0 |
| `exdeorum` | 142 | 0 |
| `explorerscompass` | 1 | 0 |
| `extendedae` | 47 | 1 |
| `extradisks` | 15 | 0 |
| `extrastorage` | 15 | 0 |
| `farmersdelight` | 150 | 8 |
| `farmingforblockheads` | 10 | 0 |
| `fishofthieves` | 112 | 4 |
| `fluxnetworks` | 4 | 0 |
| `forbidden_arcanus` | 81 | 4 |
| `framedblocks` | 227 | 0 |
| `friendsandfoes` | 14 | 1 |
| `fruitfulfun` | 76 | 2 |
| `ftbfiltersystem` | 1 | 0 |
| `ftbic` | 262 | 48 |
| `functionalstorage` | 52 | 0 |
| `glassential` | 114 | 0 |
| `growable_ores` | 96 | 0 |
| `hapi` | 1 | 0 |
| `hextale` | 159 | 6 |
| `hostilenetworks` | 7 | 0 |
| `hybrid_birds` | 10 | 0 |
| `infinity_nexus_core` | 14 | 0 |
| `infinity_nexus_miner` | 13 | 0 |
| `infinity_nexus_mod` | 218 | 45 |
| `integratedcrafting` | 4 | 0 |
| `integrateddynamics` | 59 | 2 |
| `integratedterminals` | 2 | 0 |
| `integratedtunnels` | 21 | 0 |
| `interdimensionalwirelesstransmitter` | 16 | 0 |
| `ironchest` | 9 | 0 |
| `ironjetpacks` | 5 | 0 |
| `jamd` | 3 | 0 |
| `jaopca` | 66 | 17 |
| `jewelry` | 32 | 0 |
| `justdirethings` | 139 | 0 |
| `laserio` | 14 | 0 |
| `livingthings` | 12 | 1 |
| `mcwdoors` | 278 | 0 |
| `mcwfurnitures` | 716 | 0 |
| `mcwlights` | 142 | 0 |
| `measurements` | 1 | 0 |
| `mekanism` | 325 | 45 |
| `mekanism_extras` | 163 | 0 |
| `mekanismadditions` | 271 | 0 |
| `mekanismgenerators` | 28 | 0 |
| `mekanismtools` | 53 | 0 |
| `mekmm` | 105 | 4 |
| `merequester` | 2 | 0 |
| `minecraft` | 1233 | 372 |
| `mobcatcher` | 2 | 0 |
| `mobflowutilities` | 24 | 0 |
| `modularbees` | 23 | 0 |
| `modularrouters` | 46 | 0 |
| `mysticalagradditions` | 22 | 0 |
| `mysticalagriculture` | 255 | 37 |
| `naturescompass` | 1 | 0 |
| `natureworkshop` | 8 | 0 |
| `nautec` | 133 | 1 |
| `neosync` | 6 | 0 |
| `nep` | 6 | 0 |
| `occultism` | 91 | 18 |
| `oritech` | 199 | 29 |
| `oritechthings` | 22 | 0 |
| `paladins` | 50 | 0 |
| `pipe_connector` | 1 | 0 |
| `pipez` | 11 | 0 |
| `powah` | 111 | 4 |
| `productivebees` | 190 | 0 |
| `productivefarming` | 415 | 2 |
| `productivelib` | 1 | 0 |
| `productivetrees` | 3439 | 118 |
| `re` | 4 | 0 |
| `rechiseled` | 4159 | 0 |
| `refinedcooking` | 3 | 0 |
| `refinedflowanalytics` | 33 | 0 |
| `refinedfluidsubstitution` | 1 | 0 |
| `refinedstorage` | 356 | 1 |
| `refinedtypes` | 17 | 0 |
| `refurbished_furniture` | 487 | 1 |
| `regions_unexplored` | 698 | 143 |
| `relics_rpgs` | 6 | 0 |
| `rematter` | 180 | 7 |
| `replication` | 5 | 0 |
| `resourceunified` | 650 | 117 |
| `rftoolsbase` | 14 | 1 |
| `rogues` | 43 | 0 |
| `rsinfinitybooster` | 2 | 0 |
| `rsinsertexportupgrade` | 5 | 0 |
| `rsrreforged` | 2 | 0 |
| `runes` | 4 | 0 |
| `shrink` | 1 | 0 |
| `smartfeedingtroughs` | 1 | 0 |
| `sophisticated_backpacks_digital_storages_expansion` | 12 | 0 |
| `sophisticated_wolves` | 2 | 0 |
| `sophisticatedbackpacks` | 62 | 0 |
| `sophisticatedcore` | 1 | 0 |
| `sophisticatedstorage` | 63 | 0 |
| `spell_engine` | 1 | 0 |
| `starcatcher` | 54 | 0 |
| `stellaris` | 141 | 4 |
| `stepcrafter` | 51 | 0 |
| `storagedelight` | 169 | 0 |
| `storagedrawers` | 122 | 0 |
| `supplementaries` | 356 | 1 |
| `sushigocrafting` | 16 | 9 |
| `swarmminer` | 18 | 0 |
| `terrariums` | 40 | 0 |
| `tesseract` | 1 | 0 |
| `thaumaturge` | 183 | 8 |
| `torchmaster` | 3 | 0 |
| `tradingpost` | 1 | 0 |
| `transmog` | 2 | 0 |
| `trashcans` | 3 | 0 |
| `travelersbackpack` | 19 | 0 |
| `vibrantparrots` | 1 | 0 |
| `waystones` | 43 | 0 |
| `wcwt` | 7 | 0 |
| `wildcreatures` | 11 | 0 |
| `wizards` | 42 | 0 |
| `xnet` | 25 | 0 |
| `xps` | 6 | 0 |
| `yungscavebiomes` | 17 | 4 |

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
- Equipment recovery includes the listed wooden, stone, copper, iron, gold, diamond and Netherite variants, armor, bows, knives, hammers, spears and selected mod gear. Equipment remains a crafting product. A missing or ambiguous profile cannot be salvaged.
- Rechiseled patterns recover the material of the base block. Connected textures add no material. One stair or two matching stone slabs recover one base block. Cut Copper uses the stonecutter yield of four blocks or eight slabs per copper block. Wax and oxidation add no credit.
- Eight ordinary Connected Glass panes return 3,000 silica. Dyes add no credit. Two tinted borderless blocks return 1,000 silica and 4,000 amethyst.
- The six approved small fish from Aquaculture each yield a single fillet. Twenty more species, including Arapaima, can be decomposed in pairs for the protein and water of one raw cod. These additional fish, catch-specific variants and processed fillets have no synthesis permission from these profiles.
- Crimson and Warped Nylium and the Brimsprout, Glistering and Mycotoxic variants are recovery only with Ex Deorum. Sieving the underlying rock can yield several materials simultaneously.
- Natural logs and stems recover 1,200 cellulose per block. Approved trunks cost 2,400 to make, including an allowance for sawmill outputs and byproducts. A bamboo block costs 2,400 and a bamboo shoot costs 300 to cover milling through rafts and stairs. Planks recover 200. Slabs and buttons recover 100 each. Other listed timber parts return 200. Stripped wood, planks and crafted parts are recovery-only.
- With Mekanism installed, repeated sawing can turn sticks into sawdust and then paper. Two sticks return 40 cellulose and a sheet of paper returns 4. Without Mekanism those batches each return 200. The cost of making paper stays at 200. Books and other paper components use the lower page value.
- A pumpkin costs enough starch for both the carved fruit and four seeds. With ReSource Unified installed, making a Mekanism salt block costs nine dust shares because storage recipes can unpack nine dusts. Recovery uses the smaller four-dust recipe. Blaze rods cost five powder shares and return four. With Ender IO installed, the cost of making a cactus covers up to twelve plant matter items from a SAG Mill.
- With Mekanism installed, a recolored bed can yield three dyed wool. This limits pigment recovery to 32 per wool, including wool used in other items. With Wool Tweaks installed, one dye can color eight carpets. Three carpets then return 36 pigment. Packed mud and related blocks return less starch with Farmer's Delight because straw can replace wheat.
- Honeycombs and supported wax use a separate beeswax profile. Modded wood is approved by exact ID. Specialized trunks and blocks with stored inventories have no blanket permission.
- Other registered fluids, fuels, potion mixtures, experience fluids, molten magical materials and nuclear isotope chains need explicit identities, units and cycle reviews.
- Native integration checks and pack balancing are separate from data generation. A parsed profile alone is not evidence of a completed gameplay or balance test.

For a new material request, include its exact item or fluid ID, mod version, the expected material form, relevant manufacturing and recycling recipes, and any stored data. Report it through the repository's "Material coverage gap" issue template.

## Further material review

Unprofiled items are rejected without consumption or substitution. Current follow-up reviews cover [organic feedstock, fluids and crop crates](https://github.com/LatroX-dev/ReMatter/issues/1), [additional progression materials and distinct charged states](https://github.com/LatroX-dev/ReMatter/issues/2), and [remaining generated JAOPCA forms](https://github.com/LatroX-dev/ReMatter/issues/3). Their tags alone grant neither decomposition nor synthesis. Nuclear materials, upgraded fuels and manufactured components remain excluded without an explicit reviewed model.
