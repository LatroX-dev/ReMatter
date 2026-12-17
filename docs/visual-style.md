# Visual style

ReMatter should look like one thing: every block, item, icon and screen follows the six rules below. Read them before you add or change a texture, a model, a recipe with a Matrix Crystal or a screen, and run the check at the end:

```sh
python3 tools/check_visual_style.py
```

The check reads the tables of this page that carry a `check:` mark, the recipes and both palettes. A colour is changed here, in the palette module and in the Java palette together, or not at all.

## The six rules

**S1. Blocks are machine-family pixel art.** Everything drawn in the world uses two texels per model pixel: a full block face is a 32 x 32 sprite, a small part a 16 x 16 one. Sprites are hard pixel clusters lit from the top left, without gradients, in the colours of `tools/family_palette.py`. Models are a few boxes on a half-pixel grid, written by a generator. One density and one palette are what make twenty machines read as a family.

**S2. Natural blocks sit in vanilla terrain.** A block that world generation places (the three Primal Ores) shows its vanilla host block from the vanilla texture, referenced at runtime and never copied, so resource packs keep working. The mod draws only an overlay on top, at the host's 16 px density. The overlay is animated and emissive.

**S3. Item icons are illustrated.** Materials, components and tools are 128 x 128 drawings with a clean dark outline, soft facet shading and a three-quarter view from the upper left. A 16 px sprite beside them looks like a different mod, so there are none.

**S4. Mounted hardware looks the same in the hand and in the machine.** Matter Cells, Primal Cells, the Cell Housing and the seven industrial modules are block-style models built from the sprites the player sees when the part is mounted.

**S5. Colour means something, and the recipe decides it.** The casing is neutral graphite. Whatever is crafted with a coloured Matrix Crystal wears exactly that crystal's hue as an accent: every crystal of the recipe, and no crystal that is not in it. Status colours mean status only. Primal Matter has a signature of its own. Every colour comes from one source.

**S6. Screens use the same graphite and one icon set.** Every tab and every action has an icon; compact controls use the icon alone and a full tooltip. No displayed text is shortened or cropped. An empty slot shows what belongs in it, and a substance badge always shows the full symbol.

## Palette

`tools/family_palette.py` and `tools/machine_palette.py` are the source. `UiPalette.java` mirrors them for the screens. The generated, server-safe `PrimalVisualColors.java` gives Primal Cell item bars the same Body and fault colours without loading client code. The check compares the palettes with the tables below; the cell generator and tool tests also compare this item-bar mirror.

A neutral is used exactly as listed. An identity or status colour may also be mixed with black or white for lit, dim and shaded states (`scale` and `lighten` in the palette module), as long as at least a fifth of the colour remains. A colour that is merely close to a listed one is a mistake: take the listed value.

### Casing, steel and connectors

<!-- check:neutral-palette -->
| Role | Constant | Hex | Use |
| --- | --- | --- | --- |
| Casing highlight | `HIGHLIGHT` | `#495059` | lit top and left edge of a face |
| Casing base | `BASE` | `#2b2f35` | field of a face, GUI panels |
| Casing shade | `SHADE` | `#1d2127` | shaded edge, plinth, recessed plate |
| Seam | `SEAM` | `#13161b` | outline of a face, joints, inner steps |
| Well | `WELL` | `#0a0d11` | recesses, screen glass, empty bays and slots |
| Steel light | `TRIM` | `#c3ccce` | top edge of steel hardware |
| Steel | `STEEL` | `#9aa6ab` | keys, knobs, process hardware, cell faceplates |
| Steel shade | `STEEL_SHADE` | `#6b777d` | shaded side of steel |
| Steel deep | `STEEL_DEEP` | `#4a545a` | steel in shadow, unreadable cell |
| Connector light | `PORT_LIGHT` | `#64727e` | lit edge of a plug seat, hub or flange |
| Connector | `PORT_METAL` | `#46515b` | gunmetal body of connectors |
| Connector dark | `PORT_DARK` | `#2d363f` | shaded edge of connectors |
| Automatic port | `PORT_AUTOMATIC` | `#64727e` | solid light-graphite ring of an Automatic port |
| Contact | `COPPER` | `#ae6f49` | electrical contacts, badges and other copper metal |
| Label | `IVORY` | `#e4decc` | type plates, tier bars, dashes |
| Cable jacket | `JACKET` | `#181c22` | cable body, a step below the casing |

### The eight crystal hues

A Matrix Crystal takes its hue from the material it is coloured with. Whatever is then crafted with the crystal carries the hue on.

<!-- check:crystal-hues -->
| Crystal | Hex | Coloured with | Stands for | Carried by |
| --- | --- | --- | --- | --- |
| Amber | `#e3a94b` | gold dust | preparation | `material_preparator`, `preparation_reactor_controller`, `grinding_unit`, `separation_unit`, `mixing_basin`, `energy_reactor_controller`, `energy_reactor_casing`, `energy_reactor_glass`, `energy_reactor_port`, `photovoltaic_generator` |
| Copper | `#dc894f` | copper dust | decomposition | `decomposer`, `decomposer_reactor_controller`, `enrichment_upgrade` |
| Mint | `#57cddb` | diamond powder | stored matter | `matter_drive`, `matter_terminal`, `matter_monitor`, `pipe_valve`, `fluid_pump`, `cell_transfer_station`, `atmospheric_collector`, `deep_extractor`, `extraction_focus_upgrade`, `matter_cell_256m`, `matter_level_emitter`, `pressurized_canister`, `wind_generator` |
| Leaf | `#7dd27f` | emerald dust | synthesis | `material_synthesizer`, `synthesizer_reactor_controller` |
| Ice | `#d7d1bc` | Silith | analysis | `analyzer`, `spectrometer_lens`, `research_disk`, `thermal_gradient_generator` |
| Ember | `#ea4848` | redstone | heat | `sinter_furnace`, `crystal_generator`, `industrial_crystal_generator`, `thermal_gradient_generator`, `photovoltaic_generator`, `wind_generator`, `resonance_generator`, `charging_pad`, `matter_void`, `void_matter_cell`, `energy_core`, `particle_resonator`, `particle_emitter`, `transmutation_reactor_controller`, `transmutation_reactor_casing`, `transmutation_reactor_glass`, `transmutation_machine_port`, `energy_matrix_controller`, `energy_matrix_casing`, `energy_matrix_glass`, `energy_matrix_port`, `energy_matrix_cell`, `reinforced_energy_matrix_cell`, `resonant_energy_matrix_cell`, `primal_energy_matrix_cell`, `energy_reactor_controller`, `energy_reactor_casing`, `energy_reactor_glass`, `energy_reactor_port`, `reactor_fuel_core` |
| Blue | `#6794f1` | lapis dust | network link | `network_interface`, `quantum_energy_controller`, `quantum_energy_connector`, `wireless_access_point`, `wireless_matter_terminal`, `wireless_booster`, `dimensional_card`, `anchor_upgrade`, `spatial_anchor`, `dimensional_entangled_link`, `matter_cable_relay`, `energy_matrix_controller`, `energy_matrix_port`, `energy_matrix_provider`, `reinforced_energy_matrix_provider`, `resonant_energy_matrix_provider`, `primal_energy_matrix_provider`, `reactor_induction_coil` |
| Violet | `#b381e8` | amethyst dust | reaction | `chemical_processor`, `chemical_reactor_controller`, `field_coil`, `reaction_chamber`, `primal_converter`, `primal_cell_16k`, `primal_cell_64k`, `primal_energy_cube`, `primal_energy_matrix_cell`, `primal_energy_matrix_provider`, `primal_pressurized_tank`, `primal_storage_bin`, `primal_pressurized_canister`, `primal_portable_energy_cell`, `particle_resonator`, `transmutation_reactor_controller`, `transmutation_reactor_casing`, `transmutation_reactor_glass`, `transmutation_machine_port`, `primal_condenser_core`, `primal_reactor_controller`, `primal_reactor_casing`, `primal_reactor_glass`, `primal_machine_port`, `platinum_catalyst`, `nickel_catalyst`, `resonance_generator` |

