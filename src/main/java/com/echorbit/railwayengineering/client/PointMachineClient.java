package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/** Client wiring for the point machine: the plate it draws on the turnout. */
@EventBusSubscriber(modid = CreateRailwayEngineering.MODID, value = Dist.CLIENT)
public final class PointMachineClient {

    private PointMachineClient() {
    }

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlockEntities.POINT_MACHINE.get(),
                context -> new TurnoutPlateRenderer());
    }
}
