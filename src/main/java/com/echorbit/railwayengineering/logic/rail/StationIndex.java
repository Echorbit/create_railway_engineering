package com.echorbit.railwayengineering.logic.rail;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/**
 * Where the named stops are, counted from a train.
 *
 * <p><b>Why this is not a list of block entities.</b> A marker is a plain world block: to find the
 * ones within two hundred blocks of a moving train you would have to walk a four-hundred-block cube
 * of chunks, twenty times a second. The stations are already an index on Create's track graph, which
 * the train is standing on, so the search is over the points of a handful of graphs instead - a few
 * dozen entries, once per graph, and no chunk loads.
 *
 * <p><b>A lane number is derived, not stored.</b> Two markers on one platform are the same station
 * twice, and which is "the first" has to be answerable without asking the player to type it in and
 * then keep it in step by hand. Sorting the same-named points of one graph by block position gives
 * the same answer every time, survives adding a third road, and costs a nested loop over the points
 * of one station.
 *
 * <p>Server side only: the client has no graphs to ask.
 */
public final class StationIndex {

    /**
     * One named stop: where the marker stands, on which road of the station.
     *
     * <p>{@code x} and {@code z} are the graph's own position for the point rather than the block
     * centre, so a distance measured here agrees with the distance the route will actually run. The
     * block position is carried along because it is the identity of the marker - two roads of one
     * station can be a metre apart and still need telling apart.
     */
    public record Mark(String name, int lane, double x, double z, BlockPos pos) {
    }

    /** Every named stop within {@code maxDist} of a point, nearest first. */
    public static List<Mark> near(Level level, double x, double z, double maxDist) {
        if (level == null || Create.RAILWAYS == null || !(maxDist > 0)) {
            return List.of();
        }
        List<Mark> out = new ArrayList<>();
        double limit = maxDist * maxDist;
        try {
            sweep(level, x, z, limit, out, true);
            if (out.isEmpty()) {
                // Same fallback as the route search: a sub-level may not report the parent
                // dimension, and no answer at all is worse than an answer across dimensions.
                sweep(level, x, z, limit, out, false);
            }
        } catch (RuntimeException e) {
            // Create rebuilds its graphs while track is being laid; a sweep that runs into a
            // rebuild is simply early, and the next one is a fifth of a second away.
            return List.copyOf(out);
        }
        out.sort(Comparator.comparingDouble(mark -> away(mark, x, z)));
        return List.copyOf(out);
    }

    private static void sweep(Level level, double x, double z, double limit, List<Mark> out,
                              boolean sameDimension) {
        for (TrackGraph graph : Create.RAILWAYS.trackNetworks.values()) {
            if (graph == null) {
                continue;
            }
            List<StationPoint> named = new ArrayList<>();
            for (StationPoint point : graph.getPoints(StationPoint.TYPE)) {
                if (point == null || point.edgeLocation == null || point.blockEntityPos == null) {
                    continue;
                }
                String name = point.name();
                if (name == null || name.isBlank()) {
                    continue;
                }
                named.add(point);
            }
            for (StationPoint point : named) {
                TrackNodeLocation at = point.edgeLocation.getFirst();
                if (at == null || sameDimension && !at.getDimension().equals(level.dimension())) {
                    continue;
                }
                // getLocation(), not getX(): a node stores every axis doubled.
                net.minecraft.world.phys.Vec3 there = at.getLocation();
                double dx = there.x - x;
                double dz = there.z - z;
                if (dx * dx + dz * dz > limit) {
                    continue;
                }
                out.add(new Mark(point.name(), laneOf(point, named), there.x, there.z,
                        point.blockEntityPos.immutable()));
            }
        }
    }

    /** Which road of its station this marker is: one plus the same-named markers before it. */
    private static int laneOf(StationPoint point, List<StationPoint> named) {
        int lane = 1;
        for (StationPoint other : named) {
            if (other == point || !other.name().equals(point.name())) {
                continue;
            }
            if (compare(other.blockEntityPos, point.blockEntityPos) < 0) {
                lane++;
            }
        }
        return lane;
    }

    private static int compare(BlockPos a, BlockPos b) {
        int byX = Integer.compare(a.getX(), b.getX());
        if (byX != 0) {
            return byX;
        }
        int byZ = Integer.compare(a.getZ(), b.getZ());
        return byZ != 0 ? byZ : Integer.compare(a.getY(), b.getY());
    }

    private static double away(Mark mark, double x, double z) {
        double dx = mark.x() - x;
        double dz = mark.z() - z;
        return dx * dx + dz * dz;
    }

    private StationIndex() {
    }
}
