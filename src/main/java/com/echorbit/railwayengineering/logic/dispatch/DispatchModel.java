package com.echorbit.railwayengineering.logic.dispatch;

import com.echorbit.railwayengineering.blockentity.AtcUnitBlockEntity;
import com.echorbit.railwayengineering.blockentity.DriverCabBlockEntity;
import com.echorbit.railwayengineering.logic.BogeyIndex;
import com.echorbit.railwayengineering.logic.Consist;
import com.echorbit.railwayengineering.logic.SableBogeys;
import com.echorbit.railwayengineering.logic.dispatch.DispatchGeometry.Picture;
import com.echorbit.railwayengineering.logic.rail.BlockNetwork;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * What a dispatch wall shows: the picture, the trains on it, and what each block is doing.
 *
 * <p><b>Two rates, two payloads.</b> The track picture changes when somebody lays or breaks track -
 * minutes apart - while trains move every tick. Sending the picture four times a second would be
 * paying for the whole yard to watch one train roll through it. So the geometry travels once, when
 * its fingerprint changes, and a small state packet carries the trains, the block colours and the
 * selection on a short timer.
 *
 * <p><b>Names, not ids, on the wire.</b> The client has no railway data; a section number is enough
 * only because the picture already said what S7 is. A train is named by the lead locomotive's train
 * number, which is what a dispatcher calls it.
 *
 * <p>Server side; every number here is panel units, the grid in {@link DispatchLayout}.
 */
public final class DispatchModel {

    /** A train as the panel draws it: where it is, what it is called, what it is doing. */
    public record Train(UUID car, String name, double x, double y, int state, double speed) {
    }

    /** One complete frame: the picture and everything on it. */
    public record Model(Picture picture, List<Train> trains, int[] states, int[] points,
                        int selected, String clock) {

        public int width() {
            return DispatchLayout.width(picture.w());
        }

        public int height() {
            return DispatchLayout.height(picture.h());
        }

        public Train selectedTrain() {
            return selected >= 0 && selected < trains.size() ? trains.get(selected) : null;
        }
    }

    /** What is under a click, or {@link #NONE}. */
    public record Hit(int kind, int index, BlockPos machine, String station, UUID car) {

        public static final int NONE = -1;
        public static final int TRAIN = 0;
        public static final int SWITCH = 1;
        public static final int STATION = 2;
        public static final int AUTO = 3;
        public static final int STOP = 4;

        public static final Hit MISS = new Hit(NONE, -1, null, "", null);

        public boolean missed() {
            return kind == NONE;
        }
    }

    /** Section colours, as the state packet carries them. */
    public static final int FREE = 0;
    public static final int OCCUPIED = 1;
    public static final int RESERVED = 2;

    private static final int TRAIN_MAX = 16;

    private DispatchModel() {
    }

    // ---------------------------------------------------------------- building

    public static Model build(Level level, BlockPos origin, int w, int h, UUID selected) {
        Picture picture = DispatchGeometry.of(level, origin, w, h);
        int[] states = new int[picture.names().size()];
        for (int i = 1; i < states.length; i++) {
            int id = picture.sectionIds()[i];
            BlockNetwork.State state = BlockNetwork.state(level, id, null);
            states[i] = state.cars() > 0 ? OCCUPIED
                    : BlockNetwork.held(level, id) ? RESERVED : FREE;
        }

        int[] points = new int[picture.switches().size()];
        java.util.Map<BlockPos, com.echorbit.railwayengineering.blockentity.PointMachineBlockEntity> machines =
                com.echorbit.railwayengineering.logic.rail.PointMachineIndex.all(level);
        for (int i = 0; i < points.length; i++) {
            var machine = machines.get(picture.switches().get(i).pos());
            points[i] = machine == null ? -1 : machine.target();
        }

        List<Train> trains = trains(level, picture);
        int at = 0;
        if (selected != null) {
            for (int i = 0; i < trains.size(); i++) {
                if (trains.get(i).car().equals(selected)) {
                    at = i;
                }
            }
        }
        return new Model(picture, trains, states, points, at, clock(level));
    }

