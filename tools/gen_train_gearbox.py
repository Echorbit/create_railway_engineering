"""Generate the train gearbox model, blockstate and its three textures.

Run from the repository root:  python tools/gen_train_gearbox.py

Appearance reference: Create's clutch. The housing, the two end plates and the frame around them are
the clutch's own shapes; the only deliberate changes are the ones asked for in play:

  * the two shoulder bands beside the red friction band are silver grey, not brown - a steel collar
    rather than a second brass ring;
  * the frame ring visible between each plate and the block's rim is blue on the input end and
    yellow on the output end, so the two ends of a transmission are told apart at a glance.

Everything else - the copper face, the dark hub, the red band, the grey rim - is Create's own art,
redrawn here pixel for pixel rather than referenced, because a few of those pixels are the ones we
recolour and a texture we cannot edit is a texture we cannot ship.

Layout of the block model (block units, facing up). The model's +Y is the OUTPUT; -Y is the INPUT,
and the blockstate rotates +Y onto the block's FACING, which is the block's output face:

    y=16  [ yellow ring ][ copper end plate ][ yellow ring ]
    ...
    y=0   [ blue ring ][ copper end plate ][ blue ring ]

Faces carry UV windows the size of their own face, which is the rule the model preflight checks
("model face UV ratio"): a face 12.1 units across must have a 12.1 unit window, or the texture is
stretched by an amount nobody wrote down. The plates are 12.1 square because Create's are 1.95 to
14.05, and their windows are 1.95 to 14.05 for the same reason.
"""

from __future__ import annotations

import json
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "src/main/resources/assets/create_railway_engineering"
MOD = "create_railway_engineering"

# ------------------------------------------------------------------ source art

# Create's clutch_off.png, verbatim. Brown housing with a red friction band across the middle; rows
# 6 and 9 are the shoulders either side of that band, which is the pair this generator recolours.
CLUTCH = [
    "50535160635f60635f82878446321c664a295e43246549285e43246549285f432446321c82878460635f60635f404543",
    "60635f8287849aa49da8b3ab553a1f70522e79593370522e70522e70522e876438553a1f8f96918f9691828784505351",
    "60635f9aa49d46321c4e361c5a442470522e79593381603979593370522e876438553a1f553b1f46321c707570505351",
    "60635fa8b3ab46321c6c4e2d5a442470522e7a5a3481603979593370522e7657315a442465492846321c828784505351",
    "60635f9aa49d46321c6c4e2d614b2e7a5a347858327a5a348764386f512e644c2e5a442470512c46321c8f9691505351",
    "686c688f969146321c5a4424553a1f70522e70522e70522e87643870522e785832553a1f553a1f46321c828784585b58",
    "60635f9aa49d2c020040010146321c553a1f553a1f553a1f5a44245a4424553a1f46321c4701022c0300707570505351",
    "60635fa8b3ab4001014701024001014b01015801015801015801014b0101580101470102400101380101828784505351",
    "686c688f96913801014001014701025801014001015801014701025801014b0101400101470102400101828784505351",
    "60635f9aa49d2c020047010246321c553a1f553a1f5a4424553a1f553a1f5a442446321c4001012c0300707570505351",
    "686c689aa49d46321c553a1f553a1f664a2970522e795933664a2979593370522e553a1f553a1f46321c828784585b58",
    "60635f8f969146321c6b4d2c5a442470522e7a5a34816039795933816039795933614b2e65492846321c828784505351",
    "60635f8f969146321c6448285a442482613a70522e81603979593370522e8160395a44246f512b46321c828784505351",
    "60635f82878446321c5a3f23553a1f78583670522e7a5a3487643870522e7a5a34553a1f553b1f46321c707570505351",
    "60635f707570828784828784553a1f70522e70522e70522e87643870522e876438553a1f828784707570707570505351",
    "404543505351505351686c6846321c664a295e43246549285e43246549285f432446321c60635f505351505351353b39",
]


