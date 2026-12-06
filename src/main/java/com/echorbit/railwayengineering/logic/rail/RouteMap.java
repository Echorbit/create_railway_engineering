package com.echorbit.railwayengineering.logic.rail;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import com.simibubi.create.content.trains.signal.SingleBlockEntityEdgePoint;
import com.simibubi.create.content.trains.station.GlobalStation;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.phys.Vec3;

/**
 * A small picture of the track around a point, for the ATC unit's screen and its window.
 *
 * <p><b>Server side only, and quantised.</b> The client has no track graph - a graph lives with the
 * server's railway data, and a sub-level's coordinates mean nothing where the client would draw
 * them. So the server walks the graph once every few seconds and sends flat line segments, and both
 * the block's glass and its window are drawn from the same bytes. This is also why the picture is
 * coarsely quantised to a signed byte: a segment costs four bytes, and a few hundred of them fit in
 * a block entity update without turning an idle panel into a bandwidth leak.
 *
 * <p><b>Why segments rather than nodes.</b> A node pair drawn as a straight line would cut every
 * curve into its chord, and Create's track has a lot of curves. {@code TrackEdge.getPosition}
 * already resolves a curve through its bezier, so each edge is sampled and emitted as a run of short
 * straight pieces. Nothing here needs to know whether the piece it is sampling is curved.
 *
 * <p><b>Nearest first.</b> A radius of 128 blocks can hold more track than the budget allows, so the
 * edges are sorted by distance from the origin and the budget is spent from the inside out. A map
 * that shows the yard you are standing in and stops at the far end of it is more use than one that
 * thins everything evenly and shows nothing clearly.
 *
 * <p><b>World axes, not the vehicle's.</b> East is right and south is down, the way every map in the
 * game is drawn. Turning the picture to the engine's heading would make it spin under the reader
 * every time the train took a curve.
 */
public final class RouteMap {

    /** Half the width of the picture, in blocks. */
    public static final int RADIUS = 128;

    /** Bumped when the byte layout changes, so an old saved picture is thrown away rather than read. */
    public static final byte VERSION = 1;

    /** Longest track drawn, in segments. Four bytes per segment plus the version byte. */
    private static final int MAX_SEGMENTS = 160;

    /** Stations carried alongside the picture; more than a reader can hold at once is noise. */
    public static final int MAX_STATIONS = 12;

    /** An empty picture: the version byte and nothing else. */
    public static final byte[] EMPTY = {VERSION};

    /**
     * One named place on the graph, as the panel shows it.
     *
     * <p>Offsets are block offsets from the map's origin, already quantised the same way the lines
     * are, so a station marker lands on the line it belongs to within a block.
     */
    public record Station(String name, int dx, int dz, boolean own) {
        public double distance() {
            return Math.sqrt((double) dx * dx + (double) dz * dz);
        }
    }

    /** An edge with the distance that decides whether it survives the budget. */
    private record Candidate(TrackGraph graph, TrackEdge edge, double distance) {
    }

    private RouteMap() {
    }

    /**
     * Draw the track within {@link #RADIUS} of a point, as flat segments.
     *
     * @return the encoded picture; {@link #EMPTY} when there is no graph at all
     */
    public static byte[] capture(BlockPos origin) {
        if (Create.RAILWAYS == null) {
            return EMPTY;
        }
        try {
            return walk(origin);
        } catch (RuntimeException e) {
            // Create rebuilds its graphs while track is being laid, and a walk that runs into the
            // rebuild is simply early. The next pass, five seconds out, sees a settled graph.
            return EMPTY;
        }
    }

