#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""无 Gradle 打 mod jar：把 build/classes + src/main/resources 合成一个可运行的 jar。

为什么能这么干：
- NeoForge 21.x 运行时使用 Mojang 官方映射名（不再走 SRG），所以 javac 用
  `client-1.21.1-official.jar` 编出来的 class 可以直接在游戏里加载；
- 本模组没有 mixin、没有 jarJar 嵌套依赖，ModDevGradle 的 jar 任务在这里
  只剩"复制 + 替换 mods.toml 里的 ${file.jarVersion}"。

产物可直接丢进 mods/。仍然建议在有网环境跑一次 `./gradlew build` 出正式包。

用法：
    python tools/package_jar.py --version 1.0.0 --out build/libs
"""
import argparse, os, sys, zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, ".."))
CLASSES = os.path.join(ROOT, "build", "classes")
RES = os.path.join(ROOT, "src", "main", "resources")

# 打包时统一时间戳，jar 内容可复现（同样的源 -> 同样的字节）
STAMP = (2026, 12, 2, 0, 0, 0)


def gradle_property(key, fallback=None):
    """从 gradle.properties 读一项，缺文件或缺键时返回 fallback。"""
    path = os.path.join(ROOT, "gradle.properties")
    if os.path.isfile(path):
        with open(path, encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if line.startswith(key + "="):
                    return line.split("=", 1)[1].strip()
    return fallback


def archive_name():
    """产物名取自 gradle.properties 的 mod_archive_name，缺省回退 mod_id。

    仓库与产物叫 create_railway_engineering，而 modId 仍是 create_railway_engineering ——
    modId 已经写进方块注册名和存档，不能动。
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
    # 版本号只有一个来源：gradle.properties 的 mod_version。
    # 以前这里默认 0.1.0、安装脚本硬编码 1.0.0，出来的 jar 名和 mods.toml 里的版本对不上。
    ap.add_argument("--version", default=None, help="缺省读 gradle.properties 的 mod_version")
    ap.add_argument("--out", default=None, help="输出目录，默认用户 Downloads")
    ap.add_argument("--install", default=None, help="额外复制到该 mods 目录")
    args = ap.parse_args()
    version = args.version or gradle_property("mod_version") or "0.0.0"

    if not os.path.isdir(CLASSES):
        raise SystemExit("找不到 %s，先跑 tools/offline_typecheck.py" % CLASSES)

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

        # Apache-2.0 第 4 条：再分发必须随包带许可与声明。源文件只放一份在仓库根，
        # 打包时塞进 META-INF，避免源码树里出现两份可能不同步的副本。
        for extra in ("LICENSE", "NOTICE"):
            full = os.path.join(ROOT, extra)
            if os.path.isfile(full):
                with open(full, "rb") as f:
                    add("META-INF/" + extra, f.read())

    size = os.path.getsize(jar_path)
    # 自检：必须有的东西都在，且模板占位符已替换
    with zipfile.ZipFile(jar_path) as z:
        names = z.namelist()
        toml = z.read("META-INF/neoforge.mods.toml").decode("utf-8")
        problems = []
        if "${file.jarVersion}" in toml:
            problems.append("mods.toml 占位符未替换")
        if not any(n.startswith("com/echorbit/railwayengineering/") and n.endswith(".class") for n in names):
            problems.append("缺 class")
        # 精简版只有两个方块：减速顶与带减速顶的列车轨道
        for must in ("assets/create_railway_engineering/lang/zh_cn.json",
                     "assets/create_railway_engineering/lang/en_us.json",
                     "assets/create_railway_engineering/blockstates/retarder_pot.json",
                     "assets/create_railway_engineering/blockstates/retarder_track.json",
                     "data/create_railway_engineering/loot_table/blocks/retarder_pot.json",
                     "data/create_railway_engineering/loot_table/blocks/retarder_track.json",
                     "data/create_railway_engineering/recipe/retarder_pot.json",
                     "data/create_railway_engineering/recipe/retarder_track.json"):
            if must not in names:
                problems.append("缺 " + must)
        for must in ("retarder_pot", "retarder_track"):
            if "assets/create_railway_engineering/models/item/%s.json" % must not in names:
                problems.append("缺 %s 物品模型" % must)
        # 减速顶轨道必须挂在 create:tracks 上，否则 Create 的铺轨手点不中已有轨道
        for must in ("data/create/tags/block/tracks.json",
                     "data/create/tags/item/tracks.json",
                     "data/create/tags/block/girdable_tracks.json"):
            if must not in names:
                problems.append("缺标签 " + must)
        for must in ("META-INF/LICENSE", "META-INF/NOTICE"):
            if must not in names:
                problems.append("缺 " + must)

    print("输出  %s" % jar_path)
    print("大小  %.1f KB" % (size / 1024.0))
    print("条目  %d（class %d / 资源 %d）" % (len(names), len(classes), len(resources)))
    print("版本  %s（mods.toml 替换 %d 处）" % (version, renamed))
    if problems:
        print("问题  " + "; ".join(problems))
        return 1

    if args.install:
        import shutil
        os.makedirs(args.install, exist_ok=True)
        dest = os.path.join(args.install, os.path.basename(jar_path))
        shutil.copy2(jar_path, dest)
        print("已复制 %s" % dest)
    print("自检通过")
    return 0


if __name__ == "__main__":
    sys.exit(main())
