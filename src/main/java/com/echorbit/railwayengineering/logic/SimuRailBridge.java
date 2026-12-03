package com.echorbit.railwayengineering.logic;

import java.lang.reflect.Method;
import net.neoforged.fml.ModList;

/**
 * 铁道模拟（SimuRail）桥。用反射调用，保证没装该模组时整个模组照常加载、方块照常显示。
 *
 * <p>用到的几个方法都在 {@code PhysicsBogeyBlockEntity} 上，语义是"远端控制器覆盖"：
 * 这正是 SimuRail 远端手持控制器使用的通道，最终走它的正常制动力结算，
 * 不会绕过轮轨摩擦模型。
 *
 * <p>三条从 0.1.4 源码里核实过的硬约束（以前不知道，白调了一版）：
 * <ul>
 *   <li>覆盖值带时间戳，{@code now - 时间戳 > 2} 就被丢掉——**必须每 tick 刷新**，
 *       隔 2 tick 刷一次的写法正好卡在边界上。</li>
 *   <li>brake 覆盖是 {@code (值/15)²}，strength 覆盖是 {@code 值/15}，两者在
 *       {@code getBrakeStrength() * getStressMultiplier()} 里相乘——同时设同一个值等于三次方，
 *       设 3 级只剩 0.8%，跟没刹车一样。所以 strength 一律给 15（满倍率），只调 brake。</li>
 *   <li>{@code getMovementSpeed()} 直接给真实线速度（格/刻），不用再靠格子位移估。</li>
 * </ul>
 */
public final class SimuRailBridge {
    private static final String BOGEY_CLASS =
            "com.crystaelix.simurail.content.bogey.PhysicsBogeyBlockEntity";
    private static final String SWITCH_BE_CLASS =
            "com.crystaelix.simurail.content.track_switch.TrackSwitchBlockEntity";
    private static final String SWITCH_STATE_CLASS =
            "com.crystaelix.simurail.content.track_switch.TrackSwitchState";

    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    private static boolean resolved;
    private static Method setBrake;
    private static Method setStrength;
    private static Method removeController;
    private static Method movementSpeed;
    /** 反射失败的原因。早先这里把异常吞掉，减速顶不减速时无从查起。 */
    private static String lastError = "";
    private static String lastCallError = "";

    private static boolean switchResolved;
    private static Class<?> switchStateClass;
    private static Method readSwitch;
    private static Method writeSwitch;
    private static Method hasLeftExit;
    private static Method hasRightExit;

    private SimuRailBridge() {
    }

    public static boolean present() {
        return ModList.get().isLoaded("simurail");
    }

    private static synchronized void resolve() {
        if (resolved) {
            return;
        }
        resolved = true;
        if (!present()) {
            return;
        }
        try {
            Class<?> c = Class.forName(BOGEY_CLASS);
            setBrake = c.getMethod("setRemoteBrakeOverride", net.minecraft.core.BlockPos.class, int.class);
            setStrength = c.getMethod("setRemoteStrengthOverride", net.minecraft.core.BlockPos.class, int.class);
            removeController = c.getMethod("removeRemoteController", net.minecraft.core.BlockPos.class);
            movementSpeed = c.getMethod("getMovementSpeed");
            lastError = "";
            LOGGER.info("[create_railway_engineering] 已接上 SimuRail 制动覆盖：{}", BOGEY_CLASS);
        } catch (Throwable t) {
            setBrake = null;
            setStrength = null;
            removeController = null;
            movementSpeed = null;
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
            LOGGER.warn("[create_railway_engineering] 找不到 SimuRail 的制动覆盖方法，减速器/减速顶只会转状态、不会真的减速：{}",
                    lastError);
        }
    }

    /** 给玩家看的接入状态。{@code /create_railway_engineering pot probe} 会把它打出来。 */
    public static String status() {
        resolve();
        if (!present()) {
            return "SimuRail 未安装（only decorative）";
        }
        if (setBrake == null) {
            return "SimuRail 在，但制动方法没接上 —— " + lastError;
        }
        if (!lastCallError.isEmpty()) {
            return "制动方法接上了，但调用报错 —— " + lastCallError;
        }
        return "制动覆盖可用";
    }

    /** 反射是否真正接通（false 时所有 brake 调用都是空操作）。 */
    public static boolean brakeReady() {
        resolve();
        return setBrake != null;
    }

