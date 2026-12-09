package com.echorbit.railwayengineering.logic.rail;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.simibubi.create.content.trains.graph.DimensionPalette;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import com.simibubi.create.content.trains.signal.TrackEdgePoint;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.createmod.catnip.data.Couple;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * One turnout, as this mod's own point on Create's track graph.
 *
 * <p><b>Why this exists.</b> The automatic working of the last few weeks was built on top of
 * SimuRail's {@code TrackSwitch}, and every one of its design decisions turned into a fault here:
 * its roads are three <i>names</i> (straight / left / right) that SimuRail recomputes from the
 * curvature of the edges leaving the throat, and recomputes again whenever Create rebuilds the
 * graph; the names are then allowed to move between the three physical branches. Its switch also has
 * an {@code active} flag that Create clears on every rebuild and SimuRail only sets after a
 * successful re-resolution, and a node pair whose orientation silently decides whether a train is
 * asked about it at all. A machine built on top of that spends its life detecting that the road it
 * is holding no longer means what it meant, and re-driving the points - which is exactly the
 * sequence that pulls a rake apart when it happens while wheels are on the throat.
 *
 * <p><b>What this point is instead.</b> It stores one thing: <b>the exit a route wants, as the
 * position of the node that exit leads to</b>. Not a name, not a slot. The three exits are never
 * cached, never re-resolved, never validated: they are read from the live graph at the moment
 * somebody asks. There is therefore no state that can go stale, no flag that can be cleared under a
 * train, and no repair to run - the whole class of faults above disappears by construction rather
 * than by patching.
 *
 * <p><b>One point per arrival edge, all carrying the same demand.</b> Create only offers a point to
 * the selector of the edge it is stored on, and only when the train is heading towards that point's
 * {@code edgeLocation.getSecond()}. A single point on the stem therefore steers trains coming off
 * the single-track side and is invisible to a train arriving from a branch - which is SimuRail's
 * `isPrimary` gate, made permanent. This point is placed on <i>every</i> edge that ends at the
 * throat, with the throat always written as the <b>second</b> node of its edge location, so the gate
 * can never be wrong: whichever edge a train arrives on, heading towards the throat, there is a
 * point on it whose second node is that throat. The orientation is derived from the graph's own
 * throat node, not from the facing of a block, so there is nothing left to flip.
 *
 * <p><b>Registration is static.</b> See {@link StationPoint} for why: the graph is read before any
 * block entity ticks, and a type registered later is dropped silently.
 */
public class TurnoutPoint extends TrackEdgePoint {

