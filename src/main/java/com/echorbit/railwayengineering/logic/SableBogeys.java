package com.echorbit.railwayengineering.logic;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 列出所有物理转向架的**世界坐标**。
 *
 * <p>为什么不能直接扫方块位置：SimuRail 的物理转向架是 Sable 子世界（sub-level）里的方块，
 * 存在 {@code LevelPlot} 的独立区块坐标里，不是玩家看到的那一格。所以
 * {@code level.getBlockEntity(轨道旁边)} 永远返回 null —— 这就是"减速顶没有减速效果、
 * 也没有动画"的根因（{@link YardScanner} 一直扫到 0 辆车，连 SimuRail 桥都不会被调用）。
 *
 * <p>正确路径（与 SimuRail 自己找轨道的方式一致）：
 * <pre>
 *   SubLevelContainer.getContainer(level)
 *     → getAllSubLevels()
 *     → subLevel.getPlot().getBlockEntityActors()   // PhysicsBogeyBlockEntity 实现了 BlockEntitySubLevelActor
 *     → bogey.pivotPose.transformPosition(零向量)    // 局部坐标 → 世界坐标
 * </pre>
 * {@code findGround} 里也是这么转的：{@code bogey.pivotPose.transformPosition(axleFrame.position)}，
 * 然后用世界坐标在 ServerLevel 里射线找轨道。
 *
 * <p>全程反射，没装 Sable/SimuRail 时整个类静默失效，模组照常加载。
 */
public final class SableBogeys {
    private static final Logger LOGGER = LoggerFactory.getLogger("create_railway_engineering/SableBogeys");
    /** 首次扫到转向架时记一行，之后不再刷屏。 */
    private static boolean logged;
    /** 一个转向架：方块实体 + 它此刻的世界坐标（含小数，比整格坐标准得多）。 */
    public record Bogey(BlockEntity entity, double x, double y, double z, BlockPos localPos,
                        java.util.UUID subLevelId, Object subLevel) {
        public double distSqrTo(double px, double py, double pz) {
            double dx = x - px, dy = y - py, dz = z - pz;
            return dx * dx + dy * dy + dz * dz;
        }
    }

    private static final String CONTAINER_CLASS = "dev.ryanhcode.sable.api.sublevel.SubLevelContainer";
    private static final String SUBLEVEL_CLASS = "dev.ryanhcode.sable.sublevel.SubLevel";
    private static final String PLOT_CLASS = "dev.ryanhcode.sable.sublevel.plot.LevelPlot";
    private static final String BOGEY_CLASS =
            "com.crystaelix.simurail.content.bogey.PhysicsBogeyBlockEntity";

    private static boolean resolved;
    private static boolean available;
    private static Method getContainer;
    private static Method getAllSubLevels;
    private static Method getPlot;
    private static Method getActors;
    private static Method getLoadedChunks;
    private static Method getChunk;
    private static Method getUniqueId;
    private static Method getMassTracker;
    private static Method getMass;
    private static Method getCenterOfMass;
    private static Method logicalPose;
    private static Method poseTransformPosition;
    private static Field pivotPose;
    private static Method transformPosition;
    private static String lastError = "";

    /** 一个 tick 只扫一次，所有减速顶共用；场里放几十台设备时不会把开销乘上去。 */
    private static Level cachedLevel;
    private static long cachedTick = Long.MIN_VALUE;
    private static List<Bogey> cache = Collections.emptyList();

    /** 车钩图，同样按 tick 缓存。 */
    private static Level linkLevel;
    private static long linkTick = Long.MIN_VALUE;
    private static Map<java.util.UUID, Set<java.util.UUID>> links = Map.of();
    private static Field partnerSubLevelID;

    private SableBogeys() {
    }

