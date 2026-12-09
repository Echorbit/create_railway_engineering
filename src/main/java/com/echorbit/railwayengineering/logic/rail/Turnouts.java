package com.echorbit.railwayengineering.logic.rail;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.GlobalRailwayManager;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import com.simibubi.create.content.trains.signal.TrackEdgePoint;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.createmod.catnip.data.Pair;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

/**
 * Every turnout in the world, found from the graph rather than from a block.
 *
 * <p><b>No registry, no index, no cache.</b> A turnout is identified by its <i>throat</i>: the node
 * where the single track splits, which is a fact of the track graph and nothing else. A call
 * therefore walks the graphs' {@link TurnoutPoint}s (a handful per world), finds the ones whose
 * throat is the position asked about, and answers from the live graph. There is no server-side map
 * that could disagree with the world after a reload, and nothing to rebuild when a graph is rebuilt.
 *
 * <p><b>Roads are named from the geometry of the throat, not from a switch's orientation.</b> The
 * stem is the edge whose direction best opposes the average of the other two; road 0 is the stem,
 * and the two branches take 1 and 2 by side. Those three numbers exist for people: the panel, the
 * window, the action bar. The control path stores the <i>node a road leads to</i>, so a road that is
 * renamed by a rebuild cannot silently become another road - the worst that can happen is that the
 * demanded node is no longer there, which is reported as a fault instead of being obeyed.
 */
public final class Turnouts {

    /** Road index of the stem: the edge the single-track side continues along. */
    public static final int STRAIGHT = 0;
    public static final int LEFT = 1;
    public static final int RIGHT = 2;

    /** How many roads a turnout has. */
    public static final int ROADS = 3;

    private static final Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    /** The client's graphics manager, read once; see {@link #clientManager()}. */
    private static GlobalRailwayManager clientManager;
    private static boolean clientProbed;

    /** Whether the one-off "selection is live" line has been written; see {@link #steer}. */
    private static boolean announced;

    /** How long a box's complaint is kept quiet, in ticks; see {@link #complain}. */
    private static final long COMPLAIN_PERIOD = 200;

    /** Last tick each box complained at, keyed by its position; see {@link #complain}. */
    private static final Map<Long, Long> TOLD = new java.util.concurrent.ConcurrentHashMap<>();

    private Turnouts() {
    }

    /** One road of a turnout: the node it leads to, its edge key, and where it points. */
    public record Exit(TrackNodeLocation node, long key, double dirX, double dirZ) {
    }

    /** A throat and the graph it lives in. */
    public record Seat(TrackGraph graph, TrackNode throat, TrackNodeLocation location) {
    }

    // ------------------------------------------------------------------- finding a throat

    /**
     * The track graphs that belong to this side of the game.
     *
     * <p><b>Create keeps two managers, and they are not the same object.</b> The server owns
     * {@code Create.RAILWAYS}; the client is given its own copy in {@code CreateClient.RAILWAYS},
     * built when the client starts and filled from the network. Reading the server manager from a
     * client returns its empty map - and an empty map is a legitimate answer, "this world has no
     * track", so nothing warns. The overlay that draws turnouts runs on the client; asked the server
     * manager it found no graph, drew no mark, and looked exactly like a feature that had not been
     * written. Every server-side check kept passing the whole time.
     *
     * <p>Reflected rather than referenced: this class loads on a dedicated server as well, where
     * {@code CreateClient} does not exist.
     */
    public static Collection<TrackGraph> graphs(Level level) {
        GlobalRailwayManager manager = Create.RAILWAYS;
        if (level != null && level.isClientSide) {
            GlobalRailwayManager client = clientManager();
            if (client != null) {
                manager = client;
            }
        }
        if (manager == null || manager.trackNetworks == null) {
            return List.of();
        }
        return manager.trackNetworks.values();
    }

