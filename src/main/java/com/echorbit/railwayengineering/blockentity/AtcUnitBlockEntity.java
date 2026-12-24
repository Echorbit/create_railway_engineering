package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.block.PointMachineBlock;
import com.echorbit.railwayengineering.logic.CabPanel;
import com.echorbit.railwayengineering.logic.Consist;
import com.echorbit.railwayengineering.logic.Couplers;
import com.echorbit.railwayengineering.logic.GogglePanel;
import com.echorbit.railwayengineering.logic.SableBogeys;
import com.echorbit.railwayengineering.logic.SimuRailBridge;
import com.echorbit.railwayengineering.logic.rail.AutoPilot;
import com.echorbit.railwayengineering.logic.rail.BlockNetwork;
import com.echorbit.railwayengineering.logic.rail.BlockSection;
import com.echorbit.railwayengineering.logic.rail.KeepLoaded;
import com.echorbit.railwayengineering.logic.rail.PointMachineIndex;
import com.echorbit.railwayengineering.logic.rail.RouteFinder;
import com.echorbit.railwayengineering.logic.rail.RouteMap;
import com.echorbit.railwayengineering.logic.rail.RouteTable;
import com.echorbit.railwayengineering.logic.rail.RunFile;
import com.echorbit.railwayengineering.logic.rail.RunLog;
import com.echorbit.railwayengineering.logic.rail.TurnTrace;
import com.echorbit.railwayengineering.logic.rail.TrackRoute;
import com.echorbit.railwayengineering.logic.rail.Turnouts;
import com.echorbit.railwayengineering.menu.AtcMenu;
import com.echorbit.railwayengineering.network.AtcConsistPayload;
import com.echorbit.railwayengineering.network.AtcMotionPayload;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * The on-board automatic train control unit: the box on the locomotive that will one day drive it.
 *
 * <p><b>A unit, not a console.</b> The console is where a person works handles. This is where the
 * machine works them - eventually. It has no throttle of its own, no reverser and no brake; it reads
 * the consist and, when the automatic side is built, writes into the same gearbox the driver's
 * console writes into. One of the two is in charge at any moment, and a unit that owned a second set
 * of handles would be a second driver arguing with the first.
 *
 * <p><b>Two rules, checked rather than assumed.</b> A unit belongs on a locomotive with a console
 * beside it, because a train nobody can drive by hand is a train that cannot be recovered; and a
 * locomotive carries exactly one, because two computers agreeing about a train is a story with no
 * answer when they disagree. Both are stated as states of this block rather than as placement
 * failures, so a player who gets it wrong sees a unit saying what is wrong with it instead of a
 * block that silently does nothing. The placement hook says it once in chat as well.
 *
 * <p><b>Why every ten ticks.</b> The car changes underneath: a console is broken off, a second unit
 * is pasted in, the sub-level map is rebuilt after a reload. Re-answering costs one walk of the
 * car's block map, which is a hash lookup per block, and a unit is not something a player stares at
 * for its reaction time - ten ticks is fast enough to see and slow enough to be free.
 */
