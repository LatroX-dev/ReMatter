#!/usr/bin/env python3
"""Render animated CurseForge / listing logos directly from ReMatter's shipped 3D models and animations.

Each logo uses the real block models, Connected Glass CTM panes, animated .mcmeta texture strips,
and MachineRenderer / IndustrialModuleRenderer motion equations on a transparent square canvas.

LISTING_LOGO selects the active project listing logo with a one-line change:
  - "chemical_processor" (active): animated upgrade of the classic single-block Chemical Processor
    with twin violet reaction columns pumping animated bubbling fluid in opposite phase, gliding
    manifold shuttle, and glowing status LED.
  - "material_synthesizer": single-block Material Synthesizer firing a Leaf-green energy beam
    with traveling pulses as a faceted Matrix Crystal materializes on the growth tray.
  - "decomposer": single-block Decomposer clamping its heavy steel crusher jaws onto a glowing
    sample crystal between animated Copper contact plates.
  - "deep_extractor": single-block Deep-Core Extractor plunging its steel bore bit into a pulsing
    Mint extraction laser beam between animated Mint coils.
  - "dimensional_entangled_link": single-block Dimensional Entangled Link with oversized animated
    front rift console and top 3D Blue+Primal vortex orb.
  - "primal_reactor": full 5x5x5 isometric Primal Reactor with animated Primal containment veins,
    Connected Glass windows, roof skylight, 8 active modules firing prismatic and Ember beams with
    traveling pulses, 3 counter-rotating gimbal rings, tumbling singularity core, and 4 motes.
  - "energy_reactor": full 5x5x5 isometric Energy Reactor with Ember Fuel Cores, Blue Induction
    Coils, counter-rotating Coolant Overdrive ring, and pulsing Ember-Amber fusion core.

Usage:
  python3 tools/generate_listing_logo.py                  render the active logo (WebP + PNG)
  python3 tools/generate_listing_logo.py --all            also write alternatives under artwork/listing/alternatives/
  python3 tools/generate_listing_logo.py --check          verify recorded checksums (stdlib-only, no PIL/numpy needed)
  python3 tools/generate_listing_logo.py --sheets DIR     write 6-frame inspection contact sheets to DIR
"""
from __future__ import annotations

import argparse
from concurrent.futures import ProcessPoolExecutor
import hashlib
import json
import math
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "src/main/resources/assets/rematter"
OUT = ROOT / "artwork/listing"
ALTS = OUT / "alternatives"
RECORD = OUT / "rendered.json"

# One-line switch selecting the integrated CurseForge listing logo.
LISTING_LOGO = "chemical_processor"
LOOKS = (
    "material_synthesizer",
    "chemical_processor",
    "decomposer",
    "deep_extractor",
    "dimensional_entangled_link",
    "primal_reactor",
    "energy_reactor",
)

# Output specification: 512x512 square RGBA (CurseForge requires >= 400x400 square).
OUT_SIZE = 512
SUPER_SIZE = 768
FRAMES = 64
FRAME_MS = 50  # 64 * 50ms = 3.20s seamless loop at exact 20 FPS (matching Minecraft's 20 TPS)
WEBP_QUALITY = 80
WEBP_QUALITY_BENCH = 88

# Exact palette values from docs/visual-style.md & UiPalette.java (RGB 0..255).
PAL_PRIMAL_TEAL = (0x46, 0xE0, 0xC8)
PAL_PRIMAL_COOL = (0x5C, 0xC8, 0xFF)
PAL_PRIMAL_BODY = (0x8A, 0x5C, 0xFF)
PAL_PRIMAL_WARM = (0xFF, 0x6A, 0xD5)
PAL_PRIMAL_GOLD = (0xFF, 0xB3, 0x7A)
PAL_PRIMAL_CORE = (0xFF, 0xFF, 0xFF)
PAL_MOTION_STEEL = (0x9A, 0xA6, 0xAB)  # family_palette.STEEL for crisp 3D gimbal contrast around glowing rings
PAL_EMBER = (0xEA, 0x48, 0x48)
PAL_AMBER = (0xE3, 0xA9, 0x4B)
PAL_BLUE = (0x67, 0x94, 0xF1)
PAL_LEAF = (0x7D, 0xD2, 0x7F)
PAL_MINT = (0x57, 0xCD, 0xDB)
PAL_COPPER = (0xDC, 0x89, 0x4F)
PAL_VIOLET = (0xB3, 0x81, 0xE8)
PAL_ACCENT = (0x52, 0xD7, 0xC8)

# Box corner order matching Minecraft texture space: top-left, top-right, bottom-right, bottom-left.
CORNERS = {
    "north": ((1, 1, 0), (0, 1, 0), (0, 0, 0), (1, 0, 0)),
    "south": ((0, 1, 1), (1, 1, 1), (1, 0, 1), (0, 0, 1)),
    "west": ((0, 1, 0), (0, 1, 1), (0, 0, 1), (0, 0, 0)),
    "east": ((1, 1, 1), (1, 1, 0), (1, 0, 0), (1, 0, 1)),
    "up": ((0, 1, 0), (1, 1, 0), (1, 1, 1), (0, 1, 1)),
    "down": ((0, 0, 1), (1, 0, 1), (1, 0, 0), (0, 0, 0)),
}
NORMALS = {
    "north": (0.0, 0.0, -1.0),
    "south": (0.0, 0.0, 1.0),
    "west": (-1.0, 0.0, 0.0),
    "east": (1.0, 0.0, 0.0),
    "up": (0.0, 1.0, 0.0),
    "down": (0.0, -1.0, 0.0),
}
DIR_OFFSETS = {
    "north": (0, 0, -1),
    "south": (0, 0, 1),
    "west": (-1, 0, 0),
    "east": (1, 0, 0),
    "up": (0, 1, 0),
    "down": (0, -1, 0),
}
# Exact ConnectedGlassModel.java TANGENTS (top, right, bottom, left).
CTM_TANGENTS = {
    "north": ("up", "west", "down", "east"),
    "east": ("up", "north", "down", "south"),
    "south": ("up", "east", "down", "west"),
    "west": ("up", "south", "down", "north"),
    "up": ("south", "west", "north", "east"),
    "down": ("north", "west", "south", "east"),
}

# Field ring coordinates from tools/renderer_parts.py.
FIELD_OUTER = (
    ((-5.5, -0.5, -5.5), (5.5, 0.5, -4.5)),
    ((-5.5, -0.5, 4.5), (5.5, 0.5, 5.5)),
    ((-5.5, -0.5, -4.5), (-4.5, 0.5, 4.5)),
    ((4.5, -0.5, -4.5), (5.5, 0.5, 4.5)),
)
FIELD_INNER = (
    ((-3.0, -0.5, -3.0), (3.0, 0.5, -2.0)),
    ((-3.0, -0.5, 2.0), (3.0, 0.5, 3.0)),
    ((-3.0, -0.5, -2.0), (-2.0, 0.5, 2.0)),
    ((2.0, -0.5, -2.0), (3.0, 0.5, 2.0)),
)


def sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def check_recorded() -> int:
    """Stdlib-only verification of rendered outputs against artwork/listing/rendered.json."""
    if not RECORD.is_file():
        print(f"Missing {RECORD.relative_to(ROOT)}; run python3 tools/generate_listing_logo.py --all", file=sys.stderr)
        return 1
    data = json.loads(RECORD.read_text(encoding="utf-8"))
    if data.get("active") != LISTING_LOGO:
        print(
            f"Active logo mismatch: LISTING_LOGO={LISTING_LOGO!r} != rendered.json active={data.get('active')!r}",
            file=sys.stderr,
        )
        return 1
    problems = []
    for rel, expected in sorted(data.get("files", {}).items()):
        path = ROOT / rel
        if not path.is_file():
            problems.append(f"missing {rel}")
            continue
        actual = sha256(path)
        if actual != expected:
            problems.append(f"checksum mismatch on {rel}")
    if problems:
        print("Listing logo check failed:\n  " + "\n  ".join(problems), file=sys.stderr)
        return 1
    print(f"Verified listing logo ({LISTING_LOGO}); {len(data.get('files', {}))} rendered files match rendered.json.")
    return 0


# ---------------------------------------------------------------------------
# Color & animation math (matching UiPalette.java & WorkEnvelope.java)
# ---------------------------------------------------------------------------

def mix_rgb(c1, c2, t: float):
    t = max(0.0, min(1.0, t))
    return (
        c1[0] * (1.0 - t) + c2[0] * t,
        c1[1] * (1.0 - t) + c2[1] * t,
        c1[2] * (1.0 - t) + c2[2] * t,
    )


def tint_rgb(c, amount: float):
    return mix_rgb(c, (255.0, 255.0, 255.0), amount)


