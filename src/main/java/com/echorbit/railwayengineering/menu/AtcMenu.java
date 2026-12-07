package com.echorbit.railwayengineering.menu;

import com.echorbit.railwayengineering.blockentity.AtcUnitBlockEntity;
import com.echorbit.railwayengineering.client.AtcConsistCache;
import com.echorbit.railwayengineering.logic.rail.RouteFinder;
import com.echorbit.railwayengineering.logic.rail.RouteMap;
import com.echorbit.railwayengineering.logic.rail.StationPoint;
import com.echorbit.railwayengineering.logic.rail.TrackRoute;
import com.echorbit.railwayengineering.network.AtcCommandPayload;
import com.echorbit.railwayengineering.network.AtcMapPayload;
import com.echorbit.railwayengineering.network.AtcMarksPayload;
import com.echorbit.railwayengineering.network.AtcRoutePayload;
import com.echorbit.railwayengineering.registry.ModMenus;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * The ATC unit's window: the track around the train, and the places on it.
 *
 * <p><b>A window onto a moving train, not a photograph of one.</b> The picture is cut around the
 * train's position in the world, so it has to be re-cut as the train runs; the first copy arrives in
 * the packet that opens the window and every later one as a {@link AtcMapPayload} while the window
 * stays open. Where the picture was cut from travels with the picture, because the two are one fact:
 * an origin from one capture beside segments from another would draw the railway a few blocks off.
 *
 * <p><b>What moves lives in data slots.</b> The train's own position, the speed and the unit's role
 * change every tick, and they are tiny. The picture does not: it is half a kilobyte and it changes
 * when track is laid or when the train has covered a third of the radius. Two different clocks, two
 * different channels.
 *
 * <p><b>No inventory.</b> Nothing is put into an ATC unit. It is a machine that reads the railway,
 * not a container, and an empty slot list is the honest description of that.
 */
public class AtcMenu extends AbstractContainerMenu {

    /**
     * The largest the window grows to, in pixels.
     *
     * <p>A ceiling rather than a size: the screen picks the real one from the space it has, and the
     * map inside keeps its square. These values only bound how much of a large display the panel
     * takes - a map that filled a 4K screen would put the buttons half a metre from the picture.
     */
    public static final int WIDTH = 480;
    public static final int HEIGHT = 300;

    /** How many stations the destination list holds; more than a reader scrolls is noise. */
    public static final int PLACE_LIMIT = 64;

    /** Data slot indices. Read on both sides; written on the server once a tick. */
    public static final int DATA_TRAIN_X = 0;
    public static final int DATA_TRAIN_Z = 1;
    public static final int DATA_SPEED = 2;
    public static final int DATA_ROLE = 3;
    public static final int DATA_STATUS = 4;
    public static final int DATA_HEAD_X = 5;
    public static final int DATA_HEAD_Z = 6;
    public static final int DATA_AUTO_RUN = 7;
    public static final int DATA_AUTO_MODE = 8;
    public static final int DATA_AUTO_STOP = 9;
    public static final int DATA_AUTO_REMAIN = 10;
    public static final int DATA_AUTO_TARGET = 11;
    public static final int DATA_ROUTE_STATE = 12;
    public static final int DATA_ROUTE_BLOCK = 13;
    public static final int DATA_ROUTE_SECTIONS = 14;
    public static final int DATA_KEEP = 15;
    public static final int DATA_OFFSET = 16;

    /** The automatic ceiling this unit holds, km/h; the panel shows it and the driver sets it. */
    public static final int DATA_CRUISE = 17;

    /** Why the train is being held, as an {@code AutoPilot.Hold} ordinal; 0 when it is not. */
    public static final int DATA_HOLD = 18;
    public static final int DATA_COUNT = 19;

    /** Scale of the heading slots: a unit vector, to three places. */
    private static final int HEADING_FIXED = 1000;

    private final BlockPos pos;

    /** Server side only; null on the client, which has no block entity to ask. */
    private final AtcUnitBlockEntity unit;

    /** Ticks until the consist list is sent again; see {@link #broadcastChanges}. */
    private int consistTimer;

    /** Server side only, for reporting a refusal and for sending the picture as it is re-cut. */
    private final Player owner;

    private final SimpleContainerData data = new SimpleContainerData(DATA_COUNT);

