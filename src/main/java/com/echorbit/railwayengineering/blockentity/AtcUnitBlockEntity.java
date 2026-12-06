package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.logic.Consist;
import com.echorbit.railwayengineering.logic.GogglePanel;
import com.echorbit.railwayengineering.logic.SableBogeys;
import com.echorbit.railwayengineering.logic.rail.RouteMap;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.foundation.blockEntity.SmartBlockEntity;
import com.simibubi.create.foundation.blockEntity.behaviour.BlockEntityBehaviour;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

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

    private static final String TAG_STATUS = "atcStatus";
    private static final String TAG_ROLE = "atcRole";
    private static final String TAG_LEAD = "atcLead";
    private static final String TAG_LABEL = "atcLabel";
    private static final String TAG_CAR_INDEX = "atcCar";
    private static final String TAG_CAR_COUNT = "atcCars";
    private static final String TAG_MAP = "atcMap";
    private static final String TAG_STATIONS = "atcStations";

    /** How often the track picture is rebuilt, in ticks. Track does not move; five seconds is plenty. */
    private static final int MAP_PERIOD = 100;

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
        DUPLICATE("duplicate");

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

    /** Ticks until the picture is rebuilt. */
    private int mapTimer;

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

    private int checkTimer;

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

    /** Where the picture was taken from: the offsets in it are relative to this block. */
    public BlockPos mapOrigin() {
        return worldPosition;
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
            check(level);
            refreshMap();
        }
    }

    @Override
    public void tick() {
        super.tick();
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        if (++checkTimer >= CHECK_PERIOD) {
            checkTimer = 0;
            check(level);
        }
        if (++mapTimer >= MAP_PERIOD) {
            mapTimer = 0;
            refreshMap();
        }
    }

    /**
     * Rebuild the track picture if the track around this unit changed.
     *
     * <p>The comparison is the point: the walk itself is cheap, but pushing half a kilobyte of
     * segments to every watching client four times a minute when nothing has been built would be a
     * leak. Laying one piece of track already changes the picture, so no separate version is kept.
     */
    private void refreshMap() {
        byte[] next = RouteMap.capture(worldPosition);
        List<RouteMap.Station> nextStations = RouteMap.stations(worldPosition);
        if (java.util.Arrays.equals(next, mapData) && nextStations.equals(stations)) {
            return;
        }
        mapData = next;
        stations = nextStations;
        sendData();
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
        } else {
            next = Status.OK;
        }
        status = next;
        refreshRole(next, cab);
        if (next != sent || role != sentRole || !roleLead.equals(sentLead)
                || carIndex != sentCar || carCount != sentCars || !label.equals(sentLabel)) {
            sent = next;
            sentRole = role;
            sentLead = roleLead;
            sentLabel = label;
            sentCar = carIndex;
            sentCars = carCount;
            sendData();
        }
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
                String name = one.displayTrainName();
                cars.put(car, name.isEmpty() ? "?" : name);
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
        carIndex = index;
        carCount = count;
        shownSpeed = cab == null ? Double.NaN : cab.actualMps();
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
     * <p><b>A helper's unit refuses.</b> The rule is that a helper's unit is worked <i>by</i> the
     * lead, not that it can promote itself: a box on the second engine that could decide on its own
     * to take the train is a second driver, and two drivers disagreeing about whose orders are
     * current is exactly the failure the one-lead rule exists to prevent. Its crew walks up to the
     * lead, or the dispatcher addresses the lead's unit.
     *
     * <p><b>This unit never stores a claim of its own.</b> The claim lives on the locomotive's
     * desks, where the drive interlocks already read it; a second copy here could disagree with the
     * first, and then the panel and the box would report different trains. Pressing the unit is the
     * same act as pressing the key on the console, routed through the same checked path.
     *
     * @return a refusal key, or null when the authority moved
     */
    public String requestLead() {
        if (status != Status.OK) {
            return "create_railway_engineering.atc.refused.state";
        }
        DriverCabBlockEntity cab = cab();
        if (cab == null) {
            return "create_railway_engineering.atc.refused.noCab";
        }
        if (!cab.onLeadLocomotive() && cab.consistSize() > 1) {
            return "create_railway_engineering.atc.refused.helper";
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
        return true;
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
                mapData, stations, label, carIndex, carCount);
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
        tag.putInt(TAG_CAR_INDEX, carIndex);
        tag.putInt(TAG_CAR_COUNT, carCount);
        tag.putByteArray(TAG_MAP, mapData);
        tag.put(TAG_STATIONS, RouteMap.writeStations(stations));
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        status = parseStatus(tag.getString(TAG_STATUS));
        role = tag.getInt(TAG_ROLE);
        roleLead = tag.getString(TAG_LEAD);
        label = tag.getString(TAG_LABEL);
        carIndex = tag.getInt(TAG_CAR_INDEX);
        carCount = Math.max(1, tag.getInt(TAG_CAR_COUNT));
        mapData = tag.contains(TAG_MAP) ? tag.getByteArray(TAG_MAP) : RouteMap.EMPTY;
        stations = tag.contains(TAG_STATIONS)
                ? RouteMap.readStations(tag.getList(TAG_STATIONS, net.minecraft.nbt.Tag.TAG_COMPOUND))
                : List.of();
        sent = status;
        sentRole = role;
        sentLead = roleLead;
        sentLabel = label;
        sentCar = carIndex;
        sentCars = carCount;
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
                + " car=" + (blocks.isEmpty() ? "world" : blocks.size() + " blocks");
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
