# Create: Railway Engineering

Create gives you the track, the trains and the stations. This adds the railway's equipment: a desk
a driver drives from, a unit that plans and drives for you, brakes that stop a train at the marker,
point machines that keep a turnout on the road a route asks for and report where the rails really
are, and carriage plates that identify every car. It works on Create's own track graph, so the
stations and junctions it uses are the ones your railway already has, and every block but the
carriage plate is crafted from Create's own parts.

**Minecraft 1.21.1 · NeoForge · Create 6.0.x · Beta**

## What you get

- **A desk that issues orders.** Three handles (power, reverser, brake), six named switches, a key
  switch and an emergency button. A switch is a name plus a pair of item addresses, so it can work
  anything that reads a frequency: a door, a lamp, another locomotive's horn. The **Diesel
  Locomotive Console** adds Create Diesel Generators' three engine keys - run, idle and stop,
  latched on one address (that engine reads redstone the other way round, so 15 shuts it down). The
  **Train Operating Console** is the same desk without them, for shaft, motor or other power. In
  automatic running the unit presses the diesel keys itself and leaves the engine idling when it
  hands the desk back.
- **A unit that drives.** The ATC Unit stands against the console, one per locomotive: name it,
  pick a destination from your station list, Plan, Drive. Its window shows a live map of the line,
  a searchable list of every named station (nearest first, with distance), and up to three ways to
  the chosen station with their lengths; ways are offered nearest first, turning the train round is
  the last resort and marked as such, and a station with several platform roads lists each road
  with its length and whether arriving means coming in from behind. A road or a way can be changed
  while running. The map draws the train's own road bright, the planned route, point machines in
  their lamp colours and block sections with their states. Cruise speed is set from the window
  (40-140 km/h), and while driving the unit keeps the consist's chunks loaded.
- **A consist, not a rake.** The train is resolved from the physical couplers: one lead locomotive
  drives, and the other locomotives are helpers that follow the lead's controls. The **Train**
  page in the window lists every car with its load, power and state - lead, in service, cut out or
  no drive. Uncouple cars at a stand, cut a locomotive's traction out or back in, isolate or
  restore its brake pipe, and take the lead from any unit's window. On a double-headed train both
  units work under the lead.
- **Two trains kept apart.** A section is held by one train at a time, a route is granted whole or
  refused whole with its turnouts preset, and the automatic side is released only when route,
  points and section agree. Clearance is measured from where the wheels physically project, so a
  train on the parallel track does not hold the one beside it.
- **Automatic Point Machines that tell the truth.** Place the box on a turnout and it binds to the
  nearest node with three or more roads, puts this mod's own points on the track graph (no separate
  switch block is needed; a Steam 'n' Rails switch on the same throat is driven as well), holds the
  road the route asks for and reports the road the rails are actually on - never the road it was
  asked for. The lamp is the indication a driver reads: dark when nothing is held, green when the
  points agree, red when they do not or the road was never laid out. While any wheel is on the
  points it refuses to throw and lights its fault lamp. Holding the machine draws every turnout
  within 24 blocks and the road asked for in blue; by hand, right-click walks released, normal,
  left reverse, right reverse, then roads 4, 5 and onwards.
- **Carriage plates.** A wall-mounted plate fixed to a car's own structure; it travels with the car
  through coupling, uncoupling and blueprinting. The save issues each car a unique serial (C000001
  upward, never reused), and several plates on one car share one identity, so they show the same
  serial, name and finish and renaming any one updates the rest. The face shows the serial by
  default; once a name is set, the name hides the serial. A name can be written in the settings
  window or with a named name tag (not consumed). The window also edits the finish with a live
  preview: lettering colour, size (50%-150%), bold, italic, enamel face colour and rim colour, from
  swatches or six-digit RGB hex. A car copied by a blueprint is issued a fresh serial for all its
  plates. Goggles read the serial, name and position, and the ATC consist list names unpowered
  trailers by their plate.
- **Exhaust and cooling follow the engine.** Smokestacks and the diesel radiator fan are driven in
  proportion to how hard the engine is working: a steam stack smokes only while the regulator is
  open, more with throttle, speed and a hard start; a diesel also shows a light haze and turns its
  fan while idling, while a stopped engine shows neither and the fan coasts for five seconds after
  shutdown. The desk drives the stacks and fans of the whole consist, including unstaffed cars. A
  stack with a redstone signal is left to its lever.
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
for the physical side (bogeys, couplings and switch positions the equipment acts on), Create Diesel
Generators for the engine keys, Create: AFN 1.1.6+ for typed channels, JEI for recipes.

## Known limitations

- **Standard gauge only** - the retarders, speedometer, scale, circuit and stop marker are their own
  track materials, so Steam 'n' Rails' narrow, wide and monorail lines have no equivalents.
- **A turnout on a planned route needs an Automatic Point Machine** - without one the route is
  refused as a turnout nobody drives. With a machine the turnout is held by this mod's own points; a
  Steam 'n' Rails switch on the same throat is driven too.
- **Carriage plates have no crafting recipe yet** - in this build they are found in the creative tab
  only.
- **Separation is this mod's own** - it reads Create's track graph, stations and junctions, but not
  Create's placeable signal states; block sections and routes are this mod's, shown in the ATC
  window.
- **Beta**: the automatic side has been proven on one railway, by one driver, in a yard with five
  turnouts.

## Feedback

Bug reports and suggestions on the issue tracker; a run log attached beats a description of what
happened.

---

# 中文

Create 给了你轨道、列车和车站，这里补上铁路自己的设备：司机开车用的台面、替你规划和驾驶的单元、
在停车标处停住列车的制动、把道岔保持在进路所要求股道并如实报告钢轨实际位置的道岔机，以及给每节
车厢标明身份的铭牌。它走 Create 自己的轨道图，认得的车站与分歧就是你线路上已有的那些；除车厢
铭牌外，方块都能用 Create 自己的零件合成。

