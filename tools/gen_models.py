"""Generate the block models for the track and the retarders.

The track reuses Create's assets/create/textures/block/standard_track.png (32x32); the
retarders use this mod's own 32x32 textures.

**uv is always 0..16 across the whole texture**: NeoForge 21.1's BlockModel.Deserializer only
accepts parent / ambientocclusion / display / textures / elements / gui_light / overrides and
has no texture_size (verified against the bytecode). Writing texture_size does nothing, and
the moment uv is written in "pixel coordinates" above 16 it bleeds into other sprites in the
atlas. So every uv below is "texture pixel / texture width * 16", i.e. pixel / 2 on a 32 px
texture.

The geometry is rebuilt per block: three sleepers, two rails and two retarders. The straight
runs (zo/xo) and the 45 degree diagonals (diag/diag_2) are this mod's own JSON and no longer
reference Create's OBJ track models, so a resource pack cannot replace them and they never
double-draw against a neighbouring block.

Usage: python tools/gen_models.py
"""
import json
import math
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BLOCK = os.path.join(ROOT, "src", "main", "resources", "assets", "create_railway_engineering", "models", "block")

# Regions of standard_track.png, already converted to uv (raw pixel / 2): sleeper / rail top / rail side
UV_TIE_TOP = [0.0, 8.5, 4.0, 9.5]      # pixels [0,17,8,19]
UV_TIE_SIDE = [0.0, 6.0, 4.0, 7.0]     # pixels [0,12,8,14]
UV_RAIL_TOP = [0.0, 12.0, 12.0, 12.5]  # pixels [0,24,24,25]
UV_RAIL_SIDE = [0.0, 12.5, 12.0, 13.0] # pixels [0,25,24,26]

# The cap textures carry a darkened rim one pixel wide on every edge (drawn on purpose by the
# texture generator), so sampling always starts at (2,2) to stay clear of it -- otherwise small
# faces end up with a dark edge on one side only. The window span is the face size times a
# factor: K_CAP = turning marks (period 8 texels) give two bands across a 3..4 px face;
# K_TOP = brushed lines (period 6 texels) give three bands across a 2..3 px face.
K_CAP = 2.0
K_TOP = 2.8


def _win(size, k, u0=2.0, v0=2.0):
    """A uv window starting at (u0,v0) with span size*k, always inside the texture."""
    span = size * k
    if u0 + span > 15.5:
        span = 15.5 - u0
    return [u0, v0, round(u0 + span, 4), round(v0 + span, 4)]

TEX_TRACK = {
    "particle": "create:block/standard_track",
    "track": "create:block/standard_track",
}

POT_TEX = {
    "particle": "create_railway_engineering:block/retarder_iron",
    "iron": "create_railway_engineering:block/retarder_iron",
    "rust": "create_railway_engineering:block/retarder_rust",
    "cap": "create_railway_engineering:block/retarder_cap",
    "cap_top": "create_railway_engineering:block/retarder_cap_top",
}

# The retarder textures are actually 32x32 (uv conversion in the header: pixel / 2)
POT_TEX_SIZE = 32


def box(x0, y0, z0, x1, y1, z1, tex, uv_side=None, uv_top=None, uv_bottom=None):
    """A cube element for the track; uv comes from standard_track's regions."""
    uv_side = uv_side or [0, 0, 16, 16]
    uv_top = uv_top or uv_side
    uv_bottom = uv_bottom or uv_top
    faces = {}
    for d in ("north", "south", "east", "west"):
        faces[d] = {"uv": list(uv_side), "texture": tex}
    faces["up"] = {"uv": list(uv_top), "texture": tex}
    faces["down"] = {"uv": list(uv_bottom), "texture": tex}
    return {"from": [x0, y0, z0], "to": [x1, y1, z1], "faces": faces}


def tbox(x0, y0, z0, x1, y1, z1, tex, uv_side=None, uv_top=None):
    """A cube element for the retarders.

    uv defaults to half the actual face size (on a 32 px texture that is exactly 1 texel per
    model pixel); the cap textures carry a rim, so pass uv_side / uv_top to move the window
    inside the texture.
    """
    dx, dy, dz = x1 - x0, y1 - y0, z1 - z0

    def auto(w, h):
        return [0.0, 0.0, round(w / 2.0, 4), round(h / 2.0, 4)]

    faces = {
        "north": {"uv": list(uv_side or auto(dx, dy)), "texture": tex},
        "south": {"uv": list(uv_side or auto(dx, dy)), "texture": tex},
        "east": {"uv": list(uv_side or auto(dz, dy)), "texture": tex},
        "west": {"uv": list(uv_side or auto(dz, dy)), "texture": tex},
        "up": {"uv": list(uv_top or auto(dx, dz)), "texture": tex},
        "down": {"uv": list(uv_top or auto(dx, dz)), "texture": tex},
    }
    return {"from": [x0, y0, z0], "to": [x1, y1, z1], "faces": faces}


