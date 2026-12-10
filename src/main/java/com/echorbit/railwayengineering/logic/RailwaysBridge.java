package com.echorbit.railwayengineering.logic;

import com.echorbit.railwayengineering.logic.rail.Turnouts;
import com.simibubi.create.content.trains.graph.EdgePointStorage;
import com.simibubi.create.content.trains.graph.TrackGraph;
import com.simibubi.create.content.trains.graph.TrackNodeLocation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.neoforged.fml.ModList;

/**
 * Steam 'n' Rails (and its 1.21.1 port, {@code railways}) bridge.
 *
 * <p><b>Its switch is not this mod's switch, and it is not Create's either.</b> Create 6.0.10 has
 * no {@code TrackSwitch} class at all; that mod brings its own {@code TrackSwitchBlockEntity}, its
 * own {@code TrackSwitch} edge point, and its own three-way {@code SwitchState}. What it does share
 * with every other track in the world is the graph: its edge point hangs on the same
 * {@code TrackNodeLocation} a plan calls a throat, and its three exits are graph edges, so this
 * mod's enumeration of that throat already sees them. Only the two directions of the conversation
 * were missing - reading which road that switch is in, and telling it which road we want.
 *
 * <p><b>Found through the graph, not through a block position.</b> That mod's switch block stands
 * somewhere beside the rails; this mod knows a throat as the node where three edges meet, and the
 * two positions are not the same number. Probing around the throat would be a guess with a radius,
 * and a guess that misses leaves a switch nobody is holding. So the point is taken from the graph's
 * own storage and matched by its throat node - the one identity both sides already agree on.
 *
 * <p><b>Everything is reflection</b>, for the same reason as {@link SimuRailBridge}: a bridge must
 * not turn an optional mod into a required one, and a bridge must lose a version bump rather than
 * the server. A graph that holds no point of that class simply answers "not here", which is also
 * what an absent mod and a rebuilt graph answer - and "not here" leaves that mod in charge of its
 * own switch, which is the state it was in before this bridge existed.
 *
 * <p><b>Why the node and not the state's name.</b> {@code getTargetState(TrackNodeLocation)} is the
 * mod's own answer to "which of my three states points at this node", so the road number never has
 * to be mapped onto a name by hand. Hand mapping would be a guess about an enum's order, and a
 * guess that is wrong here points the blades at a road no plan asked for - the same mistake as
 * reading a road off a label instead of a node.
 */
public final class RailwaysBridge {

    private static final String POINT_CLASS =
            "com.railwayteam.railways.content.switches.TrackSwitch";

    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    private static boolean resolved;
    private static Class<?> pointClass;
    private static Field switchPointField;
    private static Field edgePointsField;
    private static Field pointsByTypeField;
    private static Method getSwitchTarget;
    private static Method getSwitchState;
    private static Method getTargetState;
    private static Method getExistingExits;
    private static Method trySetSwitchState;
    private static String lastError = "";
    private static String lastCallError = "";

    private RailwaysBridge() {
    }

    /** Whether that mod is installed at all. */
    public static boolean present() {
        return ModList.get().isLoaded("railways");
    }

    private static synchronized void resolve() {
        if (resolved) {
            return;
        }
        resolved = true;
        if (!present()) {
            return;
        }
        try {
            pointClass = Class.forName(POINT_CLASS);
            getSwitchTarget = pointClass.getMethod("getSwitchTarget");
            getSwitchState = pointClass.getMethod("getSwitchState");
            Class<?> state = Class.forName(
                    "com.railwayteam.railways.content.switches.TrackSwitchBlock$SwitchState");
            getTargetState = pointClass.getMethod("getTargetState", TrackNodeLocation.class);
            trySetSwitchState = pointClass.getMethod("trySetSwitchState", state);
            getExistingExits = pointClass.getDeclaredMethod("getExistingExits");
            getExistingExits.setAccessible(true);
            switchPointField = pointClass.getDeclaredField("switchPoint");
            switchPointField.setAccessible(true);
            // The point is filed in the graph under its own type; the type object is that mod's,
            // so the map is walked whole rather than asked for one type by name.
            edgePointsField = TrackGraph.class.getDeclaredField("edgePoints");
            edgePointsField.setAccessible(true);
            pointsByTypeField = EdgePointStorage.class.getDeclaredField("pointsByType");
            pointsByTypeField.setAccessible(true);
            lastError = "";
        } catch (Throwable t) {
            pointClass = null;
            switchPointField = null;
            edgePointsField = null;
            pointsByTypeField = null;
            getSwitchTarget = null;
            getSwitchState = null;
            getTargetState = null;
            getExistingExits = null;
            trySetSwitchState = null;
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
            LOGGER.warn("[create_railway_engineering] railways switch methods not found;"
                    + " its switches will be left entirely to that mod: {}", lastError);
        }
    }

