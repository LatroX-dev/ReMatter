"""Style-B illustrated SVG builders shared by tools/generate_illustrated_icons.py.

Every colour comes from tools/family_palette.py or tools/machine_palette.py, every opaque
icon wears a clean dark charcoal/material outer contour (~4.0-4.4 px at 128x128) with
consistent top-left lighting, and every crystal-crafted item carries its exact S5 recipe hue.
"""
from __future__ import annotations

import math

from family_palette import (
    BASE, CABLE_TIERS, COPPER, COPPER_DARK, COPPER_LIGHT, HIGHLIGHT, IVORY, LED,
    PORT_LIGHT, PORT_METAL, PRIMAL_BODY, PRIMAL_COOL, PRIMAL_CORE, PRIMAL_GOLD,
    PRIMAL_TEAL, PRIMAL_WARM, SEAM, SHADE, STEEL, STEEL_DEEP, STEEL_SHADE,
    TRIM, WELL, lighten, scale,
)
from machine_palette import RGB, hex_color

INK = '#161b22'

# Taste alternatives kept one-line switchable in generate_illustrated_icons.py.
SMART_CARD_LOOKS = ('upright_card', 'landscape_keycard')
SMART_CARD_LOOK = 'upright_card'

GEM_BODY = (
    (58.5, 14), (78, 19), (96, 36), (98, 79), (91, 98),
    (67, 113), (48, 111.5), (33.5, 97), (30, 49), (40, 30),
)


def _mix_rgb(a, b, t):
    return tuple(round(x + (y - x) * t) for x, y in zip(a, b))


def _outline_hex(rgb, tint=0.22):
    return hex_color(_mix_rgb((22, 26, 33), scale(rgb, 0.26), tint))


def _cool_rim_hex(rgb, strength=0.40):
    return hex_color(_mix_rgb(lighten(rgb, 0.25), (170, 202, 228), strength))


def _pts(coords):
    return ' '.join(f'{x:.2f},{y:.2f}' for x, y in coords)


def _svg(parts: list[str]) -> str:
    return '<svg xmlns="http://www.w3.org/2000/svg" width="128" height="128" viewBox="0 0 128 128">\n' + '\n'.join(parts) + '\n</svg>\n'


# ---------------------------------------------------------------------------
# 1. Matrix Crystals (9) & Matrix Cluster
# ---------------------------------------------------------------------------
def _crystal_parts(place, rgb, prefix, *, clear=False, contour_w=8.4):
    ink = '#202833' if clear else _outline_hex(rgb, 0.25)
    seam = '#3b4b5c' if clear else hex_color(scale(rgb, 0.44))

    def p(coords):
        return _pts([place(c) for c in coords])

    crown_left = ((30, 48.5), (40, 30), (58.5, 14), (62, 40), (50, 45))
    crown_right = ((58.5, 14), (78, 19), (96, 36), (96.5, 38), (72, 42), (62, 40))
    left_face = ((30, 48.5), (50, 45), (52, 82), (55, 105), (48, 111.5), (33.5, 97))
    table_face = ((50, 45), (62, 40), (72, 42), (76, 80), (69, 101), (55, 105), (52, 82))
    right_face = ((72, 42), (96.5, 38), (98, 79), (76, 80))
    lower_face = ((76, 80), (98, 79), (91, 98), (67, 113), (48, 111.5), (55, 105), (69, 101))
    spec_wedge = ((39.5, 31.5), (57.5, 16.5), (61.5, 20.5), (47, 36.5), (35, 45))
    spec_bar = ((52, 47.5), (56.5, 45.5), (57.5, 76), (54, 78))
    rim_reflect = ((89, 82), (94.5, 81), (89, 95.5), (71, 108.5), (68.5, 104.5), (84.5, 93.5))
    base_glint = ((48, 107.5), (56, 109), (66, 106), (68, 111), (49.5, 110))

    defs = []
    sil = [f'<polygon points="{p(GEM_BODY)}" fill="{"none" if clear else ink}" stroke="{ink}" stroke-width="{contour_w:.2f}" stroke-linejoin="round"/>']
    if clear:
        t_start, t_end = place((50, 42)), place((74, 102))
        defs.append(
            f'<linearGradient id="{prefix}-tbl" gradientUnits="userSpaceOnUse" x1="{t_start[0]:.1f}" y1="{t_start[1]:.1f}" x2="{t_end[0]:.1f}" y2="{t_end[1]:.1f}">'
            f'<stop offset="0" stop-color="#c8d8e2"/><stop offset="1" stop-color="#9cb0be"/></linearGradient>'
        )
        fg = [
            f'<polygon points="{p(crown_left)}" fill="#ffffff" fill-opacity="0.86"/>',
            f'<polygon points="{p(crown_right)}" fill="#eef5fa" fill-opacity="0.78"/>',
            f'<polygon points="{p(left_face)}" fill="#d8e6ef" fill-opacity="0.74"/>',
            f'<polygon points="{p(table_face)}" fill="url(#{prefix}-tbl)" fill-opacity="0.66"/>',
            f'<polygon points="{p(right_face)}" fill="#879dad" fill-opacity="0.72"/>',
            f'<polygon points="{p(lower_face)}" fill="#63788a" fill-opacity="0.78"/>',
            f'<polygon points="{p(spec_wedge)}" fill="#ffffff" fill-opacity="0.92"/>',
            f'<polygon points="{p(spec_bar)}" fill="#ffffff" fill-opacity="0.72"/>',
            f'<polygon points="{p(rim_reflect)}" fill="#e3f2ff" fill-opacity="0.82"/>',
        ]
    else:
        exact = hex_color(rgb)
        c_crown_hi = hex_color(lighten(rgb, 0.50))
        c_crown = hex_color(lighten(rgb, 0.24))
        c_left = hex_color(lighten(rgb, 0.08))
        c_table_lo = hex_color(scale(rgb, 0.90))
        c_right = hex_color(scale(rgb, 0.68))
        c_lower = hex_color(scale(rgb, 0.46))
        c_rim = _cool_rim_hex(rgb, 0.34)
        t_start, t_end = place((52, 44)), place((76, 104))
        defs.append(
            f'<linearGradient id="{prefix}-tbl" gradientUnits="userSpaceOnUse" x1="{t_start[0]:.1f}" y1="{t_start[1]:.1f}" x2="{t_end[0]:.1f}" y2="{t_end[1]:.1f}">'
            f'<stop offset="0" stop-color="{exact}"/><stop offset="0.72" stop-color="{exact}"/><stop offset="1" stop-color="{c_table_lo}"/></linearGradient>'
        )
        fg = [
            f'<polygon points="{p(crown_left)}" fill="{c_crown_hi}"/>',
            f'<polygon points="{p(crown_right)}" fill="{c_crown}"/>',
            f'<polygon points="{p(left_face)}" fill="{c_left}"/>',
            f'<polygon points="{p(table_face)}" fill="url(#{prefix}-tbl)"/>',
            f'<polygon points="{p(right_face)}" fill="{c_right}"/>',
            f'<polygon points="{p(lower_face)}" fill="{c_lower}"/>',
            f'<polygon points="{p(spec_wedge)}" fill="#ffffff" fill-opacity="0.62"/>',
            f'<polygon points="{p(spec_bar)}" fill="{c_crown_hi}" fill-opacity="0.70"/>',
            f'<polygon points="{p(rim_reflect)}" fill="{c_rim}" fill-opacity="0.50"/>',
            f'<polygon points="{p(base_glint)}" fill="{c_crown}" fill-opacity="0.52"/>',
        ]
    for line in (
        ((31, 48.5), (50, 45), (62, 40), (72, 42), (96, 38)),
        ((58.5, 15.5), (62, 40)),
        ((50, 45), (52, 82), (55, 105)),
        ((72, 42), (76, 80), (69, 101), (55, 105)),
        ((76, 80), (97, 79)),
    ):
        fg.append(f'<polyline points="{p(line)}" fill="none" stroke="{seam}" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" stroke-opacity="0.58"/>')
    fg.append(f'<polygon points="{p(GEM_BODY)}" fill="none" stroke="{ink}" stroke-width="3.0" stroke-linejoin="round"/>')
    return defs, sil, fg


def matrix_crystal_svg(rgb=(190, 204, 214), *, clear=False) -> str:
    defs, sil, fg = _crystal_parts(lambda c: c, rgb, 'c', clear=clear, contour_w=8.4)
    return _svg(['<defs>' + ''.join(defs) + '</defs>', *sil, *fg])


def matrix_cluster_svg(stand_fn) -> str:
    rgb = (182, 194, 204)
    all_defs, all_sil, all_fg = [], [], []

    def wrap(place_fn):
        return lambda spot: (64 + (place_fn(spot)[0] - 64) * 0.92 + 1, 64 + (place_fn(spot)[1] - 64) * 0.92 - 1)

    specs = (
        ('main', wrap(stand_fn(58, 108, .64, .80, turn=-6, stretch=16, point=.3))),
        ('right', wrap(stand_fn(74, 110, .52, .64, turn=32, stretch=8, point=.3))),
        ('left', wrap(stand_fn(51, 112, .50, .58, turn=-39, stretch=6, point=.3))),
        ('front', wrap(stand_fn(67, 120, .62, .46, turn=7))),
    )
    for name, pl in specs:
        d, s, f = _crystal_parts(pl, rgb, f'mc-{name}', clear=False, contour_w=8.6)
        all_defs.extend(d)
        all_sil.extend(s)
        all_fg.extend(f)
    return _svg(['<defs>' + ''.join(all_defs) + '</defs>', *all_sil, *all_fg])


# ---------------------------------------------------------------------------
# 2. Virelite Ceramic
# ---------------------------------------------------------------------------
def virelite_ceramic_svg() -> str:
    base = (212, 206, 192)
    ink = _outline_hex(base, 0.20)
    seam = '#5a5e63'
    hi2 = '#faf7ee'
    hi1 = '#eae4d4'
    mid = '#d6cfc0'
    sh1 = '#a4a199'
    sh2 = '#747678'
    rim = '#c7d4df'

    outer = ((14, 52), (50, 27), (95, 29), (114, 52), (114, 73), (78, 99), (33, 97), (14, 74))
    top_hex = ((18, 52), (51, 30), (93, 32), (110, 52), (77, 74), (35, 72))
    side_bl = ((14, 52), (35, 72), (33, 97), (14, 74))
    side_front = ((35, 72), (77, 74), (78, 99), (33, 97))
    side_br = ((77, 74), (110, 52), (114, 52), (114, 73), (78, 99))
    sheen1 = ((31, 44), (56, 31), (75, 32), (45, 58))
    sheen2 = ((56, 61), (88, 37), (97, 45), (67, 68))

    return _svg([
        f'<polygon points="{_pts(outer)}" fill="{ink}" stroke="{ink}" stroke-width="9.2" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(side_bl)}" fill="{sh1}"/>',
        f'<polygon points="{_pts(side_front)}" fill="{sh1}"/>',
        f'<polygon points="{_pts(((35, 83), (77, 85), (78, 99), (33, 97)))}" fill="{sh2}"/>',
        f'<polygon points="{_pts(side_br)}" fill="{sh2}"/>',
        f'<polygon points="{_pts(((80, 91), (111, 69), (113, 73), (79, 97)))}" fill="{rim}" fill-opacity="0.48"/>',
        f'<polygon points="{_pts(top_hex)}" fill="{mid}"/>',
        f'<polygon points="{_pts(sheen1)}" fill="{hi1}"/>',
        f'<polygon points="{_pts(sheen2)}" fill="{hi2}" fill-opacity="0.56"/>',
        f'<polyline points="{_pts(((18, 52), (51, 30), (93, 32)))}" fill="none" stroke="{hi2}" stroke-width="3.0" stroke-linecap="round" stroke-linejoin="round"/>',
        f'<polyline points="{_pts(((16, 52), (35, 72), (77, 74), (112, 52)))}" fill="none" stroke="{seam}" stroke-width="2.0" stroke-linejoin="round"/>',
        f'<polyline points="{_pts(((35, 72), (33, 96)))}" fill="none" stroke="{seam}" stroke-width="2.0"/>',
        f'<polyline points="{_pts(((77, 74), (78, 98)))}" fill="none" stroke="{seam}" stroke-width="2.0"/>',
        f'<polygon points="{_pts(outer)}" fill="none" stroke="{ink}" stroke-width="3.6" stroke-linejoin="round"/>',
    ])


