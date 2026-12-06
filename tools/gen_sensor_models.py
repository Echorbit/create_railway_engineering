#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""Generate the models and blockstates of the two measuring sections.

Everything geometric comes out of Create's own track model, exactly as the retarder generator does:
the lateral positions of the rails, the rail head height and the ballast top are read from
`z_ortho.json` / `x_ortho.json` inside the Create jar, never typed in by hand. The section is then
modelled against those numbers.

Two looks, because the two sections are physically different equipment and a player has to be able
to tell them apart at a glance:

* speed section -- a pair of axle-counter heads, one against the inner face of each rail, low on the
  ballast. Two separate boxes, a gap between them: that is what an axle counter looks like.
* weighing section -- one continuous platform spanning between the rails. That is what a weighing
  section looks like, and it cannot be mistaken for the speed heads.

The base track is copied whole and verified field by field (`verify_base`); no model is written if
that check fails. Elements are appended, never rewritten: `texture_size` and `groups` are copied
along with the geometry, which is what keeps the ballast and rail textures where they belong.

Usage:
    python tools/gen_sensor_models.py
    python tools/gen_sensor_models.py --create-jar "path/create-1.21.1-6.0.10.jar"
"""
from __future__ import annotations

import argparse
import copy
import json
import os
import sys
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gen_pot_from_track as G  # noqa: E402  (rail finding, uv windows, rotation, bounds check)
import local_env  # noqa: E402

ROOT = G.ROOT
ASSETS = G.ASSETS
MODELS = G.MODELS

# -- Textures: reused from the retarder set, no new image to draw -------------------------
# iron = body, rust = base plates and clamps, plate = the bright top face (lens / tread plate)
SENSOR_TEX = {
    "sensor_iron": "create_railway_engineering:block/retarder_iron",
    "sensor_rust": "create_railway_engineering:block/retarder_rust",
    "sensor_plate": "create_railway_engineering:block/retarder_cap_top",
}

# -- Dimensions, all relative to the rail / ballast, no absolute coordinates --------------
STAND_ALONG = 4.0        # how long the section is along the track
HEAD_W = 5.0             # width of one axle-counter head (lateral)
HEAD_RISE = 1.9          # how far the head rises above the ballast top
LENS_INSET = 0.4         # lens is inset from the head on every side
LENS_RISE = 0.25         # lens thickness
PAD_GAP = 0.85           # gap between the weighing platform and each rail
PAD_RISE = 1.0           # platform body height above the ballast
PAD_TOP = 0.25           # tread plate thickness on top of the platform

# -- Signal plates: the redstone indicator, one per machine ------------------------------------
# A width, not a square: the plate covers about a third of the face it is set into, which is what an
# indicator lamp looks like on a casing. Both numbers are read off the photographs of the built
# models rather than picked round -- see LAMP_T in gen_pot_from_track for why the plates are on the
# machine at all.
LAMP_LONG = 1.60         # lateral length of a speed head's plate
LAMP_END = 0.90          # along-track length of a weighing platform's end plate


def _mirror(u: float) -> float:
    """Mirror a lateral coordinate about the block centre (8.0), the same axis Create's model uses."""
    return 16.0 - u


def head_span(rail: dict, sign: int) -> tuple[float, float]:
    """Lateral span of an axle-counter head hugging one rail.

    `sign` = +1 for the rail on the negative-lateral side (its inner face looks toward +lateral),
    -1 for the other one. A 0.25 gap keeps the head clear of the rail so neither the wheel flange
    nor the model overlaps.
    """
    inner = rail["top1"] if sign > 0 else rail["top0"]
    near = inner + sign * 0.25
    far = near + sign * HEAD_W
    return min(near, far), max(near, far)


def speed_elements(rails: list[dict], b: float, center: float, axis: str) -> list[dict]:
    """Two axle-counter heads, one inside each rail, each with a lens on top."""
    els: list[dict] = []
    h = STAND_ALONG / 2.0
    v0, v1 = center - h, center + h

    for rail, sign in ((rails[0], +1), (rails[1], -1)):
        u0, u1 = head_span(rail, sign)
        # Body: dark iron, standing on the ballast
        els.append(G._box(u0, u1, b, b + HEAD_RISE, v0, v1, "#sensor_iron", axis))
        # Base plate: a slightly wider foot, reads as the mounting bracket
        els.append(G._box(u0 - 0.3, u1 + 0.3, b, b + 0.35,
                          v0 - 0.3, v1 + 0.3, "#sensor_rust", axis))
        # Lens: the bright top face, inset all round
        els.append(G._box(u0 + LENS_INSET, u1 - LENS_INSET,
                          b + HEAD_RISE, b + HEAD_RISE + LENS_RISE,
                          v0 + LENS_INSET, v1 - LENS_INSET,
                          "#sensor_plate", axis, top="#sensor_plate"))
        # Signal plate: set into the front face of the base plate, facing the approaching train.
        # The head the train meets first is the right place for its indicator, and the base plate is
        # the only part of the head wide enough to take one without looking bolted on.
        uc = (u0 + u1) / 2.0
        els.append(G.lamp_plate(uc - LAMP_LONG / 2.0, uc + LAMP_LONG / 2.0,
                                b + 0.03, b + 0.32,
                                v0 - 0.3 - G.LAMP_T, v0 - 0.3, axis))
    return els