# Create's andesite_funnel_frame.png, verbatim: the dark frame the block's two axial faces show
# around the end plate. The plate covers the middle of it, so only the frame's outer two rows are
# ever seen - which is exactly where the end markers go.
FRAME = [
    "50535160635f60635f60635f686c6860635f686c6860635f60635f60635f686c68686c6860635f60635f60635f404543",
    "60635f8287849aa49da8b3ab9aa49d8f96919aa49da8b3ab8f96918287848287849aa49d8f96918f9691828784505351",
    "60635f9aa49d000000000000000000000000000000000000000000000000000000000000000000000000707570505351",
    "60635fa8b3ab000000000000000000000000000000000000000000000000000000000000000000000000828784505351",
    "60635f9aa49d0000000000000000000000000000000000000000000000000000000000000000000000008f9691505351",
    "686c688f9691000000000000000000000000000000000000000000000000000000000000000000000000828784585b58",
    "60635f9aa49d000000000000000000000000000000000000000000000000000000000000000000000000707570505351",
    "60635fa8b3ab000000000000000000000000000000000000000000000000000000000000000000000000828784505351",
    "686c688f9691000000000000000000000000000000000000000000000000000000000000000000000000828784505351",
    "60635f9aa49d000000000000000000000000000000000000000000000000000000000000000000000000707570505351",
    "686c689aa49d000000000000000000000000000000000000000000000000000000000000000000000000828784585b58",
    "60635f8f9691000000000000000000000000000000000000000000000000000000000000000000000000828784505351",
    "60635f8f9691000000000000000000000000000000000000000000000000000000000000000000000000828784505351",
    "60635f828784000000000000000000000000000000000000000000000000000000000000000000000000707570505351",
    "60635f707570828784828784828784828784707570828784828784707570828784828784828784707570707570505351",
    "404543505351505351494c4a505351505351505351505351494c4a505351505351505351505351505351505351353b39",
]

# ------------------------------------------------------------------ palette

# The three colours this generator adds. Steel matches the retarder parts (RGB 105/110/118 family);
# blue and yellow mark the input and the output end.
STEEL_LOW = (0x5B, 0x60, 0x68)
STEEL_HIGH = (0x8A, 0x91, 0x9C)

END_MARK = {"in": (0x24, 0x50, 0xD8), "out": (0xF5, 0xC2, 0x00)}

# The frame is 16x16 on a 16-unit face, and the end plate covers 1.95 to 14.05 of it: what is left
# visible is the frame's outermost row (0) and the one just inside it (1). The marker therefore goes
# on index 1 - between the block's dark rim and the plate's edge, which is where the reference
# screenshots put it.
MARK_ROW = 1


def rows(table: list[str]) -> list[list[tuple[int, int, int, int]]]:
    out = []
    for row in table:
        assert len(row) in (16 * 6, 16 * 8), "a texture row must be 16 pixels"
        step = len(row) // 16
        pixels = []
        for p in range(16):
            chunk = row[p * step:(p + 1) * step]
            rgb = tuple(int(chunk[i:i + 2], 16) for i in range(0, 6, 2))
            alpha = int(chunk[6:8], 16) if step == 8 else 255
            pixels.append((*rgb, alpha))
        out.append(pixels)
    return out


def to_image(pixels) -> Image.Image:
    image = Image.new("RGBA", (16, 16))
    for y in range(16):
        for x in range(16):
            image.putpixel((x, y), pixels[y][x])
    return image


# ------------------------------------------------------------------ textures


def housing_texture() -> Image.Image:
    """The clutch housing with its two shoulder bands turned to steel.

    Row 6 and row 9 are the brown shoulders either side of the red friction band; columns 4 to 11 are
    the band's own width, while 2, 3, 12 and 13 are the dark maroon band ends and must stay. Each
    recoloured pixel keeps its own lightness, mapped onto a steel ramp, so the brushed texture the
    original has is preserved instead of being flattened to one grey.
    """
    pixels = rows(CLUTCH)
    for y in (6, 9):
        for x in range(4, 12):
            r, g, b, a = pixels[y][x]
            level = 0.299 * r + 0.587 * g + 0.114 * b
            t = max(0.0, min(1.0, (level - 50.0) / 22.0))
            v = [STEEL_LOW[i] + (STEEL_HIGH[i] - STEEL_LOW[i]) * t for i in range(3)]
            pixels[y][x] = (int(v[0]), int(v[1]), int(v[2]), a)
    return to_image(pixels)


