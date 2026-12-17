# ReMatter

**ReMatter is an industrial chemistry mod for Minecraft, developed for [LatroX's Xtreme – Tech ReForging](https://www.curseforge.com/minecraft/modpacks/latroxs-xtreme-tech-reforging).** It also runs on its own, with its own power, storage and in-game guide. Break down familiar materials, keep the substances you recover and use them in another recipe. Silica recovered from sand can become glass for your base. Minerals recovered from cobblestone can supply a tank of lava.

![Active Energy Reactor feeding a 64-bit Energy Matrix through a Resonant Matter Cable and One-Way Relay beneath the twilight observatory arch](artwork/listing/screenshots/energy-reactor-and-matrix.jpg)

## Your first glass

<img align="right" width="144" src="artwork/listing/chemical-processor.png" alt="Chemical Processor with two violet reaction columns">

1. **Start by hand.** Crank sand in the Hand Preparator to get Silith, then use a clay ball to get Argil. Mix one of each into four Matrix Blend and form your first Matrix Crystals. Place Silith above a book in the crafting grid to make the **ReMatter Guide**.
2. **Power a small line.** Craft a Crystal Generator with an Ember Matrix Crystal and two blocks of copper. Fuel it with spare crystals, or connect another FE source. Place a Matter Drive between a powered Decomposer and a powered Material Synthesizer and install a 4M Matter Cell in the Drive. Touching machines can share its stock.
3. **Decompose one sand block.** With the default recipes, the Decomposer spends 8,000 FE, stores **1,000 units of solid silica** and teaches you the Sand & Glass family. Open the Drive to see the silica. Leave the cell installed for the next step.
4. **Make one glass block.** On the Material Synthesizer, choose **Glass**, confirm with **Use recipe**, then press **Make 1**. It draws the same 1,000 units from the Drive and spends 16,000 FE to produce one glass block.

For a rare sample you want to keep, use the **Analyzer**. It spends energy to identify the material family and returns the sample. Research unlocks eligible raw materials, including metals, glass and natural blocks. Turn those materials into wires, gears, tools and machines through their usual crafting or processing recipes.

## Storage and production orders

Each Matter Drive holds up to six removable cells. A cell records quantities by substance and phase, so liquid water and water vapor have separate balances. Add **Matter Cables** to reach more machines and carry power from a generator or **Energy Cube**. A **Pressurized Canister** lets you carry a single liquid or gas between installations.

![The Matter Terminal lists the formulas and quantities available across six connected cells](artwork/listing/screenshots/matter-terminal-stock.jpg)

At the **Matter Terminal**, search the stock by name or filter it by phase, consolidate fragmented cells across all connected Drives in one click, or open the interactive **Matter Atlas** (Periodic Table, Exotic Elements, Compounds, Mixtures, and clickable reaction graphs). Open **Request Batch** (with starable **Batch Presets**) or **Standing Stock Rules** to keep core substances stocked automatically, or use the **Synthesis Route Finder** (also reachable from the Synthesizer, Analyzer, Substance Details, Matter Atlas, or an optional hotkey) to compare non-circular feedstocks, feed clean inventory materials into connected Decomposers, and queue the job. Pin the goal to track the next step, missing inputs, energy cost and leftover products. The Terminal's **Monitor** tab shows live substance rates, grid power generation vs. draw, Energy Matrix charge, rules, and **Stalled** machines with click-to-highlight 3D world beacons.

![The Synthesis Route Finder planning Slimeball from inventory White Wool while excluding circular Slimeball and Slime Block feedstocks](artwork/listing/screenshots/synthesis-route-finder.jpg)

## What to build next

- **Make gas from water.** Use a water bucket on the Decomposer to store 1,000 units of liquid water. One **Water electrolysis** batch in a Chemical Processor converts that stock into 1,000 units of hydrogen and 500 of oxygen. Both gases return to the network.
- **Supply lava from cobblestone.** Decompose the stone, then run **Mineral blending** and **Mineral melting** in a Chemical Processor. Select **Lava** in the Material Synthesizer to deliver 1,000 mB to its tank, ready for a bucket or fluid pipe.
- **Enrich and leach ores.** Install an **Enrichment Upgrade** in a Decomposer or Industrial Decomposer for `1.5×`/`2.5×` chemistry-free mechanical ore yields (covering metal ores, mineral/gem ores, and Ancient Debris), or enable `O₂`, `HCl`, `H₂SO₄`, and **Aqua Regia** (`HCl + HNO₃`) chemical leaching in an **Industrial Decomposer** (Off by default) to scale up to `3.5×–6×` matter plus elemental and silica byproducts.
- **Run catalytic chemistry and share research.** Insert reusable **Platinum** or **Nickel Catalysts** in a Chemical Processor or Chemical Reactor for Ostwald Nitric Acid (`NH₃ → NO → HNO₃`), Catalytic Contact Sulfuric Acid, Ethanol dehydration, and hydrocarbon cracking, or liquefy `N₂` and `O₂` cryogenically. Archive and share researched material families with teammates using a pure-information **Research Data Disk**.
- **Build industrial chambers.** Scale up with the **Industrial Preparator**, **Chemical Reactor**, **Industrial Decomposer**, **Industrial Synthesizer**, **Transmutation Reactor**, **Primal Reactor**, **Energy Reactor**, and **Energy Matrix**. Fit `3×3×4` to `9×9×9` chambers with modular interior hardware, mixed glass/casing shells, interactive 3D blueprint previews, partial-build completion, and one-click Auto-Build. Parallel Upgrades let processing chambers run up to four concurrent batches at once; a formed Industrial Synthesizer provides Tier 2 crystallization pressure built in.
- **Collect atmospheric gases and extract deep cores.** Leave the intake of a powered Atmospheric Collector open to the Overworld sky and select **Air Separation** to collect 200 units of oxygen per batch, or place a **Deep-Core Extractor** over bedrock to drill concentrated mineral filtrates for industrial refining.
- **Explore Primal research and logistics.** Mine Primal Ore and load its shards into a dedicated Primal Cell. At the Analyzer, spend that reserve to derive an eligible material from known substances, or build **Matter Cable Relays** (Redstone gating, channel isolation, one-way diodes, substance filters, and rate limits), **Dimensional Entangled Links**, **Spatial Anchors**, and **Global Network Reserves** to orchestrate multi-dimensional facilities.

![Field Coils glowing behind seamless Connected Reactor Glass inside an active Chemical Reactor](artwork/listing/screenshots/chemical-reactor-detail.jpg)

## Endgame power, extraction & multi-dimensional logistics

- **Send FE across dimensions.** Mount a **Quantum Energy Connector** on your generator, create a network and choose **Input**. Join it from the **Output** connector on your machine. Keep both ends loaded. You can own up to 32 networks and use shared networks. Any accessible **Quantum Energy Controller** lets you view permitted networks, check **Statistics** and manage your own connectors in **Devices**. Each controller remembers the last network you viewed there. Charging starts off. Open **Wireless Charging** to see the selected network. Choose **Use for charging** to switch the power source for your gear.
- **Keep a connection running.** Open **Chunk Anchor** on each connector you own and insert an **Anchor Upgrade**. This keeps the connector and its attached block loaded, including both chunks at a boundary. A controller can use the same upgrade for charging. Overlapping chunks count once toward your server quota. Remove the upgrade to stop loading those chunks.
- **Watch a network.** Set a **Matter Monitor** to **Quantum Energy** and use the arrows to choose a network. Its color, FE buffer and power balance appear without a cable. Outgoing power includes equipment charging. A public display can show only public networks. For a private network, set the monitor to **Private** first.
- **Generate and store massive FE.** Ramp up an **Energy Reactor** (`5×5×5` to `9×9×9`, `lightLevel = 12`, Crystal/Matter/Primal fuel modes, Water & Cryogenic Nitrogen coolant overdrive) and pipe its output into a silent 64-bit **Energy Matrix** packed with freely mixable 3D tiers of Cells and Providers.
- **Transmute, condense Primal Matter, and drill deep cores.** Build `5×5×5` to `9×9×9` **Transmutation** and **Primal Reactors** alongside bedrock-probing **Deep-Core Extractors**, guided by an interactive **3D Blueprint Hologram**, partial-build completion, mixed Connected Glass/Casing shells, and claim-compatible Auto-Build.
- **Orchestrate factory networks.** Drop inline **Matter Cable Relays** (Redstone gating, channel isolation, animated One-Way Diodes, substance filters, and shared `FE/t` / `Matter/t` caps), route liquids and gases separately through clear-glass **Fluid Pipes**, pressurized **Gas Pipes**, and inline **Pipe Valves**, mount silent **Matter Monitors** on walls for live in-world telemetry, place visible tiered **Pressurized Tanks** (`64 B` to `4,096 B`) with optional Void Excess to store vanilla/modded fluids, ReMatter liquid/gas substances, or non-radioactive Mekanism chemicals strictly separated without silent conversion (and bridge ReMatter substances with Matter Networks), configure **Matter Level Emitters** with Substance/Energy/Primal/Stalled/Fluid/Gas sensor modes and Schmitt-trigger hysteresis, bridge dimensions with **Dimensional Entangled Links**, load chunks natively with **Spatial Anchors** (clickable `5×5` chunk map) and **Anchor Upgrades**, and protect key stocks with **Global Network Reserves**.

![Active Transmutation Reactor, Deep-Core Extractor and Primal Reactor linked by energized Resonant Matter Cables](artwork/listing/screenshots/endgame-reactors.jpg)

![Matter Cable Relays, Dimensional Entangled Link, Spatial Anchor, Wireless Access Point and energized vs unpowered split PCB Matter Cables](artwork/listing/screenshots/network-logistics-hub.jpg)

![In-world 3D Blueprint Hologram guiding completion of a 5x5x5 Energy Reactor](artwork/listing/screenshots/blueprint-hologram-preview.jpg)

New machines allow **Pipes & hoppers** by default. Connect ReMatter pipes to a compatible face or an outward-facing **Machine Port** on a formed multiblock. Use **Settings → Sides** to configure a face and **Settings → Access** to block transfers. Existing machines keep their saved settings.

## Optional integrations

| What you want to do | Mods and setup |
| --- | --- |
| Order chemistry from your storage grid | Connect a ReMatter **Network Interface** to [Applied Energistics 2](https://www.curseforge.com/minecraft/mc-mods/applied-energistics-2) or [Refined Storage](https://www.curseforge.com/minecraft/mc-mods/refined-storage). New interfaces start enabled. Select the storage system under **Settings → Access → Bridge**. New compatible machines accept **AE2/RS orders** by default when idle. |
| Look up a recipe | [Just Enough Items](https://www.curseforge.com/minecraft/mc-mods/jei) (including JEI++), [SEMI (Seasonal EMI)](https://www.curseforge.com/minecraft/mc-mods/semi-seasonal-emi), and [EMI - Port Forward (PF-EMI)](https://www.curseforge.com/minecraft/mc-mods/pf-emi) show exact batch inputs, yields, base energy with `FE/t` rates, durations in seconds and ticks, unified cross-mod outputs, and live substance hover/recipe lookups across all ReMatter screens. |
| Read machines and layouts in-game | [Jade](https://www.curseforge.com/minecraft/mc-mods/jade) shows live `FE/t` draw, machine status, Energy Cubes, Wireless Access Points, Level Emitters, Matter Cable Relays, Spatial Anchors, Entangled & Dimensional Links, and Cell Transfer Stations. [GuideME](https://www.curseforge.com/minecraft/mc-mods/guideme) adds interactive 3D layouts to the ReMatter Guide. |
| Wear portable gear & use hotkeys | With [Curios](https://www.curseforge.com/minecraft/mc-mods/curios), equip the **Wireless Matter Terminal** (`charm`), **Portable Energy Cell** (`belt`), and **Spectrometer Lens** or **Discovery Lens** (`head`/`charm`). Bind **Open Wireless Matter Terminal** and **Toggle Spectrometer Lens** in Controls to use your terminal or toggle the live spectrometer HUD and Shift composition tooltips without switching hotbar slots. |
| Supply a chemical line | With [Mekanism: Version Locked](https://www.curseforge.com/minecraft/mc-mods/mekanism-version-locked), connect a Pressurized Tube to a Matter Drive with a readable Cell to move supported chemicals such as hydrogen, oxygen, chlorine, brine and sodium. |
| Process ReMatter alloys and dusts | Optional recipes support [Oritech](https://www.curseforge.com/minecraft/mc-mods/oritech), [Ender IO](https://www.curseforge.com/minecraft/mc-mods/ender-io), [FTB Industrial Contraptions](https://www.curseforge.com/minecraft/mc-mods/ftb-industrial-contraptions-forge), [Energized Power](https://www.curseforge.com/minecraft/mc-mods/energized-power) and Mekanism machines for alloy smelting and dust grinding. |
| Run a shared or private facility | Every device and cable supports **Public** *(default)*, **Trusted** and **Private** security modes via the device screen, the **Security Card** (single block or Sneak + Right-Click network sweep), `/rematter trust`, `/rematter security default`, and optional [FTB Teams](https://www.curseforge.com/minecraft/mc-mods/ftb-teams-forge). |
| Script computers, logic networks, and packs | Optional adapters expose read-only **CC:Tweaked** peripherals, **Integrated Dynamics** Machine Reader aspects, a **KubeJS** `ReMatter` datapack builder plugin, and a public Java API (`dev.latrox.rematter.api.*`) respecting `Private` security boundaries and server-side conservation checks. |

See the [integration guide](docs/integrations.md) for supported API versions and details on connecting external storage and chemical networks.

## Install, build and get help

ReMatter targets **Minecraft 26.1.2, NeoForge 26.1.2.126 and Java 25**. For multiplayer, put the same ReMatter JAR in the server's and each client's `mods` folder.

To build from source, run `./gradlew build` on macOS or Linux, or `gradlew.bat build` on Windows. The JAR is written to `build/libs/`. The [code map](docs/architecture.md) traces production requests and links to the test suites. Pack authors can define new material profiles, permitted synthesis outputs and processes with [chemistry data packs](docs/data-packs.md).

[Read the ReMatter Wiki](https://github.com/LatroX-dev/ReMatter/wiki) for illustrated recipes, reactor layouts and troubleshooting.

[Report a bug, request a material or suggest a feature](https://github.com/LatroX-dev/ReMatter/issues/new/choose). For a recipe issue, include the item or fluid ID, your ReMatter version and the result you expected.

Code, data and documentation use [LGPL-3.0-only](COPYING.LESSER). Textures, models, sounds and other artwork are covered by the [asset license](LICENSE-ASSETS.md).

Inspired by [Alchemistry](https://www.curseforge.com/minecraft/mc-mods/alchemistry).

I build ReMatter from my own ideas and development experience, with AI as one of the tools I use along the way. I want the mod to be fun to play, and your feedback helps me decide what to improve next.

— LatroX
