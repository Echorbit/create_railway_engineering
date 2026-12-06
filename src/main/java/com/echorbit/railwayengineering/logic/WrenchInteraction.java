package com.echorbit.railwayengineering.logic;

import com.echorbit.railwayengineering.block.RetarderPotBlock;
import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.block.SectionSensorBlock;
import com.echorbit.railwayengineering.block.SensorTrackBlock;
import com.echorbit.railwayengineering.block.StopMarkerBlock;
import com.echorbit.railwayengineering.blockentity.RetarderPotBlockEntity;
import com.echorbit.railwayengineering.blockentity.RetarderTrackBlockEntity;
import com.echorbit.railwayengineering.blockentity.SectionSensorBlockEntity;
import com.echorbit.railwayengineering.blockentity.SensorTrackBlockEntity;
import com.echorbit.railwayengineering.blockentity.StopMarkerBlockEntity;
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
 * Wrench interaction: critical-speed step change, speed-unit switch and pot removal, all with Create's
 * wrench only.
 *
 * <p>The split follows Create's own habit — wrench right-click is "adjust", sneak + wrench is "remove":
 * <ul>
 *   <li>Not sneaking + wrench on a speed section: switch the display unit between m/s and km/h. The
 *       reading does not change, only how it is written out;</li>
 *   <li>Not sneaking + wrench on a retarder: advance the critical-speed step. Shared by trackside pots
 *       and track-mounted pots. A wrench is required so an empty-hand misclick cannot scramble the steps
 *       of a whole line;</li>
 *   <li>Sneaking + wrench on a retarder: take off a pot that was "fitted afterwards" (drops one Retarder
 *       Pot item) and restore the block to Create's ordinary straight track, carrying shape / HAS_BE /
 *       waterlogged over unchanged so the track graph stays intact. An integrated one (laid with Retarder
 *       Track) cannot be removed; the player is told to break the whole block, otherwise the track would be
 *       torn apart.</li>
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

        // ---------------------------------------------------------- Speed section
        if (state.getBlock() instanceof SensorTrackBlock sensor) {
            // Only the speed section has a unit; the track scale reads mass and has nothing to switch.
            // Sneak is Create's "pick the block up" gesture, so it is left alone.
            if (sensor.kind() != SensorKind.SPEED
                    || (player != null && player.isShiftKeyDown())) {
                return;
            }
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.SUCCESS);
            if (!level.isClientSide && level.getBlockEntity(pos) instanceof SensorTrackBlockEntity be) {
                announceUnit(level, pos, player, be.cycleUnit());
            }
            return;
        }

        // ---------------------------------------------------------- Section sensor
        if (state.getBlock() instanceof SectionSensorBlock) {
            // Sneak is Create's "pick the block up" gesture, so it is left alone. Not sneaking cycles
            // the section name: a yard names its tracks (3G, 5G) and a section that reports occupancy
            // has to be identifiable from the ground, without opening anything.
            if (player != null && player.isShiftKeyDown()) {
                return;
            }
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.SUCCESS);
            if (!level.isClientSide && level.getBlockEntity(pos) instanceof SectionSensorBlockEntity be) {
                announceSection(level, pos, player, be.cycleName());
            }
            return;
        }

        // ---------------------------------------------------------- Stop marker
        if (state.getBlock() instanceof StopMarkerBlock) {
            // Sneak is Create's "pick the block up" gesture, so it is left alone. Not sneaking
            // cycles the deceleration step: it is the one number a driver tunes against the ground,
            // and it is easier to click four steps than to type a value into anything.
            if (player != null && player.isShiftKeyDown()) {
                return;
            }
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.SUCCESS);
            if (!level.isClientSide && level.getBlockEntity(pos) instanceof StopMarkerBlockEntity marker) {
                announceDecel(level, pos, player, marker.cycleStep());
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

    /** Feedback after a successful change: the new step (m/s) plus the wrench-turning sound. */
    private static void announce(Level level, BlockPos pos, Player player, double blocksPerTick) {
        AllSoundEvents.WRENCH_ROTATE.playOnServer(level, pos, 0.6f, 1.0f);
        if (player == null) {
            return;
        }
        double mps = RetarderDrive.blocksPerTickToMps(blocksPerTick);
        player.displayClientMessage(
                Component.translatable("message.create_railway_engineering.pot_critical",
                        String.format(Locale.ROOT, "%.1f", mps)), true);
    }

    /**
     * Feedback after a unit switch.
     *
     * <p>The message states the unit, not the reading: the reading is already on the panel behind the
     * goggles and on the next row down, and printing it here would make a display preference look like
     * a measurement.
     */
    private static void announceUnit(Level level, BlockPos pos, Player player, SpeedUnit unit) {
        AllSoundEvents.WRENCH_ROTATE.playOnServer(level, pos, 0.6f, 1.0f);
        if (player == null) {
            return;
        }
        player.displayClientMessage(
                Component.translatable("message.create_railway_engineering.speed_unit", unit.label()), true);
    }

    /**
     * Feedback after a section name change.
     *
     * <p>The message states the new name, not the new reading: what changed is the label. The
     * occupancy behind it is on the panel, and printing it here would make a naming action look like
     * a measurement.
     */
    private static void announceSection(Level level, BlockPos pos, Player player, int nameIndex) {
        AllSoundEvents.WRENCH_ROTATE.playOnServer(level, pos, 0.6f, 1.0f);
        if (player == null) {
            return;
        }
        player.displayClientMessage(
                Component.translatable("message.create_railway_engineering.section_name",
                        nameIndex + "G"), true);
    }

    /** Feedback after a deceleration step change. */
    private static void announceDecel(Level level, BlockPos pos, Player player, double decel) {
        AllSoundEvents.WRENCH_ROTATE.playOnServer(level, pos, 0.6f, 1.0f);
        if (player == null) {
            return;
        }
        player.displayClientMessage(
                Component.translatable("message.create_railway_engineering.stop_decel",
                        String.format(Locale.ROOT, "%.1f", decel)), true);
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
