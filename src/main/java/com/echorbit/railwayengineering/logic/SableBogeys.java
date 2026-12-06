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
 * <p><b>Enumerating, not looking up.</b> SimuRail's physical bogeys are blocks inside a Sable
 * sub-level. Sable registers a sub-level's chunks into the parent {@code ServerLevel}'s chunk map at
 * their plot coordinates and intercepts {@code ServerChunkCache} for them, so
 * {@code level.getBlockEntity(pos)} works perfectly well on a plot coordinate - what it cannot do is
 * <em>list</em> what a car contains, because a position has to be known before it can be asked about.
 * That listing is what this class exists for: the retarder needs the bogeys of every car, the
 * gearbox needs to know whether its car has any, and the console needs its car's cabs.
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

    /**
     * The coupler interface, and the partner field looked up per class.
     *
     * <p><b>The disguised coupler is a sibling, not a subclass.</b> SimuRail ships a copycat form of
     * the automatic coupler whose block entity extends Create's copycat block entity and re-declares
     * every coupler field, rather than extending the plain coupler. A {@code Field} taken from the
     * plain class therefore answers "object is not an instance of the declaring class" when handed a
     * disguised coupler, and the reflection that used to read one fixed field silently linked
     * nothing - a train coupled with disguised couplers looked uncoupled to everything downstream.
     * The interface is what both implement; the field has to come from the instance's own class.
     */
    private static Class<?> couplerInterface;
    private static final Map<Class<?>, Field> partnerFields = new java.util.HashMap<>();

    /**
     * Sable's own answer to "which sub-level owns this block entity", used as the second route when
     * the identity scan below finds nothing.
     *
     * <p>{@code Sable.HELPER.getContaining(BlockEntity)} looks the position's chunk up in the
     * container and returns the plot's sub-level, so it works even when the entity's chunk is not in
     * the plot's loaded-chunk list yet. Optional: if it cannot be bound the identity scan is the only
     * route and the class still works.
     */
    private static Object helper;
    private static Method helperContaining;
    private static Method helperContainingEntity;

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
            Class.forName("com.crystaelix.simurail.content.automatic_coupler.AutomaticCouplerBlockEntity");
            try {
                // Optional: without it the name test below still recognises both forms, and the
                // per-class field lookup is what actually makes the disguised one readable.
                couplerInterface = Class.forName(
                        "com.crystaelix.simurail.content.automatic_coupler.AutomaticCoupler");
            } catch (Throwable ignored) {
                couplerInterface = null;
            }
            available = true;
            // Optional second route; a failure here must not take the whole class down with it.
            try {
                helper = Class.forName("dev.ryanhcode.sable.Sable").getField("HELPER").get(null);
                helperContaining = Class.forName("dev.ryanhcode.sable.ActiveSableCompanion")
                        .getMethod("getContaining", BlockEntity.class);
                helperContainingEntity = Class.forName("dev.ryanhcode.sable.ActiveSableCompanion")
                        .getMethod("getContaining", net.minecraft.world.entity.Entity.class);
            } catch (Throwable ignored) {
                helper = null;
                helperContaining = null;
                helperContainingEntity = null;
            }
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

    // ------------------------------------------------------------ Cabs

    /**
     * Every block entity of every sub-level, grouped by sub-level id and keyed by <b>local</b>
     * position. Rebuilt once per tick on demand.
     *
     * <p><b>Why this has to exist.</b> Not for lookup - a plot coordinate resolves through the
     * ordinary level lookup, because Sable injects the sub-level's chunks into the parent level's
     * chunk map. It exists because a lookup needs a position to ask about, and "which block entities
     * does this car contain" is the question a first-class block cannot answer about itself: two cars
     * can share the same plot coordinates at different times, and a car's contents are not derivable
     * from the block that wants them.
     *
     * <p>One scan serves every caller in a tick, which matters because this is asked both by the
     * gearbox (every few ticks) and by stop markers (every tick, per marker).
     */
    private static Map<java.util.UUID, Map<BlockPos, BlockEntity>> allBlocks = Map.of();
    private static Level allBlocksLevel;
    private static long allBlocksTick = Long.MIN_VALUE;

    public static Map<java.util.UUID, Map<BlockPos, BlockEntity>> blocksBySubLevel(Level level) {
        resolve();
        if (!available) {
            return Map.of();
        }
        long now = level.getGameTime();
        if (level != allBlocksLevel || now != allBlocksTick) {
            allBlocks = scanAllBlocks(level);
            allBlocksLevel = level;
            allBlocksTick = now;
        }
        return allBlocks;
    }

    /**
     * The sub-level actually holding this block entity, as local position to block entity, or an
     * empty map when the entity is an ordinary world block.
     *
     * <p>Identified by object identity rather than by position: a car's local coordinates can easily
     * coincide with another car's, and two cars can even occupy the same plot coordinates at
     * different times, so the only safe test is "this map's entry at my position is me".
     */
    public static Map<BlockPos, BlockEntity> blocksOf(Level level, BlockEntity self) {
        if (self == null) {
            return Map.of();
        }
        // Ask Sable first, and only then compare identities.
        //
        // Sable's own answer is one call - getContaining(BlockEntity) reads the entity's level and
        // position, looks the chunk up in the container and returns the plot's sub-level - so it costs
        // nothing per query. The identity comparison has to walk every sub-level and every block in
        // it to answer the same question. The reference mod for cross-structure kinetics
        // (aeronautics-utility-objects, SubLevelReferenceHelper.findContainingSubLevelId) resolves the
        // same way, through the container rather than by scanning.
        java.util.UUID id = subLevelIdOf(level, self);
        if (id != null) {
            Map<BlockPos, BlockEntity> found = blocksBySubLevel(level).get(id);
            if (found != null) {
                return found;
            }
        }
        // Sable could not name it - older Sable, or a block that is genuinely in the world. Fall back
        // to identity, which is the only answer that cannot be wrong: this map's entry at my position
        // is me.
        for (Map.Entry<java.util.UUID, Map<BlockPos, BlockEntity>> entry
                : blocksBySubLevel(level).entrySet()) {
            if (entry.getValue().get(self.getBlockPos()) == self) {
                return entry.getValue();
            }
        }
        return Map.of();
    }

    /**
     * The sub-level id Sable itself reports for this entity, or null when it is an ordinary world
     * block.
     *
     * <p>Independent of the block map, so it also answers for entities whose chunk has not been
     * scanned yet - the case in which the identity scan above misses.
     */
    private static java.util.UUID subLevelIdOf(Level level, BlockEntity self) {
        resolve();
        if (!available || helper == null || helperContaining == null || self == null) {
            return null;
        }
        try {
            Object sub = helperContaining.invoke(helper, self);
            return sub == null ? null : (java.util.UUID) getUniqueId.invoke(sub);
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return null;
        }
    }

    /**
     * The sub-level holding an entity - in practice, the car the player is standing on.
     *
     * <p><b>A player's coordinates do not answer this.</b> Standing on a car throws nothing off about
     * the player's position - it is ordinary world coordinates, and the car's own blocks are stored in
     * a plot somewhere else entirely - so a distance test against a car's blocks is meaningless.
     * Sable carries the answer itself: {@code getContaining(Entity)} resolves the entity to the
     * sub-level it was moved into. The command that has to find a machine on the car the player is
     * standing on needs exactly this, and nothing else will do.
     */
    public static java.util.UUID subLevelOfEntity(Level level, net.minecraft.world.entity.Entity entity) {
        resolve();
        if (!available || helper == null || helperContainingEntity == null || entity == null) {
            return null;
        }
        try {
            Object sub = helperContainingEntity.invoke(helper, entity);
            return sub == null ? null : (java.util.UUID) getUniqueId.invoke(sub);
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return null;
        }
    }

    /** The id of the sub-level holding this block entity; null when it is an ordinary world block. */
    public static java.util.UUID subLevelOf(Level level, BlockEntity self) {
        if (self == null) {
            return null;
        }
        java.util.UUID direct = subLevelIdOf(level, self);
        if (direct != null) {
            return direct;
        }
        for (Map.Entry<java.util.UUID, Map<BlockPos, BlockEntity>> entry
                : blocksBySubLevel(level).entrySet()) {
            if (entry.getValue().get(self.getBlockPos()) == self) {
                return entry.getKey();
            }
        }
        return null;
    }

    /** Driver's cabs and gearboxes found per sub-level, rebuilt at most once per tick. */
    private static Map<java.util.UUID, List<BlockEntity>> cabIndex = Map.of();
    private static Level cabIndexLevel;
    private static long cabIndexTick = Long.MIN_VALUE;

    /**
     * The driver's cabs and gearboxes inside one car.
     *
     * <p><b>Why this direction and not the other.</b> A cab is a block entity in a sub-level and has
     * no way to reach the world: it cannot list players, cannot find the bogeys it drives and cannot
     * scan for the marker that is braking it. The marker, which is an ordinary world block, can do
     * all three - it already has the sub-level of every bogey it is stopping. So the interlock runs
     * from the marker to the cab, and this is the only piece of plumbing it needs: walk one sub-level's
     * loaded chunks for cabs.
     *
     * <p>Scanned once per tick for every sub-level rather than once per marker, so two markers
     * watching the same car cost one scan between them.
     */
    public static List<BlockEntity> cabsIn(Level level, java.util.UUID subLevelId) {
        if (subLevelId == null) {
            return List.of();
        }
        resolve();
        if (!available) {
            return List.of();
        }
        long now = level.getGameTime();
        if (level != cabIndexLevel || now != cabIndexTick) {
            Map<java.util.UUID, List<BlockEntity>> index = new HashMap<>();
            for (Map.Entry<java.util.UUID, Map<BlockPos, BlockEntity>> entry
                    : blocksBySubLevel(level).entrySet()) {
                List<BlockEntity> found = null;
                for (BlockEntity be : entry.getValue().values()) {
                    if (be instanceof com.echorbit.railwayengineering.blockentity.DriverCabBlockEntity
                            || be instanceof com.echorbit.railwayengineering.blockentity.TrainGearboxBlockEntity) {
                        if (found == null) {
                            found = new ArrayList<>();
                        }
                        found.add(be);
                    }
                }
                if (found != null) {
                    index.put(entry.getKey(), found);
                }
            }
            cabIndex = index;
            cabIndexLevel = level;
            cabIndexTick = now;
        }
        return cabIndex.getOrDefault(subLevelId, List.of());
    }

    private static Map<java.util.UUID, Map<BlockPos, BlockEntity>> scanAllBlocks(Level level) {
        Map<java.util.UUID, Map<BlockPos, BlockEntity>> out = new HashMap<>();
        try {
            Object container = getContainer.invoke(null, level);
            if (container == null || !(getAllSubLevels.invoke(container) instanceof List<?> list)) {
                return out;
            }
            for (Object sub : list) {
                if (sub == null) {
                    continue;
                }
                java.util.UUID id;
                try {
                    id = (java.util.UUID) getUniqueId.invoke(sub);
                } catch (Throwable ignored) {
                    continue;
                }
                Object plot;
                try {
                    plot = getPlot.invoke(sub);
                } catch (Throwable ignored) {
                    continue;
                }
                if (plot == null || id == null) {
                    continue;
                }
                Object holders;
                try {
                    holders = getLoadedChunks.invoke(plot);
                } catch (Throwable ignored) {
                    continue;
                }
                if (!(holders instanceof Collection<?> col)) {
                    continue;
                }
                Map<BlockPos, BlockEntity> blocks = new HashMap<>();
                for (Object holder : col) {
                    Object chunk;
                    try {
                        chunk = getChunk.invoke(holder);
                    } catch (Throwable ignored) {
                        continue;
                    }
                    if (!(chunk instanceof LevelChunk lc)) {
                        continue;
                    }
                    blocks.putAll(lc.getBlockEntities());
                }
                out.put(id, blocks);
            }
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
        return out;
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
     * Whether a block entity on a car is an automatic coupler, in either form.
     *
     * <p>The interface is the reliable test now that the disguised form exists; the name test stays
     * as the fallback for a SimuRail old enough not to have one.
     */
    public static boolean isCoupler(BlockEntity be) {
        resolve();
        if (be == null) {
            return false;
        }
        if (couplerInterface != null && couplerInterface.isInstance(be)) {
            return true;
        }
        return be.getClass().getName().endsWith("AutomaticCouplerBlockEntity");
    }

    /**
     * The sub-level a coupler says it is joined to, or null.
     *
     * <p>Read from the field on the coupler's own class, cached per class: the two forms declare the
     * field separately, and a field from the wrong class throws instead of answering.
     */
    public static java.util.UUID partnerOf(BlockEntity be) {
        resolve();
        if (be == null) {
            return null;
        }
        Field field = partnerField(be.getClass());
        if (field == null) {
            return null;
        }
        try {
            Object value = field.get(be);
            return value instanceof java.util.UUID id ? id : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Field partnerField(Class<?> type) {
        synchronized (partnerFields) {
            if (partnerFields.containsKey(type)) {
                return partnerFields.get(type);
            }
            Field found = null;
            for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
                try {
                    found = c.getDeclaredField("partnerSubLevelID");
                    found.setAccessible(true);
                    break;
                } catch (NoSuchFieldException ignored) {
                    // The plain coupler's field, bound at resolve time, is the last resort below.
                }
            }
            if (found != null && !found.getDeclaringClass().isAssignableFrom(type)) {
                // The walk found nothing on this class or its parents; the plain class's field is
                // only valid for instances of that class, which the check rejects here.
                found = null;
            }
            partnerFields.put(type, found);
            return found;
        }
    }

    /**
     * Forget the coupling graph worked out for this tick.
     *
     * <p><b>Needed because a coupling can be changed by us.</b> The graph is cached per tick on the
     * argument that the world cannot recouple twice within one, which is true of the world and not
     * of a block entity that has just released a coupler on somebody's request: the rest of the same
     * tick would still answer with the train as it was a moment ago, and the window would redraw the
     * list it has just finished changing.
     */
    public static void invalidateCouplers() {
        linkLevel = null;
        linkTick = Long.MIN_VALUE;
        links = Map.of();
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
                        if (!(actor instanceof BlockEntity be) || !isCoupler(be)) {
                            continue;
                        }
                        try {
                            Object partner = partnerOf(be);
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
