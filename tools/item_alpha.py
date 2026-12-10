"""Normalize item-icon alpha for Minecraft 26.1.2's extruded 3D item models.

ItemModelGenerator builds extruded 3D side quads along the outermost pixels where
alpha > 0, while ITEM_CUTOUT and ITEM_TRANSLUCENT both discard fragments below
ALPHA_CUTOUT = 0.1 (alpha <= 25). Anti-aliased outer fringes therefore place the
3D side wall onto invisible or nearly invisible pixels, making dropped and held
items look hollow along their edges.

This pure-stdlib helper hardens opaque 128x128 (and 128xN animated strip) item
icons to strict binary alpha (0 or 255) while keeping all interior anti-aliased
RGB shading intact, and strips isolated 1 px orphan pixels per frame. Documented
clear-glass icons (matrix_crystal) keep their intentional translucent interior
and rim while removing low-alpha outer fringe pixels below rim opacity.
"""
from __future__ import annotations

from pathlib import Path
import struct
import zlib

SIGNATURE = b'\x89PNG\r\n\x1a\n'
FRAME_SIZE = 128
OPAQUE_THRESHOLD = 128
# Clear-glass item icons whose rim and interior are intentionally translucent.
# (cut_threshold, min_rim_alpha): pixels below cut_threshold become transparent;
# rim fringe pixels in [cut_threshold, min_rim_alpha) snap to min_rim_alpha.
TRANSLUCENT_RIM_DEFAULTS: dict[str, tuple[int, int]] = {
    'matrix_crystal': (58, 115),
}


def _chunk(kind: bytes, data: bytes) -> bytes:
    return (struct.pack('>I', len(data)) + kind + data
            + struct.pack('>I', zlib.crc32(kind + data) & 0xffffffff))


def decode_rgba(data: bytes) -> tuple[int, int, list[bytearray]]:
    """Decode an 8-bit non-interlaced RGBA PNG into width, height and RGBA scanlines."""
    if not data.startswith(SIGNATURE):
        raise ValueError('not a PNG file')
    offset = len(SIGNATURE)
    ihdr = None
    idat_parts: list[bytes] = []
    while offset + 8 <= len(data):
        length, kind = struct.unpack('>I4s', data[offset:offset + 8])
        body = data[offset + 8:offset + 8 + length]
        offset += 12 + length
        if kind == b'IHDR':
            ihdr = body
        elif kind == b'IDAT':
            idat_parts.append(body)
        elif kind == b'IEND':
            break
    if ihdr is None:
        raise ValueError('PNG without IHDR')
    width, height, depth, colour_type, _, _, interlace = struct.unpack('>IIBBBBB', ihdr)
    if depth != 8 or colour_type != 6 or interlace != 0:
        raise ValueError(f'expected non-interlaced 8-bit RGBA PNG, got depth={depth} colour_type={colour_type} interlace={interlace}')
    stride = width * 4
    raw = zlib.decompress(b''.join(idat_parts))
    expected_len = height * (1 + stride)
    if len(raw) != expected_len:
        raise ValueError(f'unexpected PNG pixel stream length {len(raw)} != {expected_len}')
    rows: list[bytearray] = []
    prev = bytearray(stride)
    pos = 0
    for _ in range(height):
        flt = raw[pos]
        line = bytearray(raw[pos + 1:pos + 1 + stride])
        pos += 1 + stride
        if flt == 0:
            pass
        elif flt == 1:
            for i in range(4, stride):
                line[i] = (line[i] + line[i - 4]) & 255
        elif flt == 2:
            for i in range(stride):
                line[i] = (line[i] + prev[i]) & 255
        elif flt == 3:
            for i in range(4):
                line[i] = (line[i] + (prev[i] >> 1)) & 255
            for i in range(4, stride):
                line[i] = (line[i] + ((line[i - 4] + prev[i]) >> 1)) & 255
        elif flt == 4:
            for i in range(4):
                line[i] = (line[i] + prev[i]) & 255
            for i in range(4, stride):
                a = line[i - 4]
                b = prev[i]
                c = prev[i - 4]
                p = a + b - c
                pa = abs(p - a)
                pb = abs(p - b)
                pc = abs(p - c)
                pr = a if pa <= pb and pa <= pc else (b if pb <= pc else c)
                line[i] = (line[i] + pr) & 255
        else:
            raise ValueError(f'unknown PNG filter {flt}')
        rows.append(line)
        prev = line
    return width, height, rows


