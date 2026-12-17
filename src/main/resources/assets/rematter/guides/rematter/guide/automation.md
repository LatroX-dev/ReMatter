---
navigation:
  title: Drive and automation
  icon: rematter:matter_drive
  parent: index.md
  position: 4
item_ids:
  - rematter:cell_transfer_station
  - rematter:matter_drive
  - rematter:matrix_cluster
  - rematter:matter_cell_16m
  - rematter:matter_cell_64m
  - rematter:matter_cell_256m
  - rematter:void_matter_cell
  - rematter:pressurized_canister
  - rematter:reinforced_pressurized_canister
  - rematter:resonant_pressurized_canister
  - rematter:primal_pressurized_canister
  - rematter:matter_terminal
  - rematter:wireless_access_point
  - rematter:wireless_booster
  - rematter:dimensional_card
  - rematter:wireless_matter_terminal
  - rematter:matter_level_emitter
  - rematter:matter_monitor
  - rematter:pressurized_tank
  - rematter:reinforced_pressurized_tank
  - rematter:resonant_pressurized_tank
  - rematter:primal_pressurized_tank
  - rematter:fluid_pipe
  - rematter:reinforced_fluid_pipe
  - rematter:resonant_fluid_pipe
  - rematter:primal_fluid_pipe
  - rematter:gas_pipe
  - rematter:reinforced_gas_pipe
  - rematter:resonant_gas_pipe
  - rematter:primal_gas_pipe
  - rematter:item_pipe
  - rematter:reinforced_item_pipe
  - rematter:resonant_item_pipe
  - rematter:primal_item_pipe
  - rematter:pipe_valve
  - rematter:storage_bin
  - rematter:reinforced_storage_bin
  - rematter:resonant_storage_bin
  - rematter:primal_storage_bin
  - rematter:fluid_pump
  - rematter:charging_pad
  - rematter:matter_void
  - rematter:matter_cable_relay
  - rematter:anchor_upgrade
  - rematter:spatial_anchor
  - rematter:configuration_card
  - rematter:security_card
  - rematter:matter_wrench
  - rematter:network_interface
  - rematter:automation_pattern
  - rematter:recovered_matter
---
# Grow the shared material network

Your [sand-to-glass starter line](copper.md) already uses a **Matter Drive**. Add item transport for continuous production, then more Drives when you need capacity. Each Drive holds up to six individually removable Cells in two columns of three. Its populated front bays match the Contents slots, and connected machines share all readable Cells.

Attach transport to the sides, back or bottom. Device fronts and open workbench tops never connect. A sealed device's top starts **Disabled**; enable it in **Settings → Sides** when needed. Disabled faces are plain casing, with no socket. The side diagram labels each face and shows its role: left-click cycles forward; right-click or Shift-click cycles backward. Energy Cubes are the exception with six configurable faces; a Matter Terminal connects only at its back. Industrial controllers use separate Machine Ports.

<RecipeFor id="rematter:matter_drive" />

## 1. Keep the Cell in storage

Place Decomposer, Drive and Synthesizer in a touching row. Put the Cell in any of the Drive's six **Contents** slots. Check the connected stock in **Settings** before starting work.

The Drive needs no FE. Both processors still need their own FE connections.

<GameScene zoom="4" interactive={true}>
  <Block x="0" y="1" id="rematter:decomposer" />
  <Block x="1" y="1" id="rematter:matter_drive" />
  <Block x="2" y="1" id="rematter:material_synthesizer" />
  <BlockAnnotation x="0" y="1" color="#63d8bf">Decomposer: its input accepts sand; the connected Drive stores the recovered material.</BlockAnnotation>
  <BlockAnnotation x="1" y="1" color="#63d8bf">Insert your Cell here. It serves both processors.</BlockAnnotation>
  <BlockAnnotation x="2" y="1" color="#8dcfff">Synthesizer: choose Glass from the shared stock.</BlockAnnotation>
  <LineAnnotation from="0.5 1.5 1" to="0.5 1.5 2" color="#f7bb56" thickness="3">Keep external FE connected.</LineAnnotation>
  <LineAnnotation from="2.5 1.5 1" to="2.5 1.5 2" color="#f7bb56" thickness="3">Power the Synthesizer separately.</LineAnnotation>
</GameScene>

## 2. Add hoppers and chests

