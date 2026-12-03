package com.echorbit.railwayengineering.registry;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.simibubi.create.content.trains.track.TrackMaterial;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Ingredient;

/**
 * 本模组轨道自己的 {@link TrackMaterial}。
 *
 * <p><b>为什么必须有它</b>：Create 的铺轨（{@code TrackPlacement.placeTracks}）不是按手里的
 * 物品取方块，而是按 {@code TrackMaterial.getBlock()} 取：
 *
 * <pre>
 *   copyProperties(placementState, placementInfo.trackMaterial.getBlock().defaultBlockState())
 * </pre>
 *
 * <p>所以只要本模组的方块挂在 {@link TrackMaterial#ANDESITE} 上，不管手里拿的是什么，
 * 铺到地上的永远是 {@code create:track}，一格减速顶都不会有。给它一个自己的材质，
 * 铺轨、贝塞尔连接、轨道图、存档里的连接材质就全部落到本模组的方块上，不需要事后换块。
 *
 * <p>{@code TrackMaterial} 的构造器会自己把实例写进 {@code TrackMaterial.ALL}，
 * 因此存档里的连接能按 id 反序列化回来；id 认不出来时 Create 会退回安山岩，不会炸。
 *
 * <p>模型沿用安山岩轨道的分段模型：本模组方块自己的 blockstate 模型已经把整格画全了，
 * 段与段之间的贝塞尔只负责补接缝。
 */
public final class ModTrackMaterial {

    private static final ResourceLocation ID =
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "retarder");

    private static final ResourceLocation PARTICLE =
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "block/retarder_rust");

    /** 轨道材质。方块构造时要用，必须早于 {@link ModBlocks#RETARDER_TRACK} 求值。 */
    public static final TrackMaterial RETARDER = new TrackMaterial(
            ID,
            "retarder",
            () -> () -> ModBlocks.RETARDER_TRACK.get(),     // 材质 → 方块：铺轨取的就是它
            PARTICLE,
            Ingredient.EMPTY,                               // 睡木 / 钢轨料只用于配方的自动生成，这里不做
            Ingredient.EMPTY,
            TrackMaterial.TrackType.STANDARD,
            () -> () -> TrackMaterial.ANDESITE.getModelHolder());

    private ModTrackMaterial() {
    }
}
