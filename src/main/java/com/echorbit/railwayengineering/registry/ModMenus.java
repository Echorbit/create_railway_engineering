package com.echorbit.railwayengineering.registry;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.menu.DriverCabMenu;
import com.echorbit.railwayengineering.menu.FrequencyMenu;
import com.echorbit.railwayengineering.menu.TrainGearboxMenu;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.inventory.MenuType;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Menu types.
 *
 * <p>One entry: the frequency editor. It is opened from the block, not from an item, so the type
 * carries no data of its own beyond the block position -- which is all the client needs to find the
 * {@code LinkBehaviour} again. That is why the factory reads the position out of the buffer instead
 * of taking a block entity: a block entity cannot be sent over the wire, and rebuilding the menu
 * against the position keeps the server and the client looking at the same behaviour.
 */
public final class ModMenus {

    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, CreateRailwayEngineering.MODID);

    public static final DeferredHolder<MenuType<?>, MenuType<FrequencyMenu>> FREQUENCY =
            MENUS.register("frequency",
                    () -> IMenuTypeExtension.create(FrequencyMenu::fromNetwork));

    /**
     * Driver's cab panel. It carries the handle position and the interlock flag in the open packet
     * rather than looking a block entity up: a cab on a car lives in a Sable sub-level, where the
     * client has no position to look up.
     */
    public static final DeferredHolder<MenuType<?>, MenuType<DriverCabMenu>> DRIVER_CAB =
            MENUS.register("driver_cab",
                    () -> IMenuTypeExtension.create(DriverCabMenu::fromNetwork));

    /**
     * Train gearbox panel: one speed dial. Same open-packet contract as the cab, for the same reason
     * - a gearbox fitted to a car lives in a sub-level the client cannot look up.
     */
    public static final DeferredHolder<MenuType<?>, MenuType<TrainGearboxMenu>> TRAIN_GEARBOX =
            MENUS.register("train_gearbox",
                    () -> IMenuTypeExtension.create(TrainGearboxMenu::fromNetwork));

    /**
     * ATC window: the track picture and the stations on it. No slots; the picture arrives in the
     * open packet because it is too large for a data slot and too slow-changing to need one.
     */
    public static final DeferredHolder<MenuType<?>, MenuType<com.echorbit.railwayengineering.menu.AtcMenu>> ATC =
            MENUS.register("atc",
                    () -> IMenuTypeExtension.create(
                            com.echorbit.railwayengineering.menu.AtcMenu::fromNetwork));

    /**
     * A stop marker's settings: one field, the station's name. Same open-packet contract as the
     * frequency editor - position and current name, because the client has no block entity.
     */
    public static final DeferredHolder<MenuType<?>, MenuType<com.echorbit.railwayengineering.menu.StopMarkerMenu>> STOP_MARKER =
            MENUS.register("stop_marker",
                    () -> IMenuTypeExtension.create(
                            com.echorbit.railwayengineering.menu.StopMarkerMenu::fromNetwork));

    /**
     * A carriage plate's settings: the fixed serial and one editable name. Same open-packet
     * contract as the stop marker, for the same reason - a plate fitted to a car lives in a
     * sub-level where the client has no block entity to look up.
     */
    public static final DeferredHolder<MenuType<?>, MenuType<com.echorbit.railwayengineering.menu.VehiclePlateMenu>> VEHICLE_PLATE =
            MENUS.register("vehicle_plate",
                    () -> IMenuTypeExtension.create(
                            com.echorbit.railwayengineering.menu.VehiclePlateMenu::fromNetwork));

    private ModMenus() {
    }
}
