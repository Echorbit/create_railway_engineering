"""Generate the train operating console: block model, item model, blockstate, textures.

Run from the repository root:  python tools/gen_driver_cab.py

Everything here is deterministic: the noise is seeded, so re-running the script produces byte
identical files and a diff only ever means a real change.

Layout of the model (block units, facing north; the driver stands north of the block):

    y=16  ---------------------------------
          |  hood / visor over the panel     |   <- leans one unit back, so it shades
          |  instrument panel: dial, screen,  |      the instruments
          |  dial, lamps, key, e-stop         |
          |  switch clusters   switch clusters|
          |  reverser  [throttle slot]  brake |   <- the three handles, on the desk
          |  cabinet body                     |
          |  plinth                           |
    y=0   ---------------------------------

That arrangement is the one the real thing uses:

  * controls that are worked continuously sit on the desk surface, close to the driver, and are
    arranged so the two hands fall on different levers: reverser left, throttle centre, brake right;
  * instruments that are read continuously (dials, the ATP/HMI screen) stand up at the far edge,
    because a screen lying flat is unreadable at arm's length;
  * things that must not be hit by accident (the key switch, the emergency button) go on the panel's
    lower face, out of the way of the hands that work the handles;
  * everything else is a small switch, and real desks group those into clusters rather than
    scattering them.

**What is not in this file, and why.** The parts that move - the throttle knob, the two levers, the
lamps and the switch state lamps - are drawn by `DriverCabRenderer` from the block entity's own
numbers. A block model cannot express a continuous position without a blockstate variant per
position, and a console that lives in a Sable sub-level cannot change its own blockstate anyway.
The model carries what does not move; the renderer carries the rest, at the same coordinates.

The item model is a separate, standalone model rather than a parent reference to the block model,
because it *does* need the handles: a console in the inventory with its levers missing reads as a
broken block. It bakes them at the neutral position, which is where they stand when nobody is
driving.

Colour comes from the mod's own palette: the chassis is the same iron as the retarder, the frame
and levers are brass, the desk surface is dark laminate, the instrument panel is matte charcoal.

Faces carry UV windows the size of their own face, which is the rule the model preflight checks
("model face UV ratio"): a face 12 units wide must not sample a texture window twenty pixels wide.
The instrument faces are the deliberate exception - a dial 3.6 units across samples 5.4 pixels of
its texture, a 1.5x magnification, which is inside the 1.6x limit the check allows.
"""

from __future__ import annotations

import json
import math
import random
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "src/main/resources/assets/create_railway_engineering"
MOD = "create_railway_engineering"

# ------------------------------------------------------------------ palette

BODY = (86, 90, 96)
# The desk is the one surface that has to read as a surface rather than as a shadow. At the old
# value (32, 35, 39) it was darker than the cabinet around it, so the whole console came out as one
# black block with brass edges, and the black grips disappeared into it.
#
# What it is now is what a driving desk actually is: painted steel, light grey, a shade warmer than
# the machined cabinet below it and clearly lighter than the charcoal instrument panel above it.
# That is the way real cabs are finished - light grey enamel inside, one dark panel for the
# instruments, black for anything the hand grips - and it is also what makes the piece readable:
# three materials at three values instead of one black mass.
DESK = (112, 115, 120)
DESK_LIGHT = (152, 156, 162)
PANEL = (54, 57, 62)
DIAL_FACE = (22, 24, 28)
DIAL_RING = (150, 120, 70)
DIAL_TICK = (226, 220, 205)
DIAL_NEEDLE = (196, 66, 54)
DIAL_NEEDLE_2 = (230, 232, 236)
SCREEN_GLASS = (10, 14, 16)
SCREEN_GREEN = (96, 208, 138)
SCREEN_AMBER = (222, 168, 60)
SCREEN_CYAN = (96, 176, 214)
KNOB = (28, 28, 32)
KNOB_HIGHLIGHT = (52, 52, 58)
KNOB_RED = (138, 40, 34)
SLOT = (20, 22, 25)
SLOT_LIGHT = (64, 68, 74)


