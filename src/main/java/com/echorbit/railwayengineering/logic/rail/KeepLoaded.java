package com.echorbit.railwayengineering.logic.rail;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.mojang.serialization.Codec;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

/**
 * Keeps a running train in memory when no player is anywhere near it.
 *
 * <p><b>Two things have to stay loaded, not one.</b> A train is a Sable sub-level: its blocks -
 * bogeys, console, gearbox, this unit - live in a plot that Sable registers into the parent level's
 * chunk map. The railway under it is ordinary world chunks. Unload either and the train stops: the
 * sub-level stops ticking with its blocks, and the world sides stops ticking with the rails the
 * bogeys look for. So a run that is meant to continue out of sight takes a ticket of each kind:
 * <ul>
 *   <li>a <b>sub-level ticket</b> per car ({@code addForceLoadTicket}), which Sable keeps in its own
 *       saved data and re-applies at level load - the reason a train can still be there after a
 *       restart;</li>
 *   <li>a <b>world region ticket</b> per chunk the consist stands on, renewed as it moves.</li>
 * </ul>
 *
 * <p><b>Why not one ticket around the train.</b> A region ticket's radius is square and its reach
 * is fixed, so a single ticket sized for a five-car train loads a square three times the area the
 * train needs, and one sized for a single car leaves the last cars in unloaded chunks. The tickets
 * are therefore placed chunk by chunk over the footprint, and only over it.
 *
 * <p><b>Removal is by key, not by car.</b> A car that is uncoupled, rebuilt or replaced by a
 * blueprint arrives as a new sub-level with a new id, so a ticket remembered by id would be left
 * behind on a sub-level nobody owns. Every ticket this class places carries the key of the unit
 * that wanted it, and {@link #releaseCars} sweeps by that key across every sub-level in the level -
 * which cleans up after a car that changed identity while the run was going.
 *
 * <p>All Sable access is reflection, in the same spirit as {@code SableBogeys}: without Sable the
 * mod loads and the world tickets still work, there is simply no sub-level to hold.
 */
public final class KeepLoaded {

    /**
     * Ticket level worth one chunk of block ticking at its centre and a full three-by-three around
     * it.
     *
     * <p>Block ticking is what the railway needs: rails, point machines and block sections are block
     * entities, and Sable's own test for "may this sub-level move" asks for exactly that level. Entity
     * ticking - one level deeper, five-by-five per ticket - would be asked for by nobody and paid for
     * by every chunk of a long train.
     */
    private static final int WORLD_RADIUS = 1;

    /** The world-side tickets this mod places, named so they are recognisable in a ticket dump. */
    private static final TicketType<ChunkPos> WORLD = TicketType.create(
            CreateRailwayEngineering.MODID + ":atc", Comparator.comparingLong(ChunkPos::toLong));

    private static final String TICKET_NAME = "atc_keep_alive";

    private static boolean resolved;
    private static boolean available;
    private static Method getContainer;
    private static Method getSubLevel;
    private static Method addTicket;
    private static Method removeTicket;
    private static Method collectTickets;
    private static Method ticketTypeOf;
    private static Method ticketKeyOf;
    private static Object ticketType;
    private static String lastError = "";

    private KeepLoaded() {
    }

    /**
     * Resolve Sable and register this mod's ticket type, once, at mod construction.
     *
     * <p><b>Before any level loads.</b> Sable reads its saved tickets while a level is being created
     * and looks each one's type up by name; a type registered later than that is not found, the
     * ticket is dropped with an error, and a train that was kept alive across a restart quietly is
     * not. The mod constructor is the only place early enough.
     */
    public static void init() {
        resolve();
    }

    public static boolean available() {
        resolve();
        return available;
    }

    public static String lastError() {
        resolve();
        return lastError;
    }