def lamp_texture() -> Image.Image:
    """The redstone lamp strip, drawn as a pure brightness mask.

    The strip is a 2-unit-high band running round the four sides of the housing, which is where
    Create's clutch puts its own redstone band. It is drawn here rather than recoloured into the
    housing texture because it has to be lit in four different rhythms at runtime (see
    {@code GearboxLamp}) and a texture cannot change while the block is standing.

    Every row is identical and the only detail runs across the strip - dark at the two ends, white
    over the middle - so stretching it over a band six times wider than it is tall cannot look
    wrong. The colour is left white: the renderer tints it, and a coloured mask multiplied by an
    orange tint is how a lamp ends up brown.
    """
    image = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    for y in range(16):
        for x in range(16):
            edge = min(x, 15 - x) / 3.0
            t = max(0.0, min(1.0, edge))
            v = int(255 * (0.35 + 0.65 * t))
            image.putpixel((x, y), (v, v, v, 255))
    return image


def frame_texture(kind: str) -> Image.Image:
    """The dark axial frame with one row of it turned into the end marker.

    Only row/column 1 changes: the frame's outermost row stays dark, so the marker reads as an inset
    ring between the block's rim and the plate, not as a coloured edge on the outside of the block.
    The transparent middle is left alone - the end plate is drawn over it.
    """
    pixels = rows(FRAME)
    colour = END_MARK[kind]
    for i in range(1, 15):
        for x, y in ((MARK_ROW, i), (14, i), (i, MARK_ROW), (i, 14)):
            pixels[y][x] = (*colour, pixels[y][x][3])
    return to_image(pixels)


# ------------------------------------------------------------------ model

# The plates are Create's 1.95..14.05 squares, lifted 0.05 past the housing face so the two do not
# share a plane: coplanar faces are a z-fight, and a machine that shimmers is a machine that looks
# broken. The 0.05 also gives the plate a lip, which is how the clutch reads.
PLATE_MIN = 1.95
PLATE_MAX = 14.05
LIP = 0.05


def face(uv, texture, rotation=None):
    out = {"uv": [round(v, 3) for v in uv], "texture": texture}
    if rotation is not None:
        out["rotation"] = rotation
    return out


def build_model() -> dict:
    plate_side = [0, 0, PLATE_MAX - PLATE_MIN, 1 + LIP]
    plate_face = [PLATE_MIN, PLATE_MIN, PLATE_MAX, PLATE_MAX]

    elements = [
        {
            # Housing. Square in plan, so it reads the same whichever way the block is turned.
            #
            # The four sides carry the clutch art turned a quarter turn (uv rotation 270). That is
            # not a detail: the art is drawn for a block whose axis runs left-to-right across the
            # picture, so its redstone band is a horizontal stripe. This model's axis is +Y - up the
            # picture - and a band that runs across the axis instead of along it reads as a brake
            # collar, not as the line the force travels down. Create's own gearshift applies the
            # same 270 to the same texture for the same reason.
            "from": [0, 0, 0],
            "to": [16, 16, 16],
            "faces": {
                "north": face([0, 0, 16, 16], "#housing", 270),
                "east": face([0, 0, 16, 16], "#housing", 270),
                "south": face([0, 0, 16, 16], "#housing", 270),
                "west": face([0, 0, 16, 16], "#housing", 270),
                "up": face([0, 0, 16, 16], "#frame_out", 180),
                "down": face([0, 0, 16, 16], "#frame_in"),
            },
        },
        {
            # The shaft itself: a stub at each end, standing proud of the end plate.
            #
            # Two stubs rather than one bar through the block. The middle of a bar would be inside a
            # solid housing and therefore never drawn, so a bar would be 16 units of geometry nobody
            # can see - but it would still have to satisfy the uv window rule, and a 16.6-unit face
            # with a 16-unit window is a texture stretched by a number nobody wrote down. A stub is
            # 0.35 units long, its uv window is 0.35, and the rule is satisfied by construction.
            #
            # The stubs are what makes the block read as a transmission instead of a box: the end
            # plate alone shows a painted hub, and a painted hub does not explain where the force
            # goes.
            "name": "AxisOut",
            "from": [6, 16, 6],
            "to": [10, 16.35, 10],
            "faces": {
                "north": face([6, 0, 10, 0.35], "#axis"),
                "east": face([6, 0, 10, 0.35], "#axis"),
                "south": face([6, 0, 10, 0.35], "#axis"),
                "west": face([6, 0, 10, 0.35], "#axis"),
                "up": face([6, 6, 10, 10], "#axis_top"),
            },
        },
        {
            "name": "AxisIn",
            "from": [6, -0.35, 6],
            "to": [10, 0, 10],
            "faces": {
                "north": face([6, 0, 10, 0.35], "#axis"),
                "east": face([6, 0, 10, 0.35], "#axis"),
                "south": face([6, 0, 10, 0.35], "#axis"),
                "west": face([6, 0, 10, 0.35], "#axis"),
                "down": face([6, 6, 10, 10], "#axis_top"),
            },
        },
        {
            # Output plate: +Y, the face the block's FACING points at.
            "from": [PLATE_MIN, 15, PLATE_MIN],
            "to": [PLATE_MAX, 16 + LIP, PLATE_MAX],
            "faces": {
                "up": face(plate_face, "#plate"),
                "north": face(plate_side, "#housing"),
                "east": face(plate_side, "#housing"),
                "south": face(plate_side, "#housing"),
                "west": face(plate_side, "#housing"),
            },
        },
        {
            # Input plate: -Y, the face that reads the source and joins no network.
            "from": [PLATE_MIN, -LIP, PLATE_MIN],
            "to": [PLATE_MAX, 1, PLATE_MAX],
            "faces": {
                "down": face(plate_face, "#plate"),
                "north": face(plate_side, "#housing"),
                "east": face(plate_side, "#housing"),
                "south": face(plate_side, "#housing"),
                "west": face(plate_side, "#housing"),
            },
        },
    ]

    return {
        "textures": {
            "particle": f"{MOD}:block/train_gearbox_housing",
            "housing": f"{MOD}:block/train_gearbox_housing",
            "frame_in": f"{MOD}:block/train_gearbox_frame_in",
            "frame_out": f"{MOD}:block/train_gearbox_frame_out",
            "plate": "create:block/gearbox",
            "axis": "create:block/axis",
            "axis_top": "create:block/axis_top",
        },
        "elements": elements,
    }


