#!/usr/bin/env python3
"""Draw the opaque Ice crystal, the Matrix Cluster, the Matter Wrench and two engineered upgrade icons from SVG geometry.

The SVGs are the sources; rendered.json ties each PNG to its source and allows --check without CairoSVG.
Changed drawings need CairoSVG to render, as with the Primal drawings. UPGRADE_LOOK switches the highlighted
material inserts (recommended) to neutral graphite without changing the silhouette or the recipe.
MATRIX_CLUSTER_LOOK selects how the four clear crystals of the Matrix Cluster are joined: grown from one root
(recommended), bound by an iron band, or fused two by two around an iron node.
WRENCH_LOOK selects the head geometry of the Matter Wrench: precision port caliper (recommended), classic open
spanner jaw, or hex port-ring socket.
"""
from pathlib import Path
import argparse
import hashlib
import json
import math
from family_palette import (BASE, COPPER, COPPER_DARK, COPPER_LIGHT, HIGHLIGHT, IVORY, LED, PORT_LIGHT, PORT_METAL,
                            PRIMAL_BODY, PRIMAL_COOL, PRIMAL_CORE, PRIMAL_CORE_SOFT, PRIMAL_DEEP, PRIMAL_GOLD,
                            PRIMAL_INK, PRIMAL_LIGHT, PRIMAL_TEAL, PRIMAL_VOID, PRIMAL_WARM,
                            SEAM, SHADE, STEEL, STEEL_DEEP, STEEL_SHADE, TRIM, WELL, lighten, scale)
from machine_palette import RGB, hex_color
from check_assets import strip_ancillary_chunks
from generated_files import GeneratedFiles
from item_alpha import harden_png_file

import generate_technical_sprites as technical_sprites

ROOT = Path(__file__).resolve().parents[1]
ART = ROOT / 'artwork/components'
TEX = ROOT / 'src/main/resources/assets/rematter/textures/item'
RECORD = ART / 'illustrated-rendered.json'
UPGRADE_LOOKS = ('material', 'graphite')
UPGRADE_LOOK = 'material'
MATRIX_CLUSTER_LOOKS = ('grown', 'bound', 'lattice')
MATRIX_CLUSTER_LOOK = 'grown'
WRENCH_LOOKS = ('caliper', 'open_jaw', 'socket')
WRENCH_LOOK = 'caliper'
CONFIGURATION_CARD_LOOKS = ('smart_module', 'punched_bus')
CONFIGURATION_CARD_LOOK = 'smart_module'
SECURITY_CARD_LOOKS = ('shield_key', 'lock_badge', 'access_token')
SECURITY_CARD_LOOK = 'shield_key'
WIRELESS_TERMINAL_LOOKS = ('field_slate', 'transceiver_deck')
WIRELESS_TERMINAL_LOOK = 'field_slate'
PORTABLE_ENERGY_CELL_LOOKS = ('upright_battery', 'twin_cell_pack', 'hex_capacitor')
PORTABLE_ENERGY_CELL_LOOK = 'upright_battery'
ENERGY_CORE_LOOKS = ('coil_core', 'capacitor_block', 'ring_core')
ENERGY_CORE_LOOK = 'coil_core'
CANISTER_LOOKS = ('valved_cylinder', 'twin_gauge', 'ribbed_flask')
CANISTER_LOOK = 'valved_cylinder'
INK = SEAM


def poly(points, fill, stroke=None, width=0):
    edge = f' stroke="{hex_color(stroke)}" stroke-width="{width}" stroke-linejoin="round"' if stroke else ''
    return f'<polygon points="{points}" fill="{hex_color(fill)}"{edge}/>'


def line(points, colour, width):
    return f'<polyline points="{points}" fill="none" stroke="{hex_color(colour)}" stroke-width="{width}" stroke-linejoin="round" stroke-linecap="round"/>'


def svg(parts):
    return '<svg xmlns="http://www.w3.org/2000/svg" width="128" height="128" viewBox="0 0 128 128">\n' + '\n'.join(parts) + '\n</svg>\n'


def ice():
    """Opaque Ice Matrix Crystal sharing the exact faceted GEM silhouette of Amber and all other Matrix Crystals."""
    hue = RGB['ice']
    ink = hex_color(scale(hue, .24))
    exact = hex_color(hue)
    hi = hex_color(lighten(hue, .42))
    hi_soft = hex_color(lighten(hue, .24))
    mid_lo = hex_color(scale(hue, .84))
    dark = hex_color(scale(hue, .66))
    deep = hex_color(scale(hue, .52))
    glint = hex_color(lighten(hue, .58))
    white = hex_color(lighten(hue, .78))

    drawing = Composition(1.0, (0, 0))
    grad = lambda name, colours: drawing.gradient('ice-' + name, *GEM_SHADING[name], colours)
    body_pts = spots(drawing.fit(GEM_BODY))
    drawing.silhouette.append(f'<polygon points="{body_pts}" fill="{ink}" stroke="{ink}" stroke-width="{2 * CONTOUR:g}" stroke-linejoin="round"/>')
    drawing.parts.append(f'<polygon points="{body_pts}" fill="{exact}" stroke="{ink}" stroke-width="2" stroke-linejoin="round"/>')
    drawing.fill(GEM_FACETS['crown'], grad('crown', (hi, hi_soft, exact)))
    drawing.fill(GEM_FACETS['left'], grad('left', (hi_soft, exact, mid_lo)))
    drawing.fill(GEM_FACETS['table'], exact)
    drawing.fill(GEM_FACETS['right'], grad('right', (exact, mid_lo, dark)))
    drawing.fill(GEM_FACETS['lower'], grad('lower', (dark, deep)))
    drawing.fill(GEM_GLINT, glint)
    drawing.fill(GEM_WEDGE, white)
    drawing.fill(GEM_STREAK, glint)
    return drawing.svg()


def pressure(look=None):
    """Pressure Module on the unified upgrade/module chassis shared with Speed, Efficiency and Parallel."""
    return technical_sprites.pressure_module_drawing(look).svg()


def parallel(look=None):
    """Parallel Upgrade on the unified upgrade/module chassis shared with Speed, Efficiency and Pressure."""
    return technical_sprites.parallel_upgrade_drawing(look).svg()


def enrichment_upgrade(look=None):
    """Enrichment Upgrade on the unified upgrade chassis featuring a faceted Copper crystal cluster."""
    return technical_sprites.enrichment_upgrade_drawing(look).svg()


# One Matrix Crystal as the painted crystal icons show it, in the coordinates of the 128 px canvas: the body
# inside the contour, the foot it stands on, and its facets. A crystal of the cluster is drawn at about half the
# width, so the facets are wider here than on the single crystal: bevels and reflections keep their pixel weight.
GEM_FOOT = (64, 113)
GEM_BODY = ((58.5, 14), (78, 19), (96, 36), (98, 79), (91, 98), (67, 113), (48, 111.5), (33.5, 97), (30, 49), (40, 30))
GEM_FACETS = {
    'crown': ((30, 48.5), (40, 30), (58.5, 14), (78, 19), (96, 36), (96.5, 38), (72, 42), (62, 40), (54, 40), (50, 45)),
    'left': ((30, 48.5), (50, 45), (51, 60), (52, 80), (54, 96), (55, 105), (48, 111.5), (33.5, 97)),
    'table': ((50, 45), (54, 40), (62, 40), (72, 42), (74, 58), (77, 80), (75, 89), (69, 101), (55, 105), (54, 96),
              (52, 80), (51, 60)),
    'right': ((72, 42), (96.5, 38), (98, 79), (77, 80), (74, 58)),
    'lower': ((77, 80), (98, 79), (91, 98), (67, 113), (69, 101), (75, 89)),
}
GEM_GLINT = ((48, 102), (55, 106.5), (66, 106), (78, 100), (69, 112.6), (48, 111.5))
GEM_WEDGE = ((39.5, 32), (57, 15.5), (67, 15.5), (70, 19), (50, 32), (45, 35.5))
GEM_STREAK = ((34, 50.5), (42.5, 48.5), (43.5, 62), (41.5, 75), (37.5, 75), (35, 61))
# Where the shading of each facet starts and ends: light at the upper left, the darkest facet at the lower right.
GEM_SHADING = {'crown': ((36, 42), (96, 34)), 'left': ((36, 45), (40, 110)), 'table': ((46, 40), (80, 102)),
               'right': ((88, 39), (90, 80)), 'lower': ((90, 80), (76, 108))}
# The colours of the clear Matrix Crystal, read from its painted icon. That icon is translucent glass with a soft
# rim; the cluster shows the same greys opaque inside the dark contour every other crystal has. No recipe of the
# cluster holds a coloured crystal, so it shows no crystal hue.
CLEAR_CRYSTAL = {
    'ink': '#28333e', 'crown': ('#cdd2d6', '#c0c6cb', '#9ea4a9'), 'left': ('#cacfd2', '#d3d9dc', '#cfd5d8'),
    'table': ('#b8bdc2', '#a0a7ad', '#7b8289'), 'right': ('#adb3b8', '#8e959b', '#798188'),
    'lower': ('#727981', '#6b727a'), 'glint': '#d3d7db', 'white': '#f0f4f6',
}
CONTOUR = 4.5   # around the silhouette, as on the painted crystals
JOINT = 2.75    # between the parts of one drawing


def spots(points):
    return ' '.join(f'{x:.2f},{y:.2f}' for x, y in points)


def stand(x, y, width=1, height=1, turn=0, stretch=0, point=0):
    """Places the gem with its foot at (x, y): the prism between crown and base lengthened by stretch, the crown
    raised by the share point, then scaled and turned clockwise by turn degrees."""
    cos, sin = math.cos(math.radians(turn)), math.sin(math.radians(turn))

    def place(spot):
        longer = stretch * min(1, max(0, (spot[1] - 44) / 36)) - point * max(0, 44 - spot[1])
        across, down = (spot[0] - GEM_FOOT[0]) * width, (spot[1] + longer - GEM_FOOT[1] - stretch) * height
        return x + across * cos - down * sin, y + across * sin + down * cos
    return place


class Composition:
    """Shapes drawn back to front inside one common contour: heavy around the silhouette, lighter between the
    parts. A composition is laid out freely, then fitted to the canvas: scaled about its middle and moved."""

    def __init__(self, size=1, move=(0, 0)):
        self.size, self.move = size, move
        self.definitions, self.silhouette, self.parts = [], [], []

    def fit(self, points):
        return [(64 + (x - 64) * self.size + self.move[0], 64 + (y - 64) * self.size + self.move[1])
                for x, y in points]

    def gradient(self, name, start, end, colours):
        (x1, y1), (x2, y2) = self.fit((start, end))
        stops = ''.join(f'<stop offset="{index / (len(colours) - 1):g}" stop-color="{colour}"/>'
                        for index, colour in enumerate(colours))
        self.definitions.append(f'<linearGradient id="{name}" gradientUnits="userSpaceOnUse" x1="{x1:.2f}" '
                                f'y1="{y1:.2f}" x2="{x2:.2f}" y2="{y2:.2f}">{stops}</linearGradient>')
        return f'url(#{name})'

    def fill(self, points, fill):
        self.parts.append(f'<polygon points="{spots(self.fit(points))}" fill="{fill}"/>')

    def stroke(self, points, colour, width):
        self.parts.append(f'<polyline points="{spots(self.fit(points))}" fill="none" stroke="{colour}" '
                          f'stroke-width="{width:g}" stroke-linejoin="round" stroke-linecap="round"/>')

    def shape(self, points, fill, joint=JOINT):
        """A part with its contour: the common silhouette below everything, the lighter joint line around it."""
        ink, points = CLEAR_CRYSTAL['ink'], spots(self.fit(points))
        self.silhouette.append(f'<polygon points="{points}" fill="{ink}" stroke="{ink}" '
                               f'stroke-width="{2 * CONTOUR:g}" stroke-linejoin="round"/>')
        self.parts.append(f'<polygon points="{points}" fill="{fill}" stroke="{ink}" stroke-width="{2 * joint:g}" '
                          'stroke-linejoin="round"/>')
        self.parts.append(f'<polygon points="{points}" fill="{fill}"/>')

    def gem(self, name, place, glint=True, streak=True):
        """One clear Matrix Crystal: crown, lit left bevel, table, shaded right bevel and its reflections."""
        fills = {facet: self.gradient(f'{name}-{facet}', place(start), place(end), CLEAR_CRYSTAL[facet])
                 for facet, (start, end) in GEM_SHADING.items()}
        self.shape([place(spot) for spot in GEM_BODY], fills['table'])
        for facet, points in GEM_FACETS.items():
            self.fill([place(spot) for spot in points], fills[facet])
        if glint:
            self.fill([place(spot) for spot in GEM_GLINT], CLEAR_CRYSTAL['glint'])
        self.fill([place(spot) for spot in GEM_WEDGE], CLEAR_CRYSTAL['white'])
        if streak:
            self.fill([place(spot) for spot in GEM_STREAK], CLEAR_CRYSTAL['white'])

    def svg(self):
        return ('<svg xmlns="http://www.w3.org/2000/svg" width="128" height="128" viewBox="0 0 128 128">\n<defs>\n'
                + '\n'.join(self.definitions) + '\n</defs>\n' + '\n'.join(self.silhouette + self.parts)
                + '\n</svg>\n')


