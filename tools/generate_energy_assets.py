#!/usr/bin/env python3
"""Generate three energy cubes in the graphite machine family.

ENERGY_CUBE_LOOK selects the recessed energy core (recommended), a closed capacitor cabinet or a cartridge rack.
Every tier's independent recipe contains its matching Matter Cable and inherits that cable's case/port band;
an ivory mark also identifies the tier. Its Ember Matrix Crystal remains visible on the core and identity plate.
Charge0..8 swaps only a small part model;
empty inventory items show charge0. Side I/O behaviour belongs to the server energy cube implementation.
"""
from pathlib import Path
import argparse
from family_geometry import AXIS, FACES, OUTWARD, Box, mapped_uv, turned_parts
from family_palette import (BADGE, BADGE_LIGHT, BASE, CABLE_TIERS, COPPER, COPPER_DARK, COPPER_LIGHT,
                            ENERGY_CABLE_TIERS, ENERGY_PORT_MODES, HIGHLIGHT, IVORY, PORT_DARK,
                            PORT_ENERGY_INPUT, PORT_ENERGY_OUTPUT, PORT_LIGHT, PORT_METAL,
                            PRIMAL_BODY, PRIMAL_COOL, PRIMAL_CORE, PRIMAL_CORE_SOFT, PRIMAL_DEEP,
                            PRIMAL_GOLD, PRIMAL_LIGHT, PRIMAL_TEAL, PRIMAL_WARM,
                            SEAM, SHADE, STEEL, STEEL_DEEP, STEEL_SHADE, TRIM, WELL, scale, lighten)
from family_sprites import PRIMAL_RING_CYCLE, Sprite, casing_plain, sealed_frame, plinth, bolt, port_plate
from generate_family_assets import Family, HORIZONTAL, ROTATION, MODEL, NATURAL
from hardware_sprites import OwnedFiles
import port_plates
from machine_palette import RGB
from recipe_discovery import shaped_discovery

ROOT = Path(__file__).resolve().parents[1]
ART = ROOT / 'src/main/resources/assets/rematter'
DATA = ROOT / 'src/main/resources/data/rematter'
ENERGY_CUBE_LOOKS = ('recessed_core', 'capacitor_cabinet', 'cartridge_rack')
ENERGY_CUBE_LOOK = 'recessed_core'
ENERGY_PORT_SIZES = {'compact': 6, 'trimmed': 7, 'balanced': 8}
ENERGY_PORT_STYLE = 'compact'
TIERS = {'energy_cube': 1, 'reinforced_energy_cube': 2, 'resonant_energy_cube': 3, 'primal_energy_cube': 4}
PREVIOUS_TIER = {
    'reinforced_energy_cube': 'energy_cube',
    'resonant_energy_cube': 'reinforced_energy_cube',
    'primal_energy_cube': 'resonant_energy_cube',
}
CRYSTAL = 'ember'
SHARED_CORE = 'rematter:energy_core'
RECIPES = {
    'energy_cube': ('minecraft:crafting_shaped', ['RKR', 'MFM', 'RKR'], {
        'R': 'rematter:rhevon_ingot', 'K': SHARED_CORE,
        'M': 'rematter:matter_cable', 'F': 'rematter:machine_frame'}),
    'reinforced_energy_cube': ('rematter:energy_upgrade_shaped', ['KCK', 'LBL', 'OEO'], {
        'K': SHARED_CORE, 'C': 'rematter:reinforced_matter_cable',
        'L': 'rematter:lumivex_ingot', 'B': 'rematter:energy_cube',
        'O': 'rematter:optical_circuit', 'E': 'rematter:ender_conductor'}),
    'resonant_energy_cube': ('rematter:energy_upgrade_shaped', ['KCK', 'NBN', 'QGQ'], {
        'K': SHARED_CORE, 'C': 'rematter:resonant_matter_cable',
        'N': 'rematter:netherite_sheath', 'B': 'rematter:reinforced_energy_cube',
        'Q': 'rematter:resonant_circuit', 'G': 'rematter:matrix_cluster'}),
    'primal_energy_cube': ('rematter:energy_upgrade_shaped', ['KCK', 'QBQ', 'VPR'], {
        'K': SHARED_CORE, 'C': 'rematter:primal_matter_cable',
        'Q': 'rematter:resonant_circuit', 'B': 'rematter:resonant_energy_cube',
        'V': 'rematter:violet_matrix_crystal', 'P': 'rematter:primal_matrix_core',
        'R': 'rematter:particle_resonator'}),
}

