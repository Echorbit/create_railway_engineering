"""把方块模型元素渲染成等轴测图标（仅支持轴对齐长方体）。

用法：python gen_icon.py <输出.png>
模型空间：1 格 = 16 单位，y 向上；投影按 Minecraft GUI 的 30°/225° 视角。
"""
import math
import sys
from PIL import Image, ImageDraw, ImageEnhance, ImageFilter

TEX = "~/work/echorbit/create_railway_engineering/src/main/resources/assets/create_railway_engineering/textures/block/%s.png"

COS30, SIN30 = math.cos(math.radians(30)), math.sin(math.radians(30))
CY, SY = math.cos(math.radians(225)), math.sin(math.radians(225))

SHADE = {"up": 1.0, "down": 0.5, "north": 0.8, "south": 0.8, "east": 0.62, "west": 0.62}
NORMAL = {
    "up": (0, 1, 0), "down": (0, -1, 0),
    "north": (0, 0, -1), "south": (0, 0, 1),
    "east": (1, 0, 0), "west": (-1, 0, 0),
}
# 每个面的四个角（模型空间），顺序需与贴图 UV 一致：左下、右下、右上、左上
CORNERS = {
    "up":    lambda a, b: [(a[0], b[1], a[2]), (b[0], b[1], a[2]), (b[0], b[1], b[2]), (a[0], b[1], b[2])],
    "down":  lambda a, b: [(a[0], a[1], b[2]), (b[0], a[1], b[2]), (b[0], a[1], a[2]), (a[0], a[1], a[2])],
    "north": lambda a, b: [(a[0], a[1], a[2]), (b[0], a[1], a[2]), (b[0], b[1], a[2]), (a[0], b[1], a[2])],
    "south": lambda a, b: [(b[0], a[1], b[2]), (a[0], a[1], b[2]), (a[0], b[1], b[2]), (b[0], b[1], b[2])],
    "west":  lambda a, b: [(a[0], a[1], b[2]), (a[0], a[1], a[2]), (a[0], b[1], a[2]), (a[0], b[1], b[2])],
    "east":  lambda a, b: [(b[0], a[1], a[2]), (b[0], a[1], b[2]), (b[0], b[1], b[2]), (b[0], b[1], a[2])],
}


def view(p):
    x, y, z = p[0] - 8, p[1] - 8, p[2] - 8
    x1 = x * CY + z * SY
    z1 = -x * SY + z * CY
    y2 = y * COS30 - z1 * SIN30
    z2 = y * SIN30 + z1 * COS30
    return x1, -y2, z2


def normal_depth(n):
    x, y, z = n
    x1 = x * CY + z * SY
    z1 = -x * SY + z * CY
    y2 = y * COS30 - z1 * SIN30
    z2 = y * SIN30 + z1 * COS30
    return z2


def render(boxes, size=760, pad=1.04):
    """boxes: [(from, to, texture, {faces...})]  →  RGBA 图"""
    faces = []
    for a, b, tex, only in boxes:
        for name, corners in ((n, CORNERS[n](a, b)) for n in CORNERS):
            if only and name not in only:
                continue
            if normal_depth(NORMAL[name]) <= 0.001:
                continue
            pts3 = corners
            pts2 = [(v[0], v[1]) for v in (view(p) for p in pts3)]
            depth = sum(view(p)[2] for p in pts3) / 4
            faces.append((depth, name, tex, pts2))
    faces.sort(key=lambda f: f[0])

    xs = [p[0] for f in faces for p in f[3]]
    ys = [p[1] for f in faces for p in f[3]]
    span = max(max(xs) - min(xs), max(ys) - min(ys)) * pad
    scale = size / span
    ox = size / 2 - (min(xs) + max(xs)) / 2 * scale
    oy = size / 2 - (min(ys) + max(ys)) / 2 * scale

    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    cache = {}
    for depth, name, tex, pts in faces:
        q = [(x * scale + ox, y * scale + oy) for x, y in pts]
        src = cache.get(tex)
        if src is None:
            src = Image.open(TEX % tex).convert("RGBA").resize((128, 128), Image.NEAREST)
            cache[tex] = src
        # 目标四边形（平行四边形）→ 贴图的仿射映射
        p0, p1, p3 = q[0], q[1], q[3]
        e1 = (p1[0] - p0[0], p1[1] - p0[1])
        e2 = (p3[0] - p0[0], p3[1] - p0[1])
        det = e1[0] * e2[1] - e2[0] * e1[1]
        if abs(det) < 1e-6:
            continue
        w = h = 128.0
        a = e2[1] / det * w
        b = -e2[0] / det * w
        d = -e1[1] / det * h
        e = e1[0] / det * h
        c = -(a * p0[0] + b * p0[1])
        f = -(d * p0[0] + e * p0[1])
        layer = src.transform((size, size), Image.AFFINE, (a, b, c, d, e, f), resample=Image.BILINEAR)
        alpha = layer.getchannel("A")
        rgb = ImageEnhance.Brightness(layer.convert("RGB")).enhance(SHADE[name])
        layer = rgb.convert("RGBA")
        layer.putalpha(alpha)
        canvas.alpha_composite(layer)
    return canvas


