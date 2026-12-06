#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Steel cap textures for the controlled retarder.

The reference build had a black cap; the controlled track uses a silver-white turned part
instead. Three files are written here -- `block/retarder_cap_steel` (the cap's sides),
`block/retarder_cap_steel_top` (the face the wheel meets) and `block/retarder_piston` (the sliding
rod, one shade down from the cap) -- because the palette and helpers in
gen_textures_v2 belong to a frame that also emits textures for removed features; importing it and
calling two functions keeps those files from being resurrected.

How the two faces are built:
  * side  -- a turned cylinder, so the shading runs **across** the face: dark at both edges, a
             highlight offset towards the lit side, fine vertical tool marks on top of it.
  * top   -- a machined plate: brushed lines running along the track, with a soft diagonal sheen.

The base sits near 190 rather than near-white. A metal texture pushed towards white clips flat as
soon as light hits it, which is exactly what the earlier "polished mirror" attempt did.

Usage:
    python tools/gen_steel_textures.py
"""
import math
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import gen_textures_v2 as T  # noqa: E402

S = T.S

# Cold silver-white, a touch blue so it reads as steel rather than aluminium.
STEEL = (192, 199, 209)
STEEL_L = (242, 246, 251)
STEEL_D = (112, 119, 130)
STEEL_EDGE = (86, 92, 102)

# The sliding rod: the same turned steel, one shade down and with its floor raised. The cap sits
# on top of it and is the brightest thing on the machine, so the rod has to read as a shade darker
# -- but the cast body behind it is `retarder_iron` at about 117, and a rod that went below that
# would look like a hole in the casing rather than a part of it. So the darkest stop is 128, above
# the body, and the brightest is 196, below the cap.
PISTON = (150, 156, 167)
PISTON_L = (196, 202, 212)
PISTON_D = (128, 135, 146)
PISTON_EDGE = (104, 110, 120)


def _mix(a, b, t):
    t = max(0.0, min(1.0, t))
    return tuple(int(round(a[i] + (b[i] - a[i]) * t)) for i in range(3))


def tex_steel_side():
    """Cap side: cylindrical shading across the face plus circumferential tool marks.

    The shading has to run along x, not y: this texture lands on four vertical faces, and a
    cylinder lit from one side is dark at both vertical edges with a highlight between them. The
    earlier version shaded along y and read as a flat white card.
    """
    im = T.canvas(STEEL)
    for x in range(S):
        # Highlight at 38% of the width, falling off to both edges (a cosine lobe, clipped)
        lobe = math.cos((x / (S - 1.0) - 0.38) * math.pi * 1.15)
        lit = max(0.0, lobe) ** 1.4
        base = _mix(STEEL_D, STEEL_L, lit * 0.95)
        # Tool marks: every third column is a shade darker, which survives the 16 px mip
        mark = -7 if x % 3 == 0 else 0
        for y in range(S):
            # A slight vertical falloff keeps the part from looking like a printed stripe
            grad = int(round(4 * (0.5 - y / (S - 1.0))))
            im.putpixel((x, y), T.shade(base, mark + grad) + (255,))
    # Top and bottom edges: the machined rim reads as a hard boundary
    T.hline(im, 0, S - 1, 0, T.shade(STEEL_EDGE, 26))
    T.hline(im, 0, S - 1, S - 1, STEEL_EDGE)
    T.vline(im, 0, 0, S - 1, T.shade(STEEL_EDGE, 4))
    T.vline(im, S - 1, 0, S - 1, T.shade(STEEL_EDGE, -6))
    T.grain(im, 2)
    return im


def tex_piston_side():
    """Rod side: the same turned cylinder as the cap, one shade down.

    Identical construction to `tex_steel_side` -- the lobe, the tool marks, the edge lines -- with
    every stop of the palette lowered, because the two parts sit on the same axis and a different
    construction would show as a change of material rather than a change of tone. The palette's
    floor is what matters: see the note beside `PISTON_D`.
    """
    im = T.canvas(PISTON)
    for x in range(S):
        lobe = math.cos((x / (S - 1.0) - 0.38) * math.pi * 1.15)
        lit = max(0.0, lobe) ** 1.4
        base = _mix(PISTON_D, PISTON_L, lit * 0.95)
        mark = -7 if x % 3 == 0 else 0
        for y in range(S):
            grad = int(round(4 * (0.5 - y / (S - 1.0))))
            im.putpixel((x, y), T.shade(base, mark + grad) + (255,))
    T.hline(im, 0, S - 1, 0, T.shade(PISTON_EDGE, 26))
    T.hline(im, 0, S - 1, S - 1, PISTON_EDGE)
    T.vline(im, 0, 0, S - 1, T.shade(PISTON_EDGE, 4))
    T.vline(im, S - 1, 0, S - 1, T.shade(PISTON_EDGE, -6))
    T.grain(im, 2)
    return im


def tex_steel_top():
    """Cap face: the surface the wheel tread meets.

    Brushed along one axis like the grey cap, but with the brushing pulled back and a diagonal
    sheen added -- a polished plate reflects the sky, and that reflection is what says "metal"
    when the face is seen from above. Still capped below 250 so it never clips to white.
    """
    im = T.canvas(STEEL)
    for x in range(S):
        v = (T._brush(x - 1) * 0.25 + T._brush(x) * 0.5 + T._brush(x + 1) * 0.25) - 0.5
        streak = -6 if x % 7 == 4 else 0
        for y in range(S):
            j = (T._brush(x * 31 + y * 7) - 0.5) * 1.4
            # Broad diagonal band from the top-left corner to the bottom-right one
            diag = 1.0 - abs((x + y) / (2.0 * (S - 1)) - 0.42) / 0.40
            sheen = max(0.0, diag) * 34.0
            im.putpixel((x, y),
                        T.shade(STEEL, int(round(v * 18 + j + streak + sheen))) + (255,))
    T.hline(im, 0, S - 1, 0, T.shade(STEEL, 12))
    T.hline(im, 0, S - 1, S - 1, STEEL_D)
    T.vline(im, 0, 0, S - 1, T.shade(STEEL_D, 10))
    T.vline(im, S - 1, 0, S - 1, T.shade(STEEL_D, -6))
    return im


TEXTURES = {
    "block/retarder_cap_steel": tex_steel_side(),
    "block/retarder_cap_steel_top": tex_steel_top(),
    "block/retarder_piston": tex_piston_side(),
}


def main():
    for rel, im in TEXTURES.items():
        path = os.path.join(T.ROOT, rel.replace("/", os.sep) + ".png")
        os.makedirs(os.path.dirname(path), exist_ok=True)
        im.save(path)
        print("wrote", rel, im.size)


if __name__ == "__main__":
    main()
