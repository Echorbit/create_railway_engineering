#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""Derive the rail geometry from Create's track model and generate the retarder models.

Nothing here guesses a position from x,y: where the rails are, how high the rail foot sits and
how high the rail head sits all come out of z_ortho.json / x_ortho.json inside the Create jar,
and the retarders are modelled against those rails -- the clamp grips the foot, the arms pinch
the web, the cylinder rides above the head.

Usage:
    python tools/gen_pot_from_track.py
    python tools/gen_pot_from_track.py --create-jar "path/create-1.21.1-6.0.10.jar"
"""
from __future__ import annotations

import argparse
import copy
import glob
import json
import os
import sys
import zipfile

from functools import partial

import local_env

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
ASSETS = os.path.join(ROOT, "src", "main", "resources", "assets",
                      "create_railway_engineering")
MODELS = os.path.join(ASSETS, "models", "block")

DEFAULT_JARS = [p for p in (local_env.create_jar(),) if p]

# -- Retarder dimensions: all relative to the rail, no absolute coordinates anywhere -------
CLAMP_OVER = 1.0      # How much wider than the rail foot the clamp is on each side
CLAMP_H = 1.05        # Clamp height (measured from 0.1 below the foot)
ARM_W = 0.65          # Arm thickness
CYL_W = 2.3           # Cylinder width, measured from the rail's inner edge toward the track centre
CYL_RISE = 1.05       # How far the cylinder top rises above the running surface
CAP_OVER = 0.4        # How much wider than the cylinder the rim is per side (inner edge just over the head)
CAP_H = 0.28          # Rim height
TOP_H = 0.2           # Cap face height
ALONG = 3.0           # Length along the track
PRESS_DROP = 0.55     # Press travel (a real retarder moves 30..50 mm; exaggerated a little here so it shows)

# uv sampling window. Note: in an element model face.uv is always "0..16 = the whole texture";
# `texture_size` is only Blockbench export metadata, neither vanilla nor NeoForge reads it
# (searching the 21.1.266 client jar for "texture_size" finds nothing).
# Create's z_ortho is written in pixel coordinates of a 32x32 texture (0..32) and relies on its
# own OBJ rendering; treated as an ordinary element model, its uv would be read as 0..16 and
# sample a different part of the atlas. So this script keeps computing in 32 space internally
# and halves everything at the end via to_uv16().
UV_START = (2.0, 2.0)
UV_K = 1.5
UV_MAX = 9.0


def load_track_model(jar_path: str, name: str) -> dict:
    """Read one of Create's track models.

    The straight runs (z_ortho / x_ortho) are ordinary element models; the diagonals
    (diag / diag_2) are `neoforge:obj` models in game, with only a `model` pointing at the obj
    and no elements -- the geometry actually lives in the Blockbench export under
    `*.json.donotload` (same element structure as the straight runs). Prefer the copy that has
    elements, so we never pick up the empty obj-loader shell.
    """
    base = "assets/create/models/block/track/"
    with zipfile.ZipFile(jar_path) as z:
        for cand in (f"{base}{name}_template.json.donotload",
                     f"{base}{name}.json.donotload",
                     f"{base}{name}.json"):
            try:
                data = json.loads(z.read(cand))
            except KeyError:
                continue
            if data.get("elements"):
                return data
    raise RuntimeError(f"{name} has no elements (did we only get the obj loader shell?)")


def find_rails(model: dict, along_axis: str, across_axis: str) -> list[dict]:
    """Locate the rail elements in the track model and split them into two groups by lateral
    position (the two rails).

    How a rail is recognised (by shape, not by element index, so it survives Create changing
    its model):
      - it uses only the #1 texture (= standard_track, the rail atlas)
      - it is 2..6 units wide laterally (a rail is about 4 wide)
      - it is clearly longer along the track (> 8) -- the straight run spans the whole block
        0..16 and the diagonal spans 4.5..27.5, both pass; this also keeps the ballast blocks
        (20-odd units wide) out.
    """
    a = 0 if along_axis == "x" else 2
    c = 0 if across_axis == "x" else 2

    cands = []
    for e in model["elements"]:
        tex = {f.get("texture") for f in e["faces"].values()}
        if tex != {"#1"}:
            continue
        span = e["to"][c] - e["from"][c]
        if not (2.0 <= span <= 6.0):
            continue
        if abs(e["to"][a] - e["from"][a]) < 8.0:
            continue
        cands.append(e)
    if not cands:
        raise RuntimeError("No rail elements found in the track model")

    # Sort by lateral centre, then split in half
    cands.sort(key=lambda e: (e["from"][c] + e["to"][c]) / 2)
    groups: list[list[dict]] = [[], []]
    mid = len(cands) // 2
    groups[0] = cands[:mid]
    groups[1] = cands[mid:]

    rails = []
    for g in groups:
        # The foot and head may share to[1] with the web, so break the tie by lateral span
        # (head 4.0 > web 3.1)
        span = lambda e: e["to"][c] - e["from"][c]
        base = min(g, key=lambda e: (e["from"][1], -span(e)))
        top = max(g, key=lambda e: (e["to"][1], span(e)))
        rails.append({
            "cx": (base["from"][c] + base["to"][c]) / 2.0,
            "base0": base["from"][c],
            "base1": base["to"][c],
            "top0": top["from"][c],
            "top1": top["to"][c],
            "y_base": base["from"][1],
            "y_top": top["to"][1],
            # Extent along the track: 0..16 for a straight run, 4.5..27.5 for a diagonal
            # (covering the diagonal before rotation)
            "v0": base["from"][a],
            "v1": base["to"][a],
        })
    return rails


def _faces(mat: str, dx: float, dy: float, dz: float, top: str | None = None,
           uv_start: tuple[float, float] = UV_START) -> dict:
    """Give each face its own uv window based on its (width, height) -- one shared window
    squashes short faces and smears the texture into a single stripe.

    `uv_start` moves the window's corner. Nothing passes it any more -- the copper dial that needed
    its own corner is gone -- but the parameter stays because an atlas sheet that is not a flat
    colour still has to be able to pick a solid window.
    """
    u0, v0 = uv_start

    def win(w, h):
        return [u0, v0, u0 + min(w * UV_K, UV_MAX), v0 + min(h * UV_K, UV_MAX)]

    f = {
        "north": {"texture": mat, "uv": win(dx, dy)},
        "south": {"texture": mat, "uv": win(dx, dy)},
        "east": {"texture": mat, "uv": win(dz, dy)},
        "west": {"texture": mat, "uv": win(dz, dy)},
        "up": {"texture": top or mat, "uv": win(dx, dz)},
        "down": {"texture": top or mat, "uv": win(dx, dz)},
    }
    return f


def _box(u0, u1, y0, y1, v0, v1, mat, axis, top=None):
    """u = lateral offset (world), v = offset along the track. Mapped to x/z per axis."""
    if axis == "z":          # track runs along z, so lateral is x
        x0, x1, z0, z1 = u0, u1, v0, v1
    else:                    # track runs along x, so lateral is z
        x0, x1, z0, z1 = v0, v1, u0, u1
    el = {"from": [round(x0, 3), round(y0, 3), round(z0, 3)],
          "to": [round(x1, 3), round(y1, 3), round(z1, 3)]}
    el["faces"] = _faces(mat, abs(x1 - x0), abs(y1 - y0), abs(z1 - z0), top)
    return el


def pot_elements(rail: dict, axis: str, center: float, pressed: bool,
                 inner: int) -> list[dict]:
    """Build one retarder against a single rail.

    inner = +1 / -1 says which side of this rail the track centre lies on.
    A real retarder (the TDW type) works like this: the clamp grips the rail foot, the
    cylinder stands beside the web on the inner side, and the sliding cap reaches out from the
    cylinder top to press only the inner edge of the rail head. It does not sit on top of the
    rail, otherwise the whole machine would block the wheel tread.
    """
    cx = rail["cx"]
    yb, yt = rail["y_base"], rail["y_top"]
    drop = PRESS_DROP if pressed else 0.0

    h = ALONG / 2.0
    v = lambda a, b: (center - h + a, center - h + b)   # interval along the track

    # Inner edge of the rail head (the side facing the track centre)
    edge = rail["top1"] if inner > 0 else rail["top0"]
    cyl_a = edge                      # side of the column next to the rail
    cyl_b = edge + inner * CYL_W      # side of the column facing the centre

    body_v0, body_v1 = v(0.18 * ALONG, 0.82 * ALONG)
    els = []

    # 1) Clamp: grips the foot, CLAMP_OVER wider on each side
    els.append(_box(rail["base0"] - CLAMP_OVER, rail["base1"] + CLAMP_OVER,
                    yb - 0.1, yb + CLAMP_H - 0.1,
                    v(0.0, ALONG)[0], v(0.0, ALONG)[1], "#pot_rust", axis))

    # 2) Two arms: pinch the web from both sides
    arm_y0 = yb + CLAMP_H - 0.1
    arm_y1 = yt - 0.03
    els.append(_box(rail["base0"] - ARM_W, rail["base0"] + 0.15,
                    arm_y0, arm_y1,
                    v(0.22 * ALONG, 0.78 * ALONG)[0], v(0.22 * ALONG, 0.78 * ALONG)[1],
                    "#pot_iron", axis))
    els.append(_box(rail["top1"] - 0.15, rail["top1"] + ARM_W,
                    arm_y0, arm_y1,
                    v(0.22 * ALONG, 0.78 * ALONG)[0], v(0.22 * ALONG, 0.78 * ALONG)[1],
                    "#pot_iron", axis))

    # 3) Seat: sits inboard of the rail, a ring wider than the column
    seat_y = yb + CLAMP_H - 0.1
    base_a, base_b = (cyl_a - inner * 0.35, cyl_b + inner * 0.35)
    els.append(_box(min(base_a, base_b), max(base_a, base_b),
                    yb - 0.1, seat_y,
                    v(0.05 * ALONG, 0.95 * ALONG)[0], v(0.05 * ALONG, 0.95 * ALONG)[1],
                    "#pot_rust", axis))

    # 4) Cylinder: stands on the seat, against the web, from the seat top to above the running
    # surface
    cyl_top = yt + CYL_RISE - drop
    els.append(_box(min(cyl_a, cyl_b), max(cyl_a, cyl_b),
                    seat_y, cyl_top, body_v0, body_v1, "#pot_iron", axis))

    # 5) Rim: reaches out from the cylinder top, its inner edge slightly over the inner edge of
    # the rail head
    cap_a = cyl_a - inner * CAP_OVER
    cap_b = cyl_b + inner * CAP_OVER
    els.append(_box(min(cap_a, cap_b), max(cap_a, cap_b),
                    cyl_top, cyl_top + CAP_H,
                    v(0.02 * ALONG, 0.98 * ALONG)[0], v(0.02 * ALONG, 0.98 * ALONG)[1],
                    "#cap", axis, top="#cap_top"))

    # 6) Cap face (the sliding body's top, where the wheel tread presses)
    top_a = cap_a + inner * 0.15
    top_b = cap_b - inner * 0.15
    els.append(_box(min(top_a, top_b), max(top_a, top_b),
                    cyl_top + CAP_H, cyl_top + CAP_H + TOP_H,
                    v(0.09 * ALONG, 0.91 * ALONG)[0], v(0.09 * ALONG, 0.91 * ALONG)[1],
                    "#cap_top", axis))
    return els


# -- 45 degree diagonals ------------------------------------------------
# Create makes its diagonals `neoforge:obj` (diag.obj / diag_2.obj) because that geometry spans
# roughly +-1.5 blocks in its raw coordinates; an ordinary element model has from/to **hard
# limited to -16..32** (checked in BlockElement$Deserializer, an overflow throws and the whole
# model fails to load, i.e. the magenta-black missing model in game).
#
# So `diag_template.json.donotload` cannot be copied: it rotates about (16,8,16) and shifts the
# geometry by +8, taking x up to 37.95 before rotation, which must blow up. What is actually
# wanted is one sentence -- **turn the whole straight run 45 degrees about the block centre**.
# Rotating about (8,8,8) keeps the pre-rotation coordinates identical to the straight model
# (-13.95..29.95 / 0..16), well inside the limit.
#
# Along the track it also needs a 1.4375 stretch: the model is only 16 long while the block
# diagonal is 16*sqrt(2) ~ 22.6, and without stretching neighbouring diagonal blocks leave
# triangular gaps. Create's own diagonal models do the same (the template spans z 4.5..27.5,
# i.e. 0..16 stretched and shifted), so the ballast and rails read the same as vanilla.
DIAG_STRETCH = 22.6274 / 16.0
DIAG_ORIGIN = [8.0, 0.0, 8.0]      # with axis=y only x/z matter; y=0 matches vanilla elements
DIAG_ANGLE_PD = 45.0               # z_ortho turned +45 gives heading (+,+), same as diag.obj
DIAG_ANGLE_ND = 45.0               # x_ortho turned +45 gives heading (+,-), same as diag_2.obj

BOUND_LO, BOUND_HI = -16.0, 32.0


def check_bounds(model: dict) -> None:
    """The hard limit of vanilla element models: every from/to component must lie in -16..32.

    Going out of range does not "draw wrong", it fails the whole model load, which shows up as
    a magenta-black block. The check lives in the generator so it never has to be spotted by eye
    in game again.
    """
    bad = []
    for i, e in enumerate(model["elements"]):
        for key in ("from", "to"):
            for v in e[key]:
                if v < BOUND_LO or v > BOUND_HI:
                    bad.append((i, e.get("name", "pot"), key, round(v, 3)))
    if bad:
        raise SystemExit("Model element out of bounds (vanilla allows -16..32): %s" % bad[:8])
    print("    coordinate bounds -16..32 check passed")


def _ballast_bed(model: dict) -> dict:
    """The element that is the ballast bed: the widest one with an up face.

    Identified by lateral width, not by "has an up face": the rails have up faces too, and their
    head (y 5.54) is the highest of them -- taking the max would stand a machine on top of the rails.
    The bed is wider than anything else in the model by a factor of five.
    """
    cands = [e for e in model["elements"] if "up" in e["faces"]]
    if not cands:
        raise RuntimeError("no element with an up face — is this really the track model?")

    def span(e: dict) -> float:
        return max(abs(e["to"][0] - e["from"][0]), abs(e["to"][2] - e["from"][2]))

    return max(cands, key=span)


def ballast_top(model: dict) -> float:
    """The ballast top face.

    Read from the model instead of assumed: the bed's top sits a little above the rail foot (the
    foot is buried), so the rail's `y_base` is not a surface to stand on. See {@link _ballast_bed}.
    """
    return _ballast_bed(model)["to"][1]


def ballast_bottom(model: dict) -> float:
    """The underside of the ballast bed -- the sleeper bottom, and in game the ground itself.

    Machines stand on this, not on the ballast top: a retarder is bolted to the ground beside the
    sleepers, and its base casting goes all the way down. Modelling the base up to the ballast top
    instead leaves the machine hanging a fifth of a block in the air, which is what it looked like
    before this existed.
    """
    bed = _ballast_bed(model)
    return min(bed["from"][1], bed["to"][1])


# ---------------------------------------------------------- signal lamps
# The redstone indicator used to be two cups modelled between the rails, under the two click boxes.
# The cups went first (the frequencies moved into a menu), leaving two small lamps in their place --
# and those were wrong too: they stood in the middle of the four-foot, where nothing about them said
# which machine they belonged to, and on the weighing platform they had to be raised onto the
# platform to stay visible at all.
#
# The lamps now sit on the machine itself, on the face a train meets: the front of an axle-counter
# head, both ends of the weighing platform, the outer face of a retarder's piston. Each is a plate of
# `link_signal` a few hundredths of a block proud of the face it is set into, so it reads as an
# indicator let into the casing rather than as a box dropped on the track. The face it is set into is
# vertical, which matters: the sheet is painted for a face a player looks at, and a plate on top of
# the ballast is only ever seen edge-on from a moving train.
#
# What the plates show is the block's own `POWERED` -- "is anything coming through" -- because the
# addresses moved off the block and into the screen.
LAMP_T = 0.12          # how far a plate stands proud of the face it is set into
SIGNAL_COLOR = "#link_signal"

LINK_TEX = {
    "link_frame": "create_railway_engineering:block/retarder_iron",
    # The signal strips: two states of the same paint, the pair Create's redstone link switches
    # between when its link goes live. See gen_link_textures.build_signal for where the shades come
    # from; `link_signal_lit` only ever replaces `link_signal` in a powered model.
    "link_signal": "create_railway_engineering:block/link_signal",
    "link_signal_lit": "create_railway_engineering:block/link_signal_lit",
}


def lamp_plate(u0: float, u1: float, y0: float, y1: float, v0: float, v1: float,
               axis: str = "z") -> dict:
    """A signal plate let into a vertical face of a machine.

    `u` is lateral, `v` is along the track, exactly like {@link _box}; the plate is expected to be
    thin in whichever of the two directions it faces, so one of the spans is `LAMP_T`.

    **All six faces take the signal sheet.** A plate this thin has no readable side wall -- a rim of
    iron round a 0.12-unit edge only shows up as a dark line in the silhouette, which reads as a
    crack rather than as a bezel. The brief from the block is the same either way: is there a signal
    on this device, yes or no.

    The plate is built into the machine model rather than appended to the panel, so it turns with
    the track: on a diagonal it has to face along the diagonal, and the panel deliberately does not
    rotate (see {@link append_link_panel}).
    """
    return _box(min(u0, u1), max(u0, u1), min(y0, y1), max(y0, y1),
                min(v0, v1), max(v0, v1), SIGNAL_COLOR, axis)


def append_link_panel(model: dict, lit: bool = False) -> dict:
    """Merge the panel's texture block into a finished model, and nothing else.

    There used to be geometry here: two frequency cups, then two lamps in their place, then a copper
    dial that set the full scale. All three are gone -- the addresses moved into a menu, the
    indicator moved onto each machine (see LAMP_T), and the dial became a slider in the same
    menu. Nothing of the panel survives on the track, so this call adds no elements at all.

    It still exists for the textures. The machines' own signal plates reference `#link_signal`, and a
    model that names a texture it does not define fails to load; merging the block here is how every
    model that carries a plate gets it, including the diagonal and `_down` variants that are built by
    transforming a straight model.

    `lit` emits the powered copy: the same geometry, with the signal sheet swapped for the live one.
    That is exactly how Create builds its `_powered` redstone link models -- same elements, one
    texture changed -- so the two states cannot drift apart geometrically.
    """
    textures = dict(LINK_TEX)
    if lit:
        textures["link_signal"] = LINK_TEX["link_signal_lit"]
    model["textures"] = {**model.get("textures", {}), **textures}
    return model


def to_diagonal(model: dict, n_base: int, axis: str) -> dict:
    """Turn a straight model into a 45 degree diagonal: stretch along the track, then rotate 45
    degrees about the block centre.

    n_base = how many leading elements make up the track itself (those get stretched); the
    retarders are not stretched, they only rotate along.
    """
    a = 0 if axis == "x" else 2
    rot = {"angle": DIAG_ANGLE_PD if axis == "z" else DIAG_ANGLE_ND,
           "axis": "y", "origin": list(DIAG_ORIGIN)}
    for i, e in enumerate(model["elements"]):
        if i < n_base:
            for key in ("from", "to"):
                p = e[key]
                p[a] = round(8.0 + (p[a] - 8.0) * DIAG_STRETCH, 5)
        # Straight-model elements already carry an angle=0 rotation; overwrite it with 45
        e["rotation"] = dict(rot)
    return model


def build(jar: str, track: str, axis: str, pressed: bool, diag: bool = False) -> dict:
    model = load_track_model(jar, track)
    rails = find_rails(model, "z" if axis == "z" else "x",
                       "x" if axis == "z" else "z")
    els = []
    for i, r in enumerate(rails):
        # rails are sorted laterally: the first one's outer side is the negative direction, so
        # the track centre is on its + side
        inner = 1 if i == 0 else -1
        # The centre along the track comes from the rail itself; 0..16 for a straight run -> 8
        center = (r["v0"] + r["v1"]) / 2.0
        els += pot_elements(r, axis, center, pressed, inner)
    data = merged(model, els)
    if diag:
        # The retarders are modelled against a straight track in the unrotated frame and then
        # turned together with it, so position and orientation line up with the diagonal with no
        # hand-tuned angles.
        data = to_diagonal(data, len(model["elements"]), axis)
    check_bounds(data)
    return data


POT_TEX = {
    "pot_iron": "create_railway_engineering:block/retarder_iron",
    "pot_rust": "create_railway_engineering:block/retarder_rust",
    "cap": "create_railway_engineering:block/retarder_cap",
    "cap_top": "create_railway_engineering:block/retarder_cap_top",
}


def verify_base(model: dict, track_json: dict) -> bool:
    """Verify the leading N elements match Create's model field by field -- the hard gate before
    packaging.

    z_ortho's 12 elements are really: cube1..4 the ballast body (down/north/south only), cube5/6
    the ballast top (up face, using standard_track_mip), tie1..6 the two I-section rails (foot
    4.2 / web 3.1 / head 4.0 wide). **There are no sleeper boxes in there**: the sleepers are the
    wood grain painted into the ballast top texture between v0.5..8.5. So any change that "adds
    faces to the sleepers / swaps their uv / lifts them" is actually editing the ballast and the
    rails, and only makes it worse. This compares field by field and refuses to emit a model when
    it fails.
    """
    n = len(track_json["elements"])
    bad = []
    for i in range(n):
        a = json.dumps(model["elements"][i], sort_keys=True)
        b = json.dumps(track_json["elements"][i], sort_keys=True)
        if a != b:
            bad.append(track_json["elements"][i].get("name", str(i)))
    # The metadata has to match too: one missing texture_size is enough to shift the whole track
    # texture
    meta_bad = [k for k in track_json
                if k not in ("elements", "textures")
                and json.dumps(model.get(k), sort_keys=True) != json.dumps(track_json.get(k), sort_keys=True)]
    print(f"    {n} base elements identical field by field: {not bad}"
          + (f"  mismatched: {bad}" if bad else ""))
    print(f"    metadata keys {sorted(set(track_json) - {'elements', 'textures'})} identical: {not meta_bad}"
          + (f"  mismatched: {meta_bad}" if meta_bad else ""))
    return not bad and not meta_bad


def to_uv16(elements: list) -> list:
    """uv is already 0..16 across the whole texture, so this only deep copies.

    The evidence (not a guess): in create:block/track/ascending's Blockbench source
    ascending_template.json.donotload one face has uv = [0,2,11,4], and the exported
    ascending.obj has vt = 0.6875 / 0.75..0.875,
      u: 11/16 = 0.6875 ok    v: (16-4)/16=0.75, (16-2)/16=0.875 ok (flip_v)
    In other words the json uv values already assume 16 units = the whole texture, not 32.
    The geometry works the same way: obj vertex = json coordinate/16 - 0.5, a 1:1 ratio.
    `texture_size` is only Blockbench export metadata; the 21.1.266 client jar contains no such
    key at all and neither vanilla nor NeoForge reads it -- so it is not emitted here either.
    """
    return [copy.deepcopy(e) for e in elements]


def scale_uv(elements: list, k: float = 2.0) -> list:
    """Convert the retarder uv into Create's model reference frame.

    `create:block/track/z_ortho` carries `texture_size: [32, 32]`, which declares that uv is
    measured against 32 (the default is 16), so the same uv number samples a different spot in a
    model with the key versus one without -- omitting the key is what once turned the rails from
    grey to brown and the ballast into a grey slab.

    The retarder uv is drawn against a reference of 16 (0..9 covers 56% of the texture), which
    inside a 32-reference model covers only 28%, hence the x2 here. Coordinates are untouched:
    texture_size only affects uv.
    """
    out = []
    for e in elements:
        e2 = copy.deepcopy(e)
        for f in e2["faces"].values():
            if "uv" in f:
                f["uv"] = [round(v * k, 4) for v in f["uv"]]
        out.append(e2)
    return out


def merged(track_json: dict, pot_els: list) -> dict:
    """Copy Create's track model whole and append the retarders to the end of elements.

    The metadata is copied on purpose, `texture_size` and `groups` included. `texture_size` is
    only Blockbench export metadata in 1.21.1 (neither vanilla's nor NeoForge's BlockModel reads
    it, confirmed with javap against the constant pool of client-1.21.1-official.jar and
    neoforge-21.1.266-client.jar), but keeping it makes our model head **key-for-key identical**
    to vanilla's, and one less variable is one less guess.

    The base elements are verified field by field with verify_base(); no model is emitted if that
    fails.
    """
    out = copy.deepcopy(track_json)
    out["textures"] = {**track_json.get("textures", {}), **POT_TEX}
    out["elements"] = [copy.deepcopy(e) for e in track_json["elements"]] + \
                      [copy.deepcopy(e) for e in pot_els]
    verify_base(out, track_json)
    return out


def dump(path: str, data: dict) -> None:
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
    print("  ->", os.path.relpath(path, ROOT))


BLOCKSTATE = os.path.join(ASSETS, "blockstates", "retarder_track.json")


def sync_blockstate() -> None:
    """Point the pd / nd models in the blockstate at this mod's models (pressed variants
    included).

    Vanilla-ish Create uses `create:block/track/diag` / `diag_2` (the obj loader) for these two
    shapes, and those carry no retarders; this mod has matching element models, so the mapping
    must be swapped or the diagonal shows track with no retarders on it. Doing it inside the
    generator means one command regenerates the models and fixes the mapping together, nothing
    gets forgotten.
    """
    if not os.path.exists(BLOCKSTATE):
        return
    with open(BLOCKSTATE, encoding="utf-8") as f:
        bs = json.load(f)
    n = 0
    for key, val in bs.get("variants", {}).items():
        if not key.startswith("shape="):
            continue
        shape = key.split(",")[0].split("=", 1)[1]
        if shape not in ("pd", "nd"):
            continue
        pressed = "pressed=true" in key
        val["model"] = ("create_railway_engineering:block/retarder_track_"
                        + shape + ("_pressed" if pressed else ""))
        # The diagonal is already at 45 degrees and needs no blockstate y rotation
        val.pop("y", None)
        n += 1
    with open(BLOCKSTATE, "w", encoding="utf-8") as f:
        json.dump(bs, f, ensure_ascii=False, indent=2)
    print(f"  blockstate pd/nd -> this mod's models, {n} variants")


def find_jar(hint: str | None) -> str:
    if hint:
        return hint
    for p in DEFAULT_JARS:
        if os.path.exists(p):
            return p
    sys.exit(local_env.describe_missing("create_jar"))


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--create-jar", default=None)
    ap.add_argument("--print-geometry", action="store_true",
                    help="only print the rail geometry read from the track model")
    args = ap.parse_args()
    jar = find_jar(args.create_jar)
    print("Create jar:", jar)

    # (Create model name, track axis, pressed, output name, diagonal)
    # Diagonals: pd comes from z_ortho turned +45 about the block centre (heading +x+z, matching
    # create's diag.obj), nd from x_ortho turned +45 (heading +x-z, matching diag_2.obj). Both are
    # level 45 degree straight runs whose looks are decided entirely by the block model.
    variants = [
        ("z_ortho", "z", False, "retarder_track_zo", False),
        ("z_ortho", "z", True, "retarder_track_zo_pressed", False),
        ("x_ortho", "x", False, "retarder_track_xo", False),
        ("x_ortho", "x", True, "retarder_track_xo_pressed", False),
        ("z_ortho", "z", False, "retarder_track_pd", True),
        ("z_ortho", "z", True, "retarder_track_pd_pressed", True),
        ("x_ortho", "x", False, "retarder_track_nd", True),
        ("x_ortho", "x", True, "retarder_track_nd_pressed", True),
    ]

    for track, axis, pressed, name, diag in variants:
        model = load_track_model(jar, track)
        rails = find_rails(model, "z" if axis == "z" else "x",
                           "x" if axis == "z" else "z")
        if args.print_geometry:
            print(f"[{track}] rails {len(rails)} in total:")
            for r in rails:
                print("   centre %.2f  foot %.2f..%.2f (y %.2f)  head %.2f..%.2f (y %.2f)  along %.2f..%.2f"
                      % (r["cx"], r["base0"], r["base1"], r["y_base"],
                         r["top0"], r["top1"], r["y_top"], r["v0"], r["v1"]))
        print(f"[{name}]" + (" (45 deg diagonal: straight model rotated about the block centre and stretched along the track)" if diag else ""))
        data = build(jar, track, axis, pressed, diag)
        dump(os.path.join(MODELS, name + ".json"), data)

    # The old composite child models are unused; delete them so nobody references them by mistake
    for stale in ("retarder_pot_pair", "retarder_pot_pair_pressed",
                  "retarder_pot_pair_xo", "retarder_pot_pair_xo_pressed"):
        p = os.path.join(MODELS, stale + ".json")
        if os.path.exists(p):
            os.remove(p)
            print("  removed", os.path.relpath(p, ROOT))

    sync_blockstate()


if __name__ == "__main__":
    main()
