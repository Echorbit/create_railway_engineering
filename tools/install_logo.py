"""Install the finished icon into the repository (the logoFile and the README image).

The icon is a 1080 px square drawn by hand in Photoshop: the blue grid disc with the
retarder track cut out of a screenshot. This script only normalises it, it does not
redesign anything:
  · verify it is square and carries an alpha channel
  · strip white fringes (zero the RGB of fully transparent pixels, otherwise LANCZOS
    blends the white backdrop into the edge and a grey rim appears)
  · export LANCZOS at 512 / 256 / 128 for the mod list, the README and a preview

Usage:
  python tools/install_logo.py "~/Downloads/Logo 1.png"
  python tools/install_logo.py            # use the default source image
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
    """Zero the RGB of fully transparent pixels.

    Without this, LANCZOS blends the white backdrop into the edge and the disc gets a
    grey rim.
    """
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
        sys.exit("Source image not found: %s" % args.src)

    im = Image.open(args.src)
    if im.width != im.height:
        sys.exit("Source image is not square: %dx%d" % im.size)
    if im.mode != "RGBA":
        sys.exit("Source image has no alpha channel (mode=%s), it would keep a solid rim"
                 % im.mode)

    im = clean(im)

    for size, path in ((512, LOGO), (512, DOC_ICON)):
        im.resize((size, size), Image.LANCZOS).save(path, optimize=True)
        print("wrote %s (%dx%d)" % (os.path.relpath(path, ROOT), size, size))

    # Shrink to the sizes actually used in game, to confirm it still reads at that size
    os.makedirs(os.path.dirname(PREVIEW), exist_ok=True)
    tiles = [im.resize((s, s), Image.LANCZOS) for s in (128, 64, 32)]
    sheet = Image.new("RGBA", (sum(t.width for t in tiles) + 40, 128), (0, 0, 0, 0))
    x = 0
    for t in tiles:
        sheet.alpha_composite(t, (x, 0))
        x += t.width + 20
    sheet.save(PREVIEW)
    print("preview %s (128 / 64 / 32)" % os.path.relpath(PREVIEW, ROOT))


if __name__ == "__main__":
    main()