    /** The client's graphics manager, read once through reflection; null when there is none. */
    private static GlobalRailwayManager clientManager() {
        if (!clientProbed) {
            clientProbed = true;
            try {
                Class<?> type = Class.forName("com.simibubi.create.CreateClient");
                clientManager = (GlobalRailwayManager) type.getField("RAILWAYS").get(null);
            } catch (Throwable absent) {
                clientManager = null;
            }
        }
        return clientManager;
    }

    /** The turnout whose throat is this position, or null if there is none. */
    public static Seat seat(Level level, BlockPos anchor) {
        if (level == null || anchor == null) {
            return null;
        }
        for (TrackGraph graph : graphs(level)) {
            Seat seat = seatIn(graph, anchor);
            if (seat != null) {
                return seat;
            }
        }
        return null;
    }

    private static Seat seatIn(TrackGraph graph, BlockPos anchor) {
        if (graph == null || graph.isEmpty()) {
            return null;
        }
        Collection<TurnoutPoint> points;
        try {
            points = graph.getPoints(TurnoutPoint.TYPE);
        } catch (RuntimeException e) {
            return null;
        }
        if (points == null || points.isEmpty()) {
            return null;
        }
        for (TurnoutPoint point : points) {
            if (point == null || !anchor.equals(point.anchor())) {
                continue;
            }
            TrackNodeLocation throat = point.throat();
            TrackNode node = graph.locateNode(throat);
            if (node != null) {
                return new Seat(graph, node, throat);
            }
        }
        return null;
    }

    /**
     * The nearest throat to a point in the world, within a reach.
     *
     * <p><b>Only nodes of degree three or more are candidates.</b> A plain piece of track has two
     * edges at each end and splits nothing; a turnout has three. A node with four is a diamond or
     * two turnouts so close together that the three roads cannot be named without guessing, so it is
     * refused rather than adopted - a machine that binds to the wrong split is worse than a machine
     * that reports it cannot see one.
     *
     * <p><b>Distance is measured level, with the height as a separate gate.</b> The machine stands on
     * whatever surface was handy beside the rails, often a block or two up, and a straight-line
     * distance would make a correctly placed box miss its own turnout: see the reach note in
     * {@code PointMachineBlockEntity}.
     */
    public static Seat nearest(Level level, BlockPos from, double reach, int up) {
        return sweep(level, from, reach, up).seat();
    }

    /** Why a sweep produced no turnout, or that it produced one. */
    public enum Why {
        /** A three-road node was found. */
        FOUND,
        /** Nothing with three roads is within reach at all. */
        NONE,
        /** Two three-road nodes are equally near: the box cannot tell which it was put beside. */
        AMBIGUOUS,
        /** The nearest split has four or more roads - a crossing, or two turnouts sharing a throat. */
        CROSSING
    }

    /** The answer of a sweep: the turnout it found, and why it found none when it did not. */
    public record Sweep(Seat seat, Why why) {
    }