def noise(value: int, spread: int, rng: random.Random) -> int:
    return max(0, min(255, value + rng.randint(-spread, spread)))


def shaded(base, row: float, rng: random.Random, spread: int = 4) -> tuple:
    return tuple(noise(int(c * row), spread, rng) for c in base) + (255,)


# ------------------------------------------------------------------ textures


def brushed(base, size, seed, vertical, spread, grain):
    """
    A metal surface at the resolution the face it is sampled by actually needs.

    <b>Why 64 and not 16.</b> The cabinet's faces are fourteen to fifteen units across, and a face
    samples a window of its own size out of UV space - one texel per model unit on a 16-pixel
    image. At that scale a texture can only be a flat colour: anything drawn on it is a patch a
    full unit wide, which is how this block first came out as a black slab with grey blemishes on
    it. Sixty-four texels across the same face is a quarter-unit each, and a quarter unit is where
    grain stops being a blemish and starts being a surface.
    """
    rng = random.Random(seed)
    image = Image.new("RGBA", (size, size))
    pixels = image.load()
    for line in range(size):
        # A slow drift rather than a per-line roll of the dice: the streak follows the length of the
        # sheet, so neighbouring lines differ by a shade and the whole reads as a brushed surface.
        # A per-line random offset of the full spread is a banding pattern, which is what the first
        # attempt at this produced.
        shift = int(spread * math.sin(line * 0.31) + rng.randint(-2, 2))
        for t in range(size):
            value = tuple(max(0, min(255, c + shift + rng.randint(-grain, grain))) for c in base)
            x, y = (line, t) if vertical else (t, line)
            pixels[x, y] = value + (255,)
    return image


TEXTURE_PX = 64


def body_texture(seed: int = 0xCA8) -> Image.Image:
    """The cabinet: brushed steel, brushed vertically, as a folded steel panel is."""
    return brushed(BODY, TEXTURE_PX, seed, vertical=True, spread=5, grain=3)


def desk_texture(seed: int = 0xDE5) -> Image.Image:
    """The desk surface: painted steel, fine grain, a few short scuffs."""
    image = brushed(DESK, TEXTURE_PX, seed, vertical=False, spread=4, grain=3)
    rng = random.Random(seed + 1)
    pixels = image.load()
    for _ in range(6):
        y = rng.randint(4, TEXTURE_PX - 4)
        x0 = rng.randint(2, TEXTURE_PX - 12)
        for x in range(x0, min(TEXTURE_PX - 2, x0 + rng.randint(3, 9))):
            pixels[x, y] = DESK_LIGHT + (255,)
    return image


def panel_texture(seed: int = 0x9A2) -> Image.Image:
    """
    The instrument panel: matte charcoal with a fine horizontal roll.

    Nothing isolated is drawn on it - the panel's edges are the steel frame that is modelled around
    the instruments, because at one texel per unit a painted line would be a whole unit wide.
    """
    return brushed(PANEL, TEXTURE_PX, seed, vertical=False, spread=3, grain=2)


def slot_texture(seed: int = 0x510) -> Image.Image:
    """
    The throttle's slot plate: near-black, with a bright groove down the middle.

    The groove is what makes a flat quad read as a recess. Its two pixels are the only light on the
    plate, which is what a milled slot looks like from standing height.
    """
    rng = random.Random(seed)
    image = Image.new("RGBA", (16, 16))
    pixels = image.load()
    for y in range(16):
        for x in range(16):
            row = 1.0 if y % 4 else 0.9
            pixels[x, y] = shaded(SLOT, row, rng, 2)
    for x in range(16):
        pixels[x, 7] = SLOT_LIGHT + (255,)
        pixels[x, 8] = SLOT_LIGHT + (255,)
    return image


