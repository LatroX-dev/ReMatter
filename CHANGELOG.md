# Changelog

## 0.60.0 — Unreleased

- The catalogue uses smaller packets for item IDs, energy costs and processing times. Install the same build on clients and servers.

- Recover materials from 629 more items, including AE2 crafting accelerators, Oritech motors, Ender IO grinding balls, hedges, flower petal blocks and fish.
- Correct the recovery amounts for bacon, macarons, olive oil, peanut butter, sliced apples and a Botania pattern. Reusable knives, presses and placeholders no longer add materials to these recipes.

- Recover materials from 616 more items, including AE2 processors, Powah ender gates, Botania flowers and Terrariums glass arches. The Route Finder now matches Supplementaries way signs to their original wood when available.

- Recover materials from 1,165 more items, including Supplementaries way signs, crop crates, Powah rods, Botania armor and Mystical Agriculture gear.

- Recycle 1,808 more items including titanium tools, XNet cables, wooden doors, beehives and prepared foods. Larger research families now fit more wood variants. The smaller catalogue packets require matching builds on the client and server.

- Recover materials from 1,314 more items, including Mekanism machines and transporters, AE2 cards, backpack upgrades, kitchen blocks, Botania paving and fungal woodwork. The Decomposer accounts for alternate upgrade paths and excludes returned buckets.

- Recycle 1,272 more items, including network cables, empty storage network devices, wooden frames, glass doors, furniture and crop crates. The Decomposer uses whole batches for fractional parts. Manufactured items remain crafting outputs only.

- Recover materials from more copper parts, empty storage containers, Ender IO glass, plastics, shelves and furniture. Recoloring a block gives no extra dye credit. Install the same build on clients and servers for the smaller research sync packets.

- Recover handles, bindings and nested components from supported equipment and assemblies. Diamond gear and Netherite upgrades now return materials in proportion to remaining durability. The Shift preview shows all recovered amounts. Cheaper armor upgrades and alternate wood processing reduce only the affected shares.

- Recycle 56 more weapons and tools. Shift shows remaining durability and the exact recovery for worn equipment. Small traces that round down to zero no longer prevent recovery of the other materials.
- The Route Finder now includes intermediate steps for carbon, charged crystals and special materials. Thirteen one-way processes recover simpler materials while preserving research and equipment requirements.

- Hold Shift over a recyclable part to see an example of the basic material you can make. The Synthesis Route Finder shows the input count, recovered substances and a link to the output. Analyzing or decomposing 1,337 wooden parts now teaches the corresponding wood or bamboo family. Twelve oak fences supply enough cellulose for one oak log.

- Recover materials from 4,650 more items, including Rechiseled blocks, Connected Glass panes, cut copper, stonework and six small fish. The Material Synthesizer supports 28 additional natural materials. Five nylium variants are recovery only when Ex Deorum is installed.

- Recover cellulose from 2,843 additional logs, wood blocks, planks and wooden parts. Make 123 more natural trunks in the Material Synthesizer. Trunk and bamboo recipes include an allowance for milling byproducts. With Mekanism installed, sticks and paper return less cellulose to account for repeated sawing.

- Decompose 1,239 additional flowers, leaves, saplings, mushrooms, seeds and crops. The Material Synthesizer can produce 308 of these plants, including 82 blossoms. Some recipes cost more than the Decomposer returns to account for dye extraction, seed cutting and other processing.
- Type a batch count on the Synthesizer and other recipe-driven machines. Preview the total output and queue up to 4,096 batches. A full output waits for space, so pipes and hoppers can collect multiple stacks. The Primal Converter also accepts typed amounts in steps of 250 u.
- Network Interfaces now accept up to 4,096 unfinished batches across 64 orders, including multi-batch Refined Storage transfers.
- New machines allow pipes and hoppers by default. Supported machines also accept AE2/RS orders while idle. Existing settings are preserved.
- Item pipes reconnect when you change a machine's ports or automation settings. Manual work and pipes remain available until a network order takes the machine.

- Send FE between loaded chunks and dimensions with Quantum Energy Connectors. Switch each between Input, Output and Bidirectional, set priorities and choose Unlimited or a custom FE/t limit.
- Create up to 32 networks per player from connectors or controllers. Networks survive controller removal. Pick one of eight presets or a custom RGB color for the connector inlays.
- Select Quantum Energy on a Matter Monitor to watch a network without a controller or cable. The panel shows its color, FE reserve and power balance. Outgoing power includes wireless charging. A public panel can only display public networks.
- Install an Anchor Upgrade on a Quantum Energy Connector or Controller to keep it loaded. At a chunk boundary, the connector also keeps its attached block's chunk loaded. Only the device owner can manage the upgrade. Coverage counts toward the shared server limit.
- Each Quantum Energy Controller remembers the last network you viewed there, separately for each player. The **Wireless Charging** tab follows that selection. Choose **Use for charging** to move your enabled groups to the selected network.
- Manage networks from any accessible Quantum Energy Controller. The controller has no cable ports. Enable individual equipment groups to charge from a chosen network while the controller is loaded.
- Existing development worlds import each former controller network and its buffer when the original controller loads. Move wired energy connections to connectors on the machines.
- Click a device in Overview to edit its connector remotely, including its network, label, mode, FE/t limit, priority and Redstone response.
- Compare incoming power, machine use and wireless charging in Statistics. Each network keeps a rolling minute of activity while loaded.
- Find devices across pages by name, label, block ID or dimension. Filter by mode or connection status and check the last known locations of your offline connectors.
- Select up to 64 loaded connectors to edit or paste settings. Choose which fields to change and keep the original labels, network assignments and access rules.
- Toggle wireless charging separately for the main hand, offhand, hotbar, inventory, armor and accessories. All six start off. Existing controllers keep charging the same slots as before.
- Four inlays on each linked connector show the network color. The controller lists connected devices by name and shows each connector's optional label below the device name.
- Move the controller and connectors with a Matter Wrench. Placing them again as the same owner restores device settings. Giving away a controller leaves network ownership and stored power with the original owner.
- Added the nine missing ReMatter read aspect icons for Integrated Dynamics.

## 0.59.1

- Machines and Cell Transfer Stations keep damaged inventory data intact when an invalid saved item count would otherwise load as one.
- Energy Cubes and Charging Pads now use the inserting mod’s transaction when available to check whether an item can actually transfer energy.
- Updated item tooltips, fluid canister interactions, block models, hovered-slot lookup and optional recipe viewer integrations to current APIs.
- Split machine controls, monitors, storage, cable and pipe routing, blueprints, configuration cards and screens into smaller components. Existing save formats, machine IDs and network messages are unchanged.

## 0.59.0

- Machines can split a withdrawal between filtered Matter Cells to make room for several products. The planner tries to store all products before using a Void Matter Cell and keeps materials untouched if planning runs out of time.
- Fluid Pumps recheck the path to a source after changes to the pool. Large searches and target selection spread work across ticks.
- Fluid Pipes no longer return extracted fluid through another side of the same ReMatter machine or another port of the same controller. Item, fluid and gas routing share paths and skip redundant searches where filters allow it.
- Large catalogues, busy monitor walls and complex production chains require less repeated work. Extremely complex recipe graphs can omit a route suggestion when the search limit is reached.
- Existing block IDs, saved inventory formats and network messages are unchanged. Update clients and servers together to keep route suggestions and execution consistent.

## 0.58.0

Major logistics, automation, and quality-of-life release for Minecraft 26.1.2 on NeoForge introducing transparent tiered Item Pipes with per-endpoint Pipe Connectors, four-tier bulk Storage Bins, a Fluid Pump with custom hydraulic piston audio, a Wireless Charging Pad, a safety-gated Matter Void, passive item component decomposition support (such as Quality Food), universal vanilla smelting in the Sinter Furnace, standardized 8× cable/pipe recipes, and comprehensive visual, Jade, GuideME, and Configuration Card polish.

**Multiplayer & save compatibility.** Update the server and all clients together. This release registers new blocks, items, menus, sounds, and network payloads (`rematter:storage_bin`, `rematter:storage_bin_rename`, `rematter:fluid_pump`, `rematter:fluid_pump_rename`, `rematter:charging_pad`, `rematter:charging_pad_rename`, `rematter:matter_void_state`, `rematter:matter_void_config`, `rematter:matter_void_rename`, `rematter:pipe_connector_state`, `rematter:pipe_connector_configure`). Existing `0.57.0` worlds load cleanly with all registry aliases intact.

