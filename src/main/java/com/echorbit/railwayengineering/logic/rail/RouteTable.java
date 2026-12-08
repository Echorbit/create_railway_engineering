package com.echorbit.railwayengineering.logic.rail;

import com.echorbit.railwayengineering.blockentity.PointMachineBlockEntity;
import com.echorbit.railwayengineering.logic.SimuRailBridge;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * The route table: every plan in a dimension, granted to a train as a whole or refused as a whole.
 *
 * <p><b>The problem it answers.</b> Block sections stop a train entering occupied track, but they are
 * granted one at a time and as far ahead as a braking curve reaches. On a single track meeting head
 * on, two automatic trains each claim the stretch within their own braking distance, find it taken,
 * and stop - each holding exactly the piece the other needs. Neither is wrong; the arrangement is.
 * A railway has always solved this somewhere above the block: a signal box offers a route, one
 * train is given it end to end, and every other train is held at the entrance until the road is
 * free again.
 *
 * <p><b>So a route is offered, not accumulated.</b> The plan already knows every piece of track it
 * runs over; granting it means writing this train down for all of them at once, and refusing it
 * means writing nothing. The train that asks first takes the line, and the train that asks second is
 * stopped at the entrance of the first block of its route rather than in the middle of the argument.
 *
 * <p><b>A route is two lists.</b> The block sections it runs through, and the position each switch
 * on it has to hold. Both come out of the plan: the sections from the chain of edges the search
 * walked, the switch positions from comparing the plan's direction at each machine with the three
 * roads the switch actually has. A route whose switches are not set for it is not a route, so the
 * machines are driven here - the same soft lock the machine itself applies, only decided by the
 * route rather than by a player walking up to the box.
 *
 * <p><b>Held as a lease, like the blocks underneath.</b> Nothing here has to notice a train that
 * stopped, a unit that was broken off, or a chunk that unloaded: a route that is not renewed lapses
 * within five seconds, and the line is somebody else's. The lease is renewed from the tick loop of
 * the unit that owns it, which is the only thing that knows the run is still on.
 *
 * <p><b>What this is not.</b> It is not an interlocking: a player can still throw a switch, and the
 * only answer to that is the machine putting it back and reporting, exactly as before. Nor does it
 * replace the block layer - every section it holds is also a claim in {@link BlockNetwork}, so a
 * train that is not on a route still stops for one, and a route's own train still stops for wheels
 * standing in its way. This layer decides who owns the line; that layer decides what is physically
 * on it.
 *
 * <p>Server side only, like every reader of a track graph.
 */
public final class RouteTable {

    /** The line is not free: some block of the route belongs to somebody else, or has wheels in it. */
    public static final String BLOCKED = "create_railway_engineering.atc.auto.refused.line";

    /** The points are held for another route that needs them somewhere else. */
    public static final String POINTS = "create_railway_engineering.atc.auto.refused.points";

    /**
     * How long a route survives without being renewed, in ticks.
     *
     * <p>Five seconds, matching the block lease and for the same reason: long enough that a unit
     * renewing every four ticks cannot miss, short enough that a railway whose owner has gone is
     * free again before anybody has to go looking for the reason.
     */
    private static final int LEASE = 100;

    /**
     * One switch the route needs held, named by the machine that holds it.
     *
     * @param machine the machine beside the points
     * @param target  the road it has to hold, as its own index
     * @param at      mileage along the plan where the train meets it, blocks; a loop meets the same
     *                machine at two mileages and can want two different roads
     */
    public record Setting(BlockPos machine, int target, double at) {
    }

    /**
     * One granted route: the track it runs over, the points it needs, and when it lapses.
     *
     * @param along where the train has got to on its own plan, kept so that the points of a machine
     *              the route passes twice can be judged for the passage still ahead
     */
    private record Held(List<Long> path, List<Setting> settings, long until, double along) {
    }

