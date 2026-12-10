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
    private static final String TAG_ROAD = "TurnoutRoad";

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

    /**
     * Which of the three roads {@link #demand} was, as counted when the demand was written, or -1.
     *
     * <p><b>A label, not the decision - and a label that outlives the enumeration.</b> The road a
     * train is given is the node, and that is compared against the live graph every time the
     * selector asks. But "which road number is it" is needed for three things that are not the
     * decision: the panel's word, the machine's lamp, and the route's own report. All three used to
     * be derived by enumerating the throat's connections, and that enumeration has a moment - while
     * Create rebuilds the graph, or on a throat that has briefly gained a fourth edge - when it
     * answers nothing at all. The road then read as "no demand", the machine looked unset, and the
     * train was held at points it was in fact about to be sent through correctly: the record of
     * 00:08 reads {@code road closed switch -60,-48,250 ahead=5.5 target=-1 actual=-1 active=NO}
     * four blocks after the same switch answered {@code target=0 road=0 actual=0 open=yes}.
     *
     * <p>So the number is kept beside the node it was resolved from, and is only consulted when the
     * enumeration cannot answer. It never overrides a live answer: a demand that the live roads no
     * longer contain is still reported as the fault it is.
     */
    private int road = -1;

    /**
     * The exit the last train through here was actually given, or null - an indication, not an order.
     *
     * <p><b>Why a second node beside the demand.</b> A request and a position are two different
     * facts. The demand is what somebody wants the points to be; the position is where a train will
     * find them. A turnout nobody has asked for anything has no demand, and the plate drew a crossed
     * "no road" for it - while a train went over it, taking the road Create gives an unasked turnout
     * (the straightest leaving the throat). The driver read "not set" on the very sleepers the wheels
     * were crossing. Recording what was actually given here is reading, not deciding: nothing about
     * which road a train takes changes, because this node is never consulted by {@link #pick}.
     */
    private TrackNodeLocation given;

    public static void init() {
        CreateRailwayEngineering.LOGGER.debug("turnout point type registered as {}", TYPE.getId());
        // Reach selection is decided by the mixin on Create's TravellingPoint. SimuRail wraps the
        // same call and answers before anybody else whenever a switch of its own is active on the
        // edge - and its switches are no longer written to by anything here, so they would hold
        // every train in whatever road they were last left in. Standing its steering down once, now
        // that its classes can be loaded, is what gives this mod's turnouts the decision.
        com.echorbit.railwayengineering.logic.SimuRailBridge.quietSwitchSteering();
        // <b>Say whether the hook is actually in the class.</b> An injection that does not apply is
        // silent - this project asks for {@code require = 0} on purpose, so that a Create update
        // cannot stop the mod loading - and a silent miss looks exactly like a machine that works
        // while every train takes the road the game would have picked anyway. One reflection call at
        // start-up turns that into a line that can be read, instead of a session spent guessing.
        CreateRailwayEngineering.LOGGER.info("[create_railway_engineering] turnout steering hook {}",
                steeringInstalled() ? "installed" : "MISSING - trains will take Create's straightest road");
    }

    /** Whether the wrapper on {@code TravellingPoint.travel} was merged into Create's class. */
    private static boolean steeringInstalled() {
        try {
            for (java.lang.reflect.Method method
                    : com.simibubi.create.content.trains.entity.TravellingPoint.class.getDeclaredMethods()) {
                if (method.getName().contains("steerByTurnout")) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
            // A class that cannot be read is reported as not installed, which is the safe reading.
        }
        return false;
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
     * Whether this point governs the direction a train is arriving from: its throat is the node
     * that train is heading towards.
     *
     * <p><b>Not {@code isPrimary}.</b> That inherited test is {@code
     * edgeLocation.getSecond().equals(node.getLocation())}, and the equality it uses includes the
     * node's height offset and dimension key. A point attached before a rebuild therefore stops
     * governing a throat that has not moved, with the coordinates identical and the block identical;
     * see {@link Turnouts#sameNode}. The difference matters because this test is what decides
     * whether a train is asked about the turnout at all, and "not asked" is answered silently by
     * Create's own straightest road.
     */
    public boolean serves(TrackNode heading) {
        return heading != null && Turnouts.sameNode(throat(), heading.getLocation());
    }

    /**
     * The neighbour on this point's arrival edge - the node a train comes from.
     *
     * <p>Every point of ours is written with the throat as its second node, so the first is always
     * the far end of the edge it governs. That makes the set of points on a throat the same thing as
     * the set of roads leaving it, which is what {@link Turnouts#exits} reads when the graph's own
     * connection map cannot be trusted to hold exactly three.
     */
    public TrackNodeLocation neighbour() {
        return edgeLocation == null ? null : edgeLocation.getFirst();
    }

    /**
     * The throat as a block position: this point set's identity, and the way a machine remembers
     * which turnout it drives across a save.
     *
     * <p>Derived from the node rather than stored separately, so a point whose edge was rebuilt
     * cannot end up claiming a throat that no longer exists.
     */
    public BlockPos anchor() {
        return Turnouts.blockOf(throat());
    }

    public TrackNodeLocation demand() {
        return demand;
    }

    /** The road number the demand was resolved from, or -1; see {@link #road}. */
    public int road() {
        return road;
    }

    /** Point this turnout at the node the wanted road leads to; null means "hold nothing". */
    public void setDemand(TrackNodeLocation exit) {
        setDemand(exit, -1);
    }

    /** The exit the last train was given here, or null when no train has crossed since the load. */
    public TrackNodeLocation given() {
        return given;
    }

    /** Record the exit a train was just sent along; the display reads it, the selection never does. */
    public void noteGiven(TrackNodeLocation exit) {
        if (exit != null) {
            given = exit;
        }
    }

    /**
     * The same, with the road number the node was resolved from.
     *
     * @param exit the node the wanted road leads to, or null to hold nothing
     * @param road 0 straight, 1 left, 2 right, or -1 when the caller does not know
     */
    public void setDemand(TrackNodeLocation exit, int road) {
        demand = exit;
        this.road = exit == null ? -1 : road;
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
        return Turnouts.match(demand, candidates, arriving);
    }

    // ------------------------------------------------------------------ persistence

    @Override
    public void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket,
                     DimensionPalette palette) {
        super.read(tag, registries, clientPacket, palette);
        machine = tag.contains(TAG_MACHINE) ? BlockPos.of(tag.getLong(TAG_MACHINE)) : null;
        demand = tag.contains(TAG_DEMAND)
                ? TrackNodeLocation.read(tag.getCompound(TAG_DEMAND), palette) : null;
        road = tag.contains(TAG_ROAD) ? tag.getInt(TAG_ROAD) : -1;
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
            tag.putInt(TAG_ROAD, road);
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
        road = demand == null ? -1 : buffer.readInt();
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
            buffer.writeInt(road);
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
