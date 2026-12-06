package com.echorbit.railwayengineering.logic.dispatch;

import com.echorbit.railwayengineering.logic.rail.BlockNetwork;
import com.echorbit.railwayengineering.logic.rail.PointMachineIndex;
import com.echorbit.railwayengineering.logic.rail.StationIndex;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * The track picture on a dispatch wall: the railway nearest the wall, redrawn as a station diagram.
 *
 * <p><b>A diagram, not a map.</b> The screens this copies are signal-box diagrams, and those are
 * not maps either: every road is a straight line, every parallel siding is its own row, and every
 * crossover is the diagonal between two rows. Drawn geographically a station that lies at an angle
 * becomes a staircase that says nothing about which road goes where, and a curved approach becomes
 * a wobble instead of a road.
 *
 * <p><b>Rows, then a run of rails.</b> Node positions are projected onto the network's principal
 * axis - the direction it is longest in - and onto the perpendicular. The first becomes x; the
 * second is clustered into rows, and the rows are spaced evenly rather than by their true offsets,
 * so two parallel roads stay two parallel lines even when the builder laid them three blocks apart
 * in one place and five in another. Every edge is then drawn between its two nodes, bent through a
 * 45 degree diagonal when the two ends sit on different rows: a crossover reads as a crossover, not
 * as a shallow ramp.
 *
 * <p><b>Everything is clamped into the band.</b> A coordinate that lands outside the diagram strip
 * is a piece of track the wall can never draw, and a picture made only of those is a wall that
 * stays blank with a correct title above it. Clamping costs a few blocks of fidelity on the ends and
 * guarantees that every drawn segment belongs to some cell.
 *
 * <p><b>Nearest network only.</b> A dimension can hold several railways that never meet; a wall
 * beside one of them showing all of them would be showing track a hundred kilometres away at the
 * same scale. The wall belongs to the network whose nodes come closest to it.
 *
 * <p>Server side: the client has no graph, and a wall's cells are drawn from the bytes this hands
 * over.
 */
public final class DispatchGeometry {

    /** Rows closer together than this, in blocks, are the same row. */
    private static final double ROW_TOLERANCE = 1.6;

    /** Most units between two rows; beyond this the picture would be needlessly tall. */
    private static final double ROW_PITCH = 7.0;

    /** Floors for the row pitch: below this two roads are one smear, so rows share instead. */
    private static final double MIN_PITCH = 4.0;

    /** How far from the wall a station name may be and still belong to its picture, in blocks. */
    private static final double STATION_REACH = 512;

    /** Most station names drawn; a picture with fifty is a picture of names. */
    private static final int STATION_MAX = 12;

    /** Most switch numbers drawn; each one is a label the reader has to read. */
    private static final int SWITCH_MAX = 40;

    /** One edge of track, already projected: a section number and its polyline in panel units. */
    public record Edge(int section, double[] xs, double[] ys) {
    }

    /** A switch, at its machine, as a point the panel can be clicked on and a number it is called. */
    public record SwitchMark(BlockPos pos, double x, double y, int number) {
    }

    /** A named stop, as a label above its place on the picture. */
    public record StationMark(String name, double x, double y) {
    }

    /** A block section's number, written on the longest piece of track that belongs to it. */
    public record SectionTag(String name, double x, double y) {
    }

    /**
     * The projection, kept because train positions and marks have to land on the same picture.
     *
     * <p>Rows are carried as the cluster centres plus the y each one is drawn at, so a point that
     * is not on a row - a train - is interpolated between the rows either side of it.
     */
    record Frame(double ux, double uz, double cx, double cz, double sMin, double sMax,
                 double padX, double xScale, double[] rowT, double[] rowY) {

        double x(double s) {
            return padX + (s - sMin) * xScale;
        }

        double y(double t) {
            int rows = rowT.length;
            if (rows == 0) {
                return 0;
            }
            if (rows == 1 || t <= rowT[0]) {
                return rowY[0];
            }
            if (t >= rowT[rows - 1]) {
                return rowY[rows - 1];
            }
            for (int i = 0; i + 1 < rows; i++) {
                if (t <= rowT[i + 1]) {
                    double span = rowT[i + 1] - rowT[i];
                    double k = span < 1.0e-6 ? 0 : (t - rowT[i]) / span;
                    return rowY[i] + (rowY[i + 1] - rowY[i]) * k;
                }
            }
            return rowY[rows - 1];
        }
    }