def cluster(look=None):
    """The Matrix Cluster: the four clear Matrix Crystals of its recipe joined into one part. The iron of the bound
    and lattice looks is the steel of the Structural Bars in the recipe."""
    look = look or MATRIX_CLUSTER_LOOK
    light, steel, shade, deep = (hex_color(colour) for colour in (TRIM, STEEL, STEEL_SHADE, STEEL_DEEP))
    dark = hex_color(scale(STEEL_DEEP, .78))
    if look == 'grown':
        # Grown from one root: a tall crystal, two leaning out and a short one in front of the root.
        drawing = Composition(.92, (1, -1))
        drawing.gem('main', stand(58, 108, .64, .8, turn=-6, stretch=16, point=.3), glint=False)
        drawing.gem('right', stand(74, 110, .52, .64, turn=32, stretch=8, point=.3), glint=False)
        drawing.gem('left', stand(51, 112, .5, .58, turn=-39, stretch=6, point=.3), glint=False, streak=False)
        drawing.gem('front', stand(67, 120, .62, .46, turn=7), streak=False)
    elif look == 'bound':
        # A pack of four held by an iron band with a clasp.
        drawing = Composition(.88, (0, 1))
        drawing.gem('back-left', stand(53, 101, .5, .72, turn=-6, stretch=12, point=.3), glint=False)
        drawing.gem('back-right', stand(83, 99, .5, .78, turn=6, stretch=14, point=.3), glint=False)
        drawing.gem('front-left', stand(45, 118, .54, .72, turn=-4, stretch=6, point=.3))
        drawing.gem('front-right', stand(79, 119, .54, .62, turn=4, stretch=6, point=.3))
        drawing.shape([(16, 78), (40, 85), (62, 87), (86, 85), (110, 77), (111, 90), (86, 98), (62, 100), (40, 98),
                       (17, 91)], drawing.gradient('band', (20, 78), (106, 100), (shade, deep, dark)))
        drawing.stroke([(19, 81.5), (40, 88), (62, 90), (86, 88), (108, 81)], steel, 1.6)
        drawing.shape([(53, 84), (72, 84), (72, 103), (53, 103)],
                      drawing.gradient('clasp', (54, 84), (72, 103), (light, steel, shade)), joint=2)
        drawing.fill([(57.5, 89), (67.5, 89), (67.5, 98), (57.5, 98)], deep)
        drawing.fill([(59, 90.5), (67.5, 90.5), (67.5, 98), (59, 98)], shade)
    elif look == 'lattice':
        # Fused two by two, like the crafting grid, and pinned by one iron node.
        drawing = Composition(.9)
        drawing.gem('top-left', stand(48, 66, .66, .58, turn=-2), glint=False)
        drawing.gem('top-right', stand(82, 65, .66, .58, turn=2), glint=False)
        drawing.gem('low-left', stand(48, 120, .66, .58, turn=-2))
        drawing.gem('low-right', stand(82, 119, .66, .58, turn=2))
        drawing.shape([(65, 51), (78, 64), (65, 77), (52, 64)],
                      drawing.gradient('node', (54, 52), (76, 76), (light, steel, shade)), joint=2.5)
        drawing.fill([(65, 58.5), (70.5, 64), (65, 69.5), (59.5, 64)], deep)
    else:
        raise ValueError(f'Unknown Matrix Cluster look: {look}')
    return drawing.svg()


def wrench(look=None, mode='ports'):
    """The Matter Wrench: Structural Bars steel and casing graphite with a mode-coloured status collar & grip ribs.
    No coloured Matrix Crystal enters its recipe, so the icon wears neutral steel, graphite and status LED hues only."""
    look = look or WRENCH_LOOK
    ivory = hex_color(IVORY)
    light, steel, shade, deep = (hex_color(c) for c in (TRIM, STEEL, STEEL_SHADE, STEEL_DEEP))
    casing_hi, casing, casing_lo, well = (hex_color(c) for c in (HIGHLIGHT, BASE, SHADE, WELL))
    port_hi, port = hex_color(PORT_LIGHT), hex_color(PORT_METAL)
    mode_rgb = {'ports': LED['blue'], 'rotate': LED['amber'], 'dismantle': LED['red']}[mode]
    acc_hi = hex_color(lighten(mode_rgb, .28))
    acc = hex_color(mode_rgb)
    acc_lo = hex_color(scale(mode_rgb, .68))

    drawing = Composition(.96, (0, 0))
    steel_grad = drawing.gradient('wr-steel', (68, 18), (110, 56), (light, steel, shade, deep))
    pommel_grad = drawing.gradient('wr-pommel', (15, 96), (34, 113), (light, steel, shade))
    grip_grad = drawing.gradient('wr-grip', (24, 72), (56, 102), (casing_hi, casing, casing_lo))
    neck_grad = drawing.gradient('wr-neck', (58, 44), (84, 66), (port_hi, port, casing_lo))
    accent_grad = drawing.gradient('wr-accent', (52, 54), (74, 74), (acc_hi, acc, acc_lo))

    # Shared handle: steel pommel with mode LED window, graphite grip with mode-coloured ribs, and status collar.
    drawing.shape([(14, 101), (23, 92), (36, 105), (27, 114)], pommel_grad, joint=2.2)
    drawing.fill([(15.5, 100.5), (23, 93), (27, 97), (19.5, 104.5)], light)
    drawing.fill([(20.5, 102), (24.5, 98), (29, 102.5), (25, 106.5)], acc)

    drawing.shape([(21, 94), (54, 61), (67, 74), (34, 107)], grip_grad, joint=2.4)
    drawing.fill([(22.5, 93.5), (54, 62), (58, 66), (26.5, 97.5)], casing_hi)
    drawing.fill([(30, 102), (62, 70), (66, 74), (34, 106)], casing_lo)
    drawing.fill([(29, 91), (50, 70), (57, 77), (36, 98)], well)
    for step in (0, 7, 14):
        x0, y0 = 32 + step, 89 - step
        drawing.fill([(x0, y0), (x0 + 4, y0 - 4), (x0 + 9.5, y0 + 1.5), (x0 + 5.5, y0 + 5.5)], acc)
        drawing.stroke([(x0 + 1, y0 - .5), (x0 + 4, y0 - 3.5)], acc_hi, 1.5)

    drawing.shape([(59, 56), (75, 40), (88, 53), (72, 69)], neck_grad, joint=2.3)
    drawing.stroke([(61, 56), (75, 42)], steel, 1.8)

    drawing.shape([(51, 62), (61, 52), (76, 67), (66, 77)], accent_grad, joint=2.4)
    for step in (0, 4.5, 9):
        drawing.stroke([(54.5 + step, 62.5 - step), (65.5 + step, 73.5 - step)], acc_lo, 1.6)
    drawing.stroke([(53, 62), (61, 54)], acc_hi, 2.0)
    drawing.stroke([(61, 62), (65, 58)], ivory, 2.0)

    if look == 'caliper':
        # Precision twin-jaw port caliper: upper fixed jaw, lower sliding jaw and mode-coloured vernier pin.
        drawing.shape([(66, 43), (81, 28), (100, 47), (85, 62)], steel_grad, joint=2.5)
        drawing.fill([(74, 43), (83, 34), (93, 44), (84, 53)], well)
        # Upper fixed jaw (lit top-left bevel).
        drawing.shape([(65, 37), (76, 20), (95, 13), (103, 19), (94, 28), (83, 29), (78, 36), (72, 43)],
                      steel_grad, joint=2.5)
        drawing.fill([(67, 36), (77, 21.5), (94.5, 14.8), (99, 18), (82, 25), (72, 38)], light)
        drawing.stroke([(77, 21), (94, 15)], ivory, 1.6)
        # Lower sliding jaw (stepped throat and shaded outer cheek).
        drawing.shape([(85, 56), (92, 50), (99, 45), (100, 34), (109, 25), (115, 33), (108, 52), (91, 63)],
                      steel_grad, joint=2.5)
        drawing.fill([(91, 61.5), (107, 51), (113.5, 33.5), (110, 29), (102, 46), (88, 58)], deep)
        drawing.fill([(87, 53), (95, 45), (101, 51), (93, 59)], acc)
        drawing.stroke([(88.5, 53), (95, 46.5)], acc_hi, 1.6)
    elif look == 'open_jaw':
        # Classic heavy open-end spanner head with 15-degree offset horns and recessed hex throat.
        head = [(66, 38), (73, 22), (91, 13), (102, 17), (92, 28), (84, 31), (82, 39), (89, 46),
                (97, 44), (108, 33), (114, 41), (105, 57), (89, 63), (76, 52)]
        drawing.shape(head, steel_grad, joint=2.6)
        drawing.fill([(68, 37), (74.5, 23.5), (91, 15), (98.5, 17.8), (90.5, 26.5), (81, 29.5), (74, 41)], light)
        drawing.fill([(89, 61), (104, 55.5), (112, 41.5), (108, 36), (99, 46), (86, 51), (79, 52)], deep)
        drawing.stroke([(75, 23), (91, 15.5)], ivory, 1.6)
    elif look == 'socket':
        # Closed octagonal port-ring box wrench with recessed hex bore and status ratchet ring.
        octagon = [(71, 29), (85, 15), (101, 15), (113, 27), (113, 43), (99, 57), (83, 57), (71, 45)]
        drawing.shape(octagon, steel_grad, joint=2.6)
        drawing.fill([(73, 29), (85.5, 16.5), (100, 16.5), (105, 21.5), (87, 23), (76, 34)], light)
        drawing.fill([(98, 55.5), (111.5, 42), (111.5, 28), (106, 26), (105, 40), (94, 51)], deep)
        ring = [(79, 31), (87, 23), (97, 23), (105, 31), (105, 41), (97, 49), (87, 49), (79, 41)]
        drawing.shape(ring, accent_grad, joint=1.8)
        bore = [(83, 32.5), (88.5, 27), (95.5, 27), (101, 32.5), (101, 39.5), (95.5, 45), (88.5, 45), (83, 39.5)]
        drawing.shape(bore, well, joint=1.6)
        drawing.stroke([(85, 32), (89, 28), (95, 28)], shade, 1.5)
    else:
        raise ValueError(f'Unknown Matter Wrench look: {look}')
    return drawing.svg()


def configuration_card(look=None):
    """Universal Configuration Card: graphite & gunmetal data cartridge with copper edge pins and ivory port map.
    No coloured Matrix Crystal enters its recipe, so only neutrals and material copper appear."""
    look = look or CONFIGURATION_CARD_LOOK
    ivory = hex_color(IVORY)
    light, steel, shade, deep = (hex_color(c) for c in (TRIM, STEEL, STEEL_SHADE, STEEL_DEEP))
    casing_hi, casing, casing_lo, well = (hex_color(c) for c in (HIGHLIGHT, BASE, SHADE, WELL))
    port_hi, port = hex_color(PORT_LIGHT), hex_color(PORT_METAL)
    cu_hi, cu, cu_lo = (hex_color(c) for c in (COPPER_LIGHT, COPPER, COPPER_DARK))

    drawing = Composition(.95, (0, 0))
    body_grad = drawing.gradient('cc-body', (22, 24), (104, 98), (port_hi, port, casing, casing_lo))
    bezel_grad = drawing.gradient('cc-bezel', (32, 30), (90, 78), (light, steel, shade, deep))
    pin_grad = drawing.gradient('cc-pin', (66, 80), (108, 108), (cu_hi, cu, cu_lo))

    # Isometric three-quarter data card with notched corner key and recessed connector tongue.
    card_top = [(14, 58), (58, 22), (112, 52), (112, 62), (72, 98), (22, 70)]
    drawing.shape(card_top, body_grad, joint=2.5)
    drawing.fill([(17, 57), (58, 24.5), (109, 53), (70, 86)], casing)
    drawing.fill([(17, 58), (70, 87), (70, 95.5), (22, 69)], shade)
    drawing.fill([(70, 87), (110, 53), (110, 61), (70, 95.5)], casing_lo)
    drawing.stroke([(19, 56.5), (58, 25.5), (107, 52.5)], casing_hi, 2.0)

    # Copper edge-connector bus along the lower-right insertion lip.
    tongue = [(64, 90), (106, 56), (115, 62), (115, 70), (74, 104), (64, 98)]
    drawing.shape(tongue, casing_lo, joint=2.2)
    for step in range(5):
        px, py = 69 + step * 8.2, 91 - step * 6.7
        drawing.fill([(px, py), (px + 5.4, py - 4.4), (px + 9.2, py - 1.8), (px + 3.8, py + 2.6)], pin_grad)
        drawing.stroke([(px + .6, py - .4), (px + 5.0, py - 4.0)], cu_hi, 1.4)

    # Upper-left steel grip handle / write-lock tab.
    drawing.shape([(20, 51), (48, 28), (58, 34), (30, 57)], bezel_grad, joint=2.0)
    drawing.stroke([(23, 50), (48, 30)], light, 1.8)

    if look == 'smart_module':
        # Recessed memory window showing the unfolded six-side port cross in ivory & steel.
        drawing.shape([(36, 56), (62, 35), (92, 52), (66, 73)], bezel_grad, joint=2.0)
        drawing.fill([(40, 56), (62, 38.5), (88, 52.5), (66, 70)], well)
        # Central front node + four orthogonal side nodes + copper bus trace.
        for cx, cy, col in ((64, 54, ivory), (55, 49, steel), (73, 59, steel), (56, 61, cu_hi), (72, 47, port_hi)):
            drawing.fill([(cx - 4, cy), (cx, cy - 3.2), (cx + 4, cy), (cx, cy + 3.2)], col)
        drawing.stroke([(55, 49), (73, 59)], ivory, 1.5)
        drawing.stroke([(56, 61), (72, 47)], steel, 1.5)
    elif look == 'punched_bus':
        # Parallel memory rails with copper address jumpers.
        for idx in range(3):
            ox, oy = 38 + idx * 9, 57 - idx * 7.2
            drawing.fill([(ox, oy), (ox + 6, oy - 4.8), (ox + 34, oy + 10.8), (ox + 28, oy + 15.6)], well)
            drawing.stroke([(ox + 3, oy), (ox + 29, oy + 14.5)], ivory if idx == 1 else steel, 1.8)
    else:
        raise ValueError(f'Unknown Configuration Card look: {look}')
    return drawing.svg()


