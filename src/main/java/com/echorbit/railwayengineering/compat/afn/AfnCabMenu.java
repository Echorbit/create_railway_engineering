package com.echorbit.railwayengineering.compat.afn;

import com.echorbit.railwayengineering.blockentity.DriverCabBlockEntity;
import com.echorbit.railwayengineering.menu.DriverCabMenu;
import com.createafn.network.MenuBoardHost;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * The cab panel, with AFN's frequency-board editor attached.
 *
 * <p>A board sitting in one of the switch page's two address wells is a real stack, not a picture, so
 * a player who hovers it and presses Space gets the board's own editor - the frequency, its name and
 * its access list - exactly as he would anywhere else in the pack. Editing writes back into the
 * console's copy; his own board is never touched.
 *
 * <p>This is the only place where the panel names AFN's menu API. {@code CabMenus} constructs it by
 * name, and on a pack without AFN the plain {@link DriverCabMenu} is used instead, so nothing in the
 * base panel links against this class.
 */
public final class AfnCabMenu extends DriverCabMenu implements MenuBoardHost {

    public AfnCabMenu(int id, Inventory inventory, BlockPos pos, DriverCabBlockEntity cab,
                      Player player) {
        super(id, inventory, pos, cab, player);
    }

    /**
     * The group a hovered well belongs to: the pair of addresses of the cap whose page is open.
     *
     * <p>AFN passes a <b>menu slot index</b> here, not a group index - the name of the parameter in
     * the interface is the trap.
     */
    @Override
    public MenuBoardHost.BoardGroup afnBoardGroup(int slot) {
        if (boardGroup() < 0 || !isWellSlot(slot)) {
            return null;
        }
        return new MenuBoardHost.BoardGroup(boardGroup(), 2);
    }

    @Override
    public List<ItemStack> afnBoardGroupStacks(int slot) {
        return isWellSlot(slot) ? wellPair() : List.of();
    }

    @Override
    public boolean afnCanEditBoard(int slot, Player player) {
        return canEditWell(slot, player);
    }

    @Override
    public boolean afnSetBoard(int slot, ItemStack stack, Player player) {
        return setWell(slot, stack, player);
    }
}