    /** The registered type; the static initialiser below is the registration. */
    public static final EdgePointType<TurnoutPoint> TYPE = EdgePointType.register(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "turnout_point"),
            TurnoutPoint::new);

    private static final String TAG_MACHINE = "TurnoutMachine";
    private static final String TAG_DEMAND = "TurnoutDemand";

    /**
     * The machine block that placed this point, or null for a point read back from a save.
     *
     * <p>Only used to take the points away again when the machine is broken: several machines can
     * end up sharing a throat (a box copied with a blueprint arrives holding the original's throat),
     * and breaking one of them must not disarm the other. The demand itself is not per machine -
     * there is one throat and one set of blades, so there is one demand.
     */
    private BlockPos machine;

    /** The node the demanded road leads to, or null for "hold nothing". */
    private TrackNodeLocation demand;

    public static void init() {
        CreateRailwayEngineering.LOGGER.debug("turnout point type registered as {}", TYPE.getId());
        // Reach selection is decided by the mixin on Create's TravellingPoint. SimuRail wraps the
        // same call and answers before anybody else whenever a switch of its own is active on the
        // edge - and its switches are no longer written to by anything here, so they would hold
        // every train in whatever road they were last left in. Standing its steering down once, now
        // that its classes can be loaded, is what gives this mod's turnouts the decision.
        com.echorbit.railwayengineering.logic.SimuRailBridge.quietSwitchSteering();
    }

    public BlockPos machine() {
        return machine;
    }

    public void setMachine(BlockPos pos) {
        machine = pos == null ? null : pos.immutable();
    }

    /** The throat this point belongs to, as the graph stores it. */
    public TrackNodeLocation throat() {
        return edgeLocation == null ? null : edgeLocation.getSecond();
    }

    /**
     * The throat as a block position: this point set's identity, and the way a machine remembers
     * which turnout it drives across a save.
     *
     * <p>Derived from the node rather than stored separately, so a point whose edge was rebuilt
     * cannot end up claiming a throat that no longer exists.
     */
    public BlockPos anchor() {
        TrackNodeLocation t = throat();
        return t == null ? null : new BlockPos(t.getX(), t.getY(), t.getZ());
    }

    public TrackNodeLocation demand() {
        return demand;
    }

    /** Point this turnout at the node the wanted road leads to; null means "hold nothing". */
    public void setDemand(TrackNodeLocation exit) {
        demand = exit;
    }

    /** Whether this turnout has been asked for a road at all. */
    public boolean wants() {
        return demand != null;
    }

    /**
     * Whether this point may share its spot with another kind of point.
     *
     * <p>Yes, always. The point sits on the edge, next to whatever signals, stations or markers the
     * player has already put there, and the default answer of "no" would evict them.
     */
    @Override
    public boolean canCoexistWith(EdgePointType<?> type, boolean front) {
        return true;
    }

    /** Points do not merge: one arrival edge carries exactly one of ours. */
    @Override
    public boolean canMerge() {
        return false;
    }

    /**
     * Nothing to invalidate, and that is the point of this class.
     *
     * <p>Create calls this on every edge point whenever it rebuilds the track graph, which happens
     * every time track is laid or cut and every time a physicalised sub-level moves. SimuRail turns
     * it into "this switch no longer steers anything" and leaves its exits stale; here there is no
     * flag and no cache, so the correct answer is to do nothing at all.
     */
    @Override
    public void invalidate(LevelAccessor level) {
    }

    /** The block entity of a point that lives on the machine itself; nothing to record. */
    @Override
    public void blockEntityAdded(BlockEntity be, boolean clientPacket) {
    }

    /**
     * A machine block was broken where this point stands.
     *
     * <p>Removal is not done here: the machine knows which positions are its own, and one machine
     * leaving must not take a throat away from another that still drives it. See
     * {@link Turnouts#detach(net.minecraft.world.level.Level, BlockPos, BlockPos)}.
     */
    @Override
    public void blockEntityRemoved(BlockPos pos, boolean clientPacket) {
    }

    // ------------------------------------------------------------------ the selection

    /**
     * Pick the exit this turnout was asked for, out of the roads Create offers a train at the throat.
     *
     * <p>Returns null when this is not a point of ours, when it is not the point that governs this
     * direction (its throat is not the node the train is heading towards), when nothing has been
     * asked of it, or when the road it was asked for is not among the candidates. The last case is
     * deliberately a "no answer" rather than the closest guess: this mod then has no opinion, and the
     * question goes back to Create's own selector, which takes the straightest road. That is a train
     * on an unasked-for road, and the fault is meant to be caught before it gets here - by the ATC,
     * from the route's report, while the train is still short of the throat. Guessing here would
     * instead *look* like a working turnout and leave the route with nothing to report at all.
     */
    public Map.Entry<TrackNode, TrackEdge> pick(List<Map.Entry<TrackNode, TrackEdge>> candidates,
                                                TrackEdge arriving) {
        if (demand == null || candidates == null) {
            return null;
        }
        for (Map.Entry<TrackNode, TrackEdge> candidate : candidates) {
            if (candidate == null || candidate.getValue() == null) {
                continue;
            }
            // Never send a train back down the edge it is already on: the demand names the stem in
            // a facing move, and a train arriving from the stem must not be turned round.
            if (candidate.getValue() == arriving) {
                continue;
            }
            TrackNode node = candidate.getKey();
            if (node != null && demand.equals(node.getLocation())) {
                return candidate;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ persistence

    @Override
    public void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket,
                     DimensionPalette palette) {
        super.read(tag, registries, clientPacket, palette);
        machine = tag.contains(TAG_MACHINE) ? BlockPos.of(tag.getLong(TAG_MACHINE)) : null;
        demand = tag.contains(TAG_DEMAND)
                ? TrackNodeLocation.read(tag.getCompound(TAG_DEMAND), palette) : null;
    }

    @Override
    public void write(CompoundTag tag, HolderLookup.Provider registries,
                      DimensionPalette palette) {
        super.write(tag, registries, palette);
        if (machine != null) {
            tag.putLong(TAG_MACHINE, machine.asLong());
        }
        if (demand != null) {
            tag.put(TAG_DEMAND, demand.write(palette));
        }
    }

    /**
     * The client copy carries the demand too.
     *
     * <p>The selection runs on the server, so nothing here needs it; but a client that reads a
     * point with no demand would draw a switch standing in no road, and the goggles of a player
     * standing next to the machine are read off the client's copy of the world. Two fields, one
     * buffer, and the two sides agree.
     */
    @Override
    public void read(FriendlyByteBuf buffer, DimensionPalette palette) {
        super.read(buffer, palette);
        machine = buffer.readBoolean() ? buffer.readBlockPos() : null;
        demand = buffer.readBoolean() ? TrackNodeLocation.receive(buffer, palette) : null;
    }

    @Override
    public void write(FriendlyByteBuf buffer, DimensionPalette palette) {
        super.write(buffer, palette);
        buffer.writeBoolean(machine != null);
        if (machine != null) {
            buffer.writeBlockPos(machine);
        }
        buffer.writeBoolean(demand != null);
        if (demand != null) {
            demand.send(buffer, palette);
        }
    }

    /** A fresh point for one arrival edge of a throat. */
    static TurnoutPoint of(BlockPos machine, TrackNodeLocation neighbour, TrackNodeLocation throat,
                           double position) {
        TurnoutPoint point = TYPE.create();
        point.setId(UUID.randomUUID());
        point.setMachine(machine);
        point.setLocation(Couple.create(neighbour, throat), position);
        return point;
    }
}
