#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""重绘 create_railway_engineering 的方块贴图为 32x32（保留 16px 视觉下的可读性）。

为什么是 32x32：
  Steam 'n' Rails 的贴图统计为 16x16:2029 / 32x32:725，32 是 Create 系附属的
  常见规格。我们的模型元素普遍只有 2~4 px 厚（制动梁、臂板、灯罩），16x16
  贴图贴到 3.6x1.4 的面上只剩几个像素，细节全部丢失；32 能让铆钉、门缝、
  磨损这些"铁路感"信息在近距离成立。

为什么不改 gen_assets.py：
  那个脚本会连带重写模型/blockstate，而 hump_signal 的模型是手工校准过 UV 的，
  重跑会被旧逻辑覆盖。这里只写 textures/ 下的 png，不碰任何 json。

像素规范：所有绘制落在 2px 网格上，Minecraft 的 mipmap 在 16px 距离下
不会产生灰边；噪声用 2x2 块而非逐像素，避免远景"沙沙"抖动。
"""
import os
import math
import random
from PIL import Image, ImageDraw

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..",
                    "src", "main", "resources", "assets", "create_railway_engineering", "textures")
random.seed(20261202)

S = 32

# 调色：冷灰钢 + 氧化铁 + 蓝灰机柜 + 橙红道岔漆。
IRON = (122, 128, 137)
IRON_D = (84, 89, 96)
IRON_L = (162, 169, 178)
RUST = (128, 80, 52)
RUST_D = (92, 54, 34)
RUST_L = (160, 105, 66)
CAB = (74, 84, 98)          # 蓝灰机柜（不用绿色系）
CAB_D = (50, 58, 70)
CAB_L = (106, 118, 134)
ORANGE = (186, 90, 38)
ORANGE_D = (138, 60, 24)
ORANGE_L = (214, 122, 66)
BLACK = (34, 36, 40)
BLACK_L = (60, 64, 70)
BRASS = (176, 136, 62)


def canvas(bg=None):
    return Image.new("RGBA", (S, S), (bg + (255,)) if bg else (0, 0, 0, 0))


def shade(c, d):
    return tuple(max(0, min(255, v + d)) for v in c)


def px(im, x, y, c):
    ImageDraw.Draw(im).point((x, y), fill=c + (255,))


def rect(im, x0, y0, x1, y1, c):
    ImageDraw.Draw(im).rectangle([x0, y0, x1, y1], fill=c + (255,))


def hline(im, x0, x1, y, c):
    ImageDraw.Draw(im).line([(x0, y), (x1, y)], fill=c + (255,))


def vline(im, x, y0, y1, c):
    ImageDraw.Draw(im).line([(x, y0), (x, y1)], fill=c + (255,))


def grain(im, amt=6, cell=2):
    """2x2 块的亮度扰动，模拟轧制钢板的各向异性。"""
    px_ = im.load()
    for y in range(0, im.height, cell):
        for x in range(0, im.width, cell):
            r, g, b, a = px_[x, y]
            if a == 0:
                continue
            d = random.randint(-amt, amt)
            c = (max(0, min(255, r + d)), max(0, min(255, g + d)),
                 max(0, min(255, b + d)), a)
            for dy in range(cell):
                for dx in range(cell):
                    if x + dx < im.width and y + dy < im.height:
                        px_[x + dx, y + dy] = c


def rivet(im, x, y, c_hi=IRON_L, c_lo=IRON_D):
    """2px 铆钉：左上高光、右下暗边，16px 下仍是一颗凸点。"""
    rect(im, x, y, x + 1, y + 1, c_hi)
    px(im, x, y, shade(c_hi, 14))
    px(im, x + 1, y + 1, c_lo)


# --------------------------------------------------------------- 钢板 / 锈
def tex_iron():
    """长料用的轧制钢板。四边可无缝平铺，横向焊缝每 32px(=2 格) 一道。"""
    im = canvas(IRON)
    # 竖向：宽窄相间的轧制纹，避免等距条纹的"百叶窗"感
    pattern = [IRON_D, shade(IRON_D, 10), shade(IRON, -4),
               shade(IRON, 4), shade(IRON, 12), shade(IRON, 6),
               shade(IRON, -2), shade(IRON_D, 18),
               shade(IRON_D, 6), shade(IRON, -6)]
    for y in range(S):
        for x in range(S):
            px(im, x, y, pattern[(x + (y // 16) * 3) % len(pattern)])
    # 钢板拼缝：横向暗线 + 上侧高光，平铺后每 2 格一道
    for y0 in (0, 16):
        hline(im, 0, S - 1, y0, shade(IRON_D, -12))
        hline(im, 0, S - 1, (y0 + 1) % S, shade(IRON, 10))
    # 零星锈点（位置随机但避开接缝行）
    for _ in range(5):
        x, y = random.randrange(2, 30), random.choice((6, 10, 22, 26))
        px(im, x, y, RUST_D)
    grain(im, 3)
    return im


CAP = (194, 198, 204)      # 车削侧面：中浅冷灰，别往白里推
CAP_D = (152, 157, 164)
CAP_T = (196, 199, 203)    # 拉丝顶面：拉丝不锈钢是浅灰，不是白
CAP_T_D = (160, 164, 169)


def _brush(i):
    """拉丝纹的列值哈希：确定、可复现，相邻列再做平滑用。"""
    return (math.sin(i * 12.9898) * 43758.5453) % 1.0


def tex_cap():
    """顶帽侧面：车削纹（竖向细密条纹）+ 圆柱明暗。

    顶帽是车出来的圆件，侧面不是轧制纹而是周向刀痕，所以在图上画成竖条；
    上下边缘压暗、中段提亮，方料才立得住，不会看成一块平板。
    """
    im = canvas(CAP)
    for x in range(S):
        v = int(round(9 * math.sin(2 * math.pi * x / 8.0)))
        base = shade(CAP, v)
        for y in range(S):
            k = 1.0 - abs(y - S * 0.40) / (S * 0.62)
            px(im, x, y, shade(base, int(round(16 * k - 8))))
    hline(im, 0, S - 1, S - 1, CAP_D)
    vline(im, 0, 0, S - 1, shade(CAP_D, -6))
    grain(im, 2)
    return im


def tex_cap_top():
    """顶帽顶面：拉丝不锈钢，车轮踏面正对的那一面。

    参考实物是一块细密纵向拉丝的浅灰钢板：整体中浅灰、条纹比底色暗一点点，
    没有镜面高光。上一版按"磨光镜面"做，进游戏被光照一打就糊成一块白板，
    所以这里把底色压到 200 以下，亮度差全部来自拉丝本身。
    """
    im = canvas(CAP_T)
    # 按列取拉丝值：三列加权平均，条纹才连成细长条而不是逐列噪点
    col = []
    for x in range(S):
        v = (_brush(x - 1) * 0.25 + _brush(x) * 0.5 + _brush(x + 1) * 0.25) - 0.5
        col.append(v)
    for x in range(S):
        # 每隔几列压一道深线：远看是拉丝的走向，近看才是一条条刀痕
        streak = -8 if x % 6 == 3 else 0
        for y in range(S):
            # 拉丝被抹开的断续感：纵向再叠一点极轻的随机
            j = (_brush(x * 31 + y * 7) - 0.5) * 2.4
            # 上沿略亮、下沿略暗，圆件顶面才有厚度
            grad = 3.0 * (0.5 - y / (S - 1.0))
            px(im, x, y, shade(CAP_T, int(round(col[x] * 22 + j + grad + streak))))
    # 四边压一圈暗边，边界收得住
    hline(im, 0, S - 1, S - 1, CAP_T_D)
    vline(im, 0, 0, S - 1, shade(CAP_T_D, 2))
    return im


def tex_rust():
    """锈蚀面。周期函数生成斑驳，四边严格连续；三色拉开对比才有锈的颗粒感。"""
    im = canvas(RUST)
    px_ = im.load()
    for y in range(S):
        for x in range(S):
            a = math.sin(2 * math.pi * x / 8.0) * math.cos(2 * math.pi * y / 16.0)
            b = math.sin(2 * math.pi * (x + y) / 32.0)
            c = math.sin(2 * math.pi * (x - 2 * y) / 16.0)
            v = a * 0.45 + b * 0.3 + c * 0.25
            if v > 0.5:
                col = (176, 118, 74)       # 新锈，偏橙
            elif v > 0.12:
                col = RUST_L
            elif v > -0.3:
                col = RUST
            elif v > -0.55:
                col = RUST_D
            else:
                col = (66, 40, 28)          # 锈坑
            px_[x, y] = col + (255,)
    grain(im, 4)
    return im


# --------------------------------------------------------------- 机柜 / 道岔漆
def tex_cabinet():
    im = canvas(CAB)
    # 面板分区：上 1/3 铭牌区，下 2/3 门板
    rect(im, 0, 0, S - 1, 9, CAB_D)
    hline(im, 0, S - 1, 10, shade(CAB_D, -10))
    hline(im, 0, S - 1, 11, CAB_L)
    # 铭牌
    rect(im, 6, 3, 25, 7, BRASS)
    rect(im, 7, 4, 24, 6, shade(BRASS, -18))
    for x in (9, 13, 17, 21):
        px(im, x, 5, shade(BRASS, -46))
    # 门板内框
    rect(im, 3, 14, 28, 28, shade(CAB, 4))
    rect(im, 4, 15, 27, 27, shade(CAB, 8))
    rect(im, 4, 15, 27, 15, CAB_L)
    rect(im, 4, 27, 27, 27, CAB_D)
    # 门缝 + 把手
    vline(im, 15, 16, 26, CAB_D)
    rect(im, 21, 19, 23, 23, IRON_L)
    px(im, 21, 21, IRON_D)
    # 四角铆钉
    for (x, y) in ((1, 1), (28, 1), (1, 28), (28, 28)):
        rivet(im, x, y, CAB_L, CAB_D)
    # 底部积灰
    hline(im, 0, S - 1, S - 1, shade(CAB_D, -6))
    grain(im, 4)
    return im


def tex_switch_paint():
    im = canvas(ORANGE)
    # 漆面分块（铸造机壳的两半）
    vline(im, 15, 0, S - 1, ORANGE_D)
    vline(im, 16, 0, S - 1, shade(ORANGE, 12))
    hline(im, 0, S - 1, 2, ORANGE_L)
    hline(im, 0, S - 1, S - 3, ORANGE_D)
    # 掉漆露钢
    for _ in range(7):
        x, y = random.randrange(2, S - 4, 2), random.randrange(4, S - 4, 2)
        rect(im, x, y, x + 1, y + 1, random.choice((IRON, IRON_D)))
    # 端部螺栓
    for (x, y) in ((2, 2), (27, 2), (2, 27), (27, 27)):
        rivet(im, x, y, shade(ORANGE_L, 10), ORANGE_D)
    grain(im, 5)
    return im


def tex_black():
    """黑漆铸件。纯黑在游戏里会糊成剪影，所以给冷灰高光和倒角。"""
    im = canvas((46, 49, 54))
    # 顶部与左侧倒角受光
    hline(im, 0, S - 1, 0, (76, 80, 86))
    hline(im, 0, S - 1, 1, (66, 70, 76))
    vline(im, 0, 2, S - 1, (62, 66, 72))
    # 右下背光
    hline(im, 0, S - 1, S - 1, (30, 32, 36))
    vline(im, S - 1, 2, S - 1, (32, 34, 38))
    # 斜向镜面反光
    for i in range(6, 22):
        d = abs(i - 14)
        if d < 7:
            px(im, i, 10 + i // 3, shade((46, 49, 54), max(0, 18 - d * 2)))
    for (x, y) in ((4, 25), (26, 6)):
        rivet(im, x, y, (84, 88, 94), (26, 28, 32))
    grain(im, 3)
    return im


# --------------------------------------------------------------- 灯
def tex_lamp(color, lit):
    """信号透镜：铸铁灯圈 + 玻璃 + 灯泡。lit 时有中心高光与光晕。"""
    im = canvas()
    d = ImageDraw.Draw(im)
    d.ellipse([0, 0, S - 1, S - 1], fill=shade(IRON_D, -8) + (255,))
    d.ellipse([2, 2, S - 3, S - 3], fill=(30, 32, 36, 255))
    d.ellipse([3, 3, S - 4, S - 4], fill=shade(color, -60) + (255,))
    if lit:
        d.ellipse([5, 5, S - 6, S - 6], fill=shade(color, -18) + (255,))
        d.ellipse([8, 8, S - 9, S - 9], fill=color + (255,))
        d.ellipse([11, 11, S - 12, S - 12], fill=shade(color, 34) + (255,))
        # 灯泡高光偏左上，符合 Create 的光照方向
        d.ellipse([12, 11, 16, 15], fill=(255, 255, 255, 255))
        px(im, 21, 21, shade(color, 60))
    else:
        # 熄灭时玻璃不是纯黑：仍能看到一点冷色反光，否则在夜里就是一个洞
        dark = tuple(max(18, int(v * 0.22)) for v in color)
        d.ellipse([8, 8, S - 9, S - 9], fill=dark + (255,))
        d.ellipse([10, 10, 15, 15], fill=shade(dark, 16) + (255,))
        hline(im, 9, 22, 9, shade(dark, 26))
    # 灯圈上的四颗压紧螺钉
    for (x, y) in ((14, 1), (1, 14), (29, 16), (16, 29)):
        px(im, x, y, shade(IRON_L, 10))
    return im


def tex_led(on, color=(96, 220, 120)):
    im = canvas()
    d = ImageDraw.Draw(im)
    d.ellipse([7, 7, S - 8, S - 8], fill=(26, 28, 26, 255))
    if on:
        d.ellipse([9, 9, S - 10, S - 10], fill=color + (255,))
        d.ellipse([12, 12, S - 13, S - 13], fill=shade(color, 40) + (255,))
        px(im, 14, 14, (255, 255, 255))
        # 外圈微弱辉光
        d.ellipse([6, 6, S - 7, S - 7], outline=tuple(int(v * 0.55) for v in color) + (255,))
    else:
        d.ellipse([9, 9, S - 10, S - 10], fill=shade(color, -150) + (255,))
    return im


# --------------------------------------------------------------- 臂板
def tex_arm(dark=False):
    """臂板正面。斜纹周期 16px，可无缝平铺；映射到 3.6x1.4 的面上约 45°。"""
    base = (150, 44, 40) if not dark else (58, 60, 64)
    line = (232, 226, 210) if not dark else (30, 32, 34)
    im = canvas(base)
    for y in range(S):
        for x in range(S):
            # x 方向 2 倍速，配合面被横向拉长 2.57 倍，视觉回到 45°
            if (x * 2 + y) % 16 < 6:
                px(im, x, y, line)
    grain(im, 4)
    return im


# --------------------------------------------------------------- 联锁面板
def tex_lever_panel():
    """联锁柜操作面板：底板 + 三根带球头的拨杆 + 上方铭牌。"""
    im = canvas((66, 74, 86))
    rect(im, 0, 0, S - 1, S - 1, (66, 74, 86))
    rect(im, 1, 1, S - 2, S - 2, (74, 84, 98))
    # 铭牌
    rect(im, 3, 2, 28, 5, BRASS)
    rect(im, 4, 3, 27, 4, shade(BRASS, -24))
    # 三列拨杆槽
    for cx, head in ((7, (196, 58, 50)), (16, (58, 104, 164)), (25, (196, 58, 50))):
        rect(im, cx - 3, 7, cx + 3, 28, (34, 38, 44))
        rect(im, cx - 2, 8, cx + 2, 27, (26, 28, 32))
        # 杆身
        vline(im, cx, 10, 23, (150, 156, 164))
        vline(im, cx + 1, 10, 23, (96, 100, 108))
        # 球头
        rect(im, cx - 2, 9, cx + 2, 13, head)
        px(im, cx - 1, 10, shade(head, 50))
        px(im, cx + 1, 12, shade(head, -40))
    # 四角螺钉
    for (x, y) in ((2, 2), (29, 2), (2, 29), (29, 29)):
        rivet(im, x, y, (120, 130, 146), (40, 46, 56))
    grain(im, 3)
    return im


# --------------------------------------------------------------- 纸质物品
def tex_waybill():
    im = canvas((228, 220, 198))
    d = ImageDraw.Draw(im)
    d.rectangle([0, 0, S - 1, S - 1], outline=(178, 168, 146, 255))
    # 表头红条 + 标题字块
    d.rectangle([2, 2, 29, 6], fill=(168, 46, 42, 255))
    for x in (5, 9, 13, 18, 22, 26):
        px(im, x, 4, (240, 232, 214))
    # 表格线
    for y in (9, 13, 17, 21, 25):
        d.line([(3, y), (28, y)], fill=(146, 148, 154, 255))
    for x in (3, 11, 20, 28):
        d.line([(x, 8), (x, 26)], fill=(166, 168, 174, 255))
    # 右下角红色印章
    d.ellipse([20, 20, 29, 28], outline=(180, 52, 46, 255))
    d.ellipse([22, 22, 27, 26], fill=(180, 52, 46, 255))
    grain(im, 3)
    return im


def tex_brake_shoe():
    """铁鞋（防溜）：楔形铁块 + 顶部提梁。侧视轮廓。"""
    im = canvas()
    d = ImageDraw.Draw(im)
    # 楔形本体
    d.polygon([(3, 29), (28, 29), (28, 20), (8, 12), (3, 12)], fill=IRON_D + (255,))
    d.polygon([(5, 27), (26, 27), (26, 21), (9, 14), (5, 14)], fill=IRON + (255,))
    # 踏面（与车轮接触的斜面）高光
    d.line([(8, 15), (26, 23)], fill=(158, 164, 172, 255), width=2)
    # 底部加厚
    d.rectangle([3, 25, 28, 29], fill=IRON_D + (255,))
    # 提梁
    d.rectangle([11, 4, 14, 12], fill=IRON_L + (255,))
    d.rectangle([11, 4, 22, 6], fill=IRON_L + (255,))
    d.line([(12, 4), (12, 12)], fill=(76, 80, 86, 255))
    # 锈迹
    for (x, y) in ((18, 26), (21, 25), (6, 20)):
        px(im, x, y, RUST_D)
    grain(im, 5)
    return im


TEXTURES = {
    "block/retarder_iron": tex_iron(),
    "block/retarder_rust": tex_rust(),
    "block/retarder_cap": tex_cap(),
    "block/retarder_cap_top": tex_cap_top(),
    "block/cabinet_paint": tex_cabinet(),
    "block/switch_paint": tex_switch_paint(),
    "block/signal_black": tex_black(),
    "block/lamp_dark": tex_lamp((60, 60, 60), False),
    "block/lamp_red": tex_lamp((214, 58, 52), True),
    "block/lamp_yellow": tex_lamp((234, 178, 44), True),
    "block/lamp_green": tex_lamp((86, 200, 116), True),
    # 调车信号机的蓝灯 / 月白灯：蓝灯禁止调车，月白灯准许越过
    "block/lamp_blue": tex_lamp((64, 118, 206), True),
    "block/lamp_moon": tex_lamp((206, 224, 238), True),
    "block/led_off": tex_led(False),
    "block/led_on": tex_led(True),
    "block/led_red": tex_led(True, (216, 74, 68)),
    "block/arm_red": tex_arm(False),
    "block/arm_dark": tex_arm(True),
    "block/lever_panel": tex_lever_panel(),
    "item/waybill": tex_waybill(),
    "item/brake_shoe": tex_brake_shoe(),
}


def main():
    for rel, im in TEXTURES.items():
        path = os.path.join(ROOT, rel.replace("/", os.sep) + ".png")
        os.makedirs(os.path.dirname(path), exist_ok=True)
        im.save(path)
        print("wrote", rel, im.size)


if __name__ == "__main__":
    main()
