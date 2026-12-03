package com.echorbit.railwayengineering.registry;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.item.RetarderPotItem;
import com.echorbit.railwayengineering.item.RetarderTrackItem;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** 物品注册表：两件东西，没有别的。 */
public final class ModItems {
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(BuiltInRegistries.ITEM, CreateRailwayEngineering.MODID);

    /** 减速顶：对着任意列车直轨使用就装到轨道上，对着别处放一台地面减速顶。 */
    public static final DeferredHolder<Item, BlockItem> RETARDER_POT =
            ITEMS.register("retarder_pot", () -> new RetarderPotItem(
                    ModBlocks.RETARDER_POT.get(), new Item.Properties()));

    /** 带减速顶的列车轨道：像普通轨道一样两点选线铺设，直股自带一对减速顶。 */
    public static final DeferredHolder<Item, BlockItem> RETARDER_TRACK =
            ITEMS.register("retarder_track", () -> new RetarderTrackItem(
                    ModBlocks.RETARDER_TRACK.get(), new Item.Properties()));

    private ModItems() {
    }
}
