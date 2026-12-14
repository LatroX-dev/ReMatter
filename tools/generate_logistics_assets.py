#!/usr/bin/env python3
"""Generate textures, block models, item models, blockstates, loot tables and recipes for ReMatter's
Storage Bins (4 tiers), Fluid Pump, Charging Pad, and Matter Void."""
from __future__ import annotations

import argparse
import math
from pathlib import Path

from family_geometry import Box, mapped_uv
from family_palette import (BADGE, BADGE_LIGHT, BASE, CABLE_TIERS, COPPER, COPPER_DARK, COPPER_LIGHT,
                            HIGHLIGHT, IVORY, LED, PORT_DARK, PORT_LIGHT, PORT_METAL,
                            PRIMAL_BODY, PRIMAL_CORE, PRIMAL_CORE_SOFT, PRIMAL_DEEP,
                            PRIMAL_LIGHT, PRIMAL_VOID, SEAM, SHADE, STEEL, STEEL_DEEP, STEEL_SHADE,
                            TRIM, WELL, lighten, scale)
from family_sprites import PRIMAL_RING_CYCLE, Sprite, bolt
from generate_family_assets import CHASSIS, Family, HORIZONTAL, MODEL, NATURAL, ROTATION, chassis
from generated_files import GeneratedFiles
from machine_palette import RGB
import port_plates
from recipe_discovery import shaped_discovery
from work_sprites import strip

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "src/main/resources/assets/rematter"
DATA = ROOT / "src/main/resources/data/rematter"

BIN_TIERS = (
    ("storage_bin", "matter_cable", 1),
    ("reinforced_storage_bin", "reinforced_matter_cable", 2),
    ("resonant_storage_bin", "resonant_matter_cable", 3),
    ("primal_storage_bin", "primal_matter_cable", 4),
)


def _port_entry(sides, roles, default_role="automatic", casing="plain"):
    entry_sides = {}
    defaults = {}
    for side in sides:
        entry_sides[side] = {"disabled": f"rematter:block/port_{casing}_{side}_disabled"}
        for role in roles:
            entry_sides[side][role] = f"rematter:block/port_{casing}_{side}_{role}"
        defaults[side] = default_role
    return {"type": port_plates.TYPE, "default": defaults, "sides": entry_sides}


def _write_recipe(out, name, pattern, keys, *, count=1, recipe_type="minecraft:crafting_shaped", category="misc"):
    out.json(DATA / f"recipe/{name}.json", {
        "type": recipe_type, "category": category,
        "pattern": pattern, "key": keys,
        "result": {"id": f"rematter:{name}", "count": count},
    })
    out.json(DATA / f"advancement/recipes/{name}.json", shaped_discovery(name, pattern, keys))


def _write_loot(out, name):
    out.json(DATA / f"loot_table/blocks/{name}.json", {
        "type": "minecraft:block",
        "pools": [{"rolls": 1, "entries": [{"type": "minecraft:item", "name": f"rematter:{name}"}],
                   "conditions": [{"condition": "minecraft:survives_explosion"}]}],
    })


# -------------------------------------------------------------------------------------------------
# 1. Storage Bins (4 tiers, recessed 1px front showcase alcove, port_plain_* on left/right/back/top/bottom)
# -------------------------------------------------------------------------------------------------

