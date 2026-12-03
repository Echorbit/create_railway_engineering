"""生成「带减速顶的列车轨道」的物品栏图标（16×16 贴图）。

为什么不用方块模型当图标：Create 的轨道物品是 `item/generated` + 一张 16×16 手绘贴图
（`assets/create/textures/item/track.png`），不是 3D 模型。3D 模型进 GUI 后是整块
2.75 格长的轨道压进格子，透视还带一堆斜线，看上去又小又糊。

所以这里单独建一份"图标专用"的一格轨道几何——只求在 16×16 里读得清：
三根枕木、两根钢轨、两台减速顶，按原版 GUI 的等轴视角渲染，再降采样到 16×16。

用法：
    python tools/gen_item_icon.py [--size 16]
"""
from __future__ import annotations

import argparse
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import gen_icon as gi  # noqa: E402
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

# standard_track.png 的分区（uv = 像素 ÷ 2）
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
    """图标里的减速顶：矮一点、粗一点，16 像素下才看得出是台设备。"""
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
    """一格轨道：沿 x 走，三根枕木，两根钢轨（z 2~6 / 10~14），两台减速顶。"""
    els = []
    for z0, z1 in ((1.0, 4.0), (6.5, 9.5), (12.0, 15.0)):
        els.append(box(0.0, 0.0, z0, 16.0, 1.2, z1, "track", UV_TIE_SIDE, UV_TIE_TOP))
    for x0, x1 in ((3.6, 4.9), (11.1, 12.4)):
        els.append(box(x0, 1.2, 0.0, x1, 3.0, 16.0, "track", UV_RAIL_SIDE, UV_RAIL_TOP))
    # 图标里轨道沿 z 走，钢轨中心在 x=4.25 / 11.75，减速顶就抱在这两根轨上
    for cx in (4.25, 11.75):
        els += pot(cx, 8.0)
    return {"textures": TEX, "elements": els}


def resolve() -> dict:
    out = {}
    track = os.path.join(PROBE, "standard_track.png")
    os.makedirs(PROBE, exist_ok=True)
    if not os.path.isfile(track):
        import zipfile
        jar = os.environ.get("CREATE_JAR") or \
            r"~\.minecraft\versions\1.21.1-NeoForge_21.1.266 mod test\mods\[机械动力] create-1.21.1-6.0.10.jar"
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
    ap.add_argument("--size", type=int, default=16, help="最终贴图边长，Create 的轨道图标也是 16")
    args = ap.parse_args()

    gi.use_vanilla_shading(True)
    model = icon_model()
    faces = gi.build_faces(model, resolve(), 16.0)
    # 先在 8 倍尺寸上渲染再降采样，边缘比直接 16px 渲染干净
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
