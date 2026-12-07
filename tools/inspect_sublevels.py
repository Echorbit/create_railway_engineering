"""Read Sable's sub-level storage files and list the block states inside them.

Sub-levels - the moving structures Sable assembles out of ordinary blocks - are not written to
the world's region files. They live in `saves/<world>/sublevels/*.slvls`, one NBT level per index,
and a machine built on one is invisible to a region scan. This reads that container directly.

Format (from `SubLevelStorageFile`):
  4096-byte header = 1024 big-endian ints; each is (sector_start << 8) | sector_length
  each sector 4096 bytes; sector 0 is the header
  a sub-level's data starts with an int byte-count, then a type byte (bit 4 = data in a
  sibling `<index>.slvl` file), then gzip-compressed NBT
"""

import gzip
import os
import struct
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import inspect_pipes as nbt  # noqa: E402

SECTOR = 4096
EXTERNAL_MASK = 16


def sub_levels(path):
    with open(path, "rb") as handle:
        raw = handle.read()
    directory = os.path.dirname(path)
    for index in range(SECTOR // 4):
        span = struct.unpack(">i", raw[index * 4:index * 4 + 4])[0]
        if span == 0:
            continue
        start = (span >> 8) & 0xFFFFFF
        length = span & 0xFF
        if start <= 0 or length <= 0:
            continue
        begin = start * SECTOR
        end = begin + length * SECTOR
        block = raw[begin:end]
        if len(block) < 5:
            continue
        size = struct.unpack(">i", block[:4])[0]
        kind = block[4]
        payload = block[5:5 + max(0, size - 1)]
        if kind & EXTERNAL_MASK:
            external = os.path.join(directory, "%d.slvl" % index)
            if not os.path.exists(external):
                print("  ! index %d points at missing %s" % (index, external))
                continue
            with open(external, "rb") as handle:
                payload = handle.read()
        if not payload:
            continue
        try:
            if payload[:2] == b"\x1f\x8b":
                data = gzip.decompress(payload)
            else:
                data = payload
            yield index, nbt.read_nbt(data)
        except Exception as error:  # noqa: BLE001
            print("  ! index %d: %s" % (index, error))


KEYS = ("pipe", "valve", "pump", "tank", "fluid", "spout", "faucet")


def sections_of(sections):
    """Sable stores sections as a map keyed by section Y, vanilla as a list."""
    if isinstance(sections, dict):
        out = []
        for key, section in sections.items():
            try:
                y = int(key)
            except (TypeError, ValueError):
                y = section.get("Y", 0)
            out.append((y, section))
        return out
    return [(section.get("Y", 0), section) for section in sections or []]


def dump(root):
    out = []
    chunks = (root.get("plot") or {}).get("chunks") or {}
    for key, chunk in chunks.items():
        for y0, section in sections_of(chunk.get("sections")):
            states = section.get("block_states")
            if not states:
                continue
            if not any(any(k in (entry.get("Name") or "") for k in KEYS)
                       for entry in states.get("palette", [])):
                continue
            lookup = nbt.section_lookup(section)
            for index in range(4096):
                name, props = lookup(index)
                if not name or not any(k in name for k in KEYS):
                    continue
                x = index & 15
                z = (index >> 4) & 15
                y = (index >> 8) & 15
                out.append((key, x, y0 * 16 + y, z, name, props))
    return sorted(out)


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return 1
    path = sys.argv[1]
    debug = bool(os.environ.get("INSPECT_DEBUG"))
    for index, root in sub_levels(path):
        blocks = dump(root)
        print("\n=== sub-level index %d: %d fluid blocks ===" % (index, len(blocks)))
        if debug:
            print("  keys: %s" % ",".join(sorted(root.keys())))
            sections = root.get("sections", [])
            print("  sections: %d" % len(sections))
            counts = {}
            for section in sections:
                states = section.get("block_states")
                if not states:
                    continue
                for entry in states.get("palette", []):
                    name = entry.get("Name", "")
                    counts[name] = counts.get(name, 0) + 1
            for name, count in sorted(counts.items(), key=lambda kv: -kv[1])[:15]:
                print("    %-46s %d" % (name, count))
        if root.get("block_entities"):
            print("  block entities: %d" % len(root["block_entities"]))
        for key, x, y, z, name, props in blocks:
            faces = [k for k, v in props.items()
                     if k in ("north", "east", "south", "west", "up", "down")
                     and str(v) == "true"]
            rest = {k: v for k, v in props.items()
                    if k not in ("north", "east", "south", "west", "up", "down")}
            line = "(chunk %s %3d %5d %3d) %-34s" % (key, x, y, z, name)
            if faces:
                line += " links=" + ",".join(faces)
            if rest:
                line += " " + " ".join("%s=%s" % item for item in sorted(rest.items()))
            print(line)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