# ---------------------------------------------------------------------------
# 3. Industrial Smart-Cards (Configuration, Dimensional, Security x3)
# ---------------------------------------------------------------------------
def smart_card_svg(kind: str, look: str | None = None) -> str:
    selected = SMART_CARD_LOOK if look is None else look
    if selected not in SMART_CARD_LOOKS:
        raise ValueError(f'Unknown smart-card look: {selected}')
    steel_hi, steel, steel_sh, steel_dp = hex_color(TRIM), hex_color(STEEL), hex_color(STEEL_SHADE), hex_color(STEEL_DEEP)
    cas_hi, cas, cas_lo, well = hex_color(HIGHLIGHT), hex_color(BASE), hex_color(SHADE), hex_color(WELL)
    port_hi, port = hex_color(PORT_LIGHT), hex_color(PORT_METAL)
    cu_hi, cu, cu_lo = hex_color(COPPER_LIGHT), hex_color(COPPER), hex_color(COPPER_DARK)
    ivory = hex_color(IVORY)

    if kind == 'configuration_card':
        strip_rgb = None
        strip_hex, strip_hi = steel, steel_hi
    elif kind == 'dimensional_card':
        strip_rgb = RGB['blue']
        strip_hex, strip_hi = hex_color(strip_rgb), hex_color(lighten(strip_rgb, 0.44))
    elif kind == 'security_card':
        strip_rgb = LED['green']
        strip_hex, strip_hi = hex_color(strip_rgb), hex_color(lighten(strip_rgb, 0.36))
    elif kind == 'security_card_trusted':
        strip_rgb = LED['blue']
        strip_hex, strip_hi = hex_color(strip_rgb), hex_color(lighten(strip_rgb, 0.36))
    elif kind == 'security_card_private':
        strip_rgb = LED['red']
        strip_hex, strip_hi = hex_color(strip_rgb), hex_color(lighten(strip_rgb, 0.36))
    else:
        raise ValueError(f'Unknown card kind: {kind}')

    if selected == 'landscape_keycard':
        outer = ((12, 32), (20, 24), (108, 24), (116, 32), (116, 96), (108, 104), (20, 104), (12, 96))
        parts = [
            f'<polygon points="{_pts(outer)}" fill="{INK}" stroke="{INK}" stroke-width="8.6" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(outer)}" fill="{cas}" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
            f'<polyline points="{_pts(((16, 94), (16, 33), (21, 27), (105, 27)))}" fill="none" stroke="{steel_hi}" stroke-width="2.2" stroke-linecap="round" stroke-opacity="0.7"/>',
            f'<rect x="16" y="31" width="96" height="12" fill="{well}" stroke="{INK}" stroke-width="2.0"/>',
            f'<rect x="18" y="33.5" width="92" height="7" fill="{strip_hex}"/>',
            f'<line x1="20" y1="35" x2="72" y2="35" stroke="{strip_hi}" stroke-width="1.6" stroke-linecap="round"/>',
            f'<rect x="21" y="52" width="28" height="36" rx="4" fill="{cu}" stroke="{INK}" stroke-width="2.2"/>',
            f'<line x1="21" y1="64" x2="49" y2="64" stroke="{INK}" stroke-width="1.8"/>',
            f'<line x1="21" y1="76" x2="49" y2="76" stroke="{INK}" stroke-width="1.8"/>',
            f'<line x1="35" y1="52" x2="35" y2="88" stroke="{INK}" stroke-width="1.8"/>',
            f'<rect x="23" y="54" width="10" height="8" rx="1" fill="{cu_hi}"/>',
            f'<rect x="56" y="49" width="51" height="44" rx="5" fill="{well}" stroke="{INK}" stroke-width="2.2"/>',
        ]
        if kind == 'configuration_card':
            parts.extend([
                f'<line x1="65" y1="71" x2="98" y2="71" stroke="{steel}" stroke-width="3.6" stroke-linecap="round"/>',
                f'<line x1="81.5" y1="56" x2="81.5" y2="86" stroke="{steel}" stroke-width="3.6" stroke-linecap="round"/>',
                f'<rect x="75" y="64" width="13" height="14" rx="2" fill="{ivory}" stroke="{INK}" stroke-width="1.8"/>',
                f'<rect x="61" y="66" width="9" height="10" rx="1.5" fill="{cu_hi}" stroke="{INK}" stroke-width="1.5"/>',
                f'<rect x="93" y="66" width="9" height="10" rx="1.5" fill="{cu}" stroke="{INK}" stroke-width="1.5"/>',
            ])
        elif kind == 'dimensional_card':
            blue = hex_color(RGB['blue'])
            blue_hi = hex_color(lighten(RGB['blue'], 0.48))
            parts.extend([
                f'<polygon points="73,54 90,54 99,63 99,79 90,88 73,88 64,79 64,63" fill="{blue}" stroke="{INK}" stroke-width="2.0"/>',
                f'<polygon points="76,60 87,60 93,66 93,76 87,82 76,82 70,76 70,66" fill="{hex_color(scale(RGB["blue"], 0.25))}"/>',
                f'<polygon points="81.5,58 85,68 95,71 85,74 81.5,84 78,74 68,71 78,68" fill="{blue_hi}"/>',
                '<circle cx="81.5" cy="71" r="3.5" fill="#ffffff"/>',
            ])
        else:
            sh = 'M 73,67 L 73,60 C 73,53 90,53 90,60 L 90,62' if kind == 'security_card' else 'M 73,68 L 73,60 C 73,53 90,53 90,60 L 90,68'
            parts.extend([
                f'<path d="{sh}" fill="none" stroke="{ivory}" stroke-width="4.8" stroke-linecap="round"/>',
                f'<rect x="67" y="67" width="29" height="21" rx="3" fill="{strip_hex}" stroke="{INK}" stroke-width="2.0"/>',
                f'<circle cx="81.5" cy="76" r="3.4" fill="{well}"/>',
                f'<rect x="79.8" y="77" width="3.4" height="6" fill="{well}"/>',
            ])
        return _svg(parts)

    # Recommended 'upright_card': notched top-right SD/smart-card silhouette with 5 copper edge contacts.
    outer = ((24, 13), (84, 13), (104, 33), (104, 108), (96, 115), (32, 115), (24, 108))
    pin_bay = ((32, 101), (96, 101), (96, 115), (32, 115))
    parts = [
        '<defs>'
        f'<linearGradient id="cu-body" x1="24" y1="13" x2="104" y2="115" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{port_hi}"/><stop offset="0.30" stop-color="{cas_hi}"/>'
        f'<stop offset="0.72" stop-color="{cas}"/><stop offset="1" stop-color="{cas_lo}"/></linearGradient>'
        f'<linearGradient id="cu-st" x1="24" y1="13" x2="104" y2="115" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{steel_hi}"/><stop offset="0.45" stop-color="{steel}"/><stop offset="1" stop-color="{steel_dp}"/></linearGradient>'
        f'<linearGradient id="cu-pin" x1="34" y1="102" x2="94" y2="114" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{cu_hi}"/><stop offset="0.5" stop-color="{cu}"/><stop offset="1" stop-color="{cu_lo}"/></linearGradient>'
        '</defs>',
        f'<polygon points="{_pts(outer)}" fill="{INK}" stroke="{INK}" stroke-width="8.6" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(outer)}" fill="url(#cu-body)" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
        f'<polyline points="{_pts(((27, 104), (27, 16), (82, 16)))}" fill="none" stroke="{steel_hi}" stroke-width="2.4" stroke-linecap="round" stroke-opacity="0.75"/>',
        f'<polygon points="{_pts(((98, 35), (104, 33), (104, 108), (96, 115), (96, 105)))}" fill="{cas_lo}"/>',
        f'<polygon points="{_pts(((78, 13), (84, 13), (104, 33), (104, 39), (78, 19)))}" fill="url(#cu-st)" stroke="{INK}" stroke-width="1.8" stroke-linejoin="round"/>',
        f'<rect x="32" y="21" width="48" height="10" rx="2.5" fill="{well}" stroke="{INK}" stroke-width="2.0"/>',
        f'<rect x="34" y="23" width="44" height="6" rx="1.5" fill="{strip_hex}"/>',
        f'<line x1="36" y1="24.5" x2="62" y2="24.5" stroke="{strip_hi}" stroke-width="1.5" stroke-linecap="round"/>',
        f'<rect x="31" y="37" width="66" height="58" rx="6" fill="url(#cu-st)" stroke="{INK}" stroke-width="2.4"/>',
        f'<rect x="35" y="41" width="58" height="50" rx="4" fill="{well}" stroke="{INK}" stroke-width="1.8"/>',
        f'<polygon points="{_pts(pin_bay)}" fill="{well}" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
    ]
    for i in range(5):
        px = 36 + i * 11.8
        parts.append(f'<rect x="{px:.1f}" y="102" width="8.5" height="12" rx="1.2" fill="url(#cu-pin)" stroke="{INK}" stroke-width="1.4"/>')
        parts.append(f'<line x1="{px + 2:.1f}" y1="104" x2="{px + 2:.1f}" y2="111" stroke="{cu_hi}" stroke-width="1.3" stroke-linecap="round"/>')

    if kind == 'configuration_card':
        parts.extend([
            f'<line x1="45" y1="66" x2="83" y2="66" stroke="{steel_sh}" stroke-width="4.2" stroke-linecap="round"/>',
            f'<line x1="64" y1="48" x2="64" y2="84" stroke="{steel_sh}" stroke-width="4.2" stroke-linecap="round"/>',
            f'<line x1="45" y1="66" x2="83" y2="66" stroke="{steel_hi}" stroke-width="1.6" stroke-linecap="round"/>',
            f'<line x1="64" y1="48" x2="64" y2="84" stroke="{steel_hi}" stroke-width="1.6" stroke-linecap="round"/>',
            f'<rect x="58" y="44" width="12" height="10" rx="2" fill="{steel_hi}" stroke="{INK}" stroke-width="1.8"/>',
            f'<rect x="58" y="78" width="12" height="10" rx="2" fill="{steel}" stroke="{INK}" stroke-width="1.8"/>',
            f'<rect x="39" y="60" width="12" height="12" rx="2" fill="{cu_hi}" stroke="{INK}" stroke-width="1.8"/>',
            f'<rect x="77" y="60" width="12" height="12" rx="2" fill="{cu}" stroke="{INK}" stroke-width="1.8"/>',
            f'<rect x="56" y="58" width="16" height="16" rx="3" fill="{ivory}" stroke="{INK}" stroke-width="2.0"/>',
            f'<rect x="60" y="62" width="8" height="8" rx="1.5" fill="{cas}"/>',
        ])
    elif kind == 'dimensional_card':
        blue = hex_color(RGB['blue'])
        blue_hi = hex_color(lighten(RGB['blue'], 0.48))
        blue_lo = hex_color(scale(RGB['blue'], 0.58))
        blue_dp = hex_color(scale(RGB['blue'], 0.25))
        oct_out = ((54, 45), (74, 45), (86, 57), (86, 75), (74, 87), (54, 87), (42, 75), (42, 57))
        oct_in = ((57, 52), (71, 52), (78, 59), (78, 73), (71, 80), (57, 80), (50, 73), (50, 59))
        star = ((64, 52), (68, 62), (78, 66), (68, 70), (64, 80), (60, 70), (50, 66), (60, 62))
        parts.extend([
            f'<polygon points="{_pts(oct_out)}" fill="{blue}" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(((54, 45), (74, 45), (71, 52), (57, 52)))}" fill="{blue_hi}"/>',
            f'<polygon points="{_pts(((42, 57), (54, 45), (57, 52), (50, 59)))}" fill="#b8d0ff"/>',
            f'<polygon points="{_pts(((86, 75), (74, 87), (71, 80), (78, 73)))}" fill="{blue_lo}"/>',
            f'<polygon points="{_pts(((74, 87), (54, 87), (57, 80), (71, 80)))}" fill="{blue_lo}"/>',
            f'<polygon points="{_pts(oct_in)}" fill="{blue_dp}" stroke="{INK}" stroke-width="1.8"/>',
            f'<polygon points="{_pts(star)}" fill="{blue_hi}"/>',
            f'<polygon points="{_pts(((64, 57), (66.5, 63.5), (73, 66), (66.5, 68.5), (64, 75), (61.5, 68.5), (55, 66), (61.5, 63.5)))}" fill="#ffffff"/>',
        ])
    else:
        mode_lo = hex_color(scale(strip_rgb, 0.62))
        shackle = 'M 53,61 L 53,51 C 53,43 75,43 75,51 L 75,54' if kind == 'security_card' else 'M 53,63 L 53,52 C 53,43 75,43 75,52 L 75,63'
        parts.extend([
            f'<path d="{shackle}" fill="none" stroke="{INK}" stroke-width="10.0" stroke-linecap="round"/>',
            f'<path d="{shackle}" fill="none" stroke="{ivory}" stroke-width="5.6" stroke-linecap="round"/>',
            f'<path d="{shackle}" fill="none" stroke="#ffffff" stroke-width="1.8" stroke-linecap="round" stroke-opacity="0.75"/>',
            f'<rect x="46" y="61" width="36" height="26" rx="4" fill="{strip_hex}" stroke="{INK}" stroke-width="2.4"/>',
            f'<rect x="48" y="63" width="32" height="6" rx="2" fill="{strip_hi}"/>',
            f'<rect x="74" y="63" width="6" height="22" rx="1.5" fill="{mode_lo}"/>',
        ])
        if kind == 'security_card':
            parts.append(f'<circle cx="64" cy="73" r="4.2" fill="{well}"/>')
            parts.append(f'<rect x="61.5" y="75" width="5" height="6.5" rx="1.5" fill="{well}"/>')
        elif kind == 'security_card_trusted':
            parts.append(f'<rect x="53" y="70" width="8" height="11" rx="2" fill="{ivory}" stroke="{INK}" stroke-width="1.6"/>')
            parts.append(f'<rect x="67" y="70" width="8" height="11" rx="2" fill="{ivory}" stroke="{INK}" stroke-width="1.6"/>')
        else:
            parts.append(f'<circle cx="64" cy="72" r="4.5" fill="{well}"/>')
            parts.append(f'<polygon points="61,74 67,74 68.5,83 59.5,83" fill="{well}"/>')
    return _svg(parts)