Sneak while placing a hopper against the free side of the Decomposer so its spout points into the machine. The open top has no connection. Place an input chest above this hopper. Under the Synthesizer, place a downward hopper with an output chest below it.

<GameScene zoom="3" interactive={true}>
  <Block x="1" y="2" id="rematter:decomposer" />
  <Block x="2" y="2" id="rematter:matter_drive" />
  <Block x="3" y="2" id="rematter:material_synthesizer" />
  <Block x="0" y="2" id="minecraft:hopper" p:facing="east" />
  <Block x="0" y="3" id="minecraft:chest" />
  <Block x="3" y="1" id="minecraft:hopper" p:facing="down" />
  <Block x="3" y="0" id="minecraft:chest" />
  <BlockAnnotation x="0" y="3" color="#63d8bf">Put sand in the input chest.</BlockAnnotation>
  <BlockAnnotation x="2" y="2" color="#e6b676">The Cell stays in the Drive.</BlockAnnotation>
  <BlockAnnotation x="3" y="0" color="#8dcfff">Collect glass here.</BlockAnnotation>
</GameScene>

In **Settings → Sides**, set the Decomposer face touching the hopper to **Item Input** and the bottom of the Synthesizer to **Item Output**.

## 3. Start continuous production

New processors and Matter Drives start with **Pipes & hoppers** set to **Allowed**. Existing machines keep their saved settings. If a hopper or ReMatter pipe cannot transfer resources, check **Settings → Access** and the connected face. Press **Start** on the Decomposer if it is paused.

Hoppers can pull results with **Auto-eject** off, its default setting. On compact processors, turn it on to push results into adjacent inventories or tanks. This requires pipe access and an explicit **Item Output** or **Fluid Output** face. The Configuration Card copies this setting along with the side modes.

On the Synthesizer, open **Choose recipe** or **Recipe**, select **Glass** and confirm with **Use recipe**. Then enable **Loop** beside **Make 1** on the main view. Put sand in the input chest. The line now produces glass while input, power and space remain available.

Hoppers do not select recipes or request synthesis jobs. **Loop** supplies the continuing requests. Toggle it off to stop continuous production. **Pause** keeps the current order and **Resume** continues it; changing the product cancels the old request.

## Sort and transfer Cells

The **Cell Transfer Station** holds **one Source Cell on the left and one Target Cell on the right**. Place both Cells in the dock (either in the menu or by right-clicking the left/right bay in the world) and press **Transfer** to move contents, or **Swap** to exchange both bays in one click.

By default, **Transfer** moves every compatible substance (including Primal Matter between Primal Cells). If you only want to transfer specific substances from a mixed Source Cell, click their badges in the Source Contents box below the dock; click **All** to return to transferring everything. Hover the status line for exact ordinary and Primal amounts and the last transfer. Only what fits moves, and the Source Cell keeps every remainder.

<RecipeFor id="rematter:cell_transfer_station" />

## Configure what a Cell stores

Open the **Cell Filter** tab on the left rail and choose **Source Cell** or **Target Cell** to edit any Matter Cell or Void Cell in place. Search the catalogue and click badges to whitelist the desired substance/phase pairs. These are ghost filters, so you do not need an inventory item for the substance and no resources are consumed. **Contents** copies exactly the types currently stored in that Cell; **All** removes the restriction; **Clear** empties the whitelist so nothing is accepted.

The partition is saved on the Cell and works after moving it into a **Matter Drive**, including connected processor outputs and Primal Converter credits. Filters affect future insertion. Existing quantities remain safe and extractable even if their types no longer match the whitelist. Unknown stored substances keep their IDs and quantities. Primal Cells have a fixed resource and need no substance whitelist.

Primal Cells also retain their inventory gesture for loading Shards or ore and moving their separate reserve. Ordinary substance transfers use the Station.

## Larger Cells

A 4M Cell holds **4,000,000 units** (4,000 ingots or buckets) and uses a Cell Housing, a Matrix Crystal and a Control Circuit. Higher tiers (**16M**, **64M**, and **256M**) upgrade directly from the previous Cell tier and carry over its stored contents and Cell Filter partition losslessly without requiring another Cell Housing. A **Void Matter Cell** accepts whitelisted substance overflow and safely discards excess amounts once full.

A Cluster combines four Crystals with Rhedon, Virel, Structural Bars and Matrix Blend. An Optical Circuit uses Lumivex, glass, a Control Circuit and Diamond Lattices. Cell Housings belong exclusively to Cells.

