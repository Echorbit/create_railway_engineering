"""Read a saved world's region files and print the pipework around a point.

The question this answers is a world question, not a code one: which pipes exist, which faces
they say they connect on, and what state the valves are in. Create has already written all of
that into the chunk's block states at save time, so the honest way to answer "is this line
connected" is to read the bytes the way the server reads them.

Usage:
    python tools/inspect_pipes.py <save-dir> <x> <y> <z> [radius]

Only the chunk columns within `radius` blocks of the point are read; whole region files are far
too big to walk when the question is about one machine.
"""

import os
import struct
import sys
import zlib

# ---------------------------------------------------------------- NBT

TAG_END, TAG_BYTE, TAG_SHORT, TAG_INT, TAG_LONG, TAG_FLOAT, TAG_DOUBLE = range(7)
TAG_BYTE_ARRAY, TAG_STRING, TAG_LIST, TAG_COMPOUND = 7, 8, 9, 10
TAG_INT_ARRAY, TAG_LONG_ARRAY = 11, 12


class Reader:
    def __init__(self, data):
        self.data = data
        self.at = 0

    def take(self, count):
        chunk = self.data[self.at:self.at + count]
        self.at += count
        return chunk

    def u8(self):
        return self.take(1)[0]

    def i8(self):
        return struct.unpack(">b", self.take(1))[0]

    def i16(self):
        return struct.unpack(">h", self.take(2))[0]

    def u16(self):
        return struct.unpack(">H", self.take(2))[0]

    def i32(self):
        return struct.unpack(">i", self.take(4))[0]

    def i64(self):
        return struct.unpack(">q", self.take(8))[0]

    def f32(self):
        return struct.unpack(">f", self.take(4))[0]

    def f64(self):
        return struct.unpack(">d", self.take(8))[0]

    def string(self):
        length = self.u16()
        return self.take(length).decode("utf-8", "replace")


def read_payload(reader, tag):
    if tag == TAG_BYTE:
        return reader.i8()
    if tag == TAG_SHORT:
        return reader.i16()
    if tag == TAG_INT:
        return reader.i32()
    if tag == TAG_LONG:
        return reader.i64()
    if tag == TAG_FLOAT:
        return reader.f32()
    if tag == TAG_DOUBLE:
        return reader.f64()
    if tag == TAG_BYTE_ARRAY:
        return reader.take(reader.i32())
    if tag == TAG_STRING:
        return reader.string()
    if tag == TAG_LIST:
        item = reader.u8()
        count = reader.i32()
        return [read_payload(reader, item) for _ in range(count)]
    if tag == TAG_COMPOUND:
        out = {}
        while True:
            kind = reader.u8()
            if kind == TAG_END:
                return out
            name = reader.string()
            out[name] = read_payload(reader, kind)
    if tag == TAG_INT_ARRAY:
        return [reader.i32() for _ in range(reader.i32())]
    if tag == TAG_LONG_ARRAY:
        return [reader.i64() for _ in range(reader.i32())]
    raise ValueError("unknown nbt tag %d at %d" % (tag, reader.at))


def read_nbt(data):
    reader = Reader(data)
    kind = reader.u8()
    if kind == TAG_END:
        return {}
    reader.string()  # root name
    return read_payload(reader, kind)


# ---------------------------------------------------------------- region

def chunk_bytes(region_path, chunk_x, chunk_z):
    """The compressed chunk payload at that column, or None when the slot is empty."""
    size = os.path.getsize(region_path)
    with open(region_path, "rb") as handle:
        header = handle.read(4096)
        if len(header) < 4096:
            return None
        slot = (chunk_x & 31) + (chunk_z & 31) * 32
        offset = struct.unpack(">I", header[slot * 4:slot * 4 + 4])[0]
        sector = offset >> 8
        if sector == 0:
            return None
        handle.seek(sector * 4096)
        length = struct.unpack(">I", handle.read(4))[0]
        compression = handle.read(1)[0]
        payload = handle.read(length - 1)
        if sector * 4096 + 4 + length > size:
            return None
    if compression == 1:
        import gzip
        return gzip.decompress(payload)
    if compression == 2:
        return zlib.decompress(payload)
    if compression == 3:
        return payload
    raise ValueError("compression %d" % compression)


# ---------------------------------------------------------------- chunk

def palette_entries(section):
    states = section.get("block_states")
    if not states:
        return []
    return states.get("palette", [])


