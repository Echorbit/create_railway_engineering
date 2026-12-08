package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.block.PointMachineBlock;
import com.echorbit.railwayengineering.logic.GogglePanel;
import com.echorbit.railwayengineering.logic.SimuRailBridge;
import com.echorbit.railwayengineering.logic.rail.PointMachineIndex;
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

    public PointMachineBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.POINT_MACHINE.get(), pos, state);
    }

    // ------------------------------------------------------------------- the switch

    /** The road the machine has been told to hold, or {@link #TARGET_NONE}. */
    public int target() {
        return target;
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
    public void adopt(BlockPos pos) {
        Level level = getLevel();
        if (level == null || level.isClientSide || pos == null) {
            return;
        }
        if (!SimuRailBridge.isSwitchAt(level, pos)) {
            return;
        }
        switchPos = pos.immutable();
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
        int next = nextRoad(target);
        setTarget(next);
        return next;
    }

    /** Stop holding the points; returns the state now in force. */
    public int clearTarget() {
        setTarget(TARGET_NONE);
        return target;
    }

    private static int nextRoad(int target) {
        return switch (target) {
            case TARGET_NONE -> 0;
            case 0 -> 1;
            case 1 -> 2;
            default -> TARGET_NONE;
        };
    }

    public void setTarget(int next) {
        int kept = next < 0 ? TARGET_NONE : Math.min(2, next);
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
                Component.translatable(roadKey(value)));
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
            default -> "none";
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
        if (!SimuRailBridge.isSwitchAt(level, switchPos)) {
            return true;
        }
        if (road < 0) {
            return false;
        }
        // Points that take no part in a train's choice of road are not holding anything: the latch
        // may say the right road, but the train will not be sent along it.
        if (!SimuRailBridge.switchActive(level, switchPos)) {
            return false;
        }
        return SimuRailBridge.readSwitchState(level, switchPos) == road;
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
            if (repairOnce(level)) {
                serve(level);
            }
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
     * Bring the switch this machine stands beside back into road selection, as often as it takes.
     *
     * <p><b>Every look, not once per binding.</b> Being switched off is not a fact about how the
     * turnout was laid - it is what Create does to every edge point whenever it rebuilds the track
     * graph, and a world with a train running in it rebuilds that graph whenever track is laid or a
     * sub-level moves. A machine that repaired once and then marked the switch as already dealt with
     * watched it go inert again a second later and never looked back: the route then refused the
     * line for good and the train stood at the points with the lamp reporting a fault the box had
     * already fixed once. A look a second is the right pace for something Create repeats.
     *
     * <p>Bound here rather than in the route layer because the repair belongs to the machine beside
     * the points: it has the block, it knows which switch it is bound to, and it is already waking
     * once a second to look at both.
     */
    private boolean repairOnce(Level level) {
        if (switchPos == null) {
            return false;
        }
        // <b>Never while a route is using these names.</b> The repair turns the node pair round, and
        // the three roads' exits are then resolved from the other end: left and right swap. A route
        // holding "right-hand road" against the old meaning would, after the repair, be holding the
        // other physical road - and a train crossing at that moment would put its leading car down
        // one and its trailing car down the other. The latch is what says a route has a road here,
        // and it is kept rather than dropped precisely so that this question stays answerable.
        boolean idle = target == TARGET_NONE;
        if (!SimuRailBridge.reviveSwitch(level, switchPos, idle)) {
            return false;
        }
        notifyClient();
        return true;
    }

    /**
     * Find the switch to drive, or notice that the one we had has gone.
     *
     * <p>Looked for again after a break as well: laying or cutting track rebuilds the graph and the
     * switch block survives that, but a player who picks up the points and puts them back one block
     * over has left this machine pointing at air. A second's delay in finding them again is the
     * point of looking on a timer rather than on every tick.
     */
    private void bind(Level level) {
        // <b>A chosen switch out of reach is re-aimed, not kept.</b> The choice survives the reach
        // test on purpose - a player may point at a turnout twenty blocks up the line and walk the
        // box to it - but it must not survive a real turnout standing beside the box. That is what a
        // mis-aimed click and a box copied by blueprint both look like: a switch position eleven
        // blocks away, still reported "bound", and the turnout one block from the machine driven by
        // nobody. The train then meets a turnout on its plan that no machine claims while a machine
        // two blocks away drives the last one. A local switch is the stronger evidence about what
        // this box was put down next to, so it wins and the choice is spent.
        if (switchPos != null && explicit && !near(switchPos)) {
            BlockPos local = findSwitch(level);
            if (local != null && !local.equals(switchPos)) {
                switchPos = local.immutable();
                explicit = false;
                setChanged();
                notifyClient();
                serve(level);
                return;
            }
        }
        // The stored switch has to be re-checked for reach, not only for existence. A machine copied
        // with a blueprint arrives carrying the original's position, and that switch still exists -
        // it is simply on the other side of the map. Without the reach test two machines would drive
        // one switch, and the one further away would win whenever it served last.
        if (switchPos != null && (explicit || near(switchPos))
                && SimuRailBridge.isSwitchAt(level, switchPos)) {
            return;
        }
        if (switchPos != null && !explicit && !near(switchPos)) {
            switchPos = null;
        }
        BlockPos found = findSwitch(level);
        if (found == null) {
            switchPos = null;
            explicit = false;
            setChanged();
            notifyClient();
            return;
        }
        switchPos = found;
        // Found by the sweep, so the old choice is spent: a machine that keeps "chosen" set would
        // refuse to give up a position the player had picked for a switch that is no longer there.
        explicit = false;
        setChanged();
        notifyClient();
    }

    /** Whether a switch at this position is within this machine's reach, at all three axes. */
    private boolean near(BlockPos pos) {
        double dx = pos.getX() - worldPosition.getX();
        double dz = pos.getZ() - worldPosition.getZ();
        if (Math.sqrt(dx * dx + dz * dz) > REACH) {
            return false;
        }
        return Math.abs(pos.getY() - worldPosition.getY()) <= REACH_UP;
    }

    /** The nearest switch within {@link #REACH}, or null. */
    private BlockPos findSwitch(Level level) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        int span = (int) Math.ceil(REACH);
        for (int dx = -span; dx <= span; dx++) {
            for (int dz = -span; dz <= span; dz++) {
                double plan = Math.sqrt(dx * dx + dz * dz);
                if (plan >= bestDistance || plan > REACH) {
                    continue;
                }
                // Height is searched separately from distance: the switch lies on the sleepers and
                // the box stands on whatever surface was handy beside them, so a machine can be two
                // or three blocks above its points and still be "right next to them" to a player.
                for (int dy = -REACH_UP; dy <= REACH_UP; dy++) {
                    BlockPos at = worldPosition.offset(dx, dy, dz);
                    if (SimuRailBridge.isSwitchAt(level, at)) {
                        bestDistance = plan;
                        best = at;
                        break;
                    }
                }
            }
        }
        return best;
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
        if (switchPos == null || !SimuRailBridge.isSwitchAt(level, switchPos)) {
            setLamp(level, target == TARGET_NONE ? PointMachineBlock.LAMP_OFF
                    : PointMachineBlock.LAMP_FAULT);
            return;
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
            setLamp(level, PointMachineBlock.LAMP_OFF);
            return;
        }
        // <b>A switch has one driver.</b> Two boxes bound to the same points - one copied by a
        // blueprint, one pointed at a turnout from further off - each hold their own latched road and
        // each write it on their own timer. The points then flip every few ticks, and a train
        // straddling them has one bogey sent down each road: the rake is pulled apart at the coupler,
        // and neither box can see anything wrong, because each reads back what it wrote. The nearest
        // box owns the points; a box that is not the owner gives up its latch rather than argue over
        // somebody else's rails. Written to the field, not through setTarget, which would re-enter
        // here.
        if (PointMachineIndex.owner(level, switchPos, this) != this) {
            if (target != TARGET_NONE) {
                target = TARGET_NONE;
                setChanged();
                notifyClient();
            }
            setLamp(level, PointMachineBlock.LAMP_FAULT);
            return;
        }
        // <b>A switch that is not in service cannot be put in position.</b> SimuRail only consults a
        // switch whose roads were resolved; writing a road to one that was never resolved changes
        // this box's latch and lamp and nothing on the rails, so a clear lamp here would be the
        // panel saying "ready" about points no train will follow. The fault lamp is the truth.
        if (!SimuRailBridge.switchActive(level, switchPos)) {
            // <b>The latch is kept, and that is the whole point.</b> Dropping it here - as this used
            // to - was read by the next repair as "no route wants these points", so the box turned
            // the node pair round while the route was writing a road to it, five times a second, and
            // the pair went round and round under the arriving rake. The latch is what makes the
            // difference between a switch this route is relying on and one nobody has asked for,
            // and it is also what stops the route rewriting the same road on every renewal.
            setLamp(level, PointMachineBlock.LAMP_FAULT);
            return;
        }
        int actual = SimuRailBridge.readSwitchState(level, switchPos);
        // <b>The points can move without this mod writing to them.</b> SimuRail works out a
        // switch's three roads from the curvature of the edges leaving its throat, and works them
        // out again whenever Create gives the edge point a location - which every graph rebuild
        // does. The same three nodes can come back in different slots (left and right trade places
        // when the pair is re-attached the other way round, and `validateState` then quietly
        // rewrites a state whose exit no longer exists), so the blades move while every latch, lamp
        // and route in this mod still reads "set for the plan". A line here is what separates that
        // from this mod's own writes, which are logged by the route that made them: without it, a
        // rake coming apart at a turnout has no entry in the log at all, and the reading of the
        // record has to guess which of the two had moved the points.
        if (!switchPos.equals(seenSwitch)) {
            seenSwitch = switchPos;
            seenRoad = NEVER_SEEN;
        }
        if (seenRoad != NEVER_SEEN && actual != seenRoad && actual != target
                && level.getGameTime() - toldAt >= TOLD_AGAIN) {
            toldAt = level.getGameTime();
            LOGGER.info("[create_railway_engineering] switch {} moved to {} by itself; its roads"
                            + " were resolved again under it, the latch did not change",
                    switchPos.toShortString(), roadName(actual));
        }
        seenRoad = actual;
        if (actual != target) {
            if (!SimuRailBridge.switchHasExit(level, switchPos, target)) {
                // <b>Missing, not merely wrong.</b> The road asked for is not one this turnout has -
                // either it was never laid, or the roads were resolved again and the same nodes came
                // back as different roads, in which case a name that meant one branch now means
                // another. Driving the points on a name that may have changed meaning is how a rake
                // ends up on two roads, so the machine reports instead. Naming the three roads that
                // do exist is what tells "this plan wants a branch this turnout has not got" apart
                // from "the turnout changed its mind while a train was coming".
                if (level.getGameTime() - toldAt >= TOLD_AGAIN) {
                    toldAt = level.getGameTime();
                    LOGGER.info("[create_railway_engineering] switch {} cannot hold {}: it has"
                                    + " straight={} left={} right={}",
                            switchPos.toShortString(), roadName(target),
                            laid(level, 0), laid(level, 1), laid(level, 2));
                }
                setLamp(level, PointMachineBlock.LAMP_FAULT);
                return;
            }
            SimuRailBridge.setSwitchPosition(level, switchPos, target);
            actual = SimuRailBridge.readSwitchState(level, switchPos);
        }
        setLamp(level, actual == target ? PointMachineBlock.LAMP_CLEAR
                : PointMachineBlock.LAMP_FAULT);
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
                        Component.translatable(roadKey(target)))
                .withStyle(target == TARGET_NONE ? ChatFormatting.DARK_GRAY : ChatFormatting.RESET)));
        tooltip.add(GogglePanel.row(actualRow()));
        Level panelLevel = getLevel();
        if (panelLevel != null && switchPos != null
                && !SimuRailBridge.switchActive(panelLevel, switchPos)) {
            // Said plainly, because everything else on this panel will look correct while the train
            // ignores it: the target is written, the latch reads back, and the points do nothing.
            tooltip.add(GogglePanel.row(Component.translatable(
                            "create_railway_engineering.goggles.point_machine.inert")
                    .withStyle(ChatFormatting.RED)));
        }
        tooltip.add(GogglePanel.row(switchRow()));
        return true;
    }

    /** What the switch is actually on, or why there is nothing to report. */
    private Component actualRow() {
        Level level = getLevel();
        if (switchPos == null || level == null) {
            return Component.translatable(
                    "create_railway_engineering.goggles.point_machine.unbound")
                    .withStyle(ChatFormatting.DARK_GRAY);
        }
        int actual = SimuRailBridge.readSwitchState(level, switchPos);
        String key = switch (actual) {
            case 0 -> "create_railway_engineering.point_machine.road.straight";
            case 1 -> "create_railway_engineering.point_machine.road.left";
            case 2 -> "create_railway_engineering.point_machine.road.right";
            default -> "create_railway_engineering.goggles.point_machine.unknown";
        };
        return Component.translatable("create_railway_engineering.goggles.point_machine.actual",
                Component.translatable(key));
    }

    private Component switchRow() {
        // Two different faults, said differently. "No switch within eight blocks" is what a player
        // reads when they simply have not put one down yet - and the thing to put down is not this
        // mod's block but SimuRail's track switch, which is the only object in the game that carries
        // a turnout's position. Saying just "no switch" sent a player looking for a block of ours
        // that does not exist; saying "SimuRail is not installed" is a different job again.
        if (!SimuRailBridge.present()) {
            return Component.translatable(
                            "create_railway_engineering.goggles.point_machine.no_simurail")
                    .withStyle(ChatFormatting.DARK_GRAY);
        }
        if (switchPos == null) {
            return Component.translatable("create_railway_engineering.goggles.point_machine.lost")
                    .withStyle(ChatFormatting.DARK_GRAY);
        }
        BlockPos delta = switchPos.subtract(worldPosition);
        return Component.translatable("create_railway_engineering.goggles.point_machine.switch",
                        delta.getX(), delta.getY(), delta.getZ())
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
     * the panel a second behind the lamp.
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
        tag.putBoolean(TAG_EXPLICIT, explicit);
        if (switchPos != null) {
            tag.putLong(TAG_SWITCH, switchPos.asLong());
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        target = tag.contains(TAG_TARGET) ? tag.getInt(TAG_TARGET) : TARGET_NONE;
        switchPos = tag.contains(TAG_SWITCH) ? BlockPos.of(tag.getLong(TAG_SWITCH)) : null;
        explicit = tag.getBoolean(TAG_EXPLICIT);
    }
}
