package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.block.DriverCabBlock;
import com.echorbit.railwayengineering.logic.CabControl;
import com.echorbit.railwayengineering.logic.CabNumbers;
import com.echorbit.railwayengineering.logic.CabPanel;
import com.echorbit.railwayengineering.logic.Consist;
import com.echorbit.railwayengineering.logic.DriveControls;
import com.echorbit.railwayengineering.logic.ExhaustGovernor;
import com.echorbit.railwayengineering.logic.GogglePanel;
import com.echorbit.railwayengineering.logic.NameRules;
import com.echorbit.railwayengineering.logic.SableBogeys;
import com.echorbit.railwayengineering.logic.SimuRailBridge;
import com.echorbit.railwayengineering.logic.SwitchLink;
import com.echorbit.railwayengineering.logic.channel.ChannelPort;
import com.echorbit.railwayengineering.logic.channel.ChannelPorts;
import com.echorbit.railwayengineering.logic.rail.StationIndex;
import com.echorbit.railwayengineering.menu.DriverCabMenu;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.content.redstone.link.RedstoneLinkNetworkHandler.Frequency;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.createmod.catnip.data.Couple;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Container;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import com.echorbit.railwayengineering.network.CabSwitchKeyPayload;
import com.echorbit.railwayengineering.network.StationApproachPayload;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Block entity of the train operating console: a throttle, a reverser, a brake, six named
 * switches, a key and an emergency button.
 *
 * <p><b>A controller, not a source.</b> The train is turned by whatever power source the player has
 * built - a motor, a steam engine, anything Create or its addons provide - and that rotation reaches
 * the bogeys through a train gearbox. The console's job is to say how fast, and nothing else: it has
 * no shaft, generates no stress, and cannot move a train on its own. Fitting one without a gearbox
 * beside it is therefore a console that commands nothing, which is stated on the panel rather than
 * hidden behind a shaft that pretends to be an engine.
 *
 * <p><b>Three handles, three meanings.</b> The throttle is a power demand, 0..1, which the gearbox
 * turns into a shaft speed for the speed it is asked to hold. The reverser is a direction, and only
 * a direction: it is per desk on purpose, because on a double-ended locomotive the two ends' "forward"
 * are opposite, so copying it across the consist - as the throttle and the brake are copied - would
 * have the far end driving backwards. The brake is a train-pipe demand and is applied to every bogey
 * of the consist through SimuRail's remote brake override, which is the same channel the redstone
 * signal above a bogey feeds; see {@link #applyBrake}.
 *
 * <p><b>The throttle and the brake cannot both be working.</b> A handle asking for power while the
 * brake is applied asks the gearbox to fight the brake, and whichever refreshes last wins. So the
 * brake outranks the throttle in {@link #targetMps}, and the panel says so. This is the real
 * interlock on a locomotive, not a convenience.
 *
 * <p><b>The interlock is pushed in, not looked for.</b> A console cannot find the train it is on: the
 * block entity lives in a Sable sub-level and has no way to walk out to the world through the car it
 * belongs to. The stop marker, which is an ordinary world block and already scans bogeys, calls
 * {@link #cutTraction()} while it holds the rake.
 */
public class DriverCabBlockEntity extends SmartBlockEntity
        implements MenuProvider, IHaveGoggleInformation {

    private static final String TAG_POWER = "power";
    private static final String TAG_BRAKE = "brake";
    private static final String TAG_REVERSER = "reverser";
    private static final String TAG_STEPPED = "stepped";
    private static final String TAG_MAX = "maxMps";
    /** Whether the rating is computed from the driveline instead of being a plate value. */
    private static final String TAG_MAX_AUTO = "maxAuto";
    private static final String TAG_SW_ON = "swOn";
    /** Six names, one per cap, keyed {@code swName0} .. {@code swName5}. */
    private static final String TAG_SW_NAME = "swName";

    /** Six flags: whether each cap ignores the redstone link range. Keyed {@code swFar0} .. */
    private static final String TAG_SW_FAR = "swFar";

    /** How often an unlimited cap repeats its strength, in ticks. One second. */
    private static final int FAR_PERIOD = 20;
    /** How often the measured speed is repeated to watching clients, in ticks. */
    private static final int SPEED_PERIOD = 5;
    /** Two frequency items per cap, keyed {@code swFreq0} .. {@code swFreq11}. */
    private static final String TAG_SW_FREQ = "swFreq";
    /** Which engine key is latched: 0 run, 1 idle, 2 stop. */
    private static final String TAG_ENGINE = "engKey";
    /** The engine group's label, so the panel's cell and page read the same on both sides. */
    private static final String TAG_ENGINE_NAME = "engName";
    /** The engine group's two address wells, keyed {@code engFreq0} and {@code engFreq1}. */
    private static final String TAG_ENGINE_FREQ = "engFreq";
    /** Whether the engine group ignores the link range. */
    private static final String TAG_ENGINE_FAR = "engFar";
    /** AFN's device id for this console; the six endpoints derive their own from it. */
    private static final String TAG_DEVICE = "device";
    private static final String TAG_AUTH = "auth";
    private static final String TAG_KEY_OWNER = "keyOwner";
    private static final String TAG_KEY_NAME = "keyName";

    /**
     * The car the key was issued on, as the sub-level id it sat in.
     *
     * <p>Stored beside the key so that the key can be told apart from a copy of itself. See
     * {@link #verifyKey()}: a blueprint copies the whole payload, key included, and a key that
     * travels to a new locomotive is the original owner's authority handed to a car they may never
     * have seen. Absent on saves written before this was recorded.
     */
    private static final String TAG_KEY_CAR = "keyCar";

    /** The old seven-position handle, read once so a world built before 1.21 keeps its setting. */
    private static final String TAG_LEGACY_NOTCH = "notch";

    private static final String TAG_HELD = "held";
    private static final String TAG_CAB = "cab";
    private static final String TAG_CAB_NAME = "cabName";
    private static final String TAG_TRAIN = "train";
    private static final String TAG_TRAIN_NAME = "trainName";
    private static final String TAG_LEAD = "lead";
    private static final String TAG_ACTIVE_END = "activeEnd";

    /** Whether this locomotive's traction is switched out; see {@link #tractionCut}. */
    private static final String TAG_TRACTION_CUT = "tractionCut";

    /** Whether this locomotive is cut out of the train pipe; see {@link #brakeCut}. */
    private static final String TAG_BRAKE_CUT = "brakeCut";

    /**
     * Which end of the locomotive holds the authority, kept on <b>one</b> desk only.
     *
     * <p>See {@link #resolveAuthority()}: an end number rather than a flag per desk, so there is
     * exactly one answer to copy rather than two flags to keep in agreement.
     */
    private static final String TAG_AUTHORITY_END = "authorityEnd";

    /** Which end of its locomotive this desk is: 1 for Ⅰ, 2 for Ⅱ. Absent on older saves. */
    private static final String TAG_END_ORDER = "endOrder";

    /** When this desk was put down, in game ticks. Order of placing decides which end is Ⅰ. */
    private static final String TAG_PLACE_ORDER = "placeOrder";
    private static final String TAG_SHOWN_LEAD = "shownLead";
    private static final String TAG_SHOWN_LEAD_NO = "shownLeadNo";
    private static final String TAG_SHOWN_SIZE = "shownSize";
    private static final String TAG_SHOWN_LINKED = "shownLinked";
    /** Measured speed, m/s, riding on the block entity's data so the client can draw it. */
    private static final String TAG_ACTUAL = "actual";

    /** Longest train number accepted from a name tag; a panel is not a sign. */

    /**
     * How long a cut survives without being refreshed, in ticks.
     *
     * <p>Three, the same margin SimuRail uses for its own two-tick overrides with a tick to spare:
     * the marker refreshes every tick, so anything above two leaves room for one missed tick between
     * two levels whose tick order is not guaranteed.
     */
    private static final int HOLD_TICKS = 3;

    // ---------------------------------------------------------------- handles

    /** Throttle position, 0..1 of {@link #maxMps}. */
    private double power;

    /** Brake handle, 0..1 of full service. */
    private double brake;

    /**
     * The brake step last written to the bogeys, 0..15.
     *
     * <p>Kept because the bogey's override is a lease that runs out on its own: releasing it is a
     * call, not the absence of one, and a desk that simply stopped writing would leave the blocks
     * on for the rest of the lease while the throttle was already open.
     */
    private int appliedBrake;

    /** Reverser: -1 reverse, 0 neutral, +1 forward. */
    private int reverser;

    /** Whether the throttle answers in nine detents or continuously. */
    private boolean stepped;

    /** Speed the throttle's far end asks for, blocks per second. */
    private double maxMps = DriveControls.DEFAULT_MAX_MPS;

    /**
     * Whether {@link #maxMps} is computed from the driveline rather than being a plate value.
     *
     * <p><b>Automatic is the default, and the honest reading.</b> Speed is commanded as a shaft
     * speed, so the top speed of a locomotive is a property of the driveline, not of the driver: the
     * rating should be the speed the machine can actually reach, and a round number typed in by hand
     * is usually wrong in one direction or the other. Dragging the slider means "no, I am limiting
     * this engine", which turns the computation off until the plate is handed back.
     */
    private boolean maxAuto = true;

    /** Whether each cap is switched on. */
    private final boolean[] switchOn = new boolean[CabPanel.SWITCHES];

    /**
     * Whether the key is authenticated.
     *
     * <p><b>Off by default, because a single-player world has nobody to authenticate against.</b>
     * Turned on, the console remembers one driver and refuses everybody else; that is a server
     * concern, so it is a setting rather than the out-of-the-box behaviour.
     */
    private boolean authEnabled;

    /** The registered driver, or null when nobody is registered. Server-authoritative. */
    private UUID keyOwner;

    /** The registered driver's name, carried so the panel can say who it is. */
    private String keyOwnerName = "";

    /** The car the key was issued on; null when it has never been recorded. Server-only. */
    private UUID keyCar;

    /**
     * Whether the key has been checked against the car it is on since this cab loaded.
     *
     * <p>Not saved. The answer is about the world the cab is standing in, and it can only be given
     * once the sub-level is known - which is not the same tick the payload is read on.
     */
    private boolean keyVerified;

    /**
     * What the player calls each cap, or empty for "unnamed" - in which case the panel shows the
     * function instead. A name is a label, never an address: nothing in the block dispatches on it,
     * so renaming a switch cannot break a wiring.
     */
    private final String[] switchName = new String[CabPanel.SWITCHES];

    /**
     * The two frequency items of each cap, in order: {@code index * 2} then {@code index * 2 + 1}.
     *
     * <p><b>Stored here rather than in a Create behaviour.</b> A {@code LinkBehaviour} writes its
     * pair into two flat keys of whatever tag it is given, so six of them on one block would all
     * read back the last one's frequency. Owning the stacks means the panel, the network and AFN all
     * read one array, and there is nothing to keep in step but this.
     */
    private final ItemStack[] switchFreq = new ItemStack[CabPanel.SWITCHES * 2];

    /**
     * Whether each cap ignores Create's link range, or empty for "respect it".
     *
     * <p>A property of the cap, not of the console: a yard cap talking to a signal at the far end of
     * the yard wants the whole map, while the one switching a lamp on its own car does not.
     */
    private final boolean[] switchFar = new boolean[CabPanel.SWITCHES];

    /** One link per cap, or null until the console is loaded on a server. Not persisted. */
    private final SwitchLink[] switchLink = new SwitchLink[CabPanel.SWITCHES];

    /** One AFN endpoint per cap, created on the server and closed when the console goes away. */
    private final ChannelPort[] switchPort = new ChannelPort[CabPanel.SWITCHES];

    /**
     * Which engine key is latched: run, idle or stop.
     *
     * <p><b>Stored, and defaulted to stop.</b> The three keys are one control - exactly one of them
     * is down at a time - and the latched key is what the shared address transmits. The default is
     * stop rather than run because a console that has just been wired up must not hand a parked
     * locomotive full power the moment a receiver is placed next to the engine; the driver presses
     * run when he means it. A world written before the keys existed reads this default too, which
     * is the safe half of the same coin.
     */
    private int engineKey = CabPanel.ENGINE_STOP;

    /** The engine group's player-given name, or empty for "call it the diesel". */
    private String engineName = "";

    /** The two frequency items of the engine group's address, in slot order. Never null. */
    private final ItemStack[] engineFreq = {ItemStack.EMPTY, ItemStack.EMPTY};

    /** Whether the engine group ignores the link range, as a cap can. */
    private boolean engineFar;

    /** One link for the engine group, or null until the console is loaded on a server. */
    private SwitchLink engineLink;

    /** One AFN endpoint for the engine group, closed when the console goes away. */
    private ChannelPort enginePort;

    /** AFN's device id, allocated on first use and kept so a reload is not a new device. */
    private UUID deviceId;

    /** Ticks since the unlimited caps last repeated their strength, see {@link #reassertFar}. */
    private int farTimer;
    /** Ticks since the measured speed was last repeated to clients. */
    private int speedTimer;

    /**
     * Suppresses the lever click while an instruction is being carried out for the settings panel.
     *
     * <p>Not persisted: it is raised and lowered inside one call on the server thread, and a save
     * that happened to catch it raised would only silence the next click after a reload.
     */
    private boolean quiet;

    // ---------------------------------------------------------------- identity

    /** This locomotive's number, {@code L000001}, or empty until it has been allocated. */
    private String cabName = "";
    private String cabNumber = "";

    /**
     * Whether the number has been checked against its owner since this cab last loaded.
     *
     * <p>Not saved: the answer is about this world's save data, which a reload can change. Checking
     * once is enough because a number is only ever duplicated by duplication, and a cab that keeps
     * ticking is not being copied again. The check is skipped only while the number still stands, so
     * a cab whose number is cleared gets looked at afresh.
     */
    private boolean numberVerified;

    /** The train number the locomotive is running under, e.g. {@code T000001}. */
    /** The player's name for the train; empty means "show the number". */
    private String trainName = "";
    private String trainNumber = "";

    /** Whether this desk asks to drive its consist. */
    private boolean leadClaim;

    /**
     * Whether this end is the one in charge on its locomotive.
     *
     * <p><b>A copy, not the record.</b> The authority itself is one end number kept by one desk on
     * the locomotive, see {@link #resolveAuthority()}. This flag is what that number works out to
     * <i>for this desk</i>, and it exists because the panel, the goggles and the renderer all ask a
     * per-desk question on both sides. Nothing decides anything from it: it is written from the
     * record once a tick, so two desks cannot disagree about who is driving for longer than a tick.
     */
    private boolean activeEnd;

    /**
     * The end number in charge, as kept by the book end of this locomotive; meaningless elsewhere.
     *
     * <p>{@link #activeEnd} used to be the record itself - one boolean per desk, repaired by an
     * election that ran until exactly one flag was set. Two flags can disagree, and the repair was
     * itself a decision taken between ticks, so there was a window in which both ends answered; and
     * the repair silently chose the first end whenever the flags were both set or both clear, which
     * is how a driver at the Ⅱ end lost the handles to a desk nobody was standing at.
     *
     * <p>One number, one place. Every other desk derives from it, and the only writer is a deliberate
     * act - taking the key, changing ends, swapping the plates - not a repair loop.
     */
    private int authorityEnd;

    /**
     * Which way this desk's "forward" points in the machine's own counting: {@code +1} or
     * {@code -1}.
     *
     * <p><b>The two ends disagree about forward, and that is not a bug.</b> A double-ended
     * locomotive has a cab at each end looking outward, so the Ⅱ end's "forward" is the Ⅰ end's
     * "backward". The gearbox counts one way only. Everything the driver sees - the reverser's
     * 前进/后退, the handle's angle, the red telltale - is therefore in this desk's frame, and
     * everything handed to the gearbox is in the machine's.
     *
     * <p>Derived on the server once a tick from the two desks' facings, with the Ⅰ end as the
     * reference: the end that carries the number plate defines what the machine calls forward, so
     * the end a driver already trusts keeps the meaning it had. {@code 1} on a single-ended desk,
     * which has no other frame to be measured against.
     */
    private int handleSign = 1;

    /**
     * Which end of its locomotive this desk is, 1 for the Ⅰ end; 0 until it has been resolved.
     *
     * <p><b>Stored, where it used to be computed.</b> The end number used to fall out of the desk's
     * coordinate along the car's long axis, which is deterministic but wrong in the way that
     * matters: it is a fact about the blueprint, not about the locomotive. A player who builds an
     * engine and later decides that the other cab is the Ⅰ end - because that is where the number
     * plate goes, or because that is the end that faces the headshunt - had no way to say so, and
     * worse, mirroring a design flipped every end number in the fleet.
     *
     * <p>The default is still the first desk placed, see {@link #maintainEndOrder()}, so a
     * double-ended engine built end-on works out its ends without being told.
     */
    private int endOrder;

    /**
     * When this desk was put down, in game ticks; {@link #PLACE_UNKNOWN} until known.
     *
     * <p>The order the two desks of a locomotive were placed in is what makes "first one placed is
     * the Ⅰ end" a rule rather than a guess. It is not a coordinate, so it survives the player
     * moving the engine, and it is monotonic per world, so it does not depend on which desk
     * happened to tick first.
     *
     * <p>Zero on a save written before this field existed. Those fall back to coordinate order - the
     * old answer, and the only one available - and are then frozen, so a reload does not shuffle the
     * ends of every engine in the world.
     */
    private long placeOrder = PLACE_UNKNOWN;

    /** Whether traction is cut this tick; mirrored to the client so the panel agrees with the desk. */
    private boolean held;
    /** Server only: game time the current cut expires at. */
    private long heldUntil = Long.MIN_VALUE;

    /** Ticks between approach notices. A fifth of a second reads as continuous at line speed. */
    private static final int APPROACH_PERIOD = 5;

    /** How far ahead a named stop starts being announced, in blocks. */
    private static final double APPROACH_RANGE = 200.0;

    /** How close to this console a player must be for its notice to be his business, in blocks. */
    private static final double NOTICE_REACH = 16.0;

    /** Past this distance behind the train a stop is done being announced, in blocks. */
    private static final double APPROACH_DONE = 8.0;

    /**
     * How far to the side a marker may stand and still be on this train's own road, in blocks, when
     * the station itself does not say how far apart its roads are - one marker, or a station whose
     * markers are too regular for the index to have an axis.
     */
    private static final double LANE_GATE = 2.5;

    /** Where the car was at the last approach sample; NaN until the first. */
    private double noticeX = Double.NaN;
    private double noticeZ = Double.NaN;

    /** The unit vector the car is moving along, from successive samples. */
    private double travelX;
    private double travelZ;

    private int approachTimer;

    /** What the last notice said, so an unchanged approach is not re-sent five times a second. */
    private String noticeKey = "";
    private float noticeAlong = Float.NaN;

    /**
     * Whether the automatic side is working this console's handles.
     *
     * <p><b>Not a second driver.</b> The unit beside this desk writes through this flag into the
     * same throttle and brake a person would move, so what the machine does is what the handles
     * say: the panel shows one set of levers, not two, and the two cannot disagree because there
     * is only one place for them to agree.
     *
     * <p><b>A hand on a driving control clears it.</b> The person in the cab outranks the box,
     * always, and taking a handle is how he says so - there is no separate switch to hunt for and
     * no argument the machine can win. Every driving control goes through {@link #dispatch}, which
     * is therefore where the flag is dropped.
     *
     * <p><b>Not saved.</b> A world that reloaded has nobody's hands on the train; a console that
     * came back claiming to be driven automatically would be a train moving without a command.
     */
    private boolean autoDriven;

    /** Who drives, as the client is told it. */
    private boolean shownLead = true;

    /** The lead's number when this desk is a helper; empty when it is the lead. */
    private String shownLeadNumber = "";

    /** How many locomotives answer to the lead; 1 for a lone engine. */
    private int shownConsistSize = 1;

    /**
     * Measured speed as the client was last told, m/s.
     *
     * <p>Only ever meaningful on the client: the figure is measured against the physical bogeys,
     * which only the server can see, so this is the console's own copy of a number it cannot work
     * out for itself.
     */
    private float shownActual = Float.NaN;

    /** Whether a gearbox stood beside this desk, as the client was last told. */
    private boolean shownLinked;

    /** A gearbox standing next to this desk, or null. */
    private TrainGearboxBlockEntity gearbox;

    /**
     * The locomotive's own exhaust, driven from this desk.
     *
     * <p>One per desk rather than one per car: the two ends of a double-headed locomotive are two
     * machines on two cars, each with its own stack or fan, and each driven by the engine it belongs
     * to. A helper's exhaust therefore answers the helper's own output, not the lead's - which is what
     * an observer would expect of two locomotives working in multiple.
     */
    private final ExhaustGovernor exhaust = new ExhaustGovernor();

    /**
     * Whether this locomotive's traction is switched out, so the engine is a wagon.
     *
     * <p><b>A decision about a machine, made from the lead's console.</b> On a real railway an
     * engine can be isolated and left in the consist as dead weight - a failed unit, a light engine
     * being ferried, a bank engine that is only wanted on one grade. The lead cannot do that by
     * releasing its own handles: the helpers are driven by the lead, not by themselves, so the
     * switch has to be taken from the one console that is doing the driving.
     *
     * <p>Saved with the cab, and unlike the key it is inherited by a copy: whether a locomotive is
     * switched in is how the machine is set up, not who is allowed to drive it. A copied engine
     * that was isolated stays isolated, which is what the player who isolated it would expect.
     */
    private boolean tractionCut;

    /**
     * Whether this locomotive is cut out of the train pipe, so the brake never reaches it.
     *
     * <p><b>The second half of the same idea as {@link #tractionCut}, and a separate switch.</b>
     * Traction isolation makes an engine a wagon; brake isolation makes it a <i>trailing</i> wagon
     * whose wheels are not braked by the train at all. The two are independent on a real locomotive
     * - a unit with seized brakes wants its brake cut and may still be wanted for power, and a dead
     * unit being ferried wants both cut - so they are two switches in the same list rather than one
     * three-state control.
     *
     * <p><b>What it means here.</b> The lead's brake handle is a demand applied to every bogey of
     * the consist through SimuRail's remote override, refreshed every tick. A car cut out of the
     * pipe is skipped by that sweep, its override expires, and its wheels stop being braked. Its
     * own brake cylinder is what is being isolated: nothing else about the car changes.
     *
     * <p><b>Saved and copied with the cab, like the traction switch</b>, and for the same reason:
     * whether a unit is cut out is how the machine is set up, not who is allowed to drive it.
     */
    private boolean brakeCut;

    /** Ticks until the neighbour sweep runs again. */
    private int linkTimer;

    /** How long a gearbox found once is trusted without re-checking, in ticks. */
    private static final int LINK_PERIOD = 20;

    /** "No placing time recorded yet", as opposed to zero, which means "written before we kept it". */
    private static final long PLACE_UNKNOWN = Long.MIN_VALUE;

    public DriverCabBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.DRIVER_CAB.get(), pos, state);
        for (int i = 0; i < switchOn.length; i++) {
            switchPort[i] = ChannelPort.NONE;
        }
        for (int i = 0; i < switchFreq.length; i++) {
            switchFreq[i] = ItemStack.EMPTY;
        }
    }

    // ---------------------------------------------------------------- reading the handles

    /** Throttle position, 0..1. */
    public double power() {
        return power;
    }

    /** Brake handle, 0..1. */
    public double brake() {
        return brake;
    }

    /** Reverser: -1, 0 or +1. */
    public int reverser() {
        return reverser;
    }

    /** Whether the throttle answers in nine detents. */
    public boolean stepped() {
        return stepped;
    }

    /** The throttle's far end, blocks per second. */
    public double maxMps() {
        return maxMps;
    }

    /** Whether that far end is computed from the driveline rather than set by hand. */
    public boolean maxAuto() {
        return maxAuto;
    }

    /** What the driveline can reach, whether or not this desk is following it. */
    public double ratedMaxMps() {
        return DriveControls.theoreticalMaxMps();
    }

    /** The detent the throttle is standing at, 0..8, whichever mode it is in. */
    public int detent() {
        return DriveControls.detent(power);
    }

    public boolean switchOn(int index) {
        return index >= 0 && index < switchOn.length && switchOn[index];
    }

    /** Whether the key is authenticated against a registered driver. */
    public boolean authEnabled() {
        return authEnabled;
    }

    /** The registered driver's name; empty when nobody is registered. */
    public String keyOwnerName() {
        return keyOwnerName;
    }

    /** Whether the acting player is the one this console answers to. */
    public boolean permitted(Player actor) {
        if (!authEnabled || keyOwner == null) {
            return true;
        }
        return actor != null && keyOwner.equals(actor.getUUID());
    }

    /**
     * Speed the gearbox is asked to hold, blocks per second, signed.
     *
     * <p><b>The brake outranks the throttle, and a marker outranks both.</b> Both are written as a
     * zero request rather than by stopping the push, because the gearbox keeps its own interlock and
     * a desk that went on asking for speed while something else braked the rake would leave the two
     * fighting on whichever tick refreshed second.
     */
    public double targetMps() {
        if (held || brake > DriveControls.ZERO) {
            return 0;
        }
        return DriveControls.speed(power, reverser, maxMps);
    }

    /** Whether a stop marker has traction cut right now. */
    public boolean isHeld() {
        return held;
    }

    // ------------------------------------------------------------- automatic side

    /** How far the throttle may move in one automatic step before clients are worth telling. */
    private static final double AUTO_POWER_STEP = 0.01;

    /** The same for the brake, in handle travel; a fiftieth is a hair of the valve's first notch. */
    private static final double AUTO_BRAKE_STEP = 0.02;

    /** Whether the automatic side is working these handles. */
    public boolean autoDriven() {
        return autoDriven;
    }

    /**
     * Whether this locomotive's traction is switched out.
     *
     * <p>Read by the lead when it decides who to ask for speed, and by the window that shows a
     * dispatcher what the consist is made of.
     */
    public boolean tractionCut() {
        return tractionCut;
    }

    /**
     * Whether this locomotive is cut out of the train pipe.
     *
     * <p>Read by the lead when it hands the brake round, and by the window that shows a dispatcher
     * which cars will actually stop the train.
     */
    public boolean brakeCut() {
        return brakeCut;
    }

    /**
     * Whether this locomotive can pull: a source, a gearbox, wheels, and the switch in.
     *
     * <p><b>Asked of the drive line rather than of the cab.</b> A cab is a promise; the gearbox
     * behind it is the machine. A locomotive whose drive shaft was never bolted on, or whose
     * gearbox has lost its source, is a wagon with a desk in it - and on a double-headed train the
     * difference between "the second engine is helping" and "the second engine is being carried" is
     * exactly this question. Switching the traction out answers the same way, so an isolated engine
     * reports as a wagon too, which is what it is.
     */
    public boolean hasTraction() {
        return !tractionCut && gearbox != null && !gearbox.isRemoved() && gearbox.drivesTrain();
    }

    /**
     * How hard this locomotive is pulling at this instant, as a percentage of its source's capacity.
     *
     * <p><b>Nothing about the handles, and nothing about the switch.</b> The gearbox is asked what
     * its output network is carrying; a locomotive that is switched in but asked for no speed, one
     * whose wheels are being pushed by the rest of the train, and one that is merely turning over
     * all answer zero. That is the difference between a list that says what a train is made of and
     * one that says what it is doing.
     */
    public int driveLoad() {
        if (tractionCut || gearbox == null || gearbox.isRemoved()) {
            return 0;
        }
        return gearbox.outputLoad();
    }

    /**
     * Switch this locomotive's traction in or out.
     *
     * <p>Called on the machine being switched, from the lead's console - never on itself by
     * accident, because a lead that isolates itself leaves the train with no engine and the only
     * symptom is a train that will not move. The request is zeroed at once rather than on the next
     * tick, so an engine switched out under a running train stops pulling now; until the lead's own
     * next push it would otherwise keep the speed it was last given.
     */
    public void applyTractionCut(boolean value) {
        if (tractionCut == value) {
            return;
        }
        tractionCut = value;
        setChanged();
        notifyUpdate();
        sendData();
        if (value && gearbox != null && !gearbox.isRemoved()) {
            gearbox.requestDrive(0, 0);
        }
    }

    /**
     * Cut this locomotive out of the train pipe, or put it back in.
     *
     * <p><b>No interlock here, on purpose.</b> The traction switch zeroes the drive because a
     * switched-out engine that went on pulling would be a lie; a brake has no such request to
     * cancel. What the caller must decide is whether cutting a live brake is safe, and that is a
     * question about the train, not about this car - so it is asked by the console that can see the
     * whole rake, and this method only does what it is told.
     */
    public void applyBrakeCut(boolean value) {
        if (brakeCut == value) {
            return;
        }
        brakeCut = value;
        setChanged();
        notifyUpdate();
        sendData();
        // The override for this car is refreshed every tick; releasing it now rather than letting it
        // expire keeps "cut" and "the wheels are free" the same event.
        if (value) {
            releaseBrake();
        }
    }

    /**
     * Let go of this locomotive's brake for one moment, so a cut-out car stops being braked at once.
     *
     * <p>An override is timestamped and refreshed per tick, which is what makes cutting work at all;
     * but the last refresh is still in force, so a car would keep its brake for the remainder of the
     * refresh window. One zero demand per bogey closes that window now.
     */
    private void releaseBrake() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        UUID car = SableBogeys.subLevelOf(level, this);
        if (car == null) {
            return;
        }
        // The brake is applied by the lead's desk, not by this one, and SimuRail keys an override by
        // the controller that wrote it: releasing with the wrong position would remove nothing.
        BlockPos controller = worldPosition;
        DriverCabBlockEntity lead = consist().lead();
        if (lead != null) {
            controller = lead.getBlockPos();
        }
        for (SableBogeys.Bogey bogey : SableBogeys.inCar(level, car)) {
            SimuRailBridge.release(bogey.entity(), controller);
        }
    }

    /**
     * Hand these handles to the automatic side, or refuse.
     *
     * <p>The same three questions a person is asked: am I the engine that drives, is this the end
     * that answers, and is there a gearbox for the handles to reach. A unit that asked to drive a
     * helper's console, or the locked end of its own, would be a second set of handles writing into
     * a train somebody else is driving - which is the whole thing the one-driver rule exists for.
     *
     * <p>Traction already cut is a refusal as well: a train held by a marker is not available to be
     * taken over, and the unit waits at the platform rather than trying to pull away from it.
     */
    public boolean beginAuto() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return false;
        }
        if (!isLead() || !activeEnd || !linkedToGearbox() || held) {
            return false;
        }
        autoDriven = true;
        return true;
    }

    /**
     * Take the handles back, without moving them.
     *
     * <p>Where they are left is the caller's decision, because the reasons differ: a train that
     * arrived should keep its brake on, while a driver who has just taken the throttle is entitled
     * to find it where he left it.
     */
    public void endAuto() {
        autoDriven = false;
    }

    /**
     * Put the throttle at a position, on the automatic side's behalf.
     *
     * <p><b>Quantised, unlike a hand.</b> Every change here ends in {@code sendData}, which carries
     * the whole console to every client that has one loaded; a controller correcting a fraction of
     * a percent twenty times a second would spend more bandwidth on the handle than the train is
     * worth. A hundredth of the travel is under what the model's lever can show.
     */
    public void autoPower(double value) {
        double next = DriveControls.clamp01(value);
        if (Math.abs(next - power) >= AUTO_POWER_STEP) {
            applyPower(next);
        }
    }

    /** The same for the brake, in handle travel. */
    public void autoBrake(double value) {
        double next = DriveControls.clamp01(value);
        if (Math.abs(next - brake) >= AUTO_BRAKE_STEP) {
            applyBrakeValue(next);
        }
    }

    /**
     * Move the reverser on the automatic side's behalf.
     *
     * <p>The throttle is shut first rather than refused: the controller has already stopped the
     * train before it asks for this, and a reverser that refused because a hundredth of throttle
     * was left on would leave the unit stuck in the wrong direction with no way to say why.
     */
    public void autoReverser(int value) {
        int next = Integer.compare(value, 0);
        if (next == reverser) {
            return;
        }
        if (power > DriveControls.ZERO) {
            applyPower(0);
        }
        applyReverser(next);
    }

    /**
     * Whether a gearbox is fitted beside this desk.
     *
     * <p><b>Not a convenience: the desk is useless without one.</b> Nothing here generates rotation,
     * so a cab with no gearbox beside it is a handle that commands nothing.
     */
    public boolean linkedToGearbox() {
        Level level = getLevel();
        if (level != null && level.isClientSide) {
            return shownLinked;
        }
        return gearbox != null && !gearbox.isRemoved();
    }

    /**
     * The gearbox beside this desk, or null.
     *
     * <p>Exposed for the exhaust governor, which reads the measured speed and the output load off it;
     * everything else asks {@link #linkedToGearbox} or goes through the drive line.
     */
    public TrainGearboxBlockEntity gearbox() {
        return gearbox;
    }

    /** This desk's exhaust governor, for the diagnostic command. */
    public ExhaustGovernor exhaust() {
        return exhaust;
    }

    /** The locomotive number, {@code L000001}; empty until allocated. */
    /** The player's name for switch {@code index}, or empty. */
    public String switchName(int index) {
        if (index == CabPanel.ENGINE_CAP) {
            return engineName == null ? "" : engineName;
        }
        if (index < 0 || index >= switchName.length) {
            return "";
        }
        return switchName[index] == null ? "" : switchName[index];
    }

    /**
     * Rename this locomotive.
     *
     * <p>Per engine rather than per consist: two engines coupled together are still two engines, and
     * a dispatcher needs to tell them apart. The number is untouched - see {@link #cabName()}.
     *
     * <p>An empty name is accepted and means "go back to the number", which is the only way to undo
     * a name. It is not a refusal: a player who clears the field is asking for the default, not
     * making a mistake.
     */
    public String renameCab(String raw, Player actor) {
        String lock = settingsLock(actor);
        if (lock != null) {
            return lock;
        }
        String name = NameRules.clean(raw);
        if (!name.equals(cabName)) {
            cabName = name;
            notifyUpdate();
            sendData();
        }
        return null;
    }

    /**
     * Rename the train.
     *
     * <p>Shared, because a train number is the consist's identity: the helpers report it too, and a
     * train whose two ends disagree is a train whose dispatcher cannot find it.
     */
    public String renameTrain(String raw, Player actor) {
        String lock = settingsLock(actor);
        if (lock != null) {
            return lock;
        }
        if (!onLeadLocomotive()) {
            return "create_railway_engineering.cab.refused.helper";
        }
        String name = NameRules.clean(raw);
        if (!name.equals(trainName)) {
            for (DriverCabBlockEntity cab : consist().cabs()) {
                cab.applyTrainName(name);
            }
        }
        return null;
    }

    /** Rename one switch cap. A label, not wiring - see {@link #switchName}. */
    public String renameSwitch(int index, String raw, Player actor) {
        String lock = settingsLock(actor);
        if (lock != null) {
            return lock;
        }
        if (index == CabPanel.ENGINE_CAP) {
            engineName = NameRules.clean(raw);
            notifyUpdate();
            sendData();
            return null;
        }
        if (index < 0 || index >= switchName.length) {
            return "create_railway_engineering.cab.refused.gone";
        }
        switchName[index] = NameRules.clean(raw);
        notifyUpdate();
        sendData();
        return null;
    }

    // ---------------------------------------------------------------- switch wiring

    /** The two frequency items of cap {@code index}, in slot order. Never null, may be empty. */
    public ItemStack switchFrequency(int index, int slot) {
        if (slot < 0 || slot > 1) {
            return ItemStack.EMPTY;
        }
        // The engine group is the panel's seventh "cap": it carries one address shared by its three
        // keys, and routing the call here is what lets the page, the wells and the stamping code be
        // the cap's own rather than a second copy of it.
        if (index == CabPanel.ENGINE_CAP) {
            return engineFreq[slot] == null ? ItemStack.EMPTY : engineFreq[slot];
        }
        int at = index * 2 + slot;
        if (index < 0 || index >= CabPanel.SWITCHES
                || at < 0 || at >= switchFreq.length) {
            return ItemStack.EMPTY;
        }
        return switchFreq[at] == null ? ItemStack.EMPTY : switchFreq[at];
    }

    /** Whether cap {@code index} carries a frequency at all. */
    public boolean switchWired(int index) {
        return !switchFrequency(index, 0).isEmpty() || !switchFrequency(index, 1).isEmpty();
    }

    /** Whether cap {@code index} reaches the whole level instead of only the link range. */
    public boolean switchFar(int index) {
        if (index == CabPanel.ENGINE_CAP) {
            return engineFar;
        }
        return index >= 0 && index < switchFar.length && switchFar[index];
    }

    /**
     * Turn the distance filter off or on for one cap.
     *
     * <p>Only the frequency path has a distance at all: AFN addresses by channel name and never
     * checked one, so this touch does nothing to a cap that has no items in its slots.
     */
    public String setSwitchFar(int index, boolean far, Player actor) {
        String lock = settingsLock(actor);
        if (lock != null) {
            return lock;
        }
        if (index == CabPanel.ENGINE_CAP) {
            if (engineFar == far) {
                return null;
            }
            engineFar = far;
            if (engineLink != null) {
                engineLink.setFar(far);
                engineLink.signal();
            }
            notifyUpdate();
            sendData();
            return null;
        }
        if (index < 0 || index >= switchFar.length) {
            return "create_railway_engineering.cab.refused.gone";
        }
        if (switchFar[index] == far) {
            return null;
        }
        switchFar[index] = far;
        SwitchLink link = switchLink[index];
        if (link != null) {
            link.setFar(far);
            link.signal();
        }
        notifyUpdate();
        sendData();
        return null;
    }

    /**
     * The pair of item stacks that addresses cap {@code index}, as Create's network sees it.
     *
     * <p>An empty slot becomes {@link Frequency#EMPTY}, which is how Create means "half a pair":
     * a link with one item set is on the network of that one item and no other.
     */
    private Couple<Frequency> switchKey(int index) {
        return Couple.create(Frequency.of(switchFrequency(index, 0)),
                Frequency.of(switchFrequency(index, 1)));
    }

    /**
     * Put an item into one frequency slot, or take it out, on behalf of the settings panel.
     *
     * <p>The stack is stored at one item: the count is not part of the address, and keeping a stack
     * of sixty-four in the slot would only invite the player to lose it.
     */
    public void setSwitchFrequency(int index, int slot, ItemStack stack, Player actor) {
        if (slot < 0 || slot > 1) {
            return;
        }
        if (index == CabPanel.ENGINE_CAP) {
            if (settingsLock(actor) != null) {
                return;
            }
            engineFreq[slot] = stack == null || stack.isEmpty() ? ItemStack.EMPTY : stack.copyWithCount(1);
            rekeySwitch(index);
            notifyUpdate();
            sendData();
            return;
        }
        int at = index * 2 + slot;
        if (index < 0 || index >= CabPanel.SWITCHES
                || at < 0 || at >= switchFreq.length) {
            return;
        }
        if (settingsLock(actor) != null) {
            return;
        }
        switchFreq[at] = stack == null || stack.isEmpty() ? ItemStack.EMPTY : stack.copyWithCount(1);
        rekeySwitch(index);
        notifyUpdate();
        sendData();
    }

    /**
     * Stamp one address of a cap with what the player is holding - or clear it on an empty hand.
     *
     * <p><b>The item is not taken.</b> An address on this console is a *likeness*: the brass ingot
     * in the player's hand says which frequency, the console remembers the shape of it and the ingot
     * stays where it was. Nothing is consumed, so nothing has to be given back when the address is
     * cleared - which is the whole reason the two wells are not slots: a slot would take the item
     * into the block and hand it back on removal, and a player who put his only brass ingot in would
     * be unable to reach it from the cab.
     *
     * <p>The cursor is preferred over the hand, because the panel is a menu and an item dragged onto
     * the cursor is the closest thing a screen has to "this one".
     */
    public String stampSwitch(int index, int slot, Player actor) {
        String lock = settingsLock(actor);
        if (lock != null) {
            return lock;
        }
        if (index < 0 || index >= caps() || slot < 0 || slot > 1) {
            return "create_railway_engineering.cab.refused.gone";
        }
        ItemStack held = actor.getMainHandItem();
        if (actor instanceof ServerPlayer server && !server.containerMenu.getCarried().isEmpty()) {
            held = server.containerMenu.getCarried();
        }
        setSwitchFrequency(index, slot, held, actor);
        if (actor instanceof ServerPlayer server) {
            PacketDistributor.sendToPlayer(server, new CabSwitchKeyPayload(worldPosition, index,
                    switchFrequency(index, 0), switchFrequency(index, 1)));
        }
        return null;
    }

    /**
     * Re-address one cap on Create's network after its frequency changed.
     *
     * <p>The handler keys its map on the pair, so a changed pair is a different network: leaving and
     * joining again is the only honest way to move, and {@code leave} also pushes the old network's
     * strength back down for whoever was listening to it.
     */
    private void rekeySwitch(int index) {
        SwitchLink link = index == CabPanel.ENGINE_CAP ? engineLink : switchLink[index];
        if (link != null) {
            link.leave();
            if (switchWired(index)) {
                link.join();
                link.signal();
            }
        }
        syncPort(index);
    }

    /**
     * Keep one cap's AFN endpoint in step with its two addresses.
     *
     * <p><b>A cap is on AFN when it carries a frequency, full stop.</b> There used to be a separate
     * channel name that had to be typed before an endpoint existed at all, which meant a frequency
     * board in a well did nothing: the boards <i>are</i> the address - AFN reads its own boards out
     * of the two stacks, exactly as Create reads plain items - and the name was only ever an
     * identity salt. That row is gone; the addresses open the endpoint.
     */
    private void syncPort(int index) {
        ChannelPort port = portOf(index);
        if (!ChannelPorts.available() || !switchWired(index)) {
            if (port != null && port.active()) {
                port.shutdown();
            }
            setPort(index, ChannelPort.NONE);
            return;
        }
        if (port == null || !port.active()) {
            rebuildPort(index);
            return;
        }
        port.setFrequencies(switchFrequency(index, 0), switchFrequency(index, 1));
        port.send(signalOf(index));
    }

    /** The AFN endpoint of one cap, or the engine group's when the index says so. */
    private ChannelPort portOf(int index) {
        return index == CabPanel.ENGINE_CAP ? enginePort : switchPort[index];
    }

    private void setPort(int index, ChannelPort port) {
        if (index == CabPanel.ENGINE_CAP) {
            enginePort = port;
        } else {
            switchPort[index] = port;
        }
    }

    /**
     * What cap {@code index} is transmitting: 15 while it is switched on, 0 otherwise.
     *
     * <p>The engine group answers with the strength of the latched key instead, because its three
     * keys are one control at three levels rather than one switch that is over or not.
     */
    private int signalOf(int index) {
        if (index == CabPanel.ENGINE_CAP) {
            return engineLevel();
        }
        return index >= 0 && index < switchOn.length && switchOn[index] ? 15 : 0;
    }

    /**
     * Announce one cap's state to the two networks.
     *
     * <p>Called from the one place a cap is thrown, so "the switch is on" and "15 is on the wire"
     * cannot drift apart. Both calls are cheap and both are no-ops when the cap is unwired.
     */
    private void notifySwitch(int index) {
        SwitchLink link = index == CabPanel.ENGINE_CAP ? engineLink : switchLink[index];
        if (link != null) {
            link.signal();
        }
        ChannelPort port = portOf(index);
        if (port != null && port.active()) {
            port.send(signalOf(index));
        }
    }

    /**
     * Identity salt for every cap's endpoint.
     *
     * <p>Not an address: AFN addresses by the two boards, and this name only seeds the endpoint's
     * id. One constant is enough because {@link #switchDevice} already makes the id unique per block
     * and per cap.
     */
    private static final String PORT_ID = "switch";

    /** AFN endpoint of one cap, opened once and then only re-addressed. Server side only. */
    private void rebuildPort(int index) {
        ChannelPort old = portOf(index);
        if (old != null) {
            old.shutdown();
        }
        if (!(getLevel() instanceof net.minecraft.server.level.ServerLevel server)
                || !ChannelPorts.available() || !switchWired(index)) {
            setPort(index, ChannelPort.NONE);
            return;
        }
        ChannelPort port = ChannelPorts.sender(PORT_ID);
        port.attach(server, worldPosition, switchDevice(index));
        port.setFrequencies(switchFrequency(index, 0), switchFrequency(index, 1));
        port.send(signalOf(index));
        setPort(index, port);
    }

    /**
     * AFN's device id for one cap.
     *
     * <p>Six endpoints on one block with one id would be one device claiming six channels; the id is
     * derived from the console's own so it is stable across reloads without six more tags in the
     * save file.
     */
    private UUID switchDevice(int index) {
        UUID base = deviceId();
        long low = base.getLeastSignificantBits() ^ (0x9e37L * (index + 1));
        return new UUID(base.getMostSignificantBits(), low);
    }

    private UUID deviceId() {
        if (deviceId == null) {
            deviceId = UUID.randomUUID();
        }
        return deviceId;
    }

    /**
     * The frequency slots of one cap, as a container a menu can edit.
     *
     * <p>Server side this writes straight through {@link #setSwitchFrequency}; client side every
     * read is empty and every write is dropped, because on the client the panel is showing the
     * stacks the server pushed into the menu's slots, not a second copy of the truth.
     */
    public Container switchFrequencyView(int index, Player actor) {
        return new Container() {
            @Override
            public int getContainerSize() {
                return 2;
            }

            @Override
            public boolean isEmpty() {
                return switchFrequency(index, 0).isEmpty() && switchFrequency(index, 1).isEmpty();
            }

            @Override
            public ItemStack getItem(int slot) {
                return switchFrequency(index, slot);
            }

            @Override
            public ItemStack removeItem(int slot, int amount) {
                ItemStack current = switchFrequency(index, slot);
                if (current.isEmpty()) {
                    return ItemStack.EMPTY;
                }
                setSwitchFrequency(index, slot, ItemStack.EMPTY, actor);
                return current;
            }

            @Override
            public ItemStack removeItemNoUpdate(int slot) {
                return removeItem(slot, 1);
            }

            @Override
            public void setItem(int slot, ItemStack stack) {
                Level level = getLevel();
                if (level == null || level.isClientSide) {
                    return;
                }
                setSwitchFrequency(index, slot, stack, actor);
            }

            @Override
            public void setChanged() {
                DriverCabBlockEntity.this.setChanged();
            }

            @Override
            public boolean stillValid(Player player) {
                return true;
            }

            @Override
            public void clearContent() {
                setItem(0, ItemStack.EMPTY);
                setItem(1, ItemStack.EMPTY);
            }
        };
    }

    /** Wire the caps to Create's network. Server side; called once the console is loaded. */
    private void joinSwitchLinks() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        for (int i = 0; i < CabPanel.CAPS; i++) {
            int cap = i;
            if (i == CabPanel.ENGINE_CAP) {
                if (engineLink == null) {
                    engineLink = new SwitchLink(level, worldPosition,
                            () -> signalOf(cap), () -> switchKey(cap));
                }
                engineLink.setFar(engineFar);
                engineLink.leave();
                if (switchWired(i)) {
                    engineLink.join();
                    engineLink.signal();
                }
                rebuildPort(i);
                continue;
            }
            if (switchLink[i] == null) {
                switchLink[i] = new SwitchLink(level, worldPosition,
                        () -> signalOf(cap), () -> switchKey(cap));
            }
            switchLink[i].setFar(switchFar[i]);
            switchLink[i].leave();
            if (switchWired(i)) {
                switchLink[i].join();
                switchLink[i].signal();
            }
            rebuildPort(i);
        }
    }

    /**
     * Put an unlimited cap's strength back on the wire, once a second.
     *
     * <p>Create only pushes when something changes, and a listener placed out of range after the cap
     * was already thrown changes nothing it knows about: it joins the network, the handler pushes
     * the in-range members, and the far one sits at zero until the cap is flipped again. Nothing can
     * subscribe to "a link was placed", so the cheapest honest answer is to repeat the walk while
     * there is something to repeat. Cheap: it runs only for caps that are both unlimited and thrown,
     * and each walk is one map lookup over a handful of members.
     */
    /**
     * Repeat the measured speed to the clients watching this desk.
     *
     * <p>Repeated rather than sent on change: a client that has just walked into range has no value
     * at all until the next repeat, and a speedometer that reads a dash for a second every time a
     * driver turns round is worse than the traffic. Five ticks is four packets a second, against a
     * needle the renderer eases toward anyway.
     */
    private void pushSpeed() {
        if (++speedTimer < SPEED_PERIOD) {
            return;
        }
        speedTimer = 0;
        sendData();
    }

    private void reassertFar() {
        if (++farTimer < FAR_PERIOD) {
            return;
        }
        farTimer = 0;
        for (int i = 0; i < CabPanel.SWITCHES; i++) {
            if (switchFar[i] && switchOn[i] && switchLink[i] != null) {
                switchLink[i].broadcast();
            }
        }
        // The engine group carries a level rather than an on/off, so it repeats whenever it is
        // unlimited - an engine that is stopped transmits 15, and 15 is as worth repeating as any.
        if (engineFar && engineLink != null && switchWired(CabPanel.ENGINE_CAP)) {
            engineLink.broadcast();
        }
    }

    /** Unhook both networks: the console is going away, and nothing should keep transmitting. */
    private void leaveSwitchLinks() {
        for (int i = 0; i < CabPanel.SWITCHES; i++) {
            if (switchLink[i] != null) {
                switchLink[i].leave();
            }
            if (switchPort[i] != null) {
                switchPort[i].shutdown();
                switchPort[i] = ChannelPort.NONE;
            }
        }
        if (engineLink != null) {
            engineLink.leave();
        }
        if (enginePort != null) {
            enginePort.shutdown();
            enginePort = ChannelPort.NONE;
        }
    }

    // ---------------------------------------------------------------- engine keys

    /**
     * Whether this desk carries the three diesel keys, read off its own block.
     *
     * <p>The plain console and the diesel one share this class: the difference is one rank on the
     * model, and the block is where that is written down. Everything the engine group does - the
     * keys, the address, the panel's seventh cap, the automatic side waking a diesel - is asked
     * through here first, so the same block entity serves both desks without a second copy of the
     * driving code.
     */
    public boolean hasEngineKeys() {
        net.minecraft.world.level.block.state.BlockState state = getBlockState();
        return state != null && com.echorbit.railwayengineering.block.DriverCabBlock.engineKeysOf(state);
    }

    /** How many caps this desk's settings panel has: six, plus the engine group where there is one. */
    public int caps() {
        return CabPanel.caps(hasEngineKeys());
    }

    /** Which engine key is latched: {@link CabPanel#ENGINE_RUN}, IDLE or STOP. */
    public int engineKey() {
        return engineKey;
    }

    /**
     * The strength the latched key puts on the shared address, 0..15.
     *
     * <p>One level, not an on/off: see {@link CabPanel#ENGINE_LEVEL} for why the engine's scale runs
     * from "no signal is full power" to "15 is stopped".
     */
    public int engineLevel() {
        if (engineKey < 0 || engineKey >= CabPanel.ENGINE_LEVEL.length) {
            return 0;
        }
        return CabPanel.ENGINE_LEVEL[engineKey];
    }

    /** Whether the engine group carries an address at all. */
    public boolean engineWired() {
        return hasEngineKeys() && switchWired(CabPanel.ENGINE_CAP);
    }

    /**
     * Press one of the three engine keys.
     *
     * <p><b>One at a time, and the key that is already down does nothing new.</b> Three keys sharing
     * one address would otherwise be three transmitters on one network: pressing run while stop is
     * latched would put 0 and 15 on the wire at once, the network reports the highest, and the
     * engine would stay stopped while the driver watched the run key light up. Latching one key and
     * releasing the others is what makes the three of them a single control.
     *
     * <p>Pressing the key that is already down is not a no-op on the wire: the strength is pushed
     * again, which is how a driver clears a receiver that was placed after the last press.
     */
    public String pressEngineKey(int key, Player actor) {
        String lock = drivingLock(actor);
        if (lock != null) {
            return lock;
        }
        if (!hasEngineKeys()) {
            // Unreachable from a plain console's model - it has no keys to aim at - but a payload
            // can name any index, and a refusal is cheaper than an engine command out of a desk
            // that has nothing to command.
            return "create_railway_engineering.cab.refused.no_engine";
        }
        if (key < 0 || key >= CabPanel.ENGINE_KEYS) {
            return "create_railway_engineering.cab.refused.gone";
        }
        if (!engineWired()) {
            return "create_railway_engineering.cab.refused.freq";
        }
        // A hand on the engine keys is a hand on the machine, and it ends an automatic run the same
        // way a hand on the throttle does. It has to: the unit would write its own state back on the
        // next tick, and the two would argue for the rest of the run.
        autoDriven = false;
        engineKey = key;
        notifySwitch(CabPanel.ENGINE_CAP);
        notifyUpdate();
        sendData();
        click(1.0f);
        return null;
    }

    /**
     * Put the engine in one of its three states on the automatic side's behalf.
     *
     * <p><b>Why the controller is allowed to touch this at all.</b> A train told to run itself with
     * its diesel shut down would ask for power and get none: the handles would move, the gearbox
     * would follow them, the wheels would not turn, and the run would end as STALLED with nothing
     * on the panel to say why. Starting the engine is part of accepting a run, so the unit asks for
     * the state it needs exactly as it asks for a throttle position.
     *
     * <p>Only while the automatic side holds the desk, and only on a console that carries an engine
     * address: an electric locomotive has nothing to start, and a person who has just taken the
     * handles is not to have them answered behind his back.
     */
    public void autoEngine(int key) {
        if (!autoDriven || !hasEngineKeys()) {
            return;
        }
        setEngineKey(key);
    }

    /**
     * Back to idle when the automatic side lets go.
     *
     * <p><b>Idle, not stop.</b> The run ended; the machine did not. A diesel that was running when
     * the unit handed the desk back is left idling, so the next thing asked of it - a driver taking
     * the key, another run, the compressor - does not have to start it again. Stopping it stays a
     * person's decision, made on the stop key.
     */
    public void settleEngine() {
        if (engineKey == CabPanel.ENGINE_RUN) {
            setEngineKey(CabPanel.ENGINE_IDLE);
        }
    }

    /**
     * Take the engine state from the locomotive that drives.
     *
     * <p><b>One train, one engine setting.</b> A helper whose diesel is still shut down while the
     * lead pulls is a dead axle being dragged; a helper pulling while the lead's diesel is shut down
     * is worse. Throttle, brake and reverser already travel from the lead for this reason, and the
     * engine is the same kind of fact - it belongs to the train, not to the desk it was set on.
     */
    public void followEngine(int key) {
        setEngineKey(key);
    }

    /**
     * Latch one engine key, and push it onto the address when there is one.
     *
     * <p><b>The state is the train's; the address is the desk's.</b> The keys used to be ignored
     * outright on a desk with no engine address, which meant a booster's diesel stayed "stopped"
     * as far as everything visible was concerned even while the lead's group was turning it: the
     * fan and the stack answered a key that had never been recorded. Recording the state
     * everywhere and transmitting it only where a receiver can hear it keeps the two questions
     * apart, and a desk that is wired up later inherits the state the train is already in.
     *
     * <p>Not the same as {@link #pressEngineKey}: that one re-signals the address even when the key
     * is already down, which is how a driver clears a receiver placed after the last press. Here a
     * repeat is a no-op, because the callers are a tick loop and a follower, and a link signalled
     * twenty times a second for no change is noise on the wire.
     */
    private void setEngineKey(int key) {
        if (!hasEngineKeys() || key < 0 || key >= CabPanel.ENGINE_KEYS || key == engineKey) {
            return;
        }
        engineKey = key;
        notifyUpdate();
        sendData();
        if (engineWired()) {
            notifySwitch(CabPanel.ENGINE_CAP);
        }
    }

    /**
     * The player's name for this engine group, or empty for "call it the diesel".
     *
     * <p>A label and nothing more: nothing dispatches on it, so renaming the group cannot break a
     * wiring. It exists because three keys on a desk are not self-explanatory three months later.
     */
    public String engineName() {
        return engineName == null ? "" : engineName;
    }

    /**
     * The player's name for this engine, or empty for "the number stands in for it".
     *
     * <p><b>A name is not a number.</b> The number is allocated by the mod and never changes - it is
     * how one engine is told from another across save files and across a consist. The name is what
     * the player calls it. Keeping them apart means renaming an engine to 东风 does not break the
     * reference the dispatcher's board holds, and it also gives the honest default: an engine nobody
     * has named is called by its number, which is what a real roster shows before it is in service.
     */
    public String cabName() {
        return cabName;
    }

    /** What the panel, the goggles and the consist line call this engine. */
    public String displayName() {
        return cabName.isEmpty() ? cabNumber : cabName;
    }

    public String cabNumber() {
        return cabNumber;
    }

    /** The train number this locomotive runs under, {@code T000001}; never empty once allocated. */
    /** The player's name for the train, or empty. */
    public String trainName() {
        return trainName;
    }

    /** What the panel and the consist line call this train: its name, else its number. */
    public String displayTrainName() {
        return trainName.isEmpty() ? trainNumber : trainName;
    }

    public String trainNumber() {
        return trainNumber;
    }

    // ---------------------------------------------------------------- consist

    /** Whether this desk claims to drive its consist; resolved by {@link Consist}. */
    public boolean claimsLead() {
        return leadClaim;
    }

    private Consist.Info consist() {
        Level level = getLevel();
        if (level == null) {
            return Consist.of(null, this);
        }
        return Consist.of(level, this);
    }

    /**
     * The consist this desk belongs to, for callers that have to look past their own car.
     *
     * <p>The exhaust governor is the one: a booster that is nothing but an engine has no desk of its
     * own, and the lead is the only desk that can drive its fan.
     */
    public Consist.Info consistInfo() {
        return consist();
    }

    /** Whether this locomotive is the one driving its consist. */
    public boolean isLead() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return leadClaim;
        }
        return consist().isLead(this);
    }

    /**
     * Whether this desk stands on the locomotive that drives its consist.
     *
     * <p>A different question from {@link #isLead}, and the one the panel asks. A double-ended
     * engine has a desk at each end of <i>one</i> machine: the end without the handles is not a
     * helper, it is the other end, and reporting it as "under L000017" when it <i>is</i> L000017 is
     * the same circularity a lone desk has. The drive interlocks still ask {@link #isLead} and then
     * {@link #isActiveEnd}, so an unlocked end is refused as an end, not as another locomotive.
     */
    public boolean onLeadLocomotive() {
        Level level = getLevel();
        if (level == null) {
            return true;
        }
        if (level.isClientSide) {
            return shownLead;
        }
        return consist().onLeadLocomotive(this);
    }

    /** How many locomotives answer to this one driver; 1 for a lone engine. */
    public int consistSize() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return 1;
        }
        return consist().size();
    }

    /** The lead's locomotive number when this desk is a helper; empty when it is the lead. */
    public String leadNumber() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return "";
        }
        Consist.Info info = consist();
        return info.isHelper(this) ? info.leadNumber() : "";
    }

    public boolean shownLead() {
        return shownLead;
    }

    public String shownLeadNumber() {
        return shownLeadNumber;
    }

    public int shownConsistSize() {
        return shownConsistSize;
    }

    /**
     * Which end of the locomotive this is: 1 for the Ⅰ end, 2 for the Ⅱ end.
     *
     * <p>Stored, so a player can nominate the end the number plate goes on and a mirrored blueprint
     * does not renumber the fleet. Until the store has been filled in - the first tick of a world
     * written before it existed - the answer falls back to the desk's position along the car, which
     * is what this method returned outright before.
     */
    public int endIndex() {
        if (endOrder > 0) {
            return endOrder;
        }
        return reportedEnd();
    }

    /** The old rule: number the desks by position along the car's long axis. */
    private int reportedEnd() {
        java.util.List<DriverCabBlockEntity> same = sameCar();
        if (same.size() <= 1) {
            return 1;
        }
        int at = same.indexOf(this);
        return at < 0 ? 1 : at + 1;
    }

    /** How many desks stand on this one locomotive. */
    public int endCount() {
        return sameCar().size();
    }

    /**
     * Whether this end may give orders right now, ignoring who is standing at it.
     *
     * <p>Three conditions: the consist must answer to this locomotive, this end must hold the
     * reverser key, and no stop marker may have taken the train.
     */
    public boolean canOperate() {
        return !held && isLead() && activeEnd;
    }

    /** Whether this end holds the authority to move the handles. */
    public boolean isActiveEnd() {
        return activeEnd;
    }

    /** The other desks on this same locomotive, ordered from end Ⅰ outward. */
    private java.util.List<DriverCabBlockEntity> sameCar() {
        java.util.List<DriverCabBlockEntity> out = new java.util.ArrayList<>();
        out.add(this);
        Level level = getLevel();
        if (level != null) {
            for (BlockEntity be : SableBogeys.blocksOf(level, this).values()) {
                if (be instanceof DriverCabBlockEntity other && other != this && !be.isRemoved()) {
                    out.add(other);
                }
            }
        }
        Direction.Axis axis = getBlockState().getValue(DriverCabBlock.FACING).getAxis();
        out.sort((a, b) -> {
            int c = Integer.compare(along(a.getBlockPos(), axis), along(b.getBlockPos(), axis));
            if (c != 0) {
                return c;
            }
            c = Integer.compare(a.getBlockPos().getX(), b.getBlockPos().getX());
            if (c != 0) {
                return c;
            }
            c = Integer.compare(a.getBlockPos().getY(), b.getBlockPos().getY());
            return c != 0 ? c : Integer.compare(a.getBlockPos().getZ(), b.getBlockPos().getZ());
        });
        return out;
    }

    private static int along(BlockPos pos, Direction.Axis axis) {
        return switch (axis) {
            case X -> pos.getX();
            case Y -> pos.getY();
            case Z -> pos.getZ();
        };
    }

    /**
     * The desks of this locomotive, from the Ⅰ end outward.
     *
     * <p>{@link #sameCar()} is ordered by position, which is a stable tie-break but not the answer;
     * this is the answer. The sort is stable, so a locomotive whose ends have not been resolved yet
     * still reads Ⅰ then Ⅱ along the car, exactly as it used to.
     */
    private java.util.List<DriverCabBlockEntity> endsOrdered() {
        java.util.List<DriverCabBlockEntity> out = sameCar();
        out.sort(java.util.Comparator.comparingInt(DriverCabBlockEntity::endIndex));
        return out;
    }

    /**
     * Decide, once and for all, which end of this locomotive is which.
     *
     * <p><b>Only the desk that comes first by coordinate decides.</b> Every desk ticks, and the two
     * ends of a car do not necessarily tick in a fixed order, so a rule that let both of them assign
     * numbers would hand the job to whichever ran first on a given reload and the ends would flip.
     * The arbitrator is a property of the world rather than of the tick, which is why it is the
     * first desk by position and not the first desk to ask.
     *
     * <p><b>The answer is either a permutation or it is rebuilt.</b> While the numbers on the car are
     * exactly 1..n they are left alone - that is what lets a player swap the two ends and have the
     * swap stick across reloads. Anything else (a fresh engine, an end added to one that already
     * had two, a save written before this was stored) is rebuilt from {@link #placeOrder}: the desk
     * put down first is the Ⅰ end. Coordinate order breaks the tie when both went down on the same
     * tick, which is what a schematic or a structure block does.
     */
    private void maintainEndOrder() {
        java.util.List<DriverCabBlockEntity> same = sameCar();
        if (same.isEmpty() || same.get(0) != this) {
            return;
        }
        int n = same.size();
        boolean[] taken = new boolean[n + 1];
        boolean settled = true;
        for (DriverCabBlockEntity cab : same) {
            int order = cab.endOrder;
            if (order < 1 || order > n || taken[order]) {
                settled = false;
                break;
            }
            taken[order] = true;
        }
        if (settled) {
            return;
        }
        if (n <= 1) {
            applyEndOrder(1);
            return;
        }
        java.util.List<DriverCabBlockEntity> byPlace = new java.util.ArrayList<>(same);
        byPlace.sort(java.util.Comparator.comparingLong(
                (DriverCabBlockEntity cab) -> cab.placeOrder));
        for (int i = 0; i < byPlace.size(); i++) {
            byPlace.get(i).applyEndOrder(i + 1);
        }
    }

    /**
     * Record that this desk has just been placed, if nobody has said so yet.
     *
     * <p>Called from the tick rather than from the block's placement hook so there is one path: a
     * desk arrives the same way whether a player put it down, a schematic pasted it or a structure
     * block spawned it, and the tick is the first moment all three are in the level. A desk read
     * from a save never reaches here unknown - {@code read} sets the field to zero first, which is
     * also what makes an old world keep its coordinate order instead of being renumbered by load
     * order.
     */
    private void markPlaced(long now) {
        if (placeOrder != PLACE_UNKNOWN) {
            return;
        }
        placeOrder = now;
        notifyUpdate();
    }

    private void applyEndOrder(int value) {
        if (endOrder == value) {
            return;
        }
        endOrder = value;
        notifyUpdate();
        sendData();
    }

    /**
     * Exchange this end's number with the other end of the same locomotive.
     *
     * <p>Refused unless this is the driving locomotive and the train is standing with the handles at
     * zero. The number plate says which end leads, and renumbering the ends underneath a driver
     * would move the reverser to the other cab while his hand was on it.
     */
    public boolean swapEnds() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return false;
        }
        if (!onLeadLocomotive() || !settledForAuthority()) {
            return false;
        }
        java.util.List<DriverCabBlockEntity> same = endsOrdered();
        // Two ends exchange. A car with three desks has no story here, and rotating the numbers
        // would move every end rather than swap two of them.
        if (same.size() != 2) {
            return false;
        }
        DriverCabBlockEntity first = same.get(0);
        DriverCabBlockEntity second = same.get(1);
        int one = first.endIndex();
        int two = second.endIndex();
        if (one == two) {
            return false;
        }
        // Whose hands are on the handles survives the swap: the plates move, the driving end does
        // not. Without this the stored end number would follow the plates and the train would change
        // ends by itself - and, since each end reads its handles the other way round, the same
        // reverser position would also start meaning the opposite direction.
        DriverCabBlockEntity active = activeDesk();
        first.applyEndOrder(two);
        second.applyEndOrder(one);
        if (active != null) {
            assignAuthority(active);
        }
        return true;
    }

    /** The desk holding the authority, or null when this locomotive has not resolved one yet. */
    private DriverCabBlockEntity activeDesk() {
        for (DriverCabBlockEntity cab : sameCar()) {
            if (cab.activeEnd) {
                return cab;
            }
        }
        return null;
    }

    /**
     * Move the authority to another end, as the reverser key does.
     *
     * <p>Refused unless the throttle is at zero, the reverser is in the middle and the train is
     * standing: that is the real interlock, and it is also what keeps the shared throttle honest -
     * the two ends carry one value, so changing which end owns it while that value is calling for
     * power would hand a running train to a desk nobody is standing at.
     */
    public boolean changeEnd() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return false;
        }
        if (!onLeadLocomotive() || !settledForAuthority()) {
            return false;
        }
        java.util.List<DriverCabBlockEntity> same = endsOrdered();
        if (same.size() <= 1) {
            return false;
        }
        // <b>Change ends means "this end takes over".</b> Standing at the far end and pressing it
        // used to hand the authority to the end one further round, which for a two-ended engine is
        // the end it was already at: the button did nothing except make the driver press it twice.
        // From the driving end it steps on to the next, which is the case the button was written
        // for originally.
        int at = same.indexOf(this);
        assignAuthority(isActiveEnd() ? same.get((at + 1) % same.size()) : this);
        return true;
    }

    /**
     * Put the authority at one end, in the one place the locomotive keeps it.
     *
     * <p>The only writer. Reading the record is {@link #resolveAuthority()}'s job; this is the hand
     * that moves it, and it moves the derived flags in the same breath so the panel, the menu and
     * the gearbox all see one answer on the very next question instead of one tick later.
     */
    private void assignAuthority(DriverCabBlockEntity target) {
        java.util.List<DriverCabBlockEntity> same = target.endsOrdered();
        target.bookEnd().applyAuthorityEnd(target.endIndex());
        for (DriverCabBlockEntity cab : same) {
            cab.applyActiveEnd(cab == target);
        }
    }

    /** The desk that keeps the locomotive's authority: the first by coordinate, as the ends are. */
    private DriverCabBlockEntity bookEnd() {
        java.util.List<DriverCabBlockEntity> same = sameCar();
        return same.isEmpty() ? this : same.get(0);
    }

    /** Make this locomotive the one that drives its consist. */
    public boolean takeLead() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return false;
        }
        Consist.Info info = consist();
        if (info.onLeadLocomotive(this)) {
            return false;
        }
        for (DriverCabBlockEntity cab : info.cabs()) {
            cab.applyLeadClaim(cab == this);
        }
        // The claim and the handles have to land together: taking the machine over while the
        // authority stays at the far end would hand the train to a desk nobody is standing at.
        assignAuthority(this);
        return true;
    }

    /**
     * Whether the authority may move right now: nothing calling for power, the reverser centred, and
     * the train standing.
     *
     * <p>The interlock in one place. These are the three conditions the two ways of moving the
     * authority have always required, and the automatic unit asks the same question: a machine that
     * took a train over while its handles said "power" would start moving the moment it won.
     */
    public boolean settledForAuthority() {
        if (power > DriveControls.ZERO || reverser != 0) {
            return false;
        }
        double speed = actualMps();
        return Double.isNaN(speed) || Math.abs(speed) <= DriveControls.STANDSTILL;
    }

    /**
     * The other desk on this locomotive if somebody has been working it a moment ago, else null.
     *
     * <p>This is what stops the automatic unit from pulling the authority out from under a driver at
     * the far end. {@code held} is the "recently worked" window the panel already keeps for its own
     * interlocks, so two seconds after the last touch the far end is free again.
     */
    public DriverCabBlockEntity busyOtherEnd() {
        for (DriverCabBlockEntity cab : sameCar()) {
            if (cab != this && cab.held) {
                return cab;
            }
        }
        return null;
    }

    /**
     * Make this locomotive the driving one and put the authority at this end, or say why not.
     *
     * <p>The one path for "this machine should be in charge". Both callers that are not a hand on
     * the panel - the automatic unit and the key - come through here, because the interlocks belong
     * to the machine and not to the way it was asked.
     *
     * <p><b>Two acts, two interlocks.</b> Moving the authority between the ends of <i>one</i> engine
     * is the reverser key's job and keeps the reverser key's conditions, centred handle included:
     * that handle means the opposite direction at the other end, so it has to be moved deliberately
     * rather than reinterpreted underneath a driver's hand. Another engine taking the train is a
     * different act - the reverser on a helper is a mirror of the lead's, sign and all, and is not
     * this desk's to centre - so there only power and motion are asked about.
     *
     * @return a refusal key, or null when the authority moved
     */
    public String takeLeadChecked() {
        if (onLeadLocomotive()) {
            if (power > DriveControls.ZERO || reverser != 0) {
                return "create_railway_engineering.cab.refused.not_zero";
            }
            if (!settledForAuthority()) {
                return "create_railway_engineering.cab.refused.moving";
            }
            if (busyOtherEnd() != null) {
                return "create_railway_engineering.cab.refused.busy";
            }
            if (isActiveEnd()) {
                return "create_railway_engineering.cab.refused.already";
            }
            // Already this engine's train: only the end the handles are at has to move.
            assignAuthority(this);
            return null;
        }
        String refusal = takeoverInterlock();
        if (refusal != null) {
            return refusal;
        }
        if (busyOtherEnd() != null) {
            return "create_railway_engineering.cab.refused.busy";
        }
        return takeLead() ? null : "create_railway_engineering.cab.refused.already";
    }

    /**
     * Whether another engine may take the train right now, as a refusal key or null.
     *
     * <p>Power off and standing: taking a running train over is how a consist ends up with a driver
     * who did not agree to drive it. The reverser is deliberately not part of this - see
     * {@link #takeLeadChecked}.
     */
    private String takeoverInterlock() {
        if (power > DriveControls.ZERO) {
            return "create_railway_engineering.cab.refused.takeover.power";
        }
        double speed = actualMps();
        if (!Double.isNaN(speed) && Math.abs(speed) > DriveControls.STANDSTILL) {
            return "create_railway_engineering.cab.refused.takeover.moving";
        }
        return null;
    }

    private void applyLeadClaim(boolean value) {
        if (leadClaim == value) {
            return;
        }
        leadClaim = value;
        // The next question - the panel, the unit, the interlocks - has to see this, not the
        // resolution worked out earlier in the same tick.
        Consist.invalidate();
        notifyUpdate();
        sendData();
    }

    private void applyActiveEnd(boolean value) {
        if (activeEnd == value) {
            return;
        }
        activeEnd = value;
        Consist.invalidate();
        notifyUpdate();
        sendData();
    }

    private void applyAuthorityEnd(int value) {
        if (authorityEnd == value) {
            return;
        }
        authorityEnd = value;
        notifyUpdate();
        sendData();
    }

    /**
     * Work out, from the one stored end number, who is driving this locomotive.
     *
     * <p><b>Read, not elected.</b> The old version counted the desks that had their flag set and
     * repaired anything other than one, which made the flag both the record and the answer: two
     * desks could each believe they were in charge between ticks, and the repair picked the first
     * end whenever it could not tell, so a break or a mirror silently took the handles off whoever
     * had them.
     *
     * <p>Here the record is a single end number on {@link #bookEnd()}, and this method only projects
     * it onto the desks. Its one decision is what an unset or stale number means - an engine that
     * has never had a driver, an end that has been broken off - and the answer is the Ⅰ end, which is
     * also what a fresh double-ended engine should give: the end with the plates. The two ends'
     * facings are read in the same pass, so the one tick that changes either also fixes the sign
     * the handles are expressed in.
     */
    private void resolveAuthority() {
        if (!onLeadLocomotive()) {
            if (activeEnd) {
                applyActiveEnd(false);
            }
            return;
        }
        java.util.List<DriverCabBlockEntity> same = endsOrdered();
        if (same.isEmpty()) {
            return;
        }
        DriverCabBlockEntity book = bookEnd();
        int wanted;
        int lowest = Integer.MAX_VALUE;
        boolean known = false;
        for (DriverCabBlockEntity cab : same) {
            int index = cab.endIndex();
            if (index == book.authorityEnd) {
                known = true;
            }
            if (index < lowest) {
                lowest = index;
            }
        }
        if (known) {
            wanted = book.authorityEnd;
        } else {
            wanted = lowest;
            book.applyAuthorityEnd(lowest);
        }
        // The reference end is the Ⅰ end: the one whose plates the fleet is numbered by. A desk
        // that faces the other way has its handles read the other way round.
        Direction referenceFacing = null;
        for (DriverCabBlockEntity cab : same) {
            if (cab.endIndex() == lowest) {
                referenceFacing = facingOf(cab);
                break;
            }
        }
        for (DriverCabBlockEntity cab : same) {
            int sign = referenceFacing == null || facingOf(cab) == referenceFacing ? 1 : -1;
            if (cab.handleSign != sign) {
                cab.handleSign = sign;
            }
            cab.applyActiveEnd(cab.endIndex() == wanted);
        }
    }

    /** The way this desk faces, which is the way its driver looks out. */
    private static Direction facingOf(DriverCabBlockEntity cab) {
        return cab.getBlockState().getValue(DriverCabBlock.FACING);
    }

    /**
     * Set the train number, from a name tag on this desk.
     *
     * @return true when the number was accepted
     */
    public boolean setTrainNumber(String value) {
        Level level = getLevel();
        if (level == null || level.isClientSide || !onLeadLocomotive()) {
            return false;
        }
        String next = NameRules.clean(value);
        if (next.isEmpty()) {
            return false;
        }
        for (DriverCabBlockEntity cab : consist().cabs()) {
            cab.applyTrainName(next);
        }
        return true;
    }

    private void applyTrainName(String value) {
        trainName = value;
        notifyUpdate();
        sendData();
    }

    /**
     * Take this consist's call sign, as the lead hands it round.
     *
     * <p><b>The number belongs to the train, not to the engine.</b> A consist runs under one call
     * sign however many locomotives are in it, and the number is worked out per cab - so without
     * this, two coupled engines each kept the number derived from their own locomotive number and
     * the strip, the plate and the unit announced two trains on one rake. The lead is the authority
     * for the same reason it is the authority for the name: one desk has to be, and it is the desk
     * the dispatcher already talks to.
     */
    public void applyTrainNumber(String value) {
        if (trainNumber.equals(value)) {
            return;
        }
        trainNumber = value;
        notifyUpdate();
        sendData();
    }

    /**
     * Give up this consist's call sign, because it is no longer that consist.
     *
     * <p><b>Called when the train is cut in two.</b> The front half goes on as the train it was and
     * keeps both the name and the number; the back half is a different rake, and leaving the old
     * call sign on it would put one train number on two trains - the plate outside the cab, the
     * unit's strip and the window's title would all name a train that is somewhere else.
     *
     * <p><b>The name goes too, not just the number.</b> The name is what the panel shows first, so
     * clearing only the number would change nothing a player could see. And the name was the whole
     * train's, given once to the whole consist; a portion that no longer belongs to it has no claim
     * on it.
     */
    public void forgetTrainIdentity() {
        if (trainName.isEmpty() && trainNumber.isEmpty()) {
            return;
        }
        trainName = "";
        trainNumber = "";
        notifyUpdate();
        sendData();
    }

    /**
     * Allocate the locomotive number, once - and take it back when it is not this car's.
     *
     * <p><b>A stored number is a claim, not a fact.</b> The number is written into the cab's
     * payload, and a blueprint copies the payload whole, so a duplicated locomotive arrives already
     * numbered - with its original's number. Nothing in the copy is inconsistent, which is why this
     * could not be caught by reading the cab; it has to be asked of the save, against the owner the
     * number was issued to. A number held by another car is given up and a fresh one is taken.
     *
     * <p>When the car has no identity to claim with - a cab that is not in a sub-level, or one whose
     * sub-level is not loaded yet - nothing is decided either way: renumbering a locomotive because
     * its chunk was late would be worse than leaving the collision for the next tick.
     */
    private void ensureNumber() {
        if (numberVerified && !cabNumber.isEmpty()) {
            return;
        }
        Level level = getLevel();
        if (!(level instanceof net.minecraft.server.level.ServerLevel server)) {
            return;
        }
        java.util.UUID owner = SableBogeys.subLevelOf(level, this);
        CabNumbers numbers = CabNumbers.get(server);
        if (!cabNumber.isEmpty()) {
            int verdict = numbers.claim(cabNumber, owner);
            if (verdict == CabNumbers.CLAIM_NEW) {
                numberVerified = true;
                return;
            }
            if (verdict != CabNumbers.CLAIM_TAKEN) {
                return;
            }
            String replaced = cabNumber;
            cabNumber = "";
            // The train number was derived from the old one; keeping it would leave two trains
            // answering the same call sign, which is the same collision one field over. A call sign
            // the player typed is left alone - that is their text, not our arithmetic.
            if (trainNumber.equals("T" + replaced.substring(1))) {
                trainNumber = "";
            }
        }
        for (BlockEntity be : siblings()) {
            if (be instanceof DriverCabBlockEntity other && !other.cabNumber.isEmpty()
                    && numbers.claim(other.cabNumber, owner) == CabNumbers.CLAIM_NEW) {
                cabNumber = other.cabNumber;
                if (trainNumber.isEmpty()) {
                    trainNumber = other.trainNumber;
                }
                numberVerified = true;
                notifyUpdate();
                return;
            }
        }
        String fresh = numbers.allocate(owner);
        if (fresh.isEmpty()) {
            return;
        }
        cabNumber = fresh;
        if (trainNumber.isEmpty()) {
            trainNumber = "T" + cabNumber.substring(1);
        }
        numberVerified = true;
        notifyUpdate();
    }

    /**
     * Take a call sign for this consist, if it has none.
     *
     * <p><b>When a rake is cut, one of the two halves is a new train.</b> The front half carries on
     * under the old number, because that is what happens on a railway: a pick-up goods works its
     * stations all day under one number however many wagons it drops. The back half is a rake
     * nobody is working yet - in the yard that is a set of standing wagons, not a train - so it has
     * no number at all until a desk takes it.
     *
     * <p><b>The number it then gets is the one this locomotive would carry alone</b> - its own
     * number with the train prefix. That is a placeholder, and it is deliberately not dressed up as
     * anything else: it is not a temporary number in the 临客 sense (a real designation, issued
     * against a path in the timetable) and it is not invented from a counter nobody owns. When a
     * dispatcher names the service with a tag, the name takes over the panel and the placeholder
     * stops being what anybody reads.
     *
     * <p>Only the engine at the head of the train settles one: a helper has no rake of its own to
     * name, and two desks settling at once would race for the same string.
     */
    private void settleTrainNumber() {
        if (!trainNumber.isEmpty() || cabNumber.isEmpty()) {
            return;
        }
        String next = "T" + cabNumber.substring(1);
        for (DriverCabBlockEntity cab : consist().cabs()) {
            cab.applyTrainNumber(next);
        }
    }

    /** The other desks on this same physical structure. */
    private java.util.List<BlockEntity> siblings() {
        Level level = getLevel();
        if (level == null) {
            return java.util.List.of();
        }
        java.util.List<BlockEntity> out = new java.util.ArrayList<>();
        for (BlockEntity be : SableBogeys.blocksOf(level, this).values()) {
            if (be instanceof DriverCabBlockEntity && be != this) {
                out.add(be);
            }
        }
        return out;
    }

    /**
     * The train's speed as measured by the linked gearbox, m/s; {@link Double#NaN} without one.
     *
     * <p><b>A client cannot measure this, only remember it.</b> The measurement is taken from the
     * physical bogeys through the gearbox, and the gearbox is found by a sweep over the structure
     * that only the server can make - so on a client {@code gearbox} is null forever. Returning NaN
     * there is what kept the speedometer and the repeater dead on every client: the desk looked
     * broken while the train was doing sixty. The synced figure is the client's whole answer, and
     * NaN on the server still means "no gearbox".
     */
    public double actualMps() {
        if (gearbox != null && !gearbox.isRemoved()) {
            return gearbox.actualMps();
        }
        Level level = getLevel();
        return level != null && level.isClientSide ? shownActual : Double.NaN;
    }

    // ---------------------------------------------------------------- acting

    /**
     * Do one thing to this console, as {@code actor}.
     *
     * <p>The single entry point for both routes - a click on the model and a click on the panel -
     * so the rule and the message cannot differ between them. Returns the translation key of the
     * refusal, or null when it was accepted.
     */
    public String act(CabControl control, int index, float value, Player actor) {
        return act(control, index, value, "", actor);
    }

    public String act(CabControl control, int index, float value, String text, Player actor) {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return "create_railway_engineering.cab.refused.gone";
        }
        quiet = true;
        try {
            return dispatch(control, index, value, text, actor);
        } finally {
            quiet = false;
        }
    }

    /** The body of {@link #act}: separated so the quiet flag cannot be left raised. */
    private String dispatch(CabControl control, int index, float value, String text,
                            Player actor) {
        // A hand on a driving control takes the train back before the control is even examined.
        // Whether the press is then accepted or refused, the person has spoken; a machine that
        // carried on driving after a refused press would be arguing with the cab it works in.
        if (autoDriven && takesHandles(control)) {
            autoDriven = false;
        }
        return switch (control) {
            // The count, not just the sign: a wheel notch is one step and shift-wheel is four, and
            // collapsing the two to a single step would make the coarse feel identical to the fine.
            case POWER_STEP -> movePower(clicks(value), actor);
            case POWER_SET -> setPower(value, actor);
            case BRAKE_STEP -> moveBrake(clicks(value), actor);
            case BRAKE_SET -> setBrake(value, actor);
            case REVERSER_SET -> setReverser(Math.round(value), actor);
            case SWITCH_TOGGLE -> toggleSwitch(index, actor);
            case SWITCH_STAMP -> stampSwitch(index, Math.round(value), actor);
            case KEY -> takeKey(actor);
            case ESTOP -> emergencyZero(actor);
            case MODE_SET -> setStepped(value > 0.5f, actor);
            case MAX_SPEED_SET -> setMaxMps(value, actor);
            case MAX_SPEED_AUTO -> setMaxAuto(value > 0.5f, actor);
            case AUTH_SET -> setAuth(value > 0.5f, actor);
            case BIND_KEY -> bindKey(actor);
            case CLEAR_KEY -> clearKey(actor);
            case CAB_NAME -> renameCab(text, actor);
            // Retired with the train name: the automatic unit owns it now.
            case UNUSED_TRAIN_NAME -> null;
            case SWITCH_NAME -> renameSwitch(index, text, actor);
            // SWITCH_CHANNEL is retired: AFN addresses a cap by the boards in its two wells.
            case UNUSED_CHANNEL -> null;
            case SWITCH_RANGE -> setSwitchFar(index, value > 0.5f, actor);
            case ENGINE_KEY -> pressEngineKey(index, actor);
            // Opening a page is a property of the panel, not of the console: nothing here to do.
            case SWITCH_OPEN -> null;
            // Kept so the ids stay put. Nothing sends it any more.
            case UNUSED_FUNCTION -> null;
        };
    }

    /**
     * Whether this control is one of the handles a driver actually works.
     *
     * <p>The driving ones only: the throttle, the brake, the reverser, the key and the big red
     * button. Settings, names and the caps are not - a driver reaching past the levers to change a
     * switch's address has not taken the train back, and treating that as a takeover would end an
     * automatic run every time somebody adjusted a lamp.
     */
    private static boolean takesHandles(CabControl control) {
        return switch (control) {
            case POWER_STEP, POWER_SET, BRAKE_STEP, BRAKE_SET, REVERSER_SET, KEY, ESTOP,
                    ENGINE_KEY -> true;
            default -> false;
        };
    }

    /** Why a driving control is refused, or null. The order is the order a driver meets them. */
    private String drivingLock(Player actor) {
        if (held) {
            return "create_railway_engineering.cab.refused.held";
        }
        String role = roleLock();
        if (role != null) {
            return role;
        }
        return permitted(actor) ? null : "create_railway_engineering.cab.refused.key";
    }

    /** The locks that do not involve the key: which engine, which end. */
    private String roleLock() {
        if (!onLeadLocomotive()) {
            return "create_railway_engineering.cab.refused.helper";
        }
        if (!activeEnd) {
            return "create_railway_engineering.cab.refused.end";
        }
        return null;
    }

    /**
     * The brake's locks: the same two, and not the marker's.
     *
     * <p>Braking while something else brakes the rake is not a conflict - two brakes on the same
     * train add up. Refusing it because a marker is holding would be the one case where the driver's
     * hand is not allowed to stop the train.
     */
    private String brakeLock(Player actor) {
        String role = roleLock();
        if (role != null) {
            return role;
        }
        return permitted(actor) ? null : "create_railway_engineering.cab.refused.key";
    }

    /** Settings need the consist and the key, not the active end: a locked end can still configure. */
    private String settingsLock(Player actor) {
        if (!onLeadLocomotive()) {
            return "create_railway_engineering.cab.refused.helper";
        }
        return permitted(actor) ? null : "create_railway_engineering.cab.refused.key";
    }

    /** Move the throttle by a number of clicks of its own step. */
    public String movePower(int clicks, Player actor) {
        String lock = drivingLock(actor);
        if (lock != null) {
            return lock;
        }
        double next = power + clicks * (stepped ? 1.0 / (DriveControls.DETENTS - 1)
                : DriveControls.POWER_STEP);
        return setPower((float) next, actor, true);
    }

    /** Put the throttle at a position, 0..1. */
    public String setPower(double value, Player actor) {
        return setPower(value, actor, false);
    }

    private String setPower(double value, Player actor, boolean alreadyChecked) {
        if (!alreadyChecked) {
            String lock = drivingLock(actor);
            if (lock != null) {
                return lock;
            }
        }
        double next = DriveControls.clamp01(value);
        if (stepped) {
            next = DriveControls.snap(next);
        }
        if (Math.abs(next - power) < 1.0e-6) {
            return null;
        }
        applyPower(next);
        click(0.9f + (float) next * 0.4f);
        return null;
    }

    private void applyPower(double value) {
        power = DriveControls.clamp01(value);
        notifyUpdate();
        sendData();
        pushToGearbox();
    }

    /** Move the brake by a number of clicks of its own step. */
    public String moveBrake(int clicks, Player actor) {
        String lock = brakeLock(actor);
        if (lock != null) {
            return lock;
        }
        return setBrake(brake + clicks * DriveControls.BRAKE_STEP, actor, true);
    }

    /**
     * A wheel notch count, clamped.
     *
     * <p>The count arrives in a packet from a client, so it is treated as a claim rather than a
     * fact: the panel is not the only thing that can send one, and eight notches is already further
     * than a hand can turn the wheel in one gesture.
     */
    private static int clicks(float value) {
        int count = Math.round(value);
        return Math.max(-8, Math.min(8, count));
    }

    /** Put the brake at a position, 0..1. */
    public String setBrake(double value, Player actor) {
        return setBrake(value, actor, false);
    }

    private String setBrake(double value, Player actor, boolean alreadyChecked) {
        if (!alreadyChecked) {
            String lock = brakeLock(actor);
            if (lock != null) {
                return lock;
            }
        }
        double next = DriveControls.clamp01(value);
        if (Math.abs(next - brake) < 1.0e-6) {
            return null;
        }
        applyBrakeValue(next);
        click(0.8f + (float) next * 0.5f);
        return null;
    }

    private void applyBrakeValue(double value) {
        brake = DriveControls.clamp01(value);
        notifyUpdate();
        sendData();
        pushToGearbox();
        applyBrake();
    }

    /**
     * Move the reverser, 前 / 中 / 后.
     *
     * <p>Only with the throttle at zero, but <b>not</b> only at a stand: the handle is a request, and
     * the gearbox is what changes the direction of the shaft - it remembers the request and applies
     * it once the drive line has run down. So a driver may put the handle over while the train is
     * still rolling, which is what a real one does on the approach to a stop; what he may not do is
     * work it with the power on, because that is a request the machine cannot honour without first
     * cutting the load, and a handle that silently kills the traction is worse than one that
     * refuses.
     */
    public String setReverser(int value, Player actor) {
        String lock = drivingLock(actor);
        if (lock != null) {
            return lock;
        }
        int next = Integer.compare(value, 0);
        if (next == reverser) {
            return null;
        }
        if (power > DriveControls.ZERO) {
            return "create_railway_engineering.cab.refused.not_zero";
        }
        applyReverser(next);
        click(1.1f);
        return null;
    }

    /** Cycle the reverser forward: reverse → neutral → forward → reverse. */
    public String cycleReverser(Player actor) {
        return setReverser(reverser >= 1 ? -1 : reverser + 1, actor);
    }

    private void applyReverser(int value) {
        int next = Integer.compare(value, 0);
        if (next == reverser) {
            return;
        }
        reverser = next;
        notifyUpdate();
        sendData();
        pushToGearbox();
    }

    /**
     * Turn a switch over.
     *
     * <p>A cap with no address is refused: it has nowhere to send its signal, so it would click and
     * change nothing - the prop this console is built not to be. Once it carries a frequency (or an
     * AFN channel), flipping it is the whole point of the cap.
     */
    public String toggleSwitch(int index, Player actor) {
        String lock = drivingLock(actor);
        if (lock != null) {
            return lock;
        }
        if (index < 0 || index >= switchOn.length) {
            return "create_railway_engineering.cab.refused.gone";
        }
        if (!switchWired(index)) {
            return "create_railway_engineering.cab.refused.freq";
        }
        applySwitch(index, !switchOn[index]);
        click(1.0f);
        return null;
    }

    private void applySwitch(int index, boolean on) {
        if (index < 0 || index >= switchOn.length || switchOn[index] == on) {
            return;
        }
        switchOn[index] = on;
        notifySwitch(index);
        notifyUpdate();
        sendData();
    }

    /**
     * The key: take the consist, subject to the registered driver.
     *
     * <p><b>Through the checked path, like every other way of taking a train.</b> The key used to
     * reach {@link #takeLead} directly, which meant the one act a player performs most casually -
     * turning the key at a console - was the only one with no interlock at all: a train under power
     * could be handed to another engine between two ticks. It now asks the same questions the
     * automatic unit asks and reports the same refusals.
     *
     * <p>The two cases above that are not a takeover are silent and unchanged: turning the key at the
     * end that is already driving says nothing (the key is already in that lock), and turning it at
     * the far end of the engine that has the train is refused as an end, not as a locomotive - that
     * one wants the reverser key, which is what puts the handle in the middle on the way past.
     */
    public String takeKey(Player actor) {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return "create_railway_engineering.cab.refused.gone";
        }
        if (!permitted(actor)) {
            return "create_railway_engineering.cab.refused.key";
        }
        if (onLeadLocomotive() && activeEnd) {
            return null;
        }
        if (onLeadLocomotive()) {
            return "create_railway_engineering.cab.refused.end";
        }
        String result = takeLeadChecked();
        if (result == null) {
            click(1.2f);
        }
        return result;
    }

    /**
     * The red button: throttle to zero, reverser to the middle.
     *
     * <p>Not a full brake application, and the label says so. The brake valve is next to it and
     * applying it is a separate deliberate movement; a button that did both would be two controls
     * on one cap, and the driver would find out which one he got only by watching the train.
     */
    public String emergencyZero(Player actor) {
        String lock = roleLock();
        if (lock != null) {
            return lock;
        }
        if (!permitted(actor)) {
            return "create_railway_engineering.cab.refused.key";
        }
        applyPower(0);
        applyReverser(0);
        click(0.6f);
        return null;
    }

    /** Nine detents or continuously variable. Shared across the consist, since it re-scales the same handle. */
    public String setStepped(boolean value, Player actor) {
        String lock = settingsLock(actor);
        if (lock != null) {
            return lock;
        }
        if (value == stepped) {
            return null;
        }
        for (DriverCabBlockEntity cab : Consist.cabsOf(getLevel(), this)) {
            cab.applyStepped(value);
        }
        if (stepped) {
            applyPower(DriveControls.snap(power));
        }
        return null;
    }

    private void applyStepped(boolean value) {
        if (stepped == value) {
            return;
        }
        stepped = value;
        notifyUpdate();
        sendData();
    }

    /** The throttle's far end. Shared across the consist for the same reason. */
    public String setMaxMps(double value, Player actor) {
        String lock = settingsLock(actor);
        if (lock != null) {
            return lock;
        }
        double next = DriveControls.clampMax(value);
        if (!maxAuto && Math.abs(next - maxMps) < 1.0e-6) {
            return null;
        }
        // A hand on the slider is a driver deciding what the plate says: from here the number stands
        // until it is handed back, because a value that the tick loop keeps overwriting would make
        // the slider unusable.
        applyRating(false, next);
        return null;
    }

    /**
     * Hand the plate back to the clock, or take it.
     *
     * <p>Handing it back recomputes at once rather than waiting for the next tick, so the number a
     * player sees after pressing the button is the number the machine will run at.
     */
    public String setMaxAuto(boolean value, Player actor) {
        String lock = settingsLock(actor);
        if (lock != null) {
            return lock;
        }
        if (maxAuto == value) {
            return null;
        }
        applyRating(value, value ? DriveControls.theoreticalMaxMps() : maxMps);
        return null;
    }

    /**
     * Write one rating and one mode to the whole consist, skipping any desk already showing it.
     *
     * <p>This desk first, then the others: {@code cabsOf} is expected to include it, but a console
     * whose grouping could not be read comes back as a list of one, and a rating that only landed on
     * the other engine would be a plate that never changes under the hand that set it.
     */
    private void applyRating(boolean auto, double mps) {
        applyMaxAuto(auto);
        if (Math.abs(maxMps - mps) > 1.0e-6) {
            applyMaxMps(mps);
        }
        for (DriverCabBlockEntity cab : Consist.cabsOf(getLevel(), this)) {
            if (cab == this) {
                continue;
            }
            cab.applyMaxAuto(auto);
            if (Math.abs(cab.maxMps - mps) > 1.0e-6) {
                cab.applyMaxMps(mps);
            }
        }
    }

    private void applyMaxAuto(boolean value) {
        if (maxAuto == value) {
            return;
        }
        maxAuto = value;
        notifyUpdate();
        sendData();
    }

    private void applyMaxMps(double value) {
        maxMps = DriveControls.clampMax(value);
        notifyUpdate();
        sendData();
        pushToGearbox();
    }

    /**
     * Turn authentication on or off.
     *
     * <p>Turning it on registers the player who did it: an authenticated console with nobody
     * registered would be a locomotive nobody can drive, which is worse than no authentication at
     * all. Turning it off forgets the driver.
     */
    public String setAuth(boolean value, Player actor) {
        String lock = settingsLock(actor);
        if (lock != null) {
            return lock;
        }
        UUID owner = value && actor != null ? actor.getUUID() : null;
        String name = value && actor != null ? actor.getName().getString() : "";
        for (DriverCabBlockEntity cab : Consist.cabsOf(getLevel(), this)) {
            cab.applyAuth(value, owner, name);
        }
        return null;
    }

    private void applyAuth(boolean enabled, UUID owner, String name) {
        if (authEnabled == enabled && Objects.equals(keyOwner, owner)
                && keyOwnerName.equals(name)) {
            return;
        }
        authEnabled = enabled;
        keyOwner = owner;
        keyOwnerName = name == null ? "" : name;
        // Which car the key is being issued on. Only reached when the registered driver changes, so
        // it costs one lookup per grant rather than one per tick.
        Level level = getLevel();
        keyCar = owner == null || level == null ? null : SableBogeys.subLevelOf(level, this);
        notifyUpdate();
        sendData();
    }

    /**
     * Whether the key this cab loaded with was issued on this car.
     *
     * <p><b>A key is a claim, and it travels.</b> A blueprint copies the block entity's payload
     * whole - the registered driver with it - so a copied locomotive used to arrive locked to the
     * original's owner, who may never have seen it. That is not a key for this car; it is somebody
     * else's key found in the door. A key is therefore remembered together with the car it was
     * issued on, and a key whose car does not match is dropped and the copy is left unlocked.
     *
     * <p><b>Identity is the sub-level, not the position.</b> A copy lands in a new sub-level, and a
     * blueprint moved between worlds has its sub-level references remapped, so both cases read as a
     * different car. Both ends of one locomotive are in the same sub-level, so a reloaded engine
     * keeps its key - which is the case that must not be broken.
     *
     * <p>A save written before the issuing car was recorded cannot answer, and is adopted rather
     * than unlocked: taking the key off every locomotive on an upgrade is a worse surprise than the
     * hole it would close. It is stamped as it is adopted, so the next copy is caught.
     */
    private void verifyKey() {
        if (keyVerified) {
            return;
        }
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        UUID car = SableBogeys.subLevelOf(level, this);
        if (car == null) {
            // Not answerable yet: the sub-level is not known this tick. Asking again is free.
            return;
        }
        keyVerified = true;
        if (keyOwner == null) {
            keyCar = null;
            return;
        }
        if (keyCar == null) {
            keyCar = car;
            setChanged();
            return;
        }
        if (!keyCar.equals(car)) {
            applyAuth(false, null, null);
        }
    }

    /** Register the acting player as this console's driver, leaving authentication as it is. */
    public String bindKey(Player actor) {
        String lock = settingsLock(actor);
        if (lock != null) {
            return lock;
        }
        if (actor == null) {
            return "create_railway_engineering.cab.refused.gone";
        }
        for (DriverCabBlockEntity cab : Consist.cabsOf(getLevel(), this)) {
            cab.applyAuth(cab.authEnabled, actor.getUUID(), actor.getName().getString());
        }
        return null;
    }

    /** Forget the registered driver; authentication goes off with it. */
    public String clearKey(Player actor) {
        String lock = settingsLock(actor);
        if (lock != null) {
            return lock;
        }
        for (DriverCabBlockEntity cab : Consist.cabsOf(getLevel(), this)) {
            cab.applyAuth(false, null, "");
        }
        return null;
    }

    /**
     * One click of a mechanical control, at a pitch that tells the throttles apart by ear.
     *
     * <p><b>Silent while the panel is being driven.</b> The sound belongs to a handle being moved:
     * it is the block answering the player's hand, and it plays from the block's own position. A
     * click on a button in the settings panel is not that - the player is typing into a menu, and
     * a lever clacking somewhere off to his left is noise with no cause he can see. The flag is
     * raised by {@link #act}, which is the only path a panel instruction can arrive by.
     */
    private void click(float pitch) {
        Level level = getLevel();
        if (quiet || level == null || level.isClientSide) {
            return;
        }
        level.playSound(null, worldPosition, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS,
                0.35f, pitch);
    }

    /**
     * Tell the gearbox what the console is asking for, in the units the gearbox speaks.
     *
     * <p><b>The console speaks per second, the gearbox per tick.</b> A speedometer reads blocks per
     * second because that is what a driver reads; the governor works in blocks per tick.
     */
    private void pushToGearbox() {
        if (!isLead()) {
            // A helper's console does not drive anything. The lead drives the consist, and a helper
            // writing its own handles into its own gearbox would answer the lead one tick later with
            // the other value - which is how two sets of handles end up fighting over one train.
            // When this desk becomes the lead - a helper cut off, the lead broken off - the test
            // turns true and it starts writing again on its own.
            return;
        }
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        // Throttle and reverser go over separately: which way the shaft turns is the gearbox's
        // decision, and it is the one that knows when the drive line is quiet enough to turn it.
        //
        // Both halves are read in this desk's frame, and the gearbox counts in the machine's. On a
        // double-ended engine the Ⅱ end's "forward" is the Ⅰ end's "backward", so a number handed
        // over without this sign would take the train out of the window the driver is not looking
        // through - the one thing a change of ends must never do. The sign rides on both, because
        // the throttle's own sign is the reverser's.
        double power = handleSign * targetMps() / 20.0;
        int direction = handleSign * reverser;
        if (gearbox != null && !gearbox.isRemoved()) {
            gearbox.noteCab(this);
            gearbox.requestDrive(power, direction);
        }
        pushToHelpers(level, power, direction);
    }

    /**
     * Hand the same request to every other locomotive in the consist, each in its own frame.
     *
     * <p><b>A helper has its own engine, and the lead is the only thing that tells it what to do.</b>
     * Each locomotive is a separate sub-level with its own power source, gearbox and bogeys; the
     * couplers are the only thing joining them. So traction on a double-headed train is not one
     * bigger engine - it is two engines being asked for the same speed, and it only happens if
     * somebody asks the second one.
     *
     * <p><b>Which way round a helper is coupled decides the sign, and it cannot be read off the
     * blocks.</b> A blockstate facing is a direction inside its own plot, and two locomotives are in
     * two plots that have been turned differently in the world; the same {@code NORTH} on both can
     * be opposite ways in the world. What can be compared is the bogeys: each of them carries both
     * its plot position and its world position, so the rotation between the two plots falls out of
     * one pair, and a desk's facing can then be carried into world space. Two faces pointing the
     * same way are a coupled pair driving together; two faces pointing apart are nose to nose, and
     * the helper must be asked for the opposite sign or it will pull against the train it is
     * supposed to be helping.
     *
     * <p><b>No answer means no traction.</b> An engine whose facing cannot be resolved is left at
     * zero rather than guessed at: a helper pulling the wrong way does not simply cancel out, it
     * jack-knifes the consist. An isolated engine - see {@link #tractionCut} - is also written to
     * zero, and deliberately so: dropping the request would leave it holding the last speed it was
     * given, which is a wagon that pulls.
     */
    private void pushToHelpers(Level level, double power, int direction) {
        Consist.Info info = consist();
        DriverCabBlockEntity mine = info.engineOf(this);
        double[] mineFace = faceWorld(level, mine, info.cars().get(mine));
        for (DriverCabBlockEntity engine : info.engines()) {
            if (engine == mine) {
                continue;
            }
            TrainGearboxBlockEntity box = engine.gearbox;
            if (box == null || box.isRemoved()) {
                continue;
            }
            if (!engine.hasTraction()) {
                // Switched out, or no drive line to the wheels at all. Written to zero rather than
                // skipped: a gearbox left holding its last speed is a wagon that pulls.
                box.requestDrive(0, 0);
                continue;
            }
            int way = sideAgainst(mineFace, faceWorld(level, engine, info.cars().get(engine)));
            if (way == 0) {
                box.requestDrive(0, 0);
                continue;
            }
            // Trusted: the caller has already established that this engine is in its own consist.
            box.noteCab(this, true);
            box.requestDrive(power * way, direction * way);
        }
    }

    /**
     * The direction this desk's driver looks out, in world coordinates; null when it cannot be told.
     *
     * <p>Public because the consist needs it to decide which end of the train is the front, and
     * that question must be answered the same way as the coupling sign above: both cars are read
     * through their bogeys, so two ends of one train never disagree about which way forward is.
     */
    public double[] worldFacing(Level level) {
        return faceWorld(level, this, SableBogeys.subLevelOf(level, this));
    }

    /**
     * The direction a desk's driver looks out, in world coordinates; null when it cannot be told.
     *
     * <p><b>Derived from the bogeys, because nothing else crosses the boundary.</b> A car's blocks
     * live in a plot with its own coordinates; the bogeys are the only things that know where their
     * plot sits in the world, and each one reports both. The two furthest apart define the axis in
     * each space, and the angle between those two axes is the rotation the whole car has been given.
     * Applied to the desk's own facing, that yields the direction in the world - the same direction
     * for both cars of a coupled pair, which is what {@link #sideAgainst} compares.
     */
    private static double[] faceWorld(Level level, DriverCabBlockEntity cab, UUID car) {
        if (level == null || cab == null || car == null) {
            return null;
        }
        List<SableBogeys.Bogey> bogeys = SableBogeys.inCar(level, car);
        if (bogeys.size() < 2) {
            return null;
        }
        SableBogeys.Bogey from = null;
        SableBogeys.Bogey to = null;
        double longest = -1;
        for (int i = 0; i < bogeys.size(); i++) {
            for (int j = i + 1; j < bogeys.size(); j++) {
                SableBogeys.Bogey a = bogeys.get(i);
                SableBogeys.Bogey b = bogeys.get(j);
                double dx = a.localPos().getX() - b.localPos().getX();
                double dz = a.localPos().getZ() - b.localPos().getZ();
                double span = dx * dx + dz * dz;
                if (span > longest) {
                    longest = span;
                    from = a;
                    to = b;
                }
            }
        }
        if (from == null || longest < 0.25) {
            return null;
        }
        double localX = to.localPos().getX() - from.localPos().getX();
        double localZ = to.localPos().getZ() - from.localPos().getZ();
        double worldX = to.x() - from.x();
        double worldZ = to.z() - from.z();
        if (localX * localX + localZ * localZ < 0.25 || worldX * worldX + worldZ * worldZ < 0.25) {
            return null;
        }
        double turn = Math.atan2(worldZ, worldX) - Math.atan2(localZ, localX);
        Direction face = facingOf(cab);
        double cos = Math.cos(turn);
        double sin = Math.sin(turn);
        double stepX = face.getStepX();
        double stepZ = face.getStepZ();
        return new double[]{stepX * cos - stepZ * sin, stepX * sin + stepZ * cos};
    }

    /**
     * Which way round two locomotives are coupled: 1 together, -1 nose to nose, 0 unknown.
     *
     * <p>Both vectors are unit-length world directions, so the sign of their dot product is the
     * whole answer. Only the sign is used: a pair coupled at a slight angle - two cars on a curve -
     * still agrees, and measuring the angle itself would make a train decide it was reversed the
     * moment the track bent.
     */
    private static int sideAgainst(double[] mine, double[] theirs) {
        if (mine == null || theirs == null) {
            return 0;
        }
        return mine[0] * theirs[0] + mine[1] * theirs[1] < 0 ? -1 : 1;
    }

    /**
     * Apply the brake to every bogey of the consist.
     *
     * <p><b>Why not the redstone signal.</b> A physical bogey brakes on the signal of the block
     * directly above it - {@code getControlStrength} reads {@code level.getSignal(pos.above(), UP)} -
     * which is fine for a lever built over one bogey and useless for a console that is nowhere near
     * them, and there is no way to power a position that has no block in it. SimuRail exposes the
     * same quantity for external controllers: {@code setRemoteBrakeOverride(controller, 1..15)} is
     * timestamped, must be refreshed every tick, and is combined with the redstone value by taking
     * the larger. So the console feeds the same brake the redstone path feeds, per bogey, without
     * pretending a signal exists.
     *
     * <p>Only the lead applies it. A helper's console is not the train's brake valve, and two desks
     * writing the same override would be two hands on one handle - harmless, since the bogey takes
     * the larger, but it would keep the brake applied after the lead released it.
     */
    private void applyBrake() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        if (!isLead() || !activeEnd) {
            return;
        }
        int strength = DriveControls.brakeLevel(brake);
        if (strength <= 0) {
            // Let go explicitly. The override on the bogey is a lease that expires a couple of
            // ticks after it was written, so a desk that simply stopped writing would keep the
            // blocks on while the throttle was already open - the drive and the brake pulling
            // against each other for as long as the lease lasts, which is a shake, not a stop.
            if (appliedBrake > 0) {
                appliedBrake = 0;
                releaseWholeTrain(level);
            }
            return;
        }
        appliedBrake = strength;
        Consist.Info info = consist();
        // A locomotive cut out of the train pipe is skipped, and its override is left to lapse: it is
        // timestamped and refreshed per tick, so not refreshing it is what "not braked" means here.
        // Only engines are asked, and one desk answers for each machine, so a double-ended unit is
        // cut or coupled as a whole.
        Set<UUID> cutOut = null;
        for (DriverCabBlockEntity engine : info.engines()) {
            if (!engine.brakeCut()) {
                continue;
            }
            UUID car = info.cars().get(engine);
            if (car == null) {
                continue;
            }
            if (cutOut == null) {
                cutOut = new HashSet<>(2);
            }
            cutOut.add(car);
        }
        for (UUID car : info.subLevels()) {
            if (cutOut != null && cutOut.contains(car)) {
                continue;
            }
            for (SableBogeys.Bogey bogey : SableBogeys.inCar(level, car)) {
                SimuRailBridge.brake(bogey.entity(), worldPosition, strength);
            }
        }
    }

    /** Remove this desk's brake override from every bogey of the consist. */
    private void releaseWholeTrain(Level level) {
        for (UUID car : consist().subLevels()) {
            for (SableBogeys.Bogey bogey : SableBogeys.inCar(level, car)) {
                SimuRailBridge.release(bogey.entity(), worldPosition);
            }
        }
    }

    /**
     * Cut traction for a moment, for something outside this desk that has the train.
     *
     * <p><b>Nothing calls this at present.</b> It was written for stop markers, which used to brake
     * every train that came near them and had to shut the engine at the same time so the two did not
     * fight. Markers no longer brake anything, so the cut has no source. The interlock is kept
     * because it is the right answer for whatever does take a train away from its handles next - a
     * signal that may not be passed, a second driver - and because deleting it would only mean
     * writing it again the day one is built.
     */
    public void cutTraction() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        heldUntil = level.getGameTime() + HOLD_TICKS;
        if (!held) {
            held = true;
            sendData();
            pushToGearbox();
        }
    }

    /**
     * Tell the people at this desk which named stop the train is coming up to.
     *
     * <p><b>Why the desk says it.</b> A stop marker is a passive sign: it has no idea which trains
     * are near it, and asking every marker in the world to watch for trains would be a per-tick walk
     * of the map that used to exist and was the reason passing a platform cost a frame. The desk
     * already samples where its car is, and the stations are indexed on the graph the car is on, so
     * the one entity that knows both halves is this one.
     *
     * <p><b>Distance is a projection, not a radius.</b> The car's own movement gives the direction of
     * travel - the same measurement the automatic side uses to learn which way is forwards, and the
     * only direction on a railway that cannot be wrong. What is reported is how much further along
     * that direction the stop is: positive ahead, negative past, which is what makes "133 m" mean
     * something rather than "133 m in some direction".
     *
     * <p><b>Only the driver's own desk speaks to him.</b> Several trains can be running, each with a
     * desk pushing its own notice; a notice belongs to the player standing at the console, or sitting
     * in its window. Everyone else on the server is not being driven and is told nothing.
     */
    private void pushApproach(Level level) {
        if (++approachTimer < APPROACH_PERIOD) {
            return;
        }
        approachTimer = 0;
        if (!isLead() || !activeEnd) {
            // A helper's desk is not driving; its notice would be a second, disagreeing answer.
            sendApproach(level, null, 0);
            return;
        }
        double[] at = worldCentre(level);
        double x = at[0];
        double z = at[1];
        if (!Double.isNaN(noticeX)) {
            double dx = x - noticeX;
            double dz = z - noticeZ;
            double moved = Math.sqrt(dx * dx + dz * dz);
            // Half a metre of travel: a car rocking on its springs at a stand must not be read as a
            // direction, or the projection would flip sign between two samples and the notice would
            // start reporting stops behind the train as being ahead of it.
            if (moved > 0.5) {
                travelX = dx / moved;
                travelZ = dz / moved;
            }
        }
        noticeX = x;
        noticeZ = z;
        boolean known = travelX != 0 || travelZ != 0;

        StationIndex.Mark best = null;
        double bestAlong = Double.MAX_VALUE;
        // The nearest marker on some <i>other</i> road, kept so that a station whose own-road marker
        // has been forgotten still produces a notice rather than silence.
        StationIndex.Mark other = null;
        double otherAlong = Double.MAX_VALUE;
        for (StationIndex.Mark mark : StationIndex.near(level, x, z, APPROACH_RANGE)) {
            double dx = mark.x() - x;
            double dz = mark.z() - z;
            double away = Math.sqrt(dx * dx + dz * dz);
            if (away > APPROACH_RANGE) {
                continue;
            }
            double along = known ? dx * travelX + dz * travelZ : away;
            if (along < -APPROACH_DONE) {
                continue;
            }
            // <b>Across the station, not just ahead of it.</b> This used to take the nearest marker
            // ahead by crow-flight, and at a station with several platform roads the nearest one
            // ahead is very often the marker on the road <i>next</i> to the train's - four blocks to
            // the side and a few metres shorter, so it won. The console then told the driver the
            // name and lane of a platform the train was not going to call at. A marker is this
            // train's own when it stands within half a road's pitch of the train's own line, which
            // the station index measures from the station itself; only inside that lane is "nearest
            // ahead" a question worth asking.
            double lateral = known ? Math.abs(dx * travelZ - dz * travelX) : 0;
            double gate = mark.spacing() > 0 ? mark.spacing() * 0.5 : LANE_GATE;
            if (lateral <= gate) {
                // The nearest one ahead of the ones on our own road, not the nearest overall: a
                // train standing between two platforms must be told about the one it is about to
                // reach.
                if (along < bestAlong) {
                    bestAlong = along;
                    best = mark;
                }
            } else if (along < otherAlong) {
                otherAlong = along;
                other = mark;
            }
        }
        if (best == null && other != null) {
            // No marker on our own road, but a station is there. Saying which one, with the lane,
            // is more use than saying nothing - and the notice names the lane, so the driver can
            // see it is not the one the train is standing in.
            best = other;
            bestAlong = otherAlong;
        }
        sendApproach(level, best, bestAlong);
    }

    /** Where this desk's car stands in the world: the middle of its bogeys, in blocks. */
    private double[] worldCentre(Level level) {
        UUID car = SableBogeys.subLevelOf(level, this);
        List<SableBogeys.Bogey> bogeys = SableBogeys.inCar(level, car);
        if (bogeys.isEmpty()) {
            return new double[]{worldPosition.getX() + 0.5, worldPosition.getZ() + 0.5};
        }
        double sumX = 0;
        double sumZ = 0;
        for (SableBogeys.Bogey bogey : bogeys) {
            sumX += bogey.x();
            sumZ += bogey.z();
        }
        return new double[]{sumX / bogeys.size(), sumZ / bogeys.size()};
    }

    private void sendApproach(Level level, StationIndex.Mark mark, double along) {
        // The lanes are part of the key, not decoration: laying a platform on the other side of the
        // station renumbers nothing, but adding one in front of this marker changes its lane, and a
        // key built from the name and the number alone would send the old number for one more tick.
        String key = mark == null ? "" : mark.name() + "#" + mark.lane() + "/" + mark.lanes();
        float value = mark == null ? 0 : (float) along;
        if (key.equals(noticeKey) && Math.abs(value - noticeAlong) < 0.5f) {
            return;
        }
        noticeKey = key;
        noticeAlong = value;
        StationApproachPayload payload = new StationApproachPayload(worldPosition,
                mark == null ? "" : mark.name(), mark == null ? 0 : mark.lane(),
                mark == null ? 0 : mark.lanes(), value);
        double reach = NOTICE_REACH * NOTICE_REACH;
        for (Player player : level.players()) {
            if (!(player instanceof ServerPlayer server)) {
                continue;
            }
            boolean inWindow = server.containerMenu instanceof DriverCabMenu menu
                    && menu.pos().equals(worldPosition);
            boolean nearby = player.distanceToSqr(worldPosition.getX() + 0.5,
                    worldPosition.getY() + 0.5, worldPosition.getZ() + 0.5) <= reach;
            if (inWindow || nearby) {
                PacketDistributor.sendToPlayer(server, payload);
            }
        }
    }

    @Override
    public void tick() {
        super.tick();
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        boolean now = level.getGameTime() <= heldUntil;
        if (now != held) {
            held = now;
            sendData();
        }
        markPlaced(level.getGameTime());
        ensureNumber();
        verifyKey();
        // Before the consist is maintained: which end answers depends on which end is which. Once a
        // desk has a number the sweep only needs to run when the car can have changed, which is
        // what the link timer already marks - an end that was broken off is corrected within a
        // second, and the tick loop does not walk the car's block map twenty times a second.
        if (endOrder <= 0) {
            maintainEndOrder();
        }
        if (++linkTimer >= LINK_PERIOD) {
            linkTimer = 0;
            relink();
            maintainEndOrder();
        }
        reassertFar();
        pushSpeed();
        maintainConsist();
        autoRate();
        applyBrake();
        pushApproach(level);
        // Repeated, not only on change: the gearbox may have been replaced by a fresh block entity
        // since the last sweep, and a desk that stopped writing its handle would leave the train
        // running at whatever the new gearbox had saved.
        pushToGearbox();
        // After the handles: the exhaust is read from what the engine is doing, and this tick's
        // throttle has just been written.
        exhaust.tick(level, this);
    }

    /**
     * Keep the rating on the plate equal to what the driveline can actually do.
     *
     * <p><b>Why this is a tick loop and not a one-off at placement.</b> The figure depends on two
     * settings that live outside the console - Create's shaft ceiling and SimuRail's RPM-to-speed
     * factor - and a pack that changes either changes every locomotive's top speed at once. Doing it
     * here means a world that was built under different configs corrects itself on load instead of
     * carrying a rating that no longer means anything.
     *
     * <p>Nothing happens while a driver has taken the plate by hand: {@code maxAuto} is false from
     * the moment the slider is moved until the panel hands it back.
     */
    private void autoRate() {
        if (!maxAuto) {
            return;
        }
        double next = DriveControls.theoreticalMaxMps();
        if (Math.abs(next - maxMps) < 1.0e-6) {
            return;
        }
        // The whole consist, not just this desk: the rating is one of the shared facts, and a
        // helper left on the old number would answer its own throttle against a different top end.
        applyRating(true, next);
    }

    /**
     * Keep the consist's shared facts straight: who drives, which end answers, what the train is
     * called, and what the handles say.
     *
     * <p><b>Shared: throttle, brake, reverser, mode, rating, authentication.</b> These are the
     * train's, and a helper that held its own would be a second driver. The reverser used to be the
     * exception - the two ends' "forward" are opposite directions, so copying it verbatim is how a
     * change of ends would hand a driver a direction nobody chose - but the answer to that is a sign
     * per desk, not a second handle: see {@link #handleSign} and {@link #pushToGearbox}.
     */
    private void maintainConsist() {
        // Before the resolution is asked for, so the copy below reads a decision made this tick
        // rather than the one left over from the last.
        resolveAuthority();
        Consist.Info info = consist();
        if (info.isLead(this)) {
            for (DriverCabBlockEntity cab : info.cabs()) {
                // Only other locomotives are stripped of a stale claim. The far end of this one is
                // the same machine, and clearing its claim would drop the consist's only claim and
                // hand the answer to whichever engine has the next lowest number.
                if (cab != this && cab.claimsLead() && !info.onLeadLocomotive(cab)) {
                    cab.applyLeadClaim(false);
                }
            }
        }
        DriverCabBlockEntity lead = info.lead();
        if (lead != null && lead != this) {
            if (Math.abs(power - lead.power) > 1.0e-6) {
                applyPower(lead.power);
            }
            if (Math.abs(brake - lead.brake) > 1.0e-6) {
                applyBrakeValue(lead.brake);
            }
            // One reverser, read through the two ends' frames: the direction the active end chose,
            // expressed so that this desk's "forward" is the same way the machine will move.
            int wantedReverser = lead.reverser * lead.handleSign * handleSign;
            if (reverser != wantedReverser) {
                applyReverser(wantedReverser);
            }
            if (stepped != lead.stepped) {
                applyStepped(lead.stepped);
            }
            if (Math.abs(maxMps - lead.maxMps) > 1.0e-6) {
                applyMaxMps(lead.maxMps);
            }
            if (maxAuto != lead.maxAuto) {
                applyMaxAuto(lead.maxAuto);
            }
            if (authEnabled != lead.authEnabled || !Objects.equals(keyOwner, lead.keyOwner)
                    || !keyOwnerName.equals(lead.keyOwnerName)) {
                applyAuth(lead.authEnabled, lead.keyOwner, lead.keyOwnerName);
            }
            // Is the diesel running, idling or stopped: the whole train gives one answer, because a
            // helper on a different answer is either a dead axle being dragged or a second machine
            // pulling on its own. Set on the lead, by a key or by the automatic unit, and read here.
            // The state travels even to a desk with no address: that desk has no receiver to tell,
            // but its car's fan and stack are driven from what the state says, and a booster whose
            // engine is turning on the lead's frequency must not read as stopped.
            if (engineKey != lead.engineKey) {
                followEngine(lead.engineKey);
            }
        }
        if (info.isLead(this)) {
            for (DriverCabBlockEntity cab : info.cabs()) {
                if (cab != this && cab.engineKey != engineKey) {
                    cab.followEngine(engineKey);
                }
            }
        }
        if (info.isLead(this)) {
            for (DriverCabBlockEntity cab : info.cabs()) {
                if (cab != this && !trainName.equals(cab.trainName)) {
                    cab.applyTrainName(trainName);
                }
            }
        } else if (lead != null && !lead.trainName.equals(trainName)) {
            applyTrainName(lead.trainName);
        }

        // The number travels with the name, from the same desk, for the same reason: one consist is
        // one train, and a helper that answered to a different number than its lead would be a
        // second train as far as every plate and glass in the world is concerned.
        if (info.isLead(this)) {
            for (DriverCabBlockEntity cab : info.cabs()) {
                if (cab != this && !trainNumber.equals(cab.trainNumber)) {
                    cab.applyTrainNumber(trainNumber);
                }
            }
        } else if (lead != null && !lead.trainNumber.equals(trainNumber)) {
            applyTrainNumber(lead.trainNumber);
        }
        // A rake that has just been cut off the back of another has no number: the front half kept
        // it. The engine at the head settles one, and only once somebody is on it.
        if (info.onLeadLocomotive(this)) {
            settleTrainNumber();
        }

        // Publish the verdict for the client: the goggles are drawn there and cannot work it out.
        // The panel asks "is this the driving locomotive", not "is this its driving desk", so the
        // far end of a twin-desk engine reads as 本务 instead of naming itself as its own helper.
        boolean leadNow = info.onLeadLocomotive(this);
        String leadNo = leadNow ? "" : info.leadNumber();
        int size = info.size();
        if (leadNow != shownLead || !leadNo.equals(shownLeadNumber) || size != shownConsistSize) {
            shownLead = leadNow;
            shownLeadNumber = leadNo;
            shownConsistSize = size;
            sendData();
        }
    }

    /**
     * Why this desk refuses to move, as a translation key, or null when it would accept.
     *
     * <p>The locks that do not depend on who is asking. The key is checked by {@link #act} with the
     * player in hand, because "is this the registered driver" is not a question a string here can
     * answer.
     */
    public String refusalKey() {
        if (held) {
            return "create_railway_engineering.cab.refused.held";
        }
        return roleLock();
    }

    /** Look for a gearbox on this locomotive. */
    private void relink() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        TrainGearboxBlockEntity found = null;
        java.util.Map<BlockPos, BlockEntity> blocks = SableBogeys.blocksOf(level, this);
        for (Direction direction : Direction.values()) {
            BlockPos next = worldPosition.relative(direction);
            BlockEntity be = blocks.isEmpty() ? level.getBlockEntity(next) : blocks.get(next);
            if (be instanceof TrainGearboxBlockEntity candidate && !candidate.isRemoved()) {
                found = candidate;
                break;
            }
        }
        if (found == null && !blocks.isEmpty()) {
            double nearest = Double.MAX_VALUE;
            for (BlockEntity be : blocks.values()) {
                if (!(be instanceof TrainGearboxBlockEntity candidate) || candidate.isRemoved()) {
                    continue;
                }
                double distance = candidate.getBlockPos().distSqr(worldPosition);
                if (distance < nearest) {
                    nearest = distance;
                    found = candidate;
                }
            }
        }
        if (found == gearbox) {
            // Before the early return: the automatic side has to be checked on every sweep, not
            // only on the sweeps that happen to find a new gearbox.
            dropStaleAuto(level, blocks);
            return;
        }
        gearbox = found;
        boolean linked = found != null;
        if (linked != shownLinked) {
            shownLinked = linked;
            sendData();
        }
        pushToGearbox();
        dropStaleAuto(level, blocks);
    }

    /**
     * Release the handles when the unit that was working them is gone or has stopped.
     *
     * <p><b>A flag is not a promise.</b> {@code autoDriven} was set by a block that may since have
     * been broken off, may have lost its own console, or may have decided the run was over. The
     * console cannot wait to be told: a desk left saying "driven automatically" would refuse the
     * driver and leave a train nobody is driving. The sweep already walks the neighbouring cells, so
     * the answer costs nothing.
     */
    private void dropStaleAuto(Level level, java.util.Map<BlockPos, BlockEntity> blocks) {
        if (!autoDriven) {
            return;
        }
        for (Direction direction : Direction.values()) {
            BlockPos next = worldPosition.relative(direction);
            BlockEntity be = blocks.isEmpty() ? null : blocks.get(next);
            if (be == null) {
                be = level.getBlockEntity(next);
            }
            if (be instanceof AtcUnitBlockEntity unit && unit.autoRunning()) {
                return;
            }
        }
        autoDriven = false;
    }

    @Override
    public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
        // None. The console is handles, interlocks and a number - there is nothing to delegate.
    }

    @Override
    public void initialize() {
        super.initialize();
        relink();
        joinSwitchLinks();
    }

    /**
     * Both ends of the two networks are hung off the block entity's own lifetime.
     *
     * <p>{@code setRemoved} is final and only calls one of the two depending on whether the chunk is
     * going away, so both are overridden: {@code remove} for a block that was broken, {@code
     * onChunkUnloaded} for one that was merely carried out of range. A transmitter left on the
     * network would go on answering 15 forever from a block that no longer exists.
     */
    @Override
    public void remove() {
        leaveSwitchLinks();
        super.remove();
    }

    @Override
    public void onChunkUnloaded() {
        leaveSwitchLinks();
        super.onChunkUnloaded();
    }

    // ---------------------------------------------------------------- menu

    @Override
    public Component getDisplayName() {
        return Component.translatable("block.create_railway_engineering.driver_cab");
    }

    @Override
    public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return com.echorbit.railwayengineering.menu.CabMenus.create(id, inventory, worldPosition, this, player);
    }

    // ---------------------------------------------------------------- panel

    /**
     * No goggle readout for this block, on purpose.
     *
     * <p>The console is worked at arm's length and its own panel carries every one of these facts -
     * the rating, the brake, what each cap is wired to, the key, and the state line saying why the
     * train is or is not moving. Printing the same values on the goggles gives the player two
     * places to read one thing, and the goggles cannot show the half that matters: the controls.
     * The panel is one click away on the block the player is already looking at.
     */
    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        return false;
    }

    // ---------------------------------------------------------------- save / sync

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.putDouble(TAG_POWER, power);
        tag.putDouble(TAG_BRAKE, brake);
        tag.putInt(TAG_REVERSER, reverser);
        tag.putBoolean(TAG_STEPPED, stepped);
        tag.putDouble(TAG_MAX, maxMps);
        tag.putBoolean(TAG_MAX_AUTO, maxAuto);
        int mask = 0;
        for (int i = 0; i < switchOn.length; i++) {
            if (switchOn[i]) {
                mask |= 1 << i;
            }
        }
        tag.putInt(TAG_SW_ON, mask);
        for (int i = 0; i < switchName.length; i++) {
            tag.putString(TAG_SW_NAME + i, switchName[i] == null ? "" : switchName[i]);
            if (switchFar[i]) {
                tag.putBoolean(TAG_SW_FAR + i, true);
            }
        }
        // The frequency stacks ride only in the save. The frequency the panel draws comes down the
        // menu's own slot sync, so putting twelve item stacks into every state packet would buy a
        // second copy of the same two items at twenty packets a second.
        if (!clientPacket) {
            for (int i = 0; i < switchFreq.length; i++) {
                tag.put(TAG_SW_FREQ + i, switchFreq[i].saveOptional(registries));
            }
        }
        if (deviceId != null) {
            tag.putUUID(TAG_DEVICE, deviceId);
        }
        tag.putBoolean(TAG_AUTH, authEnabled);
        tag.putString(TAG_KEY_OWNER, keyOwner == null ? "" : keyOwner.toString());
        tag.putString(TAG_KEY_NAME, keyOwnerName);
        tag.putString(TAG_KEY_CAR, keyCar == null ? "" : keyCar.toString());
        tag.putString(TAG_CAB, cabNumber);
        tag.putString(TAG_CAB_NAME, cabName);
        tag.putString(TAG_TRAIN, trainNumber);
        tag.putString(TAG_TRAIN_NAME, trainName);
        tag.putBoolean(TAG_HELD, held);
        tag.putBoolean(TAG_LEAD, leadClaim);
        tag.putBoolean(TAG_ACTIVE_END, activeEnd);
        tag.putBoolean(TAG_TRACTION_CUT, tractionCut);
        tag.putBoolean(TAG_BRAKE_CUT, brakeCut);
        // The record itself, on the book end only; the other desk writes zero, which it never reads.
        tag.putInt(TAG_AUTHORITY_END, authorityEnd);
        // The client needs the end number itself: the panel's header is drawn there and the menu
        // only carries it once, at open. The placing time is server bookkeeping and stays home.
        tag.putInt(TAG_END_ORDER, endOrder);
        if (!clientPacket) {
            tag.putLong(TAG_PLACE_ORDER, placeOrder == PLACE_UNKNOWN ? 0L : placeOrder);
        }
        tag.putBoolean(TAG_SHOWN_LEAD, shownLead);
        tag.putString(TAG_SHOWN_LEAD_NO, shownLeadNumber);
        tag.putInt(TAG_SHOWN_SIZE, shownConsistSize);
        tag.putBoolean(TAG_SHOWN_LINKED, shownLinked);
        tag.putFloat(TAG_ACTUAL, (float) actualMps());
        // The engine keys travel on every packet, not just the save: the renderer lights the key
        // that is down, and the panel's cell names the state the driver is looking at.
        tag.putInt(TAG_ENGINE, engineKey);
        tag.putString(TAG_ENGINE_NAME, engineName == null ? "" : engineName);
        tag.putBoolean(TAG_ENGINE_FAR, engineFar);
        if (!clientPacket) {
            tag.put(TAG_ENGINE_FREQ + 0, engineFreq[0].saveOptional(registries));
            tag.put(TAG_ENGINE_FREQ + 1, engineFreq[1].saveOptional(registries));
        }
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        boolean hasPower = tag.contains(TAG_POWER);
        power = DriveControls.clamp01(tag.getDouble(TAG_POWER));
        brake = DriveControls.clamp01(tag.getDouble(TAG_BRAKE));
        reverser = Integer.compare(tag.getInt(TAG_REVERSER), 0);
        stepped = tag.getBoolean(TAG_STEPPED);
        maxMps = DriveControls.clampMax(tag.contains(TAG_MAX)
                ? tag.getDouble(TAG_MAX) : DriveControls.DEFAULT_MAX_MPS);
        // A console saved before the rating was computed has no flag: it gets the automatic one,
        // because the alternative is every old world keeping a number that never matched its engine.
        maxAuto = !tag.contains(TAG_MAX_AUTO) || tag.getBoolean(TAG_MAX_AUTO);
        for (int i = 0; i < switchName.length; i++) {
            switchName[i] = tag.contains(TAG_SW_NAME + i) ? tag.getString(TAG_SW_NAME + i) : "";
            switchFar[i] = tag.getBoolean(TAG_SW_FAR + i);
        }
        if (!clientPacket) {
            for (int i = 0; i < switchFreq.length; i++) {
                switchFreq[i] = tag.contains(TAG_SW_FREQ + i)
                        ? ItemStack.parseOptional(registries, tag.getCompound(TAG_SW_FREQ + i))
                        : ItemStack.EMPTY;
            }
        }
        if (!clientPacket && tag.hasUUID(TAG_DEVICE)) {
            deviceId = tag.getUUID(TAG_DEVICE);
        }
        int mask = tag.getInt(TAG_SW_ON);
        for (int i = 0; i < switchOn.length; i++) {
            switchOn[i] = (mask & (1 << i)) != 0;
        }
        authEnabled = tag.getBoolean(TAG_AUTH);
        String owner = tag.getString(TAG_KEY_OWNER);
        keyOwner = parseUuid(owner);
        keyOwnerName = tag.getString(TAG_KEY_NAME);
        // Read back as a claim to be checked, not as a fact: see verifyKey().
        keyCar = parseUuid(tag.getString(TAG_KEY_CAR));
        cabNumber = tag.getString(TAG_CAB);
        cabName = tag.getString(TAG_CAB_NAME);
        trainNumber = tag.getString(TAG_TRAIN);
        trainName = tag.getString(TAG_TRAIN_NAME);
        held = tag.getBoolean(TAG_HELD);
        leadClaim = tag.getBoolean(TAG_LEAD);
        activeEnd = tag.getBoolean(TAG_ACTIVE_END);
        tractionCut = tag.getBoolean(TAG_TRACTION_CUT);
        brakeCut = tag.getBoolean(TAG_BRAKE_CUT);
        // A save written before the authority was one number has no record: zero, which resolves to
        // the Ⅰ end on the first tick - the same end the old repair would have chosen.
        authorityEnd = Math.max(0, tag.getInt(TAG_AUTHORITY_END));
        // Absent means "written before ends were stored": zero, which sends the arbitrator to
        // coordinate order and is then frozen - a reload must not renumber the world's engines.
        endOrder = Math.max(0, tag.getInt(TAG_END_ORDER));
        placeOrder = tag.contains(TAG_PLACE_ORDER) ? tag.getLong(TAG_PLACE_ORDER) : 0L;
        shownLead = tag.contains(TAG_SHOWN_LEAD) ? tag.getBoolean(TAG_SHOWN_LEAD) : true;
        shownLeadNumber = tag.getString(TAG_SHOWN_LEAD_NO);
        shownConsistSize = Math.max(1, tag.getInt(TAG_SHOWN_SIZE));
        shownLinked = tag.getBoolean(TAG_SHOWN_LINKED);
        shownActual = tag.contains(TAG_ACTUAL) ? tag.getFloat(TAG_ACTUAL) : Float.NaN;
        engineKey = tag.contains(TAG_ENGINE) ? tag.getInt(TAG_ENGINE) : CabPanel.ENGINE_STOP;
        if (engineKey < 0 || engineKey >= CabPanel.ENGINE_KEYS) {
            engineKey = CabPanel.ENGINE_STOP;
        }
        engineName = tag.getString(TAG_ENGINE_NAME);
        engineFar = tag.getBoolean(TAG_ENGINE_FAR);
        if (!clientPacket) {
            for (int i = 0; i < engineFreq.length; i++) {
                engineFreq[i] = tag.contains(TAG_ENGINE_FREQ + i)
                        ? ItemStack.parseOptional(registries, tag.getCompound(TAG_ENGINE_FREQ + i))
                        : ItemStack.EMPTY;
            }
        }
        if (!hasPower && !clientPacket && tag.contains(TAG_LEGACY_NOTCH)) {
            migrateLegacyHandle(tag.getInt(TAG_LEGACY_NOTCH));
        }
    }

    /**
     * Carry an old seven-position handle over to the throttle and the reverser.
     *
     * <p>The old table was signed speeds, {@code {-12, -4, 0, 4, 10, 25, 60}}: the magnitude becomes
     * the handle position against the old top speed, and the sign becomes the reverser. A world that
     * was built before the console had a reverser therefore starts with the same speed it was set
     * to, rather than with a handle that has to be worked out again.
     */
    private void migrateLegacyHandle(int notch) {
        double[] legacy = {-12.0, -4.0, 0.0, 4.0, 10.0, 25.0, 60.0};
        int index = Math.max(0, Math.min(legacy.length - 1, notch));
        double speed = legacy[index];
        power = DriveControls.clamp01(Math.abs(speed) / 60.0);
        reverser = Integer.compare((int) Math.signum(speed), 0);
    }

    /**
     * A UUID from saved text, or null.
     *
     * <p>Guarded because this string is player data that has been through a save file: one malformed
     * entry must not take the block entity - and with it the whole chunk - down on load.
     */
    private static UUID parseUuid(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * What this engine's drive line is doing, as one line for the probe.
     *
     * <p><b>Three numbers, because the panel shows one.</b> The window prints "出力" as a percentage
     * and a percentage cannot answer "why is this engine pulling harder than that one": the same
     * force reads differently on a bigger source, and the same percentage can be a different force.
     * Stress is what the bogeys are asking of the shaft, capacity is what the source can give, and
     * the ratio is the number on the panel - printing all three is what turns "27% against 11%" into
     * one question with an answer.
     */
    public String driveReport() {
        if (gearbox == null || gearbox.isRemoved()) {
            return "no gearbox";
        }
        return String.format(Locale.ROOT,
                "load=%d%% power=%d%% stress=%.0f capacity=%.0f supply=%.0f traction=%s bogeys=%d rated=%.1fm/s",
                gearbox.outputLoad(), gearbox.powerLoad(), gearbox.outputStress(),
                gearbox.capacity(), gearbox.supplyStress(),
                hasTraction() ? "in" : "out", gearbox.bogeyCount(), ratedMaxMps());
    }

    /** Diagnostic string for the probe command. */
    public String describe() {
        return String.format(Locale.ROOT,
                "cab %s end=%s(%d/%d) sign=%+d ends=%d placed=%d power=%.2f%s target=%.1f m/s "
                        + "rev=%d brake=%.2f held=%s auto=%s lead=%s consist=%d gearbox=%s "
                        + "auth=%s key=%s",
                cabNumber, DriveControls.endName(endIndex()), endOrder, reportedEnd(), handleSign,
                endCount(),
                placeOrder == PLACE_UNKNOWN ? -1L : placeOrder,
                power, stepped ? " (" + DriveControls.detentName(detent()) + "/8)" : "",
                targetMps(), reverser, brake,
                held, autoDriven ? "yes" : "no",
                shownLead ? "yes" : "no (" + shownLeadNumber + ")", shownConsistSize,
                linkedToGearbox() ? "yes" : "none",
                authEnabled ? "on" : "off", keyOwnerName.isEmpty() ? "-" : keyOwnerName);
    }
}
