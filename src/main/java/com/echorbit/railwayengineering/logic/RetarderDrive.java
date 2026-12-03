package com.echorbit.railwayengineering.logic;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * 减速顶的驱动核心：扫描附近的物理转向架，按临界速度施加或撤销制动覆盖，并维护顶帽的压下计时。
 *
 * <p>地面减速顶与轨道减速顶共用这套判断，区别只在方块状态怎么呈现。两者各持一个实例，互不影响。
 *
 * <p>与 SimuRail 的接口有三条约束，细节见 {@link SimuRailBridge}：制动覆盖带时间戳、需逐刻刷新；
 * brake 与 strength 两级相乘；速度单位需要现场比对换算。
 */
public final class RetarderDrive {
    /** 临界速度档位，单位 格/刻。前三档覆盖常用调速区间，第四档取连挂作业的上限。 */
    public static final double[] POT_CRITICAL_STEPS = {0.05, 0.0555, 0.0625, 0.07};
    /** 默认档位下标。 */
    public static final int POT_DEFAULT_STEP = 2;

    /** 施加到车轮上的制动力级数。取值使单个车位的减速接近限速器而非制动器。 */
    public static final int STRENGTH = 5;
    /** 出力范围：沿轨偏移超过此值即不再制动。 */
    public static final double BRAKE_ZONE = 0.9;
    /** 顶帽压下的判定范围，比出力范围略宽，动画才不会在方块边界上闪。 */
    public static final double PRESS_ZONE = 1.0;
    /** 车轮离开后顶帽再保持压下的刻数。 */
    public static final int PRESS_HOLD = 5;
    /** 空场时的扫描间隔（刻）。一旦扫到车就改为逐刻扫描，否则制动覆盖会过期。 */
    public static final int IDLE_PERIOD = 4;

    /** 扫描范围：沿轨方向（格）。 */
    public static final int SCAN_ALONG = 1;
    /** 扫描范围：横向（格），略大于股道半宽，容许转向架轻微偏摆。 */
    public static final double SCAN_LATERAL = 1.3;
    /** 车轮仍在股道内的横向界限（格）。 */
    private static final double ON_TRACK_LATERAL = 1.5;
    /** 出力所要求的横向界限（格），比判定顶帽压下略严。 */
    private static final double BRAKE_LATERAL = 1.2;

    /** 一次 tick 的结果：是否正在制动、顶帽是否压下。 */
    public record State(boolean braking, boolean pressed) {
    }

    private final Set<BlockEntity> braking = new HashSet<>();
    private int criticalStep = POT_DEFAULT_STEP;
    private int pressTicks;
    private boolean warm;
    /** 最近从顶帽上方经过的转向架；面板据此显示车型与轴重。 */
    private BlockEntity lastBogey;

    /** SimuRail 速度单位换算系数：20 表示格/秒，1 表示格/刻。由 {@link #unitFactor} 现场比对确定。 */
    private static double factor = 20.0;
    private static boolean calibrated;

    /** 当前档位的临界速度（格/刻）。 */
    public double criticalSpeed() {
        return POT_CRITICAL_STEPS[criticalStep];
    }

    public int criticalStep() {
        return criticalStep;
    }

    public void setCriticalStep(int step) {
        criticalStep = step >= 0 && step < POT_CRITICAL_STEPS.length ? step : POT_DEFAULT_STEP;
    }

    /** 右键切档，返回新档位的临界速度（格/刻）。 */
    public double cycleCritical() {
        criticalStep = (criticalStep + 1) % POT_CRITICAL_STEPS.length;
        return criticalSpeed();
    }

    public int pressTicks() {
        return pressTicks;
    }

    /** 最近从顶帽上方经过的转向架，没有车经过时为 null。 */
    public BlockEntity lastBogey() {
        if (lastBogey != null && lastBogey.isRemoved()) {
            lastBogey = null;
        }
        return lastBogey;
    }

    public void setPressTicks(int ticks) {
        pressTicks = Math.max(0, ticks);
    }

    /**
     * 跑一 tick。
     *
     * @param pos  设备位置，用作扫描中心与制动覆盖的控制器坐标
     * @param axis 轨道走向（单轴）
     */
    public State tick(Level level, BlockPos pos, Direction axis) {
        return tick(level, pos, axis.getStepX(), axis.getStepZ());
    }

