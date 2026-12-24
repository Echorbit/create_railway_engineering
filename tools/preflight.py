#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Pre-packaging self check. If any section fails, packaging is not allowed.

The lesson: in 0.3.1 the three signal aspects rendered as a purple-black checkerboard, because a
composite child model wrote the texture path straight onto the face instead of going through a
#variable -- a static check that only looked at the textures block missed it. So this script
verifies the layers that actually render, one by one: registered block -> blockstate -> model ->
parent -> face texture -> atlas.

Usage:
    python tools/preflight.py            # resources + language + structures
    python tools/preflight.py --compile  # also run the offline compile
"""
from __future__ import annotations

import json
import os
import pathlib
import re
import subprocess
import sys
import zipfile

import local_env

ROOT = pathlib.Path(__file__).resolve().parent.parent
ASSETS = ROOT / "src/main/resources/assets/create_railway_engineering"
MODELS = ASSETS / "models/block"
DATA = ROOT / "src/main/resources/data/infiniterailways/structure"
JAVA = ROOT / "src/main/java"

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import nbtio as N  # noqa: E402


def _javap() -> pathlib.Path | None:
    """javap from the configured JDK, or None when no JDK is available."""
    exe = local_env.javap()
    return pathlib.Path(exe) if exe else None


def _create_jar() -> pathlib.Path | None:
    """Create's jar, or None when local_paths.json does not point at it."""
    jar = local_env.create_jar()
    return pathlib.Path(jar) if jar else None


class Report:
    def __init__(self):
        self.errors: list[str] = []
        self.notes: list[str] = []

    def err(self, msg: str):
        self.errors.append(msg)

    def note(self, msg: str):
        self.notes.append(msg)

    def show(self, title: str):
        if self.errors:
            print(f"[FAIL] {title}")
            for e in self.errors:
                print("   -", e)
        else:
            print(f"[ OK ] {title}")
        for n in self.notes:
            print("   ·", n)


def check_registry(rep: Report):
    """Every registered block must have a blockstate; a blockstate may not point at a block that
    does not exist."""
    reg = set()
    src = (JAVA / "com/echorbit/railwayengineering/registry/ModBlocks.java").read_text(encoding="utf-8")
    import re

    for m in re.finditer(r'register\w*\(\s*"([a-z_]+)"', src):
        reg.add(m.group(1))
    bs = {p.stem for p in (ASSETS / "blockstates").glob("*.json")}

    missing_bs = reg - bs
    orphan_bs = bs - reg
    for name in sorted(missing_bs):
        rep.err(f"block {name} is registered but has no blockstates/{name}.json -> missingno cube in game")
    for name in sorted(orphan_bs):
        rep.err(f"blockstates/{name}.json has no matching registered block")


def check_blockstates(rep: Report):
    models = {p.relative_to(ASSETS / "models").with_suffix("").as_posix()
              for p in (ASSETS / "models").rglob("*.json")}
    for p in sorted((ASSETS / "blockstates").glob("*.json")):
        try:
            d = json.loads(p.read_text(encoding="utf-8"))
        except Exception as e:
            rep.err(f"{p.name}: JSON parse failed {e}")
            continue
        refs = []

        def walk(n):
            if isinstance(n, dict):
                for k, v in n.items():
                    if k == "model" and isinstance(v, str):
                        refs.append(v)
                    else:
                        walk(v)
            elif isinstance(n, list):
                for v in n:
                    walk(v)

        walk(d)
        if not refs:
            rep.err(f"{p.name}: references no model at all")
        for r in refs:
            if r.startswith("create_railway_engineering:") and r.split(":", 1)[1] not in models:
                rep.err(f"{p.name}: references a model that does not exist {r}")


