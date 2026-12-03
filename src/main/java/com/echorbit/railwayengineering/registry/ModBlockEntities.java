package com.echorbit.railwayengineering.registry;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.blockentity.RetarderPotBlockEntity;
import com.echorbit.railwayengineering.blockentity.RetarderTrackBlockEntity;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModBlockEntities {
    public static final DeferredRegister<BlockEntityType<?>> TYPES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, CreateRailwayEngineering.MODID);

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<RetarderPotBlockEntity>> RETARDER_POT =
            TYPES.register("retarder_pot", () -> BlockEntityType.Builder
                    .of(RetarderPotBlockEntity::new, ModBlocks.RETARDER_POT.get()).build(null));

    /** Track-mounted retarder: the pots and the braking both live here, and the block entity also holds Create's bezier connections. */
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<RetarderTrackBlockEntity>> RETARDER_TRACK =
            TYPES.register("retarder_track", () -> BlockEntityType.Builder
                    .of(RetarderTrackBlockEntity::new, ModBlocks.RETARDER_TRACK.get()).build(null));

    private ModBlockEntities() {
    }
}
