package com.echorbit.railwayengineering.logic;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * 车辆检测：找出减速顶附近的车，并给出沿轨/横向偏移与速度。
 *
 * <p><b>转向架在哪：</b>SimuRail 的物理转向架是 Sable 子世界（sub-level）里的方块，
 * 方块坐标存在独立的 {@code LevelPlot} 里，不在玩家看到的格子上。所以只看
 * {@code level.getBlockEntity(附近几格)} 会永远扫到 0 辆车——这正是"减速顶看着在动、
 * 实际不减速、顶帽也不压下去"的真实原因。子世界里的转向架由 {@link SableBogeys}
 * 按 {@code pivotPose} 换算成世界坐标后并进来。
 *
 * <p><b>速度：</b>优先用 SimuRail 的 {@code getMovementSpeed()}（格/秒 → 格/刻），
 * 读不到才退回本类的采样估计。采样估计现在用世界坐标（含小数），不再用整格方块位置，
 * 5 km/h 的车也能在两三刻内测出来，而不是要等它走完一整格。
 */
public final class YardScanner {
    /**
     * 一次检测到的车组。
     *
     * @param pos     方块实体所在位置（子世界里的转向架是其 plot 坐标，仅用于排查）
     * @param entity  转向架方块实体
     * @param along   沿轨道方向的偏移（格，正 = 车在设备前方）
     * @param lateral 横向偏移（格，绝对值）
     * @param wx/wy/wz 世界坐标（含小数）
     */
    public record Contact(BlockPos pos, BlockEntity entity, double along, double lateral,
                          double wx, double wy, double wz) {
        public double distSqrTo(double px, double py, double pz) {
            double dx = wx - px, dy = wy - py, dz = wz - pz;
            return dx * dx + dy * dy + dz * dz;
        }
    }

    /** 采样窗口：3 秒。 */
    private static final int HORIZON = 60;
    /** 至少跨 6 刻才认为"车在动"。 */
    private static final int MIN_SPAN = 6;
    /** 位置不再变化后速度保持 1 秒。 */
    private static final int HOLD = 20;
    /** 保持期之后再花 2 秒线性衰减到 0。 */
    private static final int DECAY = 40;
    /** 上限 2 格/刻 ≈ 144 km/h。 */
    private static final double MAX_SPEED = 2.0;
    /** 指数平滑系数。 */
    private static final double ALPHA = 0.35;

    private static final Map<BlockEntity, Tracker> TRACKERS = new WeakHashMap<>();

    private YardScanner() {
    }

    /** 每个转向架一份采样历史。 */
    private static final class Tracker {
        private final ArrayDeque<double[]> samples = new ArrayDeque<>();   // {tick, x, y, z}
        private double smoothed;
        private long speedTick;
    }

    public static boolean isBogey(BlockEntity be) {
        return be.getClass().getName().endsWith("PhysicsBogeyBlockEntity");
    }

    /**
     * 找设备附近的转向架。
     *
     * @param axis       轨道走向（单轴）
     * @param radius     水平半径（格）
     * @param lateralTol 横向容差，超过视为不在本股道
     */
    public static List<Contact> contacts(Level level, BlockPos center, Direction axis, int radius, double lateralTol) {
        return contacts(level, center, axis.getStepX(), axis.getStepZ(), radius, lateralTol);
    }

