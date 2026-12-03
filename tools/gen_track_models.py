"""生成带减速顶的列车轨道模型（底轨 + 减速顶静止件），以及顶帽的独立模型。

三条已经踩过的坑，改之前先看：

1. **底轨不要自己搭。** 基底的 elements 逐元素照抄 Create 的 `block/track/z_ortho`
   / `x_ortho`：同样的 from/to、同样的 uv、同样的面旋转，外观就必然一致。
   Create 的模型本来就只有 1 格高、2.75 格长，靠相邻方块重叠画出连续的轨枕——
   重叠部分是同一张贴图、同一套 uv，等于同色同深度，所以看不出接缝。

2. **减速顶必须落在钢轨上。** Create 的钢轨是画在道床贴图上的两条带子，
   位于 z = 2~6 和 10~14（中心 4 和 12），道床顶面 y = 2.14。
   以前把顶摆在 5.2 / 10.8（那是自建底轨时代的枕木空档），结果两个顶都骑在
   钢轨内侧边上，看着像悬在道心里。现在按钢轨中线放，左右各一台。

3. **顶帽不进方块模型。** 顶帽要随车轮平滑上下，靠 blockstate 换模型只能"啪"地
   跳一格。所以模型里只留底座/柱身/侧耳，顶帽单独出一个
   `retarder_pot_cap.json`，由客户端渲染器按插值高度画出来。

用法：
    python tools/gen_track_models.py [--create <create.jar 或解包目录>]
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

# 绕方块中心的 Y 轴旋转（Create 的两个直轨模型都以此为原点，单位 1/16 格）
ORIGIN = [8, 0, 8]

# ---- 减速顶在轨道上的安装参数（单位 1/16 格）--------------------------------
POT_X = 11.5                # 沿线路方向：必须落在两根轨枕之间的空档
                            # Create 的轨枕在 x=7.45 与 23.45（每格一根），
                            # 枕身占 5.9~9.0，空档是 9.0~16，取 11.5 居中
POT_RAILS = (4.0, 12.0)     # 两根钢轨中线：Create 的钢轨带是 z 2~6 与 10~14
BED_TOP = 2.14              # 道床顶面（Create 模型 up 面高度）
POT_W = 1.45                # 柱身侧的世界半径基准（帽/耳按它缩放）
CLAMP_W = 2.30              # 轨卡半宽：4.6 宽，两侧扣住 4 宽的轨带
COLUMN_W = POT_W * 0.62     # 柱身半宽
CAP_W = POT_W * 0.80        # 帽檐半宽
TOP_W = POT_W * 0.70        # 帽面半宽
COLUMN_TOP = 6.0            # 柱身顶 = 顶帽行程起点
CAP_RING = 0.55             # 帽檐厚度
CAP_H = 0.75                # 帽面厚度：顶帽总高 1.3，顶面 7.3（比枕木高 0.11 格）
EAR_TOP = BED_TOP + 1.9     # 侧耳（轨卡）上下沿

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
    """从 (u0,v0) 起、跨度为 size*k 的 uv 窗口，保证落在贴图内部。"""
    span = min(size * k, 15.5 - u0)
    return [u0, v0, round(u0 + span, 4), round(v0 + span, 4)]


def tbox(x0, y0, z0, x1, y1, z1, tex, uv_side=None, uv_top=None):
    """减速顶用的立方体元素。默认按面尺寸折半取 uv（32px 贴图 1 特素对 1 模型像素）。"""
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
    """一台减速顶的静止部分：轨卡底座 + 柱身 + 侧耳。顶帽另出模型。"""
    w = POT_W
    cw = COLUMN_W
    clamp = CLAMP_W
    return [
        # 轨卡：两侧扣住轨底，比轨带更宽——减速顶是抱在钢轨上的，不是站在轨面上
        tbox(cx - clamp, BED_TOP - 0.2, cz - clamp, cx + clamp, BED_TOP + 0.55, cz + clamp,
             "rust", [1.0, 12.0, 7.0, 14.0]),
        # 轨卡上座：收窄到柱身根部
        tbox(cx - w * 1.05, BED_TOP + 0.55, cz - w * 1.05, cx + w * 1.05, BED_TOP + 1.0,
             cz + w * 1.05, "rust"),
        # 柱身（滑动油缸外壳）。uv 故意放大：按 1:1 采样时 1.8×5 的面只有 2×5 特素，
        # 正好落在贴图左上角的接缝上，远看就是一根纯黑的柱子。
        tbox(cx - cw, BED_TOP + 1.0, cz - cw, cx + cw, COLUMN_TOP, cz + cw, "iron",
             [1.5, 1.5, 5.5, 11.5]),
        # 侧耳：朝股道外侧伸出的小卡箍，两台对称
        tbox(cx, BED_TOP + 1.1, cz - w * 0.55, cx + w * 0.62, EAR_TOP, cz + w * 0.55, "rust"),
    ]


def pot_cap(cx, cz):
    """一台减速顶的顶帽：帽檐 + 帽面。渲染器整体平移它做压下动画。"""
    return [
        tbox(cx - CAP_W, COLUMN_TOP, cz - CAP_W, cx + CAP_W, COLUMN_TOP + CAP_RING, cz + CAP_W,
             "cap", [2.0, 6.0, 2.0 + CAP_W * 2 * K_CAP, 6.55], _win(CAP_W * 2, K_CAP)),
        tbox(cx - TOP_W, COLUMN_TOP + CAP_RING, cz - TOP_W, cx + TOP_W,
             COLUMN_TOP + CAP_RING + CAP_H, cz + TOP_W,
             "cap_top", [2.0, 4.0, 2.0 + TOP_W * 2 * K_TOP, 4.35], _win(TOP_W * 2, K_TOP)),
    ]


def load_create_model(name: str, source: str) -> dict:
    """从 jar 或解包目录读出 Create 的轨道模型。"""
    rel = f"assets/create/models/block/track/{name}.json"
    if os.path.isdir(source):
        with open(os.path.join(source, rel), encoding="utf-8") as fp:
            return json.load(fp)
    with zipfile.ZipFile(source) as jar:
        with jar.open(rel) as fp:
            return json.loads(fp.read().decode("utf-8"))


def rotate(element: dict, angle: float) -> dict:
    """给元素加上（或改写为）绕 O 点的 Y 轴旋转。"""
    element = json.loads(json.dumps(element))
    if angle != 0:
        element["rotation"] = {"angle": angle, "axis": "y", "origin": list(ORIGIN)}
    return element


def compose(base: dict, angle: float) -> dict:
    """底轨 + 一对减速顶静止件。顶帽交给渲染器，不写进模型。"""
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
    """顶帽模型：两台顶的帽子都在方块坐标系里，渲染器只负责整块平移 / 旋转。"""
    elements = []
    for cz in POT_RAILS:
        elements += pot_cap(POT_X, cz)
    return {
        "credit": "Generated by tools/gen_track_models.py — 减速顶顶帽（动画部件）",
        "ambientocclusion": False,
        "render_type": "minecraft:cutout",
        "textures": dict(POT_TEX),
        "elements": elements,
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--create", default=os.environ.get("CREATE_JAR", DEFAULT_CREATE),
                        help="Create 的 jar，或解包后的 assets 根目录")
    args = parser.parse_args()

    z_ortho = load_create_model("z_ortho", args.create)
    x_ortho = load_create_model("x_ortho", args.create)

    # shape -> (基底, 旋转角)
    # pd 的 Create diag.obj 走向是 x=-z、nd 的 diag_2.obj 是 x=+z；
    # JOML 绕 +Y 的正角把 +X 转到 (cos, -sin)，所以 pd 取 -45°、nd 取 +45°。
    shapes = {
        "zo": (z_ortho, 0),
        "xo": (x_ortho, 90),
        "diag": (z_ortho, -45),
        "diag_2": (z_ortho, 45),
    }

    for name, (base, angle) in shapes.items():
        model = compose(base, angle)
        # 未压下 / 压下用同一份模型：顶帽的上下由渲染器插值，方块状态只当同步信号
        for suffix in ("", "_pressed"):
            path = os.path.join(OUT_DIR, f"retarder_track_{name}{suffix}.json")
            with open(path, "w", encoding="utf-8") as fp:
                json.dump(model, fp, ensure_ascii=False, indent=2)
                fp.write("\n")
            print(f"已写入 {os.path.relpath(path, ROOT)}  元素 {len(model['elements'])} 个，旋转 {angle}°")

    path = os.path.join(OUT_DIR, "retarder_pot_cap.json")
    with open(path, "w", encoding="utf-8") as fp:
        json.dump(cap_model(), fp, ensure_ascii=False, indent=2)
        fp.write("\n")
    print(f"已写入 {os.path.relpath(path, ROOT)}  （顶帽，仅供渲染器使用）")


if __name__ == "__main__":
    main()