    /**
     * 施加 1~15 的制动力覆盖。strength 归一化后会被 SimuRail 平方，所以这里的 3 级只有 4%。
     * strength 覆盖固定给 15（满倍率），否则两级相乘会变成三次方，低档位等于没刹车。
     */
    public static void brake(Object bogeyEntity, net.minecraft.core.BlockPos controller, int strength) {
        resolve();
        if (setBrake == null || bogeyEntity == null) {
            return;
        }
        int value = Math.max(1, Math.min(15, strength));
        try {
            setBrake.invoke(bogeyEntity, controller, value);
            if (setStrength != null) {
                setStrength.invoke(bogeyEntity, controller, 15);
            }
            lastCallError = "";
        } catch (Throwable t) {
            // 模组版本变动时降级成"只显示不制动"，但把原因留下来给 probe 看
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    /**
     * 转向架的真实线速度，单位 格/刻（已从 Sable 的 格/秒 换算）；读不到返回 {@link Double#NaN}。
     *
     * <p>注意单位：Sable 的物理管线按秒积分（SimuRail 配置里 {@code trackCheckTime} 默认 0.1、
     * 单位是秒，{@code timeStep} 直接按秒递减），所以 {@code getMovementSpeed()} 给的是格/秒。
     * 本模组内部一律用格/刻，这里必须除以 20——差这一下，门限会差 20 倍，
     * 结果就是"任何车一上路就被顶死"。
     */
    public static double speedBpt(Object bogeyEntity) {
        double raw = speedRaw(bogeyEntity);
        return Double.isNaN(raw) ? raw : raw / 20.0;
    }

    /**
     * {@code getMovementSpeed()} 的原始值，<b>不做单位换算</b>。
     *
     * <p>留这个入口是因为"格/秒还是格/刻"不能想当然：换错了要么永远不到临界速度
     * （差 20 倍 → 完全不刹车），要么见车就顶死。{@link RetarderDrive} 拿它和
     * 世界坐标采样对比，现场标定系数。
     */
    public static double speedRaw(Object bogeyEntity) {
        resolve();
        if (movementSpeed == null || bogeyEntity == null) {
            return Double.NaN;
        }
        try {
            Object v = movementSpeed.invoke(bogeyEntity);
            return v instanceof Number n ? Math.abs(n.doubleValue()) : Double.NaN;
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return Double.NaN;
        }
    }

    public static void release(Object bogeyEntity, net.minecraft.core.BlockPos controller) {
        resolve();
        if (removeController == null || bogeyEntity == null) {
            return;
        }
        try {
            removeController.invoke(bogeyEntity, controller);
        } catch (Throwable ignored) {
            // 同上
        }
    }

    // -------------------------------------------------------------- 转辙器

    private static synchronized void resolveSwitch() {
        if (switchResolved) {
            return;
        }
        switchResolved = true;
        if (!present()) {
            return;
        }
        try {
            switchStateClass = Class.forName(SWITCH_STATE_CLASS);
            Class<?> be = Class.forName(SWITCH_BE_CLASS);
            readSwitch = be.getMethod("getState");
            writeSwitch = be.getMethod("trySetState", switchStateClass);
            hasLeftExit = be.getMethod("hasLeftExit");
            hasRightExit = be.getMethod("hasRightExit");
        } catch (Throwable t) {
            readSwitch = null;
            writeSwitch = null;
        }
    }

    /** 该位置是不是一台 SimuRail 转辙器。 */
    public static boolean isSwitchAt(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos) {
        if (!present() || pos == null || level == null) {
            return false;
        }
        net.minecraft.world.level.block.entity.BlockEntity be = level.getBlockEntity(pos);
        return be != null && SWITCH_BE_CLASS.equals(be.getClass().getName());
    }

    /**
     * 读道岔的实际位置：0 = 直股，1 = 左开，2 = 右开，-1 = 读不到。
     * 转辙机的"表示"应该来自这里，而不是自己的记忆。
     */
    public static int readSwitchState(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos) {
        if (!present() || pos == null || level == null) {
            return -1;
        }
        resolveSwitch();
        if (readSwitch == null) {
            return -1;
        }
        net.minecraft.world.level.block.entity.BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !SWITCH_BE_CLASS.equals(be.getClass().getName())) {
            return -1;
        }
        try {
            Object value = readSwitch.invoke(be);
            if (!(value instanceof Enum<?> state)) {
                return -1;
            }
            return switch (state.name()) {
                case "STRAIGHT" -> 0;
                case "LEFT" -> 1;
                case "RIGHT" -> 2;
                default -> -1;
            };
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 命令道岔：reverse=true 时优先扳向有出口的那一侧。 */
    public static boolean setSwitchState(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos, boolean reverse) {
        if (!present() || pos == null || level == null) {
            return false;
        }
        resolveSwitch();
        if (writeSwitch == null || switchStateClass == null) {
            return false;
        }
        net.minecraft.world.level.block.entity.BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !SWITCH_BE_CLASS.equals(be.getClass().getName())) {
            return false;
        }
        try {
            String want;
            if (!reverse) {
                want = "STRAIGHT";
            } else if (leftExit(be)) {
                want = "LEFT";
            } else {
                want = "RIGHT";
            }
            Object value = enumByName(want);
            if (value == null) {
                return false;
            }
            writeSwitch.invoke(be, value);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean leftExit(Object be) {
        try {
            return hasLeftExit == null || (Boolean) hasLeftExit.invoke(be);
        } catch (Throwable t) {
            return true;
        }
    }

    private static Object enumByName(String name) {
        if (switchStateClass == null) {
            return null;
        }
        for (Object constant : switchStateClass.getEnumConstants()) {
            if (constant instanceof Enum<?> e && e.name().equals(name)) {
                return constant;
            }
        }
        return null;
    }
}