def check_models(rep: Report):
    models = {p.relative_to(ASSETS / "models").with_suffix("").as_posix()
              for p in (ASSETS / "models").rglob("*.json")}
    tex = {p.relative_to(ASSETS / "textures").with_suffix("").as_posix()
           for p in (ASSETS / "textures").rglob("*.png")}

    for p in sorted((ASSETS / "models").rglob("*.json")):
        rel = p.relative_to(ASSETS / "models").with_suffix("").as_posix()
        try:
            d = json.loads(p.read_text(encoding="utf-8"))
        except Exception as e:
            rep.err(f"{rel}: JSON parse failed {e}")
            continue

        parent = d.get("parent")
        if isinstance(parent, str) and parent.startswith("create_railway_engineering:"):
            if parent.split(":", 1)[1] not in models:
                rep.err(f"{rel}: parent does not exist {parent}")

        textures = d.get("textures") or {}
        for k, v in textures.items():
            if not isinstance(v, str):
                continue
            if ":" not in v:
                rep.err(f"{rel}: textures.{k} has no namespace -> {v}")
                continue
            if v.startswith("create_railway_engineering:"):
                t = v.split(":", 1)[1]
                if t.endswith(".png"):
                    t = t[:-4]
                if t not in tex:
                    rep.err(f"{rel}: textures.{k} file does not exist -> {v}")

        # Face references: composite children must go through a #variable; a raw path finds no
        # sprite in the atlas here
        for ei, el in enumerate(d.get("elements") or []):
            for face, spec in (el.get("faces") or {}).items():
                t = spec.get("texture")
                if t is None:
                    rep.err(f"{rel}: element[{ei}].{face} has no texture")
                elif t.startswith("#"):
                    if t[1:] not in textures:
                        rep.err(f"{rel}: face {t} is not defined in textures")
                elif ":" not in t:
                    rep.err(f"{rel}: face texture {t} has no namespace")
                elif t.startswith("create_railway_engineering:"):
                    tt = t.split(":", 1)[1]
                    if tt.endswith(".png"):
                        tt = tt[:-4]
                    if tt not in tex:
                        rep.err(f"{rel}: face texture file does not exist {t}")


def check_shared_shell(rep: Report):
    """
    The console and the ATC unit are one cabinet split into two blocks, placed edge to edge.

    Their shared furniture - plinth, cabinet, desk, instrument panel, hood - has to fill the cell
    from x 0 to x 16 in both models. A piece inset by half a unit leaves a seam where the two
    blocks meet, and two different insets leave a gap wide enough to see the floor through. That
    fault cannot be seen in a screenshot of a single block, and it has been reintroduced once
    already by regenerating the console's model from a generator whose geometry had drifted away
    from the model in the repository, so it is checked here: at five heights, the outer profile
    of each block's shell must reach both side faces.

    Only the outward shell is judged. Fittings inside it - dials, screen, frame, louvres, keys -
    are expected to be inset, and are not looked at.
    """
    probes = {"plinth": 1.0, "cabinet": 4.0, "desk": 7.9, "panel": 11.0, "hood": 14.9}
    models = {name: ASSETS / "models" / f"{name}.json"
              for name in ("block/driver_cab", "block/atc_unit")}

    profiles = {}
    for name, p in models.items():
        try:
            d = json.loads(p.read_text(encoding="utf-8"))
        except Exception as e:
            rep.err(f"{name}: JSON parse failed {e}")
            continue
        elements = d.get("elements") or []
        prof = {}
        for part, y in probes.items():
            covering = [el for el in elements
                        if el["from"][1] <= y <= el["to"][1]]
            if not covering:
                rep.err(f"{name}: nothing stands at y {y} ({part}), so the block has a hole there")
                continue
            x0 = min(el["from"][0] for el in covering)
            x1 = max(el["to"][0] for el in covering)
            prof[part] = (x0, x1)
            if x0 > 1e-6 or x1 < 16 - 1e-6:
                rep.err(
                    f"{name}: at y {y} the {part} runs x {x0}..{x1}, not 0..16 - it will not meet "
                    f"the block beside it; the shell of both blocks has to fill the cell")
        profiles[name] = prof

    a, b = profiles.get("block/driver_cab", {}), profiles.get("block/atc_unit", {})
    for part in probes:
        if part in a and part in b and a[part] != b[part]:
            rep.err(
                f"{part}: console x {a[part][0]}..{a[part][1]} but ATC unit x {b[part][0]}.."
                f"{b[part][1]} - the two shells have different widths at the same height")


def check_lang(rep: Report):
    lang = ASSETS / "lang"
    keys = {}
    for name in ("zh_cn", "en_us"):
        p = lang / f"{name}.json"
        if not p.exists():
            rep.err(f"missing language file {p.name}")
            continue
        try:
            d = json.loads(p.read_text(encoding="utf-8"))
        except Exception as e:
            rep.err(f"{p.name}: JSON parse failed {e}")
            continue
        keys[name] = set(d)
    if len(keys) == 2:
        only_zh = keys["zh_cn"] - keys["en_us"]
        only_en = keys["en_us"] - keys["zh_cn"]
        for k in sorted(only_zh):
            rep.err(f"language key only in Chinese: {k}")
        for k in sorted(only_en):
            rep.err(f"language key only in English: {k}")