def scale_rgb(c, factor: float):
    factor = max(0.0, min(1.0, factor))
    return (c[0] * factor, c[1] * factor, c[2] * factor)


def primal_spectrum(cycle: float):
    t = cycle - math.floor(cycle)
    pos = (t * 2.0 if t < 0.5 else (1.0 - t) * 2.0) * 4.0
    stops = (PAL_PRIMAL_TEAL, PAL_PRIMAL_COOL, PAL_PRIMAL_BODY, PAL_PRIMAL_WARM, PAL_PRIMAL_GOLD)
    i = min(3, int(pos))
    return mix_rgb(stops[i], stops[i + 1], pos - i)


def work_ease(t: float) -> float:
    t = max(0.0, min(1.0, t))
    return t * t * (3.0 - 2.0 * t)


# ---------------------------------------------------------------------------
# Lazy NumPy / PIL 3D rasterizer
# ---------------------------------------------------------------------------

_MODEL_CACHE: dict[str, dict] = {}
_TEX_CACHE: dict[str, tuple] = {}


def _load_model(ref: str) -> dict:
    key = ref.removeprefix("rematter:")
    if key not in _MODEL_CACHE:
        model = json.loads((ASSETS / "models" / f"{key}.json").read_text(encoding="utf-8"))
        if model.get("parent", "").startswith("rematter:"):
            base = _load_model(model["parent"])
            model = {**base, **model, "textures": {**base.get("textures", {}), **model.get("textures", {})}}
        _MODEL_CACHE[key] = model
    return _MODEL_CACHE[key]