"Carried by" lists the result of every recipe that holds the crystal. The check reads the recipes and reports a row that is out of date.

**The recipe rule.**

- If a coloured Matrix Crystal is an ingredient, the result shows that crystal's hue in exactly the value of the table: at least four texels (one model pixel) of a sprite the block or its item shows, or 64 pixels of an illustrated icon. The lit state counts. A darker shade alone does not: a dim part may be a shade, but somewhere the hue itself appears.
- A recipe with two different crystals gives a result with both hues.
- Something crafted from a part that already carries a hue may keep that hue; it does not have to.
- A recipe that takes a crystal apart again returns the clear crystal and its pigment. Nothing keeps the hue.
- No crystal in the recipe chain means no crystal hue: the part is drawn in neutrals. Decoration never borrows one of the eight values.
- The screen of a machine uses the hue of its crystal as its accent. A machine without a crystal has a neutral accent.
- Choose the crystal of a new recipe by what it stands for. Then the hue follows from the recipe, and a player who sees a green part knows a Leaf crystal went into it.

**When a hue is not a crystal.** These are the only other meanings, and each has its own values or its own place:

- *Status* has the four LED colours below: separate values, used only for small lamps and status icons.
- *Port mode.* The ring of an assigned port uses one of the explicit cool-input / warm-red-output high-contrast hues as the legend of its mode (`PORT_MODES`): on every Machine Port and on every configured side of a compact machine (Item In Blue `#6794f1` / Item Out Copper `#dc894f`, Fluid In Sky Cyan `#54b8f1` / Fluid Out Coral Red `#eb5862`, Power In Emerald Green `#4fe18e` / Power Out Ember Red `#ea4848`, Matter Mint `#57cddb`, Chemical Ivory `#d7d1bc`, dedicated Redstone receiver in Deep Crimson `#a33a42` with glowing Ember diode), and only there. Automatic wears a solid light-graphite grey ring (`PORT_AUTOMATIC`), clearly lighter than the casing and carrying no chromatic or Primal hues. The same functional exception gives Energy Cube ports, Fluid/Gas/Item Pipe Extract/Insert collars, one-way Matter Cable Relays and one-way Pipe Valves Emerald Green (`#4fe18e`, `PORT_ENERGY_INPUT`) for input/insert and Ember Red (`#ea4848`, `PORT_ENERGY_OUTPUT`) for output/extract (split Green/Red ring on bidirectional Energy Cube ports, neutral Blue `#6794f1` on bidirectional Matter Cable Relays, Mint `#57cddb` on bidirectional Pipe Valves), accompanied by directional arrows — matching Machine Power In/Out everywhere. These colours describe direction, never tier or charge.
- *Primal Matter* has the signature below.
- *Multi-block structural segments.* Automatic upper segments placed by a multi-height device (`wind_generator_part` for `wind_generator`, `resonance_generator_part` for `resonance_generator`) have no standalone crafting recipe of their own and inherit the exact recipe crystal hues of their owning base block.
- *A material's own colour.* An illustrated icon shows the material as it is: copper dust is copper-coloured without a crystal. In pixel art the copper of contacts and badges is `COPPER`, not the Copper crystal hue.
- *Thermal gradient readout.* The `thermal_gradient_generator` uses Cryo Blue (`LED['blue']`, `#54b8f1`) on its upper cold condenser manifold and radiator channels opposite Ember Red (`#ea4848`) on its lower heat absorber so the physical cold-to-hot Seebeck temperature gradient reads unambiguously alongside its Silith Ice (`#d7d1bc`) crystal emblem.
- *Containment glass.* Translucent borosilicate glass panes on the Quantum Energy Controller (`quantum_energy_controller_glass.png`), Pressurized Tanks (`pressurized_tank_glass.png`), Fluid Pipes (`*fluid_pipe*.png`), Item Pipes (`*item_pipe*.png`, separated by periodic machined steel guide ribs and riveted corner brackets so pneumatic item tubes remain immediately distinct from smooth liquid glass pipes), Reactor Glass (`*reactor_glass_pane*.png`), and the Resonance Generator's upper containment chamber (`resonance_generator_glass.png`) use translucent steel tint and crisp diagonal specular glints (with subtle Violet edge sealing on Resonance Generator matching its Violet crystal recipe) so live fluids, gases, gliding items, cores, and tether beams stay clearly legible inside.

### Status colours

<!-- check:status-colours -->
| Status | Constant | Hex | Meaning |
| --- | --- | --- | --- |
| Blue | `LED['blue']` | `#54b8f1` | empty, waiting |
| Green | `LED['green']` | `#4fe18e` | holding matter, working |
| Amber | `LED['amber']` | `#f1c54a` | full, needs attention |
| Red | `LED['red']` | `#eb5862` | unreadable, fault; blinks |
| Red, dark phase | `LED_RED_DIM` | `#a33a42` | second frame of the red blink |

A status colour never decorates and never tells tiers apart. A tier is a bar length, a stripe width or a dash.

### Cable tiers

<!-- check:cable-tiers -->
| Cable | Constant | Hex | Stripe |
| --- | --- | --- | --- |
| Matter Cable | `CABLE_TIERS['matter_cable']['stripe']` | `#3ef090` | 2 texels, solid: the Basic Mint-Green tier colour (framed in dark graphite) |
| Reinforced Matter Cable | `CABLE_TIERS['reinforced_matter_cable']['stripe']` | `#e8644d` | 4 texels, solid: the Reinforced Coral-Red tier colour (framed in dark graphite) |
| Resonant Matter Cable | `CABLE_TIERS['resonant_matter_cable']['stripe']` | `#2adbe1` | 4 texels, dashed: the Resonant Cyan-Blue tier colour (framed in dark graphite) |
| Primal Matter Cable | `CABLE_TIERS['primal_matter_cable']['stripe']` | `#8a5cff` | 4 texels, animated Primal shimmer (framed in dark graphite) |