    /**
     * The picture and the places on it.
     *
     * <p>Mutable, unlike the rest of a menu's cargo: the picture is replaced under the reader as the
     * train moves, and a window that only ever saw the railway as it was at the moment it opened
     * would be a photograph of where the train used to be.
     */
    private byte[] map;
    private List<RouteMap.Station> stations;

    /** The consist's footprint, one segment per car; replaced with the picture it belongs to. */
    private List<RouteMap.Car> cars;

    /**
     * The point machines and block sections the picture can state, in the order it wrote them.
     *
     * <p>Positions travel with the picture and states do not: the states are replaced several times
     * a second by {@link #acceptAspects}, and a mark whose state is missing keeps the one the
     * picture carried, which is what the window draws for the first frames after it opens.
     */
    private List<RouteMap.TrackMark> marks;

    /** One state per mark, in that order; empty until the first refresh arrives. */
    private byte[] aspects = new byte[0];

    /** Server side only: ticks until the states are compared again. */
    private int marksTimer;

    /** The last states sent to this reader, so an unchanged set costs nothing. */
    private byte[] sentAspects = new byte[0];

    /** Where the picture's offsets are measured from, in world blocks. */
    private int originX;
    private int originZ;

    /** Which capture this menu holds; the server's number is compared against it to decide to send. */
    private int mapEpoch = -1;

    private final String label;

    /** The train's own name, or its number until a player gives one; the title row edits this. */
    private final String trainName;

    /** What the glass shows; empty means the consist's strip. */
    private final String screenText;

    /** One pass of the glass in milliseconds; 0 holds it still. */
    private final int screenScroll;

    /** Glyph colour on the glass, ARGB. */
    private final int screenColor;
    private final int carIndex;
    private final int carCount;

    /**
     * Every named station on the level, nearest first, and the plan to the one selected.
     *
     * <p>The list is the network, not the picture: a destination three thousand blocks away is
     * exactly the destination a timetable exists for, and a list of stations inside the captured
     * radius could only ever offer the ones the train could already see.
     */
    private final List<RouteFinder.Place> places;

    private TrackRoute route;

    /**
     * Every way to the goal the server offered, best first, and which of them is in force.
     *
     * <p><b>The list is the server's answer to one question.</b> It arrives with the plan and is not
     * rebuilt here, so an index in it names a way that existed when the answer was made. The chosen
     * one is what the window draws and what the unit drives; the others are on the panel so that a
     * driver can see, before setting off, that there was a shorter way in through the other throat.
     */
    private List<TrackRoute> ways = List.of();

    /** Index into {@link #ways} of the plan in force; 0 when nothing has been planned. */
    private int chosen;

    /** The name the current plan runs to; empty when there is none. */
    private String goal = "";