**Minecraft 1.21.1 · NeoForge · Create 6.0.x · 测试版**

## 它能做什么

- **会下命令的台面。** 三根手柄（牵引、换向、制动）、六个具名开关、钥匙开关与紧急按钮。开关是
  一个名字加一对物品地址，凡读频率的东西都能驱动。**柴油动力机车操纵台**多三枚机械动力：柴油
  动力的柴油机按键——运转、怠速、停机，三档锁存在同一地址上（那台柴油机读红石是反的，信号 15
  即熄火）；**列车操纵台**是去掉这三枚的同一张台面，用于转轴、电机或其他动力。自动运行时，单元
  会自己按这三枚键，交回操纵台时让柴油机留在怠速。
- **替你开车的单元。** ATC 主机贴在操纵台一侧，一台车一个：起名、从车站列表选目的地、Plan、
  Drive。它的窗口给出线路实时图、可搜索的全部具名车站列表（按距列车由近到远，附距离），以及到所选
  车站的多达三条走法及其长度；走法由近到远给出，掉头是最后手段并有标记。多股道车站逐条列出股道的
  长度，以及到达时是否要从车尾那头进。运行中也可换股道或换走法。图上以高亮宽线画出列车所在股道，
  并画进路、按道岔机灯色着色的道岔机与带状态的分区。自动限速在窗口里设定（40–140 km/h）；自动
  运行期间，单元会为编组所在区块保活。
- **是一列车，不是一堆车。** 编组按物理车钩解算：一台本务机车牵引，其余机车是跟随本务操作的补
  机。窗口里的**列车**页列出每节车的载重、功率与状态（本务、运用、切除、无驱动）：停车时解钩、
  切除或恢复某台机车的牵引、隔离或恢复它的制动管，并可在任意一台的窗口里接管本务。双端列车上
  两端的单元都听本务指挥。
- **两列车隔开。** 一个区间同一时刻只归一列车，进路整条授予或整条拒绝并预置道岔，进路、道岔、
  区间三件同时成立才放行。间隔按车轮的物理投影量取，停在邻线的列车不会挡住旁边的车。
- **如实报告的道岔机。** 把箱体放在道岔处，它会绑定到八格内最近的三路及以上节点，在这模组自己的
  轨道图上布下道岔点（不需要另放转辙器；同一喉口上的汽鸣铁道道岔也会一并驱动），把道岔保持在进路
  要求的股道，并报告钢轨实际在哪股道——而不是它被要求去哪股道。灯是司机读的表计：无保持时暗，道
  岔与要求一致时绿，不一致或那条股道根本没铺出来时红。只要有车轮压在道岔上，它便拒绝扳动并亮故
  障灯。手持机器时画出二十四格内所有道岔，并以蓝色标出当前要求的股道；空手右键依次走过释放、定位、
  反位左、反位右，再到 4、5 号及之后的股道。
- **车厢铭牌。** 贴挂在车体结构上的壁挂铭牌，随车厢一起连挂、解编与蓝图复制。存档给每节车发一个
  唯一编号（C000001 起递增，永不重用）；同一节车的多块铭牌共享一份身份，编号、名称与外观完全一
  致，任意一块改名后其余随即同步。牌面默认显示编号；写入名称后由名称盖住编号。名称可在设置窗里
  输入，也可用已命名的命名牌直接写入（命名牌不消耗）。设置窗还能改牌面外观并实时预览：文字颜色、
  字号（50%–150%）、加粗、斜体、珐琅底色与边框颜色，颜色既可选预设色块也可填六位十六进制 RGB。
  被蓝图复制的车会为它的全部铭牌另领一个新编号。戴护目镜可读到编号、名称与坐标；ATC 编组列表会
  用铭牌名称显示没有操纵台的拖车。
- **排气与散热随发动机出力变化。** 烟囱与柴油机散热器风扇按发动机工作强度驱动：蒸汽烟囱只在调节
  阀打开时冒烟，牵引越大、速度越高、起车越猛烟越浓；柴油机在怠速时也会有一点薄烟并慢转风扇，停
  机后两者全无，风扇再惰转五秒。操纵台会驱动整列车（包括没有操纵台的车）上的烟囱与风扇。被红石
  信号接管的烟囱留给玩家的拉杆，不去争夺。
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

需要 NeoForge 21.1+ 与 Create 6.0.x，不支持 6.1。可选：SimuRail 0.1.4+（物理侧：设备作用其上的转
向架、车钩与道岔位置）、机械动力：柴油动力（三枚柴油机按键）、Create: AFN 1.1.6+（类型化频道）、
JEI（配方）。

## 已知限制

- **仅标准轨距**——缓行、测速、衡器、轨道电路与停车标是自己的轨道材质，汽鸣铁道的窄轨、宽轨与
  单轨线路没有对应方块。
- **计划进路上的道岔需要一台自动转辙机**——没有它，该道岔报告为「无人驱动的股道」，进路被拒。
  有转辙机时由本模组自己的道岔点保持；同一喉口上的汽鸣铁道道岔也会一并驱动。
- **车厢铭牌尚未有合成配方**——本版只能在创造模式物品栏里取得。
- **间隔与进路由本模组自己管理**——它读取 Create 的轨道图、车站与分歧，但不读取 Create 可放置
  信号机的灯态；分区与进路属于本模组，显示在 ATC 窗口里。
- **测试版**：自动侧只在一台车、一个司机、五个道岔的场子里验过。

## 反馈

问题与建议请走 issue tracker；附一份运行日志，比描述现象有用。
