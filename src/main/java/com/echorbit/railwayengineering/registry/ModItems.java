package com.echorbit.railwayengineering.registry;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.item.RetarderPotItem;
import com.echorbit.railwayengineering.item.RetarderTrackItem;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Item registry: two things, nothing else. */
public final class ModItems {
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(BuiltInRegistries.ITEM, CreateRailwayEngineering.MODID);

    /** Retarder pot: use it on any straight train track to fit it to the track, use it anywhere else to place a trackside pot. */
    public static final DeferredHolder<Item, BlockItem> RETARDER_POT =
            ITEMS.register("retarder_pot", () -> new RetarderPotItem(
                    ModBlocks.RETARDER_POT.get(), new Item.Properties()));

    /** Retarder track: laid with two-point selection like ordinary track, carrying a pair of retarders on straight runs. */
    public static final DeferredHolder<Item, BlockItem> RETARDER_TRACK =
            ITEMS.register("retarder_track", () -> new RetarderTrackItem(
                    ModBlocks.RETARDER_TRACK.get(), new Item.Properties()));

    private ModItems() {
    }
}