def security_card(look=None, mode='public'):
    """Dedicated Security Card: shares the exact Configuration Card chassis (graphite housing, steel grip,
    copper connector pins and recessed bezel) with an isometric padlock emblem and subtle status-LED indicator.
    No coloured Matrix Crystal enters its recipe, so only neutrals, material copper and status LED hues appear."""
    look = look or SECURITY_CARD_LOOK
    ivory = hex_color(IVORY)
    light, steel, shade, deep = (hex_color(c) for c in (TRIM, STEEL, STEEL_SHADE, STEEL_DEEP))
    casing_hi, casing, casing_lo, well = (hex_color(c) for c in (HIGHLIGHT, BASE, SHADE, WELL))
    port_hi, port = hex_color(PORT_LIGHT), hex_color(PORT_METAL)
    cu_hi, cu, cu_lo = (hex_color(c) for c in (COPPER_LIGHT, COPPER, COPPER_DARK))
    mode_rgb = {'public': LED['green'], 'trusted': LED['blue'], 'private': LED['red']}[mode]
    acc_hi = hex_color(lighten(mode_rgb, .28))
    acc = hex_color(mode_rgb)
    acc_lo = hex_color(scale(mode_rgb, .68))

    drawing = Composition(.95, (0, 0))
    body_grad = drawing.gradient('sc-body', (22, 24), (104, 98), (port_hi, port, casing, casing_lo))
    bezel_grad = drawing.gradient('sc-bezel', (32, 30), (90, 78), (light, steel, shade, deep))
    pin_grad = drawing.gradient('sc-pin', (66, 80), (108, 108), (cu_hi, cu, cu_lo))
    led_grad = drawing.gradient('sc-led', (36, 40), (88, 72), (acc_hi, acc, acc_lo))

    # Exact Configuration Card chassis: isometric three-quarter card body, 5 copper pins, steel grip handle.
    card_top = [(14, 58), (58, 22), (112, 52), (112, 62), (72, 98), (22, 70)]
    drawing.shape(card_top, body_grad, joint=2.5)
    drawing.fill([(17, 57), (58, 24.5), (109, 53), (70, 86)], casing)
    drawing.fill([(17, 58), (70, 87), (70, 95.5), (22, 69)], shade)
    drawing.fill([(70, 87), (110, 53), (110, 61), (70, 95.5)], casing_lo)
    drawing.stroke([(19, 56.5), (58, 25.5), (107, 52.5)], casing_hi, 2.0)

    # Identical 5 copper edge-connector pins along the lower-right insertion lip.
    tongue = [(64, 90), (106, 56), (115, 62), (115, 70), (74, 104), (64, 98)]
    drawing.shape(tongue, casing_lo, joint=2.2)
    for step in range(5):
        px, py = 69 + step * 8.2, 91 - step * 6.7
        drawing.fill([(px, py), (px + 5.4, py - 4.4), (px + 9.2, py - 1.8), (px + 3.8, py + 2.6)], pin_grad)
        drawing.stroke([(px + .6, py - .4), (px + 5.0, py - 4.0)], cu_hi, 1.4)

    # Identical steel grip handle at upper-left, with a slim recessed mode-status LED indicator strip.
    drawing.shape([(20, 51), (48, 28), (58, 34), (30, 57)], bezel_grad, joint=2.0)
    drawing.stroke([(23, 50), (48, 30)], light, 1.8)
    drawing.fill([(28, 52.2), (48.5, 35.5), (52.5, 37.8), (32, 54.5)], well)
    drawing.fill([(29.5, 52.0), (48.2, 36.8), (50.8, 38.3), (32.1, 53.5)], acc)

    # Identical recessed window frame as Configuration Card.
    drawing.shape([(36, 56), (62, 35), (92, 52), (66, 73)], bezel_grad, joint=2.0)
    drawing.fill([(40, 56), (62, 38.5), (88, 52.5), (66, 70)], well)

    # Isometric card-plane helper: u runs left-to-right across the window (parallel to grip),
    # v runs top-to-bottom (from grip toward copper pins), so every padlock edge aligns with the card.
    def plane(u, v):
        return (64.0 + u * 11.0 + v * 12.5, 54.25 - u * 8.8 + v * 6.8)

    if look == 'shield_key':
        # Padlock lying cleanly on the card's isometric plane: arch toward upper-left grip, body toward pins.
        body = [plane(-.52, -.02), plane(.52, -.02), plane(.52, .68), plane(-.52, .68)]
        drawing.fill(body, led_grad)
        drawing.stroke([plane(-.50, -.01), plane(.50, -.01)], acc_hi, 1.4)
        drawing.stroke([plane(-.50, .66), plane(.50, .66), plane(.50, .00)], acc_lo, 1.3)

        if mode == 'public':
            # Smooth open shackle arch lifted away on the right side.
            shackle = [
                plane(-.30, -.02), plane(-.30, -.46), plane(-.20, -.68),
                plane(.00, -.76), plane(.20, -.68), plane(.32, -.48),
            ]
            drawing.stroke(shackle, ivory, 3.0)
            # Crisp open keyhole centered in the padlock body.
            drawing.fill([plane(-.12, .24), plane(.12, .24), plane(.12, .44), plane(-.12, .44)], well)
        elif mode == 'trusted':
            # Closed shackle arch + twin ivory trust pips inside the padlock body.
            shackle = [
                plane(-.30, -.02), plane(-.30, -.42), plane(-.19, -.64),
                plane(.00, -.72), plane(.19, -.64), plane(.30, -.42), plane(.30, -.02),
            ]
            drawing.stroke(shackle, ivory, 3.0)
            drawing.fill([plane(-.24, .22), plane(-.06, .22), plane(-.06, .44), plane(-.24, .44)], ivory)
            drawing.fill([plane(.06, .22), plane(.24, .22), plane(.24, .44), plane(.06, .44)], ivory)
        else:
            # Closed heavy shackle + dark keyhole slot (locked solid).
            shackle = [
                plane(-.30, -.02), plane(-.30, -.42), plane(-.19, -.64),
                plane(.00, -.72), plane(.19, -.64), plane(.30, -.42), plane(.30, -.02),
            ]
            drawing.stroke(shackle, ivory, 3.2)
            drawing.fill([plane(-.13, .16), plane(.13, .16), plane(.13, .36), plane(-.13, .36)], well)
            drawing.fill([plane(-.07, .34), plane(.07, .34), plane(.09, .54), plane(-.09, .54)], well)
    elif look == 'lock_badge':
        # Same card chassis with a brighter ivory padlock body and coloured mode keyhole & shackle trim.
        body = [plane(-.52, -.02), plane(.52, -.02), plane(.52, .68), plane(-.52, .68)]
        drawing.fill(body, ivory)
        shackle = [plane(-.30, -.02), plane(-.30, -.42), plane(-.19, -.64), plane(.00, -.72),
                   plane(.19, -.64), plane(.30, -.42)] + ([] if mode == 'public' else [plane(.30, -.02)])
        drawing.stroke(shackle, steel, 3.0)
        drawing.fill([plane(-.16, .18), plane(.16, .18), plane(.16, .50), plane(-.16, .50)], acc)
    elif look == 'access_token':
        # Same card chassis with padlock rotated toward the upper-right bevel.
        def diag(u, v):
            return (64.0 + u * 12.5 - v * 11.0, 54.25 + u * 6.8 + v * 8.8)
        drawing.fill([diag(-.52, -.02), diag(.52, -.02), diag(.52, .68), diag(-.52, .68)], led_grad)
        shackle = [diag(-.30, -.02), diag(-.30, -.42), diag(-.19, -.64), diag(.00, -.72),
                   diag(.19, -.64), diag(.30, -.42)] + ([] if mode == 'public' else [diag(.30, -.02)])
        drawing.stroke(shackle, ivory, 3.0)
        drawing.fill([diag(-.12, .22), diag(.12, .22), diag(.12, .48), diag(-.12, .48)], well)
    else:
        raise ValueError(f'Unknown Security Card look: {look}')
    return drawing.svg()


def wireless_booster(look=None):
    """Wireless Booster on the unified upgrade/module chassis, carrying exact Blue Matrix Crystal (#6794f1)."""
    return technical_sprites.wireless_booster_drawing(look).svg()


def dimensional_card(look=None):
    """Dimensional Card on the signature smart-card chassis (shared with Configuration & Security Cards),
    featuring an isometric Blue Matrix Crystal (#6794f1) dimensional portal vortex and glowing Blue indicator bar."""
    blue = hex_color(RGB['blue'])
    blue_hi = hex_color(lighten(RGB['blue'], .36))
    blue_lo = hex_color(scale(RGB['blue'], .62))
    blue_deep = hex_color(scale(RGB['blue'], .32))
    ivory = hex_color(IVORY)
    light, steel, shade, deep = (hex_color(c) for c in (TRIM, STEEL, STEEL_SHADE, STEEL_DEEP))
    casing_hi, casing, casing_lo, well = (hex_color(c) for c in (HIGHLIGHT, BASE, SHADE, WELL))
    port_hi, port = hex_color(PORT_LIGHT), hex_color(PORT_METAL)
    cu_hi, cu, cu_lo = (hex_color(c) for c in (COPPER_LIGHT, COPPER, COPPER_DARK))

    drawing = Composition(.95, (0, 0))
    body_grad = drawing.gradient('dc-body', (22, 24), (104, 98), (port_hi, port, casing, casing_lo))
    bezel_grad = drawing.gradient('dc-bezel', (32, 30), (90, 78), (light, steel, shade, deep))
    pin_grad = drawing.gradient('dc-pin', (66, 80), (108, 108), (cu_hi, cu, cu_lo))

    # Exact Configuration/Security Card three-quarter graphite chassis.
    card_top = [(14, 58), (58, 22), (112, 52), (112, 62), (72, 98), (22, 70)]
    drawing.shape(card_top, body_grad, joint=2.5)
    drawing.fill([(17, 57), (58, 24.5), (109, 53), (70, 86)], casing)
    drawing.fill([(17, 58), (70, 87), (70, 95.5), (22, 69)], shade)
    drawing.fill([(70, 87), (110, 53), (110, 61), (70, 95.5)], casing_lo)
    drawing.stroke([(19, 56.5), (58, 25.5), (107, 52.5)], casing_hi, 2.0)

    # 5 Copper edge-connector pins on the lower-right lip.
    tongue = [(64, 90), (106, 56), (115, 62), (115, 70), (74, 104), (64, 98)]
    drawing.shape(tongue, casing_lo, joint=2.2)
    for step in range(5):
        px, py = 69 + step * 8.2, 91 - step * 6.7
        drawing.fill([(px, py), (px + 5.4, py - 4.4), (px + 9.2, py - 1.8), (px + 3.8, py + 2.6)], pin_grad)
        drawing.stroke([(px + .6, py - .4), (px + 5.0, py - 4.0)], cu_hi, 1.4)

    # Upper-left steel grip handle with glowing Blue Matrix Crystal status bar.
    drawing.shape([(20, 51), (48, 28), (58, 34), (30, 57)], bezel_grad, joint=2.0)
    drawing.stroke([(23, 50), (48, 30)], light, 1.8)
    drawing.fill([(27.5, 52.4), (48.8, 35.2), (53.2, 37.8), (32.0, 55.0)], well)
    drawing.fill([(29.0, 52.2), (48.4, 36.6), (51.4, 38.4), (32.0, 54.0)], blue)

    # Recessed steel bezel window carrying the isometric Blue dimensional portal emblem.
    drawing.shape([(34, 56), (62, 33), (94, 52), (66, 75)], bezel_grad, joint=2.0)
    drawing.fill([(38, 56), (62, 36.5), (90, 52.5), (66, 72)], well)

    def plane(u, v):
        return (64.0 + u * 12.2 + v * 13.6, 54.2 - u * 9.8 + v * 7.4)

    # Subtle deep-blue rift glow field inside the dark bezel.
    drawing.fill([plane(-.85, -.85), plane(.85, -.85), plane(.85, .85), plane(-.85, .85)], blue_deep)
    # Outer octagonal Blue dimensional portal ring (exact #6794f1 >= 300 px).
    outer_ring = [plane(math.cos(a) * .84, math.sin(a) * .84) for a in (i * math.pi / 4 for i in range(8))]
    inner_hole = [plane(math.cos(a) * .48, math.sin(a) * .48) for a in (i * math.pi / 4 for i in range(8))]
    drawing.fill(outer_ring, blue)
    drawing.stroke(outer_ring[:5], blue_hi, 1.8)
    drawing.stroke(outer_ring[4:] + [outer_ring[0]], blue_lo, 1.6)
    drawing.fill(inner_hole, well)
    # Concentric dimensional cross-axis rift lines + white-hot center star!
    drawing.stroke([plane(-.78, 0), plane(.78, 0)], blue_hi, 1.5)
    drawing.stroke([plane(0, -.78), plane(0, .78)], blue_hi, 1.5)
    star = [
        plane(0, -.44), plane(.14, -.14), plane(.44, 0), plane(.14, .14),
        plane(0, .44), plane(-.14, .14), plane(-.44, 0), plane(-.14, -.14),
    ]
    drawing.fill(star, ivory)
    drawing.fill([plane(0, -.20), plane(.20, 0), plane(0, .20), plane(-.20, 0)], '#ffffff')
    return drawing.svg()


