package com.echorbit.railwayengineering.mixin;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.simibubi.create.content.trains.track.TrackBlock;
import net.createmod.ponder.api.registration.StoryBoardEntry;
import net.createmod.ponder.foundation.registration.PonderSceneRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps the track-laying scenes Create lends out off this mod's track blocks, and only those.
 *
 * <p><b>Where the borrowed scenes come from.</b> Create registers the three scenes for laying track
 * (<em>placement</em>, <em>portal</em>, <em>chunks</em>) not against one item but against
 * {@code TrackMaterial.allBlocks()}, which is every material in {@code TrackMaterial.ALL} mapped to
 * its block supplier. A {@code TrackMaterial} puts itself into that map from its own constructor, so
 * every block this mod makes into a material - the retarder, the controlled retarder, the speed
 * section, the weighing section, the section sensor and the stop marker - is in that list too.
 *
 * <p><b>Why they have to go.</b> Those scenes build their own stage: plain {@code create:track} laid
 * between two points, a portal, chunk boundaries. The item is only the icon in the corner. A player
 * who holds W on a stop marker and gets shown how vanilla track is laid has been taught the wrong
 * subject, and this mod has scenes of its own for four of those six blocks - scenes that would then
 * sit in a list beside three that do not belong.
 *
 * <p><b>Why the entry and not the item.</b> The question "does this item have scenes" is one boolean
 * for the whole item, so refusing it would also refuse this mod's own scenes on the same block. The
 * registry is written one entry at a time through {@code addStoryBoard}, and an entry carries the mod
 * that registered it: Create's entries say {@code create}, this mod's say
 * {@code create_railway_engineering}. Dropping the entry before it reaches the multimap keeps the
 * question honest for every later caller, and leaves nothing half-registered to clean up.
 *
 * <p><b>Narrow on purpose.</b> Only entries registered by another mod, and only where the component
 * names a {@link TrackBlock} in this namespace. A compat addon writing a scene about one of these
 * blocks is untouched, and so is every block this mod owns that is not track.
 *
 * <p><b>Optional on purpose.</b> {@code require = 0}: if ponder moves the method, the mod still
 * loads and the borrowed scenes come back - a wrong button, not a game that refuses to start.
 */
@Mixin(PonderSceneRegistry.class)
public abstract class PonderSceneRegistryMixin {

    @Inject(
            method = "addStoryBoard(Lnet/createmod/ponder/api/registration/StoryBoardEntry;)V",
            at = @At("HEAD"),
            cancellable = true,
            require = 0)
    private void railwayengineering$refuseBorrowedTrackScenes(StoryBoardEntry entry, CallbackInfo ci) {
        if (railwayengineering$isBorrowed(entry)) {
            ci.cancel();
        }
    }

    /**
     * Whether this entry was registered by another mod about one of this mod's track blocks.
     *
     * <p>The component is an <em>item</em> id, so it is resolved through the item registry and then
     * through {@code Block.byItem} - reading the block registry with an item id works for every block
     * that has an item and silently misreads anything that does not.
     */
    @Unique
    private static boolean railwayengineering$isBorrowed(StoryBoardEntry entry) {
        if (CreateRailwayEngineering.MODID.equals(entry.getNamespace())) {
            return false;
        }
        ResourceLocation component = entry.getComponent();
        if (component == null || !CreateRailwayEngineering.MODID.equals(component.getNamespace())) {
            return false;
        }
        Item item = BuiltInRegistries.ITEM.get(component);
        return Block.byItem(item) instanceof TrackBlock;
    }
}
