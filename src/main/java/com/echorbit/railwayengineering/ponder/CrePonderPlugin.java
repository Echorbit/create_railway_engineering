package com.echorbit.railwayengineering.ponder;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import net.createmod.ponder.api.registration.PonderPlugin;
import net.createmod.ponder.api.registration.PonderSceneRegistrationHelper;
import net.minecraft.resources.ResourceLocation;

/**
 * Hands this mod's scenes to the Ponder that Create bundles.
 *
 * <p><b>Why a plugin at all.</b> Create ships Ponder as a jar-in-jar ({@code net.createmod.ponder},
 * the mod id is {@code ponder}), so this mod needs no dependency of its own to draw a scene - only an
 * entry in the plugin list. {@code PonderIndex.registerAll()} runs from {@code PonderClient} on load
 * complete, after every client setup has finished, so a plugin added during setup is picked up.
 *
 * <p><b>Nothing is loaded on a dedicated server.</b> The whole ponder stack is client-only; this class
 * is only ever touched from {@code PonderClient}, which subscribes for {@code Dist.CLIENT}.
 */
public class CrePonderPlugin implements PonderPlugin {

    @Override
    public String getModId() {
        return CreateRailwayEngineering.MODID;
    }

    @Override
    public void registerScenes(PonderSceneRegistrationHelper<ResourceLocation> helper) {
        CrePonderScenes.register(helper);
    }
}
