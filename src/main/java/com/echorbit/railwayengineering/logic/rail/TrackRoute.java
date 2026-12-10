package com.echorbit.railwayengineering.logic.rail;

import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.FriendlyByteBuf;

/**
 * A planned path along the railway, as a picture and as numbers.
 *
 * <p><b>One value, two readers.</b> A dispatcher wants the line drawn over the map and the length,
 * the turn count and the stops read off it; a driver - later, a machine - wants the same path to
 * follow. Both are here rather than being computed twice: the polyline the map draws is the polyline
 * something will eventually be steered along, so what is on the panel and what the train does cannot
 * drift apart.
 *
 * <p><b>A way ends at a road, not at a station.</b> A station with four platforms is one name and
 * four places to stand, and which of the four a plan arrives at is a fact about the plan rather than
 * about the station. {@link #lane} and {@link #lanes} carry it, numbered the way
 * {@code StationIndex} numbers the roads, so a window can say "lane 2 of 4" instead of offering
 * three unlabelled alternatives that all say the same station's name.
 *
 * <p><b>Stops carry their distance along the route.</b> A stop is not just a place, it is a place at
 * a point in the journey: {@code at} is how far along the line the platform sits, which is the
 * number a braking curve needs and the number a timetable prints. It costs one float to keep, and
 * recomputing it later means walking the whole polyline again.
 *
 * <p><b>A failed plan is a route too.</b> There is no route with no reason: a station that does not
 * exist, a network the engine is not on, a search that ran out of budget. Those travel in the same
 * value with a translation key in {@link #failure}, so the window has one thing to draw rather than
 * a null to remember to check.
 *
 * <p><b>The edge chain is the plan, and it stays on the server.</b> {@link #path} is the pieces of
 * track the search actually walked, in order, keyed the way the block partition keys them. It is
 * what a route is locking: a plan drawn as a polyline cannot say which of two parallel lines a
 * corner belongs to, and a route that claims the wrong block is worse than one that claims none. It
 * is not sent to the client - the window draws the line, and a line is all a drawn plan is - so
 * {@link #decode} leaves it empty and everything that needs it runs where the graph is.
 */
