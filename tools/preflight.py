#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""打包前自检。任何一项失败就不许打包。

教训：0.3.1 里三种信号机的灯位是紫黑棋盘格，原因是 composite 子模型把贴图路径
直接写在面上而不是走 #变量——静态检查只看 textures 段就漏了。所以这个脚本
按「真正会渲染的东西」逐层核：注册方块 → blockstate → model → parent → 面贴图 → 图集。

用法：
    python tools/preflight.py            # 资源 + 语言 + 结构
    python tools/preflight.py --compile  # 额外跑一次离线编译
"""
from __future__ import annotations

import json
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
ASSETS = ROOT / "src/main/resources/assets/create_railway_engineering"
MODELS = ASSETS / "models/block"
DATA = ROOT / "src/main/resources/data/infiniterailways/structure"
JAVA = ROOT / "src/main/java"

sys.path.insert(0, r"~/tools")
import nbtio as N  # noqa: E402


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
    """注册的方块必须都有 blockstate；blockstate 也不能指向不存在的方块。"""
    reg = set()
    src = (JAVA / "com/echorbit/railwayengineering/registry/ModBlocks.java").read_text(encoding="utf-8")
    import re

    for m in re.finditer(r'register\w*\(\s*"([a-z_]+)"', src):
        reg.add(m.group(1))
    bs = {p.stem for p in (ASSETS / "blockstates").glob("*.json")}

    missing_bs = reg - bs
    orphan_bs = bs - reg
    for name in sorted(missing_bs):
        rep.err(f"方块 {name} 已注册但没有 blockstates/{name}.json → 游戏里是 missingno 立方体")
    for name in sorted(orphan_bs):
        rep.err(f"blockstates/{name}.json 没有对应注册方块")


def check_blockstates(rep: Report):
    models = {p.relative_to(ASSETS / "models").with_suffix("").as_posix()
              for p in (ASSETS / "models").rglob("*.json")}
    for p in sorted((ASSETS / "blockstates").glob("*.json")):
        try:
            d = json.loads(p.read_text(encoding="utf-8"))
        except Exception as e:
            rep.err(f"{p.name}: JSON 解析失败 {e}")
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
            rep.err(f"{p.name}: 没有引用任何模型")
        for r in refs:
            if r.startswith("create_railway_engineering:") and r.split(":", 1)[1] not in models:
                rep.err(f"{p.name}: 引用了不存在的模型 {r}")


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
            rep.err(f"{rel}: JSON 解析失败 {e}")
            continue

        parent = d.get("parent")
        if isinstance(parent, str) and parent.startswith("create_railway_engineering:"):
            if parent.split(":", 1)[1] not in models:
                rep.err(f"{rel}: parent 不存在 {parent}")

        textures = d.get("textures") or {}
        for k, v in textures.items():
            if not isinstance(v, str):
                continue
            if ":" not in v:
                rep.err(f"{rel}: textures.{k} 缺命名空间 -> {v}")
                continue
            if v.startswith("create_railway_engineering:"):
                t = v.split(":", 1)[1]
                if t.endswith(".png"):
                    t = t[:-4]
                if t not in tex:
                    rep.err(f"{rel}: textures.{k} 文件不存在 -> {v}")

        # 面引用：composite 的子模型必须走 #变量，直接路径在这里拿不到图集
        for ei, el in enumerate(d.get("elements") or []):
            for face, spec in (el.get("faces") or {}).items():
                t = spec.get("texture")
                if t is None:
                    rep.err(f"{rel}: element[{ei}].{face} 没有 texture")
                elif t.startswith("#"):
                    if t[1:] not in textures:
                        rep.err(f"{rel}: 面 {t} 在 textures 里没有定义")
                elif ":" not in t:
                    rep.err(f"{rel}: 面贴图 {t} 缺命名空间")
                elif t.startswith("create_railway_engineering:"):
                    tt = t.split(":", 1)[1]
                    if tt.endswith(".png"):
                        tt = tt[:-4]
                    if tt not in tex:
                        rep.err(f"{rel}: 面贴图文件不存在 {t}")


def check_lang(rep: Report):
    lang = ASSETS / "lang"
    keys = {}
    for name in ("zh_cn", "en_us"):
        p = lang / f"{name}.json"
        if not p.exists():
            rep.err(f"缺少语言文件 {p.name}")
            continue
        try:
            d = json.loads(p.read_text(encoding="utf-8"))
        except Exception as e:
            rep.err(f"{p.name}: JSON 解析失败 {e}")
            continue
        keys[name] = set(d)
    if len(keys) == 2:
        only_zh = keys["zh_cn"] - keys["en_us"]
        only_en = keys["en_us"] - keys["zh_cn"]
        for k in sorted(only_zh):
            rep.err(f"语言键只有中文: {k}")
        for k in sorted(only_en):
            rep.err(f"语言键只有英文: {k}")


def check_command_lang(rep: Report):
    """代码里用到的语言键必须真的存在。

    命令的反馈是最容易漏的地方：键名写错不会报错，游戏里只会直接显示
    `create_railway_engineering.cmd.station.terrain` 这种裸键。这里把 Java 里所有
    `"create_railway_engineering.xxx"` 字面量（含 headKey / formKey 这类返回键名的辅助方法）
    都抠出来，两份语言文件各核一遍。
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
        for m in re.finditer(r'"(create_railway_engineering\.[a-zA-Z0-9_.]+)"', text):
            used.setdefault(m.group(1), set()).add(p.name)

    if not used:
        rep.err("Java 里一个语言键都没扫到，检查脚本本身")
        return
    for key, files in sorted(used.items()):
        for name in ("zh_cn", "en_us"):
            if key in keys[name]:
                continue
            # `"create_railway_engineering.msg.switch." + state` 这种拼接用法：只要有同前缀的键就放过
            if any(k.startswith(key) for k in keys[name]):
                continue
            rep.err(f"{','.join(sorted(files))}: 语言键 {key} 不在 {name}.json")
    rep.note(f"代码引用语言键 {len(used)} 个，两份语言文件齐全")

    check_goggle_lang(rep, keys)


