# Chemistry data packs

Pack authors can add ReMatter chemistry for existing items and fluids with a standard Minecraft data pack. ReMatter reads it on server startup and `/reload`. Material profiles, substance definitions, chemical processes, synthesis permissions and material research families are separate resources. This documents ReMatter's data-pack format for Minecraft 26.1.2; ReMatter versions are independent of pack versions.

## Start from the example

1. Copy the [example pack](../examples/chemistry-datapack/) into your world's `datapacks` directory. Keep `pack.mcmeta` and `data/` at the root of the copied folder. The example targets Minecraft Java 26.1.2 and uses data pack format `101.1`.
2. Start the world or run `/reload`. Use `/datapack list` to check that the example is enabled. If it is available but disabled, run `/datapack enable "file/chemistry-datapack"`. For a pack-wide installation, use your pack's data pack loader, such as [the Paxi layout in the ReForging integration](../integrations/reforging/README.md#installation).
3. Put four snowballs or one snow block into the Decomposer. Both profiles provide 1,000 units of solid water. The separate synthesis entry permits snow-block output. Analyse a snowball without consuming it, or decompose a complete batch, to learn the example Snow family; the Synthesizer can then make a snow block from that amount. This matches the vanilla four-to-one crafting ratio.
4. Copy the profile files for your own materials and replace `rematter_example` with your pack's namespace. Use exact item IDs and match any crafting, grinding or compression ratios. Add synthesis entries only for products you want to make in ReMatter, and exact research membership for those forms when research is enabled.

Use your own namespace for new profiles. To replace an existing profile or permission, use its original resource path and give your pack higher priority. For an optional mod, put the same dependency fields on the profile and its synthesis entry so they are skipped together.

Place JSON files in the following directories of a Minecraft data pack:

| Directory | Purpose |
| --- | --- |
| `data/<namespace>/rematter/substance/` | Elements, allotropes, compounds, mixtures, and supported phases |
| `data/<namespace>/rematter/material_profile/` | The substances contained in an explicit whole item batch |
| `data/<namespace>/rematter/fluid_profile/` | An explicit canonical fluid batch and its stored substances |
| `data/<namespace>/rematter/process/` | Balanced transformations between stored substances |
| `data/<namespace>/rematter/environment_source/` | Explicit renewable atmospheric (gas) and Deep-Core extraction (`probe_below`) sources |
| `data/<namespace>/rematter/synthesis/` | Explicit permission to synthesize a particular output |
| `data/<namespace>/rematter/material_research/` | Exact, curated research-family membership and Discovery eligibility |
| `data/<namespace>/rematter/passive_components/` | Harmless, container-free passive item metadata DataComponent allowlists (1:1 base yield) |
| `data/<namespace>/rematter/crystal_fuel/` | Prices or disables the nine permitted loose Matrix Crystal fuels |

Ordinary chemistry documents require `"schema_version": 1`; any other version rejects their reload. Research families instead use `"schema": 1`. Crystal-fuel entries use `"schema_version": 1` in a separate fuel reload catalogue. Standard crafting and `rematter:preparation` recipes belong under `data/<namespace>/recipe/` and use their recipe codecs rather than either chemistry schema. Substance and process IDs come from the namespace and filename, including any nested path. Files with the same path use data-pack priority among the entries whose dependencies are available. Two profile or synthesis files at different paths that target the same item are rejected, even when one of them is disabled. Every shipped item profile has a synthesis entry, disabled for recovery-only items, at `data/rematter/rematter/synthesis/vanilla/<item path>.json` for Minecraft items or `data/rematter/rematter/synthesis/compat/<namespace>/<item path>.json` for other mods. To change such a permission, override that exact path with higher pack priority instead of adding a file in your own namespace.

The whole catalogue is validated before a reload takes effect. Unknown substances, invalid phases, fractional or overflowing quantities, batches above the energy limit, unbalanced reactions, and forbidden synthesis categories reject the reload.

Stored quantities keep their substance ID and amount when a definition disappears. Machines, Cells and tooltips show them as **Unknown substance (ID, phase)**; they cannot be processed or offered to AE2 or Refined Storage until a definition with that ID returns.

## Material profiles

For example, `data/example/rematter/material_profile/copper_dust.json` could add a copper dust item from an installed mod:

```json
{
  "schema_version": 1,
  "required_mod": "example",
  "item": "example:copper_dust",
  "matter": [
    {"substance": "rematter:copper", "phase": "solid", "amount": 1000}
  ],
  "decomposition_energy": 8000,
  "synthesis_energy": 16000,
  "ticks": 100
}
```

`example:copper_dust` is a placeholder for a registered item ID. `required_mod` skips the file if that mod is absent. For foreign targets in that mod's namespace, ReMatter also checks whether the item or fluid is registered. Use `required_item` or `required_fluid` to check a specific dependency in any namespace. Unguarded unknown targets are data errors. Energy is measured in FE. All quantities, energy costs, and durations must be positive integers. One batch may declare at most 16,000,000 base FE; machines debit FE tick by tick while running and preserve stationary paid progress across chunk reloads. Modified or data-bearing stacks are not implicitly safe to recycle. Items carrying only explicitly allowlisted, container-free passive metadata components (such as crop or food quality tags and caught-fish weights) are accepted at exact 1:1 base matter yield without any quality multiplier.

The optional `item_count` defaults to 1. It specifies the number of items consumed or produced by one complete operation; all listed matter and energy values belong to that batch. The count must be between 1 and 64 and fit the item's actual stack limit. For example, a profile for nine copper nuggets uses `"item_count": 9` and 1000 copper units. Eight nuggets cannot start that operation, and synthesis requires room for all nine outputs. Never round a ninth of an ingot to 111 or 112 units. Changing a profile never rescales quantities that are already stored.

Use `"recovery_divisor_with_mod": {"mod": "mekanism", "divisor": 5}` on an item profile to reduce recovery when a mod adds extra processing steps. The divisor must be a whole number of at least two that divides each base amount exactly. The example turns 200 units per batch into 40 with Mekanism present. Synthesis still uses the original cost. The rule cannot grant synthesis permission.

An optional `portion` array inside `recovery_divisor_with_mod` limits the reduction to named ingredient amounts. Each entry has the same substance, phase and amount fields as `matter`. For example, a wooden pickaxe contains 500 cellulose. Applying a divisor of five to its 200-unit handle gives 340 total. The loader rejects empty, excessive, duplicate or fractional portions. A separate `recovery_cap_with_mod` object accepts `mod`, `substance`, `phase` and `amount`. It can only lower one constituent after the portion adjustment. Neither setting reduces the synthesis cost.

A research family can explicitly list recovery-only members in `component_samples` as well as `items`. They must contain all family constituents. Additional materials in those samples grant no extra family membership. Other profiles still require an exact constituent match.

For a supported one-item tool profile, the Decomposer scales each substance by remaining durability divided by maximum durability and rounds down. It skips zero contributions and rejects an empty result. A damaged item cannot teach research or satisfy an automated full-value input. Profiles should cover the minimum material common to all recipes, including cheaper variants, repair paths and upgrades. Enchantments, unknown state and stored contents are protected.

The recovery preview selects a permitted base item using whole input batches, the effective server catalogue and the full synthesis cost. If direct recovery is unavailable, the preview also checks the loaded `rematter:graphite_synthesis` and `rematter:recover_*` processes for a single intermediate step. This is a display convention. Research, field strength, catalysts, energy and machine requirements still apply.

For a cut block, use the highest direct yield when choosing the recovery batch. For example, the stonecutter makes eight Cut Copper Slabs from one Copper Block. Set `item_count` to 8, use the full block composition and keep the slab output disabled in `synthesis`. Optional variants may declare both `required_mod` and an exact `required_item` so missing variants are skipped individually.

An optional `synthesis_matter` array lets a profile charge worst-case inputs for synthesis while preserving conservative recovery in `matter` (used for mixed-origin alloys, compressed blocks, and Netherite). Every substance and phase in `matter` must also appear in `synthesis_matter` at greater than or equal quantity, ensuring decomposition can never yield more of any substance than synthesis spent. Reload validation also bounds `ticks <= Integer.MAX_VALUE / 4` and energy and matter totals `<= Long.MAX_VALUE / 16`.

To cover a higher yield available only with certain processing mods, add `"synthesis_matter_requires_mods": ["example_mill", "example_storage"]` alongside `synthesis_matter`. The higher cost applies when **all** listed mods are present. Otherwise synthesis charges the original `matter` batch, before any recovery reductions. Use 1 to 32 distinct, valid mod IDs. Reload checks the alternative cost even when a mod is absent. This condition never grants permission to synthesize an item.

