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
import net.createmod.catnip.data.Couple;
import net.createmod.catnip.data.Pair;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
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

    /**
     * How many roads a turnout has, at the fewest: the stem and two branches.
     *
     * <p><b>A throat is not always three.</b> A single-track junction is, and so is a passing loop,
     * but a station throat where three platform roads meet one line has four edges on the same node,
     * and a fan of four has five. Refusing those meant the machine had nothing to name, the route
     * had nothing to hold, and the selector fell back to Create's own "straightest" answer - which
     * is how a train that the plan sent down the third road took the first one instead. So three is
     * the floor, not the count: every place that used to read "exactly three" reads "three or more",
     * and every list of roads is built to its own length.
     */
    public static final int ROADS = 3;

    /** The most roads one throat may have before it is something other than a turnout - a fan of a
     * yard ladder, or a node that a foreign mod has stacked edges on. Above this the machine still
     * refuses, and says so; between {@link #ROADS} and this it names every road it finds. */
    public static final int MAX_ROADS = 8;

    /**
     * How long a written demand stands without being read back, in milliseconds.
     *
     * <p><b>A demand is a lease, not a title.</b> The table below outlives the points on purpose - a
     * train and a turnout can sit in two different graphs - but it must not outlive the machine that
     * asked. The run of 01:57 is what a demand with no expiry costs: the machine beside the throat
     * was asked for road 1, its write was refused (the throat had four edges and this class insisted
     * on three), so nothing refreshed the table, and an hour-old entry kept steering every train
     * through that throat onto the branch it named. The points, the lamp and the record all agreed
     * with each other; the table disagreed with the rails. Machines read back four times a second,
     * so two seconds of silence means the machine is gone, unloaded, or broken - and in all three
     * cases its last wish is not a decision any more.
     */
    private static final long DEMAND_TTL = 2000L;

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

    /** Last moment each throat wrote a selection line, in fiftieths of a second; see {@link #tell}. */
    private static final Map<Long, Long> TOLD_STEER = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * What each throat has been asked for, filed under the dimension and the block it stands on.
     *
     * <p><b>Because a train and a turnout can be in two different graphs.</b> Create's graph is one
     * connected network; a rebuild splits and merges them, and a point is filed under the graph it
     * was added to rather than the graph the rails ended up in. The selector runs inside the train's
     * own {@code TravellingPoint} and is handed that train's graph, so a point that is one graph
     * over is invisible to it - while the machine beside the turnout, which searches every graph,
     * still reads the demand and reports it correct. The run of 01:31 is exactly that:
     * {@code turnout steer at -56,-48,68 via no-point (graph holds 6 of this mod's points)} twice,
     * {@code points at this throat: 3} between them, and the train on the straight road.
     *
     * <p>The block is the one identity both graphs agree on, so this map is what the selector reads
     * first. It is also what makes the demand outlive a lost point: a machine may be unable to write
     * to a graph, but it can always say what it wants.
     *
     * <p><b>And the block alone is not an address.</b> A packed {@link BlockPos} loses the level it
     * was packed in, so a throat at {@code 100,100} in the overworld and one at the same numbers in
     * the nether were filed as the same turnout - one machine's request would answer for a turnout
     * half a world away, and the first to write would decide for both. The points never had this
     * problem: a {@link TrackNodeLocation} carries its dimension and comparison checks it. Filing
     * the table the same way costs one field and removes a class of answer that is confidently
     * wrong.
     */
    private static final Map<Key, Demand> DEMANDS = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * What a demand is filed under.
     *
     * <p>The dimension is the node's own {@link TrackNodeLocation#getDimension()} where one is
     * available - the selector runs inside Create's movement code and is handed a graph and an
     * edge, never a level - and {@code level.dimension()} everywhere else. Both are the same
     * {@code ResourceKey}, so the two sides meet.
     */
    private record Key(ResourceKey<Level> dimension, long pos) {
    }

    private Turnouts() {
    }

    /**
     * One throat's request: the node the wanted road leads to, the road number it was, and when the
     * wish stops being a decision.
     *
     * <p>{@code until} is a lease in milliseconds; a demand read straight out of a point carries
     * {@code Long.MAX_VALUE}, because a point that is standing in the graph is a machine that is
     * still asking - it does not need a clock to prove it. Anything written into the table by
     * {@link #set} carries two seconds and is refreshed on every write, so a machine that stops
     * writing, or is unloaded, lets its demand lapse instead of steering trains forever.
     */
    public record Demand(TrackNodeLocation exit, int road, long until) {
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
            TrackNode node = nodeAt(graph, throat);
            if (node != null) {
                // <b>The graph's own copy of the location, not the one the point remembers.</b>
                // Everything downstream - the connection lookups, the tangent sign in {@link
                // #leaving}, the candidate matches - is keyed by this location. A point attached
                // before a rebuild holds an equal-looking node with a different height offset, and
                // a graph keyed by that offset would then answer "no such node" to every question
                // asked in its name. Handing back the live node's location keeps the rest of the
                // class from having to know about it.
                return new Seat(graph, node, node.getLocation());
            }
        }
        return null;
    }

    /**
     * The throat at a block, found from the graph's nodes alone - no points of ours needed.
     *
     * <p><b>A machine's binding must survive the loss of its points.</b> {@link #seat} answers from
     * the points this mod attached, and those live on one graph: a rebuild splits a network, drops a
     * point it cannot place, or has not yet re-read ours from a save. Every one of those made
     * "which throat do I drive" answer null, and a machine that then ran the sweep could lose the
     * binding for a second - or, when the sweep saw two candidates, for good. The panels and the
     * controller read that binding, so the machine went on standing beside a turnout the whole
     * railway could no longer see: "no throat" on the plate, "unmanned on the plan" in the cab.
     *
     * <p>The node is the same thing from the graph's side, and it is enough to re-attach with.
     */
    public static Seat anchorSeat(Level level, BlockPos anchor) {
        if (level == null || anchor == null) {
            return null;
        }
        for (TrackGraph graph : graphs(level)) {
            if (graph == null || graph.isEmpty()) {
                continue;
            }
            try {
                for (TrackNodeLocation location : graph.getNodes()) {
                    if (location == null || !anchor.equals(blockOf(location))) {
                        continue;
                    }
                    TrackNode node = nodeAt(graph, location);
                    if (node == null) {
                        continue;
                    }
                    Map<TrackNode, TrackEdge> out = graph.getConnectionsFrom(node);
                    int degree = out == null ? 0 : out.size();
                    if (degree < ROADS || degree > MAX_ROADS) {
                        continue;
                    }
                    return new Seat(graph, node, node.getLocation());
                }
            } catch (RuntimeException rebuilding) {
                // A graph being rebuilt answers nothing this tick; the next look asks again.
            }
        }
        return null;
    }

    /**
     * The graph's node for a location, falling back to the block it stands on.
     *
     * <p>The exact entry is asked first - that is the cheap and usual case. When it is missing, the
     * node still exists under a location whose packed height offset differs by a pixel or two, and
     * the node set is small enough (one entry per track end) to look for it by block. A turnout that
     * cannot be located is a machine that reports "no split within eight blocks" while standing
     * beside one, which is the fault this whole file keeps being rewritten for.
     */
    public static TrackNode nodeAt(TrackGraph graph, TrackNodeLocation at) {
        if (graph == null || at == null) {
            return null;
        }
        TrackNode node = graph.locateNode(at);
        if (node != null) {
            return node;
        }
        BlockPos want = blockOf(at);
        if (want == null) {
            return null;
        }
        try {
            for (TrackNodeLocation candidate : graph.getNodes()) {
                if (candidate == null || !want.equals(blockOf(candidate))) {
                    continue;
                }
                node = graph.locateNode(candidate);
                if (node != null) {
                    return node;
                }
            }
        } catch (RuntimeException rebuilding) {
            // The graph is being rebuilt; "not this time" is not "no such node".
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
                // Three or more is a throat with a choice on it, and that is the whole test. Six
                // roads is a fan and still nameable; only a node stacked past anything a player
                // would call a junction is refused, and that one still says why.
                if (degree < ROADS || degree > MAX_ROADS) {
                    if (degree > MAX_ROADS) {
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
                if (out == null || out.size() < ROADS || out.size() > MAX_ROADS) {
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

    /**
     * Every three-road throat standing in one of these chunks.
     *
     * <p><b>The graph, not a block.</b> A turnout is a node of the track graph and exists whether or
     * not anything is standing beside it - the block a player can see may be SimuRail's, may be
     * nothing at all, and may have been broken while the rails stayed. Enumerating blocks therefore
     * cannot answer "is there a turnout on my plan that nobody drives": it answers "is there a
     * switch-shaped block here", which after SimuRail stopped steering trains is a lamp and no longer
     * a turnout that needs a driver.
     *
     * <p><b>Screened by chunk so the plan does not pay for the whole network.</b> The caller has
     * already worked out the chunks its plan runs through; a node is only worth a second look if it
     * stands in one of them, which costs a chunk-key test per node and a graph lookup for the few
     * that pass.
     */
    public static List<Seat> throatsIn(Level level, java.util.Set<Long> chunks) {
        List<Seat> found = new ArrayList<>();
        if (level == null || chunks == null || chunks.isEmpty()) {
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
                if (!level.dimension().equals(location.getDimension())) {
                    continue;
                }
                Vec3 there = location.getLocation();
                long key = net.minecraft.world.level.ChunkPos.asLong(
                        net.minecraft.core.SectionPos.blockToSectionCoord(Mth.floor(there.x)),
                        net.minecraft.core.SectionPos.blockToSectionCoord(Mth.floor(there.z)));
                if (!chunks.contains(key)) {
                    continue;
                }
                TrackNode node = graph.locateNode(location);
                if (node == null) {
                    continue;
                }
                Map<TrackNode, TrackEdge> out = graph.getConnectionsFrom(node);
                if (out == null || out.size() < ROADS || out.size() > MAX_ROADS) {
                    continue;
                }
                found.add(new Seat(graph, node, location));
            }
        }
        return found;
    }

    /**
     * Whether a throat is a split with a single approach - a turnout - rather than a crossing.
     *
     * <p><b>The difference is whether anything can be set wrong.</b> A turnout is a funnel: one road
     * carries on to the single-track side, the others fan away, so a train can be sent down the wrong
     * one and a machine is what prevents it. A four-way crossing - and the three-way split that has
     * the same geometry from the fourth side - has no such road: every arm is a continuation, there
     * is no blade position to hold, and counting it as "a turnout nobody drives" put a signal failure
     * on every plan that ran over one. It can still be bound and steered by a machine placed there
     * on purpose - {@link #near} finds it and {@link #set} names its roads - it just is not a
     * turnout that a train may be held for want of.
     */
    public static boolean isTurnout(Seat seat) {
        if (seat == null) {
            return false;
        }
        List<Exit> roads = exits(seat);
        return roads.size() >= ROADS && stem(roads) >= 0;
    }

    /** The same, by anchor. */
    public static boolean isTurnout(Level level, BlockPos anchor) {
        return isTurnout(seat(level, anchor));
    }

    /**
     * The throat of a seat as a block position - what a machine remembers and a client draws.
     */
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

    /**
     * Whether two node locations name the same node, without insisting on the graph's own equality.
     *
     * <p><b>{@code TrackNodeLocation.equals} is stricter than "the same node".</b> It compares the
     * packed {@code Vec3i} coordinates <i>and</i> {@code yOffsetPixels} <i>and</i> the dimension
     * key. Create's {@code TrackEdgePoint.isPrimary} is exactly that equality - {@code
     * edgeLocation.getSecond().equals(node.getLocation())} - and this mod used it to decide whether
     * a point governs the direction a train is arriving from.
     *
     * <p><b>Which made a turnout invisible for a millimetre of height.</b> The point stores the
     * throat as it stood when it was attached; a rebuild re-creates the node with the same
     * coordinates and the same block, and an offset that has been recomputed. The equality then
     * fails, the selector finds no point of ours on the throat, and the train is answered by
     * Create's own "straightest road" - a clean, plausible, wrong answer, with every light and every
     * report still reading correct because those read the demand, not the selection. The run of
     * 01:15 is that: {@code turnout steer at -56,-48,68 via no-point} on six consecutive ticks while
     * the machine beside it reported {@code conns=3 roads=3 points=3 demand=1}.
     *
     * <p>The block position is the identity this mod already uses everywhere else - {@link
     * #anchorOf}, {@link TurnoutPoint#anchor} - so it is the second opinion, not a guess. Two
     * different throats cannot share a block: a block holds one track segment, and a segment has at
     * most two ends.
     */
    public static boolean sameNode(TrackNodeLocation a, TrackNodeLocation b) {
        if (a == null || b == null) {
            return false;
        }
        if (a.equals(b)) {
            return true;
        }
        if (a.getDimension() != null && b.getDimension() != null
                && !a.getDimension().equals(b.getDimension())) {
            return false;
        }
        BlockPos left = blockOf(a);
        return left != null && left.equals(blockOf(b));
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
        if (out == null || out.size() < ROADS || out.size() > MAX_ROADS) {
            return null;
        }
        int added = 0;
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
            double position = edge.node1 != null && sameNode(edge.node1.getLocation(), throat)
                    ? Math.max(0.0, edge.getLength() - 0.5) : 0.5;
            TurnoutPoint point = TurnoutPoint.of(machine, neighbourAt, throat, position);
            seat.graph().addPoint(TurnoutPoint.TYPE, point);
            added++;
        }
        if (added > 0) {
            // <b>Points being put back is news.</b> It means a throat that was driving itself a
            // second ago had lost them - a rebuild that could not place them, a save written before
            // this feature existed, or a chunk that unloaded while the machine kept its binding. The
            // recovery is silent and correct, and the reason it was needed is the interesting part;
            // one line here is what turns "the panel said 未锁定 for a moment" into a fact.
            //
            // <b>And the line has to say whether the write took.</b> A throat answered "4 point(s)
            // put back" every two hundred milliseconds for a minute while
            // {@code points stored=0}, and there was nothing in the file to tell the three possible
            // reasons apart: the points went to a graph the manager no longer holds, they went to
            // the right graph under a throat block that does not compare equal, or they went
            // somewhere and were taken off again before the next look. So the write is read back
            // here, in the same call, and the graphs are listed with their counts and identities -
            // one line that separates the three.
            String report = storeReport(level, anchor, seat.graph(), added);
            LOGGER.info("[create_railway_engineering] turnout attach at {}: {} point(s) put back"
                            + " for the box at {}  -  {}", anchor.toShortString(), added,
                    machine.toShortString(), report);
            // The same fact into the run file, so a write and the selections either side of it can
            // be read on one time axis. A throat that is written every two hundred milliseconds and
            // answers "4 put back" each time is only understandable next to what the selector was
            // being told in the same seconds.
            TurnTrace.record(anchor, "attach", "attach " + added + " point(s) at "
                    + anchor.toShortString() + " -> " + report);
        }
        seat.graph().markDirty();
        return anchor;
    }

    /**
     * What the graph holds for this throat immediately after a write, and where else the points are.
     *
     * <p><b>Three faults, three shapes, one line.</b> "Attach succeeded and the throat still reads
     * empty" has three causes that need opposite repairs, and a log that only says "4 point(s) put
     * back" cannot tell them apart:
     *
     * <ul>
     *   <li>the write went to a graph the manager no longer holds - the identity of the graph
     *       written to will be absent from the manager list;
     *   <li>the write landed on the right graph under a throat block that does not compare equal -
     *       the graph will show the points, and each one's own {@code anchor} will be printed and
     *       will differ from the wanted block;
     *   <li>the write landed and was removed again within the same call - the graph will show none,
     *       and so will every other graph, which is the shape that says the removal comes from
     *       Create's own point storage rather than from this mod.
     * </ul>
     *
     * <p>The list is short on purpose: one entry per graph in the manager, {@code #identity:count},
     * with a {@code *} on the graph the points were written to. A count of {@code -1} means the
     * graph was mid-rebuild and could not be enumerated - "no answer", not "empty".
     */
    private static String storeReport(Level level, BlockPos anchor, TrackGraph used, int added) {
        int stored = pointsOf(level, anchor).size();
        StringBuilder maps = new StringBuilder();
        for (TrackGraph graph : graphs(level)) {
            if (graph == null) {
                continue;
            }
            if (maps.length() > 0) {
                maps.append(' ');
            }
            maps.append('#').append(Integer.toHexString(System.identityHashCode(graph)))
                    .append(':').append(count(graph));
            if (graph == used) {
                maps.append('*');
            }
        }
        StringBuilder text = new StringBuilder("read back ").append(stored).append(" of ")
                .append(added).append("; wrote to #")
                .append(Integer.toHexString(System.identityHashCode(used)))
                .append("; manager [" + maps + "]");
        if (stored == 0 && used != null) {
            // The points are in the graph but do not answer to this block: say which block each one
            // does answer to, so "landed under another throat" is a fact rather than a theory.
            StringBuilder claims = new StringBuilder();
            try {
                for (TurnoutPoint point : used.getPoints(TurnoutPoint.TYPE)) {
                    if (point == null) {
                        continue;
                    }
                    if (claims.length() > 0) {
                        claims.append(' ');
                    }
                    claims.append(point.anchor());
                }
            } catch (RuntimeException rebuilding) {
                claims.append("(graph mid-rebuild)");
            }
            text.append(claims.length() == 0 ? "; no point of ours in that graph"
                    : "; that graph holds ours at [" + claims + "]");
        }
        return text.toString();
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
        // <b>The request goes when the last machine holding the throat goes.</b> One box leaving
        // must not disarm another that still drives the same blades - that is why the points are
        // removed per machine - but a throat with no points and no machine must not steer a train
        // either, which is what the map alone would do.
        if (pointsOf(level, anchor).isEmpty()) {
            DEMANDS.remove(key(level, anchor));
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
        if (out == null || out.size() < ROADS || out.size() > MAX_ROADS) {
            // <b>The roads of this turnout are the edges this mod put a point on.</b> A connection
            // count that is not three used to end the answer here, and it is not only a rebuild that
            // produces it: a foreign switch standing beside the same throat detaches and re-attaches
            // its own branch edges while it re-resolves them, so the node can hold four edges for a
            // while, or two, with every rail where it was. Reading that as "this turnout has no
            // roads" made the machine report no demand, the route count it against the plan, and the
            // train stop four blocks short of points that were thrown for it - the run of 00:08 has
            // the same switch {@code road=0 actual=0 open=yes} at twelve blocks and {@code road=-1
            // actual=-1 open=no} at five and a half. The points are this mod's own record of the
            // arrival edges, written with the throat as the second node; that is the answer,
            // whatever somebody else has done to the node today.
            out = fromPoints(seat);
            if (out == null) {
                return List.of();
            }
        }
        Vec3 throat = seat.location().getLocation();
        List<Exit> raw = new ArrayList<>(Math.max(ROADS, out.size()));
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
            // <b>The heading of the rail where it leaves the throat, not the chord to the far
            // node.</b> A road's direction was read from the throat to the other end of the edge,
            // and on a turnout whose approach is a curve - which is most of them here, the plan
            // itself is one long curve - the chord is tens of degrees away from the rails it is
            // meant to describe. The plate on the sleepers is turned by that number, so it lay
            // across the sleepers at an angle, half on the ballast; and the left/right naming of
            // the branches, which also reads it, was being decided by the far end of a curve
            // rather than by the way the branch actually leaves the points. {@code
            // getDirectionAt} reads the edge's own geometry a block from the throat, which is
            // what the wheels and the driver both see there.
            double[] near = leaving(edge, seat.location());
            if (near != null) {
                dx = near[0];
                dz = near[1];
                length = Math.sqrt(dx * dx + dz * dz);
                if (length < 1e-4) {
                    continue;
                }
            }
            raw.add(new Exit(node.getLocation(), BlockNetwork.edgeKey(edge), dx / length, dz / length));
        }
        // <b>Sorted before anything else, including the short answers.</b> The index of a road is
        // written into a machine and read back from it, so it has to mean the same set of rails on
        // every tick. Iteration order over the connection map is not that: a throat that is briefly
        // down to two edges - which a foreign switch produces on every rebuild, by detaching and
        // re-attaching its own branches - used to come back in hash order, so "road 1" named one
        // branch now and another branch a second later. The machine read back the road it had
        // written, reported agreement, and the train took the road the index happened to point at.
        return order(raw);
    }

    /**
     * Put the exits of a throat in the order this class numbers them.
     *
     * <p><b>Stem first, then the branches from left to right, however many there are.</b> The stem
     * is the road that carries on along the single-track side, so road 0 keeps meaning "straight
     * through" for a machine, a plate and a saved target. The rest are ordered by {@code
     * cross(stem, branch)} - the sign Railways uses in {@code TrackSwitch.sortExits} to call a
     * branch left of travel - so road 1 is the leftmost branch, road 2 the next one, and so on. For
     * the three-road case this is exactly the {@code [stem, left, right]} this class has always
     * returned; for a station throat of four or five it extends the same rule past the third road
     * instead of refusing to answer.
     *
     * <p><b>An unorderable throat still has roads.</b> A wye, or the four-way crossing a diamond
     * makes, has no edge that stands apart from the others as a stem; those keep the plain sort by
     * direction, which is just as deterministic - the point of the sort is that two ticks agree,
     * not that the first road is special.
     */
    private static List<Exit> order(List<Exit> raw) {
        raw.sort(Comparator.comparingDouble(Exit::dirX).thenComparingDouble(Exit::dirZ));
        if (raw.size() < ROADS) {
            return raw;
        }
        int stem = stem(raw);
        if (stem < 0) {
            return raw;
        }
        Exit along = raw.get(stem);
        List<Exit> rest = new ArrayList<>(raw);
        rest.remove(stem);
        // <b>Left of travel, with the sign the two switch mods use.</b> Railways decides a side in
        // {@code TrackSwitch.sortExits} with {@code cross(arriving, exit) < 0 -> left}, where
        // {@code arriving} runs from the edge's first node to its second - that is, <i>into</i> the
        // throat - and the exits leave the throat. The stem {@code along} here is the same line
        // turned round, because a road is stored as throat-to-far-node; so the whole rule reads
        // {@code cross(along, exit) > 0 -> left}. Copied with the sign flipped the other way it
        // names every left-hand branch "right", which is a mirror on the plate and in the panel
        // while the control path - which only ever compares node identities - stays correct.
        rest.sort(Comparator.comparingDouble((Exit exit) -> -cross(along, exit))
                .thenComparingDouble(exit -> -(along.dirX() * exit.dirX()
                        + along.dirZ() * exit.dirZ())));
        List<Exit> out = new ArrayList<>(raw.size());
        out.add(along);
        out.addAll(rest);
        return out;
    }

    /**
     * The direction an edge's rails leave the throat, read a block into the edge.
     *
     * <p>Create measures a distance along the edge from {@code node1}, and
     * {@code getDirectionAt} answers the edge's own tangent there - through a bezier when the edge
     * is one, which is the only way to get the heading of a curved branch right. Null when the edge
     * is too short to sample or the geometry cannot be read, and the caller then keeps the chord.
     */
    private static double[] leaving(TrackEdge edge, TrackNodeLocation throat) {
        if (edge == null || throat == null || edge.node1 == null || edge.node2 == null) {
            return null;
        }
        try {
            double length = edge.getLength();
            if (!(length > 2.0)) {
                return null;
            }
            // <b>The sign is decided by a comparison that can be trusted.</b> Which end of the edge
            // the throat is decides both where along the edge the tangent is sampled and whether it
            // has to be turned round. Deciding that with the graph's strict equality - which counts
            // the node's height offset - read the tangent from the wrong end whenever the offsets
            // differed, and the result is not "no heading" but the opposite heading: the arrow on
            // the plate then points down the road the train was <i>not</i> sent along, and the left
            // and right names swap with it.
            boolean atFirst = sameNode(edge.node1.getLocation(), throat);
            double along = atFirst ? 1.0 : length - 1.0;
            Vec3 dir = edge.getDirectionAt(Math.max(0.5, Math.min(length - 0.5, along)));
            if (dir == null) {
                return null;
            }
            // The tangent runs with increasing position, node1 to node2; an edge whose throat is
            // its second node therefore points out of the throat the other way.
            double dx = atFirst ? dir.x : -dir.x;
            double dz = atFirst ? dir.z : -dir.z;
            double len = Math.sqrt(dx * dx + dz * dz);
            return len < 1e-4 ? null : new double[]{dx / len, dz / len};
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    /**
     * The three roads, read from the points this mod placed on the throat's arrival edges.
     *
     * <p>Returns null when the points do not describe exactly three edges - a machine that has not
     * bound yet, or a half-attached set - because then the connection map below is still the better
     * answer and the caller has already tried it.
     */
    private static Map<TrackNode, TrackEdge> fromPoints(Seat seat) {
        Collection<TurnoutPoint> points;
        try {
            points = seat.graph().getPoints(TurnoutPoint.TYPE);
        } catch (RuntimeException rebuilding) {
            return null;
        }
        if (points == null || points.isEmpty()) {
            return null;
        }
        Map<TrackNode, TrackEdge> out = new LinkedHashMap<>();
        for (TurnoutPoint point : points) {
            if (point == null || !sameNode(seat.location(), point.throat())) {
                continue;
            }
            TrackNodeLocation neighbour = point.neighbour();
            if (neighbour == null) {
                continue;
            }
            TrackNode node = nodeAt(seat.graph(), neighbour);
            if (node == null || node == seat.throat()) {
                continue;
            }
            // The pair may be stored in either order by the graph; ask both before giving up.
            TrackEdge edge = seat.graph().getConnection(Couple.create(node, seat.throat()));
            if (edge == null) {
                edge = seat.graph().getConnection(Couple.create(seat.throat(), node));
            }
            if (edge == null) {
                continue;
            }
            out.put(node, edge);
        }
        return out.size() >= ROADS ? out : null;
    }

    /** The road that is the stem: the one whose direction best opposes the average of the others. */
    /**
     * The road that is the stem: the one that stands alone, with no other road near its heading.
     *
     * <p><b>Not "the one most opposed to the average of the rest".</b> That test is right for three
     * roads and wrong for four. On a throat with one stem and three branches, take the left branch
     * and average the other three: the arithmetic centre of the stem and the right branch cancels,
     * so what is left is the straight branch, and the left branch is <i>opposed</i> to that - it
     * scored highest and was named the stem. Road 0 then meant a branch, the plate called it
     * "straight", and a plan asking for the straight road named the branch in the middle.
     *
     * <p>What actually distinguishes a stem is that the other roads are all on one side of it: a
     * turnout is a funnel, wide on the branch side and narrow on the stem side. So a road is the stem
     * when its nearest neighbour in heading is far away - over a right angle - and clearly farther
     * than the nearest neighbour of any other road. A wye (three roads at a hundred and twenty
     * degrees) and a diamond (four at right angles) have no such road: every candidate ties, the
     * margin is nothing, and this answers -1, which sends {@link #order} back to the plain sort.
     */
    private static int stem(List<Exit> roads) {
        int best = -1;
        double bestApart = Double.MAX_VALUE;
        double runnerUp = Double.MAX_VALUE;
        for (int i = 0; i < roads.size(); i++) {
            double nearest = -Double.MAX_VALUE;
            for (int j = 0; j < roads.size(); j++) {
                if (i == j) {
                    continue;
                }
                nearest = Math.max(nearest,
                        roads.get(i).dirX() * roads.get(j).dirX()
                                + roads.get(i).dirZ() * roads.get(j).dirZ());
            }
            if (nearest < bestApart) {
                runnerUp = bestApart;
                bestApart = nearest;
                best = i;
            } else if (nearest < runnerUp) {
                runnerUp = nearest;
            }
        }
        // A right angle to the nearest other road, and a clear margin over the next best candidate:
        // only then is this a stem rather than one arm of a symmetric junction.
        return bestApart < -0.17 && runnerUp - bestApart > 0.5 ? best : -1;
    }

    private static double cross(Exit a, Exit b) {
        return a.dirX() * b.dirZ() - a.dirZ() * b.dirX();
    }

    /** The roads' edge keys, in the same order as {@link #exits}, zero where a road is missing. */
    public static long[] exitEdges(Level level, BlockPos anchor) {
        List<Exit> roads = exits(level, anchor);
        long[] keys = new long[Math.max(ROADS, roads.size())];
        for (int i = 0; i < keys.length; i++) {
            keys[i] = i < roads.size() && roads.get(i) != null ? roads.get(i).key() : 0L;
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

    /**
     * The throat twice, for the plan's projection: a turnout is one point, not a span.
     *
     * <p><b>Four numbers, in the order {@code SimuRailBridge.switchRails} speaks.</b> That method
     * answers {@code {x1, z1, x2, z2}} - the two ends of a switch's rails - and its callers index
     * the array as two x/z pairs. An earlier version of this method returned {@code {x, y, z, x, y,
     * z}}, on the strength of it also being "the same point twice"; every caller then read the
     * height as a Z and the depth as an X, so the sampled position fell tens of blocks off the
     * railway and nothing on the plan was ever within reach of it. The visible symptom was a run
     * record saying {@code turnouts 0 on the plan} on a plan drawn straight through a turnout, with
     * the machines themselves listed beside it at {@code off=0.0}.
     */
    public static double[] rails(Level level, BlockPos anchor) {
        double[] at = centre(level, anchor);
        if (at == null) {
            return null;
        }
        return new double[]{at[0], at[2], at[0], at[2]};
    }

    // ------------------------------------------------------------------- the demand

    /** Where a throat's request is filed, for a caller that has the level. */
    private static Key key(Level level, BlockPos anchor) {
        return new Key(level == null ? null : level.dimension(), anchor.asLong());
    }

    /**
     * The live request at a throat, or null when there is none or its lease has run out.
     *
     * <p><b>No dimension, no guess.</b> The selector runs inside Create's movement code, which
     * hands it a graph and an edge and never a level; the dimension comes off the node instead, and
     * a node that has not been placed in a level yet carries null. Reading by block alone in that
     * case would answer with whichever dimension wrote first. One candidate is an answer, two are
     * a shrug - and a shrug leaves the points to decide, which is a state this class already knows
     * how to report.
     */
    private static Demand lookup(long pos, ResourceKey<Level> dimension) {
        if (dimension != null) {
            return fresh(DEMANDS.get(new Key(dimension, pos)));
        }
        Demand only = null;
        for (Map.Entry<Key, Demand> entry : DEMANDS.entrySet()) {
            if (entry.getKey().pos() != pos) {
                continue;
            }
            Demand demand = fresh(entry.getValue());
            if (demand == null || demand.exit() == null) {
                continue;
            }
            if (only != null) {
                return null;
            }
            only = demand;
        }
        return only;
    }

    /** Write a request and start its lease. */
    private static void put(Level level, BlockPos anchor, TrackNodeLocation exit, int road) {
        DEMANDS.put(key(level, anchor), new Demand(exit, road,
                System.currentTimeMillis() + DEMAND_TTL));
    }

    /**
     * Whether this throat is being asked for a road right now, answered without a level.
     *
     * <p><b>For callers that have a node and a graph but no world.</b> The selector and the other
     * mod's own decision loop both run inside train movement, where there is a {@code TrackGraph}
     * and nothing to ask a dimension of; the node carries one, and the lease in {@link #DEMANDS}
     * carries the clock. A throat is held when the table has a live entry naming a road - not when
     * a point merely exists, since a point outlives its request and that is exactly the opinion
     * this class had to stop trusting.
     */
    public static boolean heldAt(ResourceKey<Level> dimension, long pos) {
        Demand held = lookup(pos, dimension);
        return held != null && held.exit() != null;
    }

    /** The road the blades are asked for, or -1 when nothing is asked for or it names no road. */
    public static int read(Level level, BlockPos anchor) {
        if (anchor == null) {
            return -1;
        }
        List<TurnoutPoint> points = pointsOf(level, anchor);
        // <b>The table first, because an entry in it is current and a point is not.</b> A box
        // beside the turnout rewrites its request every five ticks, so an entry that is still
        // inside its lease is a request somebody made moments ago. A point standing in a graph is
        // read as "still asking" with no clock at all, so a throat rebuilt under an old request -
        // or written from a blueprint's copy of a machine that no longer exists - can keep an
        // opinion that nobody has renewed for hours. Asking the points first made that opinion win,
        // and the record then said {@code target=1 actual=1 agrees=yes} while the train took the
        // other road.
        Demand remembered = lookup(anchor.asLong(), level == null ? null : level.dimension());
        if (remembered != null && remembered.exit() != null) {
            return road(level, anchor, remembered.exit(), remembered.road());
        }
        // <b>Then the points, which is where a request that outlived its lease still lives.</b>
        // They are also the only copy that survives a restart: the table is empty when the world
        // loads, and until a machine writes again the points say which road this turnout was left
        // in. Reading them renews the lease, so the selector's copy never outlives the points - a
        // machine that is unloaded stops reading, its entry lapses two seconds later, and the
        // selector goes back to having no opinion instead of holding trains to an old one.
        TrackNodeLocation demand = null;
        int label = -1;
        for (TurnoutPoint point : points) {
            if (point != null && point.demand() != null) {
                demand = point.demand();
                label = point.road();
                break;
            }
        }
        if (demand == null) {
            // <b>A request with no point still exists, and a point with no request still names a
            // road.</b> "No point" must not read as "nothing asked for": that is a machine going
            // dark over points a train is about to be sent through.
            return points.isEmpty() ? -1 : label;
        }
        put(level, anchor, demand, label);
        return road(level, anchor, demand, label);
    }

    /**
     * The number of the road a requested node is now, or {@code label} when the throat cannot be
     * enumerated at this moment.
     */
    private static int road(Level level, BlockPos anchor, TrackNodeLocation demand, int label) {
        List<Exit> roads = exits(level, anchor);
        // <b>An enumeration that cannot answer is not a demand that does not exist.</b> When the
        // throat's connections are momentarily unreadable - Create rebuilding the graph, or a
        // fourth edge standing on the node for a tick - this list is empty, and answering -1 made
        // a set of points that a train is about to be sent through read as "nobody asked for a
        // road": the machine went dark, the route's verdict counted it against, and the train
        // stopped four blocks short of points that were already thrown for it. The node is the
        // decision and it is still there; only the label was lost, and the label was written down
        // beside it for exactly this moment.
        if (roads.size() < ROADS) {
            return label;
        }
        for (int i = 0; i < roads.size(); i++) {
            if (roads.get(i) != null && sameNode(demand, roads.get(i).node())) {
                return i;
            }
        }
        // The enumeration answered, and none of its roads is the requested node. That is a request
        // for track that is not laid here - a fault the machine must report - so the number is not
        // papered over by picking a road; the label the request carried is still the honest answer.
        return label;
    }

    /** The table entry for a throat, or null when its lease has run out; see {@link #Demand}. */
    private static Demand fresh(Demand demand) {
        return demand == null || demand.until() < System.currentTimeMillis() ? null : demand;
    }

    /**
     * Where the points are, as a road: what was asked for if anything was, else what the last train
     * through here was given, else -1.
     *
     * <p><b>An indication is not a request.</b> A turnout nobody has asked anything of still sends
     * trains somewhere - Create gives an unasked throat its straightest edge - and the plate, the
     * lamp and the goggles used to read the request alone. So the moment a train crossed a turnout no
     * route had claimed, every display said "not set" over the very sleepers the wheels were on: the
     * box looked unlocked while it was doing its job. This answers "which road are the points in"
     * from the record of the crossings, and leaves {@link #read} to answer "what was asked for",
     * because the two questions have different answers and the route layer must keep the second one.
     */
    public static int position(Level level, BlockPos anchor) {
        int asked = read(level, anchor);
        if (asked >= 0) {
            return asked;
        }
        List<Exit> roads = exits(level, anchor);
        if (roads.isEmpty()) {
            return -1;
        }
        for (TurnoutPoint point : pointsOf(level, anchor)) {
            TrackNodeLocation last = point.given();
            if (last == null) {
                continue;
            }
            for (int i = 0; i < roads.size(); i++) {
                if (roads.get(i) != null && sameNode(last, roads.get(i).node())) {
                    return i;
                }
            }
        }
        return -1;
    }

    /**
     * The far node of the road the points are in, or null when no road can be read.
     *
     * <p><b>Why a node beside the number.</b> The number is resolved against <i>this</i> side's
     * enumeration of the three roads, and the plate on the sleepers is drawn by the client, which
     * enumerates them again from its own copy of the graph. The two enumerations agree whenever the
     * graph does, and the whole point of the numbering is that they should - but "should" is not
     * "did", and when they do not the driver gets a plate pointing at one branch beside a panel
     * naming another, with nothing anywhere reporting a fault. Carrying the node the number stood for
     * makes the plate and the panel read from the same fact: the client looks the node up in its own
     * three roads and names and draws whatever slot it lands in. If it does not land in any slot, the
     * client has lost the graph and says so, which is at least a fault that can be seen.
     */
    public static BlockPos positionAt(Level level, BlockPos anchor) {
        int road = position(level, anchor);
        List<Exit> roads = exits(level, anchor);
        if (road < 0 || road >= roads.size()) {
            return null;
        }
        Exit exit = roads.get(road);
        return exit == null ? null : blockOf(exit.node());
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
        // <b>Every road the throat has, and never a number past the end.</b> A number means one of
        // the roads this class just enumerated, in that order. Two things are refused here and one
        // is not: a throat briefly down to two edges (a rebuild, a foreign switch re-attaching its
        // own branches) still resolves an index to <i>a</i> node, just not the one the plan meant -
        // the write would succeed, the read-back would agree, and the train would take whatever
        // branch the index landed on. That one is refused: a fault lamp for a tick recovers by
        // itself, and guessing costs a rake. A throat with <i>four</i> roads is not refused: that is
        // a station throat, not a fault, and it is the case this whole class now numbers.
        if (roads.size() < ROADS) {
            return false;
        }
        if (road < 0 || road >= roads.size() || roads.get(road) == null) {
            return false;
        }
        TrackNodeLocation wanted = roads.get(road).node();
        // <b>Written here first, because this is the copy the selector can always reach.</b> The
        // points on the graph are the record a save carries and the panel reads; they are also the
        // record that can be on another graph than the one a train is running in - Create splits a
        // network where a rebuild decides it is no longer connected, and a point does not follow a
        // train across that split. The selection then found no point of ours at a throat whose
        // machine was reporting {@code demand=1} one line earlier, and the train was answered by
        // Create's straightest road. This map is keyed by the block of the throat, which is the same
        // number on both graphs - and it carries the moment it stops counting, so that a machine
        // which is unloaded, broken or simply gone cannot keep steering trains with its last wish.
        put(level, anchor, wanted, road);
        for (TurnoutPoint point : pointsOf(level, anchor)) {
            point.setDemand(wanted, road);
        }
        Seat seat = seat(level, anchor);
        if (seat != null) {
            seat.graph().markDirty();
        }
        // True even with no point on any graph: the demand is recorded and will steer, which is
        // more than a machine reporting a fault over a graph it is not allowed to edit.
        return true;
    }

    /**
     * Keep the request this throat already carries alive, without rewriting it.
     *
     * <p><b>Why this has to exist.</b> {@link #set} is called only when the road asked for differs
     * from the road read back, and {@code read} searches every graph - so a throat whose points
     * live on a graph the train is not running in reads back "already right" for ever and is never
     * written again. The table entry then lapses after its two seconds, and the one graph that
     * matters - the train's - has no point and no request on the tick the wheels reach the blades.
     * Create answers with its straightest road, the train leaves its plan at a throat whose panel
     * said the right road, and every note in the machine's own record agrees with itself.
     *
     * <p>This is the missing half of the two-part write: the point is the durable record, the table
     * is the reachable one, and the reachable one needs a heartbeat while the machine is serving.
     * It does not dirty the graph and does not touch a point - only the expiry moves.
     */
    public static void keep(Level level, BlockPos anchor) {
        if (level == null || anchor == null || level.isClientSide) {
            return;
        }
        Demand held = lookup(anchor.asLong(), level.dimension());
        if (held == null || held.exit() == null) {
            // <b>A lease that lapsed is not a request that never existed.</b> The table is empty
            // after a restart, after an unload long enough for two seconds to pass, and on the
            // first tick of a machine that has only ever read the points; from then on the box
            // reads "already right" from the points, never calls {@link #set}, and the table stays
            // empty for the whole session - so the selector is back to trusting an opinion with no
            // clock on it. Rebuilding from the points (or from the road they name) costs one map
            // write and puts the current copy back in reach of a train in another graph.
            held = recall(level, anchor);
            if (held == null) {
                return;
            }
        }
        put(level, anchor, held.exit(), held.road());
    }

    /**
     * The request a throat still carries, rebuilt from the points that outlived its lease.
     *
     * <p>The points are the durable copy: they are written to the track data and read back with it,
     * so after a restart they are the only record of which road this turnout was left in. A point
     * normally carries both the node and the number; an older one carries only the node, and then
     * the number is read off the throat's current roads - which is the same enumeration the machine
     * itself would have used when it wrote the point.
     */
    private static Demand recall(Level level, BlockPos anchor) {
        List<TurnoutPoint> points = pointsOf(level, anchor);
        for (TurnoutPoint point : points) {
            if (point != null && point.demand() != null) {
                return new Demand(point.demand(), point.road(), Long.MAX_VALUE);
            }
        }
        List<Exit> roads = null;
        for (TurnoutPoint point : points) {
            if (point == null || point.road() < 0) {
                continue;
            }
            if (roads == null) {
                roads = exits(level, anchor);
            }
            if (point.road() < roads.size() && roads.get(point.road()) != null) {
                return new Demand(roads.get(point.road()).node(), point.road(), Long.MAX_VALUE);
            }
        }
        return null;
    }

    /**
     * Whether this throat can still be read as a turnout: three roads leaving it, or more.
     *
     * <p><b>Not the same question as "is a point of ours stored here".</b> The point is a piece of
     * data that survives a rebuild; the roads are the graph's live answer. A throat that comes back
     * from a rebuild with two connections has no choice on it to hold, and the point sitting there
     * says nothing about that. A machine that asks only the first question keeps driving a turnout
     * it cannot read: every panel reads unset and every route that meets it holds the train.
     *
     * <p>Four or more is a station throat and answers yes. This used to answer no, and the result
     * was the worst of both worlds: the machine reported {@code 四条以上股道，无法命名}, the plan's
     * road could not be written, and the route was left to Create's straightest answer - while the
     * demand table still held an old wish for one of the branches.
     */
    public static boolean healthy(Level level, BlockPos anchor) {
        return exits(level, anchor).size() >= ROADS;
    }

    /**
     * What a throat looks like right now, for a log line that has to name the failure.
     *
     * <p>One string, because the alternative - guessing which of the four lookups failed - has
     * already cost several runs: {@code seat} missing, points missing, and a connection count that is
     * not three all print as the same {@code road=-1}.
     */
    public static String explain(Level level, BlockPos anchor) {
        if (level == null || anchor == null) {
            return "no level or no anchor";
        }
        Seat seat = seat(level, anchor);
        int points = pointsOf(level, anchor).size();
        if (seat == null) {
            return "no seat at " + anchor.toShortString() + " (points stored=" + points + ")";
        }
        Map<TrackNode, TrackEdge> out = seat.graph().getConnectionsFrom(seat.throat());
        int conns = out == null ? -1 : out.size();
        int roads = exits(seat).size();
        return "throat " + anchor.toShortString() + " conns=" + conns + " roads=" + roads
                + " points=" + points + " demand="
                + (points == 0 ? "absent"
                : String.valueOf(pointsOf(level, anchor).get(0).road()));
    }

    /** Stop asking for anything; the blades stay where they were last put. */
    public static boolean clear(Level level, BlockPos anchor) {
        DEMANDS.remove(key(level, anchor));
        List<TurnoutPoint> points = pointsOf(level, anchor);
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
    public static Map.Entry<TrackNode, TrackEdge> steer(TrackGraph graph, TrackEdge arriving,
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
        List<Map.Entry<TrackNode, TrackEdge>> offered = pair.getSecond();
        BlockPos anchor = blockOf(heading.getLocation());
        // <b>The request first, because it is the only copy with a clock on it.</b> The table holds
        // what a machine asked for a moment ago and lapses if nobody renews it, so an entry inside
        // its lease is by definition current. A point, by contrast, is read as "still asking" for
        // ever: a throat rebuilt under an old request, or one that inherited a blueprint copy's
        // point, can carry an opinion nobody has renewed for hours. Asking the points first made
        // that opinion win, and the record then showed {@code target=1 actual=1 agrees=yes} while
        // the train took the other road. The points are asked after it, and still decide when the
        // table is empty - which is every restart until a machine writes again.
        Demand remembered = anchor == null ? null
                : lookup(anchor.asLong(), heading.getLocation().getDimension());
        if (remembered != null && remembered.exit() != null) {
            Map.Entry<TrackNode, TrackEdge> byDemand = match(remembered.exit(), offered, arriving);
            if (byDemand != null) {
                tell(anchor, "demand", offered, byDemand, "the machine's request");
                return byDemand;
            }
        }
        // <b>Then the points, edge before graph.</b> Asking only the edge the wheels are on is what
        // the reference implementation does, and it is the fast case - but the points of a throat
        // live in the graph, not in one edge object, and an edge object is the thing that changes
        // under another mod's rebuild. A throat whose three arrival edges are re-attached
        // (SimuRail's own re-resolution does exactly that, several times a second) leaves a point on
        // a stale edge, or on no edge at all for a tick, while the graph still holds it. So the edge
        // is asked first and the graph second; both decide by the same node.
        List<TrackEdgePoint> onEdge = arriving.getEdgeData() == null
                ? null : arriving.getEdgeData().getPoints();
        Map.Entry<TrackNode, TrackEdge> taken = answer(onEdge, heading, offered, arriving);
        if (taken != null) {
            tell(anchor, "edge", offered, taken, null);
            return taken;
        }
        List<TurnoutPoint> herd = throatPoints(graph, heading);
        taken = answer(herd, heading, offered, arriving);
        if (taken != null) {
            tell(anchor, "graph", offered, taken, "points at this throat: " + herd.size());
            return taken;
        }
        // <b>Nothing answered, and the line says which kind of nothing.</b> A request that names a
        // node this throat does not offer is a different fault from a request that is not there at
        // all: the first is a machine driving rails that have been relaid under it, the second is a
        // throat with no machine. Both end the same way here - Create's own straightest road - but
        // they are repaired in opposite places.
        if (remembered != null && remembered.exit() != null) {
            tell(anchor, "no-match", offered, null, "wants "
                    + blockOf(remembered.exit()) + ", points here: " + herd.size()
                    + ", graph holds " + count(graph));
        } else {
            tell(anchor, "no-point", offered, null,
                    "graph holds " + count(graph) + " of this mod's points");
        }
        return null;
    }

    /** How many points of this mod the graph holds at all, for the "nobody found it" line. */
    private static int count(TrackGraph graph) {
        if (graph == null) {
            return -1;
        }
        try {
            Collection<TurnoutPoint> all = graph.getPoints(TurnoutPoint.TYPE);
            return all == null ? 0 : all.size();
        } catch (RuntimeException rebuilding) {
            return -1;
        }
    }

    /**
     * The first candidate that leads to the wanted node, or null.
     *
     * <p>The whole of the decision, in one place, so that a demand read from a point and a demand
     * read from {@link #DEMANDS} are answered by exactly the same rule - a difference between the
     * two would be a turnout that steers one way when its point is visible and another when it is
     * not.
     */
    public static Map.Entry<TrackNode, TrackEdge> match(
            TrackNodeLocation demand, List<Map.Entry<TrackNode, TrackEdge>> candidates,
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
            if (node != null && sameNode(demand, node.getLocation())) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * The first point of ours that governs this direction and can answer with one of the offers.
     *
     * <p>Silent about the two ways it can come back empty - a point that was asked for nothing, and
     * a point asked for a road that is not on offer here. Both are the caller's business, and the
     * caller says which one happened in its own log line.
     */
    private static Map.Entry<TrackNode, TrackEdge> answer(
            List<? extends TrackEdgePoint> points, TrackNode heading,
            List<Map.Entry<TrackNode, TrackEdge>> offered, TrackEdge arriving) {
        if (points == null || points.isEmpty()) {
            return null;
        }
        for (TrackEdgePoint point : points) {
            if (!(point instanceof TurnoutPoint turnout) || !turnout.wants()
                    || !turnout.serves(heading)) {
                continue;
            }
            Map.Entry<TrackNode, TrackEdge> taken = turnout.pick(offered, arriving);
            if (taken != null) {
                return taken;
            }
        }
        return null;
    }

    /**
     * This mod's points that stand on the throat the train is approaching, wherever the graph holds
     * them.
     *
     * <p>Read from the graph's own point list rather than from one edge's, so a rebuild that has
     * moved an edge out from under a point cannot make the turnout invisible to the train while the
     * machine beside it still reads the demand and reports it as correct.
     */
    private static List<TurnoutPoint> throatPoints(TrackGraph graph, TrackNode heading) {
        if (graph == null) {
            return List.of();
        }
        Collection<TurnoutPoint> all;
        try {
            all = graph.getPoints(TurnoutPoint.TYPE);
        } catch (RuntimeException rebuilding) {
            // The graph is being rebuilt under us; "not this time" is not "no points".
            return List.of();
        }
        if (all == null || all.isEmpty()) {
            return List.of();
        }
        TrackNodeLocation throat = heading.getLocation();
        List<TurnoutPoint> out = null;
        for (TurnoutPoint point : all) {
            if (point == null || !sameNode(throat, point.throat())) {
                continue;
            }
            if (out == null) {
                out = new ArrayList<>(ROADS);
            }
            out.add(point);
        }
        return out == null ? List.of() : out;
    }

    /** One line per throat per second while a train is being decided, naming what answered. */
    private static void tell(BlockPos anchor, String how,
                             List<Map.Entry<TrackNode, TrackEdge>> offered,
                             Map.Entry<TrackNode, TrackEdge> taken, String note) {
        if (anchor == null) {
            return;
        }
        StringBuilder offers = new StringBuilder();
        if (offered != null) {
            for (Map.Entry<TrackNode, TrackEdge> entry : offered) {
                if (offers.length() > 0) {
                    offers.append(' ');
                }
                offers.append(entry.getKey() == null ? "?" : blockOf(entry.getKey().getLocation()));
            }
        }
        String road = taken == null || taken.getKey() == null
                ? "none" : blockOf(taken.getKey().getLocation()).toShortString();
        String full = anchor.toShortString() + " via " + how + " [" + offers + "] -> " + road
                + (note == null ? "" : "  " + note);
        // <b>Every selection, into the queue the run file drains.</b> The console line below is
        // throttled, and that throttle is what hid the one tick that mattered: a crossing is three
        // or four questions in as many ticks, and the throttle kept the first and dropped the rest -
        // so a file that was meant to explain a train leaving its plan held the answers on either
        // side of the crossing and not the crossing itself. The queue is not throttled; it keeps
        // only changes, which is what a person reads.
        TurnTrace.record(anchor, "steer", full);
        long now = System.currentTimeMillis() / 50L;
        Long last = TOLD_STEER.get(anchor.asLong());
        if (last != null && now - last < 20L) {
            return;
        }
        TOLD_STEER.put(anchor.asLong(), now);
        LOGGER.info("[create_railway_engineering] turnout steer at {} via {}: offers=[{}] -> {}"
                        + (note == null ? "" : " ({})"),
                anchor.toShortString(), how, offers, road, note);
    }

    /**
     * Record the road a train was just given at a turnout nobody had asked anything of.
     *
     * <p><b>The game's own answer, not a second opinion.</b> Called from the wrapper that stands in
     * front of Create's selector, after the selector has answered - so the node written down here is
     * the road the wheels are on, not a guess about it. Recording it changes nothing about the
     * selection: {@link TurnoutPoint#pick} never reads this field, so a later move is answered
     * exactly as it was before. What it changes is what the plate, the lamp and the goggles can say:
     * the position of the points instead of the silence of an unclaimed turnout.
     *
     * @param arriving the edge the bogey is on, as the selector was handed it
     * @param forward  which end of that edge it is heading towards, as Create states it
     * @param taken    the candidate the game chose, or null when it chose nothing
     */
    public static void noteGiven(TrackEdge arriving, Boolean forward,
                                 Map.Entry<TrackNode, TrackEdge> taken) {
        if (arriving == null || forward == null || taken == null || taken.getKey() == null
                || arriving.getEdgeData() == null) {
            return;
        }
        TrackNode heading = forward ? arriving.node2 : arriving.node1;
        if (heading == null) {
            return;
        }
        List<TrackEdgePoint> points = arriving.getEdgeData().getPoints();
        if (points == null || points.isEmpty()) {
            return;
        }
        TrackNodeLocation exit = taken.getKey().getLocation();
        for (TrackEdgePoint point : points) {
            if (!(point instanceof TurnoutPoint turnout) || !turnout.serves(heading)) {
                continue;
            }
            turnout.noteGiven(exit);
        }
    }

    /** One line describing the roads, for the diagnostics: {@code SLR} with {@code -} for none. */
    public static String roadText(Level level, BlockPos anchor) {
        List<Exit> roads = exits(level, anchor);
        if (roads.isEmpty()) {
            return "---";
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < roads.size(); i++) {
            // Stem, then the branches in the order this class numbers them. Past three roads there
            // is no letter left to mean "the fourth", so the digits take over: a four-road station
            // throat prints as 0123, which is the same list the plate numbers.
            out.append(i == STRAIGHT ? 'S'
                    : i == LEFT ? 'L'
                    : i == RIGHT ? 'R'
                    : roads.size() <= 9 ? (char) ('0' + i) : '?');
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
