#!/usr/bin/env python3
"""Deterministically paint all 21 ReMatter dust, powder, core mineral and blend item icons.

Uses the immutable grayscale Style-B dust relief master under artwork/style-b-masters/master_dust.png
(locked by SHA-256) and a three-zone cel-shaded luminance ramp with binary outer alpha (0 or 255)
so ReMatter dusts match the clean Style-B inventory look without hand-edited PNGs or third-party
imaging dependencies. Runs on pure Python stdlib in both generation and --check modes.
"""
from __future__ import annotations

import argparse
import hashlib
import math
from pathlib import Path

from generated_files import GeneratedFiles
from item_alpha import decode_rgba, encode_rgba, harden_rgba

ROOT = Path(__file__).resolve().parents[1]
MASTER_PATH = ROOT / 'artwork/style-b-masters/master_dust.png'
MASTER_SHA256 = 'f1e077a2f3d71f5b4f53d90e7734679f7e13dcd2fdf5e0632ddb5cb6a5a72edc'
TEX_DIR = ROOT / 'src/main/resources/assets/rematter/textures/item'

# Blend hints: (target_rgb, cx_frac, cy_frac, rx_px, ry_px, strength) applied to the base tint
# before the 3-zone luminance ramp so shadows, ridges and contours stay razor-sharp.
# Flecks: (core_rgb, edge_rgb, [(x, y), ...]) painted as crisp 1-px crosses inside opaque dust pixels.
LAPIS_FLECKS = (
    (244, 214, 108),
    (194, 158, 66),
    ((56, 56), (44, 72), (69, 64), (58, 79), (78, 76), (38, 84)),
)
LUMIVEX_FLECKS = (
    (255, 242, 168),
    (228, 182, 68),
    ((58, 52), (46, 70), (70, 62), (60, 82), (79, 76)),
)

# Spec per item: (base_rgb, flash_blend, hints, flecks)
DUST_SPECS: dict[str, tuple[tuple[int, int, int], float, tuple, tuple | None]] = {
    # Standard crushed powders & dusts
    'copper_dust': ((213, 134, 87), 0.84, (), None),
    'iron_dust': ((162, 174, 182), 0.84, (), None),
    'gold_dust': ((213, 166, 58), 0.84, (), None),
    'amethyst_dust': ((155, 111, 176), 0.84, (), None),
    'diamond_powder': ((101, 185, 201), 0.84, (), None),
    'emerald_dust': ((96, 183, 128), 0.84, (), None),
    'lapis_dust': ((83, 125, 183), 0.84, (), LAPIS_FLECKS),
    'netherite_powder': ((76, 68, 76), 0.36, (), None),
    'ender_pearl_powder': ((94, 163, 151), 0.84, (), None),
    # ReMatter workshop metals & core mineral dusts
    'lumivex_dust': (
        (214, 146, 62),
        0.84,
        (((246, 204, 86), 0.46, 0.48, 30.0, 26.0, 0.58),),
        LUMIVEX_FLECKS,
    ),
    'rhevon_dust': (
        (140, 128, 132),
        0.84,
        (((214, 108, 86), 0.60, 0.56, 30.0, 26.0, 0.72),),
        None,
    ),
    'argil': ((120, 144, 184), 0.84, (), None),
    'lumin': ((198, 140, 65), 0.84, (), None),
    'rhedon': ((184, 60, 65), 0.84, (), None),
    'silith': ((198, 169, 118), 0.84, (), None),
    'virel': ((214, 146, 174), 0.84, (), None),
    # ReMatter multi-material sintering blends
    'matrix_blend': (
        (183, 171, 157),
        0.84,
        (((182, 162, 134), 0.62, 0.68, 28.0, 22.0, 0.45),),
        None,
    ),
    'virelite_blend': (
        (232, 214, 196),
        0.84,
        (
            ((108, 134, 180), 0.66, 0.60, 34.0, 28.0, 0.86),
            ((214, 142, 172), 0.34, 0.62, 26.0, 22.0, 0.56),
        ),
        None,
    ),
    'diamond_matrix_blend': (
        (196, 190, 174),
        0.84,
        (
            ((78, 212, 224), 0.58, 0.52, 30.0, 26.0, 0.78),
            ((232, 206, 126), 0.38, 0.68, 22.0, 18.0, 0.42),
        ),
        None,
    ),
    'ender_conductor_blend': (
        (182, 164, 134),
        0.84,
        (
            ((66, 188, 152), 0.60, 0.56, 30.0, 25.0, 0.72),
            ((222, 156, 86), 0.38, 0.66, 24.0, 20.0, 0.52),
        ),
        None,
    ),
    'netherite_sheath_blend': (
        (78, 70, 80),
        0.42,
        (((208, 152, 168), 0.60, 0.52, 28.0, 24.0, 0.74),),
        None,
    ),
}

DUST_NAMES: tuple[str, ...] = tuple(DUST_SPECS)


