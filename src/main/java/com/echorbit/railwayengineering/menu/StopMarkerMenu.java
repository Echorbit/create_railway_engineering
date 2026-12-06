package com.echorbit.railwayengineering.menu;

import com.echorbit.railwayengineering.blockentity.StopMarkerBlockEntity;
import com.echorbit.railwayengineering.network.StopMarkerNamePayload;
import com.echorbit.railwayengineering.registry.ModMenus;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/**
 * The stop marker's settings window: one field, the name of the station standing here.
 *
 * <p><b>Why a window rather than a name tag.</b> A name tag made the station name a side effect of
 * having one in the hand, and the name it carried was whatever the player had written on it for
 * something else. A station name is a place name the timetable refers to; it deserves a field, a
 * length limit and a way to clear it, and all three are cheaper to explain than the tag was.
 *
 * <p><b>No container, no slots.</b> The name is not an item. What the window edits travels in a
 * packet when the player presses the button, not through a slot, so a half-typed name is never
 * something the server has to hold.
 */
public class StopMarkerMenu extends AbstractContainerMenu {

    /** The largest the window grows to; the screen sizes itself inside it. */
    public static final int WIDTH = 208;
    public static final int HEIGHT = 96;

    private final BlockPos pos;

    /** Server side only; null on the client. */
    private final StopMarkerBlockEntity marker;

    /** The name the window opened with, so the field starts filled rather than blank. */
    private final String name;

    /** Which road of its station the marker is, or 0 when it is unnamed or not on a graph. */
    private final int lane;

    public StopMarkerMenu(int id, Inventory inventory, BlockPos pos, StopMarkerBlockEntity marker,
                          String name, int lane) {
        super(ModMenus.STOP_MARKER.get(), id);
        this.pos = pos;
        this.marker = marker;
        this.name = name == null ? "" : name;
        this.lane = lane;
    }

    /** Rebuild on the client from the open packet. Keep the order in step with the writer. */
    public static StopMarkerMenu fromNetwork(int id, Inventory inventory, RegistryFriendlyByteBuf
            buf) {
        BlockPos pos = buf.readBlockPos();
        String name = buf.readUtf();
        int lane = buf.readVarInt();
        return new StopMarkerMenu(id, inventory, pos, null, name, lane);
    }

    public BlockPos pos() {
        return pos;
    }

    /** The name as it was when the window opened. */
    public String name() {
        return name;
    }

    /** Which road of its station this marker is; 0 when the marker is not on a graph yet. */
    public int lane() {
        return lane;
    }

    /**
     * Name the station, or clear it when the field was emptied.
     *
     * <p>Returns what was kept - trimmed and cut to length by the block entity - so the screen can
     * close on the value the server actually stores instead of the value that was typed.
     */
    public String rename(String raw) {
        if (marker == null) {
            return name;
        }
        return marker.setStationName(raw);
    }

    @Override
    public boolean stillValid(Player player) {
        // An ordinary world block, unlike the ATC unit: a player who walks away from a marker is
        // done with it, and the window closing on them is the right answer.
        return player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) < 64.0;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }
}