public class AtcUnitBlockEntity extends SmartBlockEntity
        implements IHaveGoggleInformation, net.minecraft.world.MenuProvider {

    /** How often the unit re-checks its place in the car, in ticks. */
    private static final int CHECK_PERIOD = 10;

    /**
     * What counts as standing still for uncoupling, in blocks per second - about a kilometre an
     * hour. A train held on its brakes creeps by a few centimetres; a joint opened at walking pace
     * is a joint somebody has to chase.
     */
    private static final double STANDSTILL = 0.25;

    private static final String TAG_STATUS = "atcStatus";
    private static final String TAG_ROLE = "atcRole";
    private static final String TAG_LEAD = "atcLead";
    private static final String TAG_LABEL = "atcLabel";
    private static final String TAG_TRAIN_NAME = "atcTrainName";
    private static final String TAG_SCREEN_TEXT = "screenText";
    private static final String TAG_SCREEN_SCROLL = "screenScroll";
    private static final String TAG_SCREEN_COLOR = "screenColor";

    /** The pass time a fresh unit scrolls at, in milliseconds. */
    public static final int DEFAULT_SCROLL = 14000;

    /** Lowest pass time the window offers; anything faster is unreadable at this size. */
    public static final int MIN_SCROLL = 4000;

    /** Highest pass time the window offers, in milliseconds. */
    public static final int MAX_SCROLL = 30000;

    /** The glass colour a fresh unit is fitted with: the pale cyan the screen has always been. */
    public static final int DEFAULT_SCREEN_COLOR = 0xFF9FD4E8;
    private static final String TAG_CAR_INDEX = "atcCar";
    private static final String TAG_CAR_COUNT = "atcCars";
    private static final String TAG_MAP = "atcMap";
    private static final String TAG_STATIONS = "atcStations";
    private static final String TAG_MAP_X = "atcMapX";
    private static final String TAG_MAP_Z = "atcMapZ";
    private static final String TAG_TRAIN_X = "atcTrainX";
    private static final String TAG_TRAIN_Z = "atcTrainZ";
    private static final String TAG_HEAD_X = "atcHeadX";
    private static final String TAG_HEAD_Z = "atcHeadZ";
    private static final String TAG_CARS = "atcCars";
    private static final String TAG_ZONE = "atcZone";
    private static final String TAG_ZONE_STATE = "atcZoneState";
    private static final String TAG_ROUTE_STATE = "atcRouteState";
    private static final String TAG_ROUTE_BLOCK = "atcRouteBlock";
    private static final String TAG_ROUTE_SECTIONS = "atcRouteSections";

    /** The automatic ceiling this unit holds, in km/h; 0 means it has none of its own. */
    private static final String TAG_CRUISE = "atcCruise";

    /**
     * How far the car must have moved between two samples to count as travelling, in blocks.
     *
     * <p>Two ticks at half a metre a second. Below it, a car rocking on its springs at a stand would
     * spin the heading arrow with noise.
     */
    private static final double HEADING_STEP = 0.05;

    /**
     * Beyond this, a change of position between two samples is a move rather than travel, in blocks.
     *
     * <p>Eight blocks in two ticks is 320 m/s, which no rake this mod drives will ever do. What does
     * cross that line is everything that is not driving: a desk copied with a blueprint landing on a
     * different track, a car teleported by a command, a sub-level rebuilt after a split. None of
     * those have a direction of travel, and pretending they do is how an arrow ends up pointing at
     * the neighbouring valley.
     */
    private static final double JUMP_STEP = 8.0;

    /**
     * How often the picture is re-captured for track that was laid or lifted, in ticks.
     *
     * <p>Not how often it follows the train: that is a distance, see {@link #RESYNC}. Five seconds
     * is how long a newly laid turnout stays off the map, which is about as long as a player takes
     * to look back at it.
     */
    private static final int MAP_PERIOD = 100;

    /**
     * How far the train may travel before the picture is re-captured around it, in blocks.
     *
     * <p><b>The picture is a window, not a camera.</b> It is captured around the train, so following
     * the train means re-capturing around the new position - but re-capturing walks every graph, and
     * doing that every tick would cost more than the picture is worth. So the window is re-cut when
     * the train has left the middle of it by this much, and the client slides what it already has
     * over the gap: a third of the radius is far enough that the track ahead is still in the picture,
     * and near enough that the far edge never fills with nothing.
     */
    private static final int RESYNC = 32;

    /** Ticks to wait after a walk that could not finish, before asking the graph again. */
    private static final int RETRY_PERIOD = 20;

    /** How often the car's world position is sampled, in ticks. */
    private static final int POSITION_PERIOD = 2;

    /**
     * How far the train must move, or how far its heading must swing, before the new position is
     * worth the forty bytes of a motion packet. Two tenths of a block is under a texel of the desk's
     * map at the scales it is drawn at.
     */
    private static final double MOTION_STEP = 0.2;
    private static final double MOTION_TURN = 0.04;

    /** How far away a client still needs the position: the range a desk map is legible from. */
    private static final double MOTION_RADIUS = 128.0;

    /**
     * How long a unit keeps commanding after its console stops answering, in ticks.
     *
     * <p><b>A failed search is not a removed console.</b> The console is found through the car's own
     * block map, which is a cache Sable rebuilds on paste and on chunk edges; for a few ticks after
     * either, the lookup comes back empty even though nothing was broken. Treated as an answer, that
     * empty result flipped the unit to "no console", hid the whole map, and flipped back a moment
     * later - the panel blinking off in normal running. Two seconds of grace covers the rebuild and
     * is short enough that a console genuinely taken away still reports promptly.
     */
    private static final int STATUS_GRACE = 40;

    /** Longest train-number strip sent to clients, in characters. */
    private static final int LABEL_MAX = 96;

    /** No answer yet, or no console to answer for. */
    private static final int ROLE_NONE = 0;
    /** This unit is on the driving locomotive and its own end holds the authority. */
    private static final int ROLE_LEAD_HERE = 1;
    /** This unit is on the driving locomotive but the authority is at the other end. */
    private static final int ROLE_LEAD_FAR = 2;
    /** This unit is on a helper; the train belongs to somebody else. */
    private static final int ROLE_HELPER = 3;

    /** What the unit makes of its own situation. */
    public enum Status {
        /** Beside a console and the only unit on this locomotive. */
        OK("ok"),
        /** No console in any of the six neighbouring cells. */
        NO_CAB("noCab"),
        /** Another unit on this locomotive comes first by position and owns it. */
        DUPLICATE("duplicate"),
        /**
         * A console is beside it, but there is no car under it.
         *
         * <p><b>The one state that used to be silent.</b> Without it, a unit that is bolted to a
         * wall next to a console - or to a car whose bogeys Sable has not reported yet - looked
         * exactly like a unit that is working: the window opened, the map drew, and the train marker
         * sat on the block's own position, which in a sub-level is a plot coordinate that never
         * moves. Every symptom of that - a marker that does not follow, an arrow that never appears -
         * pointed at the map instead of at the mounting.
         */
        NO_CAR("noCar");

        private final String key;

        Status(String key) {
            this.key = key;
        }

        /** Translation key suffix; see {@code atc.state.*}. */
        public String key() {
            return key;
        }
    }

    private Status status = Status.NO_CAB;

    /**
     * What this unit's locomotive is doing in the consist, mirrored to the client.
     *
     * <p>Carried rather than computed there: the answer needs the consist, the sub-level map and the
     * far end's key state, none of which the client has. It is the same reason the console mirrors
     * its role instead of working it out in the renderer.
     */
    private int role = ROLE_NONE;

    /** The driving locomotive's name when this unit is on a helper; empty otherwise. */
    private String roleLead = "";

    /** The train-number strip on the screen: every car's number, in consist order, space-separated. */
    private String label = "";

    /**
     * The train's own name, or its number until a player gives one.
     *
     * <p>Not the strip: the strip is every engine of the consist, because a screen has room for all
     * of them and a driver wants to see the whole train. This is the one name the timetable refers to
     * and the one the unit lets a player change.
     */
    private String trainName = "";

    /**
     * What the glass shows: the train-number strip when this is empty, or whatever the player typed.
     *
     * <p>An empty string means "follow the consist" rather than "a blank screen", because a unit that
     * has never been configured has to show something useful, and what it has is the strip. A player
     * who wants a blank screen can type a space.
     */
    private String screenText = "";

    /** One pass of the glass in milliseconds; 0 holds the text still. */
    private int screenScroll = DEFAULT_SCROLL;

    /** Glyph colour on the glass, ARGB. */
    private int screenColor = DEFAULT_SCREEN_COLOR;

    /** Which of those cars is the driving one, counted from zero. */
    private int carIndex;

    /** How many cars the strip stands for; at least one. */
    private int carCount = 1;

    /**
     * The track around this unit, as flat segments: a version byte, then four signed bytes per
     * segment. Built here and mirrored, because the client has no track graph to draw from.
     */
    private byte[] mapData = RouteMap.EMPTY;

    /** Stations inside the picture, nearest first. Same reason as the picture. */
    private List<RouteMap.Station> stations = List.of();

    /**
     * The whole consist's footprint: one segment per car, in offsets from the train's centre.
     *
     * <p>Mirrored to the client for the same reason as the picture - the client has no sub-levels to
     * measure. It travels with the block entity rather than on its own channel, and only when the
     * train has moved far enough for the copy to be visibly behind; a per-tick sync of the block
     * would drag the picture along with it.
     */
    private List<RouteMap.Car> cars = List.of();

    /**
     * The point machines and block sections inside the picture, in the same frame as its lines.
     *
     * <p>Where they are travels with the picture; what state they are in does not, because a switch
     * changes when a lever is pulled and a section changes with every wheel - both far more often
     * than the railway is rebuilt. The two halves are kept in this order, mark by mark, and the
     * states are sent separately against it.
     */
    private List<RouteMap.TrackMark> marks = List.of();

    /** One state per mark above, in that order; replaced whenever it is worth telling a window. */
    private byte[] markAspects = new byte[0];

    /** The tick the states above were measured in. */
    private long aspectsTick = Long.MIN_VALUE;

    /** Whether {@link #marks} has been taken at least once since this unit loaded. */
    private boolean marksReady;

    /** How many block sections a picture may mark, nearest first. */
    private static final int SECTION_MARKS = 40;

    /** Where the train was when the footprint was last pushed, so the next push is worth sending. */
    private double carSentX = Double.NaN;
    private double carSentZ = Double.NaN;

    /** How far the train may travel before a changed footprint is worth a block entity update. */
    private static final double CAR_SEND = 8.0;

    /**
     * The last route planned from this unit's window, or {@link TrackRoute#NONE}.
     *
     * <p><b>Not saved.</b> A plan is a request, not a state: it names a destination somebody chose
     * a moment ago, and a world reloaded tomorrow has no reason to still be going there. It is kept
     * in memory so a window reopened in the same session shows the line it was looking at, and it is
     * what the automatic side will read when it starts driving.
     */
    private TrackRoute route = TrackRoute.NONE;

    /**
     * Every way to the destination that was last planned, best first.
     *
     * <p><b>Kept beside the plan rather than on the client.</b> The ways are chosen from by index,
     * and an index is only a name for something if the list it indexes is the same list. Rebuilding
     * the list when a choice arrives would let a window left open while the track was relaid choose
     * way two of a plan the player never saw - which is the same class of mistake as a stale
     * inventory slot. So the server holds the ways it offered, and a choice names one of them.
     *
     * <p>Held in memory and not saved, like the plan itself. The first entry is the plan the automatic
     * side drives; the rest exist so that a driver can pick a different one before setting off.
     */
    private List<TrackRoute> ways = List.of();

    /**
     * How many ways one plan offers.
     *
     * <p>One per road of the destination, which is what the ways have become: a station with four
     * platforms offers four rows, and a cap of three made the fourth road unreachable from this
     * window while looking like a station that had three.
     */
    private static final int WAYS = 8;

    /**
     * The automatic side: the arithmetic that turns a plan into handle positions.
     *
     * <p>Not saved, for the same reason the plan is not: it describes a journey somebody asked for
     * a moment ago, and a world that reloaded tomorrow has no business continuing it. The unit comes
     * back standing still with the plan still drawn, which is the state a dispatcher expects.
     */
    private final AutoPilot pilot = new AutoPilot();

    /** Whether the automatic side is currently working the lead console's handles. */
    private boolean autoRunning;

    /**
     * Whether the point machines along the plan last agreed with it.
     *
     * <p>Cached rather than asked on every tick: the walk covers every machine in the dimension and
     * the answer only changes when somebody throws points, which is not a per-tick event. The value
     * is handed to the controller as "the railway ahead is open"; a closed road brakes the train
     * without ending the run.
     */
    private boolean roadOpen = true;

    /**
     * Turnouts the plan runs through that no point machine drives, as of the last sweep.
     *
     * <p>The count behind "the road is closed and no machine said so": the machines cannot report a
     * turnout they were never placed beside, so the only way to name that failure is to ask the rails
     * - and the answer has to be remembered between sweeps, because the verdict is taken every tick
     * and the sweep is not.
     */
    private int unmannedTurnouts;

    /** When the turnout sweep last ran, in game time; far enough back to run on the first tick. */
    private long turnoutSweptAt = -TURNOUT_PERIOD;

    /** How many ticks between turnout sweeps. */
    private static final int TURNOUT_PERIOD = 10;

    /**
     * The fastest this unit's automatic runs may go, in km/h; 0 means "the mod's own line speed".
     *
     * <p><b>Why a unit setting and not a constant.</b> The controller's own ceiling is line speed for
     * the stock this mod is built around, and it is deliberately below what a locomotive can do - but
     * "what a railway is laid for" is a property of the railway, not of the mod. A yard shunt, a rake
     * of empties, a line whose curves were built for a third of line speed: all of them want a lower
     * number, and the person who knows it is standing at the desk. The unit remembers it per train,
     * which is the right scope - two trains on one line can want two different numbers.
     *
     * <p>Zero is the default rather than a stored 72, so a unit that has never been told anything
     * follows the mod when the mod's own line speed is revised, instead of being frozen at a number
     * that was copied out of a constant once.
     */
    private int cruiseKmh;

    /** The ceiling in force, blocks per second. */
    public double cruiseMps() {
        return cruiseKmh > 0 ? cruiseKmh / 3.6 : AutoPilot.defaultCruise();
    }

    /** The ceiling as the panel states it, km/h. */
    public int cruiseKmh() {
        return cruiseKmh > 0 ? cruiseKmh : (int) Math.round(AutoPilot.defaultCruise() * 3.6);
    }

    /** The highest setting the panel's scale offers, km/h. */
    public static final int CRUISE_MAX = (int) Math.round(AutoPilot.MAX_CRUISE * 3.6);

    /**
     * Set the ceiling this unit runs at, km/h; 0 puts the mod's own line speed back.
     *
     * <p><b>A number rather than a step.</b> The ceiling used to walk a ladder of seven values on a
     * right-click, which made "what the driver wants" a thing the server chose the nearest of. The
     * panel now has a scale and a handle and sends the value the handle is on; this method is only
     * the clamp. It stays here rather than in the menu because the unit is what the value belongs to
     * - the saved number, the running controller and the panel's readout all come from it.
     *
     * <p>Clamped against {@link #CRUISE_MAX}, which is the controller's own limit rather than a
     * second number: a scale that could be dragged past the ceiling would be a scale whose far end
     * does nothing.
     */
    public int setCruiseKmh(int kmh) {
        cruiseKmh = Math.max(0, Math.min(CRUISE_MAX, kmh));
        setChanged();
        notifyUpdate();
        if (autoRunning) {
            pilot.setCruise(cruiseMps());
        }
        return cruiseKmh();
    }

    /** Ticks since the railway ahead was last asked about. */
    private int roadTimer;

    /**
     * What the machines along the plan last reported, with the first one that disagreed named.
     *
     * <p>Kept beside {@link #roadOpen} rather than instead of it: the controller needs a yes or a no,
     * and a person needs the machine that said no. Deriving the second from the first after the fact
     * would mean asking the switches again at a moment that is no longer the one being explained.
     */
    private PointMachineIndex.Report switchReport = PointMachineIndex.Report.OPEN;

    /**
     * The run as it happened, for the half minute before something went wrong.
     *
     * <p>Written every tick while the unit is driving and read only when it stops badly. The cost is
     * one array write per tick; the value is that a train found beside its line can be explained
     * afterwards, which is otherwise impossible - the controller has stopped by the time anybody
     * looks, and a standing train says nothing about what it was doing.
     */
    private final RunLog runLog = new RunLog();

    /**
     * The run as it happens, on disk.
     *
     * <p>Beside the ring rather than instead of it: the ring answers "what were the last thirty
     * seconds" from a command with no file reading, and this answers "what did the whole run do"
     * the next morning. A field rather than a static because a unit is one train, and two trains
     * sharing a writer would interleave their samples into a file nobody could read.
     */
    private final RunFile runFile = new RunFile();

    /** Samples written to the run file this run, for the dense-then-sparse rate. */
    private int traceTicks;

    /** Game time the run's record was opened, so file notes can say how far into the run they are. */
    private long recordStart;

    /** The mode and road state written last, so a change is noted once instead of every tick. */
    private AutoPilot.Mode lastMode = AutoPilot.Mode.LOST;
    private boolean lastRoad = true;

    /**
     * The hold written last, so a train that starts waiting says why once.
     *
     * <p><b>The mode does not change when the reason does.</b> Waiting for points, for a route and
     * for a block are all {@link AutoPilot.Mode#HELD}, so a run that began waiting for a switch and
     * then waited for a block looked, in the record, like one long hold with no seam. A train held
     * at its origin - the report this file exists for - is one line in this field.
     */
    private AutoPilot.Hold lastHold = AutoPilot.Hold.NONE;

    /**
     * The reverser sign last written down, and whether it had been measured.
     *
     * <p>Kept because it is the answer to the question a run that leaves its line always turns
     * into: which way did the controller think forwards was, and was it ever checked. The samples
     * carry the handle position; only a note can say that the position changed because the probe
     * turned it over.
     */
    private int lastSign;
    private boolean lastVerified;

    /** Tick of the last note about drifting off the plan, so a drift is one note every five seconds. */
    private long lastOffNote;

    /**
     * Switches already written into the record this run, so one switch is one note.
     *
     * <p>Keyed by passage rather than by machine: a loop meets the same machine twice, and the
     * second passage is a different thing to write down - a different road was asked for there, and
     * that is exactly the case a record has to be able to show.
     */
    private final Set<String> loggedSwitches = new HashSet<>();

    /** Consecutive ticks the road ahead has been closed, for noticing a switch that will not move. */
    private int closedTicks;

    /** Whether this run has already written itself out; a stuck switch writes once, not once a tick. */
    private boolean dumped;

    /** How far off the plan earns a note; the controller tolerates six before it gives up. */
    private static final double OFF_NOTE = 2.5;

    /**
     * Samples written to the run file every tick before it thins out.
     *
     * <p>Ten seconds. Everything a start can go wrong with happens in that window - the refusal,
     * the reverser probe, the first switch - and after it the sparse rate costs nothing while
     * keeping a night's run to a few megabytes.
     */
    private static final int DENSE_TICKS = 200;

    /** Ticks a closed road is watched before the run writes itself out. Five seconds. */
    private static final int CLOSED_DUMP = 100;

    /** Where run records go, under the game directory. */
    private static final String LOG_DIR = "logs/create_railway_engineering";

    /**
     * Every unit loaded, by dimension, so a command can find the train it is being asked about.
     *
     * <p>Weak in effect rather than in type: a unit takes itself out when it is removed, and the
     * entry of a chunk that unloaded without that is filtered by checking the level and the removal
     * flag on the way past. A concurrent map because a command runs on the server thread while the
     * units tick - the two are the same thread today, and a registry that only works because of that
     * is a trap for whoever moves the command later.
     */
    private static final Map<ResourceKey<Level>, Set<AtcUnitBlockEntity>> UNITS =
            new ConcurrentHashMap<>();

    /** Ticks since the route was last renewed, or last offered again after a refusal. */
    private int holdTimer;

    /** How often the railway ahead is asked, in ticks. */
    private static final int ROAD_PERIOD = 4;

    /**
     * Room left between where the braking curve ends and the block boundary itself, in blocks.
     *
     * <p>The plan is measured from the middle of the car the unit stands on, and the car's front
     * buffer is half a car ahead of that. Stopping the <i>middle</i> on the boundary would put the
     * nose of the train in the next block, which is the one thing a block system exists to prevent -
     * so the boundary is treated as being this much nearer than it is.
     */
    private static final double BLOCK_MARGIN = 4.0;

    /**
     * The speed above which the engine is kept running even with the throttle shut, in metres per
     * second.
     *
     * <p>A train rolling at line speed is still being worked - the compressor, the cooling, the
     * control supply - and shutting the diesel down between two power notches would be both
     * unrealistic and hard on the machine. Idle is what a coasting run gets.
     */
    private static final double ENGINE_RUN_MPS = 0.5;

    /**
     * The block section this train is standing in, as the panel shows it; {@code 0} when the rails
     * under it are unknown.
     *
     * <p>Carried to the client because the panel and the goggles are drawn there and the client has
     * no track graph. Recomputed on the unit's own slow timer rather than every tick: a block
     * changes when a train crosses a boundary, which is a once-a-minute event, not a per-tick one.
     */
    private int zone;

    /** What that block is doing: {@link #ZONE_CLEAR}, {@link #ZONE_MINE} or {@link #ZONE_OTHER}. */
    private int zoneState;

    /** Clear: nothing stands in it. */
    private static final int ZONE_CLEAR = 0;
    /** This train is in it - the normal answer for the block under one's own wheels. */
    private static final int ZONE_MINE = 1;
    /** Somebody else is in it. */
    private static final int ZONE_OTHER = 2;

    /**
     * Distance to the next block this train may not enter, in blocks; {@link Double#MAX_VALUE} while
     * the road is open.
     *
     * <p>Not mirrored: it changes with every metre the train moves, and four numbers a second on the
     * update tag is a leak for a figure the driver reads as "the brake is coming on".
     */
    private double blockAhead = Double.MAX_VALUE;

    /**
     * Whether this train holds its route: {@link #ROUTE_NONE}, {@link #ROUTE_HELD} or
     * {@link #ROUTE_BLOCKED}.
     *
     * <p><b>The route above the blocks.</b> The block layer grants track a braking distance at a
     * time, which is right for safety and wrong for ownership: two trains meeting on a single line
     * each claim the piece the other needs and neither moves. A route is offered to {@link
     * RouteTable} as a whole before the run starts, and a train that does not hold one does not
     * drive - which is the only way "one train per line" can be decided before the argument rather
     * than in the middle of it.
     *
     * <p>Mirrored, because the window prints it and the client has no way to ask the server.
     */
    private int routeState = ROUTE_NONE;

    /** The block that stood in the way of the last offer, or 0; mirrored for the same reason. */
    private int routeBlock;

    /** How many blocks the held route covers; 0 when it holds none. */
    private int routeSections;

    /** No route: never offered, or the offer was withdrawn with the plan. */
    private static final int ROUTE_NONE = 0;
    /** Every block of the plan is this train's and every switch on it is held for it. */
    private static final int ROUTE_HELD = 1;
    /** The line is somebody else's; the train stands with the brake on until it is free. */
    private static final int ROUTE_BLOCKED = 2;

    /**
     * Ticks between attempts to take a line that was refused, or to take it again after it lapsed.
     *
     * <p>Not the four-tick road period: writing a route means resolving a chain of edges, reading
     * the roads of every switch on it and claiming every block, which is far more than the question
     * a running train re-asks. Once a second is often enough for a line to become free, and rare
     * enough that standing at a closed entrance costs nothing.
     */
    private static final int HOLD_RETRY = 20;

    /** Why the last run ended, as an index into {@link #AUTO_STOP_KEYS}; 0 while it has not. */
    private int autoStop;

    /** What the controller was doing when it was stopped, as an {@link AutoPilot.Mode} ordinal. */
    private int autoStopMode = AutoPilot.Mode.LOST.ordinal();

    /**
     * The reasons a run can end that are not the controller's own verdict.
     *
     * <p>The controller says why it stopped in its {@link AutoPilot.Mode}; everything that stops it
     * from outside - a person, the far end taking the authority, a plan cleared under it - has no
     * mode to put it in. Both are mirrored as small numbers so the window can print either without
     * a string crossing the wire.
     */
    private static final String[] AUTO_STOP_KEYS = {
            "",
            "create_railway_engineering.atc.auto.stop.takenOver",
            "create_railway_engineering.atc.auto.stop.authority",
            "create_railway_engineering.atc.auto.stop.route",
            "create_railway_engineering.atc.auto.stop.noCab",
            "create_railway_engineering.atc.auto.stop.gearbox"};

    private static final int STOP_NONE = 0;
    private static final int STOP_TAKEN_OVER = 1;
    private static final int STOP_AUTHORITY = 2;
    private static final int STOP_ROUTE = 3;
    private static final int STOP_NO_CAB = 4;
    private static final int STOP_GEARBOX = 5;

    /**
     * The same stops as bare words, for the run log.
     *
     * <p>The keys above are language keys and end up as a translated sentence on a panel; the file
     * is read by whoever is looking at the run, in an editor, and a sentence with a translation in
     * it is a column that changes width with the language. The file says {@code takenOver}.
     */
    private static final String[] STOP_NAMES = {"none", "takenOver", "authority", "route",
            "noCab", "gearbox"};

    /**
     * Where the picture was cut from, in world coordinates.
     *
     * <p><b>Not this block's position.</b> A unit on a car sits in a sub-level plot, and the plot
     * does not move when the train does: a picture measured from it would stand still while the
     * railway ran away underneath. The picture is therefore cut around the car's own position in the
     * world, and re-cut when the car has moved far enough for that to matter.
     */
    private BlockPos mapCenter;

    /**
     * How far the picture reaches from its centre, in blocks.
     *
     * <p><b>Asked for by the window, not fixed here.</b> A window shows whatever its zoom allows,
     * and a picture cut to a smaller reach than that shows a railway that stops in the middle of the
     * glass. The first version cut every picture at two hundred and fifty-six blocks and clamped the
     * window's zoom-out to match, which is why the track appeared to end a third of the way across.
     * The window now says how far it can see and the picture is cut to fit; the value is kept
     * per unit so a re-cut after a train move uses the same reach.
     */
    private int mapRadius = RouteMap.RADIUS;

    /** Bumped every time the picture is replaced, so a window can tell it is looking at an old one. */
    private int mapEpoch;

    /**
     * The game time before which a walk that failed is not asked again.
     *
     * <p>A rebuild of the graphs is over in a tick or two, so the retry is soon - but "soon" as a
     * number, not as "every tick from now on": a walk that throws for a reason other than a rebuild
     * would otherwise be run twenty times a second over every graph in the world, which is a lag
     * spike nobody could attribute to a map.
     */
    private long mapRetryAt;

    /** The car's centre in the world, sampled a few ticks at a time; NaN until the first sample. */
    private double trainX = Double.NaN;
    private double trainZ = Double.NaN;

    /**
     * The car's height in the world, from the same sample as {@link #trainX}.
     *
     * <p><b>The block's own Y is not this number.</b> On a physicalised rake the unit stands in a
     * Sable sub-level plot, and {@code worldPosition.getY()} is where that plot sits - measured, 129
     * while the railway under the wheels is at -48. Anything that has to sweep the world at the
     * train's height has to use the wheels', and the wheels are the bogeys.
     */
    private double trainY = Double.NaN;

    /**
     * Which way the train is travelling, as a unit vector on the ground plane; (0, 0) until known.
     *
     * <p><b>There is no such field to read.</b> A car is a Sable sub-level with a pose, and the pose
     * has a rotation - but which of the car's two ends that rotation calls "front" is a property of
     * how the car was built, not of how it is being driven. The one fact that cannot be wrong is the
     * movement itself: two samples of the car's position give the direction it actually went, signed
     * by the railway rather than by the model.
     *
     * <p><b>Held while stopped.</b> A train that stops has not turned round, so the last heading is
     * still the answer and clearing it would make the arrow vanish at every platform. Before the
     * train has ever moved the arrow is drawn along the car's own axis, taken from its two most
     * distant bogeys - the axis is right, the sense is a coin toss until the first metre of travel
     * settles it, and a coin toss is the honest description of what the world tells us at that point.
     */
    private double headX;
    private double headZ;

    /**
     * Whether {@link #headX}/{@link #headZ} came from watching the train move, or from its axis.
     *
     * <p><b>The difference decides which way a plan is drawn.</b> A car's axis is a line, not an
     * arrow: {@link #axialHeading} takes the pair of bogeys furthest apart and reads a direction off
     * them, and which way that arrow points depends on how the list of bogeys happened to be
     * ordered. Good enough to draw a marker; not good enough to choose the end of a piece of track
     * the train is going to leave by, because half the time it chooses the other one - and a plan
     * drawn out of the back of the train is a plan the train has to run backwards for the whole
     * journey. Only a measured heading is offered to a route search.
     */
    private boolean headMeasured;

    /**
     * Whether the car's position has been sampled since this desk loaded.
     *
     * <p>Not saved. The first sample after a load has to be told apart from the second: only the
     * second one measures a distance this desk actually watched the train cover.
     */
    private boolean sampled;

    /** Ticks until the picture is rebuilt. */
    private int mapTimer;

    /** Ticks until the car's position is sampled again. */
    private int positionTimer;

    /** The measured speed carried to the window, refreshed with the role rather than every tick. */
    private double shownSpeed = Double.NaN;

    /** Last state pushed to watching clients; null until the first push. */
    private Status sent;

    /** Last role and lead name pushed, so a change also pushes. */
    private int sentRole = ROLE_NONE;
    private String sentLead = "";
    private String sentLabel = "";
    private int sentCar;
    private int sentCars = 1;
    private int sentZone;
    private int sentZoneState;
    private int sentRouteState;
    private int sentRouteBlock;
    private int sentRouteSections;

    private int checkTimer;

    /** Consecutive ticks the console has been out of reach while this unit believes it commands. */
    private int failStreak;

    // ------------------------------------------------------------ keeping the run loaded

    /**
     * The key this unit's keep-alive tickets are filed under, or null while it holds none.
     *
     * <p>The unit's own position, which is the one identifier a car cannot take away: a sub-level
     * rebuilt from a blueprint, uncoupled or replaced arrives with a new id, and a ticket remembered
     * by car id would be left behind on a car nobody owns.
     */
    private String keepKey;

    /** The world chunks currently held by this unit, packed {@code ChunkPos} longs. */
    private final it.unimi.dsi.fastutil.longs.LongOpenHashSet keptChunks =
            new it.unimi.dsi.fastutil.longs.LongOpenHashSet();

    /** Where the kept area was last cut from, so it is only re-cut when that matters. */
    private double keepX = Double.NaN;
    private double keepZ = Double.NaN;

    /** Ticks since the kept area was last renewed. */
    private int keepTimer;

    /** How often the kept area is renewed regardless of movement, in ticks. */
    private static final int KEEP_PERIOD = 20;

    /** How far the train may move before the kept area is re-cut, in blocks. */
    private static final double KEEP_STEP = 12.0;

    /**
     * How far ahead of the train its chunks are loaded, in blocks, at rest.
     *
     * <p>Loading only what is under the wheels means the chunk the train is about to enter is
     * generated while the bogey is already there, which stalls a tick and reads as a stutter. Two
     * seconds of travel is enough slack for generation and costs four chunks at most; it grows with
     * speed, because a fast train leaves that slack behind in a moment.
     */
    private static final double KEEP_AHEAD_MIN = 32.0;
    private static final double KEEP_AHEAD_MAX = 64.0;

    /** Room added around the consist footprint before its chunks are taken, in blocks. */
    private static final double KEEP_MARGIN = 8.0;

    /**
     * How far from the train's own chunk the footprint may reach, in chunks.
     *
     * <p>A bound, not a design: any consist that fits a platform fits inside four chunks of its
     * middle. It exists so a corrupted offset - a blueprint pasted across a plot edge, a car whose
     * bogeys report a number from another space - cannot make one unit hold a few thousand chunks.
     */
    private static final int KEEP_REACH = 4;

    /** The last position and heading broadcast to clients; NaN until the first packet. */
    private double motionX = Double.NaN;
    private double motionZ = Double.NaN;
    private double motionHeadX;
    private double motionHeadZ;

    public AtcUnitBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.ATC_UNIT.get(), pos, state);
    }

    /** What the unit makes of itself, as the client was last told; usable on either side. */
    public Status status() {
        return status;
    }

    /** Whether this unit is in a state where it could command a train. */
    public boolean operational() {
        return status == Status.OK;
    }

    /** The train-number strip the screen scrolls; empty until the consist is resolved. */
    public String screenLabel() {
        return label;
    }

    /** Which car of the strip drives, counted from zero. */
    public int screenCar() {
        return carIndex;
    }

    /** How many cars the strip stands for; at least one. */
    public int screenCars() {
        return carCount;
    }

    /** The track picture, as bytes; empty until the first capture. */
    public byte[] mapBytes() {
        return mapData;
    }

    /** The stations inside the picture, nearest first. */
    public List<RouteMap.Station> stationList() {
        return stations;
    }

    /**
     * Where the picture was cut from: the offsets in it are relative to this point.
     *
     * <p>The train's position, not the block's: see {@link #mapCenter}.
     */
    public BlockPos mapOrigin() {
        return mapCenter == null ? trainPos() : mapCenter;
    }

    /** Which capture of the picture this is; a window compares it to what it has. */
    public int mapEpoch() {
        return mapEpoch;
    }

    /** How far the picture reaches from its centre, in blocks. */
    public int mapRadius() {
        return mapRadius;
    }

    /**
     * Cut the picture again to a new reach, as the window asks when it is zoomed.
     *
     * <p>Clamped to what the format can carry: a byte-coordinate picture of a thousand blocks is
     * already thirty kilobytes, and a window that asks for more is asking for the network map rather
     * than for this panel. A reach that has not changed is not re-cut - a window sends its reach on
     * every zoom step, including the ones that only zoom in.
     */
    public void setMapRadius(int radius) {
        int kept = Math.max(RouteMap.MIN_RADIUS, Math.min(RouteMap.MAX_RADIUS, radius));
        if (kept == mapRadius) {
            return;
        }
        mapRadius = kept;
        maintainMap(true);
    }

    /** The car's centre, east coordinate, in the world; 0 until the first sample. */
    public int trainX() {
        return Double.isNaN(trainX) ? worldPosition.getX() : (int) Math.round(trainX);
    }

    /** The car's centre, south coordinate, in the world; 0 until the first sample. */
    public int trainZ() {
        return Double.isNaN(trainZ) ? worldPosition.getZ() : (int) Math.round(trainZ);
    }

    /**
     * The car's centre, height, in the world; the block's own Y until a bogey has been seen.
     *
     * <p>Falling back to the block's Y is wrong on a car and right for a unit standing on the ground,
     * which is the only way to be honest about a unit that has never moved: the caller is told
     * something, and {@code NO_CAR} is already reporting that it has never moved.
     */
    public double trainY() {
        return Double.isNaN(trainY) ? worldPosition.getY() : trainY;
    }

    /** Measured speed of the train this unit stands on, blocks per second; NaN when unreadable. */
    public double speedMps() {
        // Cached rather than asked for: the answer needs the car's block map and the consist, and
        // the window asks for it once a tick. Ten ticks of lag on a speed readout is invisible;
        // walking the sub-level's block map every tick is not.
        return shownSpeed;
    }

    /** The role as a small number, for the window's data slot. */
    public int roleIndex() {
        return role;
    }

    /** The status as a small number, for the window's data slot. */
    public int statusIndex() {
        return status.ordinal();
    }

    /** The lead locomotive's name when this unit is on a helper; empty otherwise. */
    public String roleLeadName() {
        return roleLead;
    }

    @Override
    public void addBehaviours(List<BlockEntityBehaviour> behaviours) {
        // None. The unit has nothing to delegate yet; the automatic side will hang off this entity.
    }

    @Override
    public void initialize() {
        super.initialize();
        Level level = getLevel();
        if (level != null && !level.isClientSide) {
            // Registered here rather than on load: this is the point at which the unit is whole -
            // block entity attached, level known, behaviours ready - and a command that asks for
            // "the nearest unit" must not be handed one that is still being built.
            unitsOf(level).add(this);
            check(level);
            samplePosition(level);
            maintainMap(true);
            // <b>A ticket outlives the session that placed it.</b> Sable saves it and re-loads the
            // car from it, so a unit that comes back from a restart is already being kept loaded -
            // and a run, which is deliberately not saved, is not. What is left is a loaded train
            // going nowhere, which is a chunk loader nobody asked for: it is handed back here, and
            // picked up again the moment somebody starts a run.
            if (level instanceof ServerLevel server) {
                KeepLoaded.releaseCars(server, KeepLoaded.keyFor(worldPosition));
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
        if (++positionTimer >= POSITION_PERIOD) {
            positionTimer = 0;
            samplePosition(level);
            broadcastMotion(level);
        }
        if (++checkTimer >= CHECK_PERIOD) {
            checkTimer = 0;
            check(level);
        }
        // Before the driving step, so the ground the train is about to run onto is already loaded
        // when the controller asks for it. A held train renews on the timer; a moving one on distance.
        keepTick(level);
        // Every tick, not on the position's clock: the throttle has to be able to come off between
        // two samples of where the train is, and a braking curve evaluated ten times a second is a
        // curve with corners.
        driveAuto(level);
        boolean due = ++mapTimer >= MAP_PERIOD;
        if (due) {
            mapTimer = 0;
        }
        maintainMap(due);
    }

    /**
     * Keep the picture around the train: re-cut it when the train has left the middle, and re-cut it
     * on a slow timer for track that was laid or lifted near a standing train.
     *
     * <p><b>The comparison is the point.</b> The walk itself is cheap-ish, but pushing half a
     * kilobyte of segments to every watching client when nothing was built would be a leak; and a
     * client that had its picture replaced needs to know, so the epoch only moves when the bytes or
     * the origin actually do.
     */
    private void maintainMap(boolean trackMayHaveChanged) {
        Level level = getLevel();
        if (level != null && level.getGameTime() < mapRetryAt) {
            return;
        }
        BlockPos centre = trainPos();
        boolean moved = mapCenter == null || centre.distSqr(mapCenter) >= (double) RESYNC * RESYNC;
        if (!moved && !trackMayHaveChanged) {
            return;
        }
        byte[] next = RouteMap.captureOrNull(centre, mapRadius);
        List<RouteMap.Station> nextStations = RouteMap.stationsOrNull(centre, mapRadius);
        if (next == null || nextStations == null) {
            // The graph was being rebuilt while the walk ran, so this pass has nothing to say. The
            // picture already on the glass stays: it is anchored to its own origin, so it keeps
            // showing the same railway in the same place until a settle walk replaces it. Pushing
            // the empty result instead is what made the map blank at random during building.
            if (level != null) {
                mapRetryAt = level.getGameTime() + RETRY_PERIOD;
            }
            return;
        }
        // The marks are taken on every pass, not only when the lines change, and they join the
        // comparison: a machine placed beside track that was already mapped, or one broken off,
        // changes no line at all, and a unit loaded into a world whose picture is byte-for-byte the
        // one it saved would never take them up if they rode on the picture's own equality.
        List<RouteMap.TrackMark> nextMarks = captureMarks(level, centre);
        if (!moved && marksReady && java.util.Arrays.equals(next, mapData)
                && nextStations.equals(stations) && nextMarks.equals(marks)) {
            return;
        }
        mapData = next;
        stations = nextStations;
        marks = nextMarks;
        marksReady = true;
        aspectsTick = Long.MIN_VALUE;
        mapCenter = centre;
        mapEpoch++;
        sendData();
    }

    /**
     * Everything the picture can put a state on: the point machines beside it and its block sections.
     *
     * <p><b>Both are taken at the same moment and in one order.</b> The window draws a state at a
     * mark's position, so the position and the state have to be agreed on an index rather than
     * re-found by coordinate every frame: switches first, sorted by position so that two captures of
     * the same yard agree, then sections numbered as the partition numbers them.
     *
     * <p>Machines are ordered by their own coordinates rather than the registry's, which is a hash
     * map and would give a different order - and therefore a different mark index - after a reload.
     */
    private List<RouteMap.TrackMark> captureMarks(Level level, BlockPos centre) {
        List<RouteMap.TrackMark> found = new ArrayList<>();
        List<BlockPos> machines = new ArrayList<>(PointMachineIndex.all(level).keySet());
        machines.sort(Comparator.<BlockPos>comparingInt(pos -> pos.getX())
                .thenComparingInt(pos -> pos.getZ()));
        int number = 0;
        for (BlockPos pos : machines) {
            int dx = pos.getX() - centre.getX();
            int dz = pos.getZ() - centre.getZ();
            if (Math.abs(dx) > mapRadius || Math.abs(dz) > mapRadius) {
                continue;
            }
            // The lamp is the machine's own answer, read from the block state it keeps it in. A
            // machine that has been broken off is not in the registry any more; one whose chunk went
            // away keeps its last known state rather than claiming to be dark.
            found.add(new RouteMap.TrackMark(dx, dz, RouteMap.MARK_SWITCH,
                    lampAt(level, pos), ++number));
            if (found.size() >= RouteMap.MAX_MARKS) {
                return List.copyOf(found);
            }
        }
        for (BlockNetwork.Span span
                : BlockNetwork.spans(level, centre.getX() + 0.5, centre.getZ() + 0.5,
                        mapRadius, SECTION_MARKS)) {
            int dx = (int) Math.round(span.x()) - centre.getX();
            int dz = (int) Math.round(span.z()) - centre.getZ();
            found.add(new RouteMap.TrackMark(dx, dz, RouteMap.MARK_SECTION,
                    RouteMap.SECTION_CLEAR, span.id()));
            if (found.size() >= RouteMap.MAX_MARKS) {
                break;
            }
        }
        return List.copyOf(found);
    }

    /**
     * One state per mark, measured now.
     *
     * <p>Cheap enough to ask for several times a second and too expensive to ask for every tick: a
     * section's state is a cache lookup, but a switch's is a block lookup and the occupancy behind
     * either is a pass over the bogeys. Callers that push this to a window ask on a timer.
     */
    public byte[] markAspects() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return markAspects;
        }
        long now = level.getGameTime();
        if (now == aspectsTick) {
            return markAspects;
        }
        aspectsTick = now;
        if (marks.isEmpty()) {
            markAspects = new byte[0];
            return markAspects;
        }
        Set<UUID> mine = Set.of();
        DriverCabBlockEntity cab = cab();
        if (cab != null) {
            mine = Consist.of(level, cab).subLevels();
        }
        byte[] next = new byte[marks.size()];
        BlockPos origin = mapOrigin();
        for (int i = 0; i < marks.size(); i++) {
            RouteMap.TrackMark mark = marks.get(i);
            if (mark.kind() == RouteMap.MARK_SWITCH) {
                next[i] = (byte) lampAt(level, origin.offset(mark.dx(), 0, mark.dz()));
            } else {
                next[i] = (byte) sectionAspect(level, mark.number(), mine);
            }
        }
        markAspects = next;
        return next;
    }

    /**
     * The machine's own lamp, read from the block state it keeps it in.
     *
     * <p>Dark when the chunk is not loaded: the machine's last indication is not known here, and a
     * mark that claimed to be clear because the box could not be seen would be the one wrong answer
     * on the picture.
     */
    private static int lampAt(Level level, BlockPos pos) {
        if (!level.isLoaded(pos)) {
            return RouteMap.SWITCH_DARK;
        }
        BlockState state = level.getBlockState(pos);
        return state.getBlock() instanceof PointMachineBlock
                ? state.getValue(PointMachineBlock.LAMP) : RouteMap.SWITCH_DARK;
    }

    /** Free, occupied by this train, occupied by somebody else, or given to this train and still empty. */
    private static int sectionAspect(Level level, int id, Set<UUID> mine) {
        BlockNetwork.State state = BlockNetwork.state(level, id, mine);
        if (state.cars() > 0) {
            return state.foreign() ? RouteMap.SECTION_OTHER : RouteMap.SECTION_MINE;
        }
        return BlockNetwork.held(level, id) ? RouteMap.SECTION_HELD : RouteMap.SECTION_CLEAR;
    }

    /**
     * Where this car stands in the world, as the middle of its bogeys.
     *
     * <p><b>The block's own position cannot answer this.</b> On a car it is a plot coordinate that
     * never changes, and a map cut around it would show the same window while the train ran off the
     * edge of it. The bogeys are the car's contact with the world and Sable already reports their
     * positions, so their middle is the train's position as far as a map is concerned. A unit that is
     * not on a car has no bogeys and falls back to standing where it is placed.
     */
    private void samplePosition(Level level) {
        java.util.UUID car = SableBogeys.subLevelOf(level, this);
        List<SableBogeys.Bogey> bogeys = SableBogeys.inCar(level, car);
        double previousX = trainX;
        double previousZ = trainZ;
        if (bogeys.isEmpty()) {
            // <b>Hold the last known position rather than falling back to this block.</b> On a car
            // the block's own position is a plot coordinate: it never moves, and it is not in the
            // same space as the railway. Using it would put the map at the plot's origin and, worse,
            // make the next sample compare two positions from different spaces and read the jump as
            // a direction of travel. A unit that has never seen a bogey keeps NaN, which the getters
            // answer with the block's position - honest, and flagged as NO_CAR.
        } else {
            double sumX = 0;
            double sumZ = 0;
            double sumY = 0;
            for (SableBogeys.Bogey bogey : bogeys) {
                sumX += bogey.x();
                sumZ += bogey.z();
                sumY += bogey.y();
            }
            trainX = sumX / bogeys.size();
            trainZ = sumZ / bogeys.size();
            trainY = sumY / bogeys.size();
        }
        // Heading from the movement itself: the only direction on a railway that cannot be wrong.
        // The threshold is half a metre a second, so a car rocking on its springs at a stand does not
        // spin the arrow.
        //
        // <b>The first sample after a load is not movement.</b> The stored position comes back
        // rounded to whole blocks - and a copied desk arrives carrying the original's position,
        // whatever corner of the map that is - so the gap between it and this sample measures
        // bookkeeping, not travel. Reading a direction out of that gap is what made a standing
        // locomotive grow an arrow pointing at nothing the moment its chunk loaded.
        boolean resuming = !sampled;
        sampled = true;
        if (!resuming && !Double.isNaN(previousX) && !Double.isNaN(previousZ)) {
            double dx = trainX - previousX;
            double dz = trainZ - previousZ;
            double distance = Math.sqrt(dx * dx + dz * dz);
            if (distance > JUMP_STEP) {
                // Moved, not driven: a teleport, a blueprint's copy landing, a sub-level rebuilt.
                // Nothing about the direction of travel can be read from a jump, so the arrow is
                // dropped rather than aimed - the next genuine sample puts it back.
                headX = 0;
                headZ = 0;
                headMeasured = false;
            } else if (distance > HEADING_STEP) {
                headX = dx / distance;
                headZ = dz / distance;
                headMeasured = true;
            }
        }
        if (!headingKnown() && bogeys.size() > 1) {
            axialHeading(bogeys);
        }
        refreshCars(level);
    }

    /**
     * Tell nearby clients where the train is, without touching the picture.
     *
     * <p><b>Separate from the update tag on purpose.</b> That tag carries the whole track picture,
     * so it could only afford to be sent every thirty-two blocks of travel - which is why the desk's
     * marker used to sit where the train had been half a minute ago and then jump. A position is
     * forty bytes; sent on its own it can arrive ten times a second.
     *
     * <p>Only clients that could be looking at a desk are told. The packet is cheap, but a hundred
     * of them a second to a player in another base is not free, and this radius is about as far as
     * the desk's own lettering can be read from.
     */
    private void broadcastMotion(Level level) {
        if (!(level instanceof ServerLevel server) || Double.isNaN(trainX) || Double.isNaN(trainZ)) {
            return;
        }
        double dx = trainX - motionX;
        double dz = trainZ - motionZ;
        boolean moved = Double.isNaN(motionX) || dx * dx + dz * dz >= MOTION_STEP * MOTION_STEP;
        boolean turned = Math.abs(headX - motionHeadX) + Math.abs(headZ - motionHeadZ)
                >= MOTION_TURN;
        if (!moved && !turned) {
            return;
        }
        motionX = trainX;
        motionZ = trainZ;
        motionHeadX = headX;
        motionHeadZ = headZ;
        AtcMotionPayload payload = new AtcMotionPayload(worldPosition, (float) trainX,
                (float) trainZ, (float) headX, (float) headZ);
        double radiusSqr = MOTION_RADIUS * MOTION_RADIUS;
        for (ServerPlayer player : server.players()) {
            if (player.distanceToSqr(trainX, worldPosition.getY(), trainZ) <= radiusSqr) {
                PacketDistributor.sendToPlayer(player, payload);
            }
        }
    }

    /** Whether an arrow can be drawn: direction known from movement, or at least from the car's axis. */
    public boolean headingKnown() {
        return headX * headX + headZ * headZ > 0.5;
    }

    /**
     * Whether that direction was watched rather than read off the car's axis.
     *
     * <p>The question a route search and a reverser hint actually need. A drawn arrow can be a coin
     * toss; a plan cannot.
     */
    public boolean headingMeasured() {
        return headMeasured && headingKnown();
    }

    /** The direction the train is travelling, east component; 0 while unknown. */
    public float headingX() {
        return (float) headX;
    }

    /** The direction the train is travelling, south component; 0 while unknown. */
    public float headingZ() {
        return (float) headZ;
    }

    /**
     * Before the train has moved: take the axis of the car from its two most distant bogeys.
     *
     * <p>The axis is a fact - a car's bogeys sit at its two ends - while the sense is not, since
     * nothing in the world says which end of a sub-level is the front. That would be a coin toss if
     * it stood, but it only has to stand until the train moves, and then the movement says both.
     */
    private void axialHeading(List<SableBogeys.Bogey> bogeys) {
        double best = 0;
        double[] chosen = null;
        for (int i = 0; i < bogeys.size(); i++) {
            for (int j = i + 1; j < bogeys.size(); j++) {
                double dx = bogeys.get(j).x() - bogeys.get(i).x();
                double dz = bogeys.get(j).z() - bogeys.get(i).z();
                double distance = dx * dx + dz * dz;
                if (distance > best) {
                    best = distance;
                    chosen = new double[]{dx, dz};
                }
            }
        }
        if (chosen == null || best < 1.0) {
            return;
        }
        double length = Math.sqrt(best);
        headX = chosen[0] / length;
        headZ = chosen[1] / length;
        // An axis is not an arrow. Recorded so that nothing which needs a direction it can trust
        // mistakes this for one.
        headMeasured = false;
    }

    /**
     * Rebuild the consist's footprint: one segment per car, in offsets from this unit's centre.
     *
     * <p><b>Every car, not just this one.</b> The question a dispatcher asks of a panel is "how much
     * of the line is this train standing on", and the answer is the whole rake. A car is a rigid
     * sub-level, so its footprint is the straight segment between its outermost bogeys - the two
     * points that actually touch the rails - and the run of those segments is the train.
     *
     * <p>Offsets from the centre rather than absolute positions: the reader adds them to wherever
     * the train is at that frame, so a footprint computed two ticks ago still lands under the train
     * instead of behind it.
     */
    private void refreshCars(Level level) {
        if (Double.isNaN(trainX) || Double.isNaN(trainZ)) {
            return;
        }
        List<RouteMap.Car> next = new java.util.ArrayList<>();
        java.util.Set<UUID> parts = new java.util.LinkedHashSet<>();
        DriverCabBlockEntity cab = adjacentCab(level);
        if (cab != null) {
            parts.addAll(Consist.of(level, cab).subLevels());
        }
        if (parts.isEmpty()) {
            java.util.UUID self = SableBogeys.subLevelOf(level, this);
            if (self != null) {
                parts.add(self);
            }
        }
        for (UUID part : parts) {
            RouteMap.Car segment = segmentOf(SableBogeys.inCar(level, part));
            if (segment != null) {
                next.add(segment);
            }
        }
        if (!next.equals(cars)) {
            cars = next;
            if (Double.isNaN(carSentX) || Math.abs(trainX - carSentX) + Math.abs(trainZ - carSentZ)
                    >= CAR_SEND) {
                carSentX = trainX;
                carSentZ = trainZ;
                sendData();
            }
        }
    }

    /** The straight body of one car: the two bogeys furthest apart, as offsets from the train centre. */
    private RouteMap.Car segmentOf(List<SableBogeys.Bogey> bogeys) {
        if (bogeys.isEmpty()) {
            return null;
        }
        if (bogeys.size() == 1) {
            SableBogeys.Bogey only = bogeys.get(0);
            float dx = (float) (only.x() - trainX);
            float dz = (float) (only.z() - trainZ);
            return new RouteMap.Car(dx, dz, dx, dz);
        }
        SableBogeys.Bogey first = null;
        SableBogeys.Bogey second = null;
        double best = -1;
        for (int i = 0; i < bogeys.size(); i++) {
            for (int j = i + 1; j < bogeys.size(); j++) {
                double distance = bogeys.get(i).distSqrTo(bogeys.get(j).x(), bogeys.get(j).y(),
                        bogeys.get(j).z());
                if (distance > best) {
                    best = distance;
                    first = bogeys.get(i);
                    second = bogeys.get(j);
                }
            }
        }
        return new RouteMap.Car((float) (first.x() - trainX), (float) (first.z() - trainZ),
                (float) (second.x() - trainX), (float) (second.z() - trainZ));
    }

    /** The consist's footprint, in offsets from the train's centre; empty until the first sample. */
    public List<RouteMap.Car> carList() {
        return cars;
    }

    /** The marks carried with the picture; the states against them are {@link #markAspects()}. */
    public List<RouteMap.TrackMark> markList() {
        return marks;
    }

    /**
     * Plan every way from this train's position to the station of that name, best first.
     *
     * <p>Asked of this block because only this block knows where its car is in the world: the unit's
     * own coordinates are a plot coordinate that never moves, and a route measured from those would
     * be a route from a place the train has never been.
     *
     * <p>The train's heading goes with the question because a way that starts by running the other
     * way is a way that needs the train turned round, and a train this long cannot always be turned.
     * Only a heading that was measured is offered: one read off the car's axis is a coin toss, and a
     * coin toss that lands wrong draws the plan out of the back of the train. When there is nothing
     * measured the search treats both ends of the piece under it as possible - the answer is the way
     * itself, and the sense of it is settled when the train moves.
     *
     * @return the ways, nearest first; a single refusal carrying the reason when there is no way
     */
    public List<TrackRoute> planRoutes(String name) {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return List.of(TrackRoute.NONE);
        }
        // A new plan ends the old run. Planning is how a dispatcher changes his mind, and the one
        // thing that must not happen is a train continuing to follow the plan he has just replaced.
        if (autoRunning) {
            stopAuto(STOP_ROUTE, AutoPilot.Mode.LOST);
        }
        boolean measured = headingMeasured();
        ways = RouteFinder.plans(level, trainX(), trainZ(), name,
                measured ? headingX() : 0, measured ? headingZ() : 0, WAYS);
        route = ways.isEmpty() ? TrackRoute.NONE : ways.get(0);
        resetPlan();
        // A plan is the train being sent somewhere, so the diesel comes up out of the idle the last
        // run left it in - the stack and the fan answer this plan from the moment it is drawn rather
        // than from the first handle movement. Only when there is a way: a destination with no route
        // through is not a reason to wake anything.
        if (!route.empty() && !route.refused()) {
            wakeEngine();
        }
        return ways;
    }

    /**
     * Take the way at this index, out of the ones this unit last offered.
     *
     * <p>An index into a list the server still holds, not a route sent up from a window: the window's
     * idea of the ways is as old as the packet that carried it, and a choice has to land on something
     * that still exists. An index that does not resolve changes nothing, which is what a stale click
     * deserves.
     */
    public TrackRoute chooseRoute(int index) {
        if (index < 0 || index >= ways.size()) {
            return route;
        }
        TrackRoute pick = ways.get(index);
        if (pick == route || pick.refused() || pick.empty()) {
            return route;
        }
        // <b>A road chosen while running is a road chosen at the throat.</b> Every way to a station
        // runs the same line until the junction into its platforms, so a dispatcher who waits until
        // the train is nearly there before saying which platform it takes has changed the last mile,
        // not the journey. Stopping the train for that was the reason a run had to commit to a
        // platform at the moment the station was clicked - which is the opposite of how a railway is
        // worked, where the road is set when the train reaches the points. So: same line ahead, same
        // run; a different line, or one that would need the train turned round, or a junction too
        // close to throw the points for - those still stop it, and the driver presses the arrow.
        if (autoRunning && !pick.reverseStart() && pilot.agreesWith(pick)) {
            TrackRoute kept = route;
            route = pick;
            pilot.replan(pick);
            Level level = getLevel();
            DriverCabBlockEntity cab = cab();
            Set<UUID> mine = level == null || cab == null
                    ? Set.of() : Consist.of(level, cab).subLevels();
            RouteTable.Answer answer = RouteTable.grant(level, worldPosition, mine, pick, pilot);
            if (answer.granted()) {
                routeState = ROUTE_HELD;
                routeBlock = 0;
                routeSections = answer.sections();
                holdTimer = 0;
                // Written because it cannot be reconstructed afterwards: a run that ended at the
                // wrong platform looks, in the samples, exactly like a run that was never offered a
                // choice. This is the line that says the choice was made, and when.
                if (level != null) {
                    note(level.getGameTime(), "road -> lane " + pick.lane() + "/" + pick.lanes()
                            + " without stopping  along=" + fmt(pilot.along()));
                }
                return route;
            }
            // The new road is somebody else's for the moment. Put the plan back where it was: the
            // click then had no effect, which is what the window shows, and the run carries on down
            // the line it still holds rather than stopping short of a junction nobody refused.
            route = kept;
            pilot.replan(kept);
            if (level != null) {
                note(level.getGameTime(), "road " + pick.lane() + "/" + pick.lanes()
                        + " not granted, kept the plan in force  along=" + fmt(pilot.along()));
            }
            return route;
        }
        // Changing the way a run is following is changing the plan, so it ends the run for the same
        // reason {@link #planRoutes} does: the train must not carry on along a line nobody chose.
        if (autoRunning) {
            Level level = getLevel();
            if (level != null) {
                note(level.getGameTime(), "road -> lane " + pick.lane() + "/" + pick.lanes()
                        + " stops the run: not the same line where the train stands  along="
                        + fmt(pilot.along()));
            }
            stopAuto(STOP_ROUTE, AutoPilot.Mode.LOST);
        }
        route = pick;
        resetPlan();
        // Same reason as {@link #planRoutes}: a way chosen is a train going somewhere, and an engine
        // left idling from the last run would answer the new plan with the old journey's smoke.
        wakeEngine();
        return route;
    }

    /**
     * Bring the locomotive up out of the idle a finished run left it in, now that a plan exists.
     *
     * <p><b>Done here, on the ATC side, because the plan is the ATC's.</b> {@code settleEngine} leaves
     * a finished run's diesel idling so the next job does not have to start it, and that is right for
     * a train between turns. A dispatcher who has just named a destination or taken another of the
     * ways has said this train is going somewhere, and the stop key was not the last word on the
     * matter - so the engine comes up when the plan does, not when the run is finally accepted. The
     * stack and the fan then answer the plan that is drawn instead of the journey that is over.
     *
     * <p><b>Only idle wakes.</b> A stopped engine stays stopped: starting a machine is a person's
     * decision, and a fresh plan is not a run - {@link #startAuto} is where a shut-down diesel is
     * asked to turn. Waking it here would have the ATC start a machine nobody started, on the
     * strength of a destination somebody typed.
     *
     * <p>Written through the console rather than into a field, so the whole consist hears it: the
     * engine key is the train's, and a helper still idling under a lead that is turning is a dead axle
     * being dragged. A console with no engine address records the key and transmits nothing, which is
     * exactly the behaviour an electric locomotive wants.
     */
    private void wakeEngine() {
        DriverCabBlockEntity cab = cab();
        if (cab != null && cab.engineKey() == CabPanel.ENGINE_IDLE) {
            cab.followEngine(CabPanel.ENGINE_RUN);
        }
    }

    /** The ways this unit last offered, best first; empty when nothing has been planned. */
    public List<TrackRoute> ways() {
        return ways;
    }

    /**
     * Forget what the last plan was granted and how far the controller had got.
     *
     * <p>A plan's authority is granted for the plan, so a plan that changes - or is replaced by
     * another of its own ways - has none until it is asked for again. The hold itself is released by
     * {@code stopAuto}, which every caller runs first when a run is in progress.
     */
    private void resetPlan() {
        pilot.reset();
        routeState = ROUTE_NONE;
        routeBlock = 0;
        routeSections = 0;
        holdTimer = 0;
    }

    /** The last plan made from this unit, or {@link TrackRoute#NONE}. */
    public TrackRoute route() {
        return route;
    }

    // ------------------------------------------------------------ automatic operation

    /** Whether the automatic side is working this unit's console right now. */
    public boolean autoRunning() {
        return autoRunning;
    }

    /** What the controller is doing, as a mode ordinal; when stopped, the verdict it stopped on. */
    public int autoModeIndex() {
        return autoRunning ? pilot.mode().ordinal() : autoStopMode;
    }

    /**
     * Why the train is held, as an {@link AutoPilot.Hold} ordinal; 0 when it is not held.
     *
     * <p>Zero outside a run as well as inside an unheld one, and the two are the same answer on the
     * panel: a train that is not driving itself is not being held by anything, whatever the last
     * tick before it stopped happened to be.
     */
    public int autoHoldIndex() {
        return autoRunning ? pilot.hold().ordinal() : 0;
    }

    /** Why the run ended, as an index into {@link #AUTO_STOP_KEYS}; 0 while it has not. */
    public int autoStopIndex() {
        return autoStop;
    }

    /** What the controller was doing when the run ended, as an {@link AutoPilot.Mode} ordinal. */
    public int autoStopModeIndex() {
        return autoStopMode;
    }

    /** Distance left on the plan, in tenths of a block; 0 while not running. */
    public int autoRemainTenths() {
        return autoRunning ? (int) Math.round(pilot.remaining() * 10) : 0;
    }

    /** The speed the controller is asking for, in tenths of a block per second. */
    public int autoTargetTenths() {
        return autoRunning ? (int) Math.round(pilot.targetMps() * 10) : 0;
    }

    /**
     * How far the train stands off its plan, in tenths of a block.
     *
     * <p>Mirrored to the window while a run is in progress: the map draws the plan and the train's
     * marker, and the distance between the two is the one number that says the train is leaving its
     * line before the controller gives up on it at six blocks. Rounded down to a tenth because a
     * figure that flickers in the last digit reads as noise.
     */
    public int offsetTenths() {
        return autoRunning ? (int) Math.round(pilot.offset() * 10) : 0;
    }

    /** Whether this train holds its route, as an index: 0 none, 1 held, 2 refused. */
    public int routeStateIndex() {
        return routeState;
    }

    /** The block that stood in the way of the last offer, or 0. */
    public int routeBlockSection() {
        return routeBlock;
    }

    /** How many blocks the held route covers. */
    public int routeSectionCount() {
        return routeSections;
    }

    /** Start or stop the automatic side: what pressing the button on the window does. */
    public String toggleAuto() {
        if (autoRunning) {
            stopAuto(STOP_NONE, pilot.mode());
            return null;
        }
        String refusal = startAuto();
        if (refusal != null) {
            // <b>A refusal is the run that leaves no other trace.</b> The answer is a line on a
            // panel that is closed a minute later, and a train that has not moved says nothing
            // about why. One appended line per attempt is what turns "the button does nothing"
            // into a list of which condition was missing, and in what order they were tried.
            DriverCabBlockEntity desk = cab();
            RunFile.refused(FMLPaths.GAMEDIR.get().resolve(LOG_DIR),
                    "atc-" + worldPosition.getX() + "_" + worldPosition.getZ(),
                    desk == null ? "(no cab)" : String.valueOf(desk.displayName()),
                    shortKey(refusal));
        }
        return refusal;
    }

    /** A language key's last segment, for a log line: {@code atc.auto.refused.spent -> spent}. */
    private static String shortKey(String key) {
        int dot = key == null ? -1 : key.lastIndexOf('.');
        return dot < 0 ? String.valueOf(key) : key.substring(dot + 1);
    }

    /**
     * Hand the plan to the automatic side, or say why it cannot be done.
     *
     * <p><b>Every refusal is something to go and fix</b>, and they are told apart because they are
     * different fixes: no plan means pick a destination, the wrong engine means the authority is
     * elsewhere, the locked end means a change of ends, and no gearbox means the handles command
     * nothing. One "cannot" for all of them would leave a dispatcher staring at a button that does
     * not work.
     *
     * <p><b>The plan is not re-made here.</b> Whatever the window last planned is what the train
     * follows. Re-planning on start would mean the destination could differ from the line the
     * dispatcher is looking at, which is the one thing the picture and the drive must not do.
     */
    /**
     * This train's cars, front to back, with what each one is doing.
     *
     * <p><b>Why the whole train and not the engines.</b> "Which of these is pulling" and "which of
     * these is dead weight" are the same question asked twice, and a list of locomotives answers
     * only the first. Every car appears, so the wagons are counted as wagons rather than being
     * invisible between the entries that matter.
     *
     * <p><b>Front to back is the real order</b>, measured along the train; see
     * {@link Consist#orderedCars}. The window's row numbers are therefore the car's place in the
     * rake, which is what an uncoupling instruction needs and what a platform length is compared
     * against.
     *
     * <p><b>Row one is the engine when the engine is at the head</b>, which is the rule the trade
     * works to: the marshalling list of a train numbered one from the locomotive back, since the
     * working locomotive belongs at the head of the train and, when two are working, the first one
     * is the one in charge. {@link Consist#orderedCars} anchors on the lead for exactly this case;
     * a lead coupled in the middle of its rake falls back to the geometric order, which is what a
     * pusher in the middle of a train would need.
     *
     * <p><b>And what each one is doing right now</b>, not only what it is fitted with. A kind says
     * an engine is switched in; the load says whether any torque is reaching the rails through it.
     * The two are read off one list because they are one question to a driver - an engine showing
     * "in" and "0" is a locomotive being carried, and that is precisely the state this panel exists
     * to make visible.
     */
    private List<ConsistRow> listConsist(Level level) {
        List<ConsistRow> rows = new java.util.ArrayList<>();
        DriverCabBlockEntity desk = cab();
        if (desk == null) {
            return rows;
        }
        Consist.Info info = Consist.of(level, desk);
        DriverCabBlockEntity lead = info.lead();
        Map<UUID, DriverCabBlockEntity> engineByCar = new java.util.HashMap<>();
        for (DriverCabBlockEntity engine : info.engines()) {
            UUID car = info.cars().get(engine);
            if (car != null) {
                engineByCar.put(car, engine);
            }
        }
        UUID leadCar = lead == null ? null : info.cars().get(lead);
        for (UUID car : Consist.orderedCars(level, info)) {
            DriverCabBlockEntity engine = engineByCar.get(car);
            byte kind;
            String name = "";
            if (engine == null) {
                kind = AtcConsistPayload.WAGON;
                // A trailer has no desk to carry a name, so its carriage plate is the identity the
                // roster reads. Unplated wagons stay blank and print as a dash.
                Consist.CarPlate plate = info.plateOf(car);
                if (plate != null) {
                    name = plate.displayName();
                }
            } else {
                name = engine.displayName();
                if (leadCar != null && leadCar.equals(car)) {
                    kind = AtcConsistPayload.LEAD;
                } else if (engine.tractionCut()) {
                    kind = AtcConsistPayload.HELPER_CUT;
                } else if (engine.hasTraction()) {
                    kind = AtcConsistPayload.HELPER;
                } else {
                    // A cab with no drive line behind it. Reported as what it is rather than as an
                    // engine that will not pull: the switch the window would offer has nothing to
                    // switch in.
                    kind = AtcConsistPayload.HELPER_DEAD;
                }
            }
            // Measured on the machine, not on the switch: an engine that is switched in and being
            // carried answers zero, which is the difference between a configuration and a reading.
            int load = engine == null ? 0 : engine.driveLoad();
            // A second switch rather than a third kind: an engine can be cut out of the pipe and
            // still pull, or pulled and still brake, and folding the two into one kind would make
            // one of those combinations unsayable.
            boolean brakeCut = engine != null && engine.brakeCut();
            rows.add(new ConsistRow(name == null ? "" : name, kind, car, load, brakeCut));
        }
        return rows;
    }

    /**
     * One line of the consist list: what to print, what it is, which car it is, and how hard it is
     * working.
     */
    private record ConsistRow(String name, byte kind, UUID car, int load, boolean brakeCut) {
    }

    /**
     * Send the consist list to every window looking at this unit.
     *
     * <p>Called when the answer can have changed - a window opened, an engine switched, a run
     * started or ended - and also twice a second while a window is open, because the load column is
     * a measurement rather than a setting and a list that shows a stale one is worse than a list
     * without it. The walk itself is cheap: the coupling graph and the bogey sweep are both cached
     * per tick.
     */
    public void sendConsist() {
        Level level = getLevel();
        if (!(level instanceof ServerLevel server)) {
            return;
        }
        List<ConsistRow> rows = listConsist(level);
        if (rows.isEmpty()) {
            return;
        }
        List<String> names = new java.util.ArrayList<>();
        List<Byte> kinds = new java.util.ArrayList<>();
        List<Byte> loads = new java.util.ArrayList<>();
        List<Byte> brakes = new java.util.ArrayList<>();
        for (ConsistRow row : rows) {
            names.add(row.name());
            kinds.add(row.kind());
            loads.add((byte) Math.min(100, Math.max(0, row.load())));
            brakes.add(row.brakeCut() ? (byte) 1 : (byte) 0);
        }
        AtcConsistPayload payload = new AtcConsistPayload(worldPosition, names, kinds, loads,
                brakes);
        for (ServerPlayer player : server.players()) {
            if (player.containerMenu instanceof AtcMenu atc && atc.pos().equals(worldPosition)) {
                PacketDistributor.sendToPlayer(player, payload);
            }
        }
    }

    /**
     * Switch one of this train's engines in or out.
     *
     * <p><b>Checked against a list rebuilt here, not against the one the window was showing.</b>
     * The index means "the car at this place in the train", and the train can be shunted while a
     * window is open; resolving it against a fresh list is what stops the wrong engine being cut.
     *
     * <p><b>The lead cannot be switched out from its own window.</b> Allowing it would leave a train
     * whose only engine is isolated, with the one symptom being that it will not move - and the
     * console that would explain why is the same console that did it. Switching the authority to
     * another engine is a job for the key, not for this list.
     */
    public String setTractionCut(int index, boolean cut, Player player) {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return "create_railway_engineering.atc.refused.state";
        }
        DriverCabBlockEntity desk = cab();
        if (desk == null) {
            return "create_railway_engineering.atc.refused.noCab";
        }
        Consist.Info info = Consist.of(level, desk);
        DriverCabBlockEntity lead = info.lead();
        if (lead == null || !lead.permitted(player)) {
            return "create_railway_engineering.cab.refused.key";
        }
        List<ConsistRow> rows = listConsist(level);
        if (index < 0 || index >= rows.size()) {
            return "create_railway_engineering.atc.consist.refused.index";
        }
        UUID car = rows.get(index).car();
        DriverCabBlockEntity engine = null;
        for (DriverCabBlockEntity candidate : info.engines()) {
            if (car.equals(info.cars().get(candidate))) {
                engine = candidate;
                break;
            }
        }
        if (engine == null) {
            return "create_railway_engineering.atc.consist.refused.noEngine";
        }
        if (engine == info.engineOf(lead)) {
            return "create_railway_engineering.atc.consist.refused.lead";
        }
        engine.applyTractionCut(cut);
        sendConsist();
        return null;
    }

    /**
     * Cut one locomotive out of the train pipe, or put it back in.
     *
     * <p><b>The other half of the same list.</b> Traction isolation says which machines pull; this
     * says which machines stop. A rake can need either without the other: a unit with a seized
     * brake has to be cut out of the pipe while it may still be wanted for power, and a dead unit
     * being ferried wants both. Both switches therefore live in the same row, and each acts on its
     * own condition.
     *
     * <p><b>Cutting is refused while the train is moving, restoring never is.</b> A cut-out car is a
     * car with no brake, and doing that at speed takes away stopping distance the driver has already
     * spent, with nothing on the panel saying how much is left. Bringing a car back in only ever
     * adds brake, so the same hazard does not apply. (A dragging brake - the real reason a fitter
     * cuts one out on the move - is not something this machine can have: a released override is a
     * released brake, not a stuck one.)
     *
     * <p><b>Nothing about the row's kind.</b> A dead engine has brakes on its wheels whether or not
     * it can pull, and a wagon has no cab to be cut out of. The switch is offered on any car with a
     * desk in it and the server checks the index against a list it rebuilds, exactly as the traction
     * switch does.
     */
    public String setBrakeCut(int index, boolean cut, Player player) {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return "create_railway_engineering.atc.refused.state";
        }
        DriverCabBlockEntity desk = cab();
        if (desk == null) {
            return "create_railway_engineering.atc.refused.noCab";
        }
        Consist.Info info = Consist.of(level, desk);
        DriverCabBlockEntity lead = info.lead();
        if (lead == null || !lead.permitted(player)) {
            return "create_railway_engineering.cab.refused.key";
        }
        List<ConsistRow> rows = listConsist(level);
        if (index < 0 || index >= rows.size()) {
            return "create_railway_engineering.atc.consist.refused.index";
        }
        UUID car = rows.get(index).car();
        DriverCabBlockEntity engine = null;
        for (DriverCabBlockEntity candidate : info.engines()) {
            if (car.equals(info.cars().get(candidate))) {
                engine = candidate;
                break;
            }
        }
        if (engine == null) {
            return "create_railway_engineering.atc.consist.refused.noEngine";
        }
        if (cut) {
            double speed = lead.actualMps();
            if (!Double.isNaN(speed) && Math.abs(speed) > STANDSTILL) {
                return "create_railway_engineering.atc.consist.refused.brakeMoving";
            }
        }
        engine.applyBrakeCut(cut);
        sendConsist();
        return null;
    }

    /**
     * Cut the train in two, at the seam behind the car at this row of the window's list.
     *
     * <p><b>A seam, not a car.</b> The window lists cars and the couplers live between them, so the
     * row is read as "the joint in front of this one" - the numbering and the joints line up that
     * way, and a player pointing at a car means the joint at its nose. The first row has no seam in
     * front of it, which is why the button is not offered there.
     *
     * <p><b>At a stand, and not under an automatic run.</b> Uncoupled cars do not share a brake: the
     * lead's brake reaches every bogey in its consist, and the moment this call returns there are
     * two consists, one of which nobody is holding. On a level line that is a shunt; on a grade it is
     * a runaway, and the run that let go of it was driving a train it believed it still had. Both
     * conditions are refused with a reason rather than accepted and regretted.
     *
     * <p><b>A speed that cannot be read is not evidence of movement.</b> A locomotive with no
     * gearbox measures nothing, and refusing on that basis would make a dead engine impossible to
     * cut off - so only a measured speed above the threshold refuses.
     *
     * <p><b>The train does not move itself out of the way.</b> This releases the joint and stops
     * there - the cars are where they are, and pulling one half clear is a shunt, which is a driver's
     * job with the handles in hand.
     */
    public String uncouple(int seam, Player player) {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return "create_railway_engineering.atc.refused.state";
        }
        DriverCabBlockEntity desk = cab();
        if (desk == null) {
            return "create_railway_engineering.atc.refused.noCab";
        }
        Consist.Info info = Consist.of(level, desk);
        DriverCabBlockEntity lead = info.lead();
        if (lead == null || !lead.permitted(player)) {
            return "create_railway_engineering.cab.refused.key";
        }
        if (autoRunning) {
            return "create_railway_engineering.atc.consist.refused.auto";
        }
        double speed = lead.actualMps();
        if (!Double.isNaN(speed) && Math.abs(speed) > STANDSTILL) {
            return "create_railway_engineering.atc.consist.refused.moving";
        }
        List<ConsistRow> rows = listConsist(level);
        if (seam <= 0 || seam >= rows.size()) {
            return "create_railway_engineering.atc.consist.refused.seam";
        }
        UUID ahead = rows.get(seam - 1).car();
        UUID behind = rows.get(seam).car();
        int released = Couplers.release(level, ahead, behind);
        if (released == Couplers.POWERED) {
            return "create_railway_engineering.atc.consist.refused.powered";
        }
        if (released <= 0) {
            return "create_railway_engineering.atc.consist.refused.noCoupler";
        }
        // The answer to "which cars are we" has just changed under both halves; the authority cache
        // and the coupling graph are both per tick, and both would still say "one train".
        Consist.invalidate();
        // One call sign, two rakes. The number stays with the half that is still a train: the one
        // carrying the lead and some cars, because that is the service going on - a pick-up goods
        // works its stations all day under one number however many it drops. The exception is the
        // lead itself being cut off: a locomotive on its own has left the train, not inherited it,
        // and a light engine has no train number at all - so a front half that is nothing but
        // locomotives gives the number up when there are still cars behind it.
        boolean frontHasCars = false;
        java.util.List<UUID> front = new java.util.ArrayList<>();
        for (int i = 0; i < seam; i++) {
            front.add(rows.get(i).car());
            frontHasCars |= rows.get(i).kind() == AtcConsistPayload.WAGON;
        }
        boolean rearHasCars = false;
        for (int i = seam; i < rows.size(); i++) {
            rearHasCars |= rows.get(i).kind() == AtcConsistPayload.WAGON;
        }
        boolean keepFront = frontHasCars || !rearHasCars;
        for (DriverCabBlockEntity cab : info.cabs()) {
            UUID car = info.cars().get(cab);
            boolean inFront = car != null && front.contains(car);
            if (inFront != keepFront) {
                cab.forgetTrainIdentity();
            }
        }
        sendConsist();
        return null;
    }

    public String startAuto() {
        if (status != Status.OK) {
            return "create_railway_engineering.atc.refused.state";
        }
        if (route == null || route.empty() || route.refused()) {
            return "create_railway_engineering.atc.auto.refused.route";
        }
        DriverCabBlockEntity cab = cab();
        if (cab == null) {
            return "create_railway_engineering.atc.refused.noCab";
        }
        if (!cab.onLeadLocomotive()) {
            return "create_railway_engineering.atc.auto.refused.lead";
        }
        if (!cab.isActiveEnd()) {
            return "create_railway_engineering.atc.auto.refused.end";
        }
        if (!cab.linkedToGearbox()) {
            return "create_railway_engineering.atc.auto.refused.gearbox";
        }
        String lock = cab.refusalKey();
        if (lock != null) {
            return lock;
        }
        if (!cab.beginAuto()) {
            return "create_railway_engineering.atc.auto.refused.locked";
        }
        pilot.begin(route, trainX(), trainZ(), 0);
        pilot.hint(autoSignHint(cab));
        // <b>A plan whose end is where the train is standing is not a run.</b> The plan is kept
        // after an arrival - the panel still draws it, and a train that has come in can be sent
        // back over it - but starting it again from its own terminus asks the controller for a
        // journey with nothing left of it: the first step finds `remaining` at zero and answers
        // ARRIVED, the run ends on the tick it began, and nothing on the panel says why. That is
        // the shape of "the train arrived and will not start again": the engine, the handles and
        // the line were all willing, and the plan had already been used up.
        if (pilot.remaining() <= 2.0) {
            cab.endAuto();
            pilot.reset();
            return "create_railway_engineering.atc.auto.refused.spent";
        }
        // The diesel is started here, on taking the desk, rather than when the controller first
        // asks for power: a run begins by releasing the brakes, and a locomotive that has been
        // idling at a platform should be turning before it is asked to pull. Anything the
        // controller then writes goes through autoEngine, which is the same keys.
        int engineBefore = cab.engineKey();
        cab.autoEngine(CabPanel.ENGINE_RUN);
        // The line is offered before the first handle moves, and a refusal ends the attempt rather
        // than a run: a train that started and was then held at its own entrance would have taken up
        // its slack for nothing, and the dispatcher would be looking at a run that never began.
        Level level = getLevel();
        Set<UUID> mine = level == null ? Set.of() : Consist.of(level, cab).subLevels();
        RouteTable.Answer answer = RouteTable.grant(level, worldPosition, mine, route, pilot);
        if (!answer.granted()) {
            cab.endAuto();
            // Nothing was asked of the machine, so it goes back to whichever key it was left on
            // rather than sitting at run for a journey that did not happen - a diesel that was shut
            // down before the attempt stays shut down.
            cab.followEngine(engineBefore);
            pilot.reset();
            routeState = ROUTE_BLOCKED;
            routeBlock = answer.section();
            routeSections = 0;
            holdTimer = 0;
            // Pushed now rather than on the next check: the dispatcher is looking at the panel at
            // this moment, and the block that stood in the way is the answer to what they just did.
            check(level);
            return answer.refusal();
        }
        routeState = ROUTE_HELD;
        routeBlock = 0;
        routeSections = answer.sections();
        holdTimer = 0;
        autoRunning = true;
        autoStop = STOP_NONE;
        // Asked before the first step rather than on the fourth: a train that starts under a signal
        // set against it must not take up the slack first and ask afterwards.
        roadTimer = 0;
        switchReport = PointMachineIndex.report(level, pilot);
        roadOpen = switchReport.open();
        // The train is about to go somewhere nobody may be standing: take the ground with it.
        keepBegin(level);
        // And the record starts before the first handle moves: the interesting part of a run that
        // ends badly is almost always its first few seconds.
        beginRecord(level, cab);
        check(level);
        return null;
    }

    /**
     * One tick of automatic driving.
     *
     * <p><b>Nothing is remembered between ticks that the world cannot be asked again.</b> The
     * console may have been broken off, the authority may have moved to the far end, somebody may
     * have taken a handle - all three change under a running plan, and all three are cheap to ask
     * once a tick. Caching them would leave the controller driving a train that no longer exists.
     */
    private void driveAuto(Level level) {
        if (!autoRunning) {
            return;
        }
        DriverCabBlockEntity cab = cab();
        if (cab == null) {
            stopAuto(STOP_NO_CAB, AutoPilot.Mode.LOST);
            return;
        }
        if (!cab.autoDriven()) {
            // The console has let go. Either a person took a handle - which clears the flag there,
            // because a hand on a lever outranks a box - or the unit's own claim lapsed.
            stopAuto(STOP_TAKEN_OVER, AutoPilot.Mode.LOST);
            return;
        }
        if (!cab.isLead() || !cab.isActiveEnd()) {
            stopAuto(STOP_AUTHORITY, AutoPilot.Mode.LOST);
            return;
        }
        if (!cab.linkedToGearbox()) {
            stopAuto(STOP_GEARBOX, AutoPilot.Mode.LOST);
            return;
        }
        if (route == null || route.empty()) {
            stopAuto(STOP_ROUTE, AutoPilot.Mode.LOST);
            return;
        }
        double speed = cab.actualMps();
        if (Double.isNaN(speed)) {
            speed = 0;
        }
        // The most this train can stop for at this speed. Both halves of the road check are measured
        // against it, so the block side and the switch side agree about what "there is time" means.
        double stopping = AutoPilot.stoppingDistance(Math.abs(speed)) + BLOCK_MARGIN;
        // The railway ahead, asked of the point machines rather than of the switches themselves: a
        // switch does not know what a route is, and the machine beside it does. Asked on a timer
        // because the answer changes when a player throws points, which is far slower than a tick,
        // and because the walk is over the machines of the whole dimension.
        if (roadTimer++ % ROAD_PERIOD == 0) {
            // One walk, two uses: the verdict the controller acts on, and the machines it has to
            // write down. The verdict and its evidence together, because a report that only says
            // "closed" is what left a held train indistinguishable from a broken one for so long.
            List<PointMachineIndex.Sample> machines =
                    PointMachineIndex.onPlan(level, pilot, pilot.along());
            switchReport = PointMachineIndex.report(level, pilot, machines, pilot.along());
            roadOpen = switchReport.open() && sweepTurnouts(level, pilot);
            noteSwitches(level, machines);
            // The other half of "may I go": the block sections the plan runs through, claimed as far
            // as this train could still stop. The release that used to happen here when the road was
            // closed has gone with the route layer - the line is no longer held a braking distance at
            // a time but as a whole, and handing it back on every closed switch would be handing back
            // track the route still owns.
            Set<UUID> mine = Consist.of(level, cab).subLevels();
            if (roadOpen) {
                blockAhead = BlockNetwork.clearAhead(level, mine, pilot, stopping);
                // The wheels themselves, independent of the section table: a train standing just
                // ahead on this plan is a stop even if the graph was rebuilt under the occupancy
                // map that was supposed to name its block.
                double wheelsAhead = BlockNetwork.obstacleAhead(level, mine, pilot, stopping);
                if (wheelsAhead < blockAhead) {
                    blockAhead = wheelsAhead;
                }
            } else {
                blockAhead = 0;
            }
            // Renewed behind the block claims, so the whole route keeps the long lease rather than
            // only the stretch within braking distance. A lapsed route is taken again below.
            if (routeState == ROUTE_HELD
                    && !RouteTable.renew(level, worldPosition, mine, pilot)) {
                routeState = ROUTE_BLOCKED;
                routeBlock = 0;
                routeSections = 0;
            }
        }
        if (routeState != ROUTE_HELD && ++holdTimer >= HOLD_RETRY) {
            // The line lapsed under a running train - the partition was rebuilt by relaying track, or
            // the table was lost - or was refused when the run began. Offered again once a second:
            // the answer changes when another train gives its line back, which is slower than a tick.
            holdTimer = 0;
            Set<UUID> mine = Consist.of(level, cab).subLevels();
            RouteTable.Answer again = RouteTable.grant(level, worldPosition, mine, route, pilot);
            routeState = again.granted() ? ROUTE_HELD : ROUTE_BLOCKED;
            routeBlock = again.granted() ? 0 : again.section();
            routeSections = again.sections();
        }
        // Three conditions, one answer. The switches have to be set for the plan, the route has to be
        // this train's, and the train has to be able to stop before the next block boundary - which
        // is the whole mechanism: a section that is somebody else's stops the train that would have
        // entered it. The distance travels with the step as well as through it: folded into the
        // braking curve it produces a normal approach, and the reason is only what stops the train
        // when the curve was not enough.
        //
        // The reason is named rather than collapsed into one flag. The three conditions are a walk
        // to a switch, a wait for another train, and a wait for the block layer; a panel that says
        // only "held" sends the driver looking for the wrong one of the three, and the record says
        // nothing at all. Turnouts nobody drives are named separately from points set against the
        // plan, because one is answered by walking to the machine and the other by placing one.
        AutoPilot.Hold hold = AutoPilot.Hold.NONE;
        if (!roadOpen) {
            hold = switchReport.open() ? AutoPilot.Hold.TURNOUT : AutoPilot.Hold.POINTS;
        } else if (routeState != ROUTE_HELD) {
            hold = AutoPilot.Hold.ROUTE;
        } else if (blockAhead <= stopping) {
            hold = AutoPilot.Hold.SECTION;
        }
        // The unit's own ceiling before the step, so a limit changed mid-run applies on the next
        // tick rather than at the next station. Under the locomotive's rating, which the step takes
        // as its own argument.
        pilot.setCruise(cruiseMps());
        AutoPilot.Command command = pilot.step(trainX(), trainZ(), Math.abs(speed),
                cab.maxMps(), hold, blockAhead);
        applyAuto(cab, command, Math.abs(speed), hold);
        record(level, command, speed);
        switch (command.mode()) {
            case ARRIVED, STALLED, OFF_ROUTE -> stopAuto(STOP_NONE, command.mode());
            default -> {
            }
        }
    }

    /**
     * Put the controller's answer on the handles, in the order that cannot fight itself.
     *
     * <p>The reverser goes first, because the throttle has to be shut for it to move; the brake
     * before the throttle, because the console's own interlock makes the brake outrank it and a
     * throttle written after a brake would only be zeroed again on the next tick. The controller
     * never asks for both at once, so the order is about the handle mechanics rather than the
     * policy.
     *
     * <p><b>The engine comes before all of them,</b> because it is the one thing the handles depend
     * on: a stopped diesel makes every position below it a position with no power behind it. The
     * controller starts it when it is asking the machine to pull, keeps it running while the train
     * is still rolling, and lets it idle at a stand - which is every hold, every approach and every
     * station. Idle rather than stop, because a run that stopped its own engine at each red signal
     * would be restarting it at each green one, and a diesel does not start as fast as a throttle
     * moves.
     *
     * <p><b>Any throttle at all counts as asking to pull, and a hold does not.</b> This used to be
     * a threshold of three per cent, which is above the hundredth of travel the controller opens
     * with when it releases the brakes: the first second of every run from a stand was made with
     * the diesel idling, and the engine only came up once the train was already rolling at half a
     * metre a second. Power shut is the brake's phase and nothing else - the lever is at zero for
     * the whole of a station stop - so the idle the keys show is exactly the phase the controller
     * is in. Held is the other half of the same answer: a train waiting for a block or for points
     * is not about to pull, and a diesel idling under a red signal is what a driver would do and
     * what the stack should show.
     */
    private void applyAuto(DriverCabBlockEntity cab, AutoPilot.Command command, double speed,
                           AutoPilot.Hold hold) {
        boolean pull = hold == AutoPilot.Hold.NONE
                && (command.power() > 0 || speed >= ENGINE_RUN_MPS);
        cab.autoEngine(pull ? CabPanel.ENGINE_RUN : CabPanel.ENGINE_IDLE);
        cab.autoReverser(command.reverser());
        cab.autoBrake(command.brake());
        cab.autoPower(command.power());
    }

    /**
     * End a run, saying why.
     *
     * <p><b>The handles are left where the controller last put them.</b> On arrival that is the
     * brake at full, which is where a train at a platform belongs; on every other ending the
     * controller has either already stopped the wheels or is in the middle of doing so, and
     * yanking the handles somewhere else on the way out would be the machine arguing with whoever
     * is taking over. Releasing the console is the whole withdrawal.
     */
    private void stopAuto(int stop, AutoPilot.Mode mode) {
        autoRunning = false;
        autoStop = stop;
        autoStopMode = mode.ordinal();
        // A train that stopped because it was no longer on its line is the one case that cannot be
        // investigated afterwards: it has already stopped, and the switch that took it off the plan
        // is behind it. The record goes to disk here, before the plan is dropped.
        if (mode == AutoPilot.Mode.OFF_ROUTE && !dumped) {
            writeRecord(getLevel(), "off-route");
        }
        // The road is open again as far as a stopped run is concerned: the next run asks before its
        // first step, and a stale "closed" left behind would brake the next train out of the gate.
        roadOpen = true;
        roadTimer = 0;
        unmannedTurnouts = 0;
        turnoutSweptAt = -TURNOUT_PERIOD;
        blockAhead = Double.MAX_VALUE;
        DriverCabBlockEntity cab = cab();
        if (cab != null) {
            cab.endAuto();
            // The engine is left idling rather than shut down: the run ended, the machine did not,
            // and the next thing asked of this locomotive should not have to start it again.
            cab.settleEngine();
        }
        // And the line is handed back. A route only ever means "this train is coming"; a run that has
        // ended is a train that is not, and a line kept by it would be a line nobody else could be
        // given until the lease lapsed. The blocks go with it, for the same reason they always did.
        Level level = getLevel();
        if (level != null) {
            RouteTable.release(level, worldPosition,
                    cab == null ? Set.of() : Consist.of(level, cab).subLevels());
        }
        routeState = ROUTE_NONE;
        routeBlock = 0;
        routeSections = 0;
        holdTimer = 0;
        // The file is closed here rather than left to the next run: a run that ends is a run whose
        // last line is the reason it ended, and a file that keeps growing into the next attempt
        // would put two journeys in one place with nothing between them. Closed before the plan is
        // reset, so the last mileage written is the one the train actually stopped at.
        runFile.close("stop=" + STOP_NAMES[Math.max(0, Math.min(STOP_NAMES.length - 1, stop))]
                + " mode=" + mode + " along=" + fmt(pilot.along())
                + " off=" + fmt(pilot.offset()));
        pilot.reset();
        keepEnd(getLevel());
    }

    // ------------------------------------------------------------------ the record

    /** How many points of the plan a record may carry; enough to draw its shape, small enough to read. */
    private static final int PATH_POINTS = 160;

    /** How many machines a record may describe; the nearest to the plan come first. */
    private static final int MACHINE_LINES = 12;

    /**
     * Start the record for a run that has just been granted its line.
     *
     * <p>The header is written once, from the things a reader cannot infer from the numbers: which
     * unit, which train, which plan. A record whose plan is unknown is a table of mileages along a
     * line nobody can draw.
     */
    private void beginRecord(Level level, DriverCabBlockEntity cab) {
        loggedSwitches.clear();
        closedTicks = 0;
        dumped = false;
        lastMode = AutoPilot.Mode.LOST;
        lastRoad = roadOpen;
        lastOffNote = 0;
        lastSign = pilot.driveSign();
        lastVerified = pilot.verified();
        List<String> head = new ArrayList<>();
        head.add("unit  " + worldPosition.toShortString() + "  train " + cab.displayName());
        if (route != null) {
            head.add(String.format(Locale.ROOT,
                    "plan  %.1f blocks  edges=%d  turns=%d  stops=%s  reverseStart=%s  limit=%d km/h",
                    route.length(), route.edges(), route.turns(),
                    route.stops().isEmpty() ? "none"
                            : route.stops().get(route.stops().size() - 1).name(),
                    route.reverseStart(), cruiseKmh()));
        }
        head.add(String.format(Locale.ROOT,
                "start x=%d y=%d z=%d  head=(%.2f,%.2f) %s  road=%s  switches=%d/%d",
                trainX(), (int) Math.round(trainY()), trainZ(), headX, headZ,
                headingMeasured() ? "measured" : headingKnown() ? "axis" : "none",
                roadOpen ? "open" : "closed", switchReport.total(), switchReport.against()));
        // The machines the plan drives, and every machine near it that it does not. The two
        // failures that both read as "the point machine did nothing" - a machine that never found
        // its points, and a machine whose points are not on the plan at all - cannot be told apart
        // from a table of mileages, and both end the same way: the train takes whichever road the
        // points happen to be lying in. Written once per run, because a machine that was not seen at
        // the start was not seen for the whole journey.
        try {
            // Three counts, because an empty list has three readings and they are three different
            // faults: no machine in the world, machines in the world but not beside this plan, and
            // machines beside the plan that never announced themselves to the register.
            List<PointMachineIndex.Audit> beside = PointMachineIndex.audit(level, pilot,
                    PointMachineIndex.HORIZON);
            head.add("machines " + PointMachineIndex.size(level) + " in this dimension, "
                    + beside.size() + " beside the plan");
            int written = 0;
            for (PointMachineIndex.Audit audit : beside) {
                if (written++ >= MACHINE_LINES) {
                    break;
                }
                head.add(String.format(Locale.ROOT,
                        "machine %s point %s ahead=%.1f off=%.1f bound=%s listed=%s"
                                + " target=%d actual=%d road=%s agrees=%s active=%s path=%s"
                                + " ways=%s mid=%s",
                        audit.machine().toShortString(),
                        audit.point() == null ? "none" : audit.point().toShortString(),
                        audit.ahead(), audit.off(), audit.bound() ? "yes" : "no",
                        audit.indexed() ? "yes" : "no", audit.target(), audit.actual(),
                        roadText(audit.road()), audit.verdict(),
                        audit.point() == null ? "?"
                                : SimuRailBridge.switchActive(level, audit.point()) ? "yes" : "NO",
                        audit.point() == null ? "?"
                                : PointMachineIndex.roadsOnPath(level, audit.point(), pilot),
                        audit.point() == null ? "?"
                                : SimuRailBridge.waysText(level, audit.point()),
                        audit.point() == null ? "?"
                                : SimuRailBridge.placementText(level, audit.point())));
            }
            // And the turnouts themselves, asked of the rails. A plan through a turnout with no
            // machine on it is the one failure that leaves no other trace: every count above is
            // right, the road reads open, and the train takes whichever road the points were left
            // in. Naming the turnouts turns "the train wandered off" into "nobody drives this one".
            List<PointMachineIndex.Turnout> turnouts = PointMachineIndex.turnouts(level, pilot,
                    trainY(), 0, pilot.remaining());
            int unclaimed = 0;
            for (PointMachineIndex.Turnout turnout : turnouts) {
                if (!turnout.driven()) {
                    unclaimed++;
                }
            }
            head.add("turnouts " + turnouts.size() + " on the plan, " + unclaimed
                    + " with no machine");
            written = 0;
            for (PointMachineIndex.Turnout turnout : turnouts) {
                if (written++ >= MACHINE_LINES) {
                    break;
                }
                head.add(String.format(Locale.ROOT, "turnout %s along=%.1f machine=%s active=%s",
                        turnout.point().toShortString(), turnout.along(),
                        turnout.driven() ? "yes" : "NO",
                        SimuRailBridge.switchActive(level, turnout.point()) ? "yes" : "NO"));
            }
        } catch (RuntimeException guarded) {
            head.add("machine (unreadable)");
        }
        // And the plan itself, drawn in the file. A record that says the train left the plan at
        // mile five hundred and seventy-eight is a record of an event with no location: the two
        // lines that matter - where the plan went next and where the train went instead - are both
        // positions, and neither can be recovered from a mileage.
        if (route != null) {
            List<TrackRoute.Point> line = route.line();
            int step = Math.max(1, line.size() / PATH_POINTS);
            for (int i = 0; i < line.size(); i += step) {
                head.add(String.format(Locale.ROOT, "pt %.1f %.1f",
                        line.get(i).x(), line.get(i).z()));
            }
            TrackRoute.Point last = line.isEmpty() ? null : line.get(line.size() - 1);
            if (last != null && (line.size() - 1) % step != 0) {
                head.add(String.format(Locale.ROOT, "pt %.1f %.1f", last.x(), last.z()));
            }
        }
        runLog.begin(head, level == null ? 0 : level.getGameTime());
        traceTicks = 0;
        recordStart = level == null ? 0 : level.getGameTime();
        lastHold = pilot.hold();
        // The same header, to a file that outlives the run. The ring is what a command prints; the
        // file is what is read tomorrow, when the panel is gone and the ring has long been
        // overwritten by the next attempt.
        runFile.open(FMLPaths.GAMEDIR.get().resolve(LOG_DIR),
                "atc-" + worldPosition.getX() + "_" + worldPosition.getZ(), head);
        // A new run's file starts empty: selections made before it began belong to whatever was
        // happening before, and a line at the top of a run that the run did not cause is worse than
        // no line at all.
        TurnTrace.reset();
    }

    /**
     * One tick into the record, and a note for anything that changed.
     *
     * <p>The samples are the record; the notes are its index. Everything here is a comparison
     * against the last tick, because a note per tick would be a second table and a note that fires
     * on a state rather than on a change would bury the moment it is about.
     */
    private void record(Level level, AutoPilot.Command command, double speed) {
        long tick = level.getGameTime();
        if (!runLog.described()) {
            // A run that was already going when this desk loaded - a chunk reload, a game restarted
            // mid-journey - has no header, because the only thing that writes one is the moment the
            // run began and that moment is in another session. Writing it here is what makes the
            // difference between a table of mileages and a record: without it the file cannot even
            // say which train it is about, and the timestamps are relative to zero.
            DriverCabBlockEntity cab = cab();
            if (cab != null) {
                try {
                    beginRecord(level, cab);
                } catch (RuntimeException failed) {
                    // A record is a diagnostic, and a diagnostic that crashes the server is worse
                    // than none at all. A header that cannot be built costs the header and nothing
                    // else - and it is still written, because a header that is missing is retried
                    // every tick, which would turn one bad field into a crash per tick.
                    runLog.begin(List.of("unit  " + worldPosition.toShortString()
                            + "  train (name unavailable)", "plan  (unavailable)"), tick);
                }
            }
            // A run adopted mid-journey gets a file too, with the header that could be built. The
            // alternative is the one case a run log is most needed for - a train that was already
            // moving when its chunk reloaded - and the one case it used to have nothing to say.
            if (!runFile.opened() && runLog.described()) {
                List<String> late = new ArrayList<>();
                late.add("unit  " + worldPosition.toShortString() + "  (run already in progress)");
                late.add("start x=" + trainX() + " z=" + trainZ()
                        + "  road=" + (roadOpen ? "open" : "closed"));
                traceTicks = 0;
                recordStart = tick;
                lastHold = pilot.hold();
                runFile.open(FMLPaths.GAMEDIR.get().resolve(LOG_DIR),
                        "atc-" + worldPosition.getX() + "_" + worldPosition.getZ(), late);
            }
        }
        runLog.add(new RunLog.Sample(tick, pilot.along(), pilot.offset(), Math.abs(speed),
                command.targetMps(), command.power(), command.brake(), command.reverser(),
                command.mode().ordinal(), roadOpen, routeState, blockAhead,
                switchReport.total(), switchReport.against(),
                // Where the train actually is, beside the mileage it was given. A mileage that stops
                // advancing is a train that left the plan, and without a position the reader cannot
                // tell which way it went - the one question a record of a derailment is for.
                trainX() + 0.5, trainZ() + 0.5));
        if (command.mode() != lastMode) {
            note(tick, "mode " + lastMode + " -> " + command.mode()
                    + "  along=" + fmt(pilot.along()) + " off=" + fmt(pilot.offset())
                    + " speed=" + fmt(speed) + "  rev=" + command.reverser()
                    // Which of the four holds this is, on the line that already says the mode
                    // changed: the record is read afterwards, when the panel is long gone.
                    + (pilot.hold() == AutoPilot.Hold.NONE ? "" : "  hold=" + pilot.hold())
                    + " drive=" + signText(pilot.driveSign(), pilot.verified()) + cabText());
            lastMode = command.mode();
        }
        // <b>The reason a held train is held, on its own line.</b> All four holds are the same mode,
        // so without this the file shows a train sitting still for two minutes and never says
        // whether it was waiting for points, for a line, or for a block - the one question the file
        // is opened to answer.
        if (pilot.hold() != lastHold) {
            note(tick, "hold " + lastHold + " -> " + pilot.hold() + "  " + blame(level)
                    + "  along=" + fmt(pilot.along()) + " speed=" + fmt(speed));
            lastHold = pilot.hold();
        }
        if (pilot.driveSign() != lastSign || pilot.verified() != lastVerified) {
            // The event that explains a train running its plan backwards: the sign on the handles
            // changed, and whether it changed on a measurement or on a guess.
            note(tick, "drive " + signText(lastSign, lastVerified) + " -> "
                    + signText(pilot.driveSign(), pilot.verified())
                    + "  along=" + fmt(pilot.along()) + " off=" + fmt(pilot.offset())
                    + " speed=" + fmt(speed));
            lastSign = pilot.driveSign();
            lastVerified = pilot.verified();
        }
        if (roadOpen != lastRoad) {
            note(tick, "road " + (roadOpen ? "open" : "closed") + "  " + blame(level));
            lastRoad = roadOpen;
        }
        if (switchReport.against() > 0) {
            closedTicks++;
            // Five seconds at a switch that will not answer is not a train waiting for another
            // train: a lease is five seconds long and would have moved by now.
            if (closedTicks == CLOSED_DUMP && !dumped) {
                writeRecord(level, "held-at-switch");
            }
        } else {
            closedTicks = 0;
        }
        if (pilot.offset() > OFF_NOTE && tick - lastOffNote > 100) {
            lastOffNote = tick;
            note(tick, "off-plan " + fmt(pilot.offset()) + " blocks ahead of the train"
                    + "  along=" + fmt(pilot.along()));
        }
        trace(level, command, speed);
    }

    /**
     * One sample into the run file.
     *
     * <p><b>Dense at the start, sparse later.</b> Everything that goes wrong on this railway goes
     * wrong in the first ten seconds of a run - a button that refuses, a reverser turned the wrong
     * way, a switch the plan does not own - and those ten seconds are worth a line a tick. After
     * that a train either runs or sits still, and one line every other tick is the same information
     * for half the bytes.
     *
     * <p><b>Commanded beside applied.</b> The controller's answer and the handles' actual positions
     * are both written, because the interesting failure is a console that refuses an order: the two
     * columns disagree there, and one column alone cannot show it.
     */
    private void trace(Level level, AutoPilot.Command command, double speed) {
        if (!runFile.opened()) {
            return;
        }
        // <b>Before the sample rate is consulted, because the crossing cannot wait for it.</b> What
        // a bogey was answered at a throat is three or four questions in as many ticks, and this
        // file's whole purpose is the tick the wheels went over. The sample itself is written every
        // other tick past the dense opening; a selection written at that rate would lose exactly
        // half of a crossing, which is how the previous run managed to hold the answers on either
        // side of a throat and not the answer at it. The queue keeps only changes, so the dense
        // opening does not turn into twenty identical lines a second.
        //
        // The throat is part of the line, so a dispatcher reading a file for one train can tell a
        // selection at another train's turnout apart from its own.
        for (String line : TurnTrace.drain()) {
            runFile.event("t=" + level.getGameTime() + "  turnout " + line);
        }
        int sample = traceTicks++;
        if (sample > DENSE_TICKS && (sample & 1) == 1) {
            return;
        }
        DriverCabBlockEntity desk = cab();
        runFile.line(String.format(Locale.ROOT,
                "%d %s %s %.2f %.2f %.2f %.2f %.2f %.2f %.2f %d %.2f %.2f %d %d %s %d %s %d/%d"
                        + " %.2f %.2f",
                level.getGameTime(), command.mode(), pilot.hold(),
                pilot.along(), pilot.remaining(), pilot.offset(), Math.abs(speed),
                command.targetMps(), command.power(), command.brake(), command.reverser(),
                desk == null ? -1 : desk.power(), desk == null ? -1 : desk.brake(),
                desk == null ? 0 : desk.reverser(), desk == null ? -1 : desk.engineKey(),
                roadOpen ? "open" : "closed", routeState, blocksText(blockAhead),
                switchReport.total(), switchReport.against(),
                trainX() + 0.5, trainZ() + 0.5));
    }

    /** A distance that may not exist, as the run file writes it. */
    private static String blocksText(double value) {
        return value >= 1.0e6 ? "inf" : String.format(Locale.ROOT, "%.1f", value);
    }

    /**
     * A note, to the ring and to the file.
     *
     * <p>The two are read at different times - the ring by a command while the dispatcher is
     * standing there, the file by whoever is looking at the run tomorrow - and a note written to
     * only one of them makes one of those two readers blind at exactly the moment they are looking.
     */
    private void note(long tick, String text) {
        runLog.note(tick, text);
        runFile.event("t=" + tick + " +" + (tick - recordStart) + "t  " + text);
    }

    /**
     * Write down every switch the train is about to pass, once.
     *
     * <p><b>The one line that answers the question.</b> A switch that was told one thing and
     * reported another, and the direction the plan wanted there, are three numbers that only exist
     * while the train is approaching it. Written as it is passed, they survive the run.
     */
    private void noteSwitches(Level level, List<PointMachineIndex.Sample> machines) {
        if (runLog.size() == 0) {
            return;
        }
        for (PointMachineIndex.Sample sample : machines) {
            double ahead = sample.along() - pilot.along();
            if (ahead > 12) {
                break;
            }
            if (!loggedSwitches.add(sample.pos().asLong() + "@" + Math.round(sample.along()))) {
                continue;
            }
            BlockEntity block = level.getBlockEntity(sample.pos());
            if (!(block instanceof PointMachineBlockEntity machine) || machine.switchPos() == null) {
                continue;
            }
            // The read-back follows the actuator: this mod's own points, not the SimuRail block
            // that is now only a lamp. Reading the other one printed {@code actual=-1} beside a
            // {@code target=1} that was in fact written and obeyed.
            int actual = Turnouts.read(level, machine.switchPos());
            int road = PointMachineIndex.roadOnPlan(level, machine.switchPos(), pilot,
                    sample.along());
            note(level.getGameTime(), String.format(Locale.ROOT,
                    "switch %s point %s ahead=%.1f target=%d road=%d actual=%d open=%s",
                    sample.pos().toShortString(), machine.switchPos().toShortString(),
                    sample.along() - pilot.along(), machine.target(), road, actual,
                    road >= 0 && machine.holds(road) ? "yes" : "no"));
        }
    }

    /** The nearest machine that disagrees with the plan, as one line. */
    /**
     * Whether the plan runs through no turnout that nobody drives.
     *
     * <p><b>Absence of a machine is not permission.</b> Everything the controller asks about the
     * railway ahead is asked of the point machines, so a turnout with no machine on it is invisible
     * - and invisible was being read as open. That is how a rake ran at line speed through a set of
     * points nobody was holding: every answer said "no machines here", which is true, and the train
     * treated it as "the road is clear", which is not. The rails are asked instead, and a turnout
     * the plan goes through with no machine beside it stops the train at the approach.
     *
     * <p>The sweep is the expensive half - it walks the plan in two-block steps and looks at nine
     * blocks of height for every step - so it runs on its own timer rather than with the machine
     * report. Ten ticks is five times slower than a player can throw points and be somewhere else,
     * and it is only paid while a train is running itself.
     */
    private boolean sweepTurnouts(Level level, AutoPilot pilot) {
        long now = level.getGameTime();
        if (now - turnoutSweptAt < TURNOUT_PERIOD) {
            return unmannedTurnouts == 0;
        }
        turnoutSweptAt = now;
        int unmanned = 0;
        StringBuilder blame = new StringBuilder();
        for (PointMachineIndex.Turnout turnout : PointMachineIndex.turnouts(level, pilot, trainY(),
                pilot.along(), pilot.along() + PointMachineIndex.HORIZON)) {
            if (!turnout.driven()) {
                unmanned++;
                // <b>Named, not counted.</b> "one turnout on the plan has no machine" is true of a
                // box that never bound, a box that lost its binding, and a throat the plan merely
                // clips - three faults with three different answers, and the cab says none of them.
                // The line is written only while a count is holding the train, so it cannot become
                // the noise a per-tick dump turns into.
                if (unmanned <= 4) {
                    blame.append(' ').append(turnout.point().toShortString())
                            .append("(roads=").append(Turnouts.exits(level, turnout.point()).size())
                            .append(" along=").append(String.format(java.util.Locale.ROOT, "%.1f",
                                    turnout.along()))
                            .append(')');
                }
            }
        }
        if (unmanned > 0 && (unmanned != unmannedTurnouts || now % 40 == 0)) {
            CreateRailwayEngineering.LOGGER.info(
                    "[create_railway_engineering] turnout unmanned on the plan: {}{}",
                    unmanned, blame);
        }
        unmannedTurnouts = unmanned;
        return unmanned == 0;
    }

    private String blame(Level level) {
        if (unmannedTurnouts > 0) {
            return "turnouts=" + unmannedTurnouts + " unmanned on the plan  switches="
                    + switchReport.total();
        }
        if (switchReport.first() == null) {
            return "switches=" + switchReport.total();
        }
        // <b>"No road" has two causes and they are miles apart in what to do about them.</b> A
        // switch the engine is still consulting is one whose three roads could not be told apart; a
        // switch it has let go is one whose flag was cleared by a graph rebuild and will come back
        // on its own. The record used to print the same four numbers for both.
        return String.format(Locale.ROOT,
                "switch %s ahead=%.1f target=%d actual=%d active=%s  (%d of %d against)",
                switchReport.first().toShortString(), switchReport.firstAhead(),
                switchReport.firstTarget(), switchReport.firstActual(),
                activeText(level, switchReport.first()),
                switchReport.against(), switchReport.total());
    }

    /** Whether the machine at a position drives a switch that is taking part, for {@link #blame}. */
    private static String activeText(Level level, BlockPos machinePos) {
        if (level == null || machinePos == null) {
            return "?";
        }
        BlockEntity block = level.getBlockEntity(machinePos);
        if (!(block instanceof PointMachineBlockEntity machine) || machine.switchPos() == null) {
            return "?";
        }
        return SimuRailBridge.switchActive(level, machine.switchPos()) ? "yes" : "NO";
    }

    private static String fmt(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    /** A road number as a letter, and {@code ?} for "no road of this switch lies on the plan". */
    private static String roadText(int road) {
        return switch (road) {
            case 0 -> "S";
            case 1 -> "L";
            case 2 -> "R";
            default -> "?";
        };
    }

    /** A reverser sign with the evidence behind it, as one word for the record. */
    private static String signText(int sign, boolean verified) {
        return (sign == 0 ? "none" : sign > 0 ? "+1" : "-1") + (verified ? "" : "?");
    }

    /**
     * What the console's handles are actually holding, as one phrase for the record.
     *
     * <p><b>Commanded is not applied.</b> The samples say what the controller asked for; a console
     * that refused the order looks exactly like a controller that gave a useless one until these
     * three numbers are written beside them. One note per mode change is enough, because a handle
     * that was taken stays taken.
     */
    private String cabText() {
        DriverCabBlockEntity desk = cab();
        if (desk == null) {
            return "  cab ?";
        }
        return "  cab rev=" + desk.reverser() + " power=" + fmt(desk.power())
                + " brake=" + fmt(desk.brake());
    }

    /**
     * Write the record out and tell whoever is near the train where it went.
     *
     * <p>Written under the game directory rather than into the world: a record is a diagnostic file
     * for a bug report, not part of the save, and a player who copies a world should not carry a
     * stranger's train with him.
     *
     * @return the file, or null when it could not be written
     */
    public Path writeRecord(Level level, String why) {
        dumped = true;
        try {
            Path file = runLog.write(FMLPaths.GAMEDIR.get().resolve(LOG_DIR),
                    "run-" + why + "-" + worldPosition.getX() + "_" + worldPosition.getZ());
            CreateRailwayEngineering.LOGGER.info("run record ({}) written to {}", why, file);
            if (level instanceof ServerLevel server) {
                Component line = Component.translatable(
                        "command.create_railway_engineering.trace.wrote", file.toString());
                for (ServerPlayer player : server.players()) {
                    if (player.distanceToSqr(trainX(), player.getY(), trainZ()) < 192 * 192) {
                        player.displayClientMessage(line, false);
                    }
                }
            }
            return file;
        } catch (java.io.IOException e) {
            CreateRailwayEngineering.LOGGER.warn("could not write the run record: {}", e.toString());
            return null;
        }
    }

    /** The record of the current or last run, for the trace command. */
    public RunLog runLog() {
        return runLog;
    }

    /**
     * The file the last run was written to, or null if no run has written one.
     *
     * <p>Kept after the run ends, because that is when it is wanted: a file whose path vanished
     * with the run would be a file only a running train could point at.
     */
    public java.nio.file.Path runFilePath() {
        return runFile.path();
    }

    /** What the machines along the plan last reported. */
    public PointMachineIndex.Report switchReport() {
        return switchReport;
    }

    /**
     * Every machine beside the plan, for the audit.
     *
     * <p><b>The whole plan, not the braking horizon.</b> The horizon is the right reach for a
     * running controller - it is how far ahead the train could still stop - and the wrong reach for
     * a person asking where the machines are: a question asked after a train stopped at mile five
     * hundred and seventy-one got "no machines near the plan" because the plan had been rewound to
     * its start and the answer only covered the first three hundred and eighty-four blocks.
     *
     * @param ahead the smallest reach to use, in blocks; a longer plan is audited whole
     */
    public List<PointMachineIndex.Audit> auditPlan(double ahead) {
        Level level = getLevel();
        if (level == null || level.isClientSide || route == null || route.empty()) {
            return List.of();
        }
        // A train standing with a plan but not driving has had its controller reset, so the audit
        // builds its own geometry from the plan: the question "are these points set for me" is
        // worth answering before the run starts, which is exactly when nothing is loaded.
        AutoPilot geometry = pilot;
        if (!autoRunning) {
            geometry = new AutoPilot();
            geometry.begin(route, trainX(), trainZ(), 0);
        }
        return PointMachineIndex.audit(level, geometry, Math.max(ahead, geometry.remaining()));
    }

    /**
     * Every turnout the plan runs through, and whether a machine drives it.
     *
     * <p>Asked of the rails, so the answer does not depend on any machine having announced itself.
     */
    public List<PointMachineIndex.Turnout> turnoutsOnPlan() {
        Level level = getLevel();
        if (level == null || level.isClientSide || route == null || route.empty()) {
            return List.of();
        }
        AutoPilot geometry = pilot;
        if (!autoRunning) {
            geometry = new AutoPilot();
            geometry.begin(route, trainX(), trainZ(), 0);
        }
        return PointMachineIndex.turnouts(level, geometry, trainY(), 0,
                geometry.remaining());
    }

    /**
     * Units loaded in a dimension, for a command that has to find the train it is asked about.
     *
     * <p>Filtered on the way out rather than trusted: a unit whose chunk unloaded leaves an entry
     * behind if its removal hook did not run, and the caller would then be handed a block entity
     * with no level.
     */
    public static List<AtcUnitBlockEntity> units(Level level) {
        if (level == null) {
            return List.of();
        }
        Set<AtcUnitBlockEntity> units = UNITS.get(level.dimension());
        if (units == null || units.isEmpty()) {
            return List.of();
        }
        // Pruned on the way past. Create's block entity makes its removal hook final, so a unit
        // whose chunk unloaded cannot take its own entry out; it is dropped here instead, which is
        // also the only place a stale entry could hurt.
        units.removeIf(unit -> unit.isRemoved() || unit.getLevel() != level);
        return List.copyOf(units);
    }

    /** The set a unit registers itself in; created on demand, one per dimension. */
    private static Set<AtcUnitBlockEntity> unitsOf(Level level) {
        return UNITS.computeIfAbsent(level.dimension(), key -> ConcurrentHashMap.newKeySet());
    }

    @Override
    public void onLoad() {
        super.onLoad();
        Level level = getLevel();
        if (level != null && !level.isClientSide) {
            unitsOf(level).add(this);
        }
    }

    /**
     * Hold this train in memory for as long as the unit is driving it.
     *
     * <p><b>Why the automatic side and not the block.</b> A unit standing on a parked locomotive is
     * not a reason to keep a dimension's worth of chunks warm; a unit working the handles of a train
     * that is meant to arrive somewhere is. The two are already the same fact to the unit - it only
     * drives while {@code autoRunning} - so no second switch is offered, and a run that ends hands
     * the ground back on its way out.
     *
     * <p>The tickets are placed before the first handle moves: a train that started and then had to
     * wait for its own chunks to be generated has already taken up its slack for nothing.
     */
    private void keepBegin(Level level) {
        if (!(level instanceof ServerLevel server)) {
            return;
        }
        if (keepKey == null) {
            keepKey = KeepLoaded.keyFor(worldPosition);
        }
        keepX = Double.NaN;
        keepTimer = KEEP_PERIOD;
        keepTick(server);
    }

    /**
     * Renew the tickets: the cars of the consist, and the chunks the train stands on.
     *
     * <p>On a timer or on movement, whichever comes first. A standing train needs nothing renewed
     * until somebody couples to it, and a moving one leaves a chunk every second at line speed -
     * which is why the distance, not only the clock, is the trigger.
     */
    private void keepTick(Level level) {
        if (keepKey == null || !(level instanceof ServerLevel server)) {
            return;
        }
        keepTimer++;
        boolean moved = Double.isNaN(keepX) || Double.isNaN(trainX)
                || Math.abs(trainX - keepX) + Math.abs(trainZ - keepZ) >= KEEP_STEP;
        if (keepTimer < KEEP_PERIOD && !moved) {
            return;
        }
        keepTimer = 0;
        keepX = trainX;
        keepZ = trainZ;
        // The cars first: a consist that gained a helper while the run was going has a sub-level
        // this unit has never held, and holding it is what keeps the new car's bogeys turning.
        DriverCabBlockEntity cab = adjacentCab(server);
        Set<UUID> cars = cab == null ? Set.of() : Consist.of(server, cab).subLevels();
        if (cars.isEmpty()) {
            UUID self = SableBogeys.subLevelOf(server, this);
            cars = self == null ? Set.of() : Set.of(self);
        }
        KeepLoaded.holdCars(server, keepKey, cars);
        KeepLoaded.cover(server, keptChunks, wantedChunks());
    }

    /**
     * Set the train down again: every ticket placed under this unit's key, and every world chunk.
     *
     * <p>Called when the run ends, when the unit is broken off, and when a loaded unit finds itself
     * with no run to keep - the last case is the one that matters after a restart, because a ticket
     * outlives the session that placed it and a unit that no longer drives is a unit with nothing
     * to keep loaded.
     */
    private void keepEnd(Level level) {
        if (keepKey == null) {
            keptChunks.clear();
            return;
        }
        String key = keepKey;
        keepKey = null;
        keepX = Double.NaN;
        keepZ = Double.NaN;
        keepTimer = 0;
        if (level instanceof ServerLevel server) {
            KeepLoaded.releaseCars(server, key);
            KeepLoaded.releaseWorld(server, keptChunks);
        }
        keptChunks.clear();
    }

    /**
     * The chunks this train's wheels are on, plus the ones just ahead of it.
     *
     * <p><b>From the consist's footprint, not from a radius.</b> The footprint is already known - it
     * is what the desk's map draws - and it is the exact set of chunks something has to be loaded
     * under. The box is clamped to a few chunks around the train's own middle, so a consist with a
     * nonsense offset in it cannot turn one unit into a loader for half a dimension.
     */
    private it.unimi.dsi.fastutil.longs.LongOpenHashSet wantedChunks() {
        it.unimi.dsi.fastutil.longs.LongOpenHashSet wanted =
                new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        if (Double.isNaN(trainX) || Double.isNaN(trainZ)) {
            // No sample yet: stand on the block's own position. On a car that is a plot coordinate,
            // so it keeps the plot's chunk and nothing else - which is the honest answer until the
            // bogeys report.
            ChunkPos own = new ChunkPos(worldPosition);
            wanted.add(own.toLong());
            return wanted;
        }
        double minX = trainX - KEEP_MARGIN;
        double maxX = trainX + KEEP_MARGIN;
        double minZ = trainZ - KEEP_MARGIN;
        double maxZ = trainZ + KEEP_MARGIN;
        for (RouteMap.Car car : cars) {
            minX = Math.min(minX, trainX + Math.min(car.dx0(), car.dx1()));
            maxX = Math.max(maxX, trainX + Math.max(car.dx0(), car.dx1()));
            minZ = Math.min(minZ, trainZ + Math.min(car.dz0(), car.dz1()));
            maxZ = Math.max(maxZ, trainZ + Math.max(car.dz0(), car.dz1()));
        }
        int centreX = net.minecraft.util.Mth.floor(trainX) >> 4;
        int centreZ = net.minecraft.util.Mth.floor(trainZ) >> 4;
        int fromX = Math.max(net.minecraft.util.Mth.floor(minX) >> 4, centreX - KEEP_REACH);
        int toX = Math.min(net.minecraft.util.Mth.floor(maxX) >> 4, centreX + KEEP_REACH);
        int fromZ = Math.max(net.minecraft.util.Mth.floor(minZ) >> 4, centreZ - KEEP_REACH);
        int toZ = Math.min(net.minecraft.util.Mth.floor(maxZ) >> 4, centreZ + KEEP_REACH);
        for (int cx = fromX; cx <= toX; cx++) {
            for (int cz = fromZ; cz <= toZ; cz++) {
                wanted.add(ChunkPos.asLong(cx, cz));
            }
        }
        // And the stretch it is about to run onto. Sampled along the heading rather than along the
        // plan: a heading is one vector the unit already has, and the plan bends by a few blocks
        // inside one chunk, which is the resolution asked for here.
        if (headingKnown()) {
            double speed = Double.isNaN(shownSpeed) ? 0 : Math.abs(shownSpeed);
            double ahead = Math.min(KEEP_AHEAD_MAX, Math.max(KEEP_AHEAD_MIN, speed * 3.0));
            for (double d = 16; d <= ahead; d += 16) {
                int cx = net.minecraft.util.Mth.floor(trainX + headX * d) >> 4;
                int cz = net.minecraft.util.Mth.floor(trainZ + headZ * d) >> 4;
                if (Math.abs(cx - centreX) <= KEEP_REACH && Math.abs(cz - centreZ) <= KEEP_REACH) {
                    wanted.add(ChunkPos.asLong(cx, cz));
                }
            }
        }
        return wanted;
    }

    /** How many world chunks this unit currently holds; 0 when it holds none. */
    public int keptChunkCount() {
        return keptChunks.size();
    }

    /** Hand back every ticket; called when the block is broken off. */
    public void keepRelease() {
        keepEnd(getLevel());
    }

    /**
     * Which reverser position runs forwards along the plan, when the railway can be asked.
     *
     * <p>A train that has moved answers it: the direction it went is what that reverser position
     * produces, so the sign is the one already in the handle when the two agree and the opposite
     * one when they do not. A train that has never moved cannot answer - its axis says which line it
     * stands on, not which end of it is the front - and the controller probes for the answer with an
     * empty guess rather than with the axis.
     */
    private int autoSignHint(DriverCabBlockEntity cab) {
        if (!headingMeasured() || cab.reverser() == 0) {
            return 0;
        }
        double[] tangent = pilot.tangent(pilot.along());
        if (tangent[0] == 0 && tangent[1] == 0) {
            return 0;
        }
        double dot = headX * tangent[0] + headZ * tangent[1];
        return dot >= 0 ? cab.reverser() : -cab.reverser();
    }

    /** That plan, packed against the picture's own origin, for the packet that opens a window. */
    public byte[] routeBytes() {
        BlockPos origin = mapOrigin();
        return route.encode(origin.getX(), origin.getZ());
    }

    /**
     * The ways that plan came from, packed the same way.
     *
     * <p>Sent with the plan when a window opens, because a window reopened in the same session is
     * showing the same set of choices: dropping them would make the alternatives look like something
     * that only exists for as long as nobody closes the window.
     */
    public List<byte[]> wayBytes() {
        BlockPos origin = mapOrigin();
        List<byte[]> packed = new ArrayList<>(ways.size());
        for (TrackRoute way : ways) {
            packed.add(way.encode(origin.getX(), origin.getZ()));
        }
        return List.copyOf(packed);
    }

    /** Every named station on this level, nearest first; for the window's destination list. */
    public List<RouteFinder.Place> placeList(int limit) {
        Level level = getLevel();
        if (level == null) {
            return List.of();
        }
        return RouteFinder.places(level, trainX(), trainZ(), limit);
    }

    /** The car's position in the world, before the first sample falls back to this block's own. */
    public BlockPos trainPos() {
        if (Double.isNaN(trainX) || Double.isNaN(trainZ)) {
            return worldPosition;
        }
        return BlockPos.containing(trainX, worldPosition.getY(), trainZ);
    }

    /**
     * Work out whether this unit may run, and tell the client when the answer changes.
     *
     * <p>Uniqueness is decided by position, not by "whoever asked first": two units on one car have
     * to agree about which of them is the spare, and the only ordering both can compute identically
     * is a coordinate. The same rule the consist uses for its tie-breaks, for the same reason.
     */
    private void check(Level level) {
        DriverCabBlockEntity cab = adjacentCab(level);
        Status next;
        if (!ownsLocomotive(level)) {
            next = Status.DUPLICATE;
        } else if (cab == null) {
            next = Status.NO_CAB;
        } else if (SableBogeys.subLevelOf(level, this) == null) {
            next = Status.NO_CAR;
        } else {
            next = Status.OK;
        }
        if (next == Status.OK) {
            failStreak = 0;
        } else if (status == Status.OK && ++failStreak < STATUS_GRACE) {
            // The console was reachable a moment ago and is not now: wait for the block map to be
            // rebuilt rather than telling every client the unit has been unplugged. See STATUS_GRACE.
            return;
        }
        status = next;
        refreshRole(next, cab);
        refreshZone(level, cab);
        if (next != sent || role != sentRole || !roleLead.equals(sentLead)
                || carIndex != sentCar || carCount != sentCars || !label.equals(sentLabel)
                || zone != sentZone || zoneState != sentZoneState
                || routeState != sentRouteState || routeBlock != sentRouteBlock
                || routeSections != sentRouteSections) {
            sent = next;
            sentRole = role;
            sentLead = roleLead;
            sentLabel = label;
            sentCar = carIndex;
            sentCars = carCount;
            sentZone = zone;
            sentZoneState = zoneState;
            sentRouteState = routeState;
            sentRouteBlock = routeBlock;
            sentRouteSections = routeSections;
            sendData();
        }
    }

    /**
     * Which block section this train stands in, and whether anything else is in it.
     *
     * <p><b>A readout, not a decision.</b> What the automatic side may enter is decided by
     * {@link BlockNetwork#clearAhead}, which looks down the plan; this answers the much smaller
     * question a person asks at the panel - "which block am I in, and is it mine" - and mirrors it
     * so the client can print it.
     *
     * <p>Seated at the train's own position with no height: the plan and the panel work in two
     * dimensions, and a unit that is on a bridge would otherwise have to be told which of the two
     * railways beneath it is its own. Where it matters - the occupancy pass - the bogeys carry their
     * own height.
     */
    private void refreshZone(Level level, DriverCabBlockEntity cab) {
        if (status != Status.OK || cab == null) {
            zone = 0;
            zoneState = ZONE_CLEAR;
            return;
        }
        BlockSection section = BlockNetwork.at(level, trainX(), Double.NaN, trainZ());
        if (section == null) {
            zone = 0;
            zoneState = ZONE_CLEAR;
            return;
        }
        BlockNetwork.State state = BlockNetwork.state(level, section.id(),
                Consist.of(level, cab).subLevels());
        zone = section.id();
        zoneState = state.cars() == 0 ? ZONE_CLEAR : state.foreign() ? ZONE_OTHER : ZONE_MINE;
    }

    /**
     * Work out what this unit's locomotive is doing in the consist, and remember it for the client.
     *
     * <p>A duplicate unit answers nothing. It is not the box the locomotive listens to, and if it
     * also reported the train's role the player would see two units on one engine both claiming to
     * be in charge - the exact confusion the uniqueness rule exists to prevent.
     *
     * <p>The same pass ends up with what the screen shows: the consist's train numbers in order, and
     * which of them drives. Both are worked out here rather than on the client because the client has
     * no coupling graph; the strip and the car strip on the glass are mirror images of these fields.
     */
    private void refreshRole(Status state, DriverCabBlockEntity cab) {
        int next = ROLE_NONE;
        String lead = "";
        String strip = "";
        int index = 0;
        int count = 1;
        Level level = getLevel();
        if (state == Status.OK && cab != null && level != null) {
            Consist.Info info = Consist.of(level, cab);
            if (cab.onLeadLocomotive()) {
                next = cab.isActiveEnd() ? ROLE_LEAD_HERE : ROLE_LEAD_FAR;
            } else {
                next = ROLE_HELPER;
                lead = cab.leadNumber();
            }
            // One entry per machine, in the order the consist lists them: a double-ended engine has
            // two desks and one number, and listing it twice would show a train longer than it is.
            java.util.LinkedHashMap<UUID, String> cars = new java.util.LinkedHashMap<>();
            for (DriverCabBlockEntity one : info.cabs()) {
                UUID car = info.cars().get(one);
                if (car == null || cars.containsKey(car)) {
                    continue;
                }
                // A rake nobody has taken has no call sign, but it is not anonymous: its engine
                // carries a locomotive number that is unique in the save and never handed out twice.
                // The strip used to print "?" for every such rake and then collapse the repeats, so
                // two unnamed rakes in one yard read as one. The locomotive number is the only thing
                // that can tell them apart, so that is what goes on the strip.
                String callSign = one.displayTrainName();
                String name = callSign.isEmpty() ? one.cabNumber() : callSign;
                if (name.isEmpty()) {
                    name = "?";
                }
                // Only a call sign is deduplicated: it belongs to the train, so one rake with two
                // engines under it must read as one entry. A locomotive number belongs to the
                // machine and cannot collide, and folding those together would hide a rake.
                if (!callSign.isEmpty() && cars.containsValue(callSign)) {
                    continue;
                }
                cars.put(car, name);
            }
            UUID driving = info.lead() == null ? null : info.cars().get(info.lead());
            StringBuilder text = new StringBuilder();
            int at = 0;
            for (Map.Entry<UUID, String> entry : cars.entrySet()) {
                if (!text.isEmpty()) {
                    text.append("   ");
                }
                text.append(entry.getValue());
                if (entry.getKey().equals(driving)) {
                    index = at;
                }
                at++;
            }
            count = Math.max(1, cars.size());
            strip = text.length() > LABEL_MAX ? text.substring(0, LABEL_MAX) : text.toString();
        }
        role = next;
        roleLead = lead;
        label = strip;
        // The train's own name, as opposed to the strip across the screen. The strip lists every
        // engine in the consist; this is the one string the timetable and the window's title refer
        // to, and it is what the unit lets a player edit.
        trainName = cab == null ? "" : cab.displayTrainName();
        carIndex = index;
        carCount = count;
        shownSpeed = cab == null ? Double.NaN : cab.actualMps();
    }

    /** The train's name, or its number until one is given; what the window's title row shows. */
    public String trainName() {
        return trainName;
    }

    /** What the glass shows; empty means the consist's train-number strip. */
    public String screenText() {
        return screenText;
    }

    /** One pass of the glass in milliseconds; 0 holds the text still. */
    public int screenScroll() {
        return screenScroll;
    }

    /** Glyph colour on the glass, ARGB. */
    public int screenColor() {
        return screenColor;
    }

    /**
     * Set what the glass shows and how it moves, from the unit's own window.
     *
     * <p><b>Three settings, one write.</b> They are always changed together by a player looking at
     * the same panel, and splitting them into three packets would mean three chances for the screen
     * to be half-updated - a colour applied to the old text, a speed applied before the new text
     * arrives. The values are clamped here rather than in the window, because the window is not the
     * only thing that can ever send this.
     */
    public void configureScreen(String text, int scroll, int colour) {
        String kept = text == null ? "" : text.trim();
        if (kept.length() > 120) {
            kept = kept.substring(0, 120);
        }
        screenText = kept;
        screenScroll = scroll <= 0 ? 0 : Math.max(MIN_SCROLL, Math.min(MAX_SCROLL, scroll));
        // Opaque: the glass is a surface, and an alpha a player cannot see the effect of is a
        // setting that only produces surprises.
        screenColor = colour | 0xFF000000;
        notifyUpdate();
        sendData();
    }

    /**
     * Name the train, or clear the name and go back to the number.
     *
     * <p><b>Here rather than at a console.</b> A train number is the consist's identity: every
     * engine in it reports the same one and a dispatcher looks it up by it. The console that
     * happened to be nearest was the wrong place to set it - a consist has two consoles and one
     * train - and the automatic unit is the one block on the locomotive that already knows the whole
     * consist, which is exactly the scope the name has. The write still goes through the console,
     * because the console owns the fields; what moved is where a player asks for it.
     */
    public String renameTrain(String raw, net.minecraft.world.entity.player.Player actor) {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return null;
        }
        DriverCabBlockEntity cab = cab();
        if (cab == null) {
            return "create_railway_engineering.atc.refused.noCab";
        }
        String refusal = cab.renameTrain(raw, actor);
        if (refusal != null) {
            return refusal;
        }
        refreshRole(status, cab);
        if (!label.equals(sentLabel)) {
            sentLabel = label;
            sendData();
        }
        return null;
    }

    /** Whether no other unit on this locomotive comes before this one by position. */
    private boolean ownsLocomotive(Level level) {
        BlockPos mine = getBlockPos();
        for (BlockEntity be : SableBogeys.blocksOf(level, this).values()) {
            if (be instanceof AtcUnitBlockEntity other && other != this && !other.isRemoved()
                    && earlier(other.getBlockPos(), mine)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The console in one of the six neighbouring cells, or null.
     *
     * <p>Looked up through the car's own block map first, because a console on a locomotive is not at
     * the world coordinate it appears to be: a sub-level keeps its blocks in a plot. The level lookup
     * after it covers a unit standing in the world, and also covers Sable handing back an incomplete
     * map on the first tick after a paste.
     */
    private DriverCabBlockEntity adjacentCab(Level level) {
        Map<BlockPos, BlockEntity> blocks = SableBogeys.blocksOf(level, this);
        for (Direction direction : Direction.values()) {
            BlockPos next = worldPosition.relative(direction);
            BlockEntity be = blocks.isEmpty() ? null : blocks.get(next);
            if (be == null) {
                be = level.getBlockEntity(next);
            }
            if (be instanceof DriverCabBlockEntity cab && !cab.isRemoved()) {
                return cab;
            }
        }
        return null;
    }

    /**
     * The one line a player or the goggles reads: what this box is, and what its locomotive is doing.
     *
     * <p>Read from the mirrored fields, so the client draws the same answer the server computed. The
     * status comes first because a unit that is not wired to a console has no role to report.
     */
    public Component readout() {
        if (status != Status.OK) {
            return Component.translatable("create_railway_engineering.atc.state." + status.key());
        }
        return switch (role) {
            case ROLE_LEAD_HERE -> Component.translatable(
                    "create_railway_engineering.atc.role.lead");
            case ROLE_LEAD_FAR -> Component.translatable(
                    "create_railway_engineering.atc.role.leadFar");
            case ROLE_HELPER -> Component.translatable(
                    "create_railway_engineering.atc.role.helper", roleLead);
            default -> Component.translatable(
                    "create_railway_engineering.atc.state." + status.key());
        };
    }

    /**
     * Give this locomotive the train, which is what pressing the unit does.
     *
     * <p><b>A helper's unit may take the train - this is how a train changes hands.</b> It used to
     * refuse, on the argument that a box on the second engine which could promote itself would be a
     * second driver. That argument is about the box deciding, and no box here decides anything: the
     * press is a player standing at it, and the key on that same console has always been allowed to
     * take the train. The two answers disagreed, and the button was lit on exactly the units that
     * could never act on it - so "the second engine can never become the lead" is how it read from
     * the cab. At a terminus, where the trailing engine takes the train over for the return trip, the
     * old rule was not merely inconvenient but wrong. What is left is the interlock, which asks about
     * the train rather than about which engine is asking.
     *
     * <p><b>This unit never stores a claim of its own.</b> The claim lives on the locomotive's
     * desks, where the drive interlocks already read it; a second copy here could disagree with the
     * first, and then the panel and the box would report different trains. Pressing the unit is the
     * same act as pressing the key on the console, routed through the same checked path - including
     * the key: a console registered to somebody answers only to that player here as well.
     *
     * @return a refusal key, or null when the authority moved
     */
    public String requestLead(Player actor) {
        if (status != Status.OK) {
            return "create_railway_engineering.atc.refused.state";
        }
        DriverCabBlockEntity cab = cab();
        if (cab == null) {
            return "create_railway_engineering.atc.refused.noCab";
        }
        if (!cab.permitted(actor)) {
            return "create_railway_engineering.cab.refused.key";
        }
        String result = cab.takeLeadChecked();
        // Refresh before the player reads it. The periodic check is up to ten ticks away, and an
        // answer that still said "the authority is at the far end" a moment after the authority
        // moved would read as a refusal.
        Level level = getLevel();
        if (level != null && !level.isClientSide) {
            check(level);
        }
        return result;
    }

    /** The console this unit works with, or null when it has none. Server side only. */
    public DriverCabBlockEntity cab() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return null;
        }
        return adjacentCab(level);
    }

    private static boolean earlier(BlockPos a, BlockPos b) {
        if (a.getX() != b.getX()) {
            return a.getX() < b.getX();
        }
        if (a.getY() != b.getY()) {
            return a.getY() < b.getY();
        }
        return a.getZ() < b.getZ();
    }

    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        tooltip.add(GogglePanel.row(readout()));
        // The block, on the second line: the first line already says what the unit is doing, and a
        // driver looking at the box wants both answers without opening the window.
        if (zone > 0) {
            tooltip.add(GogglePanel.row(Component.translatable(
                    "create_railway_engineering.goggles.atc.zone", "S" + zone,
                    Component.translatable(zoneKey()))));
        }
        // The route, on the third: "which block am I in" and "is the line mine to the far end" are
        // two different questions, and a train held at its own entrance needs the second one.
        if (routeState != ROUTE_NONE) {
            tooltip.add(GogglePanel.row(Component.translatable(
                    "create_railway_engineering.goggles.atc.route", routeKey())));
        }
        // How far the train stands off its own plan, while it is driving itself. The only figure
        // that shows a train leaving its line before it has left it: six blocks is where the
        // controller gives up, and a number climbing through two and three is the warning.
        if (autoRunning) {
            tooltip.add(GogglePanel.row(Component.translatable(
                    "create_railway_engineering.goggles.atc.off", fmt(pilot.offset()))));
        }
        // Which of the four holds it is, while it is held. One line, and the same sentence the
        // window prints: a driver who has walked away from the panel reads this and knows whether
        // to wait for another train or to go and look at the points. The lines below add the machine
        // that closed the road, which is the "which one" of the first case only.
        if (autoRunning && pilot.mode() == AutoPilot.Mode.HELD) {
            tooltip.add(GogglePanel.row(Component.translatable(pilot.hold().key())));
        }
        // And when the road is closed, which machine closed it - the "which one" of the points hold
        // above. Included for every reason rather than only that one, because the machine that was
        // found is the strongest evidence the unit has: it names a switch by its position, says
        // where on the plan it stands, and reports the road it was asked for against the road the
        // points are actually in.
        if (!roadOpen && switchReport.first() != null) {
            tooltip.add(GogglePanel.row(Component.translatable(
                    "create_railway_engineering.goggles.atc.blame",
                    switchReport.first().toShortString(), fmt(switchReport.firstAhead()),
                    PointMachineBlockEntity.roadComponent(switchReport.firstTarget()),
                    PointMachineBlockEntity.roadComponent(switchReport.firstActual()))));
        }
        // Or that no machine closed it, because there is no machine: a turnout the plan runs through
        // with nobody driving it. Said separately from the line above, because the two failures are
        // answered by two different walks - find the machine, or place one.
        if (!roadOpen && switchReport.first() == null && unmannedTurnouts > 0) {
            tooltip.add(GogglePanel.row(Component.translatable(
                            "create_railway_engineering.goggles.atc.unmanned", unmannedTurnouts)
                    .withStyle(ChatFormatting.DARK_GRAY)));
        }
        // And what the unit is holding for the run, because a driver who walks away has no other way
        // to find out whether the train will still be there when he comes back.
        if (!keptChunks.isEmpty()) {
            tooltip.add(GogglePanel.row(Component.translatable(
                    "create_railway_engineering.goggles.atc.keep", keptChunks.size())));
        }
        return true;
    }

    /** The word for what this train's route is doing; see {@link #routeState}. */
    private String routeKey() {
        return switch (routeState) {
            case ROUTE_HELD -> "create_railway_engineering.goggles.atc.route.held";
            case ROUTE_BLOCKED -> "create_railway_engineering.goggles.atc.route.blocked";
            default -> "create_railway_engineering.goggles.atc.route.none";
        };
    }

    /** The word for what the train's own block is doing; see {@link #refreshZone}. */
    private String zoneKey() {
        return switch (zoneState) {
            case ZONE_MINE -> "create_railway_engineering.goggles.atc.zone.mine";
            case ZONE_OTHER -> "create_railway_engineering.goggles.atc.zone.other";
            default -> "create_railway_engineering.goggles.atc.zone.clear";
        };
    }

    /**
     * Open the window that shows the picture.
     *
     * <p>The picture and the station list travel in the open packet, not in the block entity's
     * update stream: they are the largest thing this block knows, they change only when somebody
     * lays track, and the window only needs the version that was current when it opened. Everything
     * that moves afterwards goes in data slots instead.
     */
    @Override
    public AbstractContainerMenu createMenu(int id, net.minecraft.world.entity.player.Inventory
            inventory, net.minecraft.world.entity.player.Player player) {
        return new com.echorbit.railwayengineering.menu.AtcMenu(id, inventory, worldPosition, this,
                mapData, stations, cars, RouteMap.encodeMarks(marks), mapOrigin().getX(),
                mapOrigin().getZ(), label, trainName,
                screenText, screenScroll, screenColor, carIndex, carCount, route,
                placeList(com.echorbit.railwayengineering.menu.AtcMenu.PLACE_LIMIT), ways);
    }

    @Override
    public Component getDisplayName() {
        return Component.translatable("create_railway_engineering.atc.window.title");
    }

    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        // Carried to the client because the readout and the model's lamp are drawn there, and the
        // client has neither the sub-level map nor the consist to work the answer out from.
        tag.putString(TAG_STATUS, status.key());
        tag.putInt(TAG_ROLE, role);
        tag.putString(TAG_LEAD, roleLead);
        tag.putString(TAG_LABEL, label);
        tag.putString(TAG_TRAIN_NAME, trainName);
        // The glass is drawn on the client, so all three of its settings have to ride the update
        // tag as well as the save - unlike the strip, which the server works out and could in
        // principle re-send, these are values only the player's own window knows.
        tag.putString(TAG_SCREEN_TEXT, screenText);
        tag.putInt(TAG_SCREEN_SCROLL, screenScroll);
        tag.putInt(TAG_SCREEN_COLOR, screenColor);
        tag.putInt(TAG_CAR_INDEX, carIndex);
        tag.putInt(TAG_CAR_COUNT, carCount);
        // The window prints the limit, so it rides the update tag as well as the save.
        tag.putInt(TAG_CRUISE, cruiseKmh);
        tag.putByteArray(TAG_MAP, mapData);
        tag.put(TAG_STATIONS, RouteMap.writeStations(stations));
        // Where the picture was cut from, so a reloaded world draws it in the right place instead of
        // re-cutting it before anything has moved.
        if (mapCenter != null) {
            tag.putInt(TAG_MAP_X, mapCenter.getX());
            tag.putInt(TAG_MAP_Z, mapCenter.getZ());
        }
        // The train's position is what the desk's thumbnail centres on, and the client cannot work
        // it out: a car's block coordinates are a plot coordinate that never moves.
        tag.putInt(TAG_TRAIN_X, trainX());
        tag.putInt(TAG_TRAIN_Z, trainZ());
        // Which way it is running, and what it is standing on. Both are answers the client cannot
        // reach: direction needs two positions over time, and the footprint needs the sub-levels.
        tag.putDouble(TAG_HEAD_X, headX);
        tag.putDouble(TAG_HEAD_Z, headZ);
        tag.putByteArray(TAG_CARS, RouteMap.encodeCars(cars));
        tag.putInt(TAG_ZONE, zone);
        tag.putInt(TAG_ZONE_STATE, zoneState);
        tag.putInt(TAG_ROUTE_STATE, routeState);
        tag.putInt(TAG_ROUTE_BLOCK, routeBlock);
        tag.putInt(TAG_ROUTE_SECTIONS, routeSections);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        status = parseStatus(tag.getString(TAG_STATUS));
        role = tag.getInt(TAG_ROLE);
        roleLead = tag.getString(TAG_LEAD);
        label = tag.getString(TAG_LABEL);
        trainName = tag.getString(TAG_TRAIN_NAME);
        screenText = tag.getString(TAG_SCREEN_TEXT);
        screenScroll = tag.contains(TAG_SCREEN_SCROLL) ? tag.getInt(TAG_SCREEN_SCROLL)
                : DEFAULT_SCROLL;
        screenColor = tag.contains(TAG_SCREEN_COLOR) ? tag.getInt(TAG_SCREEN_COLOR)
                : DEFAULT_SCREEN_COLOR;
        carIndex = tag.getInt(TAG_CAR_INDEX);
        carCount = Math.max(1, tag.getInt(TAG_CAR_COUNT));
        cruiseKmh = tag.contains(TAG_CRUISE) ? Math.max(0, tag.getInt(TAG_CRUISE)) : 0;
        // <b>Only a packet that carries a picture may replace the one on the desk.</b> A tag written
        // before the first capture, or an update that omitted the bytes, used to blank the copy on
        // the client - which made the map disappear for a moment and come back on the next capture.
        // Keeping the old one instead is right: a picture cut around where the train was a second ago
        // is still a true picture of the railway, and better than nothing.
        byte[] incoming = tag.contains(TAG_MAP) ? tag.getByteArray(TAG_MAP) : RouteMap.EMPTY;
        if (incoming.length > 0) {
            mapData = incoming;
            stations = tag.contains(TAG_STATIONS)
                    ? RouteMap.readStations(
                            tag.getList(TAG_STATIONS, net.minecraft.nbt.Tag.TAG_COMPOUND))
                    : List.of();
        }
        mapCenter = tag.contains(TAG_MAP_X)
                ? new BlockPos(tag.getInt(TAG_MAP_X), worldPosition.getY(), tag.getInt(TAG_MAP_Z))
                : null;
        if (tag.contains(TAG_TRAIN_X)) {
            trainX = tag.getInt(TAG_TRAIN_X);
            trainZ = tag.getInt(TAG_TRAIN_Z);
        }
        headX = tag.getDouble(TAG_HEAD_X);
        headZ = tag.getDouble(TAG_HEAD_Z);
        zone = tag.getInt(TAG_ZONE);
        zoneState = tag.getInt(TAG_ZONE_STATE);
        routeState = tag.getInt(TAG_ROUTE_STATE);
        routeBlock = tag.getInt(TAG_ROUTE_BLOCK);
        routeSections = tag.getInt(TAG_ROUTE_SECTIONS);
        if (tag.contains(TAG_CARS) && tag.getByteArray(TAG_CARS).length > 0) {
            cars = RouteMap.decodeCars(tag.getByteArray(TAG_CARS));
        }
        sent = status;
        sentRole = role;
        sentLead = roleLead;
        sentLabel = label;
        sentCar = carIndex;
        sentCars = carCount;
        sentZone = zone;
        sentZoneState = zoneState;
        sentRouteState = routeState;
        sentRouteBlock = routeBlock;
        sentRouteSections = routeSections;
    }

    private static Status parseStatus(String key) {
        for (Status value : Status.values()) {
            if (value.key.equals(key)) {
                return value;
            }
        }
        return Status.NO_CAB;
    }

    /** Diagnostic string for the probe command. */
    public String describe() {
        Level level = getLevel();
        Map<BlockPos, BlockEntity> blocks = level == null ? Map.of() : SableBogeys.blocksOf(level, this);
        DriverCabBlockEntity cab = cab();
        return "atc state=" + stateName()
                + " cab=" + (cab == null ? "none" : cab.cabNumber())
                + " units=" + unitsOn(blocks)
                + " car=" + (blocks.isEmpty() ? "world" : blocks.size() + " blocks")
                + " auto=" + (autoRunning
                        ? pilot.mode() + "@" + Math.round(pilot.along()) + "/"
                        + Math.round(pilot.along() + pilot.remaining())
                        : "off(" + AUTO_STOP_KEYS[autoStop] + ")")
                + " route=" + (routeState == ROUTE_HELD ? "held:" + routeSections
                        : routeState == ROUTE_BLOCKED ? "blocked:S" + routeBlock
                        : "none")
                + " keep=" + (keepKey == null ? "off" : keptChunks.size() + "chunks");
    }

    private String stateName() {
        return status.key();
    }

    private static int unitsOn(Map<BlockPos, BlockEntity> blocks) {
        int count = 0;
        for (BlockEntity be : blocks.values()) {
            if (be instanceof AtcUnitBlockEntity && !be.isRemoved()) {
                count++;
            }
        }
        return count;
    }
}
