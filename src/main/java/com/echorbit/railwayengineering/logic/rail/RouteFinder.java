package com.echorbit.railwayengineering.logic.rail;

import com.simibubi.create.Create;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Finds a way along the railway from where the train is to a named station.
 *
 * <p><b>Our own search, not Create's.</b> {@code Navigation} routes a {@code Train}: it reads the
 * schedule of a Create assembly, drives {@code TravellingPoint}s and stops at {@code GlobalStation}s.
 * A physicalised rake is none of those things - it has bogeys, a gearbox and a console - so Create's
 * answer cannot be reused even though the graph underneath is the same. What is reused is the graph
 * itself, which is the expensive part to get right.
 *
 * <p><b>A* over nodes, weighted by track length.</b> The graph is directed: {@code connectNodes}
 * stores two edges per pair of nodes, one each way, and {@code TrackEdge.canTravelTo} answers whether
 * a bogey arriving on one can leave on another - which is how turnouts and tight curves are kept
 * honest without this class knowing anything about geometry. Distance is the cost because on a
 * railway it is the cost: two routes to the same place differ by how far they run, and everything
 * else (junctions passed, curves taken) follows from that.
 *
 * <p><b>The train starts on an edge, not at a node.</b> A locomotive stands in the middle of a piece
 * of track, so the search is seeded at the end of that piece the train is facing - and at the end
 * behind it only when the facing end leads nowhere, because leaving that way means reversing - and
 * the drawn route begins at the train, not at the nearest joint.
 *
 * <p><b>Several ways, not one.</b> The first search answers with the shortest path, and each answer
 * after it discounts nothing and charges extra for the track already used, so the next search is
 * pushed onto a different junction. The list is then ordered by two things that a driver cares
 * about in that order: whether the way reverses the train, and how far it runs. A way that reverses
 * a rake on a busy line is not a way - the train needs a clear stretch as long as itself to turn in,
 * and there is rarely one - so it is offered last, marked, and only when nothing else reaches.
 *
 * <p><b>Refusals are answers.</b> No graph, no such station, nowhere to run, and a search that ran
 * out of budget are four different things a dispatcher needs told apart; each comes back as a route
 * carrying a translation key rather than as null.
 *
 * <p><b>Server side only.</b> A track graph lives with the server's railway data; a client has nodes
 * it cannot resolve and a sub-level whose coordinates mean nothing in the world. The plan is
 * therefore made here and sent as a polyline.
 */
public final class RouteFinder {

    /** The train is nowhere near a track graph. */
    public static final String NO_GRAPH = "create_railway_engineering.atc.route.noGraph";
    /** Nothing on the network carries that name. */
    public static final String UNKNOWN_STATION = "create_railway_engineering.atc.route.unknown";
    /** There is a station by that name, but no way to it from here. */
    public static final String NO_ROUTE = "create_railway_engineering.atc.route.unreachable";
    /** The search gave up before it found the station. */
    public static final String TOO_FAR = "create_railway_engineering.atc.route.tooFar";

    /**
     * How many nodes one search may expand.
     *
     * <p>A yard is a few hundred nodes; a continent-sized network is tens of thousands, and a route
     * across one is not what a panel on a locomotive is for. The cap is what keeps a button press
     * from costing a second of server tick.
     */
    private static final int MAX_EXPANSIONS = 8000;

    /** Points in the drawn line. Beyond this a reader cannot tell one more from its neighbour. */
    private static final int MAX_POINTS = 400;

    /** How far from the rails the train may stand and still count as standing on them, in blocks. */
    public static final double OFF_TRACK = 8.0;

    /** cos(30 degrees): a change of heading sharper than this is a junction, not a curve. */
    private static final double TURN_COS = Math.cos(Math.toRadians(30));

    /** Samples taken along an edge when looking for the piece the train is on. */
    private static final int SCAN = 8;

    /** A station on the network, as the window lists it. */
    public record Place(String name, int x, int z) {
    }

    /** Where the train is: an edge, how far along it, where that is, and how far off it the train stands. */
    private record Start(TrackGraph graph, TrackEdge edge, double t, Vec3 point, double off) {
    }

    /**
     * One way of finishing at a station.
     *
     * <p>An edge point sits between two nodes, so a station can be reached from either end of its
     * piece of track: this is one of those approaches, with the distance still to run from the node
     * the search arrives at. Both are offered, because which is shorter depends on where the train
     * comes from, and a station reachable only the long way round is a station a route legitimately
     * approaches from behind.
     */
    private record Goal(String name, TrackEdge edge, TrackNode node, double remain, Vec3 point,
                        StationPoint stop) {
    }

