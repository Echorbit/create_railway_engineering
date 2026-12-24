package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.block.PointMachineBlock;
import com.echorbit.railwayengineering.logic.BogeyIndex;
import com.echorbit.railwayengineering.logic.GogglePanel;
import com.echorbit.railwayengineering.logic.RailwaysBridge;
import com.echorbit.railwayengineering.logic.SimuRailBridge;
import com.echorbit.railwayengineering.logic.rail.PointMachineIndex;
import com.echorbit.railwayengineering.logic.rail.Turnouts;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The trackside half of automatic working: hold a switch in the road a route asked for, and say
 * whether the rails agree.
 *
 * <p><b>What it can and cannot do.</b> It cannot stop a player throwing the points - the game has no
 * lock for that. It can put them back, every few ticks, for as long as it is told to; and it can
 * report, in its lamp and in the window of numbers a passing train asks for, that the switch is not
 * where it should be. Together those are a soft lock, and a soft lock plus a train that checks the
 * indication before it commits is the strongest thing this game permits. See
 * {@link PointMachineBlock} for why the redstone route is not used.
 *
 * <p><b>Binding is by position, not by id.</b> A switch's edge point has an id, but the id lives on
 * the track graph and only after the switch has been initialised; the block position is there the
 * moment the block is placed and survives a save. A machine that finds no switch keeps looking once
 * a second, because the usual order is "place the box, then lay the points" and a box that gave up
 * on the first look would be a box that has to be broken and replaced.
 *
 * <p><b>The road is asked for in one of three names</b>, not "straight or the other one": a route
 * through a trailing turnout needs a particular side, and a machine that picked whichever reverse
 * road happened to exist could set the train onto the wrong branch without ever reporting a fault.
 */
public class PointMachineBlockEntity extends BlockEntity implements IHaveGoggleInformation {

    private static final String TAG_SWITCH = "switchPos";
    private static final String TAG_EXPLICIT = "switchChosen";
    private static final String TAG_TARGET = "target";
    private static final String TAG_SHOWN = "shown";
    private static final String TAG_SHOWN_AT = "shownAt";
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    /**
     * A road value no look has produced yet, kept apart from {@link #TARGET_NONE}.
     *
     * <p>Both are numbers no switch has, and they answer different questions: one is "what have I
     * seen on the points", the other "what have I been told to hold". A machine that started out
     * believing it had seen the straight road would report the first road it saw as a change.
     */
    private static final int NEVER_SEEN = -2;

    /** How long a machine keeps quiet about the same fault, in ticks: five seconds. */
    private static final int TOLD_AGAIN = 100;

    /**
     * How far from the machine a switch may stand and still be adopted, in blocks.
     *
     * <p>Eight rather than four. A machine is placed by eye, from a player's viewpoint, beside the
     * points - and the points are the plate lying <i>on the sleepers</i>, half a block lower and
     * often a few blocks along the track from where the box fits. Four blocks measured from the box
     * to the switch block, straight through the air, is a reach that a correctly placed machine
     * misses by one block and a player cannot see the reason for. The nearest switch wins, so a
     * generous reach cannot make a machine drive the wrong points unless there is another switch
     * closer than the one the player meant - which is the same switch they were looking at.
     */
    private static final double REACH = 8.0;

    /**
     * How far above or below the machine a switch may stand, in blocks.
     *
     * <p>Separate from {@link #REACH} because the two distances mean different things: along the
     * track a machine may be well away from its points and still be the right machine, but a switch
     * is never several storeys under the box that drives it.
     */
    private static final int REACH_UP = 3;

    /** Ticks between looks for the switch this machine drives. */
    private static final int LOOK_PERIOD = 20;

    /**
     * How near the throat a bogey has to stand for the points to count as under wheels, blocks.
     *
     * <p><b>A hard interlock, not a hint.</b> The route table already avoids rewriting a switch
     * while its own train's plan mileage is near the passage, but that is arithmetic on a plan and
     * a train can still be on the points for other reasons: a second train, a player-driven rake,
     * a plan whose mileage jumped when the graph was rebuilt, or the player's own cycle. Throwing
     * points under a bogey sends the leading car one way and the trailing car the other, and no
     * lamp or log afterwards can put the coupler back. Interlocking mods and the newer AI traffic
     * controllers both refuse to move points while occupied; this is the same rule, read from the
     * bogeys themselves rather than from any train's opinion of where it is.
     *
     * <p>Three and a half blocks horizontally is the length of the blades and a little of the
     * rails either side; 2.5 blocks vertically keeps a line passing overhead out of the question.
     */
    private static final double POINTS_CLEAR = 3.5;
    private static final double POINTS_CLEAR_Y = 2.5;

    /**
     * Ticks between reading the switch back and driving it again.
     *
     * <p>Four times a second is far quicker than a player can throw points and be somewhere else, and
     * slow enough that an idle machine costs one block lookup a quarter second. The reading is what
     * matters: the write only happens when the reading disagrees.
     */
    private static final int SERVE_PERIOD = 5;

    /** The road asked for: -1 nothing, 0 straight, 1 left, 2 right. */
    public static final int TARGET_NONE = -1;

    /** Where the switch this machine drives stands; null until one has been found. */
    private BlockPos switchPos;