    /**
     * Every consist whose lead locomotive has a desk, one entry each.
     *
     * <p>Walked from the block entities on each car rather than from a registry of trains: a wall
     * has to show a train that has never spoken to anything, and the only thing that knows where it
     * is is the car it stands on.
     */
    private static List<Train> trains(Level level, Picture picture) {
        Map<UUID, Map<BlockPos, BlockEntity>> byCar = SableBogeys.blocksBySubLevel(level);
        if (byCar.isEmpty()) {
            return List.of();
        }
        Map<UUID, double[]> centers = new HashMap<>();
        for (BogeyIndex.Hit hit : BogeyIndex.hits(level)) {
            if (hit.car() == null) {
                continue;
            }
            double[] sum = centers.computeIfAbsent(hit.car(), key -> new double[3]);
            sum[0] += hit.x();
            sum[1] += hit.z();
            sum[2] += 1;
        }

        List<Train> found = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (Map.Entry<UUID, Map<BlockPos, BlockEntity>> entry : byCar.entrySet()) {
            DriverCabBlockEntity cab = cab(entry.getValue());
            if (cab == null || cab.isRemoved()) {
                continue;
            }
            Consist.Info info = Consist.of(level, cab);
            if (!info.isLead(cab) || info.lead() == null
                    || !seen.add(info.lead().getBlockPos().asLong())) {
                continue;
            }
            double x = 0;
            double z = 0;
            int n = 0;
            for (UUID car : info.subLevels()) {
                double[] sum = centers.get(car);
                if (sum != null) {
                    x += sum[0];
                    z += sum[1];
                    n += (int) sum[2];
                }
            }
            if (n == 0) {
                continue;
            }
            double[] at = picture.project(x / n, z / n);
            if (at == null || at[0] < 0 || at[0] > DispatchLayout.width(picture.w())
                    || at[1] < DispatchLayout.diagramTop(picture.h()) - 4
                    || at[1] > DispatchLayout.diagramBottom(picture.h()) + 2) {
                continue;
            }
            AtcUnitBlockEntity atc = atc(entry.getValue());
            String name = cab.trainName();
            if (name.isEmpty()) {
                name = cab.displayName();
            }
            int state = atc == null ? 0 : atc.autoRunning() ? 1 : atc.routeStateIndex() == 1 ? 2 : 0;
            double speed = atc == null ? 0 : atc.speedMps();
            found.add(new Train(entry.getKey(), name, at[0], at[1], state, speed));
            if (found.size() >= TRAIN_MAX) {
                break;
            }
        }
        found.sort(Comparator.comparing(Train::name));
        return List.copyOf(found);
    }

    private static DriverCabBlockEntity cab(Map<BlockPos, BlockEntity> blocks) {
        for (BlockEntity be : blocks.values()) {
            if (be instanceof DriverCabBlockEntity cab) {
                return cab;
            }
        }
        return null;
    }

    private static AtcUnitBlockEntity atc(Map<BlockPos, BlockEntity> blocks) {
        for (BlockEntity be : blocks.values()) {
            if (be instanceof AtcUnitBlockEntity atc) {
                return atc;
            }
        }
        return null;
    }

    private static String clock(Level level) {
        long time = level.getDayTime();
        long day = time / 24000L + 1;
        int ofDay = (int) (time % 24000L);
        int hours = (ofDay / 1000 + 6) % 24;
        int minutes = (int) ((ofDay % 1000) * 60L / 1000L);
        return "D" + day + " " + String.format(java.util.Locale.ROOT, "%02d:%02d", hours, minutes);
    }

    // ---------------------------------------------------------------- clicking

