package com.echorbit.railwayengineering.logic.rail;

import com.echorbit.railwayengineering.logic.BogeyIndex;
import com.simibubi.create.Create;
import com.simibubi.create.content.trains.graph.EdgePointType;
import com.simibubi.create.content.trains.graph.TrackEdge;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNode;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import com.simibubi.create.content.trains.signal.TrackEdgePoint;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * The railway cut into block sections, with what is standing on each and who has been given it.
 *
 * <p><b>Why this exists.</b> A point machine answers "is the switch set for me", which is one of the
 * two questions a train must have answered before it moves. The other is "is the line ahead mine",
 * and nothing in the world answered it: two trains that agree about every switch still meet head-on
 * in the middle of a single track. This is that second answer, at the only granularity a railway
 * has ever used for it - the block.
 *
 * <p><b>Sections are built from the graph, not from blocks in the world.</b> The partition is: every
 * run of edges between two places that can be a boundary. A junction node is a boundary because the
 * railway branches there; an edge carrying a signal boundary, a station, an observer or one of this
 * mod's stop markers is a boundary because somebody put a landmark on it. Anything else is interior
 * and cannot be given away separately, which is what makes "one train per section" a statement about
 * track and not about buttons.
 *
 * <p><b>Occupancy is read from the wheels.</b> The same argument as the track circuit's
 * ({@code SectionSensorBlockEntity}): a source of truth that does not depend on the train having a
 * schedule, a name, or even a driver. Every bogey is seated on the edge it stands on, and a section
 * is occupied by the cars whose bogeys are in it. A car this mod cannot name (an unreadable
 * sub-level) occupies it for everybody, which fails safe.
 *
 * <p><b>A claim is a lease, not a lock.</b> A train entering a section writes itself down as its
 * holder for a couple of seconds; the automatic side renews the lease every time it looks. A train
 * that stops, is unloaded, or has its unit broken off therefore stops holding the line within two
 * seconds without anything having to notice that it did - the alternative, a lock that is taken and
 * kept, is a railway that jams the first time a chunk unloads.
 *
 * <p><b>Rebuilt when the track changes, not on a timer of its own.</b> Create's graph carries a
 * checksum, so a section table is thrown away exactly when the railway under it was edited. A
 * rebuild drops every claim with it: a claim is a lease on a section that may no longer exist, and
 * renewing it is one tick's work.
 *
 * <p>Server side only, like every other reader of a track graph.
 */
public final class BlockNetwork {

    /** No section: the point is not on any track this dimension knows. */
    public static final int NONE = 0;

    /**
     * How often a section table is rebuilt even when the graph says nothing changed, in ticks.
     *
     * <p>The checksum is the real trigger; this is the backstop for a graph that is edited without
     * one - a world copied between saves, a graph replaced wholesale by another mod. Five seconds is
     * shorter than any layout a player builds by hand.
     */
    private static final int REBUILD_TICKS = 100;

    /** How far apart the plan is sampled when looking for the next closed section, in blocks. */
    private static final double STEP = 16.0;

    /**
     * How far ahead the plan is sampled, in blocks.
     *
     * <p>The same horizon as the point machines, and for the same reason: it is what the braking
     * curve needs at line speed. A block that is closed beyond it is not yet the driver's problem.
     */
    private static final double HORIZON = 384.0;

    /** The first sample, far enough out that the section under the train is not the one reported. */
    private static final double FIRST = 8.0;

    /**
     * How far from a section's own line a bogey may stand and still be counted on it, in blocks.
     *
     * <p>Generous on purpose: the nearest section wins, and a bogey is on the rails it is riding, so
     * the tolerance only ever decides between an edge and a neighbour that is further away. What it
     * must not be is so tight that a car rocking on its springs drops out of its own block.
     */
    private static final double REACH = 2.5;

    /** Ticks a claim survives without being renewed. Long enough for the four-tick renewal to miss one. */
    private static final int CLAIM_TICKS = 40;

