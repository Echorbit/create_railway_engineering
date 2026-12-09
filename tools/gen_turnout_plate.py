"""Generate the turnout plates: a thin steel plate with the road it is set for.

Mirrors SimuRail's layout - one base plate plus one overlay per state - but drawn
into a single texture per state instead of a separate overlay model, because this
mod draws the plate from a block entity renderer (the throat is a node of the
track graph, not a block of its own, so there is nothing to give a blockstate to).

Same file names as SimuRail's overlay directory, so the mapping is obvious:

    none           nothing asked of these points
    3way_straight  three roads, set for the one the throat leads away along
    3way_left      three roads, set for the first of the two that diverge
    3way_right     three roads, set for the second
    left_straight  two roads, set for the straight one
    left_turn      two roads, set for the diverging one

Run from the project root:  python tools/gen_turnout_plate.py
"""

import os
import struct
import zlib

SIZE = 32
OUT = os.path.join("src", "main", "resources", "assets", "create_railway_engineering",
                   "textures", "block", "turnout_plate")

STEEL = (46, 50, 56, 255)
EDGE = (24, 27, 31, 255)
RIVET = (138, 144, 153, 255)
SHADOW = (16, 18, 21, 255)

STRAIGHT = (232, 232, 232, 255)
LEFT = (242, 165, 61, 255)
RIGHT = (69, 184, 200, 255)
SET = (66, 132, 217, 255)
DIM = (96, 100, 108, 255)


def canvas():
    px = [[SHADOW for _ in range(SIZE)] for _ in range(SIZE)]
    for y in range(1, SIZE - 1):
        for x in range(1, SIZE - 1):
            px[y][x] = STEEL
    for i in range(SIZE):
        px[0][i] = EDGE
        px[SIZE - 1][i] = EDGE
        px[i][0] = EDGE
        px[i][SIZE - 1] = EDGE
    for (x, y) in ((3, 3), (SIZE - 4, 3), (3, SIZE - 4), (SIZE - 4, SIZE - 4)):
        for dy in (0, 1):
            for dx in (0, 1):
                px[y + dy][x + dx] = RIVET
    return px


def dot(px, x, y, colour):
    if 0 <= x < SIZE and 0 <= y < SIZE:
        px[int(y)][int(x)] = colour


def line(px, x0, y0, x1, y1, colour, width=2):
    steps = int(max(abs(x1 - x0), abs(y1 - y0)) * 2) + 1
    for i in range(steps + 1):
        t = i / steps
        x = x0 + (x1 - x0) * t
        y = y0 + (y1 - y0) * t
        for dy in range(width):
            for dx in range(width):
                dot(px, int(x) + dx, int(y) + dy, colour)


def head(px, x, y, dx, dy, colour):
    """Two wings at the tip, so the line reads as an arrow rather than a stick."""
    import math
    base = math.atan2(dy, dx)
    for side in (2.6, -2.6):
        wx = x - math.cos(base + side) * 4
        wy = y - math.sin(base + side) * 4
        line(px, x, y, wx, wy, colour, width=2)


def plate(state):
    """Every plate has the same arrow, pointing "up" in texture space.

    The renderer turns the plate so that "up" is the road the points are set for,
    so an arrow drawn at a fixed angle in the texture would point somewhere else
    on every turnout whose branch angle differs - and they all differ. What the
    state changes here is the colour, which is the part the angles cannot say.
    """
    px = canvas()
    c = SIZE / 2.0
    if state == "none":
        line(px, c - 5, c - 5, c + 5, c + 5, DIM, width=1)
        line(px, c - 5, c + 5, c + 5, c - 5, DIM, width=1)
        return px
    colour = {"3way_straight": SET, "left_straight": SET, "3way_left": LEFT,
              "left_turn": LEFT, "3way_right": RIGHT}[state]
    line(px, c, c + 9, c, c - 9, colour)
    head(px, c, c - 9, 0, -1, colour)
    if state.startswith("3way_"):
        # A second, dim stub points the other way: this throat has three roads, and the plate is
        # only naming the one the points are set for.
        line(px, c, c + 9, c, c + 12, DIM, width=1)
    return px


def write_png(path, px):
    raw = b"".join(b"\x00" + bytes(c for p in row for c in p) for row in px)

    def chunk(tag, data):
        return (struct.pack(">I", len(data)) + tag + data
                + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))

    png = (b"\x89PNG\r\n\x1a\n"
           + chunk(b"IHDR", struct.pack(">IIBBBBB", SIZE, SIZE, 8, 6, 0, 0, 0))
           + chunk(b"IDAT", zlib.compress(raw, 9))
           + chunk(b"IEND", b""))
    with open(path, "wb") as out:
        out.write(png)


def main():
    os.makedirs(OUT, exist_ok=True)
    for state in ("none", "3way_straight", "3way_left", "3way_right",
                  "left_straight", "left_turn"):
        path = os.path.join(OUT, "turnout_plate_" + state + ".png")
        write_png(path, plate(state))
        print("wrote", path)


if __name__ == "__main__":
    main()