The Analyzer retains a single sample, displays composition for the profile's stated batch, and learns that item's explicitly defined research family after successful analysis. Analysis does not consume or manufacture the rest of the batch. The Industrial Preparator's Assay mode likewise returns one unchanged sample after successful research; it is separate from multi-output reclaim recipes.

A profile alone permits decomposition. Synthesis requires an explicit permission and, with the default research setting, the owner's knowledge of the exact material family. Add the permission in a separate file in `rematter/synthesis/`:

```json
{
  "schema_version": 1,
  "required_mod": "example",
  "item": "example:copper_dust",
  "category": "raw_material"
}
```

Use `raw_material` or `natural_material` for approved item outputs. Machines, equipment, plates, wires, gears, circuits, and other manufactured components are outside ReMatter's synthesis rules. Classifying an item as a raw material is a deliberate pack-author decision; do not derive it automatically from recipes.

Cross-mod duplicate item outputs may declare an optional `"synthesis_group"` string (for example, `"dust:copper"` or `"ingot:steel"`). When `synthesis.unifyOutputs` is enabled in `rematter-common.toml` (enabled by default), the server collapses each active group to one canonical output chosen by `synthesis.modPriority`, with alphabetical ID order as tie-breaker. All variants remain accepted by the Decomposer and Analyzer, and saved Synthesizer selections or Configuration Cards targeting a collapsed alias automatically migrate to the canonical output. Distinct natural materials (such as different wood species, stone vs. cobblestone, or differently sized storage blocks) do not share a `synthesis_group`.

The catalogue also distinguishes `fluid` and `gas` export permissions. These require an implemented adapter; an allowlist entry by itself does not make a substance compatible with an arbitrary tank or pipe. A gas permission names the stored substance in its `item` field. This entry lets osmium leave a Drive as a Mekanism chemical:

```json
{
  "schema_version": 1,
  "required_mod": "mekanism",
  "item": "rematter:osmium",
  "category": "gas"
}
```

## Passive item metadata components

Modpacks can allowlist harmless, stateless, container-free item DataComponents under `data/<namespace>/rematter/passive_components/<name>.json` (or via `[components]` in `config/rematter-common.toml`):

```json
{
  "schema_version": 1,
  "required_mod": "example",
  "components": [
    "example:harvest_quality"
  ]
}
```

Every listed component must be a non-vanilla, non-ReMatter `namespace:path` identifier of at most 128 characters, and at most 512 active component IDs may be allowlisted at once. `minecraft:*`, `rematter:*`, and known stateful/container components are hard-blocked; removed default components, enchantments (including stored enchantments), durability damage, unregistered component types, and unlisted components remain strictly rejected. ReMatter validates allowlist IDs rather than inspecting third-party component payloads, so pack authors adding custom IDs are responsible for verifying that those components are genuinely stateless and carry no inventories, fluids, energy, or other embedded value. Use `"disabled": true` at a shipped file's exact path or `components.blockedPassiveComponents` in `config/rematter-common.toml` to disable entries, and `components.additionalPassiveComponents` to append entries without writing a data pack. Changes take effect on server startup and `/reload` and synchronize automatically to connected clients.

## Fluid profiles

Fluid profiles use an exact registered source fluid ID, a whole batch measured in millibuckets, and an explicit matter vector. Flowing variants and fluid stacks with modified components are not converted. For example, the default water profile is equivalent to:

```json
{
  "schema_version": 1,
  "fluid": "minecraft:water",
  "amount": 1000,
  "matter": [
    {"substance": "rematter:water", "phase": "liquid", "amount": 1000}
  ],
  "decomposition_energy": 2000,
  "synthesis_energy": 2000,
  "ticks": 80
}
```

`amount` must fit the 16000 mB machine tank. Matter, energy, and duration apply to the complete batch; no per-millibucket rounding occurs. A foreign fluid may use a different explicit ratio after its actual recipes have been checked. The whole input and output must fit before anything is consumed. A fluid profile permits import; export additionally requires a separate synthesis entry with `"item": "minecraft:water"` and `"category": "fluid"`. Fluid permission never grants item synthesis for an item sharing that ID. A gas requires its own chemical adapter and is not accepted merely because a fluid profile exists.

## Processes

