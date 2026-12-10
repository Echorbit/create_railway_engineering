# Create: Railway Engineering

An experimental railway equipment mod for Create on NeoForge 1.21.1.

Create gives you track, trains and stations. What it does not give you is the railway's equipment: a
desk a driver drives from, brakes that stop a train where the marker says, a decision about which
road a train takes, and a machine that throws the turnout that decision needs.

That is what this mod is. It is built on Create's own track graph rather than beside it, so the
stations, signals and junctions it works with are the ones your railway already has.

## On the footplate

**Locomotive consoles.** Three handles - power, reverser, brake - six named switches, a key switch
and an emergency button. A switch is defined by a name and a pair of item addresses, so it can carry
any frequency: a door, a lamp, another locomotive's horn. The diesel locomotive console adds three
engine keys for a Create Diesel Generators engine - run, idle and stop, one address at three
strengths, because that engine reads its redstone the other way round. The train operating console is
the same desk without them, for a locomotive whose rotation comes from a shaft, a motor, or anything
else this mod does not command.

**ATC Unit.** A cabinet beside a console, one per locomotive, that plans against the track graph and
drives the console for you. A destination is chosen from the station list; a station with several
platform roads answers with each road as a row, its length and whether reaching it means turning the
train round; a road can be changed while the train is running, without stopping it.

**Train Gearbox.** Between a power source and the bogeys: blue input, yellow output, a speed governor,
and a clutch that the reverser opens when it is centred.

**Exhaust.** Steam and diesel smokestacks, and the radiator fan, follow how hard the engine is working
instead of being simply on or off.

## Beside the track

**Retarder Train Track** carries one hydraulic retarder inside each rail; the **Hydraulic Retarder**
item fits a pot to track that is already laid, on level straight runs. **Controlled Retarder Track**
is the same device switched by redstone, with an adjustable critical speed. A rake can be brought to a
stand at a marker or held at a speed instead of relying on the driver.

**Train Speedometer** is a measuring section that reports the speed of a passing train, repeatable as
a wireless redstone signal. **Track Scale** weighs by bogie and reads axle load, vehicle mass and
train mass. **Track Circuit** reports whether its section is occupied. **Stop Marker** is a place a
train brakes on its curve and is held at, and a name that can be a station.

**Automatic Point Machine** is aimed by right-clicking the switch - or the rails over the points - and
then placed. It finds its turnout through the track graph, drives it, and reports the road the rails
are actually on, not the road it was asked for.

## The automatic side

Block sections and routes are what keep two trains apart. The railway is cut into sections at junctions
and signals; a section is leased to one train at a time; a route is granted whole or refused whole,
with its turnouts preset for it. The automatic side is released on three agreements - the route, the
points and the section - and a refusal names which of the three is missing: for the points it says
whether the machine disagrees with the plan or there is no machine there at all.

A run writes itself down: every switch it passes with the road the machine was told to hold, the road
it reports, and the direction the plan wanted there, plus a sample column twice a second. A train that
leaves its plan writes the record out by itself to `logs/create_railway_engineering/`, so the seconds
before the fault are still there after it.

## Requirements

- Minecraft 1.21.1, NeoForge 21.1 or newer
- Create 6.0.x - this mod subclasses `create:track`'s block and block entity, and 6.1 is not
  supported yet

Optional, each with the one thing it enables:

- **SimuRail 0.1.4+** - the physical side. Without it the devices still place and animate; there is
  simply nothing to brake and no switch for a point machine to throw.
- **Create Diesel Generators** - the diesel console's three engine keys.
- **Create: AFN 1.1.6+** - typed channels for the two frequency slots.
- **JEI** - recipe lookup only.

## Compatibility notes

- **Standard gauge only.** The retarders, the measuring sections, the scale, the track circuit and the
  stop marker are their own track materials, so Steam 'n' Rails' narrow, wide and monorail lines have
  no equivalent blocks.
- **A Steam 'n' Rails switch is driven, not merely watched.** Its automatic mode turns the blades to
  follow whichever exit the last train took; while a route holds that throat, that re-decision is
  refused, so a switch cannot quietly accommodate a train that already went the wrong way.
- **A turnout with nothing to throw it** is reported as a road nobody drives, and the automatic side
  stops rather than choosing a road for itself.

## Commands

