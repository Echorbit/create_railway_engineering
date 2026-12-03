#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Repaint create_railway_engineering's block textures at 32x32 (keeps them readable at the
16 px scale).

Why 32x32:
  Steam 'n' Rails' texture census is 16x16:2029 / 32x32:725, so 32 is the usual size for
  Create add-ons. Our model elements are often only 2..4 px thick (brake beams, arms, lamp
  housings), and a 16x16 texture stretched over a 3.6x1.4 face leaves a handful of pixels, so
  every detail is lost; 32 lets rivets, seams and wear -- the things that make it read as
  railway equipment -- survive at close range.

Why not extend gen_assets.py:
  that script rewrites models and blockstates too, and hump_signal's model has hand-tuned uv
  that rerunning would overwrite with the old logic. This writes only the png files under
  textures/ and touches no json at all.

Pixel rules: every stroke lands on a 2 px grid so Minecraft's mipmap does not produce grey
edges at 16 px; noise uses 2x2 blocks rather than per-pixel, avoiding distant shimmer.
"""
import os
import math
import random
from PIL import Image, ImageDraw

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..",
                    "src", "main", "resources", "assets", "create_railway_engineering", "textures")
random.seed(20261202)

S = 32

# Palette: cold grey steel + iron oxide + blue-grey cabinets + orange-red switch paint.
IRON = (122, 128, 137)
IRON_D = (84, 89, 96)
IRON_L = (162, 169, 178)
RUST = (128, 80, 52)
RUST_D = (92, 54, 34)
RUST_L = (160, 105, 66)
CAB = (74, 84, 98)          # blue-grey cabinet (never a green family)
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
    """Brightness jitter in 2x2 blocks, imitating the anisotropy of rolled steel plate."""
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
    """A 2 px rivet: highlight top-left, dark edge bottom-right; still a bump at 16 px."""
    rect(im, x, y, x + 1, y + 1, c_hi)
    px(im, x, y, shade(c_hi, 14))
    px(im, x + 1, y + 1, c_lo)


# --------------------------------------------------------------- steel plate / rust
def tex_iron():
    """Rolled steel plate for long members. Tiles seamlessly on all four edges, with a
    transverse weld seam every 32 px (= 2 blocks)."""
    im = canvas(IRON)
    # Vertical: alternating wide and narrow rolling marks, so the stripes never read as
    # evenly spaced blinds
    pattern = [IRON_D, shade(IRON_D, 10), shade(IRON, -4),
               shade(IRON, 4), shade(IRON, 12), shade(IRON, 6),
               shade(IRON, -2), shade(IRON_D, 18),
               shade(IRON_D, 6), shade(IRON, -6)]
    for y in range(S):
        for x in range(S):
            px(im, x, y, pattern[(x + (y // 16) * 3) % len(pattern)])
    # Plate seams: a dark line with a highlight above, one every 2 blocks once tiled
    for y0 in (0, 16):
        hline(im, 0, S - 1, y0, shade(IRON_D, -12))
        hline(im, 0, S - 1, (y0 + 1) % S, shade(IRON, 10))
    # Scattered rust spots (random, but clear of the seam rows)
    for _ in range(5):
        x, y = random.randrange(2, 30), random.choice((6, 10, 22, 26))
        px(im, x, y, RUST_D)
    grain(im, 3)
    return im


CAP = (194, 198, 204)      # turned side: medium light cold grey, do not push it to white
CAP_D = (152, 157, 164)
CAP_T = (196, 199, 203)    # brushed face: brushed stainless is light grey, not white
CAP_T_D = (160, 164, 169)


def _brush(i):
    """Column hash for the brushed pattern: deterministic, reproducible, smoothed across
    neighbouring columns."""
    return (math.sin(i * 12.9898) * 43758.5453) % 1.0


def tex_cap():
    """Cap side: turning marks (fine vertical stripes) plus cylindrical shading.

    The cap is a turned round part, so its side shows circumferential tool marks rather than
    rolling marks; they are drawn as vertical stripes here. The top and bottom edges are
    darkened and the middle lifted, otherwise the block reads as a flat plate.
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
    """Cap face: brushed stainless, the surface the wheel tread meets.

    The reference is a fine longitudinally brushed light grey plate: light grey overall,
    stripes slightly darker than the base, no specular highlight. An earlier version aimed
    for a polished mirror and turned into a white slab the moment lighting hit it, so the
    base is held below 200 here and all the contrast comes from the brushing itself.
    """
    im = canvas(CAP_T)
    # Brush values per column: a weighted average of three columns, so stripes form long thin
    # bands instead of per-column noise
    col = []
    for x in range(S):
        v = (_brush(x - 1) * 0.25 + _brush(x) * 0.5 + _brush(x + 1) * 0.25) - 0.5
        col.append(v)
    for x in range(S):
        # A darker line every few columns: reads as the brushing direction from afar, as
        # individual tool marks up close
        streak = -8 if x % 6 == 3 else 0
        for y in range(S):
            # The broken-up look of smeared brushing: a very light vertical jitter on top
            j = (_brush(x * 31 + y * 7) - 0.5) * 2.4
            # Slightly brighter at the top edge and darker at the bottom, so the round part
            # reads as having thickness
            grad = 3.0 * (0.5 - y / (S - 1.0))
            px(im, x, y, shade(CAP_T, int(round(col[x] * 22 + j + grad + streak))))
    # A dark edging on all four sides keeps the boundary tight
    hline(im, 0, S - 1, S - 1, CAP_T_D)
    vline(im, 0, 0, S - 1, shade(CAP_T_D, 2))
    return im