    public AtcMenu(int id, Inventory inventory, BlockPos pos, AtcUnitBlockEntity unit,
                   byte[] map, List<RouteMap.Station> stations, List<RouteMap.Car> cars,
                   byte[] markBytes,
                   int originX, int originZ, String label, String trainName, String screenText,
                   int screenScroll, int screenColor, int carIndex,
                   int carCount, TrackRoute route, List<RouteFinder.Place> places,
                   List<TrackRoute> ways) {
        super(ModMenus.ATC.get(), id);
        this.pos = pos;
        this.unit = unit;
        this.owner = inventory.player;
        this.map = map == null ? RouteMap.EMPTY : map;
        this.stations = stations == null ? List.of() : stations;
        this.cars = cars == null ? List.of() : cars;
        this.marks = RouteMap.decodeMarks(markBytes);
        this.originX = originX;
        this.originZ = originZ;
        this.label = label == null ? "" : label;
        this.trainName = trainName == null ? "" : trainName;
        this.screenText = screenText == null ? "" : screenText;
        this.screenScroll = screenScroll;
        this.screenColor = screenColor;
        this.carIndex = carIndex;
        this.carCount = Math.max(1, carCount);
        this.route = route == null ? TrackRoute.NONE : route;
        this.ways = ways == null ? List.of() : ways;
        // The window opens on the way the train is actually going to take, not on the first of the
        // list: a reopened window showing the plan marked "1" while the unit is driving the second
        // one is the sort of disagreement a dispatcher only notices after the train has gone.
        int chosenAt = this.ways.indexOf(this.route);
        this.chosen = chosenAt < 0 ? 0 : chosenAt;
        this.places = places == null ? List.of() : places;
        addDataSlots(data);
        if (unit != null) {
            // Seed the slots so the first frame is already right: the window is drawn before the
            // first broadcast, and a frame with a dot at (0, 0) reads as a bug.
            mapEpoch = unit.mapEpoch();
            data.set(DATA_TRAIN_X, unit.trainX());
            data.set(DATA_TRAIN_Z, unit.trainZ());
            data.set(DATA_SPEED, (int) Math.round(unit.speedMps() * 100.0));
            data.set(DATA_ROLE, unit.roleIndex());
            data.set(DATA_STATUS, unit.statusIndex());
            data.set(DATA_HEAD_X, Math.round(unit.headingX() * HEADING_FIXED));
            data.set(DATA_HEAD_Z, Math.round(unit.headingZ() * HEADING_FIXED));
            data.set(DATA_AUTO_RUN, unit.autoRunning() ? 1 : 0);
            data.set(DATA_AUTO_MODE, unit.autoModeIndex());
            data.set(DATA_HOLD, unit.autoHoldIndex());
            data.set(DATA_AUTO_STOP, unit.autoStopIndex());
            data.set(DATA_AUTO_REMAIN, unit.autoRemainTenths());
            data.set(DATA_AUTO_TARGET, unit.autoTargetTenths());
            data.set(DATA_ROUTE_STATE, unit.routeStateIndex());
            data.set(DATA_ROUTE_BLOCK, unit.routeBlockSection());
            data.set(DATA_ROUTE_SECTIONS, unit.routeSectionCount());
            data.set(DATA_KEEP, unit.keptChunkCount());
            data.set(DATA_CRUISE, unit.cruiseKmh());
            data.set(DATA_OFFSET, unit.offsetTenths());
        }
    }

    /** Rebuild on the client from the open packet. Keep the order in step with the writer. */
    public static AtcMenu fromNetwork(int id, Inventory inventory, RegistryFriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        byte[] map = buf.readByteArray();
        byte[] stationBytes = buf.readByteArray();
        byte[] carBytes = buf.readByteArray();
        byte[] markBytes = buf.readByteArray();
        int originX = buf.readVarInt();
        int originZ = buf.readVarInt();
        String label = buf.readUtf();
        String trainName = buf.readUtf();
        String screenText = buf.readUtf();
        int screenScroll = buf.readVarInt();
        int screenColor = buf.readVarInt();
        int carIndex = buf.readVarInt();
        int carCount = buf.readVarInt();
        byte[] routeBytes = buf.readByteArray();
        int wayCount = buf.readVarInt();
        List<TrackRoute> ways = new ArrayList<>();
        if (wayCount >= 0 && wayCount <= 16) {
            for (int i = 0; i < wayCount; i++) {
                ways.add(TrackRoute.decode(buf.readByteArray(), originX, originZ));
            }
        }
        List<RouteFinder.Place> places = RouteFinder.readPlaces(buf, originX, originZ);
        return new AtcMenu(id, inventory, pos, null, map,
                RouteMap.decodeStations(stationBytes), RouteMap.decodeCars(carBytes), markBytes,
                originX, originZ, label, trainName, screenText, screenScroll, screenColor,
                carIndex, carCount, TrackRoute.decode(routeBytes, originX, originZ), places,
                ways);
    }

    public BlockPos pos() {
        return pos;
    }

    public byte[] map() {
        return map;
    }

    public List<RouteMap.Station> stations() {
        return stations;
    }

    /** The consist's footprint, in offsets from the train's centre; one segment per car. */
    public List<RouteMap.Car> cars() {
        return cars;
    }

    /** The marks the picture carries: point machines, then block sections. */
    public List<RouteMap.TrackMark> marks() {
        return marks;
    }

    /** The state of mark {@code index}, or the one the picture carried when none has arrived. */
    public int aspect(int index) {
        if (index < 0 || index >= marks.size()) {
            return 0;
        }
        if (index >= aspects.length) {
            return marks.get(index).state();
        }
        return aspects[index] & 0xFF;
    }

