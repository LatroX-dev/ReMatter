# ReForging integration

This optional integration applies ReForging's pack balance rules, bonus-free milling overrides, crystal fuels and Embers Questing chapter. It is separate from the standalone mod and is not bundled or activated by the ReMatter JAR. ReForging no longer ships Replication or Equivox; the Replication deny tags and `merge_equivox.py` helper below remain included as optional coexistence safeguards for third-party modpacks that do install Replication or Equivox alongside ReMatter.

> **Process status:** All standalone ReMatter industrial and chemistry routes (including Transmutation Reactor routes, Deep-Core refining, acid/halogen synthesis for ore processing, crystallization growth such as `rematter:quartz_growth`, `rematter:alumina_reduction`, `rematter:clay_synthesis`, and late-game fuel/bio loops) are enabled in this integration alongside standalone ReMatter.

## Quartz and silicon

Quartz decomposes into 1,000 units of `rematter:crystalline_silica`, exactly as in the standalone mod. Its dusts, nuggets and blocks synthesize from the same quantities. The gem is synthesizable in the Material Synthesizer. The standalone mod disables it while Ender IO is loaded; this integration explicitly restores it together with the bonus-free milling override below. Sand uses `rematter:silica`; the two substances share the SiO₂ composition but keep separate identities. The integration adds no second crystalline-silica substance and overrides no material profile.

Quartz dusts use the same 1,000 units. A quartz block contains 4,000 units; nine quartz nuggets form one 1,000-unit batch. Quartz ores can be decomposed but cannot be synthesized. Virelite keeps the quartz share of its preparation batch as crystalline silica and its sand and clay shares as amorphous silica and clay.

Standard reactors (`Field 0`) cannot convert sand, separated minerals, silicon, or oxygen into crystalline silica. Turning amorphous silica into `rematter:crystalline_silica` requires ReMatter's Field-4 Industrial Reactor process (`rematter:quartz_growth`) and prior knowledge of quartz (`requires_known_outputs: true`), keeping early/midgame quartz progression intact while unlocking late-game industrial growth.

Silica electrolysis uses ReMatter's standard amorphous `rematter:silica` feedstock (from sand or separated minerals/soil), yielding 1,000 elemental silicon and 1,000 oxygen for 64,000 FE over 800 work ticks. Packs that separately re-add EMC/Equivox alongside ReMatter should review whether to override `rematter:silica_electrolysis` back to `rematter:crystalline_silica` to prevent a sand → silicon → EMC → sand loop.

The data pack also makes Ender IO's **quartz-gem grinding** recipe produce exactly one quartz dust, with grinding-ball output bonuses disabled. Its energy cost remains 2,400 FE. This closes a pre-existing gem → extra dust → gem loop that also works through other mods. Quartz-ore processing and its bonuses are unchanged. KubeJS can still unify the output to the pack's canonical quartz dust.

## Material and energy boundaries

Recovery preserves the approved material identity and quantity. Nine nuggets, one ingot or full dust, and one ninth of a normal metal block represent the same amount. Four-gem quartz and amethyst blocks use their actual four-item recipes. Refined powders, charged crystals, fuels and distinct mineral grades must not become interchangeable merely because their names or tags are similar.

One obsidian block mills into four dusts. The integration disables Occultism's one-dust obsidian crystallization and its gray paste crafting recipe because each turns a single dust into a whole block. Ender IO's obsidian grinding keeps its four dusts without grinding-ball bonuses, which would otherwise yield up to eight. Four dusts recover one block. The obsidian block is explicitly synthesizable in this integration; its four-dust quantity is preserved. Standalone disables the block while Ender IO is loaded because it cannot correct native grinding on its own. Ender IO mills one pearl into nine fragments. Occultism crushes one pearl into one full ReMatter powder and crystallizes a pearl from one full ReMatter or AE2 powder. The JAOPCA storage block packs and unpacks exactly nine Ender IO fragments.