# ---------------------------------------------------------------------------
# 4. Industrial Plug-in Modules / Upgrades / Boosters (All 9, 2 animated)
# ---------------------------------------------------------------------------
def module_blade_svg(kind: str, frame: int = 0, total_frames: int = 16) -> str:
    steel_hi, steel, steel_sh, steel_dp = hex_color(TRIM), hex_color(STEEL), hex_color(STEEL_SHADE), hex_color(STEEL_DEEP)
    cas_hi, cas, cas_lo, well = hex_color(HIGHLIGHT), hex_color(BASE), hex_color(SHADE), hex_color(WELL)
    port_hi, port = hex_color(PORT_LIGHT), hex_color(PORT_METAL)
    cu_hi, cu, cu_lo = hex_color(COPPER_LIGHT), hex_color(COPPER), hex_color(COPPER_DARK)
    ivory = hex_color(IVORY)
    dia_hi, dia_mid, dia_lo = '#e2f0f5', '#9bc2d1', '#5a7c8c'

    handle = ((34, 10), (94, 10), (98, 22), (30, 22))
    body = ((16, 26), (24, 18), (104, 18), (112, 26), (112, 98), (104, 106), (24, 106), (16, 98))
    ear_l = ((11, 42), (18, 42), (18, 82), (11, 82))
    ear_r = ((110, 42), (117, 42), (117, 82), (110, 82))
    prongs = (
        ((27, 104), (45, 104), (45, 117), (27, 117)),
        ((55, 104), (73, 104), (73, 117), (55, 117)),
        ((83, 104), (101, 104), (101, 117), (83, 117)),
    )

    rail_map = {
        'speed_upgrade': (cu_hi, ivory),
        'efficiency_upgrade': (hex_color(LED['green']), hex_color(lighten(LED['green'], 0.40))),
        'parallel_upgrade': (steel_hi, ivory),
        'pressure_module': (cu, cu_hi),
        'mass_compression_upgrade': (dia_mid, dia_hi),
        'enrichment_upgrade': (hex_color(RGB['copper']), hex_color(lighten(RGB['copper'], 0.42))),
        'extraction_focus_upgrade': (hex_color(RGB['mint']), hex_color(lighten(RGB['mint'], 0.44))),
        'wireless_booster': (hex_color(RGB['blue']), hex_color(lighten(RGB['blue'], 0.44))),
        'anchor_upgrade': (hex_color(RGB['blue']), hex_color(lighten(RGB['blue'], 0.44))),
    }
    rail_col, rail_hi = rail_map[kind]

    parts = [
        '<defs>'
        f'<linearGradient id="m-body" x1="16" y1="18" x2="112" y2="106" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{port_hi}"/><stop offset="0.28" stop-color="{cas_hi}"/>'
        f'<stop offset="0.70" stop-color="{cas}"/><stop offset="1" stop-color="{cas_lo}"/></linearGradient>'
        f'<linearGradient id="m-st" x1="16" y1="12" x2="112" y2="106" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{steel_hi}"/><stop offset="0.42" stop-color="{steel}"/><stop offset="1" stop-color="{steel_dp}"/></linearGradient>'
        f'<linearGradient id="m-cu" x1="27" y1="104" x2="101" y2="117" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{cu_hi}"/><stop offset="0.50" stop-color="{cu}"/><stop offset="1" stop-color="{cu_lo}"/></linearGradient>'
        '</defs>',
        f'<polygon points="{_pts(handle)}" fill="{INK}" stroke="{INK}" stroke-width="8.4" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(ear_l)}" fill="{INK}" stroke="{INK}" stroke-width="8.2" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(ear_r)}" fill="{INK}" stroke="{INK}" stroke-width="8.2" stroke-linejoin="round"/>',
        *(f'<polygon points="{_pts(p)}" fill="{INK}" stroke="{INK}" stroke-width="8.2" stroke-linejoin="round"/>' for p in prongs),
        f'<polygon points="{_pts(body)}" fill="{INK}" stroke="{INK}" stroke-width="8.6" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(ear_l)}" fill="url(#m-st)" stroke="{INK}" stroke-width="2.0" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(ear_r)}" fill="{steel_sh}" stroke="{INK}" stroke-width="2.0" stroke-linejoin="round"/>',
        *(f'<polygon points="{_pts(p)}" fill="url(#m-cu)" stroke="{INK}" stroke-width="2.0" stroke-linejoin="round"/>' for p in prongs),
        f'<line x1="30" y1="108" x2="41" y2="108" stroke="{cu_hi}" stroke-width="1.6" stroke-linecap="round"/>',
        f'<line x1="58" y1="108" x2="69" y2="108" stroke="{cu_hi}" stroke-width="1.6" stroke-linecap="round"/>',
        f'<line x1="86" y1="108" x2="97" y2="108" stroke="{cu_hi}" stroke-width="1.6" stroke-linecap="round"/>',
        f'<polygon points="{_pts(handle)}" fill="url(#m-st)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
        f'<rect x="40" y="13" width="48" height="6" rx="1.5" fill="{well}" stroke="{INK}" stroke-width="1.4"/>',
        f'<rect x="42" y="14.2" width="44" height="3.6" rx="1" fill="{rail_col}"/>',
        f'<line x1="44" y1="15.2" x2="68" y2="15.2" stroke="{rail_hi}" stroke-width="1.2" stroke-linecap="round"/>',
        f'<polygon points="{_pts(body)}" fill="url(#m-body)" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
        f'<polyline points="{_pts(((19, 95), (19, 27), (25, 21), (102, 21)))}" fill="none" stroke="{steel_hi}" stroke-width="2.2" stroke-linecap="round" stroke-opacity="0.72"/>',
        f'<polygon points="{_pts(((105, 24), (112, 26), (112, 98), (104, 106), (104, 98)))}" fill="{cas_lo}"/>',
        f'<rect x="20" y="23" width="5" height="5" rx="1" fill="{steel}" stroke="{INK}" stroke-width="1.2"/>',
        f'<rect x="103" y="23" width="5" height="5" rx="1" fill="{steel_sh}" stroke="{INK}" stroke-width="1.2"/>',
        f'<rect x="20" y="96" width="5" height="5" rx="1" fill="{steel_sh}" stroke="{INK}" stroke-width="1.2"/>',
        f'<rect x="103" y="96" width="5" height="5" rx="1" fill="{cas_lo}" stroke="{INK}" stroke-width="1.2"/>',
        f'<polygon points="{_pts(((32, 27), (96, 27), (103, 34), (103, 90), (96, 97), (32, 97), (25, 90), (25, 34)))}" fill="url(#m-st)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(((34, 31), (94, 31), (99, 36), (99, 88), (94, 93), (34, 93), (29, 88), (29, 36)))}" fill="{well}" stroke="{INK}" stroke-width="1.8" stroke-linejoin="round"/>',
    ]

    if kind == 'speed_upgrade':
        c1 = ((34, 41), (49, 41), (66, 62), (49, 83), (34, 83), (51, 62))
        c2 = ((59, 41), (74, 41), (91, 62), (74, 83), (59, 83), (76, 62))
        parts.extend([
            f'<polygon points="{_pts(c1)}" fill="{cu}" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(((36, 43), (48, 43), (62, 60), (54, 60)))}" fill="{cu_hi}"/>',
            f'<polygon points="{_pts(c2)}" fill="{cu_hi}" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(((61, 43), (73, 43), (87, 60), (79, 60)))}" fill="{ivory}"/>',
        ])
    elif kind == 'efficiency_upgrade':
        grn = hex_color(LED['green'])
        grn_hi = hex_color(lighten(LED['green'], 0.42))
        grn_lo = hex_color(scale(LED['green'], 0.58))
        shield = ((64, 36), (89, 44), (86, 69), (64, 88), (42, 69), (39, 44))
        bolt = ((68, 43), (50, 64), (62, 64), (57, 81), (78, 58), (65, 58))
        parts.extend([
            f'<polygon points="{_pts(shield)}" fill="{grn}" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(((64, 36), (89, 44), (86, 69), (64, 88)))}" fill="{grn_lo}"/>',
            f'<polygon points="{_pts(((64, 38), (41, 45), (44, 68), (64, 85)))}" fill="{grn}"/>',
            f'<polygon points="{_pts(((64, 38), (42, 45), (43, 52), (64, 46)))}" fill="{grn_hi}"/>',
            f'<polygon points="{_pts(bolt)}" fill="{ivory}" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(((62, 64), (57, 81), (78, 58), (65, 58)))}" fill="{cu_hi}"/>',
        ])
    elif kind == 'parallel_upgrade':
        for idx, lx in enumerate((38, 58, 78)):
            parts.extend([
                f'<rect x="{lx}" y="38" width="12" height="48" rx="2.5" fill="url(#m-st)" stroke="{INK}" stroke-width="2.2"/>',
                f'<rect x="{lx + 2}" y="40" width="4" height="32" rx="1" fill="{ivory}"/>',
                f'<rect x="{lx + 1.5}" y="73" width="9" height="11" rx="1.5" fill="{cu_hi if idx == 1 else cu}" stroke="{INK}" stroke-width="1.4"/>',
                f'<rect x="{lx + 2}" y="41" width="8" height="6" rx="1" fill="{cu_hi}" stroke="{INK}" stroke-width="1.2"/>',
            ])
    elif kind == 'pressure_module':
        parts.extend([
            f'<polygon points="{_pts(((36, 35), (92, 35), (92, 47), (76, 52), (52, 52), (36, 47)))}" fill="url(#m-st)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(((56, 38), (72, 38), (64, 48)))}" fill="{ivory}" stroke="{INK}" stroke-width="1.6" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(((36, 89), (92, 89), (92, 77), (76, 72), (52, 72), (36, 77)))}" fill="url(#m-st)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(((56, 86), (72, 86), (64, 76)))}" fill="{ivory}" stroke="{INK}" stroke-width="1.6" stroke-linejoin="round"/>',
            f'<rect x="44" y="54" width="40" height="16" rx="3" fill="{cu}" stroke="{INK}" stroke-width="2.4"/>',
            f'<rect x="47" y="56" width="34" height="6" rx="1.5" fill="{cu_hi}"/>',
            f'<rect x="54" y="58" width="20" height="8" rx="1.5" fill="{ivory}"/>',
        ])
    elif kind == 'mass_compression_upgrade':
        phase = 2.0 * math.pi * (frame % total_frames) / total_frames
        sq = 0.5 - 0.5 * math.cos(phase)
        d = 4.5 * sq
        core_r = 12.5 - 2.2 * sq
        parts.extend([
            f'<polygon points="{_pts(((33 + d, 36 + d), (49 + d, 36 + d), (55 + d, 50 + d), (49 + d, 55 + d), (33 + d, 50 + d)))}" fill="url(#m-st)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(((95 - d, 36 + d), (79 - d, 36 + d), (73 - d, 50 + d), (79 - d, 55 + d), (95 - d, 50 + d)))}" fill="url(#m-st)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(((33 + d, 88 - d), (49 + d, 88 - d), (55 + d, 74 - d), (49 + d, 69 - d), (33 + d, 74 - d)))}" fill="{steel_sh}" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(((95 - d, 88 - d), (79 - d, 88 - d), (73 - d, 74 - d), (79 - d, 69 - d), (95 - d, 74 - d)))}" fill="{steel_dp}" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
            f'<rect x="{45 + d:.1f}" y="{45 + d:.1f}" width="7" height="7" rx="1.2" fill="{cu_hi}" stroke="{INK}" stroke-width="1.4"/>',
            f'<rect x="{76 - d:.1f}" y="{45 + d:.1f}" width="7" height="7" rx="1.2" fill="{cu}" stroke="{INK}" stroke-width="1.4"/>',
            f'<rect x="{45 + d:.1f}" y="{72 - d:.1f}" width="7" height="7" rx="1.2" fill="{cu}" stroke="{INK}" stroke-width="1.4"/>',
            f'<rect x="{76 - d:.1f}" y="{72 - d:.1f}" width="7" height="7" rx="1.2" fill="{cu_lo}" stroke="{INK}" stroke-width="1.4"/>',
            f'<polygon points="{_pts(((64, 62 - core_r), (64 + core_r, 62), (64, 62 + core_r), (64 - core_r, 62)))}" fill="{dia_mid}" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(((64, 62 - core_r + 2), (64, 62), (64 - core_r + 2, 62)))}" fill="#ffffff"/>',
            f'<polygon points="{_pts(((64, 62), (64 + core_r - 2, 62), (64, 62 + core_r - 2)))}" fill="{dia_lo}"/>',
        ])
    elif kind == 'enrichment_upgrade':
        cc = hex_color(RGB['copper'])
        cc_hi = hex_color(lighten(RGB['copper'], 0.48))
        cc_lo = hex_color(scale(RGB['copper'], 0.62))
        cc_dp = hex_color(scale(RGB['copper'], 0.36))
        gem = ((64, 36), (86, 51), (82, 79), (64, 89), (46, 79), (42, 51))
        tbl = ((64, 46), (76, 54), (74, 73), (64, 80), (54, 73), (52, 54))
        parts.extend([
            f'<polygon points="{_pts(gem)}" fill="{cc}" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(((64, 36), (42, 51), (52, 54), (64, 46)))}" fill="{cc_hi}"/>',
            f'<polygon points="{_pts(((64, 36), (86, 51), (76, 54), (64, 46)))}" fill="{cc}"/>',
            f'<polygon points="{_pts(((86, 51), (82, 79), (74, 73), (76, 54)))}" fill="{cc_lo}"/>',
            f'<polygon points="{_pts(((82, 79), (64, 89), (64, 80), (74, 73)))}" fill="{cc_dp}"/>',
            f'<polygon points="{_pts(tbl)}" fill="{cc}" stroke="{cc_lo}" stroke-width="1.3"/>',
            f'<polygon points="{_pts(((64, 53), (74, 65), (69, 65), (64, 59), (59, 65), (54, 65)))}" fill="#fff4e8"/>',
            f'<polygon points="{_pts(((64, 63), (72, 73), (67.5, 73), (64, 68.5), (60.5, 73), (56, 73)))}" fill="{cc_hi}"/>',
            f'<polygon points="37,43 39,47 43,49 39,51 37,55 35,51 31,49 35,47" fill="{ivory}"/>',
            f'<polygon points="90,69 91.8,72.5 95,74 91.8,75.5 90,79 88.2,75.5 85,74 88.2,72.5" fill="{cc_hi}"/>',
        ])
    elif kind == 'extraction_focus_upgrade':
        mc = hex_color(RGB['mint'])
        mc_hi = hex_color(lighten(RGB['mint'], 0.48))
        mc_lo = hex_color(scale(RGB['mint'], 0.62))
        mc_dp = hex_color(scale(RGB['mint'], 0.34))
        phase = 2.0 * math.pi * (frame % total_frames) / total_frames
        pulse = 3.2 * (0.5 - 0.5 * math.cos(phase))
        hex_p = ((64, 41), (82, 51), (82, 73), (64, 83), (46, 73), (46, 51))
        tbl_p = ((64, 49), (74, 55), (74, 69), (64, 75), (54, 69), (54, 55))
        b = 34 + pulse
        parts.extend([
            f'<polyline points="{_pts(((b, b + 11), (b, b), (b + 11, b)))}" fill="none" stroke="{mc}" stroke-width="4.2" stroke-linecap="round" stroke-linejoin="round"/>',
            f'<polyline points="{_pts(((128 - b - 11, b), (128 - b, b), (128 - b, b + 11)))}" fill="none" stroke="{mc}" stroke-width="4.2" stroke-linecap="round" stroke-linejoin="round"/>',
            f'<polyline points="{_pts(((b, 124 - b - 11), (b, 124 - b), (b + 11, 124 - b)))}" fill="none" stroke="{mc}" stroke-width="4.2" stroke-linecap="round" stroke-linejoin="round"/>',
            f'<polyline points="{_pts(((128 - b - 11, 124 - b), (128 - b, 124 - b), (128 - b, 124 - b - 11)))}" fill="none" stroke="{mc}" stroke-width="4.2" stroke-linecap="round" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(hex_p)}" fill="{mc}" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(((64, 41), (46, 51), (54, 55), (64, 49)))}" fill="{mc_hi}"/>',
            f'<polygon points="{_pts(((82, 51), (82, 73), (74, 69), (74, 55)))}" fill="{mc_lo}"/>',
            f'<polygon points="{_pts(((82, 73), (64, 83), (64, 75), (74, 69)))}" fill="{mc_dp}"/>',
            f'<polygon points="{_pts(tbl_p)}" fill="{mc}"/>',
            f'<polygon points="{_pts(((64, 55), (70, 62), (64, 69), (58, 62)))}" fill="#ffffff"/>',
        ])
    elif kind == 'wireless_booster':
        bl = hex_color(RGB['blue'])
        bl_hi = hex_color(lighten(RGB['blue'], 0.48))
        bl_lo = hex_color(scale(RGB['blue'], 0.60))
        parts.extend([
            f'<path d="M 38,52 A 28,28 0 0,1 90,52" fill="none" stroke="{bl}" stroke-width="5.2" stroke-linecap="round"/>',
            f'<path d="M 46,59 A 19,19 0 0,1 82,59" fill="none" stroke="{bl_hi}" stroke-width="4.6" stroke-linecap="round"/>',
            f'<polygon points="{_pts(((50, 88), (56, 75), (72, 75), (78, 88)))}" fill="url(#m-st)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(((64, 52), (79, 64), (73, 78), (55, 78), (49, 64)))}" fill="{bl}" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(((64, 52), (49, 64), (58, 66), (64, 59)))}" fill="{bl_hi}"/>',
            f'<polygon points="{_pts(((79, 64), (73, 78), (64, 74), (70, 65)))}" fill="{bl_lo}"/>',
            f'<polygon points="{_pts(((64, 59), (70, 65), (64, 73), (58, 65)))}" fill="{bl}"/>',
            '<circle cx="64" cy="64" r="3.8" fill="#ffffff"/>',
        ])
    elif kind == 'anchor_upgrade':
        bl = hex_color(RGB['blue'])
        bl_hi = hex_color(lighten(RGB['blue'], 0.46))
        bl_lo = hex_color(scale(RGB['blue'], 0.56))
        field = ((44, 36), (84, 36), (92, 44), (92, 80), (84, 88), (44, 88), (36, 80), (36, 44))
        parts.extend([
            f'<polygon points="{_pts(field)}" fill="{bl}" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(((44, 36), (84, 36), (80, 42), (48, 42)))}" fill="{bl_hi}"/>',
            f'<polygon points="{_pts(((84, 88), (44, 88), (48, 82), (80, 82)))}" fill="{bl_lo}"/>',
            f'<circle cx="64" cy="46" r="6.5" fill="none" stroke="{INK}" stroke-width="6.6"/>',
            f'<circle cx="64" cy="46" r="6.5" fill="none" stroke="{ivory}" stroke-width="3.4"/>',
            f'<line x1="64" y1="52" x2="64" y2="80" stroke="{INK}" stroke-width="9.0" stroke-linecap="round"/>',
            f'<line x1="50" y1="58" x2="78" y2="58" stroke="{INK}" stroke-width="8.2" stroke-linecap="round"/>',
            f'<path d="M 44,68 C 46,83 82,83 84,68" fill="none" stroke="{INK}" stroke-width="9.0" stroke-linecap="round"/>',
            f'<line x1="64" y1="52" x2="64" y2="80" stroke="{ivory}" stroke-width="4.8" stroke-linecap="round"/>',
            f'<line x1="50" y1="58" x2="78" y2="58" stroke="{ivory}" stroke-width="4.2" stroke-linecap="round"/>',
            f'<path d="M 44,68 C 46,83 82,83 84,68" fill="none" stroke="{ivory}" stroke-width="4.8" stroke-linecap="round"/>',
            f'<polygon points="41,69 44,62 49,68" fill="{ivory}" stroke="{INK}" stroke-width="1.4" stroke-linejoin="round"/>',
            f'<polygon points="87,69 84,62 79,68" fill="{ivory}" stroke="{INK}" stroke-width="1.4" stroke-linejoin="round"/>',
        ])
    else:
        raise ValueError(f'Unknown module kind: {kind}')
    return _svg(parts)