    private static byte[] walk(BlockPos origin) {
        int ox = origin.getX();
        int oz = origin.getZ();

        List<Candidate> candidates = new ArrayList<>();
        for (TrackGraph graph : Create.RAILWAYS.trackNetworks.values()) {
            if (graph == null || graph.isEmpty()) {
                continue;
            }
            for (TrackNodeLocation loc : graph.getNodes()) {
                // Nodes further out than the reach are skipped before the edge walk: an edge whose
                // both ends are outside the picture is not worth fetching, and the reach is wider
                // than the radius so that an edge crossing the edge of the picture still appears.
                if (!within(loc.getX(), loc.getZ(), ox, oz, RADIUS * 2)) {
                    continue;
                }
                TrackNode node = graph.locateNode(loc);
                if (node == null) {
                    continue;
                }
                for (TrackEdge edge : graph.getConnectionsFrom(node).values()) {
                    if (edge == null || edge.node1 == null || edge.node2 == null
                            || edge.isInterDimensional()) {
                        continue;
                    }
                    // Every edge is reachable from both of its ends; keep the half with the lower
                    // node id so it is sampled once rather than twice.
                    if (edge.node1.getNetId() > edge.node2.getNetId()) {
                        continue;
                    }
                    double distance = midDistance(graph, edge, ox, oz);
                    if (distance <= RADIUS) {
                        candidates.add(new Candidate(graph, edge, distance));
                    }
                }
            }
        }
        if (candidates.isEmpty()) {
            return EMPTY;
        }
        candidates.sort(Comparator.comparingDouble(Candidate::distance));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(VERSION);
        int budget = MAX_SEGMENTS;
        for (Candidate candidate : candidates) {
            int pieces = pieces(candidate.edge.getLength());
            if (budget < pieces) {
                break;
            }
            budget -= pieces;
            TrackGraph graph = candidate.graph;
            for (int i = 0; i < pieces; i++) {
                Vec3 from = candidate.edge.getPosition(graph, (double) i / pieces);
                Vec3 to = candidate.edge.getPosition(graph, (double) (i + 1) / pieces);
                if (from == null || to == null) {
                    continue;
                }
                // A piece that runs outside the picture is dropped rather than clamped: clamping
                // would hold it against the frame and draw a line along the edge where the track
                // actually leaves.
                if (outside(from.x - ox) || outside(from.z - oz)
                        || outside(to.x - ox) || outside(to.z - oz)) {
                    continue;
                }
                out.write(quantise(from.x - ox));
                out.write(quantise(from.z - oz));
                out.write(quantise(to.x - ox));
                out.write(quantise(to.z - oz));
            }
        }
        return out.toByteArray();
    }

    /** How many straight pieces one edge is drawn as: long edges and curves need more. */
    private static int pieces(double length) {
        if (length > 24.0) {
            return 4;
        }
        return length > 8.0 ? 2 : 1;
    }

    /**
     * The distance from the origin to the middle of an edge, on the ground plane.
     *
     * <p>The middle rather than the nearest end: a long edge whose ends are both far away can still
     * pass right beside the reader, and that is the edge they want to see.
     */
    private static double midDistance(TrackGraph graph, TrackEdge edge, int ox, int oz) {
        Vec3 mid = edge.getPosition(graph, 0.5);
        if (mid == null) {
            return Double.MAX_VALUE;
        }
        double dx = mid.x - ox;
        double dz = mid.z - oz;
        return Math.sqrt(dx * dx + dz * dz);
    }

