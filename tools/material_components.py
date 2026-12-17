"""Combine reviewed ingredient lists at build time. They never add synthesis permissions."""
from collections import Counter
from fractions import Fraction
import json
from pathlib import Path
import re

DATA = Path(__file__).parent / "data"
WOOD = "rematter:cellulose", "solid"


def unique(pairs):
    result = dict(pairs)
    if len(result) != len(pairs):
        raise ValueError("Duplicate composition key")
    return result


def entries(amounts):
    return [{"substance": key, "phase": phase, "amount": amount}
            for (key, phase), amount in sorted(amounts.items())]


def amounts(rows):
    result = {(m["substance"], m["phase"]): m["amount"] for m in rows}
    if len(rows) != len(result) or not all(type(v) is int and v > 0 for v in result.values()):
        raise ValueError("Invalid or repeated ingredient")
    return Counter(result)


def solids(value):
    return amounts([{"substance": "rematter:" + k, "phase": "solid", "amount": v} for k, v in value.items()])


def assemble(catalogue, equipment, assemblies):
    """Expand only individually listed items. Each reference is paid in whole recipe lots."""
    original = {r["item"]: r for r in catalogue["items"]}
    families = catalogue["families"]
    if equipment.keys() & assemblies.keys():
        raise ValueError("Overlapping equipment and assembly definitions")
    ready = {}
    visiting = set()

    def resolve(item):
        if item in ready:
            return ready[item]
        if item in visiting:
            raise ValueError(f"Circular components at {item}")
        visiting.add(item)
        row = original.get(item)
        spec = equipment.get(item) or assemblies.get(item)
        if spec is None:
            if row is None:
                raise ValueError(f"Unknown component {item}")
            visiting.remove(item)
            return row
        if row and (row["synthesis"] or "recovery_divisor_with_mod" in row or "synthesis_matter" in row):
            raise ValueError(f"Cannot replace protected profile {item}")
        family = spec.get("family", row and row["family"])
        if family not in families or row and family != row["family"]:
            raise ValueError(f"Invalid research family for {item}")
        cap = None
        sticks = 0
        count = spec.get("count", 1)
        if item in equipment:
            if spec.keys() - {"family", "pieces", "head", "extras", "sticks", "base", "cap_with_mod", "source"}:
                raise ValueError(f"Unknown equipment property for {item}")
            if row:
                if row["item_count"] != 1 or "head" in spec or "pieces" in spec:
                    raise ValueError(f"Cannot redefine existing head {item}")
                total = amounts(row["matter"])
            elif "head" in spec:
                total = solids(spec["head"])
            else:
                pieces = spec["pieces"]
                if type(pieces) is not int or pieces < 1:
                    raise ValueError(f"Invalid number of head components for {item}")
                total = amounts(families[family]["batch"]["matter"])
                for key in total:
                    total[key] *= pieces
            if "base" in spec:
                base = resolve(spec["base"])
                if spec["base"] not in equipment or base["item_count"] != 1:
                    raise ValueError(f"Expected an equipment base for {item}")
                total.update(amounts(base["matter"]))
                rule = base.get("recovery_divisor_with_mod")
                if rule:
                    sticks += amounts(rule["portion"])[WOOD]
                cap = base.get("recovery_cap_with_mod")
            total.update(solids(spec.get("extras", {})))
            handle = Fraction(str(spec.get("sticks", 0))) * 100
            if handle < 0 or handle % 5:
                raise ValueError(f"Invalid stick fraction for {item}")
            if handle:
                total[WOOD] += int(handle)
                sticks += int(handle)
            if "cap_with_mod" in spec:
                c = spec["cap_with_mod"]
                cap = dict(mod=c["mod"], substance="rematter:"+c["substance"], phase="solid", amount=c["amount"])
        else:
            if row or spec.keys() - {"inputs", "family", "count"} or not spec["inputs"]:
                raise ValueError(f"Invalid assembly definition for {item}")
            total = Counter()
            reductions = Counter()
            for component, pieces in spec["inputs"].items():
                if type(pieces) is not int or pieces < 1:
                    raise ValueError(f"Invalid component count in {item}")
                if component.startswith("@"):
                    # Explicit lower bounds shared by alternative materials.
                    part = catalogue["component_shares"][component]
                    value, batch = solids(part), 1
                else:
                    part = resolve(component)
                    value, batch = amounts(part["matter"]), part.get("item_count", 1)
                    if limit := part.get("recovery_cap_with_mod"):
                        # Pass on the loss from the capped ingredient, not a cap on unrelated
                        # contributions of the same substance. Keep fractions until the lot closes.
                        key = limit["substance"], limit["phase"]
                        loss = value[key] - limit["amount"]
                        if loss < 0:
                            raise ValueError(f"Excessive recovery cap on {component}")
                        if loss:
                            reductions[limit["mod"], key] += Fraction(loss * pieces, batch)
                    rule = part.get("recovery_divisor_with_mod")
                    if rule:
                        portion = amounts(rule.get("portion", part["matter"]))
                        if rule["mod"] != "mekanism" or rule["divisor"] != 5 or portion.keys() != {WOOD}:
                            raise ValueError(f"Unresolved ingredient modifier in {item}")
                        sticks += Fraction(portion[WOOD] * pieces, batch)
                for key, amount in value.items():
                    total[key] += Fraction(amount * pieces, batch)
            if sticks % 5 or any(v.denominator != 1 for v in total.values()):
                raise ValueError(f"Non-integral component in {item}")
            total = Counter({k: int(v) for k, v in total.items()})
            if reductions:
                # The profile format supports one cap, independent of the stick reduction.
                (mod, key), loss = next(iter(reductions.items()))
                if len(reductions) != 1 or loss.denominator != 1 or (sticks and key == WOOD):
                    raise ValueError(f"Incompatible conditional ingredients in {item}")
                cap = dict(mod=mod, substance=key[0], phase=key[1], amount=total[key] - int(loss))
        if not total or sticks > total[WOOD] or type(count) is not int or not 1 <= count <= 64:
            raise ValueError(f"Invalid assembly lot for {item}")
        if cap and not (re.fullmatch(r"[a-z][a-z0-9_]{1,63}", cap["mod"])
                        and type(cap["amount"]) is int and 0 < cap["amount"] <= total[cap["substance"], cap["phase"]]):
            raise ValueError(f"Invalid ingredient cap for {item}")
        # Keep the existing work and energy of previously supported heads.
        units = sum(total.values())
        work = max(4000, 8 * units)
        namespace = item.split(":")[0]
        result = dict(row or dict(item=item, family=family, form="component", item_count=count, reviewed=True,
                                  synthesis=False, decomposition_energy=work, synthesis_energy=2*work,
                                  ticks=max(100, (units + 4)//5)))
        if namespace not in ("minecraft", "rematter"):
            result.update(required_mod=namespace, required_item=item)
        result.update(matter=entries(total), assembled=True)
        if sticks:
            result["recovery_divisor_with_mod"] = dict(mod="mekanism", divisor=5, portion=entries({WOOD: int(sticks)}))
        if cap:
            result["recovery_cap_with_mod"] = cap
        ready[item] = result
        visiting.remove(item)
        return result

    for item in sorted(equipment.keys() | assemblies.keys()):
        resolve(item)
    return {**catalogue, "items": [ready.get(k, v) for k, v in original.items()]
            + [ready[k] for k in sorted(ready.keys() - original.keys())]}


def load_catalogue(path):
    def read(file):
        return json.loads(file.read_text(), object_pairs_hook=unique)
    catalogue = read(path)
    if path.resolve() != (DATA / "material_catalogue.json").resolve():
        return catalogue
    components = read(DATA / "assembly_components.json")
    catalogue["component_shares"] = components["shares"]
    return assemble(catalogue, read(DATA / "equipment_components.json"), components["items"])