def anchor_upgrade(look=None):
    """Anchor Upgrade on the unified upgrade chassis, carrying exact Blue Matrix Crystal (#6794f1)."""
    return technical_sprites.anchor_upgrade_drawing(look).svg()


def wireless_terminal(look=None):
    """Handheld Wireless Matter Terminal: ruggedized graphite tablet, Blue Matrix Crystal transceiver core (#6794f1),
    illuminated Mint substance screen (inherited from Matter Terminal) and tactile steel key row."""
    look = look or WIRELESS_TERMINAL_LOOK
    blue = hex_color(RGB['blue'])
    blue_hi = hex_color(lighten(RGB['blue'], .36))
    blue_lo = hex_color(scale(RGB['blue'], .68))
    mint = hex_color(RGB['mint'])
    mint_hi = hex_color(lighten(RGB['mint'], .4))
    mint_lo = hex_color(scale(RGB['mint'], .55))
    ivory = hex_color(IVORY)
    light, steel, shade, deep = (hex_color(c) for c in (TRIM, STEEL, STEEL_SHADE, STEEL_DEEP))
    casing_hi, casing, casing_lo, well = (hex_color(c) for c in (HIGHLIGHT, BASE, SHADE, WELL))
    port_hi, port = hex_color(PORT_LIGHT), hex_color(PORT_METAL)
    cu_hi, cu, cu_lo = (hex_color(c) for c in (COPPER_LIGHT, COPPER, COPPER_DARK))

    drawing = Composition(.95, (0, 1))
    chassis_grad = drawing.gradient('wt-chassis', (18, 28), (108, 108), (casing_hi, casing, casing_lo))
    steel_grad = drawing.gradient('wt-steel', (70, 14), (108, 44), (light, steel, shade, deep))
    cu_grad = drawing.gradient('wt-cu', (20, 82), (48, 106), (cu_hi, cu, cu_lo))

    # Antenna mast + Blue Matrix Crystal transceiver module at the upper right.
    if look == 'field_slate':
        drawing.shape([(72, 27), (86, 12), (96, 17), (82, 33)], steel_grad, joint=2.2)
        drawing.stroke([(75, 25), (86.5, 13.5)], light, 1.8)
        # Faceted Blue Matrix Crystal beacon housing (exact #6794f1 middle table >= 250 px).
        crystal_pts = [(82, 24), (96, 12), (112, 20), (110, 36), (95, 44), (80, 36)]
        drawing.shape(crystal_pts, blue, joint=2.4)
        drawing.fill([(83, 24), (96, 13.5), (109, 20), (96, 25)], blue_hi)
        drawing.fill([(81.5, 24.5), (96, 25), (108.5, 35), (95, 42.5), (81.5, 35)], blue)
        drawing.fill([(96, 25), (110.5, 20.5), (108.5, 35)], blue_lo)
    elif look == 'transceiver_deck':
        drawing.shape([(64, 24), (92, 11), (112, 22), (86, 38)], steel_grad, joint=2.3)
        drawing.shape([(72, 24), (92, 14), (108, 23), (88, 34)], blue, joint=2.0)
        drawing.fill([(74, 23.5), (92, 15.5), (100, 19.5), (82, 28)], blue_hi)
        drawing.fill([(74, 24.5), (105, 23), (88, 33)], blue)
    else:
        raise ValueError(f'Unknown Wireless Terminal look: {look}')

    # Main angled field-tablet chassis.
    slate = [(14, 66), (58, 24), (110, 52), (110, 66), (66, 110), (14, 80)]
    drawing.shape(slate, chassis_grad, joint=2.6)
    drawing.fill([(17, 65), (58, 26.5), (107, 53), (65, 95)], port)
    drawing.fill([(16, 67), (65, 96), (65, 108), (16, 79)], shade)
    drawing.fill([(65, 96), (108, 53.5), (108, 65), (65, 108)], casing_lo)
    drawing.stroke([(18, 64.5), (58, 27), (105, 52.5)], port_hi, 1.8)

    # Illuminated Mint terminal screen in a dark glass bezel.
    drawing.shape([(28, 60), (58, 32), (96, 52), (66, 81)], well, joint=2.0)
    drawing.fill([(32, 59.5), (58.5, 35), (92, 53), (65.5, 78)], hex_color(scale(RGB['mint'], .22)))
    # Header bar + stock readout bars on screen.
    drawing.stroke([(55, 40), (85, 56)], mint, 3.2)
    for step, length in ((0, 18), (6, 13), (12, 20)):
        sx, sy = 48 - step * .95, 46 + step * .92
        drawing.stroke([(sx, sy), (sx + length, sy + length * .54)], mint_hi if step == 0 else mint_lo, 2.2)
    # Blue wireless link indicator bar on the screen corner.
    drawing.fill([(36, 58), (44, 50.5), (51, 54.5), (43, 62)], blue)

    # Tactile steel key strip + copper charging contact bumper along the bottom edge.
    for k in range(4):
        kx, ky = 27 + k * 9.5, 70 + k * 5.4
        drawing.fill([(kx, ky), (kx + 5.5, ky - 4.8), (kx + 10.5, ky - 2.0), (kx + 5.0, ky + 2.8)], steel)
        drawing.stroke([(kx + .8, ky - .5), (kx + 5.2, ky - 4.3)], light, 1.3)
    drawing.shape([(20, 80), (28, 74), (48, 86), (40, 93)], cu_grad, joint=1.8)
    drawing.stroke([(22, 80), (39, 90)], ivory, 1.4)
    return drawing.svg()


def portable_energy_cell(look=None):
    """Portable Energy Cell: upright ruggedized 4M FE pocket power battery with raised top Copper terminals,
    armored steel frame, and segmented glowing Ember core bars (#ea4848) echoing the Energy Cube core.
    Deliberately upright so its silhouette cannot be confused with the diagonal Wireless Matter Terminal."""
    look = look or PORTABLE_ENERGY_CELL_LOOK
    if look not in PORTABLE_ENERGY_CELL_LOOKS:
        raise ValueError(f'Unknown Portable Energy Cell look: {look}')
    ember = hex_color(RGB['ember'])
    ember_hi = hex_color(lighten(RGB['ember'], .40))
    ember_lo = hex_color(scale(RGB['ember'], .64))
    green = hex_color(LED['green'])
    ivory = hex_color(IVORY)
    light, steel, shade, deep = (hex_color(c) for c in (TRIM, STEEL, STEEL_SHADE, STEEL_DEEP))
    casing_hi, casing, casing_lo, well = (hex_color(c) for c in (HIGHLIGHT, BASE, SHADE, WELL))
    port_hi, port = hex_color(PORT_LIGHT), hex_color(PORT_METAL)
    cu_hi, cu, cu_lo = (hex_color(c) for c in (COPPER_LIGHT, COPPER, COPPER_DARK))

    drawing = Composition(.95, (0, 1))
    chassis_grad = drawing.gradient('pec-chassis', (24, 18), (104, 114), (port_hi, port, casing, casing_lo))
    steel_grad = drawing.gradient('pec-steel', (22, 16), (104, 112), (light, steel, shade, deep))
    cu_grad = drawing.gradient('pec-cu', (38, 8), (88, 30), (cu_hi, cu, cu_lo))

    if look == 'upright_battery':
        # Twin raised top Copper battery terminal posts (+ / -) standing straight up on top cap.
        for ox in (38, 70):
            drawing.shape([(ox, 24), (ox, 11), (ox + 16, 11), (ox + 16, 24)], cu_grad, joint=2.2)
            drawing.fill([(ox + 1.5, 12.5), (ox + 8, 12.5), (ox + 8, 22), (ox + 1.5, 22)], cu_hi)
            drawing.fill([(ox + 11, 12.5), (ox + 14.5, 12.5), (ox + 14.5, 22), (ox + 11, 22)], cu_lo)
            drawing.stroke([(ox + 2.5, 13.2), (ox + 13.5, 13.2)], ivory, 1.5)
        # Heavy upright three-quarter armored battery block (left lit front + shaded right cheek).
        body = [(25, 28), (33, 21), (88, 21), (101, 30), (101, 108), (89, 117), (33, 117), (25, 109)]
        drawing.shape(body, chassis_grad, joint=2.6)
        # Top cap bevel
        drawing.fill([(27, 29), (34, 22.5), (87, 22.5), (99, 30.5), (86, 34), (27, 34)], port_hi)
        # Main front face + darker right three-quarter side cheek
        drawing.fill([(27, 34), (86, 34), (86, 115), (34, 115), (27, 108)], casing)
        drawing.fill([(86, 34), (99.5, 31), (99.5, 107), (86, 115)], casing_lo)
        drawing.stroke([(29, 31), (34, 24), (86, 24)], light, 1.9)
        # Top & bottom heavy steel armor bumper collars wrapping across the pack.
        drawing.shape([(23, 31), (87, 31), (102, 28), (102, 39), (87, 42), (23, 42)], steel_grad, joint=2.1)
        drawing.fill([(25, 32.5), (85, 32.5), (85, 36), (25, 36)], light)
        drawing.fill([(87, 32.5), (100.5, 29.8), (100.5, 38), (87, 40.8)], deep)
        drawing.shape([(23, 102), (87, 102), (102, 97), (102, 108), (87, 115), (23, 115)], steel_grad, joint=2.1)
        drawing.fill([(25, 103.5), (85, 103.5), (85, 107), (25, 107)], light)
        drawing.fill([(87, 103.5), (100.5, 99), (100.5, 107), (87, 113.5)], deep)
        # Deep dark vertical charge-cell window echoing the Energy Cube's vertical Ember core.
        drawing.shape([(34, 46), (78, 46), (78, 98), (34, 98)], well, joint=2.2)
        # Four stacked segmented glowing Ember core bars (exact #ea4848 >= 550 px).
        for idx in range(4):
            by = 50 + idx * 11.5
            drawing.fill([(38, by), (74, by), (74, by + 8.5), (38, by + 8.5)], ember)
            drawing.fill([(38, by), (74, by), (74, by + 2.2), (38, by + 2.2)], ember_hi)
            drawing.fill([(67, by + 2.2), (74, by + 2.2), (74, by + 8.5), (67, by + 8.5)], ember_lo)
            drawing.stroke([(40, by + 1.5), (50, by + 1.5)], ivory, 1.3)
        # Auto-charge status green LED + subtle side Copper bus contact on right cheek.
        drawing.fill([(89, 52), (96, 50), (96, 58), (89, 60)], green)
        drawing.shape([(89, 68), (97, 66), (97, 86), (89, 88)], cu_grad, joint=1.6)

    elif look == 'twin_cell_pack':
        # Upright paired dual-cell rechargeable power bank joined by steel bridge clamps & top Copper bus.
        drawing.shape([(34, 18), (44, 11), (86, 11), (94, 18), (94, 26), (34, 26)], cu_grad, joint=2.2)
        drawing.stroke([(44, 13), (85, 13)], ivory, 1.8)
        for cx in (24, 65):
            cell = [(cx, 28), (cx + 8, 22), (cx + 31, 22), (cx + 39, 28), (cx + 39, 108), (cx + 31, 115), (cx + 8, 115), (cx, 108)]
            drawing.shape(cell, chassis_grad, joint=2.4)
            drawing.fill([(cx + 2, 29), (cx + 28, 29), (cx + 28, 112), (cx + 2, 107)], casing)
            drawing.fill([(cx + 28, 29), (cx + 37.5, 29), (cx + 37.5, 107), (cx + 28, 113)], casing_lo)
            drawing.shape([(cx + 7, 42), (cx + 29, 42), (cx + 29, 98), (cx + 7, 98)], well, joint=1.9)
            for idx in range(4):
                by = 46 + idx * 12.2
                drawing.fill([(cx + 10, by), (cx + 26, by), (cx + 26, by + 9), (cx + 10, by + 9)], ember)
                drawing.fill([(cx + 10, by), (cx + 26, by), (cx + 26, by + 2.3), (cx + 10, by + 2.3)], ember_hi)
        # Twin steel clamping straps bridging both upright cells.
        for sy in (31, 100):
            drawing.shape([(21, sy), (107, sy), (107, sy + 10), (21, sy + 10)], steel_grad, joint=2.1)
            drawing.fill([(23, sy + 1.5), (105, sy + 1.5), (105, sy + 4.5), (23, sy + 4.5)], light)
        drawing.fill([(59, 64), (69, 64), (69, 73), (59, 73)], green)

    else:
        # 'hex_capacitor': Standing chamfered hexagonal power cell with top copper stud & faceted Ember core.
        drawing.shape([(50, 22), (50, 10), (78, 10), (78, 22)], cu_grad, joint=2.2)
        drawing.stroke([(53, 12.5), (75, 12.5)], ivory, 1.8)
        body = [(27, 30), (42, 20), (86, 20), (101, 30), (101, 106), (86, 117), (42, 117), (27, 106)]
        drawing.shape(body, chassis_grad, joint=2.6)
        drawing.fill([(29, 31), (43, 22), (85, 22), (99, 31), (84, 37), (43, 37)], port_hi)
        drawing.fill([(29, 31), (43, 37), (43, 114), (29, 105)], shade)
        drawing.fill([(43, 37), (84, 37), (84, 115), (43, 115)], casing)
        drawing.fill([(84, 37), (99, 31), (99, 105), (84, 114)], casing_lo)
        for sy in (34, 99):
            drawing.shape([(25, sy), (43, sy + 5), (85, sy + 5), (103, sy), (103, sy + 9), (85, sy + 14), (43, sy + 14), (25, sy + 9)],
                          steel_grad, joint=2.0)
        drawing.shape([(45, 47), (82, 47), (82, 95), (45, 95)], well, joint=2.1)
        gem = [(63.5, 50), (78, 60), (78, 82), (63.5, 92), (49, 82), (49, 60)]
        drawing.shape(gem, ember, joint=2.0)
        drawing.fill([(63.5, 51.5), (76.5, 60.5), (63.5, 64.5), (50.5, 60.5)], ember_hi)
        drawing.fill([(50.5, 60.5), (63.5, 64.5), (74, 80.5), (63.5, 90.5), (50.5, 81)], ember)
        drawing.fill([(63.5, 64.5), (76.5, 60.5), (76.5, 81), (74, 80.5)], ember_lo)
        drawing.stroke([(56, 59), (63.5, 55), (70, 59)], ivory, 1.7)
        drawing.fill([(33, 66), (40, 68), (40, 76), (33, 74)], green)
    return drawing.svg()