    /** Sample spacing when an edge is prepared for the position lookup, in blocks. */
    private static final double SAMPLE_STEP = 2.0;

    /** Most samples one edge is prepared with. A curve needs no more than a straight run of this length. */
    private static final int SAMPLE_MAX = 32;

    /** An edge shorter than this is a degenerate joint, not track, in blocks. */
    private static final double MIN_EDGE = 0.05;

    /** Chunk size, for the lookup buckets. */
    private static final int CHUNK = 16;

    /** Stands in for a bogey whose car could not be named: it holds the section against everybody. */
    private static final UUID UNKNOWN = new UUID(0L, 0L);

    /** One lease on a section: who holds it, and until when. */
    private record Claim(Set<UUID> cars, long until) {
    }

    /**
     * One edge, with the samples its position lookup is answered from.
     *
     * <p>Sampled once at build time rather than solved per query: seating a bogey happens for every
     * bogey on every section query, and an edge's shape is a bezier. Two blocks between samples is
     * finer than a bogey's own position is known to, and the nearest sample answers the question the
     * lookup actually asks - which section is this, not which fraction of it.
     */
    private static final class Piece {
        final double[] xs;
        final double[] ys;
        final double[] zs;
        int section = NONE;

        Piece(double[] xs, double[] ys, double[] zs) {
            this.xs = xs;
            this.ys = ys;
            this.zs = zs;
        }

        /** How far a point stands from the nearest sample, on the ground and, when known, in height. */
        double away(double x, double y, double z) {
            double best = Double.MAX_VALUE;
            for (int i = 0; i < xs.length; i++) {
                double dx = xs[i] - x;
                double dz = zs[i] - z;
                double flat = dx * dx + dz * dz;
                if (flat >= best) {
                    continue;
                }
                if (!Double.isNaN(y)) {
                    double dy = ys[i] - y;
                    // Height is a gate rather than part of the distance: a line passing overhead is a
                    // different railway, not a slightly further one.
                    if (dy * dy > REACH * REACH) {
                        continue;
                    }
                }
                best = flat;
            }
            return best == Double.MAX_VALUE ? Double.MAX_VALUE : Math.sqrt(best);
        }
    }

    /** One built table: the sections, the edge-to-section map, and the lookup buckets. */
    private static final class Table {
        final List<BlockSection> sections;
        final Map<Long, Integer> byEdge;
        final Map<Long, List<Piece>> buckets;
        final Map<Integer, Claim> claims = new HashMap<>();

        Table(List<BlockSection> sections, Map<Long, Integer> byEdge,
              Map<Long, List<Piece>> buckets) {
            this.sections = sections;
            this.byEdge = byEdge;
            this.buckets = buckets;
        }

        BlockSection get(int id) {
            return id <= 0 || id > sections.size() ? null : sections.get(id - 1);
        }