<RecipeFor id="rematter:matrix_cluster" />
<RecipeFor id="rematter:optical_circuit" />
<RecipeFor id="rematter:matter_cell_16m" />
<RecipeFor id="rematter:matter_cell_64m" />
<RecipeFor id="rematter:matter_cell_256m" />
<RecipeFor id="rematter:void_matter_cell" />

Every Cell supports up to **512 substance/phase pairs**. Solids, liquids and gases share its space. Water and water vapor are different types.

Crafting a new Cell gives you an empty Cell. Installed Cells keep their own contents, and the Drive pools their available stock. Connect a powered **Wireless Access Point** (optionally upgraded with **Wireless Boosters**, a **Dimensional Card** for unlimited cross-dimension range, or an **Anchor Upgrade** to keep the Access Point chunk loaded) and sneak-use a charged **Wireless Matter Terminal** on it to browse your network. Assign a key in **Controls → ReMatter → Open Wireless Matter Terminal** to open a carried (or **Curios**-equipped) terminal from anywhere in range without switching hotbar slots.

<RecipeFor id="rematter:wireless_access_point" />
<RecipeFor id="rematter:wireless_booster" />
<RecipeFor id="rematter:dimensional_card" />
<RecipeFor id="rematter:wireless_matter_terminal" />

## Extend the network

Matter Cables carry matter-network traffic and forward FE that an external generator or energy store pushes into them. They store no FE, and nothing can pull FE out through a cable. The network supports up to **64 Drives** in loaded chunks. The lowest cable tier in the network sets its total node limit, counting machines and the cables on the routes between them: **256** for Matter Cable, **384** for Reinforced and **512** for Resonant. Cable branches that reach none of your machines do not count. If the network grows past that limit, cables of the weakest tier and the devices only they reach are left out; the stronger part keeps working. A cable system larger than 4,096 connected blocks is too large.

A network includes only your own machines; other players' machines on the same cables stay separate. Cables belong to their placer. Only the owner or an operator may remove them. Cable traversal and pushed FE remain within that owner's devices. On a shared server, protect your base with a claim mod.

Connect Matter Cables to eligible rear, side or bottom ports. The Matter Terminal connects at the rear. In the Terminal's network view, open connected device menus, queue a single recipe on a compatible worker, or open **Request Batch** to plan and dispatch multi-step reaction, atmospheric collection and approved raw-material synthesis chains across online workers with one-click cancellation. Choose **Pin lab goal** in the request screen to keep a target and quantity for this play session. Open the target tab on a Matter Drive or Chemical Processor to check the next step, energy, missing inputs and leftover products against its current network. Choose **Unpin goal** when finished. On any **Matter Drive**, click **Consolidate Cells** to pack scattered substances into partitioned Cells first and coalesce split stacks across all six bays. Use separate transport for physical items and ordinary fluids.

In **Request Batch**, open **Jobs** to see each order's number and completed batches. Scroll to the order and use the eject button on its row to cancel outstanding work. Batches already produced stay in storage or in the machine's output. A batch requested directly at a machine takes priority there. Terminal orders end when the server stops. After restarting, check your stock before placing the remaining order.

Stock views in the Terminal, Drive and Network Interface have a search field and **Solids**, **Liquids**, **Gases** and **Favorites** filters. Click a substance row to toggle its world-saved favorite mark (or Shift-click a badge in the Cell Filter and Level Emitter pickers to pin it to the top across all menus); hover for exact quantities and details. Open the Terminal's **Monitor** tab to inspect live rolling net substance rates (`u/min`), machine target stock caps, **Matter Level Emitter** states and **Void Matter Cell** overflow coverage. A view lists up to 512 types, matches and favorites first. See [Cable and controller budgets](throughput.md) for actual rates: equal extra cables do not add throughput.

A **Pressurized Canister** scales across four tiers (**16,000 / 64,000 / 256,000 / 1,024,000 u or mB**, holding 16 to 1,024 buckets) of a single liquid/gas substance or ordinary fluid without mixing both modes. Shift-click a liquid or gas row in the Terminal to fill a canister in your inventory, click the drain button next to the filters to return stored canisters to the network, click directly into **AE2 ME Terminals** and **Refined Storage Grids** to insert or extract stored matter, or right-click / sneak-right-click **Pressurized Tanks**, ReMatter machines, multiblock **Machine Ports**, fluid tanks, and **Mekanism** chemical tanks (and vice versa with Mekanism Gauge Droppers or Chemical Tanks on ReMatter machines). EMI and JEI also inspect the substance or fluid stored inside a filled canister. A **Configuration Card** can copy and stamp Cell Filter whitelists across Cells held in your offhand, docked in a Cell Transfer Station, or mounted in a Matter Drive's front bays, while holding a **Matter Wrench** or **Configuration Card** shows a live diagnostic HUD over targeted devices.