- **Tiered Item Pipes & Endpoint Pipe Connectors:** Added transparent borosilicate `Item Pipe`, `Reinforced Item Pipe`, `Resonant Item Pipe`, and `Primal Item Pipe` with animated in-flight item transport and visual separation from Fluid/Gas Pipes. Right-clicking any connected device flange on Item, Fluid, or Gas Pipes opens the context-aware **Pipe Connector** UI (single target header or compact icon chips exclusively for live connected devices) with `Auto / Extract / Insert / Disabled` modes, `Round-Robin / Nearest First / Farthest First` distribution, `-4..+4` priority, Redstone control, whitelist/blacklist filters, and full `Configuration Card` copy/paste and direct-editor support.
- **Four-Tier Bulk Storage Bins:** Added `Storage Bin`, `Reinforced Storage Bin`, `Resonant Storage Bin`, and `Primal Storage Bin` (`4,096` to `1,048,576` single-item capacity, with crafting upgrades preserving stored contents) featuring a live front display with clear Lock and Void Overflow indicators, direct front-panel interaction (right-click insert, double-right-click deposit all, left-click extract one, Shift+left-click extract a stack, scoped cleanly to the display panel), per-side ports, Auto-Eject, Redstone, Security, Jade, and Configuration Card support.
- **Fluid Pump, Charging Pad & Safety-Gated Matter Void:** Added the industrial **Fluid Pump** (bottom-intake / open-top piston design draining water, lava lakes, and modded fluid pools safely within chunk bounds, with `Pause / Start`, unified machine UI, and a piston-synced `workshop-v17` sound profile), the **Charging Pad** (`32,000 FE/t` wireless player/Curios charging with bottom power port), and the **Matter Void** (Item/Fluid/Gas disposal with manual trash slot, whitelist/blacklist filter, Redstone/ports, Jade status, and a safe **`Paused` by default** Start/Pause switch so newly attached pipes never destroy items before filters are configured).
- **Passive Item Component Allowlist (Quality Food & Mod Metadata):** Items carrying harmless, container-free passive metadata components (such as `quality_food:quality` and configurable data-driven mod components) can now be decomposed, analyzed, prepared, sintered, route-planned, and inspected at strict 1:1 base matter yield without quality-to-matter exploits, while enchanted, damaged, renamed, or container-bearing items remain protected. Hardened `SynthesisRoutePlanner` and `RouteJobHandler` with overflow-safe planning and capacity-aware feedstock selection.
- **Recipe, Sinter Furnace, Visual & UI Overhaul:** Standardized all Cable and Pipe recipes to output `8` per craft with `8×` previous-tier upgrades and reduced `Primal Crystal` cost to `1` `Primal Shard`; enabled standard vanilla smelting in the **Sinter Furnace**; preserved stored matter in **Matter Cell** crafting upgrades; added high-contrast colours across Matter Cell sizes, open disabled horizontal ports on **Energy Cubes** exposing the live `0–8` Energy Core fill indicator, unified `Sneak + Right-Click` port cycling on Fluid Pump and Matter Void, a redesigned Void icon, refined Jade pipe/void views, updated GuideME (`automation.md`, `energy.md`) and EN/DE translations, and declarative IPN support across all 18 container screens.

## 0.57.0

Major feature expansion for Minecraft 26.1.2 on NeoForge introducing passive environmental generators, four-tier pressurized tanks, canisters, portable energy cells, fluid/gas transport pipes and valves, an overhauled multi-panel Matter Monitor with Ore-Gen style history graphs and broad mod storage compatibility, an interactive Configuration Card editor, Research Data Disks, catalysts, network stock rules, unified tier colours, and comprehensive security, persistence, and automation hardening.

**Multiplayer & save compatibility.** Update the server and all clients together. This release registers new blocks, items, menus, and network payloads (including `rematter:pressurized_tank`, `rematter:pipe_valve`, `rematter:matter_monitor`, `rematter:configuration_card`, `rematter:network_stock_rules`, and `rematter:reactor_recipes`) and bumps updated packet schemas. Existing `0.56.0` worlds load safely with schema migration and `chemical_tank` → `pressurized_tank` registry aliases intact.

- **Passive & Environmental Generators + Custom Audio:** Added four passive generators — `Thermal Gradient Generator`, `Photovoltaic Generator`, `Atmospheric Wind Generator` (multi-block turbine), and `Resonance Generator` (multi-block harmonic column) — with distinct animated front displays, accurate Generator role labels across all old and new generators, and physical sound profiles (`workshop-v16`, routing `wind_generator` to the calm `wind_turbine` profile with cluster decoupling and rotor-phase sync).
- **Universal Internal Charge-Slot Priority:** All six single-block generators, the `Energy Reactor`, `Energy Matrix`, and all four `Energy Cube` tiers now feed their internal Charge Slots strictly before exporting FE to external sides, using fair water-filling and residual redistribution across multiple chargeable items.
- **Tiered Pressurized Tanks, Canisters, Portable Energy Cells, Pipes, Valves & Primal Cables:** Expanded `Pressurized Tank` (with GUI fill/drain slots, strict physical-fluid vs. ReMatter-substance separation preventing accidental content loss, fluid/substance/Mekanism filters, and Void Excess), `Pressurized Canister`, `Portable Energy Cell`, `Fluid Pipe`, and `Gas Pipe` across four tiers (`Basic`, `Reinforced`, `Resonant`, `Primal`), plus `Pipe Valve` (redstone, direction, and filter flow control) and `Primal Matter Cable`. Unified the tier colour palette (`Basic` bright green, `Reinforced` red, `Resonant` diamond-cyan, `Primal` animated deep violet) and borosilicate containment glass styling.
- **Matter Monitor Overhaul:** Added multi-panel walls up to `5×3`, optional Solo `1×1` placement (`Sneak + Place` or GUI toggle), conflict-free Monitor-on-Monitor placement without Sneak (inheriting facing), and custom `W×H` grid partitioning (`Auto` or `1..5 × 1..3`). Redesigned the history graph as a continuous Ore-Gen style area curve with axes, 25/50/75/100% gridlines, labels, exact peak fidelity, `Show Graph` toggle, `Fixed 0–100%` / `Auto-Zoom` scaling, and `Fast ~25s` / `Normal ~1.2m` / `Slow ~10m` windows. Rebuilt `MatterMonitorScreen` into four tabs (`Target & Mode`, `Display & Graph`, `Wall & Alerts`, `Device & Security`) with inline title editing, `Show Header`, selectable accent themes, value formats, text density, trend/bar toggles, sorting, row count (`3–6`), in-world cycle lock, alert pulse, chunk-safe PUBLIC-only redstone alert rules (`Warn 7/Crit 15`, `Crit 15 Only`, `Inverted Fail-Safe`), chunk-safe Remote Link (up to 32 blocks), and native compatibility with NeoForge Item/Fluid/Energy containers and Mekanism chemical tanks (`tankIndex` selection).
- **Configuration Card Editor, Research Data Disk, Catalysts, Stock Rules & Crafting Balance:** Added an interactive `Configuration Card` editor GUI with selective 6-category apply masks (including monitor walls, display settings, and filters), `Research Data Disk` for copying and sharing research knowledge, reusable `Platinum Catalyst` and `Nickel Catalyst`, `Network Stock Rules`, and dedicated intermediate components (`Resonant Circuit`, `Pressure Seal`, `Display Panel`, keeping `Cell Casing` exclusive to Cells).
- **Inventory Profiles Next (IPN) Integration & Hardening:** Added declarative mod-side `@IPNIgnore` and `@IPNPlayerSideOnly` hints across all 13 ReMatter container screens and menus so IPN sorting stays out of machine, tank, valve, monitor, and card UIs. Hardened transactional item/fluid/matter commits, private network visibility filtering across terminals/Jade/monitors/previews, chunk-boundary safety, and AE2/Refined Storage/Mekanism/JEI/EMI interoperability.

## 0.56.0

Overhauls ReMatter's item icons to a crisp, high-contrast cel-shaded visual style aligned with ReSource Unified, and adds live charge, fill-level, and dynamic content-colour displays to the Portable Energy Cell and Pressurized Canister for Minecraft 26.1.2 on NeoForge.

**Multiplayer & save compatibility.** Fully protocol- and save-compatible with `0.55.0`. All new item indicators read existing item components client-side; updating both sides keeps versions aligned.

- **Live Portable Energy Cell Indicator:** The `Portable Energy Cell` icon now reflects its stored FE across five charge-bar stages (`0` to `4` bars) together with its live Auto-Charge status LED (green when enabled, dark when off).
- **Live Pressurized Canister Fill Level & Dynamic Content Colour:** Redesigned the `Pressurized Canister` as an armored industrial pressure cartridge with a four-stage pressure LED bar, a live four-level sight-glass gauge (`empty`, `1/4`–`4/4`, and `locked`), and dynamic content tinting (`ItemTintSource`) that automatically renders stored chemical liquids/gases in their ReMatter substance colour and physical fluids in their real Minecraft or modded fluid colour.
- **Redesigned Smart-Cards & Plug-In Machine Modules:** Rebuilt all five data/access cards (`Configuration Card`, `Dimensional Card`, and all three `Security Card` modes) as upright industrial smart-cards and all nine machine modules/upgrades/boosters (`Speed`, `Efficiency`, `Parallel`, `Pressure Module`, `Mass Compression`, `Enrichment`, `Extraction Focus`, `Wireless Booster`, and `Anchor`) on a unified front-facing plug-in module chassis for instant readability at 16–32 px, preserving the smooth 16-frame animations on `Extraction Focus Upgrade` and `Mass Compression Upgrade`.
- **Style-B Dusts, Crystals & Hardware Icons:** Regenerated all 21 dusts, powders, core minerals, and sintering blends through a deterministic relief painter with clearer colour separation on similar pairs (`Copper`/`Lumivex`, `Iron`/`Argil`, `Virel`/`Virelite Blend`, and dark `Netherite Sheath Blend`), upgraded all nine `Matrix Crystals`, `Matrix Cluster`, `Virelite Ceramic`, `Energy Core`, `Bore Core`, `Wireless Matter Terminal`, and technical SVGs (including a smooth sintered diamond-to-gold sweep on `Diamond Lattice` with clean open cells and crisp pins on `Optical Circuit`). `Lumivex Ingot` and `Rhevon Ingot` remain unchanged.