def check_command_lang(rep: Report):
    """Every language key the code uses must actually exist.

    Command feedback is the easiest thing to forget: a mistyped key raises nothing, the game just
    shows the raw key `create_railway_engineering.cmd.station.terrain`. This pulls every
    `"create_railway_engineering.xxx"` literal out of the Java sources (including helpers such as
    headKey / formKey that return a key name) and checks it against both language files.
    """
    keys = {}
    for name in ("zh_cn", "en_us"):
        p = ASSETS / "lang" / f"{name}.json"
        if not p.exists():
            return
        keys[name] = set(json.loads(p.read_text(encoding="utf-8")))

    used = {}
    for p in JAVA.rglob("*.java"):
        text = p.read_text(encoding="utf-8")
        # Any namespace in front counts: `message.create_railway_engineering.pot_critical` is just as
        # easy to mistype as the block keys, and vanilla's own convention puts `message.` there.
        for m in re.finditer(
                r'"((?:[a-z0-9_]+\.)*create_railway_engineering\.[a-zA-Z0-9_.]+)"', text):
            used.setdefault(m.group(1), set()).add(p.name)

    if not used:
        rep.err("Found no language keys at all in the Java sources -- check the script itself")
        return
    for key, files in sorted(used.items()):
        for name in ("zh_cn", "en_us"):
            if key in keys[name]:
                continue
            # Concatenated forms such as `"create_railway_engineering.msg.switch." + state`: accept
            # it if any key with the same prefix exists
            if any(k.startswith(key) for k in keys[name]):
                continue
            rep.err(f"{','.join(sorted(files))}: language key {key} is missing from {name}.json")
    rep.note(f"code references {len(used)} language keys, both files complete")

    check_goggle_lang(rep, keys)
    check_built_lang(rep, keys)


def _balanced(text: str, start: int) -> str:
    """The `(...)` group starting at `text[start]`, closing paren included."""
    depth = 0
    for i in range(start, len(text)):
        if text[i] == "(":
            depth += 1
        elif text[i] == ")":
            depth -= 1
            if depth == 0:
                return text[start:i + 1]
    return text[start:]


def check_built_lang(rep: Report, keys: dict):
    """Keys assembled at runtime from a prefix constant: `KEY + "tail"`.

    The whole-string scan above only sees complete literals, so a key that is never written out in
    full slips past it. That is exactly how the `/create_railway_engineering pot probe` output
    shipped with no language entries at all: the command ran, the player got raw keys, and every
    check stayed green. Resolve both shapes -- `KEY + "tail"` and the parenthesised ternary
    `KEY + (cond ? "a" : "b")` -- and then verify the result in both files.

    The reverse direction is checked too (a key under such a prefix that no expression builds),
    except for the goggles prefix, which `check_goggle_lang` already owns.
    """
    blob = "\n".join(p.read_text(encoding="utf-8") for p in JAVA.rglob("*.java"))
    prefixes = dict(re.findall(r'String\s+([A-Z][A-Z0-9_]*)\s*=\s*"((?:[a-z0-9_]+\.)+)"', blob))
    if not prefixes:
        rep.err("found no language-key prefix constants -- check the script itself")
        return

    owned_elsewhere = {"create_railway_engineering.goggles."}
    resolved = 0
    for const, prefix in sorted(prefixes.items()):
        tails = set()
        for m in re.finditer(re.escape(const) + r"\s*\+\s*([\"(])", blob):
            if m.group(1) == '"':
                lit = re.match(r'"([a-zA-Z0-9_.]+)"', blob[m.end() - 1:])
                if lit:
                    tails.add(lit.group(1))
            else:
                tails.update(re.findall(r'"([a-z][a-zA-Z0-9_.]*)"',
                                        _balanced(blob, m.end() - 1)))
        for tail in sorted(tails):
            key = prefix + tail
            resolved += 1
            for name in ("zh_cn", "en_us"):
                if key not in keys[name]:
                    rep.err(f"{key} (built as {const} + \"{tail}\") is missing from {name}.json")

        if prefix in owned_elsewhere:
            continue
        for name in ("zh_cn", "en_us"):
            for key in sorted(keys[name]):
                if key.startswith(prefix) and key[len(prefix):] not in tails:
                    rep.err(f"{name}.json: {key} is never built from {const}")

    rep.note(f"{len(prefixes)} key prefix(es), {resolved} assembled keys resolved")


