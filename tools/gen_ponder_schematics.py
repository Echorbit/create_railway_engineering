#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Write the .nbt a ponder scene is built on.

A scene registered without a schematic starts on an empty level, and `showBasePlate` can only
reveal blocks that already exist there - so a scene built purely out of `world().setBlock` in the
builder renders nothing at all, which is exactly what happened: the log said
`Ponder schematic missing: create_railway_engineering:ponder/point_machine.nbt` and the player saw
an empty dark world with one outline floating in it.

So each scene gets one structure file: the checkerboard plate at y=0 (white_concrete / snow_block,
the pair Create's own scenes use) and the blocks the scene talks about at y=1. The builder then
only reveals sections and changes states; it does not invent geometry the level never had.

Usage:
    python tools/gen_ponder_schematics.py           # write the files
    python tools/gen_ponder_schematics.py --check    # verify what is on disk, write nothing
"""
from __future__ import annotations

import argparse
import pathlib
import re
import sys
import zipfile

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import nbtio as N  # noqa: E402
import local_env  # noqa: E402

ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT = ROOT / "src/main/resources/assets/create_railway_engineering/ponder"
DATA_VERSION = 3955  # 1.21.1

PLATE_SIZE = 5
PLATE_LIGHT = "minecraft:white_concrete"
PLATE_DARK = "minecraft:snow_block"

# A straight run along z, the shape every track block here is laid in.
#
# `turn` is not a geometric flag in Create 6.0: TrackBlock declares exactly two properties, SHAPE
# ("shape") and HAS_BE ("turn"), so writing `has_be` here would name a property that does not exist
# and the palette would fail to parse. Create's own schematics ship `turn=false`, which the block
# model draws; `turn=true` is what a placed track gets, and that one needs a block entity.
TRACK = ("create:track", {"shape": "zo", "turn": "false", "waterlogged": "false"})


def track_at(z):
    return ((2, 1, z), TRACK)


def ours(name, **props):
    base = {"shape": "zo", "turn": "false", "waterlogged": "false"}
    base.update({k: str(v).lower() for k, v in props.items()})
    return f"create_railway_engineering:{name}", base


SCENES: dict[str, list[tuple[tuple[int, int, int], tuple[str, dict[str, str]]]]] = {
    # The gearbox between two shafts: input on the west face, output on the east one.
    "train_gearbox": [
        ((2, 1, 2), ("create_railway_engineering:train_gearbox", {"facing": "east"})),
        ((1, 1, 2), ("create:shaft", {"axis": "x"})),
        ((3, 1, 2), ("create:shaft", {"axis": "x"})),
    ],
    # A named board standing in a run of plain track.
    "stop_marker": [
        track_at(0),
        track_at(1),
        ((2, 1, 2), ours("stop_marker", active=False)),
        track_at(3),
        track_at(4),
    ],
    # The trackside box, one clear square out from an unbroken run: the model fills its block, so
    # the neighbouring square still reads as sitting on the rails.
    "point_machine": [
        track_at(0),
        track_at(1),
        track_at(2),
        ((0, 1, 2), ("create_railway_engineering:point_machine", {"facing": "east", "lamp": "0"})),
        track_at(3),
        track_at(4),
    ],
    # The console a person works, and the unit that works it for them.
    "atc_unit": [
        ((2, 1, 2), ("create_railway_engineering:driver_cab", {"facing": "north"})),
        ((3, 1, 2), ("create_railway_engineering:atc_unit", {"facing": "north"})),
    ],
    "retarder_track": [
        track_at(0),
        track_at(1),
        ((2, 1, 2), ours("retarder_track", pressed=False, mounted=False)),
        track_at(3),
        track_at(4),
    ],
    "speed_track": [
        track_at(0),
        track_at(1),
        ((2, 1, 2), ours("speed_track", powered=False)),
        track_at(3),
        track_at(4),
    ],
}


def _expand(spec):
    """Scene spec -> list of (pos, name, properties), with the plate underneath."""
    out = []
    for x in range(PLATE_SIZE):
        for z in range(PLATE_SIZE):
            out.append(((x, 0, z), PLATE_LIGHT if (x + z) % 2 == 0 else PLATE_DARK, {}))
    for entry in spec:
        pos, (name, props) = entry
        out.append((pos, name, props))
    return out


def build(spec):
    blocks = _expand(spec)
    palette, index = [], {}
    for _, name, props in blocks:
        key = (name, tuple(sorted(props.items())))
        if key in index:
            continue
        entry = {"Name": (N.STRING, name)}
        if props:
            entry["Properties"] = (N.COMPOUND, {k: (N.STRING, v) for k, v in props.items()})
        index[key] = len(palette)
        palette.append(entry)

    block_list = []
    for pos, name, props in blocks:
        block_list.append({
            "pos": (N.LIST, ("list", N.INT, list(pos))),
            "state": (N.INT, index[(name, tuple(sorted(props.items())))]),
        })

    root = {
        "DataVersion": (N.INT, DATA_VERSION),
        "size": (N.LIST, ("list", N.INT, [PLATE_SIZE, 2, PLATE_SIZE])),
        "palette": (N.LIST, ("list", N.COMPOUND, palette)),
        "blocks": (N.LIST, ("list", N.COMPOUND, block_list)),
        "entities": (N.LIST, ("list", N.COMPOUND, [])),
    }
    return root


def _known(name: str, create: zipfile.ZipFile | None) -> bool:
    namespace, path = name.split(":", 1)
    if namespace == "minecraft":
        return True
    if namespace == "create_railway_engineering":
        return (ROOT / f"src/main/resources/assets/create_railway_engineering/blockstates/{path}.json").exists()
    if namespace == "create" and create is not None:
        return f"assets/create/blockstates/{path}.json" in create.namelist()
    return False


def _properties(name: str, create: zipfile.ZipFile | None) -> set[str] | None:
    """The property names a block actually serializes, read off its blockstate variants.

    The variants are generated from the state definition, so they are the same set the client will
    accept from a palette - which is how a wrong name like `has_be` (Create's HAS_BE is serialized
    as `turn`) gets caught here instead of at scene load.
    """
    namespace, path = name.split(":", 1)
    if namespace == "minecraft":
        return None
    try:
        if namespace == "create_railway_engineering":
            text = (ROOT / f"src/main/resources/assets/create_railway_engineering/blockstates/{path}.json").read_text(encoding="utf-8")
        elif namespace == "create" and create is not None:
            text = create.read(f"assets/create/blockstates/{path}.json").decode("utf-8")
        else:
            return None
    except (KeyError, FileNotFoundError):
        return None
    return {m.group(1) for m in re.finditer(r"(\w+)=", text)}


def check(files: dict[str, pathlib.Path], create: zipfile.ZipFile | None) -> list[str]:
    problems = []
    for scene, path in files.items():
        if not path.exists():
            problems.append(f"{scene}: no {path.name}")
            continue
        try:
            _, (_, root) = N.load(str(path))
        except Exception as error:  # noqa: BLE001 - the message is the report
            problems.append(f"{scene}: {path.name} does not parse ({error})")
            continue
        names = N.palette_names(root)
        palette = N.get(root, "palette")[2]
        for entry, name in zip(palette, names):
            if not _known(name, create):
                problems.append(f"{scene}: palette names an unknown block {name}")
                continue
            written = N.get(entry, "Properties") or {}
            known = _properties(name, create)
            if known is None:
                continue
            unknown = sorted(set(written) - known)
            if unknown:
                problems.append(f"{scene}: {name} has no propert{'y' if len(unknown) == 1 else 'ies'} "
                                f"{unknown}; it serializes {sorted(known)}")
        size = N.get(root, "size")[2]
        if list(size) != [PLATE_SIZE, 2, PLATE_SIZE]:
            problems.append(f"{scene}: size is {size}, expected {[PLATE_SIZE, 2, PLATE_SIZE]}")
        plate = [b for b in N.get(root, "blocks")[2]
                 if N.get(b, "pos")[2][1] == 0]
        if len(plate) != PLATE_SIZE * PLATE_SIZE:
            problems.append(f"{scene}: plate covers {len(plate)} blocks, "
                            f"expected {PLATE_SIZE * PLATE_SIZE}")
        for b in N.get(root, "blocks")[2]:
            pos = N.get(b, "pos")[2]
            if not (0 <= pos[0] < PLATE_SIZE and 0 <= pos[2] < PLATE_SIZE):
                problems.append(f"{scene}: block at {pos} is outside the plate")
    return problems


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true", help="verify, write nothing")
    args = parser.parse_args()

    jar = local_env.create_jar()
    create = zipfile.ZipFile(jar) if jar and pathlib.Path(jar).exists() else None

    files = {scene: OUT / f"{scene}.nbt" for scene in SCENES}
    if not args.check:
        OUT.mkdir(parents=True, exist_ok=True)
        for scene, spec in SCENES.items():
            written = N.save(str(files[scene]), "", (N.COMPOUND, build(spec)))
            print(f"wrote {files[scene].relative_to(ROOT)} ({written} B)")

    problems = check(files, create)
    if problems:
        print("[FAIL] ponder schematics")
        for p in problems:
            print("   -", p)
        return 1
    print(f"[ OK ] ponder schematics ({len(files)} files)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
