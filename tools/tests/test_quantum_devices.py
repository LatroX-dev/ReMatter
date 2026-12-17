"""Quantum device models, dial readability and the wireless controller chamber."""
from itertools import product
from math import cos, radians, sin
from pathlib import Path
import sys
import unittest
from unittest.mock import patch

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from family_geometry import CORNERS, FACES, corner_positions, corner_uvs
from family_palette import BASE, PORT_AUTOMATIC, PORT_ENERGY_INPUT, PORT_ENERGY_OUTPUT, PORT_LIGHT, WELL
from machine_palette import RGB
import port_plates
import quantum_devices
from quantum_devices import CONNECTOR, CONTROLLER, GLASS, HORIZONTAL, connector, controller


def rotate(point, state):
    x, y, z = point
    for _ in range(state.get('x', 0) // 90):
        y, z = z, 16-y
    for _ in range(state.get('y', 0) // 90):
        x, z = 16-z, x
    return x, y, z


class QuantumDevicesTest(unittest.TestCase):
    def test_connector_modes_and_outward_facing_dial(self):
        family, sprites = connector()
        states = family.blockstates[CONNECTOR]['variants']
        directions = {'input': {PORT_ENERGY_INPUT}, 'output': {PORT_ENERGY_OUTPUT},
                      'bidirectional': {PORT_ENERGY_INPUT, PORT_ENERGY_OUTPUT}}
        self.assertEqual(set(states), {f'facing={face},mode={mode}' for face in FACES for mode in directions})
        for face in FACES:
            for mode, colours in directions.items():
                with self.subTest(face=face, mode=mode):
                    state = states[f'facing={face},mode={mode}']
                    model = family.models[state['model'].split('/')[-1]]
                    body = next(e for e in model['elements'] if e['name'] == 'body')
                    dial = body['faces']['up']
                    tile = model['textures'][dial['texture'][1:]].split('/')[-1]
                    sprite = sprites[tile]
                    inks = {p[:3] for row in sprite.rows for p in row}
                    self.assertEqual(inks & directions['bidirectional'], colours)
                    self.assertNotIn('tintindex', dial)
                    # The crystal colour stays visible even on an unlinked, steel-grey dock.
                    self.assertEqual(8, sum(p[:3] == RGB['blue'] for row in sprite.rows for p in row))
                    vertices = [rotate(p, state) for p in corner_positions('up', body['from'], body['to'])]
                    normal = {'up': (1, 3), 'down': (1, 13), 'south': (2, 3),
                              'north': (2, 13), 'east': (0, 3), 'west': (0, 13)}
                    axis, level = normal[face]
                    self.assertEqual({p[axis] for p in vertices}, {level})
                    if mode == 'bidirectional' and face in HORIZONTAL:
                        # From the viewer's side, the upper-left world corner must sample the upper-left texel.
                        lo = tuple(min(values) for values in zip(*vertices))
                        hi = tuple(max(values) for values in zip(*vertices))
                        first = tuple((lo, hi)[end][i] for i, end in enumerate(CORNERS[face][0]))
                        uvs = corner_uvs(dial['uv'], dial.get('rotation', 0))
                        self.assertEqual((0, 0), uvs[vertices.index(first)])
        # Opposed arrow tips, shoulders and stems. A two-column gap separates the stems.
        dial = sprites['quantum_dial_16x16']
        for left, y, ink in ((3, 3, PORT_ENERGY_INPUT), (7, 12, PORT_ENERGY_OUTPUT)):
            direction = 1 if y == 3 else -1
            for offset, width in enumerate((2, 4, 6, 2, 2, 2, 2)):
                row = dial.rows[y + direction*offset]
                self.assertEqual(list(range(left+3-width//2, left+3+width//2)),
                                 [i for i in range(3, 13) if row[i][:3] == ink])
                if offset >= 3:
                    self.assertTrue(all(pixel[:3] == WELL for pixel in row[7:9]))

    def test_inlays_partition_the_original_rails_and_keep_continuous_side_bands(self):
        family, _ = connector()
        rails = {'rim_x0': 'west', 'rim_x1': 'east', 'rim_z0': 'north', 'rim_z1': 'south'}
        for name, model in family.models.items():
            faces = [(piece, face) for piece in model['elements'] for face, entry in piece['faces'].items()
                     if 'tintindex' in entry]
            self.assertEqual(12, len(faces))
            self.assertTrue(all(face == 'up' and piece['name'].startswith('rim_') for piece, face in faces))
            for rail, side in rails.items():
                with self.subTest(model=name, rail=rail):
                    axis = 2 if side in ('west', 'east') else 0
                    pieces = sorted((e for e in model['elements'] if e['name'].startswith(rail + '_')),
                                    key=lambda e: e['from'][axis])
                    self.assertEqual([(4, 6), (6, 7), (7, 9), (9, 10), (10, 12)],
                                     [(p['from'][axis], p['to'][axis]) for p in pieces])
                    self.assertEqual([None, 1, 0, 1, None],
                                     [p['faces']['up'].get('tintindex') for p in pieces])
                    for piece in pieces:
                        self.assertEqual((1, 3), (piece['from'][1], piece['to'][1]))
                        lo, hi = (piece['from'][axis]-4)*2, (piece['to'][axis]-4)*2
                        top = piece['faces']['up']
                        self.assertEqual([lo, 0, hi, 2] if axis == 0 else [0, lo, 2, hi], top['uv'])
                        band = piece['faces'][side]
                        self.assertTrue(band['texture'].startswith('#band_'))
                        if side in ('north', 'east'):
                            lo, hi = 16-hi, 16-lo
                        self.assertEqual([lo, 0, hi, 4], band['uv'])
                        if 'tintindex' in top:
                            self.assertEqual({'up', 'down', side}, set(piece['faces']))

    def test_inlay_has_shaded_white_ink_and_steel_item_tints(self):
        family, sprites = connector()
        tints = family.items[CONNECTOR]['model']['tints']
        self.assertEqual(['minecraft:constant'] * 2, [entry['type'] for entry in tints])
        self.assertEqual([bytes((255, *PORT_AUTOMATIC))] * 2,
                         [entry['value'].to_bytes(4, 'big', signed=True) for entry in tints])
        horizontal, vertical = sprites['quantum_edge_16x2'], sprites['quantum_edge_2x16']
        for x in range(16):
            top, bottom = (horizontal.pixel(x, y) for y in range(2))
            self.assertEqual((top, bottom), (vertical.pixel(0, x), vertical.pixel(1, x)))
            if 4 <= x < 12:
                self.assertEqual(top, horizontal.pixel(15-x, 0))
                self.assertTrue(all(r == g == b and a == 255 for r, g, b, a in (top, bottom)))
                self.assertGreater(top[0], bottom[0])
            else:
                self.assertEqual((WELL, WELL) if x in (3, 12) else (PORT_LIGHT, BASE), (top[:3], bottom[:3]))
        self.assertGreater(horizontal.pixel(7, 0)[0], horizontal.pixel(4, 0)[0])

    def test_connector_item_fills_the_slot_with_the_dial_upright(self):
        for look in quantum_devices.CONNECTOR_VIEWS:
            with self.subTest(look=look), patch.object(quantum_devices, 'CONNECTOR_LOOK', look):
                family, _ = connector()
                item = family.item_models[CONNECTOR]
                self.assertEqual('rematter:block/' + CONNECTOR, item['parent'])
                self.assertEqual({'gui'}, set(item['display']))
                view = item['display']['gui']
                angle, yaw, roll = view['rotation']
                self.assertEqual((0, 0), (yaw, roll))
                pitch = radians(angle)
                sx, sy, sz = view['scale']
                tx, ty, _ = view['translation']

                def project(x, y, z):
                    return tx+sx*(x-8), ty+sy*(y-8)*cos(pitch)-sz*(z-8)*sin(pitch)

                elements = family.models[CONNECTOR]['elements']
                points = [project(*p) for e in elements for p in product(*zip(e['from'], e['to']))]
                for axis in zip(*points):
                    self.assertGreaterEqual(min(axis), -7.75)
                    self.assertLessEqual(max(axis), 7.75)
                    self.assertGreaterEqual(max(axis)-min(axis), 14)
                body = next(e for e in elements if e['name'] == 'body')
                face = body['faces']['up']
                vertices = [project(*p) for p in corner_positions('up', body['from'], body['to'])]
                uvs = corner_uvs(face['uv'], face.get('rotation', 0))
                xs, ys = zip(*vertices)
                self.assertEqual((min(xs), max(ys)), vertices[uvs.index((0, 0))])
                self.assertGreaterEqual(min(max(xs)-min(xs), max(ys)-min(ys)), 11)

    def test_controller_has_no_plates_and_three_outward_windows(self):
        family, sprites = controller()
        multipart = family.blockstates[CONTROLLER]['multipart']
        self.assertNotIn(CONTROLLER, port_plates.DEVICE_ROLES)
        for facing in HORIZONTAL:
            parts = [p['apply'] for p in multipart if p['when'] == {'facing': facing}]
            self.assertCountEqual([p.get('model') for p in parts],
                                  ['rematter:block/' + CONTROLLER, 'rematter:block/' + GLASS])
            self.assertEqual(parts[0].get('y'), parts[1].get('y'))
        panes = family.models[GLASS]['elements']
        self.assertCountEqual([list(e['faces']) for e in panes], [['north'], ['west'], ['east']])
        for pane in panes:
            self.assertEqual([2, 2, 14, 14], next(iter(pane['faces'].values()))['uv'])
        self.assertTrue(0 < sprites[GLASS].pixel(16, 16)[3] < 255)
        models = [m['model'] for m in family.items[CONTROLLER]['model']['models']]
        self.assertEqual(['rematter:block/' + CONTROLLER, 'rematter:item/' + CONTROLLER, 'rematter:block/' + GLASS], models)
        crystal = 'rematter:block/quantum_gem_10x10'
        self.assertNotIn(crystal, family.models[CONTROLLER]['textures'].values())
        self.assertIn(crystal, family.item_models[CONTROLLER]['textures'].values())
        gem, = family.item_models[CONTROLLER]['elements']
        self.assertEqual([8, 8, 8], gem['rotation']['origin'])
        for model in (family.models[CONTROLLER], family.models[GLASS]):
            self.assertEqual(family.item_models[CONTROLLER]['display'], model['display'])
        self.assertEqual([18, 195, 0], family.item_models[CONTROLLER]['display']['gui']['rotation'])

    def test_coils_clear_static_and_rotating_crystals_in_each_facing(self):
        for look in quantum_devices.COILS:
            with self.subTest(look=look), patch.object(quantum_devices, 'COIL_LOOK', look):
                family, _ = controller()
                self.assertCountEqual(family.compositions, [f'{CONTROLLER} {kind} {face}'
                                                          for face in HORIZONTAL for kind in ('item', 'world')])