Each cable tier pairs a static dark-graphite metal housing (`{tier}.png`) with two animated trace states controlled by the cable's `powered` block state, all three tiers sharing the clean Basic 90° dual PCB trace geometry inside a pitch-black `WELL` bed separated by a 1-texel dark `JACKET` frame (pure straight cable-to-cable runs render as a single seamless 16 px `straight_full` element without 180° mirroring so both traces and the traveling wave flow uninterrupted across long runs on all four faces): both states render the exact same vivid animated inner PCB traces, while **only** FE-powered cables (`{tier}_glow.png`, `light_emission: 15`) light up the continuous top/bottom longitudinal outer rail stripes (`y=0`, `y=7`), corner rail perimeter and hub rail collar in the tier hue — unpowered cables (`{tier}_dim.png`, `light_emission: 4`) render those outer rail stripes in neutral grey (`PORT_LIGHT`). One-line switches in `tools/family_sprites.py` select power contrast (`CABLE_POWER_CONTRAST`: `rail_stripes` [recommended], `hollow_sleep`, or `deep_to_vivid`), inner PCB trace pattern (`CABLE_TRACE_PATTERN`: `stepped_bus` [active: unbroken parallel motherboard bus lanes with 90° chicanes], `classic_basic` [original alternating 90° bridges at `x=4` & `x=12`], or `woven_helix` [unbroken interwoven zigzag lanes with shared coupling nodes]), silhouette (`CABLE_LOOK`: `pcb_traces` [recommended], `fiber_trace`, `glass_conduit`, `conduit_cage`, `classic_sleek`) and motion (`CABLE_ANIM`: `single_pulse` [recommended: calm 32-frame interpolated sweep on `pcb_traces` with a long resting pause and steady hubs so dense cable runs never flicker], `idle_quiet`, `steady_flow`). Active Matter transfers are drawn by `ClientMatterCablePulses` in one batched zero-particle additive 3D pass (`RenderTypes.lightning`, FE power flow stays quiet on the traces unless `SHOW_ENERGY_PULSES` is enabled) selectable via `TRANSFER_STYLE`: `ENERGY_SLEEVE` [recommended: soft tapered light sleeve hugging the conduit and illuminating the traces underneath], `TRACE_RING` [narrow glowing induction collar gliding along the shaft], or `NONE` [no extra transfer overlay]. All five silhouettes stay within the cable hitbox and pass all 729 side combinations without overlap.

Each Energy Cube and the Portable Energy Cell share the `energy_core` building block (inheriting its Ember crystal hue) and each Energy Cube tier includes its matching cable and inherits that cable's exact stripe set inside a dark graphite backing channel on its horizontal casing frames. Higher Energy Cube tiers upgrade the previous tier (`energy_cube` → `reinforced_energy_cube` → `resonant_energy_cube`) through `rematter:energy_upgrade_shaped`, transferring stored FE, side modes and charging-bay items safely. This cable band is a material tier band, separate from status colours and recipe crystals. Every Cube wears its Ember crystal plate and tier pips on the front face, plus a north-aligned Copper and Ivory orientation pointer on the top face, so its facing is clear from every angle.

<!-- check:energy-cable-tiers -->
| Energy Cube | Cable ingredient | Hex |
| --- | --- | --- |
| `energy_cube` | `matter_cable` | `#3ef090` |
| `reinforced_energy_cube` | `reinforced_matter_cable` | `#e8644d` |
| `resonant_energy_cube` | `resonant_matter_cable` | `#2adbe1` |
| `primal_energy_cube` | `primal_matter_cable` | `#8a5cff` |

Matter Cells reuse the same unified tier stripe palette across sizes on their Matter Drive faceplates, side guide rails, and top crystal window bezels so every storage size reads at a glance in inventories and drives, while `matter_cell_256m` wears its Mint Matrix Crystal (`#57cddb`) framed in Copper inside Netherite-dark armour.

<!-- check:matter-cell-tiers -->
| Matter Cell | Tier stripe source | Hex |
| --- | --- | --- |
| `matter_cell_4m` | `matter_cable` | `#3ef090` |
| `matter_cell_16m` | `reinforced_matter_cable` | `#e8644d` |
| `matter_cell_64m` | `resonant_matter_cable` | `#2adbe1` |

`ENERGY_PORT_STYLE` selects the recommended compact 6 px, trimmed 7 px or balanced 8 px square seat. All are centered at the block-face center and accept the native cable's 6 px flange. `ENERGY_CUBE_LOOK` independently selects the recommended recessed core, closed capacitor cabinet or cartridge rack. All three retain symmetric four-way casing geometry within the 16-box network casing budget.

The cable-tier band stays on the casing frame and never intrudes on the port sockets. Inside each socket the functional direction ring uses the shared cool-input / red-output values below; the arrow points into the copper contact for input, away from it for output, and both ways on a split Green/Red ring for bidirectional input/output.

<!-- check:energy-port-directions -->
| Direction | Constant | Hex | Shape |
| --- | --- | --- | --- |
| Input | `PORT_ENERGY_INPUT` | `#4fe18e` | arrow toward the contact |
| Output | `PORT_ENERGY_OUTPUT` | `#ea4848` | arrow away from the contact |

`PORT_AUTOMATIC_STYLE` selects the recommended `solid_bevel` or `notched_bevel` neutral light-graphite ring. It changes no port permission.

`RELAY_LOOK` in `tools/generate_device_assets.py` selects the Matter Cable Relay silhouette (`inline_gate` [active: slim 8×8 inline body with 4 steel corner rails and recessed 4-sided emissive display window], `valve_drum`, or `micro_switch`). Bidirectional relays (`directional=false`) wear neutral Blue collars and an animated 16-frame double-arrow conduit (`frametime: 2`, `interpolate: true`); one-way relays (`directional=true`) wear Green Input (`PORT_ENERGY_INPUT`) → Red Output (`PORT_ENERGY_OUTPUT`) collars and an animated directional flow arrow; closed relays (`open=false`) replace the animated glow with a static red barrier.

The Quantum Energy Controller suspends a Blue Matrix Crystal between two copper coils. The crystal turns once every six seconds and floats half a model pixel above and below the centre of the block. Three lightly tinted windows keep it visible from the front and both sides. The Energy Core supplies the Ember accent on the front sill. A wireless symbol on the lid identifies the controller from above. The controller manages networks and has no physical ports. In `tools/quantum_devices.py`, `COIL_LOOK` selects the recommended `stepped` profile or the compact `square` coils.

The Quantum Energy Connector is a 10 × 10 × 3 model-pixel dock. Four Blue brackets at the corners of its dial identify the Matrix Crystal in every mounting position. The arrows and side bands use the same direction colours as the Energy Cube. Input arrows point inward and output arrows outward. In Bidirectional mode the green arrow on the left points up and the red arrow on the right points down. Wall mounts rotate the dial to keep this pair upright. The Wireless and Bidirectional buttons use the same 16 × 16 white-ink icons as the rest of the interface.

