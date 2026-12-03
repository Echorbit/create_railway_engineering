"""Render an isometric image from the real in-game models and textures.

**Note**: the mod icon (logoFile / docs/icon.png) is now cut out of a screenshot in
Photoshop and installed by `tools/install_logo.py`. The `build_art` / `main` entry points
here still point at the old `retarder_track_base_zo.json` and `retarder_pot_pair.json` and no
longer run; only `render` / `build_faces` remain, reused by `tools/render_model.py` and
`tools/gen_item_icon.py`.

Data sources:
  · this mod's models/block/*.json
  · the track texture borrowed from Create's assets/create/textures/block/standard_track.png (MIT)

Usage:
  python tools/gen_icon.py [out.png] [--create <create.jar>] [--raw]
  python tools/gen_icon.py icon.png --base <Create icon base> --game --ratio 0.72
    --base    the blue disc base image (the official Blank Create Addon logo template)
    --game    vanilla six-face shading, no outline, no drop shadow -- the icon should look
              like a block placed straight in game
    --ratio   model size relative to the canvas width. The white ring on that base has an
              inner radius of about 0.88 of the canvas, so 0.72 leaves a clean blue margin
Notes:
  model uv matches the game exactly (uv 0..16 across the whole texture), so the preview shows
  what the game shows.
"""
import argparse
import json
import math
import os
import zipfile

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(ROOT, "src", "main", "resources", "assets", "create_railway_engineering")
DEFAULT_CREATE = r"~/.minecraft/versions/1.21.1-NeoForge_21.1.266/mods/[机械动力] create-1.21.1-6.0.10.jar"

COS30, SIN30 = math.cos(math.radians(30)), math.sin(math.radians(30))
CY, SY = math.cos(math.radians(225)), math.sin(math.radians(225))

SHADE = {"up": 1.0, "down": 0.52, "north": 0.88, "south": 0.82, "east": 0.70, "west": 0.76}
# Vanilla Minecraft's six-face brightness (the Direction shading factors); use this table to
# match the game exactly
SHADE_VANILLA = {"up": 1.0, "down": 0.5, "north": 0.8, "south": 0.8, "east": 0.6, "west": 0.6}
SHADE_TABLE = SHADE


def use_vanilla_shading(on=True):
    """Switch to the vanilla six-face shading factors."""
    global SHADE_TABLE
    SHADE_TABLE = SHADE_VANILLA if on else SHADE
NORMAL = {
    "up": (0, 1, 0), "down": (0, -1, 0),
    "north": (0, 0, -1), "south": (0, 0, 1),
    "east": (1, 0, 0), "west": (-1, 0, 0),
}
CORNERS = {
    "up":    lambda a, b: [(a[0], b[1], a[2]), (b[0], b[1], a[2]), (b[0], b[1], b[2]), (a[0], b[1], b[2])],
    "down":  lambda a, b: [(a[0], a[1], b[2]), (b[0], a[1], b[2]), (b[0], a[1], a[2]), (a[0], a[1], a[2])],
    "north": lambda a, b: [(a[0], a[1], a[2]), (b[0], a[1], a[2]), (b[0], b[1], a[2]), (a[0], b[1], a[2])],
    "south": lambda a, b: [(b[0], a[1], b[2]), (a[0], a[1], b[2]), (a[0], b[1], b[2]), (b[0], b[1], b[2])],
    "west":  lambda a, b: [(a[0], a[1], b[2]), (a[0], a[1], a[2]), (a[0], b[1], a[2]), (a[0], b[1], b[2])],
    "east":  lambda a, b: [(b[0], a[1], a[2]), (b[0], a[1], b[2]), (b[0], b[1], b[2]), (b[0], b[1], a[2])],
}
UV_AXIS = {
    "up": ("x", "z"), "down": ("x", "z"),
    "north": ("x", "y"), "south": ("x", "y"),
    "east": ("z", "y"), "west": ("z", "y"),
}