def pot(shift, base_y=0.9, k=0.62):
    """按 retarder_pot.json 的真实几何缩放出一台减速顶。"""
    parts = [
        ((4.5, 0.0, 4.5), (11.5, 1.0, 11.5), "retarder_rust", None),         # 底座
        ((6.5, 1.0, 6.5), (9.5, 8.2, 9.5), "retarder_iron", None),           # 顶身
        ((6.2, 8.2, 6.2), (9.8, 9.3, 9.8), "retarder_cap", {"up"}),          # 顶帽
        ((9.5, 1.0, 7.2), (10.5, 3.4, 8.8), "retarder_rust", None),          # 侧耳
    ]
    out = []
    for a, b, tex, only in parts:
        na = tuple(8 + (v - 8) * k + (shift if i != 1 else 0) for i, v in enumerate(a))
        nb = tuple(8 + (v - 8) * k + (shift if i != 1 else 0) for i, v in enumerate(b))
        na = (na[0], a[1] * k + base_y, na[2])
        nb = (nb[0], b[1] * k + base_y, nb[2])
        out.append((na, nb, tex, only))
    return out


def scene():
    """一截直股轨道：道床、枕木、两根钢轨，轨间铺一对减速顶。"""
    boxes = [
        ((-0.5, -1.2, -2.5), (16.5, 0, 18.5), "retarder_iron", None),   # 道床
    ]
    for z0 in (-1.5, 3.0, 7.5, 12.0, 16.5):
        boxes.append(((0.2, 0, z0), (15.8, 0.9, z0 + 2.6), "retarder_rust", None))
    for x0 in (2.8, 11.9):
        boxes.append(((x0, 0.9, -2.5), (x0 + 1.3, 2.2, 18.5), "retarder_iron", None))
    boxes += pot(-2.5)
    boxes += pot(2.5)
    return boxes


def sticker(model, size, pad=0.05):
    """给模型加一圈白色描边（Create 附属图标统一的贴纸风格）。"""
    art = model.resize((size, size), Image.LANCZOS)
    alpha = art.getchannel("A")
    grown = alpha.filter(ImageFilter.GaussianBlur(size * pad / 2))
    grown = grown.point(lambda v: 255 if v > 26 else 0)
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    white = Image.new("RGBA", (size, size), (255, 255, 255, 255))
    out.paste(white, (0, 0), grown)
    out.alpha_composite(art)
    return out


def badge(model, size=1024, ratio=0.80):
    """Create 附属图标底版：圆形蓝色渐变 + 浅色格带，中心放主体。"""
    cx = cy = size // 2
    R = int(size * 0.4635)
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).ellipse([cx - R, cy - R, cx + R, cy + R], fill=255)

    # 径向渐变：中心偏左上更亮，边缘压暗
    grad = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    px = grad.load()
    light = (0x6C, 0xB6, 0xE8)
    deep = (0x22, 0x60, 0x91)
    lx, ly = size * 0.38, size * 0.34
    far = math.hypot(max(lx, size - lx), max(ly, size - ly))
    for y in range(size):
        for x in range(size):
            t = min(1.0, math.hypot(x - lx, y - ly) / far)
            t = t ** 0.85
            px[x, y] = (
                int(light[0] + (deep[0] - light[0]) * t),
                int(light[1] + (deep[1] - light[1]) * t),
                int(light[2] + (deep[2] - light[2]) * t),
                255,
            )

    # 浅色格带：约每 0.234 格宽画一条，带子宽约 0.05
    bands = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    bd = ImageDraw.Draw(bands)
    step = size * 0.234
    width = size * 0.048
    start = size * 0.0
    v = start
    while v < size:
        bd.rectangle([v, 0, v + width, size], fill=(255, 255, 255, 26))
        bd.rectangle([0, v, size, v + width], fill=(255, 255, 255, 26))
        v += step

    plate = Image.alpha_composite(grad, bands)
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(plate, (0, 0), mask)

    w = int(size * ratio)
    art = sticker(model, w)
    out.alpha_composite(art, (cx - w // 2, cy - w // 2))
    return out.resize((512, 512), Image.LANCZOS)


if __name__ == "__main__":
    m = render(scene(), size=760)
    badge(m).save(sys.argv[1] if len(sys.argv) > 1 else "icon.png")
    print("ok")
