package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.block.StopMarkerBlock;
import com.echorbit.railwayengineering.logic.GogglePanel;
import com.echorbit.railwayengineering.logic.rail.StationPoint;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackGraphLocation;
import com.simibubi.create.content.trains.graph.TrackGraphHelper;
import com.simibubi.create.content.trains.track.ITrackBlock;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import java.util.List;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Block entity of a stop marker: a named place on the track, and nothing else.
 *
 * <p><b>What this used to be, and why it changed.</b> The marker used to run a braking curve: any
 * train within two hundred blocks was brought down a deceleration profile and held on the mark,
 * with its traction cut so the two could not fight. That made every platform stop board a red
 * signal. Passing a station meant getting off and releasing the marker, and a second train anywhere
 * on the approach was stopped whether or not the timetable wanted it stopped - the mark had been
 * given the timetable's job. It now has its own: <b>a name, a place, and which road of the station
 * that place is</b>. Stopping is decided by the route or by the driver.
 *
 * <p><b>What is left is the two-way link with the graph.</b> The marker owns a {@link StationPoint}
 * on Create's track graph so that a route can end here and a station list can find it, and the point
 * carries the same name. The marker also derives its lane number - which of a station's several
 * stop boards this one is - by ranking the same-named points on its graph. Deriving beats storing:
 * a typed-in number has to be maintained by hand every time a road is added, and two markers can be
 * given the same one.
 *
 * <p><b>No per-tick work.</b> Everything here changes when the player names a marker, when track is
 * laid or cut, or never; the block entity therefore looks for its point once a second and does
 * nothing in between.
 */
