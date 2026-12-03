package com.echorbit.railwayengineering.logic;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;

/**
 * 车重与转向架/轴载荷的计算。
 *
 * <p><b>数据来源（已对照 Sable 2.0.6 与 SimuRail 0.1.4 的字节码核对）</b>
 * <ul>
 *   <li>质量：{@code ServerSubLevel implements PhysicsPipelineBody}，
 *       {@code getMassTracker()} 返回 {@code MergedMassTracker}，
 *       其 {@code update()} 只把「本子世界自身 + 本子世界里的 KinematicContraption」相加，
 *       <b>不会并入相邻车厢</b>。所以一个子世界的质量就是「一节车厢的质量」。</li>
 *   <li>方块质量：{@code PhysicsBlockPropertyHelper.getMass} 读
 *       {@code PhysicsBlockPropertyTypes.MASS}（默认 1.0，非固体方块为 0）。
 *       单位是 Sable 的内部质量单位，本模组按 1 单位 ≈ 1 吨显示。</li>
 *   <li>重心：{@code MassTracker.build} 用子世界局部方块坐标累加，
 *       所以 {@code getCenterOfMass()} 是<b>子世界局部坐标</b>，必须经
 *       {@code logicalPose().transformPosition()} 转到世界再算纵向投影。</li>
 *   <li>转向架归属：物理转向架是子世界 {@code LevelPlot} 里的方块实体，
 *       一台转向架的自重是配置项 {@code bogeyPivotMass}（固定常量），
 *       <b>不能</b>当成它承担的载荷。</li>
 * </ul>
 *
 * <p><b>载荷分配</b>：车厢视为刚性梁，各转向架是等刚度竖向支点。
 * 支点位移只能取「平动 + 绕横轴转动」两种刚体模态，于是
 * <pre>
 *   w_i = k (δ + θ·s_i)         s_i = 支点相对重心的纵向坐标
 *   Σ w_i = W                   Σ w_i·s_i = 0（对重心取矩）
 * </pre>
 * 两架时这个解退化为杠杆法 {@code R1 = W·d2/L}，三架以上才需要解这个方程，
 * 也正是超静定问题的合理近似。出现负反力（重心落在支点之外）时把该支点剔除
 * 再解一次，最多迭代 n 次。
 */
public final class TrainLoad {
    /** Sable 质量单位 → 吨。1 单位 = 1 个方块的默认质量。 */
    public static final double UNITS_PER_TONNE = 1.0;

    /** 一台转向架的载荷。 */
    public record BogeyLoad(BlockEntity entity, SimuRailBridge.BogeyInfo info, double along, double load) {
    }

    /**
     * 一次计算的结果。
     *
     * @param carMass    本节车厢质量（质量单位）
     * @param carBogeys  本节车厢的转向架数
     * @param carAxles   本节车厢的轴数合计
     * @param fleetMass  全列质量（沿车钩连通的所有车厢）
     * @param fleetCars  全列车厢数
     * @param bogey      本设备最近经过的那台转向架（可为 null）
     * @param axleLoad   该转向架的单轴载荷（可为 NaN）
     */
    public record Report(double carMass, int carBogeys, int carAxles,
                         double fleetMass, int fleetCars,
                         BogeyLoad bogey, double axleLoad) {
        public static final Report EMPTY = new Report(Double.NaN, 0, 0, Double.NaN, 0, null, Double.NaN);

        public boolean known() {
            return !Double.isNaN(carMass) && carMass > 0;
        }
    }

    /** 同一 tick 内复用：场里几十台设备盯着同一列车时不会把开销乘上去。 */
    private static Level cachedLevel;
    private static long cachedTick = Long.MIN_VALUE;
    private static Map<UUID, Report> cached = Map.of();

    private TrainLoad() {
    }