# ------------------------------------------------------------------ item model


def build_item() -> dict:
    """The inventory form: the same housing, laid along Z, with one continuous shaft.

    <p>Create's own clutch does exactly this, and the difference from the block model is not
    decoration. A block's shaft is supplied by whatever it is bolted to, so `gearshift/block` has no
    shaft element at all - there is always a neighbour to fill the gap, and a shaft drawn inside the
    housing would be geometry nobody sees. An item has no neighbour: dropped on the ground, held in
    hand, or laid out on a GUI, a clutch with no shaft reads as a painted cube. So the item model
    carries a full 6..10 bar from z=0 to z=16, which is the one visible thing the block model cannot
    have.

    <p>Laid along Z rather than Y, again following `create:block/clutch/item`. The block rotates a
    +Y model onto its FACING; the item is shown at a fixed angle, and Create's fixed angle assumes a
    Z-aligned model (`display.fixed` of 0/90/0).

    <p>Geometry, textures and per-face uv rotations are Create's, unchanged, except for the two
    frames: the south end (z=16, the output) carries the yellow ring, the north end the blue one.
    """
    plate = [0, 0, PLATE_MAX - PLATE_MIN, 1 + LIP]
    face_uv = [PLATE_MIN, PLATE_MIN, PLATE_MAX, PLATE_MAX]
    shaft_side = [6, 0, 10, 16]
    shaft_end = [6, 6, 10, 10]

    elements = [
        {
            # Housing, axis along Z: the two axial faces carry the frames, the other four the
            # clutch art. The side rotations are Create's own, per face rather than one value for
            # all four - the art has a lit top-left corner, and turning every side the same way
            # puts that corner on four different edges.
            "from": [0, 0, 0],
            "to": [16, 16, 16],
            "faces": {
                "north": face([0, 0, 16, 16], "#frame_in"),
                "east": face([0, 0, 16, 16], "#housing"),
                "south": face([0, 0, 16, 16], "#frame_out"),
                "west": face([0, 16, 16, 0], "#housing", 180),
                "up": face([0, 0, 16, 16], "#housing", 270),
                "down": face([0, 0, 16, 16], "#housing", 90),
            },
        },
        {
            # Output plate, z=16.
            "from": [PLATE_MIN, PLATE_MIN, 16],
            "to": [PLATE_MAX, PLATE_MAX, 15],
            "faces": {
                "south": face(face_uv, "#plate"),
                "east": face([15, 2, 16, 14], "#plate"),
                "west": face([0, 2, 1, 14], "#plate"),
                "up": face([2, 0, 14, 1], "#plate"),
                "down": face([2, 15, 14, 16], "#plate"),
            },
        },
        {
            # Input plate, z=0.
            "from": [PLATE_MIN, PLATE_MIN, 1],
            "to": [PLATE_MAX, PLATE_MAX, 0],
            "faces": {
                "north": face(face_uv, "#plate"),
                "east": face([0, 2, 1, 14], "#plate"),
                "west": face([15, 2, 16, 14], "#plate"),
                "up": face([2, 0, 14, 1], "#plate", 180),
                "down": face([2, 15, 14, 16], "#plate", 180),
            },
        },
        {
            # The shaft, end to end. This is the element the block model deliberately lacks.
            "name": "Axis",
            "from": [6, 6, 0],
            "to": [10, 10, 16],
            "faces": {
                "north": face(shaft_end, "#axis_top", 180),
                "south": face(shaft_end, "#axis_top"),
                "east": face(shaft_side, "#axis", 90),
                "west": face(shaft_side, "#axis", 270),
                "up": face(shaft_side, "#axis"),
                "down": face(shaft_side, "#axis", 180),
            },
        },
    ]

    return {
        "credit": "Made with Blockbench",
        "parent": "block/block",
        "textures": {
            "particle": "create:block/axis",
            "housing": f"{MOD}:block/train_gearbox_housing",
            "frame_in": f"{MOD}:block/train_gearbox_frame_in",
            "frame_out": f"{MOD}:block/train_gearbox_frame_out",
            "plate": "create:block/gearbox",
            "axis": "create:block/axis",
            "axis_top": "create:block/axis_top",
        },
        "elements": elements,
        # Only `fixed`, exactly as Create writes it: block/block already supplies gui, ground and
        # both hands, and a model that overrides them has to re-derive numbers it does not own.
        "display": {
            "fixed": {"rotation": [0, 90, 0], "scale": [0.5, 0.5, 0.5]},
        },
    }