public class StopMarkerBlockEntity extends TrackBlockEntity
        implements IHaveGoggleInformation, net.minecraft.world.MenuProvider {
    private static final String TAG_STATION_NAME = "stationName";
    private static final String TAG_POINT = "stationPoint";
    private static final String TAG_LANE = "lane";

    /** Ticks between looks for this marker's station point on the graph. */
    private static final int POINT_PERIOD = 20;

    /** Returned by the point sweep when the graph cannot be asked yet, as opposed to a rank. */
    private static final int NO_GRAPH = -1;

    /** The station this marker stands for; empty until the player names it. */
    private String stationName = "";

    /** Id of the station point this marker owns, or null before it has been placed on a graph. */
    private UUID pointId;

    /** The point itself, while this marker is on a graph; server only, not persisted. */
    private StationPoint point;

    /** Which road of its station this marker is; 0 while it is not on a graph or unnamed. */
    private int lane;

    private int pointTimer;

    public StopMarkerBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.STOP_MARKER.get(), pos, state);
    }

    /**
     * Open the settings window: one field, the station's name.
     *
     * <p>The name travels in the open packet rather than being fetched by the client, because the
     * client has no block entity of its own to ask - the same contract as every other window here.
     */
    @Override
    public net.minecraft.world.inventory.AbstractContainerMenu createMenu(
            int id, net.minecraft.world.entity.player.Inventory inventory,
            net.minecraft.world.entity.player.Player player) {
        return new com.echorbit.railwayengineering.menu.StopMarkerMenu(id, inventory,
                worldPosition, this, stationName, lane);
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("create_railway_engineering.stop.window.title");
    }

    // ---------------------------------------------------------------- the station this marker is

    /** The name of the station standing here; empty until a player gives it one. */
    public String stationName() {
        return stationName;
    }

    /** Which road of its station this marker is; 0 when it is unnamed or not yet on a graph. */
    public int lane() {
        return lane;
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
        // The lane is a rank among the points that share this name, so renaming can move this
        // marker between stations and therefore change which road it is.
        refreshLane();
        syncLamp();
        notifyUpdate();
        return stationName;
    }

    /**
     * Light the board while it is a station at all.
     *
     * <p>{@code UPDATE_CLIENTS} rather than {@code UPDATE_ALL}: this is a display, and a full update
     * would run {@code TrackBlock.onPlace} - which rebuilds the block's track connections - once per
     * rename, for a change that touches one boolean.
     */
    private void syncLamp() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        BlockState state = getBlockState();
        if (!(state.getBlock() instanceof StopMarkerBlock)) {
            return;
        }
        boolean lit = !stationName.isEmpty();
        if (state.getValue(StopMarkerBlock.ACTIVE) != lit) {
            level.setBlock(worldPosition, state.setValue(StopMarkerBlock.ACTIVE, lit),
                    net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
        }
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
     *
     * @return this marker's lane, or {@link #NO_GRAPH} when the graph cannot be asked yet
     */
    private int maintainStationPoint(Level level) {
        BlockState state = getBlockState();
        if (!(state.getBlock() instanceof ITrackBlock track)) {
            return NO_GRAPH;
        }
        List<Vec3> axes = track.getTrackAxes(level, worldPosition, state);
        if (axes.isEmpty()) {
            return NO_GRAPH;
        }
        TrackGraphLocation location = TrackGraphHelper.getGraphLocationAt(level, worldPosition,
                Direction.AxisDirection.POSITIVE, axes.get(0));
        if (location == null || location.graph == null) {
            return NO_GRAPH;
        }
        if (pointId != null) {
            StationPoint known = location.graph.getPoint(StationPoint.TYPE, pointId);
            if (known != null && claimable(known, level)) {
                point = known;
                if (known.blockEntityPos == null) {
                    // A point from a save written before the position was recorded: now it can be
                    // told apart, so it is stamped once and a copy can never adopt it.
                    known.blockEntityPos = worldPosition;
                    location.graph.markDirty();
                }
                if (!stationName.equals(known.name())) {
                    known.setName(stationName);
                }
                return rankOn(location.graph);
            }
            // The id names a station that stands somewhere else - a stop marker copied with a
            // blueprint arrives carrying the original's id, and adopting that point would drag the
            // original's station over here and rename it. A point is one marker's property, so the
            // copy starts a fresh one and the original keeps its own.
            pointId = null;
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
        return rankOn(location.graph);
    }

    /**
     * Whether the station a saved id names is this marker's own.
     *
     * <p><b>Matched by position, not by id alone.</b> The id travels with a blueprint; the position
     * does not, because the copy lands on the track it was placed on. A point read back from a save
     * written before the position was recorded has no answer to give, so it is adopted and stamped
     * once - after that it can be told apart like any other.
     */
    private boolean claimable(StationPoint known, Level level) {
        if (known.blockEntityDimension != null
                && !known.blockEntityDimension.equals(level.dimension())) {
            return false;
        }
        return known.blockEntityPos == null || known.blockEntityPos.equals(worldPosition);
    }

    /**
     * Which road this marker is, among the markers that carry the same station name on this graph.
     *
     * <p>Ordered by block position, which is the one ordering that needs nothing kept anywhere: it
     * does not change when a save is reloaded, it does not depend on how the graph happens to be
     * laid out, and adding a fourth road to a station only pushes markers that come after it along
     * the line. The alternative - a number typed into a window - has to be maintained by hand and
     * can be duplicated.
     */
    private int rankOn(TrackGraph graph) {
        if (point == null || point.blockEntityPos == null || stationName.isEmpty()) {
            return 0;
        }
        int rank = 1;
        for (StationPoint other : graph.getPoints(StationPoint.TYPE)) {
            if (other == null || other.blockEntityPos == null || other.getId() == null) {
                continue;
            }
            if (other.getId().equals(point.getId())) {
                continue;
            }
            if (!stationName.equals(other.name())) {
                continue;
            }
            if (before(other.blockEntityPos, point.blockEntityPos)) {
                rank++;
            }
        }
        return rank;
    }

    private static boolean before(BlockPos a, BlockPos b) {
        int byX = Integer.compare(a.getX(), b.getX());
        if (byX != 0) {
            return byX < 0;
        }
        int byZ = Integer.compare(a.getZ(), b.getZ());
        return byZ != 0 ? byZ < 0 : a.getY() < b.getY();
    }

    /** Recompute the lane right now, for the one caller that can change the station name. */
    private void refreshLane() {
        if (point == null || stationName.isEmpty()) {
            lane = 0;
            return;
        }
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        int rank = maintainStationPoint(level);
        lane = rank == NO_GRAPH ? lane : rank;
    }

    /** Take the station off the graph, as breaking the marker does. */
    private void detachStation() {
        if (point != null) {
            point.detach();
        }
        point = null;
        pointId = null;
        lane = 0;
    }

    /** Forget the point and its name, for removal or a chunk unload. */
    public void clear() {
        detachStation();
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
        if (++pointTimer < POINT_PERIOD) {
            return;
        }
        pointTimer = 0;
        int rank = maintainStationPoint(level);
        if (rank != NO_GRAPH && rank != lane) {
            lane = rank;
            notifyUpdate();
        }
        // A save written before the lamp was driven by the name can come back lit on an unnamed
        // board, or dark on a named one. One comparison, once a second, keeps the two in step
        // without asking anything of the tick loop.
        syncLamp();
    }

    /**
     * Engineer's Goggles panel: what place this is and, above all, which road of it.
     *
     * <p>Three rows, because a marker no longer measures anything. The name is what a timetable
     * refers to; the road is what a driver reads off the sign to know whether this is the platform
     * the train is booked for; the coordinate is what a dispatcher needs when two roads of one
     * station look the same from the cab.
     */
    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        if (!(getBlockState().getBlock() instanceof StopMarkerBlock)) {
            return false;
        }
        tooltip.add(GogglePanel.row(Component.translatable(
                "create_railway_engineering.goggles.stop.title")));
        tooltip.add(GogglePanel.row(stationRow()));
        tooltip.add(GogglePanel.row(laneRow()));
        tooltip.add(GogglePanel.row(Component.translatable(
                        "create_railway_engineering.goggles.stop.pos",
                        worldPosition.getX(), worldPosition.getZ())
                .withStyle(ChatFormatting.DARK_GRAY)));
        return true;
    }

    /**
     * The station row.
     *
     * <p>An unnamed marker says so, in grey, rather than leaving the row out - the absence is the
     * thing to fix.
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

    private Component laneRow() {
        if (stationName.isEmpty() || lane <= 0) {
            return Component.translatable(
                    "create_railway_engineering.goggles.stop.lane.none")
                    .withStyle(ChatFormatting.DARK_GRAY);
        }
        return Component.translatable(
                "create_railway_engineering.goggles.stop.lane", lane);
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        // The name rides both ways: the goggle panel is built on the client, which has no graph to
        // look the station up on. The point id is server bookkeeping and stays in the save.
        tag.putString(TAG_STATION_NAME, stationName);
        tag.putInt(TAG_LANE, lane);
        if (!clientPacket && pointId != null) {
            tag.putUUID(TAG_POINT, pointId);
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        stationName = tag.getString(TAG_STATION_NAME);
        lane = tag.getInt(TAG_LANE);
        if (!clientPacket) {
            pointId = tag.hasUUID(TAG_POINT) ? tag.getUUID(TAG_POINT) : null;
        }
    }
}