def energy_core(look=None):
    """Shared Ember Capacitor Core used in Portable Energy Cell, Wireless Terminal, and all 3 Energy Cubes.
    Crafted directly with an Ember Matrix Crystal (#ea4848), Copper, Rhevon, and Virelite Ceramic."""
    look = look or ENERGY_CORE_LOOK
    if look not in ENERGY_CORE_LOOKS:
        raise ValueError(f'Unknown Energy Core look: {look}')
    ember = hex_color(RGB['ember'])
    ember_hi = hex_color(lighten(RGB['ember'], .38))
    ember_lo = hex_color(scale(RGB['ember'], .64))
    ivory = hex_color(IVORY)
    virelite_hi = '#f0dbce'
    virelite = '#bc9fa0'
    virelite_lo = '#826b76'
    rhevon_hi = '#8f8285'
    rhevon = '#685862'
    rhevon_lo = '#392f3b'
    casing_lo, well = hex_color(SHADE), hex_color(WELL)
    cu_hi, cu, cu_lo = (hex_color(c) for c in (COPPER_LIGHT, COPPER, COPPER_DARK))

    drawing = Composition(.95, (0, 0))
    cu_grad = drawing.gradient('ec-cu', (22, 16), (106, 110), (cu_hi, cu, cu_lo))
    vir_grad = drawing.gradient('ec-vir', (20, 22), (104, 104), (virelite_hi, virelite, virelite_lo))
    rh_grad = drawing.gradient('ec-rh', (20, 20), (108, 108), (rhevon_hi, rhevon, rhevon_lo))

    if look == 'coil_core':
        # Modular angled Ember induction core: Copper end-caps, warm Virelite ceramic insulator rings,
        # Rhevon structural rails, and a large glowing faceted Ember crystal core (#ea4848 >= 380 px).
        # Upper-right Copper terminal cap + Virelite ring.
        drawing.shape([(76, 17), (94, 15), (112, 33), (110, 51), (95, 56), (72, 33)], cu_grad, joint=2.3)
        drawing.fill([(78, 18.5), (93.5, 16.8), (103, 26), (87, 29)], cu_hi)
        drawing.stroke([(82, 19), (94, 17.5), (108, 31.5)], ivory, 1.7)
        drawing.shape([(62, 23), (75, 15), (112, 52), (104, 65), (90, 62), (65, 37)], vir_grad, joint=2.2)
        drawing.fill([(64, 23.5), (75, 16.8), (88, 30), (77, 36.5)], virelite_hi)
        # Central dark Rhevon induction cradle holding the Ember core.
        drawing.shape([(26, 61), (63, 24), (103, 64), (66, 101)], rh_grad, joint=2.5)
        drawing.fill([(31, 61), (63, 29), (98, 64), (66, 96)], well)
        # Large faceted Ember Matrix Crystal core inside the coil bay (exact #ea4848 >= 380 px).
        gem = [(38, 62), (62, 38), (90, 66), (66, 90)]
        drawing.shape(gem, ember, joint=2.2)
        drawing.fill([(40, 62), (62, 40), (72, 50), (50, 72)], ember_hi)
        drawing.fill([(50, 72), (72, 50), (86, 64), (64, 86)], ember)
        drawing.fill([(64, 86), (86, 64), (88, 66), (66, 88)], ember_lo)
        drawing.stroke([(48, 61), (62, 47), (70, 55)], ivory, 1.9)
        # Twin Rhevon clamping bars framing the Ember crystal cleanly.
        drawing.shape([(41, 47), (48, 40), (87, 79), (80, 86)], rh_grad, joint=1.8)
        drawing.fill([(43, 46.5), (48, 41.5), (61, 54.5), (56, 59.5)], rhevon_hi)
        # Lower-left Virelite ceramic ring + Copper terminal cap.
        drawing.shape([(23, 62), (37, 65), (62, 90), (65, 104), (52, 112), (15, 75)], vir_grad, joint=2.2)
        drawing.fill([(25, 64), (36, 66.5), (49, 79.5), (38, 86)], virelite_hi)
        drawing.shape([(15, 76), (32, 73), (55, 96), (52, 112), (34, 112), (16, 94)], cu_grad, joint=2.3)
        drawing.fill([(17, 77.5), (31, 75), (40, 84), (26, 89)], cu_hi)
        drawing.stroke([(19, 78.5), (30.5, 76.5)], ivory, 1.6)

    elif look == 'capacitor_block':
        # Compact isometric armored capacitor block (miniature cousin of Energy Cube core).
        drawing.shape([(64, 14), (110, 38), (110, 90), (64, 114), (18, 90), (18, 38)], rh_grad, joint=2.6)
        drawing.fill([(64, 16), (107, 38.5), (64, 61), (21, 38.5)], rhevon_hi)
        drawing.fill([(20, 40), (63, 62), (63, 112), (20, 89)], rhevon)
        drawing.fill([(65, 62), (108, 40), (108, 89), (65, 112)], casing_lo)
        # Top Copper contact plate + Virelite ceramic corner collars.
        drawing.shape([(46, 29), (64, 20), (82, 29), (64, 38)], cu_grad, joint=1.9)
        drawing.stroke([(50, 29), (64, 22), (78, 29)], ivory, 1.5)
        for vx, vy in ((24, 41), (95, 41), (59, 98)):
            drawing.shape([(vx, vy), (vx + 9, vy - 4), (vx + 9, vy + 7), (vx, vy + 11)], vir_grad, joint=1.6)
        # Glowing vertical Ember charge cores on both front isometric faces (exact #ea4848 >= 380 px).
        drawing.shape([(29, 54), (54, 67), (54, 98), (29, 85)], well, joint=1.9)
        drawing.fill([(32, 57), (51, 67), (51, 94), (32, 84)], ember)
        drawing.fill([(32, 57), (51, 67), (51, 72), (32, 62)], ember_hi)
        drawing.shape([(74, 67), (99, 54), (99, 85), (74, 98)], well, joint=1.9)
        drawing.fill([(77, 67), (96, 57), (96, 84), (77, 94)], ember)
        drawing.fill([(77, 67), (96, 57), (96, 62), (77, 72)], ember_hi)

    else:
        # 'ring_core': Octagonal toroidal Copper-and-Virelite induction core around a glowing Ember crystal.
        oct_outer = [(64 + 48 * math.cos(math.pi / 8 + i * math.pi / 4),
                      64 + 48 * math.sin(math.pi / 8 + i * math.pi / 4)) for i in range(8)]
        drawing.shape(oct_outer, rh_grad, joint=2.6)
        oct_vir = [(64 + 38 * math.cos(math.pi / 8 + i * math.pi / 4),
                    64 + 38 * math.sin(math.pi / 8 + i * math.pi / 4)) for i in range(8)]
        drawing.shape(oct_vir, vir_grad, joint=2.2)
        # Four Copper cardinal coil wraps.
        for cx, cy, w, h in ((54, 14, 20, 16), (54, 98, 20, 16), (14, 54, 16, 20), (98, 54, 16, 20)):
            drawing.shape([(cx, cy), (cx + w, cy), (cx + w, cy + h), (cx, cy + h)], cu_grad, joint=1.9)
        oct_well = [(64 + 26 * math.cos(math.pi / 8 + i * math.pi / 4),
                     64 + 26 * math.sin(math.pi / 8 + i * math.pi / 4)) for i in range(8)]
        drawing.shape(oct_well, well, joint=2.1)
        gem = [(64, 40), (85, 52), (85, 76), (64, 88), (43, 76), (43, 52)]
        drawing.shape(gem, ember, joint=2.0)
        drawing.fill([(64, 41.5), (83.5, 53), (64, 58), (44.5, 53)], ember_hi)
        drawing.fill([(44.5, 53), (64, 58), (80, 75), (64, 86.5), (44.5, 75)], ember)
        drawing.fill([(64, 58), (83.5, 53), (83.5, 75), (80, 75)], ember_lo)
        drawing.stroke([(54, 52), (64, 46), (73, 52)], ivory, 1.8)
    return drawing.svg()


