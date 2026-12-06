package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.echorbit.railwayengineering.registry.ModBlocks;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import com.simibubi.create.content.trains.track.TrackRenderer;
import com.simibubi.create.content.trains.track.TrackVisual;
import dev.engine_room.flywheel.lib.visualization.SimpleBlockEntityVisualizer;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/**
 * Client wiring for the stop marker: the same three registrations Create's own track gets.
 *
 * <p>The render layer is the one that <b>must not be left out</b>. The model is Create's track model
 * with a marker appended, and its ballast top samples {@code create:block/standard_track_mip}, an
 * alpha stencil: on the default {@code solid} layer every transparent row is painted opaque and the
 * bed turns into a flat grey slab. That is a render-state difference, identical model data does not
 * help.
 *
 * <p>{@link TrackVisual} has to be attached by block entity type, because Flywheel resolves
 * visualizers by type and ignores inheritance. The marker tile itself is a straight-run shape and
 * draws from the block model, but the same block entity also carries Create's bezier connections
 * when a marker sits between two curved runs, and those need the visualizer. {@code neverSkipVanillaRender()}
 * keeps the block model drawing alongside.
 */
@EventBusSubscriber(modid = CreateRailwayEngineering.MODID, value = Dist.CLIENT)
public final class StopMarkerClient {

    private StopMarkerClient() {
    }

    /**
     * Must be called directly, not deferred: {@code setRenderLayer} asserts that client mod loading
     * has not finished and throws otherwise.
     */
    @SubscribeEvent
    public static void registerRenderLayers(FMLClientSetupEvent event) {
        ItemBlockRenderTypes.setRenderLayer(ModBlocks.STOP_MARKER.get(), RenderType.cutoutMipped());
    }

    @SubscribeEvent
    public static void registerVisualizers(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            try {
                SimpleBlockEntityVisualizer.builder(ModBlockEntities.STOP_MARKER.get())
                        .factory((ctx, be, partialTick) -> new TrackVisual(ctx, be, partialTick))
                        .neverSkipVanillaRender()
                        .apply();
                CreateRailwayEngineering.LOGGER.info(
                        "TrackVisual attached to create_railway_engineering:stop_marker");
            } catch (Throwable t) {
                // The marker still renders as a block model; only a bezier next to a curve loses its layer
                CreateRailwayEngineering.LOGGER.error(
                        "Failed to attach TrackVisual to stop_marker", t);
            }
        });
    }

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        // Same renderer as every other track here. The generic is pinned to TrackBlockEntity: the
        // renderer is a SafeBlockEntityRenderer<TrackBlockEntity> and is consumed in an input
        // position, so letting the compiler infer the subtype fails.
        event.<TrackBlockEntity>registerBlockEntityRenderer(
                ModBlockEntities.STOP_MARKER.get(), context -> new TrackRenderer(context));
    }
}
