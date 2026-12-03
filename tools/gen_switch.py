#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成转辙机组的模型与 blockstate（0.2.6 起转辙机是多方块设备）。

只负责 `switch_machine` / `switch_rod` / `switch_detector` 三个方块，
不碰其它资源，所以可以单独重跑。

尺寸依据（1 格 = 1.7 m）：
- 主机：ZD6 型转辙机 1.4 x 0.7 x 0.8 m，压到 16 x 5.8 x 10 px；
- 动作杆：两根尖轨之间的连接杆，横向动程约 150 mm ≈ 1.5 px；
- 密贴检查器：杆件末端的小铁盒，顶面一颗三色表示灯。
"""
import json, os

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "src", "main", "resources")
ASSETS = os.path.join(ROOT, "assets", "create_railway_engineering")

FACING = [("north", 0), ("east", 90), ("south", 180), ("west", 270)]


def cube(frm, to, tex, faces="nsewud", uv=None, shade=True, lens=False):
    m = {"north": "n", "south": "s", "east": "e", "west": "w", "up": "u", "down": "d"}
    x0, y0, z0 = frm
    x1, y1, z1 = to
    el = {"from": [x0, y0, z0], "to": [x1, y1, z1], "faces": {}}
    dflt = {
        "north": (x0, 16 - y1, x1, 16 - y0),
        "south": (16 - x1, 16 - y1, 16 - x0, 16 - y0),
        "east": (16 - z1, 16 - y1, 16 - z0, 16 - y0),
        "west": (z0, 16 - y1, z1, 16 - y0),
        "up": (x0, z0, x1, z1),
        "down": (x0, 16 - z1, x1, 16 - z0),
    }
    # 灯面：按自己的长宽取贴图正中一块。写死 0..16 会把圆形灯罩压成横条。
    lw = {"north": x1 - x0, "south": x1 - x0, "east": z1 - z0, "west": z1 - z0,
          "up": x1 - x0, "down": x1 - x0}
    lh = {"north": y1 - y0, "south": y1 - y0, "east": y1 - y0, "west": y1 - y0,
          "up": z1 - z0, "down": z1 - z0}
    for name in ("north", "south", "east", "west", "up", "down"):
        if m[name] not in faces:
            continue
        if lens:
            w, h = lw[name], lh[name]
            u = [8 - w / 2, 8 - h / 2, 8 + w / 2, 8 + h / 2]
        else:
            u = list(uv if uv else dflt[name])
        f = {"uv": u, "texture": tex}
        if not shade:
            f["shade"] = False
        el["faces"][name] = f
    return el


def model(texmap, elements):
    # 轨道件都很薄，开着 AO 会把枕木之间的缝隙压成黑块，整组看起来像一块平板。
    return {"parent": "block/block", "ambientocclusion": False,
            "render_type": "minecraft:cutout",
            "textures": texmap, "elements": elements}


TEX = {
    "particle": "create_railway_engineering:block/cabinet_paint",
    "paint": "create_railway_engineering:block/cabinet_paint",
    "iron": "create_railway_engineering:block/switch_iron",
    "rust": "create_railway_engineering:block/switch_iron",
    "rail": "create_railway_engineering:block/switch_rail",
    "rail_top": "create_railway_engineering:block/switch_rail_top",
    "tie": "create_railway_engineering:block/switch_tie",
    "bed": "create_railway_engineering:block/switch_bed",
}


# ------------------------------------------------------------------ 主机
def machine_body(thrown, lamp):
    """thrown=True 时左右两个连杆头互换高度，表示动作杆已经扳到另一侧。"""
    hi, lo = (3.4, 2.2) if thrown else (2.2, 3.4)
    els = [
        cube((1, 0, 3), (15, 1.2, 13), "#rust", "nsewu"),                 # 底座
        cube((2, 1.2, 4), (14, 4.7, 12), "#paint", "nsewu"),              # 机箱
        cube((1.6, 4.7, 3.6), (14.4, 5.8, 12.4), "#paint", "nsewu"),      # 顶盖
        cube((14, hi, 7), (16, hi + 1.0, 9), "#iron", "nsew"),            # 东侧连杆头
        cube((0, lo, 7), (2, lo + 1.0, 9), "#iron", "nsew"),              # 西侧连杆头
    ]
    if lamp:
        els.append(cube((2.6, 5.8, 4.6), (4.8, 6.5, 6.8), "#lamp", "nsewu",
                        lens=True, shade=False))
    return els


def machine(thrown, lamp=None):
    tex = dict(TEX)
    if lamp:
        tex["lamp"] = "create_railway_engineering:block/lamp_" + lamp
    return model(tex, machine_body(thrown, lamp is not None))


# ------------------------------------------------------------------ 动作杆
def rod(offset):
    """两根支座 + 一根横移 offset 像素的动作杆；杆沿 Z 铺满，接得住前后两节。"""
    x0 = 6.5 + offset
    x1 = 9.5 + offset
    els = [
        cube((4, 0, 2), (12, 1.0, 4), "#iron", "nsewu"),                  # 支座
        cube((4, 0, 12), (12, 1.0, 14), "#iron", "nsewu"),
        cube((x0, 1.0, 0), (x1, 2.5, 16), "#rust", "nsew"),               # 动作杆
        cube((x0 - 1.0, 1.0, 0), (x1 + 1.0, 2.9, 1.6), "#iron", "nsew"),  # 前端连接板
        cube((x0 - 1.0, 1.0, 14.4), (x1 + 1.0, 2.9, 16), "#iron", "nsew"),
    ]
    return model(TEX, els)


# ------------------------------------------------------------------ 密贴检查器
def detector(lamp):
    tex = dict(TEX)
    tex["lamp"] = "create_railway_engineering:block/lamp_" + lamp
    els = [
        cube((3, 0, 3), (13, 4.2, 13), "#paint", "nsewu"),
        cube((3.4, 4.2, 3.4), (12.6, 5.0, 12.6), "#iron", "nsewu"),
        cube((6.4, 5.0, 6.4), (9.6, 5.7, 9.6), "#lamp", "nsewu",
             lens=True, shade=False),
        cube((12.8, 1.4, 5.2), (13.2, 3.6, 11.2), "#iron", "nsew"),       # 侧面检查窗
        cube((3, 0, 3), (4, 0.8, 4), "#iron", "nsew"),
        cube((12, 0, 12), (13, 0.8, 13), "#iron", "nsew"),
    ]
    return model(tex, els)


# ------------------------------------------------------------------ 道岔（三格一套）
#
# 尺寸直接照抄 Create 的直轨模型 create:block/track/z_ortho（我用 javap 反查过
# TrackModel.getQuads，除了上坡/斜向的顶点微调之外没有任何缩放，模型就是 1:1 渲染）。
# 它的真实坐标是：
#
#   床板 x -13.95..29.95（2.75 格宽，两侧各探出 0.87 格到邻格）
#   两条钢轨轨底 -9.55..-5.35 与 21.35..25.55，轨距中心相距 30.9 px ≈ 1.93 格
#   轨底 y=1.09375，轨面 y=5.54375；枕木面 y=2.14375
#
# 0.5.2 及以前我是按“一格宽、轨距 8 px”画的，比 Create 窄了近四倍，
# 所以道岔铺在正线上时和两边的列车轨道完全接不上（2026-12-02 截图）。
BED_X0 = -13.95         # 床板左端
BED_X1 = 29.95          # 床板右端
RAIL_L = (-9.55, -5.35)     # 左基本轨（轨底外沿）
RAIL_R = (21.35, 25.55)     # 右基本轨
RAIL_FOOT = 1.09375     # 轨底
RAIL_TOP = 5.54375      # 轨面
TIE_TOP = 2.14375       # 枕木面（钢轨轨腰以下埋在枕木里）
TIE_BOTTOM = -1.0       # 沉到方块底以下，嵌进下方方块，看不见
TIE_Z = (2.0, 10.0)     # 每格两根，与 Create 的 z 位置一致，接缝处间距连续
TIP_GAP = 0.2           # 尖轨与基本轨的离缝
TIP_W = 1.2             # 尖轨宽


def local_uv(face, frm, to):
    """按元素自身尺寸取 UV。

    不能用世界坐标投影：床板横跨 -13.95..29.95，投影出来是负的 UV，
    会采到图集里相邻的贴图（屏幕上就是一片错位色块）。
    """
    x0, y0, z0 = frm
    x1, y1, z1 = to
    w, h, d = abs(x1 - x0), abs(y1 - y0), abs(z1 - z0)
    if face in ("north", "south"):
        return [0, 0, w, h]
    if face in ("east", "west"):
        return [0, 0, d, h]
    return [0, 0, w, d]


def bar(frm, to, tex, top_tex=None):
    """一根方料，六面按自身尺寸取纹理；顶面可单独换图（钢轨顶面是亮银）。"""
    faces = {}
    for name in ("north", "south", "east", "west", "up", "down"):
        faces[name] = {"uv": local_uv(name, frm, to),
                       "texture": top_tex if (name in ("up", "down") and top_tex) else tex}
    return {"from": list(frm), "to": list(to), "faces": faces}


def wide_bar(frm, to, tex, chunk=15.0):
    """横向很长的料（枕木、连接杆）切成若干段。

    单张贴图只有 16 px 宽，一段超过 16 px 就得把同一块图重复铺，
    切段之后每段各取一次，看着还是连续的木纹/铁料。
    """
    x0, y0, z0 = frm
    x1, y1, z1 = to
    span = x1 - x0
    n = max(1, int((span + chunk - 1) // chunk))
    step = span / n
    return [bar((x0 + i * step, y0, z0), (x0 + (i + 1) * step, y1, z1), tex)
            for i in range(n)]


def base_track():
    """床板 + 两条基本轨。三格都用它打底，接缝处对得上。

    床板是平的整块板（枕木画在贴图上），钢轨下半截埋在里面；
    以前用独立枕木，两块枕木之间的缝会露出轨腰，看着像悬空的铁皮。
    """
    els = []
    seg = (BED_X1 - BED_X0) / 3.0
    for i in range(3):
        x = BED_X0 + i * seg
        els.append(bar((x, TIE_BOTTOM, 0.0), (x + seg, TIE_TOP, 16.0),
                       "#tie", top_tex="#bed"))
    for x0, x1 in (RAIL_L, RAIL_R):
        # 工字型截面：轨底宽、轨腰收窄、轨头再放宽。照 Create 的三段尺寸，
        # 一整块方料贴上去不像钢轨，像拦在轨道上的水泥条。
        els.append(bar((x0, RAIL_FOOT, 0.0), (x1, RAIL_FOOT + 0.05, 16.0), "#rail_top"))
        els.append(bar((x0 + 0.55, RAIL_FOOT + 0.05, 0.0),
                       (x1 - 0.55, RAIL_TOP - 0.05, 16.0), "#rail"))
        els.append(bar((x0 + 0.05, RAIL_TOP - 0.05, 0.0),
                       (x1 - 0.05, RAIL_TOP, 16.0), "#rail_top"))
    return els


def turnout_part(part, kind):
    """part: tip / heel / frog；kind: normal / moving / reverse。

    两根尖轨由连接杆刚性连成一体，扳动时整体横移一个动程（按 2 px 画，
    凑近能看出两根铁条一起挪了位置）：定位时贴左基本轨，反位时贴右基本轨。
    """
    dx = {"normal": 0.0, "moving": 1.0, "reverse": 2.0}[kind]
    # 底轨由 Create 的 z_ortho / x_ortho 提供（见 gen_turnout），这里只画尖轨与辙叉。
    els = []

    # 尖轨：紧贴基本轨内侧，不是飘在轨道中间
    lx = RAIL_L[1] + TIP_GAP
    rx = RAIL_R[0] - TIP_GAP - TIP_W

    if part == "frog":
        # 辙叉：两条斜轨在格内交叉成 X，用阶梯近似（一格 16 px 摆不下 30 px 的直线斜轨）
        # 台阶要细：一阶 1.33 px 长、2.4 px 宽，相邻两阶重叠 1 px，
        # 拼出来才是斜的一整条，而不是一堵块墙（第一版 9 阶太粗，像码了一排砖）
        steps = 12
        seg = 16.0 / steps
        dx = (RAIL_R[0] - RAIL_L[1]) / steps
        for i in range(steps):
            z0 = i * seg
            z1 = min(16.0, z0 + seg + 1.2)
            xa = RAIL_L[1] + i * dx
            els.append(bar((xa, RAIL_FOOT + 0.5, z0),
                           (xa + 3.6, RAIL_TOP - 0.04, z1), "#rail"))
            xb = RAIL_L[1] + (steps - 1 - i) * dx
            els.append(bar((xb, RAIL_FOOT + 0.52, z0),
                           (xb + 3.6, RAIL_TOP - 0.02, z1), "#rail"))
        return els

    # 尖端格只画前 8 px，跟端格画满一格
    tip_len = 8.0 if part == "tip" else 16.0
    els.append(bar((lx + dx, RAIL_FOOT + 0.5, 0.0),
                   (lx + TIP_W + dx, RAIL_TOP - 0.04, tip_len), "#rail", top_tex="#rail_top"))
    els.append(bar((rx + dx, RAIL_FOOT + 0.5, 0.0),
                   (rx + TIP_W + dx, RAIL_TOP - 0.04, tip_len), "#rail", top_tex="#rail_top"))

    if part == "tip":
        # 尖端再收细一段，看得出“尖”
        els.append(bar((lx + 0.35 + dx, RAIL_FOOT + 0.5, 0.0),
                       (lx + TIP_W - 0.35 + dx, RAIL_TOP - 0.04, 6.0), "#rail", top_tex="#rail_top"))
        els.append(bar((rx + 0.35 + dx, RAIL_FOOT + 0.5, 0.0),
                       (rx + TIP_W - 0.35 + dx, RAIL_TOP - 0.04, 6.0), "#rail", top_tex="#rail_top"))
    else:
        # 连接杆：三根横跨轨距，架在枕木面上、轨腰高度，扳动时整体跟着尖轨横移
        for z in (2.4, 7.6, 12.8):
            els.extend(wide_bar((lx - 1.0 + dx, 2.4, z),
                                (rx + TIP_W + 1.0 + dx, 3.4, z + 0.8), "#rust"))
        # 跟端间隔铁
        els.extend(wide_bar((lx - 0.4 + dx, RAIL_FOOT + 0.4, 14.2),
                            (rx + TIP_W + 0.4 + dx, RAIL_TOP - 0.04, 16.0), "#iron"))
    return els


PHASE_FILES = (("normal", "normal"), ("to_reverse", "moving"),
               ("reverse", "reverse"), ("to_normal", "moving"), ("fault", "moving"))
SHAPES = ("none", "zo", "xo", "pd", "nd", "an", "as", "ae", "aw",
          "tn", "ts", "te", "tw", "cr_o", "cr_d", "cr_pdx", "cr_pdz", "cr_ndx", "cr_ndz")


def gen_turnout():
    # 底轨直接用 Create 的直轨模型：标准 32×32 贴图、真实枕木与工字轨，不再自绘。
    # 尖轨/辙叉作为第二个 child 叠在上面（neoforge:composite），
    # 于是道岔的外观与普通轨道完全一致，只有岔尖部分是本模组的。
    tex = dict(TEX)

    for part in ("tip", "heel", "frog"):
        for kind in ("normal", "moving", "reverse"):
            dump("models/block/switch_part_%s_%s.json" % (part, kind),
                 model(tex, turnout_part(part, kind)))

    # 每个 shape 用对应的 Create 直轨模型（沿 z / 沿 x），不靠 y 旋转：
    # x_ortho 的轨底高度和 z_ortho 差 0.0625，旋转会错位，Create 自己也是两套模型。
    for part in ("tip", "heel", "frog"):
        for kind in ("normal", "moving", "reverse"):
            for axis, base in (("zo", "z_ortho"), ("xo", "x_ortho")):
                dump("models/block/switch_track_%s_%s_%s.json" % (part, kind, axis), {
                    "loader": "neoforge:composite",
                    "render_type": "minecraft:cutout",
                    "children": {
                        "base": {"parent": "create:block/track/" + base},
                        "part": {"parent": "create_railway_engineering:block/switch_part_%s_%s" % (part, kind)},
                    },
                })

    # 380 个变体 × 3 个方块：shape × turn × waterlogged × phase 全枚举。
    # 关键：Create 的 TrackBlock 里那个布尔属性字段名是 HAS_BE，序列化名却是 "turn"，
    # blockstate 键里必须写 turn，写 has_be 会整批解析失败（紫黑 missingno）。
    for part in ("tip", "heel", "frog"):
        variants = {}
        for shape in SHAPES:
            axis = "xo" if shape == "xo" else "zo"
            for water in ("false", "true"):
                for turn in ("false", "true"):
                    for phase, kind in PHASE_FILES:
                        key = "shape=%s,waterlogged=%s,turn=%s,phase=%s" % (
                            shape, water, turn, phase)
                        variants[key] = {
                            "model": "create_railway_engineering:block/switch_track_%s_%s_%s" % (part, kind, axis)
                        }
        dump("blockstates/switch_track%s.json" % ("" if part == "heel" else "_" + part),
             {"variants": variants})


def retarder_pair(pressed):
    """一对外侧减速顶，尺寸按《中国铁路减速顶与调速技术》(2012) 取值。

    Create 直轨换算基准：轨距 1.93 格 ≈ 1435 mm，故 1 px(1/16 格) ≈ 46 mm。
    书中的关键要求（第八章）：
      · 帽头边缘与轨头侧面的间隙：外侧安装 1~4 mm  → 0.03~0.09 px，视觉上就是贴住
      · 安装高度 = 帽头最高点到轨面中心的距离，通过调整垫增减
      · 壳体底部与道砟间隙 > 15 mm
      · 双头螺栓穿过轨腰安装孔固定，壳体带翅状挡块防脱线
    尺寸（左轨轨头 x -9.55~-5.35、轨面 y 5.54375、枕木面 2.14375）：
      帽头 φ120 mm = 2.60 px，高出轨面 58 mm = 1.25 px
      缸体 φ100 mm = 2.16 px
      帽头内缘 -9.60（离轨头 0.05 px ≈ 2.3 mm）
    """
    dy = -1.0 if pressed else 0.0
    els = []
    for mirror in (False, True):
        def mx(a, b):
            return (16 - b, 16 - a) if mirror else (a, b)

        # 埋入道砟的下部（含调整垫），离道砟留缝
        x0, x1 = mx(-12.50, -9.90)
        els.append(bar((x0, 1.20, 6.75), (x1, 2.20, 9.25), "#pot_rust"))
        # 壳体：开口抱住油缸的铸件
        x0, x1 = mx(-12.60, -9.65)
        els.append(bar((x0, 2.20, 6.55), (x1, 4.60, 9.45), "#pot_iron"))
        # 壳体顶部法兰
        x0, x1 = mx(-12.35, -9.85)
        els.append(bar((x0, 4.60, 6.65), (x1, 4.90, 9.35), "#pot_rust"))
        # 侧面压力阀凸台（对应图 3-11 侧向突出的阀体）
        x0, x1 = mx(-12.95, -12.45)
        els.append(bar((x0, 3.30, 7.50), (x1, 3.90, 8.50), "#pot_rust"))
        # 安装臂：伸到轨腰，用双头螺栓固定（轨腰在轨头下方，不碰轨头）
        x0, x1 = mx(-9.85, -8.40)
        els.append(bar((x0, 3.30, 7.40), (x1, 3.70, 8.60), "#pot_rust"))
        x0, x1 = mx(-8.95, -8.45)
        els.append(bar((x0, 3.70, 7.55), (x1, 3.95, 8.45), "#pot_iron"))
        # 滑动油缸：从壳体中伸出的细缸，压下时缩回
        x0, x1 = mx(-11.98, -9.82)
        els.append(bar((x0, 4.90, 6.95), (x1, 6.29 + dy, 9.05), "#pot_iron"))
        # 蘑菇形帽头：两层收口，边缘贴住轨头侧面。
        # 顶帽是磨光的车削件，正对车轮踏面这一面要用亮银，不能跟着壳体用铸铁色；
        # 顶面单独一张"镜面"贴图，侧面是车削纹，两层上表面都换，压下去才有金属反光。
        x0, x1 = mx(-12.20, -9.60)
        els.append(bar((x0, 6.29 + dy, 6.75), (x1, 6.53 + dy, 9.25), "#cap", "#cap_top"))
        x0, x1 = mx(-12.10, -9.70)
        els.append(bar((x0, 6.53 + dy, 6.85), (x1, 6.79 + dy, 9.15), "#cap", "#cap_top"))
    return els


# Create 6 每种 TrackShape 用的模型与 y 旋转，从 assets/create/blockstates/track.json 抄下来。
# 减速顶轨道铺曲线时由 TrackPaver 直接套这些方块的 shape 值，所以这里必须一一对上，
# 对不上就是紫黑方块或者轨道看着接上了、图里其实是断的。
SHAPE_MODELS = {
    "pd": ("create:block/track/diag", None),
    "nd": ("create:block/track/diag_2", None),
    "as": ("create:block/track/ascending", None),
    "aw": ("create:block/track/ascending", 90),
    "an": ("create:block/track/ascending", 180),
    "ae": ("create:block/track/ascending", 270),
    "ts": ("create:block/track/teleport", None),
    "tw": ("create:block/track/teleport", 90),
    "tn": ("create:block/track/teleport", 180),
    "te": ("create:block/track/teleport", 270),
    "cr_o": ("create:block/track/cross_ortho", None),
    "cr_d": ("create:block/track/cross_diag", None),
    "cr_pdx": ("create:block/track/cross_d1_xo", None),
    "cr_pdz": ("create:block/track/cross_d1_zo", None),
    "cr_ndx": ("create:block/track/cross_d2_xo", None),
    "cr_ndz": ("create:block/track/cross_d2_zo", None),
}


def gen_retarder_track():
    """带一对减速顶的直轨：底轨复用 Create 模型，只叠一对减速顶。"""
    tex = {
        "particle": "create_railway_engineering:block/retarder_iron",
        "pot_iron": "create_railway_engineering:block/retarder_iron",
        "pot_rust": "create_railway_engineering:block/retarder_rust",
        # 顶帽：侧面车削纹，顶面磨光镜面（车轮踏面对着的那一面）
        "cap": "create_railway_engineering:block/retarder_cap",
        "cap_top": "create_railway_engineering:block/retarder_cap_top",
    }
    for pressed, name in ((False, "retarder_pot_pair"), (True, "retarder_pot_pair_pressed")):
        dump("models/block/%s.json" % name, model(tex, retarder_pair(pressed)))

    # shape 属性由 Create 的 TrackShape 决定，共 19 个值，blockstate 必须列全，
    # 否则资源加载时刷一堆 missing model。
    # 只有 zo / xo（直股）叠一对减速顶；曲线、坡道、交叉、传送门段铺得出模型但没有顶
    # —— 真实编组场的制动位也只在直股上。
    variants = {}
    for shape in SHAPES:
        for water in ("false", "true"):
            for turn in ("false", "true"):
                for pressed in ("false", "true"):
                    if shape in ("zo", "xo"):
                        suffix = "_pressed" if pressed == "true" else ""
                        entry = {"model": "create_railway_engineering:block/retarder_track_%s%s" % (shape, suffix)}
                    elif shape == "none":
                        entry = {"model": "minecraft:block/air"}
                    else:
                        base_model, y = SHAPE_MODELS[shape]
                        entry = {"model": base_model}
                        if y is not None:
                            entry["y"] = y
                    # mounted 只影响"能不能用扳手拆顶"，与模型无关，两个取值共用一个模型
                    for mounted in ("false", "true"):
                        variants["shape=%s,waterlogged=%s,turn=%s,pressed=%s,mounted=%s" % (
                            shape, water, turn, pressed, mounted)] = entry
    dump("blockstates/retarder_track.json", {"variants": variants})

    # composite 外壳：底轨 z_ortho / x_ortho + 一对减速顶
    for axis in ("zo", "xo"):
        for pressed in (False, True):
            suffix = "_pressed" if pressed else ""
            dump("models/block/retarder_track_%s%s.json" % (axis, suffix), {
                "loader": "neoforge:composite",
                "render_type": "minecraft:cutout",
                "children": {
                    "base": {"parent": "create:block/track/%s_ortho" % ("x" if axis == "xo" else "z")},
                    "pot": {"parent": "create_railway_engineering:block/retarder_pot_pair%s" % suffix},
                },
            })


# ------------------------------------------------------------------ 输出
def dump(rel, obj):
    p = os.path.join(ASSETS, rel)
    os.makedirs(os.path.dirname(p), exist_ok=True)
    with open(p, "w", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False, indent=2)


def facing_variants(mapping):
    out = {}
    for prop, m in mapping:
        for facing, y in FACING:
            key = "facing=%s,%s" % (facing, prop) if prop else "facing=" + facing
            entry = {"model": m}
            if y:
                entry["y"] = y
            out[key] = entry
    return {"variants": out}


PHASES = ("normal", "to_reverse", "reverse", "to_normal", "fault")


def gen():
    # 主机：正常 = 绿表示，反位 = 红表示，转换中 = 黄表示，故障 = 灭灯
    dump("models/block/switch_machine.json", machine(False))
    dump("models/block/switch_machine_normal.json", machine(False, "green"))
    dump("models/block/switch_machine_reverse.json", machine(True, "red"))
    dump("models/block/switch_machine_moving.json", machine(False, "yellow"))
    dump("models/block/switch_machine_fault.json", machine(False, None))
    dump("blockstates/switch_machine.json", facing_variants([
        ("phase=normal", "create_railway_engineering:block/switch_machine_normal"),
        ("phase=to_reverse", "create_railway_engineering:block/switch_machine_moving"),
        ("phase=reverse", "create_railway_engineering:block/switch_machine_reverse"),
        ("phase=to_normal", "create_railway_engineering:block/switch_machine_moving"),
        ("phase=fault", "create_railway_engineering:block/switch_machine_fault"),
    ]))

    # 动作杆：横向 0 / 1.5 / 0.75 px
    dump("models/block/switch_rod_normal.json", rod(0.0))
    dump("models/block/switch_rod_reverse.json", rod(1.5))
    dump("models/block/switch_rod_moving.json", rod(0.75))
    dump("blockstates/switch_rod.json", facing_variants([
        ("phase=normal", "create_railway_engineering:block/switch_rod_normal"),
        ("phase=to_reverse", "create_railway_engineering:block/switch_rod_moving"),
        ("phase=reverse", "create_railway_engineering:block/switch_rod_reverse"),
        ("phase=to_normal", "create_railway_engineering:block/switch_rod_moving"),
        ("phase=fault", "create_railway_engineering:block/switch_rod_normal"),
    ]))

    # 检查器：绿 = 定位表示，红 = 反位表示，黄 = 转换中，灭 = 无表示（挤岔）
    dump("models/block/switch_detector_normal.json", detector("green"))
    dump("models/block/switch_detector_reverse.json", detector("red"))
    dump("models/block/switch_detector_moving.json", detector("yellow"))
    dump("models/block/switch_detector_fault.json", detector("dark"))
    dump("blockstates/switch_detector.json", facing_variants([
        ("phase=normal", "create_railway_engineering:block/switch_detector_normal"),
        ("phase=to_reverse", "create_railway_engineering:block/switch_detector_moving"),
        ("phase=reverse", "create_railway_engineering:block/switch_detector_reverse"),
        ("phase=to_normal", "create_railway_engineering:block/switch_detector_moving"),
        ("phase=fault", "create_railway_engineering:block/switch_detector_fault"),
    ]))

    # 道岔：三格一套（尖端 / 跟端 / 辙叉），每格三种尖轨位置
    gen_turnout()
    gen_retarder_track()


if __name__ == "__main__":
    gen()
    print("switch assets ->", ASSETS)