The controller item turns 15° from the front to keep the nearest corner post clear of the crystal. The connector item shows the bidirectional dial upright in inventory and recipe viewer slots. `CONNECTOR_LOOK` selects the recommended `tilted` view with a narrow strip of the side band visible or the head-on `flat` view. Both use the mounted model and change only its GUI transform.

Each 16 × 2 texel rail has a flush 8 × 2 network inlay between graphite stops. The lens uses the same white tint mask as the renderer lights, shaded from a bright centre to a dark lower edge. Tint index 0 covers the middle 4 × 2 texels and index 1 covers both 2 × 2 ends. The item and unlinked dock use steel grey (`PORT_AUTOMATIC`) for both. The linked dock uses the network colour from its menu. Only the outward surface of each rail carries these tints. The four rails keep their original volume and side texture coordinates, leaving the copper keys and the red and green direction bands exposed.

### Quantum controls

Keep the 320 × 236 frame across tabs, editors and pickers. Use the gear for device settings, the bin for removing a network and the bar chart for Statistics. Show a chevron only on rows that open a connector editor. The controller has no cable ports. Its settings use General and Access. Connectors handle energy transfer.

Use the network strip to open the network list. Show the controller's list in pages of eight. Mark the viewed network with a tick and the charging source with a bolt. Keep the viewed network in the strip across tabs. When it differs from the charging source, **Wireless Charging** shows the current source alongside **Use for charging**. Show group switches only when viewing the source. Offer **New network** on an empty console and in the connector's Network tab. Keep the eight quick swatches next to the RGB button. The colour editor previews the player's selection as they move the sliders or enter a six-digit HEX value. **Use color** returns to the network editor. Saving the network applies the new colour to connected devices.

### Quantum network colours

The network picker, linked connector inlays and console headers share eight preset colours in saved order. A player can also choose a custom 24-bit RGB tint. This user input is encoded with bit 24 set, rendered fully opaque by the same palette function on the console and both inlay layers, and never changes fixed artwork or direction indicators. A network name uses a lighter tint for readability. Blue (0) uses the Blue crystal hue and Red (3) uses Ember. The other six have their own values so Violet and Lilac, Orange and Amber, and Green and Turquoise remain distinct even on a narrow inlay. The selection tick uses the dark recess colour. The crystal brackets and direction arrows retain their own colours.

<!-- check:network-colours -->
| Saved index | Name | Constant | Hex |
| --- | --- | --- | --- |
| 1 | Violet | `NETWORK_VIOLET` | `#aa45ff` |
| 2 | Lilac | `NETWORK_LILAC` | `#eaa6f9` |
| 4 | Orange | `NETWORK_ORANGE` | `#ff9015` |
| 5 | Amber | `NETWORK_AMBER` | `#ffdc2c` |
| 6 | Green | `NETWORK_GREEN` | `#49c669` |
| 7 | Turquoise | `NETWORK_TURQUOISE` | `#2ff4dc` |

### The Primal signature

Primal Matter has the mod's animated prismatic signature. It is ultraviolet: a white-hot core in an ultraviolet body, and a spectrum of five stops that shows in the crystals and travels through them. Static functional port legends remain separate from this signature.

<!-- check:primal-signature -->
| Role | Name | Hex | Stop | Use |
| --- | --- | --- | --- | --- |
| Core | `PRIMAL_CORE` | `#ffffff` | | white-hot centre of every Primal crystal |
| Glow | `PRIMAL_CORE_SOFT` | `#efe6ff` | | halo around the core |
| Light | `PRIMAL_LIGHT` | `#ae8eff` | | facet turned to the light; Primal text on screens |
| Body | `PRIMAL_BODY` | `#8a5cff` | 3 | ultraviolet body; the flat Primal accent of screens |
| Deep | `PRIMAL_DEEP` | `#4c24b2` | | facet in shade |
| Void | `PRIMAL_VOID` | `#1c0e4a` | | inside of a hollow |
| Ink | `PRIMAL_INK` | `#1e1546` | | contour of the illustrated Primal icons |
| Teal | `PRIMAL_TEAL` | `#46e0c8` | 1 | spectrum |
| Cool | `PRIMAL_COOL` | `#5cc8ff` | 2 | spectrum |
| Warm | `PRIMAL_WARM` | `#ff6ad5` | 4 | spectrum |
| Gold | `PRIMAL_GOLD` | `#ffb37a` | 5 | spectrum |

- The spectrum runs teal, cool, body, warm, gold and back the same way. It never jumps from gold to teal.
- In the world Primal Matter is never one flat colour. An ore shows at least three stops in every single frame, each crystal with its white core, and the animation moves the hues along the spectrum.
- A single stop is never "the Primal colour". Where a screen needs one flat value it is Body for fills, edges and icon tints and Light for text.
- The signature belongs to Primal Matter alone. A reactor never uses it, and a Primal part uses Violet `#b381e8` only when a Violet crystal is in its recipe; then the crystal is a flat, static part beside the animated signature, so the two cannot be mistaken for each other.

<!-- check:primal-devices -->
| Primal device | Shows the signature in |
| --- | --- |
| `deepslate_primal_ore`, `nether_primal_ore`, `end_primal_ore` | the crystals of the overlay |
| `primal_cell_16k`, `primal_cell_64k`, `primal_cell_256k`, `primal_cell_1m`, `primal_cell_4m` | the rail of the cartridge and the faceplate in the Drive |
| `primal_converter` | the window of the front; Body is its screen accent |
| `primal_reactor_controller` | the animated display core and Primal casing sides; Body is its screen accent, while a static Violet crystal marks its recipe |
| `primal_reactor_casing`, `primal_reactor_glass`, `primal_machine_port` | the animated Primal containment veins around the blank hull, connected glass outer rim and port casing; static Violet corner crystals mark their recipe |
| `primal_energy_cube` | the animated 5-stop Primal core and horizontal energy bar; static Ember and Violet front plates mark its recipe |
| `primal_pressurized_tank` | the animated 5-stop Primal exterior tier bands framed in dark graphite channels around the translucent borosilicate glass vessel; a static Violet crystal accent marks its recipe |
| `primal_storage_bin` | the animated 5-stop Primal front header, vertical showcase rails and lower plinth strip; a static Violet crystal emblem marks its recipe |
| `primal_matter_cable`, `primal_fluid_pipe`, `primal_gas_pipe`, `primal_item_pipe` | the animated 5-stop Primal shimmer along their outer rail bands and conduit corners framed in dark graphite, carrying the Primal Crystal from their recipe |
| `primal_energy_matrix_cell` | the animated 5-stop Primal vertical capacitor core; static Ember and Violet plates mark its recipe |
| `primal_energy_matrix_provider` | the animated 5-stop Primal induction bus core; static Blue and Violet plates mark its recipe |
| `primal_condenser_core` | the central condensing singularity; a static Violet mount trim marks its recipe |
| `entangled_link` | the compact animated Primal telemetry strip on the front and recessed 3D Primal orb inside the full-height top rim (the other four sides carry full-height flush connection ports) |
| `dimensional_entangled_link` | the full-height dark obsidian-graphite monolith with glowing Blue/Resonant gateway trim, oversized animated interdimensional rift console on the front, 4 inward corner resonance prongs, and giant blazing 3D Blue+Primal orb rising flush to the top (the other four sides carry full-height flush connection ports) |

