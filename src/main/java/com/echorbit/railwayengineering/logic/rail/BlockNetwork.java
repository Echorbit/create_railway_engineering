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

        /**
         * How far a point stands from the rail centreline, measured in the ground plane, and gated
         * in height when a height is known.
         *
         * <p><b>Nearest sample is not the same question as nearest rail.</b> The samples are two
         * blocks apart and, on a long edge, capped at {@link #SAMPLE_MAX} steps; a bogey standing
         * midway between samples on a straight road can be one block from its own sample and only a
         * fraction of a block from a neighbouring diverging road's sample. Seating by nearest sample
         * then puts the other train's wheels in the wrong section at a throat, and the section it
         * was wrongly seated in reads as occupied - a train is held for a neighbour that is on
         * another road and nowhere near its own. Projecting the wheel onto each rail segment
         * instead answers the physical question: the point is on the rails it is riding (distance
         * near zero) and off the diverging road by the real track separation.
         */
        double away(double x, double y, double z) {
            double best = Double.MAX_VALUE;
            int count = xs.length;
            if (count == 0) {
                return Double.MAX_VALUE;
            }
            if (count == 1) {
                double dx = xs[0] - x;
                double dz = zs[0] - z;
                if (!Double.isNaN(y) && Math.abs(ys[0] - y) > REACH) {
                    return Double.MAX_VALUE;
                }
                return Math.hypot(dx, dz);
            }
            for (int i = 0; i + 1 < count; i++) {
                double ax = xs[i];
                double az = zs[i];
                double vx = xs[i + 1] - ax;
                double vz = zs[i + 1] - az;
                double span = vx * vx + vz * vz;
                double t = span <= 1.0e-9 ? 0
                        : ((x - ax) * vx + (z - az) * vz) / span;
                if (t < 0) {
                    t = 0;
                } else if (t > 1) {
                    t = 1;
                }
                double px = ax + vx * t;
                double pz = az + vz * t;
                double dx = px - x;
                double dz = pz - z;
                double flat = dx * dx + dz * dz;
                if (flat >= best) {
                    continue;
                }
                if (!Double.isNaN(y)) {
                    // Height is a gate rather than part of the distance: a line passing overhead is
                    // a different railway, not a slightly further one.
                    double py = ys[i] + (ys[i + 1] - ys[i]) * t;
                    double dy = py - y;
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
     * The same check without a plan: any foreign wheel seated on the section blocks it. Kept for
     * callers that only know section numbers (the route grant now passes the plan so the physical
     * projection can be applied).
     */
    public static int blocked(Level level, Set<UUID> mine, List<Integer> sections) {
        return blocked(level, mine, sections, null);
    }

    /**
     * The first of these sections this train may not enter, or {@link #NONE} when all of them are
     * free. The whole list is answered, not the first sample: a route is granted as a whole or not
     * at all, and "the third block is somebody's" is a number a dispatcher can look at.
     *
     * <p><b>Physical occupation is read through the plan's ground projection, not through the
     * section number alone.</b> A section is a stretch of track with two ends; at a throat the
     * rails of two roads lie less than a bogey's reaction distance apart and a car on one road can
     * be seated in the other road's section. If that alone refused the route, a train would be
     * denied its line by a neighbour standing on a road it never uses. With a {@code pilot} the
     * foreign wheels' horizontal projections are tested against the route corridor (the same
     * {@link #OBSTACLE_LATERAL} gate {@link #obstacleAhead} uses); only a wheel that actually
     * projects onto this route's centreline counts as standing in its way. A lease is different:
     * a claim is a reservation of the section itself and stays authoritative either way.
     *
     * <p>An empty {@code mine} answers {@link #NONE}, for the same reason {@link #clearAhead} gives
     * up: a train this mod cannot name cannot be told apart from the one standing in its way, and a
     * refusal inventing a conflict would be worse than no answer.
     */
    public static int blocked(Level level, Set<UUID> mine, List<Integer> sections, AutoPilot pilot) {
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
            if (heldByOther(built, id, mine, now)) {
                return id;
            }
            Set<UUID> cars = standing.get(id);
            if (cars == null) {
                continue;
            }
            if (pilot == null ? hasForeign(cars, mine)
                    : foreignOnPlan(level, cars, mine, pilot, pilot.along(), false)) {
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
     * <p><b>Two different reasons to stop, kept apart.</b> A live claim by another train is a
     * reservation and blocks its section outright. Physical occupation is the ground projection of
     * the foreign wheels: a section's occupant set blocks this train only if at least one of those
     * wheels projects onto this plan's corridor ahead ({@link #foreignOnPlan}); a neighbour seated
     * in the same section at a throat while standing on another road is not in this train's path.
     * Wheels on this track are also measured directly by {@link #obstacleAhead}, so the two agree.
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
            // A reservation is a fact about the section: somebody has already been granted this
            // stretch and will be coming down it, whether or not their wheels are on it yet.
            if (heldByOther(built, id, mine, now)) {
                return entry <= reach ? entry : Double.MAX_VALUE;
            }
            // Physical occupation is a fact about the wheels: it blocks this train only if one of
            // the foreign bogeys seated in the section actually projects onto this plan's corridor
            // ahead. A train on the neighbouring road at a throat can be seated in this section by
            // the section table and still be metres off the plan; the projection is what separates
            // "standing in my way" from "standing on the other road".
            if (foreignOnPlan(level, standing.get(id), mine, pilot, from, true)) {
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
     * How near the plan a foreign bogey may stand and still be counted on this line, blocks.
     *
     * <p>Tighter than {@link #REACH}: that constant answers "which section does this bogey belong
     * to" and errs generous so a car rocking on its springs does not drop out of its own block.
     * This one answers "is this the train in front of me", and a parallel track two blocks away is
     * a different railway. One and a half blocks accommodates a curve's chord against the bogey's
     * centre without reaching the neighbouring line.
     */
    private static final double OBSTACLE_LATERAL = 1.5;

    /**
     * Height difference beyond which another bogey is on another level, blocks.
     *
     * <p>A line passing overhead is not an obstacle; a bridge or an underpass is common in a yard
     * and must not stop the train below it.
     */
    private static final double OBSTACLE_HEIGHT = 2.5;

    private static final double OBSTACLE_MIN_GAP = 0.0;

    /**
     * The nearest foreign wheels standing on this plan ahead of the train, in blocks from its centre.
     *
     * <p><b>An independent second opinion, not a replacement for the sections.</b> The block layer
     * is the authority on who owns which stretch, but its occupancy is an inference from bogeys to
     * sections through the graph table - and that table is rebuilt when the graph changes, which is
     * exactly when a train is most likely to be briefly missing from it. A moving-block controller
     * does not trust an inference for the one question it cannot afford to get wrong: it measures
     * the gap to the wheels themselves. This is the same measurement at the granularity this mod
     * has: read every bogey, exclude this train's own, project the rest onto the plan, keep those
     * within a length of rail and height of this train, and return the closest one ahead.
     *
     * <p>The answer is combined with {@link #clearAhead} by the caller as the smaller of the two.
     * {@link Double#MAX_VALUE} means no foreign wheels on this line within the reach asked about.
     *
     * @param level the level the train is in
     * @param mine  every car of this train, by sub-level
     * @param pilot the plan being followed; read only
     * @param reach how far ahead is worth looking, blocks
     */
    public static double obstacleAhead(Level level, Set<UUID> mine, AutoPilot pilot, double reach) {
        if (level == null || pilot == null || mine == null || mine.isEmpty() || !(reach > 0)) {
            return Double.MAX_VALUE;
        }
        List<BogeyIndex.Hit> hits = BogeyIndex.hits(level);
        if (hits.isEmpty()) {
            return Double.MAX_VALUE;
        }
        double sumY = 0;
        int own = 0;
        for (BogeyIndex.Hit hit : hits) {
            if (hit.car() != null && mine.contains(hit.car())) {
                sumY += hit.y();
                own++;
            }
        }
        if (own == 0) {
            // This train's own wheels are unreadable, so no hit can be told apart from them.
            return Double.MAX_VALUE;
        }
        double ownY = sumY / own;
        double hereAt = pilot.along();
        TrackRoute.Point here = pilot.pointAt(hereAt);
        if (here == null) {
            return Double.MAX_VALUE;
        }
        double range = reach + 16.0;
        // Cheap rejection before the exact projection: a bogey well behind the train or far beyond
        // the reach cannot be the next train ahead, and skipping it saves a full plan scan.
        double[] heading = pilot.tangent(hereAt);
        Table built = table(level);
        double best = Double.MAX_VALUE;
        for (BogeyIndex.Hit hit : hits) {
            if (hit.car() != null && mine.contains(hit.car())) {
                continue;
            }
            if (Math.abs(hit.y() - ownY) > OBSTACLE_HEIGHT) {
                continue;
            }
            double dx = hit.x() - here.x();
            double dz = hit.z() - here.z();
            if (dx * dx + dz * dz > range * range) {
                continue;
            }
            double forward = dx * heading[0] + dz * heading[1];
            if (forward < -8.0 || forward > range + 32.0) {
                continue;
            }
            for (AutoPilot.Fix fix : pilot.locateAll(hit.x(), hit.z(), OBSTACLE_LATERAL)) {
                // <b>The corridor is one road, not a radius around the plan.</b> At a turnout the
                // two roads are a fraction of a block apart near the toe, so a foreign train on the
                // other road passes the lateral gate while standing nowhere near this track. The
                // section a wheel seats on and the section this stretch of plan seats on name the
                // same railway only when the wheel is on the plan's own rails; a different section
                // is the other road, and is not an obstacle to this train. Table unavailable (mid
                // rebuild) falls back to the lateral gate alone.
                if (built != null) {
                    int hitSection = built.seat(hit.x(), hit.y(), hit.z(), NONE);
                    TrackRoute.Point onPlan = pilot.pointAt(fix.along());
                    int planSection = onPlan == null ? NONE
                            : built.seat(onPlan.x(), Double.NaN, onPlan.z(), NONE);
                    if (hitSection != NONE && planSection != NONE && hitSection != planSection) {
                        continue;
                    }
                }
                double gap = fix.along() - hereAt;
                if (gap > OBSTACLE_MIN_GAP && gap < best) {
                    best = gap;
                }
            }
        }
        return best;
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
     * Whether somebody else holds this section under a live lease.
     *
     * <p>The lease is the reservation layer: a claim says another train has been granted this
     * section, so it is not this one's to enter even if the other's wheels are still blocks away.
     */
    private static boolean heldByOther(Table built, int id, Set<UUID> mine, long now) {
        Claim claim = built.claims.get(id);
        return claim != null && claim.until() > now && Collections.disjoint(claim.cars(), mine);
    }

    /** Whether a section's occupant set names at least one car outside this train. */
    private static boolean hasForeign(Set<UUID> cars, Set<UUID> mine) {
        if (cars == null) {
            return false;
        }
        for (UUID car : cars) {
            if (!mine.contains(car)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether any foreign bogey seated in a section actually projects onto this plan's corridor.
     *
     * <p><b>The physical question, asked in the ground plane.</b> A bogey is a point on a rail; the
     * railway's answer to "is this wheel on my route" is the orthogonal projection of that point
     * onto the plan polyline. The lateral gate is {@link #OBSTACLE_LATERAL}, the same one
     * {@link #obstacleAhead} uses for a moving train, so the section layer and the moving-block
     * measurement agree on what "on this line" means. Height is already handled when the bogey was
     * seated: {@link Table#seat} gates it against the section's own rail height.
     *
     * <p>{@code aheadOnly} limits the answer to wheels in front of {@code from}, which is what a
     * running train asks; a route grant asks about the whole planned corridor and includes every
     * passage.
     */
    private static boolean foreignOnPlan(Level level, Set<UUID> cars, Set<UUID> mine,
                                         AutoPilot pilot, double from, boolean aheadOnly) {
        if (cars == null || cars.isEmpty() || pilot == null) {
            return false;
        }
        for (BogeyIndex.Hit hit : BogeyIndex.hits(level)) {
            UUID car = hit.car() == null ? UNKNOWN : hit.car();
            if (!cars.contains(car) || mine.contains(car)) {
                continue;
            }
            for (AutoPilot.Fix fix : pilot.locateAll(hit.x(), hit.z(), OBSTACLE_LATERAL)) {
                if (!aheadOnly || fix.along() - from > OBSTACLE_MIN_GAP) {
                    return true;
                }
            }
        }
        return false;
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