## 0.55.0

Adds native **ReSource Unified** (`resourceunified`) material compatibility across decomposition, synthesis unification, ore enrichment, and research families for Minecraft 26.1.2 on NeoForge.

**Multiplayer & save compatibility.** Fully protocol- and save-compatible with `0.54.0` and `0.54.1`. Update servers and clients together so server-side material profiles, research families, and synthesis defaults stay aligned. In existing worlds switching to ReSource Unified with a pre-existing `config/rematter-common.toml`, add `"resourceunified"` right after `"minecraft"` in `synthesis.modPriority` (or reset `modPriority` to defaults) so ReSource Unified outputs take priority over other mods; fresh worlds use the new default automatically.

- **Native ReSource Unified Profiles & Synthesis Unification:** Added 646 optional material profiles and synthesis rules gated by `"required_mod": "resourceunified"` (117 allowlisted synthesis targets with `synthesis_group` unification and 529 recovery-only forms such as ores, raw ores, plates, gears, rods, wires, and single-mod signature alloys), plus matching `synthesis_group` pairings on 36 existing AllTheOres and JAOPCA synthesis targets. Packs without ReSource Unified remain unchanged and fall back cleanly to AllTheOres, Mekanism, AE2, and standalone ReMatter powders.
- **Research Families & Protected Originals:** Updated 132 `material_research` families (including `peridot`, `ruby`, `sapphire`, `sulfur`, `cinnabar`, `salt`, `fluorite`, `graphite`, shared metals, and alloys) with their `resourceunified` item IDs while retaining existing mod entries. `Lumivex` and `Rhevon` remain exclusive ReMatter originals.
- **Default Synthesis Priority & Cross-Mod Guards:** Placed `"resourceunified"` immediately after `"minecraft"` in `SynthesisConfig.DEFAULT_MOD_PRIORITY`, extended the optional Oritech diamond pulverizer fallback guard with `resourceunified:diamond_dust`, preserved strict stoichiometry for 9× salt blocks, 9× glowstone blocks, and Ender Pearl dust, and classified `resourceunified:raw_cinnabar_ore` and `deepslate_raw_cinnabar_ore` as metal ore blocks in `OreProcessing`.

## 0.54.1

Fixes hollow and invisible 3D side edges on dropped and held ReMatter items in Minecraft 26.1.2 on NeoForge.

**Multiplayer compatibility.** Fully protocol- and save-compatible with `0.54.0`. Clients can update independently to get the visual fix; updating both sides keeps versions aligned.

- **Solid 3D Item Edges:** Hardened outer alpha across all 73 illustrated item textures (69 static 128×128 icons and 4 animated 16-frame 128×2048 strips) so Minecraft's extruded 3D item generator places side quads directly on the dark item contour instead of discarded anti-aliased fringe pixels.
- **Preserved Clear Matrix Crystal Glass:** Kept the uncoloured `Matrix Crystal`'s clear translucent glass body and frosted rim (`alpha >= 115`) while removing low-alpha outer fringe pixels below rim opacity so its 3D edges stay visible above Minecraft's alpha cutout threshold.
- **Reproducible Asset Pipeline & Style Gate:** Integrated deterministic edge-alpha hardening across all item generators (with immutable painted icon masters locked by checksum) and enforced cutout-safe item alpha across every frame in the automated visual style check.

## 0.54.0

This release adds the **Synthesis Route Finder** with direct job execution, atomic Decomposer feedstock feeding, and native JEI/EMI icon linking, and increases Primal Ore generation rates in newly generated terrain for Minecraft 26.1.2 on NeoForge.

**Multiplayer compatibility.** Update the server and all clients together. This release registers the new `rematter:research_families` and `rematter:route_job` network payloads.

- **Synthesis Route Finder:** Plan non-circular acquisition routes for allowlisted synthesis items, fluids, and chemical substances from the Matter Terminal (**Request Batch**), Material Synthesizer, Analyzer, Substance Details, or an optional unbound-by-default keybind (with live hover lookup over inventory slots and JEI/EMI).
- **Anti-Circular Filtering & Grouped Profiles:** Automatically excludes the target's own research family and exact-multiple items (such as Slimeball and Slime Block when planning Slimeball), groups identical decomposition profiles (for example, `White Wool (+15 similar)`), and compares inventory hits, single-item synergies, bulk/early feedstocks, Primal shortcuts, and renewable/automated machine chains across the **Fastest**, **Auto**, and **Sources** tabs.
- **Derivation & Unlock Guidance:** For locked targets, lists known versus missing substances and recommends the fastest single non-family sample to learn missing substances for Analyzer derivation. Also prevents 9× storage blocks from being recommended as unlock samples in lab goal hints.
- **Direct Job Starting & Atomic Decomposer Feeding:** Start verified network jobs directly from the Route Finder (over a networked machine or a linked Wireless Matter Terminal), or use **Feed & Start** / **Feed Sample** to atomically move clean, un-enchanted, undamaged allowlisted feedstocks from main inventory slots into connected Decomposers and queue the downstream job server-side.
- **Inline Icons, Rich Tooltips & JEI/EMI Linking:** Both the Route Finder and **Substance Details** (top 5 grouped sources) display inline 16×16 item, fluid-bucket, machine, and substance icons with full item/mod/Discovery-Lens tooltips and grouped profile examples. Left-click opens JEI/EMI recipes, right-click opens uses, middle-click jumps to a material's route, and native `R` / `U` / `A` hover keys work across all entries with clean screen return.
- **Increased Primal Ore Generation:** Raised Primal Ore in newly generated terrain to size-5 veins (0% air-exposure discard) with `4` placement attempts per chunk in Overworld deepslate, `8` in Nether netherrack, and `16` in outer End stone.

## 0.53.0

This release improves Matter Terminals, industrial construction previews and network automation for Minecraft 26.1.2 on NeoForge. Primal Ore is more common in newly generated terrain.

**Multiplayer compatibility.** Update the server and all clients together. This release changes the network messages for device lists, device actions, the terminal monitor and construction hints.

- Large terminal stock lists now count search matches as they select visible rows. Opening the monitor also skips recipe and target lookups for workers whose settings are outside the visible window.
- Matter Level Emitters track the cells holding their selected substance and keep checking that those cells are still accessible.
- Industrial controllers reuse the same construction plan for the on-screen hints and the list of missing parts. Both update together when the blueprint or the surrounding structure changes.
- Primal Ore gets 25% more placement attempts in newly generated terrain across the Overworld, Nether and outer End.
- The Energy Reactor can draw fuel from Drives containing only Primal Cells. The Primal Reactor accepts a local Primal Cell.
- Terminals scope batch jobs to their network and participants, respect device visibility in the monitor, and reassign environmental work when an intake or probe loses access. Remote construction hints follow the controller's dimension.
- The monitor preserves valid stock rates when relay filters change. Switching wireless terminal views preserves the session's energy billing interval.
- Automation patterns require an eligible machine with the necessary upgrades and research. Trusted routes refresh when FTB Teams membership changes, and Security Card feedback includes changed cables.
- Matter Terminals can plan environmental production across Dimensional Entangled Links. JEI and EMI show each source's allowed dimensions and intake or probe conditions.
- Network Reserves shows the selected substance's live network balance, including Primal Matter in accessible Drives. The terminal monitor can scroll through stock rates and configured rules beyond the first 64 rows.
- The production preview lists missing materials and machines before the full sequence of steps. Opening the job list now requests job status without recalculating the selected recipe.
- The terminal identifies devices by dimension and coordinates. Machines at matching coordinates in two dimensions can be opened and controlled independently. The monitor keeps its stock history while closed and computes rates when they are shown.
- Entangled networks reuse their topology across ticks. An Anchor Upgrade keeps every chunk of a formed industrial machine loaded, and the Security Card follows loaded dimensional link pairs.
- AE2 and Refined Storage interfaces offer and assign recipes from processing machines belonging to the interface owner, including on shared matter networks.
- A Primal-fueled Energy Reactor uses its local cell first. Network fuel transfers mark the affected Drives for saving on commit, and construction previews send updates when their contents change.

## 0.52.1

Targeted follow-up release for **Minecraft 26.1.2**, **NeoForge 26.1.2.126**, and **Java 25**, moving chemical ore leaching exclusively to the **Industrial Decomposer** (`Off` by default) and making device text/search inputs click-to-focus.