    /** A picture is for one wall at one size: two walls of the same size are two different yards. */
    private record Key(BlockPos origin, int w, int h) {
    }

    private static final Map<ResourceKey<Level>, Map<Key, Picture>> CACHE = new HashMap<>();
    private static long cachedStamp = Long.MIN_VALUE;

    /**
     * The picture of one wall.
     *
     * @param w      cells across
     * @param h      cells up
     * @param title  what the header says: the nearest station, or the network
     * @param edges  the track, in panel units
     * @param switches every machine that falls inside the picture, numbered
     * @param stations the names that fall inside the picture
     * @param tags   one number written on each block section
     * @param names  section index to its name, {@code S7} and so on
     * @param sectionIds the block section each index stands for; 0 is "no section"
     */
    public record Picture(int w, int h, String title, List<Edge> edges, List<SwitchMark> switches,
                          List<StationMark> stations, List<SectionTag> tags,
                          List<String> names, int[] sectionIds, Frame frame) {

        /** Where a world point lands on the panel, or null when there is no picture at all. */
        public double[] project(double x, double z) {
            if (frame == null) {
                return null;
            }
            double s = (x - frame.cx()) * frame.ux() + (z - frame.cz()) * frame.uz();
            double t = -(x - frame.cx()) * frame.uz() + (z - frame.cz()) * frame.ux();
            return new double[]{frame.x(s), frame.y(t)};
        }
    }

    private DispatchGeometry() {
    }

    /** The picture for a wall, rebuilt only when the railway under it changed. */
    public static Picture of(Level level, BlockPos origin, int w, int h) {
        long stamp = stamp();
        Map<Key, Picture> byLevel = CACHE.get(level.dimension());
        Key key = new Key(origin.immutable(), w, h);
        if (stamp == cachedStamp && byLevel != null && byLevel.containsKey(key)) {
            return byLevel.get(key);
        }
        if (stamp != cachedStamp) {
            CACHE.clear();
            cachedStamp = stamp;
        }
        Picture built = build(level, origin, w, h);
        CACHE.computeIfAbsent(level.dimension(), dimension -> new HashMap<>()).put(key, built);
        return built;
    }

    private static Picture empty(int w, int h, String title) {
        return new Picture(w, h, title, List.of(), List.of(), List.of(), List.of(), List.of(),
                new int[]{0}, null);
    }