    /**
     * Take a refreshed set of states.
     *
     * <p>Dropped rather than truncated when the length does not match: the picture may have been
     * replaced between the two packets, and painting a state onto a different switch is worse than
     * showing the previous one for another fifth of a second.
     */
    public void acceptAspects(byte[] next) {
        if (next == null || next.length != marks.size()) {
            return;
        }
        this.aspects = next;
    }

    /** Every named station on the level, nearest first. */
    public List<RouteFinder.Place> places() {
        return places;
    }

    /** The plan being shown, or {@link TrackRoute#NONE}. */
    public TrackRoute route() {
        return route;
    }

    /** Every way the server offered for this goal, best first; empty when nothing is planned. */
    public List<TrackRoute> ways() {
        return ways;
    }

    /** Which of {@link #ways} is in force; 0 when nothing has been planned. */
    public int chosen() {
        return chosen;
    }

    /** The station the window is asking about, whether or not there is a way to it. */
    public String goal() {
        return goal;
    }

    /** Direction of travel, east component, as a unit vector; 0 while unknown. */
    public float headingX() {
        return data.get(DATA_HEAD_X) / (float) HEADING_FIXED;
    }

    /** Direction of travel, south component, as a unit vector; 0 while unknown. */
    public float headingZ() {
        return data.get(DATA_HEAD_Z) / (float) HEADING_FIXED;
    }

    public String label() {
        return label;
    }

    /** The train's own name, or its number; what the title row shows and lets a player change. */
    public String trainName() {
        return trainName;
    }

    /** What the glass shows; empty means the consist's strip. */
    public String screenText() {
        return screenText;
    }

    /** One pass of the glass in milliseconds; 0 holds it still. */
    public int screenScroll() {
        return screenScroll;
    }

    /** Glyph colour on the glass, ARGB. */
    public int screenColor() {
        return screenColor;
    }

    public int carIndex() {
        return carIndex;
    }

    public int carCount() {
        return carCount;
    }

    /** Where the picture's offsets are measured from: the train's position when it was cut. */
    public int originX() {
        return originX;
    }

    public int originZ() {
        return originZ;
    }

    /** Where the train is now, in world blocks, which is not where its picture was cut when it moves. */
    public int trainX() {
        return data.get(DATA_TRAIN_X);
    }

    public int trainZ() {
        return data.get(DATA_TRAIN_Z);
    }

    /** Measured speed, blocks per second. */
    public double speedMps() {
        return data.get(DATA_SPEED) / 100.0;
    }

    public int role() {
        return data.get(DATA_ROLE);
    }

    public int status() {
        return data.get(DATA_STATUS);
    }

    /** Whether the automatic side is working the handles right now. */
    public boolean autoRunning() {
        return data.get(DATA_AUTO_RUN) != 0;
    }

    /** What the controller is doing, or the verdict it stopped on; see the window's strings. */
    public int autoMode() {
        return data.get(DATA_AUTO_MODE);
    }

    /** Why the last run ended that the controller did not decide itself; 0 when it decided. */
    public int autoStop() {
        return data.get(DATA_AUTO_STOP);
    }

    /** Distance left on the plan, in tenths of a block. */
    public int autoRemainTenths() {
        return data.get(DATA_AUTO_REMAIN);
    }

    /** Speed being asked for, in tenths of a block per second. */
    public int autoTargetTenths() {
        return data.get(DATA_AUTO_TARGET);
    }

    /** Why the train is held, as an {@code AutoPilot.Hold} ordinal; 0 when it is not held. */
    public int autoHold() {
        return data.get(DATA_HOLD);
    }

    /** Whether the plan is this train's to run: 0 none offered, 1 held, 2 refused. */
    public int routeState() {
        return data.get(DATA_ROUTE_STATE);
    }

    /** The block that stood in the way of the last offer, or 0. */
    public int routeBlock() {
        return data.get(DATA_ROUTE_BLOCK);
    }

    /** How many blocks the held route covers. */
    public int routeSections() {
        return data.get(DATA_ROUTE_SECTIONS);
    }

    /** How many world chunks the unit is keeping loaded; 0 when it is keeping none. */
    public int keptChunks() {
        return data.get(DATA_KEEP);
    }

    /** How far the train stands off its plan, in tenths of a block; 0 while not running. */
    public int offsetTenths() {
        return data.get(DATA_OFFSET);
    }

    /** The automatic speed ceiling this unit holds, in km/h. */
    public int cruiseKmh() {
        return data.get(DATA_CRUISE);
    }