def check_goggle_lang(rep: Report, keys: dict):
    """护目镜面板的键是拼接出来的（`GOGGLE + "cap.down"`，甚至三元里挑一个），
    上面的整串匹配扫不到。这里两头都查：

    * 代码里 `GOGGLE + "tail"` 拼出来的键必须存在，否则游戏里直接显示裸键；
    * 语言里每个 goggles.* 键的尾段必须真的作为字面量出现在 Java 里，防止死键。
    """
    prefix = "create_railway_engineering.goggles."
    texts = {p.name: p.read_text(encoding="utf-8") for p in JAVA.rglob("*.java")}
    blob = "\n".join(texts.values())
    tails = set()
    for literal in re.findall(r'"([a-z][a-z0-9_.]*)"', blob):
        tails.add(literal)
        # 整串写法（BogeyNames 里那个默认名）等价于尾段
        if literal.startswith(prefix):
            tails.add(literal[len(prefix):])

    for m in re.finditer(r'GOGGLE\s*\+\s*"([a-z0-9_.]+)"', blob):
        key = prefix + m.group(1)
        for name in ("zh_cn", "en_us"):
            if key not in keys[name]:
                rep.err(f"护目镜键缺失: {key} 不在 {name}.json")

    for name in ("zh_cn", "en_us"):
        for key in keys[name]:
            if not key.startswith(prefix):
                continue
            tail = key[len(prefix):]
            if tail not in tails:
                rep.err(f"{name}.json 里的 {key} 没有任何代码使用（找不到字面量 \"{tail}\"）")


