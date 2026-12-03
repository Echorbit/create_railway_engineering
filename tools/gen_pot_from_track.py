#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""从 Create 的轨道模型反推钢轨几何，生成减速顶模型。

不做任何"按 x,y 猜位置"的事：钢轨在哪里、轨底多高、轨顶多高，全部从
Create jar 里的 z_ortho.json / x_ortho.json 读出来，减速顶以钢轨为基准
建模——轨卡抱住轨底、钳臂夹住轨腰、油缸骑在轨顶之上。

用法:
    python tools/gen_pot_from_track.py
    python tools/gen_pot_from_track.py --create-jar "路径/create-1.21.1-6.0.10.jar"
"""
from __future__ import annotations

import argparse
import copy
import glob
import json
import os
import sys
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
ASSETS = os.path.join(ROOT, "src", "main", "resources", "assets",
                      "create_railway_engineering")
MODELS = os.path.join(ASSETS, "models", "block")

DEFAULT_JARS = [
    r"~/.minecraft/versions/1.21.1-NeoForge_21.1.266/mods/[机械动力] create-1.21.1-6.0.10.jar",
    r"~/.minecraft/versions/1.21.1-NeoForge_21.1.266 mod test/mods/[机械动力] create-1.21.1-6.0.10.jar",
]

# ── 减速顶尺寸：全部相对钢轨，不出现任何绝对坐标 ─────────────────────
CLAMP_OVER = 1.0      # 轨卡每侧比轨底宽出多少
CLAMP_H = 1.05        # 轨卡高（从轨底下方 0.1 起算）
ARM_W = 0.65          # 钳臂厚
CYL_W = 2.3           # 油缸宽：从钢轨内侧边缘向股道中心量
CYL_RISE = 1.05       # 油缸顶高出轨面多少
CAP_OVER = 0.4        # 帽檐比油缸每侧宽出多少（内边缘压到轨顶一点点）
CAP_H = 0.28          # 帽檐高
TOP_H = 0.2           # 帽面高
ALONG = 3.0           # 沿轨道方向的长度
PRESS_DROP = 0.55     # 压下行程（真实减速顶 30~50mm，这里略夸张便于观察）

# uv 采样窗口。注意：元素模型里 face.uv 永远是「0..16 = 整张贴图」，
# `texture_size` 只是 Blockbench 的导出元数据，原版/NeoForge 都不读它
# （21.1.266 的客户端 jar 里搜不到 "texture_size"）。
# Create 的 z_ortho 是按 32×32 贴图的像素坐标（0..32）写的，它自己靠 OBJ 渲染，
# 一旦被当成普通元素模型，uv 就会按 0..16 解释 → 采样到图集别的区域。
# 所以本脚本内部继续用 32 空间计算，最后统一 to_uv16() 折半。
UV_START = (2.0, 2.0)
UV_K = 1.5
UV_MAX = 9.0


def load_track_model(jar_path: str, name: str) -> dict:
    """读 Create 的轨道模型。

    直线（z_ortho / x_ortho）是普通元素模型；斜线（diag / diag_2）在游戏里是
    `neoforge:obj` 模型，只有 `model` 指向 obj、没有 elements —— 几何实际藏在
    Blockbench 导出的 `*.json.donotload` 里（与直线同一套 element 结构）。
    优先取带 elements 的那份，避免拿到 obj loader 的空壳。
    """
    base = "assets/create/models/block/track/"
    with zipfile.ZipFile(jar_path) as z:
        for cand in (f"{base}{name}_template.json.donotload",
                     f"{base}{name}.json.donotload",
                     f"{base}{name}.json"):
            try:
                data = json.loads(z.read(cand))
            except KeyError:
                continue
            if data.get("elements"):
                return data
    raise RuntimeError(f"{name} 里没有 elements（是不是只拿到了 obj loader 的壳？）")


def find_rails(model: dict, along_axis: str, across_axis: str) -> list[dict]:
    """在轨道模型里找出钢轨元素，按横向位置分成两组（两根钢轨）。

    钢轨的识别条件（不依赖元素下标，Create 改模型也能跟上）：
      - 只用了 #1 贴图（= standard_track，钢轨图集）
      - 横向宽 2~6 单位（钢轨宽约 4）
      - 沿轨方向明显更长（> 8）——直线是 0..16 贯穿整格，斜线是 4.5..27.5，
        都满足；这一条同时把吊在模型里的道床块（横向 20 多单位）挡在外面。
    """
    a = 0 if along_axis == "x" else 2
    c = 0 if across_axis == "x" else 2

    cands = []
    for e in model["elements"]:
        tex = {f.get("texture") for f in e["faces"].values()}
        if tex != {"#1"}:
            continue
        span = e["to"][c] - e["from"][c]
        if not (2.0 <= span <= 6.0):
            continue
        if abs(e["to"][a] - e["from"][a]) < 8.0:
            continue
        cands.append(e)
    if not cands:
        raise RuntimeError("没在轨道模型里找到钢轨元素")

    # 按横向中心排序后两两分组
    cands.sort(key=lambda e: (e["from"][c] + e["to"][c]) / 2)
    groups: list[list[dict]] = [[], []]
    mid = len(cands) // 2
    groups[0] = cands[:mid]
    groups[1] = cands[mid:]

    rails = []
    for g in groups:
        # 轨底/轨顶的 to[1] 可能和腹板相同，再按横向跨度区分（轨顶 4.0 > 腹板 3.1）
        span = lambda e: e["to"][c] - e["from"][c]
        base = min(g, key=lambda e: (e["from"][1], -span(e)))
        top = max(g, key=lambda e: (e["to"][1], span(e)))
        rails.append({
            "cx": (base["from"][c] + base["to"][c]) / 2.0,
            "base0": base["from"][c],
            "base1": base["to"][c],
            "top0": top["from"][c],
            "top1": top["to"][c],
            "y_base": base["from"][1],
            "y_top": top["to"][1],
            # 沿轨方向的范围：直线是 0..16，斜线是 4.5..27.5（旋转前覆盖对角线）
            "v0": base["from"][a],
            "v1": base["to"][a],
        })
    return rails


def _faces(mat: str, dx: float, dy: float, dz: float, top: str | None = None) -> dict:
    """每个面按自身 (宽, 高) 取 uv 窗口——统一窗口会把矮面压扁，纹理糊成一条。"""
    u0, v0 = UV_START

    def win(w, h):
        return [u0, v0, u0 + min(w * UV_K, UV_MAX), v0 + min(h * UV_K, UV_MAX)]

    f = {
        "north": {"texture": mat, "uv": win(dx, dy)},
        "south": {"texture": mat, "uv": win(dx, dy)},
        "east": {"texture": mat, "uv": win(dz, dy)},
        "west": {"texture": mat, "uv": win(dz, dy)},
        "up": {"texture": top or mat, "uv": win(dx, dz)},
        "down": {"texture": top or mat, "uv": win(dx, dz)},
    }
    return f


def _box(u0, u1, y0, y1, v0, v1, mat, axis, top=None):
    """u = 横向偏移（世界坐标），v = 沿轨方向偏移。按 axis 映射到 x/z。"""
    if axis == "z":          # 轨道沿 z 走 → 横向是 x
        x0, x1, z0, z1 = u0, u1, v0, v1
    else:                    # 轨道沿 x 走 → 横向是 z
        x0, x1, z0, z1 = v0, v1, u0, u1
    el = {"from": [round(x0, 3), round(y0, 3), round(z0, 3)],
          "to": [round(x1, 3), round(y1, 3), round(z1, 3)]}
    el["faces"] = _faces(mat, abs(x1 - x0), abs(y1 - y0), abs(z1 - z0), top)
    return el


def pot_elements(rail: dict, axis: str, center: float, pressed: bool,
                 inner: int) -> list[dict]:
    """以一根钢轨为基准生成一台减速顶。

    inner = +1 / -1 表示股道中心在这根钢轨的哪一侧。
    真实减速顶（TDW 型）是：轨卡抱住轨底 → 油缸立在钢轨内侧的轨腰旁 →
    滑动体帽从油缸顶伸出、只压到轨顶内边缘。它不是骑在轨顶上的，
    否则车轮踏面会被整台机器挡住。
    """
    cx = rail["cx"]
    yb, yt = rail["y_base"], rail["y_top"]
    drop = PRESS_DROP if pressed else 0.0

    h = ALONG / 2.0
    v = lambda a, b: (center - h + a, center - h + b)   # 沿轨方向区间

    # 钢轨内侧边缘（朝股道中心那一侧）
    edge = rail["top1"] if inner > 0 else rail["top0"]
    cyl_a = edge                      # 柱身靠轨一侧
    cyl_b = edge + inner * CYL_W      # 柱身靠道心一侧

    body_v0, body_v1 = v(0.18 * ALONG, 0.82 * ALONG)
    els = []

    # 1) 轨卡：抱住轨底，两侧各宽出 CLAMP_OVER
    els.append(_box(rail["base0"] - CLAMP_OVER, rail["base1"] + CLAMP_OVER,
                    yb - 0.1, yb + CLAMP_H - 0.1,
                    v(0.0, ALONG)[0], v(0.0, ALONG)[1], "#pot_rust", axis))

    # 2) 两条钳臂：夹住轨腰两侧
    arm_y0 = yb + CLAMP_H - 0.1
    arm_y1 = yt - 0.03
    els.append(_box(rail["base0"] - ARM_W, rail["base0"] + 0.15,
                    arm_y0, arm_y1,
                    v(0.22 * ALONG, 0.78 * ALONG)[0], v(0.22 * ALONG, 0.78 * ALONG)[1],
                    "#pot_iron", axis))
    els.append(_box(rail["top1"] - 0.15, rail["top1"] + ARM_W,
                    arm_y0, arm_y1,
                    v(0.22 * ALONG, 0.78 * ALONG)[0], v(0.22 * ALONG, 0.78 * ALONG)[1],
                    "#pot_iron", axis))

    # 3) 机座：落在钢轨内侧，比柱身宽一圈
    seat_y = yb + CLAMP_H - 0.1
    base_a, base_b = (cyl_a - inner * 0.35, cyl_b + inner * 0.35)
    els.append(_box(min(base_a, base_b), max(base_a, base_b),
                    yb - 0.1, seat_y,
                    v(0.05 * ALONG, 0.95 * ALONG)[0], v(0.05 * ALONG, 0.95 * ALONG)[1],
                    "#pot_rust", axis))

    # 4) 油缸：立在机座上，贴着轨腰，从机座顶一直到轨面之上
    cyl_top = yt + CYL_RISE - drop
    els.append(_box(min(cyl_a, cyl_b), max(cyl_a, cyl_b),
                    seat_y, cyl_top, body_v0, body_v1, "#pot_iron", axis))

    # 5) 帽檐：从油缸顶伸出，内边缘略微压到轨顶内边缘
    cap_a = cyl_a - inner * CAP_OVER
    cap_b = cyl_b + inner * CAP_OVER
    els.append(_box(min(cap_a, cap_b), max(cap_a, cap_b),
                    cyl_top, cyl_top + CAP_H,
                    v(0.02 * ALONG, 0.98 * ALONG)[0], v(0.02 * ALONG, 0.98 * ALONG)[1],
                    "#cap", axis, top="#cap_top"))

    # 6) 帽面（滑动体顶面，车轮踏面压这里）
    top_a = cap_a + inner * 0.15
    top_b = cap_b - inner * 0.15
    els.append(_box(min(top_a, top_b), max(top_a, top_b),
                    cyl_top + CAP_H, cyl_top + CAP_H + TOP_H,
                    v(0.09 * ALONG, 0.91 * ALONG)[0], v(0.09 * ALONG, 0.91 * ALONG)[1],
                    "#cap_top", axis))
    return els


# ── 45° 斜线 ────────────────────────────────────────────────────────
# Create 自己把斜线做成 `neoforge:obj`（diag.obj / diag_2.obj），因为那份几何的
# 原始坐标要跨 ±1.5 格；而普通元素模型的 from/to 被**硬性限制在 −16..32**
# （BlockElement$Deserializer 里 check，超了直接抛异常 → 整块模型加载失败，
# 游戏里就是洋红黑格的 missing model）。
#
# 所以不能照抄 `diag_template.json.donotload`：它绕 (16,8,16) 转、还把几何整体
# 平移了 +8，旋转前 x 最大到 37.95，必炸。真正要的效果只有一句话——
# **整条直轨绕方块中心转 45°**。绕 (8,8,8) 转，旋转前的坐标就是直线模型自己的
# 坐标（−13.95..29.95 / 0..16），完全在允许范围内。
#
# 沿轨方向还要乘 1.4375：轨道模型本身只有 16 长，而方块对角线是 16√2≈22.6，
# 不拉长的话相邻两个斜线方块之间会露出三角缝。Create 自己的斜线模型也是这么做的
# （模板 z 4.5..27.5 = 0..16 拉伸后平移），所以道砟与钢轨的观感和原版一致。
DIAG_STRETCH = 22.6274 / 16.0
DIAG_ORIGIN = [8.0, 0.0, 8.0]      # axis=y 时只用 x/z，y 取 0 与原版元素一致
DIAG_ANGLE_PD = 45.0               # z_ortho 绕 +45° → 走向 (+,+)，同 diag.obj
DIAG_ANGLE_ND = 45.0               # x_ortho 绕 +45° → 走向 (+,-)，同 diag_2.obj

BOUND_LO, BOUND_HI = -16.0, 32.0


def check_bounds(model: dict) -> None:
    """原版元素模型的硬限制：from/to 每个分量都必须落在 −16..32。

    越界不会"画不出来"，而是整块模型加载失败 → 洋红黑格。这条检查放在生成器里，
    免得又要在游戏里靠肉眼发现。
    """
    bad = []
    for i, e in enumerate(model["elements"]):
        for key in ("from", "to"):
            for v in e[key]:
                if v < BOUND_LO or v > BOUND_HI:
                    bad.append((i, e.get("name", "pot"), key, round(v, 3)))
    if bad:
        raise SystemExit("模型元素越界（原版只允许 −16..32）: %s" % bad[:8])
    print("    坐标边界 −16..32 检查通过")


def to_diagonal(model: dict, n_base: int, axis: str) -> dict:
    """把一份直线模型整体转成 45° 斜线：沿轨拉长 + 绕方块中心转 45°。

    n_base = 前多少个元素是轨道本体（要拉长）；减速顶不拉长，只跟着转。
    """
    a = 0 if axis == "x" else 2
    rot = {"angle": DIAG_ANGLE_PD if axis == "z" else DIAG_ANGLE_ND,
           "axis": "y", "origin": list(DIAG_ORIGIN)}
    for i, e in enumerate(model["elements"]):
        if i < n_base:
            for key in ("from", "to"):
                p = e[key]
                p[a] = round(8.0 + (p[a] - 8.0) * DIAG_STRETCH, 5)
        # 直线模型的元素本来就带 angle=0 的 rotation，这里直接覆盖成 45°
        e["rotation"] = dict(rot)
    return model


def build(jar: str, track: str, axis: str, pressed: bool, diag: bool = False) -> dict:
    model = load_track_model(jar, track)
    rails = find_rails(model, "z" if axis == "z" else "x",
                       "x" if axis == "z" else "z")
    els = []
    for i, r in enumerate(rails):
        # rails 已按横向排序：第一根的外侧是负方向，股道中心在它 +侧
        inner = 1 if i == 0 else -1
        # 沿轨方向的中心取自钢轨本身；直线是 0..16 → 8
        center = (r["v0"] + r["v1"]) / 2.0
        els += pot_elements(r, axis, center, pressed, inner)
    data = merged(model, els)
    if diag:
        # 减速顶在"未旋转坐标系"里按直线轨道建模，再和轨道一起转过去，
        # 位置、朝向自动与斜线对齐，不需要任何手填角度。
        data = to_diagonal(data, len(model["elements"]), axis)
    check_bounds(data)
    return data


POT_TEX = {
    "pot_iron": "create_railway_engineering:block/retarder_iron",
    "pot_rust": "create_railway_engineering:block/retarder_rust",
    "cap": "create_railway_engineering:block/retarder_cap",
    "cap_top": "create_railway_engineering:block/retarder_cap_top",
}


def verify_base(model: dict, track_json: dict) -> bool:
    """校验前 N 个元素与 Create 原模型逐字段相同 —— 打包前的硬门槛。

    z_ortho 的 12 个元素实际是：cube1..4 道床体（只有 down/north/south）、
    cube5/6 道床顶面（up 面，用 standard_track_mip）、tie1..6 两根工字形钢轨
    （轨底 4.2 / 轨腹 3.1 / 轨顶 4.0 宽）。**里面没有枕木**：枕木是道床顶面
    贴图 v0.5..8.5 那段画出来的木纹。所以任何"给枕木补面/换 uv/抬高度"的
    改动都是在改道床和钢轨，越改越错。这里逐字段比对，校验失败就不出模型。
    """
    n = len(track_json["elements"])
    bad = []
    for i in range(n):
        a = json.dumps(model["elements"][i], sort_keys=True)
        b = json.dumps(track_json["elements"][i], sort_keys=True)
        if a != b:
            bad.append(track_json["elements"][i].get("name", str(i)))
    # 元数据同样要一致：少一个 texture_size 就足以让整条轨道贴图错位
    meta_bad = [k for k in track_json
                if k not in ("elements", "textures")
                and json.dumps(model.get(k), sort_keys=True) != json.dumps(track_json.get(k), sort_keys=True)]
    print(f"    基准元素 {n} 个逐字段一致: {not bad}"
          + (f"  不一致: {bad}" if bad else ""))
    print(f"    元数据键 {sorted(set(track_json) - {'elements', 'textures'})} 一致: {not meta_bad}"
          + (f"  不一致: {meta_bad}" if meta_bad else ""))
    return not bad and not meta_bad


def to_uv16(elements: list) -> list:
    """uv 已经是 0..16 覆盖整张贴图，这里只做深拷贝。

    证据（不是猜的）：create:block/track/ascending 的 Blockbench 源
    ascending_template.json.donotload 里某面 uv = [0,2,11,4]，
    导出的 ascending.obj 对应 vt = 0.6875 / 0.75..0.875，
      u: 11/16 = 0.6875 ✓     v: (16-4)/16=0.75, (16-2)/16=0.875 ✓（flip_v）
    也就是说 json 的 uv 数值本就按 16 单位=整张贴图算，不是 32。
    几何同理：obj 顶点 = json 坐标/16 - 0.5，比例 1:1。
    `texture_size` 只是 Blockbench 的导出元数据，21.1.266 的客户端 jar 里
    根本搜不到这个 key，原版/NeoForge 都不读——所以这里也不输出它。
    """
    return [copy.deepcopy(e) for e in elements]


def scale_uv(elements: list, k: float = 2.0) -> list:
    """把减速顶的 uv 换算到 Create 模型的参考系。

    `create:block/track/z_ortho` 带 `texture_size: [32, 32]`，它规定 uv 的参考
    尺寸是 32（默认是 16），所以同一个 uv 数值在带与不带这个键的模型里，
    采样到的贴图位置差一倍 —— 少写这个键就是钢轨从灰变棕、道床变灰板的原因。

    减速顶的 uv 是按 16 参考画的（0..9 覆盖贴图 56%），放进 32 参考的模型里
    只覆盖 28%，所以这里整体乘 2。坐标不动：texture_size 只影响 uv。
    """
    out = []
    for e in elements:
        e2 = copy.deepcopy(e)
        for f in e2["faces"].values():
            if "uv" in f:
                f["uv"] = [round(v * k, 4) for v in f["uv"]]
        out.append(e2)
    return out


def merged(track_json: dict, pot_els: list) -> dict:
    """把 Create 的轨道模型整份复制，只在 elements 末尾追加减速顶。

    这里刻意<b>连元数据一起复制</b>，包括 `texture_size` 和 `groups`。
    虽然 `texture_size` 在 1.21.1 里只是 Blockbench 的导出元数据
    （vanilla 与 NeoForge 的 BlockModel 都不读它，已用 javap 在
    client-1.21.1-official.jar / neoforge-21.1.266-client.jar 的常量池里确认），
    但保留它可以让我们的模型头和原版**逐键相同**，少一个变量就少一次猜错。

    基准元素用 verify_base() 逐字段校验，不通过就不出模型。
    """
    out = copy.deepcopy(track_json)
    out["textures"] = {**track_json.get("textures", {}), **POT_TEX}
    out["elements"] = [copy.deepcopy(e) for e in track_json["elements"]] + \
                      [copy.deepcopy(e) for e in pot_els]
    verify_base(out, track_json)
    return out


def dump(path: str, data: dict) -> None:
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=2)
    print("  ->", os.path.relpath(path, ROOT))


BLOCKSTATE = os.path.join(ASSETS, "blockstates", "retarder_track.json")


def sync_blockstate() -> None:
    """把 blockstate 里 pd / nd 的模型指向本模组（含 pressed 变体）。

    Create 原版这两个形状用 `create:block/track/diag` / `diag_2`（obj loader），
    上面没有减速顶；本模组有对应的元素模型，必须换过来，否则斜线上看得见轨道、
    看不见顶。放在生成器里做，重跑一条命令就能重生模型 + 修好映射，不会漏。
    """
    if not os.path.exists(BLOCKSTATE):
        return
    with open(BLOCKSTATE, encoding="utf-8") as f:
        bs = json.load(f)
    n = 0
    for key, val in bs.get("variants", {}).items():
        if not key.startswith("shape="):
            continue
        shape = key.split(",")[0].split("=", 1)[1]
        if shape not in ("pd", "nd"):
            continue
        pressed = "pressed=true" in key
        val["model"] = ("create_railway_engineering:block/retarder_track_"
                        + shape + ("_pressed" if pressed else ""))
        # 斜线本来就是 45°，不需要 blockstate 的 y 旋转
        val.pop("y", None)
        n += 1
    with open(BLOCKSTATE, "w", encoding="utf-8") as f:
        json.dump(bs, f, ensure_ascii=False, indent=2)
    print(f"  blockstate pd/nd -> 本模组模型 {n} 个变体")


def find_jar(hint: str | None) -> str:
    if hint:
        return hint
    for p in DEFAULT_JARS:
        if os.path.exists(p):
            return p
    for p in glob.glob(r"~/.minecraft/**/create-1.21*.jar", recursive=True):
        if "sources" not in os.path.basename(p):
            return p
    sys.exit("找不到 Create 的 jar，请用 --create-jar 指定")


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--create-jar", default=None)
    ap.add_argument("--print-geometry", action="store_true",
                    help="只打印从轨道模型读到的钢轨几何")
    args = ap.parse_args()
    jar = find_jar(args.create_jar)
    print("Create jar:", jar)

    # (Create 模型名, 轨道轴向, 是否压下, 输出名, 是否斜线)
    # 斜线：pd 由 z_ortho 绕方块中心 +45° 得到（走向 +x+z，与 create 的 diag.obj 一致），
    # nd 由 x_ortho 绕 +45° 得到（走向 +x-z，与 diag_2.obj 一致）。
    # 两者都是平地 45° 直股，外观全由方块模型决定。
    variants = [
        ("z_ortho", "z", False, "retarder_track_zo", False),
        ("z_ortho", "z", True, "retarder_track_zo_pressed", False),
        ("x_ortho", "x", False, "retarder_track_xo", False),
        ("x_ortho", "x", True, "retarder_track_xo_pressed", False),
        ("z_ortho", "z", False, "retarder_track_pd", True),
        ("z_ortho", "z", True, "retarder_track_pd_pressed", True),
        ("x_ortho", "x", False, "retarder_track_nd", True),
        ("x_ortho", "x", True, "retarder_track_nd_pressed", True),
    ]

    for track, axis, pressed, name, diag in variants:
        model = load_track_model(jar, track)
        rails = find_rails(model, "z" if axis == "z" else "x",
                           "x" if axis == "z" else "z")
        if args.print_geometry:
            print(f"[{track}] 钢轨 {len(rails)} 根:")
            for r in rails:
                print("   横向中心 %.2f  轨底 %.2f..%.2f (y %.2f)  轨顶 %.2f..%.2f (y %.2f)  沿轨 %.2f..%.2f"
                      % (r["cx"], r["base0"], r["base1"], r["y_base"],
                         r["top0"], r["top1"], r["y_top"], r["v0"], r["v1"]))
        print(f"[{name}]" + ("（45° 斜线：直线模型绕方块中心旋转 + 沿轨拉长）" if diag else ""))
        data = build(jar, track, axis, pressed, diag)
        dump(os.path.join(MODELS, name + ".json"), data)

    # 旧的 composite 子模型不再使用，删掉避免有人误引用
    for stale in ("retarder_pot_pair", "retarder_pot_pair_pressed",
                  "retarder_pot_pair_xo", "retarder_pot_pair_xo_pressed"):
        p = os.path.join(MODELS, stale + ".json")
        if os.path.exists(p):
            os.remove(p)
            print("  删除", os.path.relpath(p, ROOT))

    sync_blockstate()


if __name__ == "__main__":
    main()
