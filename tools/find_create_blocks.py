"""Walk every region file of a save and list the blocks whose name matches a keyword.

A save is the only place the server's own answer to "what is actually built here" is written
down, and Create records its pipe faces and valve states in the block state itself. This walks
region files with a palette pre-filter, so a chunk of snow costs almost nothing while a chunk
with pipework in it is decoded in full.

Usage:
    python tools/find_create_blocks.py <save-dir> [keyword ...]

Keywords default to Create's fluid parts. Output is one line per block, sorted by position, with
its state properties spelled out.
"""

import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import inspect_pipes as nbt  # noqa: E402

DEFAULT = ("fluid_valve", "fluid_pipe", "mechanical_pump", "fluid_tank", "spout", "faucet")


def palette_names(section):
    states = section.get("block_states")
    if not states:
        return []
    names = []
    for entry in states.get("palette", []):
        name = entry.get("Name", "")
        if name:
            names.append(name)
    return names


def walk_region(path, keys, out):
    with open(path, "rb") as handle:
        header = handle.read(4096)
    if len(header) < 4096:
        return
    size = os.path.getsize(path)
    for slot in range(1024):
        entry = header[slot * 4:slot * 4 + 4]
        sector = int.from_bytes(entry, "big") >> 8
        if sector == 0:
            continue
        chunk_x = (slot & 31) + (int(os.path.basename(path).split(".")[1]) << 5)
        chunk_z = (slot >> 5) + (int(os.path.basename(path).split(".")[2]) << 5)
        with open(path, "rb") as handle:
            handle.seek(sector * 4096)
            head = handle.read(5)
            if len(head) < 5:
                continue
            length = int.from_bytes(head[:4], "big")
            compression = head[4]
            payload = handle.read(length - 1)
        if sector * 4096 + 4 + length > size or not payload:
            continue
        try:
            if compression == 1:
                import gzip
                raw = gzip.decompress(payload)
            elif compression == 2:
                import zlib
                raw = zlib.decompress(payload)
            elif compression == 3:
                raw = payload
            else:
                continue
            root = nbt.read_nbt(raw)
        except Exception as error:  # noqa: BLE001
            print("  ! %s slot %d: %s" % (path, slot, error))
            continue
        for section in root.get("sections", []):
            names = palette_names(section)
            if not any(any(key in name for key in keys) for name in names):
                continue
            lookup = nbt.section_lookup(section)
            y0 = section.get("Y", 0)
            for index in range(4096):
                name, props = lookup(index)
                if not name or not any(key in name for key in keys):
                    continue
                lx = index & 15
                lz = (index >> 4) & 15
                ly = (index >> 8) & 15
                out.append((chunk_x * 16 + lx, y0 * 16 + ly, chunk_z * 16 + lz, name, props))


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return 1
    save = sys.argv[1]
    keys = tuple(sys.argv[2:]) or DEFAULT
    region_dir = os.path.join(save, "region")
    found = []
    for name in sorted(os.listdir(region_dir)):
        if not name.startswith("r.") or not name.endswith(".mca"):
            continue
        walk_region(os.path.join(region_dir, name), keys, found)
    found.sort()
    print("%d blocks matching %s" % (len(found), ", ".join(keys)))
    for bx, by, bz, name, props in found:
        faces = [k for k, v in props.items()
                 if k in ("north", "east", "south", "west", "up", "down") and str(v) == "true"]
        rest = {k: v for k, v in props.items()
                if k not in ("north", "east", "south", "west", "up", "down")}
        line = "(%5d %3d %5d) %-34s" % (bx, by, bz, name)
        if faces:
            line += " links=" + ",".join(faces)
        if rest:
            line += " " + " ".join("%s=%s" % item for item in sorted(rest.items()))
        print(line)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