    /** One edge traversed end to end, or partly: the unit the line is built from. */
    private record Run(TrackEdge edge, double from, double to) {

        double length() {
            return Math.abs(to - from) * edge.getLength();
        }
    }

    /** One node on the frontier, with the edge it was entered by and the way back to the start. */
    private static final class Arrival {
        final TrackNode node;
        final TrackEdge edge;
        final double from;
        final double cost;
        final double rank;
        /** Whether this way began by leaving along the end behind the train, i.e. by reversing. */
        final boolean reverse;
        final Arrival parent;

        Arrival(TrackNode node, TrackEdge edge, double from, double cost, double rank,
                boolean reverse, Arrival parent) {
            this.node = node;
            this.edge = edge;
            this.from = from;
            this.cost = cost;
            this.rank = rank;
            this.reverse = reverse;
            this.parent = parent;
        }
    }

    private RouteFinder() {
    }

    /**
     * Plan several ways from a point in the world to the station of that name.
     *
     * <p><b>More than one, because a railway is not a road.</b> Two ways to the same platform differ
     * by which junction they take, and a driver who cannot see that choice is one who will take the
     * long way round through the yard for years. The ways are offered nearest first, and the ones
     * that would have the train turn round are offered last - a rake is not a car: reversing it needs
     * a clear stretch as long as the train, and on a busy line there is no such stretch.
     *
     * @param headX the train's direction of travel, east component; 0 with {@code headZ} when unknown
     * @param headZ the same, south
     * @param want  how many ways to look for; at least one is always answered
     * @return the ways, best first; a single refusal carrying the reason when there is no way at all
     */
    public static List<TrackRoute> plans(Level level, double x, double z, String name,
                                         double headX, double headZ, int want) {
        String goal = StationPoint.clean(name);
        if (goal.isEmpty()) {
            return List.of(TrackRoute.NONE);
        }
        if (Create.RAILWAYS == null) {
            return List.of(TrackRoute.failed(NO_GRAPH));
        }
        try {
            return searchAll(level, x, z, goal, headX, headZ, Math.max(1, Math.min(MAX_WAYS, want)));
        } catch (RuntimeException e) {
            // Create rebuilds its graphs while track is being laid, and a walk that runs into a
            // rebuild is simply early. The next press sees a settled graph.
            return List.of(TrackRoute.failed(NO_GRAPH));
        }
    }

    /**
     * The most ways one destination may be offered.
     *
     * <p>Eight, because a station's roads are what the ways are now: three was the number that
     * looked right when the list was a ranked set of alternatives to one platform, and it silently
     * hid the fourth and further platforms of a station that has them - the window then looked like
     * a station with three roads that happened to be reachable.
     */
    private static final int MAX_WAYS = 8;

    /**
     * How much an edge already used by an earlier answer is worth on the next search.
     *
     * <p>A multiplier rather than an exclusion, because the second best way to a platform very often
     * shares its first and last mile with the best one - a station reached by one throat is reached
     * by every way there. Excluding the used edges outright would answer "no way" where the truth is
     * "the same way, entered from a different junction".
     */
    private static final double ALTERNATIVE = 2.5;