This is the built-in water electrolysis recipe, expressed as data. Saving it as `data/rematter/rematter/process/water_electrolysis.json` overrides its values:

```json
{
  "schema_version": 1,
  "type": "electrolysis",
  "inputs": [
    {"substance": "rematter:water", "phase": "liquid", "amount": 1000}
  ],
  "outputs": [
    {"substance": "rematter:hydrogen", "phase": "gas", "amount": 1000},
    {"substance": "rematter:oxygen", "phase": "gas", "amount": 500}
  ],
  "energy": 32000,
  "ticks": 200
}
```

Hydrogen and oxygen quantities represent H₂ and O₂ respectively. The reaction conserves elements; the number of stored molecular units increases, so the storage needs additional free capacity. Storage capacity counts units, not mass. Water and lava adapters use one internal unit per millibucket; this is not a universal conversion for foreign gas systems.

Process types are `electrolysis`, `reaction`, `separation`, `phase_change`, `crystallization`, and `transmutation`. The Chemical Reactor and Industrial Reactor run the first five ordinary process types; `transmutation` runs exclusively in the **Transmutation Reactor** (and requires an `industrial` block with `min_field` and an optional `catalyst`). Both inputs and outputs must be nonempty, and ordinary processes must conserve elemental compositions exactly. An optional `industrial` object restricts a process to an Industrial or Transmutation Reactor with the declared Field and input room:

```json
{
  "industrial": {
    "min_field": 8,
    "requires_known_outputs": true,
    "product": "rematter:diamond"
  }
}
```

This is a fragment inside a complete process document. `min_field` is 1–98; `product` must name an actual output substance. With `requires_known_outputs`, the owner must already know the named product substance. These requirements grant no new knowledge or synthesis permission. Every simultaneous input consumes room, at 16,000 u per Reaction Focus. Extra Field hardware does not multiply speed or discount FE. The shipped Field 4/8 procedures remain exactly balanced; growth never creates elemental matter from a retained visual crystal.

Machines, recipe viewers and the Terminal name a process by the translation key `process.<namespace>.<path>`, with slashes in the path replaced by dots. Without a translation they show a readable form of the process ID.

## Substances

Each definition specifies a stable ID through its file path, a translation key, a display symbol, a kind (`element`, `allotrope`, `compound`, or `mixture`), an elemental composition, and its supported phases (`solid`, `liquid`, `gas`). For example, the water definition is:

```json
{
  "schema_version": 1,
  "translation_key": "substance.rematter.water",
  "symbol": "H₂O",
  "kind": "compound",
  "composition": {"rematter:hydrogen": 2, "rematter:oxygen": 1},
  "phases": ["solid", "liquid", "gas"]
}
```

Composition coefficients count atoms of each element per stored unit. Element definitions may contain only their own element ID; molecular gases can use a coefficient greater than one. Translation keys and names never replace saved substance IDs.

Supply custom display names in a client resource pack under `assets/<namespace>/lang/`, using the exact `translation_key` from the definition. The server data pack provides the chemistry and symbol.

An `allotrope` has its own stable substance ID and exactly one underlying element. Diamond and graphite can both contain carbon while remaining different stored resources. Equal elemental composition does not grant a conversion: every such process must be explicitly defined and balanced.

## Disabling entries

Override a substance or process file with `{"schema_version": 1, "disabled": true}`. Material profiles and synthesis entries also need their `item` field to identify the target. When disabling a shipped material or fluid profile, disable its separate synthesis entry at its original path as well. An active synthesis entry still requires an active profile. When removing a substance, update or disable every profile and process that uses it.

Fluid profile disabling uses its `fluid` field. Catalogues are bounded to 32768 item profiles, 4096 fluid profiles, 8192 substances, and 8192 processes. Each research family can list up to 8192 item IDs and 4096 substance keys within a 262144-character document. The complete encoded catalogue must also fit the validated network size limits. Oversized data is rejected before it replaces the active registry.

Disabling a definition does not delete stored quantities; they stay marked as unknown until the definition returns. Keep substance IDs stable when updating a pack.

## Quantities and specialist requirements

1,000 units is a standard convention for defined basic forms, not a universal mass scale. The complete profile of a batch is authoritative. Existing ratios and documented exceptions remain: silicon uses 250 units per item; water and lava use one unit per mB. Derive block and nugget amounts from actual crafting and return routes. Ordinary Matter Cells hold 4,000,000, 16,000,000, 64,000,000 or 256,000,000 units and at most 512 substance-ID/phase pairs.

