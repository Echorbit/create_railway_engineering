package com.echorbit.railwayengineering.logic;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * The braking half of an automatic stop: given a marker on the track and a physical train
 * approaching it, slow the train along a deceleration profile and hold it on the mark.
 *
 * <p><b>What this is not.</b> There is no route, no path finding and no authority here. P2 adds the
 * route; this class only answers "there is a train on my track, here is how much brake it needs to
 * stand still at this point". That is deliberate: whether a physicalised bogey can be brought to a
 * stop on a mark at all is the one thing that has to be settled before a route is worth planning,
 * because a route that cannot stop the train is not a route.
 *
 * <p><b>The profile.</b> {@code v(d) = sqrt(2 a d)} for a chosen deceleration {@code a}, where
 * {@code d} is the distance still to run. Above the curve the marker brakes, below it the train
 * coasts, so the approach is one continuous braking curve rather than a switch thrown at a fixed
 * distance -- the latter either overshoots or crawls, and the amount it does either depends on the
 * speed it arrived at. The curve is the same thing a driver does by eye, and it is the reason a
 * bogey that can only brake (no traction command) can still be stopped accurately: it never has to
 * accelerate, only to stop braking earlier on the next pass.
 *
 * <p><b>Where the train is.</b> Bogeys live in a Sable sub-level, so the block entity next to the
 * marker is never one of them; {@link YardScanner} resolves their world positions. The head of the
 * train is the leading bogey along the direction of travel, and the distance to run is the projection
 * of that bogey onto the marker's own track heading. The mark therefore means "the leading bogey
 * stands on this block", which is a definition a player can see and check, rather than a body-corner
 * offset that depends on which car happens to be first.
 *
 * <p><b>Holding.</b> A stopped train is not left to friction: while it stands on the mark the marker
 * keeps full brake applied, refreshed every tick (SimuRail's override expires after two). A player
 * who wants the train back releases the hold by hand -- {@code bypass} -- and the marker stays out of
 * the way until the train has left, so releasing does not immediately re-capture it.
 */
public final class StationStop {

    /**
     * The deceleration steps, in m/s².
     *
     * <p>One block is one metre and a tick is 1/20 s, so the internal value is {@code step / 400}
     * blocks per tick squared. The steps bracket what a train actually does: 0.4 is a gentle station
     * approach, 0.6 the usual service brake, 0.9 a brisk one, 1.3 close to an emergency application.
     * A step rather than a free number because this is the parameter that has to be tuned on the
     * ground, and four named steps are quicker to walk through with a wrench than a text field.
     */
    public static final double[] DECEL_STEPS = {0.4, 0.6, 0.9, 1.3};
    public static final int DEFAULT_STEP = 1;

    /** Blocks per second squared to blocks per tick squared. */
    private static final double PER_TICK2 = 1.0 / (20.0 * 20.0);

    /**
     * Beyond this distance the marker does not act: a passing train must not be braked from afar.
     *
     * <p>Set from the approach it has to cover rather than from a round number: at 0.6 m/s², a train
     * arriving at 15 m/s needs 187 blocks to stand, so 192 covers a station approach at line speed.
     * Raising it is cheap -- the wide range only filters the per-tick sub-level list, which is
     * walked anyway, while the world-block scan next to the marker stays a few blocks across.
     */
    public static final double CAPTURE = 192.0;
    /** The mark counts as reached inside this distance, blocks. */
    public static final double ARRIVE = 0.35;
    /** Below this speed the train is standing, blocks per tick (0.3 m/s). */
    public static final double STANDING = 0.015;
    /** A gap wider than this along the track ends the rake: beyond it is another train, not this one. */
    private static final double RAKE_GAP = 30.0;
    /** Lateral limit for "on this track", blocks -- the same tolerance the retarder uses. */
    private static final double ON_TRACK = 1.2;
    /** Brake level used whenever the marker wants the train stopped outright. */
    private static final int FULL_BRAKE = 15;
    /** The profile is followed this much under its curve before any brake is applied. */
    private static final double MARGIN = 0.98;

    /** What the marker is doing, for the panel and for the particle effect. */
    public enum Phase {
        /** Nothing on the track, or nothing moving towards the mark. */
        IDLE,
        /** A train is being brought down the curve. */
        APPROACH,
        /** A train stands on the mark and is being held. */
        HOLD,
        /** The train ran past the mark; full brake is applied until it stands. */
        OVERSHOOT,
        /** A player released the hold; the marker keeps out until the train has gone. */
        BYPASS
    }

    /** One tick's state, handed to the panel. */
    public record Snapshot(Phase phase, double distance, double speedMps, double targetMps,
                           int level, int step, double decel, int bogeyCount) {
        public static final Snapshot IDLE =
                new Snapshot(Phase.IDLE, Double.NaN, 0, 0, 0, DEFAULT_STEP,
                        DECEL_STEPS[DEFAULT_STEP], 0);

    }

    private final Map<BlockEntity, Double> lastAlong = new HashMap<>();
    private final Set<BlockEntity> braking = new HashSet<>();
    private int step = DEFAULT_STEP;
    private boolean bypass;
    private Snapshot snapshot = Snapshot.IDLE;

    public int step() {
        return step;
    }

    public double decel() {
        return DECEL_STEPS[step];
    }

    public void setStep(int value) {
        step = value >= 0 && value < DECEL_STEPS.length ? value : DEFAULT_STEP;
    }

    /** Advance to the next step, for the wrench. */
    public double cycleStep() {
        step = (step + 1) % DECEL_STEPS.length;
        return decel();
    }

    public Snapshot snapshot() {
        return snapshot;
    }

    /**
     * A player asked the marker to let this train go.
     *
     * <p>The hold is released immediately and the marker then ignores the train until the track has
     * been empty for a tick: releasing has to mean released, and a marker that re-captures the train
     * the moment it starts moving would make the gesture useless.
     */
    public void release(BlockPos controller) {
        bypass = true;
        releaseBrakes(controller);
    }

    /** Forget every bogey and drop every override, for removal or a chunk unload. */
    public void clear(BlockPos controller) {
        releaseBrakes(controller);
        lastAlong.clear();
        bypass = false;
        snapshot = Snapshot.IDLE;
    }

    /**
     * Run one tick.
     *
     * @param pos marker position; also the controller id handed to SimuRail
     * @param ax  track heading, x component
     * @param az  track heading, z component
     */
    public Snapshot tick(Level level, BlockPos pos, double ax, double az) {
        if (level.isClientSide) {
            return snapshot;
        }

        // Only the sub-level list carries bogeys; the world scan is kept to the marker's own block
        // neighbourhood because a 64 block cube of getBlockEntity calls every tick is not affordable.
        List<YardScanner.Contact> all = YardScanner.contacts(level, pos, ax, az,
                (int) CAPTURE, ON_TRACK, 1);

        if (all.isEmpty()) {
            // Empty track: the rake has gone, so the next arrival is a fresh approach
            releaseBrakes(pos);
            lastAlong.clear();
            bypass = false;
            snapshot = Snapshot.IDLE;
            return snapshot;
        }

        // Direction of travel: the largest change of along-track offset since the previous tick.
        // SimuRail's speed is unsigned in practice, so the sign has to come from the geometry rather
        // than from the reported speed.
        double bestMove = 0;
        BlockEntity lead = null;
        for (YardScanner.Contact c : all) {
            Double previous = lastAlong.get(c.entity());
            if (previous != null) {
                double moved = c.along() - previous;
                if (Math.abs(moved) > Math.abs(bestMove)) {
                    bestMove = moved;
                    lead = c.entity();
                }
            }
            lastAlong.put(c.entity(), c.along());
        }
        Set<BlockEntity> present = new HashSet<>();
        for (YardScanner.Contact c : all) {
            present.add(c.entity());
        }
        lastAlong.keySet().retainAll(present);

        // Bypass survives until the track is empty, which is the early return above
        if (bypass) {
            releaseBrakes(pos);
            snapshot = new Snapshot(Phase.BYPASS, Double.NaN, 0, 0, 0, step, decel(), all.size());
            return snapshot;
        }

        boolean moving = Math.abs(bestMove) > 1.0E-5;
        if (!moving) {
            double pending = 0;
            for (YardScanner.Contact c : all) {
                pending = Math.max(pending, RetarderDrive.speedOf(level, c));
            }
            if (pending > STANDING) {
                // Moving but no direction yet: the first tick after a chunk load has nothing to
                // compare against. Guessing a sign here would pick the wrong end of the train and
                // put full brake on for a tick, so this tick only observes.
                releaseBrakes(pos);
                return snapshot = new Snapshot(Phase.APPROACH, Double.NaN,
                        RetarderDrive.blocksPerTickToMps(pending), 0, 0, step, decel(), all.size());
            }
        }
        double sign = moving ? Math.signum(bestMove) : 1.0;

        // The head is the leading bogey in the direction of travel; with a standing train the sign is
        // stale, so the held state is answered without asking for a head at all.
        YardScanner.Contact head = null;
        for (YardScanner.Contact c : all) {
            if (head == null || sign * (c.along() - head.along()) > 0) {
                head = c;
            }
        }
        double speed = RetarderDrive.speedOf(level, head);
        double distance = -sign * head.along();
        double target = Math.sqrt(Math.max(0, 2 * decel() * PER_TICK2 * Math.max(0, distance)));

        double mps = RetarderDrive.blocksPerTickToMps(speed);
        double targetMps = RetarderDrive.blocksPerTickToMps(target);

        if (!moving && speed <= STANDING) {
            // Standing. On the mark it is held; anywhere else it is somebody else's business --
            // a train waiting at a signal 40 blocks down the line must not be braked by this marker.
            if (Math.abs(distance) <= ARRIVE) {
                apply(level, pos, all, head, FULL_BRAKE);
                return snapshot = new Snapshot(Phase.HOLD, distance, mps, 0, FULL_BRAKE,
                        step, decel(), all.size());
            }
            releaseBrakes(pos);
            return snapshot = new Snapshot(Phase.IDLE, distance, mps, 0, 0, step, decel(), all.size());
        }

        if (distance < -ARRIVE) {
            // Past the mark. Full brake, and the panel says how far past -- a run that overshoots is
            // useful information about the chosen step, not a failure to hide.
            apply(level, pos, all, head, FULL_BRAKE);
            return snapshot = new Snapshot(Phase.OVERSHOOT, distance, mps, 0, FULL_BRAKE,
                    step, decel(), all.size());
        }

        int brake = brakeFor(speed, target);
        if (brake > 0) {
            apply(level, pos, all, head, brake);
        } else {
            // Under the curve: coasting is the plan, so the brake from the previous tick has to go
            // now -- an override left on would keep dragging the train and the profile would drift.
            releaseBrakes(pos);
        }
        return snapshot = new Snapshot(Phase.APPROACH, distance, mps, targetMps, brake,
                step, decel(), all.size());
    }

    /**
     * Brake level for a speed above the profile.
     *
     * <p>Proportional to how far over the curve the train is, measured as a fraction of the curve's
     * own speed rather than as an absolute difference: 1 m/s over is a lot at 2 m/s and nothing at
     * 40. The factor of three puts a train at a third over the curve at full brake, which leaves the
     * whole useful range inside 1..15 instead of pinning every correction to one end.
     */
    private static int brakeFor(double speed, double target) {
        if (speed <= target * MARGIN) {
            return 0;
        }
        double excess = (speed - target) / Math.max(target, 0.02);
        int level = (int) Math.round(FULL_BRAKE * Math.min(1.0, excess * 3.0));
        return Math.max(1, Math.min(FULL_BRAKE, level));
    }

    /**
     * Apply one level to the whole rake, refreshed every tick, and cut traction in its cabs.
     *
     * <p>Only the bogey in front is used for the geometry, but the brake goes to every bogey of the
     * same train: SimuRail's override is per bogey, so braking just the head would brake a fraction
     * of the train's weight and the profile would be off by that fraction.
     *
     * <p><b>The traction cut is not optional.</b> A cab that is still pulling while this applies 15
     * of brake is a train being driven into its own brakes: at low brake levels the two cancel out
     * and the train runs past the mark, at high ones the wheels slip or the couplers take the
     * difference. Whoever brakes the train has to be the one who stops the engine, and this marker is
     * the only thing on the track that knows both. The cut is pushed into the cab rather than
     * requested from it because the cab cannot see out of its car (see {@link SableBogeys#cabsIn}).
     */
    private void apply(Level level, BlockPos controller, List<YardScanner.Contact> all,
                       YardScanner.Contact head, int brake) {
        Set<BlockEntity> rake = rakeOf(all, head);
        for (BlockEntity entity : rake) {
            SimuRailBridge.brake(entity, controller, brake);
        }
        braking.removeIf(entity -> {
            if (rake.contains(entity)) {
                return false;
            }
            SimuRailBridge.release(entity, controller);
            return true;
        });
        braking.addAll(rake);

        Set<java.util.UUID> cars = new HashSet<>();
        for (YardScanner.Contact c : all) {
            if (rake.contains(c.entity()) && c.subLevelId() != null) {
                cars.add(c.subLevelId());
            }
        }
        for (java.util.UUID car : cars) {
            for (BlockEntity entity : SableBogeys.cabsIn(level, car)) {
                if (entity instanceof com.echorbit.railwayengineering.blockentity.DriverCabBlockEntity cab) {
                    cab.cutTraction();
                } else if (entity
                        instanceof com.echorbit.railwayengineering.blockentity.TrainGearboxBlockEntity gearbox) {
                    // The gearbox is the traction source whenever one is fitted, so braking a car
                    // without cutting it would be pushing and braking at once - the exact thing this
                    // interlock exists to prevent.
                    gearbox.cutTraction();
                }
            }
        }
    }

    /**
     * The bogeys that belong to the same train as the head: a contiguous run of bogeys along the
     * track, ending at the first gap wider than a rake.
     *
     * <p>Two trains standing on the same track are two runs, and braking the second one because the
     * first arrived would be a bug that only shows up in a yard. Taking the run that contains the
     * head, rather than the longest run, is what keeps the marker on the train it is stopping.
     */
    private static Set<BlockEntity> rakeOf(List<YardScanner.Contact> all, YardScanner.Contact head) {
        List<YardScanner.Contact> sorted = new ArrayList<>(all);
        sorted.sort((a, b) -> Double.compare(a.along(), b.along()));
        int at = sorted.indexOf(head);
        if (at < 0) {
            at = 0;
        }
        int from = at;
        int to = at;
        while (from > 0 && Math.abs(sorted.get(from).along() - sorted.get(from - 1).along()) <= RAKE_GAP) {
            from--;
        }
        while (to < sorted.size() - 1
                && Math.abs(sorted.get(to + 1).along() - sorted.get(to).along()) <= RAKE_GAP) {
            to++;
        }
        Set<BlockEntity> rake = new HashSet<>();
        for (int i = from; i <= to; i++) {
            rake.add(sorted.get(i).entity());
        }
        return rake;
    }

    private void releaseBrakes(BlockPos controller) {
        for (BlockEntity entity : braking) {
            SimuRailBridge.release(entity, controller);
        }
        braking.clear();
    }
}