> **Compatibility note:** `0.52.1` preserves `CatalogSync` protocol `13`, `TerminalBatchPlanPayload` protocol `4`, and world save schema `3` (`16` slots) from `0.52.0`. Existing Industrial Decomposers keep explicitly configured leaching modes; compact Decomposers clamp safely to `Off`.

### Changes
- **Industrial-Only Chemical Leaching (`Off` by Default):** The compact **Decomposer** stays strictly chemistry-free (`1×` base or `1.5×`/`2.5×` via `Enrichment Upgrade`), hides the `Leaching` toggle in its UI, and clamps server/Configuration-Card leaching modes to `Off`. All chemical leaching (`O₂`, `HCl`, and `H₂SO₄`) now runs exclusively in the **Industrial Decomposer** and starts `Off` by default (`Off` → `Auto` → `O₂` → `HCl` → `H₂SO₄`).
- **Click-to-Focus & Right-Click-Clear Inputs (`TextInputFocus`):** Device, transfer, filter, emitter, and recipe-picker screens no longer auto-focus search or text fields on open or typing; inputs activate only when clicked, blur cleanly on outside clicks or tab switches, and right-clicking any search box clears its query immediately.
- **Jade HUD & Configuration Card Tooltips:** **Jade** now displays installed **Enrichment Upgrades** on Decomposers and the active **Leaching** mode on Industrial Decomposers; **Configuration Cards** holding an Industrial Decomposer setup with active leaching display the saved leaching mode in the item tooltip.

## 0.52.0

Ore enrichment & chemical leaching, asymmetric `synthesis_matter` pricing, expanded vanilla/tech-alloy/fuel coverage, late-/endgame chemistry loops, ReForging process parity, UI alignment polish, and runtime/terminal audit hardening for **Minecraft 26.1.2**, **NeoForge 26.1.2.126**, and **Java 25**.

> **Multiplayer note:** `0.52.0` increments the chemistry catalogue protocol to `13` (`CatalogSync`) and the terminal batch plan protocol to `4` (`TerminalBatchPlanPayload`). Update both client and server to `0.52.0`.

### Ore Processing, Enrichment Upgrade & Leaching
- **Enrichment Upgrade (`rematter:enrichment_upgrade`) & Mineral/Gem/Debris Scaling:** Added the dedicated `Enrichment Upgrade` (rendered with a three-shard Copper Matrix Crystal `ore_cluster` icon) for the Decomposer and Industrial Decomposer: yields `1.5×` matter on raw metal ores and **47** mineral, gem, and debris ores (including `minecraft:ancient_debris`) and `2.5×` on metal ore blocks at `+50% FE` without consuming chemicals (strictly non-stacking with leaching).
- **Chemical Leaching Progression (`O₂`, `HCl`, `H₂SO₄`) & Acid Chains:** Decomposers support automatic or explicit leaching modes (`Off` / `Auto` / `Oxygen` / `HCl` / `Sulfuric Acid`) scaling metal ore blocks up to `5×` (and raw/mineral ores up to `3×`) plus metal/silica byproducts, backed by standalone HCl and sulfuric acid synthesis routes (`rematter:salt_electrolysis`, `rematter:hydrogen_chloride_synthesis`, `rematter:sulfur_dioxide_synthesis`, `rematter:sulfur_trioxide_synthesis`, `rematter:sulfuric_acid_synthesis`) and `Decomposer` UI controls.

### Separate `synthesis_matter`, Tech Alloys, Fuels & Material Expansion
- **Asymmetric `synthesis_matter` Profiles (Wire Format v13):** `MaterialProfile` now decouples conservative decomposition (`matter`) from full worst-case synthesis inputs (`synthesis_matter`, serialized over `CatalogWireCodec` v13), enabling exact balanced synthesis for **`minecraft:netherite_ingot` / `netherite_block`** (`4,000` gold + `4,000` netherium while decomposing cleanly to the 500/1,000 recovery bound), **`minecraft:packed_ice` / `blue_ice`**, and **10 tech alloy families** (`brass`, `invar`, `electrum`, `enderium`, `soularium`, `redstone_alloy`, `refined_obsidian`, `refined_glowstone`, `fluix`, `energized_steel`), while keeping dusts, plates, gears, rods, and wires strictly decomposition-only.
- **Unlocked Fuels, Safe Vanilla Items & New Families:** Enabled generator-safe synthesis for **coal**, **coal block**, **charcoal**, **graphite**, and **uraninite** (`Powah`); unlocked **blaze rod**, **breeze rod**, **crying obsidian**, **magma cream**, **sea lantern**, **tinted glass**, **packed mud**, **brick**, **nether brick**, **paper**, **resin brick**, **popped chorus fruit**, **honey bottle**, **echo shard** (tier 2), and new vanilla families (**nether star**, **heart of the sea**, **heavy core**, **dragon breath**, **ender eye**, **shroomlight**, and **ochre/pearlescent/verdant froglights**, alongside decomposition-only **wither skeleton skull**, **sculk catalyst**, and **gilded blackstone**).
- **Catalogue Totals:** Expanded the shipped dataset to **2,363 item profiles**, **983 explicit item synthesis outputs**, **398 research families** (**80** explicitly permitted Discovery families), and **62 chemical processes**.

### Late-/Endgame Chemistry Loops, ReForging Parity & Crystal Fuel Rebalance
- **33 New Chemical, Crystallization, Bio & Transmutation Processes:** Added late-/endgame production loops and standalone acid/HCl chemistry (`4` standalone acid/HCl processes + `29` late-/endgame routes, expanding shipped processes from `29` to `62`), including `rematter:coal_synthesis`, `rematter:charcoal_pyrolysis`, `rematter:graphite_synthesis`, `rematter:uraninite_oxidation`, Field-4 `rematter:clay_synthesis` (`192,000 FE`, gated above base crystal fuel yield), gem/crystal growth routes (`emerald_growth`, `lapis_growth`, `peridot_growth`, `fluorite_growth`, `prismarine_shard_growth`, `prismarine_crystal_growth`, `echo_synthesis`, `sky_stone_synthesis`), bio/organic synthesis (`starch`, `sucrose`, `beeswax`, `amber`, `pigment`, `protein`, `calcium_phosphate`, `seashell`), `lime_electrolysis`, and **7 new transmutation routes** (`astrion`, `beryllium`, `fluorine`, `magnesium`, `phosphorus`, `quantium`, `vitalium`), backed by 6 new `PrimalPricing` entries.
- **ReForging Process Parity:** Enabled all **62** standalone ReMatter chemical, transmutation, crystallization, and deep-refining routes in `integrations/reforging/datapack` alongside standalone ReMatter (including `rematter:quartz_growth`, `rematter:alumina_reduction`, and `rematter:clay_synthesis`), while keeping standard reactors isolated below Field 4.
- **Crystal Fuel Rebalance & Energy Reactor Location Power:** Raised audited loose Matrix Crystal burn yields to `32,000–640,000 FE`, guarded `rematter:clay` processes in `audit_crystal_fuel.py` and `CrystalFuelAuditTest` against underpriced loops, and documented the Energy Reactor's intentional location-bound End-void (`rematter:void_condensate`) and Overworld ocean (`rematter:lithium` + `rematter:hydrogen`) power chains.

### UI Polish, Recipe Viewer & Runtime Audit Hardening
- **Unified Device UI Alignment & Shortened Anchor Hints:** Standardized card, slot, tab, and Spatial Anchor chunk-map spacing across machine screens.
- **ChemistryViewer Decomposition Grouping:** Included `oreEligible` in `DecomposeGroupKey` so unified JEI/EMI entries never tag non-ores (e.g. plates or enriched dusts) as ore-enrichable.
- **Terminal Planner & Dispatcher Fixes:** `TerminalJobCoordinator` now checks `synthesisMatter` when dispatching `SYNTHESIS_ITEM` batches; `TerminalBatchPlanner` routes `TRANSMUTATION` processes exclusively to the **Transmutation Reactor** with Field Coil (`REQUIRES_FIELD`) and catalyst checks (`REQUIRES_CATALYST`, supporting both Particle Resonator and Primal Matrix Core), and plans/dispatches both liquid and gas **Deep-Core Extractor** sources with active stratum probe checks (`REQUIRES_PROBE_TARGET`, dimension, and `supportsSource`).
- **Reactor Buffer, Overflow & Runtime Allowlist Hardening:** Energy Reactor `MATTER` and `PRIMAL` ticks now verify remaining buffer room before debiting fuel or coolant (`waiting_buffer_room`, matching `CRYSTAL` mode); `ChemistryDocuments` bounds `ticks <= Integer.MAX_VALUE / 4` and energy/matter totals `<= Long.MAX_VALUE / 16` at reload; `OreProcessing` uses overflow-safe `scaleHalves`; `SynthesisOutputs.forbiddenName` blocks all `CrystalFuelData.ALLOWED` IDs including unprefixed `rematter:matrix_crystal`; and network handshakes track `CatalogSync.PROTOCOL` (`"13"`) and `TerminalBatchPlanPayload.PROTOCOL` (`"4"`).