    /** The key a unit holds its tickets under: its own position, which no car move can change. */
    public static String keyFor(net.minecraft.core.BlockPos pos) {
        return CreateRailwayEngineering.MODID + ":" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    // ---------------------------------------------------------------- sub-level side

    /**
     * Ask Sable to keep every one of these cars loaded.
     *
     * <p>Idempotent: a car that already holds this key's ticket is left alone by Sable's own set, so
     * this may be called on every renewal without growing anything.
     */
    public static void holdCars(ServerLevel level, String key, Set<UUID> cars) {
        resolve();
        if (!available || cars.isEmpty()) {
            return;
        }
        try {
            Object container = getContainer.invoke(null, level);
            if (container == null) {
                return;
            }
            for (UUID car : cars) {
                Object sub = getSubLevel.invoke(container, car);
                if (sub == null) {
                    // Not in the container: the car is being rebuilt this tick, or it has been
                    // removed. The next renewal asks again.
                    continue;
                }
                addTicket.invoke(container, sub, ticketType, key);
            }
        } catch (Throwable t) {
            fail(t);
        }
    }

    /**
     * Drop every ticket this mod placed under that key, on whatever car now carries it.
     *
     * <p><b>Swept by key across the whole level, not by the cars in hand.</b> The cars in hand are
     * the ones the train has now; the tickets may sit on cars it had a minute ago, before a coupling
     * broke or a blueprint was pasted over one of them. Those would otherwise keep a car loaded
     * forever, with nothing left to release them.
     */
    public static void releaseCars(ServerLevel level, String key) {
        resolve();
        if (!available) {
            return;
        }
        try {
            Object container = getContainer.invoke(null, level);
            if (container == null) {
                return;
            }
            Object raw = collectTickets.invoke(container);
            if (!(raw instanceof Map<?, ?> all)) {
                return;
            }
            List<Object[]> stale = new ArrayList<>();
            for (Map.Entry<?, ?> entry : all.entrySet()) {
                if (!(entry.getValue() instanceof Set<?> tickets)) {
                    continue;
                }
                for (Object ticket : new ArrayList<>(tickets)) {
                    if (ticketTypeOf.invoke(ticket) != ticketType) {
                        continue;
                    }
                    Object held = ticketKeyOf.invoke(ticket);
                    if (key.equals(held)) {
                        stale.add(new Object[]{entry.getKey(), held});
                    }
                }
            }
            for (Object[] pair : stale) {
                removeTicket.invoke(container, pair[0], ticketType, pair[1]);
            }
        } catch (Throwable t) {
            fail(t);
        }
    }

    // ---------------------------------------------------------------- world side

    /**
     * Make the world chunks in {@code wanted} loaded and the ones no longer wanted unloaded.
     *
     * <p><b>A diff, not a re-placement.</b> A train at speed leaves a chunk every second or so, and
     * every ticket placement and removal is a write into the distance manager. Remaking the whole
     * set each time would move dozens of tickets a second to arrive at the set that was there a
     * moment ago.
     */
    public static void cover(ServerLevel level, LongOpenHashSet held, LongOpenHashSet wanted) {
        for (long packed : wanted) {
            if (held.add(packed)) {
                ChunkPos chunk = new ChunkPos(packed);
                level.getChunkSource().addRegionTicket(WORLD, chunk, WORLD_RADIUS, chunk);
            }
        }
        LongIterator it = held.iterator();
        while (it.hasNext()) {
            long packed = it.nextLong();
            if (!wanted.contains(packed)) {
                ChunkPos chunk = new ChunkPos(packed);
                level.getChunkSource().removeRegionTicket(WORLD, chunk, WORLD_RADIUS, chunk);
                it.remove();
            }
        }
    }

    /** Hand back every world chunk still held. */
    public static void releaseWorld(ServerLevel level, LongOpenHashSet held) {
        LongIterator it = held.iterator();
        while (it.hasNext()) {
            ChunkPos chunk = new ChunkPos(it.nextLong());
            level.getChunkSource().removeRegionTicket(WORLD, chunk, WORLD_RADIUS, chunk);
        }
        held.clear();
    }

    // ---------------------------------------------------------------- binding

    private static synchronized void resolve() {
        if (resolved) {
            return;
        }
        resolved = true;
        try {
            Class<?> containerClass = Class.forName("dev.ryanhcode.sable.api.sublevel.SubLevelContainer");
            Class<?> serverClass = Class.forName(
                    "dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer");
            Class<?> subLevelClass = Class.forName("dev.ryanhcode.sable.sublevel.ServerSubLevel");
            Class<?> typeClass = Class.forName(
                    "dev.ryanhcode.sable.api.sublevel.ticket.SubLevelLoadingTicketType");
            Class<?> ticketClass = Class.forName(
                    "dev.ryanhcode.sable.api.sublevel.ticket.SubLevelLoadingTicket");
            getContainer = containerClass.getMethod("getContainer", Level.class);
            getSubLevel = containerClass.getMethod("getSubLevel", UUID.class);
            Method create = typeClass.getMethod("create", ResourceLocation.class, Codec.class);
            ticketType = create.invoke(null,
                    ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, TICKET_NAME),
                    Codec.STRING);
            addTicket = serverClass.getMethod("addForceLoadTicket", subLevelClass, typeClass,
                    Object.class);
            removeTicket = serverClass.getMethod("removeForceLoadTicket", subLevelClass, typeClass,
                    Object.class);
            collectTickets = serverClass.getMethod("collectForceLoadTickets");
            ticketTypeOf = ticketClass.getMethod("type");
            ticketKeyOf = ticketClass.getMethod("key");
            available = true;
        } catch (Throwable t) {
            available = false;
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
            // Debug rather than warn: without Sable there are no trains at all, and this mod loads
            // and works for every device that does not need one.
            CreateRailwayEngineering.LOGGER.debug(
                    "Sable sub-level tickets unavailable ({})", lastError);
        }
    }

    private static void fail(Throwable t) {
        lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
    }
}
