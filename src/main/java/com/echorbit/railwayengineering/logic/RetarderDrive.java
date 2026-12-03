package com.echorbit.railwayengineering.logic;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * 减速顶的驱动核心：扫描物理转向架、按临界速度施加/撤销制动覆盖、维护顶帽压下计时。
 *
 * <p>地面减速顶（{@code RetarderPotBlockEntity}）与轨道减速顶
 * （{@code RetarderTrackBlockEntity}）共用这套判断，区别只在方块状态怎么画。
 * 两边各持一个实例，状态互不影响。
 *
 * <p>三条硬约束（都来自 SimuRail 0.1.4 的源码，改之前先看 {@link SimuRailBridge}）：
 * 覆盖每 2 tick 过期、brake 与 strength 两级相乘、速度单位是格/秒。
 */
public final class RetarderDrive {
    /** 空场时每 4 tick 扫一次就够；有车时每 tick 扫，才能续上制动覆盖。 */
    public static final int IDLE_PERIOD = 4;
    /**
     * 顶力折合到 SimuRail 的制动级数。
     *
     * <p>参考《中国铁路减速顶与调速技术》里 TDJ-302 的实测参数：
     * 单台顶制动功 932 J、最大工作行程 92 mm → 顶力 ≈ 932 / 0.092 ≈ 10 kN；
     * 一格轨道两根钢轨各一台，合计约 20 kN；按 40 t 车折算减速度 ≈ 0.5 m/s²，
     * 也就是干轨极限（μg ≈ 2.45 m/s²）的两成左右。
     *
     * <p>SimuRail 的 brake 覆盖是平方的关系（{@code (级/15)²}），所以
     * 5 级 → (5/15)² ≈ 11% 极限制动力 ≈ 0.27 m/s²，一列 40 t 车约合 11 kN，
     * 正好是一台顶的量级。之前取 12 级是 64% 极限制动力，像钳夹式减速器一把抱住，
     * 车会被顶得一跳一跳——那不是减速顶该有的手感。
     *
     * <p>真实减速顶本来就是"限速器"：超过临界速度才出力，把车压回临界速度就撒手。
     * 所以要看出明显减速，靠的是一段线路铺上一串（顶群），而不是单格一把刹死。
     */
    public static final int STRENGTH = 5;
    /** 车轮压在顶上的范围（沿轨，格）。超出这个范围就不再出力。 */
    public static final double BRAKE_ZONE = 0.9;
    /** 顶帽维持压下的范围，比出力范围略宽，动画才不会一跳一跳。 */
    public static final double PRESS_ZONE = 1.0;
    /** 车轮离开后顶帽还压着几刻：转向架按格跳，不留缓冲会闪。 */
    public static final int PRESS_HOLD = 5;

    private final Set<BlockEntity> braking = new HashSet<>();
    private int criticalStep = YardSpec.POT_DEFAULT_STEP;
    private int pressTicks;
    private boolean warm;
    /** SimuRail 速度单位换算系数：20 = 格/秒，1 = 格/刻。由 {@link #unitFactor} 现场标定。 */
    private static double factor = 20.0;
    private static boolean calibrated;

    public double criticalSpeed() {
        return YardSpec.POT_CRITICAL_STEPS[criticalStep];
    }

    public int criticalStep() {
        return criticalStep;
    }

    public void setCriticalStep(int step) {
        criticalStep = step >= 0 && step < YardSpec.POT_CRITICAL_STEPS.length
                ? step : YardSpec.POT_DEFAULT_STEP;
    }

    /** 右键切档，返回新档位的临界速度（格/刻）。 */
    public double cycleCritical() {
        criticalStep = (criticalStep + 1) % YardSpec.POT_CRITICAL_STEPS.length;
        return criticalSpeed();
    }

    public int pressTicks() {
        return pressTicks;
    }

    public void setPressTicks(int ticks) {
        pressTicks = Math.max(0, ticks);
    }

    /**
     * 跑一 tick。
     *
     * @param pos  设备位置，用作扫描中心与制动覆盖的控制器坐标
     * @param axis 轨道走向
     * @return true 表示此刻顶帽应处于压下状态
     */
    public boolean tick(Level level, BlockPos pos, Direction axis) {
        if (level.isClientSide) {
            return pressTicks > 0;
        }
        long now = level.getGameTime();
        if (!warm && now % IDLE_PERIOD != 0L) {
            return pressTicks > 0;
        }

        List<YardScanner.Contact> contacts = YardScanner.contacts(level, pos, axis, 1, 1.3);
        double critical = criticalSpeed();

        boolean wheelOn = false;
        Set<BlockEntity> current = new HashSet<>();
        for (YardScanner.Contact c : contacts) {
            // 车轮就在顶正上方（本格、横向不出股道）→ 顶帽被压下去
            if (Math.abs(c.along()) <= PRESS_ZONE && c.lateral() <= 1.5) {
                wheelOn = true;
            }
            // 只有车轮真的压在顶上才出力：真实顶的行程只有 92 mm，
            // 车一过就松开；按"整段接近区都刹车"会让减速变成一路拖拽。
            if (Math.abs(c.along()) > BRAKE_ZONE || c.lateral() > 1.2) {
                continue;
            }
            double v = speedOf(level, c);
            if (v <= critical) {
                continue;
            }
            SimuRailBridge.brake(c.entity(), pos, STRENGTH);
            current.add(c.entity());
        }
        warm = !contacts.isEmpty();

        // 车走了、或慢到临界速度以下，都要把覆盖撤掉，否则会在 SimuRail 里留幽灵制动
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
        return pressTicks > 0;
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
     * SimuRail 的 {@code getMovementSpeed()} 到底是「格/秒」还是「格/刻」，
     * 只能靠现场对比确定：世界坐标采样出来的速度一定是格/刻。
     *
     * <p>所以拿两者比一次，比值接近 20 就按格/秒解释（除以 20），接近 1 就按格/刻解释。
     * 这样即使某个版本改了物理步长，减速顶也不会突然变成「永远不刹车」或「见车就刹死」。
     * 只在两边都明显大于 0 时才校准，静止的车不参与。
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

    /** 方块被拆/换掉时松掉所有覆盖。 */
    public void releaseAll(net.minecraft.core.BlockPos controller) {
        for (BlockEntity entity : braking) {
            SimuRailBridge.release(entity, controller);
        }
        braking.clear();
    }
}