## 0.51.0

Cross-mod interoperability, Synthesizer filtering, and ReForging material expansion release for **Minecraft 26.1.2**, **NeoForge 26.1.2.126**, and **Java 25**.

### Energy, Cables & Relays (External-Mod Interoperability)
- **Energized Matter Cable Border Glow (`POWERED`) with External FE Sources:** Matter Cables now keep their glowing outer border rails lit whenever fed by a live external FE buffer (such as Mekanism Universal Cables, Powah, Flux Points, or Oritech) — even when downstream machines are full or cables branch — and on any real committed FE transfer from stateless conduits, while empty `0 FE` probes (both aborted and committed) stay dark.
- **Matter Cable Relay Full External-Mod Compatibility:** `MatterCableRelayBlock` now exposes `Capabilities.Energy.BLOCK` on its two axial faces, auto-aligns to external FE blocks on placement, supports unowned `PUBLIC` relays, invalidates capabilities and chunk topology on external rotation as well as Matter Wrench rotation, treats relays as conduits on `AUTOMATIC` Energy Matrix ports, and enforces Redstone gates, Power/Matter channel separation, One-Way diode direction, and exact `FE/t` caps on external FE.
- **Bidirectional External FE Routing, Loop Safety & Security Hardening:** Matter Cables forward FE to external `Capabilities.Energy.BLOCK` sinks as well as ReMatter devices, with nested-transaction backflow detection (`Transaction.open`) for buffered external sources and a strict non-forwarding boundary for opaque zero-reporting pass-through proxies (e.g. Ender IO conduits) to prevent mixed-mod cable rings from voiding FE in Mekanism `EnergyNetwork`. Re-entrancy is scoped per active cable component (allowing separate ReMatter networks bridged externally), late-activated external FE ports are observed via `BlockCapabilityCache` and neighbor updates, incoming source authorization covers all ReMatter generators/matrices/reactors/cubes (including cable energize), edge-by-edge security prevents scan-order identity leakage, and `ChunkRevisions.trustEpoch()` invalidates cached cable components immediately on trust revocation.

### Cross-Mod Tags, Wrenches & Machine Recipes
- **Universal Wrench Passthrough:** `WrenchInteractions` now recognizes `#c:wrenches` alongside `#c:tools/wrench`, exposes `rematter:matter_wrench` in both tags, and passes Shift+Right-Click on non-ReMatter blocks cleanly through both `useOn` and `use` fallback so other mods' dismantle/rotate and off-hand interactions work untouched while Shift+Right-Click in air or on ReMatter blocks keeps cycling wrench mode.
- **Routing, P2P & Relocation/Dupe Protection Tags:** Added `#c:books` & `#minecraft:bookshelf_books` for the ReMatter Guide, `#pipe_connector:pipe_block` & `#pipe_connector:placeable_items` for all three Matter Cable tiers, `#ae2:p2p_attunements/fe_p2p_tunnel` & `#appmek:p2p_attunements/chemical_p2p_tunnel`, `#entangled:invalid_targets` for routing/anchor conduits, and `#rematter:relocation_not_supported` wired into `#c:relocation_not_supported`, `#c:relocation_not_permitted`, Mekanism Cardboard Box, Building Gadgets 2, Just Dire Things, Oritech Black Hole, Productive Bees, Thaumaturge Portable Hole, and Carry On blacklists.
- **Cross-Mod Dust Routes (`neoforge:mod_loaded` guarded):** Added bonus-free Ender IO SAG Mill (`rhevon`, `lumivex`, `amethyst`, `emerald`), Oritech Pulverizer (`amethyst`), and Occultism Crusher (`rhevon`, `lumivex`, `ignore_crushing_multiplier: true`) recipes.

### Material Catalogue & Synthesizer Picker UX
- **71 New ReForging `0.70.1` Material Profiles (+6 Families):** Added verified coverage for **Biomes O' Plenty** (25), **Regions Unexplored** (33), **Integrated Dynamics** (5), **Flux Networks** (`flux_dust`, 1), and **Nautec** (7), bringing the catalogue to **2,349 profiles**, **387 research families**, and **900 explicit synthesis outputs** (with strict conservation lower bounds for Menril sawmill/squeezer chains, Regions Unexplored Ash/Ashen Dirt, and Nautec Cast Iron/Aquarine Steel).
- **Synthesizer Recipe Picker Categories & Live `In stock only` Filter:** Added 6 responsive category tabs (**All**, **Metals**, **Crystals**, **Stone**, **Organic**, **Fluids**) that wrap cleanly in narrow windows without overlapping the detail panel, plus a server-authoritative **In stock only** filter (`synthesisStock` in `MachineExtraPayload`) immune to the 512-row stock list cap and search truncation, with clear syncing and partial-stock indicators.

## 0.50.1

Hotfix release for **Minecraft 26.1.2**, **NeoForge 26.1.2.126**, and **Java 25**, fixing world upgrades from `0.8.x` / `0.9.0` / `0.10.0`, unowned/command-placed Matter Cables, and a recipe-book advancement log error.

### Fixes
- **Lossless 14-Slot Machine Migration (`0.8.x` / `0.9.0` / `0.10.0` → `0.50.1`):** Fixed `MachineSchema.rejection(...)` (and empty-device salvage checks in `ToolSalvage`) rejecting `14`-slot saved machines after slots `14` (`Mass Compression`) and `15` (`Anchor Upgrade`) were added in `0.50.0`. Existing machines now migrate directly to 16 slots with all stored items, cells, and upgrades intact, immediately restoring normal operation, Matter networks, and external-mod FE injection over Matter Cables.
- **Unowned & Command-Placed Matter Cables (`PUBLIC` Compatibility):** Fixed unowned Matter Cables (from pre-`0.8.0` worlds, `/setblock`, `/fill`, WorldEdit, or schematics) collapsing into isolated cubes on chunk load or neighbor updates and refusing to route Matter or FE. Unowned `PUBLIC` cables now connect visually and functionally with each other, with `PUBLIC` devices/cables, and with external-mod FE sources while strictly preserving `PRIVATE` and `TRUSTED` isolation and unclaimed-machine claim behavior.
- **Recipe-Book Advancement Predicate (`wireless_booster.json`):** Fixed `shaped_discovery` emitting `"items": ["#rematter:full_ender_pearl_powders"]` instead of `"items": "#rematter:full_ender_pearl_powders"`, eliminating the datapack load `DataResult.Error` log entry, with a permanent regression test across all shipped advancements.
- **Documentation:** Documented **EMI - Port Forward (PF-EMI)** alongside JEI (including JEI++) and SEMI in `README.md` and `docs/integrations.md`.

## 0.50.0 — The Endgame, Power & Logistics Expansion

ReMatter `0.50.0` is the largest feature expansion in the mod's history, turning ReMatter from a compact workshop chemistry mod into a complete end-to-end industrial, power, and multi-dimensional logistics platform for **Minecraft 26.1.2**, **NeoForge 26.1.2.126**, and **Java 25**.

### Endgame Multiblocks, Power Generation & Deep Extraction
- **Energy Reactor (`rematter:energy_reactor_controller`):** High-output multiblock power generator (`5×5×5` to `9×9×9`) built with **Reactor Fuel Cores** and **Reactor Induction Coils**. Supports **Crystal**, **Matter** (Uranium, Lithium, Hydrogen, Methane, Ethene), and **Primal** fuel modes, optional **Water** and **Cryogenic Nitrogen** coolant overdrive (`+30%`), Flux ramp-up (`0–100%`), genuine operating light (`lightLevel = 12` on active controllers and Fuel Cores), dedicated `POWER_OUTPUT` and `REDSTONE` ports, automatic throttling when full, and lossless energy overhang preservation if the chamber is reshaped smaller.
- **Energy Matrix (`rematter:energy_matrix_controller`):** Silent 64-bit multiblock energy vault (`3×3×3` to `9×9×9`) supporting four freely mixable 3D tiers of **Energy Matrix Cells** and **Energy Matrix Providers** (`Basic`, `Reinforced`, `Resonant`, `Primal`), scaling up to tens of billions of FE and millions of `FE/t` with configurable `POWER` / `POWER_OUTPUT` ports and bidirectional Charge/Discharge item docks.
- **Transmutation Reactor (`rematter:transmutation_reactor_controller`):** Endgame multiblock (`5×5×5` to `9×9×9`) powered by **Particle Emitters**, **Field Coils**, and catalyst cores (**Particle Resonator** / **Primal Matrix Core**) unlocking 13 balanced industrial transmutation routes.
- **Primal Reactor (`rematter:primal_reactor_controller`):** Endgame multiblock (`5×5×5` to `9×9×9`) with **Primal Condenser Cores**, **Particle Emitters**, and optional **Mass Compression Upgrade**, delivering atomic Primal Condensation and Manifestation with Stability scaling and a new **4M Primal Cell** (`rematter:primal_cell_4m`).
- **Deep-Core Extractor (`rematter:deep_extractor`):** Bedrock- and deepslate-probing extraction machine with **Bore Core** and **Extraction Focus Upgrade**, drilling concentrated geological filtrates for industrial refining.
- **Primal Energy Cube (`rematter:primal_energy_cube`):** Tier 4 Energy Cube (`4.096G FE`) upgrading cleanly from the Resonant Energy Cube while preserving exact stored FE, side configuration, and docked items.