    /**
     * Take a newly cut picture.
     *
     * <p>The origin moves with it, and that is the whole point: the picture is a window that slides
     * along the railway with the train, so what arrives is "the same railway, measured from
     * somewhere else". The screen keeps its own camera in world coordinates, which is what lets the
     * picture be replaced under a reader who has panned away without the view jumping.
     */
    public void acceptMap(byte[] next, List<RouteMap.Station> nextStations,
                          List<RouteMap.Car> nextCars, List<RouteMap.TrackMark> nextMarks,
                          int ox, int oz) {
        this.map = next == null ? RouteMap.EMPTY : next;
        this.stations = nextStations == null ? List.of() : nextStations;
        this.cars = nextCars == null ? List.of() : nextCars;
        // A new picture is a new set of marks; states cut against the old one are not this one's.
        this.marks = nextMarks == null ? List.of() : nextMarks;
        this.aspects = new byte[0];
        this.originX = ox;
        this.originZ = oz;
        this.mapEpoch++;
    }

    /**
     * Carry out a button pressed on the window.
     *
     * <p>Server side only: on the client {@code unit} is null and there is nothing to command. A
     * refusal is spoken into the chat line rather than only changing a data slot, because a slot
     * updates up to ten ticks later and "why will it not take the train" needs an answer at once.
     */
    public void command(Player player, int action) {
        if (unit == null) {
            return;
        }
        String refusal = switch (action) {
            case AtcCommandPayload.TAKE_LEAD -> unit.requestLead(player);
            case AtcCommandPayload.TOGGLE_AUTO -> unit.toggleAuto();
            default -> null;
        };
        if (refusal != null && !refusal.isEmpty()) {
            player.displayClientMessage(
                    Component.translatable(refusal).withStyle(ChatFormatting.YELLOW), false);
        }
    }

    /**
     * Set this unit's automatic ceiling from the panel's scale, km/h.
     *
     * <p>Server side only, and separate from {@link #command} because it carries a number: the
     * gesture on the scale is already the value, so there is nothing left for the server to decide -
     * only to clamp, which the unit does. The readout is spoken back because the panel's own copy
     * updates on the next slot refresh, up to ten ticks later, and a handle that was dragged and
     * then clamped would otherwise sit on the wrong number for that half second.
     */
    public void setCruise(Player player, int kmh) {
        if (unit == null) {
            return;
        }
        int applied = unit.setCruiseKmh(kmh);
        player.displayClientMessage(
                Component.translatable("create_railway_engineering.atc.cruise.set", applied), true);
    }

    /**
     * Plan a route to a station named in the window; an empty name clears the one there is.
     *
     * <p><b>The server answers, the window draws.</b> The plan needs the track graph, so it is made
     * here and pushed back as a polyline; the window never asks "is there a way" and then "where is
     * it", because between those two questions the world can change and the answer to the second
     * would belong to a plan the first never saw.
     *
     * <p>A refusal is spoken into the chat line as well as shown on the panel: "no such station" is
     * a typo, and a reader looking at a map with nothing new on it needs the reason where they are
     * already reading.
     */
    /**
     * Rename the train from this window.
     *
     * <p>The unit does the work because it is the thing that knows the consist; the menu's part is
     * to check that the player has this window open - which {@code fromNetwork} already guarantees
     * by only existing for the opening player - and to say why a refusal came back. A refusal is not
     * an error: it is the console's lock speaking, and the player needs to read it.
     */
    public void renameTrain(Player player, String name) {
        if (unit == null) {
            return;
        }
        String refusal = unit.renameTrain(name, player);
        if (refusal != null && !refusal.isEmpty()) {
            player.displayClientMessage(
                    Component.translatable(refusal).withStyle(ChatFormatting.YELLOW), true);
        }
    }

    /**
     * Switch one of the train's engines in or out, from this window.
     *
     * <p>The index is resolved against a list rebuilt on the spot rather than against whatever the
     * client was looking at. A window left open while the train was shunted would otherwise switch
     * out whichever engine now happens to sit at that position in a list the player never saw.
     */
    public void setTractionCut(Player player, int index, boolean cut) {
        if (unit == null) {
            return;
        }
        String refusal = unit.setTractionCut(index, cut, player);
        if (refusal != null && !refusal.isEmpty()) {
            player.displayClientMessage(
                    Component.translatable(refusal).withStyle(ChatFormatting.YELLOW), true);
        }
    }

