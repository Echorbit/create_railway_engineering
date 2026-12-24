package com.echorbit.railwayengineering.menu;

import com.echorbit.railwayengineering.blockentity.VehiclePlateBlockEntity;
import com.echorbit.railwayengineering.logic.PlateStyle;
import com.echorbit.railwayengineering.registry.ModMenus;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/**
 * A carriage plate's settings window: the serial is fixed, the name and finish are editable.
 *
 * <p>No container and no slots. The serial, name and finish arrive in the open packet because
 * the client has no block entity to ask for them on a car, and the edits travel back in a payload
 * when the player commits, exactly as the stop marker's station name does.
 */
public class VehiclePlateMenu extends AbstractContainerMenu {

    public static final int WIDTH = 300;
    public static final int HEIGHT = 254;

    private final BlockPos pos;

    /** Server side only; null on the client. */
    private final VehiclePlateBlockEntity plate;

    /** The serial shown in the header; fixed for the life of this plate. */
    private final String number;

    /** The carriage name as it was when the window opened. */
    private final String name;

    /** The finish as it was when the window opened. */
    private final PlateStyle style;

    public VehiclePlateMenu(int id, Inventory inventory, BlockPos pos,
                            VehiclePlateBlockEntity plate, String number, String name,
                            PlateStyle style) {
        super(ModMenus.VEHICLE_PLATE.get(), id);
        this.pos = pos;
        this.plate = plate;
        this.number = number == null ? "" : number;
        this.name = name == null ? "" : name;
        this.style = (style == null ? PlateStyle.DEFAULT : style).sanitized();
    }

    /** Rebuild on the client from the open packet. Keep the order in step with the writer. */
    public static VehiclePlateMenu fromNetwork(int id, Inventory inventory,
                                               RegistryFriendlyByteBuf buf) {
        BlockPos pos = buf.readBlockPos();
        String number = buf.readUtf();
        String name = buf.readUtf();
        int textColor = buf.readInt();
        int plateColor = buf.readInt();
        int borderColor = buf.readInt();
        int size = buf.readInt();
        boolean bold = buf.readBoolean();
        boolean italic = buf.readBoolean();
        return new VehiclePlateMenu(id, inventory, pos, null, number, name,
                new PlateStyle(textColor, plateColor, borderColor, size, bold, italic));
    }

    public BlockPos pos() {
        return pos;
    }

    public String number() {
        return number;
    }

    public String name() {
        return name;
    }

    public PlateStyle style() {
        return style;
    }

    /** Apply the name and finish edited in the window to this car's shared identity. */
    public String apply(String rawName, PlateStyle rawStyle) {
        if (plate == null) {
            return name;
        }
        return plate.applySettings(rawName, rawStyle);
    }

    @Override
    public boolean stillValid(Player player) {
        return player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) < 64.0;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }
}