def pressurized_canister(look=None):
    """Pressurized Chemical Canister: portable Virelite-and-Rhevon reinforced containment vessel with a copper
    shutoff valve assembly and a recessed Mint Matrix Crystal sight-gauge core (#57cddb)."""
    look = look or CANISTER_LOOK
    if look not in CANISTER_LOOKS:
        raise ValueError(f'Unknown Pressurized Canister look: {look}')
    mint = hex_color(RGB['mint'])
    mint_hi = hex_color(lighten(RGB['mint'], .38))
    mint_lo = hex_color(scale(RGB['mint'], .66))
    green = hex_color(LED['green'])
    light, steel, shade, deep = (hex_color(c) for c in (TRIM, STEEL, STEEL_SHADE, STEEL_DEEP))
    casing_hi, casing, casing_lo, well = (hex_color(c) for c in (HIGHLIGHT, BASE, SHADE, WELL))
    port_hi, port = hex_color(PORT_LIGHT), hex_color(PORT_METAL)
    cu_hi, cu, cu_lo = (hex_color(c) for c in (COPPER_LIGHT, COPPER, COPPER_DARK))

    drawing = Composition(.95, (0, 0))
    chassis_grad = drawing.gradient('pc-chassis', (18, 24), (104, 108), (port_hi, port, casing, casing_lo))
    steel_grad = drawing.gradient('pc-steel', (22, 20), (102, 100), (light, steel, shade, deep))
    cu_grad = drawing.gradient('pc-cu', (70, 12), (112, 46), (cu_hi, cu, cu_lo))

    if look == 'valved_cylinder':
        # Heavy lower-left Rhevon base foot & docking skirt.
        base_cap = [(13, 76), (22, 67), (54, 99), (45, 108), (29, 109), (14, 94)]
        drawing.shape(base_cap, steel_grad, joint=2.3)
        drawing.fill([(15, 76), (22, 69), (35, 82), (26, 89)], light)
        drawing.fill([(36, 95), (52, 99), (44.5, 106.5), (29.5, 107.5)], deep)

        # Upper-right steel valve boss, brass discharge nozzle & Copper shutoff handwheel.
        drawing.shape([(94, 34), (105, 27), (113, 35), (102, 44)], cu_grad, joint=2.0)
        drawing.fill([(104, 31), (110, 35), (105, 40), (99, 36)], well)
        drawing.shape([(71, 27), (82, 16), (103, 37), (92, 48)], steel_grad, joint=2.2)
        wheel = [(75, 16), (92, 11), (111, 24), (112, 34), (96, 39), (77, 26)]
        drawing.shape(wheel, cu_grad, joint=2.3)
        drawing.fill([(82, 18.5), (91, 15.5), (96, 19.5), (87, 22.5)], well)
        drawing.fill([(94, 25.5), (104, 28.5), (99, 33.5), (89, 30.5)], well)
        drawing.stroke([(78, 16.5), (92, 12.5), (108, 23.5)], cu_hi, 2.0)
        drawing.fill([(89, 21.5), (94, 19.5), (98, 23.5), (93, 26.5)], light)

        # Angled three-quarter graphite & ceramic pressure cylinder body.
        cylinder = [(20, 69), (65, 24), (98, 57), (53, 102)]
        drawing.shape(cylinder, chassis_grad, joint=2.6)
        drawing.fill([(22.5, 68), (65, 25.5), (76, 36.5), (33.5, 79)], port_hi)
        drawing.fill([(33.5, 79), (76, 36.5), (88, 48.5), (45.5, 91)], casing)
        drawing.fill([(45.5, 91), (88, 48.5), (96.5, 57), (54, 99.5)], casing_lo)
        drawing.stroke([(24, 67.5), (65, 26.5)], light, 1.8)

        # Two Rhevon steel reinforcement collars wrapping across the vessel.
        for x0, y0 in ((25, 62), (55, 32)):
            collar = [(x0, y0), (x0 + 8, y0 - 8), (x0 + 43, y0 + 27), (x0 + 35, y0 + 35)]
            drawing.shape(collar, steel_grad, joint=2.1)
            drawing.fill([(x0 + 1.5, y0 - .5), (x0 + 8, y0 - 7), (x0 + 19, y0 + 4), (x0 + 12.5, y0 + 10.5)], light)
            drawing.fill([(x0 + 29, y0 + 14), (x0 + 41.5, y0 + 26.5), (x0 + 35, y0 + 33), (x0 + 22.5, y0 + 20.5)], deep)
        drawing.fill([(66, 35), (71, 30), (76, 35), (71, 40)], green)

        # Recessed Mint Matrix Crystal sight-gauge core (exact #57cddb >= 300 px).
        drawing.shape([(36, 57), (55, 38), (83, 66), (64, 85)], well, joint=2.1)
        gem = [(40, 57), (55, 42), (79, 66), (64, 81)]
        drawing.shape(gem, mint, joint=2.0)
        drawing.fill([(41.5, 56.5), (55, 43), (61, 49), (47.5, 62.5)], mint_hi)
        drawing.fill([(47.5, 62.5), (61, 49), (75, 63), (61.5, 76.5)], mint)
        drawing.fill([(61.5, 76.5), (75, 63), (77.5, 66), (64, 79.5)], mint_lo)
        for step in (0, 6, 12):
            tx, ty = 43 + step, 68 + step
            drawing.stroke([(tx, ty), (tx + 3.5, ty - 3.5)], steel, 1.5)

    elif look == 'twin_gauge':
        # Dual-chamber industrial gas/liquid manifold flask with copper bridge valve.
        drawing.shape([(14, 68), (58, 24), (76, 42), (32, 86)], chassis_grad, joint=2.4)
        drawing.fill([(16.5, 67.5), (58, 26), (66, 34), (24.5, 75.5)], port_hi)
        drawing.fill([(24.5, 75.5), (66, 34), (74, 42), (32.5, 83.5)], casing)

        drawing.shape([(35, 89), (79, 45), (97, 63), (53, 107)], chassis_grad, joint=2.4)
        drawing.fill([(37.5, 88.5), (79, 47), (88, 56), (46.5, 97.5)], casing)
        drawing.fill([(46.5, 97.5), (88, 56), (95.5, 63.5), (54, 105)], casing_lo)

        # Bottom-left & upper-right steel manifold yokes joining both chambers.
        drawing.shape([(13, 75), (22, 66), (62, 106), (51, 113), (32, 108), (15, 91)], steel_grad, joint=2.3)
        drawing.fill([(15, 75), (22, 68), (38, 84), (30, 91)], light)
        drawing.shape([(55, 25), (64, 16), (104, 56), (95, 65)], steel_grad, joint=2.3)
        drawing.stroke([(58, 24.5), (64, 18.5), (101, 55.5)], light, 1.8)

        # Copper cross-manifold bridge pipe & T-valve regulator cap.
        drawing.shape([(68, 22), (78, 13), (112, 47), (102, 56)], cu_grad, joint=2.2)
        drawing.stroke([(71, 21.5), (78, 15), (109, 46)], cu_hi, 1.9)
        drawing.shape([(84, 15), (98, 12), (114, 28), (106, 37), (90, 29)], cu_grad, joint=2.2)
        drawing.stroke([(86, 15.5), (97.5, 13.5), (111, 27)], cu_hi, 1.8)
        drawing.fill([(94, 18), (99, 17), (104, 22), (99, 24)], light)

        # Central recessed Mint sight window bridging the manifold frame (exact #57cddb >= 300 px).
        drawing.shape([(33, 60), (54, 39), (85, 70), (64, 91)], well, joint=2.2)
        gem = [(37, 60), (54, 43), (81, 70), (64, 87)]
        drawing.shape(gem, mint, joint=2.0)
        drawing.fill([(39, 59.5), (54, 44.5), (60.5, 51), (45.5, 66)], mint_hi)
        drawing.fill([(45.5, 66), (60.5, 51), (76.5, 67), (61.5, 82)], mint)
        drawing.fill([(61.5, 82), (76.5, 67), (79.5, 70), (64, 85.5)], mint_lo)
        drawing.stroke([(49, 73), (68, 54)], steel, 2.0)

    else:
        # 'ribbed_flask': Virelite-ceramic ribbed pressure vessel with heavy collar clamp & Mint core window.
        flask = [(16, 76), (58, 22), (104, 62), (62, 112), (32, 108), (15, 92)]
        drawing.shape(flask, chassis_grad, joint=2.5)
        drawing.fill([(18.5, 75.5), (58, 24.5), (72, 36.5), (31, 86.5)], port_hi)
        drawing.fill([(31, 86.5), (72, 36.5), (89, 51), (47, 100)], casing)
        drawing.fill([(47, 100), (89, 51), (102, 62.5), (61.5, 110)], casing_lo)

        # External Virelite-ceramic / steel armor ribs wrapping the flask.
        for rx0, ry0, dx, dy in ((19, 75, 45, 39), (49, 36, 44, 39)):
            rib = [(rx0, ry0), (rx0 + 8, ry0 - 9), (rx0 + 8 + dx, ry0 - 9 + dy), (rx0 + dx, ry0 + dy)]
            drawing.shape(rib, steel_grad, joint=2.1)
            drawing.fill([(rx0 + 1.5, ry0 - .5), (rx0 + 8, ry0 - 7.5), (rx0 + 21, ry0 + 3.5), (rx0 + 14.5, ry0 + 10.5)], light)
            drawing.fill([(rx0 + dx - 11, ry0 + dy - 16), (rx0 + dx + 6.5, ry0 + dy - 8.5), (rx0 + dx, ry0 + dy - 1.5), (rx0 + dx - 16, ry0 + dy - 10)], deep)

        # Heavy bolted neck collar clamp & Copper pressure-relief valve cap.
        drawing.shape([(62, 24), (76, 13), (110, 43), (97, 56)], steel_grad, joint=2.3)
        drawing.stroke([(65, 23.5), (76, 15), (107, 42.5)], light, 1.9)
        drawing.shape([(79, 15), (95, 12), (113, 28), (104, 39), (86, 26)], cu_grad, joint=2.2)
        drawing.stroke([(81, 15.5), (94.5, 13.5), (110, 27.5)], cu_hi, 1.9)
        drawing.fill([(90, 18.5), (96, 17.5), (101, 22), (95, 24.5)], light)

        # Central armored viewport with Mint Matrix Crystal core window (exact #57cddb >= 300 px).
        drawing.shape([(31, 63), (54, 40), (85, 67), (62, 90)], steel_grad, joint=2.2)
        drawing.fill([(35, 63), (54, 44), (81, 67.5), (62, 86.5)], well)
        gem = [(38, 63), (54, 47), (78, 68), (62, 84)]
        drawing.shape(gem, mint, joint=1.9)
        drawing.fill([(39.5, 62.5), (54, 48), (60.5, 53.5), (46, 68)], mint_hi)
        drawing.fill([(46, 68), (60.5, 53.5), (74.5, 65.5), (60, 80)], mint)
        drawing.fill([(60, 80), (74.5, 65.5), (76.5, 68), (62, 82.5)], mint_lo)
    return drawing.svg()


def spectrometer_lens():
    """Early field spectrometer optic: graphite & steel bezel with a faceted Ice Matrix Crystal prism core.
    Matches the Discovery Lens silhouette so its later upgrade path reads clearly, while carrying the exact
    Ice crystal hue (#d7d1bc) from its recipe and no Primal hues."""
    ice_rgb = RGB['ice']
    ice_hi = hex_color(lighten(ice_rgb, .38))
    ice = hex_color(ice_rgb)
    ice_mid = hex_color(scale(ice_rgb, .80))
    ice_lo = hex_color(scale(ice_rgb, .52))
    ice_deep = hex_color(scale(ice_rgb, .28))
    ink = hex_color(SEAM)
    well = hex_color(WELL)
    trim = hex_color(TRIM)
    steel = hex_color(STEEL)
    steel_sh = hex_color(STEEL_SHADE)
    steel_dp = hex_color(STEEL_DEEP)
    base = hex_color(BASE)
    hi = hex_color(HIGHLIGHT)
    shade = hex_color(SHADE)
    port_lt = hex_color(PORT_LIGHT)
    port_mt = hex_color(PORT_METAL)
    cu = hex_color(COPPER)
    cu_hi = hex_color(COPPER_LIGHT)
    tilt = 'transform="rotate(-18 60 58)"'

    defs = [
        f'<linearGradient id="sl-graphite" x1="0%" y1="0%" x2="100%" y2="100%">'
        f'<stop offset="0%" stop-color="{port_lt}"/>'
        f'<stop offset="32%" stop-color="{port_mt}"/>'
        f'<stop offset="68%" stop-color="{hi}"/>'
        f'<stop offset="100%" stop-color="{base}"/></linearGradient>',
        f'<linearGradient id="sl-wall" x1="0%" y1="0%" x2="100%" y2="100%">'
        f'<stop offset="0%" stop-color="{hi}"/>'
        f'<stop offset="100%" stop-color="{shade}"/></linearGradient>',
        f'<linearGradient id="sl-steel" x1="0%" y1="0%" x2="100%" y2="100%">'
        f'<stop offset="0%" stop-color="{trim}"/>'
        f'<stop offset="48%" stop-color="{steel}"/>'
        f'<stop offset="100%" stop-color="{steel_sh}"/></linearGradient>',
        f'<radialGradient id="sl-glass" cx=".44" cy=".42" r=".64">'
        f'<stop offset="0%" stop-color="{ice_hi}"/>'
        f'<stop offset="38%" stop-color="{ice_mid}"/>'
        f'<stop offset="76%" stop-color="{steel_dp}"/>'
        f'<stop offset="100%" stop-color="{well}"/></radialGradient>',
        f'<clipPath id="sl-pane"><ellipse cx="60" cy="58" rx="28" ry="26.5" {tilt}/></clipPath>',
    ]
    clamps = ''.join(
        f'<rect x="-5" y="-39.5" width="10" height="11" rx="2" transform="translate(60 58) rotate({angle})" '
        f'fill="url(#sl-steel)" stroke="{ink}" stroke-width="2"/>' for angle in (-58, 62, 182))
    ticks = ''.join(
        f'<line x1="60" y1="17" x2="60" y2="21" transform="rotate({angle} 60 58)" stroke="{trim}" '
        f'stroke-width="1.5" stroke-linecap="round" opacity=".78"/>' for angle in range(-128, 40, 14))
    parts = [
        # Steel mounting lug with copper contact collar (from its Control Circuit) and bore hole.
        f'<rect x="-9" y="36" width="18" height="30" rx="5" transform="translate(64 62) rotate(-45)" '
        f'fill="url(#sl-steel)" stroke="{ink}" stroke-width="5"/>',
        f'<rect x="-8" y="38" width="16" height="6" rx="1.5" transform="translate(64 62) rotate(-45)" '
        f'fill="{cu}" stroke="{ink}" stroke-width="1.6"/>',
        f'<line x1="-6" y1="39.5" x2="6" y2="39.5" transform="translate(64 62) rotate(-45)" '
        f'stroke="{cu_hi}" stroke-width="1.4" stroke-linecap="round"/>',
        f'<circle cx="104.5" cy="102.5" r="3.6" fill="{well}" stroke="{ink}" stroke-width="1.2"/>',
        # Three-quarter graphite housing depth and face.
        f'<ellipse cx="67" cy="67" rx="44" ry="42" {tilt} fill="url(#sl-wall)" stroke="{ink}" stroke-width="5"/>',
        f'<ellipse cx="60" cy="58" rx="44" ry="42" {tilt} fill="url(#sl-graphite)" stroke="{ink}" stroke-width="5"/>',
        f'<ellipse cx="60" cy="58" rx="40.6" ry="38.6" {tilt} fill="none" stroke="{trim}" stroke-width="1.6" '
        'stroke-dasharray="118 400" stroke-dashoffset="-128" stroke-linecap="round" opacity=".8"/>',
        f'<g>{ticks}</g>',
        f'<ellipse cx="60" cy="58" rx="34.5" ry="32.5" {tilt} fill="url(#sl-steel)" stroke="{ink}" stroke-width="2.6"/>',
        f'<ellipse cx="60" cy="58" rx="29.5" ry="28" {tilt} fill="{well}" stroke="{ink}" stroke-width="1.6"/>',
        f'<ellipse cx="60" cy="58" rx="28" ry="26.5" {tilt} fill="url(#sl-glass)"/>',
        '<g clip-path="url(#sl-pane)">',
        # Analytical spectrometer reticle ring and axis marks inside the lens chamber.
        f'<circle cx="60" cy="58" r="21" fill="none" stroke="{trim}" stroke-width="1.2" opacity=".45"/>',
        f'<line x1="33" y1="58" x2="43" y2="58" stroke="{trim}" stroke-width="1.4" opacity=".55"/>',
        f'<line x1="77" y1="58" x2="87" y2="58" stroke="{trim}" stroke-width="1.4" opacity=".55"/>',
        f'<line x1="60" y1="32" x2="60" y2="41" stroke="{trim}" stroke-width="1.4" opacity=".55"/>',
        f'<line x1="60" y1="75" x2="60" y2="84" stroke="{trim}" stroke-width="1.4" opacity=".55"/>',
        # Faceted Ice Matrix Crystal prism core carrying large flat facets in the exact #d7d1bc Ice hue.
        f'<polygon points="60,38 75,51 73,70 59,79 45,67 46,49" fill="{ice}" stroke="{ice_deep}" stroke-width="2.2" stroke-linejoin="round"/>',
        f'<polygon points="60,38 75,51 60,55 46,49" fill="{ice_hi}"/>',
        f'<polygon points="46,49 60,55 59,79 45,67" fill="{ice}"/>',
        f'<polygon points="60,55 75,51 73,70 59,79" fill="{ice}"/>',
        f'<polygon points="75,51 73,70 67,67 68,54" fill="{ice_lo}"/>',
        f'<polygon points="52,50 60,53 59,66 51,62" fill="{ice}"/>',
        # Glass specular reflection arcs.
        '<path d="M38 48 Q44 33 60 31 Q48 37 43 51 Z" fill="#ffffff" opacity=".75"/>',
        '<path d="M74 82 Q82 77 85 67 Q84 78 77 84 Z" fill="#ffffff" opacity=".32"/>',
        '</g>',
        f'<g>{clamps}</g>',
    ]
    return ('<svg xmlns="http://www.w3.org/2000/svg" width="128" height="128" viewBox="0 0 128 128">\n<defs>\n'
            + '\n'.join(defs) + '\n</defs>\n' + '\n'.join(parts) + '\n</svg>\n')