def track_base(along="z", ties=None, rail_span=None):
    """One block of straight track: sleepers plus two rails. along picks the axis."""
    els = []
    tie_z = ties or ((1.2, 3.6), (6.8, 9.2), (12.4, 14.8))
    for z0, z1 in tie_z:
        els.append(box(0.6, 0.0, z0, 15.4, 1.2, z1, "#track", UV_TIE_SIDE, UV_TIE_TOP, UV_TIE_TOP))
    z0, z1 = rail_span or (0.0, 16.0)
    for x0, x1 in ((4.0, 5.4), (10.6, 12.0)):
        els.append(box(x0, 1.2, z0, x1, 3.0, z1, "#track", UV_RAIL_SIDE, UV_RAIL_TOP, UV_RAIL_SIDE))
    if along == "x":
        for e in els:
            a, b = e["from"], e["to"]
            e["from"] = [a[2], a[1], a[0]]
            e["to"] = [b[2], b[1], b[0]]
            e["faces"]["east"], e["faces"]["west"] = e["faces"]["north"], e["faces"]["south"]
    return {
        "credit": "Generated by tools/gen_models.py",
        "textures": dict(TEX_TRACK),
        "elements": els,
    }


def pot(cx, cz, top=9.6, scale=1.0, w=2.0):
    """One retarder: base, column, cap rim, cap face and ears.

    top sets the cap height; w is half the base width. The track version has to use 1.45:
    the sleeper gap is only 3.2 wide, a wider base would sit on the sleepers, and two cap
    faces at the same height over the same area z-fight into diagonal stripes in game.
    """
    s = scale
    w = w * s
    cap_w = 2 * w * 0.86
    top_w = 2 * w * 0.78
    return [
        tbox(cx - w, 0.0, cz - w, cx + w, 1.2 * s, cz + w, "#rust"),                                      # base
        tbox(cx - w * 0.66, 1.2 * s, cz - w * 0.66, cx + w * 0.66, top - 0.9, cz + w * 0.66, "#iron"),    # column
        tbox(cx - w * 0.86, top - 0.9, cz - w * 0.86, cx + w * 0.86, top - 0.35, cz + w * 0.86, "#cap",   # rim
             [2.0, 6.0, 2.0 + cap_w * K_CAP, 6.55], _win(cap_w, K_CAP)),
        tbox(cx - w * 0.78, top - 0.35, cz - w * 0.78, cx + w * 0.78, top, cz + w * 0.78, "#cap_top",     # face
             [2.0, 4.0, 2.0 + top_w * K_TOP, 4.35], _win(top_w, K_TOP)),
        tbox(cx + w * 0.64, 2.2, cz - 0.55, cx + w * 1.0, 3.2, cz + 0.55, "#rust"),                       # ear
    ]


def pot_pair(along="z", pressed=False):
    """Track version: two retarders per block along the line."""
    top = 3.8 if pressed else 4.8
    els = []
    # The sleepers are at 1.2..3.6 / 6.8..9.2 / 12.4..14.8, so the gap centres are 5.2 and 10.8
    for p in (5.2, 10.8):
        els += pot(8.0, p, top=top, w=1.45) if along == "z" else pot(p, 8.0, top=top, w=1.45)
    return els


def single_pot(pressed=False):
    """Single retarder block: one enlarged retarder, centred."""
    top = 9.4 if pressed else 10.4
    return pot(8.0, 8.0, top=top, scale=1.25)


def rotate_y(els, angle):
    """Rotate a whole element group by angle degrees about the block's vertical axis (used by
    the 45 degree diagonals)."""
    for e in els:
        e["rotation"] = {"origin": [8, 8, 8], "axis": "y", "angle": angle, "rescale": False}
    return els


def diag_model(pressed=False):
    """45 degree diagonal: the straight run turns 45 degrees with its retarders and covers the
    whole diagonal (16*sqrt(2) ~ 22.6)."""
    ties = [(-1.0 + i * 4.6, 1.4 + i * 4.6) for i in range(5)]
    els = track_base("z", ties=ties, rail_span=(-3.3, 19.3))["elements"]
    return els + pot_pair("z", pressed)


def write(name, data):
    path = os.path.join(BLOCK, name)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
        f.write("\n")
    print("written", name)


def main():
    for along in ("z", "x"):
        write(f"retarder_track_base_{'zo' if along == 'z' else 'xo'}.json", track_base(along))

    for along, suffix in (("z", "zo"), ("x", "xo")):
        for pressed in (False, True):
            write(f"retarder_track_{suffix}{'_pressed' if pressed else ''}.json", {
                "loader": "neoforge:composite",
                "render_type": "minecraft:cutout",
                "children": {
                    "base": {"parent": f"create_railway_engineering:block/retarder_track_base_{suffix}"},
                    "pot": {"parent": "create_railway_engineering:block/retarder_pot_pair"
                                     + ("_pressed" if pressed else "")},
                },
            })

    # 45 degree diagonals: self-contained geometry plus retarders.
    # Create's diag.obj runs along x=-z (pd) and diag_2.obj along x=+z (nd); a JOML rotation
    # about +Y takes +Z to (sin, cos), so pd needs -45 and nd +45.
    for angle, suffix in ((-45, "diag"), (45, "diag_2")):
        for pressed in (False, True):
            write(f"retarder_track_{suffix}{'_pressed' if pressed else ''}.json", {
                "credit": "Generated by tools/gen_models.py",
                "render_type": "minecraft:cutout",
                "textures": {**TEX_TRACK, **POT_TEX},   # track and retarder share one model, so both texture sets must be declared
                "elements": rotate_y(diag_model(pressed), angle),
            })

    for pressed in (False, True):
        suffix = "_pressed" if pressed else ""
        write(f"retarder_pot_pair{suffix}.json", {
            "textures": dict(POT_TEX),
            "elements": pot_pair("z", pressed),
        })
        write(f"retarder_pot{suffix}.json", {
            "textures": dict(POT_TEX),
            "elements": single_pot(pressed),
        })


if __name__ == "__main__":
    main()