    /**
     * 跑一 tick，轨道走向用向量表示（平地 45° 斜线用得了）。
     *
     * @param ax,az 沿轨方向的向量分量，不要求归一化（扫描器会自己归一化）
     */
    public State tick(Level level, BlockPos pos, double ax, double az) {
        if (level.isClientSide) {
            return new State(false, pressTicks > 0);
        }
        if (!warm && level.getGameTime() % IDLE_PERIOD != 0L) {
            return new State(false, pressTicks > 0);
        }

        List<YardScanner.Contact> contacts = YardScanner.contacts(level, pos, ax, az, SCAN_ALONG, SCAN_LATERAL);
        double critical = criticalSpeed();

        boolean wheelOn = false;
        Set<BlockEntity> current = new HashSet<>();
        for (YardScanner.Contact c : contacts) {
            if (Math.abs(c.along()) <= PRESS_ZONE && c.lateral() <= ON_TRACK_LATERAL) {
                wheelOn = true;
                // 记下"刚过去的那台转向架"，护目镜面板才能报车型与轴重
                lastBogey = c.entity();
            }
            // 只有车轮确实位于顶帽上方才出力：顶的行程很短，车一过即松开。
            // 若整段接近区都刹车，减速会变成一路拖拽，失去限速器的特性。
            if (Math.abs(c.along()) > BRAKE_ZONE || c.lateral() > BRAKE_LATERAL) {
                continue;
            }
            if (speedOf(level, c) <= critical) {
                continue;
            }
            SimuRailBridge.brake(c.entity(), pos, STRENGTH);
            current.add(c.entity());
        }
        warm = !contacts.isEmpty();

        // 车走了、或慢到临界速度以下，都要撤掉覆盖，否则会在 SimuRail 里留下幽灵制动
        braking.removeIf(entity -> {
            if (current.contains(entity)) {
                return false;
            }
            SimuRailBridge.release(entity, pos);
            return true;
        });
        braking.addAll(current);

        if (wheelOn) {
            pressTicks = PRESS_HOLD;
        } else if (pressTicks > 0) {
            pressTicks--;
        }
        return new State(!current.isEmpty(), pressTicks > 0);
    }

    /** 优先用 SimuRail 自己算的线速度；读不到才退回世界坐标采样估计。 */
    public static double speedOf(Level level, YardScanner.Contact c) {
        double raw = SimuRailBridge.speedRaw(c.entity());
        if (Double.isNaN(raw)) {
            return YardScanner.speed(level, c);
        }
        return raw / unitFactor(raw, YardScanner.speed(level, c));
    }

    /**
     * SimuRail 的 {@code getMovementSpeed()} 究竟是「格/秒」还是「格/刻」，只能靠现场比对确定：
     * 世界坐标采样得到的速度一定是格/刻。
     *
     * <p>两者比一次，比值接近 20 就按格/秒解释，接近 1 就按格/刻解释。这样即使某个版本改了
     * 物理步长，减速顶也不会突然变成「永不刹车」或「见车就刹死」。静止的车不参与比对。
     */
    private static double unitFactor(double raw, double sample) {
        if (sample > 0.02 && raw > 0.02) {
            double ratio = raw / sample;
            if (ratio > 4.0) {
                factor = 20.0;
                calibrated = true;
            } else if (ratio < 0.25) {
                factor = 1.0;
                calibrated = true;
            }
        }
        return factor;
    }

    /** 当前采用的换算系数，只给 probe 看。 */
    public static double factor() {
        return factor;
    }

    public static boolean calibrated() {
        return calibrated;
    }

    /** 格/刻 → 公里/小时（速度尺度 1 格 = 1 m），仅用于提示与诊断文本。 */
    public static double blocksPerTickToKmh(double bpt) {
        return bpt * 20.0 * 3.6;
    }

    /** 方块被拆掉或替换时松掉所有覆盖。 */
    public void releaseAll(BlockPos controller) {
        for (BlockEntity entity : braking) {
            SimuRailBridge.release(entity, controller);
        }
        braking.clear();
    }
}