`/create_railway_engineering` - `probe`, `sections`, `routes`, `stations`, `trace`, `switches`,
`machines`, and `cab swap` to exchange the two ends of a locomotive.

## Status

Beta. The automatic side has been proven on one railway, by one driver, in a yard with five turnouts.
Expect the plan to be right and the last hundred metres to be where the argument is - that is what the
run record is for. Bug reports and suggestions are welcome on the issue tracker; a run log attached to
a report is worth more than a description of what happened.

---

# 中文

一个面向 Create 的铁路设备模组，NeoForge 1.21.1，目前为测试版。

Create 给了你轨道、列车和车站，但没有给铁路本身的设备：司机真正拿来开车的台面、在停车标处把车
停住的制动、判定一列车该走哪股道的决策，以及执行这个决策的道岔机。这个模组做的是这些，而且建立
在 Create 自己的轨道图上，所以它认得的车站、信号机和分歧，就是你这条线路上已有的那些。

**车上。** 机车操纵台：三根手柄（牵引、换向、制动）、六个具名开关、钥匙开关与紧急按钮；开关由
名称和一对物品地址定义，可以传递任意频率。柴油动力机车操纵台多三枚柴油机按键（运行、怠速、
停车），同一地址三个强度——机械动力：柴油动力 的柴油机把红石信号反过来读。列车操纵台没有这三枚
键，给动力来自传动轴、电机或本模组并不指挥的来源的机车用。ATC 主机：立在操纵台旁，贴在轨道图上
做计划并替你开车；多股道的车站按股道逐行列出长度与是否需要折返，运行中也能换股道而不用停车。
列车齿轮箱：接在动力源与转向架之间，蓝色输入、黄色输出，带调速与由换向手柄控制的离合器。排烟：
蒸汽机车与柴油机的烟囱、散热风扇按柴油机的实际出力变化，而不是开或关。

**轨旁。** 缓行轨道（每根钢轨内一只液压减速顶）与可把减速顶装到已铺线路上的液压减速顶物品；
可控缓行轨道由红石启闭，临界速度可调。列车测速段报告通过列车速度，可作为无线红石信号重发；轨道
衡按转向架称重，读轴重、车辆重量与列车总重；轨道电路报告本区间是否占用；停车标是列车按其曲线
制动并停住的地点，也是一个车站可以挂在下面的名字。自动道岔机：右键道岔（或道岔上的钢轨）瞄准后
放置，它自己从轨道图上找到这副岔、驱动它，并报告钢轨实际在哪股道，而不是它被要求去哪股道。

**自动侧。** 区间与进路是隔开两列车的手段：线路在分歧与信号机处切成区间，一个区间同一时刻只租给
一列车；进路整条授予或整条拒绝，并预置其中的道岔。自动侧要三件事同时成立才放行——进路、道岔、
区间——被拒时说明缺的是哪一件，而不是笼统地说「被占用」。一次运行会自己记录：途经每副道岔时机器
被要求保持的股道、它报告的股道、计划在那里要的方向，以及每秒两次的采样列；列车偏离计划时，记录
会自己写到 `logs/create_railway_engineering/`，事后仍能看见出错前的那几秒。

**要求。** Minecraft 1.21.1、NeoForge 21.1+、Create 6.0.x（本模组继承 `create:track` 的方块与方块
实体，6.1 暂不支持）。可选：SimuRail 0.1.4+（物理侧，没有它设备照常放置与动画，只是没有东西可
制动、没有道岔可扳）、机械动力：柴油动力（柴油机三键）、Create: AFN 1.1.6+（两个频率槽的类型化
频道）、JEI（仅配方查询）。

**注意。** 仅标准轨距：缓行、测速、衡器、轨道电路与停车标都是自己的轨道材质，汽鸣铁道的窄轨、
宽轨与单轨线路上没有对应方块。汽鸣铁道的道岔是被驱动的：它的自动模式会跟着上一列车扳动尖轨，
有进路持有该分歧时这个再判定会被拒绝，以免道岔悄悄迎合已经走错的列车。什么都没有的分歧会报告
为「无人驱动的股道」，自动侧停车，而不是自己挑一条。

**状态。** 测试版：自动侧只在一台车、一个司机、五个道岔的场子里验过。计划通常是对的，争论集中在
最后一百米——运行记录就是为这个准备的。问题与建议请走 issue tracker，附一份运行日志比描述现象有用
得多。