    /**
     * Whether {@link #switchPos} was chosen by a player rather than found by the sweep.
     *
     * <p>A chosen switch is not held to {@link #REACH}. The reach exists to keep a blind sweep from
     * adopting a turnout the player was not looking at; it has no business overriding a player who
     * pointed at one and walked twenty blocks to put the box down. The switch still has to exist, and
     * it is still re-checked every second, so a chosen switch that is picked up is noticed and the
     * machine goes back to sweeping.
     */
    private boolean explicit;

    private int target = TARGET_NONE;

    /**
     * The road the points are in, as last worked out by {@link #serve}, or -1 when none is known.
     *
     * <p>Separate from {@link #target} because it answers a different question - where the points
     * are, not what this box has asked of them - and because the plate that draws it lives on the
     * client, which can only see what this box sends it. The request alone left an unclaimed turnout
     * looking unset while a train was crossing it.
     */
    private int shown = TARGET_NONE;

    /**
     * The far node of the road {@link #shown} was resolved from, or null.
     *
     * <p><b>The number alone cannot be drawn.</b> The plate and the panel both live on the client,
     * which enumerates the three roads again from its own graph and then reads slot {@code shown}.
     * Two enumerations of the same turnout agree in every normal case and disagree exactly when the
     * graph has been rebuilt under one of them - and then the plate points at one branch while the
     * panel names another, which reads as a sign that cannot be trusted rather than as the temporary
     * disagreement it is. Sending the node as well means both sides name the road by <i>which rails</i>
     * it is: the client finds that node among its own three and uses the slot it landed in.
     */
    private BlockPos shownAt;

    /**
     * The road last read off the points, and the switch it was read from.
     *
     * <p>Kept so that a set of points which moves without this machine writing to it can be named.
     * Not saved: a reloaded world has no "before", and a change across a save is not a change a
     * running train can be told apart from.
     */
    private int seenRoad = NEVER_SEEN;

    private BlockPos seenSwitch;

    /** Last tick at which a diagnostic about this switch was written; 0 for "not lately". */
    private long toldAt;

    private int timer;

    /** Why the last look found no turnout; {@link Turnouts.Why#FOUND} when it found one. */
    private Turnouts.Why lastWhy = Turnouts.Why.NONE;

