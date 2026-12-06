package com.echorbit.railwayengineering.menu;

import com.echorbit.railwayengineering.blockentity.AtcUnitBlockEntity;
import com.echorbit.railwayengineering.logic.rail.RouteMap;
import com.echorbit.railwayengineering.registry.ModMenus;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;

/**
 * The ATC unit's window: the track around the train, and the places on it.
 *
 * <p><b>What the server sends and what the menu keeps.</b> The track picture and the station list
 * arrive once, in the packet that opens the window: they are half a kilobyte and change only when
 * track is built, so re-sending them every tick would be waste. What does move is the train, and
 * that travels in four ordinary data slots - where the picture was taken from, and where the train
 * is now - so the dot on the picture slides while the picture itself stands still. The same slots
 * carry the speed and the unit's role, because a window that reported a frozen speed would be
 * lying about the one thing a driver watches.
 *
 * <p><b>No inventory.</b> Nothing is put into an ATC unit. It is a machine that reads the railway,
 * not a container, and an empty slot list is the honest description of that.
 */
public class AtcMenu extends AbstractContainerMenu {

    /** Window size, in pixels. Wide enough for a station list beside the picture. */
    public static final int WIDTH = 256;
    public static final int HEIGHT = 232;

    /** The picture, and the margin it is drawn in. Square: the ground is. */
    public static final int MAP_X = 8;
    public static final int MAP_Y = 28;
    public static final int MAP_SIZE = 150;

    /** The station list, to the right of the picture. */
    public static final int LIST_X = 164;
    public static final int LIST_Y = 28;
    public static final int LIST_STEP = 11;
    public static final int LIST_ROWS = 12;

    /** The row of readouts under the picture. */
    public static final int FOOT_Y = 184;

    /** Data slot indices. Read on both sides; written on the server once a tick. */
    public static final int DATA_ORIGIN_X = 0;
    public static final int DATA_ORIGIN_Z = 1;
    public static final int DATA_TRAIN_X = 2;
    public static final int DATA_TRAIN_Z = 3;
    public static final int DATA_SPEED = 4;
    public static final int DATA_ROLE = 5;
    public static final int DATA_STATUS = 6;
    public static final int DATA_COUNT = 7;

    private final BlockPos pos;

    /** Server side only; null on the client, which has no block entity to ask. */
    private final AtcUnitBlockEntity unit;

    private final SimpleContainerData data = new SimpleContainerData(DATA_COUNT);

    /** The picture and the places on it, as they were when the window opened. */
    private final byte[] map;
    private final List<RouteMap.Station> stations;
    private final String label;
    private final int carIndex;
    private final int carCount;

    public AtcMenu(int id, Inventory inventory, BlockPos pos, AtcUnitBlockEntity unit,
                   byte[] map, List<RouteMap.Station> stations, String label,
                   int carIndex, int carCount) {
        super(ModMenus.ATC.get(), id);
        this.pos = pos;
        this.unit = unit;
        this.map = map == null ? RouteMap.EMPTY : map;
        this.stations = stations == null ? List.of() : stations;
        this.label = label == null ? "" : label;
        this.carIndex = carIndex;
        this.carCount = Math.max(1, carCount);
        addDataSlots(data);
        if (unit != null) {
            // Seed the slots so the first frame is already right: the window is drawn before the
            // first broadcast, and a frame with a dot at (0, 0) reads as a bug.
            BlockPos origin = unit.mapOrigin();
            data.set(DATA_ORIGIN_X, origin.getX());
            data.set(DATA_ORIGIN_Z, origin.getZ());
            data.set(DATA_TRAIN_X, unit.getBlockPos().getX());
            data.set(DATA_TRAIN_Z, unit.getBlockPos().getZ());
            data.set(DATA_SPEED, (int) Math.round(unit.speedMps() * 100.0));
            data.set(DATA_ROLE, unit.roleIndex());
            data.set(DATA_STATUS, unit.statusIndex());
        }
    }

    /** Rebuild on the client from the open packet. Keep the order in step with the writer. */
    public static AtcMenu fromNetwork(int id, Inventory inventory, RegistryFriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        byte[] map = buf.readByteArray();
        byte[] stationBytes = buf.readByteArray();
        String label = buf.readUtf();
        int carIndex = buf.readVarInt();
        int carCount = buf.readVarInt();
        return new AtcMenu(id, inventory, pos, null, map,
                RouteMap.decodeStations(stationBytes), label, carIndex, carCount);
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

    public String label() {
        return label;
    }

    public int carIndex() {
        return carIndex;
    }

    public int carCount() {
        return carCount;
    }

    /** Where the picture's offsets are measured from. */
    public int originX() {
        return data.get(DATA_ORIGIN_X);
    }

    public int originZ() {
        return data.get(DATA_ORIGIN_Z);
    }

    /** Where the train is now, which is not where the picture was taken when it is moving. */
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

    @Override
    public void broadcastChanges() {
        if (unit != null) {
            // Only the moving parts go in slots; the picture is fixed for the life of the window.
            BlockPos origin = unit.mapOrigin();
            BlockPos at = unit.getBlockPos();
            data.set(DATA_ORIGIN_X, origin.getX());
            data.set(DATA_ORIGIN_Z, origin.getZ());
            data.set(DATA_TRAIN_X, at.getX());
            data.set(DATA_TRAIN_Z, at.getZ());
            data.set(DATA_SPEED, (int) Math.round(unit.speedMps() * 100.0));
            data.set(DATA_ROLE, unit.roleIndex());
            data.set(DATA_STATUS, unit.statusIndex());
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