def _tier_accent_info(tier: str):
    """Returns (tier_index_1_to_4, base_hex, hi_hex, lo_hex, is_primal) using ReMatter's unified 1A tier palette."""
    if tier == 'reinforced':
        rgb = CABLE_TIERS['reinforced_matter_cable']['stripe']
        return 2, hex_color(rgb), hex_color(lighten(rgb, 0.36)), hex_color(scale(rgb, 0.62)), False
    if tier == 'resonant':
        rgb = CABLE_TIERS['resonant_matter_cable']['stripe']
        return 3, hex_color(rgb), hex_color(lighten(rgb, 0.36)), hex_color(scale(rgb, 0.62)), False
    if tier == 'primal':
        return 4, hex_color(PRIMAL_BODY), hex_color(PRIMAL_CORE), hex_color(scale(PRIMAL_BODY, 0.55)), True
    rgb = CABLE_TIERS['matter_cable']['stripe']
    return 1, hex_color(rgb), hex_color(lighten(rgb, 0.36)), hex_color(scale(rgb, 0.62)), False


# ---------------------------------------------------------------------------
# 5. Armored Industrial Pressurized Canister (4 Tiers, Live Fill + Dynamic Content Tint)
# ---------------------------------------------------------------------------
def pressurized_canister_body_svg(level: int = 0, *, locked: bool = False, tier: str = 'basic') -> str:
    """Layer-0 armored industrial pressure tank (0=empty, 1..4=climbing pressure LEDs, locked=hazard)."""
    tier_idx, t_col, t_hi, t_lo, is_primal = _tier_accent_info(tier)
    mint = hex_color(RGB['mint'])
    mint_hi = hex_color(lighten(RGB['mint'], 0.45))
    violet = hex_color(RGB['violet'])
    violet_hi = hex_color(lighten(RGB['violet'], 0.38))
    steel_hi, steel, steel_sh, steel_dp = hex_color(TRIM), hex_color(STEEL), hex_color(STEEL_SHADE), hex_color(STEEL_DEEP)
    cas_hi, cas, cas_lo, well = hex_color(HIGHLIGHT), hex_color(BASE), hex_color(SHADE), hex_color(WELL)
    port_hi = hex_color(PORT_LIGHT)
    cu_hi, cu, cu_lo = hex_color(COPPER_LIGHT), hex_color(COPPER), hex_color(COPPER_DARK)
    ivory = hex_color(IVORY)
    red_hex = hex_color(LED['red'])
    red_dp = hex_color(scale(LED['red'], 0.30))

    nozzle = ((52, 9), (76, 9), (79, 18), (49, 18))
    valve_blk = ((42, 18), (86, 18), (90, 29), (38, 29))
    body = ((28, 35), (37, 27), (91, 27), (100, 35), (100, 109), (91, 117), (37, 117), (28, 109))
    top_cap = ((26, 36), (37, 27), (91, 27), (102, 36), (102, 46), (90, 49), (38, 49), (26, 46))
    bot_cap = ((26, 99), (38, 102), (90, 102), (102, 99), (102, 109), (91, 117), (37, 117), (26, 109))

    primal_grad = (
        f'<linearGradient id="ca-tier" x1="28" y1="30" x2="100" y2="30" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{hex_color(PRIMAL_TEAL)}"/><stop offset="0.25" stop-color="{hex_color(PRIMAL_COOL)}"/>'
        f'<stop offset="0.50" stop-color="{hex_color(PRIMAL_BODY)}"/><stop offset="0.75" stop-color="{hex_color(PRIMAL_WARM)}"/>'
        f'<stop offset="1" stop-color="{hex_color(PRIMAL_GOLD)}"/></linearGradient>'
    ) if is_primal else (
        f'<linearGradient id="ca-tier" x1="28" y1="30" x2="100" y2="30" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{t_hi}"/><stop offset="0.35" stop-color="{t_col}"/><stop offset="1" stop-color="{t_lo}"/></linearGradient>'
    )

    l0 = [
        '<defs>'
        f'<linearGradient id="ca-steel" x1="26" y1="30" x2="102" y2="30" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{steel_hi}"/><stop offset="0.28" stop-color="{steel}"/>'
        f'<stop offset="0.74" stop-color="{steel_sh}"/><stop offset="1" stop-color="{steel_dp}"/></linearGradient>'
        f'<linearGradient id="ca-cas" x1="28" y1="50" x2="100" y2="50" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{port_hi}"/><stop offset="0.22" stop-color="{cas_hi}"/>'
        f'<stop offset="0.58" stop-color="{cas}"/><stop offset="1" stop-color="{cas_lo}"/></linearGradient>'
        f'<linearGradient id="ca-cu" x1="46" y1="9" x2="82" y2="26" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{cu_hi}"/><stop offset="0.50" stop-color="{cu}"/><stop offset="1" stop-color="{cu_lo}"/></linearGradient>'
        + primal_grad +
        '</defs>',
        f'<polygon points="{_pts(nozzle)}" fill="{INK}" stroke="{INK}" stroke-width="8.4" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(valve_blk)}" fill="{INK}" stroke="{INK}" stroke-width="8.4" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(body)}" fill="{INK}" stroke="{INK}" stroke-width="8.6" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(top_cap)}" fill="{INK}" stroke="{INK}" stroke-width="8.4" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(bot_cap)}" fill="{INK}" stroke="{INK}" stroke-width="8.4" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(nozzle)}" fill="url(#ca-cu)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
        f'<line x1="55" y1="12" x2="71" y2="12" stroke="{ivory}" stroke-width="1.8" stroke-linecap="round"/>',
        f'<polygon points="{_pts(valve_blk)}" fill="url(#ca-steel)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
        f'<rect x="52" y="20" width="24" height="7" rx="1.5" fill="url(#ca-tier)" stroke="{INK}" stroke-width="1.6"/>',
        f'<polygon points="{_pts(body)}" fill="url(#ca-cas)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
        f'<rect x="31" y="49" width="6" height="51" fill="{cas_hi}" fill-opacity="0.45"/>',
        f'<rect x="85" y="49" width="13" height="51" fill="{cas_lo}"/>',
        f'<polygon points="{_pts(top_cap)}" fill="url(#ca-steel)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
        f'<polyline points="{_pts(((31, 36), (38, 30), (88, 30)))}" fill="none" stroke="#ffffff" stroke-width="2.2" stroke-linecap="round" stroke-opacity="0.75"/>',
        f'<polygon points="{_pts(bot_cap)}" fill="url(#ca-steel)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
        # Unified 1A tier band on lower collar (clear instant tier recognition)
        f'<rect x="38" y="104" width="52" height="8" rx="1.5" fill="{well}" stroke="{INK}" stroke-width="1.8"/>',
        f'<rect x="40" y="105.5" width="48" height="5" rx="1" fill="url(#ca-tier)"/>',
        f'<rect x="31" y="38" width="5" height="5" rx="1" fill="{cas}" stroke="{INK}" stroke-width="1.2"/>',
        f'<rect x="92" y="38" width="5" height="5" rx="1" fill="{cas_lo}" stroke="{INK}" stroke-width="1.2"/>',
        f'<rect x="31" y="105" width="5" height="5" rx="1" fill="{cas}" stroke="{INK}" stroke-width="1.2"/>',
        f'<rect x="92" y="105" width="5" height="5" rx="1" fill="{cas_lo}" stroke="{INK}" stroke-width="1.2"/>',
        # Flush Mint Matrix Crystal (#57cddb) pressure-seal strip (>= 120 exact Mint px on every state!)
        f'<rect x="39" y="35.5" width="50" height="8.5" rx="1.5" fill="{well}" stroke="{INK}" stroke-width="1.8"/>',
        f'<rect x="41" y="37" width="46" height="5.5" rx="1" fill="{mint}"/>',
        f'<line x1="43" y1="38.2" x2="62" y2="38.2" stroke="{mint_hi}" stroke-width="1.0" stroke-linecap="round"/>',
        # Recessed armored sight-glass chamber
        f'<rect x="38" y="51" width="42" height="48" rx="4" fill="{well}" stroke="{INK}" stroke-width="2.6"/>',
        f'<rect x="41" y="54" width="36" height="42" rx="2.5" fill="{cas_lo if not locked else red_dp}"/>',
        f'<rect x="41" y="54" width="24" height="42" fill="{well}" fill-opacity="0.68"/>',
        # Right-cheek flush 4-LED pressure column
        f'<rect x="85" y="53" width="10" height="44" rx="2" fill="{well}" stroke="{INK}" stroke-width="2.0"/>',
    ]
    # Ivory tier pips on top rim (1..4 pips) + static Violet crystal plate on Primal tier (S5 recipe rule)
    pip_w = 5
    pip_gap = 3
    total_pw = tier_idx * pip_w + (tier_idx - 1) * pip_gap
    px0 = 64 - total_pw / 2.0
    for pi in range(tier_idx):
        l0.append(f'<rect x="{px0 + pi * (pip_w + pip_gap):.1f}" y="29" width="{pip_w}" height="4" rx="0.8" fill="{ivory}" stroke="{INK}" stroke-width="1.0"/>')
    if is_primal:
        # Static Violet Matrix Crystal (#b381e8) diamond gem on valve collar (>= 96 exact Violet px!)
        l0.append(f'<rect x="52" y="19.5" width="24" height="8" rx="1.5" fill="{violet}" stroke="{INK}" stroke-width="1.6"/>')
        l0.append(f'<line x1="54" y1="21" x2="72" y2="21" stroke="{violet_hi}" stroke-width="1.3" stroke-linecap="round"/>')

    for i in range(4):
        bar_num = 4 - i
        by = 56 + i * 10
        if locked:
            col = red_hex
        elif bar_num <= level:
            col = hex_color(LED['red']) if bar_num == 4 else (hex_color(LED['amber']) if bar_num == 3 else hex_color(LED['green']))
        else:
            col = hex_color(STEEL_DEEP)
        l0.append(f'<rect x="87" y="{by}" width="6" height="7" rx="1" fill="{col}"/>')

    if locked:
        l0.extend([
            '<clipPath id="ca-lock"><rect x="41" y="54" width="36" height="42" rx="2.5"/></clipPath>',
            f'<polygon points="41,62 52,54 64,54 41,74" fill="{red_hex}" clip-path="url(#ca-lock)"/>',
            f'<polygon points="41,85 75,54 77,54 77,64 41,96" fill="{red_hex}" clip-path="url(#ca-lock)"/>',
            f'<polygon points="58,96 77,78 77,90 70,96" fill="{red_hex}" clip-path="url(#ca-lock)"/>',
        ])

    if level == 0 or locked:
        l0.extend([
            f'<rect x="44" y="56" width="4.5" height="38" rx="1.5" fill="{cas_hi if not locked else ivory}" fill-opacity="{0.42 if not locked else 0.28}"/>',
            f'<line x1="68" y1="64" x2="76" y2="64" stroke="{INK}" stroke-width="2.2" stroke-linecap="round"/>',
            f'<line x1="71" y1="75" x2="76" y2="75" stroke="{INK}" stroke-width="2.2" stroke-linecap="round"/>',
            f'<line x1="68" y1="86" x2="76" y2="86" stroke="{INK}" stroke-width="2.2" stroke-linecap="round"/>',
            f'<rect x="41" y="54" width="36" height="42" rx="2.5" fill="none" stroke="{INK}" stroke-width="2.2"/>',
        ])
    return _svg(l0)


