#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Swap which build of this mod sits in the test instance's mods folder.

Bisecting a regression means running the same world against several builds in turn.
Building each one by hand is slow, and a mods folder holding two jars of the same modId
crashes while loading, so the swap has to be "remove every old build, then copy one in".

Usage::

    python tools/use_jar.py --list           # what is available
    python tools/use_jar.py head             # the newest build in the bench folder
    python tools/use_jar.py e58680a          # a jar named after the commit it was built from

The bench folder is ``../cre-bench`` next to the repository (outside it, so the jars never
show up in ``git status``). A jar named ``<commit>.jar`` therefore means "built from that
commit", and ``head.jar`` means "built from the current checkout".
"""
import argparse
import glob
import hashlib
import os
import shutil
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, ".."))
BENCH = os.path.normpath(os.path.join(ROOT, "..", "cre-bench"))

import local_env  # noqa: E402  - same directory, kept last for readability


def property_of(key: str, fallback: str) -> str:
    path = os.path.join(ROOT, "gradle.properties")
    if os.path.isfile(path):
        for line in open(path, encoding="utf-8"):
            if line.startswith(key + "="):
                return line.split("=", 1)[1].strip()
    return fallback


def short(path: str) -> str:
    with open(path, "rb") as f:
        digest = hashlib.sha1(f.read()).hexdigest()[:10]
    return "%s  %8d B  %s" % (digest, os.path.getsize(path),
                              os.path.basename(path))


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("name", nargs="?", help="jar name in the bench folder, e.g. head or e58680a")
    ap.add_argument("--list", action="store_true", help="list the bench folder and what is installed")
    args = ap.parse_args()

    mods = local_env.test_mods()
    if not mods:
        raise SystemExit(local_env.describe_missing("test_mods"))
    name = property_of("mod_archive_name", property_of("mod_id", "create_railway_engineering"))
    version = property_of("mod_version", "0")
    installed = sorted(glob.glob(os.path.join(mods, name + "-*.jar")))

    if args.list or not args.name:
        print("bench folder: %s" % BENCH)
        for jar in sorted(glob.glob(os.path.join(BENCH, "*.jar"))):
            print("   " + short(jar))
        print("installed:")
        for jar in installed:
            print("   " + short(jar))
        if not installed:
            print("   (none)")
        return 0

    wanted = args.name
    if not wanted.endswith(".jar"):
        wanted += ".jar"
    src = os.path.join(BENCH, wanted)
    if not os.path.isfile(src) and os.path.isfile(os.path.join(BENCH, args.name + ".jar")):
        src = os.path.join(BENCH, args.name + ".jar")
    if not os.path.isfile(src):
        raise SystemExit("no such jar: %s (try --list)" % src)

    # Two jars of the same modId crash during loading, so the swap is "clear, then copy".
    # Besides the canonical '<name>-<version>.jar' pattern, drop anything that is literally a
    # bench jar's filename: an older run of this script installed jars under those names.
    stale = set(installed)
    for bench in glob.glob(os.path.join(BENCH, "*.jar")):
        stale.add(os.path.join(mods, os.path.basename(bench)))
    for old in sorted(stale):
        if os.path.isfile(old):
            os.remove(old)
            print("removed  " + os.path.basename(old))

    # Install under the canonical artifact name: build_offline.py --install clears exactly that
    # pattern, so a jar dropped here never survives to fight with the next build.
    dst = os.path.join(mods, "%s-%s.jar" % (name, version))
    shutil.copy2(src, dst)
    print("installed %s  (from %s)" % (short(dst), os.path.basename(src)))
    print("The game only reads this at startup: quit fully and relaunch.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