    private static Picture build(Level level, BlockPos origin, int w, int h) {
        int width = DispatchLayout.width(w);
        int top = DispatchLayout.diagramTop(h);
        int bottom = DispatchLayout.diagramBottom(h);
        Vec3 wall = DispatchWall.center(level, new DispatchWall.Wall(origin, w, h));

        TrackGraph graph = nearest(level, wall);
        if (graph == null) {
            return empty(w, h, "NO RAILWAY");
        }

        Map<Long, TrackEdge> edges = edgesOf(graph);
        if (edges.isEmpty()) {
            return empty(w, h, "NO RAILWAY");
        }

        // Nodes, taken from the graph's own node table. Asking an edge for a point needs the edge
        // and the graph to agree on which nodes they are talking about; a node location cannot
        // disagree with itself, so the two ends of a rail are the one thing always available.
        Map<TrackNodeLocation, Vec3> nodes = new LinkedHashMap<>();
        for (TrackEdge edge : edges.values()) {
            putNode(nodes, edge.node1);
            putNode(nodes, edge.node2);
        }
        if (nodes.size() < 2) {
            return empty(w, h, "NO RAILWAY");
        }

        double cx = 0;
        double cz = 0;
        for (Vec3 point : nodes.values()) {
            cx += point.x;
            cz += point.z;
        }
        cx /= nodes.size();
        cz /= nodes.size();

        double xx = 0;
        double zz = 0;
        double xz = 0;
        for (Vec3 point : nodes.values()) {
            double dx = point.x - cx;
            double dz = point.z - cz;
            xx += dx * dx;
            zz += dz * dz;
            xz += dx * dz;
        }
        double theta = 0.5 * Math.atan2(2 * xz, xx - zz);
        double ux = Math.cos(theta);
        double uz = Math.sin(theta);
        // A principal axis has no direction of its own; fix it so two rebuilds agree, and so "left
        // of the diagram" is the same end of the line every time.
        if (ux < 0 || (ux == 0 && uz < 0)) {
            ux = -ux;
            uz = -uz;
        }

        Map<TrackNodeLocation, double[]> along = new HashMap<>();
        double sMin = Double.MAX_VALUE;
        double sMax = -Double.MAX_VALUE;
        List<Double> offsets = new ArrayList<>(nodes.size());
        for (Map.Entry<TrackNodeLocation, Vec3> entry : nodes.entrySet()) {
            Vec3 point = entry.getValue();
            double dx = point.x - cx;
            double dz = point.z - cz;
            double s = dx * ux + dz * uz;
            double t = -dx * uz + dz * ux;
            along.put(entry.getKey(), new double[]{s, t});
            sMin = Math.min(sMin, s);
            sMax = Math.max(sMax, s);
            offsets.add(t);
        }
        if (!(sMax > sMin)) {
            sMax = sMin + 1;
        }

        Collections.sort(offsets);
        List<Double> centres = new ArrayList<>();
        double sum = offsets.get(0);
        int count = 1;
        for (int i = 1; i < offsets.size(); i++) {
            double value = offsets.get(i);
            if (value - offsets.get(i - 1) > ROW_TOLERANCE) {
                centres.add(sum / count);
                sum = value;
                count = 1;
            } else {
                sum += value;
                count++;
            }
        }
        centres.add(sum / count);

        int rows;
        double[] rowT;
        double avail = Math.max(4.0, bottom - top);
        // A panel can only show so many roads: beyond that they would be drawn one on top of the
        // other in a smear. When the network has more distinct offsets than the wall has room for,
        // the offsets are spread evenly over the rows it does have and the roads share.
        int maxRows = Math.max(1, (int) Math.floor((avail - 1) / MIN_PITCH));
        double firstT = centres.get(0);
        double lastT = centres.get(centres.size() - 1);
        if (centres.size() <= maxRows) {
            rows = centres.size();
            rowT = new double[rows];
            for (int i = 0; i < rows; i++) {
                rowT[i] = centres.get(i);
            }
        } else {
            rows = maxRows;
            rowT = new double[rows];
            double span = Math.max(1.0e-6, lastT - firstT);
            for (int i = 0; i < rows; i++) {
                rowT[i] = firstT + span * i / (rows - 1);
            }
        }

        double[] rowY = new double[rows];
        double pitch = rows > 1 ? Math.min(ROW_PITCH, avail / (rows - 1)) : ROW_PITCH;
        pitch = Math.max(MIN_PITCH, pitch);
        double used = (rows - 1) * pitch;
        double base = top + Math.max(0, (avail - used) / 2);
        for (int i = 0; i < rows; i++) {
            rowY[i] = base + used - i * pitch;
        }

        double padX = DispatchLayout.MARGIN;
        double xScale = Math.max(1.0, width - 2.0 * padX) / (sMax - sMin);
        Frame frame = new Frame(ux, uz, cx, cz, sMin, sMax, padX, xScale, rowT, rowY);

        Map<TrackNodeLocation, double[]> at = new HashMap<>();
        for (Map.Entry<TrackNodeLocation, double[]> entry : along.entrySet()) {
            double s = entry.getValue()[0];
            double t = entry.getValue()[1];
            at.put(entry.getKey(), new double[]{
                    clamp(frame.x(s), 1, width - 1),
                    clamp(rowY[rowOf(rowT, t)], top + 1, bottom - 1)});
        }

        Set<Integer> sections = new LinkedHashSet<>();
        List<Edge> drawn = new ArrayList<>(edges.size());
        Map<Integer, double[]> longest = new HashMap<>();
        for (TrackEdge edge : edges.values()) {
            double[] a = at.get(edge.node1.getLocation());
            double[] b = at.get(edge.node2.getLocation());
            if (a == null || b == null) {
                continue;
            }
            int section = BlockNetwork.sectionOf(level, BlockNetwork.edgeKey(edge));
            if (section > 0) {
                sections.add(section);
            }
            double[] points = bend(a[0], a[1], b[0], b[1]);
            int countPoints = points.length / 2;
            double[] xs = new double[countPoints];
            double[] ys = new double[countPoints];
            for (int i = 0; i < countPoints; i++) {
                xs[i] = points[i * 2];
                ys[i] = points[i * 2 + 1];
            }
            drawn.add(new Edge(section, xs, ys));

            if (section > 0) {
                double length = 0;
                for (int i = 0; i + 1 < countPoints; i++) {
                    length += Math.hypot(xs[i + 1] - xs[i], ys[i + 1] - ys[i]);
                }
                double[] best = longest.get(section);
                if (best == null || length > best[0]) {
                    int middle = countPoints / 2;
                    longest.put(section, new double[]{length, xs[middle], ys[middle]});
                }
            }
        }
        if (drawn.isEmpty()) {
            return empty(w, h, "NO RAILWAY");
        }

        List<String> names = new ArrayList<>(sections.size() + 1);
        Map<Integer, Integer> index = new LinkedHashMap<>();
        names.add("");  // index 0 is "no section"
        for (int section : sections) {
            index.put(section, names.size());
            names.add("S" + section);
        }
        List<Edge> withIndex = new ArrayList<>(drawn.size());
        for (Edge edge : drawn) {
            Integer position = index.get(edge.section());
            withIndex.add(new Edge(position == null ? 0 : position, edge.xs(), edge.ys()));
        }

        List<StationIndex.Mark> nearby = StationIndex.near(level, wall.x, wall.z, STATION_REACH);
        List<StationMark> stations = new ArrayList<>();
        String title = "RAILWAY";
        for (StationIndex.Mark mark : nearby) {
            double[] point = framed(frame, mark.x(), mark.z(), width, top, bottom, 10);
            if (point == null) {
                continue;
            }
            if (stations.size() < STATION_MAX) {
                stations.add(new StationMark(mark.name(), point[0], point[1]));
            }
        }
        if (!nearby.isEmpty()) {
            title = nearby.get(0).name();
        }

        List<SwitchMark> switches = new ArrayList<>();
        List<SwitchMark> machines = new ArrayList<>();
        for (BlockPos pos : PointMachineIndex.all(level).keySet()) {
            double[] point = framed(frame, pos.getX() + 0.5, pos.getZ() + 0.5,
                    width, top, bottom, 2);
            if (point == null) {
                continue;
            }
            machines.add(new SwitchMark(pos, point[0], point[1], 0));
        }
        machines.sort((left, right) -> left.x() != right.x()
                ? Double.compare(left.x(), right.x())
                : Double.compare(left.y(), right.y()));
        // Odd numbers left to right, the way a signal box numbers the points on one end of a yard.
        for (int i = 0; i < machines.size() && i < SWITCH_MAX; i++) {
            SwitchMark machine = machines.get(i);
            switches.add(new SwitchMark(machine.pos(), machine.x(), machine.y(), 1 + i * 2));
        }

        List<SectionTag> tags = new ArrayList<>(longest.size());
        for (Map.Entry<Integer, double[]> entry : longest.entrySet()) {
            Integer position = index.get(entry.getKey());
            if (position == null) {
                continue;
            }
            double[] best = entry.getValue();
            tags.add(new SectionTag(names.get(position),
                    clamp(best[1], 3, width - 3), clamp(best[2], top + 4, bottom - 2)));
        }

        int[] sectionIds = new int[names.size()];
        for (Map.Entry<Integer, Integer> entry : index.entrySet()) {
            sectionIds[entry.getValue()] = entry.getKey();
        }
        return new Picture(w, h, title, List.copyOf(withIndex), List.copyOf(switches),
                List.copyOf(stations), List.copyOf(tags), List.copyOf(names), sectionIds, frame);
    }