## Blocks and models (S1)

- **Density.** Two texels per model pixel. A sprite is 32 x 32 for a block face or 16 x 16 for a small part. Faces are mapped by position, so a sprite never stretches.
- **Grid.** Every box corner is a multiple of 0.5 px. A feature that stands alone is at least 1 px in two of its dimensions; 0.5 px is only the depth of a step or an inset. Boxes stay inside the block; the ring of a port plate alone stands half a pixel proud of it.
- **Geometry or texture?** Geometry carries the silhouette and real depth: the casing, an alcove, a bay, a showpiece, a light that stands proud. Everything else is drawn into the sprite: bolts, seams, vents, labels, keys. If a detail would need a box thinner than 1 px, it is a texture detail.
- **Faces.** Only visible faces are written. No two faces lie in the same plane, face the same way and overlap. An outer face on the block boundary carries its `cullface`. A showpiece holds at most two rotated boxes; housings hold none.
- **Sprites.** Palette values only, at most 24 colours in a frame and at most six shades of one hue; alpha 0 or 255. Light comes from the top left: a lit edge on top and left, a shaded edge on the right and bottom, one texel wide.
- **Lights and screens.** `textures/entity/effect_light.png` is a white tint mask for renderer effects; its white is technical ink, not a Primal identity accent. A lit part has `light_emission` 15 and no shading, so it keeps its brightness between other blocks. Switching a machine on swaps the sprite of its lit parts and nothing else.
- **Animation.** A vertical strip of square frames with a `.png.mcmeta` beside it. Working glows, liquids and energy use at least 16 frames with `interpolate: true`; every frame keeps the same transparent pixels and palette. The red fault blink keeps its deliberate hard switch. Existing Primal signature strips retain their own timing and interpolation.
- **Never by hand.** A generator writes the sprites, models, block states and item definitions. To change one, change the generator and run it.

### Working motion

Recipe progress measures completed work; it is never the clock of a moving mechanism. A monotonic client frame clock, measured at twenty ticks per real second, drives movement through a shared eased work envelope. It pauses with the game and stays independent of the server's tick rate. Server progress updates estimate only a modest speed change and the size of slow-growing items. Fast batches show a steady process item rather than making it disappear every few frames.

Each mechanism shows its job: the Chemical Reactor exchanges liquid between its two columns, the Decomposer closes its jaws, the Analyzer passes a ring over its sample, the Material Preparator presses or mixes, and the Synthesizer sends pulses from its focus to the product. Industrial rings and module beams use continuous motion with bounded speed. They slow when work waits and resume from their stopped pose. Reciprocating mechanisms return to rest when their job is gone; rotary parts retain their stopped angle.

The small status lamp is off while idle, uses the device hue while working, and breathes status blue over 60 ticks while a loaded job waits. `WAITING_LIGHT` retains the alternative with no waiting lamp. The menu gives the actual waiting reason. A brief visual hold bridges processing gaps: eight server ticks for processors and twenty for Crystal Generators. That hold never authorizes another operation, energy payment or item movement.

Moving boxes sample the same block atlas and face lighting as the hardware around them. Their rest and stroke-end coordinates come from `tools/renderer_parts.py`, which writes `client/anim/RendererParts.java` and checks their composition with the baked model. Endpoints stay on the half-pixel grid; moving edges are drawn each frame. A new moving part needs a rest pose, both stroke endpoints, a speed bound and a native time sequence. A shader or full-pack rendering path must be checked separately from a unit test.

Energy Cubes keep the same four horizontal faces. Core pulses move up for net charging, down for net discharge, and stop when storage stays steady. Flow is sampled coarsely with hysteresis so item charging or a balanced cable network cannot flicker the block state every tick.

## Connections

Where a cable, a pipe, a hopper or a neighbouring device can attach is one table, `PortSides.java`. Cables, every capability, direct links between devices, the side configuration, saved data, the block and the screen read that table and nothing else.

- **The front is never a connection.** Nothing attaches to it, nothing is exposed on it and it cannot be configured. The three Energy Cubes are the one exception: their four sides are identical by design, the front included.
- **Only a closed face can be a connection.** The top of a bench is its open working area, so it never is. On a sealed device the top is a connection that starts Disabled: the owner enables it where a hopper or a cable from above is wanted. `PortSides.SEALED_TOP` is the one switch for this: `OPT_IN` (recommended), `CONNECTION` (the top starts Automatic like the other sides) or `CLOSED`. The generators read it.
- **A connection face shows a port plate only while enabled.** Disabled connection faces are plain casing: no seat, ring or well. Energy Cubes are the one intentional exception on their four horizontal sides: disabling a horizontal side removes the port socket and leaves only the open four-piece outer casing frame around the recessed charge core, keeping the live 0–8 charge gauge visible like a Pressurized Tank (disabled top and bottom faces remain closed casing plates, with the top orientation pointer preserved). Permanently unavailable faces retain their device's front, open working area, or top showcase orb/dome without connector hardware. Every enabled connection side on a compact machine, Entangled Link, or Spatial Anchor wears the exact `machine_port_{role}` plate design (colored mode ring standing half a pixel proud, cardinal tabs, directional arrows, deep gunmetal socket with copper contact, or dedicated Redstone receiver socket). Automatic wears a neutral light-graphite ring (`PORT_AUTOMATIC`); a specific role wears only its own colour. Energy Cubes have Emerald Green input and Ember Red output rings with opposite direction arrows, separate from their cable-tier bands.
- **The plate is a block model.** The body of a device leaves its closed sides out; a block state entry of the type `rematter:port_plates` lists, per side and role, the model that draws the side, and the game picks one by the roles the device publishes. Plates are part of the chunk mesh: they do not pop in with distance, and no renderer draws them. The ring is the only geometry of the family outside the block; a solid neighbour hides it.
- **The screen shows the block.** The side diagram of a settings screen names the six sides around the front. A side that can never be a connection is sunk, cannot be clicked and says why. A connection is a control: a left click steps its role forward, a right click or Shift steps it back, and its glyph is the plate of the block in the same ring colour.