def _dial(image: Image.Image, cx: float, cy: float, r: float, marks: list[float],
          ring: tuple, red_arc: tuple[float, float] | None = None) -> None:
    """
    One dial printed on the texture: a ring, its marks, the overspeed arc. No needle.

    The needle is drawn by the renderer, because it moves - a painted one would be a dial that
    always reads the same number. What is painted here is the part that does not move: the scale
    the needle is read against.

    Coordinates are in texels, and the caller sizes them: the gauge texture is 64 square, so the
    5.4 x 4.95 UV window the dial's face samples is 21.6 x 19.8 texels. At 16 square the same
    window was under six texels across, which is not enough for a ring and a scale - the first
    version proved it by painting nine marks at two radii into that space and coming out as one
    white blob. Resolution, not geometry, was the thing missing.

    Angles in degrees, 0 = up, positive = toward the driver's left, matching
    `CabPanel.needleAngle` and therefore the needle itself.
    """
    pixels = image.load()
    size = image.width

    def put(px: float, py: float, colour) -> None:
        ix, iy = int(round(px)), int(round(py))
        if 0 <= ix < size and 0 <= iy < size:
            pixels[ix, iy] = colour + (255,)

    steps = 120
    for i in range(steps):
        angle = math.radians(i * 360.0 / steps)
        put(cx + r * math.sin(angle), cy - r * math.cos(angle), ring)
    for angle_deg in marks:
        angle = math.radians(angle_deg)
        for t in (1.0, 2.0, 3.0):
            put(cx + (r - t) * math.sin(angle), cy - (r - t) * math.cos(angle), DIAL_TICK)
    if red_arc is not None:
        low, high = red_arc
        for i in range(6):
            angle = math.radians(low + (high - low) * i / 5.0)
            put(cx + (r - 5.0) * math.sin(angle), cy - (r - 5.0) * math.cos(angle), DIAL_NEEDLE)


GAUGE_PX = 64


def gauge_texture(kind: str) -> Image.Image:
    """
    One dial face, drawn into the 5.4 x 4.95 window its face samples.

    <b>64 square, while the rest of the block's textures are 16.</b> The window is a fraction of the
    UV space, not of the image, so a 64-pixel texture puts 21.6 texels across this 3.6-unit face
    instead of 5.4. That is what a printed scale needs; a 16-pixel gauge cannot hold a ring and
    nine marks, and at this size the dials are the one thing on the console a player reads at a
    glance. Different textures in one model may be different sizes - the UV is what is shared.

    The speedometer marks every thirty degrees across the whole sweep and paints its top end red,
    which is the overspeed arc; the brake gauge carries a red arc over the high end too, where a
    brake's full service application sits.
    """
    s = GAUGE_PX / 16.0
    image = Image.new("RGBA", (GAUGE_PX, GAUGE_PX), DIAL_FACE + (255,))
    marks = [-120.0 + 30.0 * i for i in range(9)]
    r = 2.15 * s
    if kind == "speed":
        _dial(image, 2.7 * s, 2.6 * s, r, marks, DIAL_RING, red_arc=(85.0, 125.0))
    else:
        _dial(image, 2.7 * s, 2.6 * s, r, marks, DIAL_RING, red_arc=(60.0, 125.0))
    return image


def screen_texture() -> Image.Image:
    """
    The digital readout's glass: dark, with a faint scan and a highlight along the top.

    Nothing is painted on it, because the three digits and the load bar are drawn by the renderer
    from the block entity's numbers. A painted reading would be a screen that always says the same
    thing, which is the reason the first version of this block read as furniture.
    """
    image = Image.new("RGBA", (16, 16), SCREEN_GLASS + (255,))
    pixels = image.load()
    for y in (2, 4, 6, 8, 10, 12, 14):
        for x in range(6):
            pixels[x, y] = (16, 22, 25, 255)
    for x in range(6):
        pixels[x, 0] = (34, 46, 52, 255)
    for x in range(6):
        pixels[x, 5] = (8, 11, 13, 255)
    return image


