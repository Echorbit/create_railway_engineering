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
 * then keep it in step by hand.
 *
 * <p><b>Counted across the station, not along it.</b> The lanes of a station are the tracks lying
 * side by side; the direction a train runs along them says nothing about which lane it is in. The
 * ordering used to be by block position - x first, then z - which is the same thing only while the
 * platform happens to run north-south. Lay the same station east-west and every lane shares its z,
 * so the numbers came out ordered by <i>how far along the platform</i> each marker stood: the train
 * arriving from the west was told "lane 3" and the one from the east "lane 1", for the same two
 * tracks. So the station is given an axis of its own - the principal direction of its own markers,
 * which is across the tracks by construction, because that is the direction they are spread in -
 * and lanes are numbered along it, one way, for every approach.
 *
 * <p><b>A station is a place, not a name.</b> Two yards at opposite ends of a map may both be called
 * "North"; grouping by name alone would number their platforms as one station and hand a train the
 * lane number of a marker two hundred blocks away. Lanes are counted among same-named markers
 * within {@link #SPAN} of each other, which is a station's own size.
 *
 * <p>Server side only: the client has no graphs to ask.
 */
public final class StationIndex {

    /** How far apart same-named markers may stand and still be one station, in blocks. */
    private static final double SPAN = 64.0;

    /**
     * One named stop: where the marker stands, on which road of the station.
     *
     * <p>{@code x} and {@code z} are the graph's own position for the point rather than the block
     * centre, so a distance measured here agrees with the distance the route will actually run. The
     * block position is carried along because it is the identity of the marker - two roads of one
     * station can be a metre apart and still need telling apart.
     *
     * <p>{@code lanes} is how many roads the station has and {@code spacing} how far apart they are,
     * both measured at this marker. A console that knows only "lane 2" cannot tell the driver
     * whether the station has two roads or five, and cannot tell an adjacent lane from the far side
     * of the yard; with the spacing it can also refuse to call a marker on the next platform "the
     * one you are coming up to".
     */
    public record Mark(String name, int lane, int lanes, double spacing, double x, double z,
                       BlockPos pos) {
    }

    /**
     * The road number of one marker, among the markers of its own station on one graph.
     *
     * <p><b>Asked by the route search rather than by the console.</b> A plan ends at one marker, and
     * a window that offers several plans to the same station name has to say which road each one
     * arrives at - otherwise three ways to "st3" are three identical rows and the choice between
     * them is a guess. The numbering is the same one {@link #near} applies, computed here for a
     * point the caller already holds so a search does not have to sweep the world to label its own
     * answer.
     *
     * @return the mark, or null when the point carries no usable position
     */
    public static Mark markOf(TrackGraph graph, StationPoint point) {
        if (graph == null || point == null || point.edgeLocation == null
                || point.edgeLocation.getFirst() == null || point.blockEntityPos == null) {
            return null;
        }
        List<StationPoint> named = new ArrayList<>();
        for (StationPoint other : graph.getPoints(StationPoint.TYPE)) {
            if (other == null || other.edgeLocation == null
                    || other.edgeLocation.getFirst() == null || other.blockEntityPos == null) {
                continue;
            }
            if (other.name() == null || other.name().isBlank()) {
                continue;
            }
            named.add(other);
        }
        List<StationPoint> station = stationOf(point, named);
        double[] across = across(station);
        net.minecraft.world.phys.Vec3 there = point.edgeLocation.getFirst().getLocation();
        return new Mark(point.name(), lane(point, station, across), station.size(),
                spacing(station, across), there.x, there.z, point.blockEntityPos.immutable());
    }

    /** Every named stop within {@code maxDist} of a point, nearest first. */
    public static List<Mark> near(Level level, double x, double z, double maxDist) {        if (level == null || Create.RAILWAYS == null || !(maxDist > 0)) {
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
            if (named.isEmpty()) {
                continue;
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
                List<StationPoint> station = stationOf(point, named);
                double[] across = across(station);
                out.add(new Mark(point.name(), lane(point, station, across), station.size(),
                        spacing(station, across), there.x, there.z,
                        point.blockEntityPos.immutable()));
            }
        }
    }

    /** The markers that share this one's name and stand within a station's width of it. */
    private static List<StationPoint> stationOf(StationPoint point, List<StationPoint> named) {
        net.minecraft.world.phys.Vec3 here = point.edgeLocation.getFirst().getLocation();
        List<StationPoint> out = new ArrayList<>();
        for (StationPoint other : named) {
            if (other.edgeLocation == null || other.edgeLocation.getFirst() == null
                    || !other.name().equals(point.name())) {
                continue;
            }
            net.minecraft.world.phys.Vec3 there = other.edgeLocation.getFirst().getLocation();
            double dx = there.x - here.x;
            double dz = there.z - here.z;
            if (dx * dx + dz * dz <= SPAN * SPAN) {
                out.add(other);
            }
        }
        return out;
    }

    /**
     * The direction the roads of a station are laid out along, as a unit vector; null for one road.
     *
     * <p>The principal axis of the markers' own positions. Two parallel platform roads put their
     * markers side by side, so the direction they are spread in <i>is</i> across the tracks; the
     * direction along the platform has almost no spread at all and cannot win. That is what makes
     * this work for a station in any orientation, which block-position ordering did not, and it
     * needs no player to declare an axis.
     */
    private static double[] across(List<StationPoint> station) {
        if (station.size() < 2) {
            return null;
        }
        double mx = 0;
        double mz = 0;
        for (StationPoint point : station) {
            net.minecraft.world.phys.Vec3 there = point.edgeLocation.getFirst().getLocation();
            mx += there.x;
            mz += there.z;
        }
        mx /= station.size();
        mz /= station.size();
        double sxx = 0;
        double szz = 0;
        double sxz = 0;
        for (StationPoint point : station) {
            net.minecraft.world.phys.Vec3 there = point.edgeLocation.getFirst().getLocation();
            double dx = there.x - mx;
            double dz = there.z - mz;
            sxx += dx * dx;
            szz += dz * dz;
            sxz += dx * dz;
        }
        // Angle of the major axis of a 2x2 covariance; a circle has none, and then neither has a
        // station, so the block order below stands.
        double theta = 0.5 * Math.atan2(2 * sxz, sxx - szz);
        double ax = Math.cos(theta);
        double az = Math.sin(theta);
        if (Math.abs(sxx - szz) + 2 * Math.abs(sxz) < 1e-3 * station.size()) {
            return null;
        }
        // A line has two directions; take the one pointing east, so every station on a map numbers
        // its lanes the same way round rather than by whichever marker happened to be read first.
        boolean flip = Math.abs(ax) > 1e-9 ? ax < 0 : az < 0;
        if (flip) {
            ax = -ax;
            az = -az;
        }
        return new double[]{ax, az};
    }

    /** Which road of its station this marker is: one plus the ones before it across the station. */
    private static int lane(StationPoint point, List<StationPoint> station, double[] across) {
        if (station.size() < 2) {
            return 1;
        }
        double[] axis = across == null ? new double[]{1, 0} : across;
        net.minecraft.world.phys.Vec3 here = point.edgeLocation.getFirst().getLocation();
        double mine = here.x * axis[0] + here.z * axis[1];
        int lane = 1;
        for (StationPoint other : station) {
            if (other == point) {
                continue;
            }
            net.minecraft.world.phys.Vec3 there = other.edgeLocation.getFirst().getLocation();
            if (there.x * axis[0] + there.z * axis[1] < mine) {
                lane++;
            }
        }
        return lane;
    }

    /**
     * How far apart the station's roads stand, in blocks; 0 when it has only one.
     *
     * <p>The median of the gaps between neighbours rather than the mean, because a station with two
     * platforms and a siding a hundred blocks away should report the platform pitch: the console
     * uses this number to decide whether a marker is on the train's own road, and the answer has to
     * be about the roads, not about the yard.
     */
    private static double spacing(List<StationPoint> station, double[] across) {
        if (station.size() < 2) {
            return 0;
        }
        double[] axis = across == null ? new double[]{1, 0} : across;
        List<Double> at = new ArrayList<>(station.size());
        for (StationPoint point : station) {
            net.minecraft.world.phys.Vec3 there = point.edgeLocation.getFirst().getLocation();
            at.add(there.x * axis[0] + there.z * axis[1]);
        }
        at.sort(Double::compareTo);
        List<Double> gaps = new ArrayList<>(at.size() - 1);
        for (int i = 1; i < at.size(); i++) {
            gaps.add(at.get(i) - at.get(i - 1));
        }
        gaps.sort(Double::compareTo);
        return gaps.get(gaps.size() / 2);
    }

    private static double away(Mark mark, double x, double z) {
        double dx = mark.x() - x;
        double dz = mark.z() - z;
        return dx * dx + dz * dz;
    }

    private StationIndex() {
    }
}