    /**
     * Cut one of the train's locomotives out of the train pipe, from this window.
     *
     * <p>The same index discipline as the traction switch: resolved by the unit against a list it
     * rebuilds, so a stale window cuts nothing rather than cutting the wrong car.
     */
    public void setBrakeCut(Player player, int index, boolean cut) {
        if (unit == null) {
            return;
        }
        String refusal = unit.setBrakeCut(index, cut, player);
        if (refusal != null && !refusal.isEmpty()) {
            player.displayClientMessage(
                    Component.translatable(refusal).withStyle(ChatFormatting.YELLOW), true);
        }
    }

    /** Cut the train at one of its joints; see {@code AtcUnitBlockEntity#uncouple}. */
    public void uncouple(Player player, int seam) {
        if (unit == null) {
            return;
        }
        String refusal = unit.uncouple(seam, player);
        if (refusal != null && !refusal.isEmpty()) {
            player.displayClientMessage(
                    Component.translatable(refusal).withStyle(ChatFormatting.YELLOW), true);
        }
    }

    /** The train's engines, as the window was last told. Empty until the first list arrives. */
    public AtcConsistCache.State consist() {
        return AtcConsistCache.get(pos());
    }

    /**
     * Apply the glass settings from this window.
     *
     * <p>The unit clamps and stores; the menu only passes the ask along after checking that the
     * player has this window open, which {@code fromNetwork} already guarantees by only existing for
     * the opening player.
     */
    public void configureScreen(String text, int scroll, int color) {
        if (unit == null) {
            return;
        }
        unit.configureScreen(text, scroll, color);
    }

    /**
     * Ask the unit for a picture of a different reach, as the window's zoom needs.
     *
     * <p>Routed through the menu so the request can only be made by a player who has this unit open,
     * exactly like the glass settings: the window is the writer, and the position it names is checked
     * against the menu's own.
     */
    public void setMapRadius(int radius) {
        if (unit == null) {
            return;
        }
        unit.setMapRadius(radius);
    }

    public void plan(Player player, String name) {
        if (unit == null) {
            return;
        }
        String asked = StationPoint.clean(name);
        if (asked.isEmpty()) {
            ways = List.of();
            chosen = 0;
            route = TrackRoute.NONE;
            goal = "";
            send(player, "", List.of());
            return;
        }
        List<TrackRoute> offered = unit.planRoutes(asked);
        ways = offered;
        chosen = 0;
        route = offered.isEmpty() ? TrackRoute.NONE : offered.get(0);
        goal = asked;
        send(player, asked, offered);
        if (route.refused() && route.failure() != null) {
            player.displayClientMessage(Component.translatable(route.failure(), asked)
                    .withStyle(ChatFormatting.YELLOW), false);
        }
    }

    /**
     * Take another of the ways on offer, from this window.
     *
     * <p>The index is resolved by the unit against the list it still holds, so a stale click on a
     * list this window drew a minute ago changes nothing rather than selecting a plan that no longer
     * exists. The window is answered with the same list it had, with its chosen index moved - and
     * with the line redrawn, which is the only way a reader can tell the click was taken.
     */
    public void pick(Player player, int index) {
        // Zero is a choice, not a null: the first way is the plan in force when the list arrives, and
        // a driver who looked at the second and went back to the first has still chosen. Refusing it
        // here left that press unanswered while the window showed the second way's line.
        if (unit == null || index < 0 || index >= ways.size()) {
            return;
        }
        TrackRoute picked = unit.chooseRoute(index);
        if (picked == route) {
            return;
        }
        chosen = index;
        route = picked;
        send(player, goal, ways);
    }

    /** Hand the ways to the window that asked for them, and to nobody else. */
    private void send(Player player, String goal, List<TrackRoute> routes) {
        if (!(player instanceof ServerPlayer server)) {
            return;
        }
        BlockPos origin = unit.mapOrigin();
        PacketDistributor.sendToPlayer(server,
                AtcRoutePayload.of(pos, origin.getX(), origin.getZ(), goal, chosen, routes));
    }

