#!/usr/bin/env python3
"""Generate exact material research families; never infer permissions from tags or recipes."""
import argparse
import json
from pathlib import Path
from material_components import load_catalogue

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'src/main/resources/data/rematter/rematter/material_research'
MAX_FAMILY_ITEMS = 8_192  # MaterialResearch.MAX_ITEMS
MAX_DOCUMENT_LENGTH = 262_144  # ResearchData
TIMBER_PARTS = ('button', 'door', 'fence', 'fence_gate', 'pressure_plate', 'slab', 'stairs', 'trapdoor')
# Explicit natural-material Discovery allowlist. Manufactured alloys, components, essences and boss loot stay absent.
TIERS = {
    1: set('aluminum amber andesite bamboo beeswax bone boron calcite cellulose charcoal chromium clay coal copper deepslate diorite dripstone flint grain granite graphite ink_sac iron lead mud natural_ice nickel organic_dye organic_fiber salt silica silicon slime soil stone sugar sulfur tin tuff zinc'.split()),
    2: set('amethyst basalt blackstone blaze certus_quartz chorus_fruit cinnabar emerald end_stone ender_pearl fluorite glowstone gold gunpowder lapis lithium magma netherrack nether_wart obsidian osmium peridot platinum quartz quicksilver redstone ruby sapphire seashell silver soul_sand titanium uraninite uranium'.split()),
    3: set('arcane_crystal diamond dimensional_shard iridium netherite_scrap sky_stone'.split()),
}
DIMENSIONS = {
    'basalt': 'minecraft:the_nether', 'blackstone': 'minecraft:the_nether',
    'blaze': 'minecraft:the_nether', 'glowstone': 'minecraft:the_nether',
    'magma': 'minecraft:the_nether', 'netherrack': 'minecraft:the_nether',
    'nether_wart': 'minecraft:the_nether', 'quartz': 'minecraft:the_nether',
    'netherite_scrap': 'minecraft:the_nether', 'soul_sand': 'minecraft:the_nether',
    'chorus_fruit': 'minecraft:the_end', 'end_stone': 'minecraft:the_end',
}
NAMES = {
    'silica': 'Sand & Glass',
    'natural_ice': 'Ice',
    'soil': 'Soil',
    'netherite_scrap': 'Ancient Debris & Netherite Scrap',
}


def exact_samples(pairs):
    samples = dict(pairs)
    if len(samples) != len(pairs):
        raise ValueError('Duplicate timber research sample')
    return samples


def timber_research(items):
    """Only listed parts can teach an already approved trunk's research family."""
    samples = json.loads((ROOT / 'tools/data/timber_research_samples.json').read_text(),
                         object_pairs_hook=exact_samples)
    overrides = {}
    for part, trunk in samples.items():
        component, target = items[part], items[trunk]
        family = 'bamboo' if trunk == 'minecraft:bamboo_block' else 'cellulose'
        if family == 'cellulose' and not trunk.endswith(('_log', '_stem')):
            raise ValueError(f'Expected an existing trunk or stem: {trunk}')
        # Validate species and namespace, without creating any matches from unlisted parts.
        species = trunk.rsplit('_', 1)[0]
        matches = part in {f'{species}_{kind}' for kind in TIMBER_PARTS}
        if trunk == 'integrateddynamics:menril_log' and part == 'integrateddynamics:menril_planks_stairs':
            matches = True
        if (not matches or part.startswith('rechiseled:') or component['family'] != 'timber_parts'
                or component['form'] != 'component' or component['synthesis']
                or target['family'] != family or target['form'] != 'natural' or not target['synthesis']):
            raise ValueError(f'Invalid timber research sample: {part} -> {trunk}')
        overrides[part] = family
    return overrides


def generate(check=False):
    source = load_catalogue(ROOT / 'tools/data/material_catalogue.json')
    families = source['families']
    declared = set().union(*TIERS.values())
    assert declared <= families.keys(), declared - families.keys()
    assert sum(map(len, TIERS.values())) == len(declared), 'A Discovery family has exactly one tier'
    grouped = {key: [] for key in families}
    composite = {key: [] for key in families}
    samples = timber_research({row['item']: row for row in source['items']})
    for row in source['items']:
        assert row['reviewed']
        key = samples.get(row['item'], row['family'])
        grouped[key].append(row['item'])
        if row.get('assembled'):
            def keys(values):
                return {(v['substance'], v['phase']) for v in values}
            primary = keys(families[key]['batch']['matter'])
            found = keys(row['matter'])
            if not primary <= found:
                raise ValueError(f"{row['item']} lacks the main components of {key}")
            if primary != found:
                composite[key].append(row['item'])
    expected = set()
    for key, family in sorted(families.items()):
        assert grouped[key], f'Family without exact item members: {key}'
        if len(grouped[key]) > MAX_FAMILY_ITEMS:
            raise ValueError(f'Research family {key} exceeds {MAX_FAMILY_ITEMS} members')
        # Learning teaches these retained substance identities, never their elemental composition.
        substances = sorted({(r['substance'], r['phase']) for r in family['batch']['matter']})
        tier = next((tier for tier, keys in TIERS.items() if key in keys), 0)
        doc = {'schema': 1, 'name': NAMES.get(key, key.replace('_', ' ').title()),
               'items': sorted(grouped[key]),
               'substances': [{'substance': id, 'phase': phase} for id, phase in substances],
               'derive': bool(family['synthesis']), 'starting_knowledge': False,
               'discovery_tier': tier, 'requires_dimension': DIMENSIONS.get(key, '')}
        if composite[key]:
            doc['component_samples'] = sorted(composite[key])
        path = OUT / (key + '.json'); expected.add(path)
        text = json.dumps(doc, indent=2, ensure_ascii=False) + '\n'
        if len(text) > MAX_DOCUMENT_LENGTH:
            raise ValueError(f'Research document too large: {key}')
        if check:
            if not path.exists() or path.read_text() != text:
                raise SystemExit(f'Outdated research family: {path.relative_to(ROOT)}')
        elif not path.exists() or path.read_text() != text:
            path.parent.mkdir(parents=True, exist_ok=True); path.write_text(text)
    extra = set(OUT.glob('*.json')) - expected
    if extra:
        raise SystemExit(f'Unexpected research files; remove explicitly: {sorted(extra)}')
    print(f'{len(expected)} exact families; {len(declared)} explicitly permitted Discovery families')

if __name__ == '__main__':
    parser = argparse.ArgumentParser(); parser.add_argument('--check', action='store_true')
    generate(parser.parse_args().check)