<RecipeFor id="rematter:pressurized_canister" />
<RecipeFor id="rematter:reinforced_pressurized_canister" />
<RecipeFor id="rematter:resonant_pressurized_canister" />
<RecipeFor id="rematter:primal_pressurized_canister" />

<RecipeFor id="rematter:matter_cable" />
<RecipeFor id="rematter:reinforced_matter_cable" />
<RecipeFor id="rematter:resonant_matter_cable" />
<RecipeFor id="rematter:matter_cable_relay" />
<RecipeFor id="rematter:matter_terminal" />

### Matter Cable Relay and Network Reserves

Place a **Matter Cable Relay** inline between two Matter Cables to switch, separate, or throttle a cable branch without breaking the run. It connects only along its front-to-back axis, leaving all four side faces free for Redstone dust, levers, or a **Matter Level Emitter**. Right-click the relay to choose its Redstone gate (**Always Open**, **Open on Signal**, or **Cut on Signal**), its channel mode (**Power + Matter**, **Power Only (FE)** to share power while keeping Matter subnets separate, or **Matter Only** to block FE), and optional `FE/t` or `u/t` throughput caps.

To prevent machines or an **Energy Reactor** from draining shared reserves, open **Network Reserves** from the right rail of any **Matter Terminal** to set global minimum stock floors per substance (including Primal Matter), or set a per-machine **Network reserve** in **Settings → Production**. Both limits work together (the higher floor wins), while manual canister and cell withdrawals remain allowed.

### Chunkloading and Custom Device Names

Minecraft loads the world in `16×16` chunks. ReMatter provides two native chunkloading tools controlled by the server quota (`rematter-chunkloading.toml`, default 16 chunks per player):

- **Anchor Upgrade**: install one inside a machine's **Upgrades** tab (or Sneak+Right-Click), a **Dimensional Entangled Link**, or a **Wireless Access Point** to keep that device's `1×1` chunk loaded (or the `1–4` chunks covering a formed industrial multiblock).
- **Spatial Anchor**: a standalone FE-powered chunkloader block offering selectable **1×1** (`16 FE/t`) or **3×3** (`128 FE/t`) chunk areas with Redstone gating (`Ignored`, `High`, `Low`).

<RecipeFor id="rematter:anchor_upgrade" />
<RecipeFor id="rematter:spatial_anchor" />

You can assign a **Custom Name** to machines (in **Settings → Access**), **Matter Cable Relays**, **Dimensional Entangled Links**, **Wireless Access Points**, and **Spatial Anchors** (or via a vanilla Anvil). Custom names appear and are searchable in the **Matter Terminal → Devices** list alongside remote dimension tags, and are preserved when relocating blocks with a **Matter Wrench**.

Item and fluid automation cannot move Cells or upgrades. Owners can use buckets manually. Set **Pipes & hoppers** to **Blocked** to prevent external transfers. Allowing transfers keeps private menus protected.

## AE2 and Refined Storage requests

Connect a **ReMatter Network Interface** to the material network and the storage grid. New interfaces start enabled. Open **Settings → Access** and check **Bridge**. It selects AE2 first if both systems are installed. To use both systems, place a separate interface for each.

New compatible machines accept **AE2/RS orders** by default. Turn this setting off under **Settings → Access** to reserve a machine for local work. Existing machines keep their saved choice. You can keep using the machine and its pipes until an order starts. Orders wait for an idle worker and leave ongoing local work alone.

The connected systems can request supported recipes from available workers. They still need the complete ingredients, power and output space. Substance transfers through it are limited to its owner. Every player who can use the connected AE2 or Refined Storage network can request its recipes, so keep that network private. AE2 and Refined Storage cables connect only to its **Automatic** and **Matter Network** faces, and AE2 cables placed against it by another player do not connect. The automatic alloy catalogue offers powder manufacture and ingot production; it omits reverse alloy grinding so that a request for powder does not depend on first making its own ingot. Reverse grinding remains usable in physical machines and manually encoded processing patterns.

