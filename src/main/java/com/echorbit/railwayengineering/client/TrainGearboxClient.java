package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/**
 * Renderer wiring for the train gearbox's redstone strip.
 *
 * <p>Separate from the rest so that a mistake here cannot take the screens or the track wiring down
 * with it - the same arrangement the dispatch desk uses, for the same reason.
 */
@EventBusSubscriber(modid = CreateRailwayEngineering.MODID, value = Dist.CLIENT)
public final class TrainGearboxClient {

    private TrainGearboxClient() {
    }

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModBlockEntities.TRAIN_GEARBOX.get(),
                context -> new TrainGearboxRenderer());
    }
}