def check_goggle_lang(rep: Report, keys: dict):
    """Goggle panel keys are built by concatenation (`GOGGLE + "cap.down"`, sometimes picked inside
    a ternary), which the whole-string match above cannot see. So check both directions:

    * a key assembled from `GOGGLE + "tail"` in code must exist, otherwise the game shows the raw
      key;
    * the tail of every goggles.* key in the language files must really appear as a literal in the
      Java sources, which catches dead keys.
    """
    prefix = "create_railway_engineering.goggles."
    texts = {p.name: p.read_text(encoding="utf-8") for p in JAVA.rglob("*.java")}
    blob = "\n".join(texts.values())
    tails = set()
    for literal in re.findall(r'"([a-z][a-z0-9_.]*)"', blob):
        tails.add(literal)
        # A whole-string form (the default name inside BogeyNames) counts as its tail
        if literal.startswith(prefix):
            tails.add(literal[len(prefix):])

    for m in re.finditer(r'GOGGLE\s*\+\s*"([a-z0-9_.]+)"', blob):
        key = prefix + m.group(1)
        for name in ("zh_cn", "en_us"):
            if key not in keys[name]:
                rep.err(f"missing goggle key: {key} is not in {name}.json")

    for name in ("zh_cn", "en_us"):
        for key in keys[name]:
            if not key.startswith(prefix):
                continue
            tail = key[len(prefix):]
            if tail not in tails:
                rep.err(f"{name}.json: {key} is not used by any code (no literal \"{tail}\" found)")


def check_structures(rep: Report):
    # Only the station buildings whose track geometry we reworked ourselves get the hard checks
    strict = set(p.name for p in DATA.glob("station_*.nbt"))
    for p in sorted(DATA.glob("*.nbt")):
        try:
            _, (_, root) = N.load(str(p))
        except Exception as e:
            rep.err(f"{p.name}: read failed {e}")
            continue
        size = N.get(root, "size")[2]
        pal = N.get(root, "palette")[2]
        names = [N.get(e, "Name") for e in pal]
        tracks = [tuple(N.get(b, "pos")[2]) for b in N.get(root, "blocks")[2]
                  if names[N.get(b, "state")] == "create:track"]
        if not tracks:
            continue
        if p.name in strict:
            ys = {t[1] for t in tracks}
            if len(ys) != 1:
                rep.err(f"{p.name}: track is not on a single layer {sorted(ys)}")
            # Same rule as RU's SchematicValidator: whether track blocks share x decides the
            # direction. Only the two ends of the running axis matter; the perpendicular axis only
            # occupies a row or two by nature (one track) or two or three (double track).
            shares_x = len({t[0] for t in tracks}) < len(tracks)
            if shares_x:
                zs = {t[2] for t in tracks}
                if min(zs) != 0 or max(zs) != size[2] - 1:
                    rep.err(f"{p.name}: runs along Z but does not touch z=0 / z={size[2] - 1} ({min(zs)}..{max(zs)})")
            else:
                xs = {t[0] for t in tracks}
                if min(xs) != 0 or max(xs) != size[0] - 1:
                    rep.err(f"{p.name}: runs along X but does not touch x=0 / x={size[0] - 1} ({min(xs)}..{max(xs)})")

        # Luggage chutes (chute / millstone) are outright errors: those were the devices that slid
        # luggage from the canopy down to the platform, and after the palette rework only a pile of
        # floating red-and-white troughs is left, so they have to go.
        bad = sorted({n for n in names if n in ("create:chute", "create:millstone")})
        if bad:
            rep.err(f"{p.name}: luggage chute hardware still present {bad}")
        # Metal girders are part of the structure's own decorative truss (both cr_* and td_* have
        # them), not an error -- just report the count
        girders = sum(1 for b in N.get(root, "blocks")[2]
                      if names[N.get(b, "state")] == "create:metal_girder")
        if girders:
            rep.note(f"{p.name}: ships {girders} metal_girder blocks (roof truss decoration; "
                     f"removable in game with /create_railway_engineering station strip)")


def check_ponder_schematics(rep: Report):
    """Every registered scene needs its structure file.

    A scene without one starts on an empty level: `showBasePlate` can only reveal blocks that are
    already there, so the whole scene renders as nothing but text and an outline. That is what
    happened once, and Ponder only said `Ponder schematic missing: ...` in the log.
    """
    source = JAVA / "com/echorbit/railwayengineering/ponder/CrePonderScenes.java"
    if not source.exists():
        return
    text = source.read_text(encoding="utf-8")
    pairs = re.findall(r'addStoryBoard\(id\("([^"]+)"\),\s*"([^"]+)"', text)
    if not pairs:
        rep.err("CrePonderScenes registers no scene (or the registration pattern changed)")
        return
    files = {}
    for scene_id, schematic in pairs:
        path = ASSETS / f"ponder/{schematic}.nbt"
        files[scene_id] = path
        if not path.exists():
            rep.err(f"scene {scene_id}: no ponder/{schematic}.nbt - the scene would render empty")

    jar = _create_jar()
    create = zipfile.ZipFile(jar) if jar and pathlib.Path(jar).exists() else None
    import gen_ponder_schematics as G
    for problem in G.check({k: v for k, v in files.items() if v.exists()}, create):
        rep.err(problem)
    rep.note(f"{len(files)} scene(s), {sum(1 for p in files.values() if p.exists())} schematic(s)")


