package com.echorbit.railwayengineering.registry;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.block.RetarderPotBlock;
import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Block registry: one trackside retarder pot and one retarder track. */
public final class ModBlocks {
    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(BuiltInRegistries.BLOCK, CreateRailwayEngineering.MODID);

    /** Trackside retarder pot: a single unit placed beside the rails or on the ballast, not taking a track block. */
    public static final DeferredHolder<Block, RetarderPotBlock> RETARDER_POT =
            BLOCKS.register("retarder_pot", () -> new RetarderPotBlock(props()));

    /**
     * Retarder track: extends Create's track block, with one retarder inside each rail.
     * The base track reuses Create's straight model directly, with only a pair of retarders and the pressed
     * animation layered on top.
     */
    public static final DeferredHolder<Block, RetarderTrackBlock> RETARDER_TRACK =
            BLOCKS.register("retarder_track", () -> new RetarderTrackBlock(trackProps()));

    private static BlockBehaviour.Properties props() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(3.5F, 6.0F)
                .requiresCorrectToolForDrops()
                .noOcclusion()
                .sound(SoundType.METAL);
    }

    /** Track-like block: thin, does not block light, collision follows the track itself. */
    private static BlockBehaviour.Properties trackProps() {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.METAL)
                .strength(2.0F, 6.0F)
                .noOcclusion()
                .sound(SoundType.METAL);
    }

    private ModBlocks() {
    }
}