    public PointMachineBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.POINT_MACHINE.get(), pos, state);
    }

    // ------------------------------------------------------------------- the switch

    /** The road the machine has been told to hold, or {@link #TARGET_NONE}. */
    public int target() {
        return target;
    }

    /** The road the points are in, or -1; what the plate and the goggles read, not what was asked. */
    public int shown() {
        return shown;
    }

    /**
     * The far node of the road {@link #shown} names, in block coordinates, or null.
     *
     * <p><b>Read instead of the number wherever a road has to be drawn or spelled.</b> The two
     * enumerations - this one on the server, the client's on its own graph - are the thing that can
     * disagree; the node is not. A client that finds this position among its three roads uses that
     * slot, and a client that cannot finds its graph unreadable and says so.
     */
    public BlockPos shownAt() {
        return shownAt;
    }

    /** The switch this machine drives; null when it has not found one. */
    public BlockPos switchPos() {
        return switchPos;
    }

    /** Whether this machine is bound to a switch at all. */
    public boolean bound() {
        return switchPos != null;
    }

    /**
     * Whether the switch it drives was pointed at by a player or copied with a blueprint, rather
     * than found by the sweep.
     *
     * <p>Carried to the diagnostics because it is the one field that explains a machine bound to a
     * switch eleven blocks away: a choice is exempt from the reach the sweep obeys, and nothing else
     * in the panel or the trace says so.
     */
    public boolean chosen() {
        return explicit;
    }

    /**
     * Take the switch the player chose with the item, before the block was ever placed.
     *
     * <p><b>No reach test, one existence test.</b> The choice is the strongest evidence there is
     * about which turnout was meant, so the distance rule is dropped here and only "is there a switch
     * there at all" is asked - a stale stack pointing at a switch that has since been removed must
     * not bind a machine to nothing.
     */
    /**
     * Take the turnout the player pointed at.
     *
     * <p>The position may be either one of this mod's throats or a SimuRail switch block, because
     * both are what a player sees on the track. A switch block is translated to its throat here: the
     * kind of block a player aimed at is a question about what is drawn on the rails, never about
     * which mod's object drives them.
     */
    public void adopt(BlockPos pos) {
        Level level = getLevel();
        if (level == null || level.isClientSide || pos == null) {
            return;
        }
        Turnouts.Seat seat = Turnouts.seat(level, pos);
        if (seat == null) {
            seat = Turnouts.nearest(level, pos, REACH, REACH_UP);
        }
        if (seat == null) {
            return;
        }
        BlockPos anchor = Turnouts.attach(level, worldPosition, seat);
        if (anchor == null) {
            return;
        }
        switchPos = anchor;
        explicit = true;
        setChanged();
        notifyClient();
        serve(level);
    }

    /**
     * Walk the target one step: nothing, straight, left, right, nothing.
     *
     * <p>Nothing first, because that is the state a freshly placed machine is in and the one a player
     * most often wants back: a box that has to be cycled four times to stop holding points is a box
     * that gets broken instead.
     */
    public int cycleTarget() {
        int next = nextRoad(target, roadCount());
        setTarget(next);
        return next;
    }

    /** Stop holding the points; returns the state now in force. */
    public int clearTarget() {
        setTarget(TARGET_NONE);
        return target;
    }

    /**
     * How many roads the throat this box drives has, at least {@link Turnouts#ROADS}.
     *
     * <p>The cycle used to stop at three because a turnout had three. A station throat has more, and
     * a machine that will not name the fourth road cannot be used to hold one: the player cycles
     * past it, or cannot reach it at all. Read live rather than remembered, because the throat can
     * gain a road when a platform is laid and must not need the box replaced.
     */
    private int roadCount() {
        Level level = getLevel();
        if (level == null || switchPos == null) {
            return Turnouts.ROADS;
        }
        int roads = Turnouts.exits(level, switchPos).size();
        return Math.max(Turnouts.ROADS, roads);
    }

    private static int nextRoad(int target, int roads) {
        if (target < 0) {
            return 0;
        }
        return target + 1 < roads ? target + 1 : TARGET_NONE;
    }

    public void setTarget(int next) {
        // <b>A latch is the road that was asked for, not the road count of this tick.</b> Clamping
        // the request against {@link #roadCount()} turned a transient graph rebuild into a silent
        // rewrite of the points: while the throat was being rebuilt its connections fell from four
        // to three for a tenth of a second, the route's own renewal wrote 3 again, `min(3-1, 3)`
        // stored 2, and the serve that followed threw the blades for the straight road - a for
        // four-road throat and five blocks before the train. The road count recovered, the route
        // wrote 3 back, and the record showed "road 2 -> 3" two blocks from a throat whose train
        // had already crossed it. A road this turnout does not have is refused by {@link #serve}
        // (the lamp goes to fault) and never turned into a different road behind the caller's
        // back. The player's cycle already stays inside {@link #roadCount()} by itself.
        int kept = next < 0 ? TARGET_NONE : next;
        if (kept == target) {
            return;
        }
        target = kept;
        setChanged();
        Level level = getLevel();
        if (level != null && !level.isClientSide) {
            // The window and the goggles read these; the lamp is written by the next serve.
            notifyClient();
            serve(level);
        }
    }

    /** The road, as a word, for the action bar. */
    public Component targetLine(int value) {
        return Component.translatable("create_railway_engineering.point_machine.set",
                roadComponent(value));
    }

    /**
     * The road as text: a direction for the first three, a number past them.
     *
     * <p><b>A station throat has more directions than there are words for.</b> "Straight, left,
     * right" names a turnout, and a throat where three platform roads meet one line has a fourth
     * road that is none of the three. Naming it "right" as well would put two different roads
     * behind one word on every panel; so past the third it is numbered, in the same order the plate
     * and the saved target use.
     */
    public static Component roadComponent(int road) {
        if (road < 0) {
            return Component.translatable("create_railway_engineering.point_machine.road.none");
        }
        if (road < 3) {
            return Component.translatable(roadKey(road));
        }
        return Component.translatable("create_railway_engineering.point_machine.road.nth",
                road + 1);
    }

    static String roadKey(int road) {
        return switch (road) {
            case 0 -> "create_railway_engineering.point_machine.road.straight";
            case 1 -> "create_railway_engineering.point_machine.road.left";
            case 2 -> "create_railway_engineering.point_machine.road.right";
            default -> "create_railway_engineering.point_machine.road.none";
        };
    }

    /** The same road as a bare word, for a log line the server console has to be readable in. */
    private static String roadName(int road) {
        return switch (road) {
            case 0 -> "straight";
            case 1 -> "left";
            case 2 -> "right";
            case -1 -> "none";
            default -> "road " + (road + 1);
        };
    }

    /**
     * Whether the points are standing in the road a route asked for.
     *
     * <p><b>Compared by position, not by direction.</b> This used to take the plan's tangent and ask
     * whether the switch's chosen exit pointed within forty-five degrees of it. Two separate things
     * were wrong with that. The roads of a real turnout are six to twelve degrees apart, so a
     * forty-five degree cone contains all three and cannot tell them apart at all - the comparison
     * was decided by which way the measurement noise happened to lean. And the angle it measured was
     * from the switch's own block (four blocks off its own rails) to a node read as a floored
     * corner, which produced more noise than the roads have signal.
     *
     * <p>Nothing here needs to know which way anything points: a road has an index, the switch
     * reports the index it is standing in, and the answer is whether the two are the same number. It
     * cannot flip within two blocks, and it cannot be right about the wrong turnout, because the
     * caller decided which road belongs to the plan from the roads' own end positions.
     *
     * <p>A switch whose position cannot be read counts as closed: "cannot tell" is not a reason to
     * let a train through. A machine that is not beside a switch it can speak for answers open - a
     * switch across the map is not this train's problem.
     */
    public boolean holds(int road) {
        Level level = getLevel();
        if (level == null || level.isClientSide || switchPos == null || !near(switchPos)) {
            return true;
        }
        // <b>The points of ours are the actuator, so this is the whole test.</b> A road asked for is
        // the road a train takes: {@code TurnoutPoint.pick} answers the selector with the node that
        // road leads to, and there is no blade position standing next to that answer to disagree
        // with it. Asking SimuRail's switch what it is lying in - which is what this used to do -
        // reads a switch nothing writes to any more, so its answer is "none" for ever and every
        // train was held in front of a turnout that was set exactly right. Neither the switch
        // block's {@code active} flag nor its state enters into it now.
        if (!Turnouts.present(level, switchPos)) {
            return true;
        }
        // <b>"Nothing asked for" is the stem, not a failure.</b> With no demand the wrapper has no
        // answer to give and the question falls through to Create, which takes the straightest edge
        // leaving the throat - on a turnout, the stem. A plan that named no road here is therefore
        // answered, not refused.
        if (road < 0) {
            return true;
        }
        int demanded = Turnouts.read(level, switchPos);
        if (demanded < 0) {
            demanded = Turnouts.STRAIGHT;
        }
        return demanded == road;
    }

    // ------------------------------------------------------------------- the loop

    @Override
    public void onLoad() {
        super.onLoad();
        Level level = getLevel();
        if (level != null && !level.isClientSide) {
            PointMachineIndex.add(level, this);
        }
    }

    @Override
    public void setRemoved() {
        Level level = getLevel();
        if (level != null && !level.isClientSide) {
            PointMachineIndex.remove(level, worldPosition);
            // <b>An unloaded box is not a broken box.</b> This hook runs for both, and taking the
            // points off here meant that every chunk unload - walking away, respawning, a train
            // running out of the entity-ticking radius - deleted the turnout's points and its
            // request from the graph. The machine was still standing there; the next look puts the
            // points back only if the chunk is ticking again, and until then the throat reads
            // "no point, no road": the goggles say 未锁定, the controller counts it unmanned, and a
            // train arriving in that window is answered by Create's own default. The block state is
            // what tells the two cases apart - on an unload it is still this mod's block; on a break
            // it has already been replaced.
            BlockState state = getBlockState();
            if (!(state.getBlock() instanceof PointMachineBlock)) {
                // The points belong to this box: a throat with points but no machine would still
                // answer the plan as a turnout that nobody drives, which reads as a permanent signal
                // failure on the panel forever. Taken away per machine, so a copied box sharing the
                // throat keeps its.
                Turnouts.detach(level, switchPos, worldPosition);
            }
        }
        super.setRemoved();
    }

    public void tick() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        timer++;
        // Offset by one so the first tick after loading a world is a look: a machine that has just
        // been placed should light up as soon as it is placed, not up to a second later.
        if (timer % LOOK_PERIOD == 1) {
            bind(level);
        }
        if (timer % SERVE_PERIOD == 0) {
            // Say where we are again. A machine is registered from `onLoad`, and that hook can be
            // called before the block entity has a level - the answer there is a silent return, and
            // a machine that missed it stays invisible to every train for the rest of the session:
            // the plan drives no points, the train takes whichever road they were left in, and the
            // only evidence is a route that reports no machines at all.
            PointMachineIndex.reassert(level, this);
            serve(level);
        }
    }

    /**
     * Find the turnout this machine stands beside, and keep its points on the graph.
     *
     * <p><b>Binding is by throat, and the bind is repeated, not remembered.</b> A turnout is a node of
     * Create's track graph, and this mod's points on it are objects that live in that graph's save;
     * a machine remembers only which node it drives. Laying or cutting track anywhere, or a
     * physicalised sub-level moving, makes Create rebuild the graph, and the points come back with it
     * - there is no flag to revive and no orientation to repair, so the whole of "look again every
     * second" is the idempotent {@link Turnouts#attach} call below. If a save was written before the
     * points existed, the next look puts them back.
     *
     * <p><b>A machine copied with a blueprint is re-aimed, not trusted.</b> The copy arrives holding
     * the original's throat, which is a real turnout - on the other side of the map. The reach test
     * exists for that case: a throat further away than the box's reach is dropped and the sweep below
     * looks for the one the copy was actually placed next to.
     */
    private void bind(Level level) {
        if (switchPos != null && (explicit || near(switchPos))) {
            // <b>The remembered throat is kept unless it has physically gone.</b> This used to be
            // gated on {@code Turnouts.present}, which answers from the points this mod attached -
            // and a point lives on one graph, disappears while a rebuild is half-done, and is not
            // there at all for a save written before this feature existed. So a rebuild could cost
            // the machine its binding for a tick, and a sweep that then saw two candidates cost it
            // for good: the plate said "no throat", the controller counted the turnout as unmanned,
            // and the train stopped at the approach to points that were standing right there. The
            // node is the same turnout from the graph's side; ask it, and put the points back on.
            Turnouts.Seat seat = Turnouts.seat(level, switchPos);
            if (seat == null) {
                seat = Turnouts.anchorSeat(level, switchPos);
            }
            if (seat != null) {
                Turnouts.attach(level, worldPosition, seat);
                lastWhy = Turnouts.Why.FOUND;
                // <b>A throat that has stopped reading as a turnout is said out loud, not
                // dropped.</b> Dropping it would leave the machine with no throat, which every
                // panel and every route reads as "nobody is driving these points" - and the train
                // stops. What is missing is the graph's enumeration of the roads, which a rebuild
                // can take away for a tick; the line says which.
                if (!Turnouts.healthy(level, switchPos)) {
                    Turnouts.complain(level, worldPosition,
                            "the throat reads as " + Turnouts.explain(level, switchPos)
                                    + "; the points this box holds still steer by node");
                }
                if (explicit && !near(switchPos) && local(level, switchPos) != null) {
                    // A chosen throat out of reach loses to a turnout standing beside the box: that
                    // is what a mis-aimed click and a copied machine both look like.
                    switchPos = local(level, switchPos);
                    explicit = false;
                    setChanged();
                    notifyClient();
                    serve(level);
                }
                return;
            }
        }
        switchPos = null;
        explicit = false;
        Turnouts.Sweep sweep = Turnouts.sweep(level, worldPosition, REACH, REACH_UP);
        lastWhy = sweep.why();
        if (sweep.seat() == null) {
            // The three refusals need three different actions from the player, so the box says which
            // one it hit. Silent here is what made a machine standing beside a real turnout look
            // exactly like a machine that had never been given one.
            Turnouts.complain(level, worldPosition, switch (sweep.why()) {
                case AMBIGUOUS -> "two turnouts are equally near, so this box cannot tell which one"
                        + " it stands beside; move it so one is clearly closer";
                case CROSSING -> "the nearest node has more than eight roads on it, which one box"
                        + " cannot name";
                default -> "no split with three roads or more within " + (int) REACH + " blocks";
            });
            setChanged();
            notifyClient();
            return;
        }
        BlockPos anchor = Turnouts.attach(level, worldPosition, sweep.seat());
        if (anchor == null) {
            Turnouts.complain(level, worldPosition,
                    "the throat at " + anchorOf(sweep).toShortString()
                            + " no longer has three roads or more");
            setChanged();
            notifyClient();
            return;
        }
        switchPos = anchor;
        lastWhy = Turnouts.Why.FOUND;
        setChanged();
        notifyClient();
    }

    /**
     * Look for a turnout now, and say what happened - the line a player reads as the box lands.
     *
     * <p><b>Always a line.</b> A machine placed where no turnout is in reach used to answer with
     * nothing at all: the item was spent, the box was dark, and the only way to find out why was to
     * open the log. The three refusals are different faults with different fixes, so they are three
     * different sentences, and "bound" names the throat so the player can see which split it took.
     */
    public Component placedReport() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return Component.empty();
        }
        bind(level);
        if (switchPos != null) {
            return Component.translatable("create_railway_engineering.point_machine.bound.at",
                    switchPos.getX(), switchPos.getY(), switchPos.getZ());
        }
        String key = switch (lastWhy) {
            case AMBIGUOUS -> "create_railway_engineering.point_machine.lost.ambiguous";
            case CROSSING -> "create_railway_engineering.point_machine.lost.crossing";
            default -> "create_railway_engineering.point_machine.lost.none";
        };
        return Component.translatable(key, (int) REACH);
    }

    /** The throat of a sweep as a block position, for a complaint that names it. */
    private static BlockPos anchorOf(Turnouts.Sweep sweep) {
        BlockPos at = Turnouts.anchorOf(sweep.seat());
        return at == null ? BlockPos.ZERO : at;
    }

    /** The nearest throat to this machine, ignoring the one already bound. */
    private BlockPos local(Level level, BlockPos except) {
        Turnouts.Seat seat = Turnouts.nearest(level, worldPosition, REACH, REACH_UP);
        if (seat == null) {
            return null;
        }
        BlockPos anchor = Turnouts.anchorOf(seat);
        return anchor.equals(except) ? null : anchor;
    }

    /** Whether a turnout at this position is within this machine's reach, at all three axes. */
    private boolean near(BlockPos pos) {
        double dx = pos.getX() - worldPosition.getX();
        double dz = pos.getZ() - worldPosition.getZ();
        if (Math.sqrt(dx * dx + dz * dz) > REACH) {
            return false;
        }
        return Math.abs(pos.getY() - worldPosition.getY()) <= REACH_UP;
    }

    /**
     * Read the switch, drive it where it should be, read it again, and show the answer.
     *
     * <p><b>Read first, write only on a disagreement.</b> A machine that wrote its target every
     * quarter second would be calling {@code validateState()} on a switch a train is sitting on for
     * no reason; a switch already in position is left alone. The write is not believed either: the
     * position is read back, because SimuRail corrects a state whose exit does not exist rather than
     * refusing it.
     */
    private void serve(Level level) {
        // <b>This mod's own points are what a machine serves.</b> A turnout is a node of the track
        // graph; the block beside it is a box with a lamp. SimuRail's switch block may also be there
        // - most layouts laid before this turnout existed have one - and where it is, its state is
        // kept in step below so its own overlay does not contradict this mod's plate. Its absence is
        // not a fault: the plate on the sleepers is drawn by this mod either way, and the road a
        // train takes is decided by {@code TurnoutPoint}, not by that block.
        if (switchPos == null) {
            setLamp(level, target == TARGET_NONE ? PointMachineBlock.LAMP_OFF
                    : PointMachineBlock.LAMP_FAULT);
            return;
        }
        // <b>Points lost are put back here, not merely reported.</b> Reading a turnout went through
        // the points this mod attached, so a machine whose points had been dropped - a rebuild that
        // could not place them, an older save, a chunk that unloaded before the check above existed -
        // read "no point" as "no turnout" and refused to write the road. Nothing then re-created the
        // points, because the only code that attaches them was the once-a-second look, which had the
        // same blind spot: the machine went dark permanently over rails that were standing right
        // there. The node alone is enough to attach with, so the same fix as the look applies here.
        Turnouts.Seat seat = Turnouts.seat(level, switchPos);
        if (seat == null) {
            seat = Turnouts.anchorSeat(level, switchPos);
            if (seat != null) {
                Turnouts.attach(level, worldPosition, seat);
            }
        }
        if (seat == null) {
            setLamp(level, target == TARGET_NONE ? PointMachineBlock.LAMP_OFF
                    : PointMachineBlock.LAMP_FAULT);
            return;
        }
        // <b>What the plate on the sleepers is told.</b> The road the points are in is worked out
        // here, on the server, and carried to the client in this box's own update packet - the one
        // channel both sides already agree on. It has to be this way round: the crossing that makes
        // the points take a road happens inside the game's own movement code, on the server, and a
        // client that worked the answer out for itself would need the same crossing to have happened
        // on its side, which it never does.
        int shown = Turnouts.position(level, switchPos);
        BlockPos shownAt = Turnouts.positionAt(level, switchPos);
        if (shown != this.shown || !java.util.Objects.equals(shownAt, this.shownAt)) {
            this.shown = shown;
            this.shownAt = shownAt;
            setChanged();
            notifyClient();
        }
        // A switch out of reach is forgotten rather than merely skipped: the look that follows picks
        // the one this machine actually stands beside.
        if (!explicit && !near(switchPos)) {
            switchPos = null;
            setChanged();
            notifyClient();
            setLamp(level, target == TARGET_NONE ? PointMachineBlock.LAMP_OFF
                    : PointMachineBlock.LAMP_FAULT);
            return;
        }
        if (target == TARGET_NONE) {
            // <b>Nothing asked for is not nothing to show.</b> The lamp is the driver's indication of
            // the points, and an unclaimed turnout still stands in a road - the one the last train
            // through here was given. Extinguishing the lamp for it said "no indication" over points
            // that were in a perfectly good position; the plate beside it then drew a crossed "no
            // road" as well, and the two together read as a turnout that had failed. Off now means
            // only what it says: this box knows of no road, and no train has been through since the
            // world was loaded.
            setLamp(level, shown >= 0 ? PointMachineBlock.LAMP_CLEAR : PointMachineBlock.LAMP_OFF);
            return;
        }
        // <b>A switch has one driver.</b> Two boxes bound to the same points - one copied by a
        // blueprint, one pointed at a turnout from further off - each hold their own latched road and
        // each write it on their own timer. The points then flip every few ticks, and a train
        // straddling them has one bogey sent down each road: the rake is pulled apart at the coupler,
        // and neither box can see anything wrong. The nearest box owns the points; a box that is not
        // the owner gives up its latch rather than argue over somebody else's rails.
        if (PointMachineIndex.owner(level, switchPos, this) != this) {
            if (target != TARGET_NONE) {
                target = TARGET_NONE;
                setChanged();
                notifyClient();
            }
            setLamp(level, PointMachineBlock.LAMP_FAULT);
            return;
        }
        // <b>This box is the actuator, so it is also the writer.</b> The latch is a request; the
        // demand on the throat's points is what actually decides which road a train is given. These
        // are two different fields, and writing only the first one looks completely healthy from
        // inside the box - target set, owner correct, lamp clear - while every train is still offered
        // the road the points were left in. That is what the record showed at the start of a run:
        // {@code target=1 actual=-1 agrees=no} and {@code HELD hold=POINTS} with the train still at
        // its origin, because {@code holds} compared the plan's road against a demand nobody had
        // ever written.
        int demanded = Turnouts.read(level, switchPos);
        if (demanded != target) {
            // <b>Points under wheels are not thrown.</b> Wait for the last bogey to clear the
            // blades, keeping the old demand alive meanwhile so a train already crossing is not
            // answered by a lapsed lease. The fault lamp says the ask and the rails disagree; it
            // clears by itself on the first serve after the points are free. One line every ten
            // seconds per box, through the same throttled complaint as every other refusal.
            if (wheelsOnPoints(level)) {
                Turnouts.keep(level, switchPos);
                Turnouts.complain(level, worldPosition,
                        "points are under wheels; holding road " + demanded
                                + " until they clear (asked " + target + ")");
                setLamp(level, PointMachineBlock.LAMP_FAULT);
                return;
            }
            // Refused rather than fudged: a road this turnout has not got is a fault to report, not
            // something to approximate with the nearest branch.
            if (!Turnouts.set(level, switchPos, target)) {
                setLamp(level, PointMachineBlock.LAMP_FAULT);
                return;
            }
            demanded = Turnouts.read(level, switchPos);
        } else {
            // <b>Already right is not the same as still asked for.</b> The road read back comes from
            // whichever graph holds the points, and that is not always the graph a train is running
            // in - so this box can see its own request standing and never write it again, while the
            // copy the selector reads in the train's graph lapses after two seconds. The run of
            // 17:03 is what that looks like: `via demand -> -48,-48,110` four times, one tick of
            // `via no-point`, and the train on the straight road at a throat whose panel was right.
            // Keeping the request alive costs a map write and dirties nothing.
            Turnouts.keep(level, switchPos);
        }
        // <b>A switch from Steam 'n' Rails is a second writer, not a display.</b> Its automatic mode
        // turns the blades to follow whichever exit the last train took, every ten ticks, so
        // pointing it at the road this route asked for is not a courtesy - it is the only way the
        // answer the plan was granted stays the answer the blades give. The hold in
        // TrackSwitchMixin keeps it there; this write is what puts it on the right road to begin
        // with, and a switch a player has locked is read back as still on the other road rather
        // than worked around.
        RailwaysBridge.mirror(level, switchPos, target);
        // A courtesy to the other mod: where this throat also carries a SimuRail switch, put its
        // state in the same road so its own overlay does not point at the other branch. Its refusal
        // changes nothing about where a train goes, which is why no lamp waits on it.
        int mirrored = SimuRailBridge.readSwitchState(level, switchPos);
        if (mirrored >= 0 && mirrored != target && SimuRailBridge.switchActive(level, switchPos)
                && SimuRailBridge.switchHasExit(level, switchPos, target)) {
            SimuRailBridge.setSwitchPosition(level, switchPos, target);
        }
        setLamp(level, demanded == target ? PointMachineBlock.LAMP_CLEAR
                : PointMachineBlock.LAMP_FAULT);
    }

    /** Whether any physical bogey is standing on the throat's points right now. */
    private boolean wheelsOnPoints(Level level) {
        if (level == null || switchPos == null) {
            return false;
        }
        double cx = switchPos.getX() + 0.5;
        double cy = switchPos.getY() + 0.5;
        double cz = switchPos.getZ() + 0.5;
        double clear2 = POINTS_CLEAR * POINTS_CLEAR;
        for (BogeyIndex.Hit hit : BogeyIndex.hits(level)) {
            if (Math.abs(hit.y() - cy) > POINTS_CLEAR_Y) {
                continue;
            }
            double dx = hit.x() - cx;
            double dz = hit.z() - cz;
            if (dx * dx + dz * dz <= clear2) {
                return true;
            }
        }
        return false;
    }

    /** Whether this switch has the named road, as {@code yes}/{@code no}, for a diagnostic line. */
    private String laid(Level level, int road) {
        return SimuRailBridge.switchHasExit(level, switchPos, road) ? "yes" : "no";
    }

    /**
     * Write the indication into the blockstate, only when it changes.
     *
     * <p>Read from the level rather than from a field of this block entity: the blockstate is what
     * the model draws, it survives a save, and a cached copy would start out disagreeing with what a
     * reloaded world shows. The comparison is what keeps a machine that is already right from
     * touching its own block four times a second.
     */
    private void setLamp(Level level, int want) {
        BlockState state = level.getBlockState(worldPosition);
        if (!(state.getBlock() instanceof PointMachineBlock)) {
            return;
        }
        if (state.getValue(PointMachineBlock.LAMP) == want) {
            return;
        }
        // A display, and only a display: UPDATE_ALL would ask every neighbour to re-examine a block
        // whose shape has not moved.
        level.setBlock(worldPosition, state.setValue(PointMachineBlock.LAMP, want),
                Block.UPDATE_CLIENTS);
    }

    // ---------------------------------------------------------------- the goggle panel

    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        if (!(getBlockState().getBlock() instanceof PointMachineBlock)) {
            return false;
        }
        tooltip.add(GogglePanel.row(Component.translatable(
                "create_railway_engineering.goggles.point_machine.title")));
        tooltip.add(GogglePanel.row(Component.translatable(
                        "create_railway_engineering.goggles.point_machine.target",
                        roadComponent(target))
                .withStyle(target == TARGET_NONE ? ChatFormatting.DARK_GRAY : ChatFormatting.RESET)));
        tooltip.add(GogglePanel.row(actualRow()));
        tooltip.add(GogglePanel.row(switchRow()));
        Component foreign = foreignRow();
        if (foreign != null) {
            tooltip.add(GogglePanel.row(foreign));
        }
        return true;
    }

    /**
     * The Steam 'n' Rails switch on this throat, when there is one.
     *
     * <p><b>A row of its own, because it is a second writer.</b> That switch does not share this
     * mod's points: it keeps its own three states and, left alone, turns itself to follow the last
     * train through. The row is the only place a driver can see that the block beside the sleepers
     * agrees - or that a player has locked it and it does not.
     */
    private Component foreignRow() {
        Level level = getLevel();
        if (switchPos == null || level == null || !RailwaysBridge.present()) {
            return null;
        }
        Turnouts.Seat seat = Turnouts.seat(level, switchPos);
        String name = RailwaysBridge.stateName(seat);
        if (name == null) {
            return null;
        }
        String key = switch (name) {
            case "NORMAL" -> "create_railway_engineering.point_machine.road.straight";
            case "REVERSE_LEFT" -> "create_railway_engineering.point_machine.road.left";
            case "REVERSE_RIGHT" -> "create_railway_engineering.point_machine.road.right";
            // Attached but not answering yet, or a version whose state moved: say "no road"
            // rather than invent one, exactly as the row above does for this mod's own points.
            default -> "create_railway_engineering.point_machine.road.none";
        };
        return Component.translatable("create_railway_engineering.goggles.point_machine.foreign",
                Component.translatable(key)).withStyle(ChatFormatting.DARK_GRAY);
    }

    /** What the switch is actually on, or why there is nothing to report. */
    private Component actualRow() {
        Level level = getLevel();
        if (switchPos == null || level == null) {
            return Component.translatable(
                    "create_railway_engineering.goggles.point_machine.unbound")
                    .withStyle(ChatFormatting.DARK_GRAY);
        }
        // <b>Read from this mod's own points.</b> They are the actuator: what they are asked for is
        // what a train will be sent along, so that is the honest answer to "what is it on". Reading
        // SimuRail's switch instead reported "none" for ever on every turnout that has no switch
        // block of its own, and "none" on the ones that do, because nothing writes to them any more.
        //
        // <b>And "where the points are" outlives "what was asked".</b> A turnout no route has claimed
        // has no request, but it is not unset: a train crossing it is given one of its roads, and the
        // points are in that road afterwards. The line is the driver's indication, so it follows the
        // position; the row above it follows the request. Two rows, because they are two facts.
        int actual = shown;
        // <b>Named by the rails, not by the number alone.</b> The same reason the plate is aimed by
        // {@link #shownAt}: this panel is drawn from the client's copy of the graph, and a number
        // resolved on the server's copy names a different branch only while one side is being
        // rebuilt - which is precisely when a driver is standing beside the points reading it.
        if (shownAt != null && switchPos != null) {
            try {
                List<Turnouts.Exit> roads = Turnouts.exits(level, switchPos);
                for (int i = 0; i < roads.size(); i++) {
                    Turnouts.Exit exit = roads.get(i);
                    if (exit != null && shownAt.equals(Turnouts.blockOf(exit.node()))) {
                        actual = i;
                        break;
                    }
                }
            } catch (RuntimeException rebuilding) {
                // Keep the number: an enumeration that cannot answer is not an answer of "no road".
            }
        }
        String key = switch (actual) {
            case 0 -> "create_railway_engineering.point_machine.road.straight";
            case 1 -> "create_railway_engineering.point_machine.road.left";
            case 2 -> "create_railway_engineering.point_machine.road.right";
            // A turnout nobody has asked for a road reads -1, which is a state and not a failure:
            // the points are wherever they were last left, and calling that "unreadable" sent the
            // reader looking for a fault in the graph that is not there.
            case -1 -> "create_railway_engineering.point_machine.road.none";
            default -> "create_railway_engineering.goggles.point_machine.unknown";
        };
        return Component.translatable("create_railway_engineering.goggles.point_machine.actual",
                Component.translatable(key));
    }

    private Component switchRow() {
        // <b>The throat, or the reason there is none.</b> A turnout is a node of the track graph -
        // the sleeper where the rails part - so the line names that position rather than a block of
        // this mod, which is what the old wording sent players looking for. When there is none, the
        // three refusals are three different faults and are said differently; "no switch" on its own
        // read as "this mod is broken" when the answer was "there is no split within eight blocks".
        if (switchPos == null) {
            String key = switch (lastWhy) {
                case AMBIGUOUS -> "create_railway_engineering.goggles.point_machine.lost.ambiguous";
                case CROSSING -> "create_railway_engineering.goggles.point_machine.lost.crossing";
                default -> "create_railway_engineering.goggles.point_machine.lost";
            };
            return Component.translatable(key).withStyle(ChatFormatting.DARK_GRAY);
        }
        return Component.translatable("create_railway_engineering.goggles.point_machine.switch",
                        switchPos.getX(), switchPos.getY(), switchPos.getZ())
                .withStyle(ChatFormatting.DARK_GRAY);
    }

    // ------------------------------------------------------------------ persistence

    /**
     * Hand the machine's own copy to the client, which is the only place the goggle panel is drawn.
     *
     * <p><b>A plain block entity sends nothing.</b> The default update tag is empty, so every field
     * this class keeps - the road asked for, the switch it drives - existed only on the server. The
     * panel was therefore always reading a fresh block entity's nulls: a machine that had just
     * reported "bound" in chat went on saying "no track switch bound" and "no switch within eight
     * blocks" for the rest of its life, which reads as a machine that does not work.
     *
     * <p>The full save rather than a chosen subset: the three fields travel together, they are
     * twenty bytes, and a hand-picked tag is one more list to keep in step with the saves.
     */
    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    /**
     * Tell watching clients that the fields above changed.
     *
     * <p><b>The blockstate is passed in twice on purpose.</b> It has not moved: what changed is
     * which switch this box drives, and that lives in the block entity. The call still reaches the
     * client through the update packet, and a caller that only re-sent the blockstate would leave
     * the panel a second behind the lamp. The update packet's contents come from
     * {@link #getUpdateTag}, which is why that override is not optional.
     */
    private void notifyClient() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        BlockState state = getBlockState();
        level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt(TAG_TARGET, target);
        tag.putInt(TAG_SHOWN, shown);
        if (shownAt != null) {
            tag.putLong(TAG_SHOWN_AT, shownAt.asLong());
        }
        tag.putBoolean(TAG_EXPLICIT, explicit);
        if (switchPos != null) {
            tag.putLong(TAG_SWITCH, switchPos.asLong());
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        target = tag.contains(TAG_TARGET) ? tag.getInt(TAG_TARGET) : TARGET_NONE;
        shown = tag.contains(TAG_SHOWN) ? tag.getInt(TAG_SHOWN) : TARGET_NONE;
        shownAt = tag.contains(TAG_SHOWN_AT) ? BlockPos.of(tag.getLong(TAG_SHOWN_AT)) : null;
        switchPos = tag.contains(TAG_SWITCH) ? BlockPos.of(tag.getLong(TAG_SWITCH)) : null;
        explicit = tag.getBoolean(TAG_EXPLICIT);
    }
}
