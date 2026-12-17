"""Quantum energy hardware. Geometry uses model pixels and sprites use two texels per model pixel."""
from copy import deepcopy
from math import hypot, sqrt

import port_plates
from family_geometry import Box, FACES, ROTATION, build, check_boxes, emitted, turned_parts
from family_palette import (BASE, COPPER, COPPER_DARK, COPPER_LIGHT, HIGHLIGHT, JACKET, PORT_DARK,
                            PORT_AUTOMATIC, PORT_ENERGY_INPUT, PORT_ENERGY_OUTPUT, PORT_LIGHT, PORT_METAL,
                            PRIMAL_CORE, SEAM, SHADE, STEEL, STEEL_SHADE, TRIM, WELL, lighten, scale)
from family_sprites import Sprite
from generate_family_assets import Family, HORIZONTAL, MODEL, NATURAL, region
from machine_palette import RGB

CONTROLLER = 'quantum_energy_controller'
CONNECTOR = 'quantum_energy_connector'
GLASS = CONTROLLER + '_glass'
GLASS_LOOK = 'clear'
GLASS_LEVELS = {'clear': (33, 118, 144, 78), 'reflective': (46, 148, 181, 108)}
COIL_LOOK = 'stepped'
COILS = {'stepped': ((4, 3, 5), (3, 5, 11), (4, 11, 13)), 'square': ((4, 4, 12),)}
CONNECTOR_LOOK = 'tilted'
# Rotate the dial towards the player in GUI slots. Compensate for the low mounting plate.
CONNECTOR_VIEWS = {'tilted': (78, 1.45, 1.8), 'flat': (90, 1.5, 0)}
BLUE = RGB['blue']
WHITE = lighten(BLUE, .79)
LIGHT = lighten(BLUE, .38)
MID = scale(BLUE, .69)
DIM = scale(BLUE, .37)
MODES = {'input': (PORT_ENERGY_INPUT, PORT_ENERGY_INPUT),
         'output': (PORT_ENERGY_OUTPUT, PORT_ENERGY_OUTPUT),
         'bidirectional': (PORT_ENERGY_INPUT, PORT_ENERGY_OUTPUT)}
# Texel intervals along the original rail. Only the upper face of the insert accepts a tint.
RAIL = ((0, 4, None), (4, 6, 1), (6, 10, 0), (10, 12, 1), (12, 16, None))


def frame(p, w, h, fill, light, shadow, offset=0):
    p.rect(offset, offset, w-offset, h-offset, fill)
    p.row(offset, offset, w-offset, light)
    p.col(offset, offset, h-offset, light)
    p.row(h-1-offset, offset, w-offset, shadow)
    p.col(w-1-offset, offset, h-offset, shadow)


def screw(p, x, y):
    p.rect(x, y, x+2, y+2, WELL)
    p.px(x, y, STEEL_SHADE)
    p.px(x+1, y+1, PORT_METAL)


def crystal(p):
    for j in range(10):
        for i in range(10):
            x, y = i-4.5, j-4.5
            a, b = abs(x), abs(y)
            if a == b == 4.5:
                colour = DIM
            elif max(a, b) >= 4:
                colour = LIGHT if x+y < 0 else MID
            elif min(a, b) == .5 and max(a, b) <= 2.5:
                colour = WHITE
            elif max(a, b) >= 2:
                colour = (WHITE if y < 0 else MID) if a < b else (LIGHT if x < 0 else BLUE)
            else:
                colour = lighten(BLUE, .57) if x+y > 0 else WHITE
            p.px(i, j, colour)


def backdrop(p):
    rings = [(13, PORT_METAL), (12, SEAM), (11.5, WELL), (10.5, DIM),
             (9.5, MID), (8.5, scale(BLUE, .2)), (7, WELL)]
    for j in range(24):
        for i in range(32):
            x, y = abs(i-15.5), abs(j-11.5)
            r = hypot(x, y)
            colour = next((c for outer, c in reversed(rings) if r < outer), JACKET)
            if 10 <= r < 11 and min(x, y) > 4:
                colour = BLUE
            if 8.5 <= r < 9.5 and min(x, y) > 3:
                colour = LIGHT
            p.px(i, j, colour)
    for x in (2, 28):
        for y in (1, 21):
            screw(p, x, y)