def knob_texture(red_band: bool = True) -> Image.Image:
    """
    A lever grip: black leather, and optionally a red band at the top.

    The band is what tells the two levers apart by feel and at a glance: the brake carries it, the
    reverser does not. Both are black otherwise, because a bright grip on a brake valve is a thing
    no locomotive has.
    """
    rng = random.Random(0xB4A if red_band else 0xB4B)
    image = Image.new("RGBA", (16, 16))
    pixels = image.load()
    for y in range(16):
        for x in range(16):
            pixels[x, y] = shaded(KNOB, 1.0 if y % 2 else 0.94, rng, 3)
    if red_band:
        for x in range(16):
            pixels[x, 0] = KNOB_RED + (255,)
            pixels[x, 1] = KNOB_RED + (255,)
    for x, y in ((3, 6), (12, 6), (3, 11), (12, 11)):
        pixels[x, y] = KNOB_HIGHLIGHT + (255,)
    return image


def button_atlas() -> Image.Image:
    """
    A swatch strip: each switch cap samples one block of it, so a 1.0-unit cap is flat colour.

    Painting six separate 16x16 button textures would be six files to hold six colours. A strip is
    one file, and a face that samples inside a uniform block cannot show a seam.

    The blocks are 4x4, in a 3 by 2 grid. They used to be 2x2, which is too small for the sampling
    window the UV check allows: a 1.0-unit face is permitted a window up to 1.55 wide, and a window
    that size centred in a 2-texel block reaches into the next colour - every cap came out a muddy
    amber. At 4x4 the window sits well inside its own block.
    """
    colours = [
        (128, 132, 140),   # grey - ordinary switch
        (176, 128, 56),    # amber - secondary
        (168, 52, 46),     # red - emergency
        (72, 148, 96),     # green - permissive
        (216, 216, 212),   # white - lamp test
        (24, 24, 28),      # black - blanked off
    ]
    image = Image.new("RGBA", (16, 16), (24, 24, 28, 255))
    pixels = image.load()
    for i, colour in enumerate(colours):
        cx, cy = 4 * (i % 3), 4 * (i // 3)
        for dx in range(4):
            for dy in range(4):
                pixels[cx + dx, cy + dy] = colour + (255,)
    return image


def lamp_texture() -> Image.Image:
    """
    A white mask for everything the renderer lights: the two front lamps, the instrument wash and
    the switch state lamps.

    White because the renderer tints per vertex; a coloured texture here would multiply with that
    tint and no colour could ever be produced from it.
    """
    return Image.new("RGBA", (16, 16), (255, 255, 255, 255))


# ------------------------------------------------------------------ model helpers


def uv_window(size_u: float, size_v: float):
    return [0, 0, round(size_u, 3), round(size_v, 3)]


def box(frm, to, sides, uvs: dict | None = None):
    """
    One element.

    `sides` maps a face name to a texture key. `uvs`, when given, maps a face name to an explicit UV
    window; faces not listed get a window the size of that face.
    """
    x0, y0, z0 = frm
    x1, y1, z1 = to
    dx, dy, dz = x1 - x0, y1 - y0, z1 - z0

    extents = {
        "north": (dx, dy),
        "south": (dx, dy),
        "east": (dz, dy),
        "west": (dz, dy),
        "up": (dx, dz),
        "down": (dx, dz),
    }

    faces = {}
    for name, texture in sides.items():
        window = uvs.get(name) if uvs and name in uvs else uv_window(*extents[name])
        faces[name] = {"uv": list(window), "texture": "#" + texture}

    return {
        "from": [round(v, 3) for v in frm],
        "to": [round(v, 3) for v in to],
        "faces": faces,
    }


ALL = ("north", "south", "east", "west", "up", "down")


def solid(texture: str) -> dict:
    return {side: texture for side in ALL}


def sides_only(texture: str, top: str | None = None) -> dict:
    """Every face but the underside, which nobody sees once the desk is on the floor."""
    out = {side: texture for side in ALL if side != "down"}
    if top is not None:
        out["up"] = top
    return out


def cap(index: int, frm, to) -> dict:
    """
    Per-face UVs for one switch cap: the centre of its 4x4 colour block in the button atlas.

    A cap is a small box, and its faces are not the same size, so one window cannot serve all six:
    a window that is 1:1 on the top is stretched 2:1 on a thin side, which the preflight rejects.
    """
    cx, cy = 4 * (index % 3) + 2.0, 4 * (index // 3) + 2.0
    dx, dy, dz = to[0] - frm[0], to[1] - frm[1], to[2] - frm[2]
    extents = {"north": (dx, dy), "south": (dx, dy), "east": (dz, dy), "west": (dz, dy),
               "up": (dx, dz), "down": (dx, dz)}
    out = {}
    for side, (du, dv) in extents.items():
        su, sv = min(1.55 * du, 1.9), min(1.55 * dv, 1.9)
        out[side] = [round(cx - su / 2, 3), round(cy - sv / 2, 3),
                     round(cx + su / 2, 3), round(cy + sv / 2, 3)]
    return out


# ------------------------------------------------------------------ geometry constants
#
# These mirror com.echorbit.railwayengineering.logic.CabPanel, which is what the hit test and the
# renderer use. They are repeated rather than imported because this script is Python; the preflight
# checks a few of them against the generated model, and the names match one for one so a change is
# easy to make in both places.

SWITCH_X = (7.6, 8.9, 10.2, 7.6, 8.9, 10.2)
SWITCH_Z = (2.9, 2.9, 2.9, 4.4, 4.4, 4.4)
SWITCH_Y0, SWITCH_Y1 = 8.2, 8.85

# The three engine keys, in the rank nearest the driver. One colour each, sampled from the button
# atlas: green run, amber idle, red stop. The colours are the control - the renderer lights the
# latched key and the caps are read in a glance from the seat.
ENGINE_X = (7.6, 8.9, 10.2)
ENGINE_Z = 1.55
ENGINE_Y0, ENGINE_Y1 = 8.2, 8.85
ENGINE_CAP_BLOCK = (3, 1, 2)

REVERSER = (2.4, 8.6, 4.5)
BRAKE = (12.5, 8.6, 4.5)
STEM = 0.34
STEM_TOP = 2.05
KNOB_HALF = 0.72
KNOB_H = 1.05

# Throttle: a lever in a quadrant, not a knob in a slot. The travel runs 68 degrees, idle laid
# back and full power pushed forward, and the renderer draws the arm and grip from these numbers.
THROTTLE = (5.6, 8.6, 4.9)
QUADRANT_X0, QUADRANT_X1 = 4.7, 6.5
QUADRANT_Z0, QUADRANT_Z1 = 3.4, 6.6
QUADRANT_TOP = 8.34


# ------------------------------------------------------------------ model


def build_model(handles: bool, engine_keys: bool = True) -> dict:
    """
    The console.

    `handles` bakes the three grips in at their rest position; it is what the item model needs and
    what the block model must not have, since the renderer draws them there every frame.

    `engine_keys` is the one thing that separates the two consoles this mod ships. The rank of three
    diesel keys belongs to a locomotive whose engine this desk is wired to; a train that gets its
    rotation from somewhere else has nothing for them to command, and a key that presses into an
    empty address is a control that lies. Everything else on the desk - the three handles, the six
    switch caps, the instruments - is the same in both, so the plain console is this model with that
    one rank left out and the desk flat where it stood.
    """
    elements = []

    # -- chassis -----------------------------------------------------------
    # Full width, 0 to 16, on every piece of shared furniture: plinth, cabinet, desk, brass lip,
    # panel, ledge and hood.
    #
    # This is not a matter of taste. The console is placed against an ATC unit, and the two are
    # the same cabinet seen from different sides; a piece inset by half a unit leaves a visible
    # seam where the two blocks should meet, and an inset of two units (plinth against a cabinet
    # inset by one) leaves a gap you can see the floor through. The collision shape was full width
    # all along, so an inset model also disagreed with what the player can lean on.
    #
    # Side faces end up coplanar with the neighbouring block's side faces. Facing sides are
    # back-faces to each other and culled, so filling the cell does not produce z-fighting.
    elements.append(box((0, 0, 1.5), (16, 2, 15.2), sides_only("body")))
    elements.append(box((0, 2, 1.9), (16, 7.4, 14.6), sides_only("body")))
    # Desk surface: edge to edge, so the two desks read as one run of worktop.
    elements.append(box((0, 7.4, 1.2), (16, 8.2, 14.8), solid("desk")))
    # Brass lip along the driver's edge: the only bright line on the desk.
    elements.append(box((0, 7.55, 1.05), (16, 7.95, 1.5), solid("brass")))

    # -- instrument panel -------------------------------------------------
    elements.append(box((0, 8.2, 12.8), (16, 14.4, 14.6), sides_only("panel")))
    # Steel frame around the instrument cluster. This is the line that turns a flat black wall into
    # a panel with the instruments recessed into it, and it is drawn as geometry rather than as
    # texture because at one texel per unit a painted line would be a unit wide.
    #
    # It stops above the key/e-stop strip (y 9.2) so it never crosses either of them, and it is set
    # back from the dial bezels (z 12.72 against their 12.45) so the dials still stand proud.
    elements.append(box((1.10, 9.2, 12.72), (1.75, 12.95, 12.82), sides_only("body")))
    elements.append(box((14.25, 9.2, 12.72), (14.90, 12.95, 12.82), sides_only("body")))
    elements.append(box((1.10, 12.55, 12.72), (14.90, 12.95, 12.82), sides_only("body")))
    # Ledge under the panel's lower strip, where the key and the red button stand. Without it those
    # two fittings float on the wall.
    elements.append(box((0, 8.2, 12.32), (16, 8.40, 12.88), sides_only("body")))
    # The back of the panel: louvres and a door seam, so the cabinet is not one blank slab when the
    # driver walks round it. Dark, thin, and proud - a slot that is painted would be a unit wide.
    for y in (9.6, 10.7, 11.8, 12.9):
        elements.append(box((1.4, y, 14.6), (14.6, y + 0.16, 14.68),
                            {"south": "slot", "east": "slot", "west": "slot",
                             "up": "slot", "down": "slot"}))
    elements.append(box((7.9, 2.6, 14.6), (8.1, 7.2, 14.66),
                        {"south": "slot", "east": "slot", "west": "slot",
                         "up": "slot", "down": "slot"}))
    # Hood: flush with the panel's top, reaching over the dials to shade them.
    #
    # All six faces, and the underside is the one that matters. The hood reaches back to z 15.5
    # while the panel stops at 14.6, so the last nine tenths of a unit of it overhangs nothing at
    # all: from the back, at eye level, the underside is in plain sight. Left open it is a hole
    # through the block - the inside of the hood is not drawn, so the sky shows through the gap and
    # the console looks like it has lost a face.
    elements.append(box((0, 14.4, 12.45), (16, 15.3, 15.5), solid("body")))

    # Two dials, each a brass bezel standing proud of the panel.
    for x0 in (1.7, 10.7):
        elements.append(box(
            (x0, 9.3, 12.45), (x0 + 3.6, 12.6, 12.85),
            {"north": "gauge_speed" if x0 < 8 else "gauge_pressure",
             "south": "brass", "east": "brass", "west": "brass", "up": "brass", "down": "brass"},
            uvs={"north": [0, 0, 5.4, 4.95]}))

    # The screen between them: inset, so its bezel is the panel itself.
    elements.append(box(
        (6.0, 9.1, 12.5), (10.0, 12.6, 12.85),
        {"north": "screen", "south": "body", "east": "body", "west": "body", "up": "body",
         "down": "body"},
        uvs={"north": [0, 0, 6.0, 5.25]}))

    # -- front lamps: housings only; the renderer lights the glass -------------------------
    # Above the dials, where a locomotive carries its marker lights, and high enough that the
    # driver's own body does not hide them from the platform.
    for x0 in (1.0, 12.6):
        elements.append(box((x0, 13.0, 12.7), (x0 + 1.4, 14.0, 12.88), solid("panel")))

    # -- panel strip: key and emergency button ------------------------------------------
    elements.append(box((2.0, 8.45, 12.35), (3.2, 9.15, 12.75), solid("brass")))
    # The key slot: a black notch in the brass, so the key reads as a key and not as a bolt.
    elements.append(box((2.45, 9.15, 12.4), (2.75, 9.22, 12.7), solid("buttons")))
    e_frm, e_to = (13.0, 8.35, 11.8), (14.4, 9.0, 12.75)
    elements.append(box(e_frm, e_to, solid("buttons"), uvs=cap(2, e_frm, e_to)))

    # -- handles: brackets and the throttle slot ----------------------------------------
    # The brackets stay in the model; the levers themselves are drawn, because they turn.
    elements.append(box((1.8, 8.2, 3.9), (3.0, 8.62, 5.1), sides_only("brass")))
    elements.append(box((11.9, 8.2, 3.9), (13.1, 8.62, 5.1), sides_only("brass")))
    # The throttle quadrant: a dark plate on the desk with two brass cheeks the lever swings
    # between. The arm and grip are drawn by the renderer - this is the stand they work in.
    elements.append(box((QUADRANT_X0, 8.2, QUADRANT_Z0), (QUADRANT_X1, QUADRANT_TOP, QUADRANT_Z1),
                        sides_only("slot", top="slot")))
    elements.append(box((5.0, QUADRANT_TOP, 4.5), (5.3, 8.95, 5.3), sides_only("brass")))
    elements.append(box((5.9, QUADRANT_TOP, 4.5), (6.2, 8.95, 5.3), sides_only("brass")))

    if handles:
        # -- grips, baked at rest (item model only) --------------------------------
        for (px, py, pz), grip in ((REVERSER, "knob_black"), (BRAKE, "knob")):
            elements.append(box((px - STEM, py, pz - STEM), (px + STEM, py + STEM_TOP, pz + STEM),
                                sides_only("steel")))
            elements.append(box((px - KNOB_HALF, py + STEM_TOP, pz - KNOB_HALF),
                                (px + KNOB_HALF, py + STEM_TOP + KNOB_H, pz + KNOB_HALF),
                                solid(grip)))
        # The throttle lever, baked upright: an element cannot be rotated, and standing straight up
        # is what it is nearest to at rest.
        tx, ty, tz = THROTTLE
        elements.append(box((tx - STEM, ty, tz - STEM), (tx + STEM, ty + STEM_TOP, tz + STEM),
                            sides_only("steel")))
        elements.append(box((tx - KNOB_HALF, ty + STEM_TOP, tz - KNOB_HALF),
                            (tx + KNOB_HALF, ty + STEM_TOP + KNOB_H, tz + KNOB_HALF),
                            solid("brass_light")))

    # -- switch clusters ---------------------------------------------------------------
    for i, x0 in enumerate(SWITCH_X):
        frm, to = (x0, SWITCH_Y0, SWITCH_Z[i]), (x0 + 1.0, SWITCH_Y1, SWITCH_Z[i] + 1.0)
        elements.append(box(frm, to, sides_only("buttons"), uvs=cap(0, frm, to)))

    # -- engine keys: the rank in front of the switch clusters ---------------------------
    # Same size and pitch as a switch cap, so the desk reads as one control panel; a different
    # colour apiece, because these three are a selector and the switch rank above them is not.
    #
    # Left out of the plain console, which leaves the flat in front of the switch ranks bare - the
    # same desk a driver had before this mod shipped a diesel key at all.
    if engine_keys:
        for i, x0 in enumerate(ENGINE_X):
            frm, to = (x0, ENGINE_Y0, ENGINE_Z), (x0 + 1.0, ENGINE_Y1, ENGINE_Z + 1.0)
            elements.append(box(frm, to, sides_only("buttons"),
                                uvs=cap(ENGINE_CAP_BLOCK[i], frm, to)))

    return {
        "textures": {
            "particle": f"{MOD}:block/cab_body",
            "body": f"{MOD}:block/cab_body",
            "desk": f"{MOD}:block/cab_desk",
            "panel": f"{MOD}:block/cab_panel",
            "slot": f"{MOD}:block/cab_slot",
            "gauge_speed": f"{MOD}:block/cab_gauge_speed",
            "gauge_pressure": f"{MOD}:block/cab_gauge_pressure",
            "screen": f"{MOD}:block/cab_screen",
            "knob": f"{MOD}:block/cab_knob",
            "knob_black": f"{MOD}:block/cab_knob_black",
            "buttons": f"{MOD}:block/cab_buttons",
            "brass": f"{MOD}:block/cab_brass",
            "brass_light": f"{MOD}:block/cab_brass_light",
            "steel": f"{MOD}:block/retarder_cap_steel",
        },
        "elements": elements,
    }


DISPLAY = {
    "gui": {"rotation": [30, 225, 0], "translation": [0, 0.25, 0], "scale": [0.6, 0.6, 0.6]},
    "fixed": {"rotation": [0, 180, 0], "translation": [0, 0, 0], "scale": [1, 1, 1]},
    "ground": {"rotation": [0, 0, 0], "translation": [0, 3, 0], "scale": [0.3, 0.3, 0.3]},
    "thirdperson_righthand": {
        "rotation": [75, 45, 0], "translation": [0, 2.5, 0], "scale": [0.375, 0.375, 0.375]},
    "firstperson_righthand": {
        "rotation": [0, 45, 0], "translation": [0, 0, 0], "scale": [0.4, 0.4, 0.4]},
}


def write(path: Path, payload) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    print(f"  wrote {path.relative_to(ROOT)}")


def main() -> int:
    print("textures")
    for name, image in (
        ("cab_body", body_texture()),
        ("cab_desk", desk_texture()),
        ("cab_panel", panel_texture()),
        ("cab_slot", slot_texture()),
        ("cab_gauge_speed", gauge_texture("speed")),
        ("cab_gauge_pressure", gauge_texture("pressure")),
        ("cab_screen", screen_texture()),
        ("cab_knob", knob_texture(True)),
        ("cab_knob_black", knob_texture(False)),
        ("cab_buttons", button_atlas()),
        ("cab_lamp", lamp_texture()),
    ):
        image.save(ASSETS / f"textures/block/{name}.png")
        print(f"  wrote {name}.png")

    print("models")
    # Two consoles, one generator: the diesel one carries the rank of engine keys, the plain one is
    # the same desk without it. They are separate blocks with separate models because a model is
    # what the player reads the block as, and a key that is absent from the model must be absent
    # from the click test too.
    for name, keys in (("driver_cab", True), ("train_cab", False)):
        write(ASSETS / f"models/block/{name}.json", build_model(False, keys))
        item = build_model(True, keys)
        item["display"] = DISPLAY
        write(ASSETS / f"models/item/{name}.json", item)

    print("blockstate")
    for name in ("driver_cab", "train_cab"):
        write(ASSETS / f"blockstates/{name}.json", {
            "variants": {
                "facing=north": {"model": f"{MOD}:block/{name}"},
                "facing=east": {"model": f"{MOD}:block/{name}", "y": 90},
                "facing=south": {"model": f"{MOD}:block/{name}", "y": 180},
                "facing=west": {"model": f"{MOD}:block/{name}", "y": 270},
            }
        })
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