Synthesis entries may declare `"synthesis_machine": "material_synthesizer"` and `"crystallization_tier": 1` or `2`. Tier 1 is the default; tier 2 requires a Pressure Module in the Synthesizer. Every approved form of a crystal family must carry the same tier; alternate dusts or blocks cannot bypass it. These fields restrict an existing explicit permission; they never grant permission by tags or recipe inference. Only `material_synthesizer` is a valid synthesis machine.

A process or synthesis entry may declare `"requires_advancement": "example:milestone"`. The server checks the machine owner's progress. A missing definition denies work. Acquired progress is mirrored for offline use; revocation updates that mirror. Datapack changes are authoritative on reload and automation jobs are cancelled/refunded when their required permission disappears.

Use `"unavailable_with_mods": ["enderio"]` to disable an otherwise permitted document while any named mod is loaded. Required/excluded mod IDs must be valid and the list is bounded. A higher-priority override at the original path may deliberately remove that condition. The shipped quartz-gem and obsidian permissions use it; ReForging restores both with matching native milling fixes.

All ordinary chemical process types run in the Chemical Processor and Chemical Reactor; `industrial` requirements restrict advanced procedures to a formed industrial chamber (`transmutation` runs exclusively in the **Transmutation Reactor**). Any process type may declare a top-level `"catalyst": "rematter:platinum_catalyst"` (or `"rematter:nickel_catalyst"`, or a custom item ID), requiring that non-consumed catalyst item in the machine's Catalyst slot without changing elemental conservation. Renewable environmental sources are explicit recipes in the same reactors or the **Deep-Core Extractor**. Physical crystal products use the Material Synthesizer with its explicit permission and pressure requirement. Shipped Field-4 industrial routes such as `rematter:quartz_growth` (crystallization) and `rematter:clay_synthesis` (reaction) require a formed Industrial Reactor (`min_field >= 4`) and prior knowledge of the target substance (`requires_known_outputs: true`).

## Renewable environmental sources

A source has no material inputs and therefore is not a balanced chemical process. Put it in its own directory and explicitly mark it renewable. Example:

```json
{
  "schema_version": 1,
  "renewable": true,
  "outputs": [{"substance": "rematter:oxygen", "phase": "gas", "amount": 200}],
  "energy": 16000,
  "ticks": 200,
  "dimensions": ["minecraft:overworld"],
  "requires_open_air": true
}
```

Atmospheric sources (without `probe_below`) accept known gas phases, positive bounded quantities, a nonempty dimension allowlist, positive ticks and an affordable complete FE price, with open-air/sky checks above the compact inlet or industrial roof intake. Deep-Core extraction sources declare `"probe_below"` (`deepslate`, `water`, `lava`, or `void`), may output liquids or gases, and run exclusively on the **Deep-Core Extractor** over a matching stratum below. Any environmental source may also specify optional site constraints: `"biomes"` (array of biome IDs), `"biome_tags"` (array of biome tag IDs, matched inclusively with `biomes`), `"min_y"`, `"max_y"`, and `"required_mod"` for mod-dimension sources. Review complete energy cycles whenever adding renewable sources. Gas disposal is a separate owner-selected machine setting and never deletes existing stored quantities.

## Material research families

Research is enabled by default and adds a knowledge requirement to the ordinary synthesis allowlist. A family document names exact item IDs, not tags, recipes or every material sharing an element. For the copper-dust example, `data/example/rematter/material_research/copper_dust.json` could contain:

```json
{
  "schema": 1,
  "name": "Copper Dust",
  "items": ["example:copper_dust"],
  "substances": [{"substance": "rematter:copper", "phase": "solid"}],
  "derive": true,
  "starting_knowledge": false,
  "discovery_tier": 0,
  "requires_dimension": ""
}
```

Only exact members with active material profiles participate. Missing optional members are filtered; an empty family is skipped. Every participating item's profile must have exactly the declared substance-ID/phase set, although whole-batch amounts may differ. An item may belong to only one active family. To add a form to an existing family, override that family's original path and retain its other intended members; do not create overlapping membership in a second family.

