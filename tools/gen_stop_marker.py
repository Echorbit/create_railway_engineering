#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""Generate the stop marker: board, post, lamp; the models, the blockstate, the item and the texture.

The marker is the one thing on a platform that says where the head of a train stops. It is built the
same way as every other machine here -- Create's straight track model copied element by element, the
machine appended to the end of `elements` -- for the same reason: the track under it has to stay
exactly as Create draws it, because the block replaces the track block outright.

Geometry, on the `zo` model (x across the track, z along it, 1 unit = 1/16 block):

    post    x 27.65..28.35   z  7.60..8.40   y  ballast_bottom..11.20
    board   x 25.40..30.60   z  7.86..8.14   y  7.60..14.60
    lamp    x 26.60..29.40   z  7.80..8.20   y  9.60..11.40

The post stands off the running line, clear of the car body: the track centre is x=8 and a car is
about eight units either side of it, so 27.65 is a block and a quarter out and nothing is fouled. The
board is thin in the along-track direction because its face has to be read by a driver coming down the
line, and the lamp runs right through it so the same lit model reads from both directions -- a train
can arrive from either end of a platform.

Usage:
    python tools/gen_stop_marker.py
"""
from __future__ import annotations

import copy
import json
import os
import sys
import zipfile

from PIL import Image, ImageDraw

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
sys.path.insert(0, HERE)

import gen_pot_from_track as G  # noqa: E402  (needs ROOT/MODELS set up first)

import local_env  # noqa: E402

ASSETS = G.ASSETS
MODELS = G.MODELS
BLOCK = "stop_marker"

# -- geometry, in model units on the zo model ------------------------------------------------
POST = (27.65, 28.35)      # across
POST_ALONG = (7.60, 8.40)
POST_TOP = 11.20
BOARD = (25.40, 30.60)     # across
BOARD_Y = (7.60, 14.60)
BOARD_ALONG = (7.86, 8.14)
LAMP = (26.60, 29.40)      # across
LAMP_Y = (9.60, 11.40)
LAMP_ALONG = (7.80, 8.20)  # proud of the board on both faces

TEX = {
    "post": "create_railway_engineering:block/retarder_iron",
    "face": "create_railway_engineering:block/stop_marker_face",
    "link_signal": "create_railway_engineering:block/link_signal",
    "link_signal_lit": "create_railway_engineering:block/link_signal_lit",
}


def _faces(mat: str, du: float, dv: float, d_along: float, axis: str,
           face: str | None = None) -> dict:
    """Six faces with a 1:1 UV window taken from the middle of the texture.

    The UV span equals the face size in model units, which is the 1:1 the preflight check asks for:
    at 1 unit = 2 texels on a 32 px sheet, a 5.2 unit wide board samples 10 texels and nothing is
    squeezed. The face's own footprint decides which span goes where -- a face looking along z is
    `across x height`, one looking along x is `along x height` -- and the board's printed side has
    to follow the shape: north/south on the zo model, east/west on the xo one.
    """
    def win(w: float, h: float) -> list[float]:
        u0 = 8.0 - w / 2.0
        v0 = 8.0 - h / 2.0
        return [round(u0, 3), round(v0, 3), round(u0 + w, 3), round(v0 + h, 3)]

    # A face looking along z shows across x height; one looking along x shows along x height
    along_z = win(du, dv) if axis == "z" else win(d_along, dv)
    along_x = win(d_along, dv) if axis == "z" else win(du, dv)
    top = win(du, d_along) if axis == "z" else win(d_along, du)

    printed = ("north", "south") if axis == "z" else ("east", "west")
    out = {
        "north": {"uv": along_z, "texture": face if "north" in printed and face else mat},
        "south": {"uv": along_z, "texture": face if "south" in printed and face else mat},
        "east": {"uv": along_x, "texture": face if "east" in printed and face else mat},
        "west": {"uv": along_x, "texture": face if "west" in printed and face else mat},
        "up": {"uv": top, "texture": mat},
        "down": {"uv": top, "texture": mat},
    }
    return out


def box(across: tuple, y: tuple, along: tuple, mat: str, axis: str,
        face: str | None = None) -> dict:
    """One box, in model units, with the across/along pair applied to the right axes.

    Written here rather than by transforming a finished element: swapping x and z of a box that
    already has UV windows would describe the faces of the pre-swap box, which is exactly the
    mistake the preflight's UV ratio check is there to catch.
    """
    a0, a1 = across
    y0, y1 = y
    l0, l1 = along
    du = a1 - a0
    dv = y1 - y0
    dl = l1 - l0
    if axis == "z":
        frm = [a0, y0, l0]
        to = [a1, y1, l1]
    else:
        frm = [l0, y0, a0]
        to = [l1, y1, a1]
    return {
        "from": [round(v, 4) for v in frm],
        "to": [round(v, 4) for v in to],
        "faces": _faces(mat, du, dv, dl, axis, face),
    }


def marker_elements(axis: str, lit: bool, ballast_bottom: float) -> list[dict]:
    signal = "#link_signal_lit" if lit else "#link_signal"
    return [
        # Post: from the sleeper bottom, which is the ground in game, up to the board
        box(POST, (ballast_bottom, POST_TOP), POST_ALONG, "#post", axis),
        # Board: the printed face looks along the track both ways
        box(BOARD, BOARD_Y, BOARD_ALONG, "#post", axis, face="#face"),
        # Lamp: through the board, so both approaches see it
        box(LAMP, LAMP_Y, LAMP_ALONG, signal, axis),
    ]


def build(jar: str, axis: str, lit: bool) -> dict:
    track = "z_ortho" if axis == "z" else "x_ortho"
    model = G.load_track_model(jar, track)
    out = copy.deepcopy(model)
    out["textures"] = {**model.get("textures", {}), **TEX}
    out["elements"] = [copy.deepcopy(e) for e in model["elements"]] + \
                      marker_elements(axis, lit, G.ballast_bottom(model))
    # The base has to come through byte for byte: the block is a track block, and a shifted ballast
    # or a re-uv'd rail would be a track that no longer matches the one next to it
    G.verify_base(out, model)
    G.check_bounds(out)
    return out


# ---------------------------------------------------------------- blockstate

def sync_blockstate(jar: str) -> None:
    """Derive the blockstate from Create's, adding the one property this block has.

    Create's `track.json` is the authority on which shape keys exist (curves, slopes, crossings,
    teleport), and those shapes still have to resolve to a model even though the marker demotes
    itself to plain track when it lands on one -- the key has to exist or the block renders as a
    missing model for the tick between setBlock and onPlace.
    """
    with zipfile.ZipFile(jar) as z:
        base = json.loads(z.read("assets/create/blockstates/track.json"))
    variants: dict[str, dict] = {}
    for key, val in base["variants"].items():
        parts = [p for p in key.split(",") if not p.startswith("waterlogged=")]
        water = "waterlogged=true" if "waterlogged=true" in key else "waterlogged=false"
        shape = next((p.split("=", 1)[1] for p in key.split(",") if p.startswith("shape=")), "")
        for active in (False, True):
            new_key = ",".join(parts + [water, f"active={str(active).lower()}"])
            if shape in ("zo", "xo"):
                model = f"create_railway_engineering:block/{BLOCK}_{shape}"
                if active:
                    model += "_lit"
                variants[new_key] = {"model": model}
            else:
                variants[new_key] = copy.deepcopy(val)
    path = os.path.join(ASSETS, "blockstates", BLOCK + ".json")
    with open(path, "w", encoding="utf-8") as f:
        json.dump({"variants": variants}, f, ensure_ascii=False, indent=2)
    print("  ->", os.path.relpath(path, ROOT), f"({len(variants)} variants)")


# ---------------------------------------------------------------- texture

def make_face() -> None:
    """The board's printed face: white plate, red border, a red bar and the word-mark line.

    The face is sampled from the middle of a 32 px sheet and the board is 5.2 x 7.0 units, so the
    visible area is roughly 11..21 by 9..23 pixels. Everything is drawn inside that window; the rest
    of the sheet repeats the plate colour so a slightly different window still looks like a plate.
    """
    img = Image.new("RGBA", (32, 32), (232, 232, 226, 255))
    d = ImageDraw.Draw(img)
    x0, y0, x1, y1 = 10, 8, 22, 24
    # Plate, with a hint of shading along the bottom so it is not a flat white rectangle
    d.rectangle([x0, y0, x1, y1], fill=(238, 238, 232, 255))
    d.rectangle([x0, y1 - 1, x1, y1], fill=(198, 198, 190, 255))
    # Red border
    for i in range(2):
        d.rectangle([x0 + i, y0 + i, x1 - i, y1 - i], outline=(150, 32, 28, 255))
    # The bar: a train stops under it
    d.rectangle([x0 + 3, y0 + 4, x1 - 3, y0 + 6], fill=(150, 32, 28, 255))
    # Two uprights under the bar, reading as a stand / a stop gate
    d.rectangle([x0 + 4, y0 + 7, x0 + 5, y1 - 4], fill=(150, 32, 28, 255))
    d.rectangle([x1 - 5, y0 + 7, x1 - 4, y1 - 4], fill=(150, 32, 28, 255))
    # A little dirt low on the plate
    d.rectangle([x0 + 2, y1 - 3, x1 - 2, y1 - 2], fill=(214, 212, 203, 255))
    path = os.path.join(ASSETS, "textures", "block", "stop_marker_face.png")
    img.save(path)
    print("  ->", os.path.relpath(path, ROOT))


# ---------------------------------------------------------------- item

def write_item() -> None:
    path = os.path.join(ASSETS, "models", "item", BLOCK + ".json")
    with open(path, "w", encoding="utf-8") as f:
        json.dump({
            "parent": f"create_railway_engineering:block/{BLOCK}_zo",
            "display": {
                "gui": {"rotation": [30, 225, 0], "translation": [0, 1.5, 0],
                        "scale": [0.263, 0.263, 0.263]},
                "ground": {"rotation": [0, 0, 0], "translation": [0, 3, 0],
                           "scale": [0.105, 0.105, 0.105]},
                "fixed": {"rotation": [0, 90, 0], "translation": [0, 1.5, 0],
                          "scale": [0.275, 0.275, 0.275]},
                "thirdperson_righthand": {"rotation": [75, 45, 0], "translation": [0, 4, 0],
                                          "scale": [0.188, 0.188, 0.188]},
                "firstperson_righthand": {"rotation": [0, 45, 0], "translation": [0, 1.5, 0],
                                          "scale": [0.2, 0.2, 0.2]},
            },
        }, f, ensure_ascii=False, indent=2)
    print("  ->", os.path.relpath(path, ROOT))


def main() -> None:
    jar = G.find_jar(None)
    print("Create jar:", jar)
    make_face()
    for axis in ("z", "x"):
        for lit in (False, True):
            name = f"{BLOCK}_{'zo' if axis == 'z' else 'xo'}" + ("_lit" if lit else "")
            print(f"[{name}]")
            G.dump(os.path.join(MODELS, name + ".json"), build(jar, axis, lit))
    sync_blockstate(jar)
    write_item()


if __name__ == "__main__":
    main()