public record TrackRoute(List<Stop> stops, List<Point> line, double length, int edges, int turns,
                         String failure, List<Long> path, boolean reverseStart,
                         int lane, int lanes) {

    /** Bumped when the byte layout changes, so an old packet is dropped rather than misread. */
    private static final byte VERSION = 3;

    /** No route at all: not planned yet, or cleared. */
    public static final TrackRoute NONE =
            new TrackRoute(List.of(), List.of(), 0, 0, 0, null, List.of(), false, 0, 0);

    /** A point of the route, in world blocks. */
    public record Point(double x, double z) {
    }

    /**
     * One place the route calls at.
     *
     * @param name the station's name, as the marker holds it
     * @param at   distance along the route, in blocks from its start
     * @param x    the platform's own position, in world blocks
     * @param z    the same, south
     */
    public record Stop(String name, double at, double x, double z) {
    }

    public static TrackRoute failed(String key) {
        return new TrackRoute(List.of(), List.of(), 0, 0, 0, key, List.of(), false, 0, 0);
    }

    /** Whether there is a line to draw: fewer than two points cannot be one. */
    public boolean empty() {
        return line.size() < 2;
    }

    /** Whether this is a refusal rather than a route. */
    public boolean refused() {
        return failure != null && !failure.isEmpty();
    }

    /** The western edge of the route, in blocks; 0 for an empty one. */
    public double minX() {
        double value = Double.MAX_VALUE;
        for (Point point : line) {
            value = Math.min(value, point.x());
        }
        return value == Double.MAX_VALUE ? 0 : value;
    }

    public double maxX() {
        double value = -Double.MAX_VALUE;
        for (Point point : line) {
            value = Math.max(value, point.x());
        }
        return value == -Double.MAX_VALUE ? 0 : value;
    }

    public double minZ() {
        double value = Double.MAX_VALUE;
        for (Point point : line) {
            value = Math.min(value, point.z());
        }
        return value == Double.MAX_VALUE ? 0 : value;
    }

    public double maxZ() {
        double value = -Double.MAX_VALUE;
        for (Point point : line) {
            value = Math.max(value, point.z());
        }
        return value == -Double.MAX_VALUE ? 0 : value;
    }

    /**
     * Pack the route for the wire, with every position as an offset from an origin.
     *
     * <p>Offsets rather than absolute coordinates because a route is a few hundred points and a world
     * coordinate is a few million: a block offset from the map's origin is one or two bytes, and the
     * receiver already holds the origin. Successive points are then stored as differences, since a
     * polyline sampled every few blocks has small steps - which takes most of the points down to one
     * byte each.
     */
    public byte[] encode(int originX, int originZ) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeByte(VERSION);
        buf.writeUtf(failure == null ? "" : failure);
        // One flag byte rather than a boolean field's worth of padding: the layout of this record is
        // fixed, and a new byte at the end is the cheapest way to add a fact to it.
        buf.writeByte(reverseStart ? 1 : 0);
        buf.writeDouble(length);
        buf.writeVarInt(edges);
        buf.writeVarInt(turns);
        buf.writeVarInt(line.size());
        int previousX = 0;
        int previousZ = 0;
        for (Point point : line) {
            int x = (int) Math.round(point.x()) - originX;
            int z = (int) Math.round(point.z()) - originZ;
            buf.writeVarInt(x - previousX);
            buf.writeVarInt(z - previousZ);
            previousX = x;
            previousZ = z;
        }
        buf.writeVarInt(stops.size());
        for (Stop stop : stops) {
            buf.writeUtf(stop.name());
            buf.writeFloat((float) stop.at());
            buf.writeVarInt((int) Math.round(stop.x()) - originX);
            buf.writeVarInt((int) Math.round(stop.z()) - originZ);
        }
        // The road this way ends at, after the stops rather than before: a reader that does not know
        // the field exists reads a complete route and stops, which is the safe half of a short
        // packet - the version byte is what refuses the packet, and this is what keeps the refusal
        // from costing the route as well.
        buf.writeVarInt(Math.max(0, lane));
        buf.writeVarInt(Math.max(0, lanes));
        byte[] out = new byte[buf.readableBytes()];
        buf.readBytes(out);
        return out;
    }
    /** Unpack a route written by {@link #encode}; a packet that does not parse is no route at all. */
    public static TrackRoute decode(byte[] data, int originX, int originZ) {
        if (data == null || data.length < 2 || data[0] != VERSION) {
            return NONE;
        }
        try {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(data));
            buf.readByte();
            String failure = buf.readUtf();
            boolean reverseStart = buf.readByte() != 0;
            double length = buf.readDouble();
            int edges = buf.readVarInt();
            int turns = buf.readVarInt();
            int count = buf.readVarInt();
            if (count < 0 || count > 4096) {
                return NONE;
            }
            List<Point> line = new ArrayList<>(Math.max(0, Math.min(count, 256)));
            int x = 0;
            int z = 0;
            for (int i = 0; i < count; i++) {
                x += buf.readVarInt();
                z += buf.readVarInt();
                line.add(new Point(x + originX, z + originZ));
            }
            int stopCount = buf.readVarInt();
            if (stopCount < 0 || stopCount > 128) {
                return NONE;
            }
            List<Stop> stops = new ArrayList<>(stopCount);
            for (int i = 0; i < stopCount; i++) {
                String name = buf.readUtf();
                double at = buf.readFloat();
                int sx = buf.readVarInt() + originX;
                int sz = buf.readVarInt() + originZ;
                stops.add(new Stop(name, at, sx, sz));
            }
            int lane = buf.readVarInt();
            int lanes = buf.readVarInt();
            return new TrackRoute(List.copyOf(stops), List.copyOf(line), length, edges, turns,
                    failure.isEmpty() ? null : failure, List.of(), reverseStart, lane, lanes);
        } catch (RuntimeException e) {
            return NONE;
        }
    }
}