    /**
     * 算一台转向架所在车厢与全列的载荷。
     *
     * @param ax,az 轨道走向（设备所在轨道的方向，用来把支点位置投影成纵向坐标）
     */
    public static Report of(Level level, BlockEntity bogey, double ax, double az) {
        if (level == null || bogey == null) {
            return Report.EMPTY;
        }
        UUID carId = null;
        for (SableBogeys.Bogey b : SableBogeys.all(level)) {
            if (b.entity() == bogey) {
                carId = b.subLevelId();
                break;
            }
        }
        if (carId == null) {
            return Report.EMPTY;
        }
        return ofCar(level, carId, bogey, ax, az);
    }

    /** 按车厢 id 计算；{@code focus} 是要单独列出的那台转向架，可为 null。 */
    public static Report ofCar(Level level, UUID carId, BlockEntity focus, double ax, double az) {
        Map<UUID, Report> all = snapshot(level);
        Report r = all.get(carId);
        if (r == null) {
            return Report.EMPTY;
        }
        if (focus == null) {
            return r;
        }
        // 逐个转向架的载荷只在需要时算一次（面板显示本架/本轴）
        List<SableBogeys.Bogey> bogeys = SableBogeys.inCar(level, carId);
        Object sub = bogeys.isEmpty() ? null : bogeys.get(0).subLevel();
        Vec3 com = SableBogeys.centerOfMassOf(sub);
        if (com == null) {
            return r;
        }
        double[] pos = new double[bogeys.size()];
        for (int i = 0; i < bogeys.size(); i++) {
            pos[i] = project(bogeys.get(i), com, ax, az);
        }
        double[] loads = distribute(pos, r.carMass());
        for (int i = 0; i < bogeys.size(); i++) {
            if (bogeys.get(i).entity() != focus) {
                continue;
            }
            SimuRailBridge.BogeyInfo info = SimuRailBridge.bogeyInfo(focus);
            int axles = Math.max(1, info.axles());
            return new Report(r.carMass(), r.carBogeys(), r.carAxles(),
                    r.fleetMass(), r.fleetCars(),
                    new BogeyLoad(focus, info, pos[i], loads[i]),
                    loads[i] / axles);
        }
        return r;
    }

    /** 该子世界每台转向架的载荷（面板要列全部时用）。 */
    public static List<BogeyLoad> bogeysOf(Level level, UUID carId, double ax, double az) {
        List<SableBogeys.Bogey> bogeys = SableBogeys.inCar(level, carId);
        if (bogeys.isEmpty()) {
            return List.of();
        }
        Vec3 com = SableBogeys.centerOfMassOf(bogeys.get(0).subLevel());
        double mass = SableBogeys.massOf(bogeys.get(0).subLevel());
        if (com == null || Double.isNaN(mass)) {
            return List.of();
        }
        double[] pos = new double[bogeys.size()];
        for (int i = 0; i < bogeys.size(); i++) {
            pos[i] = project(bogeys.get(i), com, ax, az);
        }
        double[] loads = distribute(pos, mass);
        List<BogeyLoad> out = new ArrayList<>(bogeys.size());
        for (int i = 0; i < bogeys.size(); i++) {
            out.add(new BogeyLoad(bogeys.get(i).entity(),
                    SimuRailBridge.bogeyInfo(bogeys.get(i).entity()), pos[i], loads[i]));
        }
        return out;
    }

    // ------------------------------------------------------------ 内部

