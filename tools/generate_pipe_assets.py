#!/usr/bin/env python3
"""Generate textures, 6-way modular block models, item models, blockstates, loot tables and recipes
for ReMatter's Fluid Pipes (4 tiers), Gas Pipes (4 tiers), Item Pipes (4 tiers), and inline Pipe Valve."""
from pathlib import Path
import argparse

from family_geometry import Box, ROTATION, build, check_boxes, mapped_uv, number
from family_palette import (BASE, CABLE_TIERS, COPPER, COPPER_LIGHT, HIGHLIGHT, IVORY, JACKET, LED,
                            PORT_DARK, PORT_ENERGY_INPUT, PORT_ENERGY_OUTPUT, PORT_LIGHT, PORT_METAL,
                            PRIMAL_BODY, PRIMAL_CORE, PRIMAL_CORE_SOFT, PRIMAL_DEEP, PRIMAL_LIGHT,
                            SEAM, SHADE, STEEL, STEEL_DEEP, STEEL_SHADE, TRIM, WELL, lighten, scale)
from family_sprites import CLEAR, PRIMAL_RING_CYCLE, Sprite, bolt
from generate_family_assets import Family
from generated_files import GeneratedFiles
from machine_palette import RGB
from recipe_discovery import shaped_discovery
from work_sprites import strip

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "src/main/resources/assets/rematter"
DATA = ROOT / "src/main/resources/data/rematter"

PIPE_TIERS = (
    ("basic", "", "matter_cable", 1),
    ("reinforced", "reinforced_", "reinforced_matter_cable", 2),
    ("resonant", "resonant_", "resonant_matter_cable", 3),
    ("primal", "primal_", "primal_matter_cable", 4),
)

SIDE_ROTATIONS = {
    "north": {},
    "east": {"y": 90},
    "south": {"y": 180},
    "west": {"y": 270},
    "up": {"x": 270},
    "down": {"x": 90},
}

PIPE_ITEM_DISPLAY = {
    "gui": {"rotation": [30, 225, 0], "translation": [0, 0, 0], "scale": [0.76, 0.76, 0.76]},
    "ground": {"rotation": [0, 0, 0], "translation": [0, 3, 0], "scale": [0.35, 0.35, 0.35]},
    "fixed": {"rotation": [0, 180, 0], "translation": [0, 0, 0], "scale": [0.60, 0.60, 0.60]},
    "thirdperson_righthand": {"rotation": [75, 45, 0], "translation": [0, 2.5, 0], "scale": [0.42, 0.42, 0.42]},
    "firstperson_righthand": {"rotation": [0, 45, 0], "translation": [0, 1.5, 0], "scale": [0.45, 0.45, 0.45]},
    "firstperson_lefthand": {"rotation": [0, 225, 0], "translation": [0, 1.5, 0], "scale": [0.45, 0.45, 0.45]},
}


def _pipe_uv_skin(box, face, key):
    """Map u along +z (pipe axis) and v across, 2 texels per model pixel."""
    if face in ("north", "south"):
        u_axis = "-x" if face == "north" else "+x"
        origin = (int(round((16 - box.hi[0] if face == "north" else box.lo[0]) * 2)),
                  int(round((16 - box.hi[1]) * 2)))
        return (key, *mapped_uv(face, box.lo, box.hi, u_axis, "-y", origin))
    across = {"east": "-y", "west": "-y", "up": "+x", "down": "+x"}[face]
    v_origin = int(round((16 - box.hi[1]) * 2)) if face in ("east", "west") else int(round(box.lo[0] * 2))
    # Dedicated compact flange band at u=29..32 (1.5 px = 3 texels); straight shafts flow uninterrupted on u=0..11!
    u_origin = 29 if box.name.startswith("flange") else int(round(box.lo[2] * 2))
    return (key, *mapped_uv(face, box.lo, box.hi, "+z", across, (u_origin, v_origin)))


