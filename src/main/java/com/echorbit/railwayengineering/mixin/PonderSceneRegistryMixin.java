package com.echorbit.railwayengineering.mixin;

import com.echorbit.railwayengineering.CreateRailwayEngineering;
import com.simibubi.create.content.trains.track.TrackBlock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import net.createmod.ponder.api.registration.StoryBoardEntry;
import net.createmod.ponder.foundation.registration.PonderSceneRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Keeps the tracking scenes off this mod's track blocks: they were never this mod's scenes.
 *
 * <p><b>Where the button came from.</b> None of this mod's code mentions ponder. Create's own
 * registration does, and it registers the three scenes for laying track (<em>placement</em>,
 * <em>portal</em>, <em>chunks</em>) not against one item but against
 * {@code TrackMaterial.allBlocks()}, which is every material in {@code TrackMaterial.ALL}
 * mapped to its block supplier. A {@code TrackMaterial} puts itself into that map from its own
 * constructor, which is exactly what makes laying resolve a material to a block, so every block this
 * mod makes into a track material - the retarder, the controlled retarder, the speed section, the
 * weighing section, the section sensor and the stop marker - ends up in that list. The scenes then
 * hang off those six items, and the tooltip says "hold W to ponder" over a stop marker.
 *
 * <p><b>Why it is wrong the moment it opens.</b> The scenes build their own stage: plain
 * {@code create:track} laid between two points, a portal, chunk boundaries. The subject item is only
 * the icon in the corner. A player who holds W on the retarder is shown how vanilla Create track is
 * laid - not what a retarder is, and not anything this mod does. An idle button that teaches the
 * wrong subject is worse than no button at all, which is why this mod has no scenes of its own yet.
 *
 * <p><b>Why the question and not the registration.</b> The list is walked once, during Create's
 * plugin registration, and the entries are keyed by item id inside a {@code Multimap} with no public
 * way to take one out. Refusing the question - {@code doScenesExistForId}, the single call both the
 * tooltip and {@code PonderUI.of} go through - is one point instead of a reflection into a private
 * field, and it cannot leave a half-registered index behind.
 *
 * <p><b>Narrow on purpose.</b> Only ids in this mod's namespace, and only where the id names a
 * {@link TrackBlock}. That is the exact set Create borrowed, so a scene this mod writes later for,
 * say, the ATC unit - or a scene of its own on a track block, once there is one - still shows. The
 * day this mod has scenes for its track, this mixin is what has to go, and the check is written so
 * that day is visible rather than silent.
 *
 * <p><b>Optional on purpose.</b> The config carries {@code defaultRequire: 0}: if ponder renames the
 * method, the mod still loads and the wrong button comes back rather than the game refusing to
 * start.
 */
@Mixin(PonderSceneRegistry.class)
public abstract class PonderSceneRegistryMixin {

    @Inject(
            method = "doScenesExistForId(Lnet/minecraft/resources/ResourceLocation;)Z",
            at = @At("HEAD"),
            cancellable = true)
    private void railwayengineering$refuseBorrowedTrackScenes(
            ResourceLocation id, CallbackInfoReturnable<Boolean> cir) {
        if (railwayengineering$isBorrowed(id)) {
            cir.setReturnValue(false);
        }
    }

    /**
     * The second door: the ponder index lists what it is given, and would still offer these items.
     *
     * <p>{@code getRegisteredEntries} is the plain view of the multimap, so the index screen and
     * anything else that enumerates scenes rather than asking about one item go through it. Dropping
     * the same ids here keeps the two answers the same - a scene that cannot be opened should not be
     * advertised in a list.
     */
    @Inject(method = "getRegisteredEntries", at = @At("RETURN"), cancellable = true)
    private void railwayengineering$dropBorrowedTrackEntries(
            CallbackInfoReturnable<Collection<Map.Entry<ResourceLocation, StoryBoardEntry>>> cir) {
        Collection<Map.Entry<ResourceLocation, StoryBoardEntry>> all = cir.getReturnValue();
        if (all == null) {
            return;
        }
        List<Map.Entry<ResourceLocation, StoryBoardEntry>> kept = new ArrayList<>(all.size());
        for (Map.Entry<ResourceLocation, StoryBoardEntry> entry : all) {
            if (!railwayengineering$isBorrowed(entry.getKey())) {
                kept.add(entry);
            }
        }
        if (kept.size() != all.size()) {
            cir.setReturnValue(kept);
        }
    }

    /** Whether this id is one of this mod's own track blocks, and so carries Create's borrowed scenes. */
    @Unique
    private static boolean railwayengineering$isBorrowed(ResourceLocation id) {
        if (!CreateRailwayEngineering.MODID.equals(id.getNamespace())) {
            return false;
        }
        Block block = BuiltInRegistries.BLOCK.get(id);
        return block instanceof TrackBlock;
    }
}