The standalone catalogue recovers ambiguous alloys only as the constituents common to all interchangeable recipes, for example copper from brass, and gives decomposition and synthesis separate permissions. Netherite and mixed-origin alloys (Invar, Brass, Electrum, Enderium, Soularium, Redstone Alloy, Refined Obsidian, Refined Glowstone, Fluix) recover only the smallest conservative share on decomposition while charging full worst-case inputs via `synthesis_matter`; dusts, plates, gears, rods, wires and other manufactured forms remain decomposition-only. The integration disables Easy Netherite's recipe, which crafts a Netherite Ingot from an iron ingot and an ender pearl and would turn both into gold and Netherium. Raw ores, enriched intermediates and manufactured components do not gain synthesis from this integration; fuel items use generator-safe synthesis energy costs while their ores and dusts stay locked. In particular, coal dust must not provide a cheaper route to coal, and refined-obsidian powder must not bypass the osmium used to make its ingot.

The energy regression tests use the production pricing function across legal compact/industrial routing, structure savings and upgrades. All savings combined are capped at 25%. The tested floors exceed the reference hydrogen, steam and lava generator yields. Parallel lanes pay independently. Generator changes still require a new review; the tests do not claim coverage of every farm, fuel or recipe combination. Intentional ore enrichment, crystal growth, seeds and bees remain available.

## Machines and Cells

The optional `quests/learn_rematter/` chapter adds thirteen lessons and one optional lava-synthesis exercise in the pack's native Embers Questing format. Copy it to `config/embersquesting/books/main/chapters/learn_rematter/` alongside this integration. It uses existing Power Systems grouping and does not replace the book or other chapters. The thirteen lessons detect the listed items. The optional exercise uses the machine owner’s advancement for a completed 1,000 mB lava synthesis batch. It grants team quest credit and unlocks no further lessons. The native `embersquesting:obtainable` item tag recognizes the Matrix Crystal and Parallel Upgrade made by Preparation recipes, whose custom serializer is outside the standard crafting-result scan.

These 61 stateful machines, generators, Matter Cells, tanks, canisters, wireless/network devices, recovery items and automation patterns (matching every entry in `reforging:rematter/stateful_machines`) are excluded from Replication scanning, disintegration, and automatic value calculation, and receive an EMC value of zero through the separate Equivox configuration merge:

- **Core & Industrial Machines:** `rematter:analyzer`, `rematter:decomposer`, `rematter:material_synthesizer`, `rematter:chemical_processor`, `rematter:matter_terminal`, `rematter:matter_drive`, `rematter:material_preparator`, `rematter:hand_preparator`, `rematter:sinter_furnace`, `rematter:network_interface`, `rematter:cell_transfer_station`, `rematter:primal_converter`, `rematter:atmospheric_collector`, `rematter:deep_extractor`, `rematter:chemical_reactor_controller`, `rematter:decomposer_reactor_controller`, `rematter:synthesizer_reactor_controller`, `rematter:preparation_reactor_controller`, `rematter:transmutation_reactor_controller`, `rematter:primal_reactor_controller`, `rematter:energy_matrix_controller`, `rematter:energy_reactor_controller`
- **Generators:** `rematter:crystal_generator`, `rematter:industrial_crystal_generator`, `rematter:thermal_gradient_generator`, `rematter:photovoltaic_generator`, `rematter:wind_generator`, `rematter:resonance_generator`
- **Energy Cubes & Portable Energy Cells:** `rematter:energy_cube`, `rematter:reinforced_energy_cube`, `rematter:resonant_energy_cube`, `rematter:primal_energy_cube`, `rematter:portable_energy_cell`, `rematter:reinforced_portable_energy_cell`, `rematter:resonant_portable_energy_cell`, `rematter:primal_portable_energy_cell`
- **Matter Cells, Recovery & Patterns:** `rematter:matter_cell_4m`, `rematter:matter_cell_16m`, `rematter:matter_cell_64m`, `rematter:matter_cell_256m`, `rematter:void_matter_cell`, `rematter:recovered_matter`, `rematter:automation_pattern`
- **Pressurized Tanks & Canisters:** `rematter:pressurized_tank`, `rematter:reinforced_pressurized_tank`, `rematter:resonant_pressurized_tank`, `rematter:primal_pressurized_tank`, `rematter:pressurized_canister`, `rematter:reinforced_pressurized_canister`, `rematter:resonant_pressurized_canister`, `rematter:primal_pressurized_canister`
- **Network Control, Links & Tools:** `rematter:configuration_card`, `rematter:wireless_access_point`, `rematter:wireless_matter_terminal`, `rematter:matter_level_emitter`, `rematter:matter_monitor`, `rematter:matter_cable_relay`, `rematter:pipe_valve`, `rematter:spatial_anchor`, `rematter:entangled_link`, `rematter:dimensional_entangled_link`

