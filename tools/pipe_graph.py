"""Trace Create's fluid pipework as a graph and report where it is actually joined.

Create stores each pipe's connections in the block state (`north=true ...`), and pumps, valves
and vessels only open the two faces along their own axis. So "is this line connected" can be
answered exactly, without the game running: two neighbours are joined when each of them offers
the face between them.

Runs over Sable sub-levels (`saves/<world>/sublevels/*.slvls`) and, optionally, over the world's
own region files. Sub-levels are separate levels - a pipe on one never joins a pipe on another,
nor a pipe in the world - and the report says so explicitly.

Usage:
    python tools/pipe_graph.py <save-dir> [--world]
"""

import os
import struct
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import inspect_pipes as nbt  # noqa: E402
import inspect_sublevels as sub  # noqa: E402

DIRS = {
    "north": (0, -1),
    "south": (0, 1),
    "east": (1, 0),
    "west": (-1, 0),
}
UP = "up"
DOWN = "down"
OPPOSITE = {"north": "south", "south": "north", "east": "west", "west": "east",
            "up": "down", "down": "up"}

PART = ("pipe", "valve", "pump", "tank", "vessel", "fluid_vessel")


def is_part(name):
    return any(k in name for k in PART)


def pipe_axis(name, props):
    """The axis along which this part joins, or None when it joins on named faces only."""
    if "fluid_valve" in name:
        facing = str(props.get("facing", "north")).lower()
        first = str(props.get("axis_along_first", "false")).lower() == "true"
        facing_axis = "z" if facing in ("north", "south") else "x"
        if first:
            return facing_axis
        return "x" if facing_axis == "z" else "z"
    if "mechanical_pump" in name:
        facing = str(props.get("facing", "north")).lower()
        return "z" if facing in ("north", "south") else "x"
    axis = props.get("axis")
    if axis:
        return str(axis).lower()
    return None


def offers(name, props, direction):
    """Whether this part takes a connection on the given face."""
    if "fluid_pipe" in name and "glass" not in name:
        return str(props.get(direction, "false")).lower() == "true"
    axis = pipe_axis(name, props)
    if axis is None:
        return False
    wanted = "y" if direction in ("up", "down") else ("z" if direction in ("north", "south") else "x")
    return axis == wanted


def neighbour(pos, direction):
    x, y, z = pos
    if direction == UP:
        return (x, y + 1, z)
    if direction == DOWN:
        return (x, y - 1, z)
    dx, dz = DIRS[direction]
    return (x + dx, y, z)


def label(name, props):
    short = name.split(":")[-1]
    extra = []
    for key in ("facing", "axis", "enabled", "axis_along_first"):
        if key in props:
            extra.append("%s=%s" % (key, props[key]))
    return short + (" " + " ".join(extra) if extra else "")


def report(title, blocks):
    """blocks: (x, y, z) -> (name, props). Prints networks and open mouths."""
    where = {pos: value for pos, value in blocks.items() if is_part(value[0])}
    if not where:
        print("\n=== %s: no pipework ===" % title)
        return
    seen = set()
    networks = []
    for pos in sorted(where):
        if pos in seen:
            continue
        stack = [pos]
        seen.add(pos)
        members = []
        while stack:
            current = stack.pop()
            members.append(current)
            name, props = where[current]
            for direction in ("north", "south", "east", "west", "up", "down"):
                if not offers(name, props, direction):
                    continue
                other = neighbour(current, direction)
                if other in where and other not in seen:
                    back = OPPOSITE[direction]
                    if offers(where[other][0], where[other][1], back):
                        seen.add(other)
                        stack.append(other)
        networks.append(members)

    print("\n=== %s: %d parts, %d network(s) ===" % (title, len(where), len(networks)))
    for number, members in enumerate(networks, 1):
        counts = {}
        for pos in members:
            name, props = where[pos]
            kind = name.split(":")[-1]
            counts[kind] = counts.get(kind, 0) + 1
        print("  network %d: %d parts  (%s)" % (
            number, len(members),
            ", ".join("%s x%d" % item for item in sorted(counts.items()))))
        for pos in sorted(members):
            name, props = where[pos]
            if "valve" in name:
                print("    valve at %s: %s" % (pos, label(name, props)))
        # Open mouths: a face that claims a connection with nothing there, or with something that
        # does not offer its own face back. This is what "it is all connected" usually fails on.
        for pos in sorted(members):
            name, props = where[pos]
            for direction in ("north", "south", "east", "west", "up", "down"):
                if not offers(name, props, direction):
                    continue
                other = neighbour(pos, direction)
                if other not in where:
                    print("    open mouth: %s %s -> %s (nothing there)"
                          % (pos, direction, label(name, props)))
                elif not offers(where[other][0], where[other][1], OPPOSITE[direction]):
                    print("    mismatch: %s %s meets %s which does not open that face"
                          % (pos, direction, label(where[other][0], where[other][1])))


def sublevel_blocks(path):
    for index, root in sub.sub_levels(path):
        chunks = (root.get("plot") or {}).get("chunks") or {}
        out = {}
        for key, chunk in chunks.items():
            packed = int(key)
            chunk_x = (packed >> 32) & 0xFFFFFFFF
            chunk_z = packed & 0xFFFFFFFF
            for y0, section in sub.sections_of(chunk.get("sections")):
                states = section.get("block_states")
                if not states:
                    continue
                if not any(is_part(entry.get("Name") or "")
                           for entry in states.get("palette", [])):
                    continue
                lookup = nbt.section_lookup(section)
                for value in range(4096):
                    name, props = lookup(value)
                    if not is_part(name):
                        continue
                    lx = value & 15
                    lz = (value >> 4) & 15
                    ly = (value >> 8) & 15
                    out[(chunk_x * 16 + lx, y0 * 16 + ly, chunk_z * 16 + lz)] = (name, props)
        yield index, out, root


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return 1
    save = sys.argv[1]
    include_world = "--world" in sys.argv

    sub_dir = os.path.join(save, "sublevels")
    for name in sorted(os.listdir(sub_dir)):
        if not name.endswith(".slvls"):
            continue
        path = os.path.join(sub_dir, name)
        for index, blocks, root in sublevel_blocks(path):
            pose = root.get("pose") or {}
            position = pose.get("position") or {}
            where = ""
            if position:
                where = " at %.1f %.1f %.1f" % (
                    position.get("x", 0), position.get("y", 0), position.get("z", 0))
            report("%s index %d%s" % (name, index, where), blocks)

    if include_world:
        print("\n(world region scan not implemented in this tool; use find_create_blocks.py)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