### Smart Multiblock Blueprints, Connected Glass, 3D Preview & Auto-Build
- **Interactive Blueprint Planner & 3D Wireframe Hologram:** Expanded industrial chamber sizing up to `9×9×9` with configurable dimensions, port count, interior module counts, live bill of materials, and a compact **Shell Style** selector (`Sides Glass`, `All Glass`, `Full Casing`) synchronizing the BOM, in-world 3D wireframe hologram, and Auto-Build simultaneously.
- **Seamless Connected Reactor Glass & Mixed Shells:** All five reactor and matrix glass tiers now render seamlessly with borderless connected textures when formed (`FORMED = true`). Floors and roofs freely mix Glass and Casing wherever no interior module or Matrix core anchors directly against them, with live `FORMED` updates on in-place edits.
- **Smart Layouts, Partial-Build Completion & Ground Lift:** Bottom-first symmetric port placement, concentric perimeter-ring module distribution for reactors, outward same-type column stacking for 3D Energy Matrix cores, automatic detection and completion proposals when placing a controller into a half-to-three-quarter built chamber, and automatic `+1` ground lift when Auto-Building directly from a solid floor.
- **Atomic Full-Structure Dismantle & Claim-Compatible Auto-Build:** Using the **Matter Wrench** in `Dismantle` mode on a formed industrial controller verifies ownership and NeoForge `BreakBlockEvent`, removes interior → shell → controller safely, saves the exact dismantled layout (including Energy Matrix Cell/Provider tiers, mixed glass, and port locations) onto the controller item, and returns stacked drops strictly for blocks actually removed. Auto-Build authorizes NeoForge `BlockEvent.EntityPlaceEvent` on every target block with full transactional rollback on claim veto.

### Network Logistics, Native Chunkloading & Wireless Overhaul
- **Matter Cable Relay (`rematter:matter_cable_relay`):** Inline auto-aligning cable valve with Redstone gating (`Always Open`, `High`, `Low`), channel separation (`Power + Matter`, `Power Only`, `Matter Only`), animated **One-Way Diode** mode (`Green In → Red Out`), aggregate-state & 8-slot substance whitelist/blacklist filters, and shared per-tick `FE/t` and `Matter/t` throughput caps across all controllers using the relay.
- **Dimensional Entangled Link (`rematter:dimensional_entangled_link`):** Cross-dimension, unlimited-distance Resonant Matter + FE link with zero BlockEntity ticks, configurable port faces, custom naming, and optional Anchor Upgrade support.
- **Native Chunkloading (`Spatial Anchor` & `Anchor Upgrade`):** Built on NeoForge's `TicketController` with per-player quotas and optional online-only mode (`rematter-chunkloading.toml`), an interactive clickable **5×5 chunk coverage map** (plus `1×1`, `3×3`, and `5×5` presets), FE upkeep, Redstone gating, and automatic login reactivation. Install **Anchor Upgrades** directly into machines, multiblocks, Dimensional Entangled Links, or powered Wireless Access Points.
- **Wireless Access Point Rebalance & Dimensional Card (`rematter:dimensional_card`):** Unified Range Upgrade slot accepting either up to `16× Wireless Boosters` (`104 FE/t` max) or `1× Dimensional Card` (`256 FE/t`, unlimited cross-dimension reach), power- and Redstone-gated Anchor Upgrade (`+16 FE/t`), and lossless Schema 1 → 2 migration for both `0.10.0` and multi-slot development worlds.
- **Global & Per-Machine Network Reserves:** Configure global minimum stock floors (including Primal Matter) directly from the **Matter Terminal** (owner/operator managed, synced read-only to guests) alongside per-machine stock reserves and Energy Reactor fuel/coolant filters.
- **Custom Device Names, Per-Side Cable Disconnect & Energized Cable Glow:** Rename any device in-UI or via Anvil (searchable in **Matter Terminal → Devices** with dimension tags), toggle individual Matter Cable faces with the Matter Wrench to run adjacent cables side-by-side without merging, and see live energized PCB trace glow whenever cables carry power.

### Catalogue, Audio, Integrations, Migration & Hardening
- **Expanded Material Catalogue & Conservation Audits:** Expanded to **2,278 reviewed item profiles**, **95 substances**, **14 fluid profiles**, **846 explicit synthesis outputs**, **14 fluid outputs**, and **14 gas outputs**, plus closed conservative decomposition floors on `rematter:anchor_upgrade` and `rematter:dimensional_card` and balanced `minecraft:cobweb` (`1,250` protein with `unavailable_with_mods: ["mekanism"]` on synthesis) to prevent both Botania `5 string → cobweb` and Mekanism `cobweb → 9 string` protein loops.
- **Sound Set `workshop-v14`:** Added dedicated deep endgame machine audio roles (click-free Smooth Rotary Bore for the Deep-Core Extractor, Energy Reactor, Transmutation Reactor, and Primal Reactor; Energy Matrix remains silent by design).
- **Automatic Controller Registry Aliases:** NeoForge block and item aliases migrate `rematter:industrial_decomposer_controller` → `rematter:decomposer_reactor_controller` and `rematter:industrial_synthesizer_controller` → `rematter:synthesizer_reactor_controller` transparently in existing worlds.
- **Reference Pack (`integrations/reforging/`):** Explicitly documents and disables the 19 new `0.50.0` industrial, transmutation, and refining processes in the optional ReForging datapack pending its pack-specific integration audit; standalone ReMatter enables all of them by default.
- **Multiplayer Security & Reliability Hardening:** Unified `MachineProtection` break and explosion safeguards across all 10 owned device types (including `Wireless Access Point`, `Matter Level Emitter`, `Matter Cable Relay`, `Spatial Anchor`, and `Dimensional Entangled Link`), replaced recursive relay-zone search with exact linear `O(V + E)` reachability, enforced fail-closed Redstone gate evaluation on relay chunk loads, and expanded Jade overlays across every new device.

## 0.10.0

### Multiplayer Security & Security Card
- **Mekanism-Style Security Modes (`Public` / `Trusted` / `Private`):** Every ReMatter machine, Energy Cube, Cell Transfer Station, Wireless Access Point, Matter Level Emitter, Entangled Link, and Matter Cable now supports per-device security modes:
  - **`Public`** *(default)*: Anyone can operate, configure, connect coop cables/networks, and wrench/break devices, while only the owner (or a server operator) can change security modes.
  - **`Trusted`**: Accessible to the owner, live **FTB Teams** teammates, and players added via `/rematter trust` — with shared coop Matter/FE networks and Entangled Links across trusted players.
  - **`Private`**: Strictly isolated to the owner (and server operators); foreign cables, networks, FE routing, Entangled Links, Wrench diagnostics, and Jade details are blocked.
- **Dedicated Security Card (`rematter:security_card`):** Craft a dedicated Security Card (matching the Configuration Card chassis with an isometric padlock icon and live emerald/amber/rose LED status for `Public`/`Trusted`/`Private`):
  - **Right-Click air** (or **Sneak + Right-Click air**) to cycle the card's target security mode.
  - **Right-Click** any owned device or formed Machine Port to stamp that device's mode.
  - **Sneak + Right-Click** any device, Machine Port, or Matter Cable to apply the mode across your entire connected loaded network (including Matter Cables and paired Entangled Links), automatically skipping other players' devices.
  - The **Configuration Card** remains dedicated purely to technical setups (ports, Redstone, targets, filters, Entangled Link pairing) and never overwrites security modes.
- **Player Commands (no operator permission required):**
  - `/rematter trust add|remove|list|clear` manages your persistent Overworld-saved trusted player list for `Trusted` mode (complementing optional FTB Teams).
  - `/rematter security default [public|trusted|private]` sets your personal default security mode for newly placed ReMatter devices and cables (global default remains `Public`).
- **In-Device Security Controls:** Added cycling `Security` controls (left-click forward, right-click or Shift+left-click backward, locked for non-owners) directly in **Settings → Access** and on Energy Cubes, Cell Transfer Stations, Wireless Access Points, and Matter Level Emitters.

