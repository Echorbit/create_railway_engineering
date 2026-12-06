package com.echorbit.railwayengineering.logic.dispatch;

import com.echorbit.railwayengineering.block.DispatchScreenBlock;
import com.echorbit.railwayengineering.blockentity.DispatchScreenBlockEntity;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;

/**
 * The rectangle of screen cells a dispatch wall is made of.
 *
 * <p><b>No controller block, no remembered shape.</b> A wall is whatever cells of one block, facing
 * one way, happen to be joined. The origin is the bottom-left corner as the operator sees it, so it
 * is derived - from the cells themselves - every time a cell is placed or broken, and every cell
 * recomputes its own copy of the answer on a slow timer. A wall therefore survives having its corner
 * removed: the new corner elects itself, the model is handed to the new corner, and nothing has to
 * be clicked to repair it.
 *
 * <p><b>The plane is the block grid.</b> Cells join across the two axes perpendicular to the facing,
 * which is what a wall mounted on a wall of blocks does. A cell placed behind a neighbour is a second
 * wall, not part of this one.
 */
public final class DispatchWall {

    /** A rectangle of cells: its bottom-left corner from the operator's side, and its size. */
    public record Wall(BlockPos origin, int w, int h) {

        public BlockPos cell(int i, int j, Direction right) {
            return origin.relative(right, i).above(j);
        }

        public int cells() {
            return w * h;
        }
    }

    private static final Direction[] UP_DOWN = {Direction.UP, Direction.DOWN};

    private DispatchWall() {
    }

    /**
     * The wall a cell belongs to, or null if the cell is not a screen.
     *
     * <p>Breadth-first over the four in-plane neighbours, and the facing has to match: two walls
     * back to back are two panels, and a panel facing the other way has its own left corner.
     */
    public static Wall scan(Level level, BlockPos start) {
        BlockState state = stateNow(level, start);
        if (state == null || !(state.getBlock() instanceof DispatchScreenBlock)) {
            return null;
        }
        Direction facing = state.getValue(DispatchScreenBlock.FACING);
        Direction right = facing.getCounterClockWise();

        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        seen.add(start.immutable());
        queue.add(start.immutable());

        int minI = 0;
        int maxI = 0;
        int minJ = 0;
        int maxJ = 0;
        while (!queue.isEmpty()) {
            BlockPos pos = queue.poll();
            int i = along(pos, start, right);
            int j = pos.getY() - start.getY();
            minI = Math.min(minI, i);
            maxI = Math.max(maxI, i);
            minJ = Math.min(minJ, j);
            maxJ = Math.max(maxJ, j);

            for (Direction direction : new Direction[]{right, right.getOpposite(), Direction.UP, Direction.DOWN}) {
                BlockPos next = pos.relative(direction);
                if (seen.contains(next)) {
                    continue;
                }
                BlockState neighbour = stateNow(level, next);
                if (neighbour == null
                        || !(neighbour.getBlock() instanceof DispatchScreenBlock)
                        || neighbour.getValue(DispatchScreenBlock.FACING) != facing) {
                    continue;
                }
                seen.add(next.immutable());
                queue.add(next.immutable());
            }
        }

        BlockPos origin = start.relative(right, minI).above(minJ);
        return new Wall(origin.immutable(), maxI - minI + 1, maxJ - minJ + 1);
    }

    /**
     * Write the wall's shape into every cell, so each one knows which part of the picture to draw.
     *
     * <p>Sent as a block update per changed cell: the client renderer needs the origin and the
     * dimensions, because that is what turns a hit position into a point on the panel.
     */
    public static void publish(Level level, Wall wall) {
        Direction right = rightOf(level, wall.origin());
        if (right == null) {
            return;
        }
        for (int j = 0; j < wall.h(); j++) {
            for (int i = 0; i < wall.w(); i++) {
                BlockPos pos = wall.cell(i, j, right);
                if (level.getBlockEntity(pos) instanceof DispatchScreenBlockEntity cell) {
                    cell.setWall(wall.origin(), wall.w(), wall.h());
                }
            }
        }
    }

    /**
     * Rescan from one cell and hand the shape to the whole wall.
     *
     * <p>Called when a cell is placed or broken. One rescan is enough for both, because a wall's
     * shape is a property of all of its cells: a cell added at the edge extends the rectangle every
     * other cell is drawing a slice of.
     */
    public static void rebuild(Level level, BlockPos cell) {
        Wall wall = scan(level, cell);
        if (wall != null) {
            publish(level, wall);
        }
    }

    /** The cell's offset along the wall's right axis, in cells. */
    public static int along(BlockPos pos, BlockPos origin, Direction right) {
        int dx = pos.getX() - origin.getX();
        int dz = pos.getZ() - origin.getZ();
        return dx * right.getStepX() + dz * right.getStepZ();
    }

    /** Which way the wall's right-hand axis points, read from the origin cell. */
    public static Direction rightOf(Level level, BlockPos origin) {
        BlockState state = stateNow(level, origin);
        if (state == null || !(state.getBlock() instanceof DispatchScreenBlock)) {
            return null;
        }
        return state.getValue(DispatchScreenBlock.FACING).getCounterClockWise();
    }

    /** Facing of the wall, or null if the origin no longer holds a screen. */
    public static Direction facingOf(Level level, BlockPos origin) {
        BlockState state = stateNow(level, origin);
        if (state == null || !(state.getBlock() instanceof DispatchScreenBlock)) {
            return null;
        }
        return state.getValue(DispatchScreenBlock.FACING);
    }

    /**
     * The world position of the middle of the wall's face, for finding the railway it belongs to.
     */
    public static net.minecraft.world.phys.Vec3 center(Level level, Wall wall) {
        Direction right = rightOf(level, wall.origin());
        Direction facing = facingOf(level, wall.origin());
        if (right == null || facing == null) {
            return net.minecraft.world.phys.Vec3.atCenterOf(wall.origin());
        }
        BlockPos middle = wall.origin().relative(right, wall.w() / 2).above(wall.h() / 2);
        return net.minecraft.world.phys.Vec3.atCenterOf(middle);
    }

    /**
     * A block state read that will not load a chunk, or null when the chunk is not loaded.
     *
     * <p>This class is reached from {@code setRemoved}, which the server calls while unloading a
     * chunk. {@code Level.getBlockState} would ask the chunk source for the chunk and park the
     * server thread until the server thread loaded it - the shutdown hang. A chunk that is not
     * loaded cannot hold a cell of a wall anyway, so it is treated as "no cell here".
     */
    private static BlockState stateNow(Level level, BlockPos pos) {
        ChunkAccess chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk == null ? null : chunk.getBlockState(pos);
    }

    /** A cell's place in the wall, from its own position. */
    public static int[] cellOf(Level level, BlockPos origin, BlockPos pos) {
        Direction right = rightOf(level, origin);
        if (right == null) {
            return new int[]{0, 0};
        }
        return new int[]{along(pos, origin, right), pos.getY() - origin.getY()};
    }
}
