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
import style_b_icons as sb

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
    """Opaque Ice Matrix Crystal in Style B (4.2 px contour, exact S5 Ice hue)."""
    return sb.matrix_crystal_svg(RGB['ice'], clear=False)


def matrix_crystal(hue_name=None):
    """Clear translucent Matrix Crystal (hue_name=None) or opaque coloured Matrix Crystal in Style B."""
    if hue_name is None:
        return sb.matrix_crystal_svg(clear=True)
    return sb.matrix_crystal_svg(RGB[hue_name], clear=False)


def virelite_ceramic():
    """Beveled hexagonal kiln-fired Virelite Ceramic slab in Style B."""
    return sb.virelite_ceramic_svg()


def speed_upgrade():
    """Speed Upgrade on the front-facing Style-B industrial plug-in module chassis."""
    return sb.module_blade_svg('speed_upgrade')


def efficiency_upgrade():
    """Efficiency Upgrade on the front-facing Style-B industrial plug-in module chassis."""
    return sb.module_blade_svg('efficiency_upgrade')


def pressure(look=None):
    """Pressure Module on the front-facing Style-B industrial plug-in module chassis."""
    return sb.module_blade_svg('pressure_module')


def parallel(look=None):
    """Parallel Upgrade on the front-facing Style-B industrial plug-in module chassis."""
    return sb.module_blade_svg('parallel_upgrade')


def enrichment_upgrade(look=None):
    """Enrichment Upgrade on the front-facing Style-B industrial plug-in module chassis (exact Copper hue)."""
    return sb.module_blade_svg('enrichment_upgrade')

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
        # Style-B faceted four-crystal grown cluster matching the single Matrix Crystals.
        return sb.matrix_cluster_svg(stand)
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
    """Universal Configuration Card: upright industrial smart-card with 5 copper edge pins and 6-side port schematic."""
    return sb.smart_card_svg('configuration_card', look=None if look in (None, 'smart_module') else look)


def security_card(look=None, mode='public'):
    """Dedicated Security Card on the upright industrial smart-card chassis with upright padlock emblem."""
    kind = {'public': 'security_card', 'trusted': 'security_card_trusted', 'private': 'security_card_private'}[mode]
    return sb.smart_card_svg(kind, look=None if look in (None, 'shield_key') else look)


def wireless_booster(look=None):
    """Wireless Booster on the front-facing Style-B industrial plug-in module chassis (exact Blue hue)."""
    return sb.module_blade_svg('wireless_booster')


def dimensional_card(look=None):
    """Dimensional Card on the upright industrial smart-card chassis with faceted Blue portal emblem."""
    return sb.smart_card_svg('dimensional_card', look=None if look in (None, 'smart_module') else look)


def anchor_upgrade(look=None):
    """Anchor Upgrade on the front-facing Style-B industrial plug-in module chassis (exact Blue hue)."""
    return sb.module_blade_svg('anchor_upgrade')


def wireless_terminal(look=None):
    """Handheld Wireless Matter Terminal: wide ruggedized field console with top whip antenna & Blue crystal cradle."""
    return sb.wireless_terminal_svg()


def portable_energy_cell(look=None, *, bars=0, auto_on=False, tier='basic'):
    """Portable Energy Cell with live 0..4 Ember charge bars, Auto-Charge LED, unified 1A tier trim and Style-B contour."""
    return sb.portable_energy_cell_svg(Composition, spots, bars=bars, auto_on=auto_on, tier=tier)


def energy_core(look=None):
    """Octagonal armored Energy Core with copper clamps and faceted Ember containment crystal."""
    return sb.energy_core_svg()


def pressurized_canister(look=None, *, level=0, locked=False, tier='basic'):
    """Armored industrial Pressurized Canister layer-0 body (0=empty, 1..4=climbing pressure LEDs, locked=hazard)."""
    return sb.pressurized_canister_body_svg(level=level, locked=locked, tier=tier)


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
    """Deep-Core Extractor helical auger drill bit with copper drive shank and hardened steel flutes (neutral S5)."""
    return sb.bore_core_svg()