def weigh_elements(rails: list[dict], b: float, center: float, axis: str) -> list[dict]:
    """One platform spanning the track between the rails, with a tread plate on top."""
    h = STAND_ALONG / 2.0
    v0, v1 = center - h, center + h

    left_inner = rails[0]["top1"]
    right_inner = rails[1]["top0"]
    u0, u1 = left_inner + PAD_GAP, right_inner - PAD_GAP

    els = [
        # Platform body
        G._box(u0, u1, b, b + PAD_RISE, v0, v1, "#sensor_rust", axis, top="#sensor_iron"),
        # Tread plate on top, slightly inset so the body edge stays visible
        G._box(u0 + 0.3, u1 - 0.3, b + PAD_RISE, b + PAD_RISE + PAD_TOP,
               v0 + 0.3, v1 - 0.3, "#sensor_plate", axis, top="#sensor_plate"),
    ]
    # Signal plates on both end faces of the platform. The platform is the whole instrument and it
    # is seen side-on from the track, so the ends are the two faces a driver actually looks at; one
    # plate per end keeps it symmetrical from either direction.
    for edge, out in ((u0, -1), (u1, +1)):
        els.append(G.lamp_plate(edge, edge + out * G.LAMP_T,
                                b + 0.05, b + PAD_RISE - 0.05,
                                center - LAMP_END / 2.0, center + LAMP_END / 2.0, axis))
    return els


SECTION_W = 6.0          # width of the section case (lateral), well inside the rail gauge
SECTION_LEN = 1.6        # along the track: short, so it reads as a joint and not as a platform
SECTION_RISE = 1.2       # case height above the ballast top
INDICATOR_RISE = 0.3     # thickness of the indicator plate
INDICATOR_INSET = 1.2    # inset of the indicator from the case edge


def section_elements(rails: list[dict], b: float, center: float, axis: str, lit: bool) -> list[dict]:
    """A short case between the rails with an indicator on top: a track circuit, not a platform.

    Deliberately three things at once, so it cannot be mistaken for the other two sections: it does
    not touch either rail (the speed heads do), it does not span the full width (the weighing platform
    does), and it is the only one of the three that is lit when working -- which is what a track relay
    looks like from the ground.
    """
    h = SECTION_LEN / 2.0
    v0, v1 = center - h, center + h
    u0, u1 = center - SECTION_W / 2.0, center + SECTION_W / 2.0

    return [
        G._box(u0, u1, b, b + SECTION_RISE, v0, v1, "#sensor_rust", axis, top="#sensor_iron"),
        G._box(u0 + INDICATOR_INSET, u1 - INDICATOR_INSET,
               b + SECTION_RISE, b + SECTION_RISE + INDICATOR_RISE,
               v0 + 0.2, v1 - 0.2,
               "#sensor_plate" if lit else "#sensor_iron", axis,
               top="#sensor_plate" if lit else "#sensor_iron"),
    ]


def merged(model: dict, els: list[dict]) -> dict:
    """Copy Create's track model whole, append the section elements, then hard-verify the base.

    Deliberately not reusing `gen_pot_from_track.merged`: that one injects the retarder textures.
    The verification is the same call (`verify_base`), which is the part that matters.
    """
    out = copy.deepcopy(model)
    out["textures"] = {**model.get("textures", {}), **SENSOR_TEX}
    out["elements"] = [copy.deepcopy(e) for e in model["elements"]] + \
                      [copy.deepcopy(e) for e in els]
    if not G.verify_base(out, model):
        raise SystemExit("base elements no longer match Create's track model — refusing to emit")
    return out