def crown(p):
    """A wireless mark on the lid, clear of the coils and without a port seat."""
    frame(p, 32, 32, BASE, HIGHLIGHT, SEAM)
    frame(p, 32, 32, BASE, PORT_DARK, SHADE, 1)
    for x in (2, 28):
        for y in (2, 28):
            screw(p, x, y)
    for y in range(3, 29):
        for x in range(3, 29):
            r = hypot(x-15.5, y-15.5)
            if r < 11.5:
                colour = WELL if r < 10.5 else PORT_METAL
                distance = hypot(x-15.5, y-21.5)
                if distance < 2:
                    colour = WHITE
                elif abs(x-15.5) <= 23-y and any(inner <= distance < inner+2 for inner in (4, 8, 12)):
                    colour = LIGHT if distance < 10 else BLUE
                p.px(x, y, colour)
            elif 12 <= r < 13 and min(abs(x-15.5), abs(y-15.5)) >= 3:
                p.px(x, y, COPPER_LIGHT if y < 16 else COPPER)


def dial(p, mode):
    colours = MODES[mode]
    for y in range(16):
        for x in range(16):
            radius = hypot(x-7.5, y-7.5)
            if radius >= 8:
                p.px(x, y, SEAM)
            elif radius >= 6.6:
                p.px(x, y, colours[int(x >= 8)] if abs(x-7.5) > 1 else PORT_DARK)
    # Blue crystal brackets sit in the four corners outside the FE legend.
    for x, dx in ((1, 1), (14, -1)):
        for y, dy in ((1, 1), (14, -1)):
            p.px(x, y, LIGHT)
            p.px(x+dx, y, BLUE)
            p.px(x, y+dy, BLUE)

    if mode == 'bidirectional':
        left, top = 3, 3
        arrow = ('..##..', '.####.', '######', '..##..', '..##..', '..##..', '..##..')
    else:
        left, top = 2, 5
        arrow = ('..#..', '..##.', '#####', '#####', '..##.', '..#..')
        if mode == 'output':
            arrow = tuple(row[::-1] for row in arrow)
    ring = {(x, y) for y in range(16) for x in range(16) if p.pixel(x, y)[:3] in colours}
    for flip, colour in enumerate(colours):
        for j, row in enumerate(arrow, top):
            for i, ink in enumerate(row, left):
                if ink == '#':
                    x, y = (15-i, 15-j) if flip else (i, j)
                    assert p.pixel(x, y)[:3] == WELL
                    assert not ring.intersection(((x+1, y), (x-1, y), (x, y+1), (x, y-1)))
                    p.px(x, y, colour)


