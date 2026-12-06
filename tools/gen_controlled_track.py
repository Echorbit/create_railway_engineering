#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""Generate the models for the controlled retarder track.

Two differences from the plain retarder track, both taken from the first build of this mod
(2026-12-03 01:18) rather than invented:

  * the pots stand **outboard**, on the ballast shoulder outside each rail, with a bracket that
    reaches in to the rail web -- the inside of the gauge is left completely clear;
  * the cap is a machined steel part (silver-white) instead of the black casting.

Positions are still derived from the rails found in Create's own model (see
gen_pot_from_track.find_rails), never from absolute coordinates, so the x-axis and the two 45
degree diagonals follow automatically.

Each straight shape gets two models: the cap standing ready (`..._zo`) and the cap sunk
(`..._zo_down`). The sunk one is used both while a wheel presses the cap and while the section has
no redstone signal, so an unwired section reads at a glance as "not in service".

Usage:
    python tools/gen_controlled_track.py
"""
from __future__ import annotations

import copy
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import gen_pot_from_track as G  # noqa: E402
import local_env  # noqa: E402

BLOCK = "controlled_retarder_track"
MODELS = G.MODELS
BLOCKSTATE = os.path.join(G.ASSETS, "blockstates", BLOCK + ".json")

TEX = {
    "pot_iron": "create_railway_engineering:block/retarder_iron",
    "pot_rust": "create_railway_engineering:block/retarder_rust",
    "cap_steel": "create_railway_engineering:block/retarder_cap_steel",
    "cap_top": "create_railway_engineering:block/retarder_cap_steel_top",
    "piston_steel": "create_railway_engineering:block/retarder_piston",
}

# How far the sliding part sinks when the cap is pressed (the same travel the first build used).
PRESS_DROP = 1.5

# Outboard geometry, in model units, as (from, to) pairs relative to two anchors:
#   d(x) = distance outward from the outer edge of the rail head (negative = inboard, over the web)
#   y(x) = height above the rail foot
# The numbers are the first build's, converted to those two anchors so the same model works on
# either rail, on the x-axis track and on the diagonals.
# The base and the cylinder are the two parts that reach the ground. The bed sits a fifth of a block
# below the ballast top (see G.ballast_bottom), and a machine that stopped at the ballast top hung in
# the air over the sleepers. The base is drawn from the bed up as a thin cast foot, and the cylinder
# from the top of that foot to its own shoulder -- stretching the base itself instead would leave a
# casting taller than the cylinder, which is not what a retarder looks like.
OUT_BASE = ((0.05, 3.35), (0.11, 1.11))       # cast foot on the shoulder, drawn down to the bed
OUT_FOOT_H = 0.40                             # how much of that foot shows above the bed
OUT_BODY = ((0.20, 3.15), (1.11, 3.51))       # cylinder body, drawn from the foot to the collar
OUT_COLLAR = ((0.40, 2.90), (3.51, 3.81))     # collar under the sliding part
OUT_ARM_OUT = ((3.00, 3.50), (2.21, 2.81))    # outer bracket, stiffens the clamp
OUT_ARM_IN = ((0.40, -1.05), (2.21, 2.61))    # arm reaching in over the rail web
OUT_ARM_LIP = ((-0.50, -1.00), (2.61, 2.86))  # its lip, resting on the web
OUT_PISTON = ((0.37, 2.53), (3.81, 5.20))     # sliding piston (moves)
OUT_FLANGE = ((0.15, 2.75), (5.20, 5.44))     # cap flange (moves)
OUT_TOP = ((0.25, 2.65), (5.44, 5.70))        # cap face the wheel meets (moves)

# Length along the track, as (from, to) offsets from the middle of the block.
ALONG_BASE = (-1.55, 1.55)
ALONG_BODY = (-1.45, 1.45)
ALONG_COLLAR = (-1.35, 1.35)
ALONG_ARM = (-0.50, 0.50)
ALONG_ARM_IN = (-0.60, 0.60)
ALONG_ARM_LIP = (-0.45, 0.45)
ALONG_PISTON = (-1.05, 1.05)
ALONG_FLANGE = (-1.25, 1.25)
ALONG_TOP = (-1.15, 1.15)


def outboard_pot(rail: dict, axis: str, center: float, lowered: bool, outer: int,
                 ground: float) -> list[dict]:
    """One retarder outside one rail.

    outer = -1 / +1 says which side of this rail faces away from the track; the rail's own head
    edge on that side is the anchor, so nothing here is tied to the block's coordinates.

    ground is the sleeper bottom (see G.ballast_bottom). The base casting goes down to it: a
    retarder stands on the ground beside the sleepers, and stopping the base at the ballast top
    would leave the machine visibly hanging in the air.
    """
    edge = rail["top1"] if outer > 0 else rail["top0"]
    yb = rail["y_base"]
    drop = PRESS_DROP if lowered else 0.0

    def d(dist: float) -> float:
        """Distance outward from the outer edge of the rail head."""
        return edge + outer * dist

    def y(off: float) -> float:
        return yb + off

    def v(a: float, b: float) -> tuple[float, float]:
        return (center + a, center + b)

    def box(dr, dy, av, mat, top=None, drop_by=0.0):
        d0, d1 = sorted((d(dr[0]), d(dr[1])))
        y0, y1 = y(dy[0]) - drop_by, y(dy[1]) - drop_by
        return G._box(d0, d1, y0, y1, v(*av)[0], v(*av)[1], mat, axis, top)

    els = [
        box(OUT_BASE[0], (ground - yb, ground - yb + OUT_FOOT_H), ALONG_BASE, "#pot_rust"),
        box(OUT_BODY[0], (ground - yb + OUT_FOOT_H, OUT_BODY[1][1]), ALONG_BODY, "#pot_iron"),
        box(OUT_COLLAR[0], OUT_COLLAR[1], ALONG_COLLAR, "#pot_iron"),
        box(OUT_ARM_OUT[0], OUT_ARM_OUT[1], ALONG_ARM, "#pot_iron"),
        box(OUT_ARM_IN[0], OUT_ARM_IN[1], ALONG_ARM_IN, "#pot_iron"),
        box(OUT_ARM_LIP[0], OUT_ARM_LIP[1], ALONG_ARM_LIP, "#pot_iron"),
        # The sliding part: piston, flange and face all move together. The rod and flange are one
        # shade darker than the cap face above them (`piston_steel`), so the cap reads as the top
        # of the machine and the rod as the part that travels -- and both stay lighter than the
        # cast body, which is what the rod is seen against.
        box(OUT_PISTON[0], OUT_PISTON[1], ALONG_PISTON, "#piston_steel", drop_by=drop),
        box(OUT_FLANGE[0], OUT_FLANGE[1], ALONG_FLANGE, "#piston_steel", top="#cap_top", drop_by=drop),
        box(OUT_TOP[0], OUT_TOP[1], ALONG_TOP, "#cap_steel", top="#cap_top", drop_by=drop),
    ]

    # Signal plate, set into the outer face of the fixed body casting, sitting on the foot.
    #
    # It used to ride on the piston, high up beside the cap, then dropped to mid-height beside the
    # bracket. Now it stands directly on the rust foot, filling the bottom band of the casting: the
    # lowest band of the face is the one the eye reads as part of the base rather than as a label on
    # the working part, and it is the only one with nothing standing proud of it -- the collar is
    # above and the outer bracket is higher still.
    #
    # Flush with the foot rather than a little above it, so the plate and the foot read as one
    # assembly; the height is a sixth of the casting, which is the proportion the drawing asks for.
    # Being on the body it does not travel with the piston, which is why TrackLamps does not drop
    # its particle when the cap is pressed.
    body_out = OUT_BODY[0][1]
    foot_top = ground - yb + OUT_FOOT_H
    els.append(box((body_out, body_out + G.LAMP_T), (foot_top, foot_top + 1.15), (-1.25, 1.25),
                   "#link_signal"))
    return els


def merged(track_json: dict, els: list[dict]) -> dict:
    """Create's track model, whole, with the outboard pots appended."""
    out = copy.deepcopy(track_json)
    out["textures"] = {**track_json.get("textures", {}), **TEX}
    out["elements"] = [copy.deepcopy(e) for e in track_json["elements"]] + \
                      [copy.deepcopy(e) for e in els]
    G.verify_base(out, track_json)
    return out


