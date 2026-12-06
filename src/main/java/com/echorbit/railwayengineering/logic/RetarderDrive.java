package com.echorbit.railwayengineering.logic;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * The driving core of a retarder: scan nearby physical bogeys, apply or release a brake override
 * according to the critical speed, and keep the cap-pressed timer.
 *
 * <p>Trackside pots and track-mounted pots share this logic; only the blockstate presentation
 * differs. Each holds its own instance and they do not affect one another.
 *
 * <p>Three constraints apply to the SimuRail interface, details in {@link SimuRailBridge}: the brake
 * override is timestamped and must be refreshed every tick; brake and strength multiply; the speed
 * unit has to be confirmed in the field.
 */
public final class RetarderDrive {
    /** Critical speed steps in blocks per tick. The first three cover normal speed control, the fourth the shunting limit. */
    public static final double[] POT_CRITICAL_STEPS = {0.05, 0.0555, 0.0625, 0.07};
    /** Index of the default step. */
    public static final int POT_DEFAULT_STEP = 2;

    /** Brake level applied to the wheels. Chosen so a single block slows like a speed limiter, not a brake. */
    public static final int STRENGTH = 5;
    /** Action range: no braking once the along-track offset exceeds this. */
    public static final double BRAKE_ZONE = 0.9;
    /** Cap-press detection range, slightly wider than the action range so the animation does not flicker on block borders. */
    public static final double PRESS_ZONE = 1.0;
    /** Ticks the cap stays pressed after a wheel has left. */
    public static final int PRESS_HOLD = 5;
    /** Scan period (ticks) on an empty yard. Once a train is seen it switches to every tick, otherwise the brake override would expire. */
    public static final int IDLE_PERIOD = 4;

    /** Scan range along the track (blocks). */
    public static final int SCAN_ALONG = 1;
    /** Scan range laterally (blocks), slightly more than half the track width, allowing a little bogey sway. */
    public static final double SCAN_LATERAL = 1.3;
    /** Lateral limit for a wheel still being on the track (blocks). */
    private static final double ON_TRACK_LATERAL = 1.5;
    /** Lateral limit required for braking (blocks), a little stricter than cap-press detection. */
    private static final double BRAKE_LATERAL = 1.2;

    /** One tick's result: whether braking is active and whether the caps are pressed. */
    public record State(boolean braking, boolean pressed) {
    }

    private final Set<BlockEntity> braking = new HashSet<>();
    private int criticalStep = POT_DEFAULT_STEP;
    private int pressTicks;
    private boolean warm;
    /** The bogey that last passed over the caps; the panel reads the style and axle load from it. */
    private BlockEntity lastBogey;

    /** SimuRail speed unit factor: 20 means blocks per second, 1 means blocks per tick. Confirmed in the field by {@link #unitFactor}. */
    private static double factor = 20.0;
    private static boolean calibrated;

    /** Critical speed of the current step (blocks per tick). */
    public double criticalSpeed() {
        return POT_CRITICAL_STEPS[criticalStep];
    }

    public int criticalStep() {
        return criticalStep;
    }

    public void setCriticalStep(int step) {
        criticalStep = step >= 0 && step < POT_CRITICAL_STEPS.length ? step : POT_DEFAULT_STEP;
    }

    /** Advance to the next step, returning the new critical speed (blocks per tick). */
    public double cycleCritical() {
        criticalStep = (criticalStep + 1) % POT_CRITICAL_STEPS.length;
        return criticalSpeed();
    }

    public int pressTicks() {
        return pressTicks;
    }

    /** The bogey that last passed over the caps, or null when no train has passed. */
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
     * Run one tick.
     *
     * @param pos  device position, used as the scan centre and as the brake override controller
     * @param axis track heading (single axis)
     */
    public State tick(Level level, BlockPos pos, Direction axis) {
        return tick(level, pos, axis.getStepX(), axis.getStepZ());
    }

    /**
     * Run one tick with the track heading as a vector (so level 45-degree diagonals work).
     *
     * @param ax,az heading components, not required to be normalised (the scanner normalises them)
     */
    public State tick(Level level, BlockPos pos, double ax, double az) {
        return tick(level, pos, ax, az, true);
    }

    /**
     * Same, with an on/off gate.
     *
     * <p>{@code enabled = false} is the whole of "no redstone signal": no force is computed and any
     * override applied on the previous tick is released in the same tick, so a lever that is
     * switched off never leaves a ghost brake behind. The gate is passed in rather than stored,
     * which means the caller can read it from the blockstate every tick and there is no state to
     * fall out of sync.
     */
    public State tick(Level level, BlockPos pos, double ax, double az, boolean enabled) {
        if (level.isClientSide) {
            return new State(false, pressTicks > 0);
        }
        if (!enabled) {
            releaseAll(pos);
            pressTicks = 0;
            warm = false;
            return new State(false, false);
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
                // Remember "the bogey that just passed" so the goggles panel can report style and axle load
                lastBogey = c.entity();
            }
            // Only brake while a wheel is actually over the cap: the cap's stroke is short, so it
            // releases as soon as the train has passed. Braking across the whole approach would turn
            // speed control into a continuous drag.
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

        // Whether the train has left or slowed below the critical speed, the override must be
        // released, otherwise a ghost brake is left behind in SimuRail.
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

    /** Prefer the linear speed SimuRail computed itself; fall back to world-position sampling only when unreadable. */
    public static double speedOf(Level level, YardScanner.Contact c) {
        double raw = SimuRailBridge.speedRaw(c.entity());
        if (Double.isNaN(raw)) {
            return YardScanner.speed(level, c);
        }
        return raw / unitFactor(raw, YardScanner.speed(level, c));
    }

    /**
     * Whether SimuRail's {@code getMovementSpeed()} is blocks per second or blocks per tick can only
     * be settled by comparison in the field: a speed sampled from world positions is always blocks
     * per tick.
     *
     * <p>Compare the two once: a ratio near 20 means blocks per second, near 1 means blocks per tick.
     * That way a version that changes its physics step will not suddenly make the retarder "never
     * brake" or "brake every train to a stop". Stationary trains do not take part in the comparison.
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

    /** The factor currently in use, for probe only. */
    public static double factor() {
        return factor;
    }

    public static boolean calibrated() {
        return calibrated;
    }

    /**
     * Blocks per tick to metres per second, the speed unit Create: Aeronautics prints.
     *
     * <p>One block is one metre and a tick is a twentieth of a second, so this is the same ×20 that
     * Simulated's velocity sensor applies before appending " m/s" (checked in
     * {@code VelocitySensorBlockEntity#getGlobalVelocity}). Deliberately not km/h: a player
     * comparing this readout with an aircraft's velocity sensor should see the same number in the
     * same unit, not the same speed in two units.
     */
    public static double blocksPerTickToMps(double bpt) {
        return bpt * 20.0;
    }

    /** Release every override when the block is broken or replaced. */
    public void releaseAll(BlockPos controller) {
        for (BlockEntity entity : braking) {
            SimuRailBridge.release(entity, controller);
        }
        braking.clear();
    }
}