    /**
     * A rail between two rows, bent through a 45 degree diagonal.
     *
     * <p>Straight when both ends share a row, since a road is a road; bent when they do not, because
     * a straight line between two rows is a ramp that reads as neither. A piece too short to hold a
     * diagonal twice its own height stays straight: an elbow with no room for the elbow is a kink.
     */
    private static double[] bend(double x0, double y0, double x1, double y1) {
        double dx = x1 - x0;
        double dy = y1 - y0;
        if (Math.abs(dy) < 0.05) {
            return new double[]{x0, y0, x1, y1};
        }
        double diagonal = Math.abs(dy);
        if (Math.abs(dx) < diagonal + 1.0) {
            return new double[]{x0, y0, x1, y1};
        }
        double sign = Math.signum(dx);
        double entry = x0 + (dx - diagonal * sign) / 2;
        return new double[]{x0, y0, entry, y0, entry + diagonal * sign, y1, x1, y1};
    }

    /**
     * A world point on the picture, clamped into the band.
     *
     * <p>Returns null when the point is further out than {@code slop}: a machine two hundred blocks
     * up the line would otherwise be pinned to the edge of the panel and read as if it were beside
     * the yard. Clamping what is left keeps every drawn mark inside a cell.
     */
    private static double[] framed(Frame frame, double x, double z, int width, int top, int bottom,
                                   double slop) {
        double s = (x - frame.cx()) * frame.ux() + (z - frame.cz()) * frame.uz();
        double t = -(x - frame.cx()) * frame.uz() + (z - frame.cz()) * frame.ux();
        double px = frame.x(s);
        double py = frame.y(t);
        if (px < -slop || px > width + slop || py < top - slop || py > bottom + slop) {
            return null;
        }
        return new double[]{clamp(px, 2, width - 2), clamp(py, top + 2, bottom - 2)};
    }

