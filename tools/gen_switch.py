#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Generate the models and blockstates for the switch machine set (a multi-block device since
0.2.6).

It only owns the three blocks `switch_machine` / `switch_rod` / `switch_detector` and touches no
other resource, so it can be rerun on its own.

Sizing basis (1 block = 1.7 m):
- machine: a ZD6 switch machine is 1.4 x 0.7 x 0.8 m, squeezed into 16 x 5.8 x 10 px;
- rod: the connecting rod between the two switch blades, throw about 150 mm ~ 1.5 px;
- detector: the small box at the rod's end, with a three-aspect lamp on top.
"""
import json, os

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "src", "main", "resources")
ASSETS = os.path.join(ROOT, "assets", "create_railway_engineering")

FACING = [("north", 0), ("east", 90), ("south", 180), ("west", 270)]


def cube(frm, to, tex, faces="nsewud", uv=None, shade=True, lens=False):
    m = {"north": "n", "south": "s", "east": "e", "west": "w", "up": "u", "down": "d"}
    x0, y0, z0 = frm
    x1, y1, z1 = to
    el = {"from": [x0, y0, z0], "to": [x1, y1, z1], "faces": {}}
    dflt = {
        "north": (x0, 16 - y1, x1, 16 - y0),
        "south": (16 - x1, 16 - y1, 16 - x0, 16 - y0),
        "east": (16 - z1, 16 - y1, 16 - z0, 16 - y0),
        "west": (z0, 16 - y1, z1, 16 - y0),
        "up": (x0, z0, x1, z1),
        "down": (x0, 16 - z1, x1, 16 - z0),
    }
    # Lamp faces: take a patch from the middle of the texture sized to the face itself. A
    # hard-coded 0..16 squashes the round lens into a horizontal bar.
    lw = {"north": x1 - x0, "south": x1 - x0, "east": z1 - z0, "west": z1 - z0,
          "up": x1 - x0, "down": x1 - x0}
    lh = {"north": y1 - y0, "south": y1 - y0, "east": y1 - y0, "west": y1 - y0,
          "up": z1 - z0, "down": z1 - z0}
    for name in ("north", "south", "east", "west", "up", "down"):
        if m[name] not in faces:
            continue
        if lens:
            w, h = lw[name], lh[name]
            u = [8 - w / 2, 8 - h / 2, 8 + w / 2, 8 + h / 2]
        else:
            u = list(uv if uv else dflt[name])
        f = {"uv": u, "texture": tex}
        if not shade:
            f["shade"] = False
        el["faces"][name] = f
    return el


def model(texmap, elements):
    # Track parts are thin, and ambient occlusion crushes the gaps between sleepers into black
    # patches, making the whole thing read as one flat plate.
    return {"parent": "block/block", "ambientocclusion": False,
            "render_type": "minecraft:cutout",
            "textures": texmap, "elements": elements}


TEX = {
    "particle": "create_railway_engineering:block/cabinet_paint",
    "paint": "create_railway_engineering:block/cabinet_paint",
    "iron": "create_railway_engineering:block/switch_iron",
    "rust": "create_railway_engineering:block/switch_iron",
    "rail": "create_railway_engineering:block/switch_rail",
    "rail_top": "create_railway_engineering:block/switch_rail_top",
    "tie": "create_railway_engineering:block/switch_tie",
    "bed": "create_railway_engineering:block/switch_bed",
}


# ------------------------------------------------------------------ machine body
def machine_body(thrown, lamp):
    """With thrown=True the two rod heads swap heights, showing the rod has moved to the other
    side."""
    hi, lo = (3.4, 2.2) if thrown else (2.2, 3.4)
    els = [
        cube((1, 0, 3), (15, 1.2, 13), "#rust", "nsewu"),                 # base
        cube((2, 1.2, 4), (14, 4.7, 12), "#paint", "nsewu"),              # housing
        cube((1.6, 4.7, 3.6), (14.4, 5.8, 12.4), "#paint", "nsewu"),      # lid
        cube((14, hi, 7), (16, hi + 1.0, 9), "#iron", "nsew"),            # east rod head
        cube((0, lo, 7), (2, lo + 1.0, 9), "#iron", "nsew"),              # west rod head
    ]
    if lamp:
        els.append(cube((2.6, 5.8, 4.6), (4.8, 6.5, 6.8), "#lamp", "nsewu",
                        lens=True, shade=False))
    return els


def machine(thrown, lamp=None):
    tex = dict(TEX)
    if lamp:
        tex["lamp"] = "create_railway_engineering:block/lamp_" + lamp
    return model(tex, machine_body(thrown, lamp is not None))


# ------------------------------------------------------------------ throw rod
def rod(offset):
    """Two supports plus a rod shifted by offset pixels; the rod spans all of Z so it lines up
    with the neighbouring blocks."""
    x0 = 6.5 + offset
    x1 = 9.5 + offset
    els = [
        cube((4, 0, 2), (12, 1.0, 4), "#iron", "nsewu"),                  # support
        cube((4, 0, 12), (12, 1.0, 14), "#iron", "nsewu"),
        cube((x0, 1.0, 0), (x1, 2.5, 16), "#rust", "nsew"),               # throw rod
        cube((x0 - 1.0, 1.0, 0), (x1 + 1.0, 2.9, 1.6), "#iron", "nsew"),  # front connector plate
        cube((x0 - 1.0, 1.0, 14.4), (x1 + 1.0, 2.9, 16), "#iron", "nsew"),
    ]
    return model(TEX, els)


# ------------------------------------------------------------------ close-lock detector
def detector(lamp):
    tex = dict(TEX)
    tex["lamp"] = "create_railway_engineering:block/lamp_" + lamp
    els = [
        cube((3, 0, 3), (13, 4.2, 13), "#paint", "nsewu"),
        cube((3.4, 4.2, 3.4), (12.6, 5.0, 12.6), "#iron", "nsewu"),
        cube((6.4, 5.0, 6.4), (9.6, 5.7, 9.6), "#lamp", "nsewu",
             lens=True, shade=False),
        cube((12.8, 1.4, 5.2), (13.2, 3.6, 11.2), "#iron", "nsew"),       # side inspection window
        cube((3, 0, 3), (4, 0.8, 4), "#iron", "nsew"),
        cube((12, 0, 12), (13, 0.8, 13), "#iron", "nsew"),
    ]
    return model(tex, els)


# ------------------------------------------------------------------ turnout (three blocks per set)
#
# Dimensions copied straight from Create's straight track model create:block/track/z_ortho (I
# checked TrackModel.getQuads with javap: apart from the ascending/diagonal vertex tweaks there is
# no scaling at all, the model renders 1:1). Its real coordinates are:
#
#   bed plate x -13.95..29.95 (2.75 blocks wide, overhanging 0.87 into each neighbour)
#   the two rail feet -9.55..-5.35 and 21.35..25.55, centres 30.9 px apart ~ 1.93 blocks
#   rail foot y=1.09375, running surface y=5.54375; sleeper top y=2.14375
#
# Up to 0.5.2 this was drawn at "one block wide, gauge 8 px", nearly four times narrower than
# Create, so a turnout laid on the main line did not line up with the track on either side (the
# 2026-12-02 screenshot).
BED_X0 = -13.95         # left end of the bed plate
BED_X1 = 29.95          # right end of the bed plate
RAIL_L = (-9.55, -5.35)     # left stock rail (foot outer edge)
RAIL_R = (21.35, 25.55)     # right stock rail
RAIL_FOOT = 1.09375     # rail foot
RAIL_TOP = 5.54375      # running surface
TIE_TOP = 2.14375       # sleeper top (the rail web sits buried in it)
TIE_BOTTOM = -1.0       # sunk below the block floor, embedded in the block underneath, invisible
TIE_Z = (2.0, 10.0)     # two per block, matching Create's z positions so the seam spacing continues
TIP_GAP = 0.2           # gap between switch blade and stock rail
TIP_W = 1.2             # blade width


def local_uv(face, frm, to):
    """Take uv from the element's own size.

    World-coordinate projection cannot be used here: the bed plate spans -13.95..29.95, which
    projects to negative uv and samples a neighbouring sprite in the atlas (a misplaced colour
    patch on screen).
    """
    x0, y0, z0 = frm
    x1, y1, z1 = to
    w, h, d = abs(x1 - x0), abs(y1 - y0), abs(z1 - z0)
    if face in ("north", "south"):
        return [0, 0, w, h]
    if face in ("east", "west"):
        return [0, 0, d, h]
    return [0, 0, w, d]


def bar(frm, to, tex, top_tex=None):
    """One square member, textured from its own face sizes; the top can take its own image (the
    rail head is bright silver)."""
    faces = {}
    for name in ("north", "south", "east", "west", "up", "down"):
        faces[name] = {"uv": local_uv(name, frm, to),
                       "texture": top_tex if (name in ("up", "down") and top_tex) else tex}
    return {"from": list(frm), "to": list(to), "faces": faces}


def wide_bar(frm, to, tex, chunk=15.0):
    """Long lateral members (sleepers, connecting rods) get split into segments.

    A single texture is only 16 px wide, so anything longer than 16 px has to repeat the same
    image; splitting into segments gives each one its own sample and the wood grain or steel still
    looks continuous.
    """
    x0, y0, z0 = frm
    x1, y1, z1 = to
    span = x1 - x0
    n = max(1, int((span + chunk - 1) // chunk))
    step = span / n
    return [bar((x0 + i * step, y0, z0), (x0 + (i + 1) * step, y1, z1), tex)
            for i in range(n)]


def base_track():
    """Bed plate plus the two stock rails. All three blocks share it so the seams line up.

    The bed is one flat plate (the sleepers are painted into the texture) with the lower half of
    the rails buried in it; with separate sleeper boxes the gap between two sleepers exposed the
    rail web and looked like floating sheet metal.
    """
    els = []
    seg = (BED_X1 - BED_X0) / 3.0
    for i in range(3):
        x = BED_X0 + i * seg
        els.append(bar((x, TIE_BOTTOM, 0.0), (x + seg, TIE_TOP, 16.0),
                       "#tie", top_tex="#bed"))
    for x0, x1 in (RAIL_L, RAIL_R):
        # I-section: wide foot, narrowed web, wider head again. Following Create's three-part
        # dimensions; one solid block of material does not look like a rail, it looks like a
        # concrete kerb lying on the track.
        els.append(bar((x0, RAIL_FOOT, 0.0), (x1, RAIL_FOOT + 0.05, 16.0), "#rail_top"))
        els.append(bar((x0 + 0.55, RAIL_FOOT + 0.05, 0.0),
                       (x1 - 0.55, RAIL_TOP - 0.05, 16.0), "#rail"))
        els.append(bar((x0 + 0.05, RAIL_TOP - 0.05, 0.0),
                       (x1 - 0.05, RAIL_TOP, 16.0), "#rail_top"))
    return els


def turnout_part(part, kind):
    """part: tip / heel / frog; kind: normal / moving / reverse.

    The two switch blades are rigidly tied together by the connecting rods, so throwing the
    points shifts the pair laterally by one throw (drawn as 2 px, close up you can see both steel
    bars move together): normal lies against the left stock rail, reverse against the right.
    """
    dx = {"normal": 0.0, "moving": 1.0, "reverse": 2.0}[kind]
    # The base track comes from Create's z_ortho / x_ortho (see gen_turnout); this only draws the
    # blades and the frog.
    els = []

    # Blades: tight against the inside of the stock rails, not floating in the middle of the track
    lx = RAIL_L[1] + TIP_GAP
    rx = RAIL_R[0] - TIP_GAP - TIP_W

    if part == "frog":
        # Frog: the two diagonals cross into an X inside the block, approximated with steps (a
        # 16 px block cannot hold a 30 px straight diagonal)
        # The steps have to be fine: each 1.33 px long and 2.4 px wide, overlapping the next by
        # 1 px, so together they read as one diagonal line rather than a wall of bricks (the first
        # version used 9 steps, far too coarse, and looked like a row of blocks)
        steps = 12
        seg = 16.0 / steps
        dx = (RAIL_R[0] - RAIL_L[1]) / steps
        for i in range(steps):
            z0 = i * seg
            z1 = min(16.0, z0 + seg + 1.2)
            xa = RAIL_L[1] + i * dx
            els.append(bar((xa, RAIL_FOOT + 0.5, z0),
                           (xa + 3.6, RAIL_TOP - 0.04, z1), "#rail"))
            xb = RAIL_L[1] + (steps - 1 - i) * dx
            els.append(bar((xb, RAIL_FOOT + 0.52, z0),
                           (xb + 3.6, RAIL_TOP - 0.02, z1), "#rail"))
        return els

    # The tip block draws only the first 8 px, the heel block the whole block
    tip_len = 8.0 if part == "tip" else 16.0
    els.append(bar((lx + dx, RAIL_FOOT + 0.5, 0.0),
                   (lx + TIP_W + dx, RAIL_TOP - 0.04, tip_len), "#rail", top_tex="#rail_top"))
    els.append(bar((rx + dx, RAIL_FOOT + 0.5, 0.0),
                   (rx + TIP_W + dx, RAIL_TOP - 0.04, tip_len), "#rail", top_tex="#rail_top"))

    if part == "tip":
        # Narrow the tip down again so it visibly comes to a point
        els.append(bar((lx + 0.35 + dx, RAIL_FOOT + 0.5, 0.0),
                       (lx + TIP_W - 0.35 + dx, RAIL_TOP - 0.04, 6.0), "#rail", top_tex="#rail_top"))
        els.append(bar((rx + 0.35 + dx, RAIL_FOOT + 0.5, 0.0),
                       (rx + TIP_W - 0.35 + dx, RAIL_TOP - 0.04, 6.0), "#rail", top_tex="#rail_top"))
    else:
        # Connecting rods: three spanning the gauge, sitting on the sleeper top at web height, and
        # moving together with the blades when thrown
        for z in (2.4, 7.6, 12.8):
            els.extend(wide_bar((lx - 1.0 + dx, 2.4, z),
                                (rx + TIP_W + 1.0 + dx, 3.4, z + 0.8), "#rust"))
        # Heel block spacers
        els.extend(wide_bar((lx - 0.4 + dx, RAIL_FOOT + 0.4, 14.2),
                            (rx + TIP_W + 0.4 + dx, RAIL_TOP - 0.04, 16.0), "#iron"))
    return els


PHASE_FILES = (("normal", "normal"), ("to_reverse", "moving"),
               ("reverse", "reverse"), ("to_normal", "moving"), ("fault", "moving"))
SHAPES = ("none", "zo", "xo", "pd", "nd", "an", "as", "ae", "aw",
          "tn", "ts", "te", "tw", "cr_o", "cr_d", "cr_pdx", "cr_pdz", "cr_ndx", "cr_ndz")


def gen_turnout():
    # The base track is Create's straight track model directly: standard 32x32 texture, real
    # sleepers and I-section rails, no more hand-drawn ones. The blades and frog go on top as a
    # second child (neoforge:composite), so a turnout looks exactly like ordinary track and only
    # the point ends belong to this mod.
    tex = dict(TEX)

    for part in ("tip", "heel", "frog"):
        for kind in ("normal", "moving", "reverse"):
            dump("models/block/switch_part_%s_%s.json" % (part, kind),
                 model(tex, turnout_part(part, kind)))

    # Each shape uses the matching Create straight model (along z or along x) instead of a y
    # rotation: x_ortho's rail foot is 0.0625 lower than z_ortho's, so rotating misaligns it, and
    # Create itself ships two separate models.
    for part in ("tip", "heel", "frog"):
        for kind in ("normal", "moving", "reverse"):
            for axis, base in (("zo", "z_ortho"), ("xo", "x_ortho")):
                dump("models/block/switch_track_%s_%s_%s.json" % (part, kind, axis), {
                    "loader": "neoforge:composite",
                    "render_type": "minecraft:cutout",
                    "children": {
                        "base": {"parent": "create:block/track/" + base},
                        "part": {"parent": "create_railway_engineering:block/switch_part_%s_%s" % (part, kind)},
                    },
                })

    # 380 variants x 3 blocks: every combination of shape x turn x waterlogged x phase.
    # Crucial: the boolean property field in Create's TrackBlock is named HAS_BE but serialises as
    # "turn", so the blockstate key must say turn; writing has_be fails the whole batch to parse
    # (purple-black missingno).
    for part in ("tip", "heel", "frog"):
        variants = {}
        for shape in SHAPES:
            axis = "xo" if shape == "xo" else "zo"
            for water in ("false", "true"):
                for turn in ("false", "true"):
                    for phase, kind in PHASE_FILES:
                        key = "shape=%s,waterlogged=%s,turn=%s,phase=%s" % (
                            shape, water, turn, phase)
                        variants[key] = {
                            "model": "create_railway_engineering:block/switch_track_%s_%s_%s" % (part, kind, axis)
                        }
        dump("blockstates/switch_track%s.json" % ("" if part == "heel" else "_" + part),
             {"variants": variants})


def retarder_pair(pressed):
    """One pair of outside-mounted retarders, sized from "China Railway Retarders and Speed Control
    Technology" (2012).

    Create's straight track gives the conversion: gauge 1.93 blocks ~ 1435 mm, so 1 px (1/16 block)
    ~ 46 mm. The book's key requirements (chapter 8):
      · clearance between cap edge and rail head side: 1..4 mm for outside mounting -> 0.03..0.09 px
        (visually touching)
      · mounting height = distance from the cap's highest point to the running surface centre,
        adjusted with shims
      · clearance between housing bottom and ballast > 15 mm
      · fixed by a through-bolt through the web hole, housing has wing-shaped stops against
        derailment
    Dimensions (left rail head x -9.55..-5.35, running surface y 5.54375, sleeper top 2.14375):
      cap dia 120 mm = 2.60 px, 58 mm above the running surface = 1.25 px
      cylinder dia 100 mm = 2.16 px
      cap inner edge -9.60 (0.05 px ~ 2.3 mm clear of the rail head)
    """
    dy = -1.0 if pressed else 0.0
    els = []
    for mirror in (False, True):
        def mx(a, b):
            return (16 - b, 16 - a) if mirror else (a, b)

        # Lower part buried in the ballast (shims included), with clearance to the ballast
        x0, x1 = mx(-12.50, -9.90)
        els.append(bar((x0, 1.20, 6.75), (x1, 2.20, 9.25), "#pot_rust"))
        # Housing: the casting whose opening grips the cylinder
        x0, x1 = mx(-12.60, -9.65)
        els.append(bar((x0, 2.20, 6.55), (x1, 4.60, 9.45), "#pot_iron"))
        # Top flange of the housing
        x0, x1 = mx(-12.35, -9.85)
        els.append(bar((x0, 4.60, 6.65), (x1, 4.90, 9.35), "#pot_rust"))
        # Pressure valve boss on the side (matching fig. 3-11, the sideways valve body)
        x0, x1 = mx(-12.95, -12.45)
        els.append(bar((x0, 3.30, 7.50), (x1, 3.90, 8.50), "#pot_rust"))
        # Mounting arm: reaches the web and is bolted through it (the web sits below the head, so
        # nothing touches the head)
        x0, x1 = mx(-9.85, -8.40)
        els.append(bar((x0, 3.30, 7.40), (x1, 3.70, 8.60), "#pot_rust"))
        x0, x1 = mx(-8.95, -8.45)
        els.append(bar((x0, 3.70, 7.55), (x1, 3.95, 8.45), "#pot_iron"))
        # Sliding cylinder: the thin cylinder emerging from the housing, retracting when pressed
        x0, x1 = mx(-11.98, -9.82)
        els.append(bar((x0, 4.90, 6.95), (x1, 6.29 + dy, 9.05), "#pot_iron"))
        # Mushroom cap: two layers narrowing to the edge that meets the rail head side.
        # The cap is a polished turned part, so the face the wheel tread meets must be bright
        # silver rather than the housing's cast iron; the top gets its own "mirror" texture and the
        # side the turning marks, both layers retextured on top so it glints when pressed down.
        x0, x1 = mx(-12.20, -9.60)
        els.append(bar((x0, 6.29 + dy, 6.75), (x1, 6.53 + dy, 9.25), "#cap", "#cap_top"))
        x0, x1 = mx(-12.10, -9.70)
        els.append(bar((x0, 6.53 + dy, 6.85), (x1, 6.79 + dy, 9.15), "#cap", "#cap_top"))
    return els


# The model and y rotation Create 6 uses for each TrackShape, copied from
# assets/create/blockstates/track.json. When a curve is laid, TrackPaver applies these shape values
# directly to the block, so they have to match one for one; a mismatch means a purple-black block
# or track that looks connected but is actually broken in the model.
SHAPE_MODELS = {
    "pd": ("create:block/track/diag", None),
    "nd": ("create:block/track/diag_2", None),
    "as": ("create:block/track/ascending", None),
    "aw": ("create:block/track/ascending", 90),
    "an": ("create:block/track/ascending", 180),
    "ae": ("create:block/track/ascending", 270),
    "ts": ("create:block/track/teleport", None),
    "tw": ("create:block/track/teleport", 90),
    "tn": ("create:block/track/teleport", 180),
    "te": ("create:block/track/teleport", 270),
    "cr_o": ("create:block/track/cross_ortho", None),
    "cr_d": ("create:block/track/cross_diag", None),
    "cr_pdx": ("create:block/track/cross_d1_xo", None),
    "cr_pdz": ("create:block/track/cross_d1_zo", None),
    "cr_ndx": ("create:block/track/cross_d2_xo", None),
    "cr_ndz": ("create:block/track/cross_d2_zo", None),
}


def gen_retarder_track():
    """Straight track with one pair of retarders: the base is Create's model with only the pair
    added."""
    tex = {
        "particle": "create_railway_engineering:block/retarder_iron",
        "pot_iron": "create_railway_engineering:block/retarder_iron",
        "pot_rust": "create_railway_engineering:block/retarder_rust",
        # Cap: turning marks on the side, mirror polish on top (the face the wheel tread meets)
        "cap": "create_railway_engineering:block/retarder_cap",
        "cap_top": "create_railway_engineering:block/retarder_cap_top",
    }
    for pressed, name in ((False, "retarder_pot_pair"), (True, "retarder_pot_pair_pressed")):
        dump("models/block/%s.json" % name, model(tex, retarder_pair(pressed)))

    # The shape property comes from Create's TrackShape and has 19 values; the blockstate must list
    # all of them or resource loading spews a pile of missing models.
    # Only zo / xo (the straight runs) carry a pair of retarders; curves, slopes, crossings and
    # teleport sections get a model but no retarders -- real marshalling yards only brake on
    # straight track too.
    variants = {}
    for shape in SHAPES:
        for water in ("false", "true"):
            for turn in ("false", "true"):
                for pressed in ("false", "true"):
                    if shape in ("zo", "xo"):
                        suffix = "_pressed" if pressed == "true" else ""
                        entry = {"model": "create_railway_engineering:block/retarder_track_%s%s" % (shape, suffix)}
                    elif shape == "none":
                        entry = {"model": "minecraft:block/air"}
                    else:
                        base_model, y = SHAPE_MODELS[shape]
                        entry = {"model": base_model}
                        if y is not None:
                            entry["y"] = y
                    # mounted only affects "can the retarder be removed with a wrench" and has
                    # nothing to do with the model, so both values share one model
                    for mounted in ("false", "true"):
                        variants["shape=%s,waterlogged=%s,turn=%s,pressed=%s,mounted=%s" % (
                            shape, water, turn, pressed, mounted)] = entry
    dump("blockstates/retarder_track.json", {"variants": variants})

    # Composite shell: base z_ortho / x_ortho plus one pair of retarders
    for axis in ("zo", "xo"):
        for pressed in (False, True):
            suffix = "_pressed" if pressed else ""
            dump("models/block/retarder_track_%s%s.json" % (axis, suffix), {
                "loader": "neoforge:composite",
                "render_type": "minecraft:cutout",
                "children": {
                    "base": {"parent": "create:block/track/%s_ortho" % ("x" if axis == "xo" else "z")},
                    "pot": {"parent": "create_railway_engineering:block/retarder_pot_pair%s" % suffix},
                },
            })


# ------------------------------------------------------------------ output
def dump(rel, obj):
    p = os.path.join(ASSETS, rel)
    os.makedirs(os.path.dirname(p), exist_ok=True)
    with open(p, "w", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False, indent=2)


def facing_variants(mapping):
    out = {}
    for prop, m in mapping:
        for facing, y in FACING:
            key = "facing=%s,%s" % (facing, prop) if prop else "facing=" + facing
            entry = {"model": m}
            if y:
                entry["y"] = y
            out[key] = entry
    return {"variants": out}


PHASES = ("normal", "to_reverse", "reverse", "to_normal", "fault")


def gen():
    # Machine: normal = green aspect, reverse = red, moving = yellow, fault = dark
    dump("models/block/switch_machine.json", machine(False))
    dump("models/block/switch_machine_normal.json", machine(False, "green"))
    dump("models/block/switch_machine_reverse.json", machine(True, "red"))
    dump("models/block/switch_machine_moving.json", machine(False, "yellow"))
    dump("models/block/switch_machine_fault.json", machine(False, None))
    dump("blockstates/switch_machine.json", facing_variants([
        ("phase=normal", "create_railway_engineering:block/switch_machine_normal"),
        ("phase=to_reverse", "create_railway_engineering:block/switch_machine_moving"),
        ("phase=reverse", "create_railway_engineering:block/switch_machine_reverse"),
        ("phase=to_normal", "create_railway_engineering:block/switch_machine_moving"),
        ("phase=fault", "create_railway_engineering:block/switch_machine_fault"),
    ]))

    # Throw rod: lateral 0 / 1.5 / 0.75 px
    dump("models/block/switch_rod_normal.json", rod(0.0))
    dump("models/block/switch_rod_reverse.json", rod(1.5))
    dump("models/block/switch_rod_moving.json", rod(0.75))
    dump("blockstates/switch_rod.json", facing_variants([
        ("phase=normal", "create_railway_engineering:block/switch_rod_normal"),
        ("phase=to_reverse", "create_railway_engineering:block/switch_rod_moving"),
        ("phase=reverse", "create_railway_engineering:block/switch_rod_reverse"),
        ("phase=to_normal", "create_railway_engineering:block/switch_rod_moving"),
        ("phase=fault", "create_railway_engineering:block/switch_rod_normal"),
    ]))

    # Detector: green = normal indication, red = reverse, yellow = moving, dark = no indication
    # (trailing through the points)
    dump("models/block/switch_detector_normal.json", detector("green"))
    dump("models/block/switch_detector_reverse.json", detector("red"))
    dump("models/block/switch_detector_moving.json", detector("yellow"))
    dump("models/block/switch_detector_fault.json", detector("dark"))
    dump("blockstates/switch_detector.json", facing_variants([
        ("phase=normal", "create_railway_engineering:block/switch_detector_normal"),
        ("phase=to_reverse", "create_railway_engineering:block/switch_detector_moving"),
        ("phase=reverse", "create_railway_engineering:block/switch_detector_reverse"),
        ("phase=to_normal", "create_railway_engineering:block/switch_detector_moving"),
        ("phase=fault", "create_railway_engineering:block/switch_detector_fault"),
    ]))

    # Turnout: three blocks per set (tip / heel / frog), three blade positions each
    gen_turnout()
    gen_retarder_track()


if __name__ == "__main__":
    gen()
    print("switch assets ->", ASSETS)