def check_track_props(rep: Report):
    """The track block's property names must match what TrackBlock in create.jar actually
    registers, character for character.

    The trap: the boolean property field in TrackBlock is HAS_BE but it serialises as "turn"
    (BooleanProperty.create("turn")). A blockstate that says has_be is rejected as an unknown
    property, all 380 variants in that file become invalid, and the block renders as a purple-black
    missingno cube. Neither the compiler nor a static check catches this -- only the in-game log
    does -- so it is reverse-checked from the jar.
    """
    javap = _javap()
    jar = _create_jar()
    if javap is None or jar is None:
        rep.note("javap / create.jar not found, skipping the track property name check")
        return
    out = subprocess.run(
        [str(javap), "-c", "-p", "-classpath", str(jar),
         "com.simibubi.create.content.trains.track.TrackBlock"],
        capture_output=True, text=True, encoding="utf-8", errors="replace").stdout

    names = {}
    pending = None
    for line in out.splitlines():
        m = re.search(r"//\s*String ([a-z_]+)$", line.strip())
        if m:
            pending = m.group(1)
            continue
        m = re.search(r"putstatic .*Field (SHAPE|HAS_BE):", line)
        if m and pending:
            names[m.group(1)] = pending
            pending = None
    if "HAS_BE" not in names or "SHAPE" not in names:
        rep.note("could not parse the property names out of the bytecode, skipping")
        return

    allowed = set(names.values()) | {"waterlogged", "phase"}
    for name in ("switch_track", "switch_track_tip", "switch_track_frog"):
        p = ASSETS / "blockstates" / (name + ".json")
        if not p.exists():
            continue
        d = json.loads(p.read_text(encoding="utf-8"))
        props = set()
        for key in d.get("variants", {}):
            for part in key.split(","):
                props.add(part.split("=")[0].strip())
        unknown = props - allowed
        if unknown:
            rep.err(f"{p.name}: unknown properties {sorted(unknown)}"
                    f" (TrackBlock actually has {sorted(names.values())})")
        if names["HAS_BE"] not in props:
            rep.err(f"{p.name}: missing the {names['HAS_BE']}= dimension, variants are incomplete")
    rep.note(f"track property names match create.jar (HAS_BE serialises as {names['HAS_BE']})")


