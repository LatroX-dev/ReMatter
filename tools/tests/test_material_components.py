"""Regression tests for the explicit, build-only component graph."""
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import material_components as parts
from generate_material_data import recovery_rules


class Components(unittest.TestCase):
    def setUp(self):
        wood = parts.entries({parts.WOOD: 200})
        self.catalogue = {
            "items": [dict(item="minecraft:stick", matter=wood, item_count=2, family="wood",
                           recovery_divisor_with_mod={"mod": "mekanism", "divisor": 5}, synthesis=False)],
            "families": {"wood": {"batch": {"matter": wood}}},
            "component_shares": {"@board": {"cellulose": 100}},
        }

    def assemble(self, rows, equipment=None):
        items = {name: dict(inputs=inputs, family="wood") for name, inputs in rows.items()}
        result = parts.assemble(self.catalogue, equipment or {}, items)
        return {r["item"]: r for r in result["items"]}

    def test_nested_sticks_only_discount_handles(self):
        rows = self.assemble({"test:outer": {"test:frame": 3, "minecraft:stick": 1},
                              "test:frame": {"@board": 2, "minecraft:stick": 1}})
        outer = rows["test:outer"]
        self.assertEqual(parts.entries({parts.WOOD: 1000}), outer["matter"])
        self.assertEqual(parts.entries({parts.WOOD: 400}), outer["recovery_divisor_with_mod"]["portion"])
        self.assertFalse(outer["synthesis"])
        self.assertEqual("test:outer", outer["required_item"])

    def test_nested_caps_preserve_uncapped_material_and_scale_with_the_lot(self):
        self.catalogue["items"].append(dict(
            item="test:cloth", item_count=2, matter=parts.entries(parts.solids({"pigment": 200})),
            recovery_cap_with_mod=dict(mod="test", substance="rematter:pigment", phase="solid", amount=64)))
        self.catalogue["component_shares"]["@dye"] = {"pigment": 50}
        rows = self.assemble({"test:inner": {"test:cloth": 1, "@dye": 1},
                              "test:outer": {"test:inner": 3, "minecraft:stick": 1}})
        self.assertEqual(82, rows["test:inner"]["recovery_cap_with_mod"]["amount"])
        outer = rows["test:outer"]
        self.assertEqual(246, outer["recovery_cap_with_mod"]["amount"])
        self.assertEqual(parts.solids({"pigment": 450, "cellulose": 100}), parts.amounts(outer["matter"]))
        self.assertEqual(2, len(recovery_rules(outer)))

    def test_incompatible_caps_or_fractional_recovery_require_review(self):
        for mod in ("first", "second"):
            self.catalogue["items"].append(dict(
                item="test:" + mod, item_count=2, matter=parts.entries(parts.solids({"pigment": 200})),
                recovery_cap_with_mod=dict(mod=mod, substance="rematter:pigment", phase="solid", amount=65)))
        with self.assertRaises(ValueError):
            self.assemble({"test:mix": {"test:first": 2, "test:second": 2}})
        with self.assertRaises(ValueError):
            self.assemble({"test:half": {"test:first": 1}})

    def test_cap_must_fit_even_after_the_optional_division(self):
        row = dict(item="test:carpet", matter=parts.entries(parts.solids({"pigment": 200, "protein": 2000})),
                   recovery_divisor_with_mod=dict(mod="first", divisor=4,
                                                  portion=parts.entries(parts.solids({"pigment": 200}))),
                   recovery_cap_with_mod=dict(mod="second", substance="rematter:pigment", phase="solid", amount=36))
        self.assertEqual(2, len(recovery_rules(row)))
        for invalid in (51, 0, True):
            row["recovery_cap_with_mod"]["amount"] = invalid
            with self.assertRaises(ValueError):
                recovery_rules(row)

    def test_unknowns_cycles_repeated_keys_and_empty_recipes_are_rejected(self):
        for graph in ({"test:a": {"test:b": 1}}, {"test:a": {}},
                      {"test:a": {"test:b": 1}, "test:b": {"test:a": 1}},
                      {"test:a": {"minecraft:stick": -1}}, {"test:a": {"minecraft:stick": True}}):
            with self.assertRaises(ValueError):
                self.assemble(graph)
        with self.assertRaises(ValueError):
            parts.unique([("test:a", 1), ("test:a", 2)])

    def test_assemblies_cannot_replace_registered_inputs_or_create_synthesis(self):
        with self.assertRaises(ValueError):
            self.assemble({"minecraft:stick": {"@board": 1}})
        with self.assertRaises(ValueError):
            self.assemble({}, {"test:pick": {"family": "wood", "pieces": 1, "synthesis": True}})

    def test_reject_partial_substance_and_impossible_handle(self):
        for count in (3, 7):
            self.catalogue["items"][0]["item_count"] = count
            with self.assertRaises(ValueError):
                self.assemble({"test:a": {"minecraft:stick": 1}})
        with self.assertRaises(ValueError):
            self.assemble({}, {"test:pick": {"family": "wood", "pieces": 1, "sticks": 0.01}})

    def test_upgrade_cycle_rejected_before_any_file_is_written(self):
        with self.assertRaises(ValueError):
            self.assemble({}, {"test:pick": {"family": "wood", "pieces": 1, "base": "test:pick"}})


if __name__ == "__main__":
    unittest.main()
