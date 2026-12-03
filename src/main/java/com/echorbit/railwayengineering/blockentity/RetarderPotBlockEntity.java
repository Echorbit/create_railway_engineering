package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.block.RetarderPotBlock;
import com.echorbit.railwayengineering.logic.LoadSnapshot;
import com.echorbit.railwayengineering.logic.ProbeReport;
import com.echorbit.railwayengineering.logic.RetarderDrive;
import com.echorbit.railwayengineering.logic.TrainLoad;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Block entity of a trackside retarder pot.
 *
 * <p>It does not judge speed itself: detection and braking are all delegated to {@link RetarderDrive}.
 * This class only writes the result into the blockstate, adds the thud of a cap seating, and saves / loads.
 *
 * <p>Only SimuRail's physical bogeys are recognised: vanilla Create contraption trains have no rigid body
 * a brake force could be applied to, so they are not detected and no adaptation is attempted.
 */
public class RetarderPotBlockEntity extends BlockEntity implements IHaveGoggleInformation {
    private static final String TAG_STEP = "critical_step";
    private static final String TAG_PRESS = "press_ticks";

    /** Key prefix of the goggles panel rows, sharing the same wording as the track version. */
    private static final String GOGGLE = "create_railway_engineering.goggles.";

    private final RetarderDrive drive = new RetarderDrive();

    /** Data of the last train that passed. The panel reads it, so it is sent down with the sync packet. */
    private final LoadSnapshot load = new LoadSnapshot();
    /** The bogey last computed, to avoid recomputing every tick. */
    private BlockEntity loadFor;

    public RetarderPotBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.RETARDER_POT.get(), pos, state);
    }

    public double criticalSpeed() {
        return drive.criticalSpeed();
    }

    public double cycleCritical() {
        double speed = drive.cycleCritical();
        setChanged();
        // The step lives in the block entity, and the client goggles panel only learns about a change from
        // this data. A plain BlockEntity sends no update packet by default, hence getUpdatePacket /
        // getUpdateTag below.
        syncToClient();
        return speed;
    }

    /**
     * Engineer's Goggles panel (trackside pot).
     *
     * <p>Shares the {@code create_railway_engineering.goggles.*} wording with the track version; only the
     * last line differs, since the trackside one has no "integrated / fitted later" distinction. Create's
     * {@code GoggleOverlayRenderer} only calls this method for block entities that are
     * {@code instanceof IHaveGoggleInformation} and while the player wears goggles.
     */
    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        BlockState state = getBlockState();
        if (!(state.getBlock() instanceof RetarderPotBlock)) {
            return false;
        }
        tooltip.add(row(Component.translatable(GOGGLE + "step",
                drive.criticalStep() + 1, RetarderDrive.POT_CRITICAL_STEPS.length)));
        tooltip.add(row(Component.translatable(GOGGLE + "critical", kmh())));
        tooltip.add(row(Component.translatable(GOGGLE
                + (state.getValue(RetarderPotBlock.PRESSED) ? "cap.down" : "cap.up"))));
        tooltip.add(row(Component.translatable(GOGGLE
                + (state.getValue(RetarderPotBlock.ACTIVE) ? "working.on" : "working.off"))));
        // The same load snapshot as the track version: style, axle count, this bogey / axle load, this car
        // and the whole train
        load.addRows(tooltip, GOGGLE);
        return true;
    }

    /** One row of the panel: the same indent and grey as Create's {@code forGoggles}. */
    private static Component row(Component value) {
        return Component.literal(" ").append(value).withStyle(ChatFormatting.GRAY);
    }

    private String kmh() {
        return String.format(Locale.ROOT, "%.1f", RetarderDrive.blocksPerTickToKmh(drive.criticalSpeed()));
    }

    private void syncToClient() {
        Level level = getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        BlockState state = getBlockState();
        level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
    }

    /** A plain BlockEntity does not send its data to the client by default; the goggles panel needs the step, so wire it up. */
    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    public static void tick(Level level, BlockPos pos, BlockState state, RetarderPotBlockEntity be) {
        if (level.isClientSide) {
            return;
        }
        Direction track = state.getValue(RetarderPotBlock.FACING);
        RetarderDrive.State st = be.drive.tick(level, pos, track);

        // Recompute the load whenever a new train has just passed (the same algorithm as the track version,
        // cached per bogey so one train passing several devices does not re-sum a whole sub-level's mass).
        BlockEntity passing = be.drive.lastBogey();
        if (passing != null && passing != be.loadFor) {
            be.loadFor = passing;
            be.load.apply(TrainLoad.of(level, passing, track.getStepX(), track.getStepZ()));
            be.syncToClient();
        }

        // Write both properties at once: two separate setBlock calls would each fire a neighbour update
        BlockState want = state
                .setValue(RetarderPotBlock.ACTIVE, st.braking())
                .setValue(RetarderPotBlock.PRESSED, st.pressed());
        if (want != state) {
            boolean landing = st.pressed() && !state.getValue(RetarderPotBlock.PRESSED);
            level.setBlock(pos, want, Block.UPDATE_ALL);
            if (landing) {
                // A muffled thud as the cap seats, kept quiet so a long row does not get noisy
                level.playSound(null, pos, SoundEvents.METAL_PRESSURE_PLATE_CLICK_ON,
                        SoundSource.BLOCKS, 0.22f, 1.6f);
            }
        }
    }

    /** Body of {@code /create_railway_engineering pot probe}. */
    public static List<Component> probe(Level level, BlockPos pos, BlockState state) {
        if (!(level.getBlockEntity(pos) instanceof RetarderPotBlockEntity be)) {
            return List.of(Component.translatable(ProbeReport.KEY + "not.pot"));
        }
        Direction track = state.getValue(RetarderPotBlock.FACING);
        Component stateLine = Component.translatable(ProbeReport.KEY + "state.pot",
                state.getValue(RetarderPotBlock.ACTIVE), state.getValue(RetarderPotBlock.PRESSED));
        return ProbeReport.build(level, pos, track, be.drive.criticalStep(),
                be.criticalSpeed(), state.getBlock().getDescriptionId(), stateLine);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt(TAG_STEP, drive.criticalStep());
        tag.putInt(TAG_PRESS, drive.pressTicks());
        load.write(tag);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        drive.setCriticalStep(tag.getInt(TAG_STEP));
        drive.setPressTicks(tag.getInt(TAG_PRESS));
        load.read(tag);
    }

    @Override
    public void setRemoved() {
        if (level != null && !level.isClientSide) {
            drive.releaseAll(worldPosition);
        }
        super.setRemoved();
    }
}