def _load_texture_strip(ref: str):
    import numpy as np
    from PIL import Image

    key = ref.removeprefix("rematter:")
    if key not in _TEX_CACHE:
        path = ASSETS / "textures" / f"{key}.png"
        im = Image.open(path).convert("RGBA")
        arr = np.asarray(im, dtype=np.float32)
        w, h = im.size
        n_frames = max(1, h // w)
        mcmeta_path = path.with_suffix(".png.mcmeta")
        if mcmeta_path.is_file():
            anim = json.loads(mcmeta_path.read_text(encoding="utf-8")).get("animation", {})
            raw_frames = anim.get("frames", list(range(n_frames)))
            frames = [f if isinstance(f, int) else f["index"] for f in raw_frames]
            interp = bool(anim.get("interpolate", False))
        else:
            frames = [0]
            interp = False
        slices = [arr[i * w : (i + 1) * w, :w, :] for i in range(n_frames)]
        _TEX_CACHE[key] = (slices, frames, interp)
    return _TEX_CACHE[key]


def _sample_texture(ref: str, u_anim: float, cycles: int = 2, stepped: bool = False):
    slices, frames, interp = _load_texture_strip(ref)
    if len(frames) == 1:
        return slices[frames[0]]
    pos = (u_anim * cycles * len(frames)) % len(frames)
    i0 = int(pos)
    if stepped or not interp:
        return slices[frames[i0]]
    i1 = (i0 + 1) % len(frames)
    frac = pos - i0
    if frac < 1e-5:
        return slices[frames[i0]]
    return slices[frames[i0]] * (1.0 - frac) + slices[frames[i1]] * frac


def _rot_x(deg: float):
    import numpy as np

    a = math.radians(deg)
    c, s = math.cos(a), math.sin(a)
    return np.array([[1, 0, 0], [0, c, -s], [0, s, c]], dtype=np.float64)


def _rot_y(deg: float):
    import numpy as np

    a = math.radians(deg)
    c, s = math.cos(a), math.sin(a)
    return np.array([[c, 0, s], [0, 1, 0], [-s, 0, c]], dtype=np.float64)


def _rot_z(deg: float):
    import numpy as np

    a = math.radians(deg)
    c, s = math.cos(a), math.sin(a)
    return np.array([[c, -s, 0], [s, c, 0], [0, 0, 1]], dtype=np.float64)


def _rot_from_y_to(dx: float, dy: float, dz: float):
    """Exact rotation matrix mapping (0, 1, 0) -> normalized (dx, dy, dz)."""
    import numpy as np

    v = np.array([dx, dy, dz], dtype=np.float64)
    norm = float(np.linalg.norm(v))
    if norm < 1e-8:
        return np.eye(3, dtype=np.float64)
    v /= norm
    u = np.array([0.0, 1.0, 0.0], dtype=np.float64)
    dot = float(np.dot(u, v))
    if dot > 0.999999:
        return np.eye(3, dtype=np.float64)
    if dot < -0.999999:
        return _rot_x(180.0)
    axis = np.cross(u, v)
    s = float(np.linalg.norm(axis))
    axis /= s
    kx, ky, kz = axis
    K = np.array([[0, -kz, ky], [kz, 0, -kx], [-ky, kx, 0]], dtype=np.float64)
    return np.eye(3) + s * K + (1.0 - dot) * (K @ K)


def _ctm_face_rotation(face: str):
    """Exact match to ConnectedGlassModel.bakeRotated (blockstate Y/X rotations around (8,8,8))."""
    import numpy as np

    # Minecraft Y rotation clockwise looking down -Y is math -Y rotation!
    if face == "north":
        return np.eye(3, dtype=np.float64)
    if face == "east":
        return _rot_y(-90.0)
    if face == "south":
        return _rot_y(180.0)
    if face == "west":
        return _rot_y(90.0)
    if face == "up":
        # XRot(270) maps north (0,0,-1) -> up (0,+1,0)
        return _rot_x(90.0)
    if face == "down":
        # XRot(90) maps north (0,0,-1) -> down (0,-1,0)
        return _rot_x(-90.0)
    return np.eye(3, dtype=np.float64)


def _implicit_uv(side: str, p):
    x, y, z = p
    return {
        "north": (16.0 - x, 16.0 - y),
        "south": (x, 16.0 - y),
        "west": (z, 16.0 - y),
        "east": (16.0 - z, 16.0 - y),
        "up": (x, z),
        "down": (x, 16.0 - z),
    }[side]


def _normal_shade(normal) -> float:
    nx, ny, nz = float(normal[0]), float(normal[1]), float(normal[2])
    y_term = 1.00 if ny >= 0.0 else 0.56
    z_term = 0.96 if nz <= 0.0 else 0.86
    x_term = 0.80
    return nx * nx * x_term + ny * ny * y_term + nz * nz * z_term


def _emit_model_quads(
    quads: list,
    model_ref: str,
    offset,
    u_anim: float,
    view,
    *,
    cull_sides: set[str] | None = None,
    rot_mat=None,
    rot_pivot=None,
    shade_mult: float = 1.0,
    glow_boost: float = 0.0,
    cycles: int = 2,
    stepped: bool = False,
    skip_elements: set[str] | None = None,
    force_emissive: bool = False,
):
    """Append visible raster quads (points[4,3], uv[4,2], tex[H,W,4], tint_rgb, light, glow) for a block JSON model."""
    import numpy as np

    m = _load_model(model_ref)
    ox, oy, oz = offset
    off = np.array([ox, oy, oz], dtype=np.float64)
    cull_sides = cull_sides or set()

    for element in m.get("elements", ()):
        if skip_elements and element.get("name") in skip_elements:
            continue
        lo = np.array(element["from"], dtype=np.float64)
        hi = np.array(element["to"], dtype=np.float64)
        is_emissive = force_emissive or (not element.get("shade", True)) or (element.get("light_emission", 0) >= 12)

        for side, face in element["faces"].items():
            if side in cull_sides and face.get("cullface") == side:
                continue
            pts_local = lo + np.array(CORNERS[side], dtype=np.float64) * (hi - lo)
            n = np.array(NORMALS[side], dtype=np.float64)
            if rot_mat is not None:
                piv = np.array(rot_pivot if rot_pivot is not None else (8.0, 8.0, 8.0), dtype=np.float64)
                pts_local = (pts_local - piv) @ rot_mat.T + piv
                n = rot_mat @ n
            if float(np.dot(n, view)) <= 1e-6:
                continue

            uv = face.get("uv")
            if uv is None:
                # Implicit UV uses unrotated box coordinates matching Minecraft.
                raw_pts = lo + np.array(CORNERS[side], dtype=np.float64) * (hi - lo)
                u0, v0 = _implicit_uv(side, raw_pts[0])
                u1, v1 = _implicit_uv(side, raw_pts[2])
                uv = (u0, v0, u1, v1)
            u0, v0, u1, v1 = uv
            coords = np.roll(np.array([(u0, v0), (u1, v0), (u1, v1), (u0, v1)], dtype=np.float64), -face.get("rotation", 0) // 90, axis=0)

            tex_key = face["texture"]
            while tex_key.startswith("#"):
                tex_key = m["textures"][tex_key[1:]]
            tex = _sample_texture(tex_key, u_anim, cycles=cycles, stepped=stepped)

            base_shade = _normal_shade(n)
            if is_emissive:
                # Preserve gentle 3D facet read on glowing parts without dulling them.
                light = 0.88 + 0.12 * base_shade
                glow = max(0.75, glow_boost)
            else:
                light = base_shade * shade_mult
                glow = glow_boost
            quads.append((pts_local + off, coords, tex, None, light, glow))


def _emit_solid_box(
    quads: list,
    lo,
    hi,
    rgb,
    view,
    *,
    rot_mat=None,
    pivot=None,
    emission: float = 0.82,
    glow: float = 0.9,
    faces: tuple[str, ...] = ("north", "south", "west", "east", "up", "down"),
):
    """Emit a flat-tinted 3D box (matching MovingBoxes.java solid MASK rendering) with optional rotation."""
    import numpy as np

    lo_a = np.array(lo, dtype=np.float64)
    hi_a = np.array(hi, dtype=np.float64)
    if np.any(hi_a - lo_a <= 1e-4):
        return
    piv = np.array(pivot if pivot is not None else (0.0, 0.0, 0.0), dtype=np.float64)
    col = np.array([rgb[0], rgb[1], rgb[2], 255.0], dtype=np.float32)

    for side in faces:
        pts = lo_a + np.array(CORNERS[side], dtype=np.float64) * (hi_a - lo_a)
        n = np.array(NORMALS[side], dtype=np.float64)
        if rot_mat is not None:
            pts = (pts - piv) @ rot_mat.T + piv
            n = rot_mat @ n
        if float(np.dot(n, view)) <= 1e-6:
            continue
        base_shade = _normal_shade(n)
        light = base_shade * (1.0 - emission) + 1.0 * emission
        quads.append((pts, None, None, col, light, glow))


def _emit_textured_box(
    quads: list,
    lo,
    hi,
    tex,
    uv_per_face: dict[str, tuple[float, float, float, float]],
    view,
    *,
    emission: float = 0.0,
    glow: float = 0.0,
    brightness: float = 1.0,
):
    """Emit a textured moving box (e.g., Chemical Processor sight-glass liquid, glass, shuttle)."""
    import numpy as np

    lo_a = np.array(lo, dtype=np.float64)
    hi_a = np.array(hi, dtype=np.float64)
    if np.any(hi_a - lo_a <= 1e-4):
        return
    for side, (u0, v0, u1, v1) in uv_per_face.items():
        pts = lo_a + np.array(CORNERS[side], dtype=np.float64) * (hi_a - lo_a)
        n = np.array(NORMALS[side], dtype=np.float64)
        if float(np.dot(n, view)) <= 1e-6:
            continue
        coords = np.array([(u0, v0), (u1, v0), (u1, v1), (u0, v1)], dtype=np.float64)
        base_shade = _normal_shade(n)
        light = (base_shade * (1.0 - emission) + 1.0 * emission) * brightness
        quads.append((pts, coords, tex, None, light, glow))


def _emit_beam(quads: list, start, end, width: float, color, pulse_color, view, u_anim: float, shift: float, speed_cycles: int = 2):
    """Emit an energy beam and two bright traveling pulse cubes (matching IndustrialModuleRenderer.java)."""
    x, y, z = start
    tx, ty, tz = end
    dx, dy, dz = tx - x, ty - y, tz - z
    length = math.sqrt(dx * dx + dy * dy + dz * dz)
    if length < 1e-4:
        return
    rot = _rot_from_y_to(dx, dy, dz)
    hw = width * 0.5
    _emit_solid_box(
        quads,
        (x - hw, y, z - hw),
        (x + hw, y + length, z + hw),
        color,
        view,
        rot_mat=rot,
        pivot=(x, y, z),
        emission=0.88,
        glow=1.0,
    )
    for i in range(2):
        t = (u_anim * speed_cycles + shift + i * 0.5) % 1.0
        fade = work_ease(t / 0.125) * work_ease((1.0 - t) / 0.125)
        if fade < 0.02:
            continue
        px = x + dx * t
        py = y + dy * t
        pz = z + dz * t
        pw = width * 0.88 * fade
        _emit_solid_box(
            quads,
            (px - pw, py - pw, pz - pw),
            (px + pw, py + pw, pz + pw),
            pulse_color,
            view,
            emission=0.96,
            glow=1.35,
        )


def _emit_ring(quads: list, center, scale: float, inner: bool, tilt_axis: str, tilt_deg: float, yaw_deg: float, rgb, view, *, emission: float, glow: float):
    parts = FIELD_INNER if inner else FIELD_OUTER
    cx, cy, cz = center
    if tilt_axis == "x":
        rot = _rot_x(tilt_deg) @ _rot_y(yaw_deg)
    else:
        rot = _rot_z(tilt_deg) @ _rot_y(yaw_deg)
    for lo, hi in parts:
        _emit_solid_box(
            quads,
            (cx + lo[0] * scale, cy + lo[1] * scale, cz + lo[2] * scale),
            (cx + hi[0] * scale, cy + hi[1] * scale, cz + hi[2] * scale),
            rgb,
            view,
            rot_mat=rot,
            pivot=center,
            emission=emission,
            glow=glow,
        )


# ---------------------------------------------------------------------------
# Scene builders
# ---------------------------------------------------------------------------

def _build_5x5x5_reactor_shell(kind: str):
    """Build a valid 5x5x5 reactor block grid (IndustrialStructure.java compliant)."""
    # Coordinates bx, by, bz in 0..4; bz=0 is NORTH (front), bx=0 is WEST (right), by=4 is UP (top).
    grid: dict[tuple[int, int, int], str] = {}
    anchor_xz = {(1, 1), (3, 1), (1, 3), (3, 3)}

    for bx in range(5):
        for by in range(5):
            for bz in range(5):
                bx_e = bx in (0, 4)
                by_e = by in (0, 4)
                bz_e = bz in (0, 4)
                boundaries = int(bx_e) + int(by_e) + int(bz_e)
                if bx == 2 and by == 1 and bz == 0:
                    grid[(bx, by, bz)] = "controller"
                elif boundaries >= 2:
                    grid[(bx, by, bz)] = "casing"
                elif boundaries == 1:
                    if bz == 0:
                        grid[(bx, by, bz)] = "glass"
                    elif bx == 0:
                        grid[(bx, by, bz)] = "glass"
                    elif by == 4:
                        grid[(bx, by, bz)] = "casing" if (bx, bz) in anchor_xz else "glass"
                    elif by == 0:
                        grid[(bx, by, bz)] = "casing"
                    elif bz == 4:
                        grid[(bx, by, bz)] = "port" if (bx, by) == (2, 1) else "casing"
                    elif bx == 4:
                        grid[(bx, by, bz)] = "port" if (by, bz) == (1, 2) else "casing"
                else:
                    grid[(bx, by, bz)] = "air"
    return grid


def _emit_reactor_scene(kind: str, u_anim: float, view):
    quads: list = []
    grid = _build_5x5x5_reactor_shell(kind)
    is_primal = kind == "primal_reactor"

    casing_model = "rematter:block/primal_reactor_casing" if is_primal else "rematter:block/energy_reactor_casing"
    ctrl_model = "rematter:block/primal_reactor_controller" if is_primal else "rematter:block/energy_reactor_controller"
    ctrl_active = "rematter:block/primal_reactor_controller_active_parts" if is_primal else "rematter:block/energy_reactor_controller_active_parts"
    port_model = "rematter:block/primal_machine_port_automatic" if is_primal else "rematter:block/energy_reactor_port_automatic"
    glass_prefix = "rematter:block/primal_reactor_glass" if is_primal else "rematter:block/energy_reactor_glass"

    solid_kinds = {"casing", "controller", "port"}

    # 1. Outer shell blocks & Connected Glass panes
    for (bx, by, bz), cell in grid.items():
        if cell == "air":
            continue
        off = (bx * 16.0, by * 16.0, bz * 16.0)
        if cell in solid_kinds:
            cull = set()
            for side, (dx, dy, dz) in DIR_OFFSETS.items():
                nb = grid.get((bx + dx, by + dy, bz + dz), "air")
                if nb in solid_kinds:
                    cull.add(side)
            # Deep dark chamber interior backing so the glowing core & beams pop at full contrast.
            is_inner_back = (bx == 4 or bz == 4 or by == 0) and not (bx == 0 or bz == 0 or by == 4)
            shade_mult = 0.42 if is_inner_back else 1.0
            # Negative glow_boost disables auto-vein bloom on interior back walls.
            vein_glow = -1.0 if is_inner_back else 0.0
            if cell == "casing":
                _emit_model_quads(quads, casing_model, off, u_anim, view, cull_sides=cull, shade_mult=shade_mult, glow_boost=vein_glow, cycles=1, stepped=True)
            elif cell == "port":
                _emit_model_quads(quads, port_model, off, u_anim, view, cull_sides=cull, shade_mult=shade_mult, glow_boost=vein_glow, cycles=1, stepped=True)
            elif cell == "controller":
                _emit_model_quads(quads, ctrl_model, off, u_anim, view, cull_sides=cull, shade_mult=1.0, cycles=1, stepped=True)
                _emit_model_quads(quads, ctrl_active, off, u_anim, view, shade_mult=1.0, glow_boost=0.80, cycles=2, force_emissive=True)
        elif cell == "glass":
            # Emit Connected Glass panes ONLY on outward-facing boundary sides (matching ConnectedGlassModel.java).
            for face, (dx, dy, dz) in DIR_OFFSETS.items():
                if grid.get((bx + dx, by + dy, bz + dz), "air") != "air":
                    continue
                # Only emit exterior boundary face (avoid drawing back-facing interior glass frames)
                if face == "north" and bz != 0:
                    continue
                if face == "west" and bx != 0:
                    continue
                if face == "up" and by != 4:
                    continue
                if face not in ("north", "west", "up"):
                    continue
                t_dirs = CTM_TANGENTS[face]
                ct = grid.get((bx + DIR_OFFSETS[t_dirs[0]][0], by + DIR_OFFSETS[t_dirs[0]][1], bz + DIR_OFFSETS[t_dirs[0]][2])) == "glass"
                cr = grid.get((bx + DIR_OFFSETS[t_dirs[1]][0], by + DIR_OFFSETS[t_dirs[1]][1], bz + DIR_OFFSETS[t_dirs[1]][2])) == "glass"
                cb = grid.get((bx + DIR_OFFSETS[t_dirs[2]][0], by + DIR_OFFSETS[t_dirs[2]][1], bz + DIR_OFFSETS[t_dirs[2]][2])) == "glass"
                cl = grid.get((bx + DIR_OFFSETS[t_dirs[3]][0], by + DIR_OFFSETS[t_dirs[3]][1], bz + DIR_OFFSETS[t_dirs[3]][2])) == "glass"
                mask = (1 if ct else 0) | (2 if cr else 0) | (4 if cb else 0) | (8 if cl else 0)
                rot = _ctm_face_rotation(face)
                if mask < 15:
                    _emit_model_quads(quads, f"{glass_prefix}_ctm_{mask}", off, u_anim, view, rot_mat=rot, cycles=1, stepped=True)
                # Concave inner corners (0=TR, 1=BR, 2=BL, 3=TL)
                checks = ((ct, cr, 0, 1, 0), (cb, cr, 2, 1, 1), (cb, cl, 2, 3, 2), (ct, cl, 0, 3, 3))
                for a_ok, b_ok, ia, ib, corner_idx in checks:
                    if a_ok and b_ok:
                        da = DIR_OFFSETS[t_dirs[ia]]
                        db = DIR_OFFSETS[t_dirs[ib]]
                        if grid.get((bx + da[0] + db[0], by + da[1] + db[1], bz + da[2] + db[2])) != "glass":
                            _emit_model_quads(quads, f"{glass_prefix}_corner_{corner_idx}", off, u_anim, view, rot_mat=rot, cycles=1, stepped=True)

    # 2. Interior modules (4 floor corners + 4 suspended ceiling corners)
    center = (40.0, 40.0, 40.0)
    floor_mod = "particle_emitter" if is_primal else "reactor_induction_coil"
    ceil_mod = "primal_condenser_core" if is_primal else "reactor_fuel_core"

    for idx, (mx, mz) in enumerate(((1, 1), (3, 1), (1, 3), (3, 3))):
        # Standing floor module at by=1
        off_f = (mx * 16.0, 16.0, mz * 16.0)
        _emit_model_quads(quads, f"rematter:block/{floor_mod}_world", off_f, u_anim, view, shade_mult=0.92, cycles=2)
        _emit_model_quads(quads, f"rematter:block/{floor_mod}_active_world_parts", off_f, u_anim, view, glow_boost=0.85, cycles=2, force_emissive=True)

        # Suspended ceiling module at by=3
        off_c = (mx * 16.0, 48.0, mz * 16.0)
        _emit_model_quads(quads, f"rematter:block/{ceil_mod}_suspended_world", off_c, u_anim, view, shade_mult=0.92, cycles=2)
        _emit_model_quads(quads, f"rematter:block/{ceil_mod}_suspended_active_world_parts", off_c, u_anim, view, glow_boost=0.95, cycles=2, force_emissive=True)

        # Energy beams from all 8 modules converging on chamber center
        if is_primal:
            f_col = PAL_EMBER
            f_pulse = tint_rgb(PAL_EMBER, 0.50)
            c_col = primal_spectrum(u_anim + idx * 0.125)
            c_pulse = tint_rgb(primal_spectrum(u_anim + idx * 0.125 + 0.25), 0.55)
            f_y = 31.5
            c_y = 48.5
        else:
            f_col = PAL_BLUE
            f_pulse = tint_rgb(PAL_BLUE, 0.50)
            c_col = PAL_EMBER
            c_pulse = tint_rgb(PAL_AMBER, 0.45)
            f_y = 31.0
            c_y = 48.5

        _emit_beam(quads, (mx * 16.0 + 8.0, f_y, mz * 16.0 + 8.0), center, 1.65, f_col, f_pulse, view, u_anim, shift=0.25 + idx * 0.12, speed_cycles=2)
        _emit_beam(quads, (mx * 16.0 + 8.0, c_y, mz * 16.0 + 8.0), center, 1.65, c_col, c_pulse, view, u_anim, shift=0.75 + idx * 0.12, speed_cycles=2)

    # 3. Central gimbal rings, tumbling singularity/fusion core, and orbiting motes
    scale = 2.00
    if is_primal:
        # Outer steel gimbal (28° Z tilt, +180° yaw = 2x exact 90° square symmetry)
        _emit_ring(quads, center, scale, False, "z", 28.0, 180.0 * u_anim, PAL_MOTION_STEEL, view, emission=0.14, glow=0.0)
        # Inner Primal spectrum gimbal (52° X tilt, -270° yaw)
        inner_col = primal_spectrum(u_anim + 0.35)
        _emit_ring(quads, center, scale, True, "x", 52.0, -270.0 * u_anim, inner_col, view, emission=0.72, glow=0.95)
        # Third high-energy prismatic gimbal (-68° Z tilt, +360° yaw)
        third_col = primal_spectrum(u_anim)
        _emit_ring(quads, center, scale * 0.85, True, "z", -68.0, 360.0 * u_anim, third_col, view, emission=0.78, glow=1.05)
        # 4 orbiting singularity motes
        for i in range(4):
            ang = 2.0 * math.pi * u_anim + i * (math.pi / 2.0)
            r = 3.85 * scale
            mx = center[0] + math.cos(ang) * r
            mz = center[2] + math.sin(ang) * r
            my = center[1] + math.sin(ang * 2.0) * 1.45 * scale
            mote_col = tint_rgb(primal_spectrum(u_anim + i * 0.25), 0.32)
            w = 1.25
            _emit_solid_box(quads, (mx - w, my - w, mz - w), (mx + w, my + w, mz + w), mote_col, view, emission=0.86, glow=1.15)
        # White-hot tumbling Primal Singularity Core
        core_col = tint_rgb(primal_spectrum(u_anim + 0.15), 0.56)
        core_r = 1.32 * scale
        core_rot = _rot_z(45.0) @ _rot_y(45.0) @ _rot_x(360.0 * u_anim)
        _emit_solid_box(
            quads,
            (center[0] - core_r, center[1] - core_r, center[2] - core_r),
            (center[0] + core_r, center[1] + core_r, center[2] + core_r),
            core_col,
            view,
            rot_mat=core_rot,
            pivot=center,
            emission=0.82,
            glow=1.35,
        )
    else:
        # Energy Reactor: outer steel + inner Ember + counter-rotating Cyan coolant ring + pulsing fusion core
        _emit_ring(quads, center, scale, False, "z", 25.0, 180.0 * u_anim, PAL_MOTION_STEEL, view, emission=0.24, glow=0.05)
        _emit_ring(quads, center, scale, True, "x", 50.0, -270.0 * u_anim, PAL_EMBER, view, emission=0.72, glow=0.95)
        _emit_ring(quads, center, scale * 0.88, True, "z", -55.0, 360.0 * u_anim, PAL_ACCENT, view, emission=0.78, glow=1.05)
        pulse = 0.50 + 0.35 * (0.5 + 0.5 * math.sin(2.0 * math.pi * u_anim))
        core_col = mix_rgb(PAL_EMBER, PAL_AMBER, pulse)
        core_r = (1.22 + 0.10 * math.sin(2.0 * math.pi * u_anim)) * scale
        core_rot = _rot_z(45.0) @ _rot_y(45.0) @ _rot_x(360.0 * u_anim)
        _emit_solid_box(
            quads,
            (center[0] - core_r, center[1] - core_r, center[2] - core_r),
            (center[0] + core_r, center[1] + core_r, center[2] + core_r),
            core_col,
            view,
            rot_mat=core_rot,
            pivot=center,
            emission=0.82,
            glow=1.40,
        )

    return quads


def _emit_chemical_processor_scene(u_anim: float, view):
    """Exact 1x1 Chemical Processor with live MachineRenderer pumping liquid columns & gliding shuttle."""
    quads: list = []
    off = (0.0, 0.0, 0.0)
    for model_ref in (
        "rematter:block/chemical_processor",
        "rematter:block/port_plain_left_automatic",
        "rematter:block/port_plain_right_automatic",
        "rematter:block/port_plain_back_automatic",
        "rematter:block/port_plain_bottom_automatic",
    ):
        _emit_model_quads(quads, model_ref, off, u_anim, view, cycles=2)

    # Animated pumping liquid columns (exact MachineRenderer.java lines 134-141 + MovingBoxes uvMode=1)
    flow = math.sin(2.0 * math.pi * u_anim)
    tex_liq = _sample_texture("rematter:block/chemical_processor_columns_liquid_active", u_anim, cycles=2)
    tex_glass = _sample_texture("rematter:block/chemical_processor_columns_glass", u_anim, cycles=1)
    tex_shuttle = _sample_texture("rematter:block/chemical_processor_columns_shuttle", u_anim, cycles=1)

    for side_idx, (x0, x1) in enumerate(((3.0, 6.0), (10.0, 13.0))):
        top = 9.0 + (0.96 * flow if side_idx == 0 else -0.96 * flow)
        # Liquid column [7 .. top] with exact MovingBoxes uvMode=1 mapping: frontU=[0..3], sideU=[3..8], v=[10-top..3]
        liq_uv = {
            "north": (0.0, 10.0 - top, 3.0, 3.0),
            "south": (0.0, 10.0 - top, 3.0, 3.0),
            "west": (3.0, 10.0 - top, 8.0, 3.0),
            "east": (3.0, 10.0 - top, 8.0, 3.0),
        }
        _emit_textured_box(quads, (x0, 7.0, 3.0), (x1, top, 8.0), tex_liq, liq_uv, view, emission=0.88, glow=0.95)

        # Upper empty sight glass [top .. 10]
        if 10.0 - top > 0.02:
            gl_uv = {
                "north": (0.0, 0.0, 3.0, 10.0 - top),
                "south": (0.0, 0.0, 3.0, 10.0 - top),
                "west": (3.0, 0.0, 8.0, 10.0 - top),
                "east": (3.0, 0.0, 8.0, 10.0 - top),
            }
            _emit_textured_box(quads, (x0, top, 3.0), (x1, 10.0, 8.0), tex_glass, gl_uv, view, emission=0.10, glow=0.0)

    # Gliding luminous shuttle across the top manifold bridge (-3*flow)
    sx0 = 7.0 - 3.0 * flow
    sx1 = 9.0 - 3.0 * flow
    sh_uv = {
        "north": (0.0, 0.0, 4.0, 2.0),
        "south": (0.0, 0.0, 4.0, 2.0),
        "west": (4.0, 0.0, 5.0, 2.0),
        "east": (4.0, 0.0, 5.0, 2.0),
        "up": (0.0, 2.0, 4.0, 3.0),
        "down": (0.0, 2.0, 4.0, 3.0),
    }
    _emit_textured_box(quads, (sx0, 13.5, 3.5), (sx1, 14.5, 4.0), tex_shuttle, sh_uv, view, emission=0.92, glow=1.15)

    # Violet status LED breathing subtly
    breath = 0.88 + 0.12 * math.sin(2.0 * math.pi * u_anim)
    _emit_solid_box(
        quads,
        (11.0, 1.5, 0.5),
        (13.0, 2.5, 1.0),
        scale_rgb(PAL_VIOLET, breath),
        view,
        emission=0.95,
        glow=0.85,
        faces=("north", "west", "east", "up", "down"),
    )
    return quads


def _emit_material_synthesizer_scene(u_anim: float, view):
    """Exact 1x1 Material Synthesizer firing Leaf-green beam + pulses while materializing a glowing 3D crystal."""
    quads: list = []
    off = (0.0, 0.0, 0.0)
    for model_ref in (
        "rematter:block/material_synthesizer",
        "rematter:block/port_plain_left_automatic",
        "rematter:block/port_plain_right_automatic",
        "rematter:block/port_plain_back_automatic",
        "rematter:block/port_plain_bottom_automatic",
    ):
        _emit_model_quads(quads, model_ref, off, u_anim, view, cycles=2)

    # Animated seed pads (skip static status_light so we animate its glow smoothly)
    _emit_model_quads(
        quads,
        "rematter:block/material_synthesizer_active_parts",
        off,
        u_anim,
        view,
        glow_boost=0.85,
        cycles=2,
        skip_elements={"status_light"},
        force_emissive=True,
    )

    # Synthesis cycle shifted so frame 0 opens with an active beam & emerging crystal (zero dead frames):
    # u_s in [0.00..0.76]: beam active, faceted crystal grows steadily 22% -> 100% while rotating
    # u_s in [0.76..0.90]: crisp completion gleam + gentle hover lift
    # u_s in [0.90..1.00]: smooth reset down to the glowing seed as the next batch starts
    u_s = (u_anim + 0.14) % 1.0
    if u_s < 0.76:
        p = work_ease(u_s / 0.76)
        beam_extent = 0.35 + 0.65 * work_ease(min(1.0, u_s / 0.08))
        h_scale = 0.22 + 0.78 * p
        w_scale = 0.60 + 0.40 * p
        lift = 0.0
        flash = 0.0
    elif u_s < 0.90:
        q = (u_s - 0.76) / 0.14
        beam_extent = 1.0 - 0.65 * work_ease(q)
        h_scale = 1.0
        w_scale = 1.0
        lift = 0.50 * math.sin(math.pi * q)
        flash = 0.65 * math.sin(math.pi * q)
    else:
        q = (u_s - 0.90) / 0.10
        beam_extent = 0.35
        fade_out = 1.0 - work_ease(q)
        h_scale = 0.22 + 0.78 * fade_out
        w_scale = 0.60 + 0.40 * fade_out
        lift = 0.0
        flash = 0.0

    # Faceted 3D Mint Matrix Crystal materializing at (8, 6, 5.5) under the Leaf synthesis beam
    c_base_y = 6.05 + lift
    c_height = 3.35 * h_scale
    c_yaw = 90.0 * u_anim + 22.0
    c_rot = _rot_y(c_yaw)
    pivot = (8.0, c_base_y, 5.5)
    body_col = tint_rgb(PAL_MINT, 0.08 + 0.35 * flash)
    core_col = tint_rgb(PAL_MINT, 0.32 + 0.38 * flash)
    glow_val = 0.68 + 0.45 * flash

    tiers = (
        (0.00, 0.22, 1.08 * w_scale, scale_rgb(body_col, 0.78)),
        (0.22, 0.74, 1.38 * w_scale, body_col),
        (0.74, 1.00, 0.80 * w_scale, core_col),
    )
    for f0, f1, rw, col in tiers:
        y0 = c_base_y + c_height * f0
        y1 = c_base_y + c_height * f1
        if y1 - y0 > 0.05:
            _emit_solid_box(
                quads,
                (8.0 - rw, y0, 5.5 - rw),
                (8.0 + rw, y1, 5.5 + rw),
                col,
                view,
                rot_mat=c_rot,
                pivot=pivot,
                emission=0.45 + 0.25 * flash,
                glow=glow_val,
            )

    # Subtle glowing synthesis focus ring on the tray under the crystal
    _emit_solid_box(
        quads,
        (6.4, 6.0, 3.9),
        (9.6, 6.22, 7.1),
        scale_rgb(PAL_LEAF, 0.85 + 0.15 * math.sin(2.0 * math.pi * u_anim)),
        view,
        emission=0.85,
        glow=0.75,
        faces=("north", "west", "up"),
    )

    # Active Leaf-green synthesis beam from focus emitter (8, 10.6, 7.6) down to crystal top
    if beam_extent > 0.01:
        sx, sy, sz = 8.0, 10.6, 7.6
        tx, ty, tz = 8.0, c_base_y + c_height * 0.82, 5.5
        ex = sx + (tx - sx) * beam_extent
        ey = sy + (ty - sy) * beam_extent
        ez = sz + (tz - sz) * beam_extent
        _emit_beam(
            quads,
            (sx, sy, sz),
            (ex, ey, ez),
            0.95 * (0.72 + 0.28 * beam_extent),
            PAL_LEAF,
            tint_rgb(PAL_LEAF, 0.45),
            view,
            u_anim,
            shift=0.0,
            speed_cycles=3,
        )
        _emit_solid_box(
            quads,
            (6.8, 9.9, 7.6),
            (9.2, 10.8, 8.6),
            tint_rgb(PAL_LEAF, 0.25),
            view,
            emission=0.82,
            glow=0.85,
        )

    # Glowing Leaf status LED
    breath = 0.88 + 0.12 * math.sin(2.0 * math.pi * u_anim)
    _emit_solid_box(
        quads,
        (11.0, 1.5, 0.5),
        (13.0, 2.5, 1.0),
        scale_rgb(PAL_LEAF, breath),
        view,
        emission=0.95,
        glow=0.85,
        faces=("north", "west", "east", "up", "down"),
    )
    return quads


def _bite(p: float) -> float:
    if p < 0.30:
        return work_ease(p / 0.30)
    if p < 0.42:
        return 1.0
    if p < 0.76:
        return 1.0 - work_ease((p - 0.42) / 0.34)
    return 0.0


def _metal_uv_per_face(lo, hi):
    x0, y0, z0 = lo
    x1, y1, z1 = hi
    w, h, d = x1 - x0, y1 - y0, z1 - z0
    return {
        "north": (0.0, 0.0, w, h),
        "south": (0.0, 0.0, w, h),
        "west": (0.0, 0.0, d, h),
        "east": (0.0, 0.0, d, h),
        "up": (0.0, 0.0, w, d),
        "down": (0.0, 0.0, w, d),
    }


def _emit_decomposer_scene(u_anim: float, view):
    """Exact 1x1 Decomposer with clamping steel jaws, compressing glowing crystal sample, and Copper glow."""
    quads: list = []
    off = (0.0, 0.0, 0.0)
    for model_ref in (
        "rematter:block/decomposer",
        "rematter:block/port_plain_left_automatic",
        "rematter:block/port_plain_right_automatic",
        "rematter:block/port_plain_back_automatic",
        "rematter:block/port_plain_bottom_automatic",
    ):
        _emit_model_quads(quads, model_ref, off, u_anim, view, cycles=2)

    _emit_model_quads(
        quads,
        "rematter:block/decomposer_active_parts",
        off,
        u_anim,
        view,
        glow_boost=0.80,
        cycles=2,
        skip_elements={"status_light"},
        force_emissive=True,
    )

    # Two punchy mechanical jaw bites per 3.2s loop (exact MachineRenderer.java bite(p))
    p_bite = (u_anim * 2.0) % 1.0
    b = _bite(p_bite)
    tex_metal = _sample_texture("rematter:block/bench_metal", u_anim, cycles=1)
    # RAM_RIGHT: (6, 8, 4) -> (6.5 + bite, 11, 7); RAM_LEFT: (9.5 - bite, 8, 4) -> (10, 11, 7)
    r_lo, r_hi = (6.0, 8.0, 4.0), (6.5 + 1.05 * b, 11.0, 7.0)
    l_lo, l_hi = (9.5 - 1.05 * b, 8.0, 4.0), (10.0, 11.0, 7.0)
    _emit_textured_box(quads, r_lo, r_hi, tex_metal, _metal_uv_per_face(r_lo, r_hi), view, emission=0.0, glow=0.0)
    _emit_textured_box(quads, l_lo, l_hi, tex_metal, _metal_uv_per_face(l_lo, l_hi), view, emission=0.0, glow=0.0)

    # Glowing inner jaw faces energized with warm Copper plasma during compression
    if b > 0.05:
        _emit_solid_box(quads, (r_hi[0] - 0.18, 8.3, 4.3), (r_hi[0] + 0.08, 10.7, 6.7), tint_rgb(PAL_COPPER, 0.35 * b), view, emission=0.90, glow=0.95 * b)
        _emit_solid_box(quads, (l_lo[0] - 0.08, 8.3, 4.3), (l_lo[0] + 0.18, 10.7, 6.7), tint_rgb(PAL_COPPER, 0.35 * b), view, emission=0.90, glow=0.95 * b)

    # Sample cube being crushed & broken down between the jaws (matching MachineRenderer line 274-275).
    # Shifted slightly so frame 0 opens with a full crystal already gripped between the jaws (no empty frame).
    u_d = (u_anim + 0.12) % 1.0
    if u_d < 0.84:
        prog = u_d / 0.84
        base_sz = 3.0 * (1.0 - 0.50 * prog)
    else:
        q = (u_d - 0.84) / 0.16
        base_sz = 3.0 * (0.50 + 0.50 * work_ease(q))
    gap = 3.0 - 2.05 * b
    sx = min(base_sz, gap) * 0.5
    sy = base_sz * 0.5
    sz = min(2.4, base_sz) * 0.5
    if sx > 0.15 and sy > 0.15:
        # Radiant Mint/Amber sample flashing warmer under peak jaw compression
        col = mix_rgb(PAL_MINT, tint_rgb(PAL_AMBER, 0.35), 0.55 * b)
        c_rot = _rot_y(90.0 * u_anim + 15.0)
        _emit_solid_box(
            quads,
            (8.0 - sx, 9.5 - sy, 5.5 - sz),
            (8.0 + sx, 9.5 + sy, 5.5 + sz),
            col,
            view,
            rot_mat=c_rot,
            pivot=(8.0, 9.5, 5.5),
            emission=0.55 + 0.35 * b,
            glow=0.70 + 0.55 * b,
        )

    # Copper energy sparks/dissolution motes drifting downward onto the tray during peak bite
    if b > 0.25:
        for i in range(2):
            phase = ((u_anim * 4.0 + i * 0.5) % 1.0)
            my = 8.4 - 2.2 * phase
            mx = 8.0 + (-0.9 if i == 0 else 0.9) * (0.4 + 0.6 * phase)
            mw = 0.42 * b * (1.0 - 0.6 * phase)
            _emit_solid_box(
                quads,
                (mx - mw, my - mw, 5.5 - mw),
                (mx + mw, my + mw, 5.5 + mw),
                tint_rgb(PAL_COPPER, 0.45),
                view,
                emission=0.92,
                glow=1.1,
            )

    breath = 0.88 + 0.12 * math.sin(2.0 * math.pi * u_anim)
    _emit_solid_box(
        quads,
        (11.0, 1.5, 0.5),
        (13.0, 2.5, 1.0),
        scale_rgb(PAL_COPPER, breath),
        view,
        emission=0.95,
        glow=0.85,
        faces=("north", "west", "east", "up", "down"),
    )
    return quads


def _emit_deep_extractor_scene(u_anim: float, view):
    """Exact 1x1 Deep-Core Extractor with plunging steel drill bit, Mint laser beam + pulses, and glowing coils."""
    quads: list = []
    off = (0.0, 0.0, 0.0)
    for model_ref in (
        "rematter:block/deep_extractor",
        "rematter:block/port_plain_left_automatic",
        "rematter:block/port_plain_right_automatic",
        "rematter:block/port_plain_back_automatic",
        "rematter:block/port_plain_bottom_automatic",
    ):
        _emit_model_quads(quads, model_ref, off, u_anim, view, cycles=2)

    _emit_model_quads(
        quads,
        "rematter:block/deep_extractor_active_parts",
        off,
        u_anim,
        view,
        glow_boost=0.82,
        cycles=2,
        skip_elements={"status_light"},
        force_emissive=True,
    )

    # Exact MachineRenderer.java lines 167-170: 2 smooth plunges per loop + Mint core laser with traveling pulses
    plunge = 2.0 * (0.5 - 0.5 * math.cos(2.0 * math.pi * u_anim * 2.0))
    tex_metal = _sample_texture("rematter:block/bench_metal", u_anim, cycles=1)
    b_lo, b_hi = (6.5, 10.5 - plunge, 4.5), (9.5, 14.0 - plunge, 6.5)
    _emit_textured_box(quads, b_lo, b_hi, tex_metal, _metal_uv_per_face(b_lo, b_hi), view, emission=0.0, glow=0.0)

    # Glowing Mint bore tip collar under the drill head
    _emit_solid_box(
        quads,
        (7.1, 10.0 - plunge, 4.9),
        (8.9, 10.6 - plunge, 6.1),
        tint_rgb(PAL_MINT, 0.35),
        view,
        emission=0.88,
        glow=0.95,
    )

    # Active Mint extraction beam + traveling upward/downward pulses straight into the sump bore
    _emit_beam(
        quads,
        (8.0, 10.2 - plunge, 5.5),
        (8.0, 5.8, 5.5),
        1.05,
        PAL_MINT,
        tint_rgb(PAL_MINT, 0.55),
        view,
        u_anim,
        shift=0.0,
        speed_cycles=3,
    )

    # Pulsing Mint extraction pool on the sump tray around the bore entry
    pool_r = 1.65 + 0.35 * (plunge / 2.0)
    _emit_solid_box(
        quads,
        (8.0 - pool_r, 6.0, 5.5 - pool_r),
        (8.0 + pool_r, 6.26, 5.5 + pool_r),
        tint_rgb(PAL_MINT, 0.25 + 0.30 * (plunge / 2.0)),
        view,
        emission=0.88,
        glow=0.95,
        faces=("north", "west", "up"),
    )

    breath = 0.88 + 0.12 * math.sin(2.0 * math.pi * u_anim)
    _emit_solid_box(
        quads,
        (11.0, 1.5, 0.5),
        (13.0, 2.5, 1.0),
        scale_rgb(PAL_MINT, breath),
        view,
        emission=0.95,
        glow=0.85,
        faces=("north", "west", "east", "up", "down"),
    )
    return quads


def _emit_dimensional_link_scene(u_anim: float, view):
    """Exact 1x1 Dimensional Entangled Link with blazing animated top Primal+Blue orb and oversized rift console."""
    quads: list = []
    off = (0.0, 0.0, 0.0)
    for model_ref in (
        "rematter:block/dimensional_entangled_link",
        "rematter:block/port_plain_left_automatic",
        "rematter:block/port_plain_right_automatic",
        "rematter:block/port_plain_back_automatic",
        "rematter:block/port_plain_bottom_automatic",
    ):
        _emit_model_quads(quads, model_ref, off, u_anim, view, cycles=2)

    _emit_model_quads(
        quads,
        "rematter:block/dimensional_entangled_link_linked_parts",
        off,
        u_anim,
        view,
        glow_boost=0.85,
        cycles=2,
        force_emissive=True,
    )
    return quads


# ---------------------------------------------------------------------------
# Fast vectorized software rasterizer + dual-stage separable bloom
# ---------------------------------------------------------------------------

def _gaussian_kernel1d(sigma: float):
    import numpy as np

    radius = max(1, int(math.ceil(sigma * 2.8)))
    x = np.arange(-radius, radius + 1, dtype=np.float32)
    k = np.exp(-0.5 * (x / sigma) ** 2)
    return k / k.sum()


def _blur_rgb(arr, sigma: float):
    import numpy as np

    k = _gaussian_kernel1d(sigma)
    pad = len(k) // 2
    # Separable horizontal + vertical 1D convolution across RGB channels
    tmp = np.zeros_like(arr)
    padded_x = np.pad(arr, ((0, 0), (pad, pad), (0, 0)), mode="constant")
    for i, w in enumerate(k):
        tmp += padded_x[:, i : i + arr.shape[1], :] * w
    out = np.zeros_like(arr)
    padded_y = np.pad(tmp, ((pad, pad), (0, 0), (0, 0)), mode="constant")
    for i, w in enumerate(k):
        out += padded_y[i : i + arr.shape[0], :, :] * w
    return out


def _camera_for(look: str):
    import numpy as np

    if look in ("primal_reactor", "energy_reactor"):
        # Hero low-horizon 3/4 view centers the interior gimbal & singularity core cleanly inside
        # the front 3x3 Connected Glass window above the controller while keeping crisp 3D depth.
        yaw_deg, pitch_deg = 16.0, 11.0
        box_min = np.array([0.0, 0.0, 0.0])
        box_max = np.array([80.0, 80.0, 80.0])
        fill = 0.91
    else:
        yaw_deg, pitch_deg = 23.0, 30.0
        box_min = np.array([0.0, 0.0, 0.0])
        box_max = np.array([16.0, 16.0, 16.0])
        fill = 0.89
    yaw, pitch = math.radians(yaw_deg), math.radians(pitch_deg)
    view = np.array([-math.sin(yaw) * math.cos(pitch), math.sin(pitch), -math.cos(yaw) * math.cos(pitch)], dtype=np.float64)
    right = np.array([-math.cos(yaw), 0.0, math.sin(yaw)], dtype=np.float64)
    down = np.cross(right, view)
    axes = np.stack((right, down), axis=1)

    # Fixed bounding box across all frames prevents any camera jitter during motion!
    corners8 = np.array(
        [[x, y, z] for x in (box_min[0], box_max[0]) for y in (box_min[1], box_max[1]) for z in (box_min[2], box_max[2])],
        dtype=np.float64,
    )
    proj = corners8 @ axes
    center = (proj.min(axis=0) + proj.max(axis=0)) * 0.5
    span = float(np.max(np.ptp(proj, axis=0)))
    scale = SUPER_SIZE * fill / span
    return view, axes, center, scale


def render_frame_array(look: str, frame_idx: int, total_frames: int = FRAMES):
    import numpy as np
    from PIL import Image

    u_anim = frame_idx / float(total_frames)
    view, axes, center, scale = _camera_for(look)

    if look in ("primal_reactor", "energy_reactor"):
        quads = _emit_reactor_scene(look, u_anim, view)
    elif look == "chemical_processor":
        quads = _emit_chemical_processor_scene(u_anim, view)
    elif look == "material_synthesizer":
        quads = _emit_material_synthesizer_scene(u_anim, view)
    elif look == "decomposer":
        quads = _emit_decomposer_scene(u_anim, view)
    elif look == "deep_extractor":
        quads = _emit_deep_extractor_scene(u_anim, view)
    elif look == "dimensional_entangled_link":
        quads = _emit_dimensional_link_scene(u_anim, view)
    else:
        raise ValueError(f"Unknown look: {look}")

    size = SUPER_SIZE
    zbuffer = np.full((size, size), -np.inf, dtype=np.float64)
    rgba = np.zeros((size, size, 4), dtype=np.float32)
    emissive = np.zeros((size, size, 3), dtype=np.float32)

    for points, uv, tex, solid_col, light, glow in quads:
        pts = (points @ axes - center) * scale + size * 0.5
        e1 = pts[1] - pts[0]
        e2 = pts[3] - pts[0]
        det = e1[0] * e2[1] - e1[1] * e2[0]
        if abs(det) < 1e-6:
            continue

        x0 = max(0, int(math.floor(pts[:, 0].min())))
        y0 = max(0, int(math.floor(pts[:, 1].min())))
        x1 = min(size, int(math.ceil(pts[:, 0].max())))
        y1 = min(size, int(math.ceil(pts[:, 1].max())))
        if x1 <= x0 or y1 <= y0:
            continue

        ys, xs = np.mgrid[y0:y1, x0:x1]
        dx = xs + 0.5 - pts[0, 0]
        dy = ys + 0.5 - pts[0, 1]
        inv_det = 1.0 / det
        cu = (dx * e2[1] - dy * e2[0]) * inv_det
        cv = (e1[0] * dy - e1[1] * dx) * inv_det
        inside = (cu >= -1e-4) & (cu <= 1.0 + 1e-4) & (cv >= -1e-4) & (cv <= 1.0 + 1e-4)
        if not np.any(inside):
            continue

        depth = points @ view
        dist = depth[0] + cu * (depth[1] - depth[0]) + cv * (depth[3] - depth[0])
        zb_slice = zbuffer[y0:y1, x0:x1]
        vis = inside & (dist >= zb_slice - 1e-6)
        if not np.any(vis):
            continue

        if solid_col is not None:
            rgb_lit = np.clip(solid_col[:3] * light, 0.0, 255.0)
            rgba[y0:y1, x0:x1][vis, :3] = rgb_lit
            rgba[y0:y1, x0:x1][vis, 3] = 255.0
            if glow > 0.0:
                emissive[y0:y1, x0:x1][vis] = rgb_lit * glow
            else:
                emissive[y0:y1, x0:x1][vis] = 0.0
            zb_slice[vis] = dist[vis]
        else:
            tex_n = tex.shape[0]
            su = uv[0, 0] + cu * (uv[1, 0] - uv[0, 0]) + cv * (uv[3, 0] - uv[0, 0])
            sv = uv[0, 1] + cu * (uv[1, 1] - uv[0, 1]) + cv * (uv[3, 1] - uv[0, 1])
            tx_i = np.clip(np.floor(su * tex_n / 16.0).astype(np.int32), 0, tex_n - 1)
            ty_i = np.clip(np.floor(sv * tex_n / 16.0).astype(np.int32), 0, tex_n - 1)
            col = tex[ty_i, tx_i]
            vis = vis & (col[:, :, 3] >= 128.0)
            if not np.any(vis):
                continue
            rgb_lit = np.clip(col[:, :, :3] * light, 0.0, 255.0)
            rgba[y0:y1, x0:x1][vis, :3] = rgb_lit[vis]
            rgba[y0:y1, x0:x1][vis, 3] = 255.0
            if glow > 0.0:
                emissive[y0:y1, x0:x1][vis] = rgb_lit[vis] * glow
            elif glow < 0.0:
                emissive[y0:y1, x0:x1][vis] = 0.0
            else:
                # Auto-detect luminous Primal/Energy casing veins (vivid saturated pixels on dark casing)
                c_vis = rgb_lit[vis]
                c_max = c_vis.max(axis=1)
                c_min = c_vis.min(axis=1)
                sat = c_max - c_min
                is_vein = (c_max > 135.0) & (sat > 55.0)
                em_vals = np.zeros_like(c_vis)
                em_vals[is_vein] = c_vis[is_vein] * 0.35
                emissive[y0:y1, x0:x1][vis] = em_vals
            zb_slice[vis] = dist[vis]

    # Saturation-preserving dual-stage bloom: rich light spill onto dark metal/chamber without washing out hues!
    if np.any(emissive > 1.0):
        tight = _blur_rgb(emissive, 3.8)
        wide = _blur_rgb(emissive, 13.0)
        bloom = tight * 0.28 + wide * 0.16
        inside_mask = (rgba[:, :, 3:4] > 0.5).astype(np.float32)
        base_rgb = rgba[:, :, :3]
        headroom = 1.0 - 0.62 * (base_rgb / 255.0)
        rgba[:, :, :3] = np.clip(base_rgb + bloom * headroom * inside_mask, 0.0, 255.0)
        outer_halo = (tight * 0.22 + wide * 0.08) * (1.0 - inside_mask)
        halo_alpha = np.clip(outer_halo.max(axis=2) * 0.78, 0.0, 115.0)
        halo_active = halo_alpha > 2.0
        if np.any(halo_active):
            scale_a = 255.0 / np.maximum(halo_alpha[halo_active, None], 1.0)
            rgba[halo_active, :3] = np.clip(outer_halo[halo_active] * scale_a, 0.0, 255.0)
            rgba[halo_active, 3] = halo_alpha[halo_active]

    im = Image.fromarray(np.rint(rgba).astype(np.uint8), mode="RGBA")
    if OUT_SIZE != SUPER_SIZE:
        im = im.resize((OUT_SIZE, OUT_SIZE), Image.Resampling.LANCZOS)
    return im


def _worker_render_to_file(args):
    look, idx, total, out_path = args
    im = render_frame_array(look, idx, total)
    im.save(out_path, format="PNG")
    return idx


def render_animated_webp(look: str, webp_path: Path, png_path: Path, frames: int = FRAMES, frame_ms: int = FRAME_MS):
    from check_assets import strip_ancillary_chunks

    img2webp = shutil.which("img2webp")
    if not img2webp:
        raise RuntimeError("img2webp (libwebp) is required to encode animated WebP.")

    webp_path.parent.mkdir(parents=True, exist_ok=True)
    png_path.parent.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory(prefix=f"rematter-logo-{look}-") as tmp:
        tmp_dir = Path(tmp)
        tasks = [(look, i, frames, str(tmp_dir / f"f{i:03d}.png")) for i in range(frames)]
        workers = min(os.cpu_count() or 4, 8)
        with ProcessPoolExecutor(max_workers=workers) as pool:
            list(pool.map(_worker_render_to_file, tasks))

        # Hero frame for static PNG fallback: strong mid-action pose per device
        hero_frac = {"material_synthesizer": 0.48, "decomposer": 0.14, "deep_extractor": 0.25}.get(look, 0.18)
        hero_idx = int(round(frames * hero_frac)) % frames
        shutil.copyfile(tmp_dir / f"f{hero_idx:03d}.png", png_path)
        strip_ancillary_chunks(png_path)

        q = WEBP_QUALITY if look in ("primal_reactor", "energy_reactor") else WEBP_QUALITY_BENCH
        cmd = [img2webp, "-loop", "0", "-min_size", "-d", str(frame_ms), "-lossy", "-q", str(q), "-m", "4"]
        for i in range(frames):
            cmd.append(str(tmp_dir / f"f{i:03d}.png"))
        cmd += ["-o", str(webp_path)]
        subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)


def render_contact_sheet(look: str, out_path: Path, sample_count: int = 6):
    """Render a 6-frame inspection sheet on dark + light backgrounds plus 64px CurseForge thumbnail check."""
    from PIL import Image, ImageDraw

    frames_im = [render_frame_array(look, int(round(i * FRAMES / sample_count)) % FRAMES, FRAMES) for i in range(sample_count)]
    thumb = 256
    pad = 12
    # Row 1: 6 frames on CurseForge dark (#1a1a1a), Row 2: 3 frames on light (#f4f6f8) + 3 scaled 64px/128px checks on dark
    w = sample_count * thumb + (sample_count + 1) * pad
    h = 2 * thumb + 3 * pad
    sheet = Image.new("RGBA", (w, h), (18, 20, 24, 255))
    draw = ImageDraw.Draw(sheet)

    for i, im in enumerate(frames_im):
        x = pad + i * (thumb + pad)
        draw.rectangle((x, pad, x + thumb, pad + thumb), fill=(26, 26, 30, 255))
        small = im.resize((thumb, thumb), Image.Resampling.LANCZOS)
        sheet.alpha_composite(small, (x, pad))

    for i in range(3):
        x = pad + i * (thumb + pad)
        y = 2 * pad + thumb
        draw.rectangle((x, y, x + thumb, y + thumb), fill=(244, 246, 248, 255))
        small = frames_im[i * 2].resize((thumb, thumb), Image.Resampling.LANCZOS)
        sheet.alpha_composite(small, (x, y))

    # CurseForge list-size readability strip (128px + 64px + 48px on dark card)
    x_box = pad + 3 * (thumb + pad)
    y_box = 2 * pad + thumb
    draw.rectangle((x_box, y_box, w - pad, y_box + thumb), fill=(26, 26, 30, 255))
    hero = frames_im[1]
    cx = x_box + 24
    for sz in (160, 96, 64, 48):
        icon = hero.resize((sz, sz), Image.Resampling.LANCZOS)
        sheet.alpha_composite(icon, (cx, y_box + (thumb - sz) // 2))
        cx += sz + 24

    out_path.parent.mkdir(parents=True, exist_ok=True)
    sheet.convert("RGB").save(out_path, optimize=True)


def write_record(written: list[Path]):
    existing = {}
    if RECORD.is_file():
        existing = json.loads(RECORD.read_text(encoding="utf-8")).get("files", {})
    for path in written:
        rel = path.relative_to(ROOT).as_posix()
        existing[rel] = sha256(path)
    # Keep only paths that still exist on disk
    files = {rel: digest for rel, digest in sorted(existing.items()) if (ROOT / rel).is_file()}
    RECORD.write_text(
        json.dumps({"active": LISTING_LOGO, "size": OUT_SIZE, "frames": FRAMES, "frame_ms": FRAME_MS, "files": files}, indent=2) + "\n",
        encoding="utf-8",
    )


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Verify rendered outputs match rendered.json without re-rendering.")
    parser.add_argument("--all", action="store_true", help="Render every prepared alternative under artwork/listing/alternatives/.")
    parser.add_argument("--only", choices=LOOKS, help="Render only one named alternative into artwork/listing/alternatives/.")
    parser.add_argument("--sheets", type=Path, help="Write 6-frame contact sheets for visual inspection to DIR.")
    args = parser.parse_args(argv)

    if args.check:
        return check_recorded()

    sys.path.insert(0, str(ROOT / "tools"))

    if args.sheets:
        targets = (args.only,) if args.only else LOOKS
        for look in targets:
            out = args.sheets / f"{look}-sheet.png"
            render_contact_sheet(look, out)
            print(f"Wrote contact sheet {out}")
        return 0

    written: list[Path] = []
    if args.only:
        webp = ALTS / f"{args.only}.webp"
        png = ALTS / f"{args.only}.png"
        render_animated_webp(args.only, webp, png)
        print(f"Rendered {args.only}: {webp.stat().st_size // 1024} KB WebP, {png.stat().st_size // 1024} KB PNG")
        return 0

    targets = LOOKS if args.all else (LISTING_LOGO,)
    for look in targets:
        webp = ALTS / f"{look}.webp"
        png = ALTS / f"{look}.png"
        render_animated_webp(look, webp, png)
        written.extend([webp, png])
        print(f"Rendered {look}: {webp.stat().st_size // 1024} KB WebP, {png.stat().st_size // 1024} KB PNG")
        if look == LISTING_LOGO:
            active_webp = OUT / "curseforge-logo.webp"
            active_png = OUT / "curseforge-logo.png"
            shutil.copyfile(webp, active_webp)
            shutil.copyfile(png, active_png)
            written.extend([active_webp, active_png])

    write_record(written)
    print(f"Active CurseForge listing logo: {LISTING_LOGO} -> {OUT.relative_to(ROOT)}/curseforge-logo.webp")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
