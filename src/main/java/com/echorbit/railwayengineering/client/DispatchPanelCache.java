package com.echorbit.railwayengineering.client;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import com.echorbit.railwayengineering.CreateRailwayEngineering;
import net.minecraft.core.BlockPos;

/**
 * What each dispatch wall last sent, cut into the pieces each of its cells draws.
 *
 * <p><b>Cut once, on arrival.</b> A wall of twenty-four cells is twenty-four block entity renderers,
 * and every one of them would otherwise walk the whole picture looking for the part inside itself,
 * every frame. The picture arrives rarely; splitting it here - each track piece filed under the cell
 * that contains its middle - makes a frame cost only what that cell actually shows.
 *
 * <p>Two maps, because the picture and its contents arrive at different rates: geometry changes when
 * track is laid, state changes when a train moves. A cell is drawn from both, and either may be the
 * last thing that arrived.
 */
public final class DispatchPanelCache {

    /** One straight piece of track, filed under the cell that draws it. */
    public record Seg(float x0, float y0, float x1, float y1, int section) {
    }

    public record Switch(BlockPos pos, float x, float y, int number) {
    }

    /** A block section's number, written beside the piece of track it belongs to. */
    public record Tag(String name, float x, float y) {
    }

    public record Station(String name, float x, float y) {
    }

    public record Geometry(int w, int h, String title, List<String> names,
                           Map<Integer, List<Seg>> byCell, List<Switch> switches, List<Tag> tags,
                           List<Station> stations) {
    }

    public record Train(UUID car, String name, float x, float y, int state, float speed) {
    }

    public record State(String clock, List<Train> trains, int[] states, int[] points, int selected) {
    }

    private static final Map<BlockPos, Geometry> GEOMETRY = new ConcurrentHashMap<>();
    private static final Map<BlockPos, State> STATE = new ConcurrentHashMap<>();

    private DispatchPanelCache() {
    }

    public static Geometry geometry(BlockPos origin) {
        return GEOMETRY.get(origin);
    }

    public static State state(BlockPos origin) {
        return STATE.get(origin);
    }

    public static void putGeometry(BlockPos origin, byte[] data) {
        if (data.length == 0) {
            return;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int w = in.readInt();
            int h = in.readInt();
            String title = in.readUTF();
            int nameCount = in.readInt();
            List<String> names = new ArrayList<>(nameCount);
            for (int i = 0; i < nameCount; i++) {
                names.add(in.readUTF());
            }
            Map<Integer, List<Seg>> byCell = new HashMap<>();
            int edgeCount = in.readInt();
            for (int e = 0; e < edgeCount; e++) {
                int section = in.readInt();
                int points = in.readInt();
                float px = 0;
                float py = 0;
                for (int p = 0; p < points; p++) {
                    float x = in.readFloat();
                    float y = in.readFloat();
                    if (p > 0) {
                        int cell = cell(w, h, (px + x) / 2, (py + y) / 2);
                        if (cell >= 0) {
                            byCell.computeIfAbsent(cell, key -> new ArrayList<>(8))
                                    .add(new Seg(px, py, x, y, section));
                        }
                    }
                    px = x;
                    py = y;
                }
            }
            int switchCount = in.readInt();
            List<Switch> switches = new ArrayList<>(switchCount);
            for (int i = 0; i < switchCount; i++) {
                switches.add(new Switch(BlockPos.of(in.readLong()), in.readFloat(), in.readFloat(),
                        in.readInt()));
            }
            int tagCount = in.readInt();
            List<Tag> tags = new ArrayList<>(tagCount);
            for (int i = 0; i < tagCount; i++) {
                tags.add(new Tag(in.readUTF(), in.readFloat(), in.readFloat()));
            }
            int stationCount = in.readInt();
            List<Station> stations = new ArrayList<>(stationCount);
            for (int i = 0; i < stationCount; i++) {
                stations.add(new Station(in.readUTF(), in.readFloat(), in.readFloat()));
            }
            GEOMETRY.put(origin, new Geometry(w, h, title, List.copyOf(names), byCell,
                    List.copyOf(switches), List.copyOf(tags), List.copyOf(stations)));
            if (byCell.isEmpty()) {
                // A wall with a title and no track is a picture that went wrong somewhere between
                // the projection and the cells; saying so here beats staring at a blank screen.
                CreateRailwayEngineering.LOGGER.warn(
                        "Dispatch picture at {} is {}x{} ('{}') with {} edges but no drawable cell",
                        origin, w, h, title, edgeCount);
            }
        } catch (IOException ignored) {
            // A truncated picture is not a picture; keep the one already on the wall.
        }
    }

    public static void putState(BlockPos origin, byte[] data) {
        if (data.length == 0) {
            return;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            String clock = in.readUTF();
            int count = in.readInt();
            List<Train> trains = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                UUID car = new UUID(in.readLong(), in.readLong());
                String name = in.readUTF();
                float x = in.readFloat();
                float y = in.readFloat();
                int state = in.readByte();
                float speed = in.readFloat();
                trains.add(new Train(car, name, x, y, state, speed));
            }
            int sections = in.readInt();
            int[] states = new int[sections];
            for (int i = 0; i < sections; i++) {
                states[i] = in.readByte();
            }
            int switches = in.readInt();
            int[] points = new int[switches];
            for (int i = 0; i < switches; i++) {
                points[i] = in.readByte();
            }
            int selected = in.readInt();
            STATE.put(origin, new State(clock, List.copyOf(trains), states, points, selected));
        } catch (IOException ignored) {
            // Same as above: a half state is worse than the last whole one.
        }
    }

    /** Which cell owns a point, as {@code j * w + i}, or -1 outside the panel. */
    private static int cell(int w, int h, float x, float y) {
        int i = (int) Math.floor(x / 16.0f);
        int row = (int) Math.floor(y / 16.0f);
        if (i < 0 || i >= w || row < 0 || row >= h) {
            return -1;
        }
        return (h - 1 - row) * w + i;
    }

    /**
     * The rectangle of whatever is under the cursor, in panel units, or null.
     *
     * <p>Rects rather than a full hit test: the client only needs to know what to outline, and the
     * server does the deciding. Keeping the two tests the same shape is what stops a highlight from
     * appearing around something a click would not select.
     */
    public static double[] hover(BlockPos origin, double u, double v) {
        Geometry geometry = GEOMETRY.get(origin);
        State state = STATE.get(origin);
        if (geometry == null || state == null) {
            return null;
        }
        for (Train train : state.trains()) {
            double nameWidth = Math.min(46, train.name().length() * 4.2);
            if (u >= train.x() - 3 && u <= train.x() + 13 + 4 + nameWidth
                    && v >= train.y() - 4 && v <= train.y() + 9) {
                return new double[]{train.x() - 3, train.y() - 4, 13 + 7 + nameWidth, 13};
            }
        }
        for (Switch mark : geometry.switches()) {
            if (Math.abs(u - mark.x()) <= 5 && Math.abs(v - mark.y()) <= 5) {
                return new double[]{mark.x() - 5, mark.y() - 5, 10, 10};
            }
        }
        return null;
    }
}
