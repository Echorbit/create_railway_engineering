package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.block.TrainGearboxBlock;
import com.echorbit.railwayengineering.logic.CruiseGovernor;
import com.echorbit.railwayengineering.logic.DriveControls;
import com.echorbit.railwayengineering.logic.GearboxLamp;
import com.echorbit.railwayengineering.logic.GogglePanel;
import com.echorbit.railwayengineering.logic.SimuRailBridge;
import com.echorbit.railwayengineering.menu.TrainGearboxMenu;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.content.kinetics.KineticNetwork;
import com.simibubi.create.content.kinetics.RotationPropagator;
import com.simibubi.create.content.kinetics.base.GeneratingKineticBlockEntity;
import com.simibubi.create.content.kinetics.base.IRotate;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Block entity of the train gearbox: the block that decides how fast the bogeys are asked to turn.
 *
 * <p><b>What it is.</b> A kinetic source on the output side, fed by measurement rather than by a
 * ratio. The input face is read - the block asks the neighbouring shaft how fast it is turning - and
 * the output face generates its own rotation from that answer plus the speed the train is actually
 * doing. The two faces are never the same network: {@link #propagateRotationTo} refuses the input
 * side, which is what makes a second speed possible at all.
 *
 * <p><b>Stress does not flow backwards, on purpose.</b> The gearbox declares no stress impact of its
 * own ({@link #calculateStressApplied} returns zero), so the source's network never sees the train
 * as a load and the source keeps turning exactly as it did before the gearbox was fitted. What does
 * cross the boundary is <b>capacity</b>: {@link #calculateAddedStressCapacity} republishes the
 * upstream network's capacity on the downstream network. That is the number the bogeys spend. It
 * gives the behaviour a train actually has - a weak source and a heavy train end in an overload, not
 * in a silently slow train - and it is the same overload Create's own machines report, shown by the
 * same smoke and the same goggles line, rather than a bespoke warning invented here.
 *
 * <p>Two consequences worth being explicit about, because both are visible in play:
 * <ul>
 *   <li>Two gearboxes fed from one source each receive the full capacity, not a share of it. That is
 *       the price of keeping the source untouched; splitting it would require the gearbox to declare
 *       an impact, which is exactly what the source is not supposed to feel.</li>
 *   <li>An overloaded downstream network stops turning, which is Create's own answer to too much
 *       load, and the panel says so in the same words as the goggles overlay.</li>
 * </ul>
 *
 * <p><b>The stop marker can cut it.</b> Same interlock as the cab, same reason, same three-tick
 * expiry: a marker that is braking a rake must not have a gearbox still pushing it.
 */
public class TrainGearboxBlockEntity extends GeneratingKineticBlockEntity
        implements MenuProvider, IHaveGoggleInformation {

    private static final String TAG_TARGET = "target";
    /** The reverser position that is actually in the shaft, -1 / 0 / +1. */
    private static final String TAG_DIRECTION = "direction";
    private static final String TAG_HELD = "held";
    private static final String TAG_CLUTCH = "clutch";

    /**
     * Largest requested speed, blocks per tick.
     *
     * <p>{@link DriveControls#REQUEST_CEILING_MPS}, expressed in the unit the governor works in.
     * 5 bpt is 100 m/s, well past any rail speed this mod is built around.
     */
    public static final double MAX_CRUISE = DriveControls.REQUEST_CEILING_MPS / 20.0;

    /** A cut survives three ticks without being refreshed; see the cab for the full reasoning. */
    private static final int HOLD_TICKS = 3;

    /** Below this the input counts as stationary and the gearbox generates nothing. */
    private static final float INPUT_MIN = 0.5f;

    /** Below this the output counts as not turning, so it is delivering no torque either. */
    private static final float OUTPUT_MIN = 0.5f;

    /** Blocks the drive-line walk may touch before giving up. A rake's trunk is far smaller. */
    private static final int MAX_SCAN = 96;

    /** Ticks between drive-line walks, and the shorter period used while nothing has been found. */
    private static final int RESCAN_PERIOD = 10;
    private static final int RESCAN_EMPTY = 4;


    /**
     * The colour of each end's name on the goggles panel: the same yellow and blue the frame rings
     * use, lightened for a dark panel.
     *
     * <p>Only the name is coloured. It is there to answer "which end is this line about" before the
     * sentence is read, which is the one thing two parallel lines cannot say in words without naming
     * the block twice; the verdict after it stays the panel's own grey, because colouring that too
     * would make four shades that mean nothing.
     */
    private static final int END_OUT = 0xFFD24A;
    private static final int END_IN = 0x6FA8FF;

    private final CruiseGovernor governor = new CruiseGovernor();

    /** Bogeys reachable from the output face, kept between ticks so the walk is not per-tick. */
    private final List<BlockEntity> downstream = new java.util.ArrayList<>();

    /**
     * Every block entity of the sub-level this gearbox lives in, keyed by local position; empty when
     * the gearbox is an ordinary world block.
     *
     * <p>Not used for adjacency - {@link #blockAt} asks the level directly, which works inside a car
     * for the same reason it works anywhere else. This is the enumeration: how many physical bogeys
     * the car holds, so the panel can tell "the output is bare" from "this car has nothing to drive".
     * See {@link com.echorbit.railwayengineering.logic.SableBogeys#blocksOf}.
     */
    private java.util.Map<BlockPos, BlockEntity> blocks = java.util.Map.of();

    /** The sub-level this gearbox is bolted into, or null when it stands in the world. */
    private java.util.UUID carId;

    /** Physical bogeys inside that sub-level, whether or not the drive line reaches them. */
    private int carBogeys;

    /**
     * Whether the bogeys were found through the output's kinetic network rather than by walking the
     * drive line face to face.
     *
     * <p>Both mean "wired to a bogey", so the panel does not distinguish them; the probe does, because
     * when the walk and the network disagree the difference is worth knowing - a belt or a corner
     * through an encased gearbox is one network and a broken run of faces.
     */
    private boolean driveFromNetwork;

    /**
     * The power source that makes the output's drive path unusable, or null when the path is passive.
     *
     * <p>Computed by the walk, not saved: it is a fact about the blocks around this one, and the walk
     * runs again shortly after anything is built or broken. Only "there is one" travels to the
     * client ({@link #outputBlocked}), because the panel prints a verdict, not coordinates.
     */
    private BlockPos outputSourceAt;

    /** Mirror of {@link #outputSourceAt != null} for the client, which cannot see the drive path. */
    private boolean outputBlocked;

    /**
     * A physical bogey on the input's network, or null when that network holds only the source.
     *
     * <p>Same kind of fact as {@link #outputSourceAt}, for the other half of the split: the input
     * side is meant to be the source's own private line, and one bogey on it means the source is
     * already driving a wheel set without going through this block.
     */
    private BlockPos inputBogeyAt;

    /**
     * A power source anywhere on the input line, or null when the input reaches none.
     *
     * <p><b>Depth is the point.</b> The source that feeds a gearbox is rarely the block pressed
     * against its input face: an engine sits at the far end of a shaft run, often after a chain
     * drive or a gearbox. Asking only the immediate neighbour - or only that neighbour's kinetic
     * network - misses it, and additionally misses it in the one state that matters most, a source
     * that is built and wired but not yet started (a portable engine with no fuel has a generated
     * speed of zero and, because Create builds networks only around rotation that exists, no
     * network at all). This is the position the input walk found, whether or not it is turning.
     */
    private BlockPos inputSourceAt;

    /**
     * A physical bogey touching one of this block's six faces that is <em>not</em> on the drive
     * path, mirrored to the client.
     *
     * <p>Its own verdict, because "there is no bogey" and "there is a bogey but no shaft between
     * us" are different faults with different fixes - the first means the drive line is missing, the
     * second means the bogey's axle points somewhere else and a right-angle transmission (Create's
     * gearbox, or a chain drive) is what the build needs. Reporting both as "missing" is what made
     * a player stand in front of a bogey and read that there was none.
     */
    private boolean bogeyBeside;

    /** Mirror of {@link #inputBogeyAt != null}, for the panel. */
    private boolean inputHasBogey;

    /** Ticks until the drive line is walked again. */
    private int rescanTimer;

    /** Requested speed, blocks per tick, signed. The only thing the panel writes. */
    private double targetSpeed;

    /**
     * The direction <b>in the shaft</b>, -1 / 0 / +1 - the gearbox's own reverser.
     *
     * <p><b>Why the direction lives here and not in the cab.</b> A cab can only say which way it
     * wants to go; changing the direction means letting the drive line come to a stand, reversing
     * it, and putting the load back on, and the block that knows both the shaft speed and the train
     * speed is this one. Keeping the state here also means one consist has one direction rather than
     * one per desk, which is what a real locomotive does: the reverser is a machine, not a handle.
     */
    private int appliedDirection;

    /** What the cab has asked for, which differs from {@link #appliedDirection} while turning. */
    private int pendingDirection;

    /** How hard the cab is asking to pull, blocks per tick, unsigned. The sign is not the cab's. */
    private double magnitude;

    /** What the governor asks for this tick, RPM, signed. */
    private float outputRpm;

    /** What was last pushed into the kinetic network, so an unchanged value is not re-applied. */
    private float appliedRpm;

    /** Input shaft speed, RPM, unsigned. */
    private float inputRpm;

    /** Measured train speed, blocks per tick, unsigned. */
    private double actualSpeed;

    /** Bogeys found on the downstream network this tick; zero means the gearbox drives nothing. */
    private int bogeyCount;

    /** Upstream capacity republished downstream. */
    private float upstreamCapacity;

    /**
     * Whether the input face's network has a source, as the server found it, mirrored to the client.
     *
     * <p>It has to be a field rather than a lookup. The answer is a fact about a <em>neighbouring</em>
     * block entity, and the client only ever receives the entities it needs in order to draw them:
     * the source on the far side of the input shaft is not one of them, so a client-side query
     * returns null and the panel reports "no source" on a machine that is wired and running. That is
     * the same trap the cab's link state fell into, and the same answer applies - decide on the
     * server, send one flag, draw the flag.
     */
    private boolean sourceLinked;

    /** Traction cut by a stop marker. */
    private boolean held;

    /**
     * Whether the clutch is open, mirrored to the client.
     *
     * <p><b>The clutch follows the reverser, not the throttle.</b> A handle in the middle is the one
     * position where the drive line is meant to be physically cut, and that is a different statement
     * from "the throttle is at zero with the handle still in forward", which is a train standing
     * under power. So the test is {@code appliedDirection == 0}, and a stop marker's cut opens the
     * clutch as well - both are orders to take the machine off the wheels.
     *
     * <p><b>Open means the capacity chain is cut, not just the speed.</b> A gearbox with no output
     * generates nothing, so its downstream network loses its source; what survives is
     * {@link #calculateAddedStressCapacity}, which keeps republishing the upstream network's
     * capacity downstream. That chain is what lets one locomotive's engine pay for another car's
     * bogeys, and with the handle in the middle there is no reason for it to be connected. Opening
     * the clutch reports zero capacity instead, separating the two networks in both speed and
     * budget.
     */
    private boolean clutchOpen;

    /** Server only: game time the current cut expires at. */
    private long heldUntil = Long.MIN_VALUE;

    /** Ticks since the last client sync. */
    private int syncTimer;

    /**
     * Which rhythm the redstone strip is showing, mirrored to the client.
     *
     * <p>One integer per state change rather than a packet per blink: the animation itself is
     * evaluated on the client from the world clock (see {@link GearboxLamp}), so a strip blinking
     * twice a second costs nothing to run.
     */
    private int lampMode = GearboxLamp.OFF;

    /** Server only: game time a cab last wrote to this gearbox. Zero means "never heard one". */
    private long cabSeenAt;

    /**
     * How long a cab may go quiet before it stops counting.
     *
     * <p>Two seconds. A cab writes every tick while it is loaded, so a gap means it was broken, the
     * consist was split, or the car was unloaded - all of which mean the strip should stop claiming
     * there is a driver. Erring long rather than short keeps a single skipped tick from making the
     * light flicker between two rhythms.
     */
    private static final int CAB_TIMEOUT = 40;

    public TrainGearboxBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.TRAIN_GEARBOX.get(), pos, state);
    }

    // ---------------------------------------------------------------- geometry

    /** The face the block points at: the output, the one that drives the bogeys. */
    private Direction outputFace() {
        return getBlockState().getValue(TrainGearboxBlock.FACING);
    }

    private BlockPos inputPos() {
        return worldPosition.relative(outputFace().getOpposite());
    }

    // ---------------------------------------------------------------- kinetics

    @Override
    public float getGeneratedSpeed() {
        // outputBlocked belongs in this list, not only in the walk: the walk runs on a period, and
        // between a source appearing on the drive line and the next walk this block would still be
        // producing speed into a network the source already owns. Standing down on the flag keeps the
        // two from fighting over the same shafts.
        if (held || outputBlocked || bogeyCount == 0 || Math.abs(inputRpm) < INPUT_MIN) {
            return 0;
        }
        return convertToDirection(outputRpm, outputFace());
    }

    /**
     * Refuse the input side, and otherwise let Create's own axis rule decide.
     *
     * <p><b>There is deliberately no special case for a bogey bolted to the housing.</b> An earlier
     * version answered {@code 1f} for any physical bogey touching the block, on the argument that a
     * locomotive's final drive is a right-angle transmission. The argument is sound about
     * locomotives and wrong about this machine: it made the block drive a bogey it was merely
     * resting on, so "connected" stopped meaning "there is a drive path" and started meaning "there
     * is a bogey within reach". A player who set the gearbox down on a bogey's casing got a working
     * throttle with no drive line at all, and one who built a proper shaft run got the same verdict
     * as one who did not - which is exactly the kind of panel that cannot be trusted.
     *
     * <p>What is left is Create's rule, unmodified: two blocks are joined when both report a shaft
     * towards the other, which for SimuRail's bogey means the end of its own axle
     * ({@code PhysicsBogeyBlock.hasShaftTowards} accepts a face only when
     * {@code face.getAxis() == HORIZONTAL_FACING.getAxis()}). A gearbox therefore has to be aimed
     * down the bogey's axle, or joined to it through shafts that carry the rotation there - a drive
     * line, in the sense the panel is describing. The walk in {@link #rescanDownstream} uses the
     * same test, so the verdict and the drive stay one piece of evidence.
     *
     * <p>The input side is refused because it is measured, not joined (see the block's
     * {@code hasShaftTowards}); without this the source would join the same network as the output and
     * there would be one speed for both, which is the one thing a gearbox exists to prevent.
     */
    @Override
    public float propagateRotationTo(KineticBlockEntity target, BlockState stateFrom, BlockState stateTo,
                                     BlockPos diff, boolean connectedViaAxes, boolean connectedViaCogs) {
        if (target.getBlockPos().equals(inputPos())) {
            return 0f;
        }
        return super.propagateRotationTo(target, stateFrom, stateTo, diff,
                connectedViaAxes, connectedViaCogs);
    }

    /** The gearbox itself is a transmission, not a load: the source must not feel the train. */
    @Override
    public float calculateStressApplied() {
        return 0f;
    }

    /** Republish the upstream capacity downstream, so the bogeys have something to spend. */
    @Override
    public float calculateAddedStressCapacity() {
        return clutchOpen ? 0f : upstreamCapacity;
    }

    /**
     * Report this block's capacity to its own network, and do nothing when there is no network yet.
     *
     * <p><b>This override exists to stop a crash, and the crash is in Create.</b>
     * {@code GeneratingKineticBlockEntity.notifyStressCapacityChange} is one line -
     * {@code getOrCreateNetwork().updateCapacityFor(this, capacity)} - with no null check, and
     * {@code TorquePropagator.getOrCreateNetworkFor} answers <i>null</i> rather than creating a
     * network when the block entity has no network id yet (checked in 6.0.10: the id is read, then a
     * null id returns null). A generator that has not attached still has capacity worth reporting,
     * so calling the parent method one tick too early is a server crash in a block entity tick,
     * which repeats on every reload and locks the world.
     *
     * <p>Nothing is lost by skipping: the capacity is not a stored value on the network, it is read
     * back from {@link #calculateAddedStressCapacity()} the moment this block attaches (see
     * {@code updateGeneratedRotation}, which republishes capacity and stress itself right after
     * {@code applyNewSpeed} has created the network), so the first tick with a network publishes the
     * current number anyway.
     */
    @Override
    protected void notifyStressCapacityChange(float capacity) {
        KineticNetwork network = getOrCreateNetwork();
        if (network == null) {
            return;
        }
        network.updateCapacityFor(this, capacity);
    }

    // ---------------------------------------------------------------- tick

    @Override
    public void tick() {
        super.tick();
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }

        boolean cut = level.getGameTime() <= heldUntil;
        if (cut != held) {
            held = cut;
            if (held) {
                governor.reset();
                outputRpm = 0;
                appliedRpm = 0;
                updateGeneratedRotation();
            }
            sendData();
        }

        // The clutch is settled before any of the drive logic, because it is an order rather than a
        // measurement: the handle is in the middle, so the machine comes off the wheels this tick.
        // It is checked against the stored flag, so the network is written to only on a change.
        boolean clutchNow = held || appliedDirection == 0;
        if (clutchNow != clutchOpen) {
            clutchOpen = clutchNow;
            if (clutchOpen) {
                governor.reset();
                outputRpm = 0;
                appliedRpm = 0;
                if (hasNetwork()) {
                    updateGeneratedRotation();
                }
            }
            // Whichever way it moved, the network needs the new figure. The reset above republishes
            // when it runs; this call also covers closing. A block with no network is tolerated by
            // the override.
            notifyStressCapacityChange(calculateAddedStressCapacity());
            sendData();
        }
        if (held) {
            push(0f, 0f, level);
            updateLamp(level);
            return;
        }

        // The walk has to run before the input is read: it is what builds the block map, and on a
        // car the input shaft cannot be found without it.
        // Both ends are walked on the same period, and both re-walk quickly while they are empty so
        // that a block a player has just placed is noticed on the next tick rather than a second
        // later. The input is walked as well as the output: the source is normally several blocks
        // away, and a network cannot answer for it while it is not turning (see inputSourceAt).
        boolean empty = downstream.isEmpty() || inputSourceAt == null;
        if (++rescanTimer >= (empty ? RESCAN_EMPTY : RESCAN_PERIOD)) {
            rescanTimer = 0;
            rescanDownstream();
            rescanInput();
        }

        inputRpm = readInputRpm();
        // Decided here, on the server, and mirrored: the panel that shows it is drawn somewhere
        // that cannot see the input shaft's neighbour (see sourceLinked).
        boolean linkedNow = probeInput();
        if (linkedNow != sourceLinked) {
            sourceLinked = linkedNow;
            sendData();
        }
        boolean inputBogeyNow = inputBogeyAt != null;
        if (inputBogeyNow != inputHasBogey) {
            inputHasBogey = inputBogeyNow;
            sendData();
        }
        // Both ends are read before anything is decided, and the bogey count is kept even when the
        // input is dead. The order matters: this block used to return on "no input" before it had
        // ever counted a bogey, so a gearbox whose source was missing or whose input shaft was
        // stopped reported "the output has no bogeys" - the one diagnosis that sends a fitter to the
        // wrong end of the machine. The two faults are separate now, and each is reported as itself.
        actualSpeed = readActualSpeed();

        // A reversal is this block's to finish, not the cab's to wait for: the cab only says which
        // way it wants to go, and the sign is changed here - with the governor put back to zero and
        // the drive line at a stand, because flipping the sign under load is a wheel slip in the
        // model and a burned traction motor in the world.
        if (pendingDirection != appliedDirection && stood()) {
            appliedDirection = pendingDirection;
            governor.reset();
            outputRpm = 0;
            appliedRpm = 0;
            push(0f, actualSpeed, level);
            settle();
            sendData();
        }

        if (inputRpm < INPUT_MIN) {
            // No rotation at the input. Generate nothing rather than pretending, and forget the loop
            // so that a train which sat still for ten minutes does not start with an integral wound
            // up. The bogey count stands: it is a fact about the output, not about the input.
            governor.reset();
            outputRpm = 0;
            push(0f, actualSpeed, level);
            updateLamp(level);
            return;
        }

        if (bogeyCount == 0) {
            // Output side has no bogeys: nothing to control and no feedback to control it with.
            // Standing still is the honest answer, and the panel names the reason.
            governor.reset();
            outputRpm = 0;
            push(0f, actualSpeed, level);
            updateLamp(level);
            return;
        }

        outputRpm = governor.step(inputRpm, actualSpeed, targetSpeed, maxRpm());
        // Publish the speed before reporting the capacity.
        //
        // The first tick that produces an output is also the tick that attaches this block to a
        // network: applyNewSpeed(0 -> n) creates the network id and attaches. Capacity reported
        // before that has no network to land on, which is what the null check in
        // notifyStressCapacityChange is for - this ordering just means the check has nothing to do.
        push(outputRpm, actualSpeed, level);
        float capacity = readUpstreamCapacity();
        if (Math.abs(capacity - upstreamCapacity) > 1f) {
            upstreamCapacity = capacity;
            // Publish what the clutch actually lets through, not what was read: an open clutch
            // must not be reopened by the next reading of the source's capacity.
            notifyStressCapacityChange(calculateAddedStressCapacity());
        }
        updateLamp(level);
    }

    /** Apply the governor's answer to the network, and sync the panel at a readable rate. */
    private void push(float rpm, double speed, Level level) {
        // The 0.4 margin keeps updateGeneratedRotation - which ends in sendData() - off the per-tick
        // path. It must not, however, keep the block off the network: a governor holding a fraction of
        // a revolution would sit below the margin forever, never attach, and leave every bogey behind
        // it dead while the panel happily reported a drive. Attaching is a one-off event, so it is
        // allowed past the margin.
        boolean attach = !hasNetwork() && Math.abs(rpm) > 0f;
        if (attach || Math.abs(rpm - appliedRpm) > 0.4f) {
            appliedRpm = rpm;
            // updateGeneratedRotation compares against the current speed internally and only acts on
            // a real difference; a non-zero to non-zero change updates capacity and stress without
            // rebuilding the network, which is why a per-tick governor is affordable at all.
            updateGeneratedRotation();
        }
        if (++syncTimer >= 4) {
            syncTimer = 0;
            sendData();
        }
    }

    /**
     * The block entity at a local position, taken from the sub-level's map when there is one.
     *
     * <p>Never {@code level.getBlockEntity} while on a car: that asks the parent level, where a car's
     * local coordinates point into the world - normally at air, occasionally at somebody else's
     * unrelated block, which is worse than finding nothing at all.
     */
    /**
     * The block entity at a position, whether the gearbox stands in the world or inside a car.
     *
     * <p><b>Sable makes those the same question.</b> A sub-level's chunks are registered into the
     * parent {@code ServerLevel}'s chunk map at their plot coordinates, marked loaded, with their tick
     * containers registered and their entity status set to ticking - all in
     * {@code ServerLevelPlot.addChunkHolder}. On top of that, {@code ServerChunkCacheMixin} intercepts
     * {@code getChunkNow}, {@code hasChunk}, {@code getChunkFutureMainThread} and
     * {@code isPositionTicking} for exactly those coordinates. From any block entity's point of view a
     * car is an ordinary region of an ordinary level, so this lookup is exact and needs no help.
     *
     * <p><b>The sub-level map is a second chance, not the first route.</b> It is built by a periodic
     * scan, so it can be a few ticks stale at the one moment that matters - a player who has just
     * finished fitting the drive line. Looking the block up directly has no such lag.
     */
    private BlockEntity blockAt(BlockPos pos) {
        Level level = getLevel();
        if (level != null) {
            BlockEntity be = level.getBlockEntity(pos);
            if (be != null) {
                return be;
            }
        }
        return blocks.get(pos);
    }

    private float readInputRpm() {
        if (getLevel() == null) {
            return 0;
        }
        BlockEntity be = blockAt(inputPos());
        if (be instanceof KineticBlockEntity kinetic && !be.isRemoved()) {
            return speedOf(kinetic);
        }
        return 0;
    }

    /**
     * How fast a neighbouring shaft is turning, including a source that has not attached yet.
     *
     * <p><b>The input face carries no shaft</b> (see the block), so nothing is connected to it and a
     * source standing there turns on its own. Once it has attached to its network it reports that
     * speed through {@code getSpeed()}; before then - a machine that was just placed, or one whose
     * network was rebuilt this tick - the generated speed is the only answer available. Reading only
     * the first would make a freshly built drive line look dead, and the panel would report a missing
     * source for a source that is standing right there.
     */
    private static float speedOf(KineticBlockEntity kinetic) {
        float speed = Math.abs(kinetic.getSpeed());
        if (speed <= 0.5f && kinetic instanceof GeneratingKineticBlockEntity generating) {
            speed = Math.abs(generating.getGeneratedSpeed());
        }
        return speed;
    }

    /**
     * Fastest bogey reachable from the output face, blocks per tick, unsigned.
     *
     * <p><b>Why this walks the drive line instead of asking the kinetic network.</b> The obvious
     * implementation - read {@code getOrCreateNetwork().members} - cannot work on the first tick.
     * {@code TorquePropagator.getOrCreateNetworkFor} returns null when the block has no network yet
     * (confirmed against 6.0.10: it only looks the id up, it does not create one), and the network
     * only exists once this block has been attached as a source. Attaching needs a non-zero
     * generated speed, and the generated speed is withheld while no bogey has been found. That is a
     * deadlock that lasts forever and looks like "the gearbox does nothing", which is the worst
     * possible failure mode for a control block. Walking the drive line has no such order
     * dependency: it answers from the blocks themselves.
     *
     * <p><b>Why the fastest and not the average.</b> Every bogey on one downstream network is asked
     * for the same axle speed ({@code targetSpeed = axleTargetSpeedFactor * getSpeed()}), so in
     * normal running they all read the same and the choice does not matter. When they disagree it is
     * because some wheels are slipping: the fastest one is the one still rolling, and averaging in
     * the stalled axles would make the governor push harder the worse the slip got.
     *
     * <p><b>Why a rescan rather than every tick.</b> The walk touches up to {@link #MAX_SCAN} block
     * entities; doing that twenty times a second on a moving car is wasteful when the answer only
     * changes when the train is rebuilt. The list is refreshed on a period, and immediately while it
     * is empty so that fitting the drive line is noticed on the next tick rather than a second later.
     */
    private double readActualSpeed() {
        double fastest = 0;
        int count = 0;
        for (BlockEntity bogey : downstream) {
            if (bogey.isRemoved()) {
                continue;
            }
            // Count first, read second. A bogey whose speed cannot be read is still a bogey on the
            // drive line, and reporting "none" for it would be a second way to send the fitter to
            // the wrong end - the first being the input-side return above.
            count++;
            double speed = SimuRailBridge.speedBpt(bogey);
            if (Double.isNaN(speed)) {
                continue;
            }
            fastest = Math.max(fastest, speed);
        }
        // The count is whatever reaches this list, and the list is built by {@link #rescanDownstream}
        // from two sources that both mean "wired": the face-to-face walk, and the network of the block
        // one step out. Neither can report air in front of the output face as a connection - the walk
        // starts there and the network query starts there too.
        bogeyCount = count;
        return fastest;
    }

    /**
     * Walk outward from the output face and collect every physics bogey on the way.
     *
     * <p>Only through kinetic blocks, and never through another generating block: a second source is
     * the boundary of another network, not a piece of this one. The input face is excluded as well,
     * so the walk cannot wander backwards into the source that is feeding this gearbox.
     *
     * <p><b>Then the network.</b> If the walk reaches nothing, the block one step out is asked for
     * its kinetic network and that network's bogeys are taken instead - see
     * {@link #bogeysOnNetworkOf}. The walk is kept because it answers immediately and needs no
     * network to exist yet; the network covers what a face-to-face walk cannot cross. Which of the
     * two answered is recorded in {@link #driveFromNetwork} and printed by the probe.
     */
    private void rescanDownstream() {
        downstream.clear();
        Level level = getLevel();
        if (level == null) {
            return;
        }
        // The enumeration of this car, used for the count below; adjacency is looked up directly.
        blocks = com.echorbit.railwayengineering.logic.SableBogeys.blocksOf(level, this);
        driveFromNetwork = false;
        carId = com.echorbit.railwayengineering.logic.SableBogeys.subLevelOf(level, this);
        carBogeys = 0;
        for (BlockEntity be : blocks.values()) {
            if (!be.isRemoved() && isBogey(be)) {
                carBogeys++;
            }
        }
        BlockPos input = inputPos();
        java.util.ArrayDeque<BlockPos> queue = new java.util.ArrayDeque<>();
        java.util.Set<BlockPos> seen = new java.util.HashSet<>();
        // Reset before walking: the answer is whatever this walk finds, not what the last one did.
        outputSourceAt = null;
        // Start on the block the output face touches, and only if the two shafts actually meet.
        //
        // This used to skip up to three empty blocks along the axis, on the belief that a gearbox
        // "one block clear of its bogey" was a normal build. It is not: rotation in Create is
        // transmitted by shafts that occupy their blocks, so a gap is a gap - air does not carry
        // torque. What skipping really did was let the scan reach a bogey the block was not wired to
        // and call it connected, which is worse than reporting nothing.
        BlockPos start = worldPosition.relative(outputFace());
        if (connected(worldPosition, start)) {
            seen.add(start);
            queue.add(start);
        }
        while (!queue.isEmpty() && seen.size() <= MAX_SCAN) {
            BlockPos pos = queue.poll();
            BlockEntity be = blockAt(pos);
            if (be == null) {
                continue;
            }
            // A physical structure is a level of its own: two locomotives built from identical blocks
            // are still two Sable sub-levels, so this walk can never reach the other one. The check is
            // redundant today and is here on purpose - it states the guarantee at the point it is
            // relied on, so that a future change to a shared level fails here rather than silently
            // letting an A cab drive a B locomotive.
            if (be.getLevel() != level) {
                continue;
            }
            if (isBogey(be)) {
                if (!downstream.contains(be)) {
                    downstream.add(be);
                }
                continue;
            }
            if (!(be instanceof KineticBlockEntity)) {
                continue;
            }
            // A power source standing on the output's drive path: stop, and remember it.
            //
            // The drive path is supposed to be a passive line - shafts, cogs, a gearbox - carrying
            // this block's rotation to a bogey. A source in the middle of it is not part of the
            // path, it is the path's owner: Create puts the source and the bogey on one network and
            // the source turns the wheels itself, at its own speed, whatever this block decides.
            // The throttle then controls nothing. That is the arrangement a player builds by
            // accident when a motor's shaft happens to run into the output side, and it has to read
            // as a fault rather than as a connection.
            //
            // The walk does not step through it either: everything beyond a source is the source's
            // business, not this block's, and counting those bogeys would be the same false
            // positive one layer further out.
            if (be instanceof GeneratingKineticBlockEntity) {
                if (outputSourceAt == null) {
                    outputSourceAt = pos;
                }
                continue;
            }
            for (Direction direction : Direction.values()) {
                BlockPos next = pos.relative(direction);
                if (next.equals(input) || next.equals(worldPosition) || !seen.add(next)) {
                    continue;
                }
                // Faces touching is not a connection; Create's own pair test decides. See connected.
                if (!connected(pos, next)) {
                    continue;
                }
                queue.add(next);
            }
        }
        // Then corroborate with Create's own answer, keeping whatever the walk already found.
        //
        // This replaces a fallback that drove every bogey of the gearbox's own sub-level whenever the
        // walk came up empty. That fallback made two different machines answer "connected": a gearbox
        // bolted to a car with a shaft running to its bogey, and a gearbox bolted to the same car with
        // nothing but air in front of its output face. The second one reported a connection it did not
        // have, which is the one thing a diagnostic line must never do.
        //
        // The honest rule is that the verdict and the drive come from the same evidence: either the
        // output is joined to a bogey, or it is not, and then it drives nothing and says so.
        for (BlockEntity be : bogeysOnNetworkOf(outputPos())) {
            if (downstream.contains(be)) {
                continue;
            }
            // A network is wider than a drive path - it holds anything Create wired together - so it
            // may only confirm a bogey the shafts actually reach. A bogey pressed against one of the
            // six faces is the case that made this necessary: it is on the network precisely because
            // it is touching, and admitting it here would put back the bolted-to-the-housing
            // mounting that was just taken out of the drive rule.
            BlockPos pos = be.getBlockPos();
            if (worldPosition.distManhattan(pos) == 1 && !connected(worldPosition, pos)) {
                continue;
            }
            downstream.add(be);
            driveFromNetwork = true;
        }
        // Finally, one veto over everything above: the drive path must be passive.
        //
        // A source anywhere on the output side means Create has already put that source and the
        // bogeys on one network, and a source turns its network at its own speed. Whatever this
        // block decides, the wheels answer to the motor - the governor is a decoration. Both routes
        // to that fault are checked: a source met while walking the shafts (which also catches a
        // source that is standing still, where no network exists to ask) and a source sitting on the
        // same network as the output (which catches one reached through a belt or a corner that the
        // face-to-face walk cannot follow).
        if (outputSourceAt == null) {
            outputSourceAt = foreignSourceOnOutputNetwork();
        }
        if (outputSourceAt != null) {
            downstream.clear();
            driveFromNetwork = false;
        }
        // Last, and only when the path found nothing: is there a bogey touching this block anyway?
        // The panel uses it to separate "no bogey at all" from "a bogey, but its axle points
        // elsewhere", which is the difference between a missing drive line and a missing
        // right-angle transmission.
        bogeyBeside = downstream.isEmpty() && bogeyOnAFace();
        boolean blocked = outputSourceAt != null;
        if (blocked != outputBlocked) {
            outputBlocked = blocked;
            sendData();
        }
    }

    /**
     * Walk inward from the input face and record what the source's half of the split holds.
     *
     * <p><b>Why a walk and not a network query.</b> This is the mirror of the output walk, and for
     * the same reason: the answer has to exist before anything turns. Create assigns a network only
     * from {@code propagateNewSource}, which skips any neighbour where both conveyed speeds are
     * zero, so a drive line that is built but not running - an engine with no fuel, a portable
     * engine before it is started, a motor switched to zero - has no network at all and
     * {@code getOrCreateNetwork()} answers null. A source in that state is connected, and a gearbox
     * that reports "no source" for it sends a fitter hunting a wiring fault that does not exist.
     *
     * <p><b>Why it has to look further than the neighbour.</b> A source is rarely the block pressed
     * against the input face. In the build that reported this fault, the input ran
     * {@code gearbox -> chain drive (upper half) -> [chain] -> chain drive (lower half) -> engine}:
     * the engine was two blocks away and behind a chain, and a one-block look - or the neighbour's
     * network - could never see it. The walk uses Create's own pair test ({@link #connected}), so the
     * chain, a corner through a gearbox or a cog train are all followed exactly as rotation follows
     * them.
     *
     * <p><b>Speed is deliberately not part of it.</b> "Has a source" is a fact about the wiring, not
     * about whether anybody has started the engine; the panel says "connected", not "running", and
     * the running state is reported by the RPM line beside it.
     */
    private void rescanInput() {
        inputBogeyAt = null;
        inputSourceAt = null;
        Level level = getLevel();
        if (level == null) {
            return;
        }
        BlockPos start = inputPos();
        BlockEntity first = blockAt(start);
        if (first == null || first.isRemoved() || !(first instanceof KineticBlockEntity)) {
            return;
        }
        // The first step is one-sided on purpose. This block answers no to a shaft at its input face
        // (that refusal is what keeps the two ends on separate speeds), so Create's two-sided test
        // could never open the walk here. What is being checked is the neighbour's claim - a shaft
        // aimed at this face - which is the physical fact a fitter would check too.
        if (!hasShaft(first, outputFace())) {
            return;
        }
        java.util.ArrayDeque<BlockPos> queue = new java.util.ArrayDeque<>();
        java.util.Set<BlockPos> seen = new java.util.HashSet<>();
        seen.add(start);
        queue.add(start);
        while (!queue.isEmpty() && seen.size() <= MAX_SCAN) {
            BlockPos pos = queue.poll();
            BlockEntity be = blockAt(pos);
            if (be == null || be.isRemoved()) {
                continue;
            }
            if (be.getLevel() != level) {
                continue;
            }
            if (isBogey(be)) {
                // A bogey on this side is the other half of the split being wired wrong: the source
                // already reaches a wheel set without passing through this block. Record it, and
                // keep walking - the source that is doing it may be further along.
                if (inputBogeyAt == null) {
                    inputBogeyAt = pos;
                }
            } else if (!(be instanceof KineticBlockEntity)) {
                continue;
            }
            if (be instanceof GeneratingKineticBlockEntity && !(be == this) && inputSourceAt == null) {
                inputSourceAt = pos;
            }
            for (Direction direction : Direction.values()) {
                BlockPos next = pos.relative(direction);
                // Never step into this block: the output side is the other network, and the input
                // walk exists to answer about this one only.
                if (next.equals(worldPosition) || !seen.add(next)) {
                    continue;
                }
                if (!connected(pos, next)) {
                    continue;
                }
                queue.add(next);
            }
        }
    }


    /**
     * A power source on the output's network that is not this gearbox, or {@code null}.
     *
     * <p>This block is a source itself - that is how it drives the bogeys - so it is excluded by
     * identity rather than by position: the answer wanted here is "is somebody else turning this
     * line", and the gearbox always is.
     */
    private BlockPos foreignSourceOnOutputNetwork() {
        BlockEntity be = blockAt(outputPos());
        if (!(be instanceof KineticBlockEntity kinetic) || be.isRemoved() || !kinetic.hasNetwork()) {
            return null;
        }
        KineticNetwork network = kinetic.getOrCreateNetwork();
        if (network == null) {
            return null;
        }
        for (KineticBlockEntity source : network.sources.keySet()) {
            if (source != this && !source.isRemoved()) {
                return source.getBlockPos();
            }
        }
        return null;
    }

    /**
     * Whether rotation can pass between two touching blocks - asked of Create, not reimplemented.
     *
     * <p><b>Faces touching is not enough.</b> A shaft laid against the flank of a bogey looks like a
     * drive line and is one to the eye, but no rotation crosses it: Create's pair test has to be
     * satisfied, and for a plain shaft that means both blocks reporting a shaft towards each other.
     *
     * <p><b>And asking about shafts alone is not enough either - that was the bug.</b> An axis test
     * ({@link #axesMeet}) covers shafts, cogwheels and Create's gearboxes, but not <em>chain
     * drives</em>. A chain drive is a two-block unit whose halves sit one above the other and are
     * joined by the chain itself ({@code ChainDriveBlock.areBlocksConnected}), not by shafts:
     * neither half reports a shaft up or down, so an axis-only walk stops dead at the first one.
     * <pre>gearbox -&gt; chain drive (upper half) -&gt; [chain] -&gt; chain drive (lower half) -&gt; bogey</pre>
     * is an ordinary way to drop a shaft by one block, and it used to read as "no bogey on the
     * output" on a machine that drives the wheels perfectly well.
     *
     * <p>So Create's own answer is used: {@code RotationPropagator.isConnected}. It is public in
     * 6.0.10, it needs neither a network nor rotation to answer, and it is the exact function Create
     * runs when deciding which blocks share a speed - shafts by axis, chain drives by their chain,
     * cogwheels by their cogs, and whatever a mod adds through {@code isCustomConnection} or
     * {@code propagateRotationTo} (checked against the 6.0.10 bytecode: axis flag, cog flag, the
     * {@code propagateRotationTo} hook, then the chain-drive and large-gear branches). Asking the
     * same question the physics asks is the only way the verdict and the drive cannot disagree.
     *
     * <p>Both directions are asked because {@code isConnected} only calls
     * {@code from.propagateRotationTo(to, ...)}; Create's propagator itself checks the pair from
     * each end. The axis-only test survives as the fallback for a pair whose block states are
     * mismatched enough to throw inside Create, which in practice means "not connected".
     */
    private boolean connected(BlockPos a, BlockPos b) {
        BlockEntity x = blockAt(a);
        BlockEntity y = blockAt(b);
        if (!(x instanceof KineticBlockEntity from) || !(y instanceof KineticBlockEntity to)) {
            return false;
        }
        if (from.isRemoved() || to.isRemoved()) {
            return false;
        }
        try {
            return RotationPropagator.isConnected(from, to) || RotationPropagator.isConnected(to, from);
        } catch (Throwable ignored) {
            return axesMeet(a, b);
        }
    }

    /**
     * The axis half of Create's pair test: do both blocks carry a shaft towards each other?
     *
     * <p>Kept for two jobs: the fallback in {@link #connected}, and the one-sided question the input
     * walk has to ask (this block never reports a shaft towards its input face - that is what keeps
     * the two ends from sharing one speed - so a two-sided test could never open the walk there).
     *
     * <p>The bogey's own answer is narrow: {@code PhysicsBogeyBlock.hasShaftTowards} accepts a face
     * only when {@code face.getAxis() == HORIZONTAL_FACING.getAxis()}, so a physical bogey takes a
     * shaft fore or aft along its own axle and refuses one driven into its flank.
     */
    private boolean axesMeet(BlockPos from, BlockPos to) {
        BlockEntity a = blockAt(from);
        BlockEntity b = blockAt(to);
        if (a == null || b == null) {
            return false;
        }
        Direction towards = Direction.getNearest(
                to.getX() - from.getX(), to.getY() - from.getY(), to.getZ() - from.getZ());
        return hasShaft(a, towards) && hasShaft(b, towards.getOpposite());
    }

    /** Whether any of the six faces has a physical bogey bolted to it, connected or not. */
    private boolean bogeyOnAFace() {
        for (Direction direction : Direction.values()) {
            BlockEntity be = blockAt(worldPosition.relative(direction));
            if (be != null && !be.isRemoved() && isBogey(be)) {
                return true;
            }
        }
        return false;
    }

    /** One half of Create's pair test: does this block carry a shaft out of the given face? */
    private static boolean hasShaft(BlockEntity be, Direction face) {
        Level level = be.getLevel();
        BlockState state = be.getBlockState();
        if (level == null || !(state.getBlock() instanceof IRotate rotate)) {
            return false;
        }
        try {
            return rotate.hasShaftTowards(level, be.getBlockPos(), state, face);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isBogey(BlockEntity be) {
        return be.getClass().getName().endsWith("PhysicsBogeyBlockEntity");
    }

    /**
     * Every physical bogey Create itself reports as being on the same kinetic network as the block at
     * {@code pos}.
     *
     * <p><b>Why the walk is not enough on its own.</b> The walk follows faces, one block at a time.
     * Create's connectivity is broader than that: two pulleys joined by a belt never touch, and a
     * line that turns a corner through an encased gearbox is one network with turns in it. The member
     * list already answers all of that, computed by the same code that turns the shafts.
     *
     * <p><b>And why it cannot be the only answer.</b> Checked against Create 6.0.10,
     * {@code RotationPropagator.propagateNewSource} skips a neighbour outright when both conveyed
     * speeds are zero:
     * <pre>if (newSpeed == 0.0f &amp;&amp; oppositeSpeed == 0.0f) continue;</pre>
     * A network id is only ever assigned from that path, so a drive line standing still with nothing
     * turning on it has no network at all and {@code getOrCreateNetwork()} returns null - the same
     * deadlock the walk exists to avoid. This query therefore only answers once rotation is already
     * flowing, which is why it corroborates the walk instead of replacing it: it can add a bogey the
     * faces missed, and it can never be the reason the gearbox starts turning.
     */
    private List<BlockEntity> bogeysOnNetworkOf(BlockPos pos) {
        BlockEntity be = blockAt(pos);
        if (be == null || be.isRemoved()) {
            return List.of();
        }
        if (isBogey(be)) {
            return List.of(be);
        }
        if (!(be instanceof KineticBlockEntity kinetic) || !kinetic.hasNetwork()) {
            return List.of();
        }
        KineticNetwork network = kinetic.getOrCreateNetwork();
        if (network == null) {
            return List.of();
        }
        List<BlockEntity> found = new java.util.ArrayList<>();
        for (KineticBlockEntity member : network.members.keySet()) {
            if (!member.isRemoved() && isBogey(member)) {
                found.add(member);
            }
        }
        return found;
    }

    /** Capacity available at the input, which becomes the output network's budget. */
    private float readUpstreamCapacity() {
        if (getLevel() == null) {
            return 0;
        }
        BlockEntity be = blockAt(inputPos());
        if (!(be instanceof KineticBlockEntity kinetic) || be.isRemoved() || !kinetic.hasNetwork()) {
            return 0;
        }
        try {
            KineticNetwork network = kinetic.getOrCreateNetwork();
            // Only a network with a source has capacity to give. A driveline of bare shafts reports
            // zero from calculateCapacity anyway, but asking the map first keeps the two readings -
            // "is there a source" and "what can it carry" - answering from the same place.
            return network == null || network.sources.isEmpty() ? 0 : network.calculateCapacity();
        } catch (Throwable ignored) {
            // A network being rebuilt this tick; keep the previous figure and retry next tick
            return upstreamCapacity;
        }
    }

    /** The server's ceiling on shaft speed, which is also the gearbox's. */
    private float maxRpm() {
        return DriveControls.maxRotationSpeed();
    }

    // ---------------------------------------------------------------- panel data

    public double targetSpeed() {
        return targetSpeed;
    }

    /** Measured speed, converted to blocks per second for the panel. */
    public double actualMps() {
        return actualSpeed * 20.0;
    }

    /** Requested speed, blocks per second. */
    public double targetMps() {
        return targetSpeed * 20.0;
    }

    public float outputRpm() {
        return outputRpm;
    }

    public float inputRpm() {
        return inputRpm;
    }

    public int bogeyCount() {
        return bogeyCount;
    }

    public boolean isHeld() {
        return held;
    }

    /** Whether the reverser is centred and the capacity chain is cut. */
    public boolean clutchOpen() {
        return clutchOpen;
    }

    public float capacity() {
        return upstreamCapacity;
    }

    /** Which rhythm the redstone strip is showing; read by the renderer every frame. */
    public int lampMode() {
        return lampMode;
    }

    /**
     * A cab wrote to this gearbox: remember it, and remember whether it is on this structure.
     *
     * <p><b>The structure check is the whole point.</b> A locomotive and its double are two Sable
     * sub-levels, and a gearbox inside one of them must not be lit by a desk standing in the other -
     * the same guarantee the drive-line walk makes, made here again because the lamp strip is
     * visible from outside and a light that says "a driver is here" when there is none is worse than
     * no light. {@link #blockAt} answers with this sub-level's own map, so a cab from another car
     * simply does not resolve.
     */
    public void noteCab(BlockEntity cab) {
        noteCab(cab, false);
    }

    /**
     * Record that a console is driving this gearbox.
     *
     * @param trusted true when the caller has already established that the console belongs to this
     *                gearbox's train - a lead asking its helpers. The position check below exists to
     *                stop a console in another car from writing by accident, and a lead is not an
     *                accident; it is the one console that is <i>supposed</i> to reach across.
     */
    public void noteCab(BlockEntity cab, boolean trusted) {
        Level level = getLevel();
        if (level == null || level.isClientSide || cab == null) {
            return;
        }
        if (!trusted && blockAt(cab.getBlockPos()) != cab) {
            return;
        }
        cabSeenAt = level.getGameTime();
    }

    /** Whether a cab has written recently enough to count as fitted. */
    private boolean cabPresent(Level level) {
        return cabSeenAt != 0 && level.getGameTime() - cabSeenAt <= CAB_TIMEOUT;
    }

    /**
     * Whether the input face reaches a source.
     *
     * <p><b>A network is not a source.</b> An earlier version of this asked only whether the
     * neighbouring shaft had a network, on the assumption that Create builds one only around a
     * source. It does not: a network exists as soon as blocks are attached to each other, and a
     * driveline that is coasting, stuck, or simply built before the engine is wired up has members
     * and no source at all. The strip would then claim the input was powered while nothing was
     * turning the train, which is the wrong half of the two failures to have.
     *
     * <p>Create's own definition of a power source is membership in
     * {@link KineticNetwork#sources} - that map is filled by {@code GeneratingKineticBlockEntity}
     * when it attaches and drained when the last one lets go. It is also the map
     * {@code calculateCapacity} sums, so "has a source" and "has capacity" now agree by construction
     * instead of by coincidence.
     *
     * <p>Speed is still not part of the test: a source that is standing still is connected, and
     * reporting "no source" for an idle engine is the reading a fitter would chase for an hour.
     */
    /**
     * Whether the input end is wired to something that can turn it, as of the last server tick.
     *
     * <p>This is the mirrored flag, not a live query: the panel that reads it is drawn on the client,
     * where the neighbour cannot be inspected. Only {@link #probeInput()} may look at the world, and
     * only the server calls it.
     */
    private boolean inputLinked() {
        return sourceLinked;
    }

    /**
     * Server side: read the last input walk's answer.
     *
     * <p><b>This used to be a live one-block query, and that was the fault.</b> It asked the block
     * against the input face whether it was a generator, whether it had a network, or whether it was
     * measurably turning. All three questions describe <em>the neighbour</em>, and a source is
     * normally not the neighbour: in the build that reported this, the engine stood at the far end of
     * a shaft run behind a chain drive. Worse, the two questions that could in principle look further
     * - the network's source list and the neighbour's own speed - both answer "nothing" for a source
     * that is wired but not started, because Create builds a network only around rotation that
     * already exists. A portable engine with no fuel therefore read as "no source" on a machine that
     * was fully connected, which is the report that produced this rewrite.
     *
     * <p>{@link #rescanInput()} answers instead, on the walk's period: it follows the input line
     * block by block with Create's own pair test and records the first generator it meets, turning
     * or not, and any bogey it meets. The two facts this method used to compute live are exactly
     * those two, so this is now a reader and nothing else.
     */
    private boolean probeInput() {
        return inputSourceAt != null;
    }

    /**
     * Whether a cab is asking for something the train has not got yet.
     *
     * <p>Half a metre per second of slack. Below that the governor has effectively arrived and the
     * strip should go back to pulsing; without slack it would sit on steady forever, because a train
     * on a gradient never quite reaches the number it was asked for.
     */
    private boolean regulating() {
        double signed = targetSpeed >= 0 ? actualSpeed : -actualSpeed;
        if (Math.abs(targetSpeed) < 1e-4) {
            // Asked to stop: still regulating until the wheels have actually stopped.
            return Math.abs(actualSpeed) > 0.005;
        }
        return Math.abs(targetSpeed - signed) > 0.025;
    }

    /**
     * Pick this tick's rhythm and send it if it changed.
     *
     * <p>The four stages are ordered by how much of the machine is wired, so the strip walks a fitter
     * through the installation in the order the parts are usually fitted: bogeys, source, cab. Steady
     * outranks all of them because it reports what the machine is doing rather than how it is built.
     */
    private void updateLamp(Level level) {
        int mode;
        if (bogeyCount == 0) {
            mode = GearboxLamp.OFF;
        } else if (!inputLinked()) {
            mode = GearboxLamp.SHORT;
        } else if (!cabPresent(level)) {
            mode = GearboxLamp.LONG;
        } else if (regulating()) {
            mode = GearboxLamp.SOLID;
        } else {
            mode = GearboxLamp.PULSE;
        }
        if (mode != lampMode) {
            lampMode = mode;
            sendData();
        }
    }

    /**
     * What a cab is asking for: how hard to pull, and which way.
     *
     * <p><b>Two numbers, one command.</b> A cab has a throttle and a reverser and hands both over
     * unchanged; the gearbox owns the sign. A request for the other way is not applied, it is
     * remembered: {@link #pendingDirection} holds it while the train runs down, and the tick applies
     * it once the wheels have stopped. That is the whole of "the gearbox reverses": the cab no
     * longer has to sit at a stand waiting for permission, and the drive line still never sees the
     * sign change while it is loaded.
     *
     * <p>Neutral is not a pending state. A cab in the middle is not asking to go anywhere, so there
     * is nothing to wait for: the traction comes off at once.
     */
    public void requestDrive(double speedBpt, int direction) {
        this.magnitude = Math.min(MAX_CRUISE, Math.abs(speedBpt));
        int next = Integer.compare(direction, 0);
        if (next == 0) {
            this.pendingDirection = 0;
            this.appliedDirection = 0;
            setTargetSpeed(0);
            return;
        }
        this.pendingDirection = next;
        settle();
    }

    /** The direction now in the shaft: -1, 0 or +1. */
    public int direction() {
        return appliedDirection;
    }

    /** Whether a reversal has been asked for and is waiting for the train to stand. */
    public boolean reversing() {
        return pendingDirection != appliedDirection;
    }

    /** The request as the governor should see it: zero while a reversal is still pending. */
    private void settle() {
        int live = pendingDirection == appliedDirection ? appliedDirection : 0;
        setTargetSpeed(live * magnitude);
    }

    /**
     * Whether the drive line is quiet enough to take the other direction.
     *
     * <p>Both the measured train speed and the last commanded shaft speed, because they answer
     * different questions: a car can be held still on a grade while its wheels are still being
     * turned against the brake, and a shaft can be at zero while the train is still rolling.
     */
    private boolean stood() {
        return Math.abs(actualSpeed) <= DriveControls.STANDSTILL && Math.abs(outputRpm) < 4f;
    }

    /** Wrench-free: set the request, from the panel or from a cab next to it. */
    public void setTargetSpeed(double value) {
        double next = Math.max(-MAX_CRUISE, Math.min(MAX_CRUISE, value));
        if (Math.abs(next - targetSpeed) < 1e-4) {
            return;
        }
        targetSpeed = next;
        notifyUpdate();
        sendData();
    }

    /**
     * Cut traction for a moment; called every tick by a stop marker that is braking this car.
     *
     * <p>Same contract as the cab: no release call to miss, no state to get stuck in.
     */
    public void cutTraction() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        heldUntil = level.getGameTime() + HOLD_TICKS;
        if (!held) {
            held = true;
            governor.reset();
            outputRpm = 0;
            appliedRpm = 0;
            updateGeneratedRotation();
            sendData();
        }
    }

    @Override
    public void initialize() {
        super.initialize();
        if (!hasSource() || getGeneratedSpeed() > getTheoreticalSpeed()) {
            updateGeneratedRotation();
        }
    }

    // ---------------------------------------------------------------- menu

    @Override
    public Component getDisplayName() {
        return Component.translatable("block.create_railway_engineering.train_gearbox");
    }

    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return new TrainGearboxMenu(id, inventory, worldPosition, this, player);
    }

    // ---------------------------------------------------------------- goggles

    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        if (!(getBlockState().getBlock() instanceof TrainGearboxBlock)) {
            return false;
        }
        tooltip.add(GogglePanel.row(Component.translatable(
                "create_railway_engineering.goggles.gearbox.title")));
        // Two lines, one per end, in the order the power runs through the block. Nothing else about
        // the block's shape is described: the rings and the aiming direction were two extra lines of
        // explanation for a reader who only wants the verdict, and the verdict is "is this end
        // connected, yes or no".
        // Two verdicts per end, because "the network is not what it should be" is a different fault
        // from "there is nothing there": the split this block performs only works if the input side
        // holds the source and nothing else, and the output side holds the bogeys and nothing else.
        tooltip.add(GogglePanel.row(endLine(
                "create_railway_engineering.goggles.gearbox.end.in",
                inputHasBogey
                        ? "create_railway_engineering.goggles.gearbox.end.in.bogey"
                        : inputLinked()
                                ? "create_railway_engineering.goggles.gearbox.end.in.linked"
                                : "create_railway_engineering.goggles.gearbox.end.in.missing",
                END_IN)));
        tooltip.add(GogglePanel.row(endLine(
                "create_railway_engineering.goggles.gearbox.end.out",
                outputBlocked
                        ? "create_railway_engineering.goggles.gearbox.end.out.source"
                        : bogeyCount > 0
                                ? "create_railway_engineering.goggles.gearbox.end.out.linked"
                                : bogeyBeside
                                        ? "create_railway_engineering.goggles.gearbox.end.out.axle"
                                        : "create_railway_engineering.goggles.gearbox.end.out.missing",
                END_OUT)));
        tooltip.add(GogglePanel.row(Component.translatable(
                "create_railway_engineering.goggles.gearbox.target",
                format(targetMps()))));
        tooltip.add(GogglePanel.row(Component.translatable(
                "create_railway_engineering.goggles.gearbox.actual",
                format(actualMps()))));
        tooltip.add(GogglePanel.row(Component.translatable(
                "create_railway_engineering.goggles.gearbox.output",
                Math.round(Math.abs(outputRpm)))));
        if (held) {
            tooltip.add(GogglePanel.row(Component.translatable(
                            "create_railway_engineering.goggles.gearbox.held")
                    .withStyle(ChatFormatting.RED)));
        } else if (clutchOpen) {
            // The output is already reading zero; this line says why, which is the one thing the
            // reading cannot: the handle is centred and the capacity chain is cut with it.
            tooltip.add(GogglePanel.row(Component.translatable(
                    "create_railway_engineering.goggles.gearbox.clutch.open")));
        } else if (isOverStressed()) {
            // Create's own overload state, in its own colour: the downstream network cannot carry
            // what the bogeys are asking for, so the train will not move until it is lighter.
            tooltip.add(GogglePanel.row(Component.translatable(
                            "create_railway_engineering.goggles.gearbox.overloaded")
                    .withStyle(ChatFormatting.RED)));
        }
        // The strip is on the outside of the block and readable from across the yard, but a player
        // wearing goggles is already being told everything else - naming the rhythm saves them
        // counting flashes to work out which stage the wiring has reached.
        tooltip.add(GogglePanel.row(Component.translatable(
                "create_railway_engineering.goggles.gearbox.lamp",
                Component.translatable(lampKey()))));
        return true;
    }

    /**
     * The language key of the current stage.
     *
     * <p>Written out in full rather than assembled from a prefix and a name: the build's preflight
     * checks that every key in the language files is mentioned somewhere in the source, and a key
     * built by concatenation is invisible to it - the check would report five unused keys and the
     * authors would start deleting ones the game actually needs.
     */
    private String lampKey() {
        return switch (lampMode) {
            case GearboxLamp.SHORT -> "create_railway_engineering.goggles.gearbox.lamp.short";
            case GearboxLamp.LONG -> "create_railway_engineering.goggles.gearbox.lamp.long";
            case GearboxLamp.PULSE -> "create_railway_engineering.goggles.gearbox.lamp.pulse";
            case GearboxLamp.SOLID -> "create_railway_engineering.goggles.gearbox.lamp.solid";
            default -> "create_railway_engineering.goggles.gearbox.lamp.off";
        };
    }

    /**
     * One end of the block: its name in the colour that identifies the end, then its verdict in plain
     * text.
     *
     * <p>Built as two siblings under an empty root on purpose. Appending the verdict to the coloured
     * name would make it a child, and a child inherits the parent's style - the whole sentence would
     * come out blue or yellow. A sibling is visited with the panel's own style instead, so the tail
     * stays grey however the name is coloured.
     */
    private static Component endLine(String endKey, String verdictKey, int colour) {
        return Component.empty()
                .append(Component.translatable(endKey).withStyle(style -> style.withColor(colour)))
                .append(Component.translatable(verdictKey));
    }

    private static String format(double mps) {
        return String.format(Locale.ROOT, "%.1f", mps);
    }

    // ---------------------------------------------------------------- save / sync

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.putDouble(TAG_TARGET, targetSpeed);
        tag.putInt(TAG_DIRECTION, appliedDirection);
        tag.putBoolean(TAG_HELD, held);
        tag.putBoolean(TAG_CLUTCH, clutchOpen);
        // Panel figures travel to the client every time, not only on change: the client has no way
        // to compute them (it has no network and no bogies), so whatever it shows must be sent.
        tag.putFloat("out", outputRpm);
        tag.putFloat("in", inputRpm);
        tag.putFloat("actual", (float) actualSpeed);
        tag.putInt("bogeys", bogeyCount);
        tag.putFloat("capacity", upstreamCapacity);
        tag.putBoolean("srcLinked", sourceLinked);
        tag.putBoolean("inBogey", inputHasBogey);
        tag.putBoolean("outBlocked", outputBlocked);
        tag.putBoolean("outNear", bogeyBeside);
        tag.putInt("lamp", lampMode);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        targetSpeed = Math.max(-MAX_CRUISE, Math.min(MAX_CRUISE, tag.getDouble(TAG_TARGET)));
        // A save from before the gearbox owned the direction has no tag; the sign of the target is
        // then the only evidence of which way it was going, and it is the right evidence.
        appliedDirection = tag.contains(TAG_DIRECTION)
                ? tag.getInt(TAG_DIRECTION)
                : (int) Math.signum(targetSpeed);
        pendingDirection = appliedDirection;
        magnitude = Math.min(MAX_CRUISE, Math.abs(targetSpeed));
        held = tag.getBoolean(TAG_HELD);
        // Saves from before the clutch have no tag. The reverser already says what the answer was:
        // a centred handle is an open clutch, and that is the only route into the state.
        clutchOpen = tag.contains(TAG_CLUTCH)
                ? tag.getBoolean(TAG_CLUTCH)
                : held || appliedDirection == 0;
        outputRpm = tag.getFloat("out");
        inputRpm = tag.getFloat("in");
        actualSpeed = tag.getFloat("actual");
        bogeyCount = tag.getInt("bogeys");
        upstreamCapacity = tag.getFloat("capacity");
        sourceLinked = tag.getBoolean("srcLinked");
        inputHasBogey = tag.getBoolean("inBogey");
        outputBlocked = tag.getBoolean("outBlocked");
        bogeyBeside = tag.getBoolean("outNear");
        lampMode = tag.getInt("lamp");
    }

    /** Diagnostic string for the probe command. */
    public String describe() {
        return String.format(Locale.ROOT,
                "gearbox facing=%s target=%.2f bpt actual=%.2f bpt in=%.0f rpm out=%.0f rpm "
                        + "bogeys=%d cap=%.0f src=%s in-path=%s in-src=%s out-to=%s shaft=%s path=%s "
                        + "adj=%s drive=%s mount=%s blocks=%d car-bogeys=%d held=%s over=%s "
                        + "lamp=%s walk=%s dir=%d%s clutch=%s",
                outputFace(), targetSpeed, actualSpeed, inputRpm, outputRpm,
                bogeyCount, upstreamCapacity, inputLinked() ? "yes" : "no", inputPathAnswer(),
                inputSourceAt == null ? "none" : "src@" + inputSourceAt.toShortString(),
                blockName(outputPos()), shaftAnswer(), pathAnswer(), adjacentBogeys(),
                driveFromNetwork ? "network" : "line",
                carId == null ? "world" : "car:" + carId.toString().substring(0, 8),
                blocks.size(), carBogeys,
                held, isOverStressed(), GearboxLamp.name(lampMode), walkList(),
                appliedDirection, reversing() ? " pending=" + pendingDirection : "",
                clutchOpen ? "open" : "engaged");
    }

    /**
     * Whether the block in front of the output face carries a shaft <em>towards</em> this gearbox.
     *
     * <p>Printed beside the block's name because the name alone cannot settle the question a fitter
     * is actually asking. {@code out-to=shaft shaft=yes} is a wired output;
     * {@code out-to=shaft shaft=no:north} is a shaft socketed into the wrong face - visible, and
     * carrying nothing. {@code no-rotate} means the block there is not a kinetic block at all, and
     * {@code air} means the output points at nothing.
     */
    /** Which of the six faces have a physical bogey bolted to them, for the probe line. */
    private String adjacentBogeys() {
        StringBuilder sb = new StringBuilder();
        for (Direction direction : Direction.values()) {
            BlockEntity be = blockAt(worldPosition.relative(direction));
            if (be == null || be.isRemoved() || !isBogey(be)) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(direction.getSerializedName());
        }
        return sb.length() == 0 ? "-" : sb.toString();
    }

    private String shaftAnswer() {
        BlockEntity be = blockAt(outputPos());
        if (be == null) {
            return "air";
        }
        if (!(be.getBlockState().getBlock() instanceof IRotate)) {
            return "no-rotate";
        }
        // Asked of the neighbour, about the face pointing back at this block. A bogey is no exception
        // any more: it answers yes only at the ends of its own axle, and "bolted to the housing" is a
        // mounting with no drive path, which is exactly what this field has to report.
        Direction towards = outputFace().getOpposite();
        return hasShaft(be, towards) ? "yes" : "no:" + towards.getSerializedName();
    }

    /**
     * The state of the output's drive path, as one field: {@code ok}, {@code none}, or
     * {@code source@x,y,z}.
     *
     * <p>Separate from {@code bogeys=} because the two failure modes are different faults with
     * different fixes. {@code none} is a broken or missing drive line; {@code source@...} is a drive
     * line that a motor has been spliced into, so the motor drives the wheels and the governor does
     * not. Both read as {@code bogeys=0} to the panel, and only this field says which one it is.
     */
    private String pathAnswer() {
        if (outputSourceAt != null) {
            return "source@" + outputSourceAt.toShortString();
        }
        return downstream.isEmpty() ? "none" : "ok";
    }

    /** The input half of {@link #pathAnswer()}, by the same three states. */
    private String inputPathAnswer() {
        if (inputBogeyAt != null) {
            return "bogey@" + inputBogeyAt.toShortString();
        }
        return inputLinked() ? "ok" : "none";
    }

    /**
     * The bogeys the output walk actually reached, as coordinates.
     *
     * <p>Printed because "bogeys connected" is otherwise an unfalsifiable claim: the number says
     * three and the player says the output face points at air, and without the positions there is no
     * way to tell which of the two is looking at the wrong thing. Sub-level coordinates, which is
     * what the block itself works in.
     */
    private String walkList() {
        if (downstream.isEmpty()) {
            return "-";
        }
        StringBuilder out = new StringBuilder();
        for (BlockEntity bogey : downstream) {
            if (out.length() > 0) {
                out.append(',');
            }
            out.append(bogey.getBlockPos().toShortString());
        }
        return out.toString();
    }

    /** Whether the gearbox is bolted into a Sable sub-level (a physical car) rather than the world. */
    public boolean onCar() {
        return carId != null;
    }

    /** Physical bogeys inside this gearbox's own sub-level, reachable by a shaft or not. */
    public int carBogeys() {
        return carBogeys;
    }

    /** Whether the bogeys were found through the output's network rather than by walking its face. */
    public boolean drivesFromNetwork() {
        return driveFromNetwork;
    }

    /**
     * Whether this gearbox can actually turn its car's wheels.
     *
     * <p><b>All three links, not just one.</b> A gearbox with no source is a housing; a gearbox
     * whose output reaches no bogey is a housing too, and a car in the world rather than on a plot
     * has no wheels of ours to turn. Asking only whether a gearbox exists is what makes a car with
     * a disconnected drive shaft look like a locomotive - and then look like a broken one when it
     * does not pull.
     *
     * <p>This is the honest answer to "is this car a wagon": the physical chain, not an intention.
     * A locomotive whose drive has been unbolted is a wagon with a cab on it, and saying so is more
     * useful than reporting the cab.
     */
    public boolean drivesTrain() {
        return onCar() && carBogeys > 0 && inputLinked();
    }

    /**
     * The torque the output is carrying at this instant, in Create's stress units.
     *
     * <p><b>Why this is asked of the network rather than of the train.</b> "This engine is switching
     * in" and "this engine is pulling" are two different claims, and only the second one is worth a
     * gauge. The network answers the second directly: every bogey in the drive line reports the
     * stress it draws, the network adds them up, and a sum of zero means the shaft is turning under
     * no load - an engine that has been switched in but is being carried, or one whose throttle is
     * shut and whose wheels are being pushed along by the rest of the train.
     *
     * <p>A gearbox that is not turning generates nothing, and nothing is asked of it: the answer is
     * zero without consulting the network, which is also what keeps this cheap enough to poll.
     */
    public float outputStress() {
        Level level = getLevel();
        if (level == null || level.isClientSide || bogeyCount == 0) {
            return 0;
        }
        if (Math.abs(outputRpm) < OUTPUT_MIN) {
            return 0;
        }
        KineticNetwork network = getOrCreateNetwork();
        if (network == null) {
            return 0;
        }
        return Math.max(0, network.calculateStress());
    }

    /**
     * How hard this drive line is working, as a percentage of what its source can supply.
     *
     * <p><b>A ratio rather than a number of stress units.</b> Stress is a unitless quantity whose
     * magnitude depends on the bogey, the speed and the mass, so "384" tells a driver nothing while
     * "seventy per cent of what the engine can deliver" tells him exactly one useful thing: whether
     * the locomotive is near its limit. Create uses the same ratio for overstress, so a hundred per
     * cent here and a red shaft in the world are the same statement.
     *
     * <p>Rounding down matters at the top end: a drive line sitting at 99.6% is at its limit and
     * would read as 99 with a plain round, which reads as headroom.
     */
    public int outputLoad() {
        float stress = outputStress();
        if (stress <= 0) {
            return 0;
        }
        float supply = Math.max(1f, upstreamCapacity);
        int percent = (int) Math.floor(stress / supply * 100.0);
        return Math.max(1, Math.min(100, percent));
    }

    /**
     * The stress already standing on the source's own network, in Create's stress units.
     *
     * <p><b>What this is and is not.</b> The gearbox declares no stress impact, so the train never
     * appears on this figure: this is what the source is carrying <em>besides</em> the locomotive -
     * a pump, a workshop, a second gearbox on the same shaft. It is the one reading that answers
     * "is the engine already busy", which no figure on the output side can answer.
     *
     * <p>Read from the network rather than from the capacity, because {@code calculateCapacity}
     * sums what the sources could give and says nothing about what is being spent.
     */
    public float supplyStress() {
        if (getLevel() == null) {
            return 0;
        }
        BlockEntity be = blockAt(inputPos());
        if (!(be instanceof KineticBlockEntity kinetic) || be.isRemoved() || !kinetic.hasNetwork()) {
            return 0;
        }
        try {
            KineticNetwork network = kinetic.getOrCreateNetwork();
            return network == null ? 0 : Math.max(0, network.calculateStress());
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /**
     * How much of the source's rated power the drive line is actually using, as a percentage.
     *
     * <p><b>Why this is not the same number as {@link #outputLoad()}.</b> Torque utilisation and
     * power utilisation are two different questions, and the two answers are what diagnose a train
     * that will not reach its speed. Power is torque times speed, so the ratio here is the load
     * percentage multiplied by how far up the shaft is to its ceiling:
     *
     * <ul>
     *   <li>high torque, low power - the shaft is slow: starting, climbing, or held by something
     *       that is not the rating;</li>
     *   <li>low torque, high power - running light at speed;</li>
     *   <li>both at a hundred - the machine is at its limit on both counts, which is where a
     *       rating set from {@link DriveControls#theoreticalMaxMps()} puts it on level track.</li>
     * </ul>
     *
     * <p>Unit-free on purpose: Create's stress is dimensionless, so there is no wattage to quote
     * and a made-up one would be worse than a ratio.
     */
    public int powerLoad() {
        float stress = outputStress();
        if (stress <= 0 || upstreamCapacity <= 0) {
            return 0;
        }
        double shaft = Math.abs(outputRpm) / Math.max(1f, maxRpm());
        int percent = (int) Math.floor(stress / upstreamCapacity * shaft * 100.0);
        return Math.max(0, Math.min(100, percent));
    }

    /** The fastest this drive line can take a train, metres per second; see the console's rating. */
    public double theoreticalMps() {
        return DriveControls.theoreticalMaxMps();
    }

    /**
     * The block the output face touches. Nothing further along the axis, deliberately.
     *
     * <p>Create's own propagation only ever considers the six face neighbours
     * ({@code RotationPropagator.getPotentialNeighbourLocations} iterates
     * {@code Iterate.directions}) and requires the two blocks' shaft directions to meet
     * ({@code getRotationSpeedModifier}'s {@code connectedByAxis}). Anything Two blocks away is not
     * two blocks away is joined to nothing, whatever it looks like from the outside.
     *
     * <p>So this is the first thing to read when a gearbox reports no bogeys: if it names the bogey
     * block the face is right and the walk is at fault; if it names air or a shaft that leads
     * nowhere, the gearbox is pointed somewhere else and a wrench fixes it faster than any amount of
     * code reading.
     */
    private BlockPos outputPos() {
        return worldPosition.relative(outputFace());
    }

    /** Registry path of whatever sits at a position, or {@code air}. Diagnostics only. */
    private String blockName(BlockPos pos) {
        // Through blockAt first so a car's local coordinates are read from its own sub-level; the
        // level lookup afterwards is only for the ordinary case of a gearbox standing in the world.
        BlockEntity be = blockAt(pos);
        BlockState state = be != null ? be.getBlockState()
                : getLevel() == null ? null : getLevel().getBlockState(pos);
        return state == null ? "?"
                : net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
    }
}