    private static double clamp(double value, double low, double high) {
        return value < low ? low : Math.min(value, high);
    }

    /** The row a perpendicular offset belongs to: the nearest one, ties to the lower. */
    private static int rowOf(double[] rowT, double t) {
        int best = 0;
        double gap = Double.MAX_VALUE;
        for (int i = 0; i < rowT.length; i++) {
            double here = Math.abs(rowT[i] - t);
            if (here < gap) {
                gap = here;
                best = i;
            }
        }
        return best;
    }

    private static void putNode(Map<TrackNodeLocation, Vec3> nodes, TrackNode node) {
        if (node == null) {
            return;
        }
        TrackNodeLocation location = node.getLocation();
        if (location == null || location.getLocation() == null) {
            return;
        }
        nodes.putIfAbsent(location, location.getLocation());
    }

    /** Every edge of one graph, keyed the way the section table keys them. */
    private static Map<Long, TrackEdge> edgesOf(TrackGraph graph) {
        Map<Long, TrackEdge> edges = new LinkedHashMap<>();
        for (TrackNodeLocation location : graph.getNodes()) {
            TrackNode node = graph.locateNode(location);
            if (node == null) {
                continue;
            }
            Map<TrackNode, TrackEdge> out = graph.getConnectionsFrom(node);
            if (out == null) {
                continue;
            }
            for (TrackEdge edge : out.values()) {
                if (edge == null || edge.isInterDimensional() || edge.node1 == null
                        || edge.node2 == null || edge.node1 == edge.node2
                        || edge.getLength() < 0.05) {
                    continue;
                }
                edges.putIfAbsent(BlockNetwork.edgeKey(edge), edge);
            }
        }
        return edges;
    }

    /** The graph whose track comes closest to the wall. */
    private static TrackGraph nearest(Level level, Vec3 at) {
        if (Create.RAILWAYS == null) {
            return null;
        }
        TrackGraph best = null;
        double bestDistance = 512 * 512;
        for (TrackGraph graph : Create.RAILWAYS.trackNetworks.values()) {
            if (graph == null || graph.isEmpty()) {
                continue;
            }
            for (TrackNodeLocation location : graph.getNodes()) {
                if (location.getDimension() != null
                        && !level.dimension().equals(location.getDimension())) {
                    continue;
                }
                Vec3 point = location.getLocation();
                double dx = point.x - at.x;
                double dz = point.z - at.z;
                double distance = dx * dx + dz * dz;
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = graph;
                }
            }
        }
        return best;
    }

    /** A fingerprint of the railway, so a picture is rebuilt exactly when the track changed. */
    private static long stamp() {
        if (Create.RAILWAYS == null) {
            return 7;
        }
        long stamp = 17;
        for (TrackGraph graph : Create.RAILWAYS.trackNetworks.values()) {
            if (graph == null || graph.isEmpty()) {
                continue;
            }
            stamp = stamp * 31 + graph.getChecksum();
            stamp = stamp * 31 + graph.id.hashCode();
        }
        return stamp;
    }

}