def pressurized_canister_fill_svg(level: int) -> str:
    """Layer-1 neutral grayscale sculpted liquid/gas fill column tinted live by PressurizedCanisterTintSource."""
    heights = {1: 11, 2: 21, 3: 31, 4: 40}
    fh = heights[level]
    fy = 96 - fh
    return _svg([
        '<defs><clipPath id="ca-fwin"><rect x="42" y="55" width="34" height="40" rx="2"/></clipPath></defs>',
        f'<rect x="42" y="{fy}" width="34" height="{fh}" fill="#ebebeb" clip-path="url(#ca-fwin)"/>',
        f'<rect x="66" y="{fy}" width="10" height="{fh}" fill="#a8a8a8" clip-path="url(#ca-fwin)"/>',
        f'<rect x="42" y="{fy}" width="8" height="{fh}" fill="#ffffff" clip-path="url(#ca-fwin)"/>',
        f'<rect x="42" y="{fy}" width="34" height="3.2" fill="#ffffff" clip-path="url(#ca-fwin)"/>',
    ])


def pressurized_canister_glass_svg() -> str:
    """Layer-2 untinted opaque glass ticks & crisp inner bezel drawn on top of the tinted liquid fill."""
    return _svg([
        '<rect x="44" y="58" width="2.5" height="12" rx="1" fill="#ffffff"/>',
        '<rect x="44" y="74" width="2.5" height="6" rx="1" fill="#ffffff"/>',
        f'<line x1="68" y1="64" x2="76" y2="64" stroke="{INK}" stroke-width="2.4" stroke-linecap="round"/>',
        f'<line x1="71" y1="75" x2="76" y2="75" stroke="{INK}" stroke-width="2.4" stroke-linecap="round"/>',
        f'<line x1="68" y1="86" x2="76" y2="86" stroke="{INK}" stroke-width="2.4" stroke-linecap="round"/>',
        f'<rect x="41" y="54" width="36" height="42" rx="2.5" fill="none" stroke="{INK}" stroke-width="2.4"/>',
    ])


