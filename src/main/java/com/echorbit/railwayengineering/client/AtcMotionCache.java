package com.echorbit.railwayengineering.client;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;

/**
 * The last position each unit reported, for the desk's map to draw from.
 *
 * <p><b>Kept beside the block entity rather than in it.</b> A unit on a car sits in a sub-level
 * plot, and the packet's coordinates are that plot's: looking the entity up by them works only when
 * the client happens to have the same chunk mapped the same way, and silently doing nothing when it
 * does not is how a marker ends up permanently stale. The cache cannot fail to find itself, and the
 * renderer already has the entity in hand.
 *
 * <p>Bounded rather than cleaned: entries are a few bytes each and there is one per unit, so the
 * only way this grows is a server with hundreds of them. Past that it is cheaper to drop the lot and
 * let the next packet refill it than to have the client track which levels are still loaded.
 */
public final class AtcMotionCache {

    /** What one unit last said. Heading is a unit vector on the ground plane, (0, 0) when unknown. */
    public record State(float x, float z, float headX, float headZ) {
    }

    private static final int LIMIT = 512;

    private static final Map<BlockPos, State> STATES = new ConcurrentHashMap<>();

    public static void put(BlockPos pos, float x, float z, float headX, float headZ) {
        if (STATES.size() > LIMIT) {
            STATES.clear();
        }
        STATES.put(pos.immutable(), new State(x, z, headX, headZ));
    }

    public static State get(BlockPos pos) {
        return STATES.get(pos);
    }

    private AtcMotionCache() {
    }
}
