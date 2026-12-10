#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Offline build: javac then package_jar, one command for a finished jar.

Why this script exists: this machine originally had no JDK, so jars were rebuilt by
extracting classes from an older jar and zipping them again -- which meant "source edited,
jar unchanged", and when a model looked wrong you blamed rendering while the code had never
been compiled in. The JDK is now found through JAVA_HOME or ``tools/local_paths.json``, the
Minecraft / NeoForge classes come from ``build/javac-args.txt`` (the full classpath left
behind by one Gradle run), and Create's three nested jarjar dependencies are unpacked on
first run. No network access is needed at any point.

Usage::

    python tools/build_offline.py            # compile + package
    python tools/build_offline.py --install  # also install into the test instance's mods

Machine-specific paths (the JDK, Create's jar, the test instance) are read from
``tools/local_paths.json``; see ``tools/local_paths.example.json``.

Output: ``~/Downloads/create_railway_engineering-<version>.jar``
"""
import argparse
import glob
import os
import re
import subprocess
import sys
import zipfile

import local_env

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, ".."))
DEPS = os.path.join(ROOT, "build", "deps")
CLASSES = os.path.join(ROOT, "build", "classes")
ARGS = os.path.join(ROOT, "build", "javac-args.txt")

# The jarjar entries that must be unpacked separately: javac cannot read nested jars
NESTED = ("flywheel", "Registrate", "ponder")


def find_javac() -> str:
    """Locate the JDK by its javac executable: local_paths.json / JAVA_HOME, then a JDK
    unpacked under the home directory, then PATH."""
    exe = local_env.javac()
    if exe:
        return exe
    raise SystemExit(local_env.describe_missing("java_home"))


def unpack_nested(create_jar: str) -> list[str]:
    """Unpack flywheel / registrate / ponder out of Create into build/deps (once only)."""
    os.makedirs(DEPS, exist_ok=True)
    made = []
    with zipfile.ZipFile(create_jar) as z:
        nested = [n for n in z.namelist() if n.startswith("META-INF/jarjar/") and n.endswith(".jar")]
        for entry in nested:
            base = os.path.basename(entry)
            if not any(k.lower() in base.lower() for k in NESTED):
                continue
            tag = next(k for k in NESTED if k.lower() in base.lower()).lower()
            out = os.path.join(DEPS, tag)
            stamp = os.path.join(out, ".ok")
            if os.path.isfile(stamp):
                made.append(out)
                continue
            os.makedirs(out, exist_ok=True)
            import io
            with zipfile.ZipFile(io.BytesIO(z.read(entry))) as inner:
                inner.extractall(out)
            open(stamp, "w").close()
            print(f"    unpacked {base} -> build/deps/{tag}")
            made.append(out)
    return made


def base_classpath() -> str:
    if not os.path.isfile(ARGS):
        raise SystemExit(
            "Missing build/javac-args.txt (the Minecraft/NeoForge classpath).\n"
            "Run ./gradlew compileJava once, or generate one from .minecraft/libraries.")
    text = open(ARGS, encoding="utf-8", errors="replace").read()
    # The value may be quoted, and a quoted one may contain spaces: the test instance's path is
    # ".../versions/1.21.1-NeoForge_21.1.266 mod test/mods/...", so the AFN jar alone would cut the
    # classpath short at the first space. offline_typecheck writes it quoted for exactly that reason;
    # both forms are accepted here because the file is also written by hand and by Gradle.
    match = re.search(r'-cp\s+(?:"([^"]+)"|(\S+))', text)
    if match is None:
        raise SystemExit("build/javac-args.txt has no -cp entry")
    return prioritize_neoforge(match.group(1) or match.group(2))


def prioritize_neoforge(cp: str) -> str:
    """Move the matching NeoForge jars to the front of the classpath.

    NeoForge's client jar *overrides* same-named vanilla classes (``ItemBlockRenderTypes``
    gains ``setRenderLayer(Block, RenderType)``, for instance). javac takes the first class
    of a given name along the classpath, so with the vanilla client jar first it sees the
    unpatched version and fails with "cannot find symbol: setRenderLayer". This hoists
    neoforge-<target>-client/universal to the front and leaves the rest in order.
    """
    target = os.environ.get("NEOFORGE_VERSION", "21.1.266")
    parts = cp.split(";")
    head = [p for p in parts if os.path.basename(p).startswith(f"neoforge-{target}")]
    if not head:
        return cp
    rest = [p for p in parts if p not in head]
    return ";".join(head + rest)



def gradle_property(key: str, fallback: str = "") -> str:
    """Read one entry from gradle.properties (the artifact name and version live there)."""
    path = os.path.join(ROOT, "gradle.properties")
    if os.path.isfile(path):
        with open(path, encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if line.startswith(key + "="):
                    return line.split("=", 1)[1].strip()
    return fallback


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--create", default=local_env.create_jar(),
                    help="path to Create's jar (default: tools/local_paths.json)")
    ap.add_argument("--install", action="store_true",
                    help="install into the test instance's mods after packaging")
    args = ap.parse_args()

    if not args.create or not os.path.isfile(args.create):
        raise SystemExit(local_env.describe_missing("create_jar"))

    javac = find_javac()
    print(f"[1/3] javac  {javac}")
    deps = unpack_nested(args.create)

    for d in (CLASSES,):
        os.makedirs(d, exist_ok=True)
    for f in glob.glob(os.path.join(CLASSES, "**", "*.class"), recursive=True):
        os.remove(f)

    # Local paths with spaces break @argfile parsing, so copy to the space-free build/deps
    local_create = os.path.join(DEPS, "create.jar")
    if not os.path.isfile(local_create) or os.path.getsize(local_create) != os.path.getsize(args.create):
        import shutil
        shutil.copy2(args.create, local_create)

    # AFN is a compile-time-only dependency: the channel API lives in its jar, and the adapter that
    # uses it is loaded by name at runtime, so nothing here needs AFN installed to run. When the jar
    # is missing the adapter source is left out and the blocks fall back to Create's redstone link.
    local_afn = None
    afn = local_env.afn_jar()
    if afn and os.path.isfile(afn):
        local_afn = os.path.join(DEPS, "afn.jar")
        if not os.path.isfile(local_afn) or os.path.getsize(local_afn) != os.path.getsize(afn):
            import shutil
            shutil.copy2(afn, local_afn)
    else:
        print("      note: no AFN jar found, building without the channel adapter")

    # JEI is optional in the same two ways AFN is: the plugin is loaded by JEI's annotation scan and
    # never by us, and the whole compat/jei package is left out when the jar is missing. JEI's jar
    # lives in the pack, not in the Gradle cache, so it is taken from local_env like AFN's.
    local_jei = None
    jei = local_env.jei_jar()
    if jei and os.path.isfile(jei):
        local_jei = os.path.join(DEPS, "jei.jar")
        if not os.path.isfile(local_jei) or os.path.getsize(local_jei) != os.path.getsize(jei):
            import shutil
            shutil.copy2(jei, local_jei)
    else:
        print("      note: no JEI jar found, building without the JEI plugin")

    # MixinExtras, unpacked from NeoForge's jarjar so the mixins can name @WrapOperation at compile
    # time. At runtime NeoForge provides the same library; the jar here exists only for javac.
    local_mixinextras = os.path.join(DEPS, "mixinextras.jar")

    cp = ";".join([base_classpath(), local_create] + deps
                  + ([local_mixinextras] if os.path.isfile(local_mixinextras) else [])
                  + ([local_afn] if local_afn else [])
                  + ([local_jei] if local_jei else []))
    srcs = sorted(glob.glob(os.path.join(ROOT, "src/main/java/**/*.java"), recursive=True))
    if not local_afn:
        adapter = os.path.join("compat", "afn") + os.sep
        srcs = [s for s in srcs if adapter not in s]
    if not local_jei:
        plugin = os.path.join("compat", "jei") + os.sep
        srcs = [s for s in srcs if plugin not in s]
    argfile = os.path.join(ROOT, "build", "javac-build.txt")
    # One argument per line, each quoted: javac splits an @argfile on whitespace, so any argument
    # that contains a space has to be quoted or it arrives as two arguments. The classpath is the one
    # that bites -- it picks up the AFN jar straight out of the test instance, whose path contains
    # " mod test/mods/[...]", and javac then stops with "invalid flag" before compiling anything.
    def q(value: str) -> str:
        return '"' + value.replace("\\", "/") + '"'

    with open(argfile, "w", encoding="utf-8") as f:
        for arg in ["-cp", q(cp), "-d", q(CLASSES), "-encoding", "UTF-8", "-proc:none"] \
                + [q(s) for s in srcs]:
            f.write(arg + "\n")

    print(f"[2/3] compiling {len(srcs)} source files")
    proc = subprocess.run([javac, "-J-Duser.language=en", "@" + argfile],
                          capture_output=True, text=True, encoding="utf-8", errors="replace")
    if proc.returncode != 0:
        print(proc.stdout or "", proc.stderr or "")
        return 1
    n = len(glob.glob(os.path.join(CLASSES, "**", "*.class"), recursive=True))
    print(f"      ok, {n} classes")

    print("[3/3] packaging")
    cmd = [sys.executable, os.path.join(HERE, "package_jar.py")]
    rc = subprocess.run(cmd).returncode
    if rc == 0 and args.install:
        # Install into the instance: drop every older build of this mod from mods first,
        # then copy the current one. Two jars of the same mod (old version, old naming)
        # crash during loading on a duplicate modId.
        import shutil
        name = gradle_property("mod_archive_name") or gradle_property("mod_id")
        version = gradle_property("mod_version")
        src = os.path.join(os.path.expanduser("~"), "Downloads", f"{name}-{version}.jar")
        mods_dir = local_env.test_mods()
        if not mods_dir:
            raise SystemExit(local_env.describe_missing("test_mods"))
        os.makedirs(mods_dir, exist_ok=True)
        for stale in glob.glob(os.path.join(mods_dir, f"{name}-*.jar")):
            os.remove(stale)
            print(f"      removed old {os.path.basename(stale)}")
        dst = os.path.join(mods_dir, f"{name}-{version}.jar")
        shutil.copy2(src, dst)
        print(f"      installed {dst}")
    return rc


if __name__ == "__main__":
    sys.exit(main())
