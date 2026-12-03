"""把设计好的图标铺进仓库（logoFile + README 用图）。

图标是在 Photoshop 里手工做的 1080 方图：蓝色网格圆盘 + 抠出来的减速顶轨道。
这里只做"规格化"，不再二次设计：
  · 校验为正方形、带透明通道
  · 去白边残留（把完全透明的像素 RGB 归零，避免缩放时边缘发灰）
  · 512 / 256 / 128 三档 LANCZOS 导出，分别写给模组列表、README、预览

用法：
  python tools/install_logo.py "~/Downloads/Logo 1.png"
  python tools/install_logo.py            # 用默认源图
"""
import argparse
import os
import sys

from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT_SRC = os.path.expanduser("~/Downloads/Logo 1.png")
LOGO = os.path.join(ROOT, "src", "main", "resources", "create_railway_engineering.logo.png")
DOC_ICON = os.path.join(ROOT, "docs", "icon.png")
PREVIEW = os.path.join(ROOT, "build", "logo_preview.png")


def clean(im):
    """完全透明的像素把 RGB 抹成 0：否则 LANCZOS 会把白底混进边缘，出现灰边。"""
    im = im.convert("RGBA")
    px = im.load()
    w, h = im.size
    for y in range(h):
        for x in range(w):
            r, g, b, a = px[x, y]
            if a == 0 and (r or g or b):
                px[x, y] = (0, 0, 0, 0)
    return im


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("src", nargs="?", default=DEFAULT_SRC)
    args = ap.parse_args()

    if not os.path.isfile(args.src):
        sys.exit("找不到源图：%s" % args.src)

    im = Image.open(args.src)
    if im.width != im.height:
        sys.exit("源图不是正方形：%dx%d" % im.size)
    if im.mode != "RGBA":
        sys.exit("源图没有透明通道（mode=%s），边上会带一圈实色" % im.mode)

    im = clean(im)

    for size, path in ((512, LOGO), (512, DOC_ICON)):
        im.resize((size, size), Image.LANCZOS).save(path, optimize=True)
        print("写出 %s (%dx%d)" % (os.path.relpath(path, ROOT), size, size))

    # 缩小到实际显示尺寸，确认小尺寸下还认得出
    os.makedirs(os.path.dirname(PREVIEW), exist_ok=True)
    tiles = [im.resize((s, s), Image.LANCZOS) for s in (128, 64, 32)]
    sheet = Image.new("RGBA", (sum(t.width for t in tiles) + 40, 128), (0, 0, 0, 0))
    x = 0
    for t in tiles:
        sheet.alpha_composite(t, (x, 0))
        x += t.width + 20
    sheet.save(PREVIEW)
    print("预览 %s（128 / 64 / 32）" % os.path.relpath(PREVIEW, ROOT))


if __name__ == "__main__":
    main()