The exclusions cover empty and filled variants of those exact 61 items. The `reforging:rematter/stateful_machines` tag lists them. Foreign machines, pipes, casings, upgrades, and the guide are unchanged. Existing tag entries and unrelated custom EMC values are preserved.

The separate `reforging:rematter/primal_items` tag (14 entries) also excludes the three Primal Ores, Primal Shard, all five Primal Cells (`16k`, `64k`, `256k`, `1m`, `4m`), Primal Crystal, Primal Matrix Core, Discovery Lens, Entangled Link and Dimensional Entangled Link. Both tags feed the Replication deny rules and the exact-ID Equivox merge. The native Productive Bees `dupe_blacklist` block tag also rejects all three Primal Ores in its Quarry/Lumber duplication path. This additive exclusion does not prove unrelated miners, world copying or renewable sources safe; those paths require their own audit. The integration enables the nine crystal fuels listed in the [fuel audit](../../docs/crystal-fuel-audit.md).

Replication's `skip_calculation` tag does not override an explicit matter-value recipe, so third-party matter-value overrides must be checked separately. Do not add these machines or Cells to Equivox's data-component whitelist: copying a machine's identity must not copy stored substances, energy, fluids, inventory, or ownership.

## Installation

1. Copy the contents of `datapack/` into a new data pack directory. With Paxi, use `config/paxi/datapacks/reforging-rematter-compat/`; otherwise use the world's `datapacks/reforging-rematter-compat/` directory. `pack.mcmeta` must be at that directory's root.
2. *(Optional — only for packs with Equivox installed)* Prepare the Equivox configuration in a separate file, using Python 3:

   ```sh
   python3 integrations/reforging/merge_equivox.py \
     config/Equivox/custom_emc.json \
     custom_emc.rematter.json
   ```

3. *(Optional — Equivox)* Review the generated file, then use it as `config/Equivox/custom_emc.json`. The helper never edits its input or overwrites an existing destination. The data pack alone does not change EMC values.
4. *(Optional — Eccentric Tome)* To allow the **ReMatter Guide** inside an Eccentric Tome, add `"rematter:guide"` to the `items` list (and `"rematter"` to `mod_aliases` if desired) in `config/eccentrictome-common.toml`:

   ```toml
   # config/eccentrictome-common.toml (excerpt)
   items = [
       # ... existing mod guidebooks ...
       "rematter:guide"
   ]
   ```

5. Restart the game or server and verify the final chemistry, tags, and (if installed) EMC/Replication exclusions. Check quartz recovery, the absence of a sand-to-quartz route, and sand-to-silicon electrolysis. Automated data checks do not replace this gameplay and balance check.

## Validation

`./gradlew test` includes the data and core chemistry checks for this integration. The configuration helper has separate standard-library tests:

```sh
python3 -B -m unittest discover -s integrations/reforging/tests -p 'test_*.py'
```
