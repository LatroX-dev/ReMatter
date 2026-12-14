#!/usr/bin/env python3
"""Generate textures, full-chassis models, upper segments, miniature item models, blockstates and recipes for ReMatter's four passive generators."""
from pathlib import Path
import argparse
import math

from family_geometry import Box, FACES, build, check_boxes, mapped_uv, number
from family_palette import (BADGE, BADGE_LIGHT, BASE, COPPER, COPPER_LIGHT, HIGHLIGHT, IVORY, LED,
                            PORT_DARK, PORT_LIGHT, PORT_METAL, SEAM, SHADE, STEEL, STEEL_DEEP,
                            STEEL_SHADE, TRIM, WELL, lighten, scale)
from family_sprites import CLEAR, Sprite, bolt
from generate_family_assets import Family
from generated_files import GeneratedFiles
from machine_palette import RGB
import port_plates
from recipe_discovery import shaped_discovery
from work_sprites import strip

ROOT = Path(__file__).resolve().parents[1]
ART = ROOT / 'src/main/resources/assets/rematter'
DATA = ROOT / 'src/main/resources/data/rematter'

PASSIVE_ROLES = ('automatic', 'power_output', 'matter', 'redstone')

# Crisp GUI framing for miniature multi-height item silhouettes
MINI_ITEM_DISPLAY_WIND = {
    'gui': {'rotation': [22, 212, 0], 'translation': [0, 0, 0], 'scale': [0.80, 0.80, 0.80]},
    'ground': {'rotation': [0, 0, 0], 'translation': [0, 3, 0], 'scale': [0.35, 0.35, 0.35]},
    'fixed': {'rotation': [0, 180, 0], 'translation': [0, 0, 0], 'scale': [0.55, 0.55, 0.55]},
    'thirdperson_righthand': {'rotation': [75, 45, 0], 'translation': [0, 2.5, 0], 'scale': [0.42, 0.42, 0.42]},
    'firstperson_righthand': {'rotation': [0, 225, 0], 'translation': [0, 1, 0], 'scale': [0.45, 0.45, 0.45]},
    'firstperson_lefthand': {'rotation': [0, 135, 0], 'translation': [0, 1, 0], 'scale': [0.45, 0.45, 0.45]},
}
MINI_ITEM_DISPLAY_RESONANCE = {
    'gui': {'rotation': [24, 215, 0], 'translation': [0, 0, 0], 'scale': [0.76, 0.76, 0.76]},
    'ground': {'rotation': [0, 0, 0], 'translation': [0, 3, 0], 'scale': [0.32, 0.32, 0.32]},
    'fixed': {'rotation': [0, 180, 0], 'translation': [0, 0, 0], 'scale': [0.52, 0.52, 0.52]},
    'thirdperson_righthand': {'rotation': [75, 45, 0], 'translation': [0, 2.5, 0], 'scale': [0.40, 0.40, 0.40]},
    'firstperson_righthand': {'rotation': [0, 225, 0], 'translation': [0, 0.5, 0], 'scale': [0.42, 0.42, 0.42]},
    'firstperson_lefthand': {'rotation': [0, 135, 0], 'translation': [0, 0.5, 0], 'scale': [0.42, 0.42, 0.42]},
}


def _standard_port_entry(sides, casing='plain'):
    """Standard 16x16 ReMatter port plates (port_plain_* or port_reactor_*) matching all compact machines."""
    entry_sides = {}
    defaults = {}
    for side in sides:
        entry_sides[side] = {'disabled': f'rematter:block/port_{casing}_{side}_disabled'}
        for role in PASSIVE_ROLES:
            entry_sides[side][role] = f'rematter:block/port_{casing}_{side}_{role}'
        defaults[side] = 'automatic'
    return {'type': port_plates.TYPE, 'default': defaults, 'sides': entry_sides}


def _blockstate_with_ports(base_model, idle_part, active_part, plate_entry):
    parts = []
    for facing, rot in (('north', {}), ('east', {'y': 90}), ('south', {'y': 180}), ('west', {'y': 270})):
        parts.append({'when': {'facing': facing}, 'apply': {'model': f'rematter:block/{base_model}', **rot}})
        parts.append({'when': {'facing': facing, 'active': 'false'}, 'apply': {'model': f'rematter:block/{idle_part}', **rot}})
        parts.append({'when': {'facing': facing, 'active': 'true'}, 'apply': {'model': f'rematter:block/{active_part}', **rot}})
        parts.append({'when': {'facing': facing}, 'apply': {**plate_entry, **rot}})
    return {'multipart': parts}


def _item_with_ports(base_model, active_part, plate_entry):
    models = [
        {'type': 'minecraft:model', 'model': f'rematter:block/{base_model}'},
        {'type': 'minecraft:model', 'model': f'rematter:block/{active_part}'},
    ]
    for model in port_plates.default_models(plate_entry):
        models.append({'type': 'minecraft:model', 'model': model})
    return {'model': {'type': 'minecraft:composite', 'models': models}}


def _mini_box_element(name, lo, hi, face_textures, *, face_uvs=None, emissive=False, rotation=None):
    """Build one clean 0.5-grid item box with automatic or explicit 2-texel-per-pixel UVs on 32x32 family sprites."""
    faces = {}
    for face, tex in face_textures.items():
        fd = {'texture': '#' + tex}
        if face_uvs and face in face_uvs:
            fd['uv'] = [number(v) for v in face_uvs[face]]
        faces[face] = fd
    el = {
        'name': name,
        'from': [number(v) for v in lo],
        'to': [number(v) for v in hi],
        'faces': faces,
    }
    if emissive:
        el['shade'] = False
        el['light_emission'] = 15
        el['neoforge_data'] = {'ambient_occlusion': False}
    if rotation is not None:
        el['rotation'] = rotation
    return el


# -------------------------------------------------------------------------------------------------
# 1. Thermal Gradient Generator (Full 16x16x16 machined Seebeck heat exchanger — Ember + Ice)
# -------------------------------------------------------------------------------------------------

