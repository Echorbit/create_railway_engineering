package com.echorbit.railwayengineering.logic.rail;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.simibubi.create.content.trains.graph.DimensionPalette;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.simibubi.create.content.trains.signal.SingleBlockEntityEdgePoint;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/**
 * A station, as a point on Create's track graph.
 *
 * <p><b>Why not Create's own station.</b> {@code GlobalStation} is an edge point that works by
 * assembling a {@code Train} - it reserves platforms for a Create train, hands it a schedule and
 * counts its carriages. A physicalised rake is not a Create train: it has bogeys, a gearbox and a
 * console, and Create's own {@code Navigation} cannot route it. A station built out of
 * {@code GlobalStation} would therefore be a station whose trains do not exist, and the automatic
 * side would have to reach past it anyway. This point is the same idea stripped to what routing a
 * physical rake actually needs: <b>a name and a place on the graph</b>.
 *
 * <p><b>One point per stop marker, carrying the marker's name.</b> The marker already knows where on
 * the line it stands - it is a track block, it reads the bogeys that pass, it computes a stopping
 * curve - and what it has never had is a name a timetable could refer to. Attaching the point to the
 * marker gives both halves one thing: naming the marker names the station, and a route that ends at
 * the station ends where the marker holds the train.
 *
 * <p><b>Registration is static, and that is load-bearing.</b> {@code TrackEdgePoint.read} looks the
 * type up in {@code EdgePointType.TYPES} by id while the graph is being loaded, which happens before
 * any block entity ticks. A type registered later than that is not found, and the saved point is
 * dropped <i>silently</i> - the world keeps its graph, loses its stations, and shows no error. The
 * field below therefore does the registration, and {@link #init()} exists so the mod constructor can
 * force the class to load at startup rather than at the first stop marker.
 */
public class StationPoint extends SingleBlockEntityEdgePoint {

    /** The registered type. Its initialiser is the registration; see the class comment. */
    public static final EdgePointType<StationPoint> TYPE = EdgePointType.register(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "station_point"),
            StationPoint::new);

    private static final String TAG_NAME = "StationName";

    /** Longest station name kept, in code points. A name is spoken over a radio, not written on a sign. */
    public static final int MAX_NAME = 32;

    private String name = "";

    /** Touch the class so its static registration runs. Called once from the mod constructor. */
    public static void init() {
        CreateRailwayEngineering.LOGGER.debug("station point type registered as {}",
                TYPE.getId());
    }

    public String name() {
        return name;
    }

    /** Set the name, trimmed and cut to {@link #MAX_NAME} code points; null becomes empty. */
    public void setName(String raw) {
        name = clean(raw);
    }

    /**
     * Trim a name and cut it to {@link #MAX_NAME} code points, or "" for null.
     *
     * <p>Static so the marker can apply exactly the rule the point will store, and echo back what
     * was actually kept rather than what the player typed.
     */
    public static String clean(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.codePointCount(0, trimmed.length()) <= MAX_NAME) {
            return trimmed;
        }
        return trimmed.substring(0, trimmed.offsetByCodePoints(0, MAX_NAME));
    }

    /**
     * Take this point off every graph it sits on.
     *
     * <p>Exposed because the owner is a stop marker, not a {@code TrackTargetingBehaviour}: the
     * marker has no behaviour to call {@code destroy()} on it, so breaking the block has to say so
     * itself. Every graph is swept, not just the one the point was last seen on, because laying or
     * cutting track can split a network and leave the same point on a graph nobody is looking at.
     */
    public void detach() {
        removeFromAllGraphs();
    }

    /**
     * Whether this point may share its spot with another kind of point.
     *
     * <p>Yes, always. A stop marker very often stands on the same edge as a Create station, a signal
     * boundary or another marker - a platform is a busy place - and the default answer of "no" would
     * make placing one of them silently evict the other. Station points do not compete for a spot:
     * they are addressed by name, not by position.
     */
    @Override
    public boolean canCoexistWith(EdgePointType<?> type, boolean front) {
        return true;
    }

    @Override
    public void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket,
                     DimensionPalette palette) {
        super.read(tag, registries, clientPacket, palette);
        setName(tag.getString(TAG_NAME));
    }

    @Override
    public void write(CompoundTag tag, HolderLookup.Provider registries, DimensionPalette palette) {
        super.write(tag, registries, palette);
        tag.putString(TAG_NAME, name);
    }

    @Override
    public void read(FriendlyByteBuf buffer, DimensionPalette palette) {
        super.read(buffer, palette);
        setName(buffer.readUtf());
    }

    @Override
    public void write(FriendlyByteBuf buffer, DimensionPalette palette) {
        super.write(buffer, palette);
        buffer.writeUtf(name);
    }
}
