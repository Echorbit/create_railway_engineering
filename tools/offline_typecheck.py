#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""无 Gradle 的类型检查：用本机已安装的 Minecraft / NeoForge 生产 jar 直接跑 javac。

用途：maven.neoforged.net 不可达（国内常见）时，先确认"代码能不能编过"，
不必等 Gradle 把 userdev 依赖拉全。

做法与限制：
- classpath 用 `client-1.21.1-official.jar`（官方映射名）+ NeoForge universal/client jar
  + `.minecraft/libraries` 下全部依赖；
- NeoForge 的访问转换器（AT）会把 `BlockEntityType$BlockEntitySupplier` 公开化，
  纯原版 jar 里它是包私有的，所以这里按 AT 的规则把 class 文件访问标志位改成 public，
  打进临时 jar 放到 classpath 最前面；
- 只做类型检查，不产出可分发 jar；正式构建仍需 `./gradlew build`。

用法：
    python tools/offline_typecheck.py --java-home "~/jdk/jdk-21.0.13.1+2" \
        --minecraft "~/.minecraft"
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
    ap.add_argument("--minecraft", required=True, help=".minecraft 目录")
    ap.add_argument("--extra-cp", action="append", default=[],
                    help="额外的 mod jar（可多次指定），例如 Create 里解出来的 ponder.jar")
    args = ap.parse_args()

    javac = os.path.join(args.java_home, "bin", "javac")
    if os.name == "nt":
        javac += ".exe"
    lib = os.path.join(args.minecraft, "libraries")
    client = os.path.join(lib, "net", "minecraft", "client", "1.21.1", "client-1.21.1-official.jar")
    if not os.path.exists(client):
        raise SystemExit("找不到 %s" % client)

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
            print("[warn] 额外 classpath 不存在，已跳过: %s" % p)
    cp = ";".join([os.path.abspath(patched)] + extra + [os.path.abspath(j) for j in jars])

    srcs = glob.glob(os.path.join(ROOT, "src", "main", "java", "**", "*.java"), recursive=True)
    out = os.path.join(build, "classes")
    shutil.rmtree(out, ignore_errors=True)
    os.makedirs(out, exist_ok=True)

    argfile = os.path.join(build, "javac-args.txt")
    with open(argfile, "w", encoding="utf-8") as f:
        f.write("-cp " + cp.replace("\\", "/") + "\n")
        f.write("-d " + out.replace("\\", "/") + "\n")
        for s in srcs:
            f.write(s.replace("\\", "/") + "\n")

    # 注意：javac 的输出在中文 Windows 上可能是 GBK，按 UTF-8 解码会抛异常，
    # 异常一抛 out_text 就是空的 —— 于是"错误 0 条"，把编译失败当成通过。
    # 这里一律按字节收，再逐个编码尝试解码。
    r = subprocess.run([javac, "-J-Duser.language=en", "-J-Duser.country=US",
                        "-proc:none", "-nowarn", "@" + argfile],
                       capture_output=True)
    out_text = _decode(r.stdout) + _decode(r.stderr)
    errors = [l for l in out_text.splitlines()
              if "error:" in l or "错误:" in l]
    print("源文件 %d 个" % len(srcs))
    print("错误 %d 条" % len(errors))
    for l in errors[:30]:
        print("  " + l)
    n = len(glob.glob(os.path.join(out, "**", "*.class"), recursive=True))
    # 退出码与 class 数量都要看：只认"没有 error 行"会漏掉 JVM 直接退出、
    # 或者编译到一半被打断的情况（曾经打出过只有 29 个 class 的半包）。
    ok = not errors and r.returncode == 0 and n > 0
    if ok:
        print("类型检查通过，生成 %d 个 class" % n)
    else:
        print("编译失败：exit=%s，生成 %d 个 class" % (r.returncode, n))
        tail = out_text.strip().splitlines()[-15:]
        for l in tail:
            print("  " + l)
    return 0 if ok else 1


def _decode(data):
    """javac 输出的编码随系统区域设置变，按 utf-8 → gbk → latin-1 依次尝试。"""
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