def bore_core():
    """Deep-Core Extractor drill/bore head: heavy Rhevon/Steel drive collar, Copper torque ring,
    armored spiral flutes, and faceted Diamond-Lattice cutting teeth. No crystal hue."""
    ivory = hex_color(IVORY)
    light, steel, shade, deep = (hex_color(c) for c in (TRIM, STEEL, STEEL_SHADE, STEEL_DEEP))
    casing_hi, casing, casing_lo, well = (hex_color(c) for c in (HIGHLIGHT, BASE, SHADE, WELL))
    cu_hi, cu, cu_lo = (hex_color(c) for c in (COPPER_LIGHT, COPPER, COPPER_DARK))
    dia_hi, dia, dia_lo = '#c2f0f6', '#72c8db', '#3f8498'
    rh_hi, rh, rh_lo = '#8f8285', '#685862', '#392f3b'

    drawing = Composition(.95, (0, 0))
    steel_grad = drawing.gradient('bc-steel', (68, 16), (114, 58), (light, steel, shade, deep))
    cu_grad = drawing.gradient('bc-cu', (56, 20), (104, 68), (cu_hi, cu, cu_lo))
    rh_grad = drawing.gradient('bc-rh', (20, 44), (92, 108), (rh_hi, rh, rh_lo))
    dia_grad = drawing.gradient('bc-dia', (14, 72), (76, 114), (dia_hi, dia, dia_lo))

    # Upper-right machined Steel drive shank and hexagonal mounting boss.
    drawing.shape([(78, 14), (95, 13), (114, 32), (113, 49), (98, 56), (72, 30)], steel_grad, joint=2.3)
    drawing.fill([(80, 15.5), (94.5, 14.5), (105, 25), (90, 28)], light)
    drawing.stroke([(82, 16.5), (94.5, 15.5), (110, 31)], ivory, 1.7)
    drawing.fill([(89, 25), (98, 22), (104, 28), (101, 37), (92, 40), (86, 34)], well)
    # Heavy Copper torque-coupling collar.
    drawing.shape([(64, 24), (77, 17), (111, 51), (104, 64), (88, 60), (68, 40)], cu_grad, joint=2.2)
    drawing.fill([(66, 24.5), (77, 19), (90, 32), (79, 38)], cu_hi)
    drawing.stroke([(69, 25), (77, 20.5), (107, 50.5)], ivory, 1.5)
    # Tapered armored Rhevon/Graphite helical drill cone pointing down-left.
    cone = [(15, 112), (24, 74), (62, 30), (98, 66), (54, 104)]
    drawing.shape(cone, rh_grad, joint=2.6)
    drawing.fill([(25.5, 74.5), (62, 32.5), (78, 48.5), (38, 87)], casing_hi)
    drawing.fill([(38, 87), (78, 48.5), (95.5, 66), (53.5, 102.5)], rh_lo)
    # Three diagonal helical steel cutting lands + recessed flute channels.
    for x0, y0, x1, y1, w in ((54, 42, 86, 74, 8), (38, 59, 69, 90, 7.5), (24, 76, 51, 103, 6.5)):
        band = [(x0, y0), (x0 + w, y0 - w), (x1 + w, y1 - w), (x1, y1)]
        drawing.shape(band, steel_grad, joint=1.8)
        drawing.fill([(x0 + 1, y0 - .5), (x0 + w, y0 - w + .5), (x0 + w + 12, y0 - w + 12.5), (x0 + 13, y0 + 11.5)], light)
        drawing.stroke([(x0 + 2, y0 + 1), (x1 - 2, y1 - 3)], well, 2.2)
    # Gleaming faceted Diamond-Lattice drill tip & outer cutting teeth.
    tip = [(14, 113), (22, 85), (43, 106)]
    drawing.shape(tip, dia_grad, joint=2.2)
    drawing.fill([(15.8, 111.2), (22.5, 87.5), (32, 97)], dia_hi)
    drawing.stroke([(18, 108), (24, 91)], ivory, 1.6)
    for tx, ty in ((46, 48), (32, 65), (66, 86), (80, 70)):
        drawing.shape([(tx - 4.5, ty), (tx, ty - 4.5), (tx + 4.5, ty), (tx, ty + 4.5)], dia_grad, joint=1.4)
        drawing.fill([(tx - 3.0, ty), (tx, ty - 3.0), (tx + 1.5, ty - 1.5), (tx - 1.5, ty + 1.5)], dia_hi)
    return drawing.svg()


def extraction_focus_upgrade(frame=0, total_frames=16):
    """16-frame animated Extraction Focus Upgrade on the shared upgrade cartridge chassis."""
    return technical_sprites.extraction_focus_upgrade_drawing(frame=frame, total_frames=total_frames).svg()


def mass_compression_upgrade(frame=0, total_frames=16):
    """16-frame animated Mass Compression Upgrade on the shared upgrade cartridge chassis."""
    return technical_sprites.mass_compression_upgrade_drawing(frame=frame, total_frames=total_frames).svg()


def particle_resonator(frame=0, total_frames=16):
    """16-frame animated Particle Resonator: octagonal Netherite/Copper accelerator toroid with
    orbiting Violet (#b381e8) flux prisms and a breathing Ember (#ea4848) fusion core.
    Holds >= 220 exact Violet and >= 220 exact Ember pixels in every frame."""
    phase = 2.0 * math.pi * (frame % total_frames) / total_frames
    pulse = 0.5 + 0.5 * math.sin(phase)
    violet = hex_color(RGB['violet'])
    violet_hi = hex_color(lighten(RGB['violet'], .38))
    violet_lo = hex_color(scale(RGB['violet'], .62))
    ember = hex_color(RGB['ember'])
    ember_hi = hex_color(lighten(RGB['ember'], .42))
    ember_lo = hex_color(scale(RGB['ember'], .62))
    ivory = hex_color(IVORY)
    light, steel, shade, deep = (hex_color(c) for c in (TRIM, STEEL, STEEL_SHADE, STEEL_DEEP))
    well = hex_color(WELL)
    cu_hi, cu, cu_lo = (hex_color(c) for c in (COPPER_LIGHT, COPPER, COPPER_DARK))
    neth_hi, neth, neth_lo = '#6e5e68', '#443741', '#231b24'

    drawing = Composition(.95, (0, 0))
    neth_grad = drawing.gradient('pr-neth', (16, 16), (112, 112), (neth_hi, neth, neth_lo))
    steel_grad = drawing.gradient('pr-steel', (18, 18), (110, 110), (light, steel, shade, deep))
    cu_grad = drawing.gradient('pr-cu', (16, 16), (112, 112), (cu_hi, cu, cu_lo))

    # Outer octagonal armored Netherite accelerator ring.
    oct_outer = [(64 + 50 * math.cos(math.pi / 8 + i * math.pi / 4),
                  64 + 50 * math.sin(math.pi / 8 + i * math.pi / 4)) for i in range(8)]
    drawing.shape(oct_outer, neth_grad, joint=2.6)
    drawing.stroke([oct_outer[5], oct_outer[6], oct_outer[7], oct_outer[0]], neth_hi, 2.0)

    # Inner machined steel magnetic stator collar.
    oct_mid = [(64 + 41 * math.cos(math.pi / 8 + i * math.pi / 4),
                64 + 41 * math.sin(math.pi / 8 + i * math.pi / 4)) for i in range(8)]
    drawing.shape(oct_mid, steel_grad, joint=2.2)

    # Four cardinal Copper induction clamps with sequentially energized charge strips.
    clamps = (
        (54, 11, 20, 15, 0),   # top
        (102, 54, 15, 20, 1),  # right
        (54, 102, 20, 15, 2),  # bottom
        (11, 54, 15, 20, 3),   # left
    )
    for cx, cy, w, h, idx in clamps:
        drawing.shape([(cx, cy), (cx + w, cy), (cx + w, cy + h), (cx, cy + h)], cu_grad, joint=1.9)
        charge = 0.5 + 0.5 * math.sin(phase - idx * math.pi / 2.0)
        pip_col = ivory if charge > 0.72 else (violet_hi if charge > 0.35 else cu_hi)
        drawing.fill([(cx + 4, cy + 4), (cx + w - 4, cy + 4), (cx + w - 4, cy + h - 4), (cx + 4, cy + h - 4)], pip_col)

    # Deep dark containment chamber well.
    oct_well = [(64 + 33 * math.cos(math.pi / 8 + i * math.pi / 4),
                 64 + 33 * math.sin(math.pi / 8 + i * math.pi / 4)) for i in range(8)]
    drawing.shape(oct_well, well, joint=2.1)

    # Two opposing faceted Violet Matrix Crystal accelerator arcs (large exact #b381e8 facets >= 340 px).
    # Upper-left Violet prism
    drawing.shape([(34, 52), (46, 36), (62, 34), (56, 48), (44, 58)], violet, joint=1.8)
    drawing.fill([(36, 51), (46.5, 37.5), (59, 36), (48, 45)], violet_hi)
    drawing.fill([(36, 51), (48, 45), (55, 48), (44, 56.5)], violet)
    # Lower-right Violet prism
    drawing.shape([(94, 76), (82, 92), (66, 94), (72, 80), (84, 70)], violet, joint=1.8)
    drawing.fill([(83, 71.5), (92.5, 76.5), (81.5, 90.5), (68, 92.5), (73.5, 80.5)], violet)
    drawing.fill([(92.5, 76.5), (82, 90.5), (76, 91), (86, 78)], violet_lo)

    # Smoothly orbiting luminous Violet particle flux trail + two glowing motes inside the ring.
    for k in range(2):
        ang = phase + k * math.pi
        px, py = 64 + 25.5 * math.cos(ang), 64 + 25.5 * math.sin(ang)
        tx, ty = 64 + 25.5 * math.cos(ang - 0.42), 64 + 25.5 * math.sin(ang - 0.42)
        drawing.stroke([(tx, ty), (px, py)], violet_hi, 3.2)
        drawing.fill([(px - 3.6, py), (px, py - 3.6), (px + 3.6, py), (px, py + 3.6)], ivory)

    # Central breathing faceted Ember Matrix Crystal fusion core (large exact #ea4848 table >= 340 px).
    r = 16.5 + 1.8 * pulse
    core = [(64, 64 - r), (64 + r * .92, 64 - r * .36), (64 + r * .92, 64 + r * .36),
            (64, 64 + r), (64 - r * .92, 64 + r * .36), (64 - r * .92, 64 - r * .36)]
    drawing.shape(core, ember, joint=2.0)
    drawing.fill([core[0], core[1], (64, 64 - r * .18), core[5]], ember_hi)
    drawing.fill([core[5], (64, 64 - r * .18), core[2], core[3], core[4]], ember)
    drawing.fill([(64, 64 - r * .18), core[1], core[2], (64 + r * .55, 64 + r * .28)], ember_lo)
    # Pulsing white-hot ignition diamond inside the Ember core.
    ir = 4.2 + 2.4 * pulse
    drawing.fill([(64, 64 - ir), (64 + ir, 64), (64, 64 + ir), (64 - ir, 64)], '#ffffff' if pulse > 0.45 else ember_hi)
    return drawing.svg()


