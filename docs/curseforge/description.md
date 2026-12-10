# Create: Railway Engineering

Create gives you the track, the trains and the stations. This adds the railway's equipment: a desk a
driver drives from, a unit that plans and drives for you, brakes that stop a train at the marker, and
point machines that throw a turnout and report which road the rails are on. It works on Create's own
track graph, so the stations, signals and junctions it uses are the ones your railway already has, and
every block is crafted from Create's own parts.

**Minecraft 1.21.1 · NeoForge · Create 6.0.x · Beta**

## What you get

- **A desk that issues orders.** Three handles (power, reverser, brake), six named switches, a key
  switch and an emergency button. A switch is a name plus a pair of item addresses, so it can work
  anything that reads a frequency: a door, a lamp, another locomotive's horn. The Diesel Locomotive
  Console adds Create Diesel Generators' three engine keys; the Train Operating Console is the same
  desk without them.
- **A unit that drives.** The ATC Unit stands against the console, one per locomotive: name it, pick a
  destination from your station list, Plan, Drive. Ways there are offered nearest first, turning the
  train round is the last resort, and a multi-road station lists each road with its length and whether
  arriving means coming in from behind. A road can be swapped mid-run.
- **Two trains kept apart.** A section is held by one train at a time, a route is granted whole or
  refused whole with its turnouts preset, and the automatic side is released only when route, points
  and section agree.
- **Automatic Point Machines that tell the truth.** Aim at a switch, place the box, and it finds its
  turnout, throws it, and reports the road the rails are actually on - never the road it was asked for.
- **A record you can read afterwards.** Every run writes to `logs/create_railway_engineering/`: the
  plan, a sample twice a second, a line at every switch - and a train that leaves its plan writes the
  file out itself.

## Starting a locomotive

1. **Train Gearbox** - yellow face to a bogey, blue face to the power source.
2. **Console** - the diesel console for a Create Diesel Generators engine, otherwise the Train
   Operating Console; it stands against the gearbox.
3. **ATC Unit** - against the console, one per locomotive.

## Trackside

**Stop Marker** brakes a train on its curve and holds it, on straight track · **Train Speedometer**
reports current, peak and last-passage speed as a wireless signal · **Track Scale** weighs by bogie:
axle load, vehicle and train mass · **Track Circuit** reports section occupancy · **Retarder Train
Track**, **Hydraulic Retarder** and **Controlled Retarder Track** slow a train without the driver.

## Requirements

NeoForge 21.1+ and Create 6.0.x are required; Create 6.1 is not supported. Optional: SimuRail 0.1.4+
for the physical side (something to brake, switches to throw), Create Diesel Generators for the engine
keys, Create: AFN 1.1.6+ for typed channels, JEI for recipes.

## Known limitations

- **Standard gauge only** - the retarders, speedometer, scale, circuit and stop marker are their own
  track materials, so Steam 'n' Rails' narrow, wide and monorail lines have no equivalents.
- **A turnout needs something that throws it**: SimuRail's switch or a Steam 'n' Rails switch, which
  this mod drives as well. With neither, the junction is reported as a road nobody drives and the
  automatic side stops instead of guessing.
- **Beta**: the automatic side has been proven on one railway, by one driver, in a yard with five
  turnouts.

## Feedback

Bug reports and suggestions on the issue tracker; a run log attached beats a description of what
happened.

---

# 中文

Create 给了你轨道、列车和车站，这里补上铁路自己的设备：司机开车用的台面、替你规划和驾驶的单元、
在停车标处停住列车的制动、以及扳动道岔并报告钢轨实际在哪股道的道岔机。它走 Create 自己的轨道图，
认得的车站、信号机与分歧就是你线路上已有的那些，方块都能用 Create 自己的零件合成。

**Minecraft 1.21.1 · NeoForge · Create 6.0.x · 测试版**

## 它能做什么

- **会下命令的台面。** 三根手柄（牵引、换向、制动）、六个具名开关、钥匙开关与紧急按钮。开关是
  一个名字加一对物品地址，凡读频率的东西都能驱动。柴油动力机车操纵台多三枚柴油机按键；列车操纵台
  是去掉这三枚的同一张台面。
- **替你开车的单元。** ATC 主机贴在操纵台一侧，一台车一个：起名、选车站、Plan、Drive。走法由近
  到远给出，掉头是最后手段；多股道车站按股道列出长度与是否要从车尾那头进，运行中也能换股道。
- **两列车隔开。** 一个区间同一时刻只归一列车，进路整条授予或整条拒绝并预置道岔，进路、道岔、
  区间三件同时成立才放行。
- **如实报告的道岔机。** 拿道岔机右键道岔再放置，它自己找到这副岔、扳动它，报告钢轨实际在哪股道，
  而不是它被要求去哪股道。
- **事后能读的运行记录。** 每次运行写进 `logs/create_railway_engineering/`：计划、每秒两次采样、
  经过每副道岔一行；偏离计划时记录自己落盘。

## 让一台机车动起来

1. **列车齿轮箱**——黄面接转向架，蓝面接动力源。
2. **操纵台**——柴油机用柴油动力机车操纵台，其余用列车操纵台；贴在齿轮箱上立着。
3. **ATC 主机**——贴在操纵台一侧，一台车一个。

## 轨旁

**停车标**按曲线制动并保持，只对直线有效 · **列车测速段**把当前、峰值与上次通过速度作成无线信号 ·
**轨道衡**按转向架称轴重与车辆、列车重量 · **轨道电路**报告区间占用 · **缓行轨道**、
**液压减速顶**、**可控缓行轨道**不靠司机减速。

## 要求

需要 NeoForge 21.1+ 与 Create 6.0.x，不支持 6.1。可选：SimuRail 0.1.4+（物理侧：有东西可制动、
有道岔可扳）、机械动力：柴油动力（三枚柴油机按键）、Create: AFN 1.1.6+（类型化频道）、JEI（配方）。

## 已知限制

- **仅标准轨距**——缓行、测速、衡器、轨道电路与停车标是自己的轨道材质，汽鸣铁道的窄轨、宽轨与
  单轨线路没有对应方块。
- **道岔得有东西能扳它**：SimuRail 的道岔，或汽鸣铁道的道岔（本模组同样驱动）。两样都没有时，
  该分歧报告为「无人驱动的股道」，自动侧停车，不自己挑。
- **测试版**：自动侧只在一台车、一个司机、五个道岔的场子里验过。

## 反馈

问题与建议请走 issue tracker；附一份运行日志，比描述现象有用。
