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
 * Client wiring: hand retarder track over to Create's own track rendering layers.
 *
 * <p><b>Why this is mandatory:</b> Flywheel looks visualizers up by {@code BlockEntityType}
 * ({@code VisualizationHelper.getVisualizer} does a plain {@code be.getType()} table lookup) and
 * <b>ignores class inheritance</b>. Our block entity does {@code extends TrackBlockEntity}, but it
 * sits on our own registered {@code BlockEntityType}, so none of the {@code TrackVisual} /
 * {@code TrackRenderer} Create attaches to {@code create:track} lands on us: nothing draws the ties
 * ({@code tie.obj}) and rail segments ({@code segment_left/right.obj}) inside the bezier section of a
 * curve or slope, leaving only the geometry from the block model.
 *
 * <p>Everything restored here is a stock Create class; no bespoke renderer is built:
 * <ul>
 *   <li>{@link TrackVisual} — the Flywheel visualization path, the same class {@code create:track} uses;</li>
 *   <li>{@link TrackRenderer} — the fallback when there is no visualization; it checks
 *       {@code supportsVisualization} up front and steps aside, so the two paths never double-draw.</li>
 * </ul>
 *
 * <p><b>One easy misunderstanding</b> (recorded here so it is not "fixed" wrongly later): these two
 * classes only cover the <b>bezier connection</b> (curve / slope) part. On a straight track the
 * ballast bed and rails live in the block model {@code create:block/track/z_ortho}, while the ties
 * are wood grain painted by the top-face texture ({@code standard_track_mip}, v0.5..8.5) — <b>the
 * block model has no solid tie element at all</b>. So the correct shape of retarder track is "Create's
 * original model plus retarders", and any added face or uv change on the bed or rails breaks it.
 */
@EventBusSubscriber(modid = CreateRailwayEngineering.MODID, value = Dist.CLIENT)
public final class RetarderTrackClient {

    private RetarderTrackClient() {
    }

    /**
     * Set the track's render layer to {@link RenderType#cutoutMipped()}; this step decides whether the
     * textures look right.
     *
     * <p><b>Why it is mandatory:</b> the ballast top face uses {@code create:block/standard_track_mip},
     * which is not an ordinary texture but an alpha stencil: only rows with alpha=255 are real ballast,
     * the rest are "compression strips" with alpha=1 and RGB=(99,99,107). When Create registers
     * {@code track} in {@code AllBlocks} it attaches {@code addLayer(() -> RenderType.cutoutMipped())}
     * (BootstrapMethod #10 in the bytecode points straight at {@code RenderType.cutoutMipped}), so those
     * alpha=1 rows are discarded entirely and the stock track looks like separate horizontal ballast
     * strips with gaps in between.
     *
     * <p>We previously set no render layer and fell back to the default {@code solid} — solid ignores
     * alpha, so those alpha=1 rows were painted in their RGB as solid dark grey-blue strips, turning the
     * bed into "one flat grey slab plus a few dark bands" with the rail sides filled in as well, nothing
     * like the stock look. This is purely a render-state difference; identical model data does not help.
     */
    @SubscribeEvent
    public static void registerRenderLayers(FMLClientSetupEvent event) {
        // Must be called directly, not deferred with event.enqueueWork: setRenderLayer contains
        // Preconditions.checkState(ClientModLoader.isLoading()) and throws if called after loading ends.
        ItemBlockRenderTypes.setRenderLayer(
                ModBlocks.RETARDER_TRACK.get(), RenderType.cutoutMipped());
        CreateRailwayEngineering.LOGGER.info(
                "Retarder track render layer set to cutoutMipped (same as Create track)");
    }

    /**
     * Attach {@link TrackVisual} to this mod's BE type.
     *
     * <p>{@code neverSkipVanillaRender()} is required: the bed and rails are in the ordinary block
     * model, so returning true here and skipping vanilla rendering would leave only the curve segments
     * of the visualization layer.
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
                        "TrackVisual attached to create_railway_engineering:retarder_track");
            } catch (Throwable t) {
                // Do not take client startup down with it: straight track still renders fine, only the
                // curve / slope sections miss that layer of ties and rail segments (the block model is
                // still there). Leave one log line so it is obvious this link failed.
                CreateRailwayEngineering.LOGGER.error(
                        "Failed to attach TrackVisual; curve and slope sections will lack the visualization layer", t);
            }
        });
    }

    /**
     * Fallback path: when Flywheel visualization is unavailable, {@link TrackRenderer} draws the bezier
     * sections directly.
     *
     * <p>The generic is pinned to {@link TrackBlockEntity} explicitly: {@code TrackRenderer} is a
     * {@code SafeBlockEntityRenderer<TrackBlockEntity>}, and letting the compiler infer
     * {@code RetarderTrackBlockEntity} makes the return type mismatch (the renderer is in an input
     * position, i.e. contravariant) and fail to compile.
     */
    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        BlockEntityType<? extends TrackBlockEntity> type = ModBlockEntities.RETARDER_TRACK.get();
        event.<TrackBlockEntity>registerBlockEntityRenderer(type, context -> new TrackRenderer(context));
    }
}
