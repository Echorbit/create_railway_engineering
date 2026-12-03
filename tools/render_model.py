"""把 neoforge:composite 模型（底轨 + 减速顶）离线渲染成 PNG，用于与游戏内效果比对。

用法:
    python tools/render_model.py 输出.png [--tile N] [--view iso|side|top|end]

要点:
  * 底轨 base 通过 parent 继承 create:block/track/z_ortho，不复制 elements —— 渲染时同样去读
    Create jar 里的模型文件，保证"看到的就是游戏会画的"。
  * uv 坐标系恒为 16 单位覆盖整张贴图（也就是游戏里的行为），不按 texture_size 换算。
"""
import argparse
import json
import os
import sys
import zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
sys.path.insert(0, HERE)
import gen_icon as gi  # noqa: E402

MOD = "create_railway_engineering"
CREATE_JAR = r"~/.minecraft/versions/1.21.1-NeoForge_21.1.266 mod test/mods/[机械动力] create-1.21.1-6.0.10.jar"
CREATE_CACHE = os.path.join(ROOT, "build", "probe", "createres")
MOD_ASSETS = os.path.join(ROOT, "src", "main", "resources", "assets")

_cache = {}


def _read_create(path):
    """从 Create jar 读取 assets/create/<path>，缺文件返回 None。"""
    if not os.path.isdir(CREATE_CACHE):
        os.makedirs(CREATE_CACHE, exist_ok=True)
        with zipfile.ZipFile(CREATE_JAR) as z:
            for n in z.namelist():
                if n.startswith("assets/create/models/block/track/") or n.startswith(
                    "assets/create/textures/block/standard_track"
                ):
                    out = os.path.join(CREATE_CACHE, n)
                    os.makedirs(os.path.dirname(out), exist_ok=True)
                    with open(out, "wb") as f:
                        f.write(z.read(n))
    full = os.path.join(CREATE_CACHE, "assets", "create", "models", path + ".json")
    return full if os.path.exists(full) else None


def resolve(ref):
    """把 'create:block/track/z_ortho' 这类引用解析成本地文件路径。"""
    ns, path = ref.split(":", 1) if ":" in ref else ("minecraft", ref)
    if ns == "create":
        return _read_create(path)
    if ns == MOD:
        p = os.path.join(MOD_ASSETS, MOD, "models", path + ".json")
        return p if os.path.exists(p) else None
    return None  # minecraft:block/block 之类，无 elements


def load(ref, depth=0):
    """加载模型并展开 parent / composite，返回 (elements, textures)。"""
    if ref in _cache:
        return _cache[ref]
    path = resolve(ref)
    if path is None or depth > 8:
        return [], {}

    with open(path, encoding="utf-8") as f:
        data = json.load(f)

    elements, textures = [], {}
    parent = data.get("parent")
    if parent:
        pe, pt = load(parent, depth + 1)
        elements += pe
        textures.update(pt)

    for child in (data.get("children") or {}).values():
        ce, ct = load(child["parent"], depth + 1)
        elements += ce
        textures.update(ct)

    textures.update(data.get("textures") or {})
    elements += data.get("elements") or []

    _cache[ref] = (elements, textures)
    return _cache[ref]


def tex_path(ref):
    """贴图引用 -> 本地 png 路径。"""
    ns, path = ref.split(":", 1) if ":" in ref else ("minecraft", ref)
    if ns == "create":
        p = os.path.join(CREATE_CACHE, "assets", "create", "textures", path + ".png")
    elif ns == MOD:
        p = os.path.join(MOD_ASSETS, MOD, "textures", path + ".png")
    else:
        p = os.path.join(MOD_ASSETS, "minecraft", "textures", path + ".png")
    if not p.endswith(".png"):
        p += ".png"
    return p


def flatten(elements, ref):
    """把 #xxx 贴图引用解析成文件路径，并返回可直接喂给 gen_icon 的模型。"""
    _, textures = load(ref)
    out = {}
    for k, v in textures.items():
        if v.startswith("#"):
            out[k] = v
        else:
            out[k] = tex_path(v)
    # 解析二级引用
    for k, v in list(out.items()):
        seen = 0
        while isinstance(out.get(k), str) and out[k].startswith("#") and seen < 8:
            out[k] = out.get(out[k][1:], out[k])
            seen += 1
    return {"elements": elements, "textures": out}, out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("out")
    ap.add_argument("--model", default=f"{MOD}:block/retarder_track_zo")
    ap.add_argument("--tile", type=int, default=1, help="沿轨道方向（z）平铺格数")
    ap.add_argument("--size", type=int, default=1100)
    ap.add_argument("--yaw", type=float, default=None)
    ap.add_argument("--pitch", type=float, default=None)
    args = ap.parse_args()

    elements, textures = load(args.model)
    model, texmap = flatten(elements, args.model)
    texmap = {k: v for k, v in texmap.items() if isinstance(v, str)}
    model["textures"] = texmap

    # z_ortho 的轨道沿 z 走（x 方向只是道床横向超宽 2.74 格），所以平铺必须沿 z。
    # 之前沿 x 平铺会让相邻格的道床互相错叠，看起来像贴图崩了。
    faces = []
    for i in range(args.tile):
        faces += gi.build_faces(model, texmap, 16.0, offset=(0.0, 0.0, i * 16.0))

    gi.use_vanilla_shading(True)
    kw = {"size": args.size}
    if args.yaw is not None:
        kw["yaw"] = args.yaw
    if args.pitch is not None:
        kw["pitch"] = args.pitch
    try:
        img = gi.render(faces, **kw)
    except TypeError:
        img = gi.render(faces, size=args.size)
    img.save(args.out)
    print("wrote", args.out, "| faces", len(faces), "| tile", args.tile)


if __name__ == "__main__":
    main()


# ── 透视投影：让预览更接近游戏里的视线 ───────────────────────────────
def make_perspective(size, cam, target, fov=42.0):
    import math

    def norm(v):
        n = math.sqrt(sum(c * c for c in v)) or 1.0
        return [c / n for c in v]

    def sub(a, b):
        return [a[i] - b[i] for i in range(3)]

    def cross(a, b):
        return [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]

    def dot(a, b):
        return sum(a[i] * b[i] for i in range(3))

    fwd = norm(sub(target, cam))
    right = norm(cross([0.0, 1.0, 0.0], fwd))
    up = cross(fwd, right)
    f = size / (2.0 * math.tan(math.radians(fov) / 2.0))

    def project(p):
        d = sub(p, cam)
        cx, cy, cz = dot(d, right), dot(d, up), dot(d, fwd)
        cz = max(0.05, cz)
        return (size / 2.0 + f * cx / cz, size / 2.0 - f * cy / cz, 1.0 / cz)

    return project