# ---------------------------------------------------------------------------
# 6. Portable Energy Cell (4 Tiers, Live 0..4 Bars + Auto-Charge LED)
# ---------------------------------------------------------------------------
def portable_energy_cell_svg(composition_cls, spots_fn, bars: int = 0, *, auto_on: bool = False, tier: str = 'basic') -> str:
    tier_idx, t_col, t_hi, t_lo, is_primal = _tier_accent_info(tier)
    ember = hex_color(RGB['ember'])
    ember_hi = hex_color(lighten(RGB['ember'], 0.44))
    ember_lo = hex_color(scale(RGB['ember'], 0.62))
    violet = hex_color(RGB['violet'])
    green = hex_color(LED['green'])
    led_off = hex_color(STEEL_DEEP)
    ivory = hex_color(IVORY)
    light, steel, shade, deep = hex_color(TRIM), hex_color(STEEL), hex_color(STEEL_SHADE), hex_color(STEEL_DEEP)
    cas, cas_lo, well = hex_color(BASE), hex_color(SHADE), hex_color(WELL)
    port_hi, port = hex_color(PORT_LIGHT), hex_color(PORT_METAL)
    cu_hi, cu, cu_lo = hex_color(COPPER_LIGHT), hex_color(COPPER), hex_color(COPPER_DARK)

    d = composition_cls(0.95, (0, 1))
    chassis_grad = d.gradient('pec-chassis', (24, 18), (104, 114), (port_hi, port, cas, cas_lo))
    steel_grad = d.gradient('pec-steel', (22, 16), (104, 112), (light, steel, shade, deep))
    cu_grad = d.gradient('pec-cu', (38, 8), (88, 30), (cu_hi, cu, cu_lo))
    tier_stops = (hex_color(PRIMAL_TEAL), hex_color(PRIMAL_COOL), hex_color(PRIMAL_BODY),
                  hex_color(PRIMAL_WARM), hex_color(PRIMAL_GOLD)) if is_primal else (t_hi, t_col, t_lo)
    tier_grad = d.gradient('pec-tier', (24, 32), (96, 32), tier_stops)

    body = [(25, 28), (33, 21), (88, 21), (101, 30), (101, 108), (89, 117), (33, 117), (25, 109)]
    top_band = [(23, 31), (87, 31), (102, 28), (102, 39), (87, 42), (23, 42)]
    bot_band = [(23, 102), (87, 102), (102, 97), (102, 108), (87, 115), (23, 115)]
    for ox in (38, 70):
        d.silhouette.append(f'<polygon points="{spots_fn(d.fit([(ox, 24), (ox, 11), (ox + 16, 11), (ox + 16, 24)]))}" fill="{INK}" stroke="{INK}" stroke-width="8.0" stroke-linejoin="round"/>')
    for poly_pts in (body, top_band, bot_band):
        d.silhouette.append(f'<polygon points="{spots_fn(d.fit(poly_pts))}" fill="{INK}" stroke="{INK}" stroke-width="8.2" stroke-linejoin="round"/>')

    for ox in (38, 70):
        d.shape([(ox, 24), (ox, 11), (ox + 16, 11), (ox + 16, 24)], cu_grad, joint=2.2)
        d.fill([(ox + 1.5, 12.5), (ox + 8, 12.5), (ox + 8, 22), (ox + 1.5, 22)], cu_hi)
        d.fill([(ox + 11, 12.5), (ox + 14.5, 12.5), (ox + 14.5, 22), (ox + 11, 22)], cu_lo)
        d.stroke([(ox + 2.5, 13.2), (ox + 13.5, 13.2)], ivory, 1.5)
    d.shape(body, chassis_grad, joint=2.6)
    d.fill([(27, 29), (34, 22.5), (87, 22.5), (99, 30.5), (86, 34), (27, 34)], port_hi)
    d.fill([(27, 34), (86, 34), (86, 115), (34, 115), (27, 108)], cas)
    d.fill([(86, 34), (99.5, 31), (99.5, 107), (86, 115)], cas_lo)
    d.stroke([(29, 31), (34, 24), (86, 24)], light, 1.9)
    d.shape(top_band, steel_grad, joint=2.1)
    # Unified 1A tier color inlay on top & bottom collar bands
    d.fill([(26, 33.5), (84, 33.5), (84, 39.5), (26, 39.5)], tier_grad)
    d.fill([(87, 32.5), (100.5, 29.8), (100.5, 38), (87, 40.8)], deep)
    d.shape(bot_band, steel_grad, joint=2.1)
    d.fill([(26, 104.5), (84, 104.5), (84, 110.5), (26, 110.5)], tier_grad)
    d.fill([(87, 103.5), (100.5, 99), (100.5, 107), (87, 113.5)], deep)
    # Ivory tier pips on top header bevel
    for pi in range(tier_idx):
        px = 36 + pi * 9
        d.fill([(px, 24.5), (px + 5.5, 24.5), (px + 5.5, 28.5), (px, 28.5)], ivory)
    d.shape([(34, 46), (78, 46), (78, 98), (34, 98)], well, joint=2.2)

    for idx in range(4):
        bar_num = 4 - idx
        by = 50 + idx * 11.5
        if bar_num <= bars:
            bar_fill = tier_grad if is_primal else ember
            d.fill([(38, by), (74, by), (74, by + 8.5), (38, by + 8.5)], bar_fill)
            if not is_primal:
                d.fill([(38, by), (74, by), (74, by + 2.2), (38, by + 2.2)], ember_hi)
                d.fill([(67, by + 2.2), (74, by + 2.2), (74, by + 8.5), (67, by + 8.5)], ember_lo)
            d.stroke([(40, by + 1.5), (50, by + 1.5)], ivory, 1.3)
        else:
            d.fill([(38, by), (74, by), (74, by + 8.5), (38, by + 8.5)], cas_lo)
            d.fill([(38, by + 6.5), (74, by + 6.5), (74, by + 8.5), (38, by + 8.5)], well)

    d.fill([(89, 52), (96, 50), (96, 58), (89, 60)], green if auto_on else led_off)
    if auto_on:
        d.stroke([(90.5, 53.5), (94.5, 52.2)], '#c8ffe0', 1.3)
    # Right side Ember core plate (always visible even at 0 charge so S5 Ember crystal identity holds in all states!)
    d.shape([(89, 64), (97, 62), (97, 78), (89, 80)], ember, joint=1.6)
    if is_primal:
        # Static Violet Matrix Crystal plate below Ember plate on Primal tier (S5 recipe rule)
        d.shape([(89, 82), (97, 80), (97, 94), (89, 96)], violet, joint=1.6)
    else:
        d.shape([(89, 82), (97, 80), (97, 94), (89, 96)], cu_grad, joint=1.6)
    return d.svg()


# ---------------------------------------------------------------------------
# 7. Energy Core, Bore Core & Wireless Matter Terminal
# ---------------------------------------------------------------------------
def energy_core_svg() -> str:
    ember = hex_color(RGB['ember'])
    ember_hi = hex_color(lighten(RGB['ember'], 0.48))
    ember_lo = hex_color(scale(RGB['ember'], 0.62))
    ember_dp = hex_color(scale(RGB['ember'], 0.36))
    steel_hi, steel, steel_sh, steel_dp = hex_color(TRIM), hex_color(STEEL), hex_color(STEEL_SHADE), hex_color(STEEL_DEEP)
    cas_hi, cas, cas_lo, well = hex_color(HIGHLIGHT), hex_color(BASE), hex_color(SHADE), hex_color(WELL)
    cu_hi, cu, cu_lo = hex_color(COPPER_LIGHT), hex_color(COPPER), hex_color(COPPER_DARK)
    ivory = hex_color(IVORY)

    outer = ((42, 13), (86, 13), (112, 39), (112, 89), (86, 115), (42, 115), (16, 89), (16, 39))
    inner_oct = ((47, 23), (81, 23), (102, 44), (102, 84), (81, 105), (47, 105), (26, 84), (26, 44))
    core_hex = ((64, 28), (94, 46), (94, 82), (64, 100), (34, 82), (34, 46))
    core_tbl = ((64, 40), (82, 51), (82, 77), (64, 88), (46, 77), (46, 51))

    return _svg([
        '<defs>'
        f'<linearGradient id="ec-steel" x1="16" y1="14" x2="112" y2="114" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{steel_hi}"/><stop offset="0.45" stop-color="{steel}"/>'
        f'<stop offset="0.80" stop-color="{steel_sh}"/><stop offset="1" stop-color="{steel_dp}"/></linearGradient>'
        f'<linearGradient id="ec-cu" x1="26" y1="14" x2="100" y2="114" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{cu_hi}"/><stop offset="0.50" stop-color="{cu}"/><stop offset="1" stop-color="{cu_lo}"/></linearGradient>'
        '</defs>',
        f'<polygon points="{_pts(outer)}" fill="{INK}" stroke="{INK}" stroke-width="8.6" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(outer)}" fill="url(#ec-steel)" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(((42, 13), (86, 13), (81, 23), (47, 23)))}" fill="{steel_hi}"/>',
        f'<polygon points="{_pts(((16, 39), (42, 13), (47, 23), (26, 44)))}" fill="#e6eeef"/>',
        f'<polygon points="{_pts(((16, 39), (26, 44), (26, 84), (16, 89)))}" fill="{steel}"/>',
        f'<polygon points="{_pts(((112, 39), (112, 89), (102, 84), (102, 44)))}" fill="{steel_sh}"/>',
        f'<polygon points="{_pts(((112, 89), (86, 115), (81, 105), (102, 84)))}" fill="{steel_dp}"/>',
        f'<polygon points="{_pts(((86, 115), (42, 115), (47, 105), (81, 105)))}" fill="{cas}"/>',
        f'<polygon points="{_pts(((47, 11), (81, 11), (78, 22), (50, 22)))}" fill="url(#ec-cu)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(((50, 106), (78, 106), (81, 117), (47, 117)))}" fill="url(#ec-cu)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(((14, 47), (25, 50), (25, 78), (14, 81)))}" fill="url(#ec-cu)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(((103, 50), (114, 47), (114, 81), (103, 78)))}" fill="url(#ec-cu)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
        f'<line x1="51" y1="14.5" x2="75" y2="14.5" stroke="{ivory}" stroke-width="2.0" stroke-linecap="round"/>',
        f'<polygon points="{_pts(inner_oct)}" fill="{well}" stroke="{INK}" stroke-width="2.8" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(core_hex)}" fill="{ember}" stroke="{INK}" stroke-width="2.8" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(((64, 28), (94, 46), (82, 51), (64, 40)))}" fill="{ember_hi}"/>',
        f'<polygon points="{_pts(((64, 28), (64, 40), (46, 51), (34, 46)))}" fill="#ff9e9e"/>',
        f'<polygon points="{_pts(((34, 46), (46, 51), (46, 77), (34, 82)))}" fill="{ember}"/>',
        f'<polygon points="{_pts(((94, 46), (94, 82), (82, 77), (82, 51)))}" fill="{ember_lo}"/>',
        f'<polygon points="{_pts(((94, 82), (64, 100), (64, 88), (82, 77)))}" fill="{ember_dp}"/>',
        f'<polygon points="{_pts(((34, 82), (46, 77), (64, 88), (64, 100)))}" fill="{ember_lo}"/>',
        f'<polygon points="{_pts(core_tbl)}" fill="{ember}" stroke="{ember_lo}" stroke-width="1.4"/>',
        f'<polygon points="{_pts(((64, 49), (74, 64), (64, 79), (54, 64)))}" fill="{ember_hi}"/>',
        f'<polygon points="{_pts(((64, 54), (69, 64), (64, 72), (59, 64)))}" fill="#fff3e6"/>',
        f'<polygon points="{_pts(((48, 52), (63, 42), (67, 45), (52, 56)))}" fill="#ffffff" fill-opacity="0.72"/>',
        f'<polygon points="{_pts(((27, 37), (37, 27), (48, 38), (38, 48)))}" fill="{cas_hi}" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(((91, 27), (101, 37), (90, 48), (80, 38)))}" fill="{cas}" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(((27, 91), (38, 80), (48, 90), (37, 101)))}" fill="{cas}" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(((90, 80), (101, 91), (91, 101), (80, 90)))}" fill="{cas_lo}" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(outer)}" fill="none" stroke="{INK}" stroke-width="3.0" stroke-linejoin="round"/>',
    ])