def tex_rust():
    """Rusted face. Periodic functions give the mottling and the edges stay continuous; the
    three tones only get their graininess from the contrast."""
    im = canvas(RUST)
    px_ = im.load()
    for y in range(S):
        for x in range(S):
            a = math.sin(2 * math.pi * x / 8.0) * math.cos(2 * math.pi * y / 16.0)
            b = math.sin(2 * math.pi * (x + y) / 32.0)
            c = math.sin(2 * math.pi * (x - 2 * y) / 16.0)
            v = a * 0.45 + b * 0.3 + c * 0.25
            if v > 0.5:
                col = (176, 118, 74)       # fresh rust, on the orange side
            elif v > 0.12:
                col = RUST_L
            elif v > -0.3:
                col = RUST
            elif v > -0.55:
                col = RUST_D
            else:
                col = (66, 40, 28)          # rust pit
            px_[x, y] = col + (255,)
    grain(im, 4)
    return im


# --------------------------------------------------------------- cabinet / switch paint
def tex_cabinet():
    im = canvas(CAB)
    # Panel split: the top third is the nameplate, the bottom two thirds the door
    rect(im, 0, 0, S - 1, 9, CAB_D)
    hline(im, 0, S - 1, 10, shade(CAB_D, -10))
    hline(im, 0, S - 1, 11, CAB_L)
    # Nameplate
    rect(im, 6, 3, 25, 7, BRASS)
    rect(im, 7, 4, 24, 6, shade(BRASS, -18))
    for x in (9, 13, 17, 21):
        px(im, x, 5, shade(BRASS, -46))
    # Door inner frame
    rect(im, 3, 14, 28, 28, shade(CAB, 4))
    rect(im, 4, 15, 27, 27, shade(CAB, 8))
    rect(im, 4, 15, 27, 15, CAB_L)
    rect(im, 4, 27, 27, 27, CAB_D)
    # Door seam and handle
    vline(im, 15, 16, 26, CAB_D)
    rect(im, 21, 19, 23, 23, IRON_L)
    px(im, 21, 21, IRON_D)
    # Corner rivets
    for (x, y) in ((1, 1), (28, 1), (1, 28), (28, 28)):
        rivet(im, x, y, CAB_L, CAB_D)
    # Dust collecting along the bottom
    hline(im, 0, S - 1, S - 1, shade(CAB_D, -6))
    grain(im, 4)
    return im