If a recipe changes, outdated jobs return their inputs to the external network. If the external network does not confirm a delivery, the Interface stops it and keeps its resources. Press **Release** in **Settings** to receive them after a confirmation: matter arrives as <ItemLink id="rematter:recovered_matter" />, which you use on your Drive to store it again; fluids go into the Interface's tank.

<RecipeFor id="rematter:network_interface" />

## Ownership and security

Devices default to **Public** so co-op players can share machines and cable networks right away. Only a device's owner (or a server operator) can change its security mode between **Public**, **Trusted** (owner, current FTB Teams teammates, and players added via `/rematter trust`), and **Private** (owner only; isolates from other players' networks). You can also set your personal default for newly placed devices with `/rematter security default public|trusted|private`.

Craft a **Security Card** to stamp a security mode quickly: right-click in the air to select **Public**, **Trusted**, or **Private**, right-click a device to update that block, or **Sneak + Right-Click** any device, Machine Port, or Matter Cable to apply the mode across all of your own devices on the connected network in one click.

<RecipeFor id="rematter:security_card" />

Use **Production settings** for a hard stock target. Matter processes count the selected substance and phase across the connected ReMatter network. Physical outputs count only the local output buffer. Set a multiple of the complete batch yield. AE2 and RS stock is outside this target.

## Telemetry, Pressurized Tanks, Fluid & Gas Pipes

- **Matter Terminal Monitor**: displays live network power flow (generation vs. consumption in `FE/t`), Energy Matrix and Energy Cube capacity, and a dedicated **Stalled** tab listing blocked or starved machines (intentionally paused machines stay out of the Stalled alert list). Click any stalled row to project a 3D world highlight beacon onto that machine.
- **Network Cell Consolidation**: use the Consolidation action on the Matter Terminal's right rail to defragment and pack fragmented substance stacks across all connected Matter Drives losslessly.
- **Standing Stock Rules and Batch Presets**: open **Standing Stock Rules** from the Matter Terminal rail to define central substance auto-stocking floors measured directly against connected Matter Drive stock, periodically dispatching missing batches to idle network workers. Star favorite multi-step orders inside the **Batch Request** screen to save reusable one-click **Batch Presets**.
- **Matter Level Emitter Modes & Hysteresis**: besides tracking a substance quantity, a **Matter Level Emitter** can monitor **Network Energy %**, **Primal Matter Stock**, **Stalled Machine Count**, **Fluid Level (mB)**, or **Gas Level (u)** directly on Pressurized Tanks, Fluid/Gas Pipe networks, or external tanks, with optional **Schmitt-Trigger Hysteresis** to prevent redstone oscillation.
- **Matter Monitor**: a passive, silent wall telemetry panel displaying live substance stock (including Primal Matter reserves and per-minute trends), network power telemetry, Energy Reactor flux, worker status, adjacent Tank/Storage levels, or a full **Overview** dashboard with graphical fill bars and configurable green/amber/red alert thresholds. Sneak+Right-Click with an empty hand to cycle modes directly in-world, or place adjacent co-planar panels (up to **5×3**) to merge them into one seamless multi-panel control-room screen.
- **Pressurized Tanks**: portable open-frame `1×1` vessels across four tiers (**64 B / 256 B / 1,024 B / 4,096 B**) with configurable per-side ReMatter ports (`Automatic`, `Fluid Input`, `Fluid Output`, `Chemical`, `Matter`, `Disabled`), typed filters (`Fluids`, `Matter`, `Chemicals`), GUI fill/drain slots, and **Void Excess** + **Clear Contents** controls. Breaking or dismantling a tank preserves its contents and settings, and upgrading a Pressurized Tank or Canister to the next tier carries its contents over losslessly.
- **Fluid Pipes, Gas Pipes, Item Pipes & Pipe Valve**: dedicated clear-glass **Fluid Pipes** (`1k / 8k / 64k / 512k mB/t`), pressurized steel **Gas Pipes** (`1k / 8k / 64k / 512k u/t`), and transparent steel-ribbed pneumatic **Item Pipes** (`4 / 16 / 64 / 64` items per `20t / 10t / 5t / 1t` cycle, showing items gliding inside) keep all three media cleanly separated while interoperating with NeoForge inventories, fluids, and Mekanism chemicals. Every cable and pipe recipe yields **8** conduits, and higher tiers upgrade **8** conduits of the previous tier around one tier core (`Diamond Lattice`, `Ender Conductor`, `Primal Crystal`). Right-click any **connected device connector flange** (never the bare pipe barrel) with an empty hand to open its built-in **Pipe Connector** UI (Mode, **Round-Robin / Nearest First / Farthest First** distribution, destination **Priority** `-4..+4`, per-arm **Redstone** gating, and an 8-slot **Whitelist / Blacklist** filter). **Shift + Right-Click** with an empty hand or a **Matter Wrench (Ports)** quick-cycles `Auto`, `Extract`, `Insert`, or `Disabled`, and **Configuration Cards** copy/paste connector setups across matching pipe media. Use endpoint **Pipe Connectors** for per-machine routing, priority, and filtering, and insert an inline **Pipe Valve** between pipe segments whenever a trunk line needs **One-Way check-valve flow**, **throughput rate capping**, or a shared **inline Redstone shutoff**.
- **Storage Bins**: four-tier single-item bulk storage (**4,096 / 16,384 / 65,536 / 1,048,576** items) with a recessed 3D front showcase. Mekanism-style quick transfers trigger strictly inside the recessed front **display window** (right-click with an item to insert, double right-click to insert all matching stacks, left-click to take **1 item**, Sneak+Left-Click to take a **full stack**). Clicking the outer casing or any of the other 5 sides opens the Settings UI (or **Sneak + Right-Click** with an empty hand on any port face to cycle `Input/Output`, `Input`, `Output`, `Auto-Eject`, or `Disabled` in-world). Includes **Lock**, **Void Overflow**, portable drop-with-data, Configuration Card support, and lossless tier crafting upgrades.
- **Utility Devices**: the **Fluid Pump** extends a vertical intake shaft up to **64** blocks down to pull infinite `2×2` water without removing blocks or drain finite pools (such as Nether lava lakes) layer by layer from the outer rim inward, with a **Pause / Start** toggle, **Air / Cobblestone** drain fill, Speed/Efficiency upgrades, and configurable Left/Right/Back ports (the open mechanical top carries no port); the low-profile **Charging Pad** wirelessly charges standing authorized players' FE gear alongside 4 GUI charging bays (`32,000 FE/t`, configurable bottom port); and the **Matter Void** safely destroys Items, Fluids, and Gases with an 8-entry Whitelist/Blacklist filter, starting **Paused** on placement so pipes can be wired and filtered before enabling automated disposal (manual GUI trash drops remain available while paused). All four utility blocks support **Sneak + Right-Click** in-world port cycling with an empty hand and full **Configuration Card** copy/paste — note that pasting a Matter Void card with **Mode** enabled also applies its Start/Pause state, so keep **Filter** enabled alongside **Mode** (or uncheck **Mode** when only stamping filters or ports).