def bore_core_svg() -> str:
    steel_hi, steel, steel_sh, steel_dp = hex_color(TRIM), hex_color(STEEL), hex_color(STEEL_SHADE), hex_color(STEEL_DEEP)
    cas_hi, cas, well = hex_color(HIGHLIGHT), hex_color(BASE), hex_color(WELL)
    cu_hi, cu, cu_lo = hex_color(COPPER_LIGHT), hex_color(COPPER), hex_color(COPPER_DARK)
    ivory = hex_color(IVORY)

    def rot(x, y):
        c = s = math.sqrt(0.5)
        return (64.0 + x * c - y * s, 64.0 + x * s + y * c)

    def rpts(coords):
        return _pts([rot(x, y) for x, y in coords])

    shank = ((-13, -55), (13, -55), (17, -43), (-17, -43))
    collar = ((-22, -43), (22, -43), (24, -27), (-24, -27))
    cone = ((-22, -27), (22, -27), (20, -4), (15, 22), (8, 44), (0, 60), (-8, 44), (-15, 22), (-20, -4))
    flute1 = ((-22, -22), (22, -31), (21, -17), (-21, -8))
    flute2 = ((-20, -1), (20, -10), (17, 4), (-17, 13))
    flute3 = ((-16, 19), (16, 11), (12, 24), (-12, 32))
    tip_cone = ((-11, 34), (11, 29), (7, 45), (0, 60), (-7, 45))

    return _svg([
        '<defs>'
        f'<linearGradient id="bc-cu" x1="{rot(-18, -48)[0]:.1f}" y1="{rot(-18, -48)[1]:.1f}" x2="{rot(18, -30)[0]:.1f}" y2="{rot(18, -30)[1]:.1f}" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{cu_hi}"/><stop offset="0.50" stop-color="{cu}"/><stop offset="1" stop-color="{cu_lo}"/></linearGradient>'
        f'<linearGradient id="bc-st" x1="{rot(-22, 0)[0]:.1f}" y1="{rot(-22, 0)[1]:.1f}" x2="{rot(22, 0)[0]:.1f}" y2="{rot(22, 0)[1]:.1f}" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{ivory}"/><stop offset="0.32" stop-color="{steel_hi}"/>'
        f'<stop offset="0.68" stop-color="{steel}"/><stop offset="1" stop-color="{steel_dp}"/></linearGradient>'
        f'<linearGradient id="bc-body" x1="{rot(-20, 0)[0]:.1f}" y1="{rot(-20, 0)[1]:.1f}" x2="{rot(20, 0)[0]:.1f}" y2="{rot(20, 0)[1]:.1f}" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{cas_hi}"/><stop offset="0.50" stop-color="{cas}"/><stop offset="1" stop-color="{well}"/></linearGradient>'
        '</defs>',
        f'<polygon points="{rpts(shank)}" fill="{INK}" stroke="{INK}" stroke-width="8.8" stroke-linejoin="round"/>',
        f'<polygon points="{rpts(collar)}" fill="{INK}" stroke="{INK}" stroke-width="8.8" stroke-linejoin="round"/>',
        f'<polygon points="{rpts(cone)}" fill="{INK}" stroke="{INK}" stroke-width="8.8" stroke-linejoin="round"/>',
        f'<polygon points="{rpts(cone)}" fill="url(#bc-body)" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
        f'<polygon points="{rpts(flute1)}" fill="url(#bc-st)" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
        f'<polygon points="{rpts(flute2)}" fill="url(#bc-st)" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
        f'<polygon points="{rpts(flute3)}" fill="url(#bc-st)" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
        f'<polyline points="{rpts(((-20, -20), (8, -26)))}" fill="none" stroke="#ffffff" stroke-width="2.4" stroke-linecap="round" stroke-opacity="0.82"/>',
        f'<polyline points="{rpts(((-18, 0), (7, -6)))}" fill="none" stroke="#ffffff" stroke-width="2.4" stroke-linecap="round" stroke-opacity="0.82"/>',
        f'<polyline points="{rpts(((-14, 20), (5, 15)))}" fill="none" stroke="#ffffff" stroke-width="2.2" stroke-linecap="round" stroke-opacity="0.82"/>',
        f'<polygon points="{rpts(tip_cone)}" fill="url(#bc-st)" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
        f'<polygon points="{rpts(((-10, 34), (0, 32), (0, 58), (-6, 45)))}" fill="#eef5f7"/>',
        f'<polygon points="{rpts(((0, 32), (10, 30), (6, 45), (0, 58)))}" fill="{steel_sh}"/>',
        f'<polyline points="{rpts(((0, 33), (0, 58)))}" fill="none" stroke="{INK}" stroke-width="1.8" stroke-linecap="round"/>',
        f'<polygon points="{rpts(shank)}" fill="url(#bc-cu)" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
        f'<polygon points="{rpts(((-12, -53), (-3, -53), (-5, -44), (-15, -44)))}" fill="{cu_hi}"/>',
        f'<polygon points="{rpts(collar)}" fill="url(#bc-st)" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
        f'<polygon points="{rpts(((-18, -38), (18, -38), (19, -32), (-19, -32)))}" fill="url(#bc-cu)" stroke="{INK}" stroke-width="1.8" stroke-linejoin="round"/>',
        f'<polyline points="{rpts(((-19, -41), (10, -41)))}" fill="none" stroke="#ffffff" stroke-width="2.2" stroke-linecap="round" stroke-opacity="0.80"/>',
    ])


def wireless_terminal_svg() -> str:
    blue = hex_color(RGB['blue'])
    blue_hi = hex_color(lighten(RGB['blue'], 0.48))
    blue_lo = hex_color(scale(RGB['blue'], 0.62))
    blue_dp = hex_color(scale(RGB['blue'], 0.36))
    mint = hex_color(RGB['mint'])
    mint_hi = hex_color(lighten(RGB['mint'], 0.44))
    mint_dp = hex_color(scale(RGB['mint'], 0.20))
    steel_hi, steel, steel_sh, steel_dp = hex_color(TRIM), hex_color(STEEL), hex_color(STEEL_SHADE), hex_color(STEEL_DEEP)
    cas_hi, cas, cas_lo, well = hex_color(HIGHLIGHT), hex_color(BASE), hex_color(SHADE), hex_color(WELL)
    cu_hi, cu, cu_lo = hex_color(COPPER_LIGHT), hex_color(COPPER), hex_color(COPPER_DARK)
    ivory = hex_color(IVORY)

    body = ((14, 42), (24, 33), (104, 33), (114, 42), (114, 104), (104, 113), (24, 113), (14, 104))
    ant_base = ((23, 25), (37, 25), (39, 36), (21, 36))
    ant_rod = ((26, 12), (34, 12), (35, 27), (25, 27))
    cradle = ((68, 22), (102, 22), (106, 36), (64, 36))
    crystal = ((85, 9), (99, 18), (97, 32), (85, 36), (73, 32), (71, 18))

    return _svg([
        '<defs>'
        f'<linearGradient id="wt-steel" x1="14" y1="33" x2="114" y2="113" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{steel_hi}"/><stop offset="0.40" stop-color="{steel}"/>'
        f'<stop offset="0.80" stop-color="{steel_sh}"/><stop offset="1" stop-color="{steel_dp}"/></linearGradient>'
        f'<linearGradient id="wt-cas" x1="14" y1="36" x2="114" y2="113" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{cas_hi}"/><stop offset="0.45" stop-color="{cas}"/><stop offset="1" stop-color="{cas_lo}"/></linearGradient>'
        f'<linearGradient id="wt-cu" x1="66" y1="22" x2="104" y2="36" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{cu_hi}"/><stop offset="0.52" stop-color="{cu}"/><stop offset="1" stop-color="{cu_lo}"/></linearGradient>'
        '</defs>',
        f'<polygon points="{_pts(ant_rod)}" fill="{INK}" stroke="{INK}" stroke-width="8.4" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(ant_base)}" fill="{INK}" stroke="{INK}" stroke-width="8.6" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(cradle)}" fill="{INK}" stroke="{INK}" stroke-width="8.6" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(crystal)}" fill="{INK}" stroke="{INK}" stroke-width="8.6" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(body)}" fill="{INK}" stroke="{INK}" stroke-width="8.8" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(ant_rod)}" fill="url(#wt-steel)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
        f'<rect x="26" y="12" width="8" height="5" rx="1.5" fill="{cu}" stroke="{INK}" stroke-width="1.6"/>',
        f'<line x1="27.5" y1="14" x2="32.5" y2="14" stroke="{ivory}" stroke-width="1.4" stroke-linecap="round"/>',
        f'<polygon points="{_pts(ant_base)}" fill="url(#wt-cas)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(body)}" fill="url(#wt-cas)" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(((14, 42), (24, 33), (104, 33), (114, 42), (105, 44), (23, 44)))}" fill="{steel}"/>',
        f'<polyline points="{_pts(((19, 40), (25, 35), (101, 35)))}" fill="none" stroke="{steel_hi}" stroke-width="2.4" stroke-linecap="round"/>',
        f'<polygon points="{_pts(((14, 42), (20, 44), (20, 98), (14, 104)))}" fill="{cas_hi}" fill-opacity="0.55"/>',
        f'<polygon points="{_pts(((108, 44), (114, 42), (114, 104), (108, 98)))}" fill="{well}" fill-opacity="0.55"/>',
        f'<polygon points="{_pts(((14, 98), (114, 98), (114, 104), (104, 113), (24, 113), (14, 104)))}" fill="url(#wt-steel)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
        f'<rect x="46" y="103" width="36" height="7" rx="2" fill="{cu}" stroke="{INK}" stroke-width="1.8"/>',
        f'<line x1="49" y1="105" x2="78" y2="105" stroke="{cu_hi}" stroke-width="1.6" stroke-linecap="round"/>',
        f'<rect x="22" y="45" width="84" height="38" rx="5" fill="{well}" stroke="{INK}" stroke-width="2.6"/>',
        f'<rect x="25" y="48" width="78" height="32" rx="3" fill="{mint_dp}"/>',
        f'<rect x="29" y="52" width="18" height="18" rx="3" fill="{hex_color(scale(RGB["mint"], 0.42))}" stroke="{mint}" stroke-width="1.6"/>',
        f'<polygon points="{_pts(((38, 55), (43, 61), (38, 67), (33, 61)))}" fill="{mint_hi}"/>',
        f'<rect x="29" y="73" width="18" height="4" rx="1.2" fill="{blue}"/>',
        f'<rect x="52" y="52" width="34" height="5" rx="1.5" fill="{mint_hi}"/>',
        f'<rect x="90" y="52" width="9" height="5" rx="1.5" fill="{blue}"/>',
        f'<rect x="52" y="61" width="44" height="4.2" rx="1.2" fill="{mint}"/>',
        f'<rect x="52" y="69" width="30" height="4.2" rx="1.2" fill="{hex_color(scale(RGB["mint"], 0.72))}"/>',
        f'<polygon points="{_pts(((26, 48), (44, 48), (32, 80), (25, 80)))}" fill="#ffffff" fill-opacity="0.11"/>',
        f'<rect x="24" y="87" width="21" height="8.5" rx="2" fill="{steel}" stroke="{INK}" stroke-width="1.8"/>',
        f'<rect x="49" y="87" width="21" height="8.5" rx="2" fill="{steel}" stroke="{INK}" stroke-width="1.8"/>',
        f'<rect x="74" y="87" width="30" height="8.5" rx="2" fill="{blue}" stroke="{INK}" stroke-width="1.8"/>',
        f'<line x1="27" y1="89" x2="42" y2="89" stroke="{steel_hi}" stroke-width="1.4" stroke-linecap="round"/>',
        f'<line x1="52" y1="89" x2="67" y2="89" stroke="{steel_hi}" stroke-width="1.4" stroke-linecap="round"/>',
        f'<line x1="77" y1="89" x2="101" y2="89" stroke="{blue_hi}" stroke-width="1.5" stroke-linecap="round"/>',
        f'<polygon points="{_pts(cradle)}" fill="url(#wt-steel)" stroke="{INK}" stroke-width="2.2" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(((67, 29), (103, 29), (105, 35), (65, 35)))}" fill="url(#wt-cu)" stroke="{INK}" stroke-width="1.8" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(crystal)}" fill="{blue}" stroke="{INK}" stroke-width="2.6" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(((85, 9), (71, 18), (78, 22), (85, 17)))}" fill="{blue_hi}"/>',
        f'<polygon points="{_pts(((85, 9), (99, 18), (92, 22), (85, 17)))}" fill="{blue}"/>',
        f'<polygon points="{_pts(((71, 18), (78, 22), (79, 31), (73, 32)))}" fill="{blue}"/>',
        f'<polygon points="{_pts(((78, 22), (92, 22), (91, 31), (85, 35), (79, 31)))}" fill="{blue}"/>',
        f'<polygon points="{_pts(((92, 22), (99, 18), (97, 32), (91, 31)))}" fill="{blue_lo}"/>',
        f'<polygon points="{_pts(((79, 31), (91, 31), (85, 36)))}" fill="{blue_dp}"/>',
        f'<polyline points="{_pts(((74, 18), (85, 11.5), (95, 17.5)))}" fill="none" stroke="#ffffff" stroke-width="2.0" stroke-linecap="round" stroke-opacity="0.80"/>',
        f'<rect x="70" y="30" width="30" height="5" rx="1.5" fill="url(#wt-steel)" stroke="{INK}" stroke-width="1.8"/>',
        f'<line x1="73" y1="32" x2="96" y2="32" stroke="{steel_hi}" stroke-width="1.3" stroke-linecap="round"/>',
    ])