    /**
     * 找设备附近的转向架，轨道走向用向量表示。
     *
     * <p>之所以不用 {@link Direction}：平地 45° 斜线（PD / ND）的走向是
     * (±1, 0, ±1)，任何枚举都表达不了。这里对传入向量做归一化，
     * 于是 (1,1) 也得到真实的格数，不会把 along / lateral 放大 √2 倍。
     */
    public static List<Contact> contacts(Level level, BlockPos center, double ax, double az,
                                         int radius, double lateralTol) {
        double len = Math.hypot(ax, az);
        if (len < 1.0E-6) {
            ax = 0;
            az = 1;
            len = 1;
        }
        ax /= len;
        az /= len;

        List<Contact> found = new ArrayList<>();
        Set<BlockEntity> seen = new HashSet<>();
        double cx = center.getX() + 0.5;
        double cy = center.getY() + 0.5;
        double cz = center.getZ() + 0.5;

        // 1) 主世界方块位置：没有走子世界的转向架（或别的模组的物理车）走这条
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                for (int dy = -1; dy <= 2; dy++) {
                    BlockPos p = center.offset(dx, dy, dz);
                    BlockEntity be = level.getBlockEntity(p);
                    if (be == null || !isBogey(be) || !seen.add(be)) {
                        continue;
                    }
                    add(found, p, be, p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5,
                            cx, cy, cz, ax, az, lateralTol, radius);
                }
            }
        }

        // 2) Sable 子世界：物理转向架真正待的地方
        for (SableBogeys.Bogey b : SableBogeys.all(level)) {
            if (!seen.add(b.entity())) {
                continue;
            }
            add(found, b.localPos(), b.entity(), b.x(), b.y(), b.z(),
                    cx, cy, cz, ax, az, lateralTol, radius);
        }
        return found;
    }

    private static void add(List<Contact> found, BlockPos localPos, BlockEntity be,
                            double wx, double wy, double wz,
                            double cx, double cy, double cz,
                            double ax, double az, double lateralTol, int radius) {
        if (Math.abs(wy - cy) > 2.5) {
            return;
        }
        double dx = wx - cx;
        double dz = wz - cz;
        double along = dx * ax + dz * az;
        double lateral = Math.abs(dx * az - dz * ax);
        // 沿轨方向放宽到 radius + 1.5（车身长度方向会有小数），横向严格按股道判
        if (Math.abs(along) > radius + 1.5 || lateral > lateralTol) {
            return;
        }
        found.add(new Contact(localPos, be, along, lateral, wx, wy, wz));
    }

    /**
     * 估算速度，单位：格/刻（1 格/刻 = 20 m/s ≈ 72 km/h）。
     * 用的是世界坐标，精度不再受整格量化限制。
     */
    public static double speed(Level level, Contact c) {
        long now = level.getGameTime();
        Tracker t = TRACKERS.computeIfAbsent(c.entity(), k -> new Tracker());

        double[] last = t.samples.peekLast();
        if (last == null || last[0] != now
                || Math.abs(last[1] - c.wx()) > 1.0E-4
                || Math.abs(last[2] - c.wy()) > 1.0E-4
                || Math.abs(last[3] - c.wz()) > 1.0E-4) {
            t.samples.addLast(new double[]{now, c.wx(), c.wy(), c.wz()});
        }
        while (!t.samples.isEmpty() && now - (long) t.samples.peekFirst()[0] > HORIZON) {
            t.samples.removeFirst();
        }

        double measured = measure(t, now);
        if (measured > 0) {
            t.smoothed = t.smoothed <= 0 ? measured : t.smoothed + ALPHA * (measured - t.smoothed);
            t.speedTick = now;
            return t.smoothed;
        }
        if (t.smoothed <= 0) {
            return 0;
        }
        long since = now - t.speedTick;
        if (since <= HOLD) {
            return t.smoothed;
        }
        double k = 1.0 - (double) (since - HOLD) / DECAY;
        return k <= 0 ? 0 : t.smoothed * k;
    }

    /** 旧的按方块位置估速，保留给没有世界坐标的调用方。 */
    public static double speed(Level level, BlockEntity be, BlockPos pos) {
        return speed(level, new Contact(pos, be, 0, 0,
                pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5));
    }

    /** 窗口内最老采样到最新采样的平均速度。 */
    private static double measure(Tracker t, long now) {
        double[] newest = t.samples.peekLast();
        if (newest == null) {
            return 0;
        }
        double[] oldest = null;
        for (double[] s : t.samples) {
            if (now - (long) s[0] >= MIN_SPAN) {
                oldest = s;
                break;
            }
        }
        if (oldest == null) {
            return 0;
        }
        double dt = newest[0] - oldest[0];
        if (dt <= 0) {
            return 0;
        }
        double dx = newest[1] - oldest[1];
        double dy = newest[2] - oldest[2];
        double dz = newest[3] - oldest[3];
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist <= 0) {
            return 0;
        }
        return Math.min(MAX_SPEED, dist / dt);
    }

    /** 清掉已经不在扫描范围的转向架。 */
    public static void forget(BlockEntity be) {
        TRACKERS.remove(be);
    }
}