    /**
     * What lies under a point, tested from the smallest thing to the largest.
     *
     * <p>Trains before switches before names: a train standing at a station must be selectable
     * without the name swallowing the click, and a switch beside a platform must be throwable
     * without selecting the train that covers its label.
     */
    public static Hit hit(Model model, double u, double v) {
        for (int i = 0; i < model.trains().size(); i++) {
            Train train = model.trains().get(i);
            double nameWidth = Math.min(46, train.name().length() * 4.2);
            if (u >= train.x() - 3 && u <= train.x() + DispatchLayout.TRAIN_W + 4 + nameWidth
                    && v >= train.y() - 4 && v <= train.y() + DispatchLayout.TRAIN_H + 4) {
                return new Hit(Hit.TRAIN, i, null, "", train.car());
            }
        }
        for (int i = 0; i < model.picture().switches().size(); i++) {
            DispatchGeometry.SwitchMark mark = model.picture().switches().get(i);
            if (Math.abs(u - mark.x()) <= 5 && Math.abs(v - mark.y()) <= 5) {
                return new Hit(Hit.SWITCH, i, mark.pos(), "", null);
            }
        }
        for (int i = 0; i < model.picture().stations().size(); i++) {
            DispatchGeometry.StationMark mark = model.picture().stations().get(i);
            double width = Math.max(12, mark.name().length() * 3.8);
            if (u >= mark.x() - width / 2 && u <= mark.x() + width / 2
                    && v >= mark.y() - 9 && v <= mark.y() + 1) {
                return new Hit(Hit.STATION, i, null, mark.name(), null);
            }
        }
        if (DispatchLayout.inside(DispatchLayout.autoButton(model.picture().w(), model.picture().h()), u, v)) {
            return new Hit(Hit.AUTO, -1, null, "", null);
        }
        if (DispatchLayout.inside(DispatchLayout.stopButton(model.picture().w(), model.picture().h()), u, v)) {
            return new Hit(Hit.STOP, -1, null, "", null);
        }
        return Hit.MISS;
    }

    // ---------------------------------------------------------------- encoding

    /** The picture as bytes: sections, edges, switches and names. Sent when it changes. */
    public static byte[] encodeGeometry(Model model) {
        Picture picture = model.picture();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(4096);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(picture.w());
            out.writeInt(picture.h());
            out.writeUTF(picture.title());
            out.writeInt(picture.names().size());
            for (String name : picture.names()) {
                out.writeUTF(name);
            }
            out.writeInt(picture.edges().size());
            for (DispatchGeometry.Edge edge : picture.edges()) {
                out.writeInt(edge.section());
                out.writeInt(edge.xs().length);
                for (int i = 0; i < edge.xs().length; i++) {
                    out.writeFloat((float) edge.xs()[i]);
                    out.writeFloat((float) edge.ys()[i]);
                }
            }
            out.writeInt(picture.switches().size());
            for (DispatchGeometry.SwitchMark mark : picture.switches()) {
                out.writeLong(mark.pos().asLong());
                out.writeFloat((float) mark.x());
                out.writeFloat((float) mark.y());
                out.writeInt(mark.number());
            }
            out.writeInt(picture.tags().size());
            for (DispatchGeometry.SectionTag tag : picture.tags()) {
                out.writeUTF(tag.name());
                out.writeFloat((float) tag.x());
                out.writeFloat((float) tag.y());
            }
            out.writeInt(picture.stations().size());
            for (DispatchGeometry.StationMark mark : picture.stations()) {
                out.writeUTF(mark.name());
                out.writeFloat((float) mark.x());
                out.writeFloat((float) mark.y());
            }
        } catch (IOException e) {
            return new byte[0];
        }
        return bytes.toByteArray();
    }

    /** Trains, block colours, clock and selection: the part that moves. */
    public static byte[] encodeState(Model model) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(512);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeUTF(model.clock());
            out.writeInt(model.trains().size());
            for (Train train : model.trains()) {
                out.writeLong(train.car().getMostSignificantBits());
                out.writeLong(train.car().getLeastSignificantBits());
                out.writeUTF(train.name());
                out.writeFloat((float) train.x());
                out.writeFloat((float) train.y());
                out.writeByte(train.state());
                out.writeFloat((float) train.speed());
            }
            out.writeInt(model.states().length);
            for (int state : model.states()) {
                out.writeByte(state);
            }
            out.writeInt(model.points().length);
            for (int point : model.points()) {
                out.writeByte(point);
            }
            out.writeInt(model.selected());
        } catch (IOException e) {
            return new byte[0];
        }
        return bytes.toByteArray();
    }

    public static DataInputStream reader(byte[] data) {
        return new DataInputStream(new ByteArrayInputStream(data));
    }
}
