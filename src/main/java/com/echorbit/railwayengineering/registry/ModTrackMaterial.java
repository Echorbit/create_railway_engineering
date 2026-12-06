package com.echorbit.railwayengineering.registry;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.simibubi.create.content.trains.track.TrackMaterial;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Ingredient;

/**
 * The {@link TrackMaterial} for this mod's track.
 *
 * <p><b>Why it is required:</b> Create's track laying ({@code TrackPlacement.placeTracks}) does not take the
 * block from the held item but from {@code TrackMaterial.getBlock()}:
 *
 * <pre>
 *   copyProperties(placementState, placementInfo.trackMaterial.getBlock().defaultBlockState())
 * </pre>
 *
 * <p>So as long as this mod's block is attached to {@link TrackMaterial#ANDESITE}, whatever the player holds,
 * what gets laid is always {@code create:track} with not a single retarder. Giving it a material of its own makes
 * laying, bezier connections, the track graph and the connection material in the save all resolve to this mod's
 * block, with no need to swap blocks afterwards.
 *
 * <p>The {@code TrackMaterial} constructor registers the instance into {@code TrackMaterial.ALL} itself, so
 * connections in a save deserialise back by id; an unknown id falls back to andesite rather than crashing.
 *
 * <p>The model reuses the andesite track's segmented model: this mod's own blockstate model already draws the
 * whole block, and the bezier between segments only fills the seams.
 */
public final class ModTrackMaterial {

    private static final ResourceLocation ID =
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "retarder");

    private static final ResourceLocation PARTICLE =
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "block/retarder_rust");

    /** The track material. Needed when the block is constructed, so it must be evaluated before {@link ModBlocks#RETARDER_TRACK}. */
    public static final TrackMaterial RETARDER = new TrackMaterial(
            ID,
            "retarder",
            () -> () -> ModBlocks.RETARDER_TRACK.get(),     // material → block: this is what laying resolves
            PARTICLE,
            Ingredient.EMPTY,                               // ties / rail stock only feed recipe generation, not used here
            Ingredient.EMPTY,
            TrackMaterial.TrackType.STANDARD,
            () -> () -> TrackMaterial.ANDESITE.getModelHolder());

    /**
     * Controlled retarder track. A separate material for the usual reason: a save records the
     * connection material by id, so the block a run was laid with has to resolve back to itself.
     */
    public static final TrackMaterial CONTROLLED = new TrackMaterial(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "controlled"),
            "controlled",
            () -> () -> ModBlocks.CONTROLLED_RETARDER_TRACK.get(),
            PARTICLE,
            Ingredient.EMPTY,
            Ingredient.EMPTY,
            TrackMaterial.TrackType.STANDARD,
            () -> () -> TrackMaterial.ANDESITE.getModelHolder());

    /** Speed section. Same shape of material as the retarder track: its own id, the block resolved by it. */
    public static final TrackMaterial SPEED = new TrackMaterial(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "speed"),
            "speed",
            () -> () -> ModBlocks.SPEED_TRACK.get(),
            PARTICLE,
            Ingredient.EMPTY,
            Ingredient.EMPTY,
            TrackMaterial.TrackType.STANDARD,
            () -> () -> TrackMaterial.ANDESITE.getModelHolder());

    /** Weighing section. A separate material so a save records which block a connection belongs to. */
    public static final TrackMaterial WEIGH = new TrackMaterial(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "weigh"),
            "weigh",
            () -> () -> ModBlocks.WEIGH_TRACK.get(),
            PARTICLE,
            Ingredient.EMPTY,
            Ingredient.EMPTY,
            TrackMaterial.TrackType.STANDARD,
            () -> () -> TrackMaterial.ANDESITE.getModelHolder());

    /**
     * Section sensor. A separate material for the usual reason -- a save records the connection
     * material by id, so the block a run was laid with has to resolve back to itself -- and one more:
     * a section sensor has to be laid as a sensor, not silently replaced by plain track, because the
     * boundary between two sections is a physical block.
     */
    public static final TrackMaterial SECTION = new TrackMaterial(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "section"),
            "section",
            () -> () -> ModBlocks.SECTION_SENSOR.get(),
            PARTICLE,
            Ingredient.EMPTY,
            Ingredient.EMPTY,
            TrackMaterial.TrackType.STANDARD,
            () -> () -> TrackMaterial.ANDESITE.getModelHolder());

    /**
     * Stop marker. A material of its own for the usual reason -- a save records the connection
     * material by id, so the block a run was laid with has to resolve back to itself -- and one
     * more: a marker is a fixed point on the line, so it must be laid as a marker and never
     * silently replaced by plain track.
     */
    public static final TrackMaterial STOP = new TrackMaterial(
            ResourceLocation.fromNamespaceAndPath(CreateRailwayEngineering.MODID, "stop"),
            "stop",
            () -> () -> ModBlocks.STOP_MARKER.get(),
            PARTICLE,
            Ingredient.EMPTY,
            Ingredient.EMPTY,
            TrackMaterial.TrackType.STANDARD,
            () -> () -> TrackMaterial.ANDESITE.getModelHolder());

    private ModTrackMaterial() {
    }
}