def tex_switch_paint():
    im = canvas(ORANGE)
    # Paint split down the middle (the two halves of the cast housing)
    vline(im, 15, 0, S - 1, ORANGE_D)
    vline(im, 16, 0, S - 1, shade(ORANGE, 12))
    hline(im, 0, S - 1, 2, ORANGE_L)
    hline(im, 0, S - 1, S - 3, ORANGE_D)
    # Chipped paint showing bare steel
    for _ in range(7):
        x, y = random.randrange(2, S - 4, 2), random.randrange(4, S - 4, 2)
        rect(im, x, y, x + 1, y + 1, random.choice((IRON, IRON_D)))
    # Bolts at the ends
    for (x, y) in ((2, 2), (27, 2), (2, 27), (27, 27)):
        rivet(im, x, y, shade(ORANGE_L, 10), ORANGE_D)
    grain(im, 5)
    return im


def tex_black():
    """Black-painted casting. Pure black turns into a silhouette in game, so it gets cold grey
    highlights and bevels."""
    im = canvas((46, 49, 54))
    # Top and left bevels catch the light
    hline(im, 0, S - 1, 0, (76, 80, 86))
    hline(im, 0, S - 1, 1, (66, 70, 76))
    vline(im, 0, 2, S - 1, (62, 66, 72))
    # Bottom-right falls away
    hline(im, 0, S - 1, S - 1, (30, 32, 36))
    vline(im, S - 1, 2, S - 1, (32, 34, 38))
    # Diagonal specular streak
    for i in range(6, 22):
        d = abs(i - 14)
        if d < 7:
            px(im, i, 10 + i // 3, shade((46, 49, 54), max(0, 18 - d * 2)))
    for (x, y) in ((4, 25), (26, 6)):
        rivet(im, x, y, (84, 88, 94), (26, 28, 32))
    grain(im, 3)
    return im


# --------------------------------------------------------------- lamps
def tex_lamp(color, lit):
    """Signal lens: cast iron ring, glass and bulb. When lit it gets a centre highlight and a
    glow."""
    im = canvas()
    d = ImageDraw.Draw(im)
    d.ellipse([0, 0, S - 1, S - 1], fill=shade(IRON_D, -8) + (255,))
    d.ellipse([2, 2, S - 3, S - 3], fill=(30, 32, 36, 255))
    d.ellipse([3, 3, S - 4, S - 4], fill=shade(color, -60) + (255,))
    if lit:
        d.ellipse([5, 5, S - 6, S - 6], fill=shade(color, -18) + (255,))
        d.ellipse([8, 8, S - 9, S - 9], fill=color + (255,))
        d.ellipse([11, 11, S - 12, S - 12], fill=shade(color, 34) + (255,))
        # Bulb highlight sits up and left, matching Create's light direction
        d.ellipse([12, 11, 16, 15], fill=(255, 255, 255, 255))
        px(im, 21, 21, shade(color, 60))
    else:
        # Dark glass is not pure black: a little cold reflection must remain, otherwise it is
        # a hole in the wall at night
        dark = tuple(max(18, int(v * 0.22)) for v in color)
        d.ellipse([8, 8, S - 9, S - 9], fill=dark + (255,))
        d.ellipse([10, 10, 15, 15], fill=shade(dark, 16) + (255,))
        hline(im, 9, 22, 9, shade(dark, 26))
    # Four clamping screws on the ring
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
        # Faint halo around the rim
        d.ellipse([6, 6, S - 7, S - 7], outline=tuple(int(v * 0.55) for v in color) + (255,))
    else:
        d.ellipse([9, 9, S - 10, S - 10], fill=shade(color, -150) + (255,))
    return im


# --------------------------------------------------------------- semaphore arm
def tex_arm(dark=False):
    """Arm face. Diagonal stripes with a 16 px period, seamless; about 45 degrees once mapped
    onto a 3.6x1.4 face."""
    base = (150, 44, 40) if not dark else (58, 60, 64)
    line = (232, 226, 210) if not dark else (30, 32, 34)
    im = canvas(base)
    for y in range(S):
        for x in range(S):
            # Twice the speed along x, because the face is stretched 2.57x horizontally;
            # that brings the visual angle back to 45 degrees
            if (x * 2 + y) % 16 < 6:
                px(im, x, y, line)
    grain(im, 4)
    return im


# --------------------------------------------------------------- interlocking panel
def tex_lever_panel():
    """Interlocking cabinet panel: base plate, three ball-head levers and a nameplate above."""
    im = canvas((66, 74, 86))
    rect(im, 0, 0, S - 1, S - 1, (66, 74, 86))
    rect(im, 1, 1, S - 2, S - 2, (74, 84, 98))
    # Nameplate
    rect(im, 3, 2, 28, 5, BRASS)
    rect(im, 4, 3, 27, 4, shade(BRASS, -24))
    # Three lever slots
    for cx, head in ((7, (196, 58, 50)), (16, (58, 104, 164)), (25, (196, 58, 50))):
        rect(im, cx - 3, 7, cx + 3, 28, (34, 38, 44))
        rect(im, cx - 2, 8, cx + 2, 27, (26, 28, 32))
        # Shaft
        vline(im, cx, 10, 23, (150, 156, 164))
        vline(im, cx + 1, 10, 23, (96, 100, 108))
        # Ball head
        rect(im, cx - 2, 9, cx + 2, 13, head)
        px(im, cx - 1, 10, shade(head, 50))
        px(im, cx + 1, 12, shade(head, -40))
    # Corner screws
    for (x, y) in ((2, 2), (29, 2), (2, 29), (29, 29)):
        rivet(im, x, y, (120, 130, 146), (40, 46, 56))
    grain(im, 3)
    return im


# --------------------------------------------------------------- paper items
def tex_waybill():
    im = canvas((228, 220, 198))
    d = ImageDraw.Draw(im)
    d.rectangle([0, 0, S - 1, S - 1], outline=(178, 168, 146, 255))
    # Red header band and title blocks
    d.rectangle([2, 2, 29, 6], fill=(168, 46, 42, 255))
    for x in (5, 9, 13, 18, 22, 26):
        px(im, x, 4, (240, 232, 214))
    # Table lines
    for y in (9, 13, 17, 21, 25):
        d.line([(3, y), (28, y)], fill=(146, 148, 154, 255))
    for x in (3, 11, 20, 28):
        d.line([(x, 8), (x, 26)], fill=(166, 168, 174, 255))
    # Red stamp in the bottom-right corner
    d.ellipse([20, 20, 29, 28], outline=(180, 52, 46, 255))
    d.ellipse([22, 22, 27, 26], fill=(180, 52, 46, 255))
    grain(im, 3)
    return im


def tex_brake_shoe():
    """Brake shoe (for holding a vehicle): a wedge of iron with a lifting bail. Side profile."""
    im = canvas()
    d = ImageDraw.Draw(im)
    # Wedge body
    d.polygon([(3, 29), (28, 29), (28, 20), (8, 12), (3, 12)], fill=IRON_D + (255,))
    d.polygon([(5, 27), (26, 27), (26, 21), (9, 14), (5, 14)], fill=IRON + (255,))
    # Highlight on the tread (the face the wheel bears on)
    d.line([(8, 15), (26, 23)], fill=(158, 164, 172, 255), width=2)
    # Thicker base
    d.rectangle([3, 25, 28, 29], fill=IRON_D + (255,))
    # Bail
    d.rectangle([11, 4, 14, 12], fill=IRON_L + (255,))
    d.rectangle([11, 4, 22, 6], fill=IRON_L + (255,))
    d.line([(12, 4), (12, 12)], fill=(76, 80, 86, 255))
    # Rust marks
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
    # Shunting signal's blue and moon-white aspects: blue forbids shunting, moon-white permits
    # passing the signal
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
