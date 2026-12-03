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

/** 方块注册表：一个地面减速顶，一种带减速顶的列车轨道。 */
public final class ModBlocks {
    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(BuiltInRegistries.BLOCK, CreateRailwayEngineering.MODID);

    /** 地面减速顶：装在轨旁或道砟上的单台设备，不占轨道格。 */
    public static final DeferredHolder<Block, RetarderPotBlock> RETARDER_POT =
            BLOCKS.register("retarder_pot", () -> new RetarderPotBlock(props()));

    /**
     * 带减速顶的列车轨道：继承 Create 的轨道方块，两根钢轨内侧各一台减速顶。
     * 底轨直接套 Create 的直轨模型，只叠一对减速顶与压下动画。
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

    /** 轨道类方块：薄、不挡光，碰撞沿用轨道本身。 */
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
