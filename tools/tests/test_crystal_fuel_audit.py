import json
from pathlib import Path
import tempfile
import unittest

from tools import audit_crystal_fuel


class CrystalFuelAuditToolTest(unittest.TestCase):
    def test_standalone_and_reforging_overlays_pass(self):
        standalone = audit_crystal_fuel.audit_roots("standalone", [audit_crystal_fuel.BASE_DATA])
        self.assertEqual(9, standalone["enabled_count"])
        self.assertEqual(0, standalone["disabled_count"])
        self.assertEqual(9, len({row["fuel_energy"] for row in standalone["fuels"]}))
        reforging = audit_crystal_fuel.audit_roots(
            "reforging",
            [audit_crystal_fuel.BASE_DATA, audit_crystal_fuel.REFORGING_PACK],
        )
        self.assertEqual(9, reforging["enabled_count"])
        self.assertEqual(0, reforging["disabled_count"])
        self.assertEqual([row["fuel_energy"] for row in standalone["fuels"]], [row["fuel_energy"] for row in reforging["fuels"]])

    def test_overlay_rejects_excessive_fuel_yield(self):
        with tempfile.TemporaryDirectory() as tmp:
            overlay = Path(tmp)
            fuel_file = overlay / "data/rematter/rematter/crystal_fuel/matrix_crystal.json"
            fuel_file.parent.mkdir(parents=True)
            fuel_file.write_text(json.dumps({
                "schema_version": 1,
                "item": "rematter:matrix_crystal",
                "count": 1,
                "energy": 1_000_001,
                "enabled": True,
            }))
            with self.assertRaisesRegex(ValueError, "audited ceiling"):
                audit_crystal_fuel.audit_roots("unsafe_price", [audit_crystal_fuel.BASE_DATA, overlay])

    def test_overlay_rejects_clay_producing_process(self):
        with tempfile.TemporaryDirectory() as tmp:
            overlay = Path(tmp)
            proc_file = overlay / "data/custom/rematter/process/free_clay.json"
            proc_file.parent.mkdir(parents=True)
            proc_file.write_text(json.dumps({
                "schema_version": 1,
                "type": "reaction",
                "inputs": [{"substance": "rematter:silica", "phase": "solid", "amount": 1000}],
                "outputs": [{"substance": "rematter:clay", "phase": "solid", "amount": 1000}],
                "energy": 1000,
                "ticks": 20,
            }))
            with self.assertRaisesRegex(ValueError, "zero-material crystal fuel loop"):
                audit_crystal_fuel.audit_roots("clay_loop", [audit_crystal_fuel.BASE_DATA, overlay])

    def test_overlay_rejects_underpriced_industrial_clay_process(self):
        with tempfile.TemporaryDirectory() as tmp:
            overlay = Path(tmp)
            proc_file = overlay / "data/custom/rematter/process/cheap_clay.json"
            proc_file.parent.mkdir(parents=True)
            proc_file.write_text(json.dumps({
                "schema_version": 1,
                "type": "reaction",
                "inputs": [{"substance": "rematter:silica", "phase": "solid", "amount": 1000}],
                "outputs": [{"substance": "rematter:clay", "phase": "solid", "amount": 1000}],
                "energy": 64000,
                "ticks": 200,
                "industrial": {
                    "min_field": 4,
                    "requires_known_outputs": True,
                    "product": "rematter:clay",
                },
            }))
            with self.assertRaisesRegex(ValueError, "zero-material crystal fuel loop"):
                audit_crystal_fuel.audit_roots("underpriced_clay", [audit_crystal_fuel.BASE_DATA, overlay])

    def test_overlay_rejects_clay_environment_source(self):
        with tempfile.TemporaryDirectory() as tmp:
            overlay = Path(tmp)
            src_file = overlay / "data/custom/rematter/environment_source/free_clay.json"
            src_file.parent.mkdir(parents=True)
            src_file.write_text(json.dumps({
                "schema_version": 1,
                "id": "custom:free_clay",
                "renewable": True,
                "outputs": [{"substance": "rematter:clay", "phase": "solid", "amount": 250}],
                "energy": 32000,
                "ticks": 200,
                "dimensions": ["minecraft:overworld"],
                "requires_open_air": False,
            }))
            with self.assertRaisesRegex(ValueError, "zero-material crystal fuel loop"):
                audit_crystal_fuel.audit_roots("clay_env", [audit_crystal_fuel.BASE_DATA, overlay])

    def test_overlay_cannot_bypass_clay_guard_with_enabled_false(self):
        with tempfile.TemporaryDirectory() as tmp:
            overlay = Path(tmp)
            proc_file = overlay / "data/custom/rematter/process/sneaky_clay.json"
            proc_file.parent.mkdir(parents=True)
            proc_file.write_text(json.dumps({
                "schema_version": 1,
                "enabled": False,
                "type": "reaction",
                "inputs": [{"substance": "rematter:silica", "phase": "solid", "amount": 1000}],
                "outputs": [{"substance": "rematter:clay", "phase": "solid", "amount": 1000}],
                "energy": 1,
                "ticks": 20,
            }))
            with self.assertRaisesRegex(ValueError, "zero-material crystal fuel loop"):
                audit_crystal_fuel.audit_roots("enabled_false_bypass", [audit_crystal_fuel.BASE_DATA, overlay])

    def test_overlay_rejects_inflated_clay_ball_batch_count(self):
        with tempfile.TemporaryDirectory() as tmp:
            overlay = Path(tmp)
            profile_file = overlay / "data/rematter/rematter/material_profile/vanilla/clay_ball.json"
            profile_file.parent.mkdir(parents=True)
            profile_file.write_text(json.dumps({
                "schema_version": 1,
                "item": "minecraft:clay_ball",
                "item_count": 64,
                "matter": [{"substance": "rematter:clay", "phase": "solid", "amount": 1000}],
                "decomposition_energy": 8000,
                "synthesis_energy": 16000,
                "ticks": 200,
            }))
            with self.assertRaisesRegex(ValueError, "zero-material crystal fuel loop"):
                audit_crystal_fuel.audit_roots("clay_ball_64x", [audit_crystal_fuel.BASE_DATA, overlay])

    def test_overlay_rejects_crystal_synthesis_enable(self):
        with tempfile.TemporaryDirectory() as tmp:
            overlay = Path(tmp)
            synth_file = overlay / "data/rematter/rematter/synthesis/compat/rematter/matrix_crystal.json"
            synth_file.parent.mkdir(parents=True)
            synth_file.write_text(json.dumps({
                "schema_version": 1,
                "item": "rematter:matrix_crystal",
                "category": "raw_material",
            }))
            with self.assertRaisesRegex(ValueError, "Enabled crystal synthesis"):
                audit_crystal_fuel.audit_roots("crystal_synth", [audit_crystal_fuel.BASE_DATA, overlay])

    def test_overlay_rejects_unauthorized_core_recipe(self):
        with tempfile.TemporaryDirectory() as tmp:
            overlay = Path(tmp)
            recipe_file = overlay / "data/custom/recipe/free_core.json"
            recipe_file.parent.mkdir(parents=True)
            recipe_file.write_text(json.dumps({
                "type": "minecraft:crafting_shapeless",
                "ingredients": ["minecraft:cobblestone"],
                "result": {"id": "rematter:matrix_crystal", "count": 2},
            }))
            with self.assertRaisesRegex(ValueError, "Matrix crystal producer mismatch"):
                audit_crystal_fuel.audit_roots("unsafe_recipe", [audit_crystal_fuel.BASE_DATA, overlay])

    def test_overlay_rejects_unapproved_fuel_item(self):
        with tempfile.TemporaryDirectory() as tmp:
            overlay = Path(tmp)
            fuel_file = overlay / "data/rematter/rematter/crystal_fuel/coal.json"
            fuel_file.parent.mkdir(parents=True)
            fuel_file.write_text(json.dumps({
                "schema_version": 1,
                "item": "minecraft:coal",
                "count": 1,
                "energy": 512,
                "enabled": True,
            }))
            with self.assertRaisesRegex(ValueError, "Unapproved crystal fuel item"):
                audit_crystal_fuel.audit_roots("unapproved_fuel", [audit_crystal_fuel.BASE_DATA, overlay])


if __name__ == "__main__":
    unittest.main()
