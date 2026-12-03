# 机械动力：铁道工程 · Create: Railway Engineering

> 仓库：`create_railway_engineering`（私有）· 模组 ID：`create_railway_engineering` · 作者：Echorbit · 版本 1.0.0

NeoForge 1.21.1 的减速顶模组。**只做两件东西**：减速顶，以及带减速顶的列车轨道。
不生成列车、不做调度，信号与联锁仍归 Create / Infinite Railways。

## 两件东西

| 物品 | 用法 |
|---|---|
| **减速顶** `retarder_pot` | 对着任意列车直轨（Create、汽鸣铁道，只要是 `TrackBlock` 的直股）使用，整格换成带一对减速顶的轨道；对着别处使用则放一台地面减速顶。装在轨道上的顶可以用 Create 扳手右键拆下，轨道原样保留。 |
| **带减速顶的列车轨道** `retarder_track` | 像普通轨道一样两点选线铺设：先点起点、再点终点。曲线与坡道段铺成普通轨道外观，直股自带一对减速顶。顶与轨是一体，扳手拆不掉，要拆就整格拆掉重铺。 |

右键任一减速顶切换临界速度档位（1.00 / 1.11 / 1.25 / 1.40 m/s）。

## 物理

油气式减速顶没有外部能源：车轮压过顶帽时把顶帽顶回去，靠摩擦吸收动能。

- **只在超过临界速度时出力**，车速压回临界值就撒手——这是"限速器"，不是刹车；
- 单台制动功取《中国铁路减速顶与调速技术》TDJ-302 实测值 **932 J**、行程 92 mm，
  折算顶力约 10 kN，一格两根轨各一台；
- 车辆检测与制动施加全部走 Create SimuRail 的物理转向架（可选依赖）。
  没装 SimuRail 时减速顶照常安装、照常动画，只是没有车可顶。

想让列车明显减速，就照真实编组场那样连铺几格（顶群）——一个制动位有几十台顶。

## 诊断

```
/create_railway_engineering pot probe
```

把最近一台减速顶"看到的车"打出来：SimuRail 原始速度、单位换算系数、
子世界接入数与每个转向架的判断。减速顶不出力时先跑它。

## 构建

```bash
python tools/preflight.py --compile         # 资源交叉校验 + 离线类型检查
python tools/package_jar.py --version 1.0.0 --out build/libs
```

产物 `create_railway_engineering-1.0.0.jar`，直接丢进 `mods/`。

依赖：NeoForge 21.1+、Create 6.0+；SimuRail 0.1.4+ 可选。