# ---------------------------------------------------------------------------
# Research Data Disk (Ice hue) & Reusable Chemical Catalysts (Violet hue)
# ---------------------------------------------------------------------------
def research_disk_svg() -> str:
    """Style-B archival optical Research Data Disk wearing exact Ice Matrix Crystal hue (#d7d1bc)."""
    ice = hex_color(RGB['ice'])
    ice_hi = hex_color(lighten(RGB['ice'], 0.36))
    ice_lo = hex_color(scale(RGB['ice'], 0.66))
    ice_dp = hex_color(scale(RGB['ice'], 0.30))
    steel_hi, steel, steel_sh, steel_dp = hex_color(TRIM), hex_color(STEEL), hex_color(STEEL_SHADE), hex_color(STEEL_DEEP)
    cas_hi, cas, cas_lo, well = hex_color(HIGHLIGHT), hex_color(BASE), hex_color(SHADE), hex_color(WELL)
    cu_hi, cu, cu_lo = hex_color(COPPER_LIGHT), hex_color(COPPER), hex_color(COPPER_DARK)
    outer = ((18, 16), (94, 16), (110, 32), (110, 108), (102, 114), (26, 114), (18, 108))
    return _svg([
        '<defs>'
        f'<linearGradient id="rd-body" x1="18" y1="16" x2="110" y2="114" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{cas_hi}"/><stop offset="0.55" stop-color="{cas}"/><stop offset="1" stop-color="{cas_lo}"/></linearGradient>'
        f'<linearGradient id="rd-shutter" x1="34" y1="16" x2="88" y2="42" gradientUnits="userSpaceOnUse">'
        f'<stop offset="0" stop-color="{steel_hi}"/><stop offset="0.5" stop-color="{steel}"/><stop offset="1" stop-color="{steel_dp}"/></linearGradient>'
        '</defs>',
        f'<polygon points="{_pts(outer)}" fill="{INK}" stroke="{INK}" stroke-width="8.6" stroke-linejoin="round"/>',
        f'<polygon points="{_pts(outer)}" fill="url(#rd-body)" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
        f'<polyline points="{_pts(((22, 105), (22, 20), (92, 20)))}" fill="none" stroke="{steel_hi}" stroke-width="2.2" stroke-linecap="round" stroke-opacity="0.72"/>',
        # Top sliding metal shutter & data slot
        f'<rect x="34" y="16" width="52" height="24" rx="2" fill="url(#rd-shutter)" stroke="{INK}" stroke-width="2.2"/>',
        f'<rect x="64" y="20" width="14" height="16" rx="1.5" fill="{well}" stroke="{INK}" stroke-width="1.8"/>',
        f'<rect x="39" y="21" width="18" height="5" rx="1" fill="{ice}"/>',
        # Central recessed optical platter window with exact Ice crystal inlay ring & spindle
        f'<circle cx="64" cy="74" r="30" fill="{well}" stroke="{INK}" stroke-width="2.6"/>',
        f'<circle cx="64" cy="74" r="24" fill="{ice_dp}" stroke="{ice_lo}" stroke-width="2.0"/>',
        f'<circle cx="64" cy="74" r="19" fill="{ice}"/>',
        f'<path d="M 48,66 A 18,18 0 0 1 76,60 L 70,67 A 10,10 0 0 0 55,70 Z" fill="{ice_hi}"/>',
        f'<circle cx="64" cy="74" r="10.5" fill="{steel}" stroke="{INK}" stroke-width="2.0"/>',
        f'<circle cx="64" cy="74" r="4.5" fill="{well}" stroke="{INK}" stroke-width="1.6"/>',
        # Bottom Ice status plate & copper edge contacts
        f'<rect x="26" y="102" width="22" height="8" rx="1.5" fill="{ice}" stroke="{INK}" stroke-width="1.6"/>',
        f'<rect x="54" y="103" width="12" height="8" rx="1.2" fill="{cu_hi}" stroke="{INK}" stroke-width="1.5"/>',
        f'<rect x="70" y="103" width="12" height="8" rx="1.2" fill="{cu}" stroke="{INK}" stroke-width="1.5"/>',
        f'<rect x="86" y="103" width="12" height="8" rx="1.2" fill="{cu_lo}" stroke="{INK}" stroke-width="1.5"/>',
    ])


def catalyst_mesh_svg(kind: str) -> str:
    """Style-B reusable Chemical Reactor catalyst cartridge wearing exact Violet Matrix Crystal hue (#b381e8)."""
    violet = hex_color(RGB['violet'])
    violet_hi = hex_color(lighten(RGB['violet'], 0.42))
    violet_lo = hex_color(scale(RGB['violet'], 0.62))
    steel_hi, steel, steel_sh, steel_dp = hex_color(TRIM), hex_color(STEEL), hex_color(STEEL_SHADE), hex_color(STEEL_DEEP)
    cas_hi, cas, cas_lo, well = hex_color(HIGHLIGHT), hex_color(BASE), hex_color(SHADE), hex_color(WELL)
    cu_hi, cu, cu_lo = hex_color(COPPER_LIGHT), hex_color(COPPER), hex_color(COPPER_DARK)
    ivory = hex_color(IVORY)

    if kind == 'platinum_catalyst':
        # Octagonal precision platinum-white woven catalytic gauze mesh with Violet reaction core
        outer = ((36, 14), (92, 14), (114, 36), (114, 92), (92, 114), (36, 114), (14, 92), (14, 36))
        inner = ((41, 24), (87, 24), (104, 41), (104, 87), (87, 104), (41, 104), (24, 87), (24, 41))
        parts = [
            '<defs>'
            f'<linearGradient id="pc-fr" x1="14" y1="14" x2="114" y2="114" gradientUnits="userSpaceOnUse">'
            f'<stop offset="0" stop-color="{steel_hi}"/><stop offset="0.45" stop-color="{steel}"/><stop offset="1" stop-color="{steel_dp}"/></linearGradient>'
            '</defs>',
            f'<polygon points="{_pts(outer)}" fill="{INK}" stroke="{INK}" stroke-width="8.8" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(outer)}" fill="url(#pc-fr)" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
            f'<polyline points="{_pts(((20, 88), (20, 38), (38, 20), (88, 20)))}" fill="none" stroke="#ffffff" stroke-width="2.2" stroke-linecap="round" stroke-opacity="0.78"/>',
            f'<polygon points="{_pts(inner)}" fill="{well}" stroke="{INK}" stroke-width="2.6" stroke-linejoin="round"/>',
        ]
        # Bright platinum-ivory woven diagonal catalytic gauze lines
        for d in range(-42, 43, 14):
            parts.append(f'<line x1="{max(28, 64 + d - 34)}" y1="{max(28, 64 - d - 34)}" x2="{min(100, 64 + d + 34)}" y2="{min(100, 64 - d + 34)}" stroke="{ivory}" stroke-width="3.2" stroke-linecap="round"/>')
            parts.append(f'<line x1="{max(28, 64 + d - 34)}" y1="{min(100, 64 + d + 34)}" x2="{min(100, 64 + d + 34)}" y2="{max(28, 64 + d - 34)}" stroke="{steel_hi}" stroke-width="2.6" stroke-linecap="round"/>')
        # Central faceted Violet Matrix Crystal ring & diamond plate (exact RGB['violet'])
        parts.extend([
            f'<polygon points="{_pts(inner)}" fill="none" stroke="{INK}" stroke-width="3.2" stroke-linejoin="round"/>',
            f'<polygon points="64,43 85,64 64,85 43,64" fill="{violet}" stroke="{INK}" stroke-width="2.8" stroke-linejoin="round"/>',
            f'<polygon points="64,47 74,57 64,62 54,57" fill="{violet_hi}"/>',
            f'<polygon points="64,73 74,69 64,81 54,69" fill="{violet_lo}"/>',
            f'<rect x="55" y="57" width="18" height="14" rx="2" fill="{violet}"/>',
            # Corner bolts
            f'<circle cx="40" cy="20" r="3" fill="{cas}" stroke="{INK}" stroke-width="1.4"/>',
            f'<circle cx="88" cy="20" r="3" fill="{cas}" stroke="{INK}" stroke-width="1.4"/>',
            f'<circle cx="40" cy="108" r="3" fill="{cas}" stroke="{INK}" stroke-width="1.4"/>',
            f'<circle cx="88" cy="108" r="3" fill="{cas}" stroke="{INK}" stroke-width="1.4"/>',
        ])
        return _svg(parts)

    if kind == 'nickel_catalyst':
        # Chamfered hexagonal industrial nickel-steel honeycomb catalyst plate with Violet bars
        outer = ((64, 12), (110, 38), (110, 90), (64, 116), (18, 90), (18, 38))
        inner = ((64, 24), (99, 44), (99, 84), (64, 104), (29, 84), (29, 44))
        parts = [
            '<defs>'
            f'<linearGradient id="nc-fr" x1="18" y1="12" x2="110" y2="116" gradientUnits="userSpaceOnUse">'
            f'<stop offset="0" stop-color="{cas_hi}"/><stop offset="0.5" stop-color="{cas}"/><stop offset="1" stop-color="{cas_lo}"/></linearGradient>'
            '</defs>',
            f'<polygon points="{_pts(outer)}" fill="{INK}" stroke="{INK}" stroke-width="8.8" stroke-linejoin="round"/>',
            f'<polygon points="{_pts(outer)}" fill="url(#nc-fr)" stroke="{INK}" stroke-width="2.4" stroke-linejoin="round"/>',
            f'<polyline points="{_pts(((22, 86), (22, 40), (64, 16), (105, 40)))}" fill="none" stroke="{steel_hi}" stroke-width="2.2" stroke-linecap="round" stroke-opacity="0.72"/>',
            f'<polygon points="{_pts(inner)}" fill="{steel_sh}" stroke="{INK}" stroke-width="2.6" stroke-linejoin="round"/>',
        ]
        # Perforated honeycomb catalyst cells
        for cx, cy in ((64, 42), (46, 53), (82, 53), (46, 75), (82, 75), (64, 86)):
            parts.append(f'<circle cx="{cx}" cy="{cy}" r="7.5" fill="{well}" stroke="{steel_hi}" stroke-width="1.8"/>')
            parts.append(f'<circle cx="{cx}" cy="{cy}" r="3.6" fill="{cu}"/>')
        # Central Violet reaction core & top/bottom Violet alignment strips (exact RGB['violet'])
        parts.extend([
            f'<polygon points="64,49 78,57 78,71 64,79 50,71 50,57" fill="{violet}" stroke="{INK}" stroke-width="2.6" stroke-linejoin="round"/>',
            f'<polygon points="64,52 75,58 64,63 53,58" fill="{violet_hi}"/>',
            f'<rect x="54" y="60" width="20" height="10" rx="1.5" fill="{violet}"/>',
            f'<rect x="54" y="18" width="20" height="6" rx="1.5" fill="{violet}" stroke="{INK}" stroke-width="1.4"/>',
            f'<rect x="54" y="104" width="20" height="6" rx="1.5" fill="{violet}" stroke="{INK}" stroke-width="1.4"/>',
        ])
        return _svg(parts)

    raise ValueError(f'Unknown catalyst kind: {kind}')