MATRIX_CELLS = {
    'energy_matrix_cell': (1, 'matter_cable'),
    'reinforced_energy_matrix_cell': (2, 'reinforced_matter_cable'),
    'resonant_energy_matrix_cell': (3, 'resonant_matter_cable'),
    'primal_energy_matrix_cell': (4, 'primal_matter_cable'),
}
MATRIX_PROVIDERS = {
    'energy_matrix_provider': (1, 'matter_cable'),
    'reinforced_energy_matrix_provider': (2, 'reinforced_matter_cable'),
    'resonant_energy_matrix_provider': (3, 'resonant_matter_cable'),
    'primal_energy_matrix_provider': (4, 'primal_matter_cable'),
}
MATRIX_RECIPES = {
    'energy_matrix_cell': (['RMR', 'ECE', 'RKR'], {
        'R': 'rematter:rhevon_ingot', 'M': 'rematter:matter_cable',
        'E': 'rematter:ember_matrix_crystal', 'C': 'rematter:energy_cube', 'K': SHARED_CORE}),
    'reinforced_energy_matrix_cell': (['LML', 'ECE', 'OKO'], {
        'L': 'rematter:lumivex_ingot', 'M': 'rematter:reinforced_matter_cable',
        'E': 'rematter:ember_matrix_crystal', 'C': 'rematter:reinforced_energy_cube',
        'O': 'rematter:optical_circuit', 'K': SHARED_CORE}),
    'resonant_energy_matrix_cell': (['NMN', 'ECE', 'QKQ'], {
        'N': 'rematter:netherite_sheath', 'M': 'rematter:resonant_matter_cable',
        'E': 'rematter:ember_matrix_crystal', 'C': 'rematter:resonant_energy_cube',
        'Q': 'rematter:resonant_circuit', 'K': SHARED_CORE}),
    'primal_energy_matrix_cell': (['QMQ', 'ECE', 'VPV'], {
        'Q': 'rematter:resonant_circuit', 'M': 'rematter:primal_matter_cable',
        'E': 'rematter:ember_matrix_crystal', 'C': 'rematter:primal_energy_cube',
        'V': 'rematter:violet_matrix_crystal', 'P': 'rematter:primal_matrix_core'}),
    'energy_matrix_provider': (['RMR', 'BKB', 'RCR'], {
        'R': 'rematter:rhevon_ingot', 'M': 'rematter:matter_cable',
        'B': 'rematter:blue_matrix_crystal', 'K': SHARED_CORE, 'C': 'rematter:control_circuit'}),
    'reinforced_energy_matrix_provider': (['LML', 'BPB', 'OKO'], {
        'L': 'rematter:lumivex_ingot', 'M': 'rematter:reinforced_matter_cable',
        'B': 'rematter:blue_matrix_crystal', 'P': 'rematter:energy_matrix_provider',
        'O': 'rematter:optical_circuit', 'K': SHARED_CORE}),
    'resonant_energy_matrix_provider': (['NMN', 'BPB', 'QKQ'], {
        'N': 'rematter:netherite_sheath', 'M': 'rematter:resonant_matter_cable',
        'B': 'rematter:blue_matrix_crystal', 'P': 'rematter:reinforced_energy_matrix_provider',
        'Q': 'rematter:resonant_circuit', 'K': SHARED_CORE}),
    'primal_energy_matrix_provider': (['QMQ', 'BPB', 'VKV'], {
        'Q': 'rematter:resonant_circuit', 'M': 'rematter:primal_matter_cable',
        'B': 'rematter:blue_matrix_crystal', 'P': 'rematter:resonant_energy_matrix_provider',
        'V': 'rematter:violet_matrix_crystal', 'K': 'rematter:primal_matrix_core'}),
}


def frame_gauge_ticks(image):
    """Calibrated sight-glass ruler notches along both vertical corner posts."""
    for y in (9, 13, 17, 21, 25):
        image.row(y, 2, 4, SEAM)
        image.row(y, 28, 30, SEAM)
    for y in (13, 21):
        image.px(3, y - 1, STEEL_SHADE)
        image.px(28, y - 1, STEEL_SHADE)