    /**
     * The same search as {@link #nearest}, with the reason attached.
     *
     * <p><b>A refusal without a reason is indistinguishable from a box that does nothing.</b> The
     * three ways this search fails - no split, a split with four roads, two splits equally near -
     * need three different things done about them, and the machine cannot say which one it hit unless
     * the search says so.
     */
    public static Sweep sweep(Level level, BlockPos from, double reach, int up) {
        if (level == null || from == null) {
            return new Sweep(null, Why.NONE);
        }
        Seat best = null;
        double bestDistance = Double.MAX_VALUE;
        double secondDistance = Double.MAX_VALUE;
        double crossingDistance = Double.MAX_VALUE;
        for (TrackGraph graph : graphs(level)) {
            if (graph == null || graph.isEmpty()) {
                continue;
            }
            for (TrackNodeLocation location : graph.getNodes()) {
                if (location == null) {
                    continue;
                }
                // Compared by value, never by identity. ResourceKey.create makes a new key object
                // every time a location is read back from a save or off the wire, so an identity
                // test rejects every node in the world - a sweep that finds nothing anywhere, in
                // any world, with no error anywhere to explain it.
                if (!level.dimension().equals(location.getDimension())) {
                    continue;
                }
                Vec3 there = location.getLocation();
                double dx = there.x - from.getX();
                double dz = there.z - from.getZ();
                double flat = Math.sqrt(dx * dx + dz * dz);
                if (flat > reach) {
                    continue;
                }
                if (Math.abs(there.y - from.getY()) > up) {
                    continue;
                }
                TrackNode node = graph.locateNode(location);
                if (node == null) {
                    continue;
                }
                Map<TrackNode, TrackEdge> out = graph.getConnectionsFrom(node);
                int degree = out == null ? 0 : out.size();
                if (degree != ROADS) {
                    if (degree > ROADS) {
                        crossingDistance = Math.min(crossingDistance, flat);
                    }
                    continue;
                }
                if (flat < bestDistance) {
                    secondDistance = bestDistance;
                    bestDistance = flat;
                    best = new Seat(graph, node, location);
                } else if (flat < secondDistance) {
                    secondDistance = flat;
                }
            }
        }
        if (best == null) {
            return new Sweep(null, crossingDistance < Double.MAX_VALUE ? Why.CROSSING : Why.NONE);
        }
        // Two turnouts at the same distance is a machine that cannot tell which one it was put
        // beside; adopting either would drive the wrong points half the time.
        if (secondDistance - bestDistance < 0.75) {
            return new Sweep(null, Why.AMBIGUOUS);
        }
        return new Sweep(best, Why.FOUND);
    }

    /**
     * Every three-road node within a radius of a point, as throats.
     *
     * <p>Found from nodes alone, not from points, because this is what the client draws before any
     * machine has been placed there: the graph's nodes reach the client, the points it has not made
     * yet cannot.
     */
    public static List<Seat> near(Level level, net.minecraft.world.phys.Vec3 centre, double radius) {
        List<Seat> found = new ArrayList<>();
        if (level == null || centre == null) {
            return found;
        }
        for (TrackGraph graph : graphs(level)) {
            if (graph == null || graph.isEmpty()) {
                continue;
            }
            for (TrackNodeLocation location : graph.getNodes()) {
                if (location == null) {
                    continue;
                }
                // Compared by value, never by identity. ResourceKey.create makes a new key object
                // every time a location is read back from a save or off the wire, so an identity
                // test rejects every node in the world - a sweep that finds nothing anywhere, in
                // any world, with no error anywhere to explain it.
                if (!level.dimension().equals(location.getDimension())) {
                    continue;
                }
                Vec3 there = location.getLocation();
                double dx = there.x - centre.x;
                double dy = there.y - centre.y;
                double dz = there.z - centre.z;
                if (dx * dx + dy * dy + dz * dz > radius * radius) {
                    continue;
                }
                TrackNode node = graph.locateNode(location);
                if (node == null) {
                    continue;
                }
                Map<TrackNode, TrackEdge> out = graph.getConnectionsFrom(node);
                if (out == null || out.size() != ROADS) {
                    continue;
                }
                found.add(new Seat(graph, node, location));
            }
        }
        return found;
    }