def _storage_bin_front_sprite(cable_key, tier_num, frame=0):
    is_primal = tier_num == 4
    stripe = CABLE_TIERS[cable_key]["stripe"]
    stripe_hi = lighten(stripe, 0.24)
    stripe_lo = scale(stripe, 0.65)

    img = Sprite(fill=BASE)
    img.ring(0, 0, 32, 32, SEAM)
    img.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)

    # Top armored header bar (v=1..6) with recessed tier channel
    img.rect(1, 1, 31, 6, SHADE)
    img.row(1, 1, 31, HIGHLIGHT)
    img.row(5, 1, 31, SEAM)
    img.rect(3, 2, 29, 5, SEAM)
    if is_primal:
        shift = (frame * 24) // 16
        for i in range(24):
            x = 4 + i
            pos = (i - shift) % 24
            c = PRIMAL_CORE if pos == 0 else PRIMAL_CORE_SOFT if pos in (1, 23) else PRIMAL_RING_CYCLE[(pos * len(PRIMAL_RING_CYCLE)) // 24]
            img.px(x, 2, c)
            img.px(x, 3, PRIMAL_LIGHT if c in (PRIMAL_CORE, PRIMAL_CORE_SOFT) else PRIMAL_DEEP)
    else:
        img.row(2, 4, 28, stripe_hi)
        img.row(3, 4, 28, stripe)

    # Left & right vertical recessed frame posts (u=1..5 & u=27..31, v=6..26) with steel trim + tier accents
    for u0 in (1, 27):
        img.rect(u0, 6, u0 + 4, 26, BASE)
        img.bevel(u0, 6, u0 + 4, 26, HIGHLIGHT, SHADE)
        rail_x = u0 + 2 if u0 == 1 else u0 + 1
        img.col(rail_x, 7, 25, SEAM)
        if is_primal:
            for y in range(8, 24):
                pos = (y - frame) % 16
                c = PRIMAL_CORE_SOFT if pos == 0 else PRIMAL_RING_CYCLE[(pos * len(PRIMAL_RING_CYCLE)) // 16]
                img.px(rail_x, y, c)
        else:
            img.col(rail_x, 8, 24, stripe)
            img.px(rail_x, 8, stripe_hi)
            img.px(rail_x, 23, stripe_lo)
        bolt(img, u0 + 1, 7)
        bolt(img, u0 + 1, 23)

    # Recessed showcase bay backing (u=5..27, v=6..26) — dark non-distracting well for the 3D BER item & count
    img.rect(5, 6, 27, 26, WELL)
    img.bevel(5, 6, 27, 26, PORT_DARK, SEAM)
    img.rect(6, 7, 26, 25, WELL)
    # Subtle corner calibration ticks inside the recessed display well
    for tx, ty in ((7, 8), (24, 8), (7, 23), (24, 23)):
        img.px(tx, ty, STEEL_DEEP)

    # Bottom armored plinth (v=26..31) with tier stripe, static Violet emblem on Primal (S5), and Ivory tier pips
    img.rect(1, 26, 31, 31, SHADE)
    img.row(26, 1, 31, HIGHLIGHT)
    if is_primal:
        shift = (frame * 24) // 16
        for i in range(24):
            x = 4 + i
            pos = (i - shift) % 24
            c = PRIMAL_CORE_SOFT if pos == 0 else PRIMAL_RING_CYCLE[(pos * len(PRIMAL_RING_CYCLE)) // 24]
            img.px(x, 27, c)
        # Static Violet Matrix Crystal badge (exact RGB['violet'] for S5) + 4 Ivory pips
        img.rect(5, 28, 10, 30, RGB["violet"])
        img.rect(12, 28, 17, 30, BADGE)
        img.row(28, 12, 17, BADGE_LIGHT)
        for p in range(4):
            img.rect(19 + p * 2, 28, 20 + p * 2, 30, IVORY)
    else:
        img.row(27, 4, 28, stripe)
        img.rect(5, 28, 14, 30, BADGE)
        img.row(28, 5, 14, BADGE_LIGHT)
        for p in range(tier_num):
            img.rect(18 + p * 3, 28, 20 + p * 3, 30, IVORY)
    return img


def storage_bin_models(family):
    sprites = {}
    mcmeta = {}
    ports = _port_entry(("left", "right", "back", "top", "bottom"), ("automatic", "item_input", "item_output"))

    body = [
        Box("core", (0, 0, 1), (16, 16, 16)),
        Box("front_bottom", (0, 0, 0), (16, 3, 1)),
        Box("front_top", (0, 13, 0), (16, 16, 1)),
        Box("front_left", (13.5, 3, 0), (16, 13, 1)),
        Box("front_right", (0, 3, 0), (2.5, 13, 1)),
    ]

    def body_skin(box, face):
        if face == "north":
            return "front"
        return "inner"

    for stem, cable_key, tier_num in BIN_TIERS:
        front_name = f"{stem}_front"
        if tier_num == 4:
            sprites[front_name] = strip(_storage_bin_front_sprite(cable_key, tier_num, f) for f in range(16))
            mcmeta[front_name] = {"animation": {"frametime": 3, "interpolate": True}}
        else:
            sprites[front_name] = _storage_bin_front_sprite(cable_key, tier_num, 0)

        family.model(
            stem, "network",
            {"front": front_name, "inner": "casing_inner"},
            body, body_skin,
            context=body, particle=front_name,
            omit=("east", "west", "south", "up", "down"),
        )

        states = []
        for facing in HORIZONTAL:
            rot = ROTATION[facing]
            states.append({"when": {"facing": facing}, "apply": {"model": MODEL + stem, **rot}})
            states.append({"when": {"facing": facing}, "apply": {**ports, **rot}})
        family.blockstates[stem] = {"multipart": states}

        item_parts = [{"type": "minecraft:model", "model": MODEL + stem}]
        for m in port_plates.default_models(ports):
            item_parts.append({"type": "minecraft:model", "model": m})
        family.items[stem] = {"model": {"type": "minecraft:composite", "models": item_parts}}

    return sprites, mcmeta


# -------------------------------------------------------------------------------------------------
# 2. Fluid Pump (Open-front & open-top ReMatter alcove chassis with industrial vertical hydraulic
#    pump barrel, exposed piston rod, twin guide rods, overhead motor crown, discharge elbow pipe,
#    pressure accumulator drum, bottom strainer grate, and standard port_plain_* on L/R/B only)
# -------------------------------------------------------------------------------------------------

def fluid_pump_models(family):
    mint = RGB["mint"]
    mint_hi = lighten(mint, 0.36)
    mint_lo = scale(mint, 0.56)
    mint_dim = scale(mint, 0.32)

    # Classic ReMatter open-alcove front sprite (matches chassis_front: cheeks, Mint accent ledge, status bay, ivory plate)
    front = Sprite(fill=WELL)
    front.ring(0, 0, 32, 32, SEAM)
    for x, edge in ((1, (HIGHLIGHT, BASE, SHADE)), (28, (HIGHLIGHT, BASE, SHADE))):
        for offset, tone in enumerate(edge):
            front.col(x + offset, 1, 31, tone)
    front.row(1, 1, 4, HIGHLIGHT)
    front.row(1, 28, 31, HIGHLIGHT)
    # Mint crystal accent ledge along the front bench lip (y=3..4 -> v=24..26, exact RGB['mint'] for S5)
    front.rect(4, 24, 28, 26, mint)
    front.row(24, 4, 28, lighten(mint, 0.30))
    # Lower control strip & status lamp bay
    front.rect(4, 26, 28, 30, SHADE)
    front.rect(5, 26, 11, 30, WELL)
    for x in (13, 16):
        front.rect(x, 27, x + 2, 29, STEEL)
        front.row(27, x, x + 2, TRIM)
    front.rect(22, 27, 26, 29, TRIM)
    front.row(27, 22, 26, IVORY)
    front.row(30, 4, 28, BASE)

    # Heavy bolted dark sump manifold deck (pump_sump)
    sump = Sprite(fill=PORT_DARK)
    sump.ring(0, 0, 32, 32, SEAM)
    sump.bevel(1, 1, 31, 31, PORT_METAL, SEAM)
    for y in range(4, 28, 6):
        sump.row(y, 2, 30, STEEL_DEEP)
        sump.row(y + 1, 2, 30, SEAM)
    sump.rect(10, 10, 22, 22, COPPER_DARK)
    sump.ring(10, 10, 22, 22, COPPER)
    for bx, by in ((3, 3), (27, 3), (3, 27), (27, 27)):
        bolt(sump, bx, by)

    # Central hydraulic pump cylinder barrel & accumulator drum (machined steel + heavy copper pressure rings)
    barrel = Sprite(fill=STEEL_SHADE)
    barrel.ring(0, 0, 32, 32, SEAM)
    for x in range(1, 31):
        col = TRIM if x % 10 in (1, 2) else STEEL if x % 10 in (3, 4, 5) else STEEL_SHADE if x % 10 in (6, 7) else STEEL_DEEP
        barrel.col(x, 1, 31, col)
    for ry in (2, 10, 18, 26):
        barrel.rect(0, ry, 32, ry + 3, COPPER)
        barrel.row(ry, 0, 32, COPPER_LIGHT)
        barrel.row(ry + 2, 0, 32, COPPER_DARK)

    # Bright polished steel piston rod & vertical gantry guide stanchions
    steel = Sprite(fill=STEEL)
    for x in range(0, 32):
        col = TRIM if x % 4 == 0 else STEEL if x % 4 == 1 else STEEL_SHADE if x % 4 == 2 else STEEL_DEEP
        steel.col(x, 0, 32, col)
    for ry in (0, 8, 16, 24):
        steel.row(ry, 0, 32, TRIM)
        steel.row(ry + 7, 0, 32, SEAM)

    # Overhead cast-graphite hydraulic motor crown with steel cooling fins & copper band
    motor = Sprite(fill=BASE)
    motor.ring(0, 0, 32, 32, SEAM)
    motor.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    for x in range(3, 29, 4):
        motor.rect(x, 2, x + 2, 30, STEEL_SHADE)
        motor.col(x, 2, 30, TRIM)
        motor.col(x + 1, 2, 30, STEEL_DEEP)
    motor.rect(1, 13, 31, 18, COPPER)
    motor.row(13, 1, 31, COPPER_LIGHT)
    motor.row(17, 1, 31, COPPER_DARK)

    # Heavy machined copper pressure fittings (discharge elbow pipe & top actuator valve dome)
    copper = Sprite(fill=COPPER)
    copper.ring(0, 0, 32, 32, SEAM)
    copper.bevel(1, 1, 31, 31, COPPER_LIGHT, COPPER_DARK)
    for ry in (4, 12, 20, 28):
        copper.row(ry, 1, 31, COPPER_LIGHT)
        copper.row(ry + 2, 1, 31, COPPER_DARK)
    for rx in (7, 15, 23):
        copper.col(rx, 1, 31, STEEL_SHADE)
        copper.col(rx + 1, 1, 31, TRIM)

    # Bottom heavy riveted copper/steel fluid intake strainer plate (flush down face)
    bottom = Sprite(fill=BASE)
    bottom.ring(0, 0, 32, 32, SEAM)
    bottom.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    bottom.rect(5, 5, 27, 27, PORT_DARK)
    bottom.bevel(5, 5, 27, 27, PORT_LIGHT, SEAM)
    bottom.rect(7, 7, 25, 25, COPPER)
    bottom.bevel(7, 7, 25, 25, COPPER_LIGHT, COPPER_DARK)
    bottom.rect(9, 9, 23, 23, WELL)
    for g in (12, 15, 18):
        bottom.rect(9, g, 23, g + 2, STEEL_SHADE)
        bottom.row(g, 9, 23, TRIM)
        bottom.rect(g, 9, g + 2, 23, STEEL_SHADE)
    bottom.rect(14, 14, 18, 18, mint)
    for bx, by in ((3, 3), (27, 3), (3, 27), (27, 27)):
        bolt(bottom, bx, by)

    # Front hydraulic sight-column glass on pump_cylinder (x=6.5..9.5 -> u=13..19, y=6..10.5 -> v=11..20)
    col_idle = Sprite(fill=WELL)
    col_idle.ring(13, 11, 19, 20, SEAM)
    col_idle.rect(14, 12, 18, 19, WELL)
    col_idle.rect(15, 13, 17, 18, mint_dim)
    col_idle.rect(14, 18, 18, 19, mint_lo)

    def col_active_frame(f):
        s = Sprite(fill=WELL)
        s.ring(13, 11, 19, 20, SEAM)
        s.rect(14, 12, 18, 19, WELL)
        peak = 18 - (f % 7)
        for y in range(12, 19):
            d = min((y - peak) % 7, (peak - y) % 7)
            col = mint_hi if d == 0 else mint if d == 1 else mint_lo if d == 2 else mint_dim
            s.rect(14, y, 18, y + 1, col)
        s.col(14, 12, 19, mint_hi if f % 4 < 2 else mint)
        return s

    sprites = {
        "fluid_pump_front": front,
        "fluid_pump_sump": sump,
        "fluid_pump_barrel": barrel,
        "fluid_pump_steel": steel,
        "fluid_pump_motor": motor,
        "fluid_pump_copper": copper,
        "fluid_pump_bottom": bottom,
        "fluid_pump_column_idle": col_idle,
        "fluid_pump_column_active": strip(col_active_frame(f) for f in range(16)),
    }
    mcmeta = {
        "fluid_pump_column_active": {"animation": {"frametime": 2, "interpolate": True}},
    }

    # Open-front & open-top ReMatter bench chassis + unmistakable hydraulic piston pump showpiece (9 boxes, zero overlap!)
    pump_parts = [
        Box("pump_sump", (3, 4, 2), (13, 5.5, 9), flat=True),
        Box("pump_cylinder", (5.5, 5.5, 4), (10.5, 11, 9), flat=True),
        Box("piston_rod", (7, 11, 5.5), (9, 14, 7.5), flat=True),
        Box("guide_left", (12, 5.5, 4.5), (13.5, 14, 6), flat=True),
        Box("guide_right", (2.5, 5.5, 4.5), (4, 14, 6), flat=True),
        Box("motor_head", (2.5, 14, 4), (13.5, 15.5, 9.5), flat=True),
        Box("motor_dome", (5.5, 15.5, 5), (10.5, 16, 8.5), step=True, flat=True),
        Box("discharge_pipe", (10.5, 7.5, 6.5), (14, 9.5, 8.5), flat=True),
        Box("pressure_drum", (2.5, 5.5, 6.5), (5, 10.5, 9), flat=True),
    ]
    body = chassis() + pump_parts
    parts = [
        Box("status_light", (11, 1.5, 0.5), (13, 2.5, 1), step=True),
        Box("sight_column", (6.5, 6, 3.5), (9.5, 10.5, 4), step=True, flat=True),
    ]

    SHOW_MAT = {
        "pump_sump": "sump",
        "pump_cylinder": "barrel",
        "piston_rod": "steel",
        "guide_left": "steel",
        "guide_right": "steel",
        "motor_head": "motor",
        "motor_dome": "copper",
        "discharge_pipe": "copper",
        "pressure_drum": "barrel",
    }

    def body_skin(box, face):
        if box.name in CHASSIS:
            if face == "down" and box.on_boundary(face):
                return "bottom"
            if box.on_boundary(face):
                return {"north": "front", "up": "top"}.get(face, "inner")
            if face == "north":
                return "alcove" if box.name == "rear" else "front"
            if box.name == "skirt" or (box.name == "ledge" and face == "down"):
                return "inner"
            return "alcove"
        mat = SHOW_MAT[box.name]
        return mat, *mapped_uv(face, box.lo, box.hi, *NATURAL[face], (0, 0))

    # Standard ReMatter port_plain_* plates on Left, Right, Back ONLY (TOP is open pump head, BOTTOM is intake grate!)
    ports = _port_entry(("left", "right", "back"), ("automatic", "power", "fluid_output", "redstone"))
    drawn = family.model(
        "fluid_pump", "network",
        {"front": "fluid_pump_front", "top": "chassis_top", "alcove": "chassis_alcove",
         "inner": "casing_inner", "bottom": "fluid_pump_bottom",
         "sump": "fluid_pump_sump", "barrel": "fluid_pump_barrel",
         "steel": "fluid_pump_steel", "motor": "fluid_pump_motor", "copper": "fluid_pump_copper"},
        body, body_skin,
        context=body + parts, particle="fluid_pump_front",
        omit=("east", "west", "south"),
    )
    part_names = {}
    for state, emissive in (("idle", False), ("active", True)):
        lit = [Box(b.name, b.lo, b.hi, emissive=emissive, step=b.step, flat=b.flat) for b in parts]
        pname = f"fluid_pump_{state}_parts"
        shown = family.model(
            pname, "part",
            {"light": "light_mint" if emissive else "status_off", "col": f"fluid_pump_column_{state}"},
            lit, lambda b, f: "light" if b.name == "status_light" else "col", context=body + lit,
        )
        family.compose(f"fluid_pump {state}", drawn + shown)
        part_names[state] = pname

    states = []
    for facing in HORIZONTAL:
        rot = ROTATION[facing]
        states.append({"when": {"facing": facing}, "apply": {"model": MODEL + "fluid_pump", **rot}})
        states.append({"when": {"facing": facing, "active": "false"}, "apply": {"model": MODEL + part_names["idle"], **rot}})
        states.append({"when": {"facing": facing, "active": "true"}, "apply": {"model": MODEL + part_names["active"], **rot}})
        states.append({"when": {"facing": facing}, "apply": {**ports, **rot}})
    family.blockstates["fluid_pump"] = {"multipart": states}

    item_parts = [
        {"type": "minecraft:model", "model": MODEL + "fluid_pump"},
        {"type": "minecraft:model", "model": MODEL + part_names["active"]},
    ]
    for m in port_plates.default_models(ports):
        item_parts.append({"type": "minecraft:model", "model": m})
    family.items["fluid_pump"] = {"model": {"type": "minecraft:composite", "models": item_parts}}
    return sprites, mcmeta


# -------------------------------------------------------------------------------------------------
# 3. Charging Pad (4px-tall floor induction pad, Ember crystal, port_plain_bottom_* on bottom only)
# -------------------------------------------------------------------------------------------------

def charging_pad_models(family):
    ember = RGB["ember"]
    ember_hi = lighten(ember, 0.36)
    ember_lo = scale(ember, 0.56)
    ember_dim = scale(ember, 0.32)
    green = LED["green"]
    green_hi = lighten(green, 0.36)
    green_lo = scale(green, 0.56)

    # Slim 3px base side & front sprites (v=26..32 -> 6 texels high) + rim edge (v=25..26)
    front = Sprite(fill=BASE)
    front.ring(0, 26, 32, 32, SEAM)
    front.bevel(1, 27, 31, 31, HIGHLIGHT, SHADE)
    front.rect(10, 28, 22, 31, BADGE)
    front.row(28, 10, 22, BADGE_LIGHT)
    front.rect(4, 28, 8, 30, ember)
    front.rect(24, 28, 28, 30, ember)
    front.rect(1, 25, 31, 26, STEEL_SHADE)
    front.row(25, 1, 31, TRIM)

    side = Sprite(fill=BASE)
    side.ring(0, 26, 32, 32, SEAM)
    side.bevel(1, 27, 31, 31, HIGHLIGHT, SHADE)
    side.rect(4, 28, 28, 30, PORT_METAL)
    side.row(28, 4, 28, PORT_LIGHT)
    side.rect(1, 25, 31, 26, STEEL_SHADE)
    side.row(25, 1, 31, TRIM)

    top_rim = Sprite(fill=SHADE)
    top_rim.ring(0, 0, 32, 32, SEAM)
    top_rim.bevel(1, 1, 31, 31, STEEL, STEEL_DEEP)
    top_rim.rect(12, 1, 20, 3, COPPER)
    top_rim.row(1, 12, 20, COPPER_LIGHT)

    # Top induction coil pad (u=3..29, v=3..29 -> 26x26 texels)
    deck_idle = Sprite(fill=WELL)
    deck_idle.ring(3, 3, 29, 29, SEAM)
    deck_idle.bevel(4, 4, 28, 28, PORT_DARK, SEAM)
    deck_idle.ring(6, 6, 26, 26, COPPER_DARK)
    deck_idle.ring(9, 9, 23, 23, COPPER)
    deck_idle.ring(12, 12, 20, 20, ember_dim)
    deck_idle.rect(14, 14, 18, 18, ember)
    for cx, cy in ((5, 5), (25, 5), (5, 25), (25, 25)):
        deck_idle.rect(cx, cy, cx + 2, cy + 2, ember_lo)

    def deck_active_frame(f):
        s = Sprite(fill=WELL)
        s.ring(3, 3, 29, 29, SEAM)
        s.bevel(4, 4, 28, 28, STEEL_DEEP, SEAM)
        # Expanding concentric Emerald/Ember induction pulses radiating from the glowing Ember crystal core
        wave = (f * 10) / 16.0
        for y in range(5, 27):
            for x in range(5, 27):
                r = max(abs(x - 15.5), abs(y - 15.5))
                if r <= 2.2:
                    s.px(x, y, ember_hi if f % 8 < 4 else ember)
                elif r <= 3.6:
                    s.px(x, y, ember)
                elif abs(r - 5.5) < 0.8 or abs(r - 8.5) < 0.8:
                    d = min(abs(r - wave), abs(r - (wave + 10.0)), abs(r - (wave - 10.0)))
                    if d < 1.2:
                        s.px(x, y, green_hi)
                    elif d < 2.4:
                        s.px(x, y, green)
                    else:
                        s.px(x, y, COPPER if abs(r - 5.5) < 0.8 else COPPER_DARK)
                elif abs(r - 10.5) < 0.8:
                    s.px(x, y, green_lo if f % 4 < 2 else STEEL_DEEP)
        for cx, cy in ((5, 5), (25, 5), (5, 25), (25, 25)):
            s.rect(cx, cy, cx + 2, cy + 2, ember_hi if f % 4 < 2 else ember)
        return s

    sprites = {
        "charging_pad_front": front,
        "charging_pad_side": side,
        "charging_pad_rim": top_rim,
        "charging_pad_deck_idle": deck_idle,
        "charging_pad_deck_active": strip(deck_active_frame(f) for f in range(16)),
    }
    mcmeta = {
        "charging_pad_deck_active": {"animation": {"frametime": 2, "interpolate": True}},
    }

    body = [
        Box("base", (0, 0, 0), (16, 3, 16)),
        Box("rim", (0.5, 3, 0.5), (15.5, 3.5, 15.5), step=True),
    ]
    parts = [Box("coil_deck", (1.5, 3.5, 1.5), (14.5, 4, 14.5), step=True, flat=True)]

    def body_skin(box, face):
        if face == "up":
            return "rim"
        if face == "north" and box.name == "base":
            return "front"
        return "side"

    ports = _port_entry(("bottom",), ("automatic", "power", "item_input", "item_output", "redstone"))
    drawn = family.model(
        "charging_pad", "network",
        {"front": "charging_pad_front", "side": "charging_pad_side", "rim": "charging_pad_rim"},
        body, body_skin,
        context=body + parts, particle="charging_pad_rim",
        omit=("down",),
    )
    part_names = {}
    for state, emissive in (("idle", False), ("active", True)):
        lit = [Box(b.name, b.lo, b.hi, emissive=emissive, step=b.step, flat=True) for b in parts]
        pname = f"charging_pad_{state}_parts"
        shown = family.model(
            pname, "part", {"deck": f"charging_pad_deck_{state}", "edge": "charging_pad_side"},
            lit, lambda b, f: "deck" if f == "up" else "edge", context=body + lit,
        )
        family.compose(f"charging_pad {state}", drawn + shown)
        part_names[state] = pname

    states = []
    for facing in HORIZONTAL:
        rot = ROTATION[facing]
        states.append({"when": {"facing": facing}, "apply": {"model": MODEL + "charging_pad", **rot}})
        states.append({"when": {"facing": facing, "active": "false"}, "apply": {"model": MODEL + part_names["idle"], **rot}})
        states.append({"when": {"facing": facing, "active": "true"}, "apply": {"model": MODEL + part_names["active"], **rot}})
        states.append({"when": {"facing": facing}, "apply": {**ports, **rot}})
    family.blockstates["charging_pad"] = {"multipart": states}

    item_parts = [
        {"type": "minecraft:model", "model": MODEL + "charging_pad"},
        {"type": "minecraft:model", "model": MODEL + part_names["active"]},
    ]
    for m in port_plates.default_models(ports):
        item_parts.append({"type": "minecraft:model", "model": m})
    family.items["charging_pad"] = {"model": {"type": "minecraft:composite", "models": item_parts}}
    return sprites, mcmeta


# -------------------------------------------------------------------------------------------------
# 4. Matter Annihilator / Universal Void (16x16x16 dark graphite containment + animated Ember vortex)
# -------------------------------------------------------------------------------------------------

def matter_void_models(family):
    ember = RGB["ember"]
    ember_hi = lighten(ember, 0.36)
    ember_lo = scale(ember, 0.56)
    ember_dim = scale(ember, 0.30)

    front = Sprite(fill=BASE)
    front.ring(0, 0, 32, 32, SEAM)
    front.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    # Armored dark header & lower containment bezel with exact Ember crystal strips (S5)
    front.rect(1, 1, 31, 6, SHADE)
    front.row(1, 1, 31, HIGHLIGHT)
    front.row(5, 1, 31, SEAM)
    front.rect(4, 2, 28, 5, WELL)
    front.rect(5, 3, 27, 4, ember)
    for u0 in (1, 26):
        front.rect(u0, 6, u0 + 5, 26, PORT_DARK)
        front.bevel(u0, 6, u0 + 5, 26, PORT_METAL, SEAM)
        bolt(front, u0 + 1, 7)
        bolt(front, u0 + 1, 23)
        front.rect(u0 + 2, 11, u0 + 3, 21, ember_lo)
    front.rect(6, 6, 26, 26, WELL)
    front.rect(1, 26, 31, 31, SHADE)
    front.row(26, 1, 31, HIGHLIGHT)
    front.rect(10, 28, 22, 30, BADGE)
    front.row(28, 10, 22, BADGE_LIGHT)
    front.rect(3, 28, 8, 30, ember)
    front.rect(24, 28, 29, 30, ember)

    def vortex_frame(f):
        s = Sprite(fill=WELL)
        s.ring(6, 6, 26, 26, SEAM)
        s.bevel(7, 7, 25, 25, PORT_DARK, SEAM)
        # Inward-collapsing Ember containment singularity rings (16-frame smooth loop)
        phase = (f / 16.0) * 6.0
        for y in range(8, 24):
            for x in range(8, 24):
                dx = x - 15.5
                dy = y - 15.5
                r = math.hypot(dx, dy)
                if r < 1.8:
                    s.px(x, y, WELL)
                elif r < 3.0:
                    s.px(x, y, ember_hi if f % 4 < 2 else ember)
                elif r <= 7.8:
                    ring_val = (r + phase) % 4.0
                    if ring_val < 1.0:
                        s.px(x, y, ember)
                    elif ring_val < 2.0:
                        s.px(x, y, ember_lo)
                    elif ring_val < 3.0:
                        s.px(x, y, ember_dim)
                    else:
                        s.px(x, y, WELL)
                else:
                    s.px(x, y, WELL)
        return s

    sprites = {
        "matter_void_front": front,
        "matter_void_vortex": strip(vortex_frame(f) for f in range(16)),
    }
    mcmeta = {
        "matter_void_vortex": {"animation": {"frametime": 3, "interpolate": True}},
    }

    body = [
        Box("core", (0, 0, 1.5), (16, 16, 16)),
        Box("front_bottom", (0, 0, 0), (16, 3, 1.5)),
        Box("front_top", (0, 13, 0), (16, 16, 1.5)),
        Box("front_left", (13, 3, 0), (16, 13, 1.5)),
        Box("front_right", (0, 3, 0), (3, 13, 1.5)),
    ]
    parts = [Box("front_vortex", (3, 3, 1), (13, 13, 1.5), step=True, flat=True, emissive=True)]

    def body_skin(box, face):
        if face == "north" and box.on_boundary(face):
            return "front"
        return "inner"

    ports = _port_entry(("left", "right", "back", "top", "bottom"),
                        ("automatic", "item_input", "fluid_input", "chemical", "redstone"))
    drawn = family.model(
        "matter_void", "network",
        {"front": "matter_void_front", "inner": "casing_inner"},
        body, body_skin,
        context=body + parts, particle="matter_void_front",
        omit=("east", "west", "south", "up", "down"),
    )
    shown = family.model(
        "matter_void_vortex_parts", "part", {"vortex": "matter_void_vortex"},
        parts, lambda b, f: "vortex", context=body + parts,
    )
    family.compose("matter_void", drawn + shown)

    states = []
    for facing in HORIZONTAL:
        rot = ROTATION[facing]
        states.append({"when": {"facing": facing}, "apply": {"model": MODEL + "matter_void", **rot}})
        states.append({"when": {"facing": facing}, "apply": {"model": MODEL + "matter_void_vortex_parts", **rot}})
        states.append({"when": {"facing": facing}, "apply": {**ports, **rot}})
    family.blockstates["matter_void"] = {"multipart": states}

    item_parts = [
        {"type": "minecraft:model", "model": MODEL + "matter_void"},
        {"type": "minecraft:model", "model": MODEL + "matter_void_vortex_parts"},
    ]
    for m in port_plates.default_models(ports):
        item_parts.append({"type": "minecraft:model", "model": m})
    family.items["matter_void"] = {"model": {"type": "minecraft:composite", "models": item_parts}}
    return sprites, mcmeta


def generate(check=False):
    family = Family()
    sprites = {}
    mcmeta = {}

    for builder in (storage_bin_models, fluid_pump_models, charging_pad_models, matter_void_models):
        sp, mm = builder(family)
        sprites.update(sp)
        mcmeta.update(mm)

    out = GeneratedFiles(ROOT, check)
    for name, sprite in sprites.items():
        out.png(ASSETS / f"textures/block/{name}.png", sprite.width, sprite.height, sprite.pixel)
    for name, meta in mcmeta.items():
        out.json(ASSETS / f"textures/block/{name}.png.mcmeta", meta)
    for folder, files in (("models/block", family.models), ("blockstates", family.blockstates), ("items", family.items)):
        for name, value in files.items():
            out.json(ASSETS / folder / f"{name}.json", value)

    # Block recipes & loot tables
    block_recipes = (
        ("storage_bin", "minecraft:crafting_shaped", ["BGB", "ICI", "BKB"], {
            "B": "rematter:structural_bars", "G": "minecraft:glass",
            "I": "minecraft:iron_ingot", "C": "minecraft:chest",
            "K": "rematter:control_circuit"}),
        ("reinforced_storage_bin", "rematter:storage_bin_upgrade_shaped", ["RDR", "PBP", "RCR"], {
            "R": "rematter:rhevon_ingot", "D": "rematter:diamond_lattice",
            "P": "rematter:reinforced_item_pipe", "B": "rematter:storage_bin",
            "C": "rematter:control_circuit"}),
        ("resonant_storage_bin", "rematter:storage_bin_upgrade_shaped", ["OEO", "PBP", "ONO"], {
            "O": "rematter:optical_circuit", "E": "rematter:ender_conductor",
            "P": "rematter:resonant_item_pipe", "B": "rematter:reinforced_storage_bin",
            "N": "rematter:netherite_sheath"}),
        ("primal_storage_bin", "rematter:storage_bin_upgrade_shaped", ["QMQ", "PBP", "VCV"], {
            "Q": "rematter:resonant_circuit", "M": "rematter:primal_matrix_core",
            "P": "rematter:primal_item_pipe", "B": "rematter:resonant_storage_bin",
            "V": "rematter:violet_matrix_crystal", "C": "rematter:primal_crystal"}),
        ("fluid_pump", "minecraft:crafting_shaped", ["BMB", "PFP", "GCG"], {
            "B": "rematter:structural_bars", "M": "rematter:mint_matrix_crystal",
            "P": "rematter:fluid_pipe", "F": "rematter:machine_frame",
            "G": "rematter:rhevon_ingot", "C": "rematter:control_circuit"}),
        ("charging_pad", "minecraft:crafting_shaped", ["RKR", "MFM", "ECE"], {
            "R": "rematter:rhevon_ingot", "K": "rematter:energy_core",
            "M": "rematter:matter_cable", "F": "rematter:machine_frame",
            "E": "rematter:ember_matrix_crystal", "C": "rematter:control_circuit"}),
        ("matter_void", "minecraft:crafting_shaped", ["BOB", "EFE", "BCB"], {
            "B": "rematter:structural_bars", "O": "minecraft:obsidian",
            "E": "rematter:ember_matrix_crystal", "F": "rematter:machine_frame",
            "C": "rematter:control_circuit"}),
    )
    for name, rtype, pat, keys in block_recipes:
        _write_recipe(out, name, pat, keys, recipe_type=rtype)
        _write_loot(out, name)

    print(f"{'Verified' if check else 'Generated'} {out.count} logistics & utility files; "
          f"{len(sprites)} sprites, {len(family.models)} block models")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    generate(parser.parse_args().check)