def _primal_rail_color(idx, frame, length=16):
    pos = (idx - frame) % length
    if pos == 0:
        return PRIMAL_CORE_SOFT
    if pos in (1, length - 1):
        return PRIMAL_LIGHT
    return PRIMAL_RING_CYCLE[(pos * len(PRIMAL_RING_CYCLE)) // length]


def _fluid_pipe_sprites(stem, cable_key, tier_num):
    """Clear glass 4x4 fluid pipe showing real flowing liquid inside, framed along all edges in the Tier Color (animated Primal shimmer for Tier 4)."""
    is_primal = tier_num == 4
    tier_rgb = CABLE_TIERS[cable_key]["stripe"]
    tier_hi = lighten(tier_rgb, 0.28)
    tier_lo = scale(tier_rgb, 0.62)
    glass_tint = (*STEEL, 44)
    glass_glint = (*TRIM, 115)

    def make_body(frame=0):
        body = Sprite(fill=CLEAR)
        body.rect(0, 13, 32, 19, glass_tint)
        body.row(15, 2, 10, glass_glint)
        body.row(16, 2, 10, glass_glint)
        body.row(15, 18, 26, glass_glint)
        body.row(16, 18, 26, glass_glint)
        if is_primal:
            for x in range(32):
                body.px(x, 12, _primal_rail_color(x, frame, 16))
                body.px(x, 19, _primal_rail_color(x + 8, frame, 16))
        else:
            body.row(12, 0, 32, tier_hi)
            body.row(19, 0, 32, tier_rgb)
        body.rect(29, 10, 32, 22, BASE)
        body.ring(29, 10, 32, 22, SEAM)
        if is_primal:
            for y in range(11, 21):
                c = _primal_rail_color(y, frame, 10)
                body.px(29, y, PRIMAL_LIGHT if c == PRIMAL_CORE_SOFT else c)
                body.px(30, y, c)
        else:
            body.col(29, 11, 21, tier_hi)
            body.col(30, 11, 21, tier_rgb)
        body.col(31, 11, 21, SHADE)
        return body

    def make_hub(frame=0):
        hub = Sprite(fill=CLEAR)
        hub.rect(12, 12, 20, 20, glass_tint)
        hub.row(13, 13, 19, glass_glint)
        hub.col(13, 13, 19, glass_glint)
        if is_primal:
            for x in range(11, 21):
                hub.px(x, 11, _primal_rail_color(x, frame, 10))
                hub.px(x, 20, _primal_rail_color(x + 5, frame, 10))
            for y in range(12, 20):
                hub.px(11, y, _primal_rail_color(y, frame, 10))
                hub.px(20, y, _primal_rail_color(y + 5, frame, 10))
        else:
            hub.ring(11, 11, 21, 21, tier_rgb)
            hub.row(11, 11, 20, tier_hi)
            hub.col(11, 11, 20, tier_hi)
            hub.row(20, 12, 21, tier_lo)
            hub.col(20, 12, 21, tier_lo)
        for cx, cy in ((11, 11), (20, 11), (11, 20), (20, 20)):
            hub.px(cx, cy, SEAM)
        hub.ring(10, 10, 22, 22, SEAM)
        return hub

    def make_mode_collar(col, frame=0):
        c_hi = lighten(col, 0.30)
        s = make_body(frame)
        s.rect(29, 10, 32, 22, BASE)
        s.ring(29, 10, 32, 22, SEAM)
        s.col(29, 11, 21, col)
        s.col(30, 11, 21, c_hi)
        s.col(31, 11, 21, PRIMAL_BODY if is_primal else tier_rgb)
        return s

    if is_primal:
        return {
            stem: strip(make_body(f) for f in range(16)),
            f"{stem}_hub": strip(make_hub(f) for f in range(16)),
            f"{stem}_extract": strip(make_mode_collar(PORT_ENERGY_OUTPUT, f) for f in range(16)),
            f"{stem}_insert": strip(make_mode_collar(PORT_ENERGY_INPUT, f) for f in range(16)),
        }
    return {
        stem: make_body(0),
        f"{stem}_hub": make_hub(0),
        f"{stem}_extract": make_mode_collar(PORT_ENERGY_OUTPUT, 0),
        f"{stem}_insert": make_mode_collar(PORT_ENERGY_INPUT, 0),
    }


def _gas_pipe_sprites(stem, cable_key, tier_num):
    """Opaque sealed 4x4 gas pipe — identical silhouette & Tier Color edges to Fluid Pipe (animated Primal shimmer for Tier 4)."""
    is_primal = tier_num == 4
    tier_rgb = CABLE_TIERS[cable_key]["stripe"]
    tier_hi = lighten(tier_rgb, 0.28)
    tier_lo = scale(tier_rgb, 0.62)

    def make_body(frame=0):
        body = Sprite(fill=BASE)
        body.rect(0, 13, 32, 19, STEEL_SHADE)
        body.row(13, 0, 32, SEAM)
        body.row(14, 0, 32, STEEL)
        body.row(15, 0, 32, TRIM)
        body.row(16, 0, 32, TRIM)
        body.row(17, 0, 32, STEEL)
        body.row(18, 0, 32, SEAM)
        if is_primal:
            for x in range(32):
                body.px(x, 12, _primal_rail_color(x, frame, 16))
                body.px(x, 19, _primal_rail_color(x + 8, frame, 16))
        else:
            body.row(12, 0, 32, tier_hi)
            body.row(19, 0, 32, tier_rgb)
        body.rect(29, 10, 32, 22, BASE)
        body.ring(29, 10, 32, 22, SEAM)
        if is_primal:
            for y in range(11, 21):
                c = _primal_rail_color(y, frame, 10)
                body.px(29, y, PRIMAL_LIGHT if c == PRIMAL_CORE_SOFT else c)
                body.px(30, y, c)
        else:
            body.col(29, 11, 21, tier_hi)
            body.col(30, 11, 21, tier_rgb)
        body.col(31, 11, 21, SHADE)
        return body

    def make_hub(frame=0):
        hub = Sprite(fill=BASE)
        hub.rect(12, 12, 20, 20, SEAM)
        hub.rect(13, 13, 19, 19, STEEL_SHADE)
        hub.bevel(13, 13, 19, 19, TRIM, STEEL_DEEP)
        hub.rect(14, 14, 18, 18, STEEL)
        if is_primal:
            for x in range(11, 21):
                hub.px(x, 11, _primal_rail_color(x, frame, 10))
                hub.px(x, 20, _primal_rail_color(x + 5, frame, 10))
            for y in range(12, 20):
                hub.px(11, y, _primal_rail_color(y, frame, 10))
                hub.px(20, y, _primal_rail_color(y + 5, frame, 10))
        else:
            hub.ring(11, 11, 21, 21, tier_rgb)
            hub.row(11, 11, 20, tier_hi)
            hub.col(11, 11, 20, tier_hi)
            hub.row(20, 12, 21, tier_lo)
            hub.col(20, 12, 21, tier_lo)
        hub.ring(10, 10, 22, 22, SEAM)
        return hub

    def make_mode_collar(col, frame=0):
        c_hi = lighten(col, 0.30)
        s = make_body(frame)
        s.rect(29, 10, 32, 22, BASE)
        s.ring(29, 10, 32, 22, SEAM)
        s.col(29, 11, 21, col)
        s.col(30, 11, 21, c_hi)
        s.col(31, 11, 21, PRIMAL_BODY if is_primal else tier_rgb)
        return s

    if is_primal:
        return {
            stem: strip(make_body(f) for f in range(16)),
            f"{stem}_hub": strip(make_hub(f) for f in range(16)),
            f"{stem}_extract": strip(make_mode_collar(PORT_ENERGY_OUTPUT, f) for f in range(16)),
            f"{stem}_insert": strip(make_mode_collar(PORT_ENERGY_INPUT, f) for f in range(16)),
        }
    return {
        stem: make_body(0),
        f"{stem}_hub": make_hub(0),
        f"{stem}_extract": make_mode_collar(PORT_ENERGY_OUTPUT, 0),
        f"{stem}_insert": make_mode_collar(PORT_ENERGY_INPUT, 0),
    }


def _item_pipe_sprites(stem, cable_key, tier_num):
    """Transparent pneumatic 4x4 item-conveyor tube: clear borosilicate viewing bays between machined steel guide ribs,
    segmented dark-graphite/tier outer rails, and riveted steel corner hubs — clearly distinct from smooth glass Fluid Pipes."""
    is_primal = tier_num == 4
    tier_rgb = CABLE_TIERS[cable_key]["stripe"]
    tier_hi = lighten(tier_rgb, 0.28)
    tier_lo = scale(tier_rgb, 0.62)
    glass_tint = (*STEEL, 34)
    glass_glint = (*TRIM, 96)
    ribs = (3, 11, 19, 27)

    def make_body(frame=0):
        body = Sprite(fill=CLEAR)
        # Clear viewing glass center between machined steel cross-ribs
        body.rect(0, 13, 29, 19, glass_tint)
        for bx in (5, 13, 21):
            body.px(bx, 14, glass_glint)
            body.px(bx + 1, 14, glass_glint)
            body.px(bx + 1, 15, glass_glint)
            body.px(bx + 2, 15, glass_glint)
        # Periodic opaque steel guide-ring ribs framing each pneumatic bay (distinct silhouette vs smooth Fluid Pipe)
        for rx in ribs:
            body.col(rx, 13, 19, STEEL_SHADE)
            body.px(rx, 14, TRIM)
            body.px(rx, 15, STEEL)
            body.px(rx, 18, STEEL_DEEP)
        # Segmented mechanical outer rails: dark gunmetal clamp collars at ribs + tier-colored guide segments between
        for x in range(29):
            if x in ribs or (x - 1) in ribs:
                body.px(x, 12, STEEL if x in ribs else PORT_METAL)
                body.px(x, 19, STEEL_DEEP if x in ribs else PORT_DARK)
            elif is_primal:
                body.px(x, 12, _primal_rail_color(x, frame, 16))
                body.px(x, 19, _primal_rail_color(x + 8, frame, 16))
            else:
                body.px(x, 12, tier_hi)
                body.px(x, 19, tier_rgb)
        # Compact steel+graphite device flange at u=29..32
        body.rect(29, 10, 32, 22, BASE)
        body.ring(29, 10, 32, 22, SEAM)
        if is_primal:
            for y in range(11, 21):
                c = _primal_rail_color(y, frame, 10)
                body.px(29, y, STEEL if y in (11, 15, 16, 20) else c)
                body.px(30, y, c)
        else:
            body.col(29, 11, 21, STEEL)
            body.col(30, 11, 21, tier_rgb)
            body.px(30, 11, tier_hi)
            body.px(30, 20, tier_lo)
        body.col(31, 11, 21, SHADE)
        return body

    def make_hub(frame=0):
        hub = Sprite(fill=CLEAR)
        # Clear center inspection window inside riveted mechanical hub frame
        hub.rect(12, 12, 20, 20, glass_tint)
        hub.px(13, 13, glass_glint)
        hub.px(14, 13, glass_glint)
        hub.px(13, 14, glass_glint)
        # Inner tier-colored collar ring
        if is_primal:
            for x in range(11, 21):
                hub.px(x, 11, _primal_rail_color(x, frame, 10))
                hub.px(x, 20, _primal_rail_color(x + 5, frame, 10))
            for y in range(12, 20):
                hub.px(11, y, _primal_rail_color(y, frame, 10))
                hub.px(20, y, _primal_rail_color(y + 5, frame, 10))
        else:
            hub.ring(11, 11, 21, 21, tier_rgb)
            hub.row(11, 12, 20, tier_hi)
            hub.col(11, 12, 20, tier_hi)
            hub.row(20, 12, 20, tier_lo)
            hub.col(20, 12, 20, tier_lo)
        # Heavy brushed-steel outer corner brackets (2x2 plates at each corner — unmistakable vs Fluid Pipe)
        hub.ring(10, 10, 22, 22, SEAM)
        for cx, cy in ((10, 10), (20, 10), (10, 20), (20, 20)):
            hub.rect(cx, cy, cx + 2, cy + 2, STEEL_SHADE)
            hub.px(cx, cy, TRIM if cx == 10 and cy == 10 else STEEL)
            hub.px(cx + 1, cy + 1, STEEL_DEEP)
        return hub

    def make_mode_collar(col, frame=0):
        c_hi = lighten(col, 0.30)
        s = make_body(frame)
        s.rect(29, 10, 32, 22, BASE)
        s.ring(29, 10, 32, 22, SEAM)
        s.col(29, 11, 21, col)
        s.col(30, 11, 21, c_hi)
        s.col(31, 11, 21, PRIMAL_BODY if is_primal else tier_rgb)
        return s

    if is_primal:
        return {
            stem: strip(make_body(f) for f in range(16)),
            f"{stem}_hub": strip(make_hub(f) for f in range(16)),
            f"{stem}_extract": strip(make_mode_collar(PORT_ENERGY_OUTPUT, f) for f in range(16)),
            f"{stem}_insert": strip(make_mode_collar(PORT_ENERGY_INPUT, f) for f in range(16)),
        }
    return {
        stem: make_body(0),
        f"{stem}_hub": make_hub(0),
        f"{stem}_extract": make_mode_collar(PORT_ENERGY_OUTPUT, 0),
        f"{stem}_insert": make_mode_collar(PORT_ENERGY_INPUT, 0),
    }


def _pipe_adapter_plate_sprite(accent_col, accent_hi):
    """Unmistakable 8x8 machined steel connector adapter flange (face u=8..24,v=8..24; rim u=0..3,v=8..24)."""
    s = Sprite(fill=PORT_DARK)
    # 8x8 front/back mounting plate (u=8..24, v=8..24)
    s.rect(8, 8, 24, 24, BASE)
    s.ring(8, 8, 24, 24, SEAM)
    s.bevel(9, 9, 23, 23, HIGHLIGHT, SHADE)
    # Corner mounting bolts
    for cx, cy in ((9, 9), (21, 9), (9, 21), (21, 21)):
        s.rect(cx, cy, cx + 2, cy + 2, STEEL_SHADE)
        s.px(cx, cy, TRIM)
        s.px(cx + 1, cy + 1, STEEL_DEEP)
    # Crisp role-colored collar ring around pipe entry
    s.rect(11, 11, 21, 21, WELL)
    s.ring(11, 11, 21, 21, accent_col)
    s.row(11, 12, 20, accent_hi)
    s.col(11, 12, 20, accent_hi)
    s.ring(12, 12, 20, 20, SEAM)
    # 1.5 px armored outer rim (u=0..3, v=8..24) with bold glowing side status band
    s.rect(0, 8, 3, 24, BASE)
    s.col(0, 8, 24, SEAM)
    s.col(1, 9, 23, accent_col)
    s.col(2, 9, 23, accent_hi)
    s.px(1, 8, STEEL)
    s.px(2, 8, STEEL_DEEP)
    s.px(1, 23, STEEL)
    s.px(2, 23, STEEL_DEEP)
    return s


def _pipe_models(family, item_models, stem, medium_kind):
    """Build sleek 4x4 modular pipe models (seamless straight runs + compact 5x5 junctions + 6x6x1.5 flanges)."""
    hub_box = [Box("hub", (5.5, 5.5, 5.5), (10.5, 10.5, 10.5))]
    straight_z = [Box("straight", (6, 6, 5.5), (10, 10, 10.5))]

    # Compact 5x5 junction node (corners, T-junctions, crosses, end-caps, standalone)
    family.model(f"{stem}_center", "network", {"hub": f"{stem}_hub"}, hub_box,
                 lambda b, f: _pipe_uv_skin(b, f, "hub"), context=hub_box, particle=stem)

    # Seamless 4x4 straight core (matches arm_pipe z=0..5.5 & z=10.5..16 with zero step & zero overlap!)
    family.model(f"{stem}_straight", "network", {"pipe": stem}, straight_z,
                 lambda b, f: _pipe_uv_skin(b, f, "pipe"),
                 context=straight_z + [Box("n", (6, 6, 0), (10, 10, 5.5)), Box("s", (6, 6, 10.5), (10, 10, 16))],
                 particle=stem)

    # Pipe-to-pipe 4x4 arm (north -Z, 0..5.5)
    pipe_arm = [Box("shaft", (6, 6, 0), (10, 10, 5.5))]
    family.model(f"{stem}_arm_pipe", "network", {"pipe": stem}, pipe_arm,
                 lambda b, f: _pipe_uv_skin(b, f, "pipe"), context=pipe_arm + hub_box, particle=stem)

    # Compact 6x6x1.5 device flange for plain Auto connections; unmistakable stepped 8x8 Adapter Flange
    # + 6x6 mode collar for Extract (Ember), Insert (Emerald), and Configured Auto (Steel/Copper/Ivory)!
    normal_arm = [Box("flange", (5, 5, 0), (11, 11, 1.5)), Box("shaft", (6, 6, 1.5), (10, 10, 5.5))]
    family.model(f"{stem}_arm_normal", "network", {"pipe": stem, "hub": f"{stem}_hub"}, normal_arm,
                 lambda b, f: _pipe_uv_skin(b, f, "hub" if b.name == "flange" and f in ("north", "south") else "pipe"),
                 context=normal_arm + hub_box, particle=stem)

    for mode, pipe_tex, plate_tex in (
        ("extract", f"{stem}_extract", "pipe_adapter_extract"),
        ("insert", f"{stem}_insert", "pipe_adapter_insert"),
        ("configured", stem, "pipe_adapter_configured"),
    ):
        adapter_plate = Box("adapter_plate", (4, 4, 0), (12, 12, 1.5))
        collar = Box("flange_collar", (5, 5, 1.5), (11, 11, 2.5))
        shaft = Box("shaft", (6, 6, 2.5), (10, 10, 5.5))
        arm = [adapter_plate, collar, shaft]
        family.model(
            f"{stem}_arm_{mode}", "network",
            {"pipe": pipe_tex, "plate": plate_tex},
            arm,
            lambda b, f: _pipe_uv_skin(b, f, "plate" if b.name == "adapter_plate" else "pipe"),
            context=arm + hub_box, particle=stem,
        )

    # Dynamic rematter:transport_pipe blockstate: derives straight-run vs junction + exact arm mode from ModelData
    family.blockstates[stem] = {
        "multipart": [
            {
                "apply": {
                    "type": "rematter:transport_pipe",
                    "center": {"model": f"rematter:block/{stem}_center"},
                    "straight": {"model": f"rematter:block/{stem}_straight"},
                    "arm_pipe": {"model": f"rematter:block/{stem}_arm_pipe"},
                    "arm_normal": {"model": f"rematter:block/{stem}_arm_normal"},
                    "arm_extract": {"model": f"rematter:block/{stem}_arm_extract"},
                    "arm_insert": {"model": f"rematter:block/{stem}_arm_insert"},
                    "arm_configured": {"model": f"rematter:block/{stem}_arm_configured"},
                }
            }
        ]
    }

    # Sleek straight 4x4 item model with compact end collars (clean, matching Matter Cable!)
    item_boxes = [
        Box("flange_n", (5, 5, 0), (11, 11, 1.5)),
        Box("shaft", (6, 6, 1.5), (10, 10, 14.5)),
        Box("flange_s", (5, 5, 14.5), (11, 11, 16)),
    ]
    check_boxes(f"{stem} item", item_boxes)
    elements = build(item_boxes,
                     lambda b, f: _pipe_uv_skin(b, f, "hub" if b.name.startswith("flange") and f in ("north", "south") else "pipe"),
                     item_boxes)
    for el in elements:
        el["name"] = el["name"].split("@")[0]
        for face_data in el["faces"].values():
            face_data.pop("cullface", None)
    item_models[stem] = {
        "parent": "minecraft:block/block",
        "display": PIPE_ITEM_DISPLAY,
        "textures": {"particle": f"rematter:block/{stem}", "pipe": f"rematter:block/{stem}", "hub": f"rematter:block/{stem}_hub"},
        "elements": elements,
    }
    family.items[stem] = {"model": {"type": "minecraft:model", "model": f"rematter:item/{stem}"}}


# -------------------------------------------------------------------------------------------------
# Pipe Valve (Inline axial fluid & gas gate valve — Mint crystal + Steel wheel housing)
# -------------------------------------------------------------------------------------------------

def _valve_end_plate(inner_col, hi_col, ring_col=None):
    end = Sprite(fill=STEEL_SHADE)
    end.ring(0, 0, 32, 32, SEAM)
    end.bevel(1, 1, 31, 31, TRIM, STEEL_DEEP)
    end.rect(7, 7, 25, 25, BASE)
    end.ring(7, 7, 25, 25, SEAM)
    end.bevel(8, 8, 24, 24, HIGHLIGHT, SHADE)
    for bx, by in ((9, 9), (21, 9), (9, 21), (21, 21)):
        bolt(end, bx, by)
    end.rect(10, 10, 22, 22, STEEL)
    end.ring(10, 10, 22, 22, SEAM)
    end.bevel(11, 11, 21, 21, TRIM, STEEL_DEEP)
    if ring_col is not None:
        end.ring(11, 11, 21, 21, ring_col)
    end.rect(12, 12, 20, 20, WELL)
    end.rect(14, 14, 18, 18, inner_col)
    end.rect(15, 15, 17, 17, hi_col)
    return end


def _valve_side_sprite(oneway):
    mint = RGB["mint"]
    green = PORT_ENERGY_INPUT
    red = PORT_ENERGY_OUTPUT
    side = Sprite(fill=STEEL_SHADE)
    side.ring(0, 0, 32, 32, SEAM)
    # Heavy machined steel pipe collars at both ends (u=0..4 & u=28..32)
    for u0, u1, is_out in ((0, 4, True), (28, 32, False)):
        side.rect(u0, 10, u1, 22, STEEL)
        side.ring(u0, 10, u1, 22, SEAM)
        side.bevel(u0 + 1, 11, u1 - 1, 21, TRIM, STEEL_DEEP)
        if oneway:
            col = red if is_out else green
            cx = u0 + 1 if is_out else u1 - 2
            side.rect(cx, 12, cx + 1, 20, col)
    # Valve gate shoulders (u=4..8 & u=24..28) in dark graphite with steel bolts + Ivory/Mint indicator
    for u0, u1, is_out in ((4, 8, True), (24, 28, False)):
        side.rect(u0, 8, u1, 24, BASE)
        side.ring(u0, 8, u1, 24, SEAM)
        side.bevel(u0 + 1, 9, u1 - 1, 23, HIGHLIGHT, SHADE)
        if oneway:
            col = red if is_out else green
            side.rect(u0 + 1, 10, u0 + 3, 12, col)
            side.rect(u0 + 1, 20, u0 + 3, 22, col)
        else:
            side.rect(u0 + 1, 10, u0 + 3, 12, mint)
            side.rect(u0 + 1, 20, u0 + 3, 22, mint)
    # Top/bottom brushed steel actuator rails with central mechanical valve wheel boss
    for v0 in (8, 22):
        side.rect(8, v0, 24, v0 + 2, STEEL)
        side.row(v0, 8, 24, TRIM if v0 == 8 else STEEL_SHADE)
        side.row(v0 + 1, 8, 24, STEEL_DEEP)
        side.rect(14, v0, 18, v0 + 2, COPPER)
    return side


def _valve_disp_frame(oneway, open_state, frame=None):
    mint = RGB["mint"]
    mint_hi = lighten(mint, 0.36)
    mint_bright = lighten(mint, 0.58)
    mint_dim = scale(mint, 0.36)
    green = PORT_ENERGY_INPUT
    green_hi = lighten(green, 0.36)
    green_dim = scale(green, 0.38)
    red = PORT_ENERGY_OUTPUT
    red_hi = lighten(red, 0.36)
    red_dim = scale(red, 0.38)

    disp = Sprite(fill=WELL)
    disp.ring(8, 10, 24, 22, SEAM)
    disp.rect(9, 11, 23, 21, WELL)
    disp.row(11, 9, 23, JACKET)
    disp.row(20, 9, 23, JACKET)

    if not open_state:
        disp.rect(14, 11, 18, 21, red_dim)
        disp.rect(15, 11, 17, 21, red)
        disp.rect(15, 13, 17, 19, red_hi)
        if oneway:
            disp.rect(19, 15, 22, 17, green_dim)
            disp.rect(10, 15, 13, 17, red_dim)
        else:
            disp.rect(10, 15, 13, 17, mint_dim)
            disp.rect(19, 15, 22, 17, mint_dim)
        return disp

    if oneway:
        wave_u = None if frame is None else (22 - (frame % 14))

        def pulse_boost(u, base_col, hi_col):
            if wave_u is None:
                return base_col
            d = (u - wave_u) % 14
            d = min(d, 14 - d)
            return IVORY if d == 0 else hi_col if d == 1 else base_col

        for u in range(15, 22):
            disp.px(u, 15, pulse_boost(u, green_hi, IVORY))
            disp.px(u, 16, pulse_boost(u, green, green_hi))
        for u, v0, v1, base_c, hi_c in (
                (14, 12, 20, red, red_hi), (13, 12, 20, red_hi, IVORY),
                (12, 13, 19, red_hi, IVORY), (11, 14, 18, red_hi, IVORY),
                (10, 15, 17, red_hi, IVORY), (9, 15, 17, red, red_hi)):
            for v in range(v0, v1):
                disp.px(u, v, pulse_boost(u, base_c, hi_c))
        return disp

    out_dist = None if frame is None else (frame % 8)

    def bidi_col(u, base_c, hi_c):
        if out_dist is None:
            return base_c
        dc = (15 - u) if u <= 15 else (u - 16)
        delta = (dc - out_dist) % 8
        delta = min(delta, 8 - delta)
        return IVORY if delta == 0 else hi_c if delta == 1 else base_c

    for u in range(12, 20):
        disp.px(u, 15, bidi_col(u, mint_hi, mint_bright))
        disp.px(u, 16, bidi_col(u, mint, mint_hi))
    for u, v0, v1, base_c, hi_c in ((10, 15, 17, mint_hi, IVORY), (11, 14, 18, mint_hi, mint_bright)):
        for v in range(v0, v1):
            disp.px(u, v, bidi_col(u, base_c, hi_c))
    for u, v0, v1, base_c, hi_c in ((20, 14, 18, mint_hi, mint_bright), (21, 15, 17, mint_hi, IVORY)):
        for v in range(v0, v1):
            disp.px(u, v, bidi_col(u, base_c, hi_c))
    return disp


def pipe_valve_models(family):
    mint = RGB["mint"]
    mint_hi = lighten(mint, 0.36)
    green = PORT_ENERGY_INPUT
    green_hi = lighten(green, 0.36)
    red = PORT_ENERGY_OUTPUT
    red_hi = lighten(red, 0.36)

    sprites = {
        "pipe_valve_end": _valve_end_plate(mint, mint_hi),
        "pipe_valve_end_out": _valve_end_plate(red, red_hi, red),
        "pipe_valve_end_in": _valve_end_plate(green, green_hi, green),
        "pipe_valve_side": _valve_side_sprite(False),
        "pipe_valve_oneway_side": _valve_side_sprite(True),
        "pipe_valve_disp_bidi_closed": _valve_disp_frame(False, False),
        "pipe_valve_disp_bidi_open": strip(_valve_disp_frame(False, True, f) for f in range(16)),
        "pipe_valve_disp_oneway_closed": _valve_disp_frame(True, False),
        "pipe_valve_disp_oneway_open": strip(_valve_disp_frame(True, True, f) for f in range(16)),
    }
    mcmeta = {
        "pipe_valve_disp_bidi_open": {"animation": {"frametime": 2, "interpolate": True}},
        "pipe_valve_disp_oneway_open": {"animation": {"frametime": 2, "interpolate": True}},
    }

    # Exact Matter Cable Relay inline gate geometry (no cap on top!), distinct brushed-steel + Mint/Copper palette
    body = [
        Box("collar_out", (5, 5, 0), (11, 11, 2)),
        Box("collar_in", (5, 5, 14), (11, 11, 16)),
        Box("frame_out", (4, 4, 2), (12, 12, 3.5)),
        Box("frame_in", (4, 4, 12.5), (12, 12, 14)),
        Box("rail_tl", (4, 11, 3.5), (5, 12, 12.5)),
        Box("rail_tr", (11, 11, 3.5), (12, 12, 12.5)),
        Box("rail_bl", (4, 4, 3.5), (5, 5, 12.5)),
        Box("rail_br", (11, 4, 3.5), (12, 5, 12.5)),
    ]
    parts = [Box("display_core", (5, 5, 3.5), (11, 11, 12.5), flat=True)]

    def bidi_skin(box, face):
        if face in ("north", "south") and box.name.startswith(("collar_", "frame_")):
            return _pipe_uv_skin(box, face, "end")
        return _pipe_uv_skin(box, face, "side")

    def oneway_skin(box, face):
        if face == "north" and box.name.startswith(("collar_", "frame_")):
            return _pipe_uv_skin(box, face, "end_out")
        if face == "south" and box.name.startswith(("collar_", "frame_")):
            return _pipe_uv_skin(box, face, "end_in")
        return _pipe_uv_skin(box, face, "side")

    drawn_bidi = family.model("pipe_valve", "network",
                              {"end": "pipe_valve_end", "side": "pipe_valve_side"},
                              body, bidi_skin, context=body + parts, particle="pipe_valve_side")
    drawn_oneway = family.model("pipe_valve_oneway", "network",
                                {"end_out": "pipe_valve_end_out", "end_in": "pipe_valve_end_in",
                                 "side": "pipe_valve_oneway_side"},
                                body, oneway_skin, context=body + parts, particle="pipe_valve_oneway_side")

    part_names = {}
    for mode, drawn in (("bidi", drawn_bidi), ("oneway", drawn_oneway)):
        for state, emissive in (("closed", False), ("open", True)):
            lit = [Box(b.name, b.lo, b.hi, emissive=emissive, flat=True) for b in parts]
            part_name = f"pipe_valve_{mode}_{state}_parts"
            shown = family.model(part_name, "part", {"disp": f"pipe_valve_disp_{mode}_{state}"}, lit,
                                 lambda b, f: _pipe_uv_skin(b, f, "disp"), context=body + lit)
            family.compose(f"pipe_valve {mode} {state}", drawn + shown)
            part_names[(mode, state)] = part_name

    states = []
    for side, rot in ROTATION.items():
        states.append({"when": {"facing": side, "directional": "false"},
                       "apply": {"model": "rematter:block/pipe_valve", **rot}})
        states.append({"when": {"facing": side, "directional": "true"},
                       "apply": {"model": "rematter:block/pipe_valve_oneway", **rot}})
        for directional, mode in (("false", "bidi"), ("true", "oneway")):
            for is_open, state in (("false", "closed"), ("true", "open")):
                states.append({"when": {"facing": side, "directional": directional, "open": is_open},
                               "apply": {"model": "rematter:block/" + part_names[(mode, state)], **rot}})
    family.blockstates["pipe_valve"] = {"multipart": states}
    family.items["pipe_valve"] = {"model": {"type": "minecraft:composite", "models": [
        {"type": "minecraft:model", "model": "rematter:block/pipe_valve"},
        {"type": "minecraft:model", "model": "rematter:block/" + part_names[("bidi", "open")]},
    ]}}
    return sprites, mcmeta


def _write_recipe(out, name, pattern, keys, *, count=1):
    out.json(DATA / f"recipe/{name}.json", {
        "type": "minecraft:crafting_shaped", "category": "misc",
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


def generate(check=False):
    family = Family()
    item_models = {}
    sprites = {}
    mcmeta = {}

    for tier_key, prefix, cable_key, tier_num in PIPE_TIERS:
        f_stem = f"{prefix}fluid_pipe"
        f_sp = _fluid_pipe_sprites(f_stem, cable_key, tier_num)
        sprites.update(f_sp)
        if tier_num == 4:
            for k in f_sp:
                mcmeta[k] = {"animation": {"frametime": 3, "interpolate": True}}
        _pipe_models(family, item_models, f_stem, "fluid")

        g_stem = f"{prefix}gas_pipe"
        g_sp = _gas_pipe_sprites(g_stem, cable_key, tier_num)
        sprites.update(g_sp)
        if tier_num == 4:
            for k in g_sp:
                mcmeta[k] = {"animation": {"frametime": 3, "interpolate": True}}
        _pipe_models(family, item_models, g_stem, "gas")

        i_stem = f"{prefix}item_pipe"
        i_sp = _item_pipe_sprites(i_stem, cable_key, tier_num)
        sprites.update(i_sp)
        if tier_num == 4:
            for k in i_sp:
                mcmeta[k] = {"animation": {"frametime": 3, "interpolate": True}}
        _pipe_models(family, item_models, i_stem, "item")

    v_sprites, v_mcmeta = pipe_valve_models(family)
    sprites.update(v_sprites)
    mcmeta.update(v_mcmeta)
    sprites["pipe_adapter_extract"] = _pipe_adapter_plate_sprite(PORT_ENERGY_OUTPUT, lighten(PORT_ENERGY_OUTPUT, 0.28))
    sprites["pipe_adapter_insert"] = _pipe_adapter_plate_sprite(PORT_ENERGY_INPUT, lighten(PORT_ENERGY_INPUT, 0.28))
    sprites["pipe_adapter_configured"] = _pipe_adapter_plate_sprite(COPPER, COPPER_LIGHT)

    out = GeneratedFiles(ROOT, check)
    for name, sprite in sprites.items():
        out.png(ASSETS / f"textures/block/{name}.png", sprite.width, sprite.height, sprite.pixel)
    for name, meta in mcmeta.items():
        out.json(ASSETS / f"textures/block/{name}.png.mcmeta", meta)
    for folder, files in (("models/block", family.models), ("models/item", item_models),
                          ("blockstates", family.blockstates), ("items", family.items)):
        for name, value in files.items():
            out.json(ASSETS / folder / f"{name}.json", value)

    # Recipes & loot tables (all Basic pipes craftable before Sinter Furnace, every tier yields 8, 8+1 ring upgrades)
    pipe_recipes = {
        "fluid_pipe": (["GBG", "CAC", "GBG"], {
            "G": "minecraft:glass", "B": "rematter:structural_bars",
            "C": "minecraft:copper_ingot", "A": "rematter:argil"}, 8),
        "reinforced_fluid_pipe": (["PPP", "PDP", "PPP"], {
            "P": "rematter:fluid_pipe", "D": "rematter:diamond_lattice"}, 8),
        "resonant_fluid_pipe": (["PPP", "PEP", "PPP"], {
            "P": "rematter:reinforced_fluid_pipe", "E": "rematter:ender_conductor"}, 8),
        "primal_fluid_pipe": (["PPP", "PCP", "PPP"], {
            "P": "rematter:resonant_fluid_pipe", "C": "rematter:primal_crystal"}, 8),
        "gas_pipe": (["BBB", "ACA", "BBB"], {
            "B": "rematter:structural_bars", "A": "rematter:argil", "C": "minecraft:copper_ingot"}, 8),
        "reinforced_gas_pipe": (["PPP", "PDP", "PPP"], {
            "P": "rematter:gas_pipe", "D": "rematter:diamond_lattice"}, 8),
        "resonant_gas_pipe": (["PPP", "PEP", "PPP"], {
            "P": "rematter:reinforced_gas_pipe", "E": "rematter:ender_conductor"}, 8),
        "primal_gas_pipe": (["PPP", "PCP", "PPP"], {
            "P": "rematter:resonant_gas_pipe", "C": "rematter:primal_crystal"}, 8),
        "item_pipe": (["GBG", "IKI", "GBG"], {
            "G": "minecraft:glass", "B": "rematter:structural_bars",
            "I": "minecraft:iron_ingot", "K": "rematter:control_circuit"}, 8),
        "reinforced_item_pipe": (["PPP", "PDP", "PPP"], {
            "P": "rematter:item_pipe", "D": "rematter:diamond_lattice"}, 8),
        "resonant_item_pipe": (["PPP", "PEP", "PPP"], {
            "P": "rematter:reinforced_item_pipe", "E": "rematter:ender_conductor"}, 8),
        "primal_item_pipe": (["PPP", "PCP", "PPP"], {
            "P": "rematter:resonant_item_pipe", "C": "rematter:primal_crystal"}, 8),
        "pipe_valve": ([" R ", "SMS", "CFC"], {
            "R": "minecraft:redstone", "S": "rematter:pressure_seal",
            "M": "rematter:mint_matrix_crystal", "C": "rematter:control_circuit",
            "F": "rematter:machine_frame"}, 1),
    }
    for name, (pat, keys, cnt) in pipe_recipes.items():
        _write_recipe(out, name, pat, keys, count=cnt)
        _write_loot(out, name)

    print(f"{'Verified' if check else 'Generated'} {out.count} pipe & valve files; "
          f"{len(sprites)} sprites, {len(family.models)} block models, {len(item_models)} item models")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    generate(parser.parse_args().check)