    /**
     * The answer to an offer.
     *
     * @param refusal  a translation key when the route was refused, or null when it was granted
     * @param section  the block that stood in the way, or {@link BlockNetwork#NONE}
     * @param sections how many blocks the route covers; 0 for a refusal
     */
    public record Answer(String refusal, int section, int sections) {

        public boolean granted() {
            return refusal == null;
        }
    }

    /** Every hold, per dimension, keyed by the unit that asked for it. */
    private static final Map<ResourceKey<Level>, Map<BlockPos, Held>> HOLDS = new ConcurrentHashMap<>();

    private RouteTable() {
    }

    /**
     * Offer a plan, and take the line if it is free.
     *
     * <p><b>All or nothing.</b> Every section is checked before any of them is written, and every
     * switch is resolved before any of them is driven: a route granted halfway would leave a train
     * believing it holds track it was refused, which is worse than no route at all.
     *
     * @param seat the unit asking, which is what renews and releases the hold
     * @param mine every car of the train, by sub-level
     * @param route the plan; its edge chain is what names the blocks
     * @param pilot the plan loaded into the controller, read for geometry only
     */
    public static Answer grant(Level level, BlockPos seat, Set<UUID> mine, TrackRoute route,
                               AutoPilot pilot) {
        if (level == null || seat == null) {
            return new Answer(BLOCKED, BlockNetwork.NONE, 0);
        }
        Map<BlockPos, Held> holds = HOLDS.computeIfAbsent(level.dimension(),
                key -> new ConcurrentHashMap<>());
        long now = level.getGameTime();
        holds.entrySet().removeIf(entry -> entry.getValue().until() <= now);

        List<Long> path = route == null ? List.of() : route.path();
        List<Integer> sections = BlockNetwork.sectionsOf(level, path);
        int blocked = BlockNetwork.blocked(level, mine, sections);
        if (blocked != BlockNetwork.NONE) {
            return new Answer(BLOCKED, blocked, 0);
        }
        List<Setting> settings = settings(level, pilot);
        if (conflict(holds, seat, settings, pilot.along())) {
            return new Answer(POINTS, BlockNetwork.NONE, 0);
        }
        // Written first, then the machines: a switch driven for a route that then failed to take its
        // blocks would be a switch held for a train that is not coming.
        BlockNetwork.hold(level, mine, sections, LEASE);
        apply(level, settings, pilot.along());
        holds.put(seat.immutable(), new Held(path, settings, now + LEASE, pilot.along()));
        return new Answer(null, BlockNetwork.NONE, sections.size());
    }

    /**
     * Extend a hold for another lease, which is what the running train does every few ticks.
     *
     * <p>The blocks are re-resolved from the edge chain rather than remembered as numbers: relaying
     * track rebuilds the partition and renumbers it, and a route renewing yesterday's numbers would
     * be holding somebody else's block while its own went free.
     *
     * <p><b>The switches are re-resolved too, and that is not an optimisation.</b> A route is
     * granted in one pass over the machines that exist <i>at that moment</i>, and a switch two
     * hundred blocks down the line usually stands in a chunk nobody has loaded: its block entity has
     * never been created, so it is in no register, so it is in no setting. Freezing that list meant
     * such a switch was never driven for the whole run - the train arrived at points that had never
     * been thrown, took whichever road they happened to lie in, and was declared off its plan a few
     * blocks later. The list has to be rebuilt as the train approaches, from the machines that are
     * loaded now.
     *
     * <p><b>But a road once resolved is not thrown away for want of a reading.</b> Rebuilding can
     * fail to name a road on a tick where the geometry is momentarily unreadable, and obeying that
     * would release the lock on points the train is about to cross. So a fresh {@code -1} is filled
     * in from the road this machine was already given for the same passage, and only a freshly
     * resolved road replaces a resolved one. "No opinion" never overwrites an opinion.
     *
     * @param level the level the train is in
     * @param seat  the unit renewing
     * @param mine  every car of the train
     * @param pilot the plan, read for geometry and for where the train has got to
     * @return whether the hold still exists; false once it has lapsed
     */
    public static boolean renew(Level level, BlockPos seat, Set<UUID> mine, AutoPilot pilot) {
        if (level == null || seat == null || pilot == null) {
            return false;
        }
        Map<BlockPos, Held> holds = HOLDS.get(level.dimension());
        if (holds == null) {
            return false;
        }
        long now = level.getGameTime();
        holds.entrySet().removeIf(entry -> entry.getValue().until() <= now);
        Held held = holds.get(seat);
        if (held == null) {
            return false;
        }
        BlockNetwork.hold(level, mine, BlockNetwork.sectionsOf(level, held.path()), LEASE);
        List<Setting> settings = settled(settings(level, pilot), held.settings(), pilot.along());
        apply(level, settings, pilot.along());
        holds.put(seat, new Held(held.path(), settings, now + LEASE, pilot.along()));
        return true;
    }

