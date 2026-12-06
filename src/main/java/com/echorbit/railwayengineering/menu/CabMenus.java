package com.echorbit.railwayengineering.menu;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.blockentity.DriverCabBlockEntity;
import java.lang.reflect.Constructor;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.neoforged.fml.ModList;

/**
 * Builds a cab panel, choosing the AFN-aware subclass when AFN is installed.
 *
 * <p><b>Why a subclass at all.</b> AFN edits a frequency board where it lies: hovering it in a slot
 * and pressing Space opens the board's editor, and the lookup goes through the menu, which has to
 * implement {@code MenuBoardHost}. A menu cannot be made to implement an interface at run time, and
 * {@code DriverCabMenu} must not name that interface itself - on a pack without AFN the class would
 * fail to link and the panel would be gone. So the four hooks live on the menu and the interface
 * lives on {@code compat.afn.AfnCabMenu}, which is looked up by name here exactly the way
 * {@code ChannelPorts} looks up the channel adapter.
 *
 * <p>Every failure - AFN absent, an AFN without that interface, a moved constructor - falls back to
 * the plain menu. The panel then works as before and boards simply cannot be edited in place.
 */
public final class CabMenus {

    /** Only this string names the AFN half of the panel. Kept in step with the package by hand. */
    private static final String BOARD_MENU =
            "com.echorbit.railwayengineering.compat.afn.AfnCabMenu";

    /** {@code null} when AFN is absent or its menu half cannot be used; resolved once per JVM. */
    private static Constructor<?> boardMenu;
    private static boolean looked;

    public static DriverCabMenu create(int id, Inventory inventory, BlockPos pos,
                                       DriverCabBlockEntity cab, Player player) {
        Constructor<?> ctor = boardMenu();
        if (ctor != null) {
            try {
                return (DriverCabMenu) ctor.newInstance(id, inventory, pos, cab, player);
            } catch (ReflectiveOperationException | LinkageError e) {
                // One failure is enough: falling back on every open would log a stack trace per click.
                boardMenu = null;
                CreateRailwayEngineering.LOGGER.warn(
                        "AFN's board editor could not be attached to the cab panel ({}); "
                                + "frequency boards will have to be edited in hand", e.toString());
            }
        }
        return new DriverCabMenu(id, inventory, pos, cab, player);
    }

    private static synchronized Constructor<?> boardMenu() {
        if (!looked) {
            looked = true;
            if (ModList.get() != null && ModList.get().isLoaded("create_afn")) {
                try {
                    boardMenu = Class.forName(BOARD_MENU).getConstructor(int.class, Inventory.class,
                            BlockPos.class, DriverCabBlockEntity.class, Player.class);
                } catch (ReflectiveOperationException | LinkageError e) {
                    boardMenu = null;
                }
            }
        }
        return boardMenu;
    }

    private CabMenus() {
    }
}