def front(tier, look, cable, frame=0):
    """Balanced dark-graphite Energy Cube front: crisp top & lower-trim 1A tier bands, clean plinth (no copper badge)."""
    image = sealed_frame(BASE)
    image.rect(2, 26, 30, 31, SHADE)
    image.row(26, 2, 30, BASE)
    stripe = CABLE_TIERS[cable]['stripe']
    stripe_hi = lighten(stripe, .22)
    stripe_lo = scale(stripe, .65)
    if tier == 4:
        # Dark graphite recessed channel (v=1..5) framing the animated Primal shimmer + Resonant lugs
        image.rect(3, 1, 29, 5, SEAM)
        image.row(1, 4, 6, stripe)
        image.row(1, 26, 28, stripe)
        image.row(2, 4, 6, stripe)
        image.row(2, 26, 28, stripe)
        shift = (frame * 20) // 16
        for i in range(20):
            x = 6 + i
            pos = (i - shift) % 20
            c = PRIMAL_CORE if pos == 0 else PRIMAL_CORE_SOFT if pos in (1, 19) else PRIMAL_RING_CYCLE[(pos * len(PRIMAL_RING_CYCLE)) // 20]
            image.px(x, 2, c)
            image.px(x, 3, PRIMAL_LIGHT if c in (PRIMAL_CORE, PRIMAL_CORE_SOFT) else PRIMAL_DEEP)
            image.px(x, 26, c)
        image.row(3, 4, 6, stripe_lo)
        image.row(3, 26, 28, stripe_lo)
        frame_gauge_ticks(image)
        image.rect(10, 28, 14, 30, RGB[CRYSTAL])
        image.rect(15, 28, 19, 30, RGB['violet'])
        for mark in range(4):
            image.rect(21 + mark * 2, 28, 22 + mark * 2, 30, IVORY)
    else:
        # High-contrast tier band recessed in a dark graphite channel (v=1..5) + lower plinth trim (v=26)
        image.rect(3, 1, 29, 5, SEAM)
        image.row(2, 4, 28, stripe_hi)
        image.row(3, 4, 28, stripe)
        image.row(25, 3, 29, SEAM)
        image.row(26, 4, 28, stripe)
        image.row(27, 3, 29, SEAM)
        frame_gauge_ticks(image)
        # Recipe identity remains independent from the inherited cable-tier band, even at zero charge.
        image.rect(13, 28, 19, 30, RGB[CRYSTAL])
        for mark in range(tier):
            image.rect(21 + mark * 3, 28, 23 + mark * 3, 30, IVORY)
    for x in (2, 28): bolt(image, x, 5)
    return image


def side(tier, look, cable, frame=0):
    """Balanced dark-graphite side face: crisp top & bottom horizontal tier bands, calm dark graphite posts."""
    image = sealed_frame(BASE)
    image.rect(2, 26, 30, 31, SHADE)
    image.row(26, 2, 30, BASE)
    stripe = CABLE_TIERS[cable]['stripe']
    stripe_hi = lighten(stripe, .22)
    stripe_lo = scale(stripe, .65)
    if tier == 4:
        image.rect(3, 1, 29, 5, SEAM)
        image.rect(3, 27, 29, 31, SEAM)
        image.row(1, 4, 6, stripe)
        image.row(1, 26, 28, stripe)
        image.row(2, 4, 6, stripe)
        image.row(2, 26, 28, stripe)
        shift = (frame * 20) // 16
        for i in range(20):
            x = 6 + i
            pos = (i - shift) % 20
            c = PRIMAL_CORE if pos == 0 else PRIMAL_CORE_SOFT if pos in (1, 19) else PRIMAL_RING_CYCLE[(pos * len(PRIMAL_RING_CYCLE)) // 20]
            image.px(x, 2, c)
            image.px(x, 3, PRIMAL_LIGHT if c in (PRIMAL_CORE, PRIMAL_CORE_SOFT) else PRIMAL_DEEP)
            image.px(x, 28, c)
            image.px(x, 29, PRIMAL_DEEP)
        image.row(3, 4, 6, stripe_lo)
        image.row(3, 26, 28, stripe_lo)
    else:
        image.rect(3, 1, 29, 5, SEAM)
        image.row(2, 4, 28, stripe_hi)
        image.row(3, 4, 28, stripe)
        image.rect(3, 27, 29, 31, SEAM)
        image.row(28, 4, 28, stripe_hi)
        image.row(29, 4, 28, stripe)
    frame_gauge_ticks(image)
    for x in (2, 28): bolt(image, x, 5)
    return image


def front_plain():
    """Disabled front casing keeps a Copper front badge so orientation remains readable when closed."""
    image = casing_plain()
    image.rect(10, 27, 22, 31, SEAM)
    image.rect(11, 28, 21, 30, BADGE)
    image.row(28, 11, 21, BADGE_LIGHT)
    return image


def top_mark(image):
    """North-edge pointer on the top face aligns with FACING so orientation is visible from above."""
    image.rect(10, 2, 22, 6, SEAM)
    image.rect(11, 3, 21, 5, COPPER)
    image.row(3, 11, 21, COPPER_LIGHT)
    image.row(2, 14, 18, IVORY)
    image.row(3, 13, 19, IVORY)
    return image


def top_plain():
    return top_mark(casing_plain())


def socket(cable, width, mode='energy_input'):
    image = Sprite(16, fill=PORT_DARK)
    inset = (16 - width * 2) // 2
    # A port face samples precisely its physical footprint at two texels per model pixel.
    end = 16 - inset
    if width == 8:
        port_plate(image, 0, 0)
    else:
        image.ring(inset, inset, end, end, SEAM)
        image.bevel(inset + 1, inset + 1, end - 1, end - 1, PORT_LIGHT, PORT_METAL)
        image.rect(inset + 2, inset + 2, end - 2, end - 2, WELL)
    if mode == 'energy_input_output':
        for y in range(inset + 2, end - 2):
            for x in range(inset + 2, end - 2):
                if x in (inset + 2, end - 3) or y in (inset + 2, end - 3):
                    image.px(x, y, PORT_ENERGY_INPUT if x + y < 15 else PORT_ENERGY_OUTPUT)
        image.rect(5, 2, 11, 6, WELL)
        image.rect(7, 2, 9, 4, PORT_ENERGY_INPUT)
        image.row(4, 6, 10, PORT_ENERGY_INPUT)
        image.row(5, 7, 9, PORT_ENERGY_INPUT)
        image.rect(5, 10, 11, 14, WELL)
        image.rect(7, 10, 9, 12, PORT_ENERGY_OUTPUT)
        image.row(12, 6, 10, PORT_ENERGY_OUTPUT)
        image.row(13, 7, 9, PORT_ENERGY_OUTPUT)
    else:
        color = PORT_ENERGY_INPUT if mode == 'energy_input' else PORT_ENERGY_OUTPUT
        image.ring(inset + 2, inset + 2, end - 2, end - 2, color)
        image.rect(5, 2, 11, 6, WELL)
        if mode == 'energy_input':
            image.rect(7, 2, 9, 4, color)
            image.row(4, 6, 10, color)
            image.row(5, 7, 9, color)
        else:
            image.row(2, 7, 9, color)
            image.row(3, 6, 10, color)
            image.rect(7, 4, 9, 6, color)
    image.rect(6, 6, 10, 10, COPPER)
    image.bevel(6, 6, 10, 10, COPPER_LIGHT, COPPER_DARK)
    return image


def cap(cable, width, mode='energy_input', mark_front=False, tier=1):
    """Top and bottom of an Energy Cube: clean dark graphite casing with flush port socket."""
    image, seat = casing_plain(), socket(cable, width, mode)
    if mark_front:
        top_mark(image)
    for y in range(16):
        for x in range(16):
            image.px(8 + x, 8 + y, seat.pixel(x, y))
    return image


def core(charge, look):
    image = Sprite(fill=STEEL_DEEP)
    image.rect(4, 4, 28, 28, WELL)
    image.col(4, 4, 28, SEAM)
    image.col(27, 4, 28, SEAM)
    image.col(5, 4, 28, STEEL_DEEP)
    image.col(26, 4, 28, STEEL_DEEP)
    for step in range(1, 8):
        y = 28 - step * 3
        image.row(y, 5, 27, SEAM)
        for x in (6, 7, 24, 25):
            image.px(x, y, STEEL_SHADE if step % 2 == 0 else STEEL_DEEP)
    height = 3 * charge
    if height:
        hue = RGB[CRYSTAL]
        top = 28 - height
        image.rect(5, top, 27, 28, hue)
        image.col(5, top, 28, lighten(hue, .35))
        image.col(6, top, 28, lighten(hue, .20))
        image.col(25, top, 28, lighten(hue, .20))
        image.col(26, top, 28, scale(hue, .68))
        for step in range(1, charge):
            y = 28 - step * 3
            image.row(y, 7, 25, scale(hue, .68))
        image.row(top, 5, 27, lighten(hue, .58))
        if top + 1 < 28:
            image.row(top + 1, 6, 26, lighten(hue, .35))
        image.row(top, 5, 7, IVORY)
        image.row(top, 25, 27, IVORY)
    if look == 'capacitor_cabinet':
        for x in (8, 23): image.col(x, 4, 28, STEEL_DEEP)
    elif look == 'cartridge_rack':
        for y in (10, 16, 22): image.row(y, 4, 28, SEAM)
    return image


def rotated_box(name, lo, hi, turns):
    points = [tuple((lo, hi)[pick][axis] for axis, pick in enumerate((x, y, z)))
              for x in (0, 1) for y in (0, 1) for z in (0, 1)]
    for _ in range(turns): points = [(16-z, y, x) for x, y, z in points]
    return Box(name, tuple(min(p[i] for p in points) for i in range(3)),
               tuple(max(p[i] for p in points) for i in range(3)))


# The four identical sides of a cube in the order of the block state rotation, as local sides.
SOCKET_SIDES = ('front', 'left', 'back', 'right')


def geometry(look, port_style=ENERGY_PORT_STYLE):
    """The housing, the seat of each of the four sides as a part of its own, and the charge parts.

    A horizontal side model owns every outer face on its side: the housing edges plus socket when enabled,
    one unbroken plain casing face when disabled. The common housing has no outer boundary faces."""
    size = ENERGY_PORT_SIZES[port_style]
    low, high = 8 - size / 2, 8 + size / 2
    body = [Box('plinth', (0, 0, 0), (16, 2, 16)), Box('cap', (0, 14, 0), (16, 16, 16))]
    if look != 'recessed_core':
        body += [Box('core_foot', (7, 2, 7), (9, 3, 9)), Box('core_head', (7, 13, 7), (9, 14, 9))]
    body += [Box(f'post_{x}_{z}', (x, 2, z), (x + 2, 14, z + 2)) for x in (0, 14) for z in (0, 14)]
    sockets = {}
    for turns, (direction, side) in enumerate(zip(HORIZONTAL, SOCKET_SIDES)):
        sockets[side] = rotated_box('socket_' + direction, (low, low, 0), (high, high, 1), turns)
    if look == 'recessed_core':
        parts = [Box('energy_core', (2, 2, 2), (14, 14, 14), flat=True)]
    elif look == 'capacitor_cabinet':
        parts = [Box('capacitor', (2, 3, 2), (14, 13, 14), flat=True)]
    else:
        parts = [Box(f'cartridge_{i}', (2.5, y, 2.5), (13.5, y + 2, 13.5), flat=True)
                 for i, y in enumerate((3, 6, 9))]
    return body, sockets, parts


def body_skin(box, face):
    # Top and bottom are left to the port plates; the key only names them until they are omitted.
    return 'side' if face in HORIZONTAL and box.on_boundary(face) else 'inner'


def socket_skin(port_style=ENERGY_PORT_STYLE):
    def skin(box, face):
        if face != box.name.removeprefix('socket_'):
            return 'inner'
        inset = (16 - ENERGY_PORT_SIZES[port_style] * 2) // 2
        uv, rotation = mapped_uv(face, box.lo, box.hi, *NATURAL[face], (inset, inset), 16)
        return 'socket', uv, rotation
    return skin


def boundary_slabs(body, face):
    """Only the original outer housing faces, restored by an enabled side's own model.

    A disabled side replaces these separate faces and its socket with one unbroken casing face.
    Like every port face, a slab occupies the body's outer half pixel and emits only its outer face.
    """
    slabs=[]
    for box in body:
        if not box.on_boundary(face):
            continue
        lo,hi=list(box.lo),list(box.hi);axis=AXIS[face]
        if OUTWARD[face]<0:hi[axis]=lo[axis]+.5
        else:lo[axis]=hi[axis]-.5
        slabs.append(Box('port_face_cube_'+box.name+'_'+face,lo,hi,step=True))
    return slabs


def horizontal_plate(family, name, local, socket, body, port_style, mode):
    """An enabled horizontal side owns its socket and every outer housing face on that side."""
    face=port_plates.FACE[local];slabs=boundary_slabs(body,face)
    skin=socket_skin(port_style)
    def texture(box, side):
        return 'side' if box.name.startswith('port_face_cube_') else skin(box,side)
    skip=[(box.name,side) for box in slabs for side in FACES if side!=face]
    face_sprite = name + ('_front' if local == 'front' else '_side')
    return family.model(name+'_socket_'+local+'_'+mode,'network',{'side':face_sprite,'socket':name+'_socket_'+mode,'inner':'casing_inner'},
                        slabs+[socket],texture,context=body+[socket],skip=skip,particle='casing_plain')


def horizontal_disabled_plate(family, name, local, body):
    """A disabled horizontal side keeps the open four-piece casing frame without any socket or solid wall,
    leaving the recessed 0..8 Energy Core gauge clearly visible like a Pressurized Tank."""
    face = port_plates.FACE[local]
    slabs = boundary_slabs(body, face)
    skip = [(box.name, side) for box in slabs for side in FACES if side != face]
    face_sprite = name + ('_front' if local == 'front' else '_side')
    return family.model(name + '_port_' + local + '_disabled', 'network', {'side': face_sprite},
                        slabs, lambda box, side: 'side', context=body, skip=skip, particle='casing_plain')


def check_recipes():
    # Higher Energy Cube tiers upgrade the previous tier through EnergyUpgradeRecipe so stored FE,
    # configured side modes, and charging/discharging slot contents transfer cleanly.
    for name, (recipe_type, _, keys) in RECIPES.items():
        previous = PREVIOUS_TIER.get(name)
        if previous is not None:
            if 'rematter:' + previous not in keys.values():
                raise ValueError(f'{name}: must upgrade from previous tier {previous}')
            if recipe_type != 'rematter:energy_upgrade_shaped':
                raise ValueError(f'{name}: tier upgrade must use rematter:energy_upgrade_shaped to preserve stored FE')
        elif any(ingredient.removeprefix('rematter:') in TIERS for ingredient in keys.values()):
            raise ValueError(f'{name}: base tier cannot depend on another energy cube')
        if SHARED_CORE not in keys.values():
            raise ValueError(f'{name}: must share the common {SHARED_CORE} building block with Portable Energy Cell')
        if 'rematter:' + ENERGY_CABLE_TIERS[name] not in keys.values():
            raise ValueError(f'{name}: its tier band requires its matching cable ingredient')
        for ingredient in keys.values():
            if ingredient.startswith('rematter:') and not (ART / 'items' / (ingredient.split(':')[1] + '.json')).is_file():
                raise ValueError(f'{name}: unregistered ingredient asset {ingredient}')


def primal_core(charge, look, frame=0, direction=0):
    """Primal Energy Cube 5-stop animated core: pulses across the Primal spectrum and moves up/down with net flow."""
    image = Sprite(fill=STEEL_DEEP)
    image.rect(4, 4, 28, 28, WELL)
    image.col(4, 4, 28, SEAM)
    image.col(27, 4, 28, SEAM)
    image.col(5, 4, 28, STEEL_DEEP)
    image.col(26, 4, 28, STEEL_DEEP)
    for step in range(1, 8):
        y = 28 - step * 3
        image.row(y, 5, 27, SEAM)
        for x in (6, 7, 24, 25):
            image.px(x, y, STEEL_SHADE if step % 2 == 0 else STEEL_DEEP)
    height = 3 * charge
    if height:
        top = 28 - height
        for y in range(top, 28):
            row_idx = (28 - y)
            shift = frame if direction == 1 else (-frame if direction == -1 else frame // 2)
            phase = ((row_idx - shift) * len(PRIMAL_RING_CYCLE)) // 16
            c = PRIMAL_RING_CYCLE[phase % len(PRIMAL_RING_CYCLE)]
            image.row(y, 5, 27, c)
            image.px(5, y, PRIMAL_LIGHT)
            image.px(26, y, PRIMAL_DEEP)
        for step in range(1, charge):
            y = 28 - step * 3
            image.row(y, 7, 25, PRIMAL_DEEP)
        image.row(top, 5, 27, PRIMAL_CORE)
        if top + 1 < 28:
            image.row(top + 1, 6, 26, PRIMAL_CORE_SOFT)
        image.row(top, 5, 7, IVORY)
        image.row(top, 25, 27, IVORY)
    # Static flat Violet crystal corner pins inside the visible core UV (4..28), marking violet_matrix_crystal at every charge
    for cx, cy in ((5, 5), (25, 5), (5, 25), (25, 25)):
        image.rect(cx, cy, cx + 2, cy + 2, RGB['violet'])
    if look == 'capacitor_cabinet':
        for x in (8, 23): image.col(x, 4, 28, STEEL_DEEP)
    elif look == 'cartridge_rack':
        for y in (10, 16, 22): image.row(y, 4, 28, SEAM)
    return image


def matrix_cell_side(tier, cable, frame=0):
    """Side of an Energy Matrix Capacity Cell: 3 vertical capacitor columns + tier cable band + Ivory tier pips."""
    image = casing_plain()
    stripe = CABLE_TIERS[cable]['stripe']
    # Top & bottom horizontal cable-tier bands framed in dark graphite channels
    image.rect(3, 1, 29, 5, SEAM)
    image.row(2, 4, 28, stripe)
    image.row(3, 4, 28, scale(stripe, .65))
    image.rect(3, 25, 29, 28, SEAM)
    image.row(26, 4, 28, stripe)
    # Recessed capacitor chamber (5..27 x 6..25)
    image.rect(5, 6, 27, 25, SEAM)
    image.rect(6, 7, 26, 24, WELL)
    # Three vertical capacitor columns (x=7..12, 13..19, 20..25)
    cols = ((7, 12), (13, 19), (20, 25))
    if tier == 4:
        for idx, (x0, x1) in enumerate(cols):
            for y in range(8, 23):
                phase = ((23 - y + idx * 3 - frame) * len(PRIMAL_RING_CYCLE)) // 16
                c = PRIMAL_RING_CYCLE[phase % len(PRIMAL_RING_CYCLE)]
                image.row(y, x0, x1, c)
                image.px(x0, y, PRIMAL_CORE_SOFT if (y + frame) % 8 == 0 else c)
                image.px(x1 - 1, y, PRIMAL_DEEP)
            spark_y = 8 + ((frame + idx * 5) % 15)
            image.row(spark_y, x0 + 1, x1 - 1, PRIMAL_CORE)
        # Static recipe crystal plates on lower plinth (Ember + Violet) + 4 Ivory tier pips
        image.rect(4, 28, 10, 30, RGB['ember'])
        image.rect(11, 28, 17, 30, RGB['violet'])
        for mark in range(4):
            image.rect(20 + mark * 2, 28, 21 + mark * 2, 30, IVORY)
    else:
        ember = RGB['ember']
        e_hi = lighten(ember, .38)
        e_lo = scale(ember, .65)
        for x0, x1 in cols:
            image.rect(x0, 8, x1, 23, ember)
            image.col(x0, 8, 23, e_hi)
            image.col(x1 - 1, 8, 23, e_lo)
            for rib in (12, 17):
                image.row(rib, x0, x1, STEEL_DEEP)
        image.rect(4, 28, 14, 30, ember)
        for mark in range(tier):
            image.rect(18 + mark * 3, 28, 20 + mark * 3, 30, IVORY)
    return image


def matrix_cell_cap(tier, cable):
    """Top/bottom cap of an Energy Matrix Capacity Cell: heavy Copper bus pad + tier markers + Ember inlays."""
    image = casing_plain()
    stripe = CABLE_TIERS[cable]['stripe']
    image.ring(4, 4, 28, 28, SEAM)
    image.rect(5, 5, 27, 27, SHADE)
    for cx, cy in ((5, 5), (23, 5), (5, 23), (23, 23)):
        image.rect(cx, cy, cx + 4, cy + 4, stripe)
    image.rect(10, 10, 22, 22, PORT_DARK)
    image.bevel(10, 10, 22, 22, PORT_METAL, SEAM)
    image.rect(12, 12, 20, 20, COPPER)
    image.bevel(12, 12, 20, 20, COPPER_LIGHT, COPPER_DARK)
    image.rect(14, 14, 18, 18, RGB['ember'])
    if tier == 4:
        image.rect(14, 6, 18, 8, RGB['violet'])
        image.rect(14, 24, 18, 26, RGB['violet'])
    return image


def matrix_provider_side(tier, cable, frame=0):
    """Side of an Energy Matrix Transfer Provider: Copper induction windings + Blue high-current bus + tier rails."""
    image = casing_plain()
    stripe = CABLE_TIERS[cable]['stripe']
    # Left & right vertical cable-tier rails framed in dark graphite channels
    image.rect(1, 3, 4, 29, SEAM)
    image.rect(28, 3, 31, 29, SEAM)
    image.col(2, 4, 28, stripe)
    image.col(29, 4, 28, stripe)
    # Recessed induction chamber (5..27 x 5..25)
    image.rect(5, 5, 27, 25, SEAM)
    image.rect(6, 6, 26, 24, WELL)
    # Three horizontal Copper/Steel induction coil windings across the chamber
    for y0 in (7, 13, 19):
        image.rect(7, y0, 25, y0 + 4, COPPER)
        image.row(y0, 7, 25, STEEL)
        image.row(y0 + 3, 7, 25, PORT_DARK)
    # Central vertical induction bus column (x=12..20)
    if tier == 4:
        for y in range(6, 24):
            phase = ((y - frame) * len(PRIMAL_RING_CYCLE)) // 16
            c = PRIMAL_RING_CYCLE[phase % len(PRIMAL_RING_CYCLE)]
            image.row(y, 13, 19, c)
            image.px(13, y, PRIMAL_CORE_SOFT if (y + frame) % 6 == 0 else c)
            image.px(18, y, PRIMAL_DEEP)
        spark_y = 6 + (frame % 18)
        image.row(spark_y, 14, 18, PRIMAL_CORE)
        image.rect(4, 28, 10, 30, RGB['blue'])
        image.rect(11, 28, 17, 30, RGB['violet'])
        for mark in range(4):
            image.rect(20 + mark * 2, 28, 21 + mark * 2, 30, IVORY)
    else:
        blue = RGB['blue']
        b_hi = lighten(blue, .38)
        b_lo = scale(blue, .65)
        image.rect(13, 6, 19, 24, blue)
        image.col(13, 6, 24, b_hi)
        image.col(18, 6, 24, b_lo)
        for y0 in (11, 17):
            image.row(y0, 12, 20, PORT_DARK)
        image.rect(4, 28, 14, 30, blue)
        for mark in range(tier):
            image.rect(18 + mark * 3, 28, 20 + mark * 3, 30, IVORY)
    return image


def matrix_provider_cap(tier, cable):
    """Top/bottom cap of an Energy Matrix Transfer Provider: Blue induction bus core inside Copper winding ring."""
    image = casing_plain()
    stripe = CABLE_TIERS[cable]['stripe']
    image.ring(4, 4, 28, 28, SEAM)
    image.rect(5, 5, 27, 27, SHADE)
    for cx, cy in ((5, 5), (23, 5), (5, 23), (23, 23)):
        image.rect(cx, cy, cx + 4, cy + 4, stripe)
    image.rect(9, 9, 23, 23, COPPER)
    image.bevel(9, 9, 23, 23, COPPER_LIGHT, COPPER_DARK)
    image.rect(12, 12, 20, 20, WELL)
    image.rect(13, 13, 19, 19, RGB['blue'])
    if tier == 4:
        image.rect(14, 6, 18, 8, RGB['violet'])
        image.rect(14, 24, 18, 26, RGB['violet'])
    return image


def assets(look=ENERGY_CUBE_LOOK, port_style=ENERGY_PORT_STYLE):
    if look not in ENERGY_CUBE_LOOKS:
        raise ValueError(f'Unknown energy cube look: {look}')
    family = Family()
    art = {**{f'energy_core_charge_{charge}': core(charge, look) for charge in range(9)},
           'primal_energy_core_charge_0': primal_core(0, look),
           'energy_cube_top_plain': top_plain()}
    from work_sprites import strip,energy_core
    for charge in range(1,9):
        art[f'primal_energy_core_charge_{charge}'] = strip(primal_core(charge, look, f, 0) for f in range(16))
        for flow,direction in (('in',1),('out',-1)):
            art[f'energy_core_charge_{charge}_{flow}']=strip(energy_core(charge,f,direction) for f in range(16))
            art[f'primal_energy_core_charge_{charge}_{flow}']=strip(primal_core(charge,look,f,direction) for f in range(16))
    body, sockets, source_parts = geometry(look, port_style)
    family.child('energy_cube_port_top_disabled','port_side_top',{'face':'energy_cube_top_plain'})
    for name, tier in TIERS.items():
        cable = ENERGY_CABLE_TIERS[name]
        if tier == 4:
            art[name + '_front'] = strip(front(tier, look, cable, f) for f in range(16))
            art[name + '_side'] = strip(side(tier, look, cable, f) for f in range(16))
        else:
            art[name + '_front'] = front(tier, look, cable)
            art[name + '_side'] = side(tier, look, cable)
        for mode in ENERGY_PORT_MODES:
            art[name + '_socket_' + mode] = socket(cable, ENERGY_PORT_SIZES[port_style], mode)
            art[name + '_cap_' + mode] = cap(cable, ENERGY_PORT_SIZES[port_style], mode, mark_front=True, tier=tier)
            art[name + '_bottom_' + mode] = cap(cable, ENERGY_PORT_SIZES[port_style], mode, mark_front=False, tier=tier)
        textures = {'inner': 'casing_inner'}
        drawn = family.model(name, 'network', textures, body, body_skin, context=body + source_parts,
                             particle='casing_plain', omit=FACES)
        # Every side of a cube can be a connection (the one exception to the closed front). The front and top
        # carry orientation marks so FACING is unmistakable both horizontally and from above.
        ports = {'type': port_plates.TYPE, 'default': {}, 'sides': {}}
        plates={};blank_horizontal={}
        for local, box in sockets.items():
            drawn_disabled = horizontal_disabled_plate(family, name, local, body)
            ports['sides'][local] = {'disabled': MODEL + f'{name}_port_{local}_disabled'}
            for mode in ENERGY_PORT_MODES:
                drawn_plate=horizontal_plate(family,name,local,box,body,port_style,mode)
                plates[local]=drawn_plate  # All direction appearances have the same geometry.
                ports['sides'][local][mode]=MODEL+f'{name}_socket_{local}_{mode}'
            blank_horizontal[local] = drawn_disabled
        blank = []
        for local in ('top', 'bottom'):
            disabled_model = 'energy_cube_port_top_disabled' if local == 'top' else port_plates.blank_model('plain', local)
            ports['sides'][local] = {'disabled': MODEL + disabled_model}
            for mode in ENERGY_PORT_MODES:
                seat_name = f'{name}_port_{local}_{mode}'
                face_tex = f'{name}_cap_{mode}' if local == 'top' else f'{name}_bottom_{mode}'
                family.child(seat_name, 'port_side_' + local, {'face': face_tex})
                ports['sides'][local][mode] = MODEL + seat_name
            blank.append((port_plates.face_slab(local), (port_plates.FACE[local],)))
        ports['default'] = {side: 'energy_output' if side == 'front' else 'energy_input' for side in ports['sides']}
        state = [{'when': {'facing': facing}, 'apply': {'model': MODEL + name, **ROTATION[facing]}} for facing in HORIZONTAL]
        state += [{'when': {'facing': facing}, 'apply': {'type': ports['type'], **ROTATION[facing],
                                                         'default': ports['default'], 'sides': ports['sides']}}
                  for facing in HORIZONTAL]
        core_prefix = 'primal_energy_core_charge_' if tier == 4 else 'energy_core_charge_'
        for charge in range(9):
            for flow in ('none','in','out'):
                parts = [Box(part.name, part.lo, part.hi, emissive=charge > 0, step=part.step, flat=True) for part in source_parts]
                suffix='' if flow=='none' or charge==0 else '_'+flow
                part_name = f'{name}_charge_{charge}'+suffix
                if part_name not in family.models:
                    table = {'core': f'{core_prefix}{charge}'+suffix}
                    shown = family.model(part_name, 'network', table, parts,lambda box,face:'core',context=body+parts,particle='casing_plain')
                    # Every mixed side configuration uses one complete model per side, never an overlaid cap.
                    # Check all blank, all connected and each possible single blank among connected sides.
                    for disabled in (set(SOCKET_SIDES),set(),*({side} for side in SOCKET_SIDES)):
                        sides=[]
                        for connection_side in SOCKET_SIDES:sides+=blank_horizontal[connection_side] if connection_side in disabled else plates[connection_side]
                        label='blank' if len(disabled)==4 else 'connected' if not disabled else 'disabled-'+next(iter(disabled))
                        for facing in HORIZONTAL:
                            family.compose(f'{name} charge {charge} {flow} {label} {facing}',
                                           turned_parts(drawn+shown+blank+sides,facing),port_plates.OVERLAP)
                state += [{'when':{'facing':facing,'charge':str(charge),'flow':flow},'apply':{'model':MODEL+part_name,**ROTATION[facing]}} for facing in HORIZONTAL]
        family.blockstates[name] = {'multipart': state}
        family.items[name] = {'model': {'type': 'minecraft:composite', 'models': [
            {'type': 'minecraft:model', 'model': model}
            for model in [MODEL + name, MODEL + name + '_charge_0'] + port_plates.default_models(ports)]}}
    cube_box = [Box('body', (0, 0, 0), (16, 16, 16))]
    for name, (tier, cable) in MATRIX_CELLS.items():
        if tier == 4:
            art[name + '_side'] = strip(matrix_cell_side(tier, cable, f) for f in range(16))
        else:
            art[name + '_side'] = matrix_cell_side(tier, cable)
        art[name + '_cap'] = matrix_cell_cap(tier, cable)
        family.model(name, 'cube', {'side': name + '_side', 'cap': name + '_cap'}, cube_box,
                     lambda box, face: 'cap' if face in ('up', 'down') else 'side', particle=name + '_side')
        family.cube(name)
    for name, (tier, cable) in MATRIX_PROVIDERS.items():
        if tier == 4:
            art[name + '_side'] = strip(matrix_provider_side(tier, cable, f) for f in range(16))
        else:
            art[name + '_side'] = matrix_provider_side(tier, cable)
        art[name + '_cap'] = matrix_provider_cap(tier, cable)
        family.model(name, 'cube', {'side': name + '_side', 'cap': name + '_cap'}, cube_box,
                     lambda box, face: 'cap' if face in ('up', 'down') else 'side', particle=name + '_side')
        family.cube(name)
    return family, art


def generate(check=False):
    check_recipes()
    family, art = assets()
    out = OwnedFiles(ROOT, check)
    for name, sprite in art.items():
        out.png(ART / f'textures/block/{name}.png', sprite.width, sprite.height, sprite.pixel)
        if sprite.height>sprite.width:out.json(ART/f'textures/block/{name}.png.mcmeta',{'animation':{'frametime':2,'interpolate':True}})
    for folder, files in (('models/block', family.models), ('blockstates', family.blockstates), ('items', family.items)):
        for name, value in files.items():
            out.json(ART / folder / f'{name}.json', value)
    for name, (recipe_type, pattern, keys) in RECIPES.items():
        out.json(DATA / f'recipe/{name}.json', {'type': recipe_type, 'category': 'misc', 'pattern': pattern,
                 'key': keys, 'result': {'id': 'rematter:' + name, 'count': 1}})
        out.json(DATA / f'advancement/recipes/{name}.json', shaped_discovery(name, pattern, keys))
        out.json(DATA / f'loot_table/blocks/{name}.json', {'type': 'minecraft:block', 'pools': [{'rolls': 1,
                 'entries': [{'type': 'minecraft:item', 'name': 'rematter:' + name}],
                 'conditions': [{'condition': 'minecraft:survives_explosion'}]}]})
    for name, (pattern, keys) in MATRIX_RECIPES.items():
        recipe_type = 'rematter:energy_upgrade_shaped' if any('energy_cube' in v for v in keys.values()) else 'minecraft:crafting_shaped'
        out.json(DATA / f'recipe/{name}.json', {'type': recipe_type, 'category': 'misc', 'pattern': pattern,
                 'key': keys, 'result': {'id': 'rematter:' + name, 'count': 1}})
        out.json(DATA / f'advancement/recipes/{name}.json', shaped_discovery(name, pattern, keys))
        out.json(DATA / f'loot_table/blocks/{name}.json', {'type': 'minecraft:block', 'pools': [{'rolls': 1,
                 'entries': [{'type': 'minecraft:item', 'name': 'rematter:' + name}],
                 'conditions': [{'condition': 'minecraft:survives_explosion'}]}]})
    matrix_names = (*MATRIX_CELLS, *MATRIX_PROVIDERS)
    out.sweep(ART / 'textures/block', ['energy_core_charge_*.png','energy_core_charge_*.png.mcmeta',
                                       'primal_energy_core_charge_*.png','primal_energy_core_charge_*.png.mcmeta',
                                       'energy_cube_front_plain.png', 'energy_cube_top_plain.png']
              + [f'{name}{suffix}' for name in TIERS for suffix in ('_front.png', '_front.png.mcmeta', '_side.png', '_side.png.mcmeta', '_socket.png', '_socket_*.png', '_cap.png', '_cap_*.png', '_bottom_*.png')]
              + [f'{name}{suffix}' for name in matrix_names for suffix in ('_side.png', '_side.png.mcmeta', '_cap.png')])
    out.sweep(ART / 'models/block', ['energy_cube_port_side_front.json', 'energy_cube_port_front_disabled.json',
                                     'energy_cube_port_top_disabled.json']
              + [f'{name}{pattern}.json' for name in TIERS for pattern in ('_charge_*', '_socket_*', '_port_*')]
              + [f'{name}.json' for name in matrix_names])
    print(f"{'Verified' if check else 'Generated'} {out.count} energy cube & matrix files; {len(family.compositions)} charge compositions checked ({ENERGY_CUBE_LOOK})")


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true')
    generate(parser.parse_args().check)