    private static synchronized void resolve() {
        if (resolved) {
            return;
        }
        resolved = true;
        try {
            Class<?> container = Class.forName(CONTAINER_CLASS);
            Class<?> subLevel = Class.forName(SUBLEVEL_CLASS);
            Class<?> plot = Class.forName(PLOT_CLASS);
            Class<?> bogey = Class.forName(BOGEY_CLASS);

            getContainer = container.getMethod("getContainer", Level.class);
            getAllSubLevels = container.getMethod("getAllSubLevels");
            getPlot = subLevel.getMethod("getPlot");
            getActors = plot.getMethod("getBlockEntityActors");
            getLoadedChunks = plot.getMethod("getLoadedChunks");
            getChunk = Class.forName("dev.ryanhcode.sable.sublevel.plot.PlotChunkHolder")
                    .getMethod("getChunk");
            // 源码里是 `protected final Pose3d pivotPose`，public 查不到，必须 getDeclaredField
            pivotPose = bogey.getDeclaredField("pivotPose");
            pivotPose.setAccessible(true);
            transformPosition = pivotPose.getType().getMethod("transformPosition", Vec3.class);

            // 质量与归属：一节车厢 = 一个 Sable 子世界（多节靠自动车钩约束连接，不是同一个刚体）
            getUniqueId = subLevel.getMethod("getUniqueId");
            logicalPose = subLevel.getMethod("logicalPose");
            poseTransformPosition = Class.forName("dev.ryanhcode.sable.companion.math.Pose3dc")
                    .getMethod("transformPosition", Vec3.class);
            Class<?> server = Class.forName("dev.ryanhcode.sable.sublevel.ServerSubLevel");
            getMassTracker = server.getMethod("getMassTracker");
            Class<?> massData = Class.forName("dev.ryanhcode.sable.api.physics.mass.MassData");
            getMass = massData.getMethod("getMass");
            getCenterOfMass = massData.getMethod("getCenterOfMass");
            Class<?> coupler = Class.forName(
                    "com.crystaelix.simurail.content.automatic_coupler.AutomaticCouplerBlockEntity");
            partnerSubLevelID = coupler.getDeclaredField("partnerSubLevelID");
            partnerSubLevelID.setAccessible(true);
            available = true;
        } catch (Throwable t) {
            available = false;
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    public static boolean available() {
        resolve();
        return available;
    }

    public static String lastError() {
        resolve();
        return lastError;
    }

    /** 当前所有子世界里转向架的世界坐标（同一 tick 内缓存）。 */
    public static List<Bogey> all(Level level) {
        resolve();
        if (!available) {
            return Collections.emptyList();
        }
        long now = level.getGameTime();
        if (level == cachedLevel && now == cachedTick) {
            return cache;
        }
        cache = scan(level);
        cachedLevel = level;
        cachedTick = now;
        if (!logged && !cache.isEmpty()) {
            logged = true;
            Bogey b = cache.get(0);
            LOGGER.info("[create_railway_engineering] Sable 子世界扫到 {} 个物理转向架，首个世界坐标 ({}, {}, {})",
                    cache.size(), String.format(java.util.Locale.ROOT, "%.1f", b.x()),
                    String.format(java.util.Locale.ROOT, "%.1f", b.y()),
                    String.format(java.util.Locale.ROOT, "%.1f", b.z()));
        }
        return cache;
    }

    /** 子世界数量，只用于诊断输出。 */
    public static int subLevelCount(Level level) {
        resolve();
        if (!available) {
            return -1;
        }
        try {
            Object container = getContainer.invoke(null, level);
            if (container == null) {
                return -1;
            }
            Object list = getAllSubLevels.invoke(container);
            return list instanceof List<?> l ? l.size() : -1;
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return -1;
        }
    }

    private static List<Bogey> scan(Level level) {
        List<Bogey> out = new ArrayList<>();
        try {
            Object container = getContainer.invoke(null, level);
            if (container == null) {
                return out;
            }
            Object subs = getAllSubLevels.invoke(container);
            if (!(subs instanceof List<?> list)) {
                return out;
            }
            for (Object sub : list) {
                if (sub == null) {
                    continue;
                }
                Object plot;
                try {
                    plot = getPlot.invoke(sub);
                } catch (Throwable ignored) {
                    continue;
                }
                if (plot == null) {
                    continue;
                }
                int before = out.size();
                // A. actor 列表：最便宜的入口，转向架实现了 BlockEntitySubLevelActor
                try {
                    Object actors = getActors.invoke(plot);
                    if (actors instanceof Iterable<?> it) {
                        for (Object actor : it) {
                            collect(out, actor, sub);
                        }
                    }
                } catch (Throwable ignored) {
                    // 掉到下面的区块兜底
                }
                // B. 兜底：这个子世界的 actor 列表里没有转向架，就直接翻它已加载区块的方块实体
                if (out.size() == before) {
                    try {
                        Object holders = getLoadedChunks.invoke(plot);
                        if (holders instanceof Collection<?> col) {
                            for (Object holder : col) {
                                Object chunk = getChunk.invoke(holder);
                                if (chunk instanceof LevelChunk lc) {
                                    for (BlockEntity be : lc.getBlockEntities().values()) {
                                        collect(out, be, sub);
                                    }
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                        // 两种入口都失败：返回已收集到的（可能为空），probe 会把原因打出来
                    }
                }
            }
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
        return out;
    }

    /** 把一个候选对象收进结果：必须是指向架方块实体，且能读出世界坐标。 */
    private static void collect(List<Bogey> out, Object candidate, Object subLevel) {
        if (!(candidate instanceof BlockEntity be)) {
            return;
        }
        if (!be.getClass().getName().endsWith("PhysicsBogeyBlockEntity")) {
            return;
        }
        Vec3 world;
        try {
            Object pose = pivotPose.get(be);
            // pivotPose 是「子世界局部 → 世界」的变换，与 findGround 里的用法一致
            world = (Vec3) transformPosition.invoke(pose, new Vec3(0.5, 0.0, 0.5));
        } catch (Throwable ignored) {
            return;
        }
        java.util.UUID id = null;
        try {
            id = (java.util.UUID) getUniqueId.invoke(subLevel);
        } catch (Throwable ignored) {
            // 拿不到 id 时按"单独一节车"处理
        }
        out.add(new Bogey(be, world.x, world.y, world.z, be.getBlockPos(), id, subLevel));
    }

    // ------------------------------------------------------------ 载重

    /** 某台转向架所在子世界（= 一节车厢）的质量；读不到返回 {@link Double#NaN}。 */
    public static double massOf(Object subLevel) {
        resolve();
        if (!available || subLevel == null) {
            return Double.NaN;
        }
        try {
            Object tracker = getMassTracker.invoke(subLevel);
            return tracker == null ? Double.NaN : ((Number) getMass.invoke(tracker)).doubleValue();
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return Double.NaN;
        }
    }

    /** 该子世界的重心（世界坐标）；读不到返回 null。 */
    public static Vec3 centerOfMassOf(Object subLevel) {
        resolve();
        if (!available || subLevel == null) {
            return null;
        }
        try {
            Object tracker = getMassTracker.invoke(subLevel);
            if (tracker == null) {
                return null;
            }
            Object com = getCenterOfMass.invoke(tracker);
            if (!(com instanceof org.joml.Vector3dc v)) {
                return null;
            }
            Object pose = logicalPose.invoke(subLevel);
            return (Vec3) poseTransformPosition.invoke(pose, new Vec3(v.x(), v.y(), v.z()));
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return null;
        }
    }

    /** 同一节车厢（同一子世界）里的所有转向架。 */
    public static List<Bogey> inCar(Level level, java.util.UUID subLevelId) {
        List<Bogey> out = new ArrayList<>();
        if (subLevelId == null) {
            return out;
        }
        for (Bogey b : all(level)) {
            if (subLevelId.equals(b.subLevelId())) {
                out.add(b);
            }
        }
        return out;
    }

    /**
     * 车钩连通图：{@code 子世界 UUID → 对端 UUID}。
     *
     * <p>多节车厢不是同一个刚体，而是各自独立的子世界，通过
     * {@code AutomaticCouplerBlockEntity} 的约束连接。它有一个
     * {@code protected UUID partnerSubLevelID}，就是"全列车"唯一可靠的依据
     * （看相邻位置或重合同一列车会误判）。
     */
    public static Map<java.util.UUID, Set<java.util.UUID>> couplerLinks(Level level) {
        resolve();
        if (!available) {
            return Map.of();
        }
        long now = level.getGameTime();
        if (level == linkLevel && now == linkTick) {
            return links;
        }
        Map<java.util.UUID, Set<java.util.UUID>> out = new HashMap<>();
        try {
            Object container = getContainer.invoke(null, level);
            if (container != null && getAllSubLevels.invoke(container) instanceof List<?> list) {
                for (Object sub : list) {
                    java.util.UUID self = null;
                    try {
                        self = (java.util.UUID) getUniqueId.invoke(sub);
                    } catch (Throwable ignored) {
                        continue;
                    }
                    Object plot;
                    try {
                        plot = getPlot.invoke(sub);
                    } catch (Throwable ignored) {
                        continue;
                    }
                    Object actors;
                    try {
                        actors = getActors.invoke(plot);
                    } catch (Throwable ignored) {
                        continue;
                    }
                    if (!(actors instanceof Iterable<?> it)) {
                        continue;
                    }
                    for (Object actor : it) {
                        if (!(actor instanceof BlockEntity be)
                                || !be.getClass().getName().endsWith("AutomaticCouplerBlockEntity")) {
                            continue;
                        }
                        try {
                            Object partner = partnerSubLevelID.get(be);
                            if (partner instanceof java.util.UUID other) {
                                out.computeIfAbsent(self, k -> new HashSet<>()).add(other);
                                out.computeIfAbsent(other, k -> new HashSet<>()).add(self);
                            }
                        } catch (Throwable ignored) {
                            // 单个车钩读不到不影响其它
                        }
                    }
                }
            }
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
        linkLevel = level;
        linkTick = now;
        links = out;
        return out;
    }
}