<!-- check:port-sides -->
| Device | Connections | Never a connection |
| --- | --- | --- |
| `analyzer`, `decomposer`, `material_synthesizer`, `chemical_processor`, `material_preparator`, `hand_preparator`, `sinter_furnace`, `atmospheric_collector`, `deep_extractor` | left, right, back, bottom | front; top (open working area) |
| `matter_drive`, `network_interface`, `primal_converter`, `crystal_generator`, `industrial_crystal_generator` | left, right, back, bottom, top (starts Disabled) | front |
| `quantum_energy_controller` | none | all six sides |
| `entangled_link`, `dimensional_entangled_link`, `spatial_anchor` | left, right, back, bottom | front; top (showcase orb/dome) |
| `photovoltaic_generator` | bottom | front; top (solar deck); left, right, back (sleek 6 px rooftop slab bezel) |
| `wind_generator`, `resonance_generator` | left, right, back, bottom | front; top (turbine mast / harmonic cage) |
| `thermal_gradient_generator` | left, right, back | front; top, bottom (environmental thermal collector) |
| `pressurized_tank`, `reinforced_pressurized_tank`, `resonant_pressurized_tank`, `primal_pressurized_tank` | left, right, back, top, bottom | front |
| `storage_bin`, `reinforced_storage_bin`, `resonant_storage_bin`, `primal_storage_bin`, `matter_void` | left, right, back, top, bottom | front |
| `fluid_pump` | left, right, back | front; top (open pump head); bottom (fluid intake strainer grate) |
| `charging_pad` | bottom | front; top (induction standing deck); left, right, back (low-profile 4 px floor pad bezel) |
| `matter_terminal` | back (fixed, not configurable) | every other side |
| `energy_cube`, `reinforced_energy_cube`, `resonant_energy_cube`, `primal_energy_cube` | front, left, right, back, top, bottom | none |
| `chemical_reactor_controller`, `preparation_reactor_controller`, `decomposer_reactor_controller`, `synthesizer_reactor_controller`, `transmutation_reactor_controller`, `primal_reactor_controller`, `energy_matrix_controller`, `energy_reactor_controller` | none: a structure connects through its Machine Ports | all six |
| `cell_transfer_station` | none: it is operated by hand | all six |

The check compares this table with the block states, the ring colours of `MachinePortMode.java` with `PORT_MODES`, the seven-colour Automatic legend and Cube direction colours with both palettes, and reports a body model that still draws a face of its port plates. `PortAppearance` is a rendering discriminator only: saved roles and transfer permissions remain separate.

## Natural blocks (S2)

The model of an ore stacks three boxes of the full block, like the vanilla grass block: the host, a socket and the glow. The host names the texture of the vanilla block (`minecraft:block/deepslate`, `minecraft:block/netherrack`, `minecraft:block/end_stone`). The socket and the glow are the mod's overlays: 16 px wide, named `*primal_ore*`, never a copy of the stone. The socket is lit by the world, so its dark outline does not glow. The glow layer carries the Primal signature, is animated and has `light_emission`. This is the one place where faces share a plane on purpose.

## Item icons (S3)

- **Canvas.** 128 x 128, 8-bit RGBA, transparent background (or a vertical strip of 16 square 128 x 128 frames with `interpolate: true` for animated late- and endgame components and upgrades). The longer side of a standalone icon covers 96 to 120 px; at least 4 px stay clear on every side. Internal composite overlay layers rendered strictly inside a parent item frame (`pressurized_canister_fill_1`..`4` and `pressurized_canister_glass`) are exempt from the standalone canvas span and outer-contour checks while keeping strict 128 x 128 binary alpha and SVG source provenance.
- **Outline.** A closed dark charcoal/material outline 3.5 to 4.5 px wide (`#161b22` or dark material ink), with clean 2- to 3-step cel-shaded interior facets and crisp binary outer alpha (`0` or `255`, no isolated 1 px pixels) so Minecraft's extruded 3D item edges sit directly on the dark contour instead of discarded translucent fringe pixels. The uncoloured clear-glass `matrix_crystal` wears the same closed dark slate outer contour while preserving intentional translucent interior glass facets (`alpha >= 115`), with outer fringe pixels below rim opacity removed.
- **Shading.** Clean cel-shaded facets with a consistent upper-left specular edge, rich midtone, deeper lower-right shadow and subtle cool rim reflection. No grain noise or blurry gradients.
- **View & families.** Technical components use orthographic three-quarter geometry (`component_drawing.py`); data/access smart-cards (`SMART_CARD_LOOK` in `tools/style_b_icons.py`: `'upright_card'` recommended or `'landscape_keycard'`) and plug-in machine modules/upgrades (`module_blade_svg`) use crisp front-facing silhouettes so every card and module stays instantly legible at 16–32 px. `DIAMOND_LATTICE_LOOK` in `tools/generate_technical_sprites.py` selects `'gold_sweep'` (recommended: sintered diamond-to-gold sheen on a ceramic base), `'gold_laminated'`, or `'symmetric_ribs'`.
- **Live item state.** `portable_energy_cell` switches across 5 charge-bar levels (`0`..`4`) × Auto-Charge LED (`off`/`on`) via `rematter:portable_energy_cell_state`. `pressurized_canister` switches across `empty`, `1`..`4`, and `locked` via `rematter:pressurized_canister_state`, and tints its neutral `layer1` sight-glass fill column live via `rematter:pressurized_canister_content` to the stored substance's `SubstanceIcon` hue or the physical fluid's client colour while keeping its Mint pressure-seal strip visible in every state.
- **Hue.** An item crafted with a coloured crystal has one flat facet or inlay in exactly the crystal's value.
- **Source.** New and changed icons use an SVG under `artwork/` rendered by its tool (`generate_illustrated_icons.py`, `generate_technical_sprites.py`, `generate_storage_sprites.py`, `generate_primal_assets.py`), or a deterministic pure-stdlib painter (`tools/generate_dust_icons.py` painting all 21 dusts, powders, core minerals and blends from the SHA-256-locked grayscale relief master `artwork/style-b-masters/master_dust.png`). The remaining original painted ingot masters (`lumivex_ingot`, `rhevon_ingot`) are preserved byte for byte under `artwork/painted-icons/` (locked by SHA-256 in `artwork/painted-icon-sources.json`) and normalized deterministically by `tools/generate_painted_icons.py`. The registry is a closed provenance exception, not an exception to canvas, alpha, outline or colour rules.
- **References.** Crystals: `amber_matrix_crystal`. Powders: `gold_dust`. Ingots: `rhevon_ingot`. Circuits: `control_circuit`. Upgrades: `speed_upgrade`. Cards: `configuration_card`. Frames: `machine_frame`.

A crystal with a hue is opaque and its body is the hue of the table above. Only the uncoloured Matrix Crystal is clear.

## Mounted hardware (S4)

The item of a cell or a module is built from the same boxes and sprites as the part in the machine, at the same density. A cell item shows the faceplate, tier bar and status light the Matter Drive draws in its bay. Blocks follow the same rule by construction: the item of a machine is its block model, switched on.

## Screens (S6)

