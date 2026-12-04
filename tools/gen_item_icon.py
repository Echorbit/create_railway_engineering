"""Generate the inventory icon for the retarder track (a 16x16 texture).

Why not use the block model as the icon: Create's track items are `item/generated` plus a
hand-drawn 16x16 texture (`assets/create/textures/item/track.png`), not a 3D model. A 3D
model in the GUI squeezes a 2.75 block long run of track into one slot, complete with
perspective and diagonal lines, and ends up tiny and muddy.

So this builds a dedicated one-block "icon only" geometry: just enough to read at 16x16 --
three sleepers, two rails and two retarders, rendered at vanilla's isometric GUI angle and
downsampled to 16x16.

Usage:
    python tools/gen_item_icon.py [--size 16]
"""
from __future__ import annotations

import argparse
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import gen_icon as gi  # noqa: E402
import local_env  # noqa: E402
from PIL import Image  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "src", "main", "resources", "assets", "create_railway_engineering")
PROBE = os.path.join(ROOT, "build", "icon_src")

TEX = {
    "track": "create:block/standard_track",
    "iron": "create_railway_engineering:block/retarder_iron",
    "rust": "create_railway_engineering:block/retarder_rust",
    "cap": "create_railway_engineering:block/retarder_cap",
    "cap_top": "create_railway_engineering:block/retarder_cap_top",
}

# Regions of standard_track.png (uv = pixel / 2)
UV_TIE_TOP = [0.0, 8.5, 4.0, 9.5]
UV_TIE_SIDE = [0.0, 6.0, 4.0, 7.0]
UV_RAIL_TOP = [0.0, 12.0, 12.0, 12.5]
UV_RAIL_SIDE = [0.0, 12.5, 12.0, 13.0]


def box(x0, y0, z0, x1, y1, z1, tex, side=None, top=None):
    def auto(w, h):
        return [0.0, 0.0, round(w / 2.0, 4), round(h / 2.0, 4)]
    dx, dy, dz = x1 - x0, y1 - y0, z1 - z0
    side = side or auto(dx, dy)
    top = top or auto(dx, dz)
    faces = {d: {"uv": list(side), "texture": tex} for d in ("north", "south", "east", "west")}
    faces["up"] = {"uv": list(top), "texture": tex}
    faces["down"] = {"uv": list(top), "texture": tex}
    return {"from": [x0, y0, z0], "to": [x1, y1, z1], "faces": faces}


def pot(cx, cz):
    """The retarder used in the icon: shorter and fatter, so it still reads as a machine
    at 16 pixels."""
    w = 1.55
    base = 3.0
    col = base + 1.2
    top = base + 5.2
    return [
        box(cx - w * 1.15, base - 0.6, cz - w * 1.15, cx + w * 1.15, base, cz + w * 1.15, "rust", None, None),
        box(cx - w * 0.52, base, cz - w * 0.52, cx + w * 0.52, top - 0.9, cz + w * 0.52,
            "iron", [1.5, 1.5, 5.5, 11.5], None),
        box(cx - w * 0.74, top - 0.9, cz - w * 0.74, cx + w * 0.74, top - 0.35, cz + w * 0.74,
            "cap", [2.0, 6.0, 5.0, 6.55], [2.0, 6.0, 5.0, 7.0]),
        box(cx - w * 0.62, top - 0.35, cz - w * 0.62, cx + w * 0.62, top, cz + w * 0.62,
            "cap_top", [2.0, 4.0, 4.8, 4.35], [2.0, 4.0, 4.8, 4.35]),
    ]


def icon_model() -> dict:
    """One block of track running along x: three sleepers, two rails (z 2..6 / 10..14) and
    two retarders."""
    els = []
    for z0, z1 in ((1.0, 4.0), (6.5, 9.5), (12.0, 15.0)):
        els.append(box(0.0, 0.0, z0, 16.0, 1.2, z1, "track", UV_TIE_SIDE, UV_TIE_TOP))
    for x0, x1 in ((3.6, 4.9), (11.1, 12.4)):
        els.append(box(x0, 1.2, 0.0, x1, 3.0, 16.0, "track", UV_RAIL_SIDE, UV_RAIL_TOP))
    # In the icon the track runs along z, the rail centres sit at x=4.25 / 11.75, and the
    # retarders clamp onto those two rails.
    for cx in (4.25, 11.75):
        els += pot(cx, 8.0)
    return {"textures": TEX, "elements": els}


def resolve() -> dict:
    out = {}
    track = os.path.join(PROBE, "standard_track.png")
    os.makedirs(PROBE, exist_ok=True)
    if not os.path.isfile(track):
        import zipfile
        jar = os.environ.get("CREATE_JAR") or local_env.create_jar()
        if not jar:
            raise SystemExit(local_env.describe_missing("create_jar"))
        with zipfile.ZipFile(jar) as z:
            open(track, "wb").write(z.read("assets/create/textures/block/standard_track.png"))
    for key, val in TEX.items():
        if key == "track":
            out[key] = track
        else:
            out[key] = os.path.join(ASSETS, "textures", "block", val.split("/")[-1] + ".png")
    return out


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--size", type=int, default=16,
                    help="edge length of the final texture; Create's track icon is 16 too")
    args = ap.parse_args()

    gi.use_vanilla_shading(True)
    model = icon_model()
    faces = gi.build_faces(model, resolve(), 16.0)
    # Render at 8x and downsample: cleaner edges than rendering straight at 16 px
    big = gi.render(faces, size=args.size * 8, pad=1.0)
    small = big.resize((args.size, args.size), Image.LANCZOS)

    out = os.path.join(ASSETS, "textures", "item", "retarder_track.png")
    os.makedirs(os.path.dirname(out), exist_ok=True)
    small.save(out)
    big.resize((args.size * 12, args.size * 12), Image.NEAREST).save(
        os.path.join(ROOT, "build", "probe", "item_icon_preview.png"))
    print("wrote", os.path.relpath(out, ROOT), small.size)


if __name__ == "__main__":
    main()