<RecipeFor id="rematter:matter_monitor" />
<RecipeFor id="rematter:pressurized_tank" />
<RecipeFor id="rematter:reinforced_pressurized_tank" />
<RecipeFor id="rematter:resonant_pressurized_tank" />
<RecipeFor id="rematter:primal_pressurized_tank" />
<RecipeFor id="rematter:storage_bin" />
<RecipeFor id="rematter:reinforced_storage_bin" />
<RecipeFor id="rematter:resonant_storage_bin" />
<RecipeFor id="rematter:primal_storage_bin" />
<RecipeFor id="rematter:fluid_pipe" />
<RecipeFor id="rematter:reinforced_fluid_pipe" />
<RecipeFor id="rematter:resonant_fluid_pipe" />
<RecipeFor id="rematter:primal_fluid_pipe" />
<RecipeFor id="rematter:gas_pipe" />
<RecipeFor id="rematter:reinforced_gas_pipe" />
<RecipeFor id="rematter:resonant_gas_pipe" />
<RecipeFor id="rematter:primal_gas_pipe" />
<RecipeFor id="rematter:item_pipe" />
<RecipeFor id="rematter:reinforced_item_pipe" />
<RecipeFor id="rematter:resonant_item_pipe" />
<RecipeFor id="rematter:primal_item_pipe" />
<RecipeFor id="rematter:pipe_valve" />
<RecipeFor id="rematter:fluid_pump" />
<RecipeFor id="rematter:charging_pad" />
<RecipeFor id="rematter:matter_void" />