- **Surfaces.** Panels, buttons, insets and slots are nine-slice sprites in the casing colours of the table below. Device colour appears in the title strip and in accents.
- **Icons.** 16 x 16 sprites in `textures/gui/sprites/icon/`, drawn in white ink with one lighter tone and tinted when drawn, so one sprite serves every state. Status lamps are the only icons with baked colours, and those are the status colours.
- **Integrated Dynamics.** The Machine Reader resolves a read aspect by result type and key. Each model under `models/aspect/read/<type>/<key>.json` uses `minecraft:item/generated` with `layer0` set to `rematter:aspect/read/<type>/<key>`. The matching texture reuses a white 16 x 16 GUI glyph from the same generator. Integrated Dynamics supplies the atlas entry for this path.
- **Buttons.** A primary action may pair an icon with a full label. Compact controls, tabs and secondary actions use the icon alone with a complete tooltip naming the action and explaining it. Accessible names remain complete.
- **Slots.** An empty slot shows a ghost icon of what belongs in it.
- **Text.** Show every name, formula and hint without truncation. Quantities may use standard compact units such as k and M; their exact values remain available on hover. Reflow or wrap text, scroll an overflowing list, or scale a bounded single-line readout without dropping characters. Never append an ellipsis or clip displayed information. The same rule covers JEI and EMI views.
- **Substance badges.** A badge shows the complete symbol of the substance. A long formula breaks into two lines at an element; it is never cut with an ellipsis.
- **Colours in code.** Every colour of a screen or renderer is a constant of `UiPalette.java`. Other client classes hold no colour literals.

The side controls use a compact unfolded face net around the front, with complete side and mode names on hover and in narration. `SideDiagram.LAYOUT` selects recommended `FACE_NET`, the two-row `COMPACT_GRID`, or a `STRIP`; all retain the same reserved screen area and the same forward/backward role controls. Automatic repeats the block's light-graphite ring, and Cube input/output use the same Emerald Green / Ember Red direction colours and opposite arrows.

<!-- check:gui-surfaces -->
| Screen surface | `UiPalette` | Palette constant |
| --- | --- | --- |
| Window background | `BACKGROUND` | `BASE` |
| Panel | `PANEL` | `SHADE` |
| Control surface | `SURFACE` | `BASE` |
| Recess, slot floor | `RECESS` | `WELL` |
| Border | `BORDER` | `PORT_METAL` |
| Lit edge | `HIGHLIGHT` | `HIGHLIGHT` |
| Slot edge | `SLOT_EDGE` | `PORT_LIGHT` |

## Project icon

The animated CurseForge listing logo (`artwork/listing/curseforge-logo.webp`, with a static hero frame at `artwork/listing/curseforge-logo.png`) is rendered directly from the shipped 3D models, Connected Glass panes, animated texture strips and `MachineRenderer` / `IndustrialModuleRenderer` working motion on a transparent 512 × 512 square canvas by `tools/generate_listing_logo.py`. Single-block (`1 × 1`) devices keep bold silhouettes and readable motion even at CurseForge's 48–64 px list thumbnails. `LISTING_LOGO` selects the active device with a one-line change:

- `chemical_processor` *(active)*: animated upgrade of the single-block Chemical Processor (`artwork/listing/chemical-processor.png`), with both violet reaction columns pumping animated liquid in opposite phase and the glowing shuttle gliding across the upper bridge.
- `material_synthesizer`: single-block Material Synthesizer firing a Leaf synthesis beam with traveling pulses while a faceted Mint Matrix Crystal materializes on the growth tray.
- `decomposer`: single-block Decomposer clamping its heavy steel crusher jaws onto a glowing sample crystal between animated Copper contact plates.
- `deep_extractor`: single-block Deep-Core Extractor plunging its steel bore bit into a pulsing Mint extraction beam between animated Mint coils.
- `dimensional_entangled_link`: single-block Dimensional Entangled Link showcasing its oversized animated front rift console and top 3D Blue+Primal vortex orb.
- `primal_reactor` / `energy_reactor`: full 5 × 5 × 5 isometric multiblock reactor renders with Connected Glass, active modules, converging beams and spinning gimbal cores (best suited for larger display slots).

`--all` writes every alternative under `artwork/listing/alternatives/` and updates the checksum record in `artwork/listing/rendered.json`. The `--check` mode uses only the standard library.

## Logo studies

The logo is project artwork for pages, listings and the README. It is not drawn on a block, an item or a screen of the mod.

- **Mark.** A block of 4 x 4 x 4 cubes in the isometric view, lit from the top left, outlined in `SEAM` and textured like the sprites. It is mostly steel (`STEEL`, `TRIM`) with small veins of eight raw materials. Four cubes are missing and float around the block: two leave it, with a trail that starts in their gap (decomposition), and two arrive, with a trail that ends heading into their gap (synthesis). A leaving cube comes from a vein of its own material; an arriving cube completes one.
- **Wordmark.** "ReMatter" in blocky letters whose strokes are two cells wide, extruded toward the lower right. The letters follow the same rules: steel with veins, six pieces missing, four leaving and two arriving.
- **Lockups.** Mark beside the wordmark, or above it.
- **Colour.** The eight crystal hues appear here as the materials they are named after: gold, copper, diamond, emerald, Silith, redstone, lapis and amethyst. This is the one place where a crystal hue appears without a crystal in a recipe. That is why the logo never appears on a block, an item or a screen.
- **Source.** `tools/generate_logo.py` writes the SVG files, the PNG renders and `artwork/logo/rendered.json`. `LOGO_LOOK` selects the steel block with veins (recommended), a patchwork of materials (`mosaic`) or layers of material (`strata`); `--all` writes the other looks under `artwork/logo/alternatives/` for comparison.

The illustrated logo study pairs a terrain block and blue crystal with custom outlined lettering. Copper marks the “Re” prefix. A loose glass voxel completes the final letter. The horizontal logo shows the blocks in flight. The square icon uses the seated pose to keep the silhouette legible at small sizes. Set `ICON_POSE` in `tools/generate_launch_logo.py` to switch the icon to the open pose. The artwork masters and exports live under `artwork/logo/launch/`.

## Who writes what