def view(p, ox=0.0, oy=0.0, oz=0.0, yaw=225.0, pitch=30.0):
    """Isometric projection. The defaults yaw=225 / pitch=30 are exactly the angle vanilla
    uses for item icons."""
    x, y, z = p[0] - ox, p[1] - oy, p[2] - oz
    cy, sy = math.cos(math.radians(yaw)), math.sin(math.radians(yaw))
    cp, sp = math.cos(math.radians(pitch)), math.sin(math.radians(pitch))
    x1 = x * cy + z * sy
    z1 = -x * sy + z * cy
    y2 = y * cp - z1 * sp
    z2 = y * sp + z1 * cp
    return x1, -y2, z2


def normal_depth(n):
    x, y, z = n
    z1 = -x * SY + z * CY
    return y * SIN30 + z1 * COS30


_TEX = {}


def texel_array(path):
    arr = _TEX.get(path)
    if arr is None:
        arr = np.asarray(Image.open(path).convert("RGBA"))
        _TEX[path] = arr
    return arr


def extract_create(create_jar):
    """Extract Create's track texture into build/icon_src and return its path."""
    out = os.path.join(ROOT, "build", "icon_src")
    os.makedirs(out, exist_ok=True)
    dst = os.path.join(out, "standard_track.png")
    with zipfile.ZipFile(create_jar) as z:
        with open(dst, "wb") as f:
            f.write(z.read("assets/create/textures/block/standard_track.png"))
    return dst


def load_model(name):
    with open(os.path.join(ASSETS, "models", "block", name), encoding="utf-8") as f:
        return json.load(f)


def resolve_textures(model, create_track):
    out = {}
    for key, val in model.get("textures", {}).items():
        if val.startswith("create:"):
            out[key] = create_track if val.endswith("standard_track") else create_track
        else:
            out[key] = os.path.join(ASSETS, "textures", "block", val.split("/")[-1] + ".png")
    return out


def build_faces(model, textures, tex_size=16.0, offset=(0.0, 0.0, 0.0)):
    """tex_size is always 16: in game uv is 0..16 across the whole texture, regardless of the
    texture resolution.

    This used to scale by the model's own texture_size, which made the preview look more
    "correct" than the game and hid out-of-range uv and atlas bleeding. It is now forced to
    match the game.
    """
    faces = []
    for e in model["elements"]:
        a = [e["from"][i] + offset[i] for i in range(3)]
        b = [e["to"][i] + offset[i] for i in range(3)]
        for name, face in e["faces"].items():
            if normal_depth(NORMAL[name]) <= 0.001:
                continue
            cs = CORNERS[name](a, b)
            u1, v1, u2, v2 = face["uv"]
            ua, va = UV_AXIS[name]
            idx = {"x": 0, "y": 1, "z": 2}
            iu, iv = idx[ua], idx[va]
            us = [p[iu] for p in cs]
            vs = [p[iv] for p in cs]
            umin, umax = min(us), max(us)
            vmin, vmax = min(vs), max(vs)
            du = (umax - umin) or 1.0
            dv = (vmax - vmin) or 1.0
            uv = []
            for p in cs:
                tu = (p[iu] - umin) / du
                tv = (p[iv] - vmin) / dv
                if va == "y":
                    tv = 1.0 - tv
                uv.append((u1 + (u2 - u1) * tu, v1 + (v2 - v1) * tv))
            faces.append({"pts": cs, "uv": uv, "tex": textures[face["texture"].lstrip("#")],
                          "shade": SHADE_TABLE[name], "tsize": tex_size})
    return faces