    /**
     * Take a plan that arrived from the server.
     *
     * <p>The name travels with it even when the plan was refused: "no station called X" is only an
     * answer if it can say what X was, and the window has no other way to know which row the refusal
     * belongs to.
     */
    public void acceptRoutes(List<TrackRoute> offered, String asked, int chosenAt) {
        ways = offered == null ? List.of() : offered;
        // <b>The chosen index travels with the list.</b> It used to be inferred by resetting to
        // zero, which was right for a fresh plan and wrong for every switch between ways: the server
        // moved the plan and answered with the same list, and the window put itself back on the
        // first way - so a reader's press looked ignored while the train followed the other line.
        chosen = chosenAt < 0 || chosenAt >= ways.size() ? 0 : chosenAt;
        route = ways.isEmpty() ? TrackRoute.NONE : ways.get(chosen);
        goal = asked == null ? "" : asked;
    }

    @Override
    public void broadcastChanges() {
        if (unit != null) {
            // The train can be shunted while the window is open, and nothing announces it: a
            // coupling is a physics constraint rather than a block change, so there is no event to
            // hang the refresh on. Twice a second rather than once, because the list carries a load
            // column and a gauge updated a second late reads as a gauge that does not work; the walk
            // behind it is cached per tick, so the cost is a hash lookup per car.
            if (consistTimer++ % 10 == 0) {
                unit.sendConsist();
            }
            // Only the moving parts go in slots; the picture travels on its own clock, below.
            data.set(DATA_TRAIN_X, unit.trainX());
            data.set(DATA_TRAIN_Z, unit.trainZ());
            data.set(DATA_SPEED, (int) Math.round(unit.speedMps() * 100.0));
            data.set(DATA_ROLE, unit.roleIndex());
            data.set(DATA_STATUS, unit.statusIndex());
            data.set(DATA_HEAD_X, Math.round(unit.headingX() * HEADING_FIXED));
            data.set(DATA_HEAD_Z, Math.round(unit.headingZ() * HEADING_FIXED));
            data.set(DATA_AUTO_RUN, unit.autoRunning() ? 1 : 0);
            data.set(DATA_AUTO_MODE, unit.autoModeIndex());
            data.set(DATA_HOLD, unit.autoHoldIndex());
            data.set(DATA_AUTO_STOP, unit.autoStopIndex());
            data.set(DATA_AUTO_REMAIN, unit.autoRemainTenths());
            data.set(DATA_AUTO_TARGET, unit.autoTargetTenths());
            data.set(DATA_ROUTE_STATE, unit.routeStateIndex());
            data.set(DATA_ROUTE_BLOCK, unit.routeBlockSection());
            data.set(DATA_ROUTE_SECTIONS, unit.routeSectionCount());
            data.set(DATA_KEEP, unit.keptChunkCount());
            data.set(DATA_CRUISE, unit.cruiseKmh());
            if (unit.mapEpoch() != mapEpoch && owner instanceof ServerPlayer server) {
                // A new capture: the railway has moved under the window, or new track was laid near
                // it. Sent only to this player, and only while their window is open, because the
                // picture is worth nothing to someone who is not looking at it.
                mapEpoch = unit.mapEpoch();
                PacketDistributor.sendToPlayer(server, new AtcMapPayload(pos,
                        unit.mapOrigin().getX(), unit.mapOrigin().getZ(),
                        unit.mapBytes(), RouteMap.encodeStations(unit.stationList()),
                        RouteMap.encodeCars(unit.carList()),
                        RouteMap.encodeMarks(unit.markList())));
            }
            // The states on their own clock: five times a second, and only when they differ. A
            // switch thrown by a route or a section taken by a train is worth seeing at once, and
            // twenty bytes five times a second is nothing next to a picture.
            if (marksTimer++ % 4 == 0 && owner instanceof ServerPlayer reader) {
                byte[] next = unit.markAspects();
                if (!java.util.Arrays.equals(next, sentAspects)) {
                    sentAspects = next;
                    PacketDistributor.sendToPlayer(reader, new AtcMarksPayload(pos, next));
                }
            }
        }
        super.broadcastChanges();
    }

    @Override
    public boolean stillValid(Player player) {
        // Yes, unconditionally. The unit lives on a car that may be a thousand blocks from where the
        // window opened, in a sub-level whose coordinates the world does not share; a distance
        // check here would close the window the moment the train moved.
        return true;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }
}
