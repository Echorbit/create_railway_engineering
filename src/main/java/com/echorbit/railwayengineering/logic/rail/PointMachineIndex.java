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
     * Every turnout the plan passes, found by asking the chunks rather than a grid of positions.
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
     * <p><b>And the block is beside the rails, not on them.</b> A SimuRail switch is placed beside
     * the track the way Create's signal is, and its own block stood four blocks off the plan in the
     * run that exposed this. The old sweep only ever looked down the plan's own column, so it could
     * not have found a switch however the height was fixed. Reading each loaded chunk's block
     * entities instead costs one pass over a map per chunk and cannot miss one: the question is then
     * whether the switch's <i>rails</i> lie on the plan, which is the same test the machines pass.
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
        java.util.Set<BlockPos> seen = new java.util.HashSet<>();
        for (long key : chunks) {
            int cx = net.minecraft.world.level.ChunkPos.getX(key);
            int cz = net.minecraft.world.level.ChunkPos.getZ(key);
            if (!level.hasChunk(cx, cz)) {
                continue;
            }
            for (BlockEntity block : level.getChunk(cx, cz).getBlockEntities().values()) {
                if (!SimuRailBridge.isSwitch(block)) {
                    continue;
                }
                BlockPos pos = block.getBlockPos().immutable();
                if (!seen.add(pos) || !level.isLoaded(pos) || Math.abs(pos.getY() - y) > TURNOUT_BAND) {
                    continue;
                }
                // The rails, not the box: the box is four blocks off its own track, and a plan is a
                // line on the track.
                double[] rails = SimuRailBridge.switchRails(level, pos);
                double railX = rails == null ? pos.getX() + 0.5 : rails[0];
                double railZ = rails == null ? pos.getZ() + 0.5 : rails[2];
                if (rails != null) {
                    AutoPilot.Fix first = pilot.locate(rails[0], rails[1]);
                    AutoPilot.Fix second = pilot.locate(rails[2], rails[3]);
                    if (second.off() < first.off()) {
                        railX = rails[2];
                        railZ = rails[3];
                        first = second;
                    }
                    if (first.off() > TURNOUT_REACH) {
                        continue;
                    }
                    if (first.along() < from || first.along() > to) {
                        continue;
                    }
                    out.add(new Turnout(pos, first.along(), driven.contains(pos)));
                    continue;
                }
                if (!level.isLoaded(pos) || !SimuRailBridge.isSwitchAt(level, pos)) {
                    continue;
                }
                AutoPilot.Fix fix = pilot.locate(railX, railZ);
                if (fix.off() > TURNOUT_REACH || fix.along() < from || fix.along() > to) {
                    continue;
                }
                out.add(new Turnout(pos, fix.along(), driven.contains(pos)));
            }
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
     * Which of a switch's three roads the plan runs through where the train meets the switch, or -1
     * when the plan runs through none of them.
     *
     * <p><b>Compared by position, not by angle.</b> The previous rule took the plan's tangent at the
     * switch and picked the road whose direction was closest to it. Both ends of that comparison were
     * wrong - the direction was measured from the switch's block, four blocks off its own rails, and
     * to a node read as a floored corner - and the resulting error was larger than the angle between
     * the roads themselves. Worse, it was unstable: the tangent turns a few degrees per ten blocks,
     * so the same machine with the same points reported "against" at one mileage and "for" two blocks
     * later. An answer that changes without anything moving cannot be a safety check.
     *
     * <p>Here each road is a position, the plan is a line built from those same positions, and the
     * question is which road's far end the plan actually reaches. The right one is on the line; the
     * other two diverge. Same input, same answer, every time.
     *
     * @param point the switch block
     * @param at    mileage where the plan passes this switch; a loop meets a switch twice and the two
     *              passages can take different roads, so the road is chosen for the passage asked
     *              about rather than for whichever happens to be nearer
     */
    public static int roadOnPlan(Level level, BlockPos point, AutoPilot pilot, double at) {
        if (level == null || point == null || pilot == null) {
            return -1;
        }
        double[][] ends = SimuRailBridge.exitPoints(level, point);
        if (ends == null) {
            return -1;
        }
        // <b>The plan has to run over the points themselves.</b> A switch's three roads all leave
        // from its own position, so if the plan is not there it is not taking any of them - however
        // close one of the far ends happens to pass. Without this test a turnout on a siding seven
        // blocks off the line answered with the road whose far end rejoined the line, the machine
        // was commanded to that road, and the run closed its own road and stopped for a switch it
        // was never going to cross. That was the six-second hold in the record.
        double[] centre = SimuRailBridge.switchCentre(level, point);
        if (centre != null && pilot.locate(centre[0], centre[1]).off() > TURNOUT_REACH) {
            return -1;
        }
        int best = -1;
        double bestGap = Double.MAX_VALUE;
        for (int road = 0; road < ends.length; road++) {
            double[] end = ends[road];
            if (end == null) {
                continue;
            }
            // A road end lies on the plan exactly where the train will run through it, so the
            // passage to compare against is the one nearest this switch's own mileage - not merely
            // the first one ahead, which on a loop would be the other passage.
            for (AutoPilot.Fix fix : pilot.locateAll(end[0], end[1], ROAD_REACH)) {
                double gap = Math.abs(fix.along() - at);
                if (gap < bestGap) {
                    bestGap = gap;
                    best = road;
                }
            }
        }
        return best;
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
            int actual = point == null ? -1 : SimuRailBridge.readSwitchState(level, point);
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
