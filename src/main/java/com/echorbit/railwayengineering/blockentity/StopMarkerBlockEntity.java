package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.block.StopMarkerBlock;
import com.echorbit.railwayengineering.logic.GogglePanel;
import com.echorbit.railwayengineering.logic.StationStop;
import com.echorbit.railwayengineering.logic.rail.StationPoint;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.content.trains.graph.TrackGraphLocation;
import com.simibubi.create.content.trains.graph.TrackGraphHelper;
import com.simibubi.create.content.trains.track.ITrackBlock;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Block entity of a stop marker: it runs {@link StationStop} and publishes the result.
 *
 * <p>Everything that decides the braking lives in {@code StationStop}; this class only bridges it to
 * the world -- the blockstate {@code ACTIVE} flag, the saved deceleration step, and the goggle panel.
 * The split matters because the stopping logic is the part that has to be reasoned about (and
 * changed) as a control law, and it must not accumulate block-entity concerns.
 *
 * <p><b>The panel updates on a timer, not every tick.</b> The blockstate flag is a real block update
 * and is written only when it changes -- never per tick. The numeric readout is sent to the client
 * four times a second while the marker is doing something, which is enough for a player to watch the
 * approach and read the brake level, and is not a packet per tick per marker along a platform.
 */
public class StopMarkerBlockEntity extends TrackBlockEntity implements IHaveGoggleInformation {
    private static final String TAG_STEP = "decel_step";
    private static final String TAG_PHASE = "phase";
    private static final String TAG_DISTANCE = "distance";
    private static final String TAG_SPEED = "speed";
    private static final String TAG_TARGET = "target";
    private static final String TAG_LEVEL = "level";
    private static final String TAG_COUNT = "bogeys";
    private static final String TAG_STATION_NAME = "stationName";
    private static final String TAG_POINT = "stationPoint";

    /** Ticks between client readout packets. 4 = 5 Hz, enough to read an approach as it happens. */
    private static final int SYNC_PERIOD = 4;

    /** Ticks between looks for this marker's station point on the graph. */
    private static final int POINT_PERIOD = 20;

    private final StationStop stop = new StationStop();

    /** The station this marker stands for; empty until the player names it. */
    private String stationName = "";

    /** Id of the station point this marker owns, or null before it has been placed on a graph. */
    private UUID pointId;

    /** The point itself, while this marker is on a graph; server only, not persisted. */
    private StationPoint point;

    private int pointTimer;
    /** What the client was last told; the server copy is what the panel is built from. */
    private StationStop.Phase phase = StationStop.Phase.IDLE;
    private double distance = Double.NaN;
    private double speedMps;
    private double targetMps;
    private int level;
    private int bogeys;
    private int syncTimer;
    /** What the client was last told, so a state change is never left waiting for the next period. */
    private StationStop.Phase sentPhase = StationStop.Phase.IDLE;
    private int sentLevel;

