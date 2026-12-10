#!/usr/bin/env python3
"""Generate cutout-safe item textures from the immutable painted icon masters.

The original painted material illustrations remain byte-for-byte untouched under
artwork/painted-icons/ and locked by SHA-256 in artwork/painted-icon-sources.json.
This deterministic pure-stdlib step normalizes their outer edge alpha through
tools/item_alpha.py so Minecraft 26.1.2's ItemModelGenerator places extruded 3D
item side quads on solid edges rather than discarded anti-aliased fringe pixels.
"""
from __future__ import annotations

import argparse
import hashlib
import json
from pathlib import Path

from generated_files import GeneratedFiles
from item_alpha import harden_png_bytes

ROOT = Path(__file__).resolve().parents[1]
REGISTRY = ROOT / 'artwork/painted-icon-sources.json'
MASTERS_DIR = ROOT / 'artwork/painted-icons'
TEX_DIR = ROOT / 'src/main/resources/assets/rematter/textures/item'


def digest(content: bytes) -> str:
    return hashlib.sha256(content).hexdigest()


def generate(check: bool = False) -> None:
    record = json.loads(REGISTRY.read_text())
    masters = record.get('masters', {})
    if not isinstance(masters, dict) or not masters:
        raise ValueError(f'No immutable painted icon masters listed in {REGISTRY.relative_to(ROOT)}')
    out = GeneratedFiles(ROOT, check)
    for rel_master, expected_sha in sorted(masters.items()):
        master_path = ROOT / rel_master
        if not master_path.is_file():
            raise ValueError(f'Missing immutable painted icon master: {rel_master}')
        raw = master_path.read_bytes()
        actual_sha = digest(raw)
        if actual_sha != expected_sha:
            raise ValueError(f'Immutable painted icon master changed: {rel_master} '
                             f'({actual_sha} != {expected_sha})')
        name = master_path.stem
        rendered = harden_png_bytes(raw, name=name)
        out.bytes(TEX_DIR / f'{name}.png', rendered)
    print(f"{'Verified' if check else 'Generated'} {out.count} painted item icons from immutable masters.")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check', action='store_true')
    generate(parser.parse_args().check)


if __name__ == '__main__':
    main()