def build(jar: str, track: str, axis: str, lowered: bool, diag: bool = False,
          lit: bool = False) -> dict:
    model = G.load_track_model(jar, track)
    along = "z" if axis == "z" else "x"
    across = "x" if axis == "z" else "z"
    rails = G.find_rails(model, along, across)
    els: list[dict] = []
    # One ground plane for the whole block, read once from the bed
    ground = G.ballast_bottom(model)
    for i, r in enumerate(rails):
        # rails are sorted laterally: the first one faces the negative direction on its outer side
        outer = -1 if i == 0 else 1
        center = (r["v0"] + r["v1"]) / 2.0
        els += outboard_pot(r, axis, center, lowered, outer, ground)
    data = merged(model, els)
    if diag:
        # The pots are modelled against a straight track and turned with it; no hand-tuned angles
        data = G.to_diagonal(data, len(model["elements"]), axis)
    # No panel geometry -- the addresses are set in the editor menu -- but the signal plates on the
    # pistons reference `#link_signal`, and a model that names a texture it does not define fails to
    # load. A retarder has no full scale at all, so its editor has no row for one either.
    G.append_link_panel(data, lit=lit)
    G.check_bounds(data)
    return data


def dump(path: str, data: dict) -> None:
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
    print("  ->", os.path.relpath(path, G.ROOT))