### Unified Synthesis & Expanded Material Catalogue
- **Cross-Mod Synthesis & Viewer Unification:** Cross-mod duplicate synthesis outputs now declare explicit `synthesis_group` keys (69 groups, e.g. `dust:copper`, `ingot:steel`, `dust:salt`). With `synthesis.unifyOutputs = true` (default in `rematter-common.toml`), the server collapses each group to a single canonical output following `synthesis.modPriority` across the Material Synthesizer, Industrial Synthesizer, Network Interface (AE2/RS), and JEI/EMI recipe viewers — while the **Decomposer** and **Analyzer** continue accepting every mod variant seamlessly.
- **Massive Material Catalogue Expansion:** Expanded the reviewed exact-ID catalogue from 1,043 to **1,989 item profiles across 41 namespaces** with **747 explicit item synthesis outputs**, **14 fluids**, **14 gas outputs**, **90 substances**, and **326 research families**:
  - Expanded vanilla natural blocks, woods, stones, dyes, crops, and food/salt chemistry (`bakeries:salt`, `croptopia:salt`, `croptopia:salt_ore`, `refurbished_furniture:sea_salt`, `alltheores:salt_dust`, `mekanism:salt`, `nautec:salt` unified under `dust:salt` with standalone fallback).
  - Added **Atmospheric Nitrogen** collection in the Atmospheric Collector / Industrial Reactor.
  - Added conservative recovery-only decomposition profiles for all **97 non-Primal ReMatter items and empty devices** (including empty machines, Energy Cubes, Cell Transfer Stations, emptied unpartitioned Matter Cells, Matter Wrench, Configuration Card, and Security Card — strictly rejecting filled, powered, partitioned, linked, or unreadable items).
  - Broadened optional exact-ID mod coverage across major tech, storage, and worldgen mods while keeping manufactured components, tools, armor, weapons, and machines strictly outside synthesis.

### Recipe Viewers (JEI / JEI++ & EMI / SEMI) & UI Polish
- **Full JEI / JEI++ Parity:** Implemented native JEI `SubstanceDetails.Viewer` opening (`R`/`U` recipe & usage lookup with live JEI key bindings), generic `AbstractContainerScreen` hover support for `SubstanceHoverProvider` screens and Pressurized Canisters, `IScreenHandler` bounds & hover support for `ProcessSelectionScreen`, `PrimalTargetScreen`, and `SubstanceDetailsScreen`, phase-distinct `MatterIngredient` identifiers (`<ns>:<path>/<phase>`), and complete GUI exclusion areas across all ReMatter device screens in both JEI and EMI.
- **UI Fixes:** Tinted all Cancel buttons across machine, terminal, process selection, and Primal target screens with the active device accent colour, and fixed text/button clearance on the Decomposer, Synthesizer, and Preparator **Settings → Access** panel.

## 0.9.0

### Breaking & Migration Notes
- **Matter Cell Tier Rename & 64× Storage Rebalance:** Ordinary Matter Cells now scale to match Applied Energistics 2 (`1k`/`4k`/`16k`/`64k`) and Refined Storage (`4k`/`16k`/`64k`/`256k`) storage ratios while preserving exact `1,000 u = 1 ingot / 1 bucket` chemistry conservation:
  - `rematter:matter_cell_64k` (`64,000 u`) → **`rematter:matter_cell_4m`** (`4,000,000 u` = 4,000 ingots/buckets)
  - `rematter:matter_cell_256k` (`256,000 u`) → **`rematter:matter_cell_16m`** (`16,000,000 u` = 16,000 ingots/buckets)
  - `rematter:matter_cell_1m` (`1,000,000 u`) → **`rematter:matter_cell_64m`** (`64,000,000 u` = 64,000 ingots/buckets)
  - New Tier 4 endgame cell: **`rematter:matter_cell_256m`** (`256,000,000 u` = 256,000 ingots/buckets; a full 6-bay Matter Drive holds `1,536,000,000 u`)
  - **Automatic world migration:** NeoForge item registry aliases automatically migrate existing `matter_cell_64k`, `matter_cell_256k` and `matter_cell_1m` cells to `matter_cell_4m`, `matter_cell_16m` and `matter_cell_64m` without losing any stored substances or partitions. Previously crafted `rematter:matter_cell_4m` cells remain valid at `4,000,000 u` as the new Tier 1 cell (all stored contents remain intact; craft `matter_cell_256m` for the new Tier 4 tier). Pack authors and datapacks referencing old Matter Cell IDs (quests, tags, scripts) should update to `matter_cell_4m`, `matter_cell_16m`, `matter_cell_64m` and `matter_cell_256m`.

### Gameplay & Balance
- **Shared Energy Core & Tiered Energy Cube Upgrades:** Add `rematter:energy_core` as the shared building block across the Portable Energy Cell, Wireless Matter Terminal and all three Energy Cubes. Higher Energy Cube tiers now upgrade the previous tier (`energy_cube` → `reinforced_energy_cube` → `resonant_energy_cube`) via `rematter:energy_upgrade_shaped`, transferring exact stored FE, configured side modes and Charge/Discharge bay items safely (with JEI & EMI support).
- **Dedicated Machine Upgrades Tab:** Move Speed, Efficiency, Pressure Module and Parallel upgrade slots into a dedicated Mekanism-style **Upgrades** tab on the machine screen rail with live effect readouts, automatic migration of previously installed upgrades, and full player inventory access (`Shift+Click` and `Sneak+Right-Click` installation preserved).
- **Recipe Rebalancing:**
  - Fix the Matter Cell cost progression across all four tiers (`16M` uses Rhevon instead of Ender Conductors; `64M` uses 2 Clusters and drops Netherite; `256M` scales strictly above `64M`).
  - Make **Speed** and **Efficiency Upgrades** accessible in Tier 1 metallurgy (Structural Bars, Rhevon, Control Circuit and Rhedon/Virelite Ceramic — no Diamonds or Lumivex).
  - Remove Ender Conductors from the basic wired **Matter Terminal** and Diamond Lattice from the **Analyzer**.
  - Upgrade **Reinforced** and **Resonant Matter Cables** to Mekanism-style 8-cable rings (`8×` cables around `1× Ender Conductor` / `1× Diamond Lattice` → `8` cables, removing Netherite from bulk cabling).
  - Lower **Configuration Card** to Control Circuit + Structural Bars and **Atmospheric Collector** to `1× Mint Matrix Crystal`.
- **AE2 Byte Scaling Fix:** Set `MatterKey.TYPE.getAmountPerByte()` to `8,000` (matching AE2 fluids) so `1,000 u` consumes the same byte budget as 1 item or 1 bucket of fluid in AE2 storage/crafting.
- Format Matter Cell tooltip totals with thousands separators for readability.

