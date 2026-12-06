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
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/**
 * Client wiring for the two measuring sections.
 *
 * <p>Separate from {@code RetarderTrackClient} rather than folded into it: these are different
 * blocks with their own block entity types, and the retarder wiring works — there is no reason to
 * touch it while adding two more.
 *
 * <p>The three registrations are the same three Create's own track gets, and each one is needed for
 * a different reason:
 * <ul>
 *   <li><b>Render layer {@code cutoutMipped}</b> — the copied track model uses
 *       {@code create:block/standard_track_mip} for the ballast top, an alpha stencil: only rows with
 *       alpha=255 are real ballast, the rest are RGB(99,99,107) at alpha=1. On the default
 *       {@code solid} layer those rows are painted as opaque dark strips and the bed turns into a
 *       flat grey slab. This is a render-state difference; identical model data does not help.</li>
 *   <li><b>{@link TrackVisual}</b> — Flywheel resolves visualizers by {@code BlockEntityType} and
 *       ignores inheritance, so extending {@code TrackBlockEntity} does not make Create's
 *       {@code TrackVisual} apply. Without it, the bezier part of a curve or slope (ties and rail
 *       segments drawn from {@code tie.obj} / {@code segment_*.obj}) is missing — only the block
 *       model remains, which covers straight runs and nothing else. {@code neverSkipVanillaRender()}
 *       is required because the bed and rails are in the ordinary block model.</li>
 *   <li><b>{@link TrackRenderer}</b> — the fallback when no visualization is available. It checks
 *       {@code supportsVisualization} first and steps aside, so the two paths never double-draw. The
 *       generic is pinned to {@link TrackBlockEntity} on purpose: the renderer is a
 *       {@code SafeBlockEntityRenderer<TrackBlockEntity>} and is consumed in an input position, so
 *       letting the compiler infer the subtype fails.</li>
 * </ul>
 */
@EventBusSubscriber(modid = CreateRailwayEngineering.MODID, value = Dist.CLIENT)
public final class SensorTrackClient {

    private SensorTrackClient() {
    }

    /**
     * Must be called directly, not deferred: {@code setRenderLayer} contains
     * {@code Preconditions.checkState(ClientModLoader.isLoading())} and throws if loading has ended.
     */
    @SubscribeEvent
    public static void registerRenderLayers(FMLClientSetupEvent event) {
        ItemBlockRenderTypes.setRenderLayer(ModBlocks.SPEED_TRACK.get(), RenderType.cutoutMipped());
        ItemBlockRenderTypes.setRenderLayer(ModBlocks.WEIGH_TRACK.get(), RenderType.cutoutMipped());
        ItemBlockRenderTypes.setRenderLayer(ModBlocks.SECTION_SENSOR.get(), RenderType.cutoutMipped());
        CreateRailwayEngineering.LOGGER.info(
                "Measuring section render layers set to cutoutMipped (same as Create track)");
    }

    @SubscribeEvent
    public static void registerVisualizers(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            visualizer("speed_track", ModBlockEntities.SPEED_TRACK.get());
            visualizer("weigh_track", ModBlockEntities.WEIGH_TRACK.get());
            visualizer("section_sensor", ModBlockEntities.SECTION_SENSOR.get());
        });
    }

    /**
     * One visualizer, with the failure contained.
     *
     * <p>If it throws, the section still renders as a block model on straight runs — only the curve
     * and slope sections lose that layer of ties and rail segments. Taking client startup down over
     * it would be worse, so the error is logged and the game carries on.
     */
    private static <T extends TrackBlockEntity> void visualizer(String name, BlockEntityType<T> type) {
        try {
            SimpleBlockEntityVisualizer.builder(type)
                    .factory((ctx, be, partialTick) -> new TrackVisual(ctx, be, partialTick))
                    .neverSkipVanillaRender()
                    .apply();
            CreateRailwayEngineering.LOGGER.info("TrackVisual attached to create_railway_engineering:{}", name);
        } catch (Throwable t) {
            CreateRailwayEngineering.LOGGER.error(
                    "Failed to attach TrackVisual to {}; its curve and slope sections will lack the visualization layer",
                    name, t);
        }
    }

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        register(event, ModBlockEntities.SPEED_TRACK.get());
        register(event, ModBlockEntities.WEIGH_TRACK.get());
        // The section sensor carries no frequency slots either, so it takes the same plain track
        // renderer as everything else here.
        event.<TrackBlockEntity>registerBlockEntityRenderer(
                ModBlockEntities.SECTION_SENSOR.get(), context -> new TrackRenderer(context));
    }

    private static void register(EntityRenderersEvent.RegisterRenderers event,
                                 BlockEntityType<? extends TrackBlockEntity> type) {
        // Create's own track renderer. The frequency addresses live in a menu and are not drawn as
        // items on the track: two stacks hovering over the rails in mid-air looked like debris left
        // on the ballast, and the address is visible where a player sets it -- in the editor.
        event.<TrackBlockEntity>registerBlockEntityRenderer(type, context -> new TrackRenderer(context));
    }
}