def _primal_spectrum_hex(place):
    stops = (PRIMAL_TEAL, PRIMAL_COOL, PRIMAL_BODY, PRIMAL_WARM, PRIMAL_GOLD)
    p = min(1.0, max(0.0, place)) * (len(stops) - 1)
    idx = min(int(p), len(stops) - 2)
    t = p - idx
    c = tuple(round(a + (b - a) * t) for a, b in zip(stops[idx], stops[idx + 1]))
    return hex_color(c)


def primal_matrix_core(frame=0, total_frames=16):
    """16-frame animated Primal Matrix Core: Netherite/Steel containment cage holding a levitating,
    smoothly cycling 5-stop Primal singularity prism with white-hot core and orbiting prismatic filaments.
    Pure Primal signature + neutral armor; no Matrix Crystal hues."""
    phase = 2.0 * math.pi * (frame % total_frames) / total_frames
    bob = 2.2 * math.sin(phase)
    wave = 0.5 + 0.5 * math.sin(phase)
    light, steel, shade, deep = (hex_color(c) for c in (TRIM, STEEL, STEEL_SHADE, STEEL_DEEP))
    neth_hi, neth, neth_lo = '#6e5e68', '#443741', '#231b24'
    void_col = hex_color(PRIMAL_VOID)
    core_col = hex_color(PRIMAL_CORE)
    soft_col = hex_color(PRIMAL_CORE_SOFT)
    deep_col = hex_color(PRIMAL_DEEP)

    # Smooth ping-pong spectrum drift across the 5 Primal stops (never jumps gold -> teal).
    s_top = 0.25 + 0.22 * math.sin(phase)
    s_mid = 0.50 + 0.28 * math.sin(phase - 0.9)
    s_low = 0.76 + 0.20 * math.sin(phase - 1.8)
    c_top, c_mid, c_low = _primal_spectrum_hex(s_top), _primal_spectrum_hex(s_mid), _primal_spectrum_hex(s_low)
    c_rim_a = _primal_spectrum_hex(0.5 - 0.45 * math.cos(phase))
    c_rim_b = _primal_spectrum_hex(0.5 + 0.45 * math.cos(phase))

    drawing = Composition(.95, (0, 0))
    neth_grad = drawing.gradient('pmc-neth', (16, 14), (112, 114), (neth_hi, neth, neth_lo))
    steel_grad = drawing.gradient('pmc-steel', (18, 16), (110, 112), (light, steel, shade, deep))
    prism_grad = drawing.gradient('pmc-prism', (36, 24 + bob), (92, 102 + bob), (c_top, c_mid, c_low))

    # Outer chamfered Netherite containment cradle.
    cage = [(44, 13), (84, 13), (115, 44), (115, 84), (84, 115), (44, 115), (13, 84), (13, 44)]
    drawing.shape(cage, neth_grad, joint=2.6)
    drawing.stroke([(16, 44), (44, 16), (84, 16)], neth_hi, 2.2)

    # Inner Primal Void containment aperture.
    chamber = [(49, 23), (79, 23), (105, 49), (105, 79), (79, 105), (49, 105), (23, 79), (23, 49)]
    drawing.shape(chamber, void_col, joint=2.1)

    # Prismatic containment rings inside the void chamber.
    ring_pts = [(64 + 34 * math.cos(i * math.pi / 4 + phase * .25),
                 64 + 34 * math.sin(i * math.pi / 4 + phase * .25)) for i in range(9)]
    drawing.stroke(ring_pts, c_rim_a, 2.2)

    # Four armored Steel corner stabilizer prongs clutching the aperture.
    prongs = (
        [(16, 16), (40, 16), (46, 30), (30, 46), (16, 40)],
        [(112, 16), (112, 40), (98, 46), (82, 30), (88, 16)],
        [(112, 112), (88, 112), (82, 98), (98, 82), (112, 88)],
        [(16, 112), (16, 88), (30, 82), (46, 98), (40, 112)],
    )
    for idx, prong in enumerate(prongs):
        drawing.shape(prong, steel_grad, joint=2.0)
        cx = sum(p[0] for p in prong) / len(prong)
        cy = sum(p[1] for p in prong) / len(prong)
        tip_col = c_rim_a if idx % 2 == 0 else c_rim_b
        drawing.fill([(cx - 3.5, cy), (cx, cy - 3.5), (cx + 3.5, cy), (cx, cy + 3.5)], tip_col)

    # Levitating faceted double-terminated Primal Singularity Prism.
    cy = 64.0 + bob
    apex = (64.0, cy - 36.0)
    base = (64.0, cy + 36.0)
    left_u, mid_l, mid_r, right_u = (36.0, cy - 11.0), (54.0, cy - 5.0), (76.0, cy - 7.0), (92.0, cy - 11.0)
    left_d, low_l, low_r, right_d = (36.0, cy + 11.0), (54.0, cy + 17.0), (76.0, cy + 15.0), (92.0, cy + 11.0)
    prism = [apex, right_u, right_d, base, left_d, left_u]
    drawing.shape(prism, prism_grad, joint=2.2)
    # Lit upper-left facets (cool/soft glow), central spectrum body, shaded ultraviolet lower-right facets.
    drawing.fill([apex, left_u, mid_l], soft_col)
    drawing.fill([apex, mid_l, mid_r], c_top)
    drawing.fill([left_u, mid_l, low_l, left_d], c_top)
    drawing.fill([mid_l, mid_r, low_r, low_l], c_mid)
    drawing.fill([mid_r, right_u, right_d, low_r], c_low)
    drawing.fill([low_l, low_r, base], deep_col)
    drawing.fill([low_r, right_d, base], deep_col)
    # White-hot breathing singularity core inside the prism.
    cw = 6.5 + 2.8 * wave
    ch = 13.5 + 3.8 * wave
    drawing.fill([(64, cy - ch), (64 + cw, cy), (64, cy + ch), (64 - cw, cy)], soft_col)
    drawing.fill([(64, cy - ch * .65), (64 + cw * .58, cy), (64, cy + ch * .65), (64 - cw * .58, cy)], core_col)
    drawing.stroke([apex, mid_l, low_l, base], core_col, 1.5)

    # Two orbiting prismatic singularity motes looping smoothly around the crystal.
    for k in range(2):
        ang = phase + k * math.pi
        mx = 64 + 31.0 * math.cos(ang)
        my = cy + 16.0 * math.sin(ang)
        mcol = c_rim_a if k == 0 else c_rim_b
        drawing.fill([(mx - 4.2, my), (mx, my - 4.2), (mx + 4.2, my), (mx, my + 4.2)], mcol)
        drawing.fill([(mx - 2.0, my), (mx, my - 2.0), (mx + 2.0, my), (mx, my + 2.0)], core_col)
    return drawing.svg()


def digest(content):
    return hashlib.sha256(content).hexdigest()


ALPHA_MODE = 'cutout'


def _render_animated_strip(frames_svg, path):
    import io
    import cairosvg
    from PIL import Image as PilImage
    strip = PilImage.new('RGBA', (128, 128 * len(frames_svg)))
    for idx, svg_bytes in enumerate(frames_svg):
        png_data = cairosvg.svg2png(bytestring=svg_bytes, output_width=128, output_height=128)
        frame_img = PilImage.open(io.BytesIO(png_data)).convert('RGBA')
        strip.paste(frame_img, (0, idx * 128))
    path.parent.mkdir(parents=True, exist_ok=True)
    strip.save(str(path), format='PNG')
    harden_png_file(path)
    strip_ancillary_chunks(path)


ANIMATED_ICONS = (
    ('extraction_focus_upgrade', extraction_focus_upgrade, 16, 2),
    ('particle_resonator', particle_resonator, 16, 2),
    ('primal_matrix_core', primal_matrix_core, 16, 2),
    ('mass_compression_upgrade', mass_compression_upgrade, 16, 2),
)


def generate(check=False):
    out = GeneratedFiles(ROOT, check)
    record = json.loads(RECORD.read_text()) if RECORD.is_file() else {}
    expected = {}
    for name, source in (('ice_matrix_crystal', ice()), ('pressure_module', pressure()), ('parallel_upgrade', parallel()),
                         ('matrix_cluster', cluster()),
                         ('matter_wrench', wrench(mode='ports')),
                         ('matter_wrench_rotate', wrench(mode='rotate')),
                         ('matter_wrench_dismantle', wrench(mode='dismantle')),
                         ('configuration_card', configuration_card()),
                         ('security_card', security_card(mode='public')),
                         ('security_card_trusted', security_card(mode='trusted')),
                         ('security_card_private', security_card(mode='private')),
                         ('wireless_booster', wireless_booster()),
                         ('dimensional_card', dimensional_card()),
                         ('anchor_upgrade', anchor_upgrade()),
                         ('wireless_matter_terminal', wireless_terminal()),
                         ('energy_core', energy_core()),
                         ('portable_energy_cell', portable_energy_cell()),
                         ('pressurized_canister', pressurized_canister()),
                         ('spectrometer_lens', spectrometer_lens()),
                         ('bore_core', bore_core()),
                         ('enrichment_upgrade', enrichment_upgrade())):
        source = source.encode()
        out.bytes(ART / (name + '.svg'), source)
        path = TEX / (name + '.png')
        old = record.get(name, {})
        if (old.get('svg') != digest(source) or old.get('alpha') != ALPHA_MODE
                or not path.is_file() or old.get('png') != digest(path.read_bytes())):
            if check:
                raise ValueError(f'Illustrated source or rendered PNG differs: {name}')
            import cairosvg
            cairosvg.svg2png(bytestring=source, write_to=str(path), output_width=128, output_height=128)
            harden_png_file(path, name=name)
            strip_ancillary_chunks(path)
        expected[name] = {'svg': digest(source), 'png': digest(path.read_bytes()), 'alpha': ALPHA_MODE}

    for name, builder, frames, frametime in ANIMATED_ICONS:
        frame_sources = [builder(frame=i, total_frames=frames).encode() for i in range(frames)]
        out.bytes(ART / (name + '.svg'), frame_sources[0])
        out.json(TEX / (name + '.png.mcmeta'), {'animation': {'frametime': frametime, 'interpolate': True}})
        combined_digest = digest(b'\n'.join(frame_sources))
        path = TEX / (name + '.png')
        old = record.get(name, {})
        if (old.get('svg') != combined_digest or old.get('frames') != frames or old.get('alpha') != ALPHA_MODE
                or not path.is_file() or old.get('png') != digest(path.read_bytes())):
            if check:
                raise ValueError(f'Animated illustrated source or rendered PNG differs: {name}')
            _render_animated_strip(frame_sources, path)
        expected[name] = {'svg': combined_digest, 'png': digest(path.read_bytes()), 'frames': frames, 'alpha': ALPHA_MODE}

    out.json(RECORD, expected)
    print(f"{'Verified' if check else 'Generated'} {len(expected)} illustrated icons ({technical_sprites.UPGRADE_CHASSIS_LOOK} upgrade "
          f"chassis, {MATRIX_CLUSTER_LOOK} Matrix Cluster, {WRENCH_LOOK} Matter Wrench, "
          f"{CONFIGURATION_CARD_LOOK} Configuration Card, {SECURITY_CARD_LOOK} Security Card, {WIRELESS_TERMINAL_LOOK} Wireless Terminal, "
          f"{ENERGY_CORE_LOOK} Energy Core, {PORTABLE_ENERGY_CELL_LOOK} Portable Energy Cell, "
          f"{CANISTER_LOOK} Pressurized Canister, {len(ANIMATED_ICONS)} animated 16-frame icons)")


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true')
    generate(parser.parse_args().check)
