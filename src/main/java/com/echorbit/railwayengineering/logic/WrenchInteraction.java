package com.echorbit.railwayengineering.logic;

import com.echorbit.railwayengineering.block.RetarderPotBlock;
import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.blockentity.RetarderPotBlockEntity;
import com.echorbit.railwayengineering.blockentity.RetarderTrackBlockEntity;
import com.echorbit.railwayengineering.registry.ModItems;
import com.simibubi.create.AllSoundEvents;
import com.simibubi.create.content.equipment.wrench.WrenchItem;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/**
 * Wrench interaction: critical-speed step change and pot removal, all with Create's wrench only.
 *
 * <p>The split follows Create's own habit — wrench right-click is "adjust", sneak + wrench is "remove":
 * <ul>
 *   <li>Not sneaking + wrench: advance the critical-speed step. Shared by trackside pots and
 *       track-mounted pots. A wrench is required so an empty-hand misclick cannot scramble the steps of
 *       a whole line;</li>
 *   <li>Sneaking + wrench: take off a pot that was "fitted afterwards" (drops one Retarder Pot item) and
 *       restore the block to Create's ordinary straight track, carrying shape / HAS_BE / waterlogged over
 *       unchanged so the track graph stays intact. An integrated one (laid with Retarder Track) cannot be
 *       removed; the player is told to break the whole block, otherwise the track would be torn apart.</li>
 * </ul>
 *
 * <p>{@code RightClickBlock} is used rather than overriding {@code Block#useItemOn}: a wrench is item
 * behaviour, and an item's {@code useOn} runs before the block's {@code useItemOn}, so without
 * intercepting here it never reaches us.
 */
public final class WrenchInteraction {
    private WrenchInteraction() {
    }

    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        // Main hand only, so a wrench in the off hand does not trigger it twice
        if (event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        if (!(event.getItemStack().getItem() instanceof WrenchItem)) {
            return;
        }
        Level level = event.getLevel();
        BlockPos pos = event.getPos();
        BlockState state = level.getBlockState(pos);
        Player player = event.getEntity();

        // ---------------------------------------------------------- Trackside pot
        if (state.getBlock() instanceof RetarderPotBlock) {
            // Intercept the wrench's own logic first (it would rotate the FacingBlock), so both sides behave the same
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.SUCCESS);
            if (!level.isClientSide && level.getBlockEntity(pos) instanceof RetarderPotBlockEntity pot) {
                announce(level, pos, player, pot.cycleCritical());
            }
            return;
        }

        // ---------------------------------------------------------- Track-mounted pot
        if (!(state.getBlock() instanceof RetarderTrackBlock)) {
            return;
        }
        // Blocks laid by older versions may have no block entity (HAS_BE=false), so repair it before adjusting
        if (!level.isClientSide) {
            RetarderTrackBlock.ensureBlockEntity(level, pos);
            state = level.getBlockState(pos);
        }
        boolean mounted = state.getValue(RetarderTrackBlock.MOUNTED);

        if (player != null && player.isShiftKeyDown()) {
            // Sneak = remove. An integrated pot and its track were placed together, so removing it would
            // break the track, hence only a hint is given
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.SUCCESS);
            if (level.isClientSide) {
                return;
            }
            if (!mounted) {
                if (player != null) {
                    player.displayClientMessage(
                            Component.translatable("message.create_railway_engineering.pot_fixed"), true);
                }
                return;
            }
            unmount(level, pos, state, player);
            return;
        }

        // Not sneaking = adjust the step
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof RetarderTrackBlockEntity track) {
            announce(level, pos, player, track.cycleCritical());
        }
    }

    /** Feedback after a successful change: the new step (km/h) plus the wrench-turning sound. */
    private static void announce(Level level, BlockPos pos, Player player, double blocksPerTick) {
        AllSoundEvents.WRENCH_ROTATE.playOnServer(level, pos, 0.6f, 1.0f);
        if (player == null) {
            return;
        }
        double kmh = RetarderDrive.blocksPerTickToKmh(blocksPerTick);
        player.displayClientMessage(
                Component.translatable("message.create_railway_engineering.pot_critical",
                        String.format(Locale.ROOT, "%.1f", kmh)), true);
    }

    /** Take off a pot that was fitted afterwards: swap the block back to Create's plain straight track and drop one pot. */
    private static void unmount(Level level, BlockPos pos, BlockState state, Player player) {
        // A real bezier connection on this block means hands off: removing the block entity would tear the
        // curve / slope connection. A block that had pots fitted normally is a HAS_BE=false straight line
        // and never reaches here, but other mods' tracks could produce an unexpected combination.
        if (level.getBlockEntity(pos) instanceof TrackBlockEntity be && !be.getConnections().isEmpty()) {
            if (player != null) {
                player.displayClientMessage(
                        Component.translatable("message.create_railway_engineering.pot_jointed"), true);
            }
            return;
        }

        // Look create:track up in the registry directly rather than through AllBlocks — that would drag in
        // registrate's BlockEntry type, absent from the offline compile classpath, and all that is needed
        // here is the plain track.
        Block track = BuiltInRegistries.BLOCK.get(
                ResourceLocation.fromNamespaceAndPath("create", "track"));

        // HAS_BE must be restored to false. Fitting pots forces it to true (the retarders tick and need a
        // save slot), but that true is a "false signal" for an ordinary straight track: RetarderPotItem
        // reads HAS_BE as "this block carries a curve / slope joint", so once the pots are off they could
        // never be fitted again. Vanilla straight track has HAS_BE=false anyway (TrackPlacement writes no
        // BezierConnection for a level straight line), so it has to be restored here.
        BlockState plain = track.defaultBlockState()
                .setValue(TrackBlock.SHAPE, state.getValue(TrackBlock.SHAPE))
                .setValue(TrackBlock.HAS_BE, Boolean.FALSE)
                .setValue(TrackBlock.WATERLOGGED, state.getValue(TrackBlock.WATERLOGGED));
        level.setBlock(pos, plain, Block.UPDATE_ALL);
        Block.popResource(level, pos, new ItemStack(ModItems.RETARDER_POT.get()));
        AllSoundEvents.WRENCH_REMOVE.playOnServer(level, pos);
    }
}
