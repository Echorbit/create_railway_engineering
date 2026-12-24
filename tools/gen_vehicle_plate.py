#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""Generate the carriage plate: black enamel field, brass frame, four rivets and its models.

The plate follows a real carriage number plate rather than a generic sign: a rectangular enamel
plate in a brass or steel rim, held by four corner rivets, with the vehicle number and name
stamped in ivory on the dark field. Only the plate body and rim are modelled and textured here;
the serial and name are drawn by VehiclePlateRenderer so a rename updates without a resource reload.

The face uses a 64 px texture at 2 px per model unit; the 8 x 4.5 model-unit face maps to a
16 x 9 px window (UV 4..12 x 5..9.5), a 1:1 pixel ratio. The plate is modelled against the
block's south face (facing=north) so it sits flush on a wall like a sign; the item model keeps a
centred copy for the inventory and hand.

Usage:
    python tools/gen_vehicle_plate.py
"""
from __future__ import annotations

import json
import os
from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "src", "main", "resources", "assets", "create_railway_engineering")
BLOCK = "vehicle_plate"

# Plate geometry in model units (1 unit = 1/16 block). A real coach number plate is roughly
# 0.25 x 0.12 m; at Minecraft's block scale that would be too small to read, so the model is
# 8 x 4.5 x 0.5 units (half a block wide, about 0.28 high, 1/32 thick): large enough to read up
# close while still reading as a plate on a one-block section of car body.
X0, X1 = 4.0, 12.0
Y0, Y1 = 6.0, 10.5
# Block model: flush against the cell's south face (support is the south neighbour for
# facing=north); the blockstate's quarter turns move it to the matching wall.
Z0, Z1 = 15.5, 16.0
# Item model: centred in the block volume so the inventory and hand icons sit on the item pivot.
ITEM_Z0, ITEM_Z1 = 7.75, 8.25

# Texture window for the 8 x 4.5 face, in UV units (16 UV units = 64 px on the sheet).
FACE_UV = [4.0, 5.0, 12.0, 9.5]
EDGE_UV = [0.0, 5.0, 0.5, 9.5]
TRIM_UV = [4.0, 0.0, 12.0, 0.5]

# Sheet size: 64 x 64 gives 2 px per model unit on this face, so the rim and rivets stay apart.
TEX_PX = 64
PX_PER_UNIT = TEX_PX / 16.0


def make_texture() -> Image.Image:
    """64 x 64 plate sheet: brass rim, dark enamel centre and four corner rivets."""
    S = 4  # supersample factor
    W = TEX_PX * S
    img = Image.new("RGBA", (W, W), (34, 37, 40, 255))
    d = ImageDraw.Draw(img)

    def rect(x0, y0, x1, y1, colour):
        # Coordinates are in final texture pixels; the canvas is supersampled by S.
        d.rectangle([round(x0 * S), round(y0 * S), round(x1 * S) - 1, round(y1 * S) - 1],
                    fill=colour)

    # Plate face window in pixels: UV * (TEX_PX / 16) = 4..12 -> 16..48 x; 5..9.5 -> 20..38 y.
    px0 = round(FACE_UV[0] * TEX_PX / 16)
    py0 = round(FACE_UV[1] * TEX_PX / 16)
    px1 = round(FACE_UV[2] * TEX_PX / 16)
    py1 = round(FACE_UV[3] * TEX_PX / 16)

    # Brass frame with a dark outer lip and a light top-left bevel.
    rect(px0, py0, px1, py1, (112, 82, 38, 255))
    rect(px0 + 1, py0 + 1, px1 - 1, py1 - 1, (196, 156, 82, 255))
    rect(px0 + 1, py0 + 1, px1 - 1, py0 + 2, (232, 198, 126, 255))
    rect(px0 + 1, py0 + 1, px0 + 2, py1 - 1, (232, 198, 126, 255))
    rect(px0 + 1, py1 - 2, px1 - 1, py1 - 1, (120, 88, 40, 255))
    rect(px1 - 2, py0 + 2, px1 - 1, py1 - 1, (120, 88, 40, 255))

    # Dark enamel field, slightly lighter at the top to read as glazed.
    ey0, ey1 = py0 + 3, py1 - 3
    for y in range(ey0, ey1):
        t = (y - ey0) / max(1, ey1 - ey0 - 1)
        shade = int(22 + 10 * (1.0 - t))
        rect(px0 + 3, y, px1 - 3, y + 1, (shade, shade + 4, shade + 9, 255))
    rect(px0 + 3, ey0, px1 - 3, ey0 + 1, (10, 13, 18, 255))
    rect(px0 + 3, ey0, px0 + 4, py1 - 3, (10, 13, 18, 255))

    # Four corner rivets set into the brass rim.
    def rivet(cx, cy):
        r = 1.35
        d.ellipse([(cx - r) * S, (cy - r) * S, (cx + r) * S, (cy + r) * S],
                  fill=(94, 68, 30, 255))
        r2 = 0.95
        d.ellipse([(cx - r2) * S, (cy - r2) * S, (cx + r2) * S, (cy + r2) * S],
                  fill=(226, 190, 116, 255))
        r3 = 0.4
        d.ellipse([(cx - r3) * S - 0.3 * S, (cy - r3) * S - 0.3 * S,
                   (cx + r3) * S - 0.3 * S, (cy + r3) * S - 0.3 * S],
                  fill=(255, 238, 190, 255))

    for cx, cy in ((px0 + 3, py0 + 3), (px1 - 3, py0 + 3),
                   (px0 + 3, py1 - 3), (px1 - 3, py1 - 3)):
        rivet(cx, cy)

    return img.resize((TEX_PX, TEX_PX), Image.LANCZOS)


def make_model(z0: float = Z0, z1: float = Z1) -> dict:
    def uv_box(face, uv):
        return {"uv": uv, "texture": "#plate"}

    faces = {
        "north": uv_box("north", list(FACE_UV)),
        "south": uv_box("south", list(FACE_UV)),
        "east": uv_box("east", list(EDGE_UV)),
        "west": uv_box("west", list(EDGE_UV)),
        "up": uv_box("up", list(TRIM_UV)),
        "down": uv_box("down", list(TRIM_UV)),
    }
    return {
        "credit": "Generated by tools/gen_vehicle_plate.py - carriage plate: enamel field, brass rim, four rivets",
        "textures": {
            "particle": "create_railway_engineering:block/vehicle_plate",
            "plate": "create_railway_engineering:block/vehicle_plate",
        },
        "elements": [{
            "from": [X0, Y0, z0],
            "to": [X1, Y1, z1],
            "faces": faces,
        }],
    }


def main() -> None:
    tex = make_texture()
    tex_path = os.path.join(ASSETS, "textures", "block", f"{BLOCK}.png")
    os.makedirs(os.path.dirname(tex_path), exist_ok=True)
    tex.save(tex_path)

    models = os.path.join(ASSETS, "models")
    os.makedirs(os.path.join(models, "block"), exist_ok=True)
    os.makedirs(os.path.join(models, "item"), exist_ok=True)
    with open(os.path.join(models, "block", f"{BLOCK}.json"), "w", encoding="utf-8") as f:
        json.dump(make_model(), f, indent=2, ensure_ascii=False)
        f.write("\n")
    with open(os.path.join(models, "item", f"{BLOCK}.json"), "w", encoding="utf-8") as f:
        json.dump(make_model(ITEM_Z0, ITEM_Z1), f, indent=2, ensure_ascii=False)
        f.write("\n")

    states = os.path.join(ASSETS, "blockstates")
    os.makedirs(states, exist_ok=True)
    variants = {}
    for facing, y in (("north", 0), ("east", 90), ("south", 180), ("west", 270)):
        entry = {"model": f"create_railway_engineering:block/{BLOCK}"}
        if y:
            entry["y"] = y
        variants[f"facing={facing}"] = entry
    with open(os.path.join(states, f"{BLOCK}.json"), "w", encoding="utf-8") as f:
        json.dump({"variants": variants}, f, indent=2)
        f.write("\n")

    print(f"wrote {tex_path}, model, item model and blockstate")


if __name__ == "__main__":
    main()
