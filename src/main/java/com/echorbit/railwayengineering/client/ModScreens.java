package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.registry.ModMenus;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

/**
 * The client half of the frequency editor.
 *
 * <p>A class of its own rather than an extra method on {@code SensorTrackClient}: that class wires
 * render layers, visualizers and block entity renderers for the measuring sections, and none of
 * that has anything to do with a menu. Two small classes are easier to keep correct than one that
 * answers to three unrelated concerns.
 */
@EventBusSubscriber(modid = CreateRailwayEngineering.MODID, value = Dist.CLIENT)
public final class ModScreens {

    private ModScreens() {
    }

    @SubscribeEvent
    public static void registerScreens(RegisterMenuScreensEvent event) {
        event.register(ModMenus.FREQUENCY.get(), FrequencyScreen::new);
        event.register(ModMenus.DRIVER_CAB.get(), DriverCabScreen::new);
        event.register(ModMenus.TRAIN_GEARBOX.get(), TrainGearboxScreen::new);
        event.register(ModMenus.ATC.get(), AtcScreen::new);
        event.register(ModMenus.STOP_MARKER.get(), StopMarkerScreen::new);
        event.register(ModMenus.VEHICLE_PLATE.get(), VehiclePlateScreen::new);
    }
}