def encode_rgba(width: int, height: int, rows: list[bytearray]) -> bytes:
    """Encode 8-bit RGBA scanlines as a deterministic minimal-chunk PNG."""
    raw = b''.join(b'\x00' + bytes(row) for row in rows)
    return (SIGNATURE
            + _chunk(b'IHDR', struct.pack('>IIBBBBB', width, height, 8, 6, 0, 0, 0))
            + _chunk(b'IDAT', zlib.compress(raw, 9))
            + _chunk(b'IEND', b''))


def harden_rgba(width: int, height: int, rows: list[bytearray], *,
                threshold: int = OPAQUE_THRESHOLD,
                translucent_rim: tuple[int, int] | None = None) -> list[bytearray]:
    """Harden edge alpha per square frame and strip isolated 1 px orphan pixels."""
    if width != FRAME_SIZE or height < FRAME_SIZE or height % FRAME_SIZE != 0:
        raise ValueError(f'expected {FRAME_SIZE}x({FRAME_SIZE}*N) item sprite, got {width}x{height}')
    out = [bytearray(row) for row in rows]
    frames = height // FRAME_SIZE
    for frame in range(frames):
        y0 = frame * FRAME_SIZE
        y1 = y0 + FRAME_SIZE
        if translucent_rim is None:
            for y in range(y0, y1):
                row = out[y]
                for x in range(0, width * 4, 4):
                    if row[x + 3] < threshold:
                        row[x] = 0
                        row[x + 1] = 0
                        row[x + 2] = 0
                        row[x + 3] = 0
                    else:
                        row[x + 3] = 255
        else:
            cut, rim_alpha = translucent_rim
            for y in range(y0, y1):
                row = out[y]
                for x in range(0, width * 4, 4):
                    a = row[x + 3]
                    if a < cut:
                        row[x] = 0
                        row[x + 1] = 0
                        row[x + 2] = 0
                        row[x + 3] = 0
                    elif a < rim_alpha:
                        row[x + 3] = rim_alpha

        # Remove isolated 1 px pixels without an orthogonal non-transparent neighbor in the frame.
        orphans: list[tuple[int, int]] = []
        for y in range(y0, y1):
            row = out[y]
            up = out[y - 1] if y > y0 else None
            down = out[y + 1] if y + 1 < y1 else None
            for px in range(width):
                off = px * 4
                if row[off + 3] == 0:
                    continue
                if ((px > 0 and row[off - 1] > 0)
                        or (px + 1 < width and row[off + 7] > 0)
                        or (up is not None and up[off + 3] > 0)
                        or (down is not None and down[off + 3] > 0)):
                    continue
                orphans.append((y, off))
        for y, off in orphans:
            row = out[y]
            row[off] = 0
            row[off + 1] = 0
            row[off + 2] = 0
            row[off + 3] = 0
    return out


def harden_png_bytes(data: bytes, *, name: str | None = None,
                     threshold: int = OPAQUE_THRESHOLD,
                     translucent_rim: tuple[int, int] | None = None) -> bytes:
    """Decode, harden alpha, and re-encode an item sprite PNG."""
    if translucent_rim is None and name in TRANSLUCENT_RIM_DEFAULTS:
        translucent_rim = TRANSLUCENT_RIM_DEFAULTS[name]
    width, height, rows = decode_rgba(data)
    hardened = harden_rgba(width, height, rows, threshold=threshold, translucent_rim=translucent_rim)
    return encode_rgba(width, height, hardened)


def harden_png_file(path: Path, *, name: str | None = None,
                    threshold: int = OPAQUE_THRESHOLD,
                    translucent_rim: tuple[int, int] | None = None) -> bytes:
    """Harden an item sprite PNG on disk in place and return the written bytes."""
    stem = path.stem if name is None else name
    result = harden_png_bytes(path.read_bytes(), name=stem, threshold=threshold, translucent_rim=translucent_rim)
    path.write_bytes(result)
    return result