    public StopMarkerBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.STOP_MARKER.get(), pos, state);
    }

    public StationStop stop() {
        return stop;
    }

    /** Wrench: advance the deceleration step and tell the player what it now is. */
    public double cycleStep() {
        double value = stop.cycleStep();
        notifyUpdate();
        return value;
    }

    /** Empty hand: let the train go. */
    public void release() {
        stop.release(worldPosition);
        publish();
        sendData();
    }

    public void clear() {
        stop.clear(worldPosition);
        detachStation();
    }

    // ---------------------------------------------------------------- the station this marker is

    /** The name of the station standing here; empty until a player gives it one. */
    public String stationName() {
        return stationName;
    }

    /**
     * Name the station this marker stands for.
     *
     * <p>Naming the marker names the station: the point on the graph carries the same string, so a
     * route and a sign and a driver on the radio are all talking about one thing. Returns the name
     * as stored - trimmed, cut to length, and empty when it was cleared - so a caller can echo it
     * back without guessing what was kept.
     */
    public String setStationName(String raw) {
        String next = StationPoint.clean(raw);
        if (next.equals(stationName)) {
            return stationName;
        }
        stationName = next;
        if (point != null) {
            point.setName(next);
        }
        notifyUpdate();
        return stationName;
    }

    /**
     * Keep this marker's station point on the graph.
     *
     * <p><b>Rebuilt rather than assumed.</b> A point can go missing for three different reasons: the
     * marker has just been placed, the graph it was on was rebuilt when track was laid or cut, or a
     * save was written before the point existed. All three look the same from here - the id is not
     * on the graph - and all three have the same answer, which is to put a point back with the same
     * id. Looking once a second is enough: a station that appears a second late is a station nobody
     * is standing at yet.
     *
     * <p>The axes come from Create's own track interface, not from the marker's blockstate: they are
     * the vectors the graph is built from, so the point lands on the edge the rails are actually on
     * rather than on a guess at where the rail line ought to be.
     */
    private void maintainStationPoint(Level level) {
        BlockState state = getBlockState();
        if (!(state.getBlock() instanceof ITrackBlock track)) {
            return;
        }
        List<Vec3> axes = track.getTrackAxes(level, worldPosition, state);
        if (axes.isEmpty()) {
            return;
        }
        TrackGraphLocation location = TrackGraphHelper.getGraphLocationAt(level, worldPosition,
                Direction.AxisDirection.POSITIVE, axes.get(0));
        if (location == null || location.graph == null) {
            return;
        }
        if (pointId != null) {
            StationPoint known = location.graph.getPoint(StationPoint.TYPE, pointId);
            if (known != null) {
                point = known;
                if (!stationName.equals(known.name())) {
                    known.setName(stationName);
                }
                return;
            }
        }
        StationPoint fresh = StationPoint.TYPE.create();
        fresh.setId(pointId == null ? UUID.randomUUID() : pointId);
        fresh.blockEntityAdded(this, false);
        fresh.setLocation(location.edge, location.position);
        fresh.setName(stationName);
        location.graph.addPoint(StationPoint.TYPE, fresh);
        location.graph.markDirty();
        point = fresh;
        pointId = fresh.getId();
        notifyUpdate();
    }

    /** Take the station off the graph, as breaking the marker does. */
    private void detachStation() {
        if (point != null) {
            point.detach();
        }
        point = null;
        pointId = null;
    }

    @Override
    public void tick() {
        super.tick();
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        BlockPos pos = worldPosition;
        BlockState state = getBlockState();
        // External tools editing the chunk bypass onRemove, leaving a stray block entity
        if (!(level.getBlockState(pos).getBlock() instanceof StopMarkerBlock)) {
            level.removeBlockEntity(pos);
            return;
        }
        if (!RetarderTrackBlock.isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            return;
        }

        double[] dir = RetarderTrackBlock.trackDirection(state);
        StationStop.Snapshot now = stop.tick(level, pos, dir[0], dir[1]);
        publish(now);

        if (++pointTimer >= POINT_PERIOD) {
            pointTimer = 0;
            maintainStationPoint(level);
        }

        // The lamp follows the control law: lit whenever brake is being applied or held
        boolean active = now.level() > 0;
        if (state.getValue(StopMarkerBlock.ACTIVE) != active) {
            level.setBlock(pos, state.setValue(StopMarkerBlock.ACTIVE, active), Block.UPDATE_ALL);
        }

        // A state change goes out at once -- otherwise a marker that has just let a train go keeps
        // reading "braking" on the panel for a quarter of a second, and a marker that has just taken
        // a train in reads "idle" until the first periodic packet. Between changes the readout is a
        // continuous number, so it is sampled on a timer instead of every tick.
        if (now.phase() != sentPhase || now.level() != sentLevel) {
            sentPhase = now.phase();
            sentLevel = now.level();
            syncTimer = 0;
            sendData();
        } else if (now.phase() != StationStop.Phase.IDLE
                && now.phase() != StationStop.Phase.BYPASS
                && ++syncTimer >= SYNC_PERIOD) {
            syncTimer = 0;
            sendData();
        }
    }

    private void publish(StationStop.Snapshot now) {
        phase = now.phase();
        distance = now.distance();
        speedMps = now.speedMps();
        targetMps = now.targetMps();
        level = now.level();
        bogeys = now.bogeyCount();
    }

    private void publish() {
        publish(stop.snapshot());
    }

    /**
     * Engineer's Goggles panel.
     *
     * <p>Rows are ordered the way a driver reads them: what the marker is doing, how far the head is
     * from the mark, how fast it is going against what the curve allows, then the brake and the
     * setting. The three of them together are the whole verification of P1 -- whether the profile is
     * being followed (speed against target), whether the geometry is right (distance), and whether
     * the brake is actually doing anything (level).
     */
    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        if (!(getBlockState().getBlock() instanceof StopMarkerBlock)) {
            return false;
        }
        tooltip.add(GogglePanel.row(Component.translatable(
                "create_railway_engineering.goggles.stop.title")));
        tooltip.add(GogglePanel.row(stationRow()));
        tooltip.add(GogglePanel.row(phaseRow()));
        if (Double.isFinite(distance)) {
            boolean past = distance < 0;
            tooltip.add(GogglePanel.row(Component.translatable(past
                            ? "create_railway_engineering.goggles.stop.past"
                            : "create_railway_engineering.goggles.stop.distance",
                    blocks(Math.abs(distance)))
                    .withStyle(past ? ChatFormatting.RED : ChatFormatting.GRAY)));
        }
        tooltip.add(GogglePanel.row(Component.translatable(
                "create_railway_engineering.goggles.stop.speed", mps(speedMps), mps(targetMps))));
        tooltip.add(GogglePanel.row(Component.translatable(
                "create_railway_engineering.goggles.stop.brake", level)));
        tooltip.add(GogglePanel.row(Component.translatable(
                "create_railway_engineering.goggles.stop.decel",
                String.format(Locale.ROOT, "%.1f", stop.decel()))));
        tooltip.add(GogglePanel.row(Component.translatable(
                        "create_railway_engineering.goggles.stop.bogeys", bogeys)
                .withStyle(ChatFormatting.DARK_GRAY)));
        return true;
    }

    /**
     * The phase row, written out one key per case.
     *
     * <p>Keys are spelled in full here rather than assembled from a prefix. The language check
     * resolves `CONSTANT + "tail"` by constant name, and `GOGGLE` already means a different prefix
     * in the retarder and the sensor block entities; a computed tail is invisible to it as well, so
     * a wrong key would ship and show raw. One long literal per row cannot be misread by anyone.
     */
    /**
     * The station row.
     *
     * <p>Shown above the control law because it is the one thing on the panel that is not a reading:
     * a driver approaching a marker needs to know which station it is before he needs to know how
     * hard it intends to brake. An unnamed marker says so, in grey, rather than leaving the row out -
     * the absence is the thing to fix.
     */
    private Component stationRow() {
        if (stationName.isEmpty()) {
            return Component.translatable(
                    "create_railway_engineering.goggles.stop.station.none")
                    .withStyle(ChatFormatting.DARK_GRAY);
        }
        return Component.translatable(
                "create_railway_engineering.goggles.stop.station", stationName);
    }

    private Component phaseRow() {
        return switch (phase) {
            case IDLE -> Component.translatable(
                    "create_railway_engineering.goggles.stop.phase.idle");
            case APPROACH -> Component.translatable(
                    "create_railway_engineering.goggles.stop.phase.approach");
            case HOLD -> Component.translatable(
                    "create_railway_engineering.goggles.stop.phase.hold");
            case OVERSHOOT -> Component.translatable(
                    "create_railway_engineering.goggles.stop.phase.overshoot");
            case BYPASS -> Component.translatable(
                    "create_railway_engineering.goggles.stop.phase.bypass");
        };
    }

    private static String blocks(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private static String mps(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        if (!clientPacket) {
            tag.putInt(TAG_STEP, stop.step());
        }
        // The readout is a snapshot of a control loop, so it only has to be as fresh as the panel;
        // it is written into the client packet and into the save alike, which also means a marker
        // that is loaded before it has ticked shows the last thing it was doing rather than a zero.
        tag.putString(TAG_PHASE, phase.name());
        tag.putDouble(TAG_DISTANCE, distance);
        tag.putDouble(TAG_SPEED, speedMps);
        tag.putDouble(TAG_TARGET, targetMps);
        tag.putInt(TAG_LEVEL, level);
        tag.putInt(TAG_COUNT, bogeys);
        // The name rides both ways: the goggle panel is built on the client, which has no graph to
        // look the station up on. The point id is server bookkeeping and stays in the save.
        tag.putString(TAG_STATION_NAME, stationName);
        if (!clientPacket && pointId != null) {
            tag.putUUID(TAG_POINT, pointId);
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        if (!clientPacket) {
            stop.setStep(tag.getInt(TAG_STEP));
        }
        phase = parse(tag.getString(TAG_PHASE));
        distance = tag.contains(TAG_DISTANCE) ? tag.getDouble(TAG_DISTANCE) : Double.NaN;
        speedMps = tag.getDouble(TAG_SPEED);
        targetMps = tag.getDouble(TAG_TARGET);
        level = tag.getInt(TAG_LEVEL);
        bogeys = tag.getInt(TAG_COUNT);
        stationName = tag.getString(TAG_STATION_NAME);
        if (!clientPacket) {
            pointId = tag.hasUUID(TAG_POINT) ? tag.getUUID(TAG_POINT) : null;
        }
    }

    private static StationStop.Phase parse(String name) {
        for (StationStop.Phase value : StationStop.Phase.values()) {
            if (value.name().equals(name)) {
                return value;
            }
        }
        return StationStop.Phase.IDLE;
    }
}
