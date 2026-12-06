package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/** Renderer wiring for the dispatch desk. Separate class so the desk cannot break the track wiring. */
@EventBusSubscriber(modid = CreateRailwayEngineering.MODID, value = Dist.CLIENT)
public final class DispatchDeskClient {

    private DispatchDeskClient() {
    }

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlockEntities.DISPATCH_DESK.get(),
                context -> new DispatchDeskRenderer());
        event.registerBlockEntityRenderer(ModBlockEntities.DISPATCH_SCREEN.get(),
                context -> new DispatchScreenRenderer());
    }
}