    private static List<TrackRoute> searchAll(Level level, double x, double z, String name,
                                              double headX, double headZ, int want) {
        Start start = nearestStart(level, x, z);
        if (start == null || start.off > OFF_TRACK) {
            return List.of(TrackRoute.failed(NO_GRAPH));
        }
        List<Goal> goals = goals(start.graph, name);
        if (goals.isEmpty()) {
            return List.of(TrackRoute.failed(UNKNOWN_STATION));
        }
        // <b>Standing on the platform is not the end of the question.</b> When the train is already
        // on the piece of track the mark stands on, the stretch between them is the route and no
        // search can beat it - but it is the route to <i>that</i> road, and a station has as many
        // roads as it has platforms. Returning here, as this used to, meant a train berthed at a
        // four-road station was offered exactly one destination: the platform it was already
        // standing at, with the other three unreachable from the window. The direct stretch is kept
        // as the first answer and the search still runs for the roads it does not cover.
        TrackRoute direct = direct(start, goals, name);
        List<TrackRoute> ways = new ArrayList<>();
        if (direct != null) {
            ways.add(direct);
        }

        boolean heading = headX * headX + headZ * headZ > 0.01;
        // Which end of the piece under the train the run actually heads for. Without a heading the
        // forward sense is a guess, so both ends are offered and neither carries a reversal: a train
        // that has not been seen to move has no "behind" to be sent back towards, and marking one end
        // as the wrong way would be the guess speaking with the authority of a measurement.
        boolean toward2 = !heading || toward(start, headX, headZ) >= 0;

        collect(ways, firstWays(start, goals, name, toward2, !heading, false, want), want);
        // <b>And the ways that turn round, always - not only when the forward pass came back
        // empty.</b> Two things were wrong with gating this on "the forward pass found no new
        // road". A train standing at a platform always reaches the road it is on, so that pass is
        // never empty; and a road behind the train is reachable without turning at all - run out of
        // the station, round the loop, back in from the far end. So the far road did get an answer,
        // just the long one, while the shorter way - back out through the throat the train came in
        // through - was never searched, and the window offered exactly one way per road and that way
        // was 956 blocks to a platform 300 away. A few more searches on a click is cheaper than
        // handing the driver the only option that wastes fifteen minutes.
        collect(ways, firstWays(start, goals, name, toward2, true, true, want), want);
        if (ways.isEmpty()) {
            return List.of(TrackRoute.failed(NO_ROUTE));
        }
        // Road first, then the cheapest way to it. <b>The turn is a cost of the approach, not a
        // property of the road.</b> Two rows can now end at the same platform - round the loop, or
        // back out of the throat - and the second is often half the length. Sorting by the turn
        // before the length put the long way first, which is also the row the window selects by
        // default: a driver who picked a station and pressed go would have been sent the 956-block
        // way round a platform 300 blocks away. The road number still decides the order between
        // roads, so a given row is still a given platform between refreshes.
        ways.sort(Comparator
                .comparingInt((TrackRoute route) -> route.lane() <= 0
                        ? Integer.MAX_VALUE : route.lane())
                .thenComparingDouble(TrackRoute::length)
                .thenComparing(TrackRoute::reverseStart));
        return List.copyOf(ways);
    }

    /**
     * Add the ways that are not already on offer, as an approach.
     *
     * @return whether anything was added, which is what a caller wants to know when it is deciding
     * whether to look further
     */
    private static boolean collect(List<TrackRoute> ways, List<TrackRoute> found, int want) {
        boolean added = false;
        for (TrackRoute way : found) {
            if (ways.size() >= want) {
                break;
            }
            if (sameApproach(ways, way)) {
                continue;
            }
            ways.add(way);
            added = true;
        }
        return added;
    }

    /**
     * Whether a way already offered comes to a stand at the same place, the same way round.
     *
     * <p><b>By the stop's own position, not by its lane number.</b> Lanes are numbered among the
     * same-named markers of one graph that stand within a station's width of each other. Two markers
     * of one station fall outside that window - a long platform whose markers were placed half a
     * station apart - and each then counts its own station as having one road, so both are called
     * lane 1 of 1. Comparing labels says "the same road" about two different platforms and drops all
     * but the first: a window offering one way to a station with four. The stop is the thing being
     * chosen between, so the stop is what the comparison uses.
     *
     * <p><b>And a place is not an approach.</b> A road at the far end of a station can be had two
     * ways: run out of the station, round the loop, and back in from the other end - or back out of
     * the throat the train came in through. Both end at the same platform, and only one of them is
     * short. Comparing the stop alone kept whichever the search happened to produce first and threw
     * the other away, so the window offered one way per road and the road behind the train was
     * offered the 956-block way round a platform 300 blocks away. The turn is what tells the two
     * apart, so the turn is part of the identity.
     */
    private static boolean sameApproach(List<TrackRoute> ways, TrackRoute way) {
        for (TrackRoute other : ways) {
            if (other.reverseStart() == way.reverseStart() && sameStop(other, way)) {
                return true;
            }
        }
        return false;
    }

    /** Whether two ways come to a stand at the same place, to within half a block. */
    private static boolean sameStop(TrackRoute a, TrackRoute b) {
        if (a.stops().isEmpty() || b.stops().isEmpty()) {
            return false;
        }
        TrackRoute.Stop one = a.stops().get(a.stops().size() - 1);
        TrackRoute.Stop two = b.stops().get(b.stops().size() - 1);
        return Math.abs(one.x() - two.x()) < 0.5 && Math.abs(one.z() - two.z()) < 0.5;
    }