    private static Map<UUID, Report> snapshot(Level level) {
        long now = level.getGameTime();
        if (level == cachedLevel && now == cachedTick) {
            return cached;
        }
        Map<UUID, Double> massByCar = new HashMap<>();
        Map<UUID, Integer> bogeysByCar = new HashMap<>();
        Map<UUID, Integer> axlesByCar = new HashMap<>();
        for (SableBogeys.Bogey b : SableBogeys.all(level)) {
            UUID id = b.subLevelId();
            if (id == null) {
                continue;
            }
            bogeysByCar.merge(id, 1, Integer::sum);
            SimuRailBridge.BogeyInfo info = SimuRailBridge.bogeyInfo(b.entity());
            axlesByCar.merge(id, Math.max(1, info.axles()), Integer::sum);
            if (!massByCar.containsKey(id)) {
                massByCar.put(id, SableBogeys.massOf(b.subLevel()));
            }
        }

        // 车钩连通分量：同一列车 = 一个连通块
        Map<UUID, Set<UUID>> links = SableBogeys.couplerLinks(level);
        Map<UUID, Report> out = new HashMap<>();
        Set<UUID> visited = new HashSet<>();
        for (UUID start : massByCar.keySet()) {
            if (!visited.add(start)) {
                continue;
            }
            List<UUID> block = new ArrayList<>();
            List<UUID> stack = new ArrayList<>();
            stack.add(start);
            while (!stack.isEmpty()) {
                UUID cur = stack.remove(stack.size() - 1);
                block.add(cur);
                for (UUID next : links.getOrDefault(cur, Set.of())) {
                    if (visited.add(next)) {
                        stack.add(next);
                    }
                }
            }
            double fleet = 0;
            for (UUID id : block) {
                double m = massByCar.getOrDefault(id, Double.NaN);
                if (!Double.isNaN(m)) {
                    fleet += m;
                }
            }
            for (UUID id : block) {
                double m = massByCar.getOrDefault(id, Double.NaN);
                if (!massByCar.containsKey(id)) {
                    continue; // 连通到没转向架的块，只为算总重
                }
                out.put(id, new Report(m,
                        bogeysByCar.getOrDefault(id, 0),
                        axlesByCar.getOrDefault(id, 0),
                        Double.isNaN(fleet) ? Double.NaN : fleet,
                        block.size(), null, Double.NaN));
            }
        }
        cachedLevel = level;
        cachedTick = now;
        cached = out;
        return out;
    }

    /** 转向架相对重心的纵向坐标（沿轨方向）。 */
    private static double project(SableBogeys.Bogey b, Vec3 com, double ax, double az) {
        double len = Math.hypot(ax, az);
        if (len < 1.0E-6) {
            return 0;
        }
        return ((b.x() - com.x) * ax + (b.z() - com.z) * az) / len;
    }

    /**
     * 等刚度支点分配。{@code pos} 是各支点相对重心的纵向坐标，和为 0 的矩条件自动成立。
     *
     * <p>负反力（重心在支点范围之外）说明该支点会被抬起，物理上不受压，
     * 剔除后重解——现实中三架车过变坡点就是这种情况。
     */
    public static double[] distribute(double[] pos, double total) {
        int n = pos.length;
        double[] w = new double[n];
        if (n == 0 || !(total > 0)) {
            return w;
        }
        boolean[] active = new boolean[n];
        java.util.Arrays.fill(active, true);
        int remaining = n;
        for (int iter = 0; iter <= n; iter++) {
            if (remaining <= 0) {
                return w;
            }
            double s0 = 0, s1 = 0, s2 = 0;
            for (int i = 0; i < n; i++) {
                if (active[i]) {
                    s0 += 1;
                    s1 += pos[i];
                    s2 += pos[i] * pos[i];
                }
            }
            double det = s0 * s2 - s1 * s1;
            double delta;
            double theta;
            if (Math.abs(det) < 1.0E-9) {
                // 所有支点重合（或只有一台），均分即可
                delta = total / s0;
                theta = 0;
            } else {
                delta = total * s2 / det;
                theta = -total * s1 / det;
            }
            double worst = 0;
            int worstIdx = -1;
            for (int i = 0; i < n; i++) {
                w[i] = active[i] ? delta + theta * pos[i] : 0;
                if (active[i] && w[i] < worst) {
                    worst = w[i];
                    worstIdx = i;
                }
            }
            if (worstIdx < 0) {
                return w;
            }
            active[worstIdx] = false;
            remaining--;
        }
        return w;
    }
}
