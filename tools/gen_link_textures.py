#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Paint the two frequency slot cups (red / blue) for the track-mounted wireless slots.

Why these exist at all:
    A Create LinkBehaviour renders only the two items that sit in it. With nothing inserted, a
    track block carrying the behaviour looked identical to plain ballast, so there was no way for
    a player to find the slot. Create's redstone link solves that by modelling its two cups into
    the block: the first frequency slot is red, the second is blue.

Style:
    The palette is not invented here. It is sampled straight out of Create's own
    assets/create/textures/block/redstone_bridge.png, which is the texture its redstone link
    draws its cups with, so a cup on a track reads as the same part as a cup on a terminal:
    a lit top band, a dark iron surround, and a two-shade checker in the middle. Section 1 of the
    file below documents the sampled pixels.

Placement:
    Cup faces sample uv 2..6.425 (the shared uv window the track models use), which on a 32 px
    sheet is pixel 4..12.85. The 8x8 icon is therefore painted at 4,4 so it lands exactly under
    that window -- drawn anywhere else it would be cropped.

Usage:
    python tools/gen_link_textures.py
"""
import os

from PIL import Image, ImageDraw

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "src", "main",
                    "resources", "assets", "create_railway_engineering", "textures", "block")

S = 32

# ---------------------------------------------------------------- Create's palette, sampled
# redstone_bridge.png, the 4x4 tile Create's redstone link puts on a cup's top face:
#
#   154,164,157  154,164,157  154,164,157  130,135,132     <- lit band along the top
#   130,135,132  125, 45, 59  151, 51, 59  112,117,112     <- first frequency (red)
#   130,135,132  151, 51, 59  125, 45, 59  112,117,112
#   112,117,112  112,117,112  112,117,112   96, 99, 95     <- shadowed bottom
#
# The blue cup is the same tile with 151/51/59 -> 83,113,198 and 125/45/59 -> 80,89,171.
HILIGHT = (154, 164, 157)
LIGHT = (130, 135, 132)
MID = (112, 117, 112)
DARK = (96, 99, 95)
DEEP = (64, 69, 67)                      # the surround, and Create's cup side faces

RED = ((151, 51, 59), (125, 45, 59))
BLUE = ((83, 113, 198), (80, 89, 171))

ICON = 4                                  # the tile is 4x4 in Create; painted 2x here
ORIGIN = 4                                # pixel where the cup's uv window starts


def tile(hi, lo):
    """Create's 4x4 cup tile, doubled to 8x8 with no filtering.

    Doubling rather than redrawing keeps the exact shade pattern -- a lit top row, an iron
    surround on the right and bottom, and the two shades alternating through the middle, which
    is what makes the cup read as an inset lamp instead of a flat colour patch.
    """
    rows = [
        [HILIGHT, HILIGHT, HILIGHT, LIGHT],
        [LIGHT, lo, hi, MID],
        [LIGHT, hi, lo, MID],
        [MID, MID, MID, DARK],
    ]
    out = []
    for row in rows:
        doubled = [c for c in row for _ in (0, 1)]
        out.append(doubled)
        out.append(list(doubled))
    return out


def build(pair):
    im = Image.new("RGBA", (S, S), DEEP + (255,))
    d = ImageDraw.Draw(im)
    grid = tile(*pair)
    for y, row in enumerate(grid):
        for x, c in enumerate(row):
            px, py = ORIGIN + x, ORIGIN + y
            d.point((px, py), fill=c + (255,))
    return im


# ---------------------------------------------------------------- signal strips
# Create's redstone link does not glow, it swaps its whole sheet: `redstone_bridge.png` is the dark
# state, `redstone_bridge_powered.png` the live one, and the two differ in exactly 34 pixels -- all
# of them the red band along the edge of the block. The pairs, sampled from both files:
#
#   dark  base 86, 1, 1   band 61, 1, 0   edge 48, 2, 0
#   lit   base 205, 0, 0  band 180, 0, 0  edge 117, 0, 0
#
# So "powered" is roughly two and a half times the brightness of "idle", not a different hue. The
# two sheets below keep that relationship, and keep the same horizontal seams, because that seam
# pattern is what makes a 0.04-block strip read as a lamp rather than as a painted line.
SIGNAL_DARK = ((86, 1, 1), (61, 1, 0), (48, 2, 0))
SIGNAL_LIT = ((205, 0, 0), (180, 0, 0), (117, 0, 0))
SIGNAL_SEAM = 3                          # rows per band, in texels


def build_signal(palette) -> Image.Image:
    """A full 32x32 sheet of banded redstone.

    Full sheets, not a small tile at a fixed corner: the strips are boxes, so their faces ask for
    windows of different sizes, and a window that runs off a tile lands on nothing. Painting the
    whole sheet means every window is solid and the only thing uv decides is how many seams show.
    """
    base, band, edge = palette
    im = Image.new("RGBA", (S, S), base + (255,))
    d = ImageDraw.Draw(im)
    for y in range(S):
        if y % SIGNAL_SEAM == SIGNAL_SEAM - 1:
            d.line((0, y, S - 1, y), fill=band + (255,))
    d.rectangle((0, 0, S - 1, S - 1), outline=edge + (255,))
    for x in range(S):
        d.point((x, 0), fill=edge + (255,))
        d.point((x, S - 1), fill=edge + (255,))
    return im


TEXTURES = {
    # Red = first frequency slot, blue = second, matching Create's own redstone link convention.
    "link_red": build(RED),
    "link_blue": build(BLUE),
    # The two states of the signal strip: idle (dark) and live (lit), the same pair of shades the
    # redstone link switches between.
    "link_signal": build_signal(SIGNAL_DARK),
    "link_signal_lit": build_signal(SIGNAL_LIT),
}


def main():
    os.makedirs(ROOT, exist_ok=True)
    for name, im in TEXTURES.items():
        path = os.path.join(ROOT, name + ".png")
        im.save(path)
        print("wrote", name, im.size)


if __name__ == "__main__":
    main()
