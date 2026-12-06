package com.echorbit.railwayengineering.logic;

import com.echorbit.railwayengineering.block.ControlledRetarderTrackBlock;
import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.blockentity.ControlledRetarderTrackBlockEntity;
import com.simibubi.create.content.trains.track.TrackBlock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * One <b>controlled retarder section</b>: the run of controlled retarder track that is physically
 * continuous, and which therefore shares a single redstone enable.
 *
 * <p>Why a section at all: a retarder is a track-side machine, and a hump yard wires a group of them
 * to one control, not one lever per sleeper. Wiring every block separately would also make a fifty
 * block run need fifty levers or a redstone line laid along the ballast, which is why the item reads
 * as "a section with a gate" rather than "a block with a gate".
 *
 * <p>Continuity is <b>geometric</b>, not graph-based. Straight runs and level diagonals build no
 * {@code BezierConnection} in Create (only curves and slopes do), so there is no track graph to walk.
 * Instead two blocks belong together when they are level neighbours <i>and</i> both are controlled
 * retarder track <i>and</i> the offset lies along both blocks' own heading — which is exactly the
 * condition for them to be two blocks of the same straight line. Requiring the heading on both sides
 * is what keeps two parallel 45-degree runs that only touch at a corner from being merged.
 *
 * <p>Power is recomputed for the whole section at once, from the world, never incrementally: any
 * block in the run with a signal switches the run on. That makes the operation idempotent — the same
 * call with the same world always produces the same states — which is what stops two ends of a
 * section from voting each other "on" after the signal has been cut.
 */
public final class ControlledSection {

    /**
     * Upper bound on a section's length. A run longer than this is almost certainly a bug or a
     * deliberately pathological world; refusing to walk further keeps a redstone update from turning
     * into an unbounded scan.
     */
    public static final int MAX_BLOCKS = 512;

    /**
     * Every block of the section containing {@code origin}, origin first. Empty when {@code origin}
     * is not a straight controlled retarder block.
     */
    public static List<BlockPos> collect(Level level, BlockPos origin) {
        BlockState start = level.getBlockState(origin);
        if (!isSectionBlock(start)) {
            return List.of();
        }
        List<BlockPos> section = new ArrayList<>();
        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        BlockPos first = origin.immutable();
        queue.add(first);
        seen.add(first);
        while (!queue.isEmpty() && section.size() < MAX_BLOCKS) {
            BlockPos pos = queue.poll();
            section.add(pos);
            double[] heading = RetarderTrackBlock.trackDirection(level.getBlockState(pos));
            for (int stepX = -1; stepX <= 1; stepX++) {
                for (int stepZ = -1; stepZ <= 1; stepZ++) {
                    if (stepX == 0 && stepZ == 0) {
                        continue;
                    }
                    if (!isAlongHeading(heading, stepX, stepZ)) {
                        continue;
                    }
                    BlockPos next = pos.offset(stepX, 0, stepZ);
                    if (!seen.add(next)) {
                        continue;
                    }
                    BlockState nextState = level.getBlockState(next);
                    if (!isSectionBlock(nextState)
                            || !isAlongHeading(RetarderTrackBlock.trackDirection(nextState), stepX, stepZ)) {
                        continue;
                    }
                    queue.add(next);
                }
            }
        }
        return section;
    }

    /**
     * Recompute {@code POWERED} for the whole section containing {@code origin}: true when any block
     * of it sits next to a signal.
     *
     * <p>The write goes out as a full block update ({@link Block#UPDATE_ALL}): neighbours such as
     * observers and comparator taps must see the section being switched in the same way they would
     * see a single block change, and the client needs the state for the raised / sunk cap model.
     * What keeps this from cascading is the caller-side rule that an update coming <i>from</i> a
     * section block is ignored — a track block is never the reason a section has power.
     */
    public static void refresh(Level level, BlockPos origin) {
        if (level.isClientSide) {
            return;
        }
        List<BlockPos> section = collect(level, origin);
        if (section.isEmpty()) {
            return;
        }
        boolean powered = false;
        for (BlockPos pos : section) {
            if (hasSignal(level, pos)) {
                powered = true;
                break;
            }
        }
        for (BlockPos pos : section) {
            BlockState state = level.getBlockState(pos);
            if (!isSectionBlock(state)
                    || state.getValue(ControlledRetarderTrackBlock.POWERED) == powered) {
                continue;
            }
            level.setBlock(pos, state.setValue(ControlledRetarderTrackBlock.POWERED, powered),
                    Block.UPDATE_ALL);
        }
    }

    /**
     * Refresh the sections that touched {@code pos}, used after a block is removed: cutting a run in
     * two leaves two sections, and they need not be in the same power state as the one they came
     * from.
     *
     * <p>Diagonal headings are why the ring is eight blocks wide rather than four: a 45-degree run
     * leaves its neighbours at {@code (±1, 0, ±1)}, which no {@code Direction} covers.
     */
    public static void refreshAround(Level level, BlockPos pos) {
        if (level.isClientSide) {
            return;
        }
        for (int stepX = -1; stepX <= 1; stepX++) {
            for (int stepZ = -1; stepZ <= 1; stepZ++) {
                if (stepX == 0 && stepZ == 0) {
                    continue;
                }
                refresh(level, pos.offset(stepX, 0, stepZ));
            }
        }
    }

    private static boolean isSectionBlock(BlockState state) {
        return state.getBlock() instanceof ControlledRetarderTrackBlock
                && RetarderTrackBlock.isStraightShape(state.getValue(TrackBlock.SHAPE));
    }

    /**
     * Whether one block of the section is switched in.
     *
     * <p>Two sources, one meaning: a redstone signal on the block, or a wireless receiver on it with
     * a non-zero strength. The section then takes the OR of its blocks — so one frequency board or
     * one lever anywhere on the run switches all of it, and the two sources can be mixed in the same
     * section without either overriding the other.
     */
    private static boolean hasSignal(Level level, BlockPos pos) {
        if (level.hasNeighborSignal(pos)) {
            return true;
        }
        return level.getBlockEntity(pos) instanceof ControlledRetarderTrackBlockEntity be
                && be.wirelessSignal() > 0;
    }

    /**
     * Whether a unit step lies along a heading, i.e. the cross product is zero. Headings are integer
     * pairs ({@code RetarderTrackBlock#trackDirection}), so this is exact — no tolerance needed.
     */
    private static boolean isAlongHeading(double[] heading, int stepX, int stepZ) {
        return stepX * (int) heading[1] - stepZ * (int) heading[0] == 0;
    }

    private ControlledSection() {
    }
}