def section_lookup(section):
    """A function from section-local index to (name, properties)."""
    palette = palette_entries(section)
    if not palette:
        return lambda index: ("minecraft:air", {})
    states = section["block_states"]
    if len(palette) == 1:
        entry = palette[0]
        return lambda index: (entry.get("Name", ""), entry.get("Properties", {}))
    bits = max(4, (len(palette) - 1).bit_length())
    data = states.get("data", [])
    per_long = 64 // bits
    mask = (1 << bits) - 1
    packed = []
    for value in data:
        value &= 0xFFFFFFFFFFFFFFFF
        for i in range(per_long):
            packed.append((value >> (i * bits)) & mask)

    def lookup(index):
        if index >= len(packed):
            return ("minecraft:air", {})
        entry = palette[packed[index]] if packed[index] < len(palette) else palette[0]
        return (entry.get("Name", ""), entry.get("Properties", {}))

    return lookup


INTERESTING = ("pipe", "valve", "pump", "tank", "fluid", "spout", "faucet", "hose", "portable")


def main():
    if len(sys.argv) < 5:
        print(__doc__)
        return 1
    save = sys.argv[1]
    px, py, pz = (int(v) for v in sys.argv[2:5])
    radius = int(sys.argv[5]) if len(sys.argv) > 5 else 24

    print("save  %s" % save)
    print("point %d %d %d  radius %d" % (px, py, pz, radius))

    chunk_lo_x = (px - radius) >> 4
    chunk_hi_x = (px + radius) >> 4
    chunk_lo_z = (pz - radius) >> 4
    chunk_hi_z = (pz + radius) >> 4

    found = []
    names_seen = {}
    chunks_read = 0
    for chunk_x in range(chunk_lo_x, chunk_hi_x + 1):
        for chunk_z in range(chunk_lo_z, chunk_hi_z + 1):
            region_x, region_z = chunk_x >> 5, chunk_z >> 5
            path = os.path.join(save, "region",
                                "r.%d.%d.mca" % (region_x, region_z))
            if not os.path.exists(path):
                continue
            try:
                raw = chunk_bytes(path, chunk_x, chunk_z)
            except Exception as error:  # noqa: BLE001 - a broken chunk is just skipped
                print("  ! %s chunk %d,%d: %s" % (path, chunk_x, chunk_z, error))
                continue
            if raw is None:
                continue
            chunks_read += 1
            root = read_nbt(raw)
            sections = root.get("sections", [])
            if os.environ.get("INSPECT_DEBUG"):
                print("  chunk %d,%d: %d bytes, %d sections, keys=%s"
                      % (chunk_x, chunk_z, len(raw), len(sections),
                         ",".join(sorted(root.keys()))[:120]))
            for section in sections:
                y0 = section.get("Y", 0)
                lookup = section_lookup(section)
                for index in range(4096):
                    name, props = lookup(index)
                    if not name or name == "minecraft:air":
                        continue
                    names_seen[name] = names_seen.get(name, 0) + 1
                    if not any(key in name for key in INTERESTING):
                        continue
                    lx = index & 15
                    lz = (index >> 4) & 15
                    ly = (index >> 8) & 15
                    bx = chunk_x * 16 + lx
                    by = y0 * 16 + ly
                    bz = chunk_z * 16 + lz
                    if abs(bx - px) > radius or abs(bz - pz) > radius:
                        continue
                    if abs(by - py) > 12:
                        continue
                    found.append((bx, by, bz, name, props))

    if os.environ.get("INSPECT_DEBUG"):
        print("\nchunks read %d, distinct names %d" % (chunks_read, len(names_seen)))
        for name, count in sorted(names_seen.items(), key=lambda kv: -kv[1])[:25]:
            print("  %5d  %s" % (count, name))

    found.sort()
    print("\n--- %d blocks in the window ---" % len(found))
    for bx, by, bz, name, props in found:
        faces = [k for k, v in props.items()
                 if k in ("north", "east", "south", "west", "up", "down") and str(v) == "true"]
        rest = {k: v for k, v in props.items()
                if k not in ("north", "east", "south", "west", "up", "down")}
        line = "(%4d %3d %4d) %-38s" % (bx, by, bz, name)
        if faces:
            line += " links=" + ",".join(faces)
        if rest:
            line += " " + " ".join("%s=%s" % item for item in sorted(rest.items()))
        print(line)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