def thermal_sprites():
    ember = RGB['ember']
    ember_hi = lighten(ember, .42)
    ember_lo = scale(ember, .55)
    ember_dim = scale(ember, .34)
    # Cryo Blue (LED['blue'] #54b8f1) gives an unmistakable Cold-Top / Hot-Bottom thermal gradient,
    # while Silith Ice (#d7d1bc) stays crisp on the upper crystal emblem & center radiator bridge (S5).
    cryo = LED['blue']
    cryo_hi = lighten(cryo, .38)
    cryo_lo = scale(cryo, .55)
    cryo_dim = scale(cryo, .32)
    ice = RGB['ice']

    # Full 16x16 machined Seebeck heat-exchanger front (distinct side radiator louvers, Cryo-Blue crown, Ember boiler plinth)
    front = Sprite(fill=BASE)
    front.ring(0, 0, 32, 32, SEAM)
    front.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    # Upper machined cryo crown (v=1..7) with steel heatsink fins, Silith Ice crystal emblem & glowing Cryo-Blue frost rail
    front.rect(1, 1, 31, 7, SHADE)
    front.bevel(1, 1, 31, 7, HIGHLIGHT, SEAM)
    for x in (3, 7, 23, 27):
        front.rect(x, 2, x + 2, 5, STEEL_SHADE)
        front.col(x, 2, 5, TRIM)
    front.rect(11, 2, 21, 5, WELL)
    front.rect(12, 3, 20, 4, ice)
    front.row(6, 3, 29, cryo)
    # Recessed thermocouple chamber bezel (u=4..28, v=7..25) flanked by horizontal heatsink louvers
    front.rect(4, 7, 28, 25, PORT_METAL)
    front.bevel(4, 7, 28, 25, PORT_LIGHT, PORT_DARK)
    front.rect(5, 8, 27, 24, WELL)
    for ly in (9, 13, 17, 21):
        front.rect(2, ly, 4, ly + 2, SEAM)
        front.row(ly, 2, 4, cryo_lo if ly < 15 else ember_lo)
        front.rect(28, ly, 30, ly + 2, SEAM)
        front.row(ly, 28, 30, cryo_lo if ly < 15 else ember_lo)
    # Lower heat-absorber boiler plinth (v=25..31) with wide Ember heat bar + Copper maker's badge
    front.rect(1, 25, 31, 31, SHADE)
    front.row(25, 1, 31, HIGHLIGHT)
    front.row(26, 3, 29, ember)
    front.rect(10, 28, 22, 30, BADGE)
    front.row(28, 10, 22, BADGE_LIGHT)
    front.rect(3, 28, 8, 30, STEEL_DEEP)
    front.rect(24, 28, 29, 30, STEEL_DEEP)

    # Inner fin/recess metal sprite (clean brushed steel without stray horizontal stripes)
    side = Sprite(fill=STEEL_SHADE)
    side.ring(0, 0, 32, 32, SEAM)
    side.bevel(1, 1, 31, 31, TRIM, STEEL_DEEP)

    # Top recessed cryo radiator deck (32x32): 4 machined steel cooling fins over glowing Cryo-Blue coolant channels + Ice bridge
    top = Sprite(fill=BASE)
    top.ring(0, 0, 32, 32, SEAM)
    top.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    top.rect(3, 3, 29, 29, WELL)
    top.ring(3, 3, 29, 29, SEAM)
    for y in (9, 22):
        top.row(y, 5, 27, cryo_lo)
        top.row(y + 1, 5, 27, cryo)
    top.rect(5, 15, 27, 17, cryo)
    top.row(15, 6, 26, cryo_hi)
    top.rect(13, 15, 19, 17, ice)
    for y0, y1 in ((5, 8), (11, 14), (18, 21), (24, 27)):
        top.rect(4, y0, 28, y1, STEEL_SHADE)
        top.row(y0, 4, 28, TRIM)
        top.row(y1 - 1, 4, 28, STEEL_DEEP)
        top.col(4, y0, y1, TRIM)
        top.col(27, y0, y1, STEEL_DEEP)
    top.rect(12, 1, 20, 3, COPPER)
    top.row(1, 12, 20, COPPER_LIGHT)

    # Bottom heavy Copper/Ember thermal absorber plate
    bottom = Sprite(fill=SHADE)
    bottom.ring(0, 0, 32, 32, SEAM)
    bottom.bevel(1, 1, 31, 31, COPPER_LIGHT, SEAM)
    bottom.rect(4, 4, 28, 28, COPPER)
    bottom.bevel(4, 4, 28, 28, COPPER_LIGHT, SEAM)
    for y in (8, 15, 22):
        bottom.rect(6, y, 26, y + 2, ember)
    bottom.rect(12, 12, 20, 20, WELL)
    bottom.rect(13, 13, 19, 19, ember_hi)

    # Thermocouple viewport (u=5..27, v=7..24 -> 22x17 texels): Cryo-Blue top / Ember-Red bottom
    idle = Sprite(fill=WELL)
    idle.ring(5, 7, 27, 24, SEAM)
    idle.rect(6, 8, 26, 11, cryo_dim)
    idle.rect(6, 20, 26, 23, ember_dim)
    for x in (8, 13, 18, 23):
        idle.rect(x, 11, x + 2, 20, STEEL_DEEP)
        idle.col(x, 11, 20, STEEL_SHADE)

    def active_frame(f):
        s = Sprite(fill=WELL)
        s.ring(5, 7, 27, 24, SEAM)
        # Vibrant Cryo-Blue cold condenser manifold on TOP (v=8..11) + glowing Ember-Red hot boiler on BOTTOM (v=20..23)
        s.rect(6, 8, 26, 11, cryo)
        s.row(8, 7, 25, cryo_hi)
        s.row(10, 6, 26, cryo_lo)
        s.rect(6, 20, 26, 23, ember)
        s.row(22, 7, 25, ember_hi)
        s.row(20, 6, 26, ember_lo)
        # Subtle center Seebeck conversion bus line at v=15
        s.row(15, 6, 26, STEEL_DEEP)
        # Four vertical Seebeck tubes: sinking Cryo-Blue cold front (top half) meeting rising Ember-Red heat wave (bottom half)
        for i, x in enumerate((8, 13, 18, 23)):
            cold_y = 10 + ((f + i * 4) % 6)
            hot_y = 20 - ((f + i * 4) % 5)
            for y in range(10, 15):
                d = min(abs(y - cold_y), 6 - abs(y - cold_y))
                col = cryo_hi if d == 0 else cryo if d == 1 else cryo_lo
                s.px(x, y, col)
                s.px(x + 1, y, col)
            # Seebeck junction spark where cold blue meets hot red
            spark = (f + i * 4) % 8 < 2
            s.px(x, 15, IVORY if spark else STEEL)
            s.px(x + 1, 15, IVORY if spark else STEEL)
            for y in range(16, 21):
                d = min(abs(y - hot_y), 5 - abs(y - hot_y))
                col = ember_hi if d == 0 else ember if d == 1 else ember_lo
                s.px(x, y, col)
                s.px(x + 1, y, col)
        return s

    return (
        {
            'thermal_gradient_generator_front': front,
            'thermal_gradient_generator_side': side,
            'thermal_gradient_generator_top': top,
            'thermal_gradient_generator_bottom': bottom,
            'thermal_gradient_generator_chamber_idle': idle,
            'thermal_gradient_generator_chamber_active': strip(active_frame(f) for f in range(16)),
        },
        {'thermal_gradient_generator_chamber_active': {'animation': {'frametime': 3, 'interpolate': True}}},
    )


def thermal_models(family):
    # Full 16x16x16 machined ReMatter chassis: standard 12x12 port_plain_* plates on left/right/back,
    # recessed crisp front thermocouple display, sculpted recessed top cryo radiator fins.
    body = [
        Box('core', (0, 0, 1.5), (16, 15, 16)),
        Box('front_bottom', (0, 0, 0), (16, 4, 1.5)),
        Box('front_top', (0, 12.5, 0), (16, 16, 1.5)),
        Box('front_left', (13.5, 4, 0), (16, 12.5, 1.5)),
        Box('front_right', (0, 4, 0), (2.5, 12.5, 1.5)),
        Box('rim_east', (14.5, 15, 1.5), (16, 16, 16)),
        Box('rim_west', (0, 15, 1.5), (1.5, 16, 16)),
        Box('rim_south', (1.5, 15, 14.5), (14.5, 16, 16)),
        Box('fin_1', (2, 15, 2.5), (14, 16, 4)),
        Box('fin_2', (2, 15, 5.5), (14, 16, 7)),
        Box('fin_3', (2, 15, 9), (14, 16, 10.5)),
        Box('fin_4', (2, 15, 12), (14, 16, 13.5)),
    ]
    parts = [Box('chamber', (2.5, 4, 1), (13.5, 12.5, 1.5), step=True, flat=True)]

    def skin(box, face):
        if face == 'up':
            return 'top'
        if face == 'down':
            return 'bottom'
        if face == 'north' and box.name.startswith('front_'):
            return 'front'
        return 'side'

    textures = {
        'front': 'thermal_gradient_generator_front',
        'side': 'thermal_gradient_generator_side',
        'top': 'thermal_gradient_generator_top',
        'bottom': 'thermal_gradient_generator_bottom',
    }
    drawn = family.model('thermal_gradient_generator', 'network', textures, body, skin,
                         context=body + parts, particle='thermal_gradient_generator_front',
                         omit=('east', 'west', 'south'))
    part_names = []
    for state, emissive in (('idle', False), ('active', True)):
        lit = [Box(b.name, b.lo, b.hi, emissive=emissive, step=b.step, flat=True) for b in parts]
        pname = f'thermal_gradient_generator_{state}_parts'
        shown = family.model(pname, 'part', {'chamber': f'thermal_gradient_generator_chamber_{state}'},
                             lit, lambda box, face: 'chamber', context=body + lit)
        family.compose(f'thermal_gradient_generator {state}', drawn + shown)
        part_names.append(pname)

    entry = _standard_port_entry(('left', 'right', 'back'), casing='plain')
    family.blockstates['thermal_gradient_generator'] = _blockstate_with_ports(
        'thermal_gradient_generator', part_names[0], part_names[1], entry)
    family.items['thermal_gradient_generator'] = _item_with_ports(
        'thermal_gradient_generator', part_names[1], entry)


