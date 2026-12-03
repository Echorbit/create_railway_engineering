"""用游戏里的真实模型和贴图渲染等轴测图。

**注意**：模组图标（logoFile / docs/icon.png）已改为在 Photoshop 里从游戏截图抠图，
由 `tools/install_logo.py` 铺进仓库；本脚本里的 `build_art` / `main` 仍指向旧的
`retarder_track_base_zo.json`、`retarder_pot_pair.json`，跑不通，只留 `render` /
`build_faces` 这些函数给 `tools/render_model.py`、`tools/gen_item_icon.py` 复用。

数据来源：
  · 本模组的 models/block/*.json
  · 轨道贴图借用 Create 的 assets/create/textures/block/standard_track.png（MIT）

用法：
  python tools/gen_icon.py [输出.png] [--create <create.jar>] [--raw]
  python tools/gen_icon.py 图标.png --base <Create 图标底图> --game --ratio 0.72
    --base    蓝底圆盘底图（官方 Blank Create Addon logo 模板）
    --game    原版六面光照，不描边、不投影 —— 图标要像游戏里直接摆出来的方块
    --ratio   模型相对画布宽度。这个底图的白环内径约 0.88 画布，0.72 刚好留一圈蓝边
说明：
  模型 uv 与游戏严格一致（uv 0..16 覆盖整张贴图），预览看到的就是游戏里的样子。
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
# 原版 Minecraft 的六面明暗（Direction 光照系数），要和游戏里一模一样时用这张表
SHADE_VANILLA = {"up": 1.0, "down": 0.5, "north": 0.8, "south": 0.8, "east": 0.6, "west": 0.6}
SHADE_TABLE = SHADE


def use_vanilla_shading(on=True):
    """切换成原版六面光照系数。"""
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
    """等轴测投影。默认 yaw=225 / pitch=30 就是原版图标那个角度。"""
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
    """取出 Create 的轨道贴图到 build/icon_src，返回路径。"""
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
    """tex_size 恒为 16：游戏里 uv 就是 0..16 覆盖整张贴图，与贴图分辨率无关。

    以前这里按模型自带的 texture_size 换算，结果预览比游戏里"正确"，
    掩盖了 uv 越界和图集溢色的问题。现在强制与游戏一致。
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
    """project 可传入自定义投影：接收世界坐标，返回 (屏幕x, 屏幕y, 深度)，
    深度越大越近。传入时跳过自动归一化（透视投影自己算屏幕坐标）。"""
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


# ── 徽章底版 ────────────────────────────────────────────────────────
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
    """把等轴测模型合到官方 Blank Create Addon logo 底图上。

    game_style=True 时不吃描边、不做投影，按原版渲染那样直接贴上去。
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
    """轨道基座 + 两台减速顶，拼成一张等轴测图。"""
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
    ap.add_argument("--base", help="用真实 Blank Create Addon logo 作底图")
    ap.add_argument("--ratio", type=float, default=0.72)
    ap.add_argument("--dy", type=float, default=0.0)
    ap.add_argument("--game", action="store_true", help="原版光照 + 不描边不投影")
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
