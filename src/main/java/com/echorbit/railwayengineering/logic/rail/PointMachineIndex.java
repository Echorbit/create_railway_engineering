package com.echorbit.railwayengineering.logic.rail;

import com.echorbit.railwayengineering.blockentity.PointMachineBlockEntity;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Every point machine in a dimension, so a running train can ask about the railway ahead without
 * walking the world.
 *
 * <p><b>Why a register and not a block scan.</b> A train asks its question every few ticks and the
 * answer has to be cheap: a scan of a thirty-two block radius is thousands of block lookups per
 * tick, per train, and it would be answering about blocks that are almost never machines. The boxes
 * know where they are the moment they are loaded, so they say so once and the question becomes a
 * walk over a handful of positions.
 *
 * <p><b>Held weakly by position, per dimension.</b> A block entity that has been removed takes
 * itself out; one whose chunk unloaded leaves a stale entry, which is filtered on the way past. A
 * stale entry is not a correctness problem - it only costs a distance - and the alternative, a
 * chunk-load hook, is a lot of machinery for a list that is usually shorter than ten.
 *
 * <p><b>The question is asked along the plan, not around the train.</b> {@link #openAhead} samples
 * the route where the train is going to be, not a circle around where it is: a switch forty blocks
 * ahead on a curve is one this train must already be braking for, while a switch ten blocks away on
 * a line it is not on is somebody else's problem.
 */
public final class PointMachineIndex {

    /** How far apart the samples are taken along the plan, in blocks. */
    private static final double STEP = 16.0;

    /** How close a machine must stand to a sample to be the machine that sample is about. */
    private static final double REACH = 10.0;

    /**
     * How far ahead the plan is sampled, in blocks.
     *
     * <p>Set by the braking curve rather than by convenience: at line speed the automatic side needs
     * some three hundred and sixty blocks to stop, and a check that only looked twenty blocks ahead
     * would report "open" for the whole of it and then close the road with no room left. Beyond this
     * the curve is not yet asking for anything, and a switch that far away will be seen next tick.
     */
    private static final double HORIZON = 384.0;

    /** The first sample, far enough out that the train is not asked about the points under it. */
    private static final double FIRST = 8.0;

    private static final Map<ResourceKey<Level>, Map<BlockPos, PointMachineBlockEntity>> BY_LEVEL =
            new ConcurrentHashMap<>();

    private PointMachineIndex() {
    }

    public static void add(Level level, PointMachineBlockEntity machine) {
        BY_LEVEL.computeIfAbsent(level.dimension(), key -> new ConcurrentHashMap<>())
                .put(machine.getBlockPos(), machine);
    }

    public static void remove(Level level, BlockPos pos) {
        Map<BlockPos, PointMachineBlockEntity> machines = BY_LEVEL.get(level.dimension());
        if (machines != null) {
            machines.remove(pos);
        }
    }

    /** How many machines this dimension knows about; for the probe command. */
    public static int size(Level level) {
        Map<BlockPos, PointMachineBlockEntity> machines = BY_LEVEL.get(level.dimension());
        return machines == null ? 0 : machines.size();
    }

    /**
     * Every machine in this dimension, by position, for a panel that draws them all.
     *
     * <p>A copy rather than the live map: a panel iterates it while a machine may be broken
     * elsewhere, and a concurrent map's iterator is not a snapshot.
     */
    public static Map<BlockPos, PointMachineBlockEntity> all(Level level) {
        Map<BlockPos, PointMachineBlockEntity> machines = BY_LEVEL.get(level.dimension());
        if (machines == null || machines.isEmpty()) {
            return Map.of();
        }
        return Map.copyOf(machines);
    }

    /**
     * One machine beside the plan, and the direction the plan runs where it passes.
     *
     * <p>Carried together because the question a caller asks is about the pair: "the machine here,
     * with the train going that way". A route wants it to know which of the switch's roads to hold;
     * a running train wants it to ask whether the rails agree.
     */
    public record Sample(BlockPos pos, double dirX, double dirZ) {
    }

    /**
     * Every machine the plan passes between two mileages, once each, with the plan's direction there.
     *
     * <p>Sampled rather than exhaustive, and the sampling rule lives here so that a route being
     * locked and a train being driven are looking at the same switches: the samples are sixteen
     * blocks apart and each covers ten either side, so no stretch of the route between {@code from}
     * and {@code to} is unasked.
     *
     * <p>The horizon is the caller's, because the two callers want different things from it. A
     * running train cares about the switches it could still stop for, which is the braking curve's
     * reach; a route being granted cares about every switch it will ever pass, because a route that
     * left half its points for later would be a route that hauls up at the first one it could not
     * preset.
     *
     * @param from the mileage to start looking ahead from, in blocks along the plan
     * @param to   the mileage to stop at, in blocks along the plan
     */
    public static List<Sample> onPlan(Level level, AutoPilot pilot, double from, double to) {
        if (level == null || pilot == null || !(to > from)) {
            return List.of();
        }
        Map<BlockPos, PointMachineBlockEntity> machines = BY_LEVEL.get(level.dimension());
        if (machines == null || machines.isEmpty()) {
            return List.of();
        }
        List<Sample> found = new ArrayList<>();
        Set<BlockPos> seen = new HashSet<>();
        for (double ahead = FIRST; ahead <= to - from; ahead += STEP) {
            TrackRoute.Point at = pilot.pointAt(from + ahead);
            if (at == null) {
                // Past the end of the plan: there is no railway ahead to be asked about.
                break;
            }
            double[] dir = pilot.tangent(from + ahead);
            if (dir[0] == 0 && dir[1] == 0) {
                continue;
            }
            for (Map.Entry<BlockPos, PointMachineBlockEntity> entry : machines.entrySet()) {
                BlockPos pos = entry.getKey();
                // A machine whose chunk has unloaded is skipped rather than looked at: asking the
                // level about a block outside the loaded world is how a stray lookup generates a
                // chunk under a running train.
                if (!level.isLoaded(pos)) {
                    continue;
                }
                double dx = pos.getX() + 0.5 - at.x();
                double dz = pos.getZ() + 0.5 - at.z();
                if (dx * dx + dz * dz > REACH * REACH || entry.getValue().isRemoved()) {
                    continue;
                }
                // One entry per machine: a long switch beside a curve can be inside several samples,
                // and the first of them is the one whose direction is measured closest to it.
                if (!seen.add(pos)) {
                    continue;
                }
                found.add(new Sample(pos, dir[0], dir[1]));
            }
        }
        return List.copyOf(found);
    }

    /** Every machine within the braking horizon of a running train. */
    public static List<Sample> onPlan(Level level, AutoPilot pilot, double from) {
        return onPlan(level, pilot, from, from + HORIZON);
    }

    /**
     * Whether every machine along the plan from the train to the horizon agrees with the plan.
     *
     * <p>A machine whose block has been removed since it registered answers "open" - it is not a
     * block any more, and the train is not going to hit it.
     *
     * @param level the level the train is in
     * @param pilot the plan being followed; its mileage and geometry are read, not changed
     * @return false as soon as one machine reports the rails set against the plan
     */
    public static boolean openAhead(Level level, AutoPilot pilot) {
        if (level == null || pilot == null) {
            return true;
        }
        for (Sample sample : onPlan(level, pilot, pilot.along())) {
            if (!level.isLoaded(sample.pos())) {
                continue;
            }
            BlockEntity block = level.getBlockEntity(sample.pos());
            if (!(block instanceof PointMachineBlockEntity machine) || machine.isRemoved()) {
                continue;
            }
            if (!machine.openFor(sample.dirX(), sample.dirZ())) {
                return false;
            }
        }
        return true;
    }
}
