#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Build the mod jar without Gradle: fold build/classes and src/main/resources into one
runnable jar.

Why this works:
- NeoForge 21.x runs with Mojang's official mappings (no SRG any more), so classes
  compiled with javac against `client-1.21.1-official.jar` load in game as they are;
- this mod has no mixins and no nested jarJar dependencies, so ModDevGradle's jar task
  boils down to "copy, then substitute ${file.jarVersion} in mods.toml".

The result can go straight into mods/. Still, prefer running `./gradlew build` once on a
machine with network access for the official artifact.

Usage:
    python tools/package_jar.py --version 1.0.0 --out build/libs
"""
import argparse, os, sys, zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, ".."))
CLASSES = os.path.join(ROOT, "build", "classes")
RES = os.path.join(ROOT, "src", "main", "resources")

# One fixed timestamp for every entry, so the jar is reproducible (same sources, same bytes)
STAMP = (2026, 12, 2, 0, 0, 0)


def gradle_property(key, fallback=None):
    """Read one entry from gradle.properties, returning fallback if the file or key is
    missing."""
    path = os.path.join(ROOT, "gradle.properties")
    if os.path.isfile(path):
        with open(path, encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if line.startswith(key + "="):
                    return line.split("=", 1)[1].strip()
    return fallback


def archive_name():
    """The artifact name comes from mod_archive_name in gradle.properties, falling back to
    mod_id.

    Repository and artifact are called create_railway_engineering, and so is the modId --
    the modId is already baked into block registry names and saved data, so it stays.
    """
    return gradle_property("mod_archive_name") or gradle_property("mod_id") \
        or "create_railway_engineering"


def walk(base):
    for dirpath, _dirnames, filenames in os.walk(base):
        for fn in filenames:
            full = os.path.join(dirpath, fn)
            rel = os.path.relpath(full, base).replace("\\", "/")
            yield full, rel


def main():
    ap = argparse.ArgumentParser()
    # The version has exactly one source: mod_version in gradle.properties. It used to
    # default to 0.1.0 here while the install script hard-coded 1.0.0, so the jar name no
    # longer matched the version inside mods.toml.
    ap.add_argument("--version", default=None,
                    help="defaults to mod_version in gradle.properties")
    ap.add_argument("--out", default=None, help="output directory, defaults to the user's Downloads")
    ap.add_argument("--install", default=None, help="also copy into this mods directory")
    args = ap.parse_args()
    version = args.version or gradle_property("mod_version") or "0.0.0"

    if not os.path.isdir(CLASSES):
        raise SystemExit("Cannot find %s, run tools/offline_typecheck.py first" % CLASSES)

    out_dir = args.out or os.path.join(os.path.expanduser("~"), "Downloads")
    os.makedirs(out_dir, exist_ok=True)
    jar_path = os.path.join(out_dir, "%s-%s.jar" % (archive_name(), version))

    classes = sorted(walk(CLASSES))
    resources = sorted(walk(RES))

    name = archive_name()
    manifest = (
        "Manifest-Version: 1.0\r\n"
        "Specification-Title: " + name + "\r\n"
        "Specification-Vendor: Echorbit\r\n"
        "Specification-Version: 1\r\n"
        "Implementation-Title: " + name + "\r\n"
        "Implementation-Version: " + version + "\r\n"
        "Implementation-Vendor: Echorbit\r\n"
        "\r\n"
    ).encode("utf-8")

    renamed = 0
    with zipfile.ZipFile(jar_path, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        def add(name, data):
            zi = zipfile.ZipInfo(name, date_time=STAMP)
            zi.compress_type = zipfile.ZIP_DEFLATED
            zi.external_attr = 0o644 << 16
            z.writestr(zi, data)

        add("META-INF/MANIFEST.MF", manifest)
        for full, rel in classes:
            with open(full, "rb") as f:
                add(rel, f.read())
        for full, rel in resources:
            with open(full, "rb") as f:
                data = f.read()
            if rel == "META-INF/neoforge.mods.toml":
                text = data.decode("utf-8")
                if "${file.jarVersion}" in text:
                    text = text.replace("${file.jarVersion}", version)
                    renamed += 1
                data = text.encode("utf-8")
            add(rel, data)

        # Apache-2.0 section 4: redistribution must ship the licence and the notice. The
        # source files live once at the repository root; they are folded into META-INF here
        # so the source tree never holds two copies that can drift apart.
        for extra in ("LICENSE", "NOTICE"):
            full = os.path.join(ROOT, extra)
            if os.path.isfile(full):
                with open(full, "rb") as f:
                    add("META-INF/" + extra, f.read())

    size = os.path.getsize(jar_path)
    # Self check: everything mandatory is present and the template placeholder is gone
    with zipfile.ZipFile(jar_path) as z:
        names = z.namelist()
        toml = z.read("META-INF/neoforge.mods.toml").decode("utf-8")
        problems = []
        if "${file.jarVersion}" in toml:
            problems.append("mods.toml still has the placeholder")
        if not any(n.startswith("com/echorbit/railwayengineering/") and n.endswith(".class") for n in names):
            problems.append("no classes")
        # The trimmed build has two blocks only: the pot and the retarder track
        for must in ("assets/create_railway_engineering/lang/zh_cn.json",
                     "assets/create_railway_engineering/lang/en_us.json",
                     "assets/create_railway_engineering/blockstates/retarder_pot.json",
                     "assets/create_railway_engineering/blockstates/retarder_track.json",
                     "data/create_railway_engineering/loot_table/blocks/retarder_pot.json",
                     "data/create_railway_engineering/loot_table/blocks/retarder_track.json",
                     "data/create_railway_engineering/recipe/retarder_pot.json",
                     "data/create_railway_engineering/recipe/retarder_track.json"):
            if must not in names:
                problems.append("missing " + must)
        for must in ("retarder_pot", "retarder_track"):
            if "assets/create_railway_engineering/models/item/%s.json" % must not in names:
                problems.append("missing the item model for %s" % must)
        # The retarder track must be tagged create:tracks, otherwise Create's track placer
        # cannot snap onto track that is already laid
        for must in ("data/create/tags/block/tracks.json",
                     "data/create/tags/item/tracks.json",
                     "data/create/tags/block/girdable_tracks.json"):
            if must not in names:
                problems.append("missing tag " + must)
        for must in ("META-INF/LICENSE", "META-INF/NOTICE"):
            if must not in names:
                problems.append("missing " + must)

    print("output  %s" % jar_path)
    print("size    %.1f KB" % (size / 1024.0))
    print("entries %d (class %d / resource %d)" % (len(names), len(classes), len(resources)))
    print("version %s (mods.toml substituted in %d place(s))" % (version, renamed))
    if problems:
        print("problems " + "; ".join(problems))
        return 1

    if args.install:
        import shutil
        os.makedirs(args.install, exist_ok=True)
        dest = os.path.join(args.install, os.path.basename(jar_path))
        shutil.copy2(jar_path, dest)
        print("copied %s" % dest)
    print("self check passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
