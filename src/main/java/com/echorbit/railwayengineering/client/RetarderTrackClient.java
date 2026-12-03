package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import com.simibubi.create.content.trains.track.TrackRenderer;
import com.simibubi.create.content.trains.track.TrackVisual;
import com.echorbit.railwayengineering.registry.ModBlocks;
import dev.engine_room.flywheel.lib.visualization.SimpleBlockEntityVisualizer;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/**
 * 客户端接线：把减速顶轨道交给 Create 自己的轨道渲染层。
 *
 * <p><b>为什么非做不可：</b>Flywheel 是按 {@code BlockEntityType} 找可视化器的
 * （{@code VisualizationHelper.getVisualizer} 里直接 {@code be.getType()} 查表），
 * <b>不看类的继承关系</b>。我们的方块实体虽然 {@code extends TrackBlockEntity}，
 * 但挂在自家注册的 {@code BlockEntityType} 上，所以 Create 给 {@code create:track}
 * 挂的 {@code TrackVisual} / {@code TrackRenderer} 一个都不会落到我们身上：
 * 曲线、坡道的贝塞尔段里那些枕木（{@code tie.obj}）与钢轨片段
 * （{@code segment_left/right.obj}）就没人画，只剩方块模型里那点几何。
 *
 * <p>这里补回来的全是 Create 原版类，不自己造一套渲染：
 * <ul>
 *   <li>{@link TrackVisual} —— Flywheel 可用时的可视化路径，和 {@code create:track} 同一个类；</li>
 *   <li>{@link TrackRenderer} —— 没有可视化时的回退路径，它开头就判断
 *       {@code supportsVisualization} 并让位，所以两条路径不会重复画。</li>
 * </ul>
 *
 * <p><b>一个容易误解的点</b>（写在这里免得以后又改错）：这两个类只负责
 * <b>贝塞尔连接</b>（曲线 / 坡道）那一段。直线轨道的道床与钢轨在方块模型
 * {@code create:block/track/z_ortho} 里，枕木则是道床顶面贴图
 * （{@code standard_track_mip} 的 v0.5..8.5）画出来的木纹，<b>方块模型里根本没有
 * 立体枕木元素</b>。所以减速顶轨道的正确形态就是「Create 原模型 + 减速顶」，
 * 任何往道床或钢轨上加面、换 uv 的动作都是改坏它。
 */
@EventBusSubscriber(modid = CreateRailwayEngineering.MODID, value = Dist.CLIENT)
public final class RetarderTrackClient {

    private RetarderTrackClient() {
    }

    /**
     * 把轨道的渲染层设成 {@link RenderType#cutoutMipped()}，这一步决定贴图对不对。
     *
     * <p><b>为什么必须做：</b>道床顶面用的 {@code create:block/standard_track_mip}
     * 不是一张普通贴图，而是一张 alpha 模板：只有 alpha=255 的行是真道砟，
     * 其余行是 alpha=1、RGB=(99,99,107) 的"压条"。Create 在 {@code AllBlocks} 里
     * 注册 {@code track} 时挂的就是 {@code addLayer(() -> RenderType.cutoutMipped())}
     * （字节码里 BootstrapMethod #10 直接指向 {@code RenderType.cutoutMipped}），
     * 那些 alpha=1 的行会被整块丢弃，所以原版轨道看起来是一道道横向道砟条、
     * 条与条之间是透的。
     *
     * <p>我们之前没设渲染层，走默认的 {@code solid}——solid 忽略 alpha，
     * 那些 alpha=1 的行就按 RGB 画成深灰蓝实心条，于是道床变成"一整片灰板 +
     * 几道深色横带"，钢轨侧面也被填实，跟原版完全不是一个样子。
     * 这是纯渲染状态差异，模型数据逐字段一致也没用。
     */
    @SubscribeEvent
    public static void registerRenderLayers(FMLClientSetupEvent event) {
        // 必须直接调，不能用 event.enqueueWork 延迟：setRenderLayer 内部会
        // Preconditions.checkState(ClientModLoader.isLoading())，延迟到加载结束再调会直接抛异常。
        ItemBlockRenderTypes.setRenderLayer(
                ModBlocks.RETARDER_TRACK.get(), RenderType.cutoutMipped());
        CreateRailwayEngineering.LOGGER.info(
                "减速顶轨道渲染层已设为 cutoutMipped（与 Create 轨道一致）");
    }

    /**
     * 给本模组的 BE 类型挂上 {@link TrackVisual}。
     *
     * <p>{@code neverSkipVanillaRender()} 是必须的：道床和钢轨都在普通方块模型里，
     * 一旦这里返回 true 把原版渲染跳过，整条轨道就只剩可视化层那点曲线段。
     */
    @SubscribeEvent
    public static void registerVisualizers(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            try {
                SimpleBlockEntityVisualizer.builder(ModBlockEntities.RETARDER_TRACK.get())
                        .factory((ctx, be, partialTick) -> new TrackVisual(ctx, be, partialTick))
                        .neverSkipVanillaRender()
                        .apply();
                CreateRailwayEngineering.LOGGER.info(
                        "TrackVisual 已挂到 create_railway_engineering:retarder_track");
            } catch (Throwable t) {
                // 挂不上时不要连累客户端启动：直线轨道仍然正常，只是曲线/坡道段会缺那层
                // 枕木与钢轨片段（方块模型还在）。日志留一句，方便一眼看出是这里没接上。
                CreateRailwayEngineering.LOGGER.error(
                        "TrackVisual 挂载失败，曲线/坡道段将缺少可视化层", t);
            }
        });
    }

    /**
     * 回退路径：Flywheel 可视化不可用时由 {@link TrackRenderer} 直接画贝塞尔段。
     *
     * <p>显式把泛型钉成 {@link TrackBlockEntity}：{@code TrackRenderer} 是
     * {@code SafeBlockEntityRenderer<TrackBlockEntity>}，若让编译器按
     * {@code RetarderTrackBlockEntity} 推断，返回值就对不上（渲染器是入参位置，
     * 逆变），会编译失败。
     */
    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        BlockEntityType<? extends TrackBlockEntity> type = ModBlockEntities.RETARDER_TRACK.get();
        event.<TrackBlockEntity>registerBlockEntityRenderer(type, context -> new TrackRenderer(context));
    }
}