def check_structures(rep: Report):
    # 只对轨道几何做硬校验的站房（我们自己重做过调色板的那批）
    strict = set(p.name for p in DATA.glob("station_*.nbt"))
    for p in sorted(DATA.glob("*.nbt")):
        try:
            _, (_, root) = N.load(str(p))
        except Exception as e:
            rep.err(f"{p.name}: 读取失败 {e}")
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
                rep.err(f"{p.name}: 轨道不在同一层 {sorted(ys)}")
            # 与 RU 的 SchematicValidator 同规则：轨道块是否共享 x 决定走向。
            # 只看走向轴的两端，垂直轴本来就只占一两行（单股道）或两三条（双股道）。
            shares_x = len({t[0] for t in tracks}) < len(tracks)
            if shares_x:
                zs = {t[2] for t in tracks}
                if min(zs) != 0 or max(zs) != size[2] - 1:
                    rep.err(f"{p.name}: 沿 Z 轴但没贴住 z=0 / z={size[2] - 1}（{min(zs)}..{max(zs)}）")
            else:
                xs = {t[0] for t in tracks}
                if min(xs) != 0 or max(xs) != size[0] - 1:
                    rep.err(f"{p.name}: 沿 X 轴但没贴住 x=0 / x={size[0] - 1}（{min(xs)}..{max(xs)}）")

        # 行李滑道（chute / millstone）是明确的错误：那是把行李从雨棚溜到站台的装置，
        # 换过调色板之后只剩一堆悬空的红白槽，必须拆干净。
        bad = sorted({n for n in names if n in ("create:chute", "create:millstone")})
        if bad:
            rep.err(f"{p.name}: 仍残留行李滑道装置 {bad}")
        # 金属梁是结构自带的装饰桁架（cr_* 和 td_* 都有），不是错误，只报数
        girders = sum(1 for b in N.get(root, "blocks")[2]
                      if names[N.get(b, "state")] == "create:metal_girder")
        if girders:
            rep.note(f"{p.name}: 自带 {girders} 根 metal_girder（屋架装饰，"
                     f"游戏里 /create_railway_engineering station strip 可拆）")


def check_track_props(rep: Report):
    """轨道方块的属性名，必须跟 create.jar 里 TrackBlock 实际注册的名字一字不差。

    坑：TrackBlock 的布尔属性字段叫 HAS_BE，但序列化名是 "turn"
    （BooleanProperty.create("turn")）。blockstate 里写 has_be 会被判成未知属性，
    整个文件 380 个变体全部作废，方块渲染成紫黑 missingno 立方体。
    这个错误编译期和静态检查都看不出来，只有进游戏看日志才会发现，所以在包里反查。
    """
    javap = pathlib.Path(r"~/jdk/jdk-21.0.13.1+2/bin/javap.exe")
    jar = pathlib.Path(r"~/jars/create.jar")
    if not javap.exists() or not jar.exists():
        rep.note("找不到 javap / create.jar，跳过轨道属性名核对")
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
        rep.note("没能从字节码里解析出属性名，跳过")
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
            rep.err(f"{p.name}: 未知属性 {sorted(unknown)}"
                    f"（TrackBlock 实际是 {sorted(names.values())}）")
        if names["HAS_BE"] not in props:
            rep.err(f"{p.name}: 缺少 {names['HAS_BE']}= 维度，变体覆盖不全")
    rep.note(f"轨道属性名与 create.jar 一致（HAS_BE 序列化为 {names['HAS_BE']}）")


