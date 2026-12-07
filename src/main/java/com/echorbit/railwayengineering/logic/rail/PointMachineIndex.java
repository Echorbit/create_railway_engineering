package com.echorbit.railwayengineering.logic.rail;

import com.echorbit.railwayengineering.blockentity.PointMachineBlockEntity;
import com.echorbit.railwayengineering.logic.SimuRailBridge;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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

    /**
     * How close a switch's own rails must run to the plan to be a switch the plan passes through.
     *
     * <p><b>Measured from the switch, not from the box.</b> The earlier rule sampled the plan every
     * sixteen blocks and took every machine within ten of a sample, which made where a machine
     * stands part of the answer - a box eight blocks off the rails was inside one sample's reach and
     * outside the next one's, so the same switch was driven on some approaches and silently skipped
     * on others. The plan runs on the rails and the switch's node is on those rails, so the distance
     * between them is a property of the track. Three blocks is wide enough for the rounding in a
     * node's position and narrow enough that the points of a parallel siding - two and a half to
     * four blocks away in any yard - stay somebody else's.
     */
    private static final double SWITCH_REACH = 3.0;

    /**
     * How far ahead the plan is checked, in blocks.
     *
     * <p>Set by the braking curve rather than by convenience: at line speed the automatic side needs
     * some three hundred and sixty blocks to stop, and a check that only looked twenty blocks ahead
     * would report "open" for the whole of it and then close the road with no room left. Beyond this
     * the curve is not yet asking for anything, and a switch that far away will be seen next tick.
     */
    public static final double HORIZON = 384.0;

    /** How far from the plan a machine is still worth reporting about, for the audit. */
    private static final double AUDIT_REACH = 12.0;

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
     *
     * @param along the mileage at which the switch lies on the plan, blocks
     */
    public record Sample(BlockPos pos, double dirX, double dirZ, double along) {
    }

    /**
     * Every machine the plan passes between two mileages, once each, with the plan's direction there.
     *
     * <p><b>The switch decides whether a machine is on the plan.</b> Each machine is offered to the
     * plan by the position of the points it drives, and the plan's direction is read at that same
     * position. Neither the machine's box nor a sample point a dozen blocks away is allowed a say:
     * the first made a box's placement decide whether its switch was driven at all, and the second
     * decided which road it was driven to from a direction the rails may not have been running in.
     * On a curve of fifteen blocks radius the plan's direction eight blocks out is forty degrees off
     * the direction at the points, which is more than half the angle between two roads of a turnout -
     * the machine would drive the switch the wrong way round and report it clear.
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
        for (Map.Entry<BlockPos, PointMachineBlockEntity> entry : machines.entrySet()) {
            BlockPos pos = entry.getKey();
            // A machine whose chunk has unloaded is skipped rather than looked at: asking the
            // level about a block outside the loaded world is how a stray lookup generates a
            // chunk under a running train.
            if (!level.isLoaded(pos) || entry.getValue().isRemoved()) {
                continue;
            }
            BlockPos point = entry.getValue().switchPos();
            // A machine that cannot see its points has no direction to be asked about. The audit
            // reports it; the plan does not drive it, because there is nothing to drive.
            if (point == null) {
                continue;
            }
            // Every passage, not the nearest one: on a loop a machine stands beside the line twice,
            // and the two passages can want the points opposite ways. Asking only for the nearest
            // fix answered for whichever passage happened to be closer to the train at that moment.
            for (AutoPilot.Fix fix : pilot.locateAll(point.getX() + 0.5, point.getZ() + 0.5,
                    SWITCH_REACH)) {
                if (fix.along() < from || fix.along() > to) {
                    continue;
                }
                found.add(new Sample(pos, fix.dirX(), fix.dirZ(), fix.along()));
            }
        }
        // Ordered by mileage so that "the first machine that disagrees" is the next one the train
        // meets, not whichever the map happened to iterate first.
        found.sort(java.util.Comparator.comparingDouble(Sample::along));
        return List.copyOf(found);
    }

    /** Every machine within the braking horizon of a running train. */
    public static List<Sample> onPlan(Level level, AutoPilot pilot, double from) {
        return onPlan(level, pilot, from, from + HORIZON);
    }

    /**
     * What the machines along the plan are doing, with the first one that disagrees named.
     *
     * <p><b>An answer, and its evidence.</b> "The road is closed" is all a controller can act on,
     * and it is not enough for a person: a train held at a switch that looks set for it is the one
     * failure this mod cannot explain from a lamp, because the lamp says what the machine believes
     * and the train needs what the rails are doing. So the report carries the machine, where it lies
     * on the plan, and the command it was given against the position it reports.
     *
     * @param total  machines the plan passes within the horizon
     * @param against how many of them are set against it
     * @param first  the nearest of those, or null when none is
     * @param firstAhead its distance ahead of the train, in blocks
     * @param firstTarget the road it was told to hold, or -1
     * @param firstActual the road it reports, or -1
     */
    public record Report(int total, int against, BlockPos first, double firstAhead,
                         int firstTarget, int firstActual) {

        /** Nothing in the way. */
        public static final Report OPEN = new Report(0, 0, null, 0, -1, -1);

        public boolean open() {
            return against == 0;
        }
    }

    /**
     * Ask every machine along the plan whether the rails are set for it.
     *
     * <p>A machine whose block has been removed since it registered is not counted - it is not a
     * block any more, and the train is not going to hit it.
     *
     * @param level the level the train is in
     * @param pilot the plan being followed; its mileage and geometry are read, not changed
     */
    public static Report report(Level level, AutoPilot pilot) {
        if (level == null || pilot == null) {
            return Report.OPEN;
        }
        return report(level, onPlan(level, pilot, pilot.along()), pilot.along());
    }

    /**
     * The same answer about a list of machines that has already been gathered.
     *
     * <p>The running train needs the list twice - once for the verdict and once to write down the
     * switches it is about to pass - and gathering it twice would be the same walk of the same
     * machines for the same geometry, four times a second.
     *
     * @param from the mileage the distances ahead are measured from, blocks
     */
    public static Report report(Level level, List<Sample> samples, double from) {
        if (level == null || samples == null) {
            return Report.OPEN;
        }
        int total = 0;
        int against = 0;
        BlockPos first = null;
        double firstAhead = 0;
        int firstTarget = -1;
        int firstActual = -1;
        // One machine is one machine, however many times the plan passes it. A machine the loop
        // meets twice appears twice in the list, and asking about both would mean asking it to hold
        // two roads at once: whichever passage was listed second would be counted against the plan
        // for ever, and the train would be held at a switch that is set for it. The list is ordered
        // by mileage, so the first appearance is the passage being approached now.
        java.util.Set<BlockPos> seen = new java.util.HashSet<>();
        for (Sample sample : samples) {
            if (!seen.add(sample.pos())) {
                continue;
            }
            BlockEntity block = level.getBlockEntity(sample.pos());
            if (!(block instanceof PointMachineBlockEntity machine) || machine.isRemoved()) {
                continue;
            }
            total++;
            if (machine.openFor(sample.dirX(), sample.dirZ())) {
                continue;
            }
            against++;
            if (first == null) {
                first = sample.pos();
                firstAhead = sample.along() - from;
                firstTarget = machine.target();
                firstActual = SimuRailBridge.readSwitchState(level, machine.switchPos());
            }
        }
        return new Report(total, against, first, firstAhead, firstTarget, firstActual);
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
        return report(level, pilot).open();
    }

    /**
     * One machine near the plan, whatever state it is in, for a person or a log.
     *
     * @param ahead distance ahead of the train along the plan, in blocks; negative behind it
     * @param off   how far the machine's box stands from the plan, in blocks
     * @param bound whether the machine has found points it can drive
     */
    public record Audit(BlockPos machine, BlockPos point, double ahead, double off, boolean bound,
                        int target, int actual, boolean open) {
    }

    /**
     * Every machine within reach of the plan, in the order the train meets them.
     *
     * <p><b>Deliberately wider than {@link #onPlan}.</b> That one lists the machines a plan drives,
     * by their points; this one lists the machines a person standing at the railway would see, by
     * their boxes, so that the two failures which look like "the point machine did nothing" can be
     * told apart: a machine whose box is beside the line but which never found its points, and a
     * machine whose points are on the line but which reports a different road than the plan wants.
     */
    public static List<Audit> audit(Level level, AutoPilot pilot, double ahead) {
        if (level == null || pilot == null) {
            return List.of();
        }
        Map<BlockPos, PointMachineBlockEntity> machines = BY_LEVEL.get(level.dimension());
        if (machines == null || machines.isEmpty()) {
            return List.of();
        }
        List<Audit> out = new ArrayList<>();
        for (Map.Entry<BlockPos, PointMachineBlockEntity> entry : machines.entrySet()) {
            BlockPos pos = entry.getKey();
            PointMachineBlockEntity machine = entry.getValue();
            if (!level.isLoaded(pos) || machine.isRemoved()) {
                continue;
            }
            BlockPos point = machine.switchPos();
            // Measured at the points when the machine has found them, and at the box when it has
            // not: the question "which switch is this machine talking about" is only answerable
            // from the points, and the question "is this machine beside my line" is about the box.
            // Taking either alone loses one of the two failures this audit exists to show.
            AutoPilot.Fix atBox = pilot.locate(pos.getX() + 0.5, pos.getZ() + 0.5);
            AutoPilot.Fix atPoint = point == null ? atBox
                    : pilot.locate(point.getX() + 0.5, point.getZ() + 0.5);
            AutoPilot.Fix shown = point == null ? atBox : atPoint;
            if (Math.min(atBox.off(), atPoint.off()) > AUDIT_REACH) {
                continue;
            }
            double at = shown.along() - pilot.along();
            if (at < -8 || at > ahead) {
                continue;
            }
            int target = machine.target();
            int actual = point == null ? -1 : SimuRailBridge.readSwitchState(level, point);
            // Whether the rails are set for the plan where this machine's own geometry projects
            // onto it. Not report(): that one only asks about switches a plan has already decided
            // are its own, and the whole point of the audit is the ones it has not.
            boolean open = point != null && machine.openFor(shown.dirX(), shown.dirZ());
            out.add(new Audit(pos, point, at, shown.off(), machine.bound(), target, actual, open));
        }
        out.sort(java.util.Comparator.comparingDouble(Audit::ahead));
        return List.copyOf(out);
    }
}