# ------------------------------------------------------------------ blockstate

# The model is drawn along +Y, so the variants are the standard directional ones: +Y has to land on
# the block's FACING, which is the output face. The Y angle is measured clockwise seen from above
# (vanilla lightning_rod / end_rod): north 0, east 90, south 180, west 270. The old table had east
# and west exchanged, which drew the yellow output ring on the input face when the block was
# FACING east or west - the model and the block's logic disagreed.
ROTATION = {
    "up": {},
    "down": {"x": 180},
    "north": {"x": 90},
    "south": {"x": 90, "y": 180},
    "east": {"x": 90, "y": 90},
    "west": {"x": 90, "y": 270},
}


def build_blockstate() -> dict:
    variants = {}
    for facing, rotation in ROTATION.items():
        variant = {"model": f"{MOD}:block/train_gearbox"}
        variant.update(rotation)
        variants[f"facing={facing}"] = variant
    return {"variants": variants}


def main() -> None:
    housing_texture().save(ASSETS / "textures/block/train_gearbox_housing.png")
    lamp_texture().save(ASSETS / "textures/block/train_gearbox_lamp.png")
    frame_texture("in").save(ASSETS / "textures/block/train_gearbox_frame_in.png")
    frame_texture("out").save(ASSETS / "textures/block/train_gearbox_frame_out.png")

    model_path = ASSETS / "models/block/train_gearbox.json"
    model_path.write_text(json.dumps(build_model(), indent=2) + "\n", encoding="utf-8")

    item_path = ASSETS / "models/item/train_gearbox.json"
    item_path.write_text(json.dumps(build_item(), indent=2) + "\n", encoding="utf-8")

    state_path = ASSETS / "blockstates/train_gearbox.json"
    state_path.write_text(json.dumps(build_blockstate(), indent=2) + "\n", encoding="utf-8")

    print("wrote train_gearbox_housing / frame_in / frame_out, block + item models, blockstate")


if __name__ == "__main__":
    main()
