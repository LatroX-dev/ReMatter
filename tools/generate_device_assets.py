#!/usr/bin/env python3
"""Generate upgrade, handheld tool and wireless network models, sprites, recipes and item tags."""
from pathlib import Path
import argparse
from family_geometry import AXIS, FACES, OUTWARD, Box, build, check_boxes, mapped_uv
from family_palette import (BADGE, BADGE_LIGHT, BASE, CABLE_TIERS, COPPER, COPPER_DARK, COPPER_LIGHT, HIGHLIGHT, IVORY,
                            JACKET, LED, LED_RED_DIM, PORT_AUTOMATIC, PORT_DARK, PORT_ENERGY_INPUT, PORT_ENERGY_OUTPUT,
                            PORT_LIGHT, PORT_METAL, PORT_MODES, PRIMAL_BODY, PRIMAL_COOL, PRIMAL_CORE,
                            PRIMAL_CORE_SOFT, PRIMAL_DEEP, PRIMAL_GOLD, PRIMAL_LIGHT, PRIMAL_TEAL, PRIMAL_VOID,
                            PRIMAL_WARM, SEAM, SHADE, STANDBY, STEEL, STEEL_DEEP, STEEL_SHADE, TRIM, WELL,
                            lighten, scale)
from family_sprites import CLEAR, PRIMAL_RING_CYCLE, Sprite, bolt, casing_plain, sealed_frame, plinth
from work_sprites import strip
from generate_family_assets import Family, HORIZONTAL, MODEL, NATURAL, ROTATION
from generated_files import GeneratedFiles
from machine_palette import RGB
import port_plates
import quantum_devices
from recipe_discovery import shaped_discovery

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "src/main/resources/assets/rematter"
DATA = ROOT / "src/main/resources/data/rematter"
COMMON_TAGS = ROOT / "src/main/resources/data/c/tags/item"
ACCESS_POINT_LOOKS = ("beacon_mast", "dual_array", "dome_transceiver")
ACCESS_POINT_LOOK = "beacon_mast"
RELAY_LOOKS = ("inline_gate", "valve_drum", "micro_switch")
RELAY_LOOK = "inline_gate"


def recipe(out, name, pattern, keys, *, category="misc", unlock=None, count=1, recipe_type="minecraft:crafting_shaped"):
    out.json(DATA / "recipe" / (name + ".json"), {
        "type": recipe_type, "category": category, "pattern": pattern,
        "key": keys, "result": {"id": "rematter:" + name, "count": count}})
    if unlock is None:
        out.json(DATA / "advancement/recipes" / (name + ".json"), shaped_discovery(name, pattern, keys))
    else:
        out.json(DATA / "advancement/recipes" / (name + ".json"), {
            "criteria": {"has_material": {"trigger": "minecraft:inventory_changed", "conditions": {
                "items": [{"items": unlock}]}}},
            "requirements": [["has_material"]], "rewards": {"recipes": ["rematter:" + name]}})


