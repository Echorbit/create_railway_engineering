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
 * Vehicle detection: find the trains near a retarder and report along-track / lateral offsets and speed.
 *
 * <p><b>Where the bogeys are:</b> SimuRail's physical bogeys are blocks inside a Sable sub-level, and
 * their block coordinates live in a separate {@code LevelPlot}, not in the block the player sees. So
 * looking only at {@code level.getBlockEntity(nearby blocks)} always finds 0 trains — which is the real
 * reason "the retarder looks like it is working but never slows anything and the cap never presses
 * down". Bogeys from sub-levels are merged in by {@link SableBogeys}, converted to world coordinates via
 * {@code pivotPose}.
 *
 * <p><b>Speed:</b> prefer SimuRail's {@code getMovementSpeed()} (blocks per second → blocks per tick)
 * and fall back to this class's sampled estimate only when unreadable. The estimate now uses world
 * coordinates (fractional), no longer whole block positions, so a 5 km/h train is measurable within two
 * or three ticks instead of having to move a whole block first.
 */
public final class YardScanner {
    /**
     * One detected train unit.
     *
     * @param pos     position of the block entity (the plot position for a sub-level bogey; for diagnostics only)
     * @param entity  the bogey block entity
     * @param along   offset along the track (blocks, positive = the train is ahead of the device)
     * @param lateral lateral offset (blocks, absolute value)
     * @param wx/wy/wz world coordinates (fractional)
     */
    public record Contact(BlockPos pos, BlockEntity entity, double along, double lateral,
                          double wx, double wy, double wz) {
        public double distSqrTo(double px, double py, double pz) {
            double dx = wx - px, dy = wy - py, dz = wz - pz;
            return dx * dx + dy * dy + dz * dz;
        }
    }

    /** Sampling window: 3 seconds. */
    private static final int HORIZON = 60;
    /** Require at least 6 ticks of movement before calling it "moving". */
    private static final int MIN_SPAN = 6;
    /** Hold the speed for 1 second after the position stops changing. */
    private static final int HOLD = 20;
    /** Then decay linearly to 0 over another 2 seconds. */
    private static final int DECAY = 40;
    /** Cap of 2 blocks per tick, about 144 km/h. */
    private static final double MAX_SPEED = 2.0;
    /** Exponential smoothing factor. */
    private static final double ALPHA = 0.35;

    private static final Map<BlockEntity, Tracker> TRACKERS = new WeakHashMap<>();

    private YardScanner() {
    }

    /** One sample history per bogey. */
    private static final class Tracker {
        private final ArrayDeque<double[]> samples = new ArrayDeque<>();   // {tick, x, y, z}
        private double smoothed;
        private long speedTick;
    }

    public static boolean isBogey(BlockEntity be) {
        return be.getClass().getName().endsWith("PhysicsBogeyBlockEntity");
    }

    /**
     * Find the bogeys near a device.
     *
     * @param axis       track heading (single axis)
     * @param radius     horizontal radius (blocks)
     * @param lateralTol lateral tolerance; anything beyond counts as a different track
     */
    public static List<Contact> contacts(Level level, BlockPos center, Direction axis, int radius, double lateralTol) {
        return contacts(level, center, axis.getStepX(), axis.getStepZ(), radius, lateralTol);
    }

    /**
     * Find the bogeys near a device, with the track heading as a vector.
     *
     * <p>Why not {@link Direction}: a level 45-degree diagonal (PD / ND) heads (±1, 0, ±1), which no enum
     * can express. The passed vector is normalised here, so (1,1) still yields true block counts and
     * along / lateral are not inflated by a factor of √2.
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

        // 1) Overworld block positions: for bogeys that do not live in a sub-level (or other mods' physics cars)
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

        // 2) Sable sub-levels: where physical bogeys actually live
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
        // Along the track it is loosened to radius + 1.5 (the car body extends a fraction of a block),
        // laterally it is judged strictly against the track
        if (Math.abs(along) > radius + 1.5 || lateral > lateralTol) {
            return;
        }
        found.add(new Contact(localPos, be, along, lateral, wx, wy, wz));
    }

    /**
     * Estimate the speed in blocks per tick (1 block/tick = 20 m/s ≈ 72 km/h).
     * World coordinates are used, so accuracy is no longer limited by block quantisation.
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

    /** The old block-position estimate, kept for callers without world coordinates. */
    public static double speed(Level level, BlockEntity be, BlockPos pos) {
        return speed(level, new Contact(pos, be, 0, 0,
                pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5));
    }

    /** Average speed from the oldest sample in the window to the newest. */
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

    /** Drop bogeys that have left the scan range. */
    public static void forget(BlockEntity be) {
        TRACKERS.remove(be);
    }
}
