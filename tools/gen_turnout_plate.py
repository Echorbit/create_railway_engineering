"""Generate the turnout plate: a steel plate on the sleepers, and the arrow that lies on it.

Mirrors SimuRail's layout - one plate plus an indicator per state - but split differently,
because this mod draws the plate from a block entity renderer (the throat is a node of the track
graph, not a block of its own, so there is nothing to give a blockstate to).

    turnout_plate.png       the plate itself: steel, rivets, no arrow
    turnout_plate_none.png  the same plate with a grey cross: nothing is asked of these points
    turnout_arrow.png       a white arrow on transparency, tinted and turned by the renderer

The arrow is not baked into the plate, and that is the point: SimuRail's six overlay models each
carry a fixed indicator angle, which reads correctly only on a turnout whose branch leaves at that
angle. A branch here is 4-7 degrees at one turnout and 30 at the next, so the renderer aims the
arrow down the road the points are actually set for and tints it with that road's colour. What the
textures carry is only the part the geometry cannot: the plate, and the cross that says "no road".

Run from the project root:  python tools/gen_turnout_plate.py
"""

import math
import os
import struct
import zlib

SIZE = 32
OUT = os.path.join("src", "main", "resources", "assets", "create_railway_engineering",
                   "textures", "block", "turnout_plate")

STEEL = (104, 109, 117, 255)
EDGE = (44, 48, 54, 255)
RIVET = (168, 174, 183, 255)
SHADOW = (26, 29, 33, 255)
DIM = (104, 108, 114, 255)

CLEAR = (0, 0, 0, 0)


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


def blank():
    return [[CLEAR for _ in range(SIZE)] for _ in range(SIZE)]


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


def crossed_plate():
    """Nothing asked of these points: a grey cross, so a dark plate is not read as a blank."""
    px = canvas()
    c = SIZE / 2.0
    line(px, c - 6, c - 6, c + 6, c + 6, DIM, width=2)
    line(px, c - 6, c + 6, c + 6, c - 6, DIM, width=2)
    return px


def arrow():
    """White, on transparency, pointing "up" in texture space.

    The renderer turns this quad to the set road, so "up" is the exact heading the train will take -
    not an approximation baked at a fixed angle. Whiteness is what lets one texture serve all three
    roads: the quad's vertex colour tints it.
    """
    px = blank()
    c = SIZE / 2.0
    tail = c + 10
    tip = c - 10
    line(px, c, tail, c, tip, (255, 255, 255, 255), width=3)
    # Two wings at the tip, so the line reads as an arrow rather than a stick.
    for side in (2.5, -2.5):
        wx = c - math.cos(math.pi / 2 + side) * 7
        wy = tip - math.sin(math.pi / 2 + side) * 7
        line(px, c, tip, wx, wy, (255, 255, 255, 255), width=3)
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
    for name, px in (("turnout_plate", canvas()),
                     ("turnout_plate_none", crossed_plate()),
                     ("turnout_arrow", arrow())):
        path = os.path.join(OUT, name + ".png")
        write_png(path, px)
        print("wrote", path)
    # The per-state plates this replaces: the state is now carried by the arrow's heading and
    # colour, so a texture per road would only be six copies of the same steel.
    for stale in ("3way_straight", "3way_left", "3way_right", "left_straight", "left_turn"):
        old = os.path.join(OUT, "turnout_plate_" + stale + ".png")
        if os.path.exists(old):
            os.remove(old)
            print("removed", old)


if __name__ == "__main__":
    main()