Successful decomposition, retained-sample analysis and industrial Assay learn the family and its retained substances. Imports, Cell transfers and administrative grants do not count as earned discovery progress. A decomposition-only family remains decomposition-only after research. Fluids require their ordinary export permission plus knowledge of all exact substances in their profile. Ordinary reactions can teach output substances only when every input substance was already known.

`derive` offers sample-free research only where at least one family form has synthesis permission. The server calculates its Primal price from the smallest allowed whole-batch matter sum: four times that sum, clamped to 4,000–16,000 u. Base FE is 256,000 and duration is 1,800 ticks, subject to normal upgrades. `starting_knowledge` deliberately grants initial knowledge, never synthesis permission.

`discovery_tier` is 0 to exclude the family, or 1–3 for an explicitly reviewed random Discovery pool. Keep machines, equipment, manufactured components, boss rewards and other progression-only materials outside those pools. `requires_dimension` is empty or an exact dimension ID the owner must have visited. The default server config requires a Lens, both industrial milestones and 32 earned families. `research.discoveryMinimumEarned` changes the earned threshold; `research.sharing` selects `PERSONAL_AND_TEAM` or `SERVER`. Disabling `research.enabled` removes knowledge checks while retaining the synthesis allowlist.

Discovery charges saved steps of 4,000 u Primal and 600,000 base FE over at least 1,500 ticks each. Tiers contain 4/8/16 steps. Candidate order and paid progress persist; pausing or reloading does not reroll. Changed incompatible research data pauses an existing project rather than silently repricing it. Exhausted paid projects retain a Primal refund claim; FE and elapsed time are not refunded. JEI and EMI retain recipes and display the current research status; the server authorizes every operation.

## Industrial preparation and reclaim

Preparation recipes use `"type": "rematter:preparation"`. `ticks` is the final work duration: it is not multiplied again at load time. The shipped production balance is four times the earlier durations; one hand crank supplies 40 work units. Plain and coloured Matrix Crystals use this recipe type exclusively, so players can make Amber and Ember by hand before they build their first powered machines. Besides the counted `primary`, optional `secondary` and `tertiary` ingredients, they declare `energy`, `ticks`, `minimum_tier` (0 hand, 1 powered, 2 industrial), `min_precision` (0–98), and distinct `steps` from `grind`, `mix`, `separate`. Separation, positive Precision and multiple outputs require tier 2. Hardware supplies capacity for every declared step; it supplies no global speed or FE discount. Industrial preparation runs at a fixed 4× base work rate with twice the declared recipe energy, before upgrades.

Use exactly one `result` or a `results` array of one to three plain outputs. Multi-output reclaim uses only the primary ingredient; the complete input and all outputs must fit before commitment. `"network_recipe": false` excludes a manual reclaim or research-component recipe from AE2/RS crafting patterns. The shipped reclaim recipes are explicit, limited return routes rather than universal machine disassembly. Crafting upgrades from a portable Hand Preparator use the native `rematter:empty_machine` custom ingredient, which rejects filled, component-modified, foreign or unreadable machine data.

## Crystal fuels and Primal boundaries

The fuel catalogue accepts only plain Matrix Crystal plus its eight coloured variants. For example, override `data/rematter/rematter/crystal_fuel/matrix_crystal.json`:

```json
{
  "schema_version": 1,
  "item": "rematter:matrix_crystal",
  "count": 1,
  "energy": 64000,
  "enabled": true
}
```

`count` is 1–64 and `energy` is 1–1,000,000,000 FE per complete consumed count. `disabled: true` or `enabled: false` disables an entry. Duplicate targets at different paths reject the fuel reload; override the original path. Fuels cannot add arbitrary items or Primal resources. Both generators get the same total FE, at 256 or 2,048 FE/t with 2,048,000 or 8,192,000 FE internal buffers; unspent energy from consumed fuel is saved independently and is never repriced by a fuel reload. Fresh crystals wait until their full yield fits in free buffer space (or until the buffer is empty for oversized overrides); full output pauses cleanly.

The standalone defaults and ReForging integration enable nine fuels. One plain Matrix Crystal yields 64,000 FE and the Mint variant yields 1,280,000 FE. The [crystal fuel audit](crystal-fuel-audit.md) lists every yield, preparation chain cost, and closed-cycle safeguard. When setting your own yields, check your pack’s renewable materials, crafting and duplication routes as well.