    /**
     * Every station within the picture, nearest first.
     *
     * <p>Two kinds are collected: this mod's own station points, which hang off stop markers, and
     * Create's stations, because a railway is likely to have some of each and a map that hid one
     * kind would be wrong about where a train can stop.
     */
    public static List<Station> stations(BlockPos origin) {
        if (Create.RAILWAYS == null) {
            return List.of();
        }
        try {
            return findStations(origin);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static List<Station> findStations(BlockPos origin) {
        int ox = origin.getX();
        int oz = origin.getZ();
        List<Station> found = new ArrayList<>();
        for (TrackGraph graph : Create.RAILWAYS.trackNetworks.values()) {
            if (graph == null) {
                continue;
            }
            for (StationPoint own : graph.getPoints(StationPoint.TYPE)) {
                addStation(found, own.getBlockEntityPos(), own.name(), true, ox, oz);
            }
            for (GlobalStation station : graph.getPoints(EdgePointType.STATION)) {
                addStation(found, station.getBlockEntityPos(), station.name, false, ox, oz);
            }
        }
        found.sort(Comparator.comparingDouble(Station::distance));
        return found.size() > MAX_STATIONS
                ? List.copyOf(found.subList(0, MAX_STATIONS))
                : List.copyOf(found);
    }

    private static void addStation(List<Station> into, BlockPos at, String name, boolean own,
                                   int ox, int oz) {
        if (at == null || name == null || name.isBlank()) {
            return;
        }
        int dx = at.getX() - ox;
        int dz = at.getZ() - oz;
        if ((double) dx * dx + (double) dz * dz > (double) RADIUS * RADIUS) {
            return;
        }
        into.add(new Station(name, dx, dz, own));
    }

    /** Read one segment of the picture: {@code {x0, z0, x1, z1}} from {@code at}, in blocks. */
    public static float[] segment(byte[] picture, int at) {
        return new float[]{
                picture[at] * RADIUS / 127f,
                picture[at + 1] * RADIUS / 127f,
                picture[at + 2] * RADIUS / 127f,
                picture[at + 3] * RADIUS / 127f,
        };
    }

    /** How many complete segments a picture holds. */
    public static int segments(byte[] picture) {
        if (picture == null || picture.length < 5 || picture[0] != VERSION) {
            return 0;
        }
        return (picture.length - 1) / 4;
    }

    public static byte[] encodeStations(List<Station> stations) {
        // Stations travel in the same byte picture as the lines so a client never has to reconcile
        // two coordinate systems; names are the only part that needs more than a byte.
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (Station station : stations) {
            byte[] name = station.name().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            out.write(Math.min(name.length, 120));
            out.write(name, 0, Math.min(name.length, 120));
            out.write(quantise(station.dx()));
            out.write(quantise(station.dz()));
            out.write(station.own() ? 1 : 0);
        }
        return out.toByteArray();
    }

    public static List<Station> decodeStations(byte[] data) {
        List<Station> out = new ArrayList<>();
        int at = 0;
        while (at + 4 <= data.length) {
            int length = data[at++] & 0xFF;
            if (at + length + 3 > data.length) {
                break;
            }
            String name = new String(data, at, length, java.nio.charset.StandardCharsets.UTF_8);
            at += length;
            int dx = data[at++] * RADIUS / 127;
            int dz = data[at++] * RADIUS / 127;
            boolean own = data[at++] != 0;
            out.add(new Station(name, dx, dz, own));
        }
        return out;
    }

    /** Stations as NBT, for the block entity's own save. */
    public static ListTag writeStations(List<Station> stations) {
        ListTag list = new ListTag();
        for (Station station : stations) {
            CompoundTag tag = new CompoundTag();
            tag.putString("n", station.name());
            tag.putByte("x", quantise(station.dx()));
            tag.putByte("z", quantise(station.dz()));
            tag.putBoolean("o", station.own());
            list.add(tag);
        }
        return list;
    }

    public static List<Station> readStations(ListTag list) {
        List<Station> out = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            CompoundTag tag = list.getCompound(i);
            out.add(new Station(tag.getString("n"),
                    tag.getByte("x") * RADIUS / 127,
                    tag.getByte("z") * RADIUS / 127,
                    tag.getBoolean("o")));
        }
        return out;
    }

    private static boolean within(int x, int z, int ox, int oz, int reach) {
        double dx = x - ox;
        double dz = z - oz;
        return dx * dx + dz * dz <= (double) reach * reach;
    }

    private static boolean outside(double delta) {
        return Math.abs(delta) > RADIUS;
    }

    private static byte quantise(double delta) {
        long scaled = Math.round(delta * 127.0 / RADIUS);
        return (byte) Math.max(-127, Math.min(127, scaled));
    }
}