### Visuals & Animations
- **PCB-Trace Matter Cables & Calm Signal Pulse:** Redesign all three Matter Cable tiers around dark graphite 4 × 4 shafts carrying dual routed PCB traces with bends and over/under bridge crossovers, seamless glowing 90° corner pads and matching PCB junction hubs (`{tier}_glow.png`). A calm 32-frame GPU-interpolated signal sweep (`single_pulse`) glides smoothly along the traces with a generous resting pause so dense cable halls stay legible and calm without flickering.
- **Zero-Particle 3D Matter Transfer Wave:** Replace floating transfer particle dots with a single batched additive 3D light sleeve (`RenderTypes.lightning`) hugging the cable shaft and hubs during active **Matter** transfers (continuous FE supply stays quiet on the PCB traces, eliminating server FE path-lookup and network pulse traffic; respects Minecraft's `ParticleStatus`).
- **Icon Redesigns:** Refresh illustrated icons for Structural Bars (forged square bar bundle), Netherite Sheath, Ender Conductor, unified cartridge-chassis Upgrades & Modules, microchip-style Control & Optical Circuits, upright Portable Energy Cell and the new Energy Core.

## 0.8.1

- Add the early-game **Spectrometer Lens** (`rematter:spectrometer_lens`, crafted with an Ice Matrix Crystal, Glass Pane, Structural Bars and Control Circuit) as the optical precursor to the endgame **Discovery Lens**, which now upgrades directly from a Spectrometer Lens in the Industrial Preparation Reactor.
- Equip either the **Spectrometer Lens** or **Discovery Lens** in **Curios** (`head`, `charm`, or `curio` slots, including right-click in air to equip) and toggle the live spectrometer HUD and Shift tooltips on or off via **Controls → ReMatter → Toggle Spectrometer Lens** (unbound by default).
- Reveal full chemical compositions, exact quantities, and harvestable ambient gases through both lenses even before researching a material, rendered with ReMatter's 16×16 **substance badges** in both Shift item tooltips and the in-world Field Spectrometer HUD (deduplicating overlapping atmospheric sources). Material synthesis remains strictly research-gated and clearly displays its unlock status.
- Update the optional **ReForging** integration pack to restore standard amorphous-silica (sand) electrolysis for elemental silicon now that Replication and Equivox are removed from ReForging, while preserving full standalone and optional third-party modpack compatibility (including Replication tags and the Equivox merge helper).

## 0.8.0

- Add two endgame multiblocks: **Industrial Decomposer** (Copper accent) and **Industrial Synthesizer** (Leaf accent). Both share the modular `3×3×5` to `7×7×7` chamber shell, Field Stabilizers, Reaction Foci and separate Machine Ports with the Chemical Reactor, run at **2× base speed** and accept up to **4× Speed**, **4× Efficiency** and **3× Parallel** upgrades (up to 4 parallel lanes / 80× throughput). The formed Industrial Synthesizer includes **Tier 2 crystallization pressure built in** without requiring a Pressure Module.
- Rebalance processing speed and energy: compact processors now scale up to **10× speed** (`1× / 2× / 4× / 7× / 10×`) across 0–4 Speed Upgrades, Crystal Generators output **128 FE/t** and **512 FE/t**, and alloy/component preparation costs and durations are tuned to match contemporary tech lines.
- Give the compact **Material Synthesizer** a dedicated **Pressure Module** slot beside its upgrade slot so diamond crystallization can still use Speed or Efficiency Upgrades.
- Add optional **Auto-eject** under **Settings → Access** (off by default, copied by the Configuration Card) to push finished item outputs into adjacent storage on enabled output faces.
- Add optional **Curios 15.0.0** support and a **Wireless Matter Terminal hotkey** (**Controls → ReMatter → Open Wireless Matter Terminal**, unbound by default). Both the Wireless Matter Terminal (`charm`/`curio`) and Portable Energy Cell (`belt`/`curio`) can be worn in Curios slots (with standalone player `charm`/`belt` slot registration), and the Portable Energy Cell recharges compatible FE gear across both inventory and Curios slots.
- Enhance **JEI / SEMI (EMI)** and **Jade** integrations: recipe viewers now display effective `FE/t` rates, durations in seconds alongside ticks and both new industrial workstations. Server-authorized Jade overlays show live `FE/t` draw on active machines and now cover **Energy Cubes**, **Wireless Access Points**, **Matter Level Emitters**, **Entangled Links** and **Cell Transfer Stations**.
- Expand the curated material catalogue to **1,043 item profiles** (455 explicit synthesis outputs), **14 fluids**, **14 gas outputs** and **83 substances**, including vanilla wood/cellulose, honeycomb, sugar cane/paper, cactus, Mekanism **brine** and **sodium** (fluid and chemical), and reviewed materials across AdvancedAE, Powah, Just Dire Things, Productive Bees and FTBIC.
- Add 19 optional mod-loaded cross-mod compatibility recipes for **Ender IO** (Alloy Smelter), **FTB Industrial Contraptions** (Macerator), **Energized Power** (Crusher) and **Mekanism** (Crusher).

## 0.7.2

- Fix a rendering crash with Iris shaders when viewing installed Matter Cells or moving machine parts.

## 0.7.1

- Clarify the setup, machine upgrade and Primal Crystal instructions in the guide and tooltips.

## 0.7.0

- Power your first machines with a hand-built Crystal Generator. Its two copper blocks, Ember Matrix Crystal, frame, bars and circuit are obtainable before the first powered batch.
- Scroll through all eight active Terminal orders and cancel an individual order. Automatic work is attributed to its own order, so cancelling preserves other orders and manual batches.
- Select a locked material to see a suitable research sample. Pin a lab goal to check the next step, shortages and surplus at the Matter Drive or Chemical Processor. Atmospheric plans take dimension and sky access into account and can choose an alternative source.
- Store up to 4M units in an ordinary Cell. Use a filtered Void Matter Cell for overflow and see the amounts stored and discarded when depositing a Pressurized Canister.
- Add distinct sounds for machines, tools and transfers. Timed motion cues follow the Decomposer jaws, Preparator stroke, Analyzer sweep and reactor motion. The four-step machine volume setting also applies to the new sounds.
- Unify device connection rules across cables, hoppers, capabilities and side settings. Fronts and open workbench tops stay closed; sealed tops start Disabled. Disabled faces show plain casing, with connection plates baked into the world model. Name the side controls and support backward cycling.
- Replace the Primal Converter's cycling target control with a searchable list showing symbols, prices and research requirements. Show its receiving Drive and Cell bay, and require room for a complete output batch before taking payment.
- Smooth work motion independently of recipe update packets. Add mechanism-specific bench motion, continuous industrial fields and module pulses, eased waiting states and charging/discharging Cube flow.
- Redraw the Matrix Cluster as four clear Matrix Crystals grown from one root, matching the illustrated component icons.
- Respect Energy Cube sides in vanilla hopper transfers, reject stale generator power handles after side changes, and close AE2 node queries and sided Refined Storage providers on unavailable faces.
- Save research payments on Windows through supported file handles, and keep energy rollback safe while a transaction is closing. Preserve paid progress, Cell receipts and hidden Discovery outcomes across recovery.
- Keep Energy Cubes and Cell Transfer Stations usable after chunk and world reloads. Separate Minecraft's chunk metadata from device data while retaining protection for genuinely unknown payloads.
- Add a Cell Transfer Station with three source and three target slots, searchable substance selection and a separate Primal option. Move only what fits while preserving exact quantities, phases, unknown substances and Cell identities.
- Add persistent ordinary Cell partitions, configurable by substance and phase or copied from current contents. Drives, processors, converter credits and transfers respect insertion filters; previously stored contents remain extractable.
- Give Energy Cubes four identical horizontal sockets and charge displays, with tier accents matching Basic, Reinforced and Resonant cables.

- Add Energy Cubes with 4M/32M/256M FE buffers, configurable input/output sides and 1/2/4 item-charging slots. Every output and charging slot shares the tier transfer budget. Carried cubes preserve their energy and inventory.
- Use compact icon controls with complete hover descriptions; display full text and substance formulas without shortened labels.

- Add server-authoritative material research through decomposition, retained-sample analysis, industrial Assay and paid Derive. Knowledge complements the explicit synthesis allowlist; imports grant no knowledge.
- Add optional endgame Discovery with tiered hidden candidates, saved payment steps, pause/resume and claimable Primal refunds. JEI and EMI display research status without hiding recipes.
- Add dimension-specific Primal Ores in new terrain, separate 16k/64k/256k/1M Primal Cells, Primal Crystal, Discovery Lens and a finite one-way Primal Converter with curated known-element targets.
- Add same-owner Entangled Links within 32 loaded blocks in one dimension, using Basic bandwidth without chunk loading.
- Add Crystal Generators at 64 and 256 FE/t with saved unspent energy. Both use the same nine fuels, yielding 768–2,816 FE per crystal depending on its colour. ReForging enables all nine.
- Give cables real matter and FE budgets. Separate industrial Field, Precision and working capacity from Speed, Efficiency and Parallel Upgrades; add balanced Field 4/8 procedures and explicit multi-output reclaim.
- Add a native crafting upgrade from an empty Hand Preparator, rejecting filled, modified or unreadable machine contents.
- Rebuild machine controls around Machine, Settings and Research tabs, embedded Terminal device access, scrollable stock, finite orders and Loop controls. Keep Preview separate from finished output.
- Match industrial module crystals and their mount tabs to their recipes: Amber for preparation, Violet for reaction. Give Cell items the mounted cartridge faceplate, a recipe-crystal window and a live status light, with a separate animated Primal rail on Primal Cells.
- Refresh the graphite machine family, twin-column Chemical Reactor, recessed connections, functional bench mechanisms and resource-pack GUI skins. Remove the five retired specialist devices and route their supported chemistry through reactors and the Synthesizer.
- Expand both guides and add advancement milestones for completed actions. The separate ReForging 0.11.1 integration includes an optional quest for actually synthesizing 1,000 mB of lava.

Start a fresh world when coming from an older development schema. Cells preserve unknown stored substances, and Primal Ores generate in new terrain.

## 0.6.4

- Close the Drive's front around its six insertion slots and add vent, fastener and badge details.
- Add live Cell status lights: blue for empty, green for stored matter, amber for full quantity or type capacity, and red for unreadable contents. Lights also follow Cells held in the hand or viewed in inventory.

## 0.6.3

- Fit Matter Cable sockets into permanent machine frames, with smaller recessed connections on the sides, back and underside.
- Resize the Matter Drive to a full-block rack so adjacent Drives sit flush. Enlarge all six bays and fit the mounted cells to them.

## 0.6.2

- Keep the separate result preview labelled **Preview**, with its explanatory hover tooltip.

## 0.6.1

- Consolidate chemical processing and air collection into the Chemical and Industrial Reactors. Make approved crystals in the Material Synthesizer.
- Repair owner-bound cable connections and reject invalid ingredients before slot prediction.
- Separate expected results from finished output, fix overlapping production labels and redraw the Parallel Upgrade and Pressure Module icons.

## 0.6.0

- Add Separator, Thermal Processor, Crystallizer and Air Separator with dedicated recipes, models and process routing.
- Require a Pressure Module for every permitted diamond form.
- Add hard stock targets, coordinated batch reservations and up to four parallel industrial batches. Disabling a target stops its automatic production.
- Add explicit venting of newly produced gas outputs, with confirmation and retained stored gas.
- Cap combined energy savings at 25% and use the same pricing for work and previews.
- Add owner-bound cables, optional FTB Teams operation and advancement-based recipe requirements with an offline progress mirror.
- Add construction error outlines, clearer stock counts and refreshed recipe names after language reloads.
- Standardize fictional substance names and document quantity exceptions.
- Add nine optional ReForging journal lessons and expand both guide formats; the basic book now fits its text on 49 pages.
- Align the reference integration with ReForging 0.9.0 and NeoForge 26.1.2.126.

This is a development test build. Additional unreviewed material families remain safely unsupported; their follow-up reviews are linked in the material coverage documentation.
