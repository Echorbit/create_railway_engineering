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
 * List the **world positions** of every physical bogey.
 *
 * <p>Why the block position cannot simply be scanned: SimuRail's physical bogeys are blocks inside a
 * Sable sub-level, stored in the {@code LevelPlot}'s own chunk coordinates rather than in the block the
 * player sees. So {@code level.getBlockEntity(next to the track)} always returns null — which is the
 * root cause of "the retarder neither brakes nor animates" ({@link YardScanner} always found 0 trains,
 * so the SimuRail bridge was never even called).
 *
 * <p>The correct path (the same one SimuRail uses to find track):
 * <pre>
 *   SubLevelContainer.getContainer(level)
 *     → getAllSubLevels()
 *     → subLevel.getPlot().getBlockEntityActors()   // PhysicsBogeyBlockEntity implements BlockEntitySubLevelActor
 *     → bogey.pivotPose.transformPosition(zero vector) // local coordinates → world coordinates
 * </pre>
 * {@code findGround} transforms the same way: {@code bogey.pivotPose.transformPosition(axleFrame.position)},
 * then raycasts for track in the ServerLevel using world coordinates.
 *
 * <p>All reflection. Without Sable/SimuRail the whole class goes silent and the mod still loads.
 */
public final class SableBogeys {
    private static final Logger LOGGER = LoggerFactory.getLogger("create_railway_engineering/SableBogeys");
    /** Log one line the first time bogeys are found, then stop spamming. */
    private static boolean logged;
    /** One bogey: the block entity plus its current world position (fractional, far more accurate than a block position). */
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

    /** Scanned once per tick and shared by all retarders, so dozens of devices do not multiply the cost. */
    private static Level cachedLevel;
    private static long cachedTick = Long.MIN_VALUE;
    private static List<Bogey> cache = Collections.emptyList();

    /** Coupler graph, also cached per tick. */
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
            // The source declares `protected final Pose3d pivotPose`, which getField cannot see, so
            // getDeclaredField is required
            pivotPose = bogey.getDeclaredField("pivotPose");
            pivotPose.setAccessible(true);
            transformPosition = pivotPose.getType().getMethod("transformPosition", Vec3.class);

            // Mass and ownership: one car = one Sable sub-level (several cars are joined by automatic
            // coupler constraints, not one rigid body)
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

    /** World positions of the bogeys in every current sub-level (cached within a tick). */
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
            LOGGER.info("[create_railway_engineering] Sable sub-levels yielded {} physical bogeys, first world position ({}, {}, {})",
                    cache.size(), String.format(java.util.Locale.ROOT, "%.1f", b.x()),
                    String.format(java.util.Locale.ROOT, "%.1f", b.y()),
                    String.format(java.util.Locale.ROOT, "%.1f", b.z()));
        }
        return cache;
    }

    /** Sub-level count, used for diagnostics only. */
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
                // A. actor list: the cheapest entry point, bogeys implement BlockEntitySubLevelActor
                try {
                    Object actors = getActors.invoke(plot);
                    if (actors instanceof Iterable<?> it) {
                        for (Object actor : it) {
                            collect(out, actor, sub);
                        }
                    }
                } catch (Throwable ignored) {
                    // Fall through to the chunk scan below
                }
                // B. Fallback: no bogeys in this sub-level's actor list, so walk the block entities of
                // its loaded chunks instead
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
                        // Both entry points failed: return whatever was collected (possibly empty) and
                        // probe will print the reason
                    }
                }
            }
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
        return out;
    }

    /** Accept one candidate: it must be a bogey block entity with a readable world position. */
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
            // pivotPose is the "sub-level local → world" transform, used the same way as in findGround
            world = (Vec3) transformPosition.invoke(pose, new Vec3(0.5, 0.0, 0.5));
        } catch (Throwable ignored) {
            return;
        }
        java.util.UUID id = null;
        try {
            id = (java.util.UUID) getUniqueId.invoke(subLevel);
        } catch (Throwable ignored) {
            // Without an id, treat it as a car of its own
        }
        out.add(new Bogey(be, world.x, world.y, world.z, be.getBlockPos(), id, subLevel));
    }

    // ------------------------------------------------------------ Load

    /** Mass of the sub-level (= one car) holding a bogey; {@link Double#NaN} when unreadable. */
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

    /** Centre of mass of that sub-level (world coordinates); null when unreadable. */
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

    /** Every bogey in the same car (same sub-level). */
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
     * Coupler connectivity graph: {@code sub-level UUID → opposite UUID}.
     *
     * <p>Several cars are not one rigid body but independent sub-levels joined by
     * {@code AutomaticCouplerBlockEntity} constraints. It holds a
     * {@code protected UUID partnerSubLevelID}, which is the only reliable basis for "the whole train"
     * (looking at neighbouring positions or overlapping sub-levels gives false positives).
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
                            // One unreadable coupler does not affect the others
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
