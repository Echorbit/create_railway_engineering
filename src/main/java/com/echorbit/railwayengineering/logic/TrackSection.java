package com.echorbit.railwayengineering.logic;

import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.block.SectionSensorBlock;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackShape;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The run of track a section sensor is responsible for.
 *
 * <p><b>What a section is here.</b> The blocks a train can stand on that belong together, found by
 * walking out from the sensor in both directions along its own heading, and stopping at the first
 * block that is not a straight level track of the same heading. The walk ends at another section
 * sensor: two sensors therefore delimit a section between them, and a lone sensor takes the whole run.
 *
 * <p><b>Why geometric and not the track graph.</b> Level straight runs build no
 * {@code BezierConnection} in Create -- only curves and slopes do -- so there is no graph to walk on
 * exactly the shapes this mod builds. {@link ControlledSection} reached the same conclusion for the
 * same reason. The cost of the choice is stated plainly: <b>a section cannot span a curve</b>. It ends
 * where the straight run ends, which in this mod is also where the track stops being one of our
 * blocks. A track circuit in reality runs through curves; this one does not, and the length it
 * reports is the straight part only.
 *
 * <p><b>Why the other sensor is excluded.</b> A boundary is a point, not a block. If both neighbours
 * claimed the block between them, a train standing on the boundary would occupy two sections at once,
 * and the second one would never release. Excluding it means every block belongs to exactly one
 * section, which is the property the occupancy maths relies on.
 */
public final class TrackSection {

    /**
     * Upper bound on a section's length, the same guard {@link ControlledSection} uses: a run longer
     * than this is a pathological world or a bug, and a redstone query must not turn into an unbounded
     * walk.
     */
    public static final int MAX_BLOCKS = 512;

    /**
     * A resolved section.
     *
     * @param blocks   every block of the run, origin first, unmodifiable
     * @param length   along-track length in blocks (45-degree runs count {@code sqrt(2)} per block)
     * @param ax/az    unit heading of the run, the sensor block's own direction
     * @param alongMin smallest along-track coordinate relative to the origin (negative when the run
     *                 extends backwards)
     * @param alongMax largest along-track coordinate relative to the origin
     */
    public record Span(List<BlockPos> blocks, double length, double ax, double az,
                       double alongMin, double alongMax) {
        public static final Span EMPTY = new Span(List.of(), 0, 0, 1, 0, 0);

        public boolean isEmpty() {
            return blocks.isEmpty();
        }
    }

    private TrackSection() {
    }

    /** Resolve the section containing {@code origin}; {@link Span#EMPTY} when it is not straight track. */
    public static Span span(Level level, BlockPos origin) {
        BlockState start = level.getBlockState(origin);
        if (!isSectionBlock(start)) {
            return Span.EMPTY;
        }
        double[] heading = RetarderTrackBlock.trackDirection(start);
        double norm = Math.hypot(heading[0], heading[1]);
        double ax = norm < 1.0E-6 ? 0 : heading[0] / norm;
        double az = norm < 1.0E-6 ? 1 : heading[1] / norm;
        double unit = isDiagonal(start.getValue(TrackBlock.SHAPE)) ? Math.sqrt(2) : 1.0;

        List<BlockPos> run = new ArrayList<>();
        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        BlockPos first = origin.immutable();
        queue.add(first);
        seen.add(first);
        while (!queue.isEmpty() && run.size() < MAX_BLOCKS) {
            BlockPos pos = queue.poll();
            run.add(pos);
            double[] at = RetarderTrackBlock.trackDirection(level.getBlockState(pos));
            for (int stepX = -1; stepX <= 1; stepX++) {
                for (int stepZ = -1; stepZ <= 1; stepZ++) {
                    if (stepX == 0 && stepZ == 0 || !isAlong(at, stepX, stepZ)) {
                        continue;
                    }
                    BlockPos next = pos.offset(stepX, 0, stepZ);
                    if (!seen.add(next)) {
                        continue;
                    }
                    BlockState state = level.getBlockState(next);
                    // Another sensor is the end of this section, not part of it
                    if (state.getBlock() instanceof SectionSensorBlock) {
                        continue;
                    }
                    if (!isSectionBlock(state) || !isAlong(RetarderTrackBlock.trackDirection(state),
                            stepX, stepZ)) {
                        continue;
                    }
                    queue.add(next);
                }
            }
        }

        double alongMin = 0;
        double alongMax = 0;
        double ox = origin.getX() + 0.5;
        double oz = origin.getZ() + 0.5;
        for (BlockPos pos : run) {
            double along = (pos.getX() + 0.5 - ox) * ax + (pos.getZ() + 0.5 - oz) * az;
            alongMin = Math.min(alongMin, along);
            alongMax = Math.max(alongMax, along);
        }
        return new Span(List.copyOf(run), run.size() * unit, ax, az, alongMin, alongMax);
    }

    /**
     * How many cars fit, from the length and a nominal car length.
     *
     * <p>This is the yard's "换长" in block units: real capacity counting divides 股道有效长 by a
     * nominal 11 m per car and rounds down, and it is deliberately a rough number that leaves room.
     * A Create carriage is shorter than a real one relative to the block, so the nominal car length
     * used here is {@link #CAR_LENGTH} blocks -- enough for a carriage plus the gap at each coupler.
     */
    public static int capacity(double length, double carLength) {
        if (length <= 0 || carLength <= 0) {
            return 0;
        }
        return (int) Math.floor(length / carLength);
    }

    /** Nominal car length in blocks, used for the capacity figure. */
    public static final double CAR_LENGTH = 3.0;

    /**
     * Whether a step of one block lies along a heading: the cross product is zero.
     *
     * <p>Headings are integer pairs ({@code RetarderTrackBlock#trackDirection}), so this is exact and
     * needs no tolerance. Requiring it on <b>both</b> sides is what keeps two parallel 45-degree runs
     * that only touch at a corner from being merged into one section.
     */
    private static boolean isAlong(double[] heading, int stepX, int stepZ) {
        return stepX * (int) heading[1] - stepZ * (int) heading[0] == 0;
    }

    /** Any of this mod's track or Create's, as long as it is a level straight run. */
    private static boolean isSectionBlock(BlockState state) {
        return state.getBlock() instanceof TrackBlock
                && RetarderTrackBlock.isStraightShape(state.getValue(TrackBlock.SHAPE));
    }

    private static boolean isDiagonal(TrackShape shape) {
        return shape == TrackShape.PD || shape == TrackShape.ND;
    }
}
