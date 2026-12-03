#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""离线构建：javac 编译 + package_jar 打包，一条命令出 jar。

为什么需要这个脚本：这台机器上原本没有 JDK，之前的 jar 是把旧 jar 里的 class
抽出来重新拼的 —— 于是"改了 Java 源码，包里却没变"，排查模型问题时会以为是
渲染出错，其实是代码根本没编进去。现在 JDK 解压在 ``~/jdk``，
Minecraft / NeoForge 的类由 ``build/javac-args.txt`` 提供（Gradle 跑过一次后
留下的完整 classpath），Create 的三包 jarjar 依赖在首次运行时自动解包，
全程不需要联网。

用法::

    python tools/build_offline.py            # 编译 + 打包
    python tools/build_offline.py --install  # 顺便装进测试实例的 mods

产物：``~/Downloads/create_railway_engineering-<version>.jar``
"""
import argparse
import glob
import os
import re
import subprocess
import sys
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, ".."))
DEPS = os.path.join(ROOT, "build", "deps")
CLASSES = os.path.join(ROOT, "build", "classes")
ARGS = os.path.join(ROOT, "build", "javac-args.txt")

DEFAULT_CREATE = ("~/.minecraft/versions/1.21.1-NeoForge_21.1.266 mod test"
                  "/mods/[机械动力] create-1.21.1-6.0.10.jar")
DEFAULT_MODS = "~/.minecraft/versions/1.21.1-NeoForge_21.1.266 mod test/mods"

# jarjar 里需要单独解包的：javac 不能读嵌套 jar
NESTED = ("flywheel", "Registrate", "ponder")


def find_javac() -> str:
    """按 javac 可执行文件定位 JDK：JAVA_HOME -> 本地解压目录 -> PATH。"""
    home = os.environ.get("JAVA_HOME")
    if home:
        exe = os.path.join(home, "bin", "javac.exe")
        if os.path.isfile(exe):
            return exe
    for exe in sorted(glob.glob("~/jdk/jdk-*/bin/javac.exe"), reverse=True):
        if os.path.isfile(exe):
            return exe
    from shutil import which
    exe = which("javac")
    if exe:
        return exe
    raise SystemExit("找不到 javac：设置 JAVA_HOME，或把 JDK 解压到 ~/jdk/jdk-*")


def unpack_nested(create_jar: str) -> list[str]:
    """把 Create 里的 flywheel / registrate / ponder 解到 build/deps（只做一次）。"""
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
            print(f"    解包 {base} -> build/deps/{tag}")
            made.append(out)
    return made


def base_classpath() -> str:
    if not os.path.isfile(ARGS):
        raise SystemExit(
            "缺 build/javac-args.txt（Minecraft/NeoForge 的 classpath）。\n"
            "先跑一次 ./gradlew compileJava，或手动按 .minecraft/libraries 生成一份。")
    text = open(ARGS, encoding="utf-8", errors="replace").read()
    return prioritize_neoforge(re.search(r"-cp\s+(\S+)", text).group(1))


def prioritize_neoforge(cp: str) -> str:
    """把目标版本的 NeoForge 放到 classpath 最前面。

    NeoForge 的 client jar 会**覆盖**原版同名类（比如
    ``ItemBlockRenderTypes`` 多出 ``setRenderLayer(Block, RenderType)``）。
    而 ``javac`` 是按 classpath 顺序取第一个同名类：原版 client jar 排在前面时，
    拿到的是没被 patch 的版本，于是编译报 "cannot find symbol: setRenderLayer"。
    这里把 neoforge-<目标版本>-client/universal 提到最前，其余顺序不动。
    """
    target = os.environ.get("NEOFORGE_VERSION", "21.1.266")
    parts = cp.split(";")
    head = [p for p in parts if os.path.basename(p).startswith(f"neoforge-{target}")]
    if not head:
        return cp
    rest = [p for p in parts if p not in head]
    return ";".join(head + rest)



def gradle_property(key: str, fallback: str = "") -> str:
    """读 gradle.properties 里的单项（构建名 / 版本号都以那里为准）。"""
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
    ap.add_argument("--create", default=DEFAULT_CREATE, help="Create 的 jar 路径")
    ap.add_argument("--install", action="store_true", help="打包后装进测试实例 mods")
    args = ap.parse_args()

    javac = find_javac()
    print(f"[1/3] javac  {javac}")
    deps = unpack_nested(args.create)

    for d in (CLASSES,):
        os.makedirs(d, exist_ok=True)
    for f in glob.glob(os.path.join(CLASSES, "**", "*.class"), recursive=True):
        os.remove(f)

    # 有空格的本机路径会让 @argfile 解析错位，统一拷到无空格的 build/deps
    local_create = os.path.join(DEPS, "create.jar")
    if not os.path.isfile(local_create) or os.path.getsize(local_create) != os.path.getsize(args.create):
        import shutil
        shutil.copy2(args.create, local_create)

    cp = ";".join([base_classpath(), local_create] + deps)
    srcs = sorted(glob.glob(os.path.join(ROOT, "src/main/java/**/*.java"), recursive=True))
    argfile = os.path.join(ROOT, "build", "javac-build.txt")
    with open(argfile, "w", encoding="utf-8") as f:
        f.write("\n".join(["-cp", cp, "-d", CLASSES, "-encoding", "UTF-8", "-proc:none"] + srcs))

    print(f"[2/3] 编译 {len(srcs)} 个源文件")
    proc = subprocess.run([javac, "-J-Duser.language=en", "@" + argfile],
                          capture_output=True, text=True, encoding="utf-8", errors="replace")
    if proc.returncode != 0:
        print(proc.stdout or "", proc.stderr or "")
        return 1
    n = len(glob.glob(os.path.join(CLASSES, "**", "*.class"), recursive=True))
    print(f"      成功，{n} 个 class")

    print("[3/3] 打包")
    cmd = [sys.executable, os.path.join(HERE, "package_jar.py")]
    rc = subprocess.run(cmd).returncode
    if rc == 0 and args.install:
        # 装进实例：先把 mods 里所有本模组的旧包删掉，再拷当前版本。
        # 两个同名 jar（旧版本号、旧命名）同时存在会因 modId 冲突直接崩在加载阶段。
        import shutil
        name = gradle_property("mod_archive_name") or gradle_property("mod_id")
        version = gradle_property("mod_version")
        src = os.path.join(os.path.expanduser("~"), "Downloads", f"{name}-{version}.jar")
        os.makedirs(DEFAULT_MODS, exist_ok=True)
        for stale in glob.glob(os.path.join(DEFAULT_MODS, f"{name}-*.jar")):
            os.remove(stale)
            print(f"      移除旧包 {os.path.basename(stale)}")
        dst = os.path.join(DEFAULT_MODS, f"{name}-{version}.jar")
        shutil.copy2(src, dst)
        print(f"      已安装 {dst}")
    return rc


if __name__ == "__main__":
    sys.exit(main())
