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

    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    /** Last game time each machine was told about, so a stuck throat writes one line a second. */
    private static final Map<BlockPos, Long> TOLD_SEAT = new ConcurrentHashMap<>();

    /**
     * How close a switch's own rails must run to the plan to be a switch the plan passes through.
     *
     * <p><b>Measured from the switch's rails, not from its box.</b> The earlier rule sampled the plan
     * every sixteen blocks and took every machine within ten of a sample, which made where a machine
     * stands part of the answer - a box eight blocks off the rails was inside one sample's reach and
     * outside the next one's, so the same switch was driven on some approaches and silently skipped
     * on others. Three blocks is wide enough for the rounding in a node's position and narrow enough
     * that the points of a parallel siding - two and a half to four blocks away in any yard - stay
     * somebody else's.
     *
     * <p><b>Six rather than three, because three was measuring the wrong thing.</b> The projection
     * used the switch's block, and a turnout's block is a box beside the sleepers: on a working
     * railway that put the switch four blocks off its own plan, outside the reach, so every machine
     * reported as "nothing here" and the controller drove no points at all. The rails are what the
     * plan runs on (see {@link #railPoint}), so the distance is now the track's own and three would
     * do; six is kept as slack for a node whose exact position cannot be read and for a plan drawn
     * from a coarser graph.
     */
    private static final double SWITCH_REACH = 6.0;

    /**
     * How far ahead the plan is checked, in blocks.
     *
     * <p>Set by the braking curve rather than by convenience: at line speed the automatic side needs
     * some three hundred and sixty blocks to stop, and a check that only looked twenty blocks ahead
     * would report "open" for the whole of it and then close the road with no room left. Beyond this
     * the curve is not yet asking for anything, and a switch that far away will be seen next tick.
     */
    public static final double HORIZON = 384.0;

    /**
     * How far past the front a turnout may stand and still be counted as one the train still has to
     * cross, in blocks.
     *
     * <p>Half a block: the mileage at which a bogey's axle reaches the gap, give or take the rounding
     * of a plan's sampling. Beyond it the points cannot be thrown in time to matter, and the only
     * thing a closed road achieves is stopping the train on top of the turnout.
     */
    private static final double PASSED_GAP = 0.5;

    /** How far behind the train a machine is still described, so one just passed is not lost. */
    private static final double BEHIND = 32.0;

    /** How far apart the chunk walk samples the plan. Half a chunk, so no chunk is missed. */
    private static final double CHUNK_STEP = 8.0;

    /**
     * How far a switch's rails may sit above or below the wheels and still be a turnout on this plan.
     *
     * <p>The sweep reads whole chunks, so a switch on a bridge overhead or in a tunnel underneath
     * projects onto the plan at almost no horizontal distance. Without a height band those would be
     * reported as turnouts on the plan that nobody drives, and the train would be held for a railway
     * it is not on. Generous enough for a gradient over the horizon, tight enough to exclude the
     * storey above.
     */
    private static final double TURNOUT_BAND = 8.0;

    /** How far a switch's rails may run from the plan and still be a turnout the plan passes. */
    private static final double TURNOUT_REACH = 2.5;

    /**
     * One turnout the plan runs through, and whether any machine drives it.
     *
     * @param point the switch block itself, on the rails
     * @param along where the plan reaches it, in blocks from the start
     * @param driven whether some machine has bound itself to this switch
     */
    public record Turnout(BlockPos point, double along, boolean driven) {
    }

    /**
     * Every turnout the plan passes, found in the graph's throats inside the plan's chunks.
     *
     * <p><b>The question nobody was asking.</b> A plan that runs through a turnout with no machine
     * on it looks, from a moving train, exactly like a plan that runs through one with a machine
     * that agrees: the road reports open, the controller drives nothing, and the train takes
     * whichever road the points happen to be lying in. That is the failure this exists to name -
     * not "no machines here" but "three turnouts here, none of them driven".
     *
     * <p><b>The height is the train's, in the world.</b> A plan is a line on the ground and carries
     * no height at all, so the band to sweep has to come from somewhere else - and the caller used
     * to hand in the unit's own block position. On a physicalised rake that is a Sable sub-level
     * plot coordinate: the unit sits at y=129 in a plot while the railway it stands on is at y=-48
     * in the world. The sweep then looked nine blocks above nothing and reported "0 turnouts on the
     * plan" for a plan that runs straight through one - a diagnostic that was wrong, not a railway
     * that was empty. The caller now passes where the wheels actually are.
     *
     * <p><b>Enumerated from the graph, not from blocks.</b> A throat is a node; it is there whether
     * or not a switch block or a machine has been placed next to it, and the rails that matter are
     * the three edges leaving it. Counting block entities instead answered "is there a switch-shaped
     * block here", which had two faults: a machine's own box is a box, so a turnout it drives was
     * only visible once something had been placed; and a SimuRail switch left over from an earlier
     * layout counted as a turnout nobody drives, which refused runs over rails that were already
     * covered. The chunk set below is only a screen - it keeps the answer to the nodes the plan
     * could possibly pass, without a projection per node in the world.
     */
    public static List<Turnout> turnouts(Level level, AutoPilot pilot, double y, double from,
                                         double to) {
        if (level == null || pilot == null || !(to > from)) {
            return List.of();
        }
        java.util.Set<Long> chunks = new java.util.HashSet<>();
        for (double at = from; at <= to; at += CHUNK_STEP) {
            TrackRoute.Point point = pilot.pointAt(Math.min(at, to));
            if (point == null) {
                break;
            }
            int cx = net.minecraft.core.SectionPos.blockToSectionCoord((int) Math.floor(point.x()));
            int cz = net.minecraft.core.SectionPos.blockToSectionCoord((int) Math.floor(point.z()));
            // The switch block may sit in a chunk the plan only clips, or in the one next door. Half
            // a chunk of step can land between two chunks that both matter, so the ring is included
            // rather than relying on the step to be lucky.
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    chunks.add(net.minecraft.world.level.ChunkPos.asLong(cx + dx, cz + dz));
                }
            }
        }
        java.util.Set<BlockPos> driven = new java.util.HashSet<>();
        Map<BlockPos, PointMachineBlockEntity> known = BY_LEVEL.get(level.dimension());
        if (known != null) {
            for (PointMachineBlockEntity machine : known.values()) {
                if (machine.switchPos() != null) {
                    driven.add(machine.switchPos());
                }
            }
        }
        for (PointMachineBlockEntity machine : besidePlan(level, pilot, from, to)) {
            if (machine.switchPos() != null) {
                driven.add(machine.switchPos());
            }
        }
        List<Turnout> out = new ArrayList<>();
        // <b>Turnouts come from the graph, not from a block standing beside them.</b> A throat is a
        // node of the track graph and exists whether or not anything has been placed next to it;
        // asking the chunks for block entities answered a different question - "is there a
        // switch-shaped block here" - and after SimuRail stopped steering trains that block is a lamp,
        // not a turnout anyone has to drive. Worse, the blocks it found were counted as turnouts
        // nobody drives, so a layout still carrying SimuRail switches was refused for good:
        // "turnouts on the plan with no machine" over rails that were already covered.
        for (Turnouts.Seat seat : Turnouts.throatsIn(level, chunks)) {
            BlockPos pos = Turnouts.anchorOf(seat);
            if (pos == null || !level.isLoaded(pos)
                    || Math.abs(pos.getY() - y) > TURNOUT_BAND) {
                continue;
            }
            // <b>A crossing is not a turnout nobody drives.</b> A four-way node has no road that
            // carries on to a single-track side, so there is no blade position a plan could need
            // held - and counting it as a turnout without a machine held every train that ran over
            // one at a signal failure. A machine placed on a crossing on purpose still binds and
            // steers it; it is only this count that does not ask for one.
            if (!Turnouts.isTurnout(seat)) {
                continue;
            }
            // The whole stretch of track the turnout joins, not one point of it. A switch stands
            // at the middle of an edge whose length is not fixed, and on a long or sharply
            // curved edge the middle can stand well off a plan that only touches the rails at
            // one end. Measured at the middle alone, such a turnout was "not on this plan" -
            // while the sweep in the other method, reading an end, found it and said it was
            // driven. The two answers have to be one answer: it is the same question.
            double[] rail = trackOnPlan(level, pilot, pos, from, to);
            if (rail == null) {
                continue;
            }
            out.add(new Turnout(pos, rail[1], driven.contains(pos)));
        }
        out.sort(java.util.Comparator.comparingDouble(Turnout::along));
        return List.copyOf(out);
    }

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
     * Which machine drives a switch, when more than one box is bound to it.
     *
     * <p><b>One switch, one driver.</b> A box copied by a blueprint arrives carrying the original's
     * switch position, and a box a player pointed at a turnout and then walked away from keeps it
     * too. Both boxes then hold a latched road of their own and both write it on their own timer:
     * the points are rewritten every few ticks, and a train crossing them sends its first bogey down
     * one road and its second down the other - the cars are pulled apart at the coupler. Nothing in
     * either box's own state shows this: each reads back the road it wrote, sometimes.
     *
     * <p>So ownership is decided, not assumed. The nearest box owns the points; ties go to the lower
     * position so that the answer is the same on every tick. A box that is not the owner is still a
     * machine on the panel - it simply has no business writing somebody else's points.
     *
     * @param point the switch's block, as the machine recorded it
     * @param self  the machine asking
     * @return the owning machine, which is {@code self} when it is the only one bound to the points
     */
    public static PointMachineBlockEntity owner(Level level, BlockPos point,
                                                PointMachineBlockEntity self) {
        if (level == null || point == null) {
            return self;
        }
        Map<BlockPos, PointMachineBlockEntity> machines = BY_LEVEL.get(level.dimension());
        if (machines == null || machines.size() <= 1) {
            return self;
        }
        PointMachineBlockEntity best = null;
        double bestGap = Double.MAX_VALUE;
        for (PointMachineBlockEntity machine : machines.values()) {
            if (machine == null || machine.isRemoved() || !point.equals(machine.switchPos())) {
                continue;
            }
            BlockPos at = machine.getBlockPos();
            double gap = at.distSqr(point);
            if (best == null || gap < bestGap
                    || (gap == bestGap && at.compareTo(best.getBlockPos()) < 0)) {
                best = machine;
                bestGap = gap;
            }
        }
        return best == null ? self : best;
    }

    /**
     * Put this machine back in the register if it is not there.
     *
     * <p><b>Announcing once is not enough.</b> A machine registers from {@code onLoad}, and that
     * hook is the one moment the block entity may still be told "no level yet" - the answer is a
     * silent {@code return}, and a machine that missed it never appears in any answer for the rest
     * of the session. The symptom is indistinguishable from having no machines at all: a plan that
     * passes a turnout reports no machine beside it, drives nothing, and the train takes whichever
     * road the points were left lying in. Re-asking from the machine's own loop costs one map
     * lookup and makes the register self-healing.
     */
    public static void reassert(Level level, PointMachineBlockEntity machine) {
        if (level == null || machine == null) {
            return;
        }
        Map<BlockPos, PointMachineBlockEntity> machines =
                BY_LEVEL.computeIfAbsent(level.dimension(), key -> new ConcurrentHashMap<>());
        BlockPos pos = machine.getBlockPos();
        if (machines.get(pos) != machine) {
            machines.put(pos.immutable(), machine);
        }
    }

    /**
     * Every machine standing beside the plan, read out of the loaded chunks instead of the register.
     *
     * <p><b>A second opinion that cannot be wrong about what exists.</b> The register holds what
     * machines said about themselves, and every failure of that announcement makes a machine
     * invisible to a running train with no other trace. Walking the chunks the plan runs through and
     * asking them what they hold is slower, and it is the only way to tell "there is no machine
     * here" from "there is a machine here and it never reported". Used by diagnostics, not by the
     * per-tick control loop.
     */
    public static List<PointMachineBlockEntity> besidePlan(Level level, AutoPilot pilot,
                                                           double from, double to) {
        if (level == null || pilot == null || !(to > from)) {
            return List.of();
        }
        List<PointMachineBlockEntity> out = new ArrayList<>();
        java.util.Set<Long> chunks = new java.util.HashSet<>();
        java.util.Set<BlockPos> seen = new java.util.HashSet<>();
        // Eight blocks is half a chunk: stepping that far can skip the corner of a chunk the plan
        // only clips, and stepping shorter would visit the same chunk several times.
        for (double at = from; at <= to; at += CHUNK_STEP) {
            TrackRoute.Point point = pilot.pointAt(Math.min(at, to));
            if (point == null) {
                break;
            }
            int cx = net.minecraft.core.SectionPos.blockToSectionCoord((int) Math.floor(point.x()));
            int cz = net.minecraft.core.SectionPos.blockToSectionCoord((int) Math.floor(point.z()));
            if (!chunks.add(net.minecraft.world.level.ChunkPos.asLong(cx, cz))) {
                continue;
            }
            if (!level.hasChunk(cx, cz)) {
                continue;
            }
            net.minecraft.world.level.chunk.LevelChunk chunk = level.getChunk(cx, cz);
            for (BlockEntity block : chunk.getBlockEntities().values()) {
                if (!(block instanceof PointMachineBlockEntity machine) || machine.isRemoved()) {
                    continue;
                }
                if (seen.add(machine.getBlockPos())) {
                    out.add(machine);
                }
            }
        }
        return List.copyOf(out);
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
            double[] rail = railPoint(level, pilot, point);
            double railX = rail[0];
            double railZ = rail[1];
            // Every passage, not the nearest one: on a loop a machine stands beside the line twice,
            // and the two passages can want the points opposite ways. Asking only for the nearest
            // fix answered for whichever passage happened to be closer to the train at that moment.
            for (AutoPilot.Fix fix : pilot.locateAll(railX, railZ, SWITCH_REACH)) {
                if (fix.along() < from || fix.along() > to) {
                    continue;
                }
                // <b>Near the plan is not on the plan.</b> The search radius has to be wide, because
                // a switch's rails are read from its edge and an edge end can stand a few blocks
                // from the turnout's own block; the acceptance radius must not be. A turnout nine
                // blocks behind the start of the plan projects onto the plan's first point, and so
                // arrives here with a mileage of zero - the same mileage as a turnout under the
                // train. That is how a switch on a parallel siding, whose best projection was the
                // end of the line, was counted as the next switch ahead at every step of a run.
                // The reach used by {@link #switchOnPlan} is the same question asked later; asking
                // it here keeps the two from disagreeing about which switches the plan has.
                if (fix.off() > TURNOUT_REACH) {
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
     * How far a switch's road end may stand from the plan and still be the road the plan takes.
     *
     * <p><b>Tight on purpose, because the test is now a real one.</b> A road's far end is a
     * {@code TrackNodeLocation} and the plan is composed from those same nodes, so the road the plan
     * runs along projects at a distance of roughly zero - the only slack needed is the rounding in a
     * node's stored position. A block and a half is several times that slack, and it is far short of
     * the six to twelve degrees between a turnout's roads, which at twenty blocks is two to four
     * blocks. So the right road passes and a wrong one cannot.
     */
    private static final double ROAD_REACH = 1.5;

    /**
     * How far a road's far end may stand from the plan and still be the road the plan takes.
     *
     * <p>One block rather than a fraction, because the two ends of the measurement round differently:
     * the graph keeps an exact node position, while a plan point built from the same node may have
     * been reduced to its block corner - a difference of up to half a block on each axis, which the
     * diagonal turns into about 0.7. A road the plan does not take is off the line by more than that
     * on any edge long enough to hold a switch, and the margin below is what separates the two when
     * it is not.
     */
    private static final double ROAD_ON_LINE = 1.0;

    /**
     * How much nearer one road's far end has to be than the next one's before it is believed.
     *
     * <p>On a short edge the two branches of a turnout leave at a small angle and their far ends can
     * both sit close to the line. Below this margin the measurement cannot tell them apart, and the
     * answer is "no road" - a machine that does nothing and says so, rather than one that throws the
     * points at whichever branch happened to round smaller.
     */
    private static final double ROAD_MARGIN = 0.35;

    /**
     * How far off the plan's own direction a road may leave and still be the road the plan takes.
     *
     * <p>Four degrees, against a branch angle of six to twelve. The plan stays on the road it takes,
     * so a correct road is a fraction of a degree out - what is left is the node's rounding and the
     * plan's own sampling. A branch that is not taken leaves at the turnout's angle, which no
     * rounding produces.
     */
    private static final double ROAD_ANGLE_SURE = 4.0;

    /**
     * How much sharper one road's angle has to be than the next one's before it is believed.
     *
     * <p>The two branches of a short turnout can be four degrees apart in this measurement, and
     * between them there is nothing to choose from. Three degrees leaves that case unanswered rather
     * than answered wrongly, which is the whole point of measuring angles at all.
     */
    private static final double ROAD_ANGLE_MARGIN = 3.0;

    /**
     * The switch's three roads as three characters, marking the ones the plan actually walks.
     *
     * <p>Diagnosis only: {@code S-L} reads "the plan leaves this turnout on its left-hand road",
     * {@code ---} reads "not one of this switch's roads is in the plan", which is the shape of a
     * turnout the plan passes beside rather than through, and {@code ?} means the graph could not be
     * read at all. This is the one number that says whether the controller and the rails agree about
     * which piece of track the train is on.
     */
    public static String roadsOnPath(Level level, BlockPos point, AutoPilot pilot) {
        if (level == null || point == null || pilot == null) {
            return "?";
        }
        long[] roads = SimuRailBridge.exitEdges(level, point);
        if (roads == null) {
            return "?";
        }
        java.util.List<Long> path = pilot.planPath();
        StringBuilder text = new StringBuilder(roads.length);
        for (int road = 0; road < roads.length; road++) {
            boolean on = roads[road] != 0L && !path.isEmpty() && path.contains(roads[road]);
            // <b>As many slots as the throat has roads.</b> A station throat has four or five, and
            // indexing a three-letter string here threw inside the run record's own header - the
            // one line that was meant to say which machines the plan drives, replaced by
            // "(unreadable)". Roads past the named three are printed by number, the same way the
            // panel and the saved target already number them.
            text.append(on ? roadLetter(road) : '-');
        }
        return text.toString();
    }

    /** The one-character name of a road in a diagnostic string: S, L, R, then 3, 4, ... */
    private static String roadLetter(int road) {
        return road < 3 ? String.valueOf("SLR".charAt(road)) : String.valueOf(road);
    }

    /**
     * Which road the plan walks, read from the plan's own chain of track pieces.
     *
     * <p><b>Membership, not measurement.</b> The three roads of a turnout are three pieces of track
     * and the plan names the pieces it walks, so "does the plan take this road" is a lookup. This is
     * exactly the test SimuRail itself makes when it picks an edge - it compares the exit node with
     * the nodes it can reach - which is why agreeing with it here means agreeing with what the train
     * will actually do, rather than with what the line looks like from a distance.
     *
     * @param at mileage of the passage being asked about, used only when the plan walks two of this
     *           switch's roads - a loop that meets the turnout twice and takes a different road each
     *           time; the two passages are far apart on the plan and the nearer end wins
     * @return the road index, or -1 when no road of this switch is in the plan (which means this is
     *         not the switch the plan crosses, or the route was decoded without its chain) or when
     *         two roads are in it and the mileages cannot separate them
     */
    public static int roadByPath(Level level, BlockPos point, AutoPilot pilot, double at) {
        if (level == null || point == null || pilot == null) {
            return -1;
        }
        java.util.List<Long> path = pilot.planPath();
        if (path.isEmpty()) {
            return -1;
        }
        long[] roads = SimuRailBridge.exitEdges(level, point);
        if (roads == null) {
            return -1;
        }
        int found = -1;
        int count = 0;
        for (int road = 0; road < roads.length; road++) {
            if (roads[road] != 0L && path.contains(roads[road])) {
                found = road;
                count++;
            }
        }
        if (count < 1) {
            return -1;
        }
        // <b>Two roads in the plan is not an ambiguity, and the stem is the reason.</b> A plan that
        // runs through a turnout names the piece it arrives on and the piece it leaves by, so two of
        // the three are always in the chain: the stem and one branch. Picking between them by where
        // their far ends project on the plan compares two numbers of about the same size - both ends
        // stand roughly half an edge either side of the throat - and it did not hold: the record of
        // 23:45 shows the same machine commanded "left" with the train 32 blocks away and "straight"
        // at 16, the two ends trading places as the samples moved.
        //
        // <b>Direction separates them by half a turn.</b> The road the plan <i>leaves</i> by points
        // the way the plan is going; the road it arrived on points the other way. That is not a
        // four-degree measurement - it is a hundred and eighty degrees, and no rounding of a stored
        // node can close it.
        double[][] ends = SimuRailBridge.exitPoints(level, point);
        double[] centre = SimuRailBridge.switchCentre(level, point);
        if (ends == null || centre == null) {
            return -1;
        }
        double[] here = pilot.tangent(at);
        double planLength = Math.sqrt(here[0] * here[0] + here[1] * here[1]);
        if (planLength < 1e-6) {
            return -1;
        }
        if (count == 1) {
            // <b>One matching road is an answer only when it leaves the way the plan travels.</b>
            // While the graph is being rebuilt a path key can match the edge the train arrives on
            // and nothing else. That edge is the stem read backwards, and returning its slot is how
            // a four-road throat was handed road 2 - the straight branch - as "the road the plan
            // takes" five blocks before the wheels reached it. A road pointing against the plan's
            // direction is the arrival, not the departure, so this refuses to name one.
            double[] end = found >= 0 && found < ends.length ? ends[found] : null;
            if (end == null) {
                return -1;
            }
            double dx = end[0] - centre[0];
            double dz = end[1] - centre[1];
            double length = Math.sqrt(dx * dx + dz * dz);
            if (length < 1e-6) {
                return -1;
            }
            return (dx * here[0] + dz * here[1]) / (length * planLength) > 0 ? found : -1;
        }
        int best = -1;
        double bestDot = -Double.MAX_VALUE;
        for (int road = 0; road < roads.length; road++) {
            // <b>A road with no recorded far end is a road this reading cannot judge, not a fault.</b>
            // The keys and the ends are read from the same switch, but a switch that has just been
            // rebuilt can answer with a road whose end it has not resolved yet. Indexing past the
            // shorter of the two arrays threw out of the ATC's tick and stopped the server; skipping
            // leaves that road out of the comparison, which is what an unread road means.
            double[] end = road < ends.length ? ends[road] : null;
            if (roads[road] == 0L || !path.contains(roads[road]) || end == null) {
                continue;
            }
            double dx = end[0] - centre[0];
            double dz = end[1] - centre[1];
            double length = Math.sqrt(dx * dx + dz * dz);
            if (length < 1e-6) {
                continue;
            }
            double dot = (dx * here[0] + dz * here[1]) / (length * planLength);
            if (dot > bestDot) {
                bestDot = dot;
                best = road;
            }
        }
        return best;
    }

    /**
     * How far a reading behind the passage is pushed away, in blocks, when two roads tie.
     *
     * <p>One block: the two far ends of a turnout differ from the passage by about the same distance
     * on either side, so anything at all breaks the tie - and a whole block is unmistakably in
     * favour of the end the plan walks away on, without being able to overturn a genuine lead.
     */
    private static final double BEHIND_BIAS = 1.0;

    /**
     * Which of a switch's three roads the plan runs through where the train meets the switch, or -1
     * when the plan runs through none of them, or through two of them so nearly alike that telling
     * them apart would be a guess.
     *
     * <p><b>What the switch itself means by a road.</b> SimuRail's {@code selectTarget} is handed the
     * edges leaving a node and answers with the one whose far node equals {@code getCurrentExit()},
     * which is the node held in {@code straightExit}, {@code leftExit} or {@code rightExit} for the
     * latched state. So a road is a <i>node</i>, all three of them lie ahead of the turnout, and the
     * question this method answers is which of those three nodes the plan is about to run through.
     *
     * <p><b>Measured as the distance from that node to the line, not as a mileage.</b> The plan is
     * built from the same nodes the roads end at, so the road the train takes has its far end
     * <i>on</i> the plan - a distance of about zero, with only the rounding in a stored node to
     * allow for. A road the plan does not take ends somewhere else, and stands off the line by
     * however far the branch has opened out over the edge: about a block on an eight-block edge at a
     * twelve degree branch, less on a short edge.
     *
     * <p><b>Why not the mileage that used to decide this.</b> Comparing each far end's mileage with
     * the switch's own answered "which far end projects nearest the switch", and on a short edge the
     * two branches of a turnout both project within a block of it: the right-hand road's end could
     * project nearer than the left-hand one the plan actually takes, and the machine was commanded
     * to the right-hand road. On a turnout that has only straight and left laid, the write is then
     * refused by {@code validateState} and the points stay where they were - the field report of
     * "locked: right, points: straight" that never changes, with a plan drawn through the left-hand
     * road.
     *
     * <p><b>And an answer that is not sure is no answer.</b> Two far ends within {@link #ROAD_MARGIN}
     * of each other cannot be told apart by this measurement, and picking the nearer one would be
     * guessing with a train. The machine is then told nothing, and the run stops at the turnout
     * rather than taking a branch nobody chose.
     *
     * @param point the switch block
     * @param at    mileage where the plan passes this switch; a loop meets a switch twice and the
     *              two passages can take different roads, so the road is chosen for the passage
     *              asked about rather than for whichever happens to be nearer
     */
    public static int roadOnPlan(Level level, BlockPos point, AutoPilot pilot, double at) {
        if (level == null || point == null || pilot == null) {
            return -1;
        }
        // <b>A switch that is not taking part cannot be told a road.</b> SimuRail substitutes its
        // answer into a train's choice of edge only for an edge point whose roads were resolved -
        // `TravellingPoint` filters on `isActive()`, and that flag is false whenever `updateExits`
        // gave up. Writing a road to such a switch changes its latch, its lamp and this mod's own
        // verdict, and changes nothing about where the train goes: it takes Create's default road
        // and leaves the plan.
        //
        // <b>But "not consulted" has a definite meaning, and it is not "unknown".</b> Create's
        // default is the straightest edge leaving the node, which on a turnout is the straight road
        // - so a switch that stands straight and is asked for the straight road is one the train
        // will take exactly as planned, with or without SimuRail's help. Refusing that case held
        // trains at their starting signal for a turnout they were about to cross correctly. What is
        // still refused is the case this layer exists for: an inert switch at points set for a
        // branch, which the train will not take.
        boolean active = SimuRailBridge.switchActive(level, point);
        double[][] ends = SimuRailBridge.exitPoints(level, point);
        // <b>The plan has to run over the points themselves.</b> A switch's three roads all leave
        // from its own position, so if the plan is not there it is not taking any of them - however
        // close one of the far ends happens to pass. Without this test a turnout on a siding seven
        // blocks off the line answered with the road whose far end rejoined the line, the machine
        // was commanded to that road, and the run closed its own road and stopped for a switch it
        // was never going to cross. That was the six-second hold in the record.
        if (!switchOnPlan(level, point, pilot)) {
            return -1;
        }
        // <b>The answer the plan already knows.</b> Each of the three roads is a piece of track, and
        // the plan is a list of the pieces it walks. Asking whether that piece is in that list needs
        // no distance, no angle and no threshold: a curve that diverges by four degrees is still a
        // different piece of track, while a far end rounded to a whole block is not a different
        // place. Every earlier version of this method measured the picture instead, and on a gentle
        // turnout beside a long edge the picture is genuinely ambiguous - the run of 00:25 was sent
        // through a curve with its points latched, its lamp green and every check in this mod
        // agreeing, because the measurement preferred the road that went straight.
        //
        // A plan that uses this switch twice may walk two of the roads, and then the list cannot
        // choose between them; the mileage of the passage can, and the code below does that.
        int byPath = roadByPath(level, point, pilot, at);
        if (byPath >= 0) {
            return inertAllows(level, point, active, byPath);
        }
        // <b>A plan that carries its chain is not guessed at.</b> Membership is the answer; when the
        // chain names none of the three roads, the honest answer is "no road", not "the road that
        // happens to pass nearest". The measurement below is kept for the one case it was written
        // for - a plan decoded without a chain - and it is the case the field run found: the run of
        // 01:29 had a plan that walks the right-hand road, and the geometry preferred the straight
        // one, because the other track runs within a block of the line and the distance to it is as
        // small as the distance to the road the plan takes. The route then wrote "straight" while
        // the same run's own record printed {@code path=--R}, and the machine put the points where
        // it was told: the train took the branch against its plan while every lamp was green.
        //
        // Falling back to a measurement on an ambiguity this mod has already seen is worse than
        // admitting it cannot answer: "no road" holds the train at the points, and a train held at
        // the points is a train that can be looked at. A train sent down the wrong branch is not.
        if (!pilot.planPath().isEmpty()) {
            return -1;
        }
        if (ends == null) {
            return -1;
        }
        double[] centre = SimuRailBridge.switchCentre(level, point);
        double dirX = 0;
        double dirZ = 0;
        // <b>The direction of the passage being asked about, not of the nearest one.</b> A loop meets
        // the same turnout at two mileages, and the two passages can want opposite roads. Reading the
        // plan's direction at whatever point on the whole plan happens to be nearest the turnout
        // answers for only one of them, so both passages were given the same road - the second one
        // arrived at points set for the first, took the other branch, and the train was off its plan
        // a few blocks on. The caller knows which passage it is asking about; this reads there.
        if (Double.isFinite(at) && at >= 0) {
            double[] here = pilot.tangent(at);
            dirX = here[0];
            dirZ = here[1];
        }
        if (dirX == 0 && dirZ == 0 && centre != null) {
            AutoPilot.Fix here = pilot.locate(centre[0], centre[1]);
            dirX = here.dirX();
            dirZ = here.dirZ();
        }
        int best = -1;
        double bestOff = Double.MAX_VALUE;
        double secondOff = Double.MAX_VALUE;
        double[] offs = new double[ends.length];
        double[] angles = new double[ends.length];
        for (int road = 0; road < ends.length; road++) {
            double[] end = ends[road];
            if (end == null) {
                continue;
            }
            double roadOff = Double.MAX_VALUE;
            double passageGap = Double.MAX_VALUE;
            // The passage being asked about: the one whose mileage is nearest {@code at}. A road end
            // can be beside the plan twice - a loop's two passes - and taking the closer of the two
            // would answer with the wrong pass just as readily.
            for (AutoPilot.Fix fix : pilot.locateAll(end[0], end[1], ROAD_REACH)) {
                double gap = Math.abs(fix.along() - at);
                if (gap < passageGap) {
                    passageGap = gap;
                    roadOff = fix.off();
                }
            }
            if (roadOff == Double.MAX_VALUE) {
                // No part of this road's far end is near the plan: the plan does not take it.
                continue;
            }
            offs[road] = roadOff;
            angles[road] = angleOffPlan(pilot, centre, end, dirX, dirZ);
            if (roadOff < bestOff) {
                secondOff = bestOff;
                bestOff = roadOff;
                best = road;
            } else if (roadOff < secondOff) {
                secondOff = roadOff;
            }
        }
        if (best < 0 || bestOff > ROAD_ON_LINE) {
            return -1;
        }
        if (secondOff - bestOff >= ROAD_MARGIN) {
            return inertAllows(level, point, active, best);
        }
        // Two roads lie about as close to the line as each other. On a long edge that cannot happen
        // with two real branches, so the pair is either the same node in two slots or a pair of short
        // branches: the angle from the turnout to each far end against the plan's own direction
        // separates them, because a branch leaves at six to twelve degrees and the plan stays on its
        // own road. Only when the angles are also close is the answer withheld.
        int sharpest = -1;
        double least = Double.MAX_VALUE;
        double nextLeast = Double.MAX_VALUE;
        for (int road = 0; road < ends.length; road++) {
            if (offs[road] <= 0 || angles[road] < 0) {
                continue;
            }
            if (angles[road] < least) {
                nextLeast = least;
                least = angles[road];
                sharpest = road;
            } else if (angles[road] < nextLeast) {
                nextLeast = angles[road];
            }
        }
        if (sharpest < 0 || least > ROAD_ANGLE_SURE || nextLeast - least < ROAD_ANGLE_MARGIN) {
            return -1;
        }
        return inertAllows(level, point, active, sharpest);
    }

    /**
     * What a plan may be told about a switch that is not taking part in SimuRail's road selection.
     *
     * <p><b>The question no longer applies.</b> This used to answer "no road" for an inert switch on
     * a branch, because SimuRail only substitutes a switch's answer for an {@code active} edge point
     * and Create's own rule is the straightest edge - so an inert switch at a branch would send the
     * train the other way. The road is no longer decided by SimuRail's switch: {@code TurnoutPoint}
     * answers Create's selector directly (see the wrapper on {@code TravellingPoint.travel}), so the
     * road the plan writes is the road the train takes whether that switch is active, inactive or
     * absent. Refusing the road on a flag that no longer gates anything held the train at the points:
     * the record of 23:46 reads {@code road closed switch -60,-48,250 ahead=4.5 target=-1
     * actual=-1 active=NO (2 of 2 against)} with the turnout set exactly as the plan asked.
     *
     * @param active ignored; kept so the three call sites read the same as before
     * @param road   the road the plan walks, as worked out by membership and direction
     * @return that road
     */
    private static int inertAllows(Level level, BlockPos point, boolean active, int road) {
        return road;
    }

    /**
     * How far a road leaves the plan's own direction, in degrees; -1 when it cannot be measured.
     *
     * <p><b>From the turnout, not from the switch block.</b> The centre is the midpoint of the node
     * pair the turnout was laid between, which is the point the three roads actually diverge from;
     * the block stands beside the sleepers, several blocks out, and measuring a six-degree branch
     * from there produced more error than signal. The plan's direction is read at that same centre,
     * so both vectors start at the same place.
     */
    private static double angleOffPlan(AutoPilot pilot, double[] centre, double[] end,
                                       double dirX, double dirZ) {
        if (centre == null || end == null) {
            return -1;
        }
        double planLength = Math.sqrt(dirX * dirX + dirZ * dirZ);
        double dx = end[0] - centre[0];
        double dz = end[1] - centre[1];
        double roadLength = Math.sqrt(dx * dx + dz * dz);
        if (planLength < 1e-6 || roadLength < 1e-6) {
            return -1;
        }
        double cos = (dx * dirX + dz * dirZ) / (roadLength * planLength);
        cos = Math.max(-1.0, Math.min(1.0, cos));
        return Math.toDegrees(Math.acos(cos));
    }

    /**
     * How far the track a turnout joins stands from the plan, and where along the plan it is.
     *
     * <p><b>A turnout is a stretch of rails, not a coordinate.</b> The switch stands in the middle
     * of an edge - a piece of track that can be eight blocks long, or forty, and on a curve its
     * middle is off the chord by several blocks. Asking only about the middle therefore answers
     * "not on this plan" for a turnout the plan runs straight over: the plan meets the rails at the
     * near end of the edge and leaves at the curve, and the midpoint between them is not on either.
     *
     * <p>Every caller that has to decide "is this switch mine" reads this one answer: the running
     * check, the route being granted, the sweep for undriven turnouts, and the audit. Two of them
     * disagreeing is not a cosmetic problem - the sweep would find a turnout, call it driven, and
     * say the road is open, while the running check filed the same switch under "not mine" and
     * never asked whether its points were set. The train then went through points nobody had
     * thrown, took whichever road they happened to lie in, and left its plan a few blocks later.
     * One question, one answer.
     *
     * <p>Sampled along the edge rather than tested at its ends: a plan that clips the middle of a
     * long edge is a turnout this train crosses, and neither end would see it. Nine samples is
     * enough for a forty-block edge (reach is two and a half) and costs a walk of the plan each.
     *
     * @return {@code {distance off the plan, mileage on the plan}}, or null when the plan is
     *         nowhere near and the switch cannot be asked about at all
     */
    public static double[] trackOnPlan(Level level, AutoPilot pilot, BlockPos point) {
        return trackOnPlan(level, pilot, point, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY);
    }

    /**
     * The same answer, restricted to the stretch of the plan the caller cares about.
     *
     * <p>A loop meets one turnout at two mileages, and both are genuinely on the plan. The sweep for
     * undriven turnouts walks a window ahead of the train, so it has to be told about the passage in
     * that window and not about the far one - a turnout two hundred blocks behind is not a reason to
     * stop. Asking the whole plan and filtering afterwards would answer with whichever passage
     * happened to be nearer, which on a tight loop can be the wrong one.
     *
     * @param from lowest mileage that counts, inclusive
     * @param to   highest mileage that counts, inclusive
     * @return {@code {distance off the plan, mileage on the plan}} for the nearest qualifying
     *         passage, or null when no passage of these rails is within reach inside the window
     */
    public static double[] trackOnPlan(Level level, AutoPilot pilot, BlockPos point,
                                       double from, double to) {
        if (level == null || point == null || pilot == null) {
            return null;
        }
        double[] rails = SimuRailBridge.switchRails(level, point);
        if (rails != null) {
            double bestOff = Double.MAX_VALUE;
            double bestAlong = 0;
            boolean found = false;
            for (int i = 0; i <= TRACK_SAMPLES; i++) {
                double t = i / (double) TRACK_SAMPLES;
                double x = rails[0] + (rails[2] - rails[0]) * t;
                double z = rails[1] + (rails[3] - rails[1]) * t;
                // Every passage of this sample, then the window: a sample can lie beside the plan
                // twice, and only the one the caller asked about may answer.
                for (AutoPilot.Fix fix : pilot.locateAll(x, z, TURNOUT_REACH)) {
                    if (fix.along() < from || fix.along() > to) {
                        continue;
                    }
                    if (fix.off() < bestOff) {
                        bestOff = fix.off();
                        bestAlong = fix.along();
                        found = true;
                    }
                }
            }
            return found ? new double[]{bestOff, bestAlong} : null;
        }
        // No rails readable: fall back to the middle of the pair, then to the block itself, so a
        // switch whose node pair cannot be read still answers with something rather than vanishing.
        double[] centre = SimuRailBridge.switchCentre(level, point);
        double x = centre == null ? point.getX() + 0.5 : centre[0];
        double z = centre == null ? point.getZ() + 0.5 : centre[1];
        AutoPilot.Fix fix = pilot.locate(x, z);
        if (fix.off() > TURNOUT_REACH || fix.along() < from || fix.along() > to) {
            return null;
        }
        return new double[]{fix.off(), fix.along()};
    }

    /** Samples taken along a turnout's edge when asking how far it stands from the plan. */
    private static final int TRACK_SAMPLES = 8;

    /**
     * Whether the plan runs over a switch's own rails at all, regardless of which road it takes.
     *
     * <p>The rails are the edge the turnout joins (see {@link #trackOnPlan}), and a plan that is
     * not within {@link #TURNOUT_REACH} of them anywhere does not cross it. Asked separately from
     * {@link #roadOnPlan} because the two answers are used differently: "not my switch" is a
     * machine the controller ignores, while "my switch, road unknown" is one it has to hold the
     * train for.
     */
    public static boolean switchOnPlan(Level level, BlockPos point, AutoPilot pilot) {
        double[] rail = trackOnPlan(level, pilot, point);
        return rail != null && rail[0] <= TURNOUT_REACH;
    }

    /**
     * Where on the ground a machine's turnout lies, as {@code {x, z}}: the point of its rails that
     * the plan runs closest to.
     *
     * <p><b>The switch's own position first, then its ends, then the block.</b> A turnout is laid
     * between two nodes of one track edge, and the switch stands at the middle of that edge; the
     * ends are up to half an edge away from the thing being measured - eight blocks of offset on an
     * eight-block edge, where the reach that decides "is this on the plan" is 2.5. Measuring at an
     * end therefore reported a turnout squarely on the line as four blocks off it, and the sweep
     * that names turnouts found none on any railway. The midpoint is the switch; the two ends stay
     * in the list because a switch whose node pair could not be read still answers from them, and
     * the block last so a SimuRail that reports nothing at all still answers something.
     */
    private static double[] railPoint(Level level, AutoPilot pilot, BlockPos point) {
        double[] block = {point.getX() + 0.5, point.getZ() + 0.5};
        double[] middle = SimuRailBridge.switchCentre(level, point);
        double[] rails = SimuRailBridge.switchRails(level, point);
        if (middle == null && rails == null) {
            return block;
        }
        double[][] candidates;
        if (middle == null) {
            candidates = new double[][]{{rails[0], rails[1]}, {rails[2], rails[3]}, block};
        } else if (rails == null) {
            candidates = new double[][]{middle, block};
        } else {
            candidates = new double[][]{middle, {rails[0], rails[1]}, {rails[2], rails[3]}, block};
        }
        double[] best = null;
        double bestOff = Double.MAX_VALUE;
        for (double[] candidate : candidates) {
            double off = pilot.locate(candidate[0], candidate[1]).off();
            if (off < bestOff) {
                bestOff = off;
                best = candidate;
            }
        }
        return best == null ? block : best;
    }

    /** The fix at a machine's rails, for the audit's question "does the plan agree here". */
    private static AutoPilot.Fix locateRail(Level level, AutoPilot pilot, BlockPos point) {
        double[] rail = railPoint(level, pilot, point);
        return pilot.locate(rail[0], rail[1]);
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
        return report(level, pilot, onPlan(level, pilot, pilot.along()), pilot.along());
    }

    /**
     * The same answer about a list of machines that has already been gathered.
     *
     * <p>The running train needs the list twice - once for the verdict and once to write down the
     * switches it is about to pass - and gathering it twice would be the same walk of the same
     * machines for the same geometry, four times a second.
     *
     * <p><b>The plan is passed in, because the verdict is positional now.</b> Whether a switch is set
     * for the plan used to be decided from the plan's tangent handed along with the sample, and that
     * tangent is exactly what made the answer unstable: it turns a few degrees per ten blocks, so a
     * switch whose points had not moved could be "against" at one mileage and "for" two blocks
     * later - the report from the field showed the road closing and reopening in the space of two
     * blocks, which cannot hold a train. The road a plan takes is decided once, from where the
     * switch's own roads go ({@link #roadOnPlan}), and the verdict is then "are the points in that
     * road or not". Nothing about it can change without the points moving.
     *
     * @param from the mileage the distances ahead are measured from, blocks
     */
    public static Report report(Level level, AutoPilot pilot, List<Sample> samples, double from) {
        if (level == null || samples == null || pilot == null) {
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
            // <b>A switch already under the leading wheel is behind the decision.</b> The list starts
            // at the train's own mileage, which is the point where the front reaches the gap in the
            // rail - the moment the bogey has committed and the points can no longer be thrown for
            // it. Counting such a switch as "against" brakes the train on top of the turnout, which
            // is both useless and the worst place to stand: the record of 01:49 shows a train held
            // at along=4.00 with the offending switch at ahead=0.0. Skipped before the machine is
            // marked as seen, so that a later passage of the same turnout (a loop) still counts.
            if (sample.along() - from <= PASSED_GAP) {
                continue;
            }
            if (!seen.add(sample.pos())) {
                continue;
            }
            BlockEntity block = level.getBlockEntity(sample.pos());
            if (!(block instanceof PointMachineBlockEntity machine) || machine.isRemoved()) {
                continue;
            }
            int road = roadOnPlan(level, machine.switchPos(), pilot, sample.along());
            // No road of this switch lies on the plan, so the machine's points are somewhere else
            // entirely - a box beside a parallel siding, or one whose rails the plan does not
            // actually run through. It is not this train's switch and is not counted; the turnouts
            // sweep is what names a turnout the plan does cross with nobody driving it.
            if (road < 0) {
                // <b>Unless the plan does run over its points.</b> Then the switch is this train's
                // and the road could not be told: two branches too nearly alike to separate, or a
                // node that could not be read. That is not a reason to call the road open - a train
                // sent through points set for a branch nobody chose is the failure this whole layer
                // exists to prevent - so it is counted against, with no road named, and the train
                // stops at the turnout instead of guessing with it.
                if (!switchOnPlan(level, machine.switchPos(), pilot)) {
                    continue;
                }
                // <b>Except when the route has already decided this turnout and nothing contradicts
                // it.</b> The road a plan takes is resolved once by the route and written to the
                // machine; this report only re-derives it to check that the actuator still holds it.
                // When the re-derivation is the part that cannot answer - the throat's three roads
                // unreadable for a rebuild, a connection count that is not three - the earlier
                // decision is still there, the points still hold the node it named, and the train is
                // about to be sent through them correctly. Holding it there is a fault invented by a
                // failed measurement: the record of 00:08 has the same switch at
                // {@code target=0 road=0 actual=0 open=yes} twelve blocks out and
                // {@code road=-1 target=-1 actual=-1 open=no} at five and a half, with the train
                // stopped for four blocks of nothing. The check that remains is the one that matters:
                // what the plan asked for and what the points hold must be the same road.
                int asked = machine.target();
                int holds = Turnouts.read(level, machine.switchPos());
                if (asked >= 0 && holds == asked) {
                    toldOnce(level, sample.pos(), machine.switchPos(),
                            "the road of this turnout cannot be read right now; the route's own"
                                    + " setting stands");
                    total++;
                    continue;
                }
                total++;
                against++;
                if (first == null) {
                    first = sample.pos();
                    firstAhead = sample.along() - from;
                    firstTarget = -1;
                    firstActual = holds;
                }
                continue;
            }
            total++;
            if (machine.holds(road)) {
                continue;
            }
            against++;
            if (first == null) {
                first = sample.pos();
                firstAhead = sample.along() - from;
                firstTarget = road;
                firstActual = Turnouts.read(level, machine.switchPos());
            }
        }
        return new Report(total, against, first, firstAhead, firstTarget, firstActual);
    }

    /**
     * One line about a throat that cannot be read, at most once a second per machine.
     *
     * <p><b>Because the four failures print the same number.</b> "No seat", "no point stored",
     * "four connections" and "three connections but no road matched" all put {@code road=-1} in the
     * record, and a run spent distinguishing them by guesswork is a run wasted. The line names the
     * machine, what was being decided, and {@link Turnouts#explain} of the throat itself.
     */
    private static void toldOnce(Level level, BlockPos machine, BlockPos point, String why) {
        if (level == null || level.isClientSide || machine == null) {
            return;
        }
        long now = level.getGameTime();
        Long was = TOLD_SEAT.get(machine);
        if (was != null && now - was < 40) {
            return;
        }
        TOLD_SEAT.put(machine, now);
        LOGGER.info("[create_railway_engineering] switch {}: {} - {}", machine.toShortString(), why,
                Turnouts.explain(level, point));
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
     * @param indexed whether the machine ever announced itself to the register; false means it was
     *                found in the chunks and is invisible to the running controller
     */
    public record Audit(BlockPos machine, BlockPos point, double ahead, double off, boolean bound,
                        int target, int actual, int road, boolean open, boolean indexed) {

        /**
         * Whether the rails can be said to agree with the plan at all: {@code agree}, {@code
         * against}, or {@code n/a}.
         *
         * <p><b>Not a boolean.</b> "Against" used to be the answer whenever {@code road} could not
         * be worked out, which made a machine standing beside a track the plan does not run through
         * report the same word as one whose points are set the wrong way - and the panel, reading
         * "one against", held the train for a turnout it was never going to cross. The third answer
         * is the honest one for "no road of this switch lies on this plan".
         */
        public String verdict() {
            if (road < 0) {
                return "n/a";
            }
            return open ? "yes" : "no";
        }
    }

    /**
     * Every machine worth reporting about, nearest to the plan first, in the order the train meets it.
     *
     * <p><b>Deliberately wider than {@link #onPlan}.</b> That one lists the machines a plan drives,
     * by their points; this one lists the machines a person standing at the railway would see, by
     * their boxes, so that the two failures which look like "the point machine did nothing" can be
     * told apart: a machine whose box is beside the line but which never found its points, and a
     * machine whose points are on the line but which reports a different road than the plan wants.
     *
     * <p><b>No distance filter, and a second source.</b> A list cut at a radius answers "none here"
     * for a railway whose machines are all eighty blocks off the line, and that answer was read as
     * "the register is empty" for three rounds. The register is now joined with the machines the
     * chunks themselves hold, every machine found gets its real distance, and {@link Audit#indexed}
     * says whether it had announced itself at all. The caller trims the list for display.
     */
    public static List<Audit> audit(Level level, AutoPilot pilot, double ahead) {
        if (level == null || pilot == null) {
            return List.of();
        }
        Map<BlockPos, PointMachineBlockEntity> machines = new java.util.LinkedHashMap<>();
        java.util.Set<BlockPos> declared = new java.util.HashSet<>();
        Map<BlockPos, PointMachineBlockEntity> known = BY_LEVEL.get(level.dimension());
        if (known != null) {
            for (Map.Entry<BlockPos, PointMachineBlockEntity> entry : known.entrySet()) {
                if (!level.isLoaded(entry.getKey()) || entry.getValue().isRemoved()) {
                    continue;
                }
                machines.put(entry.getKey(), entry.getValue());
                declared.add(entry.getKey());
            }
        }
        for (PointMachineBlockEntity machine : besidePlan(level, pilot,
                Math.max(0, pilot.along() - BEHIND), pilot.along() + ahead)) {
            machines.putIfAbsent(machine.getBlockPos(), machine);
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
            AutoPilot.Fix atPoint = point == null ? atBox : locateRail(level, pilot, point);
            AutoPilot.Fix shown = point == null ? atBox : atPoint;
            int target = machine.target();
            // <b>The actuator is this mod's own points, so the read-back is theirs too.</b>
            // Reading SimuRail's switch here reports -1 for a turnout whose demand is written and
            // obeyed, which is a diagnostic that contradicts the railway it describes.
            int actual = point == null ? -1 : Turnouts.read(level, point);
            // Whether the rails are set for the plan where this machine's own geometry projects
            // onto it. Not report(): that one only asks about switches a plan has already decided
            // are its own, and the whole point of the audit is the ones it has not. The road wanted
            // is the one the plan runs through, decided by position rather than by the tangent here,
            // which is the same answer the running check gets.
            int road = point == null ? -1 : roadOnPlan(level, point, pilot, shown.along());
            boolean open = road >= 0 && machine.holds(road);
            out.add(new Audit(pos, point, shown.along() - pilot.along(), shown.off(),
                    machine.bound(), target, actual, road, open, declared.contains(pos)));
        }
        // Nearest to the plan first: a machine two blocks off it is the one being asked about, and
        // a machine on the far side of the yard only matters when there is nothing nearer.
        out.sort(java.util.Comparator.comparingDouble(Audit::off)
                .thenComparingDouble(Audit::ahead));
        return List.copyOf(out);
    }
}
