#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Type check without Gradle: run javac straight against the Minecraft / NeoForge
production jars already installed on this machine.

Purpose: when maven.neoforged.net is unreachable (common from mainland China), confirm
first that "the code compiles" without waiting for Gradle to pull the whole userdev
dependency set.

How it works, and its limits:
- the classpath is `client-1.21.1-official.jar` (official mappings) plus the NeoForge
  universal/client jars plus everything under `.minecraft/libraries`;
- NeoForge's access transformer makes `BlockEntityType$BlockEntitySupplier` public, while
  the plain vanilla jar keeps it package-private, so this flips the access flags of those
  class files to public following the AT rules, packs them into a temporary jar and puts it
  first on the classpath;
- it only type checks; it does not produce a distributable jar. The official build still
  needs `./gradlew build`.

Usage:
    python tools/offline_typecheck.py --java-home "~/jdk/jdk-21" \
        --minecraft "~/.minecraft"

Both defaults come from tools/local_paths.json; the flags override it.
"""
import argparse, glob, os, shutil, struct, subprocess, sys, zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, ".."))
AT_TARGET = "net/minecraft/world/level/block/entity/BlockEntityType$BlockEntitySupplier"
AT_FILES = [
    AT_TARGET + ".class",
    "net/minecraft/world/level/block/entity/BlockEntityType.class",
    "net/minecraft/world/level/block/entity/BlockEntityType$Builder.class",
]


def parse_cp(d):
    n = struct.unpack_from(">H", d, 8)[0]
    p, cp, i = 10, {}, 1
    while i < n:
        tag = d[p]
        p += 1
        if tag == 1:
            ln = struct.unpack_from(">H", d, p)[0]
            p += 2
            cp[i] = ("utf8", d[p:p + ln].decode("utf-8", "replace"))
            p += ln
        elif tag in (2, 7, 8, 16, 19, 20):
            cp[i] = ("ref", struct.unpack_from(">H", d, p)[0])
            p += 2
        elif tag == 15:
            p += 3
        elif tag in (3, 4):
            p += 4
        elif tag in (5, 6):
            p += 8
            i += 1
        elif tag in (9, 10, 11, 12, 17, 18):
            p += 4
        else:
            raise SystemExit("unknown constant pool tag %d" % tag)
        i += 1
    return cp, p


def skip_attrs(d, p):
    cnt = struct.unpack_from(">H", d, p)[0]
    p += 2
    out = []
    for _ in range(cnt):
        ni = struct.unpack_from(">H", d, p)[0]
        ln = struct.unpack_from(">I", d, p + 2)[0]
        out.append((ni, p + 6, ln))
        p += 6 + ln
    return p, out


def publicize(data):
    d = bytearray(data)
    cp, p = parse_cp(d)
    p += 6
    ifc = struct.unpack_from(">H", d, p)[0]
    p += 2 + 2 * ifc
    for _ in range(2):  # fields, methods
        cnt = struct.unpack_from(">H", d, p)[0]
        p += 2
        for _ in range(cnt):
            p += 6
            p, _ = skip_attrs(d, p)
    p, attrs = skip_attrs(d, p)
    for ni, ap, _ln in attrs:
        if cp.get(ni, ("", ""))[1] != "InnerClasses":
            continue
        q = ap
        cnt = struct.unpack_from(">H", d, q)[0]
        q += 2
        for _ in range(cnt):
            inner_i = struct.unpack_from(">H", d, q)[0]
            name = cp.get(cp.get(inner_i, ("ref", 0))[1], ("utf8", ""))[1]
            if name.endswith("BlockEntityType$BlockEntitySupplier"):
                flags = struct.unpack_from(">H", d, q + 6)[0]
                struct.pack_into(">H", d, q + 6, flags | 0x0001)
            q += 8
    return bytes(d)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--java-home", required=True)
    ap.add_argument("--minecraft", required=True, help="the .minecraft directory")
    ap.add_argument("--extra-cp", action="append", default=[],
                    help="extra mod jars (repeatable), e.g. ponder.jar unpacked from Create")
    args = ap.parse_args()

    javac = os.path.join(args.java_home, "bin", "javac")
    if os.name == "nt":
        javac += ".exe"
    lib = os.path.join(args.minecraft, "libraries")
    client = os.path.join(lib, "net", "minecraft", "client", "1.21.1", "client-1.21.1-official.jar")
    if not os.path.exists(client):
        raise SystemExit("Cannot find %s" % client)

    build = os.path.join(ROOT, "build")
    os.makedirs(build, exist_ok=True)
    patched = os.path.join(build, "at-patched.jar")
    z = zipfile.ZipFile(client)
    with zipfile.ZipFile(patched, "w") as w:
        for n in AT_FILES:
            w.writestr(n, publicize(z.read(n)))

    jars = [j for j in glob.glob(os.path.join(lib, "**", "*.jar"), recursive=True)
            if not j.endswith(("-srg.jar", "-slim.jar", "-extra.jar", "-sources.jar"))
            and "1.20.1" not in j]
    extra = [os.path.abspath(p) for p in args.extra_cp if os.path.exists(p)]
    for p in args.extra_cp:
        if not os.path.exists(p):
            print("[warn] extra classpath entry does not exist, skipped: %s" % p)
    # Create's own dependencies (Registrate, Ponder, Flywheel) are jarjar-nested inside create.jar,
    # so javac cannot see them from a flat classpath. `build_offline.py` unpacks them into
    # build/deps/<name> (exploded directories, marked with a .ok stamp) for exactly this reason;
    # without them any file that touches a Create signature containing a Registrate type fails with
    # "cannot access NonNullSupplier" -- a classpath gap, not a code error.
    nested = sorted(p for p in glob.glob(os.path.join(ROOT, "build", "deps", "*"))
                    if os.path.isdir(p) and os.path.isfile(os.path.join(p, ".ok")))
    if nested:
        print("nested Create dependencies: %s" % ", ".join(os.path.basename(p) for p in nested))
    # NeoForge's client jar overrides same-named vanilla classes: `ItemBlockRenderTypes` gains
    # `setRenderLayer(Block, RenderType)`, which Create's own client code relies on. javac takes the
    # first class of a given name along the classpath, so the vanilla copy (including the
    # AT-patched one) has to come after the NeoForge jars, or every `setRenderLayer` call fails with
    # "cannot find symbol". Same rule as `build_offline.prioritize_neoforge`.
    nf_version = os.environ.get("NEOFORGE_VERSION", "21.1.266")
    entries = [os.path.abspath(patched)] + extra + [os.path.abspath(j) for j in jars] \
        + [os.path.abspath(p) for p in nested]
    head = [p for p in entries if os.path.basename(p).startswith("neoforge-" + nf_version)]
    cp = ";".join(head + [p for p in entries if p not in head])

    srcs = glob.glob(os.path.join(ROOT, "src", "main", "java", "**", "*.java"), recursive=True)
    # The AFN channel adapter names AFN's types and therefore only compiles with its jar on the
    # classpath. It is optional at runtime, so a checkout without AFN builds without the adapter
    # instead of failing here; `build_offline.py` applies the same rule.
    if not any("afn" in os.path.basename(p).lower() for p in extra):
        adapter = os.path.join("compat", "afn") + os.sep
        srcs = [s for s in srcs if adapter not in s]
    out = os.path.join(build, "classes")
    shutil.rmtree(out, ignore_errors=True)
    os.makedirs(out, exist_ok=True)

    argfile = os.path.join(build, "javac-args.txt")
    with open(argfile, "w", encoding="utf-8") as f:
        # Every argument is quoted, not only the classpath. javac splits an @argfile on whitespace
        # unless the argument is enclosed in double quotes, and the test instance's path contains
        # spaces (".../versions/1.21.1-NeoForge_21.1.266 mod test/mods/[...]create_afn.jar"). Without
        # the quotes that one entry becomes two arguments and javac stops with
        # "invalid flag: test/mods/[...]" before compiling anything -- which reads as a code error but
        # is a quoting error.
        f.write('-cp "' + cp.replace("\\", "/") + '"\n')
        f.write('-d "' + out.replace("\\", "/") + '"\n')
        for s in srcs:
            f.write('"' + s.replace("\\", "/") + '"\n')

    # Careful: on a Chinese-locale Windows the javac output may be GBK, and decoding it as
    # UTF-8 raises -- which left out_text empty, i.e. "0 errors", turning a failed compile
    # into a pass. So collect bytes and try the encodings one by one.
    r = subprocess.run([javac, "-J-Duser.language=en", "-J-Duser.country=US",
                        "-proc:none", "-nowarn", "@" + argfile],
                       capture_output=True)
    out_text = _decode(r.stdout) + _decode(r.stderr)
    # "\u9519\u8bef:" is the localized (Chinese) form of "error:", kept as an escape so this
    # file contains no CJK; javac is pinned to English above, this is only a safety net.
    errors = [l for l in out_text.splitlines()
              if "error:" in l or "\u9519\u8bef:" in l]
    print("source files %d" % len(srcs))
    print("errors %d" % len(errors))
    for l in errors[:30]:
        print("  " + l)
    n = len(glob.glob(os.path.join(out, "**", "*.class"), recursive=True))
    # Both the exit code and the class count matter: trusting "no error lines" alone hides
    # a JVM that died outright, or a compile interrupted halfway (there was once a half
    # build with 29 classes).
    ok = not errors and r.returncode == 0 and n > 0
    if ok:
        print("type check passed, %d classes produced" % n)
    else:
        print("compile failed: exit=%s, %d classes produced" % (r.returncode, n))
        tail = out_text.strip().splitlines()[-15:]
        for l in tail:
            print("  " + l)
    return 0 if ok else 1


def _decode(data):
    """javac's output encoding follows the system locale; try utf-8, then gbk, then
    latin-1."""
    if not data:
        return ""
    for enc in ("utf-8", "gbk", "latin-1"):
        try:
            return data.decode(enc)
        except UnicodeDecodeError:
            continue
    return data.decode("utf-8", "replace")


if __name__ == "__main__":
    sys.exit(main())