def render(faces, size=1000, pad=1.02, yaw=225.0, pitch=30.0, project=None):
    """project may supply a custom projection: it takes world coordinates and returns
    (screen x, screen y, depth), where a larger depth is nearer. When supplied, the automatic
    normalisation is skipped because a perspective projection computes screen coordinates
    itself."""
    flat = []
    for f in faces:
        if project is not None:
            p3 = [project(p) for p in f["pts"]]
        else:
            p3 = [view(p, yaw=yaw, pitch=pitch) for p in f["pts"]]
        for i, j, k in ((0, 1, 2), (0, 2, 3)):
            flat.append((p3[i], p3[j], p3[k], f["uv"][i], f["uv"][j], f["uv"][k], f["tex"], f["shade"], f["tsize"]))

    if project is None:
        xs = [p[0] for t in flat for p in t[:3]]
        ys = [p[1] for t in flat for p in t[:3]]
        span = max(max(xs) - min(xs), max(ys) - min(ys)) * pad
        scale = size / span
        sx = size / 2 - (min(xs) + max(xs)) / 2 * scale
        sy = size / 2 - (min(ys) + max(ys)) / 2 * scale
    else:
        scale, sx, sy = 1.0, 0.0, 0.0

    color = np.zeros((size, size, 3), np.float32)
    depth = np.full((size, size), -1e9, np.float32)
    mask = np.zeros((size, size), bool)

    for p0, p1, p2, uv0, uv1, uv2, tex, shade, tsize in flat:
        x0, y0 = p0[0] * scale + sx, p0[1] * scale + sy
        x1, y1 = p1[0] * scale + sx, p1[1] * scale + sy
        x2, y2 = p2[0] * scale + sx, p2[1] * scale + sy
        minx = max(0, int(min(x0, x1, x2)))
        maxx = min(size - 1, int(max(x0, x1, x2)) + 1)
        miny = max(0, int(min(y0, y1, y2)))
        maxy = min(size - 1, int(max(y0, y1, y2)) + 1)
        if minx > maxx or miny > maxy:
            continue
        area = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0)
        if abs(area) < 1e-9:
            continue
        gx, gy = np.meshgrid(np.arange(minx, maxx + 1) + 0.5, np.arange(miny, maxy + 1) + 0.5)
        w0 = ((x1 - gx) * (y2 - gy) - (x2 - gx) * (y1 - gy)) / area
        w1 = ((x2 - gx) * (y0 - gy) - (x0 - gx) * (y2 - gy)) / area
        w2 = 1.0 - w0 - w1
        inside = (w0 >= -1e-4) & (w1 >= -1e-4) & (w2 >= -1e-4)
        if not inside.any():
            continue
        z = w0 * p0[2] + w1 * p1[2] + w2 * p2[2]
        u = w0 * uv0[0] + w1 * uv1[0] + w2 * uv2[0]
        v = w0 * uv0[1] + w1 * uv1[1] + w2 * uv2[1]
        sub = depth[miny:maxy + 1, minx:maxx + 1]
        win = inside & (z > sub)

        arr = texel_array(tex)
        th, tw = arr.shape[:2]
        tx = np.clip((u / tsize * tw).astype(np.int32), 0, tw - 1)
        ty = np.clip((v / tsize * th).astype(np.int32), 0, th - 1)
        rgba = arr[ty, tx]
        win &= rgba[:, :, 3] > 100
        if not win.any():
            continue
        rgb = rgba[:, :, :3].astype(np.float32) * shade
        block = color[miny:maxy + 1, minx:maxx + 1]
        block[win] = rgb[win]
        sub[win] = z[win]
        mask[miny:maxy + 1, minx:maxx + 1] |= win

    out = np.dstack([np.clip(color, 0, 255), (mask * 255).astype(np.float32)])
    return Image.fromarray(out.astype(np.uint8), "RGBA")


# -- Badge base plate ---------------------------------------------------
def sticker(model, size, pad=0.009):
    art = model.resize((size, size), Image.LANCZOS)
    grown = art.getchannel("A").filter(ImageFilter.MaxFilter(2 * max(1, int(round(size * pad))) + 1))
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(Image.new("RGBA", (size, size), (255, 255, 255, 255)), (0, 0), grown)
    out.alpha_composite(art)
    return out


def shadow(model, size, pad=0.009, softness=0.016, offset=0.020, opacity=0.30):
    art = model.resize((size, size), Image.LANCZOS)
    grown = art.getchannel("A").filter(ImageFilter.MaxFilter(2 * max(1, int(round(size * pad))) + 1))
    sh = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    sh.paste(Image.new("RGBA", (size, size), (8, 20, 34, 255)), (0, 0), grown)
    sh = sh.filter(ImageFilter.GaussianBlur(size * softness))
    sh.putalpha(sh.getchannel("A").point(lambda v: int(v * opacity)))
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.alpha_composite(sh, (0, int(size * offset)))
    return out


