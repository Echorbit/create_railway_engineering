"""Generate the retarder track models (base track plus the static retarder parts) and the
stand-alone cap model.

Three traps already paid for; read these before changing anything:

1. **Do not build the base track yourself.** The base elements are copied element by
   element from Create's `block/track/z_ortho` / `x_ortho`: same from/to, same uv, same
   face rotation, so the appearance is bound to match. Create's model is only one block
   tall and 2.75 blocks long; the continuous sleepers come from neighbouring blocks
   overlapping -- the overlap uses the same texture and the same uv, i.e. the same colour at
   the same depth, which is why no seam shows.

2. **The retarders must sit on the rails.** Create's rails are two strips painted on the
   ballast texture at z = 2..6 and 10..14 (centres at 4 and 12), with the ballast top at
   y = 2.14. They used to be placed at 5.2 / 10.8 (the sleeper gap from the days of the
   self-built base), which left both pots straddling the inner edge of the rails and
   looking like they floated in the middle of the trackbed. They now follow the rail
   centre lines, one per side.

3. **The cap does not belong in the block model.** The cap has to follow the wheel smoothly
   up and down, and swapping models through blockstate can only snap it one step at a time.
   So the block model keeps only the clamp / column / ears, and the cap ships as its own
   `retarder_pot_cap.json`, drawn by the client renderer at an interpolated height.

Usage:
    python tools/gen_track_models.py [--create <create.jar or unpacked directory>]
"""
from __future__ import annotations

import argparse
import json
import os
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "src", "main", "resources", "assets", "create_railway_engineering")
OUT_DIR = os.path.join(ASSETS, "models", "block")

DEFAULT_CREATE = r"~\.minecraft\versions\1.21.1-NeoForge_21.1.266 mod test\mods\[机械动力] create-1.21.1-6.0.10.jar"

# Y-axis rotation about the block centre (both of Create's straight models are built around
# it; units are 1/16 block)
ORIGIN = [8, 0, 8]

# ---- Mounting parameters for the retarders on the track (units: 1/16 block) -------------
POT_X = 11.5                # Along the line: must land in the gap between two sleepers.
                            # Create's sleepers sit at x=7.45 and 23.45 (one per block),
                            # each 5.9..9.0 wide, so the gap is 9.0..16 and 11.5 centres it.
POT_RAILS = (4.0, 12.0)     # The two rail centre lines: Create's rail strips are z 2..6 and 10..14
BED_TOP = 2.14              # Ballast top (the height of Create's up face)
POT_W = 1.45                # Reference world radius of the column (cap and ears scale from it)
CLAMP_W = 2.30              # Half width of the rail clamp: 4.6 across, gripping the 4-wide strip
COLUMN_W = POT_W * 0.62     # Half width of the column
CAP_W = POT_W * 0.80        # Half width of the cap rim
TOP_W = POT_W * 0.70        # Half width of the cap face
COLUMN_TOP = 6.0            # Top of the column = start of the cap travel
CAP_RING = 0.55             # Rim thickness
CAP_H = 0.75                # Face thickness: cap is 1.3 tall total, top at 7.3 (0.11 above the sleepers)
EAR_TOP = BED_TOP + 1.9     # Upper edge of the ears (rail clamps)

POT_TEX = {
    "particle": "create_railway_engineering:block/retarder_iron",
    "iron": "create_railway_engineering:block/retarder_iron",
    "rust": "create_railway_engineering:block/retarder_rust",
    "cap": "create_railway_engineering:block/retarder_cap",
    "cap_top": "create_railway_engineering:block/retarder_cap_top",
}

K_CAP = 2.0
K_TOP = 2.8


def _win(size, k, u0=2.0, v0=2.0):
    """A uv window starting at (u0,v0) with span size*k, guaranteed to stay inside the
    texture."""
    span = min(size * k, 15.5 - u0)
    return [u0, v0, round(u0 + span, 4), round(v0 + span, 4)]


def tbox(x0, y0, z0, x1, y1, z1, tex, uv_side=None, uv_top=None):
    """A cube element for the retarder. uv defaults to half the face size (on a 32 px
    texture that maps 1 texel to 1 model pixel)."""
    dx, dy, dz = x1 - x0, y1 - y0, z1 - z0

    def auto(w, h):
        return [0.0, 0.0, round(w / 2.0, 4), round(h / 2.0, 4)]

    return {
        "from": [round(x0, 4), round(y0, 4), round(z0, 4)],
        "to": [round(x1, 4), round(y1, 4), round(z1, 4)],
        "faces": {
            "north": {"uv": list(uv_side or auto(dx, dy)), "texture": tex},
            "south": {"uv": list(uv_side or auto(dx, dy)), "texture": tex},
            "east": {"uv": list(uv_side or auto(dz, dy)), "texture": tex},
            "west": {"uv": list(uv_side or auto(dz, dy)), "texture": tex},
            "up": {"uv": list(uv_top or auto(dx, dz)), "texture": tex},
            "down": {"uv": list(uv_top or auto(dx, dz)), "texture": tex},
        },
    }