    /**
     * That mod's switch edge point on this throat, or null.
     *
     * <p><b>Matched by the throat node, and only by it.</b> Two switches on one node would be two
     * writers this mod cannot tell apart, and that is a fault to leave alone rather than resolve by
     * picking one; two switches whose nodes differ are not this throat at all. So the node is the
     * whole identity, and a near miss is not promoted into a match.
     */
    public static Object pointAt(Turnouts.Seat seat) {
        if (seat == null || seat.graph() == null || seat.location() == null || !present()) {
            return null;
        }
        resolve();
        if (pointClass == null || switchPointField == null
                || edgePointsField == null || pointsByTypeField == null) {
            return null;
        }
        try {
            Object storage = edgePointsField.get(seat.graph());
            Object byType = storage == null ? null : pointsByTypeField.get(storage);
            if (!(byType instanceof Map<?, ?> types)) {
                return null;
            }
            for (Object bucket : types.values()) {
                if (!(bucket instanceof Map<?, ?> points)) {
                    continue;
                }
                for (Object point : points.values()) {
                    if (!pointClass.isInstance(point)) {
                        continue;
                    }
                    Object at = switchPointField.get(point);
                    if (at instanceof TrackNodeLocation node && Turnouts.sameNode(node, seat.location())) {
                        return point;
                    }
                }
            }
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
        return null;
    }

    /**
     * The road that switch is set to, as one of this throat's enumerated roads, or -1.
     *
     * <p>Answered from the node its state points at, compared against the same enumeration a plan
     * used. {@code -1} means "no opinion this tick" - an edge point with no target yet, or a node
     * that is not one of this throat's roads - and is never read as "the straight road".
     */
    public static int roadOf(Object point, Turnouts.Seat seat) {
        if (point == null || seat == null || getSwitchTarget == null) {
            return -1;
        }
        TrackNodeLocation target;
        try {
            Object raw = getSwitchTarget.invoke(point);
            if (!(raw instanceof TrackNodeLocation node)) {
                return -1;
            }
            target = node;
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return -1;
        }
        List<Turnouts.Exit> roads = Turnouts.exits(seat);
        if (roads.size() < Turnouts.ROADS) {
            return -1;
        }
        for (int i = 0; i < roads.size(); i++) {
            if (roads.get(i) != null && Turnouts.sameNode(target, roads.get(i).node())) {
                return i;
            }
        }
        // The switch points at a node this throat does not enumerate. That is not a road, and
        // naming one would report agreement with a plan the blades are not on.
        return -1;
    }

    /**
     * Ask that switch for one of this throat's roads, by node.
     *
     * <p><b>The return value is "the call was made", not "the blades moved".</b> The mod's own
     * {@code trySetSwitchState} refuses a locked switch and validates the state it was given; the
     * caller reads the road back, which is what the machine does every few ticks anyway. A locked
     * switch is therefore a refusal to report, not something to work around.
     */
    public static boolean aim(Object point, Turnouts.Seat seat, int road) {
        if (point == null || seat == null || getTargetState == null || trySetSwitchState == null) {
            return false;
        }
        List<Turnouts.Exit> roads = Turnouts.exits(seat);
        if (roads.size() < Turnouts.ROADS || road < 0 || road >= roads.size()
                || roads.get(road) == null) {
            return false;
        }
        TrackNodeLocation want = roads.get(road).node();
        try {
            // <b>Asked of the switch first.</b> getTargetState is the mod's own mapping from a node
            // to a state, and it is a plain equals - which is stricter than "the same node": a
            // rebuild recomputes the height offset, and the node this throat enumerated then stops
            // being equal to the one the switch filed. So that answer is tried, and when it is null
            // the switch's own exit table is asked instead, by node rather than by equality.
            Object state = null;
            try {
                state = getTargetState.invoke(point, want);
            } catch (Throwable notEqual) {
                state = null;
            }
            if (state == null) {
                state = stateOf(point, want);
            }
            if (state == null) {
                return false;
            }
            Object done = trySetSwitchState.invoke(point, state);
            return Boolean.TRUE.equals(done);
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return false;
        }
    }

    /**
     * The switch's own state for a node, read off its exit table.
     *
     * <p>{@code getExistingExits()} is a map of state to node, filtered to the exits that exist -
     * the same three nodes this throat enumerates, written by the switch. Matching by
     * {@link Turnouts#sameNode} rather than by {@code equals} is what survives a rebuild, and the
     * key of the matching entry is a state object that can be handed straight back to
     * {@code trySetSwitchState} without naming it.
     */
    private static Object stateOf(Object point, TrackNodeLocation want) {
        if (getExistingExits == null) {
            return null;
        }
        try {
            Object raw = getExistingExits.invoke(point);
            if (!(raw instanceof Map<?, ?> exits)) {
                return null;
            }
            for (Map.Entry<?, ?> entry : exits.entrySet()) {
                if (entry.getValue() instanceof java.util.Optional<?> held
                        && held.isPresent() && held.get() instanceof TrackNodeLocation at
                        && Turnouts.sameNode(at, want)) {
                    return entry.getKey();
                }
            }
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
        return null;
    }

    /**
     * Point that mod's switch at the road this machine is holding, if it is not already there.
     *
     * <p><b>A second writer, treated as one.</b> Its automatic mode turns the blades to follow
     * whichever exit the last train took, every ten ticks, so this is not a courtesy to a display:
     * without it the answer a route was granted stops being the answer the blades give. The hold in
     * {@code TrackSwitchMixin} keeps it there afterwards; this write is what puts it on the right
     * road first.
     *
     * <p>False when there is no switch of that mod on this throat, which is the ordinary case for
     * every turnout built without it.
     */
    public static boolean mirror(Level level, BlockPos anchor, int target) {
        if (level == null || level.isClientSide || anchor == null || !present()) {
            return false;
        }
        Turnouts.Seat seat = Turnouts.seat(level, anchor);
        Object point = pointAt(seat);
        if (point == null) {
            return false;
        }
        if (roadOf(point, seat) == target) {
            return false;
        }
        return aim(point, seat, target);
    }

    /**
     * The switch's own name for its state, for a diagnostic line: null when this throat has no
     * switch of that mod, {@code ""} when it has one that cannot answer yet.
     *
     * <p>A name, never a road number: naming the state is how a reader tells "this mod has not
     * bound its methods" from "the blades are on the other road", and those two want different
     * fixes.
     */
    public static String stateName(Turnouts.Seat seat) {
        if (seat == null || !present()) {
            return null;
        }
        resolve();
        if (getSwitchState == null) {
            return null;
        }
        Object point = pointAt(seat);
        if (point == null) {
            return null;
        }
        try {
            Object state = getSwitchState.invoke(point);
            return state instanceof Enum<?> named ? named.name() : "";
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return "";
        }
    }

    /**
     * Whether this mod is currently asking this switch for a road, given its edge point.
     *
     * <p><b>For the mixin, which has an edge point and no world.</b> The switch's own record of a
     * throat is {@code switchPoint}, and this mod's record of the same throat is a block position -
     * the same node, written two ways. A throat held by a route is a throat that must not be
     * re-decided from underneath: that is the whole point of the hold. Any answer other than a
     * confident "yes" lets that mod decide, which is what it did before this bridge existed.
     */
    public static boolean heldByRoute(Object point) {
        if (point == null || !present()) {
            return false;
        }
        resolve();
        if (switchPointField == null) {
            return false;
        }
        try {
            Object at = switchPointField.get(point);
            if (!(at instanceof TrackNodeLocation node)) {
                return false;
            }
            BlockPos block = Turnouts.blockOf(node);
            return block != null && Turnouts.heldAt(node.getDimension(), block.asLong());
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return false;
        }
    }

    /** Last reflection or call failure, for the diagnostics command; empty when everything bound. */
    public static String detail() {
        if (!present()) {
            return "absent";
        }
        resolve();
        if (pointClass == null) {
            return "unbound " + lastError;
        }
        return lastCallError.isEmpty() ? "bound" : "bound, last call " + lastCallError;
    }
}