    /**
     * The turnout the crosshair is on - the one nearest a point in space, not a block.
     *
     * <p>This is what both other mods do when a switch item is clicked on rails: the thing being
     * chosen is the track node under the cursor, a point that sits on the sleepers, and rounding it
     * to a block first would pick a different node whenever the cursor is between two. The radius
     * keeps a click in mid-air from binding a turnout that merely happens to be nearby.
     */
    public static Seat under(Level level, Vec3 hit, double radius) {
        if (level == null || hit == null) {
            return null;
        }
        Seat best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Seat seat : near(level, hit, radius)) {
            double distance = seat.location().getLocation().distanceTo(hit);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = seat;
            }
        }
        return best;
    }

    /** The throat of a seat as a block position - what a machine remembers and a client draws. */
    public static BlockPos anchorOf(Seat seat) {
        return seat == null ? null : blockOf(seat.location());
    }

    /**
     * A node's position in blocks.
     *
     * <p><b>{@code getX()} is not a block coordinate.</b> {@code TrackNodeLocation} extends
     * {@code Vec3i} and stores every axis multiplied by two (the constructor rounds
     * {@code x * 2}, {@code y * 2}, {@code z * 2} into the vector's integer fields), and
     * {@code getLocation()} is the only accessor that divides it back and adds the
     * {@code yOffsetPixels / 16} lift. Comparing {@code getX()} against a block position puts a
     * node six blocks away at twelve blocks and forty-eight blocks above; a sweep built on it
     * rejects every node in the world and reports "no split within eight blocks" while the player
     * is standing on one.
     */
    public static Vec3 world(TrackNodeLocation at) {
        return at == null ? null : at.getLocation();
    }

    /** The block a node stands on, for a machine to remember and a client to draw. */
    public static BlockPos blockOf(TrackNodeLocation at) {
        Vec3 there = world(at);
        return there == null ? null
                : new BlockPos(Mth.floor(there.x), Mth.floor(there.y), Mth.floor(there.z));
    }

    /** Whether a turnout of ours stands at this position. */
    public static boolean present(Level level, BlockPos anchor) {
        return seat(level, anchor) != null;
    }

    // ------------------------------------------------------------------- attaching points

    /**
     * Put a point on every edge that ends at this throat, all belonging to one machine.
     *
     * <p>Idempotent: a point that already exists on an edge is left alone, so this can be called
     * every second from a machine's look without growing the graph.
     *
     * @return the anchor the machine should remember, or null when the throat could not be read
     */
    public static BlockPos attach(Level level, BlockPos machine, Seat seat) {
        if (level == null || machine == null || seat == null || seat.graph() == null) {
            return null;
        }
        TrackNodeLocation throat = seat.location();
        BlockPos anchor = blockOf(throat);
        Map<TrackNode, TrackEdge> out = seat.graph().getConnectionsFrom(seat.throat());
        if (out == null || out.size() != ROADS) {
            return null;
        }
        for (Map.Entry<TrackNode, TrackEdge> entry : out.entrySet()) {
            TrackNode neighbour = entry.getKey();
            TrackEdge edge = entry.getValue();
            if (neighbour == null || edge == null || neighbour == seat.throat()) {
                continue;
            }
            if (pointOn(level, edge, anchor) != null) {
                continue;
            }
            TrackNodeLocation neighbourAt = neighbour.getLocation();
            // Position is written a half block in from the throat on whichever end of the stored
            // edge the throat is, because Create measures a point from the end it is not primary
            // at. Only signals care about this distance; nothing here depends on it.
            double position = edge.node1 != null && edge.node1.getLocation().equals(throat)
                    ? Math.max(0.0, edge.getLength() - 0.5) : 0.5;
            TurnoutPoint point = TurnoutPoint.of(machine, neighbourAt, throat, position);
            seat.graph().addPoint(TurnoutPoint.TYPE, point);
        }
        seat.graph().markDirty();
        return anchor;
    }

    /** A point of ours already standing on this edge for this throat, or null. */
    private static TurnoutPoint pointOn(Level level, TrackEdge edge, BlockPos anchor) {
        List<TrackEdgePoint> points = edge.getEdgeData() == null ? null : edge.getEdgeData().getPoints();
        if (points == null) {
            return null;
        }
        for (TrackEdgePoint point : points) {
            if (point instanceof TurnoutPoint turnout && anchor.equals(turnout.anchor())) {
                return turnout;
            }
        }
        return null;
    }

    /**
     * Take this machine's points off the throat.
     *
     * <p>Per machine, not per throat: two boxes can be bound to one turnout (a copy, a mis-aimed
     * click), and breaking one of them must leave the other driving the same blades.
     */
    public static void detach(Level level, BlockPos anchor, BlockPos machine) {
        if (level == null || anchor == null || machine == null || level.isClientSide) {
            return;
        }
        for (TrackGraph graph : graphs(level)) {
            if (graph == null || graph.isEmpty()) {
                continue;
            }
            List<TurnoutPoint> doomed = new ArrayList<>();
            for (TurnoutPoint point : graph.getPoints(TurnoutPoint.TYPE)) {
                if (point != null && anchor.equals(point.anchor())
                        && machine.equals(point.machine())) {
                    doomed.add(point);
                }
            }
            for (TurnoutPoint point : doomed) {
                graph.removePoint(TurnoutPoint.TYPE, point.getId());
            }
            if (!doomed.isEmpty()) {
                graph.markDirty();
            }
        }
    }

    /** Every point of ours that belongs to this throat. */
    private static List<TurnoutPoint> pointsOf(Level level, BlockPos anchor) {
        List<TurnoutPoint> out = new ArrayList<>();
        if (level == null || anchor == null) {
            return out;
        }
        for (TrackGraph graph : graphs(level)) {
            if (graph == null || graph.isEmpty()) {
                continue;
            }
            for (TurnoutPoint point : graph.getPoints(TurnoutPoint.TYPE)) {
                if (point != null && anchor.equals(point.anchor())) {
                    out.add(point);
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------- the three roads

    /**
     * The three roads of a turnout, in the order the rest of the mod names them.
     *
     * <p>Road 0 is the stem, roads 1 and 2 are the branches to its left and right as seen by a driver
     * arriving from the stem. A turnout with no clear stem (a wye: three edges at about a hundred and
     * twenty degrees) still gets three roads, but they are in canonical order, because there is no
     * straight one to call 0. Callers that care only about <i>which</i> road a plan takes match edge
     * keys, so the names never reach the decision.
     */
    public static List<Exit> exits(Level level, BlockPos anchor) {
        Seat seat = seat(level, anchor);
        if (seat == null) {
            return List.of();
        }
        return exits(seat);
    }

    public static List<Exit> exits(Seat seat) {
        Map<TrackNode, TrackEdge> out = seat.graph().getConnectionsFrom(seat.throat());
        if (out == null || out.size() != ROADS) {
            return List.of();
        }
        Vec3 throat = seat.location().getLocation();
        List<Exit> raw = new ArrayList<>(ROADS);
        for (Map.Entry<TrackNode, TrackEdge> entry : out.entrySet()) {
            TrackNode node = entry.getKey();
            TrackEdge edge = entry.getValue();
            if (node == null || edge == null) {
                continue;
            }
            Vec3 there = node.getLocation().getLocation();
            double dx = there.x - throat.x;
            double dz = there.z - throat.z;
            double length = Math.sqrt(dx * dx + dz * dz);
            if (length < 1e-4) {
                continue;
            }
            raw.add(new Exit(node.getLocation(), BlockNetwork.edgeKey(edge), dx / length, dz / length));
        }
        if (raw.size() != ROADS) {
            return raw;
        }
        // Canonical order first, so a wye and any two-way tie resolve the same way every time.
        raw.sort(Comparator.comparingDouble(Exit::dirX).thenComparingDouble(Exit::dirZ));
        int stem = stem(raw);
        if (stem < 0) {
            return raw;
        }
        Exit along = raw.get(stem);
        Exit first = raw.get((stem + 1) % ROADS);
        Exit second = raw.get((stem + 2) % ROADS);
        // Left of travel: travelling along -along, the driver's left is where (along x branch) < 0.
        Exit left = cross(along, first) < 0 ? first : second;
        Exit right = left == first ? second : first;
        return List.of(along, left, right);
    }

    /** The road that is the stem: the one whose direction best opposes the average of the others. */
    private static int stem(List<Exit> roads) {
        int best = -1;
        double bestScore = -Double.MAX_VALUE;
        for (int i = 0; i < roads.size(); i++) {
            double sx = 0;
            double sz = 0;
            for (int j = 0; j < roads.size(); j++) {
                if (i != j) {
                    sx += roads.get(j).dirX();
                    sz += roads.get(j).dirZ();
                }
            }
            double length = Math.sqrt(sx * sx + sz * sz);
            if (length < 1e-4) {
                continue;
            }
            // Negative dot with the outgoing average: the stem points against the pair.
            double score = -(roads.get(i).dirX() * sx + roads.get(i).dirZ() * sz) / length;
            if (score > bestScore) {
                bestScore = score;
                best = i;
            }
        }
        // A wye has no edge that opposes the other two more than the rest: all three score alike.
        return bestScore > 0.5 ? best : -1;
    }

    private static double cross(Exit a, Exit b) {
        return a.dirX() * b.dirZ() - a.dirZ() * b.dirX();
    }

    /** The three roads' edge keys, in the same order as {@link #exits}, zero where a road is missing. */
    public static long[] exitEdges(Level level, BlockPos anchor) {
        List<Exit> roads = exits(level, anchor);
        long[] keys = new long[ROADS];
        for (int i = 0; i < ROADS; i++) {
            keys[i] = i < roads.size() ? roads.get(i).key() : 0L;
        }
        return keys;
    }

    /** Whether this turnout has the named road at all. */
    public static boolean has(Level level, BlockPos anchor, int road) {
        List<Exit> roads = exits(level, anchor);
        return road >= 0 && road < roads.size() && roads.get(road) != null;
    }

    /** The throat's position, as {@code {x, y, z}}, or null when there is no turnout here. */
    public static double[] centre(Level level, BlockPos anchor) {
        Seat seat = seat(level, anchor);
        if (seat == null) {
            return null;
        }
        Vec3 at = seat.location().getLocation();
        return new double[]{at.x, at.y, at.z};
    }

    /** The throat node twice, for the plan's projection: a turnout is one point, not a span. */
    public static double[] rails(Level level, BlockPos anchor) {
        double[] at = centre(level, anchor);
        if (at == null) {
            return null;
        }
        return new double[]{at[0], at[1], at[2], at[0], at[1], at[2]};
    }

    // ------------------------------------------------------------------- the demand

    /** The road the blades are asked for, or -1 when nothing is asked for or it names no road. */
    public static int read(Level level, BlockPos anchor) {
        List<TurnoutPoint> points = pointsOf(level, anchor);
        if (points.isEmpty()) {
            return -1;
        }
        TrackNodeLocation demand = points.get(0).demand();
        if (demand == null) {
            return -1;
        }
        List<Exit> roads = exits(level, anchor);
        for (int i = 0; i < roads.size(); i++) {
            if (roads.get(i) != null && demand.equals(roads.get(i).node())) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Ask this turnout for a road, on every point that serves it.
     *
     * <p><b>The road is resolved to a node here, once.</b> Everything downstream - the selection the
     * train makes, the read-back the panel shows, the fault the machine reports - compares that
     * node. A rebuild that renames roads therefore cannot move a train onto a branch nobody asked
     * for; at worst the named node stops existing and the machine says so.
     */
    public static boolean set(Level level, BlockPos anchor, int road) {
        List<Exit> roads = exits(level, anchor);
        if (road < 0 || road >= roads.size() || roads.get(road) == null) {
            return false;
        }
        TrackNodeLocation wanted = roads.get(road).node();
        List<TurnoutPoint> points = pointsOf(level, anchor);
        if (points.isEmpty()) {
            return false;
        }
        for (TurnoutPoint point : points) {
            point.setDemand(wanted);
        }
        Seat seat = seat(level, anchor);
        if (seat != null) {
            seat.graph().markDirty();
        }
        return true;
    }

    /** Stop asking for anything; the blades stay where they were last put. */
    public static boolean clear(Level level, BlockPos anchor) {
        List<TurnoutPoint> points = pointsOf(level, anchor);
        if (points.isEmpty()) {
            return false;
        }
        for (TurnoutPoint point : points) {
            point.setDemand(null);
        }
        Seat seat = seat(level, anchor);
        if (seat != null) {
            seat.graph().markDirty();
        }
        return true;
    }

    // ------------------------------------------------------------------- selection

    /**
     * The road a train must take at the throat it is standing in front of, or null for "ask the
     * game".
     *
     * <p>Called from the mixin that wraps Create's own track selection. It looks at the points
     * stored on the edge being travelled, keeps the ones that govern the direction of travel (their
     * throat is the node being approached) and answers with the candidate that leads to the node the
     * route asked for.
     *
     * <p>The candidate list comes from Create and has already been filtered for reachability and for
     * edges that are too sharp to travel; this method only chooses among them, so a demand that names
     * a road the train cannot physically take ends in "no answer". <b>"No answer" is not a stop.</b>
     * The caller is the redirect in {@code TravellingPointMixin}, and when this returns null it hands
     * the question to Create's own selector - the train takes the straightest road, as it would with
     * no turnout of ours on the edge. A rake must not be stopped here: nothing in this class may
     * return null to {@code travel}, which dereferences the answer. Stopping a train whose route and
     * points disagree is the ATC's job and happens before the throat, from the route's own report;
     * what is guaranteed here is only that this mod never *chooses* a road nobody asked for.
     */
    public static Map.Entry<TrackNode, TrackEdge> steer(TrackEdge arriving,
                                                        Pair<Boolean, List<Map.Entry<TrackNode, TrackEdge>>> pair) {
        if (!announced) {
            announced = true;
            LOGGER.info("[create_railway_engineering] turnout selection is live:"
                    + " the road at a throat is decided by this mod");
        }
        if (arriving == null || pair == null || pair.getSecond() == null) {
            return null;
        }
        TrackNode heading = pair.getFirst() ? arriving.node2 : arriving.node1;
        if (heading == null) {
            return null;
        }
        List<TrackEdgePoint> points = arriving.getEdgeData() == null
                ? null : arriving.getEdgeData().getPoints();
        if (points == null || points.isEmpty()) {
            return null;
        }
        for (TrackEdgePoint point : points) {
            if (!(point instanceof TurnoutPoint turnout) || !turnout.wants()) {
                continue;
            }
            if (!turnout.isPrimary(heading)) {
                continue;
            }
            Map.Entry<TrackNode, TrackEdge> taken = turnout.pick(pair.getSecond(), arriving);
            if (taken != null) {
                return taken;
            }
            // The turnout was asked for a road that is not on offer from here. Do not guess: the
            // machine's own report is what stops the train, and a silent fallback to "straightest"
            // is how a rake ends up on a branch nobody asked for.
            return null;
        }
        return null;
    }

    /** One line describing the roads, for the diagnostics: {@code SLR} with {@code -} for none. */
    public static String roadText(Level level, BlockPos anchor) {
        List<Exit> roads = exits(level, anchor);
        if (roads.isEmpty()) {
            return "---";
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < ROADS; i++) {
            out.append(i < roads.size() ? "SLR".charAt(i) : '-');
        }
        return out.toString();
    }

    /** Ordered, cheap view of a throat's points, for diagnostics. */
    public static Map<String, String> describe(Level level, BlockPos anchor) {
        Map<String, String> out = new LinkedHashMap<>();
        Seat seat = seat(level, anchor);
        if (seat == null) {
            out.put("turnout", "none");
            return out;
        }
        List<Exit> roads = exits(seat);
        out.put("roads", String.valueOf(roads.size()));
        out.put("demand", String.valueOf(read(level, anchor)));
        out.put("points", String.valueOf(pointsOf(level, anchor).size()));
        return out;
    }

    /** Logged once when a machine finds a turnout with a shape this class cannot name. */
    public static void complain(Level level, BlockPos machine, String why) {
        if (level == null || machine == null) {
            return;
        }
        // Once every ten seconds per box. The look that produces this runs once a second, and a box
        // standing beside a crossing would otherwise write the same line sixty times a minute for as
        // long as the world is open - which is how a useful line becomes one nobody reads.
        long now = level.getGameTime();
        Long last = TOLD.get(machine.asLong());
        if (last != null && now - last < COMPLAIN_PERIOD) {
            return;
        }
        TOLD.put(machine.asLong(), now);
        LOGGER.info("[create_railway_engineering] turnout at {}: {}", machine.toShortString(), why);
    }
}