def access_point_sprites():
    """Freestanding sculpted transceiver tower: bottom-only connection, 4 steel stabilizer fins, animated Blue beacon."""
    blue = RGB["blue"]
    blue_hi = lighten(blue, .42)
    blue_mid = lighten(blue, .20)
    blue_lo = scale(blue, .58)
    blue_dim = scale(blue, .32)

    # Front/side tower housing sprite (32x32, 2 texels per model pixel)
    front = Sprite(fill=BASE)
    front.ring(0, 0, 32, 32, SEAM)
    front.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    # Plinth (y=0..2.5 -> v=27..32) with Copper maker's badge & intake slots
    front.rect(4, 27, 28, 32, SHADE)
    front.row(27, 4, 28, HIGHLIGHT)
    front.rect(11, 28, 21, 31, BADGE)
    front.row(28, 11, 21, BADGE_LIGHT)
    for vx in (6, 24):
        front.rect(vx, 28, vx + 2, 31, WELL)
    # Central transceiver spine (x=4.5..11.5 -> u=9..23, y=2.5..8.5 -> v=15..27)
    front.rect(9, 15, 23, 27, PORT_METAL)
    front.bevel(9, 15, 23, 27, PORT_LIGHT, PORT_DARK)
    front.rect(11, 17, 21, 25, WELL)
    front.rect(12, 18, 20, 21, blue)
    front.row(18, 12, 20, blue_hi)
    front.rect(12, 22, 17, 24, IVORY)
    # Upper emitter collar (y=8.5..10 -> v=12..15) & slim steel mast (y=10..12 -> v=8..12)
    front.rect(10, 12, 22, 15, STEEL_SHADE)
    front.bevel(10, 12, 22, 15, TRIM, STEEL_DEEP)
    front.rect(13, 13, 19, 14, blue)
    front.rect(13, 8, 19, 12, STEEL)
    front.col(13, 8, 12, TRIM)
    front.col(18, 8, 12, STEEL_DEEP)

    side = Sprite(fill=BASE)
    side.ring(0, 0, 32, 32, SEAM)
    side.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    side.rect(4, 27, 28, 32, SHADE)
    side.row(27, 4, 28, HIGHLIGHT)
    side.rect(9, 15, 23, 27, PORT_METAL)
    side.bevel(9, 15, 23, 27, PORT_LIGHT, PORT_DARK)
    # Steel stabilizer fins (u=6..9 & 23..26, v=16..27) + recessed Blue side waveguide
    for u0, u1 in ((6, 9), (23, 26)):
        side.rect(u0, 16, u1, 27, STEEL_SHADE)
        side.bevel(u0, 16, u1, 27, TRIM, STEEL_DEEP)
    side.rect(14, 17, 18, 25, WELL)
    side.rect(15, 18, 17, 24, blue)
    side.rect(10, 12, 22, 15, STEEL_SHADE)
    side.bevel(10, 12, 22, 15, TRIM, STEEL_DEEP)
    side.rect(13, 8, 19, 12, STEEL)
    side.col(13, 8, 12, TRIM)

    top = Sprite(fill=BASE)
    top.ring(4, 4, 28, 28, SEAM)
    top.bevel(5, 5, 27, 27, HIGHLIGHT, SHADE)
    top.rect(13, 5, 19, 7, IVORY)
    top.rect(10, 10, 22, 22, STEEL_SHADE)
    top.bevel(10, 10, 22, 22, TRIM, STEEL_DEEP)
    top.rect(12, 12, 20, 20, WELL)
    top.rect(14, 14, 18, 18, blue)

    # Idle transceiver spire & front link window (static 32x32)
    idle = Sprite(fill=STEEL_DEEP)
    idle.ring(0, 0, 32, 32, SEAM)
    idle.rect(10, 1, 22, 10, blue_dim)
    idle.rect(13, 3, 19, 8, blue_lo)
    idle.rect(11, 18, 21, 24, WELL)
    idle.rect(12, 19, 20, 23, blue_dim)
    idle.rect(14, 20, 18, 22, blue_lo)

    # Active 16-frame animated glowing Blue transceiver beacon & pulsing antenna ring!
    def active_frame(f):
        s = Sprite(fill=blue_lo)
        s.ring(0, 0, 32, 32, SEAM)
        # Rising energy wave across spire & collar (v=1..10, u=10..22)
        wave = 9 - ((f * 9) // 16)
        for y in range(1, 10):
            dist = min(abs(y - wave), 9 - abs(y - wave))
            col = blue_hi if dist == 0 else blue_mid if dist == 1 else blue
            s.row(y, 10, 22, col)
        s.col(15, 1, 10, blue_hi)
        s.col(16, 1, 10, blue_hi)
        # Top cap center (u=10..22, v=10..22)
        s.rect(10, 10, 22, 22, blue)
        s.ring(11, 11, 21, 21, blue_mid if f % 8 < 4 else blue_hi)
        s.rect(13, 13, 19, 19, blue_hi if f % 4 < 2 else blue_mid)
        s.rect(15, 15, 17, 17, IVORY)
        # Front pulse bar window (v=18..24)
        s.rect(11, 18, 21, 24, WELL)
        s.rect(12, 19, 20, 23, blue)
        px = 12 + ((f * 8) // 16)
        s.rect(px, 19, min(20, px + 2), 23, blue_hi)
        return s

    active = strip(active_frame(f) for f in range(16))

    return (
        {
            "wireless_access_point_front": front,
            "wireless_access_point_side": side,
            "wireless_access_point_top": top,
            "wireless_access_point_beacon_idle": idle,
            "wireless_access_point_beacon_active": active,
        },
        {"wireless_access_point_beacon_active": {"animation": {"frametime": 3, "interpolate": True}}},
    )


def access_point_models(look=ACCESS_POINT_LOOK):
    if look not in ACCESS_POINT_LOOKS:
        raise ValueError(f"Unknown Wireless Access Point look: {look}")
    family = Family()
    # Bottom-only connection: freestanding sculpted transceiver tower with 4 stabilizer fins (no bulky rear port!).
    body = [
        Box("plinth", (2, 0, 2), (14, 2.5, 14)),
        Box("spine", (4.5, 2.5, 4.5), (11.5, 8.5, 11.5)),
        Box("fin_west", (3, 2.5, 7), (4.5, 8, 9)),
        Box("fin_east", (11.5, 2.5, 7), (13, 8, 9)),
        Box("fin_south", (7, 2.5, 11.5), (9, 8, 13)),
        Box("collar", (5, 8.5, 5), (11, 10, 11)),
        Box("mast", (6.5, 10, 6.5), (9.5, 11.5, 9.5)),
    ]
    parts = [
        Box("beacon_ring", (5, 11.5, 5), (11, 13.5, 11), flat=True),
        Box("beacon_tip", (6.5, 13.5, 6.5), (9.5, 15.5, 9.5), flat=True),
    ]

    def body_skin(box, face):
        if box.name == "plinth" and face == "down":
            return "port"
        if face == "up":
            return "top"
        if face == "north":
            return "front"
        return "side"

    textures = {
        "front": "wireless_access_point_front",
        "side": "wireless_access_point_side",
        "top": "wireless_access_point_top",
        "port": "casing_port",
    }
    drawn = family.model("wireless_access_point", "network", textures, body, body_skin,
                         context=body + parts, particle="wireless_access_point_side")
    part_names = []
    for state, emissive in (("idle", False), ("active", True)):
        lit = [Box(box.name, box.lo, box.hi, emissive=emissive, step=box.step, flat=True) for box in parts]
        part_name = f"wireless_access_point_{state}_parts"
        shown = family.model(part_name, "part", {"beacon": f"wireless_access_point_beacon_{state}"},
                             lit, lambda box, face: "beacon", context=body + lit)
        family.compose(f"wireless_access_point {state}", drawn + shown)
        part_names.append(part_name)
    family.machine("wireless_access_point", part_names)
    sprites, mcmeta = access_point_sprites()
    return family, sprites, mcmeta


def level_emitter_sprites():
    mint = RGB["mint"]
    red = LED["red"]
    # Front sensor housing sprite (32x32, 2 texels per model pixel).
    front = Sprite(fill=BASE)
    front.ring(0, 0, 32, 32, SEAM)
    front.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    # Plinth (y_model = 0..3 -> v = 26..32) with Copper maker's badge.
    front.rect(4, 26, 28, 32, SHADE)
    front.row(26, 4, 28, HIGHLIGHT)
    front.rect(11, 28, 21, 31, BADGE)
    front.row(28, 11, 21, BADGE_LIGHT)
    # Housing front (x = 4..12 -> u = 8..24, y = 3..11 -> v = 10..26) & collar (x = 5..11 -> u = 10..22, y = 5..11 -> v = 10..22).
    front.rect(8, 10, 24, 26, BASE)
    front.bevel(8, 10, 24, 26, HIGHLIGHT, SEAM)
    front.rect(10, 23, 22, 25, mint)
    front.rect(10, 10, 22, 22, STEEL)
    front.bevel(10, 10, 22, 22, TRIM, STEEL_DEEP)

    side = Sprite(fill=BASE)
    side.ring(0, 0, 32, 32, SEAM)
    side.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    side.rect(4, 26, 28, 32, SHADE)
    side.row(26, 4, 28, HIGHLIGHT)
    # Side housing (z = 4..11 -> u = 8..22, y = 3..11 -> v = 10..26) with recessed Mint stock-sensor bar.
    side.rect(8, 10, 24, 26, PORT_METAL)
    side.bevel(8, 10, 24, 26, PORT_LIGHT, SEAM)
    side.rect(10, 14, 20, 20, WELL)
    side.rect(11, 15, 19, 18, mint)
    side.rect(11, 18, 16, 19, IVORY)
    for bx in (10, 20):
        bolt(side, bx, 22)

    top = Sprite(fill=BASE)
    top.ring(4, 4, 28, 28, SEAM)
    top.bevel(5, 5, 27, 27, HIGHLIGHT, SHADE)
    # Front directional arrow/pointer toward north (z = 2.5..4 -> v = 5..8) + recessed Mint Matrix Crystal window.
    top.rect(13, 5, 19, 7, IVORY)
    top.ring(9, 9, 23, 21, SEAM)
    top.rect(10, 10, 22, 20, WELL)
    top.rect(11, 11, 21, 15, lighten(mint, .32))
    top.rect(11, 15, 21, 19, mint)

    idle = Sprite(fill=STEEL_DEEP)
    idle.ring(11, 11, 21, 21, SEAM)
    idle.rect(12, 12, 20, 20, LED_RED_DIM)

    active = Sprite(fill=red)
    active.bevel(11, 11, 21, 21, lighten(red, .38), LED_RED_DIM)
    active.rect(13, 13, 19, 19, lighten(red, .46))

    return {
        "matter_level_emitter_front": front,
        "matter_level_emitter_side": side,
        "matter_level_emitter_top": top,
        "matter_level_emitter_tip_idle": idle,
        "matter_level_emitter_tip_active": active,
    }


def level_emitter_models():
    family = Family()
    body = [
        Box("plinth", (2, 0, 2), (14, 3, 14)),
        Box("rear_port", (5, 5, 11), (11, 11, 16)),
        Box("housing", (4, 3, 4), (12, 11, 11)),
        Box("collar", (5, 5, 2.5), (11, 11, 4)),
    ]
    parts = [Box("emitter", (5.5, 5.5, 0.5), (10.5, 10.5, 2.5), flat=True)]

    def body_skin(box, face):
        if face == "down" or (box.name == "rear_port" and face == "south"):
            return "port"
        if face == "up":
            return "top"
        if face == "north":
            return "front"
        return "side"

    textures = {
        "front": "matter_level_emitter_front",
        "side": "matter_level_emitter_side",
        "top": "matter_level_emitter_top",
        "port": "casing_port",
    }
    drawn = family.model("matter_level_emitter", "network", textures, body, body_skin,
                         context=body + parts, particle="matter_level_emitter_side")
    part_names = []
    for state, emissive in (("idle", False), ("active", True)):
        lit = [Box(box.name, box.lo, box.hi, emissive=emissive, flat=True) for box in parts]
        part_name = f"matter_level_emitter_{state}_parts"
        shown = family.model(part_name, "part", {"tip": f"matter_level_emitter_tip_{state}"},
                             lit, lambda box, face: "tip", context=body + lit)
        family.compose(f"matter_level_emitter {state}", drawn + shown)
        part_names.append(part_name)
    family.machine("matter_level_emitter", part_names)
    return family, level_emitter_sprites()


def matter_monitor_sprites():
    """Slim wall-mounted telemetry panel: dark recessed screen glass, Mint accent bar, copper maker's badge."""
    mint = RGB["mint"]
    mint_hi = lighten(mint, .36)
    mint_dim = scale(mint, .36)

    # Front bezel & frame sprite (32x32, 2 texels per model pixel).
    # Extend the beveled frame bands into outer margins (u=0..2, 30..32 and v=0..4, 28..32)
    # so multi-panel wall bezel continuations stay crisp and seamless across tile borders.
    front = Sprite(fill=BASE)
    front.rect(0, 4, 32, 6, STEEL_SHADE)
    front.row(4, 0, 32, HIGHLIGHT)
    front.row(5, 0, 32, SHADE)
    front.rect(0, 26, 32, 28, BASE)
    front.row(26, 0, 32, HIGHLIGHT)
    front.row(27, 0, 32, SHADE)
    front.rect(2, 0, 4, 32, BASE)
    front.col(2, 0, 32, HIGHLIGHT)
    front.col(3, 0, 32, SHADE)
    front.rect(28, 0, 30, 32, BASE)
    front.col(28, 0, 32, HIGHLIGHT)
    front.col(29, 0, 32, SHADE)
    front.ring(2, 4, 30, 28, SEAM)
    front.bevel(3, 5, 29, 27, HIGHLIGHT, SHADE)
    # Recessed screen perimeter (u=4..28, v=6..26)
    front.ring(4, 6, 28, 26, SEAM)
    front.rect(5, 7, 27, 25, WELL)
    # Bottom bezel (y=2..3 -> v=26..28): Mint crystal strip + Copper maker's badge
    front.rect(6, 26, 16, 28, mint)
    front.row(26, 6, 16, mint_hi)
    front.rect(18, 26, 26, 28, BADGE)
    front.row(26, 18, 26, BADGE_LIGHT)
    # Top bezel (y=13..14 -> v=4..6): subtle steel alignment rail
    front.rect(8, 4, 24, 6, STEEL_SHADE)
    front.row(4, 8, 24, TRIM)

    # Side/top/bottom thin panel rim (z=11.5..16 -> u=23..32)
    side = Sprite(fill=BASE)
    side.ring(0, 0, 32, 32, SEAM)
    side.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    side.rect(23, 4, 25, 28, STEEL_SHADE)
    side.col(23, 4, 28, TRIM)
    side.rect(26, 8, 30, 24, PORT_METAL)
    side.bevel(26, 8, 30, 24, PORT_LIGHT, PORT_DARK)
    side.rect(27, 13, 29, 19, mint)

    # Idle screen glass: clean dark obsidian well with subtle dark perimeter seam (no distracting baked blocks)
    idle = Sprite(fill=WELL)
    idle.ring(4, 6, 28, 26, SEAM)

    # Active screen glass: clean dark obsidian well matching multi-panel walls so live telemetry stays crisp on 1x1
    active = Sprite(fill=WELL)
    active.ring(4, 6, 28, 26, SEAM)

    # Seamless multi-panel glass interior: uniform obsidian well with no internal grid lines
    seam = Sprite(fill=WELL)

    return {
        "matter_monitor_front": front,
        "matter_monitor_side": side,
        "matter_monitor_screen_idle": idle,
        "matter_monitor_screen_active": active,
        "matter_monitor_screen_seam": seam,
    }


def matter_monitor_models():
    family = Family()

    # Core housing (always present at center x=2..14, y=3..13, z=12.5..16)
    core_boxes = [Box("housing", (2, 3, 12.5), (14, 13, 16))]
    core_skip = {("housing", "up"), ("housing", "down"), ("housing", "east"), ("housing", "west"), ("housing", "north")}
    core_drawn = family.model(
        "matter_monitor", "network", {"port": "casing_port"}, core_boxes,
        lambda box, face: "port", skip=core_skip, particle="matter_monitor_side",
    )

    # Solo 1x1 screen parts (idle/active with mint perimeter bars)
    screen_box = [Box("screen", (2, 3, 12), (14, 13, 12.5), step=True, flat=True)]
    screen_skip = {("screen", "up"), ("screen", "down"), ("screen", "east"), ("screen", "west"), ("screen", "south")}
    solo_parts = {}
    for state, emissive in (("idle", False), ("active", True)):
        lit = [Box(b.name, b.lo, b.hi, emissive=emissive, step=b.step, flat=True) for b in screen_box]
        part_name = f"matter_monitor_{state}_parts"
        solo_parts[state] = family.model(
            part_name, "part", {"screen": f"matter_monitor_screen_{state}"},
            lit, lambda box, face: "screen", skip=screen_skip, particle="matter_monitor_side",
        )

    # Multi-panel seamless interior center screen (pure dark WELL glass)
    wall_screen_drawn = family.model(
        "matter_monitor_screen_wall", "part", {"screen": "matter_monitor_screen_seam"},
        screen_box, lambda box, face: "screen", skip=screen_skip, particle="matter_monitor_side",
    )

    def bezel_skin(box, face):
        if face == "north":
            return "front"
        return "side"

    def glass_skin(box, face):
        if box.name == "screen":
            return "screen"
        return "side"

    def add_strip(name, housing_lo, housing_hi, front_lo, front_hi, is_glass, skip_faces):
        if is_glass:
            boxes = [
                Box("housing", housing_lo, housing_hi),
                Box("screen", front_lo, front_hi, step=True, flat=True),
            ]
            drawn = family.model(
                name, "part",
                {"side": "matter_monitor_side", "screen": "matter_monitor_screen_seam"},
                boxes, glass_skin, context=boxes, skip=skip_faces, particle="matter_monitor_side",
            )
        else:
            boxes = [
                Box("housing", housing_lo, housing_hi),
                Box("bezel", front_lo, front_hi),
            ]
            drawn = family.model(
                name, "part",
                {"front": "matter_monitor_front", "side": "matter_monitor_side"},
                boxes, bezel_skin, context=boxes, skip=skip_faces, particle="matter_monitor_side",
            )
        return drawn

    # 4 edge strips (viewer-relative: left = model east +X, right = model west -X, up = +Y, down = -Y)
    edge_models = {
        "top_closed": add_strip("matter_monitor_top_closed", (2, 13, 12.5), (14, 14, 16), (2, 13, 11.5), (14, 14, 12.5), False,
                                {("housing", "east"), ("housing", "west"), ("housing", "down"), ("bezel", "east"), ("bezel", "west")}),
        "top_open": add_strip("matter_monitor_top_open", (2, 13, 12.5), (14, 16, 16), (2, 13, 12), (14, 16, 12.5), True,
                              {("housing", "east"), ("housing", "west"), ("housing", "down"), ("housing", "up"), ("screen", "east"), ("screen", "west"), ("screen", "down"), ("screen", "up")}),
        "bottom_closed": add_strip("matter_monitor_bottom_closed", (2, 2, 12.5), (14, 3, 16), (2, 2, 11.5), (14, 3, 12.5), False,
                                   {("housing", "east"), ("housing", "west"), ("housing", "up"), ("bezel", "east"), ("bezel", "west")}),
        "bottom_open": add_strip("matter_monitor_bottom_open", (2, 0, 12.5), (14, 3, 16), (2, 0, 12), (14, 3, 12.5), True,
                                 {("housing", "east"), ("housing", "west"), ("housing", "up"), ("housing", "down"), ("screen", "east"), ("screen", "west"), ("screen", "up"), ("screen", "down")}),
        "left_closed": add_strip("matter_monitor_left_closed", (14, 3, 12.5), (15, 13, 16), (14, 3, 11.5), (15, 13, 12.5), False,
                                 {("housing", "up"), ("housing", "down"), ("housing", "west"), ("bezel", "up"), ("bezel", "down")}),
        "left_open": add_strip("matter_monitor_left_open", (14, 3, 12.5), (16, 13, 16), (14, 3, 12), (16, 13, 12.5), True,
                               {("housing", "up"), ("housing", "down"), ("housing", "west"), ("housing", "east"), ("screen", "up"), ("screen", "down"), ("screen", "west"), ("screen", "east")}),
        "right_closed": add_strip("matter_monitor_right_closed", (1, 3, 12.5), (2, 13, 16), (1, 3, 11.5), (2, 13, 12.5), False,
                                  {("housing", "up"), ("housing", "down"), ("housing", "east"), ("bezel", "up"), ("bezel", "down")}),
        "right_open": add_strip("matter_monitor_right_open", (0, 3, 12.5), (2, 13, 16), (0, 3, 12), (2, 13, 12.5), True,
                                {("housing", "up"), ("housing", "down"), ("housing", "east"), ("housing", "west"), ("screen", "up"), ("screen", "down"), ("screen", "east"), ("screen", "west")}),
    }

    # 4 corner regions: (up_prop, horiz_prop) -> (closed/closed, closed/open, open/closed, open/open)
    corner_specs = [
        ("tl", "up", "left", (14, 15), (14, 16), (13, 14), (13, 16), "west", "down", "east", "up"),
        ("tr", "up", "right", (1, 2), (0, 2), (13, 14), (13, 16), "east", "down", "west", "up"),
        ("bl", "down", "left", (14, 15), (14, 16), (2, 3), (0, 3), "west", "up", "east", "down"),
        ("br", "down", "right", (1, 2), (0, 2), (2, 3), (0, 3), "east", "up", "west", "down"),
    ]
    corner_models = {}
    for cname, v_prop, h_prop, x_closed, x_open, y_closed, y_open, in_h, in_v, out_h, out_v in corner_specs:
        for v_open in (False, True):
            for h_open in (False, True):
                xs = x_open if h_open else x_closed
                ys = y_open if v_open else y_closed
                is_glass = v_open and h_open
                tag = f"{cname}_{'o' if v_open else 'c'}{'o' if h_open else 'c'}"
                mname = f"matter_monitor_corner_{tag}"
                skips = {("housing", in_h), ("housing", in_v)}
                if h_open:
                    skips.add(("housing", out_h))
                if v_open:
                    skips.add(("housing", out_v))
                if is_glass:
                    skips |= {("screen", in_h), ("screen", in_v), ("screen", out_h), ("screen", out_v)}
                else:
                    if h_open:
                        skips |= {("bezel", in_h), ("bezel", out_h)}
                    if v_open:
                        skips |= {("bezel", in_v), ("bezel", out_v)}
                    if not h_open and not v_open:
                        skips |= {("bezel", in_h), ("bezel", in_v)}
                corner_models[tag] = add_strip(
                    mname,
                    (xs[0], ys[0], 12.5), (xs[1], ys[1], 16),
                    (xs[0], ys[0], 12 if is_glass else 11.5), (xs[1], ys[1], 12.5),
                    is_glass, skips,
                )

    # Validate compositions for solo 1x1 and full interior multi-panel tile
    solo_edges = (
        edge_models["top_closed"] + edge_models["bottom_closed"]
        + edge_models["left_closed"] + edge_models["right_closed"]
        + corner_models["tl_cc"] + corner_models["tr_cc"]
        + corner_models["bl_cc"] + corner_models["br_cc"]
    )
    family.compose("matter_monitor solo idle", core_drawn + solo_parts["idle"] + solo_edges)
    family.compose("matter_monitor solo active", core_drawn + solo_parts["active"] + solo_edges)
    full_open = (
        edge_models["top_open"] + edge_models["bottom_open"]
        + edge_models["left_open"] + edge_models["right_open"]
        + corner_models["tl_oo"] + corner_models["tr_oo"]
        + corner_models["bl_oo"] + corner_models["br_oo"]
    )
    family.compose("matter_monitor wall interior", core_drawn + wall_screen_drawn + full_open)

    # Flat multipart blockstate (zero nested OR/AND required)
    mp = []
    for facing in HORIZONTAL:
        rot = ROTATION[facing]
        mp.append({"when": {"facing": facing}, "apply": {"model": MODEL + "matter_monitor", **rot}})
        # Solo center screen
        mp.append({"when": {"facing": facing, "up": "false", "down": "false", "left": "false", "right": "false", "active": "false"},
                   "apply": {"model": MODEL + "matter_monitor_idle_parts", **rot}})
        mp.append({"when": {"facing": facing, "up": "false", "down": "false", "left": "false", "right": "false", "active": "true"},
                   "apply": {"model": MODEL + "matter_monitor_active_parts", **rot}})
        # Connected wall center screen (4 mutually-exclusive flat conditions)
        for cond in (
            {"up": "true"},
            {"up": "false", "down": "true"},
            {"up": "false", "down": "false", "left": "true"},
            {"up": "false", "down": "false", "left": "false", "right": "true"},
        ):
            mp.append({"when": {"facing": facing, **cond}, "apply": {"model": MODEL + "matter_monitor_screen_wall", **rot}})
        # 4 edges
        for prop, stem in (("up", "top"), ("down", "bottom"), ("left", "left"), ("right", "right")):
            mp.append({"when": {"facing": facing, prop: "false"}, "apply": {"model": MODEL + f"matter_monitor_{stem}_closed", **rot}})
            mp.append({"when": {"facing": facing, prop: "true"}, "apply": {"model": MODEL + f"matter_monitor_{stem}_open", **rot}})
        # 4 corners
        for cname, v_prop, h_prop, *_ in corner_specs:
            for v_val, vc in (("false", "c"), ("true", "o")):
                for h_val, hc in (("false", "c"), ("true", "o")):
                    mp.append({
                        "when": {"facing": facing, v_prop: v_val, h_prop: h_val},
                        "apply": {"model": MODEL + f"matter_monitor_corner_{cname}_{vc}{hc}", **rot},
                    })
    family.blockstates["matter_monitor"] = {"multipart": mp}

    # Dedicated centered item model (shifted from rear wall z=11.5..16 to center z=5.5..10) so Inventory & EMI/JEI display cleanly!
    item_body = [
        Box("housing", (1, 2, 6.5), (15, 14, 10)),
        Box("bezel_top", (1, 13, 5.5), (15, 14, 6.5)),
        Box("bezel_bottom", (1, 2, 5.5), (15, 3, 6.5)),
        Box("bezel_left", (1, 3, 5.5), (2, 13, 6.5)),
        Box("bezel_right", (14, 3, 5.5), (15, 13, 6.5)),
    ]
    item_screen = [Box("screen", (2, 3, 6), (14, 13, 6.5), step=True, flat=True, emissive=True)]
    def item_skin(box, face):
        if box.name == "screen":
            return "screen"
        if box.name == "housing" and face == "south":
            return "port"
        if face == "north":
            return "front"
        # Map side thickness neatly onto the side bezel band (u=23..32 in matter_monitor_side)
        if face in ("east", "west"):
            u_orig = int(round((box.lo[2] - 5.5) * 2)) + 23
            v_orig = int(round((16 - box.hi[1]) * 2))
            return ("side", *mapped_uv(face, box.lo, box.hi, "+z", "-y", (u_orig, v_orig)))
        u_orig = int(round(box.lo[0] * 2))
        v_orig = int(round((box.lo[2] - 5.5) * 2)) + 23
        return ("side", *mapped_uv(face, box.lo, box.hi, "+x", "+z", (u_orig, v_orig)))

    item_all = item_body + item_screen
    check_boxes("matter_monitor item", item_all)
    item_els = build(item_all, item_skin, item_all)
    for el in item_els:
        el["name"] = el["name"].split("@")[0]
        for fd in el["faces"].values():
            fd.pop("cullface", None)
    family.item_models = {
        "matter_monitor": {
            "parent": "minecraft:block/block",
            "display": {
                "gui": {"rotation": [16, 202, 0], "translation": [0, 0, 0], "scale": [0.88, 0.88, 0.88]},
                "ground": {"rotation": [0, 0, 0], "translation": [0, 3, 0], "scale": [0.35, 0.35, 0.35]},
                "fixed": {"rotation": [0, 180, 0], "translation": [0, 0, 0], "scale": [0.60, 0.60, 0.60]},
                "thirdperson_righthand": {"rotation": [75, 45, 0], "translation": [0, 2.5, 0], "scale": [0.42, 0.42, 0.42]},
                "firstperson_righthand": {"rotation": [0, 205, 0], "translation": [0, 1, 0], "scale": [0.45, 0.45, 0.45]},
                "firstperson_lefthand": {"rotation": [0, 155, 0], "translation": [0, 1, 0], "scale": [0.45, 0.45, 0.45]},
            },
            "textures": {
                "particle": "rematter:block/matter_monitor_side",
                "front": "rematter:block/matter_monitor_front",
                "side": "rematter:block/matter_monitor_side",
                "port": "rematter:block/casing_port",
                "screen": "rematter:block/matter_monitor_screen_active",
            },
            "elements": item_els,
        }
    }
    family.items["matter_monitor"] = {"model": {"type": "minecraft:model", "model": "rematter:item/matter_monitor"}}
    return family, matter_monitor_sprites()


PRESSURIZED_TANK_TIERS = (
    ("pressurized_tank", 1, "matter_cable"),
    ("reinforced_pressurized_tank", 2, "reinforced_matter_cable"),
    ("resonant_pressurized_tank", 3, "resonant_matter_cable"),
    ("primal_pressurized_tank", 4, "resonant_matter_cable"),
)
TANK_PORT_MODES = ("automatic", "fluid_input", "fluid_output", "chemical", "matter")
TANK_SOCKET_SIDES = ("left", "back", "right")
TANK_PORT_SIZE = 6


def _tank_rotated_box(name, lo, hi, turns):
    points = [tuple((lo, hi)[pick][axis] for axis, pick in enumerate((x, y, z)))
              for x in (0, 1) for y in (0, 1) for z in (0, 1)]
    for _ in range(turns):
        points = [(16 - z, y, x) for x, y, z in points]
    return Box(name, tuple(min(p[i] for p in points) for i in range(3)),
               tuple(max(p[i] for p in points) for i in range(3)))


def _tank_boundary_slabs(body, face):
    slabs = []
    for box in body:
        if not box.on_boundary(face):
            continue
        lo, hi = list(box.lo), list(box.hi)
        axis = AXIS[face]
        if OUTWARD[face] < 0:
            hi[axis] = lo[axis] + .5
        else:
            lo[axis] = hi[axis] - .5
        slabs.append(Box("port_face_tank_" + box.name + "_" + face, lo, hi, step=True))
    return slabs


def _tank_top_mark(image):
    image.rect(10, 2, 22, 6, SEAM)
    image.rect(11, 3, 21, 5, COPPER)
    image.row(3, 11, 21, COPPER_LIGHT)
    image.row(2, 14, 18, IVORY)
    image.row(3, 13, 19, IVORY)
    return image


def _tank_socket_sprite(mode):
    """Exact 6x6 ReMatter storage-cube port socket matching Energy Cube & MachinePortMode ring colors."""
    image = Sprite(16, fill=PORT_DARK)
    inset = (16 - TANK_PORT_SIZE * 2) // 2  # 2
    end = 16 - inset  # 14
    image.ring(inset, inset, end, end, SEAM)
    image.bevel(inset + 1, inset + 1, end - 1, end - 1, PORT_LIGHT, PORT_METAL)
    image.rect(inset + 2, inset + 2, end - 2, end - 2, WELL)
    ring_col = PORT_AUTOMATIC if mode == "automatic" else PORT_MODES[mode]
    image.ring(inset + 2, inset + 2, end - 2, end - 2, ring_col)
    if mode in ("fluid_input", "fluid_output"):
        image.rect(5, 2, 11, 6, WELL)
        if mode == "fluid_input":
            image.rect(7, 2, 9, 4, ring_col)
            image.row(4, 6, 10, ring_col)
            image.row(5, 7, 9, ring_col)
        else:
            image.row(2, 7, 9, ring_col)
            image.row(3, 6, 10, ring_col)
            image.rect(7, 4, 9, 6, ring_col)
    image.rect(6, 6, 10, 10, COPPER)
    image.bevel(6, 6, 10, 10, COPPER_LIGHT, COPPER_DARK)
    return image


def _tank_ring_top_sprite(tier_num, cable_key, frame=0):
    """Clean brushed-steel open top/bottom pressure ring (same calm restrained style as Energy Cube top cap)."""
    image = Sprite(fill=STEEL_SHADE)
    image.ring(2, 2, 30, 30, SEAM)
    image.bevel(3, 3, 29, 29, TRIM, STEEL_DEEP)
    image.ring(4, 4, 28, 28, STEEL)
    for cx, cy in ((2, 2), (27, 2), (2, 27), (27, 27)):
        image.rect(cx, cy, cx + 3, cy + 3, STEEL)
        image.ring(cx, cy, cx + 3, cy + 3, SEAM)
        image.px(cx + 1, cy + 1, TRIM)
    image.ring(5, 5, 27, 27, SEAM)
    image.rect(13, 2, 19, 4, COPPER)
    image.row(2, 13, 19, COPPER_LIGHT)
    return image


def _tank_nozzle_side_sprite():
    """Machined brushed-steel projecting pipe port nozzle collar connecting tank vessel (1.5) flush to block face (0/16)."""
    s = Sprite(fill=STEEL_SHADE)
    s.ring(0, 0, 32, 32, SEAM)
    s.bevel(1, 1, 31, 31, TRIM, STEEL_DEEP)
    s.rect(0, 10, 32, 22, STEEL)
    s.row(10, 0, 32, SEAM)
    s.row(11, 0, 32, TRIM)
    s.row(20, 0, 32, STEEL_DEEP)
    s.row(21, 0, 32, SEAM)
    return s


def _tank_inner_sprite():
    """Clean plain brushed steel for inner faces of the Pressurized Tank frame (no tier color inside)."""
    s = Sprite(fill=STEEL_SHADE)
    s.ring(0, 0, 32, 32, SEAM)
    s.bevel(1, 1, 31, 31, TRIM, STEEL_DEEP)
    s.rect(2, 2, 30, 30, STEEL)
    return s


def _tank_glass_sprite():
    """Translucent borosilicate containment glass pane for all 6 faces of Pressurized Tanks.
    Provides clear glass walls, beveled rim refraction, crisp diagonal specular glints and sight-glass ticks
    while keeping live fluids, lava and gases bright and crisp inside."""
    glass_tint = (*STEEL, 58)
    rim_hi = (*TRIM, 138)
    rim_lo = (*STEEL_SHADE, 96)
    glint_hi = (*TRIM, 182)
    glint_lo = (*TRIM, 108)
    tick_col = (*TRIM, 148)

    s = Sprite(fill=glass_tint)
    # Inner glass bevel rim matching both side openings (u=4..28, v=5..27) and top/bottom openings (u=5..27, v=5..27)
    s.row(5, 5, 27, rim_hi)
    s.col(5, 5, 27, rim_hi)
    s.row(26, 5, 27, rim_lo)
    s.col(26, 5, 27, rim_lo)
    # Crisp upper-left & lower-right borosilicate corner highlights
    s.rect(6, 6, 8, 7, glint_lo)
    s.px(6, 7, glint_lo)
    s.rect(24, 25, 26, 26, glint_lo)
    # Bold diagonal specular reflection streaks (classic laboratory glass glint)
    for d in range(8):
        s.rect(8 + d, 14 - d, 10 + d, 15 - d, glint_hi)
        s.px(9 + d, 15 - d, glint_lo)
    for d in range(5):
        s.rect(17 + d, 23 - d, 19 + d, 24 - d, glint_hi)
        s.px(18 + d, 24 - d, glint_lo)
    # Subtle graduated sight-glass volume ticks on right inner margin
    for vy in (10, 16, 22):
        s.rect(23, vy, 26, vy + 1, tick_col)
    return s


def _tank_frame_face(tier_num, cable_key, is_front, frame=0):
    """Brushed-steel Pressure Vessel collar with dark graphite backing channels framing high-contrast tier bands
    (outside only, no front-left copper badge)."""
    image = Sprite(fill=STEEL_SHADE)
    stripe = CABLE_TIERS[cable_key]["stripe"]
    stripe_hi = lighten(stripe, .22)
    is_primal = tier_num == 4

    # Brushed steel top ring (v=0..5) & bottom ring (v=27..32)
    for y0, y1 in ((0, 5), (27, 32)):
        image.rect(2, y0, 30, y1, STEEL)
        image.ring(2, y0, 30, y1, SEAM)
        image.bevel(3, y0 + 1, 29, y1 - 1, TRIM, STEEL_DEEP)

    # Dark graphite recessed channel (x=4..28) behind top (v=1..5) and bottom (v=27..31) tier bars for maximum contrast!
    image.rect(4, 1, 28, 5, SEAM)
    image.rect(4, 27, 28, 31, SEAM)
    if is_primal:
        shift = (frame * 22) // 16
        for i in range(22):
            x = 5 + i
            pos = (i - shift) % 22
            c = PRIMAL_CORE if pos == 0 else PRIMAL_CORE_SOFT if pos in (1, 21) else PRIMAL_RING_CYCLE[(pos * len(PRIMAL_RING_CYCLE)) // 22]
            image.px(x, 2, c)
            image.px(x, 3, PRIMAL_LIGHT if c in (PRIMAL_CORE, PRIMAL_CORE_SOFT) else PRIMAL_DEEP)
            if is_front:
                image.px(x, 27, c)
                image.px(x, 28, PRIMAL_DEEP)
            else:
                image.px(x, 28, c)
                image.px(x, 29, PRIMAL_DEEP)
    else:
        image.row(2, 5, 27, stripe_hi)
        image.row(3, 5, 27, stripe)
        if is_front:
            image.row(27, 5, 27, stripe_hi)
            image.row(28, 5, 27, stripe)
        else:
            image.row(28, 5, 27, stripe_hi)
            image.row(29, 5, 27, stripe)

    # Pure brushed-steel 1x1 vertical tension tie-rods (clean metal framing the translucent glass walls)
    for u0, u1 in ((2, 4), (28, 30)):
        image.rect(u0, 5, u1, 27, STEEL)
        image.col(u0, 5, 27, TRIM)
        image.col(u1 - 1, 5, 27, STEEL_DEEP)
        for vy in (10, 16, 22):
            image.row(vy, u0, u1, SEAM)

    # Front crystal plate & Ivory tier pips cleanly centered on bottom ring (v=29..31, NO bottom-left copper badge!)
    if is_front:
        image.rect(4, 29, 28, 31, SHADE)
        if is_primal:
            image.rect(7, 29, 12, 31, RGB["mint"])
            image.rect(13, 29, 18, 31, RGB["violet"])
            for mark in range(4):
                image.rect(20 + mark * 2, 29, 21 + mark * 2, 31, IVORY)
        else:
            image.rect(11, 29, 17, 31, RGB["mint"])
            for mark in range(tier_num):
                image.rect(19 + mark * 3, 29, 21 + mark * 3, 31, IVORY)
    else:
        for bx in (3, 27):
            bolt(image, bx, 1)
            bolt(image, bx, 29)
    return image


def pressurized_tank_shared_sprites():
    sprites = {
        "pressurized_tank_nozzle_side": _tank_nozzle_side_sprite(),
        "pressurized_tank_inner": _tank_inner_sprite(),
        "pressurized_tank_glass": _tank_glass_sprite(),
    }
    for mode in TANK_PORT_MODES:
        sprites[f"pressurized_tank_socket_{mode}"] = _tank_socket_sprite(mode)
    return sprites


def pressurized_tank_sprites(stem, tier_num, cable_key):
    is_primal = tier_num == 4
    if is_primal:
        front_sp = strip(_tank_frame_face(tier_num, cable_key, True, f) for f in range(16))
        side_sp = strip(_tank_frame_face(tier_num, cable_key, False, f) for f in range(16))
        ring_sp = _tank_ring_top_sprite(tier_num, cable_key, 0)
        mcmeta = {
            f"{stem}_front": {"animation": {"frametime": 3, "interpolate": True}},
            f"{stem}_side": {"animation": {"frametime": 3, "interpolate": True}},
        }
    else:
        front_sp = _tank_frame_face(tier_num, cable_key, True, 0)
        side_sp = _tank_frame_face(tier_num, cable_key, False, 0)
        ring_sp = _tank_ring_top_sprite(tier_num, cable_key, 0)
        mcmeta = {}
    sprites = {
        f"{stem}_front": front_sp,
        f"{stem}_side": side_sp,
        f"{stem}_ring": ring_sp,
    }
    if tier_num == 1:
        sprites.update(pressurized_tank_shared_sprites())
    return sprites, mcmeta


def pressurized_tank_models(stem, tier_num, cable_key):
    """Distinct Open-Frame Industrial Pressure Vessel: transparent on ALL 6 sides (including top & bottom!),
    with bold 1A tier-colored steel perimeter rings, thin 1x1 tie-rods, and projecting flush ReMatter port nozzles
    on all 5 connectable sides (left, right, back, top, bottom) that vanish completely when Disabled!"""
    family = Family()
    low, high = 8 - TANK_PORT_SIZE / 2, 8 + TANK_PORT_SIZE / 2
    # Open hollow top & bottom perimeter frames (1..15 outer, 2.5..13.5 OPEN transparent center!) + 4 thin 1x1 tie-rods
    body = [
        # Bottom open frame ring (y = 0..2.5)
        Box("bot_n", (1, 0, 1), (15, 2.5, 2.5)),
        Box("bot_s", (1, 0, 13.5), (15, 2.5, 15)),
        Box("bot_w", (1, 0, 2.5), (2.5, 2.5, 13.5)),
        Box("bot_e", (13.5, 0, 2.5), (15, 2.5, 13.5)),
        # Top open frame ring (y = 13.5..16)
        Box("top_n", (1, 13.5, 1), (15, 16, 2.5)),
        Box("top_s", (1, 13.5, 13.5), (15, 16, 15)),
        Box("top_w", (1, 13.5, 2.5), (2.5, 16, 13.5)),
        Box("top_e", (13.5, 13.5, 2.5), (15, 16, 13.5)),
        # Four slim 1x1 vertical tension tie-rods
        Box("rod_nw", (1, 2.5, 1), (2, 13.5, 2)),
        Box("rod_ne", (14, 2.5, 1), (15, 13.5, 2)),
        Box("rod_sw", (1, 2.5, 14), (2, 13.5, 15)),
        Box("rod_se", (14, 2.5, 14), (15, 13.5, 15)),
    ]
    # Six single-walled translucent borosilicate glass panes seated cleanly inside the steel frame (zero overlap with fluid 2.1..13.9 / 2.5..13.5!)
    glass_specs = (
        ("glass_north", (2, 2.5, 1.5), (14, 13.5, 2), "north"),
        ("glass_south", (2, 2.5, 14), (14, 13.5, 14.5), "south"),
        ("glass_west", (1.5, 2.5, 2), (2, 13.5, 14), "west"),
        ("glass_east", (14, 2.5, 2), (14.5, 13.5, 14), "east"),
        ("glass_up", (2.5, 14, 2.5), (13.5, 14.5, 13.5), "up"),
        ("glass_down", (2.5, 1.5, 2.5), (13.5, 2, 13.5), "down"),
    )
    glass_boxes = [Box(name, lo, hi, step=True) for name, lo, hi, _ in glass_specs]
    glass_skip = [(name, f) for name, _, _, outward in glass_specs for f in FACES if f != outward]
    # Identical projecting 6x6 steel port nozzles on ALL 5 connectable sides (left, back, right, top, bottom),
    # extending flush to 0 / 16 when enabled and vanishing completely for pure translucent glass when disabled!
    nozzles = {
        "left": Box("socket_east", (14.5, low, low), (16, high, high)),
        "back": Box("socket_south", (low, low, 14.5), (high, high, 16)),
        "right": Box("socket_west", (0, low, low), (1.5, high, high)),
        "top": Box("socket_up", (low, 14.5, low), (high, 16, high)),
        "bottom": Box("socket_down", (low, 0, low), (high, 1.5, high)),
    }

    def body_skin(box, face):
        if face == "up":
            return "ring" if box.hi[1] == 16 else "inner"
        if face == "down":
            return "ring" if box.lo[1] == 0 else "inner"
        # Tier color ONLY on the outer faces of the 1..15 tank perimeter; inward faces stay plain brushed steel!
        if face == "north":
            return "front" if box.lo[2] == 1 else "inner"
        if face == "south":
            return "side" if box.hi[2] == 15 else "inner"
        if face == "west":
            return "side" if box.lo[0] == 1 else "inner"
        if face == "east":
            return "side" if box.hi[0] == 15 else "inner"
        return "inner"

    full_body = body + glass_boxes
    drawn = family.model(stem, "network",
                         {"front": f"{stem}_front", "side": f"{stem}_side", "ring": f"{stem}_ring",
                          "inner": "pressurized_tank_inner"},
                         body, body_skin, context=body, particle=f"{stem}_front")
    if tier_num == 1:
        glass_drawn = family.model("pressurized_tank_glass", "network",
                                   {"glass": "pressurized_tank_glass"},
                                   glass_boxes, lambda box, face: "glass",
                                   context=full_body, skip=glass_skip, particle="pressurized_tank_glass")
        family.compose(f"{stem} glass", drawn + glass_drawn)

    inset = (16 - TANK_PORT_SIZE * 2) // 2

    def nozzle_skin(box, face):
        if face != box.name.removeprefix("socket_"):
            return "nozzle"
        uv, rot = mapped_uv(face, box.lo, box.hi, *NATURAL[face], (inset, inset), 16)
        return "socket", uv, rot

    ports = {"type": port_plates.TYPE, "default": {}, "sides": {}}
    for local, nbox in nozzles.items():
        ports["sides"][local] = {}
        for mode in TANK_PORT_MODES:
            mname = f"pressurized_tank_nozzle_{local}_{mode}"
            if tier_num == 1:
                family.model(mname, "network",
                             {"socket": f"pressurized_tank_socket_{mode}", "nozzle": "pressurized_tank_nozzle_side"},
                             [nbox], nozzle_skin, context=full_body + [nbox], particle="pressurized_tank_nozzle_side")
            ports["sides"][local][mode] = MODEL + mname

    ports["default"] = {side: "automatic" for side in ports["sides"]}
    state = [{"when": {"facing": facing}, "apply": {"model": MODEL + stem, **ROTATION[facing]}} for facing in HORIZONTAL]
    state += [{"when": {"facing": facing}, "apply": {"model": MODEL + "pressurized_tank_glass", **ROTATION[facing]}} for facing in HORIZONTAL]
    state += [{"when": {"facing": facing}, "apply": {"type": ports["type"], **ROTATION[facing],
                                                     "default": ports["default"], "sides": ports["sides"]}}
              for facing in HORIZONTAL]
    family.blockstates[stem] = {"multipart": state}
    item_parts = [
        {"type": "minecraft:model", "model": MODEL + stem},
        {"type": "minecraft:model", "model": MODEL + "pressurized_tank_glass"},
    ]
    for m in port_plates.default_models(ports):
        item_parts.append({"type": "minecraft:model", "model": m})
    family.items[stem] = {"model": {"type": "minecraft:composite", "models": item_parts}}

    sprites, mcmeta = pressurized_tank_sprites(stem, tier_num, cable_key)
    return family, sprites, mcmeta


def _relay_mapped_longitudinal(box, face, key):
    """Map u along +z (u=0 -> output/north z=0, u=32 -> input/south z=16), v centered at 16."""
    if face in ("north", "south"):
        u_axis = "-x" if face == "north" else "+x"
        v_axis = "-y"
        origin = (int(round((16 - box.hi[0] if face == "north" else box.lo[0]) * 2)),
                  int(round((16 - box.hi[1]) * 2)))
        return (key, *mapped_uv(face, box.lo, box.hi, u_axis, v_axis, origin))
    across = {"east": "-y", "west": "-y", "up": "+x", "down": "+x"}[face]
    v_origin = int(round((16 - box.hi[1]) * 2)) if face in ("east", "west") else int(round(box.lo[0] * 2))
    u_origin = int(round(box.lo[2] * 2))
    return (key, *mapped_uv(face, box.lo, box.hi, "+z", across, (u_origin, v_origin)))


def _relay_end_plate(inner_col, hi_col, ring_col=None):
    end = Sprite(fill=BASE)
    end.ring(0, 0, 32, 32, SEAM)
    end.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    end.rect(7, 7, 25, 25, BASE)
    end.ring(7, 7, 25, 25, SEAM)
    end.bevel(8, 8, 24, 24, HIGHLIGHT, SHADE)
    for bx, by in ((9, 9), (21, 9), (9, 21), (21, 21)):
        bolt(end, bx, by)
    end.rect(10, 10, 22, 22, PORT_METAL)
    end.ring(10, 10, 22, 22, SEAM)
    end.bevel(11, 11, 21, 21, TRIM, PORT_DARK)
    if ring_col is not None:
        end.ring(11, 11, 21, 21, ring_col)
    end.rect(12, 12, 20, 20, WELL)
    end.rect(14, 14, 18, 18, inner_col)
    end.rect(15, 15, 17, 17, hi_col)
    return end


def _relay_side_sprite(oneway):
    blue = RGB["blue"]
    green = PORT_ENERGY_INPUT
    red = PORT_ENERGY_OUTPUT
    side = Sprite(fill=BASE)
    side.ring(0, 0, 32, 32, SEAM)
    for u0, u1, is_out in ((0, 4, True), (28, 32, False)):
        side.rect(u0, 10, u1, 22, PORT_METAL)
        side.ring(u0, 10, u1, 22, SEAM)
        side.bevel(u0 + 1, 11, u1 - 1, 21, PORT_LIGHT, PORT_DARK)
        if oneway:
            col = red if is_out else green
            cx = u0 + 1 if is_out else u1 - 2
            side.rect(cx, 12, cx + 1, 20, col)
    for u0, u1, is_out in ((4, 7, True), (25, 28, False)):
        side.rect(u0, 8, u1, 24, BASE)
        side.ring(u0, 8, u1, 24, SEAM)
        side.bevel(u0 + 1, 9, u1 - 1, 23, HIGHLIGHT, SHADE)
        if oneway:
            col = red if is_out else green
            side.rect(u0 + 1, 10, u0 + 2, 12, col)
            side.rect(u0 + 1, 20, u0 + 2, 22, col)
        else:
            side.px(u0 + 1, 10, blue)
            side.px(u0 + 1, 21, blue)
    for v0 in (8, 22):
        side.rect(7, v0, 25, v0 + 2, STEEL_SHADE)
        side.row(v0, 7, 25, TRIM if v0 == 8 else STEEL)
        side.row(v0 + 1, 7, 25, STEEL_DEEP)
        for nx in (9, 15, 16, 22):
            side.px(nx, v0 + 1, SEAM)
    return side


def _relay_disp_frame(oneway, open_state, frame=None):
    blue = RGB["blue"]
    blue_hi = lighten(blue, .34)
    blue_bright = lighten(blue, .58)
    blue_dim = scale(blue, .38)
    green = PORT_ENERGY_INPUT
    green_hi = lighten(green, .36)
    green_dim = scale(green, .38)
    red = PORT_ENERGY_OUTPUT
    red_hi = lighten(red, .36)
    red_dim = scale(red, .38)

    disp = Sprite(fill=WELL)
    disp.ring(7, 10, 25, 22, SEAM)
    disp.rect(8, 11, 24, 21, WELL)
    disp.row(11, 8, 24, JACKET)
    disp.row(20, 8, 24, JACKET)

    if not open_state:
        disp.rect(14, 11, 18, 21, red_dim)
        disp.rect(15, 11, 17, 21, red)
        disp.rect(15, 13, 17, 19, red_hi)
        if oneway:
            disp.rect(19, 15, 23, 17, green_dim)
            disp.rect(9, 15, 13, 17, red_dim)
            disp.rect(10, 14, 12, 18, red_dim)
            disp.rect(11, 13, 12, 19, red_dim)
        else:
            disp.rect(9, 15, 13, 17, blue_dim)
            disp.rect(19, 15, 23, 17, blue_dim)
        return disp

    if oneway:
        wave_u = None if frame is None else (23 - frame)

        def pulse_boost(u, base_col, hi_col):
            if wave_u is None:
                return base_col
            d = (u - wave_u) % 16
            d = min(d, 16 - d)
            if d == 0:
                return IVORY
            if d == 1:
                return hi_col
            return base_col

        for u in range(15, 23):
            disp.px(u, 15, pulse_boost(u, green_hi, IVORY))
            disp.px(u, 16, pulse_boost(u, green, green_hi))
        disp.px(14, 15, pulse_boost(14, IVORY, IVORY))
        disp.px(14, 16, pulse_boost(14, green_hi, IVORY))
        head_cols = (
            (13, 12, 20, red, red_hi),
            (12, 12, 20, red_hi, IVORY),
            (11, 13, 19, red_hi, IVORY),
            (10, 14, 18, red_hi, IVORY),
            (9, 15, 17, red_hi, IVORY),
            (8, 15, 17, red, red_hi),
        )
        for u, v0, v1, base_c, hi_c in head_cols:
            for v in range(v0, v1):
                c0 = IVORY if (frame is None and v in (15, 16) and u in (10, 11, 12)) else base_c
                disp.px(u, v, pulse_boost(u, c0, hi_c))
        return disp

    out_dist = None if frame is None else (frame % 8)

    def bidi_col(u, base_c, hi_c):
        if out_dist is None:
            return base_c
        dc = (15 - u) if u <= 15 else (u - 16)
        delta = (dc - out_dist) % 8
        delta = min(delta, 8 - delta)
        if delta == 0:
            return IVORY
        if delta == 1:
            return hi_c
        return base_c

    for u in range(12, 20):
        disp.px(u, 15, bidi_col(u, blue_hi, blue_bright))
        disp.px(u, 16, bidi_col(u, blue, blue_hi))
    for u, v0, v1, base_c, hi_c in ((9, 15, 17, blue_hi, IVORY), (10, 14, 18, blue_hi, blue_bright), (11, 13, 19, blue, blue_hi)):
        for v in range(v0, v1):
            disp.px(u, v, bidi_col(u, blue_hi if v in (15, 16) else base_c, hi_c))
    for u, v0, v1, base_c, hi_c in ((20, 13, 19, blue, blue_hi), (21, 14, 18, blue_hi, blue_bright), (22, 15, 17, blue_hi, IVORY)):
        for v in range(v0, v1):
            disp.px(u, v, bidi_col(u, blue_hi if v in (15, 16) else base_c, hi_c))
    return disp


def matter_cable_relay_sprites():
    blue = RGB["blue"]
    blue_hi = lighten(blue, .34)
    green = PORT_ENERGY_INPUT
    green_hi = lighten(green, .36)
    red = PORT_ENERGY_OUTPUT
    red_hi = lighten(red, .36)

    sprites = {
        "matter_cable_relay_end": _relay_end_plate(blue, blue_hi),
        "matter_cable_relay_end_out": _relay_end_plate(red, red_hi, red),
        "matter_cable_relay_end_in": _relay_end_plate(green, green_hi, green),
        "matter_cable_relay_side": _relay_side_sprite(False),
        "matter_cable_relay_oneway_side": _relay_side_sprite(True),
        "matter_cable_relay_disp_bidi_closed": _relay_disp_frame(False, False),
        "matter_cable_relay_disp_bidi_open": strip(_relay_disp_frame(False, True, f) for f in range(16)),
        "matter_cable_relay_disp_oneway_closed": _relay_disp_frame(True, False),
        "matter_cable_relay_disp_oneway_open": strip(_relay_disp_frame(True, True, f) for f in range(16)),
    }
    mcmeta = {
        "matter_cable_relay_disp_bidi_open": {"animation": {"frametime": 2, "interpolate": True}},
        "matter_cable_relay_disp_oneway_open": {"animation": {"frametime": 2, "interpolate": True}},
    }
    return sprites, mcmeta


def matter_cable_relay_models(look=RELAY_LOOK):
    if look not in RELAY_LOOKS:
        raise ValueError(f"Unknown Matter Cable Relay look: {look}")
    family = Family()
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
        if face in ("north", "south"):
            return _relay_mapped_longitudinal(box, face, "end")
        return _relay_mapped_longitudinal(box, face, "side")

    def oneway_skin(box, face):
        if face == "north":
            return _relay_mapped_longitudinal(box, face, "end_out")
        if face == "south":
            return _relay_mapped_longitudinal(box, face, "end_in")
        return _relay_mapped_longitudinal(box, face, "side")

    drawn_bidi = family.model("matter_cable_relay", "network",
                              {"end": "matter_cable_relay_end", "side": "matter_cable_relay_side"},
                              body, bidi_skin, context=body + parts, particle="matter_cable_relay_side")
    drawn_oneway = family.model("matter_cable_relay_oneway", "network",
                                {"end_out": "matter_cable_relay_end_out", "end_in": "matter_cable_relay_end_in",
                                 "side": "matter_cable_relay_oneway_side"},
                                body, oneway_skin, context=body + parts, particle="matter_cable_relay_oneway_side")

    part_names = {}
    for mode, drawn in (("bidi", drawn_bidi), ("oneway", drawn_oneway)):
        for state, emissive in (("closed", False), ("open", True)):
            lit = [Box(box.name, box.lo, box.hi, emissive=emissive, flat=True) for box in parts]
            part_name = f"matter_cable_relay_{mode}_{state}_parts"
            tex_name = f"matter_cable_relay_disp_{mode}_{state}"
            shown = family.model(part_name, "part", {"disp": tex_name}, lit,
                                 lambda box, face: _relay_mapped_longitudinal(box, face, "disp"),
                                 context=body + lit)
            family.compose(f"matter_cable_relay {mode} {state}", drawn + shown)
            part_names[(mode, state)] = part_name

    states = []
    for side, rot in ROTATION.items():
        states.append({"when": {"facing": side, "directional": "false"},
                       "apply": {"model": "rematter:block/matter_cable_relay", **rot}})
        states.append({"when": {"facing": side, "directional": "true"},
                       "apply": {"model": "rematter:block/matter_cable_relay_oneway", **rot}})
        for directional, mode in (("false", "bidi"), ("true", "oneway")):
            for is_open, state in (("false", "closed"), ("true", "open")):
                states.append({"when": {"facing": side, "directional": directional, "open": is_open},
                               "apply": {"model": "rematter:block/" + part_names[(mode, state)], **rot}})
    family.blockstates["matter_cable_relay"] = {"multipart": states}
    family.items["matter_cable_relay"] = {"model": {"type": "minecraft:composite", "models": [
        {"type": "minecraft:model", "model": "rematter:block/matter_cable_relay"},
        {"type": "minecraft:model", "model": "rematter:block/" + part_names[("bidi", "open")]},
    ]}}
    sprites, mcmeta = matter_cable_relay_sprites()
    return family, sprites, mcmeta


def spatial_anchor_sprites():
    """Full 16x16 Spatial Anchor: flush full-height ports on 4 sides, recessed 5x5 chunk-radar console on the front,
    and a sculpted recessed 3D Stepped Transmitter Dome rising flush to y=16 on top."""
    blue = RGB["blue"]
    blue_hi = lighten(blue, .40)
    blue_mid = lighten(blue, .20)
    blue_lo = scale(blue, .58)
    blue_dim = scale(blue, .32)

    # Full-height 32x32 front armored console frame (v=0..32 -> y=0..16):
    # upper brow (v=0..9) + recessed 5x5 radar bay (u=5..27, v=10..27) + Copper badge plinth (v=28..31)
    front = Sprite(fill=BASE)
    front.ring(0, 0, 32, 32, SEAM)
    front.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    # Upper brow telemetry strip & steel transceiver vents (v=2..8)
    front.rect(5, 3, 27, 7, STEEL_SHADE)
    front.bevel(5, 3, 27, 7, TRIM, STEEL_DEEP)
    for vx in (7, 11, 19, 23):
        front.rect(vx, 4, vx + 2, 6, blue)
    front.rect(14, 4, 18, 6, blue_hi)
    # Lower plinth with Copper maker's badge
    front.rect(2, 28, 30, 31, SHADE)
    front.row(28, 2, 30, BASE)
    front.rect(10, 29, 22, 31, BADGE)
    front.row(29, 10, 22, BADGE_LIGHT)
    # Recessed screen bay frame (u=3..29, v=9..27)
    front.rect(3, 9, 29, 27, WELL)
    front.bevel(3, 9, 29, 27, PORT_DARK, HIGHLIGHT)
    for cx, cy in ((2, 8), (26, 8), (2, 24), (26, 24)):
        front.rect(cx, cy, cx + 4, cy + 4, PORT_METAL)
        front.bevel(cx, cy, cx + 4, cy + 4, TRIM, PORT_DARK)
        front.rect(cx + 1, cy + 1, cx + 3, cy + 3, blue)

    # Top full-height rim + recessed 3D Transmitter Dome bay (u,v=3..29):
    # outer armored rim (0..3 & 29..32) -> dark bay floor -> dome_base (5..27) -> dome_mid (7..25) + 4 cardinal antenna struts!
    top = Sprite(fill=BASE)
    top.ring(0, 0, 32, 32, SEAM)
    top.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    top.rect(3, 3, 29, 29, WELL)
    top.bevel(2, 2, 30, 30, PORT_DARK, HIGHLIGHT)
    # North Copper orientation tab on rim
    top.rect(12, 1, 20, 3, COPPER)
    top.row(1, 12, 20, COPPER_LIGHT)
    # Four steel corner transmitter clamps + cardinal feed rails
    for cx, cy in ((1, 1), (27, 1), (1, 27), (27, 27)):
        top.rect(cx, cy, cx + 4, cy + 4, STEEL_SHADE)
        top.bevel(cx, cy, cx + 4, cy + 4, TRIM, STEEL_DEEP)
        top.rect(cx + 1, cy + 1, cx + 3, cy + 3, blue)
    for x0, y0, x1, y1 in ((14, 3, 18, 7), (14, 25, 18, 29), (3, 14, 7, 18), (25, 14, 29, 18)):
        top.rect(x0, y0, x1, y1, STEEL)
        top.bevel(x0, y0, x1, y1, TRIM, STEEL_DEEP)
    # Stepped dome_base (u,v=5..27) & dome_mid (u,v=7..25) steel collars
    top.rect(5, 5, 27, 27, STEEL_SHADE)
    top.bevel(5, 5, 27, 27, TRIM, STEEL_DEEP)
    for cx, cy in ((6, 6), (24, 6), (6, 24), (24, 24)):
        top.rect(cx, cy, cx + 2, cy + 2, blue)
    top.rect(7, 7, 25, 25, STEEL)
    top.bevel(7, 7, 25, 25, TRIM, STEEL_DEEP)
    top.rect(9, 9, 23, 23, WELL)
    top.ring(9, 9, 23, 23, blue_lo)

    # Inner stepped dome collar vertical wall texture (samples v=3..6 for dome_mid & dome_base inside top bay)
    dome_wall = Sprite(fill=STEEL_SHADE)
    dome_wall.rect(0, 0, 32, 32, STEEL_DEEP)
    dome_wall.rect(0, 3, 32, 5, STEEL)
    dome_wall.row(3, 0, 32, TRIM)
    dome_wall.rect(13, 3, 19, 5, blue)
    dome_wall.rect(0, 5, 32, 7, STEEL_SHADE)
    dome_wall.row(5, 0, 32, TRIM)
    for vx in (7, 11, 20, 24):
        dome_wall.px(vx, 5, blue)

    # Front Screen: crisp 5x5 chunk-grid radar (front_screen x=2.5..13.5, y=2.5..11 -> u=5..27, v=10..27)
    screen_idle = Sprite(fill=WELL)
    screen_idle.ring(5, 10, 27, 27, SEAM)
    screen_idle.bevel(6, 11, 26, 26, PORT_LIGHT, PORT_DARK)
    screen_idle.rect(7, 12, 25, 25, WELL)
    for gy in range(5):
        for gx in range(5):
            ux = 9 + gx * 3
            uy = 12 + gy * 2 + (1 if gy >= 2 else 0)
            col = blue_lo if (gx == 2 and gy == 2) else blue_dim
            screen_idle.rect(ux, uy, ux + 2, uy + 2, col)

    def screen_active_frame(f):
        s = Sprite(fill=WELL)
        s.ring(5, 10, 27, 27, SEAM)
        s.bevel(6, 11, 26, 26, blue_mid, blue_lo)
        s.rect(7, 12, 25, 25, WELL)
        ring_r = (f * 4.0) / 16.0
        for gy in range(5):
            for gx in range(5):
                ux = 9 + gx * 3
                uy = 12 + gy * 2 + (1 if gy >= 2 else 0)
                d = max(abs(gx - 2), abs(gy - 2))
                delta = min(abs(d - ring_r), 4.0 - abs(d - ring_r))
                if gx == 2 and gy == 2:
                    col = IVORY if f % 8 < 3 else blue_hi
                elif delta < 0.7:
                    col = blue_hi
                elif delta < 1.3:
                    col = blue_mid
                else:
                    col = blue
                s.rect(ux, uy, ux + 2, uy + 2, col)
        s.rect(7, 13, 8, 24, blue_lo)
        s.px(7, 13 + (f // 2) % 10, blue_hi)
        s.rect(24, 13, 25, 24, blue_lo)
        s.px(24, 22 - (f // 2) % 10, blue_hi)
        return s

    screen_active = strip(screen_active_frame(f) for f in range(16))

    # Top 3D Transmitter Dome Cap ("Kuppel / Sender", x,z=5..11 -> u,v=10..22; y=14.5..16 -> side v=0..3)
    dome_idle = Sprite(fill=STEEL_DEEP)
    dome_idle.rect(10, 10, 22, 22, STEEL_SHADE)
    dome_idle.bevel(10, 10, 22, 22, TRIM, STEEL_DEEP)
    dome_idle.rect(11, 11, 21, 21, WELL)
    dome_idle.ring(11, 11, 21, 21, blue_dim)
    dome_idle.rect(13, 13, 19, 19, blue_dim)
    dome_idle.rect(15, 15, 17, 17, blue_lo)
    for d in (10, 11, 20, 21):
        dome_idle.px(d, d, STEEL)
        dome_idle.px(d, 31 - d, STEEL)
    dome_idle.rect(10, 0, 22, 3, STEEL_SHADE)
    dome_idle.rect(11, 0, 21, 3, blue_dim)
    dome_idle.rect(13, 0, 19, 2, blue_lo)
    for sx in (10, 21):
        dome_idle.col(sx, 0, 3, STEEL)
        dome_idle.px(sx, 0, STEEL_DEEP)

    def dome_active_frame(f):
        s = Sprite(fill=STEEL_DEEP)
        pulse = (f * 5.0) / 16.0
        for y in range(10, 22):
            for x in range(10, 22):
                dx = x - 15.5
                dy = y - 15.5
                r = (dx * dx + dy * dy) ** 0.5
                if r > 6.6:
                    col = STEEL_DEEP
                elif r > 5.4:
                    col = TRIM if (dx + dy < 0) else STEEL_SHADE
                elif r < 1.3:
                    col = IVORY if f % 8 < 4 else blue_hi
                else:
                    delta = min(abs(r - pulse), 5.0 - abs(r - pulse))
                    if delta < 0.75:
                        col = blue_hi
                    elif delta < 1.55:
                        col = blue_mid
                    elif r < 3.6:
                        col = blue
                    else:
                        col = blue_lo
                s.px(x, y, col)
        for d in (10, 11, 20, 21):
            s.px(d, d, TRIM if d < 16 else STEEL_SHADE)
            s.px(d, 31 - d, STEEL)
        crest_v = 2 - ((f * 3) // 16)
        for y in range(0, 3):
            dist = min(abs(y - crest_v), 3 - abs(y - crest_v))
            band_col = IVORY if (y == 0 and dist == 0) else blue_hi if dist == 0 else blue_mid if dist == 1 else blue
            for x in range(10, 22):
                if x in (10, 21):
                    col = STEEL_DEEP if y == 0 else (TRIM if x == 10 else STEEL_SHADE)
                elif y == 0 and x in (11, 20):
                    col = STEEL
                else:
                    col = band_col
                s.px(x, y, col)
        return s

    dome_active = strip(dome_active_frame(f) for f in range(16))

    return (
        {
            "spatial_anchor_front": front,
            "spatial_anchor_top": top,
            "spatial_anchor_dome_wall": dome_wall,
            "spatial_anchor_screen_idle": screen_idle,
            "spatial_anchor_screen_active": screen_active,
            "spatial_anchor_dome_idle": dome_idle,
            "spatial_anchor_dome_active": dome_active,
        },
        {
            "spatial_anchor_screen_active": {"animation": {"frametime": 3, "interpolate": True}},
            "spatial_anchor_dome_active": {"animation": {"frametime": 3, "interpolate": True}},
        },
    )


def spatial_anchor_models():
    family = Family()
    # Full 16x16 flush LEFT/RIGHT/BACK/DOWN ports, recessed FRONT 5x5 radar screen, recessed TOP 3D Transmitter Dome!
    body = [
        Box("core", (0, 0, 1.5), (16, 13, 16)),
        Box("wall_south", (0, 13, 14.5), (16, 16, 16)),
        Box("wall_west", (0, 13, 0), (1.5, 16, 14.5)),
        Box("wall_east", (14.5, 13, 0), (16, 16, 14.5)),
        Box("wall_north", (1.5, 13, 0), (14.5, 16, 1.5)),
        Box("post_left", (14.5, 0, 0), (16, 13, 1.5)),
        Box("post_right", (0, 0, 0), (1.5, 13, 1.5)),
        Box("plinth", (1.5, 0, 0), (14.5, 2, 1.5)),
        Box("cap_front", (1.5, 11.5, 0), (14.5, 13, 1.5)),
        Box("dome_base", (2.5, 13, 2.5), (13.5, 13.5, 13.5), step=True),
        Box("dome_mid", (3.5, 13.5, 3.5), (12.5, 14.5, 12.5)),
    ]
    parts = [
        Box("front_screen", (2.5, 2.5, 1), (13.5, 11, 1.5), step=True, flat=True),
        Box("top_dome", (5, 14.5, 5), (11, 16, 11), flat=True),
    ]

    def body_skin(box, face):
        if face == "up":
            return "top"
        if box.name in ("dome_base", "dome_mid") and face in ("north", "south", "east", "west"):
            return "dome_wall"
        if face == "north" and box.on_boundary(face):
            return "front"
        return "inner"

    textures = {
        "front": "spatial_anchor_front",
        "top": "spatial_anchor_top",
        "dome_wall": "spatial_anchor_dome_wall",
        "inner": "casing_inner",
    }
    ports = port_plates.definition("spatial_anchor")
    drawn = family.model("spatial_anchor", "network", textures, body, body_skin,
                         context=body + parts, particle="spatial_anchor_front",
                         omit=port_plates.omitted_faces("spatial_anchor"))
    part_names = {}
    for state, emissive in (("idle", False), ("active", True)):
        lit = [Box(b.name, b.lo, b.hi, emissive=emissive, step=b.step, flat=True) for b in parts]
        part_name = f"spatial_anchor_{state}_parts"
        shown = family.model(
            part_name,
            "part",
            {
                "screen": f"spatial_anchor_screen_{state}",
                "dome": f"spatial_anchor_dome_{state}",
            },
            lit,
            lambda b, f: "screen" if b.name == "front_screen" else "dome",
            context=body + lit,
        )
        family.compose(f"spatial_anchor {state}", drawn + shown + port_plates.parts("spatial_anchor", True), port_plates.OVERLAP)
        part_names[state] = part_name
    states = []
    for facing in ("north", "east", "south", "west"):
        rot = ROTATION[facing]
        states.append({"when": {"facing": facing}, "apply": {"model": "rematter:block/spatial_anchor", **rot}})
        states.append({"when": {"facing": facing, "active": "false"}, "apply": {"model": "rematter:block/" + part_names["idle"], **rot}})
        states.append({"when": {"facing": facing, "active": "true"}, "apply": {"model": "rematter:block/" + part_names["active"], **rot}})
        states.append({"when": {"facing": facing}, "apply": {
            "type": ports["type"], **rot, "default": ports["default"], "sides": ports["sides"],
        }})
    family.blockstates["spatial_anchor"] = {"multipart": states}
    item_models = ["rematter:block/spatial_anchor", "rematter:block/" + part_names["active"]] + port_plates.default_models(ports)
    family.items["spatial_anchor"] = {"model": {"type": "minecraft:composite", "models": [
        {"type": "minecraft:model", "model": m} for m in item_models
    ]}}
    sprites, mcmeta = spatial_anchor_sprites()
    return family, sprites, mcmeta


def dimensional_link_sprites():
    """Endgame Dimensional Entangled Link: full 16x16 dark obsidian-graphite monolith with sleek thin steel+Blue+Resonant
    armored gateway frame, HUGE animated Front Interdimensional Rift Console, 4 glowing inward corner Resonance Prongs,
    and a GIANT blazing 3D Blue+Primal Dimensional Orb rising flush to y=16 — unmistakably more epic than regular Link."""
    import math
    blue = RGB["blue"]
    blue_hi = lighten(blue, .40)
    blue_lo = scale(blue, .58)
    blue_dim = scale(blue, .32)
    resonant = CABLE_TIERS["resonant_matter_cable"]["stripe"]
    spec = (PRIMAL_TEAL, PRIMAL_COOL, PRIMAL_BODY, PRIMAL_WARM, PRIMAL_GOLD)

    # Full-height 32x32 rich dark obsidian-graphite front frame + glowing vertical Blue conduit rails + Resonant brow!
    front = Sprite(fill=BASE)
    front.ring(0, 0, 32, 32, SEAM)
    front.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    # Machined top armored brow with gleaming Steel edge & Resonant + Blue emitter jewels (v=1..6)
    front.rect(2, 1, 30, 6, SHADE)
    front.row(1, 2, 30, TRIM)
    front.row(5, 2, 30, SEAM)
    for x in (5, 9, 21, 25):
        front.rect(x, 2, x + 2, 5, resonant)
    front.rect(13, 2, 19, 5, blue)
    front.row(2, 13, 19, blue_hi)
    # Sleek vertical glowing Lapis-Blue conduit rails along both front corner posts (u=1..3 & u=29..31)
    for u0 in (1, 29):
        front.rect(u0, 6, u0 + 2, 27, blue)
        front.col(u0, 6, 27, blue_hi)
        for ry in (8, 16, 24):
            front.row(ry, u0, u0 + 2, TRIM)
    # Lower plinth with Copper maker's badge flanked by Blue + Resonant crystal inlays
    front.rect(2, 28, 30, 31, SHADE)
    front.row(28, 2, 30, STEEL_SHADE)
    front.rect(10, 29, 22, 31, BADGE)
    front.row(29, 10, 22, BADGE_LIGHT)
    front.rect(4, 29, 8, 31, blue)
    front.rect(24, 29, 28, 31, blue)
    front.px(9, 29, resonant); front.px(22, 29, resonant)
    # Huge recessed gateway viewport bay (u=3..29, v=6..27)
    front.rect(3, 6, 29, 27, WELL)
    front.bevel(3, 6, 29, 27, TRIM, STEEL_DEEP)

    # Top sleek full-height rim (u,v=0..3 & 29..32) + 4 inward glowing Resonance Focus Prongs (3..7 & 25..29) cradling giant orb!
    top = Sprite(fill=BASE)
    top.ring(0, 0, 32, 32, SEAM)
    top.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    top.rect(3, 3, 29, 29, WELL)
    top.bevel(2, 2, 30, 30, TRIM, STEEL_DEEP)
    # Resonant energy inlays along the 4 rim midpoints + Copper north pointer
    for x in (9, 21):
        top.rect(x, 1, x + 2, 3, resonant)
        top.rect(x, 29, x + 2, 31, resonant)
        top.rect(1, x, 3, x + 2, resonant)
        top.rect(29, x, 31, x + 2, resonant)
    top.rect(13, 1, 19, 3, COPPER)
    top.row(1, 13, 19, COPPER_LIGHT)
    # Four corner Steel+Blue Focus Prong crowns (u,v=3..7 & 25..29) pointing inward toward the blazing orb!
    for cx, cy in ((3, 3), (25, 3), (3, 25), (25, 25)):
        top.rect(cx, cy, cx + 4, cy + 4, STEEL)
        top.bevel(cx, cy, cx + 4, cy + 4, TRIM, STEEL_DEEP)
        top.rect(cx + 1, cy + 1, cx + 3, cy + 3, blue)
    top.px(5, 5, blue_hi); top.px(26, 5, blue_hi); top.px(5, 26, blue_hi); top.px(26, 26, blue_hi)
    # Dark resonance floor with subtle Blue containment conduits radiating under the giant orb
    for i in (15, 16):
        top.col(i, 3, 29, blue_dim)
        top.row(i, 3, 29, blue_dim)

    # Vertical faces of the 4 inward Resonance Prongs (y=13..15.5 -> v=1..6, u=3..7 & 25..29)
    prong_wall = Sprite(fill=STEEL_SHADE)
    prong_wall.rect(0, 0, 32, 32, STEEL_DEEP)
    for u0 in (3, 25):
        prong_wall.rect(u0, 1, u0 + 4, 6, STEEL)
        prong_wall.bevel(u0, 1, u0 + 4, 6, TRIM, STEEL_DEEP)
        prong_wall.rect(u0 + 1, 2, u0 + 3, 5, blue)
        prong_wall.row(1, u0 + 1, u0 + 3, resonant)

    # HUGE Front Interdimensional Rift Console Screen (front_screen x=2..14, y=2.5..12.5 -> u=4..28, v=7..27 = 24x20 texels!)
    screen_idle = Sprite(fill=WELL)
    screen_idle.ring(4, 7, 28, 27, SEAM)
    screen_idle.bevel(5, 8, 27, 26, PORT_DARK, SEAM)
    screen_idle.rect(6, 9, 26, 25, WELL)
    for y in range(10, 24):
        for x in range(7, 25):
            dx, dy = x - 15.5, y - 16.5
            d2 = dx * dx + dy * dy
            if 28 < d2 <= 42:
                screen_idle.px(x, y, blue_dim)
            elif d2 <= 16:
                screen_idle.px(x, y, PRIMAL_VOID)
    screen_idle.row(17, 7, 25, blue_dim)
    screen_idle.rect(14, 15, 18, 19, blue_lo)

    def screen_linked_frame(frame):
        s = Sprite(fill=WELL)
        s.ring(4, 7, 28, 27, SEAM)
        s.bevel(5, 8, 27, 26, blue_lo, SEAM)
        s.rect(6, 9, 26, 25, WELL)
        # Dramatic swirling Interdimensional Rift Portal + horizontal energy horizon + flanking Blue power telemetry bars!
        for y in range(9, 25):
            for x in range(6, 26):
                dx = (x - 15.5) * 0.9
                dy = (y - 16.5) * 1.1
                d2 = dx * dx + dy * dy
                if d2 > 46:
                    # Deep starlit coordinate matrix with subtle Blue corner markers
                    col = PRIMAL_VOID if (x % 4 == 0 and y % 4 == 0) else WELL
                elif d2 > 34:
                    # Rotating Electric-Blue outer dimensional gateway ring
                    theta = math.atan2(dy, dx)
                    seg = (theta * 3.0 / (2.0 * math.pi) + frame / 16.0) % 1.0
                    col = blue_hi if seg < 0.28 else blue if seg < 0.72 else blue_lo
                elif d2 < 4.5:
                    col = PRIMAL_CORE
                elif d2 < 11.5:
                    col = PRIMAL_CORE_SOFT
                else:
                    # 5-stop Primal dimensional wormhole spiral!
                    theta = math.atan2(dy, dx)
                    r = math.sqrt(d2)
                    swirl = (theta * 2.0 / (2.0 * math.pi) + r * 0.16 - frame / 16.0) % 1.0
                    band = int(swirl * 8) % 8
                    if band == 0:
                        col = spec[(frame // 3) % 5]
                    elif band in (1, 2):
                        col = blue_hi
                    elif band in (3, 4):
                        col = PRIMAL_LIGHT
                    elif band == 5:
                        col = PRIMAL_BODY
                    elif band == 6:
                        col = spec[((frame // 3) + 2) % 5]
                    else:
                        col = PRIMAL_DEEP
                s.px(x, y, col)
        # Glowing dimensional energy horizon beam piercing the portal
        pkt = 7 + (frame % 18)
        s.px(pkt, 16, PRIMAL_CORE)
        s.px(31 - pkt, 17, blue_hi)
        # Flanking animated telemetry bars (left u=6, right u=25)
        bar_y = 10 + (frame % 14)
        s.col(6, 10, 24, blue_dim)
        s.rect(6, bar_y, 7, min(24, bar_y + 3), blue_hi)
        s.col(25, 10, 24, blue_dim)
        r_y = 23 - (frame % 14)
        s.rect(25, max(10, r_y - 2), 26, r_y + 1, blue_hi)
        return s

    screen_linked = strip(screen_linked_frame(f) for f in range(16))

    # GIANT Elevated 3D Blue+Primal Dimensional Orb (top_orb x,z=4..12 -> u,v=8..24; y=13..16 -> side v=0..6!)
    orb_idle = Sprite(fill=WELL)
    for y in range(8, 24):
        for x in range(8, 24):
            dx, dy = x - 15.5, y - 15.5
            d2 = dx * dx + dy * dy
            if d2 > 60:
                col = PRIMAL_VOID
            elif d2 > 42:
                col = blue_lo if (dx + dy < 0) else blue_dim
            elif d2 > 18:
                col = PRIMAL_DEEP
            else:
                col = blue_lo
            orb_idle.px(x, y, col)
    for y in range(0, 6):
        for x in range(8, 24):
            dx = abs(x - 15.5)
            if (y in (0, 5) and dx > 6.0) or dx > 7.2:
                col = PRIMAL_VOID
            elif y == 3:
                col = blue_lo
            else:
                col = PRIMAL_DEEP if dx < 4.5 else blue_dim
            orb_idle.px(x, y, col)

    def orb_linked_frame(frame):
        s = Sprite(fill=WELL)
        # Giant 16x16 blazing top view of 3D Dimensional Orb (u=8..24, v=8..24)
        for y in range(8, 24):
            for x in range(8, 24):
                dx, dy = x - 15.5, y - 15.5
                d2 = dx * dx + dy * dy
                sx, sy = x - 13.2, y - 13.2
                s2 = sx * sx + sy * sy
                if d2 > 60:
                    col = PRIMAL_VOID
                elif d2 > 44:
                    # Rotating blazing Electric-Blue dimensional containment aura
                    theta = math.atan2(dy, dx)
                    seg = (theta * 4.0 / (2.0 * math.pi) + frame / 16.0) % 1.0
                    col = PRIMAL_CORE if seg < 0.12 else blue_hi if seg < 0.45 else blue
                elif s2 < 4.5:
                    col = PRIMAL_CORE
                elif s2 < 12.0:
                    col = PRIMAL_CORE_SOFT
                else:
                    theta = math.atan2(dy, dx)
                    r = math.sqrt(d2)
                    swirl = (theta * 2.0 / (2.0 * math.pi) + r * 0.14 - frame / 16.0) % 1.0
                    band = int(swirl * 8) % 8
                    if band == 0:
                        col = spec[(frame // 3) % 5]
                    elif band in (1, 2):
                        col = blue_hi
                    elif band in (3, 4):
                        col = PRIMAL_LIGHT
                    elif band == 5:
                        col = PRIMAL_BODY
                    elif band == 6:
                        col = spec[((frame // 3) + 2) % 5]
                    else:
                        col = PRIMAL_DEEP
                s.px(x, y, col)
        # Tall glowing 16x6 side wall of the giant 3D Dimensional Orb (u=8..24, v=0..6)
        for y in range(0, 6):
            for x in range(8, 24):
                dx = abs(x - 15.5)
                if (y in (0, 5) and dx > 5.8) or (y in (1, 4) and dx > 7.0):
                    col = PRIMAL_VOID
                elif y == 3:
                    col = PRIMAL_CORE if ((x - frame) % 6 == 0) else (blue_hi if dx < 4.5 else blue)
                elif y in (1, 2) and dx < 2.6:
                    col = PRIMAL_CORE if y == 1 else PRIMAL_CORE_SOFT
                elif dx > 6.0:
                    col = blue
                else:
                    wave = ((x - 8) / 16.0 - frame / 16.0 + y * 0.14) % 1.0
                    band = int(wave * 6) % 6
                    if band == 0:
                        col = spec[(frame // 3) % 5]
                    elif band in (1, 2):
                        col = PRIMAL_LIGHT
                    elif band in (3, 4):
                        col = PRIMAL_BODY
                    else:
                        col = blue_lo
                s.px(x, y, col)
        return s

    orb_linked = strip(orb_linked_frame(f) for f in range(16))

    return (
        {
            "dimensional_entangled_link_cap": top,
            "dimensional_entangled_link_casing": front,
            "dimensional_entangled_link_prong": prong_wall,
            "dimensional_entangled_link_screen_idle": screen_idle,
            "dimensional_entangled_link_screen_linked": screen_linked,
            "dimensional_entangled_link_orb_idle": orb_idle,
            "dimensional_entangled_link_orb_linked": orb_linked,
        },
        {
            "dimensional_entangled_link_screen_linked": {"animation": {"frametime": 2, "interpolate": True}},
            "dimensional_entangled_link_orb_linked": {"animation": {"frametime": 2, "interpolate": True}},
        },
    )


def dimensional_link_models():
    """Full 16x16 flush ports on 4 sides, EPIC dark-obsidian + Blue/Resonant gateway front screen, 4 glowing inward
    corner Resonance Prongs, and a GIANT blazing 3D Blue+Primal Orb rising flush to y=16 on top."""
    family = Family()
    body = [
        Box("core", (0, 0, 1.5), (16, 13, 16)),
        Box("wall_south", (0, 13, 14.5), (16, 16, 16)),
        Box("wall_west", (0, 13, 0), (1.5, 16, 14.5)),
        Box("wall_east", (14.5, 13, 0), (16, 16, 14.5)),
        Box("wall_north", (1.5, 13, 0), (14.5, 16, 1.5)),
        Box("post_left", (14.5, 0, 0), (16, 13, 1.5)),
        Box("post_right", (0, 0, 0), (1.5, 13, 1.5)),
        Box("plinth", (1.5, 0, 0), (14.5, 2, 1.5)),
        Box("cap_front", (1.5, 12.5, 0), (14.5, 13, 1.5), step=True),
        Box("prong_nw", (1.5, 13, 1.5), (3.5, 15.5, 3.5)),
        Box("prong_ne", (12.5, 13, 1.5), (14.5, 15.5, 3.5)),
        Box("prong_sw", (1.5, 13, 12.5), (3.5, 15.5, 14.5)),
        Box("prong_se", (12.5, 13, 12.5), (14.5, 15.5, 14.5)),
    ]
    parts = [
        Box("front_screen", (2, 2.5, 1), (14, 12.5, 1.5), step=True, flat=True),
        Box("top_orb", (4, 13, 4), (12, 16, 12), flat=True),
    ]

    def shell_skin(box, face):
        if face == "up":
            return "cap"
        if box.name.startswith("prong_") and face in ("north", "south", "east", "west"):
            return "prong"
        if face == "north" and box.on_boundary(face):
            return "shell"
        return "inner"

    textures = {
        "shell": "dimensional_entangled_link_casing",
        "cap": "dimensional_entangled_link_cap",
        "prong": "dimensional_entangled_link_prong",
        "inner": "casing_inner",
    }
    ports = port_plates.definition("dimensional_entangled_link")
    drawn = family.model("dimensional_entangled_link", "network", textures, body, shell_skin,
                         context=body + parts, particle="dimensional_entangled_link_casing",
                         omit=port_plates.omitted_faces("dimensional_entangled_link"))
    part_names = {}
    for state, emissive in (("idle", False), ("linked", True)):
        lit = [Box(b.name, b.lo, b.hi, emissive=emissive, step=b.step, flat=True) for b in parts]
        part_name = f"dimensional_entangled_link_{state}_parts"
        shown = family.model(
            part_name,
            "part",
            {
                "screen": f"dimensional_entangled_link_screen_{state}",
                "orb": f"dimensional_entangled_link_orb_{state}",
            },
            lit,
            lambda b, f: "screen" if b.name == "front_screen" else "orb",
            context=body + lit,
        )
        family.compose(f"dimensional_entangled_link {state}", drawn + shown + port_plates.parts("dimensional_entangled_link", True), port_plates.OVERLAP)
        part_names[state] = part_name
    states = []
    for facing in ("north", "east", "south", "west"):
        rot = ROTATION[facing]
        states.append({"when": {"facing": facing}, "apply": {"model": "rematter:block/dimensional_entangled_link", **rot}})
        states.append({"when": {"facing": facing, "linked": "false"}, "apply": {"model": "rematter:block/" + part_names["idle"], **rot}})
        states.append({"when": {"facing": facing, "linked": "true"}, "apply": {"model": "rematter:block/" + part_names["linked"], **rot}})
        states.append({"when": {"facing": facing}, "apply": {
            "type": ports["type"], **rot, "default": ports["default"], "sides": ports["sides"],
        }})
    family.blockstates["dimensional_entangled_link"] = {"multipart": states}
    item_models = ["rematter:block/dimensional_entangled_link", "rematter:block/" + part_names["linked"]] + port_plates.default_models(ports)
    family.items["dimensional_entangled_link"] = {"model": {"type": "minecraft:composite", "models": [
        {"type": "minecraft:model", "model": m} for m in item_models
    ]}}
    sprites, mcmeta = dimensional_link_sprites()
    return family, sprites, mcmeta


def generate(check):
    out = GeneratedFiles(ROOT, check)
    for name in ("parallel_upgrade", "pressure_module", "configuration_card",
                 "wireless_booster", "dimensional_card", "anchor_upgrade",
                 "wireless_matter_terminal", "energy_core",
                 "portable_energy_cell", "reinforced_portable_energy_cell",
                 "resonant_portable_energy_cell", "primal_portable_energy_cell",
                 "pressurized_canister", "reinforced_pressurized_canister",
                 "resonant_pressurized_canister", "primal_pressurized_canister",
                 "spectrometer_lens", "research_disk",
                 "platinum_catalyst", "nickel_catalyst",
                 "bore_core", "extraction_focus_upgrade", "enrichment_upgrade", "particle_resonator",
                 "primal_matrix_core", "mass_compression_upgrade"):
        if name.endswith("portable_energy_cell"):
            pec_cases = []
            for bars in range(5):
                for auto_on in (False, True):
                    state = f"{bars}_{'on' if auto_on else 'off'}"
                    model_name = name if state == "0_off" else f"{name}_{state}"
                    out.json(ASSETS / f"models/item/{model_name}.json", {
                        "parent": "minecraft:item/generated",
                        "textures": {"layer0": f"rematter:item/{model_name}"},
                    })
                    pec_cases.append({
                        "when": state,
                        "model": {"type": "minecraft:model", "model": f"rematter:item/{model_name}"},
                    })
            out.json(ASSETS / f"items/{name}.json", {
                "model": {
                    "type": "minecraft:select",
                    "property": "rematter:portable_energy_cell_state",
                    "cases": pec_cases,
                    "fallback": {"type": "minecraft:model", "model": f"rematter:item/{name}"},
                }
            })
        elif name.endswith("pressurized_canister"):
            out.json(ASSETS / f"models/item/{name}.json", {
                "parent": "minecraft:item/generated",
                "textures": {"layer0": f"rematter:item/{name}"},
            })
            out.json(ASSETS / f"models/item/{name}_locked.json", {
                "parent": "minecraft:item/generated",
                "textures": {"layer0": f"rematter:item/{name}_locked"},
            })
            canister_cases = [
                {"when": "empty", "model": {"type": "minecraft:model", "model": f"rematter:item/{name}"}},
                {"when": "locked", "model": {"type": "minecraft:model", "model": f"rematter:item/{name}_locked"}},
            ]
            for level in range(1, 5):
                out.json(ASSETS / f"models/item/{name}_{level}.json", {
                    "parent": "minecraft:item/generated",
                    "textures": {
                        "layer0": f"rematter:item/{name}_{level}",
                        "layer1": f"rematter:item/pressurized_canister_fill_{level}",
                        "layer2": "rematter:item/pressurized_canister_glass",
                    },
                })
                canister_cases.append({
                    "when": str(level),
                    "model": {
                        "type": "minecraft:model",
                        "model": f"rematter:item/{name}_{level}",
                        "tints": [
                            {"type": "minecraft:constant", "value": -1},
                            {"type": "rematter:pressurized_canister_content"},
                            {"type": "minecraft:constant", "value": -1},
                        ],
                    },
                })
            out.json(ASSETS / f"items/{name}.json", {
                "model": {
                    "type": "minecraft:select",
                    "property": "rematter:pressurized_canister_state",
                    "cases": canister_cases,
                    "fallback": {"type": "minecraft:model", "model": f"rematter:item/{name}"},
                }
            })
        else:
            out.json(ASSETS / f"models/item/{name}.json", {"parent": "minecraft:item/generated", "textures": {"layer0": f"rematter:item/{name}"}})
            out.json(ASSETS / f"items/{name}.json", {"model": {"type": "minecraft:model", "model": f"rematter:item/{name}"}})
        if name in ("parallel_upgrade", "primal_matrix_core"):
            continue  # Recipes belong to the industrial / primal generators.
        if name == "pressure_module":
            recipe(out, name, ["RLR", "OCO", "RLR"], {
                "R": "rematter:rhevon_ingot", "L": "rematter:diamond_lattice",
                "O": "rematter:optical_circuit", "C": "rematter:control_circuit"}, unlock="rematter:machine_frame")
        elif name == "configuration_card":
            recipe(out, name, [" C ", "RSR", " P "], {
                "C": "rematter:control_circuit", "S": "rematter:structural_bars",
                "R": "rematter:rhevon_ingot", "P": "minecraft:copper_ingot"}, category="equipment")
        elif name == "wireless_booster":
            recipe(out, name, [" B ", "ECE", " P "], {
                "B": "rematter:blue_matrix_crystal", "E": "#rematter:full_ender_pearl_powders",
                "C": "rematter:control_circuit", "P": "minecraft:copper_ingot"}, count=2)
        elif name == "dimensional_card":
            recipe(out, name, ["EPE", "QNQ", "WBW"], {
                "E": "rematter:ender_conductor", "P": "rematter:primal_crystal",
                "Q": "rematter:resonant_circuit", "N": "rematter:netherite_sheath",
                "W": "rematter:wireless_booster", "B": "rematter:blue_matrix_crystal"},
                unlock="rematter:primal_crystal")
        elif name == "anchor_upgrade":
            recipe(out, name, ["SBS", "OCO", "EBE"], {
                "S": "rematter:structural_bars", "B": "rematter:blue_matrix_crystal",
                "O": "rematter:optical_circuit", "C": "rematter:control_circuit",
                "E": "rematter:ender_conductor"}, unlock="rematter:ender_conductor")
        elif name == "wireless_matter_terminal":
            recipe(out, name, [" B ", "ETE", "OKO"], {
                "B": "rematter:blue_matrix_crystal", "E": "rematter:ender_conductor",
                "T": "rematter:matter_terminal", "O": "rematter:optical_circuit",
                "K": "rematter:energy_core"}, category="equipment")
        elif name == "energy_core":
            recipe(out, name, ["CRC", "VEV", "CRC"], {
                "C": "minecraft:copper_ingot", "R": "rematter:rhevon_ingot",
                "V": "rematter:virelite_ceramic", "E": "rematter:ember_matrix_crystal"},
                unlock="rematter:ember_matrix_crystal")
        elif name == "portable_energy_cell":
            recipe(out, name, ["RKR", "CBM", "RCR"], {
                "R": "rematter:rhevon_ingot", "K": "rematter:energy_core",
                "C": "rematter:control_circuit", "B": "rematter:structural_bars",
                "M": "rematter:matter_cable"}, category="equipment")
        elif name == "reinforced_portable_energy_cell":
            recipe(out, name, ["LCL", "KBK", " O "], {
                "L": "rematter:lumivex_ingot", "C": "rematter:reinforced_matter_cable",
                "K": "rematter:energy_core", "B": "rematter:portable_energy_cell",
                "O": "rematter:optical_circuit"},
                category="equipment", recipe_type="rematter:energy_upgrade_shaped")
        elif name == "resonant_portable_energy_cell":
            recipe(out, name, ["KCK", "QBQ", " N "], {
                "K": "rematter:energy_core", "C": "rematter:resonant_matter_cable",
                "Q": "rematter:resonant_circuit", "B": "rematter:reinforced_portable_energy_cell",
                "N": "rematter:netherite_sheath"},
                category="equipment", recipe_type="rematter:energy_upgrade_shaped")
        elif name == "primal_portable_energy_cell":
            recipe(out, name, ["KCK", "VBV", "QPQ"], {
                "K": "rematter:energy_core", "C": "rematter:primal_matter_cable",
                "V": "rematter:violet_matrix_crystal", "B": "rematter:resonant_portable_energy_cell",
                "Q": "rematter:resonant_circuit", "P": "rematter:primal_matrix_core"},
                category="equipment", recipe_type="rematter:energy_upgrade_shaped")
        elif name == "pressurized_canister":
            recipe(out, name, [" C ", "SMS", "RGR"], {
                "C": "minecraft:copper_ingot", "S": "rematter:pressure_seal",
                "M": "rematter:mint_matrix_crystal", "R": "rematter:rhevon_ingot",
                "G": "minecraft:glass"}, category="equipment")
        elif name == "reinforced_pressurized_canister":
            recipe(out, name, [" S ", "LCL", "ODO"], {
                "S": "rematter:pressure_seal", "L": "rematter:lumivex_ingot",
                "C": "rematter:pressurized_canister", "O": "rematter:optical_circuit",
                "D": "rematter:diamond_lattice"}, category="equipment", recipe_type="rematter:canister_shaped")
        elif name == "resonant_pressurized_canister":
            recipe(out, name, [" S ", "NCN", "QGQ"], {
                "S": "rematter:pressure_seal", "N": "rematter:netherite_sheath",
                "C": "rematter:reinforced_pressurized_canister", "Q": "rematter:resonant_circuit",
                "G": "rematter:matrix_cluster"}, category="equipment", recipe_type="rematter:canister_shaped")
        elif name == "primal_pressurized_canister":
            recipe(out, name, [" P ", "VCQ", "RSR"], {
                "P": "rematter:primal_matrix_core", "V": "rematter:violet_matrix_crystal",
                "C": "rematter:resonant_pressurized_canister", "Q": "rematter:resonant_circuit",
                "R": "rematter:particle_resonator", "S": "rematter:pressure_seal"},
                category="equipment", recipe_type="rematter:canister_shaped")
        elif name == "spectrometer_lens":
            recipe(out, name, [" G ", "BIB", " C "], {
                "G": "minecraft:glass_pane", "B": "rematter:structural_bars",
                "I": "rematter:ice_matrix_crystal", "C": "rematter:control_circuit"},
                category="equipment", unlock="rematter:ice_matrix_crystal")
        elif name == "research_disk":
            recipe(out, name, [" G ", "CIC", " R "], {
                "G": "minecraft:glass_pane", "C": "rematter:control_circuit",
                "I": "rematter:ice_matrix_crystal", "R": "rematter:rhevon_ingot"},
                category="equipment", unlock="rematter:ice_matrix_crystal")
        elif name == "platinum_catalyst":
            recipe(out, name, ["LSL", "DVD", "LSL"], {
                "L": "rematter:lumivex_ingot", "S": "rematter:structural_bars",
                "D": "rematter:diamond_lattice", "V": "rematter:violet_matrix_crystal"},
                unlock="rematter:violet_matrix_crystal")
        elif name == "nickel_catalyst":
            recipe(out, name, ["RIR", "SVS", "RIR"], {
                "R": "rematter:rhevon_ingot", "I": "minecraft:iron_ingot",
                "S": "rematter:structural_bars", "V": "rematter:violet_matrix_crystal"},
                unlock="rematter:violet_matrix_crystal")
        elif name == "bore_core":
            recipe(out, name, ["RDR", "DSD", "C C"], {
                "R": "rematter:rhevon_ingot", "D": "rematter:diamond_lattice",
                "S": "rematter:structural_bars", "C": "minecraft:copper_ingot"},
                unlock="rematter:diamond_lattice")
        elif name == "extraction_focus_upgrade":
            recipe(out, name, ["RMR", "OCO", "RDR"], {
                "R": "rematter:rhevon_ingot", "M": "rematter:mint_matrix_crystal",
                "O": "rematter:optical_circuit", "C": "rematter:control_circuit",
                "D": "rematter:diamond_lattice"}, unlock="rematter:mint_matrix_crystal")
        elif name == "enrichment_upgrade":
            recipe(out, name, ["BCB", "RMR", "BSB"], {
                "B": "rematter:structural_bars", "C": "rematter:control_circuit",
                "R": "rematter:rhevon_ingot", "M": "rematter:copper_matrix_crystal",
                "S": "rematter:silith"}, unlock="rematter:copper_matrix_crystal")
        elif name == "particle_resonator":
            recipe(out, name, ["ENE", "VOV", "CEC"], {
                "E": "rematter:ender_conductor", "N": "rematter:netherite_sheath",
                "V": "rematter:violet_matrix_crystal", "O": "rematter:optical_circuit",
                "C": "rematter:ember_matrix_crystal"}, unlock="rematter:netherite_sheath")
        elif name == "mass_compression_upgrade":
            recipe(out, name, ["NDN", "OPO", "NBN"], {
                "N": "rematter:netherite_sheath", "D": "rematter:diamond_lattice",
                "O": "rematter:optical_circuit", "P": "rematter:pressure_module",
                "B": "rematter:structural_bars"}, unlock="rematter:netherite_sheath")

    for block_name, builder, pattern, keys, result_count in (
            (quantum_devices.CONTROLLER, quantum_devices.controller, ["QBQ", "EFE", "GKP"], {
                "Q": "rematter:resonant_circuit", "B": "rematter:blue_matrix_crystal",
                "E": "rematter:ender_conductor", "F": "rematter:machine_frame", "G": "minecraft:glass",
                "K": "rematter:energy_core", "P": "rematter:primal_crystal"}, 1),
            (quantum_devices.CONNECTOR, quantum_devices.connector, [" B ", "EOE", "CKC"], {
                "B": "rematter:blue_matrix_crystal", "E": "rematter:ender_conductor",
                "O": "rematter:optical_circuit", "C": "rematter:reinforced_matter_cable",
                "K": "rematter:energy_core"}, 2),
            ("wireless_access_point", access_point_models, [" B ", "OFO", "ECE"], {
                "B": "rematter:blue_matrix_crystal", "O": "rematter:optical_circuit",
                "F": "rematter:machine_frame", "E": "rematter:ender_conductor",
                "C": "rematter:reinforced_matter_cable"}, 1),
            ("matter_level_emitter", level_emitter_models, [" R ", "CFC", "AMA"], {
                "R": "minecraft:redstone_torch", "C": "rematter:control_circuit",
                "F": "rematter:machine_frame", "A": "rematter:matter_cable",
                "M": "rematter:mint_matrix_crystal"}, 1),
            ("matter_monitor", matter_monitor_models, [" D ", "CMC", "AFA"], {
                "D": "rematter:display_panel", "C": "rematter:control_circuit",
                "M": "rematter:mint_matrix_crystal", "A": "rematter:matter_cable",
                "F": "rematter:machine_frame"}, 2),
            ("pressurized_tank", lambda: pressurized_tank_models("pressurized_tank", 1, "matter_cable"),
             ["RCR", "GSG", "RFR"], {
                 "R": "rematter:rhevon_ingot", "C": "rematter:pressurized_canister",
                 "G": "minecraft:glass", "S": "rematter:pressure_seal",
                 "F": "rematter:machine_frame"}, 1),
            ("reinforced_pressurized_tank", lambda: pressurized_tank_models("reinforced_pressurized_tank", 2, "reinforced_matter_cable"),
             ["LSL", "GTG", "ODO"], {
                 "L": "rematter:lumivex_ingot", "S": "rematter:pressure_seal",
                 "G": "minecraft:glass", "T": "rematter:pressurized_tank",
                 "O": "rematter:optical_circuit", "D": "rematter:diamond_lattice"}, 1),
            ("resonant_pressurized_tank", lambda: pressurized_tank_models("resonant_pressurized_tank", 3, "resonant_matter_cable"),
             ["NSN", "GTG", "QMQ"], {
                 "N": "rematter:netherite_sheath", "S": "rematter:pressure_seal",
                 "G": "minecraft:glass", "T": "rematter:reinforced_pressurized_tank",
                 "Q": "rematter:resonant_circuit", "M": "rematter:matrix_cluster"}, 1),
            ("primal_pressurized_tank", lambda: pressurized_tank_models("primal_pressurized_tank", 4, "primal_matter_cable"),
             ["QPQ", "GTG", "RVR"], {
                 "Q": "rematter:resonant_circuit", "P": "rematter:primal_matrix_core",
                 "G": "rematter:primal_reactor_glass", "T": "rematter:resonant_pressurized_tank",
                 "R": "rematter:particle_resonator", "V": "rematter:violet_matrix_crystal"}, 1),
            ("matter_cable_relay", matter_cable_relay_models, [" R ", "CBC", "AMA"], {
                "R": "minecraft:redstone", "C": "rematter:control_circuit",
                "B": "rematter:blue_matrix_crystal", "A": "rematter:matter_cable",
                "M": "rematter:machine_frame"}, 1),
            ("spatial_anchor", spatial_anchor_models, ["EBE", "FAF", "RKR"], {
                "E": "rematter:ender_conductor", "B": "rematter:blue_matrix_crystal",
                "F": "rematter:machine_frame", "A": "rematter:anchor_upgrade",
                "R": "rematter:rhevon_ingot", "K": "rematter:energy_core"}, 1),
            ("dimensional_entangled_link", dimensional_link_models, ["PBP", "ELE", "QNQ"], {
                "P": "rematter:primal_crystal", "B": "rematter:blue_matrix_crystal",
                "E": "rematter:ender_conductor", "L": "rematter:entangled_link",
                "Q": "rematter:resonant_circuit", "N": "rematter:netherite_sheath"}, 2),
    ):
        built = builder()
        if len(built) == 3:
            family, sprites, mcmeta = built
        else:
            family, sprites = built
            mcmeta = {}
        for name, sprite in sprites.items():
            out.png(ASSETS / f"textures/block/{name}.png", sprite.width, sprite.height, sprite.pixel)
        for name, meta in mcmeta.items():
            out.json(ASSETS / f"textures/block/{name}.png.mcmeta", meta)
        for folder, files in (("models/block", family.models), ("models/item", getattr(family, "item_models", {})),
                              ("blockstates", family.blockstates), ("items", family.items)):
            for name, value in files.items():
                out.json(ASSETS / folder / f"{name}.json", value)
        block_recipe_type = "rematter:canister_shaped" if block_name.endswith("pressurized_tank") else "minecraft:crafting_shaped"
        recipe(out, block_name, pattern, keys, count=result_count, recipe_type=block_recipe_type)
        out.json(DATA / f"loot_table/blocks/{block_name}.json", {
            "type": "minecraft:block",
            "pools": [{"rolls": 1, "entries": [{"type": "minecraft:item", "name": f"rematter:{block_name}"}],
                       "conditions": [{"condition": "minecraft:survives_explosion"}]}]})

    for suffix in ("", "_trusted", "_private"):
        stem = "security_card" + suffix
        out.json(ASSETS / f"models/item/{stem}.json", {
            "parent": "minecraft:item/generated",
            "textures": {"layer0": f"rematter:item/{stem}"}})
    out.json(ASSETS / "items/security_card.json", {
        "model": {
            "type": "minecraft:select",
            "property": "minecraft:component",
            "component": "rematter:security_card_mode",
            "cases": [
                {"when": "public", "model": {"type": "minecraft:model", "model": "rematter:item/security_card"}},
                {"when": "trusted", "model": {"type": "minecraft:model", "model": "rematter:item/security_card_trusted"}},
                {"when": "private", "model": {"type": "minecraft:model", "model": "rematter:item/security_card_private"}},
            ],
            "fallback": {"type": "minecraft:model", "model": "rematter:item/security_card"},
        }
    })
    recipe(out, "security_card", [" S ", "RCR", " I "], {
        "S": "rematter:structural_bars", "R": "rematter:rhevon_ingot",
        "C": "rematter:control_circuit", "I": "minecraft:iron_ingot"},
        category="equipment")

    for suffix in ("", "_rotate", "_dismantle"):
        stem = "matter_wrench" + suffix
        out.json(ASSETS / f"models/item/{stem}.json", {
            "parent": "minecraft:item/handheld",
            "textures": {"layer0": f"rematter:item/{stem}"}})
    out.json(ASSETS / "items/matter_wrench.json", {
        "model": {
            "type": "minecraft:select",
            "property": "minecraft:component",
            "component": "rematter:wrench_mode",
            "cases": [
                {"when": "ports", "model": {"type": "minecraft:model", "model": "rematter:item/matter_wrench"}},
                {"when": "rotate", "model": {"type": "minecraft:model", "model": "rematter:item/matter_wrench_rotate"}},
                {"when": "dismantle", "model": {"type": "minecraft:model", "model": "rematter:item/matter_wrench_dismantle"}},
            ],
            "fallback": {"type": "minecraft:model", "model": "rematter:item/matter_wrench"},
        }
    })
    recipe(out, "matter_wrench", ["B B", " C ", " B "], {
        "B": "rematter:structural_bars", "C": "minecraft:copper_ingot"},
        category="equipment", unlock="rematter:structural_bars")
    out.json(COMMON_TAGS / "tools/wrench.json", {"replace": False, "values": ["rematter:matter_wrench"]})
    out.json(COMMON_TAGS / "tools.json", {"replace": False, "values": ["#c:tools/wrench"]})
    out.json(COMMON_TAGS / "wrenches.json", {"replace": False, "values": ["rematter:matter_wrench"]})
    out.json(COMMON_TAGS / "books.json", {"replace": False, "values": ["rematter:guide"]})

    data_root = ROOT / "src/main/resources/data"
    out.json(data_root / "minecraft/tags/item/bookshelf_books.json", {"replace": False, "values": ["rematter:guide"]})

    # Pipe Connector auto-routing support for Matter Cables, Fluid Pipes, Gas Pipes and Item Pipes.
    cable_ids = [
        "rematter:matter_cable",
        "rematter:reinforced_matter_cable",
        "rematter:resonant_matter_cable",
        "rematter:primal_matter_cable",
    ]
    fluid_pipe_ids = [
        "rematter:fluid_pipe",
        "rematter:reinforced_fluid_pipe",
        "rematter:resonant_fluid_pipe",
        "rematter:primal_fluid_pipe",
    ]
    gas_pipe_ids = [
        "rematter:gas_pipe",
        "rematter:reinforced_gas_pipe",
        "rematter:resonant_gas_pipe",
        "rematter:primal_gas_pipe",
    ]
    item_pipe_ids = [
        "rematter:item_pipe",
        "rematter:reinforced_item_pipe",
        "rematter:resonant_item_pipe",
        "rematter:primal_item_pipe",
    ]
    storage_bin_ids = [
        "rematter:storage_bin",
        "rematter:reinforced_storage_bin",
        "rematter:resonant_storage_bin",
        "rematter:primal_storage_bin",
    ]
    tank_ids = [
        "rematter:pressurized_tank",
        "rematter:reinforced_pressurized_tank",
        "rematter:resonant_pressurized_tank",
        "rematter:primal_pressurized_tank",
    ]
    canister_ids = [
        "rematter:pressurized_canister",
        "rematter:reinforced_pressurized_canister",
        "rematter:resonant_pressurized_canister",
        "rematter:primal_pressurized_canister",
    ]
    portable_cell_ids = [
        "rematter:portable_energy_cell",
        "rematter:reinforced_portable_energy_cell",
        "rematter:resonant_portable_energy_cell",
        "rematter:primal_portable_energy_cell",
    ]
    out.json(data_root / "pipe_connector/tags/block/pipe_block.json",
             {"replace": False, "values": [*cable_ids, *fluid_pipe_ids, *gas_pipe_ids, *item_pipe_ids]})
    out.json(data_root / "pipe_connector/tags/item/placeable_items.json",
             {"replace": False, "values": [*cable_ids, *fluid_pipe_ids, *gas_pipe_ids, *item_pipe_ids]})

    # Curios wearability for Wireless Matter Terminal, all 4 Portable Energy Cell tiers, and Lenses.
    out.json(data_root / "curios/tags/item/belt.json", {
        "replace": False, "values": ["rematter:wireless_matter_terminal", *portable_cell_ids]})
    out.json(data_root / "curios/tags/item/charm.json", {
        "replace": False,
        "values": ["rematter:wireless_matter_terminal", *portable_cell_ids,
                   "rematter:spectrometer_lens", "rematter:discovery_lens"]})
    out.json(data_root / "curios/tags/item/curio.json", {
        "replace": False,
        "values": ["rematter:wireless_matter_terminal", *portable_cell_ids,
                   "rematter:spectrometer_lens", "rematter:discovery_lens"]})

    quantum_devices_ids = ["rematter:" + name for name in (quantum_devices.CONTROLLER, quantum_devices.CONNECTOR)]
    # AE2 & Applied Mekanistics P2P Tunnel attunements.
    out.json(data_root / "ae2/tags/item/p2p_attunements/fe_p2p_tunnel.json", {
        "replace": False,
        "values": [
            *cable_ids,
            "rematter:matter_cable_relay",
            *quantum_devices_ids,
            "rematter:energy_cube",
            "rematter:reinforced_energy_cube",
            "rematter:resonant_energy_cube",
            "rematter:primal_energy_cube",
        ],
    })
    out.json(data_root / "ae2/tags/item/p2p_attunements/fluid_p2p_tunnel.json", {
        "replace": False,
        "values": [*fluid_pipe_ids, "rematter:pipe_valve", "rematter:fluid_pump", *canister_ids, *tank_ids],
    })
    out.json(data_root / "ae2/tags/item/p2p_attunements/item_p2p_tunnel.json", {
        "replace": False,
        "values": [*item_pipe_ids, "rematter:pipe_valve", *storage_bin_ids, "rematter:matter_void"],
    })
    out.json(data_root / "appmek/tags/item/p2p_attunements/chemical_p2p_tunnel.json", {
        "replace": False,
        "values": [*gas_pipe_ids, "rematter:pipe_valve", *canister_ids, *tank_ids],
    })

    # Relocation, dupe & security protection tags across major tech/magic/building mods
    # (Mekanism Cardboard Box, AE2 Spatial Storage, Building Gadgets 2, FTBIC, Just Dire Things,
    # Oritech Black Hole, Productive Bees Quarry Bee, Thaumaturge Portable Hole, Carry On, Entangled).
    relocation_protected = [
        "rematter:analyzer",
        "rematter:atmospheric_collector",
        "rematter:cell_transfer_station",
        "rematter:charging_pad",
        "rematter:chemical_processor",
        "rematter:chemical_reactor_controller",
        "rematter:crystal_generator",
        "rematter:decomposer",
        "rematter:decomposer_reactor_controller",
        "rematter:deep_extractor",
        "rematter:dimensional_entangled_link",
        "rematter:energy_cube",
        "rematter:energy_matrix_controller",
        "rematter:energy_matrix_port",
        "rematter:energy_reactor_controller",
        "rematter:energy_reactor_port",
        "rematter:entangled_link",
        "rematter:fluid_pipe",
        "rematter:fluid_pump",
        "rematter:gas_pipe",
        "rematter:hand_preparator",
        "rematter:industrial_crystal_generator",
        "rematter:item_pipe",
        "rematter:machine_port",
        "rematter:material_preparator",
        "rematter:material_synthesizer",
        "rematter:matter_cable",
        "rematter:matter_cable_relay",
        "rematter:matter_drive",
        "rematter:matter_level_emitter",
        "rematter:matter_monitor",
        "rematter:matter_terminal",
        "rematter:matter_void",
        "rematter:network_interface",
        "rematter:photovoltaic_generator",
        "rematter:pipe_valve",
        "rematter:preparation_reactor_controller",
        "rematter:pressurized_tank",
        "rematter:primal_converter",
        "rematter:primal_energy_cube",
        "rematter:primal_fluid_pipe",
        "rematter:primal_gas_pipe",
        "rematter:primal_item_pipe",
        "rematter:primal_machine_port",
        "rematter:primal_matter_cable",
        "rematter:primal_pressurized_tank",
        "rematter:primal_reactor_controller",
        "rematter:primal_storage_bin",
        *quantum_devices_ids,
        "rematter:reinforced_energy_cube",
        "rematter:reinforced_fluid_pipe",
        "rematter:reinforced_gas_pipe",
        "rematter:reinforced_item_pipe",
        "rematter:reinforced_matter_cable",
        "rematter:reinforced_pressurized_tank",
        "rematter:reinforced_storage_bin",
        "rematter:resonance_generator",
        "rematter:resonance_generator_part",
        "rematter:resonant_energy_cube",
        "rematter:resonant_fluid_pipe",
        "rematter:resonant_gas_pipe",
        "rematter:resonant_item_pipe",
        "rematter:resonant_matter_cable",
        "rematter:resonant_pressurized_tank",
        "rematter:resonant_storage_bin",
        "rematter:sinter_furnace",
        "rematter:spatial_anchor",
        "rematter:storage_bin",
        "rematter:synthesizer_reactor_controller",
        "rematter:thermal_gradient_generator",
        "rematter:transmutation_machine_port",
        "rematter:transmutation_reactor_controller",
        "rematter:wind_generator",
        "rematter:wind_generator_part",
        "rematter:wireless_access_point",
    ]
    out.json(data_root / "rematter/tags/block/relocation_not_supported.json", {
        "replace": False,
        "values": relocation_protected,
    })
    for rel_tag in (
        "c/tags/block/relocation_not_supported.json",
        "c/tags/block/relocation_not_permitted.json",
        "mekanism/tags/block/cardboard_blacklist.json",
        "buildinggadgets2/tags/block/deny.json",
        "justdirethings/tags/block/swapper_deny.json",
        "thaumaturge/tags/block/portable_hole_blacklist.json",
        "carryon/tags/block/block_blacklist.json",
    ):
        out.json(data_root / rel_tag, {"replace": False, "values": ["#rematter:relocation_not_supported"]})
    for rel_and_primal_tag in (
        "justdirethings/tags/block/paradox_absorb_deny.json",
        "oritech/tags/block/blackhole_blacklist.json",
    ):
        out.json(data_root / rel_and_primal_tag, {
            "replace": False,
            "values": ["#rematter:relocation_not_supported", "#rematter:primal_ores"],
        })
    out.json(data_root / "productivebees/tags/block/dupe_blacklist.json", {
        "replace": False,
        "values": ["#rematter:primal_ores"],
    })
    out.json(data_root / "entangled/tags/block/invalid_targets.json", {
        "replace": False,
        "values": [
            *cable_ids,
            *fluid_pipe_ids,
            *gas_pipe_ids,
            *item_pipe_ids,
            "rematter:matter_cable_relay",
            "rematter:pipe_valve",
            "rematter:entangled_link",
            "rematter:dimensional_entangled_link",
            "rematter:spatial_anchor",
            *quantum_devices_ids,
        ],
    })
    print(f"Verified {out.count} device/tool files" if check else f"Generated {out.count} device/tool files")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true")
    generate(parser.parse_args().check)