    /**
     * A freshly resolved list with last pass's answers kept wherever this pass had none.
     *
     * <p>The two lists are for the same plan, so a machine appearing in both is the same passage and
     * the older answer is a reading that succeeded. A machine that is new takes the fresh answer,
     * whatever it is - including "no opinion", which is how a turnout that cannot be resolved stops
     * the train instead of being quietly absent.
     *
     * <p><b>And a machine this pass did not look at is not a machine that no longer matters.</b> The
     * fresh list starts from the train's own mileage, so the switch it is standing on drops out of it
     * the moment its centre is a fraction past - while the passage is still under the wheels and the
     * points still have to be held. Those are carried over from the previous pass until the train has
     * actually cleared them.
     */
    private static List<Setting> settled(List<Setting> fresh, List<Setting> previous, double along) {
        if (previous.isEmpty()) {
            return fresh;
        }
        List<Setting> out = new ArrayList<>(fresh.size() + previous.size());
        java.util.Set<BlockPos> named = new java.util.HashSet<>();
        for (Setting now : fresh) {
            named.add(now.machine());
            Setting older = samePassage(previous, now);
            out.add(now.target() < 0 && older != null && older.target() >= 0
                    ? new Setting(now.machine(), older.target(), now.at())
                    : now);
        }
        for (Setting was : previous) {
            if (named.contains(was.machine()) || was.at() + PASSED < along) {
                continue;
            }
            out.add(was);
        }
        return List.copyOf(out);
    }

    /** The answer the previous pass gave this machine for the same passage, or null. */
    private static Setting samePassage(List<Setting> previous, Setting now) {
        for (Setting was : previous) {
            if (was.machine().equals(now.machine()) && Math.abs(was.at() - now.at()) < SAME_PASSAGE) {
                return was;
            }
        }
        return null;
    }

    /**
     * How near in mileage two settings must be to be the same passage of the same machine, blocks.
     *
     * <p>A block: the plan is the same plan on every renewal, so the mileage of a switch moves only
     * by the rounding of a projection, never by a switch's own length.
     */
    private static final double SAME_PASSAGE = 1.0;

    /**
     * Give the line back.
     *
     * <p>Called when a run ends. The switches are left where the route put them, deliberately: a
     * switch that springs back to nothing the moment a train passes would be a switch the next train
     * has to stop and wait for, and real points stay where they were last thrown until something
     * asks for them.
     */
    public static void release(Level level, BlockPos seat, Set<UUID> mine) {
        if (level == null) {
            return;
        }
        Map<BlockPos, Held> holds = HOLDS.get(level.dimension());
        if (holds != null && seat != null) {
            holds.remove(seat);
        }
        BlockNetwork.release(level, mine);
    }

