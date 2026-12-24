package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.ponder.CrePonderPlugin;
import net.createmod.ponder.foundation.PonderIndex;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

/**
 * Adds this mod's ponder scenes to the index Create builds.
 *
 * <p><b>Why here and not in the mod constructor.</b> Everything under {@code net.createmod.ponder} is
 * client-only, so handing the plugin over from a {@code Dist.CLIENT} subscriber is what keeps a
 * dedicated server from loading the class at all.
 *
 * <p><b>Why the ordering is safe.</b> {@code PonderIndex.registerAll()} is called from
 * {@code PonderClient} when mod loading completes, which is after every client setup. A plugin added
 * during setup is therefore in the list before it is walked; {@code enqueueWork} only keeps the list
 * from being appended to from two setup threads at once.
 */
@EventBusSubscriber(modid = CreateRailwayEngineering.MODID, value = Dist.CLIENT)
public final class PonderClient {

    private PonderClient() {
    }

    @SubscribeEvent
    public static void addScenes(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            PonderIndex.addPlugin(new CrePonderPlugin());
            CreateRailwayEngineering.LOGGER.info(
                    "Ponder plugin registered for {}", CreateRailwayEngineering.MODID);
        });
    }
}