`rematter:primal_matter` and the Primal source items are reserved. Ordinary profiles, processes, synthesis, fluid adapters and Matter Cells cannot create, spend or export them. Existing unknown or unreadable stored contents remain preserved rather than being reinterpreted. Primal Cells have their own versioned state, payment slot, exact transfers and 16k/64k/256k/1M/4M capacities. Converter targets and 1:1/2:1/4:1 prices are an explicit implementation allowlist; there is no inferred or data-pack-defined converter target category.

Primal Ore generates in new terrain as size-5 veins with no air-exposure discard. Overworld deepslate gets four placement attempts per chunk, Nether netherrack gets eight, and the outer End gets sixteen attempts per chunk, restricted to end stone beyond the central island. Each attempt needs suitable terrain at the selected height.

A removed ordinary substance definition still leaves its stored ID, phase and exact amount preserved.

## Endgame reactor fuels and Primal condensation

Energy Reactor matter fuels live under `data/<namespace>/rematter/energy_reactor_fuel/*.json` and Primal Reactor condensation tiers live under `data/<namespace>/rematter/primal_condensation/*.json`. Both reload cleanly on `/reload` and synchronize to clients for screens, JEI, and EMI.

```json
{
  "schema_version": 1,
  "id": "uranium",
  "fe_per_core_per_tick": 98304,
  "inputs": [
    { "substance": "rematter:uranium", "phase": "solid", "amount": 40 }
  ]
}
```

Matter fuels require non-empty, non-reserved inputs and bounded `fe_per_core_per_tick`. Primal condensation tiers require at least two physical phases among their non-reserved inputs (preventing pure `FE -> Ur` synthesis from nothing), positive `primal_output`, `energy`, and `ticks`. Set `"disabled": true` at an existing entry's path to remove it.

## Authoring with KubeJS

Every ReMatter substance, profile, synthesis permission, process, environmental source, research family, crystal fuel, Energy Reactor matter fuel, Primal condensation tier, and preparation recipe is a standard Minecraft data-pack resource. When KubeJS is installed, ReMatter also loads an optional native KubeJS plugin that exposes a `ReMatter` binding with validated schema-v1 document builders (`ReMatter.process(...)`, `ReMatter.materialProfile(...)`, `ReMatter.fluidProfile(...)`, `ReMatter.energyReactorFuel(...)`, `ReMatter.primalCondensation(...)`, `ReMatter.disable(...)`, and `ReMatter.substances()`) for `ServerEvents.generateData('after_mods', ...)`:

```js
// kubejs/server_scripts/rematter_custom.js
ServerEvents.generateData('after_mods', event => {
  // Add a decomposition profile for a pack-specific raw item
  event.json('mypack:rematter/material_profile/custom_crystal', {
    schema_version: 1,
    required_mod: 'mypack',
    item: 'mypack:custom_crystal',
    matter: [
      { substance: 'rematter:crystalline_silica', phase: 'solid', amount: 1000 }
    ],
    decomposition_energy: 12000,
    synthesis_energy: 24000,
    ticks: 120
  })

  // Explicitly permit synthesis (raw/natural materials only; never manufactured items)
  event.json('mypack:rematter/synthesis/custom_crystal', {
    schema_version: 1,
    required_mod: 'mypack',
    item: 'mypack:custom_crystal',
    category: 'raw_material'
  })

  // Register its curated research family when research is enabled
  event.json('mypack:rematter/material_research/custom_crystal', {
    schema: 1,
    name: 'Custom Crystal',
    items: ['mypack:custom_crystal'],
    substances: [{ substance: 'rematter:crystalline_silica', phase: 'solid' }],
    derive: true,
    starting_knowledge: false,
    discovery_tier: 0,
    requires_dimension: ''
  })
})

ServerEvents.recipes(event => {
  // Custom powered Material Preparator recipe
  event.custom({
    type: 'rematter:preparation',
    primary: { item: 'minecraft:amethyst_shard', count: 1 },
    result: { id: 'rematter:amethyst_dust', count: 1 },
    energy: 3200,
    ticks: 80,
    minimum_tier: 1,
    steps: ['grind']
  }).id('mypack:preparation/custom_amethyst_dust')
})
```

The same validation rules apply on `/reload`: keep explicit whole-batch ratios, never infer synthesis for manufactured components, and override existing shipped synthesis files at their original path (`rematter:rematter/synthesis/...`) rather than creating a second file targeting the same item.
