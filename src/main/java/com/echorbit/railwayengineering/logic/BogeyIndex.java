package com.echorbit.railwayengineering.logic;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * One <b>global</b> pass over the physical bogeys per tick, shared by every trackside device.
 *
 * <p><b>Why this exists at all.</b> A section sensor has to answer "is there a vehicle inside these
 * blocks", and the authoritative answer is SimuRail's own bogeys: {@link SableBogeys} already reports
 * their world positions, and those positions are the same data SimuRail uses to keep them on the
 * rail. Reading them back is not an inference -- it is reading the ground truth that a wheel is
 * standing there.
 *
 * <p><b>Why it is global rather than per device.</b> {@link SableBogeys#all} costs one walk of every
 * sub-level. A dozen sensors each calling it would be a dozen walks for one answer. So the walk
 * happens once per tick here, and every device queries the result. Total cost is O(bogeys) regardless
 * of how many devices are asking -- the same shape Create uses for its own signal bookkeeping, where
 * every edge point is ticked once per railway tick rather than each point searching for trains.
 *
 * <p><b>The buckets.</b> Hits are bucketed by the block column ({@code x,z} of the containing block)
 * so a single device can ask about one block with a hash lookup. <b>Sections do not use the
 * buckets</b>: on a 45-degree run a bogey's rounded column can fall on the stair-step corner, which
 * is a block that belongs to no section. A section therefore projects every hit onto its own axis
 * (see {@link #hits}), which is exact for all four straight shapes. The buckets stay for the
 * single-block case, where rounding is all that is needed.
 *
 * <p><b>Direction.</b> Each hit carries the displacement since the previous tick, which is what makes
 * "which way is this train going" answerable. Positions come from {@code pivotPose}, so the delta is
 * subject to that transform's own jitter; callers are expected to smooth it over several ticks rather
 * than trust a single sample's sign.
 *
 * <p>Entirely silent without SimuRail / Sable: {@link SableBogeys#all} returns an empty list and this
 * class returns no hits, which surfaces in game as "the section never shows occupied" rather than as
 * an exception.
 */
public final class BogeyIndex {

    /**
     * One bogey seen this tick.
     *
     * @param car  sub-level UUID of the vehicle this bogey belongs to; {@code null} when unreadable,
     *             in which case the caller has to count it as a vehicle of its own
     * @param x/y/z world position of the bogey pivot
     * @param dx/dz displacement since the previous tick (blocks per tick)
     * @param step  {@code hypot(dx, dz)}, the distance travelled this tick
     */
    public record Hit(UUID car, double x, double y, double z, double dx, double dz, double step) {
    }

    /** Previous world position per bogey, so a delta can be formed. Identity semantics. */
    private static final Map<BlockEntity, double[]> LAST = new WeakHashMap<>();

    private static Level cachedLevel;
    private static long cachedTick = Long.MIN_VALUE;
    private static List<Hit> cachedHits = List.of();
    private static Map<Long, List<Hit>> cachedColumns = Map.of();

    private BogeyIndex() {
    }

    /**
     * Every bogey in the level, as of this tick.
     *
     * <p>The returned list is shared and must not be modified. It is rebuilt at most once per tick.
     */
    public static List<Hit> hits(Level level) {
        refresh(level);
        return cachedHits;
    }

    /**
     * The hits standing in one block column, ignoring height.
     *
     * <p>Height is deliberately not part of the key: a bogey sits a fraction above the track block,
     * and a device on a bridge over another line would otherwise have to know the exact offset. Callers
     * that care about the level filter on {@code y} themselves.
     */
    public static List<Hit> inColumn(Level level, BlockPos pos) {
        refresh(level);
        return cachedColumns.getOrDefault(column(pos.getX(), pos.getZ()), List.of());
    }

    /** Column key: the {@code x,z} of a block, height folded away. */
    private static long column(int x, int z) {
        return BlockPos.asLong(x, 0, z);
    }

    private static void refresh(Level level) {
        long now = level.getGameTime();
        if (level == cachedLevel && now == cachedTick) {
            return;
        }
        List<SableBogeys.Bogey> bogeys = SableBogeys.all(level);
        List<Hit> hits = new ArrayList<>(bogeys.size());
        Map<Long, List<Hit>> columns = new HashMap<>();
        for (SableBogeys.Bogey b : bogeys) {
            double[] last = LAST.get(b.entity());
            double dx = last == null ? 0 : b.x() - last[0];
            double dz = last == null ? 0 : b.z() - last[1];
            LAST.put(b.entity(), new double[]{b.x(), b.z()});
            Hit hit = new Hit(b.subLevelId(), b.x(), b.y(), b.z(), dx, dz, Math.hypot(dx, dz));
            hits.add(hit);
            columns.computeIfAbsent(column(Mth.floor(b.x()), Mth.floor(b.z())),
                    key -> new ArrayList<>(2)).add(hit);
        }
        cachedHits = List.copyOf(hits);
        cachedColumns = columns;
        cachedLevel = level;
        cachedTick = now;
    }
}