def sprite(kind, w, h, mode):
    n = 16 if max(w, h) <= 16 else 32
    p = Sprite(n, fill=WELL)
    if kind == 'backdrop':
        backdrop(p)
    elif kind == 'crown':
        crown(p)
    elif kind == 'gem':
        crystal(p)
    elif kind == 'dial':
        dial(p, mode)
    elif kind == 'band':
        frame(p, w, h, WELL, HIGHLIGHT, SEAM)
        for x in range(1, w-1):
            colour = MODES[mode][int(x >= w//2)]
            p.col(x, 1, h-1, colour)
            p.px(x, 1, lighten(colour, .34))
        for x in (1, w-2):
            p.col(x, 1, h-1, PORT_METAL)
    elif kind == 'edge':
        # A graphite stop at each end seats the lens. White ink picks up the network colour.
        bevel = ((.60, .85, .92, 1), (.42, .60, .72, .85))
        for y in range(h):
            for x in range(w):
                i, j = (x, y) if w > h else (y, x)
                end = min(i, 15-i)
                if end >= 4:
                    p.px(x, y, scale(PRIMAL_CORE, bevel[j][end-4]))
                elif end < 3:
                    p.px(x, y, PORT_LIGHT if j == 0 else BASE)
    elif kind == 'key':
        p.col(0, 0, h, COPPER)
        p.col(1, 0, h, COPPER_DARK)
        p.px(0, 0, COPPER_LIGHT)
        p.px(1, 0, COPPER)
    elif kind in ('bar', 'pillar', 'plinth', 'vent', 'sill'):
        frame(p, w, h, BASE, HIGHLIGHT, SEAM)
        frame(p, w, h, BASE, PORT_DARK, SHADE, 1)
        if h > 5:
            for y in (1, h-3):
                screw(p, 1, y)
        if w > 7:
            for x in (2, w-4):
                screw(p, x, 1)
        if kind == 'pillar':
            p.rect(1, 4, 3, h-4, WELL)
            p.rect(1, 6, 3, h-6, MID)
            p.col(1, 6, h-6, BLUE)
            for y in (4, h-5):
                p.row(y, 1, 3, COPPER_LIGHT)
        elif kind == 'vent':
            for y in range(4, h-4, 3):
                p.row(y, 5, w-5, WELL)
                p.row(y+1, 5, w-5, PORT_METAL)
                for x in (9, w-11):
                    p.rect(x, y, x+2, y+2, COPPER)
                    p.row(y, x, x+2, COPPER_LIGHT)
        elif kind == 'bar':
            p.rect(5, 1, w-5, h-1, WELL)
            p.rect(6, 1, w-6, h-1, MID)
            p.rect(w//2-3, 1, w//2+3, h-1, LIGHT)
        elif kind == 'sill':
            p.rect(5, 1, w-5, h-1, WELL)
            for x in (6, 9, 12):
                p.rect(x, 1, x+2, h-1, RGB['ember'] if x == 6 else scale(RGB['ember'], .58))
            p.rect(w-10, 1, w-6, h-1, COPPER)
            p.row(1, w-10, w-6, COPPER_LIGHT)
    else:
        surfaces = {'foot': (SHADE, PORT_METAL, WELL), 'graphite': (BASE, HIGHLIGHT, SEAM),
                    'steel': (PORT_LIGHT, STEEL, SHADE), 'copper': (COPPER, COPPER_LIGHT, COPPER_DARK),
                    'blue': (BLUE, LIGHT, MID), 'panel': (PORT_METAL, PORT_LIGHT, SEAM)}
        frame(p, w, h, *surfaces[kind])
        if kind == 'blue':
            if w > h:
                p.row(0, 2, w-2, WHITE)
            else:
                p.col(0, 2, h-2, WHITE)
    # Extend the last painted texels through the unused part of each atlas tile.
    p.rows = [[p.pixel(min(x, w-1), min(y, h-1)) for x in range(n)] for y in range(n)]
    return p


class Hardware:
    """Collect a set of cuboids and paint just the faces left visible by their neighbours."""
    def __init__(self):
        self.boxes = []
        self.skins = {}

    def add(self, name, lo, hi, surface, light=0, **sides):
        self.boxes.append(Box(name, lo, hi, emissive=light, flat=bool(light)))
        self.skins[name] = surface, sides

    def draw(self, family, sprites, name, kind, mode=None):
        textures = {}

        def skin(box, face):
            default, overrides = self.skins[box.name]
            material = overrides.get(face, default)
            w, h = (round(box.size()['xyz'.index(axis[1])]*2) for axis in NATURAL[face])
            suffix = '_' + mode if material in ('dial', 'band') and mode != 'bidirectional' else ''
            key = f'{material}{suffix}_{w}x{h}'
            tile = 'quantum_' + key
            if tile not in sprites:
                sprites[tile] = sprite(material, w, h, mode)
            textures[key] = tile
            uv, rotation = region(box, face, (0, 0), sprites[tile].width)
            if mode is None and face in ('up', 'down'):
                rotation = (rotation + 180) % 360
            return key, uv, rotation

        return family.model(name, kind, textures, self.boxes, skin, particle='casing_plain')


def chamber_glass(family, sprites):
    """One outward surface per window keeps the crystal behind a single layer of glass."""
    tint, rim, shine, soft = GLASS_LEVELS[GLASS_LOOK]
    pane = Sprite(fill=(*STEEL, tint))
    # The 12 x 12 opening uses texels 4..27 on both axes at the family's usual density.
    pane.bevel(4, 4, 28, 28, (*TRIM, rim), (*STEEL_SHADE, 102))
    pane.px(4, 27, (*STEEL, rim))
    pane.px(27, 4, (*STEEL, rim))
    pane.row(5, 5, 8, (*TRIM, soft))
    pane.row(26, 24, 27, (*TRIM, soft))
    # A thin facet reflected from above left and a shorter echo at bottom right.
    for i in range(7):
        pane.px(6 + i, 12 - i, (*TRIM, shine))
        if 1 <= i <= 5:
            pane.px(7 + i, 12 - i, (*TRIM, soft))
    for i in range(3):
        pane.px(7 + i, 13 - i, (*TRIM, soft))
    for i in range(5):
        pane.px(21 + i, 25 - i, (*TRIM, rim))
    for i in range(2):
        pane.px(21 + i, 23 - i, (*TRIM, soft))
    assert all(pane.pixel(x, y) == (*STEEL, tint)
               for x in range(9, 23) for y in range(9, 23)
               if (x - 15.5)**2 + (y - 15.5)**2 <= 49)
    sprites[GLASS] = pane
    panes = [(Box('front_glass', (2, 2, 0), (14, 14, .5), step=True), 'north'),
             (Box('west_glass', (0, 2, 2), (.5, 14, 14), step=True), 'west'),
             (Box('east_glass', (15.5, 2, 2), (16, 14, 14), step=True), 'east')]
    return family.model(GLASS, 'network', {'glass': GLASS}, [box for box, _ in panes],
                        lambda *_: ('glass', [2, 2, 14, 14], 0),
                        skip=[(box.name, face) for box, outward in panes for face in FACES if face != outward])


def controller():
    family, sprites = Family(), {}
    hull = Hardware()
    hull.add('back', (0, 2, 14), (16, 14, 16), 'pillar', north='backdrop', south='vent')
    hull.add('ceiling', (0, 14, 0), (16, 16, 16), 'bar', up='crown', down='plinth')
    hull.add('floor', (0, 0, 0), (16, 2, 16), 'bar', up='plinth', down='plinth', north='sill')
    for i, (post, arm, rail) in enumerate(((14, 13, 12), (0, 2, 3))):
        hull.add(f'stanchion{i}', (post, 2, 0), (post+2, 14, 2), 'pillar')
        hull.add(f'conductor{i}', (arm, 2, 12), (arm+1, 14, 14), 'copper')
        hull.add(f'rail{i}', (rail, 5, 12), (rail+1, 11, 14), 'blue', 15)
    for i, (magnet, field) in enumerate(((2, 3), (13, 12))):
        for j, (x, z0, z1) in enumerate(COILS[COIL_LOOK]):
            hull.add(f'coil{i}_{j}', (x, magnet, z0), (16-x, magnet+1, z1), 'copper', up='steel', down='steel')
        hull.add(f'field{i}', (5, field, 5), (11, field+1, 11), 'blue', 15)
    parts = hull.draw(family, sprites, CONTROLLER, 'process')
    parts += chamber_glass(family, sprites)

    # In the world QuantumCrystalRenderer supplies the moving crystal. Only the item needs a baked one.
    gem = Hardware()
    gem.add('singularity', (5.5, 5.5, 5.5), (10.5, 10.5, 10.5), 'gem', 15)
    gem.draw(family, sprites, 'crystal', 'part')
    item = family.item_models[CONTROLLER] = family.models.pop('crystal')
    item['elements'][0]['rotation'] = {'origin': [8, 8, 8], 'axis': 'z', 'angle': -45, 'rescale': False}
    # At the usual 45-degree yaw the nearer corner post would bisect the crystal in inventory.
    for model in (family.models[CONTROLLER], item, family.models[GLASS]):
        model['display'] = {'gui': {'rotation': [18, 195, 0], 'scale': [.70] * 3, 'translation': [0, 0, 0]}}

    # Test the entire swept volume at every yaw and lift, plus the larger static item crystal.
    for label, reach, height, depth in (('item', 2.5*sqrt(2), 2.5*sqrt(2), 2.5),
                                       ('world', 2.25*sqrt(3), 2.25*sqrt(2)+.5, 2.25*sqrt(3))):
        bounds = Box(label, (8-reach, 8-height, 8-depth), (8+reach, 8+height, 8+depth))
        for facing in HORIZONTAL:
            family.compose(f'{CONTROLLER} {label} {facing}', turned_parts(parts + [(bounds, FACES)], facing))
    family.blockstates[CONTROLLER] = {'multipart': [
        {'when': {'facing': facing}, 'apply': {'model': MODEL + name, **ROTATION[facing]}}
        for name in (CONTROLLER, GLASS)
        for facing in HORIZONTAL]}
    models = [MODEL + CONTROLLER, 'rematter:item/' + CONTROLLER, MODEL + GLASS]
    family.items[CONTROLLER] = {'model': {'type': 'minecraft:composite', 'models': [
        {'type': 'minecraft:model', 'model': model} for model in models]}}
    return family, sprites


def inlay_rails(model, parts):
    """Partition existing rails for per-face tints. Keep the contact, copper keys and full side UVs."""
    context = [box for box, _ in parts]
    boxes, elements = [], []
    for box, element in zip(context, model['elements'], strict=True):
        if not box.name.startswith('rim_'):
            boxes.append(box)
            elements.append(element)
            continue
        axis = 2 if box.name.startswith('rim_x') else 0

        def skin(piece, face):
            # Reverse the crop on negative texture axes, e.g. the east band and underside.
            origin = []
            for direction in NATURAL[face]:
                k = 'xyz'.index(direction[1])
                delta = piece.lo[k]-box.lo[k] if direction[0] == '+' else box.hi[k]-piece.hi[k]
                origin.append(round(2*delta))
            key = element['faces'][face]['texture'][1:]
            return key, *region(piece, face, origin, 16)

        for start, stop, tint in RAIL:
            low, high = list(box.lo), list(box.hi)
            low[axis] += start/2
            high[axis] = box.lo[axis]+stop/2
            piece = Box(f'{box.name}_{start}', low, high, emissive=box.emissive, flat=box.flat)
            # The unsplit rail in the context hides both internal cut faces.
            section, = build([piece], skin, context)
            if tint is not None:
                section['faces']['up']['tintindex'] = tint
            boxes.append(piece)
            elements.append(section)
    check_boxes(CONNECTOR, boxes)
    model['elements'] = elements
    return emitted(boxes, elements)


def connector():
    family, sprites = Family(), {}
    dock = Hardware()
    dock.add('contact', (4, 0, 4), (12, 1, 12), 'foot')
    dock.add('body', (4, 1, 4), (12, 3, 12), 'graphite', 12, up='dial')
    for i, start in enumerate((3, 12)):
        dock.add(f'rim_x{i}', (start, 1, 4), (start+1, 3, 12), 'graphite', 13,
                 up='edge', east='band', west='band')
        dock.add(f'rim_z{i}', (4, 1, start), (12, 3, start+1), 'graphite', 13,
                 up='edge', north='band', south='band')
    for x in (3, 12):
        for z in (3, 12):
            dock.add(f'key{x}_{z}', (x, 1, z), (x+1, 2.5, z+1), 'key')
    # The contact fits inside the raised ring and leaves the direction legend exposed.
    assert all(b.lo[1] > port_plates.RISE or all(3 < b.lo[k] < b.hi[k] < 13 for k in (0, 2))
               for b in dock.boxes)
    rotations = {'up': {}, 'down': {'x': 180}, **{f: {'x': 90, **ROTATION[f]} for f in HORIZONTAL}}
    variants = {}
    for mode in MODES:
        name = CONNECTOR if mode == 'bidirectional' else CONNECTOR + '_' + mode
        parts = dock.draw(family, sprites, name, 'network', mode)
        parts = inlay_rails(family.models[name], parts)
        if mode == 'bidirectional':
            # Turning the top into a wall face inverts the vertical axis of the dial.
            wall = family.models[name + '_wall'] = deepcopy(family.models[name])
            dial_face = next(e for e in wall['elements'] if e['name'] == 'body')['faces']['up']
            dial_face['rotation'] = 180
        for facing, rotation in rotations.items():
            shown = name + '_wall' if mode == 'bidirectional' and facing in HORIZONTAL else name
            variants[f'facing={facing},mode={mode}'] = {'model': MODEL + shown, **rotation}
            family.compose(f'{name} {facing}', turned_parts(turned_parts(parts, 'down'), facing))
    family.blockstates[CONNECTOR] = {'variants': variants}
    angle, size, offset = CONNECTOR_VIEWS[CONNECTOR_LOOK]
    family.item_models[CONNECTOR] = {'parent': MODEL + CONNECTOR, 'display': {'gui': {
        'rotation': [angle, 0, 0], 'scale': [size] * 3, 'translation': [0, offset, 0]}}}
    steel = int.from_bytes(bytes(PORT_AUTOMATIC), 'big') - (1 << 24)  # signed opaque ARGB
    family.items[CONNECTOR] = {'model': {'type': 'minecraft:model', 'model': 'rematter:item/' + CONNECTOR,
                                         'tints': [{'type': 'minecraft:constant', 'value': steel} for _ in range(2)]}}
    return family, sprites