def sync_blockstate(jar: str) -> None:
    """Derive the blockstate from Create's, adding the two properties this block has.

    Mapping, per straight shape:
        powered=false, pressed=false -> ..._down      (no signal: cap sunk, dark strips)
        powered=false, pressed=true  -> ..._down      (cannot happen, but the state exists)
        powered=true,  pressed=false -> ...           (in service, cap ready, strips lit)
        powered=true,  pressed=true  -> ..._down_lit  (a wheel is on the cap, strips still lit)

    Four models per shape rather than two: the strips follow the signal, the cap follows the wheel,
    and those are independent -- a section that is powered with a car on it is sunk *and* lit.

    Every other shape (curves, slopes, crossings, switches) is laid as plain create:track and handed
    back in onPlace, but the blockstate still needs an entry for it, so Create's own model is kept.
    """
    import zipfile

    with zipfile.ZipFile(jar) as z:
        base = json.loads(z.read("assets/create/blockstates/track.json"))
    variants: dict[str, dict] = {}
    for key, val in base["variants"].items():
        shape = key.split(",")[0].split("=", 1)[1]
        straight = shape in ("zo", "xo", "pd", "nd")
        for powered in (False, True):
            for pressed in (False, True):
                k = key + (",powered=%s,pressed=%s" % (str(powered).lower(), str(pressed).lower()))
                if not straight:
                    variants[k] = copy.deepcopy(val)
                    continue
                sunk = (not powered) or pressed
                model = "create_railway_engineering:block/" + BLOCK + "_" + shape + \
                        ("_down" if sunk else "") + ("_lit" if powered else "")
                entry = {"model": model}
                # Diagonals are already at 45 degrees inside the model and take no blockstate turn
                if "y" in val and shape not in ("pd", "nd"):
                    entry["y"] = val["y"]
                variants[k] = entry
    with open(BLOCKSTATE, "w", encoding="utf-8") as f:
        json.dump({"variants": variants}, f, ensure_ascii=False, indent=2)
    print("  ->", os.path.relpath(BLOCKSTATE, G.ROOT), f"({len(variants)} variants)")


def main() -> None:
    jar = G.find_jar(None)
    print("Create jar:", jar)
    # (Create model, axis, output suffix, diagonal) x cap up/down x strips idle/live
    shapes = [
        ("z_ortho", "z", "zo", False),
        ("x_ortho", "x", "xo", False),
        ("z_ortho", "z", "pd", True),
        ("x_ortho", "x", "nd", True),
    ]
    for track, axis, suffix, diag in shapes:
        for lowered in (False, True):
            for lit in (False, True):
                name = f"{BLOCK}_{suffix}" + ("_down" if lowered else "") + ("_lit" if lit else "")
                print(f"[{name}]")
                dump(os.path.join(MODELS, name + ".json"),
                     build(jar, track, axis, lowered, diag, lit))
    sync_blockstate(jar)


if __name__ == "__main__":
    main()