# -------------------------------------------------------------------------------------------------
# 2. Photovoltaic Collector (16x6x16 sleek low-profile solar slab — Amber + Ember — UNCHANGED)
# -------------------------------------------------------------------------------------------------

def solar_sprites():
    amber = RGB['amber']
    amber_hi = lighten(amber, .42)
    amber_lo = scale(amber, .58)
    amber_dim = scale(amber, .32)
    ember = RGB['ember']
    ember_hi = lighten(ember, .42)
    ember_lo = scale(ember, .55)
    ember_dim = scale(ember, .34)

    front = Sprite(fill=BASE)
    front.ring(0, 22, 32, 32, SEAM)
    front.bevel(1, 23, 31, 31, HIGHLIGHT, SHADE)
    front.rect(3, 23, 29, 30, PORT_METAL)
    front.bevel(3, 23, 29, 30, PORT_LIGHT, PORT_DARK)
    front.rect(4, 24, 28, 29, WELL)
    front.rect(11, 29, 21, 31, BADGE)
    front.row(29, 11, 21, BADGE_LIGHT)
    front.rect(1, 20, 31, 22, STEEL_SHADE)
    front.row(20, 1, 31, TRIM)
    front.row(21, 1, 31, SEAM)

    # Recessed front solar-irradiance display strip (u=4..28, v=24..29 -> 24x5 texels: sunburst icon + 5-cell flux meter)
    strip_idle = Sprite(fill=WELL)
    strip_idle.ring(4, 24, 28, 29, SEAM)
    strip_idle.rect(6, 25, 9, 28, amber_dim)
    for cell_x in (11, 14, 17, 20, 23):
        strip_idle.rect(cell_x, 25, cell_x + 2, 28, amber_dim if cell_x < 20 else ember_dim)

    def strip_active_frame(f):
        s = Sprite(fill=WELL)
        s.ring(4, 24, 28, 29, SEAM)
        # Animated golden sunburst icon on left (u=5..10, v=24..29)
        s.rect(6, 25, 9, 28, amber)
        s.px(7, 26, IVORY if f % 8 < 4 else amber_hi)
        ray_col = amber_hi if f % 4 < 2 else amber_lo
        s.px(7, 24, ray_col)
        s.px(7, 28, ray_col)
        s.px(5, 26, ray_col)
        s.px(9, 26, ray_col)
        # 5 segmented solar charge cells sweeping smoothly left-to-right from Amber to Ember
        wave = (f * 5) // 16
        for idx, cell_x in enumerate((11, 14, 17, 20, 23)):
            d = min((idx - wave) % 5, (wave - idx) % 5)
            if idx < 3:
                col = IVORY if d == 0 else amber_hi if d == 1 else amber
            else:
                col = ember_hi if d == 0 else ember if d == 1 else ember_lo
            s.rect(cell_x, 25, cell_x + 2, 28, col)
        return s

    side = Sprite(fill=BASE)
    side.ring(0, 22, 32, 32, SEAM)
    side.bevel(1, 23, 31, 31, HIGHLIGHT, SHADE)
    side.rect(1, 20, 31, 22, STEEL_SHADE)
    side.row(20, 1, 31, TRIM)
    side.row(21, 1, 31, SEAM)

    deck_idle = Sprite(fill=SHADE)
    deck_idle.ring(1, 1, 31, 31, SEAM)
    deck_idle.bevel(2, 2, 30, 30, STEEL_SHADE, SEAM)
    for cy in (4, 17):
        for cx in (4, 17):
            deck_idle.rect(cx, cy, cx + 11, cy + 11, WELL)
            deck_idle.bevel(cx, cy, cx + 11, cy + 11, PORT_DARK, SEAM)
            for gx in (cx + 3, cx + 7):
                deck_idle.col(gx, cy + 1, cy + 10, amber_dim)
            for gy in (cy + 3, cy + 7):
                deck_idle.row(gy, cx + 1, cx + 10, amber_dim)
    deck_idle.rect(15, 3, 17, 29, amber_lo)
    deck_idle.rect(3, 15, 29, 17, amber_lo)
    deck_idle.rect(13, 13, 19, 19, SEAM)
    deck_idle.rect(14, 14, 18, 18, ember_dim)
    deck_idle.rect(13, 2, 19, 3, COPPER)

    def deck_active_frame(f):
        s = Sprite(fill=SHADE)
        s.ring(1, 1, 31, 31, SEAM)
        s.bevel(2, 2, 30, 30, STEEL, SEAM)
        sweep = (f * 4) % 64
        for cy in (4, 17):
            for cx in (4, 17):
                s.rect(cx, cy, cx + 11, cy + 11, WELL)
                s.bevel(cx, cy, cx + 11, cy + 11, PORT_DARK, SEAM)
                for y in range(cy + 1, cy + 10):
                    for x in range(cx + 1, cx + 10):
                        if x in (cx + 3, cx + 7) or y in (cy + 3, cy + 7):
                            diag = (x + y - sweep) % 32
                            col = amber_hi if diag in (0, 1) else amber if diag in (2, 3, 30, 31) else amber_lo
                            s.px(x, y, col)
        s.rect(15, 3, 17, 29, amber)
        s.rect(3, 15, 29, 17, amber)
        pulse = 4 + ((f * 24) // 16)
        s.rect(15, pulse, 17, min(28, pulse + 2), amber_hi)
        s.rect(pulse, 15, min(28, pulse + 2), 17, amber_hi)
        s.rect(13, 13, 19, 19, SEAM)
        s.rect(14, 14, 18, 18, ember)
        s.rect(15, 15, 17, 17, ember_hi if f % 8 < 4 else ember_lo)
        s.rect(13, 2, 19, 3, COPPER)
        return s

    return (
        {
            'photovoltaic_generator_front': front,
            'photovoltaic_generator_side': side,
            'photovoltaic_generator_deck_idle': deck_idle,
            'photovoltaic_generator_deck_active': strip(deck_active_frame(f) for f in range(16)),
            'photovoltaic_generator_strip_idle': strip_idle,
            'photovoltaic_generator_strip_active': strip(strip_active_frame(f) for f in range(16)),
        },
        {
            'photovoltaic_generator_deck_active': {'animation': {'frametime': 3, 'interpolate': True}},
            'photovoltaic_generator_strip_active': {'animation': {'frametime': 3, 'interpolate': True}},
        },
    )


def solar_models(family):
    body = [
        Box('chassis', (0, 0, 1), (16, 5, 16)),
        Box('front_bottom', (0, 0, 0), (16, 1.5, 1)),
        Box('front_top', (0, 4, 0), (16, 5, 1)),
        Box('front_left', (14, 1.5, 0), (16, 4, 1)),
        Box('front_right', (0, 1.5, 0), (2, 4, 1)),
        Box('deck_frame', (0.5, 5, 0.5), (15.5, 5.5, 15.5), step=True),
    ]
    parts = [
        Box('solar_deck', (0.5, 5.5, 0.5), (15.5, 6, 15.5), step=True, flat=True),
        Box('front_strip', (2, 1.5, 0.5), (14, 4, 1), step=True, flat=True),
    ]

    def skin(box, face):
        return 'front' if face == 'north' and box.name.startswith('front_') else 'side'

    drawn = family.model('photovoltaic_generator', 'network',
                         {'front': 'photovoltaic_generator_front', 'side': 'photovoltaic_generator_side'},
                         body, skin, context=body + parts, particle='photovoltaic_generator_front',
                         omit=('down',))
    part_names = []
    for state, emissive in (('idle', False), ('active', True)):
        lit = [Box(b.name, b.lo, b.hi, emissive=emissive, step=b.step, flat=True) for b in parts]
        pname = f'photovoltaic_generator_{state}_parts'
        shown = family.model(pname, 'part',
                             {'deck': f'photovoltaic_generator_deck_{state}',
                              'strip': f'photovoltaic_generator_strip_{state}',
                              'edge': 'photovoltaic_generator_side'},
                             lit,
                             lambda box, face: 'strip' if box.name == 'front_strip' else ('deck' if face == 'up' else 'edge'),
                             context=body + lit)
        family.compose(f'photovoltaic_generator {state}', drawn + shown)
        part_names.append(pname)

    entry = _standard_port_entry(('bottom',), casing='plain')
    family.blockstates['photovoltaic_generator'] = _blockstate_with_ports(
        'photovoltaic_generator', part_names[0], part_names[1], entry)
    family.items['photovoltaic_generator'] = _item_with_ports(
        'photovoltaic_generator', part_names[1], entry)


# -------------------------------------------------------------------------------------------------
# 3. Atmospheric Wind Turbine (Full 16x16 base + 2-block mast/nacelle + miniature full item)
# -------------------------------------------------------------------------------------------------

def wind_sprites():
    mint = RGB['mint']
    mint_hi = lighten(mint, .40)
    mint_lo = scale(mint, .58)
    mint_dim = scale(mint, .32)
    ember = RGB['ember']
    ember_hi = lighten(ember, .42)
    ember_lo = scale(ember, .55)
    ember_dim = scale(ember, .32)

    # Full 16x16 aerodynamic brushed-steel turbine telemetry base front (distinct from Thermal & Resonance!)
    front = Sprite(fill=BASE)
    front.ring(0, 0, 32, 32, SEAM)
    front.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    # Upper aerodynamic mast-anchor collar (v=1..7) with air-intake vents & Mint chevron badge
    front.rect(1, 1, 31, 7, STEEL_SHADE)
    front.bevel(1, 1, 31, 7, TRIM, STEEL_DEEP)
    for vx in (3, 5, 25, 27):
        front.rect(vx, 2, vx + 1, 6, WELL)
    front.rect(10, 2, 22, 6, SHADE)
    front.rect(12, 3, 20, 5, mint)
    front.row(3, 13, 19, mint_hi)
    # Brushed-steel aviation instrument bezel framing the anemometer & airflow screen (u=4..28, v=8..24)
    front.rect(4, 8, 28, 24, STEEL_SHADE)
    front.bevel(4, 8, 28, 24, TRIM, STEEL_DEEP)
    front.rect(5, 8, 27, 24, WELL)
    for bx, by in ((2, 11), (28, 11), (2, 19), (28, 19)):
        bolt(front, bx, by)
    # Clean aerodynamic plinth (v=25..31) with Copper badge + Mint wind-lock strip (no copy-pasted twin red dots!)
    front.rect(1, 25, 31, 31, SHADE)
    front.row(25, 1, 31, HIGHLIGHT)
    front.rect(10, 27, 22, 30, BADGE)
    front.row(27, 10, 22, BADGE_LIGHT)
    front.rect(3, 27, 8, 30, STEEL_SHADE)
    front.bevel(3, 27, 8, 30, TRIM, STEEL_DEEP)
    front.rect(24, 27, 29, 30, STEEL_SHADE)
    front.bevel(24, 27, 29, 30, TRIM, STEEL_DEEP)

    # Reinforced turbine tower base top deck (mast collar seat + 4 bolts + Copper north tab)
    top = Sprite(fill=BASE)
    top.ring(0, 0, 32, 32, SEAM)
    top.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    top.rect(7, 7, 25, 25, PORT_METAL)
    top.bevel(7, 7, 25, 25, PORT_LIGHT, PORT_DARK)
    top.rect(10, 10, 22, 22, STEEL_SHADE)
    top.bevel(10, 10, 22, 22, TRIM, STEEL_DEEP)
    top.rect(14, 14, 18, 18, mint)
    top.rect(13, 1, 19, 3, COPPER)
    top.row(1, 13, 19, COPPER_LIGHT)
    for bx, by in ((4, 4), (26, 4), (4, 26), (26, 26)):
        bolt(top, bx, by)

    # Middle mast segment & base collar (32x32, collar v=28..32, steel shaft u=11..21)
    mast = Sprite(fill=STEEL)
    mast.rect(0, 0, 32, 32, STEEL)
    mast.rect(11, 0, 21, 32, STEEL)
    mast.col(11, 0, 32, TRIM)
    mast.col(20, 0, 32, STEEL_DEEP)
    for y in (0, 14, 26):
        mast.rect(8, y, 24, y + 2, STEEL_SHADE)
        mast.row(y, 8, 24, SEAM)
    mast.rect(8, 28, 24, 32, PORT_METAL)
    mast.bevel(8, 28, 24, 32, PORT_LIGHT, PORT_DARK)
    mast.rect(15, 2, 17, 28, mint)
    mast.col(15, 2, 28, mint_hi)

    # Nacelle housing (y=7.5..14.5 -> v=3..17; fin y=14.5..16 -> v=0..3)
    nacelle = Sprite(fill=BASE)
    nacelle.ring(0, 0, 32, 32, SEAM)
    nacelle.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    nacelle.rect(12, 0, 26, 4, STEEL_SHADE)
    nacelle.row(0, 12, 26, mint)
    nacelle.rect(4, 3, 28, 17, BASE)
    nacelle.bevel(4, 3, 28, 17, HIGHLIGHT, SHADE)
    nacelle.rect(6, 5, 26, 7, mint)
    for x in (8, 12, 16, 20):
        nacelle.rect(x, 9, x + 2, 14, WELL)
        nacelle.rect(x, 10, x + 2, 13, ember)
    nacelle.rect(11, 16, 21, 32, STEEL)
    nacelle.col(11, 16, 32, TRIM)
    nacelle.col(20, 16, 32, STEEL_DEEP)
    nacelle.rect(15, 16, 17, 32, mint)

    # Miniature rotor blade sprite (32x32: crisp brushed steel blade with Mint tip stripe)
    blade = Sprite(fill=STEEL)
    blade.ring(0, 0, 32, 32, STEEL_DEEP)
    blade.bevel(1, 1, 31, 31, TRIM, STEEL_SHADE)
    blade.rect(0, 0, 32, 8, mint)
    blade.row(0, 0, 32, mint_hi)
    blade.rect(0, 24, 32, 32, mint)
    blade.row(31, 0, 32, mint_hi)

    # Base pedestal aerodynamic telemetry screen (u=5..27, v=8..24 -> 22x16 texels):
    # LEFT: live spinning 3-blade rotor / anemometer wheel; RIGHT: flowing Mint wind-gust streams + Ember RPM output bars!
    def draw_rotor(s, angle_rad, blade_col, tip_col, hub_col):
        cx, cy = 10.5, 16.0
        for b in range(3):
            a = angle_rad + b * (2.0 * math.pi / 3.0)
            ca, sa = math.cos(a), math.sin(a)
            for r in (1.4, 2.3, 3.2, 4.1):
                px = int(round(cx + ca * r))
                py = int(round(cy + sa * r))
                if 6 <= px <= 14 and 10 <= py <= 22:
                    s.px(px, py, tip_col if r >= 3.5 else blade_col)
        s.rect(10, 15, 12, 17, hub_col)

    screen_idle = Sprite(fill=WELL)
    screen_idle.ring(5, 8, 27, 24, SEAM)
    screen_idle.col(15, 9, 23, SEAM)
    draw_rotor(screen_idle, 0.0, mint_dim, mint_lo, ember_dim)
    for gy in (11, 14, 17):
        for gx in range(17, 26, 2):
            screen_idle.px(gx, gy, mint_dim)
    for bx in (17, 20, 23):
        screen_idle.rect(bx, 20, bx + 2, 22, ember_dim)

    def screen_active_frame(f):
        s = Sprite(fill=WELL)
        s.ring(5, 8, 27, 24, SEAM)
        s.col(15, 9, 23, STEEL_DEEP)
        # Left zone: smoothly spinning 3-blade turbine rotor icon around glowing Ember dynamo hub
        angle = f * (2.0 * math.pi / 16.0)
        draw_rotor(s, angle, mint, mint_hi, ember_hi if f % 4 < 2 else ember)
        # Right zone: 3 undulating horizontal Mint wind-gust streamlines flowing left-to-right
        for idx, base_y in enumerate((11, 14, 17)):
            for x in range(17, 26):
                phase = (x - 17 - f - idx * 3) % 9
                dy = -1 if phase in (1, 2) else (1 if phase in (5, 6) else 0)
                y = max(10, min(18, base_y + dy))
                col = mint_hi if phase in (0, 1) else mint if phase in (2, 3, 8) else mint_lo
                s.px(x, y, col)
        # Bottom-right segmented Ember RPM / FE dynamo gauge (3 climbing bars)
        lit_bar = (f // 4) % 3
        for idx, bx in enumerate((17, 20, 23)):
            col = ember_hi if idx == lit_bar else ember if idx < lit_bar else ember_lo
            s.rect(bx, 20, bx + 2, 22, col)
        return s

    nacelle_idle = Sprite(fill=WELL)
    nacelle_idle.rect(0, 0, 32, 32, mint_dim)
    nacelle_idle.rect(8, 8, 24, 24, ember_dim)

    def nacelle_active_frame(f):
        s = Sprite(fill=mint)
        s.rect(0, 0, 32, 32, mint_hi if f % 8 < 4 else mint)
        s.rect(8, 8, 24, 24, ember_hi if f % 8 < 4 else ember)
        return s

    return (
        {
            'wind_generator_front': front,
            'wind_generator_top': top,
            'wind_generator_mast': mast,
            'wind_generator_nacelle': nacelle,
            'wind_generator_blade': blade,
            'wind_generator_screen_idle': screen_idle,
            'wind_generator_screen_active': strip(screen_active_frame(f) for f in range(16)),
            'wind_generator_beacon_idle': nacelle_idle,
            'wind_generator_beacon_active': strip(nacelle_active_frame(f) for f in range(16)),
        },
        {
            'wind_generator_screen_active': {'animation': {'frametime': 3, 'interpolate': True}},
            'wind_generator_beacon_active': {'animation': {'frametime': 3, 'interpolate': True}},
        },
    )


def wind_models(family, item_models):
    # Full 16x16x16 machined turbine base: standard 12x12 port_plain_* plates on left/right/back/bottom!
    body = [
        Box('pedestal', (0, 0, 1.5), (16, 16, 16)),
        Box('front_bottom', (0, 0, 0), (16, 4, 1.5)),
        Box('front_top', (0, 12, 0), (16, 16, 1.5)),
        Box('front_left', (13.5, 4, 0), (16, 12, 1.5)),
        Box('front_right', (0, 4, 0), (2.5, 12, 1.5)),
    ]
    parts = [Box('screen', (2.5, 4, 1), (13.5, 12, 1.5), step=True, flat=True)]

    def skin(box, face):
        return 'top' if face == 'up' else 'front'

    drawn = family.model('wind_generator', 'network',
                         {'front': 'wind_generator_front', 'top': 'wind_generator_top'},
                         body, skin, context=body + parts, particle='wind_generator_front',
                         omit=('east', 'west', 'south', 'down'))
    part_names = []
    for state, emissive in (('idle', False), ('active', True)):
        lit = [Box(b.name, b.lo, b.hi, emissive=emissive, step=b.step, flat=True) for b in parts]
        pname = f'wind_generator_{state}_parts'
        shown = family.model(pname, 'part', {'screen': f'wind_generator_screen_{state}'},
                             lit, lambda box, face: 'screen', context=body + lit)
        family.compose(f'wind_generator {state}', drawn + shown)
        part_names.append(pname)

    entry = _standard_port_entry(('left', 'right', 'back', 'bottom'), casing='plain')
    family.blockstates['wind_generator'] = _blockstate_with_ports(
        'wind_generator', part_names[0], part_names[1], entry)

    # Full 3-block + 3-blade miniature item model for crisp Inventory & EMI/JEI readability!
    all_faces = lambda t: {f: t for f in ('north', 'south', 'east', 'west', 'up', 'down')}
    base_faces = {'north': 'front', 'south': 'port', 'east': 'port', 'west': 'port', 'up': 'top', 'down': 'port'}
    item_models['wind_generator'] = {
        'parent': 'minecraft:block/block',
        'display': MINI_ITEM_DISPLAY_WIND,
        'textures': {
            'particle': 'rematter:block/wind_generator_front',
            'front': 'rematter:block/wind_generator_front',
            'top': 'rematter:block/wind_generator_top',
            'mast': 'rematter:block/wind_generator_mast',
            'nacelle': 'rematter:block/wind_generator_nacelle',
            'blade': 'rematter:block/wind_generator_blade',
            'screen': 'rematter:block/wind_generator_screen_active',
            'port': 'rematter:block/machine_port_automatic',
        },
        'elements': [
            _mini_box_element('mini_base', (4, 0, 4.5), (12, 4.5, 12.5), base_faces),
            _mini_box_element('mini_screen', (5, 0.5, 4), (11, 4, 4.5), {'north': 'screen'},
                              face_uvs={'north': (3.5, 6, 9.5, 9.5)}, emissive=True),
            _mini_box_element('mini_mast', (7, 4.5, 7.5), (9, 9.5, 9.5),
                              {'north': 'mast', 'south': 'mast', 'east': 'mast', 'west': 'mast'}),
            _mini_box_element('mini_nacelle', (6, 9.5, 5.5), (10, 12, 11.5), all_faces('nacelle')),
            _mini_box_element('mini_hub', (7, 10, 4), (9, 11.5, 5.5),
                              {'north': 'blade', 'east': 'mast', 'west': 'mast', 'up': 'mast', 'down': 'mast'},
                              face_uvs={'north': (7, 0.5, 9, 2)}),
            _mini_box_element('mini_blade_top', (7.5, 11.5, 4), (8.5, 16, 5), all_faces('blade'),
                              face_uvs={
                                  'north': (7.5, 2, 8.5, 6.5), 'south': (7.5, 2, 8.5, 6.5),
                                  'east': (7.5, 2, 8.5, 6.5), 'west': (7.5, 2, 8.5, 6.5),
                                  'up': (7.5, 0.5, 8.5, 1.5), 'down': (7.5, 6, 8.5, 7),
                              }),
            _mini_box_element('mini_blade_left', (7.5, 6, 4), (8.5, 10, 5), all_faces('blade'),
                              face_uvs={
                                  'north': (7.5, 10, 8.5, 14), 'south': (7.5, 10, 8.5, 14),
                                  'east': (7.5, 10, 8.5, 14), 'west': (7.5, 10, 8.5, 14),
                                  'up': (7.5, 9, 8.5, 10), 'down': (7.5, 14.5, 8.5, 15.5),
                              },
                              rotation={'origin': [8, 10.75, 4.5], 'axis': 'z', 'angle': 45}),
            _mini_box_element('mini_blade_right', (7.5, 6, 4), (8.5, 10, 5), all_faces('blade'),
                              face_uvs={
                                  'north': (7.5, 10, 8.5, 14), 'south': (7.5, 10, 8.5, 14),
                                  'east': (7.5, 10, 8.5, 14), 'west': (7.5, 10, 8.5, 14),
                                  'up': (7.5, 9, 8.5, 10), 'down': (7.5, 14.5, 8.5, 15.5),
                              },
                              rotation={'origin': [8, 10.75, 4.5], 'axis': 'z', 'angle': -45}),
        ],
    }
    family.items['wind_generator'] = {'model': {'type': 'minecraft:model', 'model': 'rematter:item/wind_generator'}}

    # Structural Part Block models: wind_mid (y+1) and wind_top (y+2)
    mid_boxes = [
        Box('collar', (4, 0, 4), (12, 2, 12)),
        Box('mast_mid', (5.5, 2, 5.5), (10.5, 16, 10.5)),
    ]
    family.model('wind_generator_mid', 'network', {'mast': 'wind_generator_mast', 'top': 'wind_generator_top'}, mid_boxes,
                 lambda box, face: 'top' if box.name == 'collar' and face in ('up', 'down') else 'mast',
                 context=mid_boxes, particle='wind_generator_mast')

    top_body = [
        Box('mast_upper', (5.5, 0, 5.5), (10.5, 7.5, 10.5)),
        Box('nacelle', (4, 7.5, 2), (12, 14.5, 14)),
        Box('tail_fin', (7, 14.5, 6), (9, 16, 13)),
    ]
    top_beacons = [
        Box('vent_east', (12, 9.5, 5), (12.5, 12.5, 11), step=True, flat=True),
        Box('vent_west', (3.5, 9.5, 5), (4, 12.5, 11), step=True, flat=True),
    ]
    top_drawn = family.model('wind_generator_top', 'network',
                             {'nacelle': 'wind_generator_nacelle', 'mast': 'wind_generator_mast'},
                             top_body, lambda box, face: 'mast' if box.name == 'mast_upper' else 'nacelle',
                             context=top_body + top_beacons, particle='wind_generator_nacelle')
    top_parts = []
    for state, emissive in (('idle', False), ('active', True)):
        lit = [Box(b.name, b.lo, b.hi, emissive=emissive, step=b.step, flat=True) for b in top_beacons]
        pname = f'wind_generator_top_{state}_parts'
        shown = family.model(pname, 'part', {'beacon': f'wind_generator_beacon_{state}'},
                             lit, lambda box, face: 'beacon', context=top_body + lit)
        family.compose(f'wind_generator_top {state}', top_drawn + shown)
        top_parts.append(pname)

    part_mp = []
    for facing, rot in (('north', {}), ('east', {'y': 90}), ('south', {'y': 180}), ('west', {'y': 270})):
        part_mp.append({'when': {'part': 'wind_mid', 'facing': facing}, 'apply': {'model': 'rematter:block/wind_generator_mid', **rot}})
        part_mp.append({'when': {'part': 'wind_top', 'facing': facing}, 'apply': {'model': 'rematter:block/wind_generator_top', **rot}})
        part_mp.append({'when': {'part': 'wind_top', 'facing': facing, 'active': 'false'}, 'apply': {'model': f'rematter:block/{top_parts[0]}', **rot}})
        part_mp.append({'when': {'part': 'wind_top', 'facing': facing, 'active': 'true'}, 'apply': {'model': f'rematter:block/{top_parts[1]}', **rot}})
    family.blockstates['wind_generator_part'] = {'multipart': part_mp}


# -------------------------------------------------------------------------------------------------
# 4. Resonance Harvester (Full 16x16 reactor base + open harmonic pylon cage + miniature item)
# -------------------------------------------------------------------------------------------------

def resonance_sprites():
    violet = RGB['violet']
    violet_hi = lighten(violet, .42)
    violet_lo = scale(violet, .58)
    violet_dim = scale(violet, .34)
    ember = RGB['ember']
    ember_hi = lighten(ember, .42)
    ember_lo = scale(ember, .55)
    ember_dim = scale(ember, .32)

    # Full 16x16 dark reactor-grade harmonic scanner console front (distinct from Wind & Thermal!)
    front = Sprite(fill=BASE)
    front.ring(0, 0, 32, 32, SEAM)
    front.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    # Upper stepped harmonic prism crown (v=1..7) with glowing Violet corner prisms & steel tuning forks
    front.rect(1, 1, 31, 7, SHADE)
    front.bevel(1, 1, 31, 7, PORT_LIGHT, SEAM)
    for cx in (2, 26):
        front.rect(cx, 2, cx + 4, 6, WELL)
        front.rect(cx + 1, 3, cx + 3, 5, violet)
    for tx in (10, 13, 18, 21):
        front.rect(tx, 2, tx + 1, 6, STEEL)
    front.rect(15, 2, 17, 6, violet_hi)
    # Heavy dark gunmetal harmonic radar frame (u=4..28, v=8..24) with mid-side Ember induction notches
    front.rect(4, 8, 28, 24, PORT_METAL)
    front.bevel(4, 8, 28, 24, PORT_LIGHT, PORT_DARK)
    front.rect(5, 8, 27, 24, WELL)
    for sx in (2, 28):
        front.rect(sx, 14, sx + 2, 18, WELL)
        front.rect(sx, 15, sx + 2, 17, ember)
    # Heavy dark reactor grounding plinth (v=25..31) with Copper badge + dark steel anchor feet
    front.rect(1, 25, 31, 31, SHADE)
    front.row(25, 1, 31, HIGHLIGHT)
    front.rect(10, 27, 22, 30, BADGE)
    front.row(27, 10, 22, BADGE_LIGHT)
    front.rect(2, 27, 8, 30, PORT_DARK)
    front.bevel(2, 27, 8, 30, PORT_METAL, SEAM)
    front.rect(24, 27, 30, 30, PORT_DARK)
    front.bevel(24, 27, 30, 30, PORT_METAL, SEAM)

    # Pedestal emitter deck & collector crown top/underside
    top = Sprite(fill=BASE)
    top.ring(0, 0, 32, 32, SEAM)
    top.bevel(1, 1, 31, 31, HIGHLIGHT, SHADE)
    top.rect(5, 5, 27, 27, PORT_METAL)
    top.bevel(5, 5, 27, 27, PORT_LIGHT, PORT_DARK)
    top.rect(9, 9, 23, 23, WELL)
    top.ring(9, 9, 23, 23, ember)
    top.rect(12, 12, 20, 20, violet)
    top.rect(14, 14, 18, 18, violet_hi)
    top.rect(13, 1, 19, 3, COPPER)
    top.row(1, 13, 19, COPPER_LIGHT)

    # Slim machined corner pillars (u=2..5 & 27..30, v=5..32) & sleek 2.5 px collector crown (v=0..5)
    cage = Sprite(fill=BASE)
    cage.ring(0, 0, 32, 32, SEAM)
    cage.rect(2, 0, 30, 5, BASE)
    cage.bevel(2, 0, 30, 5, HIGHLIGHT, SHADE)
    cage.row(2, 4, 28, violet)
    cage.row(3, 6, 26, ember)
    for u0, u1 in ((2, 5), (27, 30)):
        cage.rect(u0, 5, u1, 32, STEEL_SHADE)
        cage.col(u0, 5, 32, TRIM)
        cage.col(u1 - 1, 5, 32, STEEL_DEEP)
        cage.col(u0 + 1, 5, 32, violet)

    # Translucent borosilicate harmonic containment glass pane (32x32, enclosing u=5..27, v=5..32)
    glass_tint = (*STEEL, 58)
    rim_hi = (*TRIM, 138)
    rim_lo = (*STEEL_SHADE, 92)
    glint_hi = (*TRIM, 184)
    glint_lo = (*TRIM, 110)
    seal_col = (*violet, 118)
    seal_hi = (*violet_hi, 145)

    glass = Sprite(fill=glass_tint)
    # Violet harmonic field seal along top & bottom glass collars
    glass.row(5, 5, 27, seal_hi)
    glass.row(6, 5, 27, seal_col)
    glass.row(31, 5, 27, seal_col)
    # Crisp borosilicate vertical inner rim reflections
    glass.col(5, 7, 31, rim_hi)
    glass.col(26, 7, 31, rim_lo)
    # Bold diagonal specular reflection streaks
    for d in range(8):
        glass.rect(8 + d, 16 - d, 10 + d, 17 - d, glint_hi)
        glass.px(9 + d, 17 - d, glint_lo)
    for d in range(5):
        glass.rect(17 + d, 27 - d, 19 + d, 28 - d, glint_hi)
        glass.px(18 + d, 28 - d, glint_lo)
    # Fine harmonic reticle ticks along left & right glass edges
    for vy in (12, 18, 24):
        glass.rect(6, vy, 8, vy + 1, rim_hi)
        glass.rect(24, vy, 26, vy + 1, rim_hi)

    # Front harmonic crystal-resonance radar & inward frequency scanner (u=5..27, v=8..24 -> 22x16 texels)
    screen_idle = Sprite(fill=WELL)
    screen_idle.ring(5, 8, 27, 24, SEAM)
    for y in range(10, 23):
        for x in range(7, 25):
            md = abs(x - 15.5) + abs(y - 16.0)
            if md <= 2.2:
                screen_idle.px(x, y, violet_lo if md <= 1.2 else violet_dim)
            elif 4.6 <= md <= 5.6:
                screen_idle.px(x, y, violet_dim)
    for px, py in ((7, 10), (24, 10), (7, 21), (24, 21)):
        screen_idle.px(px, py, ember_dim)

    def screen_active_frame(f):
        s = Sprite(fill=WELL)
        s.ring(5, 8, 27, 24, SEAM)
        # Expanding concentric diamond harmonic field ring radiating from the central glowing Violet crystal!
        ring_r = 2.0 + (f * 7.5 / 16.0)
        for y in range(9, 23):
            for x in range(6, 26):
                md = abs(x - 15.5) + abs(y - 16.0)
                if md <= 1.2:
                    s.px(x, y, IVORY if f % 8 < 4 else violet_hi)
                elif md <= 2.4:
                    s.px(x, y, violet_hi if f % 4 < 2 else violet)
                else:
                    delta = abs(md - ring_r)
                    if delta < 0.75:
                        s.px(x, y, violet_hi)
                    elif delta < 1.55:
                        s.px(x, y, violet)
                    elif delta < 2.25:
                        s.px(x, y, violet_lo)
        # Dual inward-sweeping Ember induction energy pulses along top (v=9) & bottom (v=22) harvesting toward center!
        inward = (f * 9) // 16
        for step in range(9):
            dist = min((step - inward) % 9, (inward - step) % 9)
            col = ember_hi if dist == 0 else ember if dist == 1 else ember_lo
            s.px(7 + step, 9, col)
            s.px(24 - step, 9, col)
            s.px(7 + step, 22, col)
            s.px(24 - step, 22, col)
        # Four twinkling corner range-lock pips representing nearby Primal Ores in 4-block radius
        pip_col = ember_hi if f % 6 < 3 else ember
        for px, py in ((7, 11), (24, 11), (7, 20), (24, 20)):
            s.px(px, py, pip_col)
        return s

    crown_idle = Sprite(fill=WELL)
    crown_idle.rect(0, 0, 32, 32, violet_dim)
    crown_idle.ring(6, 6, 26, 26, ember_dim)

    def crown_active_frame(f):
        s = Sprite(fill=violet)
        s.rect(0, 0, 32, 32, violet_hi if f % 8 < 4 else violet)
        s.ring(6, 6, 26, 26, ember_hi if f % 8 < 4 else ember)
        return s

    return (
        {
            'resonance_generator_front': front,
            'resonance_generator_top': top,
            'resonance_generator_cage': cage,
            'resonance_generator_glass': glass,
            'resonance_generator_screen_idle': screen_idle,
            'resonance_generator_screen_active': strip(screen_active_frame(f) for f in range(16)),
            'resonance_generator_crown_idle': crown_idle,
            'resonance_generator_crown_active': strip(crown_active_frame(f) for f in range(16)),
        },
        {
            'resonance_generator_screen_active': {'animation': {'frametime': 3, 'interpolate': True}},
            'resonance_generator_crown_active': {'animation': {'frametime': 3, 'interpolate': True}},
        },
    )


def resonance_models(family, item_models):
    # Full 16x16x16 reactor-grade base: standard 12x12 port_reactor_* plates on left/right/back/bottom!
    body = [
        Box('pedestal', (0, 0, 1.5), (16, 16, 16)),
        Box('front_bottom', (0, 0, 0), (16, 4, 1.5)),
        Box('front_top', (0, 12, 0), (16, 16, 1.5)),
        Box('front_left', (13.5, 4, 0), (16, 12, 1.5)),
        Box('front_right', (0, 4, 0), (2.5, 12, 1.5)),
    ]
    parts = [Box('screen', (2.5, 4, 1), (13.5, 12, 1.5), step=True, flat=True)]

    def skin(box, face):
        return 'top' if face == 'up' else 'front'

    drawn = family.model('resonance_generator', 'network',
                         {'front': 'resonance_generator_front', 'top': 'resonance_generator_top'},
                         body, skin, context=body + parts, particle='resonance_generator_front',
                         omit=('east', 'west', 'south', 'down'))
    part_names = []
    for state, emissive in (('idle', False), ('active', True)):
        lit = [Box(b.name, b.lo, b.hi, emissive=emissive, step=b.step, flat=True) for b in parts]
        pname = f'resonance_generator_{state}_parts'
        shown = family.model(pname, 'part', {'screen': f'resonance_generator_screen_{state}'},
                             lit, lambda box, face: 'screen', context=body + lit)
        family.compose(f'resonance_generator {state}', drawn + shown)
        part_names.append(pname)

    entry = _standard_port_entry(('left', 'right', 'back', 'bottom'), casing='reactor')
    family.blockstates['resonance_generator'] = _blockstate_with_ports(
        'resonance_generator', part_names[0], part_names[1], entry)

    # Full 2-block glass-enclosed harmonic containment pylon + glowing floating core miniature item model!
    all_faces = lambda t: {f: t for f in ('north', 'south', 'east', 'west', 'up', 'down')}
    pillar_faces = {'north': 'cage', 'south': 'cage', 'east': 'cage', 'west': 'cage'}
    base_faces = {'north': 'front', 'south': 'port', 'east': 'port', 'west': 'port', 'up': 'top', 'down': 'port'}
    item_models['resonance_generator'] = {
        'parent': 'minecraft:block/block',
        'display': MINI_ITEM_DISPLAY_RESONANCE,
        'textures': {
            'particle': 'rematter:block/resonance_generator_front',
            'front': 'rematter:block/resonance_generator_front',
            'top': 'rematter:block/resonance_generator_top',
            'cage': 'rematter:block/resonance_generator_cage',
            'glass': 'rematter:block/resonance_generator_glass',
            'screen': 'rematter:block/resonance_generator_screen_active',
            'core': 'rematter:block/resonance_generator_crown_active',
            'port': 'rematter:block/machine_port_automatic',
        },
        'elements': [
            _mini_box_element('mini_base', (2.5, 0, 2.5), (13.5, 6.5, 13.5), base_faces),
            _mini_box_element('mini_screen', (4, 1.5, 2), (12, 5.5, 2.5), {'north': 'screen'},
                              face_uvs={'north': (4, 6, 12, 10)}, emissive=True),
            _mini_box_element('mini_strut_nw', (2.5, 6.5, 2.5), (3.5, 14, 3.5), pillar_faces,
                              face_uvs={f: (1, 2.5, 2, 10) for f in pillar_faces}),
            _mini_box_element('mini_strut_ne', (12.5, 6.5, 2.5), (13.5, 14, 3.5), pillar_faces,
                              face_uvs={f: (14, 2.5, 15, 10) for f in pillar_faces}),
            _mini_box_element('mini_strut_sw', (2.5, 6.5, 12.5), (3.5, 14, 13.5), pillar_faces,
                              face_uvs={f: (1, 2.5, 2, 10) for f in pillar_faces}),
            _mini_box_element('mini_strut_se', (12.5, 6.5, 12.5), (13.5, 14, 13.5), pillar_faces,
                              face_uvs={f: (14, 2.5, 15, 10) for f in pillar_faces}),
            _mini_box_element('mini_glass_n', (3.5, 6.5, 2.5), (12.5, 14, 3), {'north': 'glass'},
                              face_uvs={'north': (3.5, 4.5, 12.5, 12)}),
            _mini_box_element('mini_glass_s', (3.5, 6.5, 13), (12.5, 14, 13.5), {'south': 'glass'},
                              face_uvs={'south': (3.5, 4.5, 12.5, 12)}),
            _mini_box_element('mini_glass_w', (2.5, 6.5, 3.5), (3, 14, 12.5), {'west': 'glass'},
                              face_uvs={'west': (3.5, 4.5, 12.5, 12)}),
            _mini_box_element('mini_glass_e', (13, 6.5, 3.5), (13.5, 14, 12.5), {'east': 'glass'},
                              face_uvs={'east': (3.5, 4.5, 12.5, 12)}),
            _mini_box_element('mini_crown', (2.5, 14, 2.5), (13.5, 16, 13.5),
                              {'north': 'cage', 'south': 'cage', 'east': 'cage', 'west': 'cage', 'up': 'top', 'down': 'top'}),
            _mini_box_element('mini_core', (6.5, 9, 6.5), (9.5, 12, 9.5), all_faces('core'),
                              emissive=True, rotation={'origin': [8, 10.5, 8], 'axis': 'y', 'angle': 45}),
        ],
    }
    family.items['resonance_generator'] = {'model': {'type': 'minecraft:model', 'model': 'rematter:item/resonance_generator'}}

    # Upper glass-enclosed harmonic containment chamber (resonance_generator_part, part=resonance_top)
    # Slim 1.5x1.5 corner struts + 4 single-walled translucent borosilicate glass panes clear of the spinning gimbal (2.4..13.6)!
    top_body = [
        Box('collar', (4, 0, 4), (12, 1, 12)),
        Box('strut_nw', (1, 0, 1), (2.5, 13.5, 2.5)),
        Box('strut_ne', (13.5, 0, 1), (15, 13.5, 2.5)),
        Box('strut_sw', (1, 0, 13.5), (2.5, 13.5, 15)),
        Box('strut_se', (13.5, 0, 13.5), (15, 13.5, 15)),
        Box('crown', (1, 13.5, 1), (15, 16, 15)),
    ]
    glass_specs = (
        ('glass_north', (2.5, 0, 1.5), (13.5, 13.5, 2), 'north'),
        ('glass_south', (2.5, 0, 14), (13.5, 13.5, 14.5), 'south'),
        ('glass_west', (1.5, 0, 2.5), (2, 13.5, 13.5), 'west'),
        ('glass_east', (14, 0, 2.5), (14.5, 13.5, 13.5), 'east'),
    )
    glass_boxes = [Box(name, lo, hi, step=True) for name, lo, hi, _ in glass_specs]
    glass_skip = [(name, f) for name, _, _, outward in glass_specs for f in FACES if f != outward]
    top_beacons = [
        Box('emitter_pad', (4, 13, 4), (12, 13.5, 12), step=True, flat=True),
    ]
    full_top = top_body + glass_boxes
    top_drawn = family.model('resonance_generator_top', 'network',
                             {'cage': 'resonance_generator_cage', 'top': 'resonance_generator_top',
                              'glass': 'resonance_generator_glass'},
                             full_top,
                             lambda box, face: 'glass' if box.name.startswith('glass_') else (
                                 'top' if face in ('up', 'down') and box.name in ('crown', 'collar') else 'cage'),
                             context=full_top + top_beacons, skip=glass_skip, particle='resonance_generator_cage')
    top_parts = []
    for state, emissive in (('idle', False), ('active', True)):
        lit = [Box(b.name, b.lo, b.hi, emissive=emissive, step=b.step, flat=True) for b in top_beacons]
        pname = f'resonance_generator_top_{state}_parts'
        shown = family.model(pname, 'part', {'crown': f'resonance_generator_crown_{state}'},
                             lit, lambda box, face: 'crown', context=full_top + lit)
        family.compose(f'resonance_generator_top {state}', top_drawn + shown)
        top_parts.append(pname)

    part_mp = []
    for facing, rot in (('north', {}), ('east', {'y': 90}), ('south', {'y': 180}), ('west', {'y': 270})):
        part_mp.append({'when': {'facing': facing}, 'apply': {'model': 'rematter:block/resonance_generator_top', **rot}})
        part_mp.append({'when': {'facing': facing, 'active': 'false'}, 'apply': {'model': f'rematter:block/{top_parts[0]}', **rot}})
        part_mp.append({'when': {'facing': facing, 'active': 'true'}, 'apply': {'model': f'rematter:block/{top_parts[1]}', **rot}})
    family.blockstates['resonance_generator_part'] = {'multipart': part_mp}


# -------------------------------------------------------------------------------------------------
# Main generator entry point
# -------------------------------------------------------------------------------------------------

def generate(check=False):
    family = Family()
    item_models = {}

    sprites = {}
    mcmeta = {}
    for builder in (thermal_sprites, solar_sprites, wind_sprites, resonance_sprites):
        s, m = builder()
        sprites.update(s)
        mcmeta.update(m)

    thermal_models(family)
    solar_models(family)
    wind_models(family, item_models)
    resonance_models(family, item_models)

    out = GeneratedFiles(ROOT, check)
    for name, sprite in sprites.items():
        out.png(ART / f'textures/block/{name}.png', sprite.width, sprite.height, sprite.pixel)
        if name in mcmeta:
            out.json(ART / f'textures/block/{name}.png.mcmeta', mcmeta[name])
    for folder, files in (('models/block', family.models), ('models/item', item_models),
                          ('blockstates', family.blockstates), ('items', family.items)):
        for name, value in files.items():
            out.json(ART / folder / f'{name}.json', value)

    recipes = {
        'thermal_gradient_generator': (
            ['VIV', 'LFL', 'DED'],
            {'V': 'rematter:virelite_ceramic', 'I': 'rematter:ice_matrix_crystal',
             'L': 'rematter:lumivex_ingot', 'F': 'rematter:machine_frame',
             'D': 'rematter:diamond_lattice', 'E': 'rematter:ember_matrix_crystal'},
        ),
        'photovoltaic_generator': (
            ['DAD', 'RFR', 'CEC'],
            {'D': 'rematter:display_panel', 'A': 'rematter:amber_matrix_crystal',
             'R': 'rematter:rhevon_ingot', 'F': 'rematter:machine_frame',
             'C': 'rematter:control_circuit', 'E': 'rematter:ember_matrix_crystal'},
        ),
        'wind_generator': (
            ['BMB', 'LFL', 'CEO'],
            {'B': 'rematter:structural_bars', 'M': 'rematter:mint_matrix_crystal',
             'L': 'rematter:lumivex_ingot', 'F': 'rematter:machine_frame',
             'C': 'rematter:control_circuit', 'E': 'rematter:ember_matrix_crystal',
             'O': 'rematter:optical_circuit'},
        ),
        'resonance_generator': (
            ['DVD', 'KFK', 'QEQ'],
            {'D': 'rematter:diamond_lattice', 'V': 'rematter:violet_matrix_crystal',
             'K': 'rematter:ender_conductor', 'F': 'rematter:machine_frame',
             'Q': 'rematter:resonant_circuit', 'E': 'rematter:ember_matrix_crystal'},
        ),
    }
    for name, (pattern, keys) in recipes.items():
        out.json(DATA / f'recipe/{name}.json', {
            'type': 'minecraft:crafting_shaped', 'category': 'misc',
            'pattern': pattern, 'key': keys,
            'result': {'id': f'rematter:{name}', 'count': 1},
        })
        out.json(DATA / f'advancement/recipes/{name}.json', shaped_discovery(name, pattern, keys))

    print(f"{'Verified' if check else 'Generated'} {out.count} passive generator files; "
          f"{len(sprites)} sprites, {len(family.models)} block models, {len(item_models)} item models")


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true')
    generate(parser.parse_args().check)