def badge(model, size=1024, ratio=0.86):
    cx = cy = size // 2
    R = int(size * 0.4635)
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).ellipse([cx - R, cy - R, cx + R, cy + R], fill=255)

    grad = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    px = grad.load()
    light, deep = (0x6C, 0xB6, 0xE8), (0x22, 0x60, 0x91)
    lx, ly = size * 0.38, size * 0.34
    far = math.hypot(max(lx, size - lx), max(ly, size - ly))
    for y in range(size):
        for x in range(size):
            t = min(1.0, math.hypot(x - lx, y - ly) / far) ** 0.85
            px[x, y] = (int(light[0] + (deep[0] - light[0]) * t),
                        int(light[1] + (deep[1] - light[1]) * t),
                        int(light[2] + (deep[2] - light[2]) * t), 255)

    bands = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    bd = ImageDraw.Draw(bands)
    step, width = size * 0.234, size * 0.048
    v = 0.0
    while v < size:
        bd.rectangle([v, 0, v + width, size], fill=(255, 255, 255, 26))
        bd.rectangle([0, v, size, v + width], fill=(255, 255, 255, 26))
        v += step

    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(Image.alpha_composite(grad, bands), (0, 0), mask)
    w = int(size * ratio)
    out.alpha_composite(shadow(model, w), (cx - w // 2, cy - w // 2))
    out.alpha_composite(sticker(model, w), (cx - w // 2, cy - w // 2))
    return out.resize((512, 512), Image.LANCZOS)


def on_base(model, base_path, size=1024, ratio=0.72, dy=0.0, game_style=False):
    """Composite the isometric model onto the official Blank Create Addon logo base.

    With game_style=True it gets no outline and no drop shadow, pasted flat the way the game
    would render it.
    """
    canvas = Image.open(base_path).convert("RGBA").resize((size, size), Image.LANCZOS)
    out = canvas.copy()
    cx = cy = size // 2
    w = int(size * ratio)
    top = cy - w // 2 + int(size * dy)
    if game_style:
        out.alpha_composite(model.resize((w, w), Image.LANCZOS), (cx - w // 2, top))
    else:
        out.alpha_composite(shadow(model, w), (cx - w // 2, top))
        out.alpha_composite(sticker(model, w), (cx - w // 2, top))
    return out.resize((512, 512), Image.LANCZOS)


def build_art(create_jar, pressed=False):
    """Track base plus two retarders, rendered into one isometric image."""
    track_tex = extract_create(create_jar)
    base = load_model("retarder_track_base_zo.json")
    pot = load_model("retarder_pot_pair_pressed.json" if pressed else "retarder_pot_pair.json")

    faces = build_faces(base, resolve_textures(base, track_tex))
    faces += build_faces(pot, resolve_textures(pot, track_tex))
    return render(faces, size=1100, pad=1.02)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("out", nargs="?", default=os.path.join(ROOT, "docs", "icon.png"))
    ap.add_argument("--create", default=DEFAULT_CREATE)
    ap.add_argument("--raw", action="store_true")
    ap.add_argument("--base", help="use the real Blank Create Addon logo as the base image")
    ap.add_argument("--ratio", type=float, default=0.72)
    ap.add_argument("--dy", type=float, default=0.0)
    ap.add_argument("--game", action="store_true", help="vanilla shading, no outline, no shadow")
    args = ap.parse_args()

    if args.game:
        use_vanilla_shading(True)
    art = build_art(args.create)
    if args.base:
        out = on_base(art, args.base, ratio=args.ratio, dy=args.dy, game_style=args.game)
    else:
        out = art if args.raw else badge(art)
    out.save(args.out)
    print("ok", args.out, art.size)


if __name__ == "__main__":
    main()