def _blend_rgb(a: tuple[int, int, int], b: tuple[int, int, int], t: float) -> tuple[int, int, int]:
    t = 0.0 if t < 0.0 else (1.0 if t > 1.0 else t)
    return (
        int(round(a[0] + (b[0] - a[0]) * t)),
        int(round(a[1] + (b[1] - a[1]) * t)),
        int(round(a[2] + (b[2] - a[2]) * t)),
    )


def _load_master() -> tuple[int, int, list[bytearray], float]:
    if not MASTER_PATH.is_file():
        raise ValueError(f'Missing Style-B dust relief master: {MASTER_PATH.relative_to(ROOT)}')
    raw = MASTER_PATH.read_bytes()
    actual_sha = hashlib.sha256(raw).hexdigest()
    if actual_sha != MASTER_SHA256:
        raise ValueError(
            f'Style-B dust relief master changed: {MASTER_PATH.relative_to(ROOT)} '
            f'({actual_sha} != {MASTER_SHA256})'
        )
    w, h, rows = decode_rgba(raw)
    lums = sorted(
        0.299 * rows[y][x * 4] + 0.587 * rows[y][x * 4 + 1] + 0.114 * rows[y][x * 4 + 2]
        for y in range(h)
        for x in range(w)
        if rows[y][x * 4 + 3] >= 128
        and (0.299 * rows[y][x * 4] + 0.587 * rows[y][x * 4 + 1] + 0.114 * rows[y][x * 4 + 2]) >= 48.0
    )
    mid = lums[int(len(lums) * 0.52)]
    return w, h, rows, mid


def paint_dust(
    w: int,
    h: int,
    master_rows: list[bytearray],
    mid: float,
    base: tuple[int, int, int],
    flash_blend: float,
    hints: tuple,
    flecks: tuple | None,
) -> bytes:
    """Apply the three-zone cel-shaded luminance ramp to the grayscale dust master."""
    out_rows = [bytearray(w * 4) for _ in range(h)]
    mid_span = max(1.0, mid - 46.0)
    hi_span = max(1.0, 255.0 - mid)
    for y in range(h):
        mrow = master_rows[y]
        orow = out_rows[y]
        for x in range(w):
            off = x * 4
            if mrow[off + 3] < 128:
                continue
            lum = 0.299 * mrow[off] + 0.587 * mrow[off + 1] + 0.114 * mrow[off + 2]
            bcol = base
            if hints:
                for hcol, cx_f, cy_f, rx, ry, strength in hints:
                    dx = (x - w * cx_f) / rx
                    dy = (y - h * cy_f) / ry
                    d2 = dx * dx + dy * dy
                    if d2 < 1.0:
                        bcol = _blend_rgb(bcol, hcol, (1.0 - d2) * strength)
            ink = (int(round(bcol[0] * 0.17)), int(round(bcol[1] * 0.17)), int(round(bcol[2] * 0.17)))
            flash = _blend_rgb(bcol, (250, 248, 244), flash_blend)
            if lum <= 46.0:
                rgb = _blend_rgb((18, 20, 24), ink, (lum / 46.0) * 0.65)
            elif lum <= mid:
                t = math.pow((lum - 46.0) / mid_span, 1.05)
                rgb = _blend_rgb(_blend_rgb(ink, bcol, 0.28), bcol, t)
            else:
                t = math.pow((lum - mid) / hi_span, 1.08)
                rgb = _blend_rgb(bcol, flash, t)
            orow[off] = rgb[0]
            orow[off + 1] = rgb[1]
            orow[off + 2] = rgb[2]
            orow[off + 3] = 255

    if flecks is not None:
        f_core, f_edge, coords = flecks
        for fx, fy in coords:
            for dy in (-1, 0, 1):
                for dx in (-1, 0, 1):
                    if abs(dx) + abs(dy) > 1:
                        continue
                    nx, ny = fx + dx, fy + dy
                    if 0 <= nx < w and 0 <= ny < h:
                        off = nx * 4
                        if out_rows[ny][off + 3] == 255:
                            col = f_core if (dx == 0 and dy == 0) else f_edge
                            out_rows[ny][off] = col[0]
                            out_rows[ny][off + 1] = col[1]
                            out_rows[ny][off + 2] = col[2]

    hardened = harden_rgba(w, h, out_rows)
    return encode_rgba(w, h, hardened)


def generate(check: bool = False) -> None:
    w, h, master_rows, mid = _load_master()
    out = GeneratedFiles(ROOT, check)
    for name, (base, flash_blend, hints, flecks) in sorted(DUST_SPECS.items()):
        rendered = paint_dust(w, h, master_rows, mid, base, flash_blend, hints, flecks)
        out.bytes(TEX_DIR / f'{name}.png', rendered)
    print(f"{'Verified' if check else 'Generated'} {out.count} Style-B dust, powder and blend icons.")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true')
    generate(parser.parse_args().check)


if __name__ == '__main__':
    main()