def check_mixins(rep: Report):
    """Mixin config -> target class -> injection point. A wrong mixin does not fail the compile, it
    blows up at startup."""
    cfg_path = ROOT / "src/main/resources/create_railway_engineering.mixins.json"
    toml_text = (ROOT / "src/main/resources/META-INF/neoforge.mods.toml").read_text(encoding="utf-8")
    if not cfg_path.exists():
        # The trimmed build has no mixins: as long as mods.toml does not declare [[mixins]] either,
        # that is correct, not an error
        if "[[mixins]]" in toml_text:
            rep.err("mods.toml declares [[mixins]] but there is no create_railway_engineering.mixins.json")
        else:
            rep.note("no mixins in use")
        return
    try:
        cfg = json.loads(cfg_path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as e:
        rep.err(f"create_railway_engineering.mixins.json is not valid JSON: {e}")
        return

    pkg = cfg.get("package", "")
    entries = cfg.get("mixins", []) + cfg.get("client", []) + cfg.get("server", [])

    # 1. Every listed mixin must have a source file
    for name in entries:
        src = ROOT / "src/main/java" / pkg.replace(".", "/") / (name + ".java")
        if not src.exists():
            rep.err(f"mixin {name} has no source file ({src.relative_to(ROOT)})")

    # 2. mods.toml must actually declare the config, otherwise the mixins never load
    toml = (ROOT / "src/main/resources/META-INF/neoforge.mods.toml").read_text(encoding="utf-8")
    if 'config = "create_railway_engineering.mixins.json"' not in toml:
        rep.err("neoforge.mods.toml has no [[mixins]] config = \"create_railway_engineering.mixins.json\"")

    # 3. Every @Mixin(value = X.class) target class must really be in Create
    create_jar = _create_jar()
    if create_jar is None:
        rep.note("create.jar not found, skipping the mixin target class check")
        return

    import zipfile
    with zipfile.ZipFile(create_jar) as jar:
        names = set(jar.namelist())

    for name in entries:
        src = ROOT / "src/main/java" / pkg.replace(".", "/") / (name + ".java")
        if not src.exists():
            continue
        text = src.read_text(encoding="utf-8")
        for line in text.splitlines():
            line = line.strip()
            if not line.startswith("import com.simibubi."):
                continue
            target = line[len("import "):].rstrip(";")
            # A nested type is Outer$Inner in a class file, so replacing dots with slashes finds
            # nothing
            pkg_dir, _, outer = target.rpartition(".")
            outer_dir, _, outer_simple = pkg_dir.rpartition(".")
            candidates = [
                target.replace(".", "/") + ".class",
                outer_dir.replace(".", "/") + "/" + outer_simple + "$" + outer + ".class",
            ]
            if not any(c in names for c in candidates):
                rep.err(f"{name}: target class {target} is not in create.jar")

    # 3b. Ponder is not in create.jar - it is a jarjar, unpacked into build/deps/ponder by the build
    #     - so a mixin aimed at it has to be checked against that directory. Same reason as above: a
    #     mixin on a class that moved is not a compile error, it is a quiet no-op at startup.
    ponder_dir = ROOT / "build/deps/ponder"
    if not ponder_dir.is_dir():
        rep.note("build/deps/ponder not unpacked, skipping the ponder target class check")
    else:
        ponder_names = {
            f.relative_to(ponder_dir).as_posix() for f in ponder_dir.rglob("*.class")
        }
        for name in entries:
            src = ROOT / "src/main/java" / pkg.replace(".", "/") / (name + ".java")
            if not src.exists():
                continue
            for line in src.read_text(encoding="utf-8").splitlines():
                line = line.strip()
                if not line.startswith("import net.createmod.ponder."):
                    continue
                target = line[len("import "):].rstrip(";")
                pkg_dir, _, outer = target.rpartition(".")
                outer_dir, _, outer_simple = pkg_dir.rpartition(".")
                candidates = [
                    target.replace(".", "/") + ".class",
                    outer_dir.replace(".", "/") + "/" + outer_simple + "$" + outer + ".class",
                ]
                if not any(c in ponder_names for c in candidates):
                    rep.err(f"{name}: target class {target} is not in build/deps/ponder")

    # 3c. A mixin aimed at a string target - `@Mixin(targets = "a.b.C")` - names a class that is
    #     not in this jar's compile classpath at all. For create and ponder the two checks above
    #     still apply, by name. For anything else the class belongs to an optional mod, which the
    #     build cannot see: Mixin logs one warning and skips the file when that mod is absent, so it
    #     must never be an error here - but it must not go unmentioned either, because "silently
    #     skipped" is exactly how an injection stops working after a version bump.
    for name in entries:
        src = ROOT / "src/main/java" / pkg.replace(".", "/") / (name + ".java")
        if not src.exists():
            continue
        text = src.read_text(encoding="utf-8")
        for target in re.findall(r'targets\s*=\s*\{?\s*"([^"]+)"', text):
            as_path = target.replace(".", "/") + ".class"
            if target.startswith("com.simibubi.") and as_path not in names:
                rep.err(f"{name}: @Mixin target {target} is not in create.jar")
            elif target.startswith("net.createmod.ponder."):
                if ponder_dir.is_dir() and as_path not in ponder_names:
                    rep.err(f"{name}: @Mixin target {target} is not in build/deps/ponder")
            else:
                optional = re.search(r"require\s*=\s*0", text) is not None
                rep.note(f"{name}: @Mixin target {target} is an optional mod,"
                         f" skipped at runtime when absent; require=0 {'set' if optional else 'MISSING'}")
                if not optional:
                    rep.err(f"{name}: @Mixin target {target} is an optional mod and the file has no require = 0")
    # 4. The fragile one: inside TravellingPoint.travel the third getConnectionsFrom must be
    #    followed by canTravelTo (that is where the reversed-argument branch hangs), so an offset
    #    would put the marker in the wrong place.
    javap = _javap()
    if javap is None:
        rep.note("javap not found, skipping the injection point check")
        return

    r = subprocess.run(
        [str(javap), "-c", "-p", "-classpath", str(create_jar),
         "com.simibubi.create.content.trains.entity.TravellingPoint"],
        capture_output=True, text=True, encoding="utf-8", errors="replace")
    out = r.stdout or ""
    # Legacy no-op: this used to look for a localized "0 errors" line from an older tool. Kept as an
    # escaped literal so the file stays free of CJK; it never matched anything.
    if "\u9519\u8bef 0 \u6761" in out or not out:
        pass
    body = out.split("public double travel(com.simibubi.create.content.trains.graph.TrackGraph, double, "
                     "com.simibubi.create.content.trains.entity.TravellingPoint$ITrackSelector, "
                     "com.simibubi.create.content.trains.entity.TravellingPoint$IEdgePointListener, "
                     "com.simibubi.create.content.trains.entity.TravellingPoint$ITurnListener, "
                     "com.simibubi.create.content.trains.entity.TravellingPoint$IPortalListener)", 1)
    if len(body) < 2:
        rep.err("cannot find the six-argument travel method in TravellingPoint; the reverse branch mixin would not apply")
        return
    section = body[1].split("\n  public ", 1)[0]
    gets = [i for i, line in enumerate(section.splitlines()) if "getConnectionsFrom" in line]
    if len(gets) < 3:
        rep.err(f"the six-argument travel has only {len(gets)} getConnectionsFrom calls, ordinal=2 would miss")
        return
    lines = section.splitlines()
    third = gets[2]
    if not any("canTravelTo" in lines[k] for k in range(third, min(third + 8, len(lines)))):
        rep.err("the third getConnectionsFrom is not followed by canTravelTo; the reverse branch injection point is wrong")
    else:
        rep.note("reverse branch injection point verified")


def _neoforge_client_jar() -> pathlib.Path | None:
    """The jar the game actually loads vanilla classes from.

    NeoForge 21 ships its patched classes under the official names, so a mixin aimed at a vanilla
    class can be checked with javap exactly like one aimed at Create.
    """
    args = ROOT / "build/javac-args.txt"
    if not args.is_file():
        return None
    text = args.read_text(encoding="utf-8", errors="replace")
    m = re.search(r'-cp\s+(?:"([^"]+)"|(\S+))', text)
    if not m:
        return None
    for part in (m.group(1) or m.group(2)).split(";"):
        name = os.path.basename(part)
        if name.startswith("neoforge-") and name.endswith("-client.jar"):
            path = pathlib.Path(part)
            if path.is_file():
                return path
    return None


def check_unload_guard(rep: Report):
    """The unload guard redirects one Queue.poll inside ChunkMap.processUnloads.

    Its injectors are optional on purpose, so a target that no longer matches compiles, packages and
    then silently does nothing -- the hang it exists to prevent would come back with no error
    anywhere. This check is what turns that into a failed build instead.
    """
    javap = _javap()
    jar = _neoforge_client_jar()
    if javap is None or jar is None:
        rep.note("javap or the NeoForge client jar is unavailable, skipping the unload guard check")
        return
    r = subprocess.run(
        [str(javap), "-c", "-p", "-classpath", str(jar), "net.minecraft.server.level.ChunkMap"],
        capture_output=True, text=True, encoding="utf-8", errors="replace")
    out = r.stdout or ""
    head = "private void processUnloads(java.util.function.BooleanSupplier);"
    if head not in out:
        rep.err("ChunkMap.processUnloads(BooleanSupplier) not found; ChunkMapMixin would not apply")
        return
    section = out.split(head, 1)[1]
    section = section.split("\n  private ", 1)[0].split("\n  public ", 1)[0]
    polls = section.count("java/util/Queue.poll")
    if polls != 1:
        rep.err(f"processUnloads polls a queue {polls} time(s); the guard redirects exactly one")
    if "public boolean hasWork();" not in out:
        rep.err("ChunkMap.hasWork() not found; the unload guard could never give up")
    if not rep.errors:
        rep.note("one queue poll in processUnloads and hasWork present, guard will apply")


def check_compile(rep: Report):
    java_home = local_env.java_home()
    minecraft = local_env.minecraft_dir()
    jars = local_env.jars_dir()
    if not java_home or not minecraft or not jars:
        rep.note("local_paths.json lacks java_home / minecraft_dir / jars_dir, skipping the offline compile")
        return
    cmd = [sys.executable, str(ROOT / "tools/offline_typecheck.py"),
           "--java-home", java_home,
           "--minecraft", minecraft]
    for name in ("create.jar", "ponder.jar", "flywheel.jar"):
        path = os.path.join(jars, name)
        if os.path.isfile(path):
            cmd += ["--extra-cp", path]
    afn = local_env.afn_jar()
    if afn:
        cmd += ["--extra-cp", afn]
    r = subprocess.run(cmd, capture_output=True)
    out = (r.stdout or b"").decode("utf-8", "replace") + (r.stderr or b"").decode("utf-8", "replace")
    # Trusting a "0 errors" line alone hides real failures (that line still prints when the output
    # encoding is wrong), so judge the exit code, the class count and the error count together.
    import re as _re
    m = _re.search(r"(\d+) classes produced", out)
    classes = int(m.group(1)) if m else 0
    if r.returncode != 0 or classes == 0:
        rep.err("offline compile failed:\n" + "\n".join(out.strip().splitlines()[-12:]))
    else:
        rep.note("Java compile passed (%d classes)" % classes)


def check_uv_stretch(rep: Report):
    """A face's UV span should not be far larger than the actual size of that face.

    When every small face is written as a full 0..16 in the model, a 1 px thin sliver squeezes the
    whole texture into a line, and in game it reads as "horizontal stripes / a grey slab". This
    check exists to catch that regression.

    Lamp faces used to be exempt, on the theory that "the ring is deliberately enlarged onto a small
    panel" -- which was wrong: a 2x0.9 lamp window spread over the full 16x16 squashed the round lens
    into a vertical colour band and even sampled neighbouring sprites at the edges (purple-red on
    screen). Lamp faces now take the centre of the texture sized to their own face like everything
    else, so the exemption is gone.
    """
    for p in sorted(MODELS.rglob("*.json")):
        try:
            d = json.loads(p.read_text(encoding="utf-8"))
        except Exception:
            continue
        if "elements" not in d:
            continue
        # The track base geometry is Create's z_ortho/x_ortho copied element by element (uv and
        # stretch ratios are Create's own data); that stretch is intentional and stays out of this
        # mod's 1:1 check.
        if "copied verbatim from Create" in str(d.get("credit", "")):
            continue
        for i, e in enumerate(d.get("elements", [])):
            f, t = e["from"], e["to"]
            for name, fc in e.get("faces", {}).items():
                uv = fc.get("uv")
                tex = fc.get("texture", "")
                # Expand the texture key first: Create's track geometry writes "#1"/"#2", which
                # actually point at create:block/standard_track(_mip) and likewise stretch across the
                # atlas.
                resolved = d.get("textures", {}).get(tex.lstrip("#"), tex)
                # Create's standard_track is a 32x32 region atlas where the sleeper and rail each take
                # a small patch stretched over the whole face (Create's own models do the same). That
                # stretch is deliberate and not ratio-checked; this mod's own textures are still held
                # to strictly 1 pixel per pixel.
                if tex == "#track" or "standard_track" in tex or "standard_track" in str(resolved):
                    continue
                if uv is None:
                    rep.err(f"{p.name} elem#{i} {name}: face has no UV")
                    continue
                if name in ("north", "south"):
                    du, dv = abs(t[0] - f[0]), abs(t[1] - f[1])
                elif name in ("east", "west"):
                    du, dv = abs(t[2] - f[2]), abs(t[1] - f[1])
                else:
                    du, dv = abs(t[0] - f[0]), abs(t[2] - f[2])
                su, sv = abs(uv[2] - uv[0]), abs(uv[3] - uv[1])
                # On a 32 px texture 1:1 means a uv span of half the face size; the cap parts are
                # only 3 px across, and at 1:1 they would show just half a brushing period, so the cap
                # face is deliberately pushed to 5..6 texels per pixel.
                limit = 3.2 if tex in ("#cap", "#cap_top") else 1.6
                if (du > 0.01 and su / du > limit) or (dv > 0.01 and sv / dv > limit):
                    rep.err(f"{p.name} elem#{i} {name}: UV {su:.1f}x{sv:.1f} "
                            f"over a {du:.1f}x{dv:.1f} face, texture is squeezed")


def main() -> int:
    compile_too = "--compile" in sys.argv

    sections = [
        ("registered blocks <-> blockstate", check_registry),
        ("blockstate -> model", check_blockstates),
        ("model -> parent -> face texture", check_models),
        ("model face UV ratio", check_uv_stretch),
        ("console and ATC unit shells meet", check_shared_shell),
        ("track block property names", check_track_props),
        ("language file key alignment", check_lang),
        ("language keys referenced from code", check_command_lang),
        ("mixin config and injection points", check_mixins),
        ("vanilla unload guard", check_unload_guard),
        ("station structure integrity", check_structures),
        ("ponder scene schematics", check_ponder_schematics),
    ]

    total = 0
    for title, fn in sections:
        rep = Report()
        fn(rep)
        rep.show(title)
        total += len(rep.errors)

    if compile_too:
        rep = Report()
        check_compile(rep)
        rep.show("Java compile")
        total += len(rep.errors)

    print()
    if total:
        print(f"self check failed: {total} problem(s), fix them before packaging.")
        return 1
    print("self check passed, ready to package.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
