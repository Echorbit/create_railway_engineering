package com.echorbit.railwayengineering.registry;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModCreativeTab {
    public static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, CreateRailwayEngineering.MODID);

    public static final DeferredHolder<CreativeModeTab, CreativeModeTab> MAIN = TABS.register("main",
            () -> CreativeModeTab.builder(CreativeModeTab.Row.TOP, 0)
                    .title(Component.translatable("itemGroup.create_railway_engineering"))
                    .icon(() -> new ItemStack(ModItems.RETARDER_POT.get()))
                    .displayItems((params, out) -> {
                        out.accept(ModItems.RETARDER_POT.get());
                        out.accept(ModItems.RETARDER_TRACK.get());
                        out.accept(ModItems.CONTROLLED_RETARDER_TRACK.get());
                        out.accept(ModItems.SPEED_TRACK.get());
                        out.accept(ModItems.WEIGH_TRACK.get());
                        out.accept(ModItems.SECTION_SENSOR.get());
                        out.accept(ModItems.STOP_MARKER.get());
                        out.accept(ModItems.DISPATCH_DESK.get());
                        out.accept(ModItems.DISPATCH_SCREEN.get());
                        out.accept(ModItems.DRIVER_CAB.get());
                        out.accept(ModItems.ATC_UNIT.get());
                        out.accept(ModItems.TRAIN_GEARBOX.get());
                        out.accept(ModItems.POINT_MACHINE.get());
                    })
                    .build());

    private ModCreativeTab() {
    }
}