def pot_body(cx, cz):
    """The static part of one retarder: rail clamp, column and ears. The cap is a separate
    model."""
    w = POT_W
    cw = COLUMN_W
    clamp = CLAMP_W
    return [
        # Rail clamp: grips the rail foot on both sides and is wider than the rail strip --
        # the retarder clamps onto the rail, it does not stand on the running surface
        tbox(cx - clamp, BED_TOP - 0.2, cz - clamp, cx + clamp, BED_TOP + 0.55, cz + clamp,
             "rust", [1.0, 12.0, 7.0, 14.0]),
        # Clamp shoulder: narrows down to the root of the column
        tbox(cx - w * 1.05, BED_TOP + 0.55, cz - w * 1.05, cx + w * 1.05, BED_TOP + 1.0,
             cz + w * 1.05, "rust"),
        # Column (the sliding cylinder housing). The uv is deliberately enlarged: sampled
        # 1:1 a 1.8x5 face only spans 2x5 texels, which lands exactly on the seam in the
        # top-left corner of the texture and reads as a solid black post from a distance.
        tbox(cx - cw, BED_TOP + 1.0, cz - cw, cx + cw, COLUMN_TOP, cz + cw, "iron",
             [1.5, 1.5, 5.5, 11.5]),
        # Ears: small brackets reaching outwards, one per side, mirrored
        tbox(cx, BED_TOP + 1.1, cz - w * 0.55, cx + w * 0.62, EAR_TOP, cz + w * 0.55, "rust"),
    ]


def pot_cap(cx, cz):
    """The cap of one retarder: rim plus face. The renderer translates the whole thing for
    the press animation."""
    return [
        tbox(cx - CAP_W, COLUMN_TOP, cz - CAP_W, cx + CAP_W, COLUMN_TOP + CAP_RING, cz + CAP_W,
             "cap", [2.0, 6.0, 2.0 + CAP_W * 2 * K_CAP, 6.55], _win(CAP_W * 2, K_CAP)),
        tbox(cx - TOP_W, COLUMN_TOP + CAP_RING, cz - TOP_W, cx + TOP_W,
             COLUMN_TOP + CAP_RING + CAP_H, cz + TOP_W,
             "cap_top", [2.0, 4.0, 2.0 + TOP_W * 2 * K_TOP, 4.35], _win(TOP_W * 2, K_TOP)),
    ]


def load_create_model(name: str, source: str) -> dict:
    """Read one of Create's track models out of the jar or an unpacked directory."""
    rel = f"assets/create/models/block/track/{name}.json"
    if os.path.isdir(source):
        with open(os.path.join(source, rel), encoding="utf-8") as fp:
            return json.load(fp)
    with zipfile.ZipFile(source) as jar:
        with jar.open(rel) as fp:
            return json.loads(fp.read().decode("utf-8"))


def rotate(element: dict, angle: float) -> dict:
    """Add (or overwrite) a Y-axis rotation about ORIGIN on this element."""
    element = json.loads(json.dumps(element))
    if angle != 0:
        element["rotation"] = {"angle": angle, "axis": "y", "origin": list(ORIGIN)}
    return element


def compose(base: dict, angle: float) -> dict:
    """Base track plus one pair of static retarder bodies. The caps go to the renderer and
    stay out of the model."""
    textures = dict(base.get("textures", {}))
    textures.update({k: v for k, v in POT_TEX.items() if k != "particle"})
    textures.setdefault("particle", "create:block/standard_track")

    elements = [rotate(e, angle) for e in base["elements"]]
    for cz in POT_RAILS:
        elements += [rotate(e, angle) for e in pot_body(POT_X, cz)]

    return {
        "credit": "Generated by tools/gen_track_models.py — base geometry copied verbatim from "
                  "Create's block/track models",
        "ambientocclusion": False,
        "render_type": "minecraft:cutout_mipped",
        "textures": textures,
        "elements": elements,
    }


def cap_model() -> dict:
    """The cap model: both caps live in block coordinates, the renderer only translates or
    rotates the whole thing."""
    elements = []
    for cz in POT_RAILS:
        elements += pot_cap(POT_X, cz)
    return {
        "credit": "Generated by tools/gen_track_models.py — retarder cap (animated part)",
        "ambientocclusion": False,
        "render_type": "minecraft:cutout",
        "textures": dict(POT_TEX),
        "elements": elements,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--create", default=os.environ.get("CREATE_JAR", DEFAULT_CREATE),
                        help="Create's jar, or the unpacked assets root")
    args = parser.parse_args()

    z_ortho = load_create_model("z_ortho", args.create)
    x_ortho = load_create_model("x_ortho", args.create)

    # shape -> (base, rotation angle)
    # Create's diag.obj runs along x=-z and diag_2.obj along x=+z; a positive JOML rotation
    # about +Y takes +X to (cos, -sin), so pd needs -45 and nd +45.
    shapes = {
        "zo": (z_ortho, 0),
        "xo": (x_ortho, 90),
        "diag": (z_ortho, -45),
        "diag_2": (z_ortho, 45),
    }

    for name, (base, angle) in shapes.items():
        model = compose(base, angle)
        # Pressed and unpressed share one model: the cap height is interpolated by the
        # renderer, the block state is only a synchronisation signal
        for suffix in ("", "_pressed"):
            path = os.path.join(OUT_DIR, f"retarder_track_{name}{suffix}.json")
            with open(path, "w", encoding="utf-8") as fp:
                json.dump(model, fp, ensure_ascii=False, indent=2)
                fp.write("\n")
            print(f"wrote {os.path.relpath(path, ROOT)}  elements {len(model['elements'])}, rotation {angle} deg")

    path = os.path.join(OUT_DIR, "retarder_pot_cap.json")
    with open(path, "w", encoding="utf-8") as fp:
        json.dump(cap_model(), fp, ensure_ascii=False, indent=2)
        fp.write("\n")
    print(f"wrote {os.path.relpath(path, ROOT)}  (cap, renderer only)")


if __name__ == "__main__":
    main()