def extraction_focus_upgrade(frame=0, total_frames=16):
    """16-frame animated Extraction Focus Upgrade on the Style-B industrial plug-in module chassis."""
    return sb.module_blade_svg('extraction_focus_upgrade', frame=frame, total_frames=total_frames)


def mass_compression_upgrade(frame=0, total_frames=16):
    """16-frame animated Mass Compression Upgrade on the Style-B industrial plug-in module chassis."""
    return sb.module_blade_svg('mass_compression_upgrade', frame=frame, total_frames=total_frames)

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
    static_items = [
        ('matrix_crystal', matrix_crystal()),
        *((f'{hue}_matrix_crystal', matrix_crystal(hue)) for hue in sorted(RGB)),
        ('matrix_cluster', cluster()),
        ('virelite_ceramic', virelite_ceramic()),
        ('speed_upgrade', speed_upgrade()),
        ('efficiency_upgrade', efficiency_upgrade()),
        ('pressure_module', pressure()),
        ('parallel_upgrade', parallel()),
        ('enrichment_upgrade', enrichment_upgrade()),
        ('wireless_booster', wireless_booster()),
        ('anchor_upgrade', anchor_upgrade()),
        ('matter_wrench', wrench(mode='ports')),
        ('matter_wrench_rotate', wrench(mode='rotate')),
        ('matter_wrench_dismantle', wrench(mode='dismantle')),
        ('configuration_card', configuration_card()),
        ('security_card', security_card(mode='public')),
        ('security_card_trusted', security_card(mode='trusted')),
        ('security_card_private', security_card(mode='private')),
        ('dimensional_card', dimensional_card()),
        ('wireless_matter_terminal', wireless_terminal()),
        ('energy_core', energy_core()),
        ('spectrometer_lens', spectrometer_lens()),
        ('bore_core', bore_core()),
        ('research_disk', sb.research_disk_svg()),
        ('platinum_catalyst', sb.catalyst_mesh_svg('platinum_catalyst')),
        ('nickel_catalyst', sb.catalyst_mesh_svg('nickel_catalyst')),
        # Portable Energy Cell (4 tiers) live charge levels (0..4) x Auto-Charge LED (off/on).
        *(entry
          for tier_key, prefix in (('basic', ''), ('reinforced', 'reinforced_'), ('resonant', 'resonant_'), ('primal', 'primal_'))
          for entry in (
              (f'{prefix}portable_energy_cell', portable_energy_cell(bars=0, auto_on=False, tier=tier_key)),
              (f'{prefix}portable_energy_cell_0_on', portable_energy_cell(bars=0, auto_on=True, tier=tier_key)),
              *((f'{prefix}portable_energy_cell_{bars}_{"on" if auto_on else "off"}',
                 portable_energy_cell(bars=bars, auto_on=auto_on, tier=tier_key))
                for bars in range(1, 5) for auto_on in (False, True)),
          )),
        # Pressurized Canister (4 tiers) armored body states + shared dynamic tint fill layers + glass overlay.
        *(entry
          for tier_key, prefix in (('basic', ''), ('reinforced', 'reinforced_'), ('resonant', 'resonant_'), ('primal', 'primal_'))
          for entry in (
              (f'{prefix}pressurized_canister', pressurized_canister(level=0, locked=False, tier=tier_key)),
              (f'{prefix}pressurized_canister_locked', pressurized_canister(level=4, locked=True, tier=tier_key)),
              *((f'{prefix}pressurized_canister_{level}', pressurized_canister(level=level, locked=False, tier=tier_key))
                for level in range(1, 5)),
          )),
        *((f'pressurized_canister_fill_{level}', sb.pressurized_canister_fill_svg(level)) for level in range(1, 5)),
        ('pressurized_canister_glass', sb.pressurized_canister_glass_svg()),
    ]
    for name, source in static_items:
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