def check_mixins(rep: Report):
    """混入配置 → 目标类 → 注入点。混入写错不会在编译期报错，只会在启动时炸。"""
    cfg_path = ROOT / "src/main/resources/create_railway_engineering.mixins.json"
    toml_text = (ROOT / "src/main/resources/META-INF/neoforge.mods.toml").read_text(encoding="utf-8")
    if not cfg_path.exists():
        # 精简版没有混入：mods.toml 也没挂 [[mixins]] 就是对的，不是错
        if "[[mixins]]" in toml_text:
            rep.err("mods.toml 挂了 [[mixins]] 但没有 create_railway_engineering.mixins.json")
        else:
            rep.note("未使用混入")
        return
    try:
        cfg = json.loads(cfg_path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as e:
        rep.err(f"create_railway_engineering.mixins.json 不是合法 JSON：{e}")
        return

    pkg = cfg.get("package", "")
    entries = cfg.get("mixins", []) + cfg.get("client", []) + cfg.get("server", [])

    # 1. 清单里的每个混入都要有对应的源文件
    for name in entries:
        src = ROOT / "src/main/java" / pkg.replace(".", "/") / (name + ".java")
        if not src.exists():
            rep.err(f"混入 {name} 没有源文件（{src.relative_to(ROOT)}）")

    # 2. mods.toml 必须真的挂上了这份配置，否则混入根本不会加载
    toml = (ROOT / "src/main/resources/META-INF/neoforge.mods.toml").read_text(encoding="utf-8")
    if 'config = "create_railway_engineering.mixins.json"' not in toml:
        rep.err("neoforge.mods.toml 没有 [[mixins]] config = \"create_railway_engineering.mixins.json\"")

    # 3. 每个 @Mixin(value = X.class) 的目标类都要真的在 Create 里
    create_jar = pathlib.Path(r"~/jars/create.jar")
    if not create_jar.exists():
        rep.note("找不到 create.jar，跳过混入目标类核对")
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
            # 嵌套类型在 class 文件里是 Outer$Inner，直接按点换目录会找不到
            pkg_dir, _, outer = target.rpartition(".")
            outer_dir, _, outer_simple = pkg_dir.rpartition(".")
            candidates = [
                target.replace(".", "/") + ".class",
                outer_dir.replace(".", "/") + "/" + outer_simple + "$" + outer + ".class",
            ]
            if not any(c in names for c in candidates):
                rep.err(f"{name}: 目标类 {target} 不在 create.jar 里")

    # 4. 最脆的一处：TravellingPoint.travel 里第 3 处 getConnectionsFrom 之后必须紧跟
    #    canTravelTo（逆向分支的参数颠倒判断就挂在那里），偏移了标记就打歪了。
    javap = pathlib.Path(r"~/jdk/jdk-21.0.13.1+2/bin/javap.exe")
    if not javap.exists():
        rep.note("找不到 javap，跳过注入点核对")
        return

    r = subprocess.run(
        [str(javap), "-c", "-p", "-classpath", str(create_jar),
         "com.simibubi.create.content.trains.entity.TravellingPoint"],
        capture_output=True, text=True, encoding="utf-8", errors="replace")
    out = r.stdout or ""
    if "错误 0 条" in out or not out:
        pass
    body = out.split("public double travel(com.simibubi.create.content.trains.graph.TrackGraph, double, "
                     "com.simibubi.create.content.trains.entity.TravellingPoint$ITrackSelector, "
                     "com.simibubi.create.content.trains.entity.TravellingPoint$IEdgePointListener, "
                     "com.simibubi.create.content.trains.entity.TravellingPoint$ITurnListener, "
                     "com.simibubi.create.content.trains.entity.TravellingPoint$IPortalListener)", 1)
    if len(body) < 2:
        rep.err("TravellingPoint 里找不到六参 travel 方法，逆向分支的混入会失效")
        return
    section = body[1].split("\n  public ", 1)[0]
    gets = [i for i, line in enumerate(section.splitlines()) if "getConnectionsFrom" in line]
    if len(gets) < 3:
        rep.err(f"六参 travel 里 getConnectionsFrom 只有 {len(gets)} 处，ordinal=2 会打空")
        return
    lines = section.splitlines()
    third = gets[2]
    if not any("canTravelTo" in lines[k] for k in range(third, min(third + 8, len(lines)))):
        rep.err("第 3 处 getConnectionsFrom 之后没跟 canTravelTo，逆向分支注入点不对")
    else:
        rep.note("逆向分支注入点核对通过")


def check_compile(rep: Report):
    cmd = [sys.executable, str(ROOT / "tools/offline_typecheck.py"),
           "--java-home", r"~/jdk/jdk-21.0.13.1+2",
           "--minecraft", r"~/.minecraft",
           "--extra-cp", r"~/jars/create.jar",
           "--extra-cp", r"~/jars/ponder.jar",
           "--extra-cp", r"~/jars/flywheel.jar"]
    r = subprocess.run(cmd, capture_output=True)
    out = (r.stdout or b"").decode("utf-8", "replace") + (r.stderr or b"").decode("utf-8", "replace")
    # 只看"错误 0 条"会漏掉真正的失败（输出编码不对时这行照样会打印），
    # 所以退出码、错误条数和 class 数量三者一起判。
    import re as _re
    m = _re.search(r"生成 (\d+) 个 class", out)
    classes = int(m.group(1)) if m else 0
    if r.returncode != 0 or classes == 0:
        rep.err("离线编译失败：\n" + "\n".join(out.strip().splitlines()[-12:]))
    else:
        rep.note("Java 编译通过（%d 个 class）" % classes)


def check_uv_stretch(rep: Report):
    """面 UV 的跨度不该远大于这个面的实际尺寸。

    模型里把每个小面都写满 0..16 时，1 px 高的薄片会把整张贴图压成一条，
    游戏里看一眼就是"横条纹/一片灰"。这条检查专门抓这种回归。

    灯面以前是豁免的，理由是"故意把灯圈放大到小面板上"——这是错的：
    2x0.9 的灯窗铺满整幅 16x16，圆形灯罩被压成一条竖着的色带，
    边缘还会采到图集里相邻的贴图（屏幕上偏紫红）。现在灯面也和别的面一样
    按自身长宽取图中心，所以不再豁免。
    """
    for p in sorted(MODELS.rglob("*.json")):
        try:
            d = json.loads(p.read_text(encoding="utf-8"))
        except Exception:
            continue
        if "elements" not in d:
            continue
        # 轨道基底几何是逐元素照抄 Create 的 z_ortho/x_ortho（uv、拉伸比例都是 Create 的
        # 原始数据），拉伸是刻意的，不参与本模组的 1:1 检查。
        if "copied verbatim from Create" in str(d.get("credit", "")):
            continue
        for i, e in enumerate(d.get("elements", [])):
            f, t = e["from"], e["to"]
            for name, fc in e.get("faces", {}).items():
                uv = fc.get("uv")
                tex = fc.get("texture", "")
                # 贴图键要先展开：Create 的轨道几何写的是 "#1"/"#2"，
                # 实际指向 create:block/standard_track(_mip)，同样按图集拉伸采样。
                resolved = d.get("textures", {}).get(tex.lstrip("#"), tex)
                # Create 的 standard_track 是一张 32x32 分区图集，枕木/钢轨各取一小块
                # 拉满整个面（Create 自己的模型也这么做）。这种拉伸是有意的，
                # 不按比例算；本模组自己的贴图仍然严格按 1 像素对 1 像素检查。
                if tex == "#track" or "standard_track" in tex or "standard_track" in str(resolved):
                    continue
                if uv is None:
                    rep.err(f"{p.name} elem#{i} {name}: 面没有 UV")
                    continue
                if name in ("north", "south"):
                    du, dv = abs(t[0] - f[0]), abs(t[1] - f[1])
                elif name in ("east", "west"):
                    du, dv = abs(t[2] - f[2]), abs(t[1] - f[1])
                else:
                    du, dv = abs(t[0] - f[0]), abs(t[2] - f[2])
                su, sv = abs(uv[2] - uv[0]), abs(uv[3] - uv[1])
                # 32px 贴图上 1:1 是 uv 跨度为面尺寸的一半；帽件只有 3 px 见方，
                # 按 1:1 采样只能看到半个拉丝周期，所以帽面故意压到 5~6 特素/像素。
                limit = 3.2 if tex in ("#cap", "#cap_top") else 1.6
                if (du > 0.01 and su / du > limit) or (dv > 0.01 and sv / dv > limit):
                    rep.err(f"{p.name} elem#{i} {name}: UV {su:.1f}x{sv:.1f} "
                            f"贴在 {du:.1f}x{dv:.1f} 的面上，纹理被压缩")


def main() -> int:
    compile_too = "--compile" in sys.argv

    sections = [
        ("注册方块 ↔ blockstate", check_registry),
        ("blockstate → model", check_blockstates),
        ("model → parent → 面贴图", check_models),
        ("模型面 UV 比例", check_uv_stretch),
        ("轨道方块属性名", check_track_props),
        ("语言文件键对齐", check_lang),
        ("代码引用语言键", check_command_lang),
        ("混入配置与注入点", check_mixins),
        ("站房结构完整性", check_structures),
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
        rep.show("Java 编译")
        total += len(rep.errors)

    print()
    if total:
        print(f"自检未通过：{total} 个问题，先修完再打包。")
        return 1
    print("自检通过，可以打包。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