def build(jar: str, kind: str, track: str, axis: str, diag: bool = False,
          lit: bool = False, panel: bool = True) -> dict:
    model = G.load_track_model(jar, track)
    rails = G.find_rails(model, "z" if axis == "z" else "x",
                         "x" if axis == "z" else "z")
    b = G.ballast_top(model)
    center = (rails[0]["v0"] + rails[0]["v1"]) / 2.0

    if kind == "speed":
        els = speed_elements(rails, b, center, axis)
    elif kind == "weigh":
        els = weigh_elements(rails, b, center, axis)
    elif kind == "section":
        els = section_elements(rails, b, center, axis, lit)
    else:
        raise SystemExit(f"unknown kind {kind}")

    data = merged(model, els)
    if diag:
        data = G.to_diagonal(data, len(model["elements"]), axis)
    # No panel geometry is added any more -- the addresses and the full scale live in the editor
    # menu -- but the texture block still has to be merged for the signal plates on the machines.
    # A section sensor carries no plates, so it gets nothing.
    if panel:
        G.append_link_panel(data, lit=lit)
    G.check_bounds(data)
    return data


# Model stem per kind: the file names have to equal the registered block name, because preflight
# checks blockstates/<block>.json against the registry.
STEMS = {"speed": "speed_track", "weigh": "weigh_track", "section": "section_sensor"}


def sync_blockstate(jar: str) -> None:
    """Write both blockstates, derived from Create's own `track.json`.

    Deriving beats writing 76 variants by hand: Create's blockstate is the authority on which shape
    maps to which model and rotation, and any shape we do not model keeps pointing at Create's
    model — which is right, because a curve laid by our item is demoted to `create:track` anyway.
    Only the four straight shapes are remapped, and their `y` is dropped because the dedicated
    models already face the right way (the diagonals are modelled at 45 degrees).

    Each shape gets a `powered` pair: the block declares the property (it is what lights the signal
    strips), so every variant needs an entry, and the live one is the same model with `_lit`
    appended. Create's own blockstate does the same thing for its redstone link.
    """
    with zipfile.ZipFile(jar) as z:
        src = json.loads(z.read("assets/create/blockstates/track.json"))

    variants = src["variants"]
    for kind, stem in STEMS.items():
        out = {}
        for key, val in variants.items():
            shape = key.split(",")[0].split("=", 1)[1]
            for powered in (False, True):
                k = key + ",powered=%s" % str(powered).lower()
                v = copy.deepcopy(val)
                if shape in ("zo", "xo", "pd", "nd"):
                    v["model"] = (f"create_railway_engineering:block/{stem}_{shape}"
                                  + ("_lit" if powered else ""))
                    v.pop("y", None)
                out[k] = v
        path = os.path.join(ASSETS, "blockstates", f"{stem}.json")
        with open(path, "w", encoding="utf-8") as f:
            json.dump({"variants": out}, f, ensure_ascii=False, indent=2)
        print(f"  blockstate {stem}.json: {len(out)} variants "
              f"(4 straight shapes x idle/live -> this mod, the rest -> create)")


def item_model(kind: str) -> None:
    """Item model: the straight z model plus Create's usual hand transforms."""
    stem = STEMS[kind]
    src = os.path.join(ASSETS, "models", "item", "retarder_track.json")
    with open(src, encoding="utf-8") as f:
        tmpl = json.load(f)
    out = {"parent": f"create_railway_engineering:block/{stem}_zo",
           "display": tmpl["display"]}
    path = os.path.join(ASSETS, "models", "item", f"{stem}.json")
    with open(path, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False, indent=2)
    print("  ->", os.path.relpath(path, ROOT))


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--create-jar", default=None)
    args = ap.parse_args()
    jar = G.find_jar(args.create_jar)
    print("Create jar:", jar)

    # (kind, Create model, axis, output suffix, diagonal)
    # pd comes from z_ortho turned +45 (heading +x+z), nd from x_ortho turned +45 (heading +x-z),
    # matching Create's diag.obj / diag_2.obj.
    variants = [
        ("speed", "z_ortho", "z", "zo", False),
        ("speed", "x_ortho", "x", "xo", False),
        ("speed", "z_ortho", "z", "pd", True),
        ("speed", "x_ortho", "x", "nd", True),
        ("weigh", "z_ortho", "z", "zo", False),
        ("weigh", "x_ortho", "x", "xo", False),
        ("weigh", "z_ortho", "z", "pd", True),
        ("weigh", "x_ortho", "x", "nd", True),
        ("section", "z_ortho", "z", "zo", False),
        ("section", "x_ortho", "x", "xo", False),
        ("section", "z_ortho", "z", "pd", True),
        ("section", "x_ortho", "x", "nd", True),
    ]

    for kind, track, axis, suffix, diag in variants:
        stem = STEMS[kind]
        for lit in (False, True):
            name = f"{stem}_{suffix}" + ("_lit" if lit else "")
            print(f"[{name}]" + (" (45 deg diagonal)" if diag else ""))
            data = build(jar, kind, track, axis, diag, lit, panel=(kind != "section"))
            G.dump(os.path.join(MODELS, name + ".json"), data)

    sync_blockstate(jar)
    for kind in STEMS:
        item_model(kind)


if __name__ == "__main__":
    main()