    /**
     * Whether another route already needs one of these switches somewhere else.
     *
     * <p>Only switches conflict here, not blocks: a block another route holds is already occupied as
     * far as {@link BlockNetwork#blocked} is concerned, and asking twice would be a second way for
     * the same line to say no.
     */
    private static boolean conflict(Map<BlockPos, Held> holds, BlockPos seat, List<Setting> settings,
                                    double along) {
        if (settings.isEmpty()) {
            return false;
        }
        Map<BlockPos, Setting> wanted = next(settings, along);
        for (Map.Entry<BlockPos, Held> entry : holds.entrySet()) {
            if (entry.getKey().equals(seat)) {
                continue;
            }
            // Judged for the passage that other train is approaching, not for every passage its
            // whole route will ever make: a loop's second passage wants the points the other way,
            // and comparing against it would refuse a road that is free right now.
            for (Setting taken : next(entry.getValue().settings(), entry.getValue().along())
                    .values()) {
                // A setting of -1 is "this route crosses the points and has no opinion"; it clears a
                // lock rather than claiming a road, and cannot conflict with anybody's.
                if (taken.target() < 0) {
                    continue;
                }
                Setting mine = wanted.get(taken.machine());
                if (mine != null && mine.target() >= 0 && mine.target() != taken.target()) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The one road each machine should be holding right now, out of every passage of it.
     *
     * <p>A machine on a loop is passed twice and can be asked for two different roads; a machine is
     * one device with one pair of points. The passage that counts is the nearest one the train has
     * not passed - the one it is about to arrive at. A machine whose every passage is behind the
     * train is absent from the answer, so nothing is written to it and its points stay where they
     * were last thrown.
     *
     * @param along where the train is on the plan, blocks
     */
    private static Map<BlockPos, Setting> next(List<Setting> settings, double along) {
        Map<BlockPos, Setting> live = new HashMap<>();
        for (Setting setting : settings) {
            if (setting.at() + PASSED < along) {
                continue;
            }
            Setting held = live.get(setting.machine());
            // A named road outranks "no opinion" for the same machine: a loop can cross a turnout
            // once where the road is known and once where it is not, and clearing the lock because
            // the second passage could not be resolved would throw away the first one's answer.
            if (held == null || setting.at() < held.at()
                    || (setting.target() >= 0 && held.target() < 0)) {
                live.put(setting.machine(), setting);
            }
        }
        return live;
    }

    /**
     * The switches this plan needs, and where each has to be.
     *
     * <p><b>The whole plan, not the braking horizon.</b> A route is granted once and then renewed, so
     * the switches are resolved right to the destination: a train should never haul up at a switch
     * its own route could have prepared an hour ago.
     *
     * <p><b>Decided by position, not by the plan's direction.</b> The road a switch has to hold is
     * whichever of its three roads the plan actually runs through, and that is read from where each
     * road ends ({@link PointMachineIndex#roadOnPlan}) - the plan is built from those same nodes, so
     * the right road lies on it and the other two do not. The previous rule compared the plan's
     * tangent with three directions measured from the switch block, with a forty-five degree cone
     * over roads that are six to twelve degrees apart: it could not distinguish them, and it picked
     * whichever the noise favoured. A machine told to hold that road drives the wrong points and
     * reports itself clear, which is exactly the failure the field run showed. A switch whose roads
     * none of them lie on the plan is not a switch this plan passes through, and is left alone
     * rather than refused.
     */
    private static List<Setting> settings(Level level, AutoPilot pilot) {
        if (level == null || pilot == null) {
            return List.of();
        }
        double from = pilot.along();
        List<Setting> out = new ArrayList<>();
        for (PointMachineIndex.Sample sample
                : PointMachineIndex.onPlan(level, pilot, from, from + pilot.remaining())) {
            if (!level.isLoaded(sample.pos())) {
                continue;
            }
            BlockEntity block = level.getBlockEntity(sample.pos());
            if (!(block instanceof PointMachineBlockEntity machine) || machine.isRemoved()) {
                continue;
            }
            BlockPos point = machine.switchPos();
            if (point == null) {
                continue;
            }
            int target = PointMachineIndex.roadOnPlan(level, point, pilot, sample.along());
            if (target < 0) {
                // <b>This plan does run over these points and could not say which road it takes.</b>
                // Two branches too nearly alike to separate, or a node that could not be read. The
                // machine's old lock is cleared - a lock held for the last plan is the panel saying
                // "this switch is working for right-hand road" while the route has no such opinion -
                // and the running check counts the turnout against the train, which is what stops it
                // at the switch instead of letting it take a branch nobody chose.
                if (PointMachineIndex.switchOnPlan(level, point, pilot)) {
                    out.add(new Setting(sample.pos(), -1, sample.along()));
                }
                continue;
            }
            out.add(new Setting(sample.pos(), target, sample.along()));
        }
        return List.copyOf(out);
    }

    /**
     * Tell every machine on the route which road to hold, as of where the train has got to.
     *
     * <p><b>One machine, one road, at a time.</b> A loop passes the same machine twice and can want
     * the points opposite ways each time; the settings list therefore holds both, and only the
     * passage the train has not reached yet may be applied. Applying the whole list in order - which
     * is what this used to do - left every repeated machine set for the last passage, so the train
     * arrived at the first one with the points thrown against it. The nearest unpassed passage is
     * the one that counts; a machine whose every passage is behind the train is left where it is,
     * because real points stay where they were last thrown.
     *
     * @param along where the train is on the plan, blocks
     */
    private static void apply(Level level, List<Setting> settings, double along) {
        for (Setting setting : next(settings, along).values()) {
            if (!level.isLoaded(setting.machine())) {
                continue;
            }
            BlockEntity block = level.getBlockEntity(setting.machine());
            if (block instanceof PointMachineBlockEntity machine && !machine.isRemoved()) {
                machine.setTarget(setting.target());
            }
        }
    }

    /**
     * How far past a passage the machine may still be driven for it, blocks.
     *
     * <p>The train is a rake, not a point: its centre reaching the passage is not the same as the
     * last car clearing it, and a machine switched under the wheels is a derailment in the model.
     * One block behind the centre is a car length's worth of margin on the shortest stock.
     */
    private static final double PASSED = 1.0;

    /** One line about the route table, for the probe command. */
    public static String summary(Level level) {
        Map<BlockPos, Held> holds = level == null ? null : HOLDS.get(level.dimension());
        if (holds == null || holds.isEmpty()) {
            return "no routes granted";
        }
        long now = level.getGameTime();
        holds.entrySet().removeIf(entry -> entry.getValue().until() <= now);
        return holds.size() + " route(s) granted";
    }

    /** Every held route's blocks, for the probe command; keyed by the seat that holds it. */
    public static Map<BlockPos, List<Integer>> held(Level level) {
        Map<BlockPos, Held> holds = level == null ? null : HOLDS.get(level.dimension());
        if (holds == null) {
            return Map.of();
        }
        Map<BlockPos, List<Integer>> out = new HashMap<>();
        for (Map.Entry<BlockPos, Held> entry : holds.entrySet()) {
            out.put(entry.getKey(), BlockNetwork.sectionsOf(level, entry.getValue().path()));
        }
        return out;
    }

    /**
     * Every held route's switch settings, for the probe command; keyed by the seat that holds it.
     *
     * <p><b>The list is the thing to look at when a train takes the wrong road.</b> A switch that is
     * missing from it was never driven - not "driven wrongly" - and the difference decides whether
     * the fault is in the geometry or in who was loaded when the route was granted. It is also the
     * only view of {@code -1} settings, which are a turnout the route crosses and cannot name: the
     * machine is told nothing and the running check stops the train there.
     */
    public static Map<BlockPos, List<Setting>> points(Level level) {
        Map<BlockPos, Held> holds = level == null ? null : HOLDS.get(level.dimension());
        if (holds == null) {
            return Map.of();
        }
        long now = level.getGameTime();
        holds.entrySet().removeIf(entry -> entry.getValue().until() <= now);
        Map<BlockPos, List<Setting>> out = new HashMap<>();
        for (Map.Entry<BlockPos, Held> entry : holds.entrySet()) {
            out.put(entry.getKey(), entry.getValue().settings());
        }
        return out;
    }
}