        /**
         * Which section a point stands on, or {@link #NONE}.
         *
         * <p>The nearest section wins. A {@code preferred} section is favoured by three quarters of
         * a block, which is how a route sampled along its own plan stays on its own rails where two
         * lines run side by side: the plan's previous sample is what says which of the two it is on.
         */
        int seat(double x, double y, double z, int preferred) {
            int best = NONE;
            double bestScore = Double.MAX_VALUE;
            int cx = Mth.floor(x) / CHUNK;
            int cz = Mth.floor(z) / CHUNK;
            // The neighbouring buckets are searched as well: a sample every two blocks can be in the
            // next chunk while the bogey is still in this one.
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    List<Piece> pieces = buckets.get(bucket(cx + dx, cz + dz));
                    if (pieces == null) {
                        continue;
                    }
                    for (Piece piece : pieces) {
                        double away = piece.away(x, y, z);
                        if (away > REACH) {
                            continue;
                        }
                        double score = away - (piece.section == preferred ? 0.75 : 0);
                        if (score < bestScore) {
                            bestScore = score;
                            best = piece.section;
                        }
                    }
                }
            }
            return best;
        }
    }

    private static Table table;
    private static long tableStamp = Long.MIN_VALUE;
    private static long tableTick = Long.MIN_VALUE;

    /** Occupancy for the tick it was measured in; sections are cheap to ask about only when shared. */
    private static Map<Integer, Set<UUID>> occupied = Map.of();
    private static long occupiedTick = Long.MIN_VALUE;
    private static Level occupiedLevel;

    private BlockNetwork() {
    }

    // ---------------------------------------------------------------- reading the network

    /**
     * One section, reduced to a point a panel can put a mark at.
     *
     * <p>Not a boundary: a section is a stretch of railway, and a map that drew its two ends would
     * draw the same junction twice, once for each neighbour. The mark stands for the section, so the
     * point is the one on it nearest the reader, which is also the part of it the reader is looking
     * at.
     */
    public record Span(int id, double x, double z) {
    }

    /**
     * The sections inside a radius, at the point on each nearest to {@code centre}.
     *
     * <p><b>Read from the samples, not from the partition.</b> A section knows its length and the
     * node ids of its ends, but nodes are graph objects and a net id is not a position. The pieces
     * already hold the curve, sampled every two blocks for the seat lookup, so the nearest sample of
     * each section is the answer for one walk over them and no second traversal of the graph.
     *
     * <p>Bounded by {@code limit}, nearest first: a map drawn at any zoom that showed every section
     * of a large yard would be a field of marks rather than a picture of a railway. The caller's
     * limit is what keeps the mark layer legible.
     */
    public static List<Span> spans(Level level, double centreX, double centreZ, double radius,
                                   int limit) {
        Table built = table(level);
        if (built == null || radius <= 0 || limit <= 0) {
            return List.of();
        }
        Map<Integer, double[]> nearest = new HashMap<>();
        Set<Piece> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        double reach = radius * radius;
        for (List<Piece> pieces : built.buckets.values()) {
            for (Piece piece : pieces) {
                if (!seen.add(piece)) {
                    continue;
                }
                for (int i = 0; i < piece.xs.length; i++) {
                    double dx = piece.xs[i] - centreX;
                    double dz = piece.zs[i] - centreZ;
                    double away = dx * dx + dz * dz;
                    if (away > reach) {
                        continue;
                    }
                    double[] best = nearest.get(piece.section);
                    if (best == null || away < best[2]) {
                        nearest.put(piece.section, new double[]{piece.xs[i], piece.zs[i], away});
                    }
                }
            }
        }
        List<Span> out = new ArrayList<>(nearest.size());
        for (Map.Entry<Integer, double[]> entry : nearest.entrySet()) {
            double[] at = entry.getValue();
            out.add(new Span(entry.getKey(), at[0], at[1]));
        }
        out.sort(Comparator.comparingDouble(span -> {
            double dx = span.x() - centreX;
            double dz = span.z() - centreZ;
            return dx * dx + dz * dz;
        }));
        return out.size() <= limit ? List.copyOf(out) : List.copyOf(out.subList(0, limit));
    }

    /** How many sections the current partition has; 0 when there is no railway at all. */
    public static int count(Level level) {
        Table built = table(level);
        return built == null ? 0 : built.sections.size();
    }

    /** The section containing a point, or null when the point is not on the rails. */
    public static BlockSection at(Level level, double x, double y, double z) {
        Table built = table(level);
        if (built == null) {
            return null;
        }
        return built.get(built.seat(x, y, z, NONE));
    }

    /**
     * What a section's line is doing at this moment, as the panel reports it.
     *
     * @param id      the section, or {@link #NONE}
     * @param cars    the cars standing on it; zero when it is clear
     * @param foreign whether anything on it belongs to somebody other than the asking train
     */
    public record State(int id, int cars, boolean foreign) {
        public static final State NONE = new State(BlockNetwork.NONE, 0, false);
    }

    /** The state of one section, as of this tick. */
    public static State state(Level level, int id, Set<UUID> mine) {
        Table built = table(level);
        if (built == null || built.get(id) == null) {
            return State.NONE;
        }
        Set<UUID> cars = occupancy(level).get(id);
        if (cars == null || cars.isEmpty()) {
            return new State(id, 0, false);
        }
        boolean foreign = mine == null || mine.isEmpty() || !mine.containsAll(cars);
        return new State(id, cars.size(), foreign);
    }

    /**
     * Whether somebody holds this section for a route right now.
     *
     * <p>A panel wants three colours, not two: occupied, reserved and free are three different
     * reasons a train is or is not standing there, and a dispatcher reading a screen needs to tell
     * "there is a train on it" from "a train is coming to it".
     */
    public static boolean held(Level level, int id) {
        Table built = table(level);
        if (built == null || id <= 0) {
            return false;
        }
        Claim claim = built.claims.get(id);
        return claim != null && claim.until() > level.getGameTime();
    }

    /**
     * The section a piece of track belongs to, or {@link #NONE}.
     *
     * <p>Asked by key so a route can be resolved into blocks without sampling its own drawing: a
     * plan that runs through a junction is a sequence of exact edges, and seating its corners with a
     * sixteen-block walk is how a route ends up claiming the parallel loop instead of the platform
     * road it was drawn along.
     *
     * @param key a pair of node ids in the order {@link #edgeKey} fixes
     */
    public static int sectionOf(Level level, long key) {
        Table built = table(level);
        if (built == null) {
            return NONE;
        }
        Integer id = built.byEdge.get(key);
        return id == null ? NONE : id;
    }

    /**
     * The sections a route runs through, in order, without repeating one.
     *
     * <p>A route that dwells on an edge, crosses a junction and comes back is two visits to the same
     * block, and a route that lists it twice would be describing a journey no train takes. Runs of
     * one block collapse to one entry; non-consecutive repeats are kept, because between them the
     * train really is elsewhere.
     */
    public static List<Integer> sectionsOf(Level level, List<Long> path) {
        Table built = table(level);
        if (built == null || path == null || path.isEmpty()) {
            return List.of();
        }
        List<Integer> out = new ArrayList<>(path.size());
        for (long key : path) {
            Integer id = built.byEdge.get(key);
            if (id == null) {
                continue;
            }
            if (!out.isEmpty() && out.get(out.size() - 1) == id.intValue()) {
                continue;
            }
            out.add(id);
        }
        return List.copyOf(out);
    }

    /**
     * The first of these sections this train may not enter, or {@link #NONE} when all of them are
     * free. The whole list is answered, not the first sample: a route is granted as a whole or not
     * at all, and "the third block is somebody's" is a number a dispatcher can look at.
     *
     * <p>An empty {@code mine} answers {@link #NONE}, for the same reason {@link #clearAhead} gives
     * up: a train this mod cannot name cannot be told apart from the one standing in its way, and a
     * refusal inventing a conflict would be worse than no answer.
     */
    public static int blocked(Level level, Set<UUID> mine, List<Integer> sections) {
        if (level == null || sections == null || sections.isEmpty() || mine == null || mine.isEmpty()) {
            return NONE;
        }
        Table built = table(level);
        if (built == null) {
            return NONE;
        }
        long now = level.getGameTime();
        built.claims.entrySet().removeIf(entry -> entry.getValue().until() <= now);
        Map<Integer, Set<UUID>> standing = occupancy(level);
        for (int id : sections) {
            if (built.get(id) == null) {
                continue;
            }
            if (!claimable(built, standing, id, mine, now)) {
                return id;
            }
        }
        return NONE;
    }

    /**
     * Write this train down as the holder of every one of these sections, for a while.
     *
     * <p>The same lease as {@link #clearAhead} writes, only further ahead and lasting longer: this is
     * a route's lock rather than one tick's claim, so another train asking about the line sees it as
     * taken from the entrance rather than from wherever this one happens to be braking. It is still
     * a lease and still expires, because a route nobody renews is a route whose train has gone.
     */
    public static void hold(Level level, Set<UUID> mine, List<Integer> sections, int ticks) {
        if (level == null || mine == null || mine.isEmpty() || sections == null || sections.isEmpty()
                || ticks <= 0) {
            return;
        }
        Table built = table(level);
        if (built == null) {
            return;
        }
        long until = level.getGameTime() + ticks;
        for (int id : sections) {
            if (built.get(id) == null) {
                continue;
            }
            built.claims.put(id, new Claim(mine, until));
        }
    }

    /**
     * Walk the plan ahead, renewing a claim on every section this train can reach, and answer how
     * far away the first one that is not its own is.
     *
     * <p><b>Authority is claimed as far as the train can stop, not as far as it can see.</b> The
     * horizon below is where the braking curve is evaluated, but claiming all of it would let one
     * train hold the whole of a single track it has no hope of using this minute - and on a line
     * where two trains meet, the one that happened to tick first would win the entire railway. So a
     * section is claimed only while the train could still stop inside it, which is the same rule a
     * moving block system uses and the same number this class is handed as {@code reach}.
     *
     * @param level the level the train is in
     * @param mine  every car of the train, by sub-level; empty disables the whole check
     * @param pilot the plan being followed; its mileage and geometry are read, not changed
     * @param reach how far ahead this train can still stop, in blocks, from the caller's own curve
     * @return the distance in blocks to the entrance of the first section this train may not enter,
     * or {@link Double#MAX_VALUE} when nothing within reach belongs to somebody else
     */
    public static double clearAhead(Level level, Set<UUID> mine, AutoPilot pilot, double reach) {
        if (level == null || pilot == null || mine == null || mine.isEmpty() || !(reach > 0)) {
            return Double.MAX_VALUE;
        }
        Table built = table(level);
        if (built == null) {
            return Double.MAX_VALUE;
        }
        long now = level.getGameTime();
        built.claims.entrySet().removeIf(entry -> entry.getValue().until() <= now);
        Map<Integer, Set<UUID>> standing = occupancy(level);

        double from = pilot.along();
        int previous = NONE;
        for (double ahead = FIRST; ahead <= HORIZON; ahead += STEP) {
            TrackRoute.Point at = pilot.pointAt(from + ahead);
            if (at == null) {
                // Past the end of the plan: there is no railway ahead to be closed.
                break;
            }
            int id = built.seat(at.x(), Double.NaN, at.z(), previous);
            if (id == NONE || id == previous) {
                continue;
            }
            previous = id;
            // The section begins somewhere between the last sample and this one; the last sample is
            // the conservative answer, because the boundary is never further than that.
            double entry = Math.max(0, ahead - STEP);
            if (!claimable(built, standing, id, mine, now)) {
                return entry <= reach ? entry : Double.MAX_VALUE;
            }
            if (entry > reach) {
                // Beyond the curve: claiming it now would hold line this train cannot use, and the
                // question it answers is not the one being asked until the train is nearer.
                break;
            }
            built.claims.put(id, new Claim(mine, now + CLAIM_TICKS));
        }
        return Double.MAX_VALUE;
    }

    /**
     * Give back every section this train holds.
     *
     * <p>Called when a run ends or when the railway ahead closes: a claim is only ever a statement
     * that the train is coming, and a train that has stopped coming should not keep a line to itself.
     * What it is standing on stays occupied by its wheels, which is the safety net underneath this.
     */
    public static void release(Level level, Set<UUID> mine) {
        if (level == null || mine == null || mine.isEmpty()) {
            return;
        }
        Table built = table(level);
        if (built == null) {
            return;
        }
        built.claims.entrySet().removeIf(entry -> !Collections.disjoint(entry.getValue().cars(), mine));
    }

    /**
     * Whether one section may be entered by this train.
     *
     * <p>Two questions, in order: is anybody else standing on it, and has somebody else been given
     * it. The first is the physical one and cannot be argued with; the second is the lease, and a
     * lapsed one is dropped here rather than waited for.
     */
    private static boolean claimable(Table built, Map<Integer, Set<UUID>> standing, int id,
                                    Set<UUID> mine, long now) {
        Set<UUID> cars = standing.get(id);
        if (cars != null) {
            for (UUID car : cars) {
                if (!mine.contains(car)) {
                    return false;
                }
            }
        }
        Claim claim = built.claims.get(id);
        return claim == null || claim.until() <= now || !Collections.disjoint(claim.cars(), mine);
    }

    /**
     * Every section's occupants for this tick, measured once and shared.
     *
     * <p>One pass over the bogeys, the same pass the track circuits use. The cost is O(bogeys) per
     * tick no matter how many units or panels are asking, which is why it is a cache here and not a
     * question each caller answers for itself.
     */
    private static Map<Integer, Set<UUID>> occupancy(Level level) {
        long now = level.getGameTime();
        if (level == occupiedLevel && now == occupiedTick) {
            return occupied;
        }
        Table built = table;
        if (built == null) {
            return Map.of();
        }
        Map<Integer, Set<UUID>> found = new HashMap<>();
        for (BogeyIndex.Hit hit : BogeyIndex.hits(level)) {
            int id = built.seat(hit.x(), hit.y(), hit.z(), NONE);
            if (id == NONE) {
                continue;
            }
            found.computeIfAbsent(id, key -> new HashSet<>(2)).add(hit.car() == null ? UNKNOWN : hit.car());
        }
        occupied = found;
        occupiedTick = now;
        occupiedLevel = level;
        return found;
    }

    // ---------------------------------------------------------------- the partition

    /** The current table, rebuilt when the graph changed or the backstop timer expired. */
    private static Table table(Level level) {
        if (Create.RAILWAYS == null) {
            table = null;
            return null;
        }
        long now = level.getGameTime();
        long stamp = stamp();
        // The stamp alone is not enough: a world edited without touching the checksum, or a graph
        // replaced wholesale, would otherwise keep a table for ever. Nor is the timer enough on its
        // own: relaying track has to take effect at once. Both, and the first one to fire rebuilds.
        if (stamp == tableStamp && now - tableTick < REBUILD_TICKS) {
            return table;
        }
        // Claimed before the walk, so a build that throws does not make every caller in the same
        // tick walk the graph again. A failed build keeps the previous table, which is still a true
        // picture of a railway that has only just changed.
        tableStamp = stamp;
        tableTick = now;
        try {
            table = build();
        } catch (RuntimeException e) {
            // Create rebuilds its graphs while track is being laid; a walk that runs into a rebuild
            // is simply early, and the next pass sees a settled graph.
        }
        return table;
    }

    /** A fingerprint of every graph, so a section table is rebuilt exactly when the railway changed. */
    private static long stamp() {
        long stamp = 17;
        for (TrackGraph graph : Create.RAILWAYS.trackNetworks.values()) {
            if (graph == null || graph.isEmpty()) {
                continue;
            }
            stamp = stamp * 31 + graph.getChecksum();
            stamp = stamp * 31 + graph.id.hashCode();
        }
        return stamp;
    }

    /**
     * Cut the graph into sections.
     *
     * <p>Three passes: collect every edge and the markers lying on edges; walk outward from any edge
     * nobody has claimed yet, stopping at a junction or a marker; then sample the edges so a point in
     * the world can be seated on one. Node net ids are unique across the whole railway, so an edge
     * key is a pair of them and needs no graph qualification.
     */
    private static Table build() {
        Map<Long, TrackEdge> edges = new LinkedHashMap<>();
        Map<Long, TrackGraph> graphs = new HashMap<>();
        Map<Integer, List<Long>> incident = new HashMap<>();
        Set<Long> boundary = new HashSet<>();

        for (TrackGraph graph : Create.RAILWAYS.trackNetworks.values()) {
            if (graph == null || graph.isEmpty()) {
                continue;
            }
            for (TrackNodeLocation location : graph.getNodes()) {
                TrackNode node = graph.locateNode(location);
                if (node == null) {
                    continue;
                }
                Map<TrackNode, TrackEdge> out = graph.getConnectionsFrom(node);
                if (out == null) {
                    continue;
                }
                for (TrackEdge edge : out.values()) {
                    if (edge == null || edge.isInterDimensional() || edge.node1 == null
                            || edge.node2 == null || edge.node1 == edge.node2
                            || edge.getLength() < MIN_EDGE) {
                        continue;
                    }
                    long key = edgeKey(edge.node1, edge.node2);
                    if (edges.containsKey(key)) {
                        continue;
                    }
                    edges.put(key, edge);
                    graphs.put(key, graph);
                    incident.computeIfAbsent(edge.node1.getNetId(), id -> new ArrayList<>(4)).add(key);
                    incident.computeIfAbsent(edge.node2.getNetId(), id -> new ArrayList<>(4)).add(key);
                }
            }
            markers(graph, edges, boundary);
        }

        if (edges.isEmpty()) {
            return null;
        }

        List<Chain> chains = new ArrayList<>();
        Set<Long> used = new HashSet<>();
        for (Map.Entry<Long, TrackEdge> entry : edges.entrySet()) {
            long key = entry.getKey();
            if (used.contains(key)) {
                continue;
            }
            used.add(key);
            TrackEdge edge = entry.getValue();
            Leg back = walk(edges, incident, boundary, used, key, edge.node1.getNetId());
            Leg forward = walk(edges, incident, boundary, used, key, edge.node2.getNetId());

            List<Long> chain = new ArrayList<>(back.edges.size() + forward.edges.size() + 1);
            for (int i = back.edges.size() - 1; i >= 0; i--) {
                chain.add(back.edges.get(i));
            }
            chain.add(key);
            chain.addAll(forward.edges);

            double length = 0;
            for (long part : chain) {
                length += edges.get(part).getLength();
            }
            chains.add(new Chain(chain, back.end, forward.end, length));
        }

        // Numbered in a fixed order rather than in the order the graphs happened to be walked: a
        // reader who has learned that the platform road is S7 must not find it called S12 after a
        // reload. The lowest node id at either end decides, which is the same on every rebuild.
        chains.sort(Comparator.comparingInt(Chain::firstEnd)
                .thenComparingInt(Chain::secondEnd)
                .thenComparingDouble(Chain::length));

        List<BlockSection> sections = new ArrayList<>(chains.size());
        Map<Long, Integer> byEdge = new HashMap<>();
        for (Chain chain : chains) {
            int id = sections.size() + 1;
            for (long part : chain.edges()) {
                byEdge.put(part, id);
            }
            sections.add(new BlockSection(id, chain.length(), chain.endA(), chain.endB(),
                    chain.edges().size()));
        }

        // The buckets are built last, because a piece has to know which section it belongs to before
        // anything can be seated on it.
        Map<Long, List<Piece>> buckets = new HashMap<>();
        for (Map.Entry<Long, TrackEdge> entry : edges.entrySet()) {
            long key = entry.getKey();
            Integer id = byEdge.get(key);
            if (id == null) {
                continue;
            }
            Piece piece = sample(graphs.get(key), entry.getValue());
            if (piece == null) {
                continue;
            }
            piece.section = id;
            Set<Long> seen = new HashSet<>();
            for (int i = 0; i < piece.xs.length; i++) {
                long bucket = bucket(Mth.floor(piece.xs[i]) / CHUNK, Mth.floor(piece.zs[i]) / CHUNK);
                if (!seen.add(bucket)) {
                    continue;
                }
                buckets.computeIfAbsent(bucket, at -> new ArrayList<>(4)).add(piece);
            }
        }

        return new Table(List.copyOf(sections), byEdge, buckets);
    }

    /** One side of a walk: the edges taken away from the start, and the node it stopped at. */
    private record Leg(List<Long> edges, int end) {
    }

    /** A section before it has a number: its edges, its two ends, and how long it runs. */
    private record Chain(List<Long> edges, int endA, int endB, double length) {

        int firstEnd() {
            return Math.min(endA, endB);
        }

        int secondEnd() {
            return Math.max(endA, endB);
        }
    }

    /**
     * Walk away from one end of a chain, taking the only edge there is at every step.
     *
     * <p>Stops at a junction (which is what gives a section its ends), at a marker on the edge just
     * traversed (a signal is a boundary even where the rails do not branch), and at track already
     * taken by another section - the last case being a loop that runs all the way round with no
     * boundary on it.
     */
    private static Leg walk(Map<Long, TrackEdge> edges, Map<Integer, List<Long>> incident,
                            Set<Long> boundary, Set<Long> used, long start, int from) {
        List<Long> taken = new ArrayList<>();
        long current = start;
        int node = from;
        while (!boundary.contains(current)) {
            List<Long> here = incident.get(node);
            if (here == null || here.size() != 2) {
                break;
            }
            long next = here.get(0) == current ? here.get(1) : here.get(0);
            if (next == current || used.contains(next)) {
                break;
            }
            used.add(next);
            taken.add(next);
            TrackEdge edge = edges.get(next);
            node = edge.node1.getNetId() == node ? edge.node2.getNetId() : edge.node1.getNetId();
            current = next;
        }
        return new Leg(taken, node);
    }

    /**
     * Mark every edge a landmark stands on as a boundary.
     *
     * <p>Every registered edge point type is swept, not a fixed list of three: Create's signals,
     * stations and observers, this mod's own station points, and anything another mod attaches to
     * the rails. A stretch of line that has something on it is a stretch somebody will want to name.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void markers(TrackGraph graph, Map<Long, TrackEdge> edges, Set<Long> boundary) {
        for (EdgePointType<?> type : EdgePointType.TYPES.values()) {
            Collection<TrackEdgePoint> points;
            try {
                points = graph.getPoints((EdgePointType) type);
            } catch (RuntimeException e) {
                continue;
            }
            if (points == null) {
                continue;
            }
            for (TrackEdgePoint point : points) {
                if (point == null || point.edgeLocation == null) {
                    continue;
                }
                TrackNode first = graph.locateNode(point.edgeLocation.getFirst());
                TrackNode second = graph.locateNode(point.edgeLocation.getSecond());
                if (first == null || second == null) {
                    continue;
                }
                long key = edgeKey(first, second);
                if (edges.containsKey(key)) {
                    boundary.add(key);
                }
            }
        }
    }

    /**
     * Prepare one edge for the position lookup: sample its curve and hand back the points.
     *
     * <p>A null answer means the edge cannot be resolved at all, which is a graph mid-rebuild; the
     * edge is then simply not seatable for this table rather than aborting the build.
     */
    private static Piece sample(TrackGraph graph, TrackEdge edge) {
        if (graph == null) {
            return null;
        }
        int steps = (int) Math.max(2, Math.min(SAMPLE_MAX, Math.ceil(edge.getLength() / SAMPLE_STEP)));
        double[] xs = new double[steps + 1];
        double[] ys = new double[steps + 1];
        double[] zs = new double[steps + 1];
        for (int i = 0; i <= steps; i++) {
            Vec3 point = edge.getPosition(graph, (double) i / steps);
            if (point == null) {
                return null;
            }
            xs[i] = point.x;
            ys[i] = point.y;
            zs[i] = point.z;
        }
        return new Piece(xs, ys, zs);
    }

    /**
     * A pair of unique node ids, in a fixed order, as one key.
     *
     * <p>Public because a route has to name the same pieces of track this partition numbered, and
     * two copies of the formula would drift the day one of them changed. Node ids are unique across
     * the whole railway, so the key needs no graph and no dimension.
     */
    public static long edgeKey(TrackNode a, TrackNode b) {
        int first = a.getNetId();
        int second = b.getNetId();
        int low = Math.min(first, second);
        int high = Math.max(first, second);
        return ((long) low << 32) | (high & 0xFFFFFFFFL);
    }

    /** The key of an edge, from its own two nodes. */
    public static long edgeKey(TrackEdge edge) {
        return edgeKey(edge.node1, edge.node2);
    }

    private static long bucket(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) ^ (chunkZ & 0xFFFFFFFFL);
    }
}
