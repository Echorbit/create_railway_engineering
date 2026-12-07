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

    /** Half the width of the picture, in blocks, when nothing else is asked for. */
    public static final int RADIUS = 256;

    /**
     * The widest picture a window may ask for, in blocks.
     *
     * <p><b>Why this is a request and not a constant.</b> The first version cut every picture at a
     * fixed two hundred and fifty-six blocks, which is about the length of a large station. A window
     * that can show eight hundred blocks across then showed a track that stopped a third of the way
     * to its edge - not because the railway ended, but because the bytes did. The reader can see
     * further, so the reader has to be able to ask for further.
     *
     * <p>A thousand blocks is the ceiling: past it a segment every four blocks is more bytes than a
     * panel is worth, and the answer to "I want to see the whole network" is the network map, not
     * this window.
     */
    public static final int MAX_RADIUS = 1024;

    /** The narrowest picture worth cutting; below this the window is better off keeping one. */
    public static final int MIN_RADIUS = 128;

    /**
     * Bumped when the byte layout changes, so an old saved picture is thrown away rather than read.
     *
     * <p>2: coordinates are signed shorts at one block per step, not bytes scaled to the radius. The
     * old layout spent a byte per coordinate by definition, which forced the step to grow with the
     * reach - at a two-hundred-block radius a step was a block and a half, enough to make a curve
     * into a staircase on a window that zooms out that far.
     *
     * <p>3: the clamp left over from layout 1 is gone. It held every coordinate to 256 blocks while
     * a window could ask for 1024, so at any reach past 256 a quarter of the picture collapsed onto
     * the frame and drew a long straight line along the edge of the map. Pictures saved as 2 are
     * thrown away with it: their bytes are the right width, the positions inside them are not.
     */
    public static final byte VERSION = 3;

    /**
     * Longest track drawn, in segments, for a picture of a given reach.
     *
     * <p>Eight bytes per segment. The budget used to be a flat hundred and sixty, which is about a
     * hundred and sixty blocks of plain line: on a window zoomed out to four hundred metres the
     * track simply stopped a third of the way across, as if the railway ended there. A flat budget
     * cannot serve pictures of different sizes - it either starves a wide one or wastes a narrow
     * one - so it now follows the reach: three segments per block of radius, which draws a line
     * right through the picture, capped so a thousand-block reach is a thirty-kilobyte packet and no
     * more.
     */
    private static int budget(int radius) {
        return Math.max(640, Math.min(4096, radius * 3));
    }

    /**
     * Stations carried alongside the picture.
     *
     * <p>Twelve was chosen for a disc a few hundred blocks across, where twelve was every station
     * there was. A window framed to a plan a kilometre long covers far more railway than that, and
     * the twelve nearest were the ones beside the train - the stations the plan actually calls at,
     * out at the far end, were cut off before the window ever saw them. Forty still fits in a packet
     * (names dominate, and a name is a few bytes) and still leaves the map readable.
     */
    public static final int MAX_STATIONS = 40;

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

    /**
     * A thing beside the railway that the map draws a state for: a point machine, or a block
     * section.
     *
     * <p><b>Position and state travel together but not at the same rate.</b> Where a switch or a
     * section is only changes when the railway is rebuilt, and that is when the picture is re-cut;
     * what state it is in changes with every wheel that rolls and every lever that is pulled. Sending
     * both together would put the slow half on the fast path, so the mark is carried with the picture
     * and the state is refreshed separately, in the order these marks were written.
     */
    public record TrackMark(int dx, int dz, int kind, int state, int number) {
    }

    /** A point machine. */
    public static final int MARK_SWITCH = 0;

    /** A block section. */
    public static final int MARK_SECTION = 1;

    /**
     * The machine's own lamp, verbatim.
     *
     * <p>Not a second vocabulary: a driver standing beside the box and a dispatcher looking at the
     * window have to read the same three states, and inventing a parallel set of words is how the
     * two start disagreeing.
     */
    public static final int SWITCH_DARK = 0;
    public static final int SWITCH_CLEAR = 1;
    public static final int SWITCH_FAULT = 2;

    /** A section nobody is standing on. */
    public static final int SECTION_CLEAR = 0;

    /** A section with one of this train's own cars on it. */
    public static final int SECTION_MINE = 1;

    /** A section somebody else's train is standing on. */
    public static final int SECTION_OTHER = 2;

    /** A section given to this train and still empty: the line ahead it has already been promised. */
    public static final int SECTION_HELD = 3;

    /** An edge with the distance that decides whether it survives the budget. */
    private record Candidate(TrackGraph graph, TrackEdge edge, double distance) {
    }

    /**
     * One car, as the stretch of railway it stands on.
     *
     * <p><b>Two points, because a car is rigid.</b> A car is one Sable sub-level joined to its
     * neighbours by couplers, not by hinges: whatever curve the line takes, that car is a straight
     * body and its footprint on the ground is the segment between its front and rear bogey. So the
     * whole train's occupation is a run of segments, one per car, and drawing them is drawing where
     * the train actually is - no interpolation, no assumed length, nothing that has to agree with a
     * blueprint.
     *
     * <p>Offsets are from the train's own centre rather than world coordinates: the reader draws
     * from wherever the train is now, so a copy that arrives a second late still puts the train in
     * the right place and only misplaces its ends by however far it curved in that second.
     */
    public record Car(float dx0, float dz0, float dx1, float dz1) {
    }

    /** Fixed-point scale for car offsets: an eighth of a block is finer than any map draws. */
    private static final float CAR_SCALE = 8f;

    public static byte[] encodeCars(List<Car> cars) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(VERSION);
        out.write(cars.size());
        for (Car car : cars) {
            for (float value : new float[]{car.dx0(), car.dz0(), car.dx1(), car.dz1()}) {
                int scaled = Math.round(value * CAR_SCALE);
                // Zig-zag, because a car behind the centre has negative offsets and a plain varint
                // would spend five bytes on every one of them.
                int zigzag = (scaled << 1) ^ (scaled >> 31);
                while ((zigzag & ~0x7F) != 0) {
                    out.write((zigzag & 0x7F) | 0x80);
                    zigzag >>>= 7;
                }
                out.write(zigzag);
            }
        }
        return out.toByteArray();
    }

    public static List<Car> decodeCars(byte[] data) {
        if (data == null || data.length < 2 || data[0] != VERSION) {
            return List.of();
        }
        List<Car> out = new ArrayList<>();
        int count = data[1] & 0xFF;
        int at = 2;
        for (int car = 0; car < count; car++) {
            float[] values = new float[4];
            for (int i = 0; i < 4; i++) {
                int zigzag = 0;
                int shift = 0;
                while (at < data.length) {
                    int b = data[at++] & 0xFF;
                    zigzag |= (b & 0x7F) << shift;
                    if ((b & 0x80) == 0) {
                        break;
                    }
                    shift += 7;
                    if (shift > 28) {
                        break;
                    }
                }
                int scaled = (zigzag >>> 1) ^ -(zigzag & 1);
                values[i] = scaled / CAR_SCALE;
            }
            out.add(new Car(values[0], values[1], values[2], values[3]));
        }
        return out;
    }

    private RouteMap() {
    }

    /**
     * Draw the track within {@link #RADIUS} of a point, as flat segments.
     *
     * @return the encoded picture; {@link #EMPTY} when there is no graph at all
     */
    public static byte[] capture(BlockPos origin) {
        return capture(origin, RADIUS);
    }

    /**
     * Draw the track within {@code radius} of a point, as flat segments.
     *
     * <p>The reach is the caller's because the reader's is: a window showing eight hundred blocks
     * asks for four hundred and fifty, a desk thumbnail showing a hundred asks for sixty. Cutting
     * every picture at one fixed radius is what made the window look as if the railway ended in the
     * middle of it.
     *
     * @param radius half the width of the picture, in blocks; clamped to
     *               {@link #MIN_RADIUS}..{@link #MAX_RADIUS}
     */
    public static byte[] capture(BlockPos origin, int radius) {
        byte[] picture = captureOrNull(origin, radius);
        return picture == null ? EMPTY : picture;
    }

    /**
     * The picture, or {@code null} when the walk could not be finished at all.
     *
     * <p><b>A walk that failed is not a picture that is empty.</b> Create rebuilds its graphs while
     * track is laid, pasted or loaded, and a walk that runs into the rebuild throws somewhere inside
     * the iteration. Reporting that as {@link #EMPTY} made the two indistinguishable to the caller,
     * which replaced a good picture with nothing, pushed it to the window, and then spent the next
     * five seconds before the timer offered another attempt - a map that blanks at random while a
     * player is building beside it. The null return says "ask again", which is what the next pass
     * does; a picture that is genuinely empty still comes back as {@link #EMPTY}.
     */
    public static byte[] captureOrNull(BlockPos origin, int radius) {
        if (Create.RAILWAYS == null) {
            return null;
        }
        try {
            return walk(origin, Math.max(MIN_RADIUS, Math.min(MAX_RADIUS, radius)));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static byte[] walk(BlockPos origin, int radius) {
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
                if (!within(loc.getX(), loc.getZ(), ox, oz, radius * 2)) {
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
                    if (distance <= radius) {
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
        int budget = budget(radius);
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
                if (outside(from.x - ox, radius) || outside(from.z - oz, radius)
                        || outside(to.x - ox, radius) || outside(to.z - oz, radius)) {
                    continue;
                }
                writeCoord(out, from.x - ox);
                writeCoord(out, from.z - oz);
                writeCoord(out, to.x - ox);
                writeCoord(out, to.z - oz);            }
        }
        return out.toByteArray();
    }

    /**
     * How many straight pieces one edge is drawn as: long edges and curves need more.
     *
     * <p>Four blocks a piece at every scale, capped so a single very long edge cannot eat the whole
     * budget. The old rule - four pieces for anything over twenty-four blocks - was written for a
     * one-block step, where a six-block piece was the finest the picture could show anyway; with a
     * one-block step now, it is the piece length that has to come down instead.
     */
    private static int pieces(double length) {
        return (int) Math.max(1, Math.min(16, Math.ceil(length / 4.0)));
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
        return stations(origin, RADIUS);
    }

    /**
     * Every station within the picture, nearest first, for a picture of a given reach.
     *
     * <p>The reach follows the picture rather than being fixed: a window zoomed out to a thousand
     * blocks would otherwise be ringed by an empty margin the lines had been cut for and the station
     * markers had not.
     */
    public static List<Station> stations(BlockPos origin, int radius) {
        List<Station> found = stationsOrNull(origin, radius);
        return found == null ? List.of() : found;
    }

    /**
     * The stations, or {@code null} when the walk failed and says nothing either way.
     *
     * <p>Same distinction as {@link #captureOrNull}: an empty list means "no station within the
     * picture", which is a fact, while a walk that died half way is not. Wiping the markers because
     * of the latter would leave a map without stops until the next pass, and the stops are what a
     * driver reads the map for.
     */
    public static List<Station> stationsOrNull(BlockPos origin, int radius) {
        if (Create.RAILWAYS == null) {
            return null;
        }
        try {
            return findStations(origin, Math.max(MIN_RADIUS, Math.min(MAX_RADIUS, radius)));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static List<Station> findStations(BlockPos origin, int radius) {
        int ox = origin.getX();
        int oz = origin.getZ();
        List<Station> found = new ArrayList<>();
        for (TrackGraph graph : Create.RAILWAYS.trackNetworks.values()) {
            if (graph == null) {
                continue;
            }
            for (StationPoint own : graph.getPoints(StationPoint.TYPE)) {
                addStation(found, own.getBlockEntityPos(), own.name(), true, ox, oz, radius);
            }
            for (GlobalStation station : graph.getPoints(EdgePointType.STATION)) {
                addStation(found, station.getBlockEntityPos(), station.name, false, ox, oz, radius);
            }
        }
        found.sort(Comparator.comparingDouble(Station::distance));
        return found.size() > MAX_STATIONS
                ? List.copyOf(found.subList(0, MAX_STATIONS))
                : List.copyOf(found);
    }

    private static void addStation(List<Station> into, BlockPos at, String name, boolean own,
                                   int ox, int oz, int radius) {
        if (at == null || name == null || name.isBlank()) {
            return;
        }
        int dx = at.getX() - ox;
        int dz = at.getZ() - oz;
        if ((double) dx * dx + (double) dz * dz > (double) radius * radius) {
            return;
        }
        into.add(new Station(name, dx, dz, own));
    }

    /** Bytes one segment occupies: four coordinates of two bytes each. */
    private static final int BYTES_PER_SEGMENT = 8;

    /**
     * Read segment {@code index} of the picture: {@code {x0, z0, x1, z1}} in blocks.
     *
     * <p><b>Indexed, not offset.</b> This used to take a byte offset, and both readers multiplied
     * by four instead of eight - the width of two coordinates rather than of a segment. Every
     * second read then started in the middle of a segment and finished in the next one, which drew
     * a line from the end of one piece of track to the start of an unrelated piece. On screen that
     * is long diagonals and triangles crossing the yard, and half the track missing. The offset is
     * this class's business, so callers now hand in a segment number and cannot get it wrong.
     */
    public static float[] segment(byte[] picture, int index) {
        int at = 1 + index * BYTES_PER_SEGMENT;
        return new float[]{
                readCoord(picture, at),
                readCoord(picture, at + 2),
                readCoord(picture, at + 4),
                readCoord(picture, at + 6),
        };
    }

    /** How many complete segments a picture holds. */
    public static int segments(byte[] picture) {
        if (picture == null || picture.length < 1 + BYTES_PER_SEGMENT || picture[0] != VERSION) {
            return 0;
        }
        return (picture.length - 1) / BYTES_PER_SEGMENT;
    }

    public static byte[] encodeStations(List<Station> stations) {
        // Stations travel in the same byte picture as the lines so a client never has to reconcile
        // two coordinate systems; names are the only part that needs more than a byte.
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (Station station : stations) {
            byte[] name = station.name().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            out.write(Math.min(name.length, 120));
            out.write(name, 0, Math.min(name.length, 120));
            writeCoord(out, station.dx());
            writeCoord(out, station.dz());
            out.write(station.own() ? 1 : 0);
        }
        return out.toByteArray();
    }

    public static List<Station> decodeStations(byte[] data) {
        List<Station> out = new ArrayList<>();
        int at = 0;
        while (at < data.length) {
            int length = data[at++] & 0xFF;
            if (at + length + 5 > data.length) {
                break;
            }
            String name = new String(data, at, length, java.nio.charset.StandardCharsets.UTF_8);
            at += length;
            int dx = readCoord(data, at);
            int dz = readCoord(data, at + 2);
            boolean own = data[at + 4] != 0;
            at += 5;
            out.add(new Station(name, dx, dz, own));
        }
        return out;
    }

    /**
     * Bytes per mark: two coordinates, a kind, a state and a number.
     *
     * <p>The number is two bytes because a section is numbered by the partition, and a large world
     * can number more of them than a byte holds. Truncating it would not merely mislabel a chip: the
     * state is refreshed against that number, and a wrapped one would paint the state of one block
     * onto another.
     */
    private static final int BYTES_PER_MARK = 8;

    /** How many marks one picture may carry; more than this would not be readable anyway. */
    public static final int MAX_MARKS = 255;

    public static byte[] encodeMarks(List<TrackMark> marks) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(VERSION);
        int count = Math.min(marks.size(), MAX_MARKS);
        out.write(count);
        for (int i = 0; i < count; i++) {
            TrackMark mark = marks.get(i);
            writeCoord(out, mark.dx());
            writeCoord(out, mark.dz());
            out.write(mark.kind() & 0xFF);
            out.write(mark.state() & 0xFF);
            writeCoord(out, mark.number());
        }
        return out.toByteArray();
    }

    public static List<TrackMark> decodeMarks(byte[] data) {
        if (data == null || data.length < 2 || data[0] != VERSION) {
            return List.of();
        }
        int count = data[1] & 0xFF;
        if (data.length < 2 + count * BYTES_PER_MARK) {
            return List.of();
        }
        List<TrackMark> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int at = 2 + i * BYTES_PER_MARK;
            out.add(new TrackMark(readCoord(data, at), readCoord(data, at + 2),
                    data[at + 4] & 0xFF, data[at + 5] & 0xFF, readCoord(data, at + 6)));
        }
        return List.copyOf(out);
    }

    /** Stations as NBT, for the block entity's own save. */
    public static ListTag writeStations(List<Station> stations) {
        ListTag list = new ListTag();
        for (Station station : stations) {
            CompoundTag tag = new CompoundTag();
            tag.putString("n", station.name());
            tag.putShort("x", (short) station.dx());
            tag.putShort("z", (short) station.dz());
            tag.putBoolean("o", station.own());
            list.add(tag);
        }
        return list;
    }

    public static List<Station> readStations(ListTag list) {
        List<Station> out = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            CompoundTag tag = list.getCompound(i);
            out.add(new Station(tag.getString("n"), tag.getShort("x"), tag.getShort("z"),
                    tag.getBoolean("o")));
        }
        return out;
    }

    private static boolean within(int x, int z, int ox, int oz, int reach) {
        double dx = x - ox;
        double dz = z - oz;
        return dx * dx + dz * dz <= (double) reach * reach;
    }

    private static boolean outside(double delta, int radius) {
        return Math.abs(delta) > radius;
    }

    /**
     * One coordinate, as a little-endian short at a step of one block.
     *
     * <p>The step no longer depends on the reach. Scaled bytes made sense while the picture was a
     * small inset on a desk: a hundred and twenty-eight blocks across, a step of one; the same
     * encoding at four times the reach would draw a curve as a staircase, which is exactly what a
     * window zoomed out is most likely to be looking at.
     */
    /**
     * One coordinate, one block per step, as a signed short.
     *
     * <p><b>No clamping to {@link #RADIUS}.</b> That clamp belonged to the old byte-per-coordinate
     * layout where the step had to grow with the reach; it outlived it and became a visible fault.
     * A window asking for a 332-block reach has segments out to 332, every one of them was clamped
     * to 256, and a whole quarter of the picture's track collapsed onto the line {@code dx = 256} -
     * which reads as a long straight road running along the edge of the map, connecting nothing.
     * The picture's own reach is what bounds these values (see {@code outside}), and a short holds
     * it with room to spare.
     */
    private static void writeCoord(ByteArrayOutputStream out, double delta) {
        int value = (int) Math.round(Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, delta)));
        out.write(value & 0xFF);
        out.write((value >> 8) & 0xFF);
    }

    private static short readCoord(byte[] data, int at) {
        return (short) ((data[at] & 0xFF) | (data[at + 1] & 0xFF) << 8);
    }
}
