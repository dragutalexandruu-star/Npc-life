#!/usr/bin/env python3
"""Validazione pura (solo stdlib) dei contenuti JSON NPC Life.

Uso:  python3 tools/content/validate_content.py
Exit 0 = ok. Non avvia Minecraft/Gradle, non modifica nulla.

Controlla:
1. Tutti i JSON in src/main/resources/ parsano (fabric.mod.json incluso:
   il placeholder ${version} e' una stringa JSON valida).
2. Parita' chiavi lang it_it/en_us.
3. tools/content/culture_it.json e names_it.json: schema, conteggi attesi
   e presenza VERBATIM di ogni stringa nei sorgenti Java da cui sono
   copiati (golden snapshot: se il Java cambia, questo test lo segnala).
4. tools/content/blueprint_example.json: invarianti di
   objective/Blueprint (celle in impronta, niente duplicati/ancore
   doppie, costo>0 => material_key, fasi valide).
"""
import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
errors = []


def check(cond, label):
    if not cond:
        errors.append(label)


def load(path):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except Exception as e:  # noqa: BLE001
        errors.append(f"JSON non valido {path.relative_to(ROOT)}: {e}")
        return None


# 1) resources esistenti
res = sorted((ROOT / "src/main/resources").rglob("*.json"))
for p in res:
    load(p)
print(f"resources JSON: {len(res)} file parsati")

# 2) lang parity
it = load(ROOT / "src/main/resources/assets/npclife/lang/it_it.json") or {}
en = load(ROOT / "src/main/resources/assets/npclife/lang/en_us.json") or {}
check(set(it) == set(en), f"lang parity: it-only={set(it)-set(en)} en-only={set(en)-set(it)}")
print(f"lang: {len(it)} chiavi it_it / {len(en)} en_us")

# 3) golden snapshot cultura + nomi, verbatim nel Java
culture_src = (ROOT / "src/main/java/it/alex/npclife/culture/CultureProfile.java").read_text(encoding="utf-8")
npc_src = (ROOT / "src/main/java/it/alex/npclife/NpcEntity.java").read_text(encoding="utf-8")
family_src = (ROOT / "src/main/java/it/alex/npclife/family/FamilyData.java").read_text(encoding="utf-8")

DYE = {"white", "orange", "magenta", "light_blue", "yellow", "lime", "pink",
       "gray", "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black"}
KINDS = {"costa", "montagna", "deserto", "foresta", "pianura", "neve", "palude"}

culture = load(ROOT / "tools/content/culture_it.json") or {}
check(culture.get("_meta", {}).get("schema_version") == 1, "culture schema_version != 1")
check(len(culture.get("value_names", [])) == 6, "culture value_names != 6")
for v in culture.get("value_names", []):
    check(f'"{v}"' in culture_src, f"value_name non verbatim nel Java: {v}")
kinds = culture.get("biome_kinds", {})
check(set(kinds) == KINDS, f"biome_kinds {set(kinds)} != {KINDS}")
n_strings = 0
for kind, data in kinds.items():
    check(len(data["palette"]) == 3 and set(data["palette"]) <= DYE, f"{kind} palette")
    check(len(data["festivals"]) == 3, f"{kind} festivals != 3")
    check(len(data["greetings"]) == 4, f"{kind} greetings != 4")
    check(len(data["proverbs"]) == 3, f"{kind} proverbs != 3")
    for field in ("palette", "festivals", "greetings", "proverbs"):
        for s in data[field]:
            n_strings += 1
            check(f'"{s}"' in culture_src, f"{kind}.{field} non verbatim nel Java: {s}")
    for field in ("label_it", "staple_food_it"):
        n_strings += 1
        check(f'"{data[field]}"' in culture_src, f"{kind}.{field} non verbatim: {data[field]}")
check(len(culture.get("job_phrases", {})) == 10, "job_phrases != 10")
for job, phrase in culture.get("job_phrases", {}).items():
    n_strings += 1
    check(f'"{phrase}"' in culture_src, f"job_phrase {job} non verbatim: {phrase}")
print(f"cultura: 7 territori, {n_strings} stringhe verificate verbatim in CultureProfile.java")

names = load(ROOT / "tools/content/names_it.json") or {}
expected = {"first_names": (16, npc_src), "jobs": (4, npc_src),
            "surnames": (20, family_src), "child_names": (20, family_src)}
for field, (count, src) in expected.items():
    values = names.get(field, [])
    check(len(values) == count, f"names.{field} = {len(values)} != {count}")
    check(len(set(values)) == len(values), f"names.{field} duplicati")
    for s in values:
        check(f'"{s}"' in src, f"names.{field} non verbatim nel Java: {s}")
print("nomi: 16 nomi / 4 mestieri / 20 cognomi / 20 nomi bambini, verbatim")

# 4) blueprint esempio: invarianti Blueprint.java
PHASES = {"CLEAR", "FOUNDATION", "SOLID", "WEAK", "FUNCTIONAL", "DECORATE"}
ID_RE = re.compile(r"^[a-z0-9_.-]+:[a-z0-9_/.-]+(\[[a-z0-9_=,]+\])?$")
bp = load(ROOT / "tools/content/blueprint_example.json") or {}
sx, sy, sz = bp.get("size", [0, 0, 0])
seen, anchors = set(), set()
for c in bp.get("cells", []):
    pos = (c["dx"], c["dy"], c["dz"])
    check(0 <= c["dx"] < sx and 0 <= c["dy"] < sy and 0 <= c["dz"] < sz, f"cella fuori impronta {pos}")
    check(pos not in seen, f"cella duplicata {pos}")
    seen.add(pos)
    check(c["phase"] in PHASES, f"fase ignota {c['phase']}")
    check(bool(ID_RE.match(c["state_key"])), f"state_key malformata {c['state_key']}")
    check(c["material_cost"] >= 0, f"material_cost negativo {pos}")
    check(c["material_cost"] == 0 or bool(c["material_key"]), f"costo senza material_key {pos}")
    if c["anchor_role"]:
        check(c["anchor_role"] not in anchors, f"ancora duplicata {c['anchor_role']}")
        anchors.add(c["anchor_role"])
check(bool(bp.get("cells")), "blueprint senza celle")
mats = {}
for c in bp.get("cells", []):
    if c["material_cost"]:
        mats[c["material_key"]] = mats.get(c["material_key"], 0) + c["material_cost"]
print(f"blueprint esempio: {len(seen)} celle, ancore={sorted(anchors)}, materiali={mats}")
check(mats.get("minecraft:oak_door") == 1, "porta deve costare 1 item su 2 celle")

if errors:
    print(f"\nFAIL ({len(errors)}):")
    for e in errors:
        print(" -", e)
    sys.exit(1)
print("\nOK: tutti i controlli contenuti passati")