    /** The ways found, up to {@code want}, each one penalised out of the next search. */
    private static List<TrackRoute> firstWays(Start start, List<Goal> goals, String name,
                                              boolean toward2, boolean both, boolean otherReversed,
                                              int want) {
        Map<Long, Double> weight = new HashMap<>();
        List<TrackRoute> ways = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < want; i++) {
            Result result = searchOnce(start, goals, name, toward2, both, otherReversed, weight);
            if (result.route() == null) {
                // The first search that finds nothing is the answer to "is there a way at all"; a
                // later one only means the alternatives have run out.
                break;
            }
            if (!seen.add(signature(result.route()))) {
                break;
            }
            ways.add(result.route());
            for (long edge : result.route().path()) {
                weight.merge(edge, ALTERNATIVE, (a, b) -> a * b);
            }
            // <b>The road, not only this way to it.</b> A platform is reached from either end of the
            // same piece of track, so the next search - with this way's edges penalised - answers the
            // same lane entered from the other side, and the window offers two rows that end at the
            // same place under the same name. A station with four roads would then offer four rows of
            // which two are the same road and two are missing. Penalising every finish of the marker
            // makes each answer a different road, which is the thing being chosen between.
            StationPoint stop = result.goal() == null ? null : result.goal().stop();
            if (stop != null) {
                for (Goal goal : goals) {
                    if (goal.stop() == stop) {
                        weight.merge(BlockNetwork.edgeKey(goal.edge), ALTERNATIVE, (a, b) -> a * b);
                    }
                }
            }
        }
        return ways;
    }

    /** The edge chain as one string, so two ways that walk the same track count once. */
    private static String signature(TrackRoute route) {
        return route.path().toString();
    }

    /** A search's answer: a way, the marker it ends at, or the reason there is none. */
    private record Result(TrackRoute route, String failure, Goal goal) {
    }

    /**
     * How far along its own piece the train is heading: positive when that way is forwards.
     *
     * <p>Measured on the curve where the train stands, not along the chord between the two nodes:
     * a train sitting in the middle of a tight curve has a heading that can differ from the chord by
     * most of a right angle, and the question being asked - "which end of this piece is ahead of it"
     * - is about the curve. The chord is the fallback for the ends, where one side of the sample has
     * no track left to stand on.
     */
    private static double toward(Start start, double headX, double headZ) {
        TrackGraph graph = start.graph;
        TrackEdge edge = start.edge;
        double step = Math.max(1e-3, Math.min(0.02, 1.0 / Math.max(edge.getLength(), 1.0)));
        double low = Math.max(0, start.t - step);
        double high = Math.min(1, start.t + step);
        if (high - low < 1e-6) {
            low = 0;
            high = 1;
        }
        Vec3 a = edge.getPosition(graph, low);
        Vec3 b = edge.getPosition(graph, high);
        double dx = b == null || a == null ? 0 : b.x - a.x;
        double dz = b == null || a == null ? 0 : b.z - a.z;
        if (Math.hypot(dx, dz) < 1e-6) {
            Vec3 first = edge.node1.getLocation().getLocation();
            Vec3 second = edge.node2.getLocation().getLocation();
            dx = second.x - first.x;
            dz = second.z - first.z;
        }
        double length = Math.hypot(dx, dz);
        if (length < 1e-6) {
            return 0;
        }
        return (dx * headX + dz * headZ) / length;
    }

    /** How much an edge costs on this pass: its length, scaled if an earlier answer used it. */
    private static double cost(TrackEdge edge, Map<Long, Double> weight) {
        return edge.getLength() * weight.getOrDefault(BlockNetwork.edgeKey(edge), 1.0);
    }

    /** Every named station, nearest first, one entry per name; server side only. */
    public static List<Place> places(Level level, double x, double z, int limit) {
        if (Create.RAILWAYS == null) {
            return List.of();
        }
        Map<String, Place> byName = new LinkedHashMap<>();
        Map<String, Double> distance = new LinkedHashMap<>();
        try {
            collect(level, x, z, byName, distance, true);
            if (byName.isEmpty()) {
                // Same fallback as the search: a sub-level may not report the parent dimension, and
                // an empty destination list would be a worse answer than one measured across
                // dimensions that only exist on paper.
                collect(level, x, z, byName, distance, false);
            }
        } catch (RuntimeException e) {
            return List.copyOf(byName.values());
        }
        List<Place> out = new ArrayList<>(byName.values());
        out.sort(Comparator.comparingDouble(place -> distance.getOrDefault(place.name(),
                Double.MAX_VALUE)));
        return out.size() > limit ? List.copyOf(out.subList(0, limit)) : List.copyOf(out);
    }

    private static void collect(Level level, double x, double z, Map<String, Place> byName,
                                Map<String, Double> distance, boolean sameDimension) {
        for (TrackGraph graph : Create.RAILWAYS.trackNetworks.values()) {
            if (graph == null) {
                continue;
            }
            for (StationPoint point : graph.getPoints(StationPoint.TYPE)) {
                String name = point.name();
                if (name == null || name.isBlank() || point.edgeLocation == null) {
                    continue;
                }
                TrackNodeLocation at = point.edgeLocation.getFirst();
                if (at == null || sameDimension && !at.getDimension().equals(level.dimension())) {
                    continue;
                }
                // getLocation(), not getX(): a node stores every axis doubled.
                net.minecraft.world.phys.Vec3 there = at.getLocation();
                double dx = there.x - x;
                double dz = there.z - z;
                double away = dx * dx + dz * dz;
                Double known = distance.get(name);
                if (known != null && known <= away) {
                    continue;
                }
                // One row per name: two markers on one station are two platforms of the same place,
                // and listing them twice would offer a choice that is not a choice. The nearer
                // platform stands for the station.
                distance.put(name, away);
                byName.put(name, new Place(name, (int) Math.floor(there.x), (int) Math.floor(there.z)));
            }
        }
    }

    /**
     * The station list as it travels in the open packet.
     *
     * <p>Positions go as offsets from the map's origin: a list of stations can run the length of a
     * railway, and a world coordinate would cost five bytes each where an offset costs one or two.
     */
    public static void writePlaces(FriendlyByteBuf buffer, List<Place> places, int originX,
                                   int originZ) {
        buffer.writeVarInt(places.size());
        for (Place place : places) {
            buffer.writeUtf(place.name());
            buffer.writeVarInt(place.x() - originX);
            buffer.writeVarInt(place.z() - originZ);
        }
    }

    public static List<Place> readPlaces(FriendlyByteBuf buffer, int originX, int originZ) {
        int count = buffer.readVarInt();
        if (count < 0 || count > 256) {
            return List.of();
        }
        List<Place> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String name = buffer.readUtf();
            int x = buffer.readVarInt() + originX;
            int z = buffer.readVarInt() + originZ;
            out.add(new Place(name, x, z));
        }
        return List.copyOf(out);
    }

    // ------------------------------------------------------------------ the search

    private static Result searchOnce(Start start, List<Goal> goals, String name, boolean toward2,
                                     boolean both, boolean otherReversed,
                                     Map<Long, Double> weight) {
        PriorityQueue<Arrival> open = new PriorityQueue<>(Comparator.comparingDouble(a -> a.rank));
        Map<TrackNode, Double> best = new IdentityHashMap<>();
        Set<TrackNode> closed = Collections.newSetFromMap(new IdentityHashMap<>());

        TrackEdge forward = start.edge;
        double length = forward.getLength();
        TrackEdge backward = start.graph.getConnectionsFrom(forward.node2).get(forward.node1);

        // <b>The seeded end is the one the train is pointing at.</b> A train standing on a piece of
        // track can leave along either end of it, but one of those ends is behind it: reaching it
        // means reversing, and a rake long enough to fill the platform has nowhere to do that. So
        // the end it is facing is the one the search starts from, and the end behind it is offered
        // only when the facing end leads nowhere - as a way that carries the reversal, so the window
        // can warn about it instead of proposing it.
        //
        // <b>The cost of a seed is the distance left, not the distance walked.</b> A piece of track
        // is parameterised from its first node, so a train standing at t has (1 - t) of the piece
        // ahead of it towards the second node and t of it towards the first. Those two were written
        // the other way round, which made every search prefer whichever end happened to be the far
        // one - and on a network of long pieces that is the difference between the nearest way and
        // the emptiest one.
        double ahead = (1 - start.t) * cost(forward, weight);
        double behind = start.t * (backward == null ? length : cost(backward, weight));
        if (toward2) {
            seed(open, best, goals, forward.node2, forward, start.t, ahead, false);
            if (both && backward != null) {
                seed(open, best, goals, backward.node2, backward, 1 - start.t, behind,
                        otherReversed);
            }
        } else if (backward != null) {
            seed(open, best, goals, backward.node2, backward, 1 - start.t, behind, false);
            if (both) {
                seed(open, best, goals, forward.node2, forward, start.t, ahead, otherReversed);
            }
        } else {
            // A stub with no other end: the only way off it is the way under the train.
            seed(open, best, goals, forward.node2, forward, start.t, ahead, false);
        }

        Arrival finish = null;
        Goal finishAt = null;
        double bestTotal = Double.MAX_VALUE;
        int expansions = 0;
        while (!open.isEmpty() && expansions < MAX_EXPANSIONS) {
            Arrival current = open.poll();
            if (!closed.add(current.node)) {
                continue;
            }
            expansions++;
            for (Goal goal : goals) {
                if (goal.node != current.node || !current.edge.canTravelTo(goal.edge)) {
                    continue;
                }
                double total = current.cost + goal.remain;
                if (total < bestTotal) {
                    bestTotal = total;
                    finish = current;
                    finishAt = goal;
                }
            }
            // Nothing left in the queue can beat what we already have: every remaining node ranks at
            // least this high, and a completion after it costs more still.
            Arrival next = open.peek();
            if (next == null || finish != null && next.rank >= bestTotal) {
                break;
            }
            for (Map.Entry<TrackNode, TrackEdge> entry
                    : start.graph.getConnectionsFrom(current.node).entrySet()) {
                TrackEdge edge = entry.getValue();
                TrackNode node = entry.getKey();
                if (edge == null || edge.isInterDimensional() || node == null) {
                    continue;
                }
                // The piece we arrived on is not a way onwards, and a bogey cannot leave on an edge
                // its curve does not connect to.
                if (node == current.edge.node1 || !current.edge.canTravelTo(edge)) {
                    continue;
                }
                double cost = current.cost + cost(edge, weight);
                Double known = best.get(node);
                if (known != null && known <= cost) {
                    continue;
                }
                best.put(node, cost);
                open.add(new Arrival(node, edge, 0, cost, cost + heuristic(node, goals),
                        current.reverse, current));
            }
        }

        if (finish == null || finishAt == null) {
            // A search that emptied its queue looked at everything reachable; one that hit the cap
            // did not. Which of the two happened is the difference between "no way there" and
            // "too far to try", and the dispatcher is told which.
            return new Result(null, open.isEmpty() ? NO_ROUTE : TOO_FAR, null);
        }
        return new Result(build(start.graph, finish, finishAt, name, finish.reverse), null,
                finishAt);
    }

    /** Offer a seeded node to the frontier, unless a cheaper way to it is already known. */
    private static void seed(PriorityQueue<Arrival> open, Map<TrackNode, Double> best,
                             List<Goal> goals, TrackNode node, TrackEdge edge, double from,
                             double cost, boolean reverse) {
        Double known = best.get(node);
        if (known != null && known <= cost) {
            return;
        }
        best.put(node, cost);
        open.add(new Arrival(node, edge, from, cost, cost + heuristic(node, goals), reverse, null));
    }

    /** Straight-line distance from a node to the nearest way of finishing, in blocks. */
    private static double heuristic(TrackNode node, List<Goal> goals) {
        Vec3 at = node.getLocation().getLocation();
        double best = Double.MAX_VALUE;
        for (Goal goal : goals) {
            best = Math.min(best, at.distanceTo(goal.point));
        }
        return best == Double.MAX_VALUE ? 0 : best;
    }

    /**
     * The route when the train is already on the station's own edge.
     *
     * <p>No search: both the train and the mark are on one piece of track, so the distance between
     * them is the distance along it and the answer is one edge. This is the case every platform stop
     * starts in, which is why it has its own branch - the search would find the same thing, but only
     * by walking out to a node and back, and it would count a turn at the node that is not there.
     */
    private static TrackRoute direct(Start start, List<Goal> goals, String name) {
        for (Goal goal : goals) {
            if (!sameTrack(goal.edge, start.edge)) {
                continue;
            }
            double length = start.edge.getLength();
            double goalT = goal.node == start.edge.node1 ? goal.remain / length
                    : 1 - goal.remain / length;
            return compose(start.graph, List.of(new Run(start.edge, start.t, goalT)), goal.point,
                    name, false, StationIndex.markOf(start.graph, goal.stop()));
        }
        return null;
    }

    /** Two edges are the same piece of track when they join the same nodes, in either order. */
    private static boolean sameTrack(TrackEdge a, TrackEdge b) {
        return a.node1 == b.node1 && a.node2 == b.node2
                || a.node1 == b.node2 && a.node2 == b.node1;
    }

    /** Turn the frontier's chain of edges into a line, a length and a stop. */
    private static TrackRoute build(TrackGraph graph, Arrival finish, Goal goal, String name,
                                    boolean reverse) {
        List<Run> runs = new ArrayList<>();
        for (Arrival at = finish; at != null; at = at.parent) {
            runs.add(0, new Run(at.edge, at.from, 1));
        }
        double goalT = goal.remain / Math.max(1e-6, goal.edge.getLength());
        if (goalT > 1e-3) {
            runs.add(new Run(goal.edge, 0, Math.min(1, goalT)));
        }
        return compose(graph, runs, goal.point, name, reverse,
                StationIndex.markOf(graph, goal.stop()));
    }

    /**
     * The last step every plan goes through: measure the runs, sample them into a line, count turns,
     * and hand back the chain of edges the line was sampled from.
     *
     * <p>One path for both the search's answer and the trivially short one, because a route along a
     * curve must be drawn as that curve whether it took a search to find or was under the train's
     * nose - a two-point straight line between two points of a platform curve would cut the corner
     * the platform is built on. The edge chain rides along for a different reader: the route's own
     * locking, which needs the pieces of track, not the picture of them.
     */
    private static TrackRoute compose(TrackGraph graph, List<Run> runs, Vec3 mark, String name,
                                      boolean reverseStart, StationIndex.Mark road) {
        double total = 0;
        for (Run run : runs) {
            total += run.length();
        }

        List<TrackRoute.Point> line = new ArrayList<>();
        double perBlock = MAX_POINTS / Math.max(total, 1.0);
        for (Run run : runs) {
            double runLength = run.length();
            if (runLength < 1e-4) {
                continue;
            }
            int pieces = (int) Math.max(1, Math.min(10, Math.round(runLength * perBlock)));
            for (int i = 0; i <= pieces; i++) {
                double t = run.from + (run.to - run.from) * i / pieces;
                Vec3 point = run.edge.getPosition(graph, t);
                if (point != null) {
                    append(line, point);
                }
            }
        }

        int turns = 0;
        for (int i = 0; i + 1 < runs.size(); i++) {
            if (runs.get(i).length() < 1e-3 || runs.get(i + 1).length() < 1e-3) {
                continue;
            }
            Vec3 out = tangent(graph, runs.get(i), runs.get(i).to, -1);
            Vec3 in = tangent(graph, runs.get(i + 1), runs.get(i + 1).from, 1);
            if (out != null && in != null && out.dot(in) < TURN_COS) {
                turns++;
            }
        }

        List<Long> path = new ArrayList<>(runs.size());
        for (Run run : runs) {
            long key = BlockNetwork.edgeKey(run.edge);
            // A run of zero length is the same piece entered twice - a search that doubled back at a
            // node - and listing it again would let the route locking read a block twice.
            if (!path.isEmpty() && path.get(path.size() - 1) == key) {
                continue;
            }
            path.add(key);
        }

        return new TrackRoute(
                List.of(new TrackRoute.Stop(name, total, mark.x, mark.z)),
                List.copyOf(line), total, runs.size(), turns, null, List.copyOf(path),
                reverseStart, road == null ? 0 : road.lane(), road == null ? 0 : road.lanes());
    }

    /** Add a point unless it lands on the one before it, which would only cost bytes. */
    private static void append(List<TrackRoute.Point> line, Vec3 point) {
        if (!line.isEmpty()) {
            TrackRoute.Point last = line.get(line.size() - 1);
            double dx = point.x - last.x();
            double dz = point.z - last.z();
            if (dx * dx + dz * dz < 0.0625) {
                return;
            }
        }
        line.add(new TrackRoute.Point(point.x, point.z));
    }

    /** The direction the line is heading as it leaves (sign -1) or enters (sign 1) a fraction. */
    private static Vec3 tangent(TrackGraph graph, Run run, double at, int sign) {
        double length = run.edge.getLength();
        if (length < 1e-4) {
            return null;
        }
        double step = Math.min(0.25, 2.0 / length);
        double other = Math.max(0, Math.min(1, at + sign * step));
        if (Math.abs(other - at) < 1e-5) {
            return null;
        }
        Vec3 here = run.edge.getPosition(graph, at);
        Vec3 there = run.edge.getPosition(graph, other);
        if (here == null || there == null) {
            return null;
        }
        Vec3 direction = there.subtract(here);
        return direction.lengthSqr() < 1e-8 ? null : direction.normalize();
    }

    /**
     * Every way of finishing at a station of this name, on this graph.
     *
     * <p>Two per station point: one arriving from the first node of its edge, one from the second. The
     * point's {@code position} is measured between the two, so the distance still to run is
     * {@code position * length} from one end and {@code (1 - position) * length} from the other.
     */
    private static List<Goal> goals(TrackGraph graph, String name) {
        List<Goal> found = new ArrayList<>();
        for (StationPoint point : graph.getPoints(StationPoint.TYPE)) {
            if (point == null || !name.equals(point.name()) || point.edgeLocation == null) {
                continue;
            }
            TrackNode first = graph.locateNode(point.edgeLocation.getFirst());
            TrackNode second = graph.locateNode(point.edgeLocation.getSecond());
            if (first == null || second == null) {
                continue;
            }
            double position = Math.max(0, Math.min(1, point.position));
            TrackEdge forward = graph.getConnectionsFrom(first).get(second);
            TrackEdge backward = graph.getConnectionsFrom(second).get(first);
            // The mark's own point on the track, taken from whichever edge exists: the two are the
            // same curve seen from opposite ends, and the station is at the same place on it.
            Vec3 mark = forward != null ? forward.getPosition(graph, position)
                    : backward == null ? null : backward.getPosition(graph, 1 - position);
            if (mark == null) {
                continue;
            }
            if (forward != null) {
                found.add(new Goal(name, forward, first, position * forward.getLength(), mark,
                        point));
            }
            if (backward != null) {
                found.add(new Goal(name, backward, second, (1 - position) * backward.getLength(),
                        mark, point));
            }
        }
        return found;
    }

    /**
     * The piece of track the train is standing on, and how far along it.
     *
     * <p>Sampled rather than solved: an edge's shape is a bezier and there is no closed form for the
     * nearest point on one, so the edge is walked at eighths and then refined around the winner. An
     * eighth of a short edge is a couple of blocks and the refinement takes it to under one - which
     * is finer than a car's centre is known to anyway.
     */
    private static Start nearestStart(Level level, double x, double z) {
        Start strict = nearestStart(level, x, z, true);
        // A unit fitted to a car sits in a Sable sub-level, and whether that level reports the parent
        // dimension or a dimension of its own is Sable's business, not this mod's. If the strict pass
        // finds nothing, the same walk without the dimension filter is the answer that cannot be
        // wrong about which graphs exist - only about which ones are nearby, and the distance already
        // settles that.
        return strict != null ? strict : nearestStart(level, x, z, false);
    }

    private static Start nearestStart(Level level, double x, double z, boolean sameDimension) {
        Start best = null;
        double bestDistance = Double.MAX_VALUE;
        for (TrackGraph graph : Create.RAILWAYS.trackNetworks.values()) {
            if (graph == null || graph.isEmpty()) {
                continue;
            }
            for (TrackNodeLocation location : graph.getNodes()) {
                if (sameDimension && !level.dimension().equals(location.getDimension())) {
                    continue;
                }
                TrackNode node = graph.locateNode(location);
                if (node == null) {
                    continue;
                }
                for (TrackEdge edge : graph.getConnectionsFrom(node).values()) {
                    if (edge == null || edge.isInterDimensional() || edge.node1 == null
                            || edge.node2 == null) {
                        continue;
                    }
                    // Each pair of nodes holds two edges; keep the one starting at the lower id so
                    // the same piece is not sampled twice.
                    if (edge.node1.getNetId() > edge.node2.getNetId()) {
                        continue;
                    }
                    double length = edge.getLength();
                    if (length < 0.5) {
                        continue;
                    }
                    // No point on a curve is further from an end than the curve is long, so an edge
                    // whose nearer end is beyond that cannot hold the train.
                    Vec3 a = edge.node1.getLocation().getLocation();
                    Vec3 b = edge.node2.getLocation().getLocation();
                    double reach = length + OFF_TRACK;
                    if (horizontal(a.x - x, a.z - z) > reach && horizontal(b.x - x, b.z - z) > reach) {
                        continue;
                    }
                    double hit = scan(graph, edge, x, z);
                    if (hit < 0) {
                        continue;
                    }
                    Vec3 point = edge.getPosition(graph, hit);
                    if (point == null) {
                        continue;
                    }
                    double off = horizontal(point.x - x, point.z - z);
                    if (off < bestDistance) {
                        bestDistance = off;
                        best = new Start(graph, edge, hit, point, off);
                    }
                }
            }
        }
        return best;
    }

    /** The fraction along an edge nearest to a point in the world, refined to under a block. */
    private static double scan(TrackGraph graph, TrackEdge edge, double x, double z) {
        double best = -1;
        double bestDistance = Double.MAX_VALUE;
        for (int i = 0; i <= SCAN; i++) {
            double t = (double) i / SCAN;
            Vec3 point = edge.getPosition(graph, t);
            if (point == null) {
                continue;
            }
            double distance = horizontal(point.x - x, point.z - z);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = t;
            }
        }
        if (best < 0) {
            return -1;
        }
        double span = 1.0 / SCAN;
        double low = Math.max(0, best - span);
        double high = Math.min(1, best + span);
        for (int i = 0; i <= SCAN; i++) {
            double t = low + (high - low) * i / SCAN;
            Vec3 point = edge.getPosition(graph, t);
            if (point == null) {
                continue;
            }
            double distance = horizontal(point.x - x, point.z - z);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = t;
            }
        }
        return best;
    }

    private static double horizontal(double dx, double dz) {
        return Math.sqrt(dx * dx + dz * dz);
    }
}