| Generator | Owns |
| --- | --- |
| `generate_family_assets.py` | sprites, models, block states and items of the Matter Drive, Terminal, Network Interface, Machine Port, cables, Reactor Casing and Glass, both industrial controllers, the Chemical Reactor and the six benches |
| `port_plates.py` (shared by the three generators around it) | the port plates of every device: plain face and plate per side and role, and the `rematter:port_plates` block state entry |
| `renderer_parts.py` (shared by the family and module generators) | moving hardware coordinates, generated Java constants and composition checks at rest and stroke ends |
| `generate_progression_assets.py` | Primal Converter and both Crystal Generators |
| `generate_passive_generator_assets.py` | the four passive generators (Thermal Gradient Generator, Photovoltaic Generator, Wind Generator + upper mast/nacelle parts, Resonance Generator + upper harmonic cage), their silhouette-matched compact port plates, recipes and advancements |
| `generate_energy_assets.py` | the three Energy Cube tiers, charge0–8 core models, tiered energy-preserving upgrade recipes (`energy_core` + previous tier), loot and recipe-book advancements |
| `generate_module_assets.py` | the five industrial modules |
| `generate_cell_models.py` | Cell Housing, Matter Cells and Primal Cells |
| `generate_cell_transfer_assets.py` | unpowered benchtop Cell Transfer Station, one empty source and one target bay, independent recipe, loot and recipe-book advancement |
| `generate_primal_assets.py` | Primal Ores, Primal Shard, Primal Crystal, Discovery Lens, Entangled Link |
| `generate_gui_assets.py` | GUI frames, icons and Integrated Dynamics read aspects |
| `generate_technical_sprites.py`, `generate_storage_sprites.py` | component, circuit, upgrade and guide icons from `artwork/components/` (`STRUCTURAL_BARS_LOOK` selects `bar_bundle` [recommended], `stepped_bars`, `hex_bars`, `truss_lattice`, or `twin_ibeam`; `NETHERITE_SHEATH_LOOK` selects `clamped_jacket` [recommended], `plate_shroud`, or `hex_collar`; `ENDER_CONDUCTOR_LOOK` selects `caged_resonator` [recommended], `tuning_fork`, or `bus_relay`; `UPGRADE_CHASSIS_LOOK` unifies all upgrades/modules on `cartridge_case` [recommended], `bevel_module`, or `dock_pack`; `CIRCUIT_LOOK` selects `ic_microchip` [recommended], `edge_pcb`, or `wafer_die`) |
| `generate_illustrated_icons.py` | Ice Matrix Crystal, Matrix Cluster, Matter Wrench (`WRENCH_LOOK`), Configuration Card (`CONFIGURATION_CARD_LOOK`), Security Card (`SECURITY_CARD_LOOK`: `shield_key` [recommended], `lock_badge`, `access_token`), Wireless Booster, Wireless Matter Terminal (`WIRELESS_TERMINAL_LOOK`), Energy Core (`ENERGY_CORE_LOOK`: `coil_core` [recommended], `capacitor_block`, `ring_core`), Portable Energy Cell (`PORTABLE_ENERGY_CELL_LOOK`: `upright_battery` [recommended], `twin_cell_pack`, `hex_capacitor`), Pressurized Canister (`CANISTER_LOOK`), Spectrometer Lens, Pressure Module and Parallel Upgrade icons (sharing `UPGRADE_CHASSIS_LOOK`), plus animated 16-frame late/endgame icons, hardened for cutout-safe 3D edges via `item_alpha.py`, with their checksums in `artwork/components/illustrated-rendered.json` |
| `generate_painted_icons.py` | deterministic cutout-safe 3D edge alpha normalization (`item_alpha.py`) of the immutable original painted item masters in `artwork/painted-icons/`, locked by SHA-256 in `artwork/painted-icon-sources.json` |
| `generate_component_assets.py`, `generate_advanced_material_icons.py`, `generate_metallurgy_assets.py`, `generate_device_assets.py` | item models, tags, recipes and definitions of the illustrated icons, tiered Pressurized Tanks, Pressurized Canisters, Portable Energy Cells and auxiliary devices |
| `quantum_devices.py` (via `generate_device_assets.py`) | Quantum Energy Controller, crystal and glass, Quantum Energy Connector and its six mounting directions |
| `generate_pipe_assets.py` | sprites (translucent steel-glass Fluid Pipes, opaque brushed-steel Gas Pipes, Mint/Steel inline Pipe Valve), 6-way modular blockstates, models, loot, recipes and advancements |

Run a generator without arguments to write its files and with `--check` to compare them. `tools/README.md` lists every command. After any visual change run:

```sh
python3 tools/check_visual_style.py
python3 tools/check_assets.py
```

`check_visual_style.py` holds a short list of documented exceptions, each with its reason. Add one only for a deliberate design decision, never to silence a finding.

## Adding something new

**A block.** 1. Write its recipe first. The Matrix Crystal in it is its hue; choose the crystal by what it stands for. 2. Add the block to "Carried by" in the crystal table, to `FAMILY` in `tools/machine_palette.py` and, for a machine, to `machineAccent`. 3. Describe its boxes and sprites in the generator of its family; reuse the casing sprites and the sealed or alcove body, and take its closed sides from `port_plates.py`. Decide in `PortSides.java` which sides can be a connection and add the device to the port table. Draw the accent parts in the crystal's value. 4. Give it an idle and an active state that differ only in lit parts. 5. Run the generator, the generator's `--check` and the style check.

**A material, component or tool item.** 1. Draw the icon as an SVG in `artwork/` in the style of the reference icons, or extend a painter. 2. Render it to `textures/item/` at 128 x 128 and pass it through `tools/item_alpha.py` for binary outer alpha. 3. Add the item to the generator that writes item models and definitions. 4. If its recipe holds a coloured crystal, give the drawing a facet in the crystal's value and add the item to the crystal table. 5. Run the style check; it verifies size, canvas use, binary outer alpha, outline and hue.

**A module or another mounted part.** 1. Decide what the player sees when it is mounted and draw those sprites first. 2. Build the item from the same boxes and sprites. 3. Put the crystal of its job into its recipe, show that crystal on the part and list the part in the crystal table.

**A recipe change.** Adding, removing or swapping a coloured crystal changes how the result looks. Change the sprites and the crystal table in the same change.

**A GUI icon.** 1. Draw it in the icon generator as a 16 x 16 white-ink glyph on the pixel grid, with strokes of the same weight as the existing set. 2. Reference it from the screen with a tint from `UiPalette`. 3. Add a tooltip if the button has no label.

**A substance.** 1. Give its definition the real symbol or formula. A material without a formula gets a short code of two or three capitals. 2. Check its badge in a picker: the full symbol is readable, on one line or two. 3. Do not add a colour for it in code; badge colours are derived from the substance.

**A colour.** Do not. If a new meaning needs one, add it to the palette module, to the Java palette and to the tables above in the same change, and say what it means.

## Review checklist

- [ ] The style check and every generator `--check` pass.
- [ ] No generated file was edited by hand; the generator or the SVG changed with it.
- [ ] New block sprites are 32 x 32 or 16 x 16, in palette colours, lit from the top left.
- [ ] New geometry is on the half-pixel grid and small detail is in the sprite.
- [ ] A new device is in the port table: its front is closed, a disabled side is plain casing, and its body draws no face that belongs to a port plate.
- [ ] A new item is either an illustrated 128 px icon or a block-style model, not a small sprite.
- [ ] Every coloured crystal of a recipe shows on its result in the exact value, and nothing wears a crystal hue without the crystal.
- [ ] Colour carries its meaning: crystal hue for what the recipe holds, status colours for status, the Primal signature for Primal, and nothing else.
- [ ] Lit parts are emissive, animations loop, and the item of a machine shows it switched on.
- [ ] Every new button and tab has an icon; an icon-only button has a tooltip; empty slots have a ghost.
- [ ] Compact controls use icons with full tooltips; all displayed text and substance symbols remain complete.
- [ ] Seen in the game next to an older block and an older icon, the new one belongs to the same set.
- [ ] Where the choice is a matter of taste, the change shows two or three alternatives with a recommendation, and switching between them is one constant.
