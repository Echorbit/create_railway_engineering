package com.echorbit.railwayengineering.blockentity;

import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.logic.LoadSnapshot;
import com.echorbit.railwayengineering.logic.ProbeReport;
import com.echorbit.railwayengineering.logic.RetarderDrive;
import com.echorbit.railwayengineering.logic.TrainLoad;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.simibubi.create.api.equipment.goggles.IHaveGoggleInformation;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Block entity of a track-mounted retarder: braking and cap animation, plus Create's bezier
 * connection storage.
 *
 * <p>Extending {@code TrackBlockEntity} is mandatory: this block can be laid as track, and after a
 * curve is laid {@code TrackPlacement} writes the {@code BezierConnection} into the block entity at
 * that position, after an {@code instanceof TrackBlockEntity} check. Without the inheritance, curves
 * and slopes would "lay but not connect", leaving the track graph broken.
 *
 * <p>Detection and braking are delegated to {@link RetarderDrive}, sharing the same logic as the
 * trackside pot.
 */
public class RetarderTrackBlockEntity extends TrackBlockEntity implements IHaveGoggleInformation {
    private static final String TAG_STEP = "critical_step";
    private static final String TAG_PRESS = "press_ticks";
    private static final String TAG_BRAKE = "braking";

    /** Key prefix of the goggles panel rows; the wording lives in the language files. */
    private static final String GOGGLE = "create_railway_engineering.goggles.";

    private final RetarderDrive drive = new RetarderDrive();

    /**
     * Whether the last tick applied any braking. This value must be synced to the client, otherwise
     * the goggles panel cannot read it; whether the caps are pressed is already covered by the
     * {@code PRESSED} blockstate, so it need not be synced.
     */
    private boolean braking;

    /** Data of the last train that passed. The panel reads it, so it is synced with the clientPacket. */
    private final LoadSnapshot load = new LoadSnapshot();
    /** The bogey last computed, to avoid recomputing every tick. */
    private BlockEntity loadFor;

    public RetarderTrackBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.RETARDER_TRACK.get(), pos, state);
    }

    public double criticalSpeed() {
        return drive.criticalSpeed();
    }

    public double cycleCritical() {
        double speed = drive.cycleCritical();
        // The step lives in the block entity, and the client panel only learns about a change through
        // the clientPacket copy of the NBT.
        notifyUpdate();
        return speed;
    }

    /**
     * Engineer's Goggles panel.
     *
     * <p>Following Create: {@code GoggleOverlayRenderer.renderOverlay} checks the block entity under
     * the cursor for {@code instanceof IHaveGoggleInformation} and only calls this method while the
     * player wears goggles; returning {@code true} is what draws the box. Create lays this out with
     * {@code CreateLang...forGoggles(tooltip)}, while catnip is not a dependency here, so grey small
     * text plus a leading space gives the same look.
     *
     * <p>Only straight runs (ZO / XO / level diagonals) carry retarders; other shapes return false so
     * an empty panel does not pop up over an ordinary curve.
     */
    @Override
    public boolean addToGoggleTooltip(List<Component> tooltip, boolean isPlayerSneaking) {
        BlockState state = getBlockState();
        if (!(state.getBlock() instanceof RetarderTrackBlock)) {
            return false;
        }
        if (!RetarderTrackBlock.isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            return false;
        }
        boolean pressed = state.getValue(RetarderTrackBlock.PRESSED);
        boolean builtin = !state.getValue(RetarderTrackBlock.MOUNTED);

        tooltip.add(row(Component.translatable(GOGGLE + "step",
                drive.criticalStep() + 1, RetarderDrive.POT_CRITICAL_STEPS.length)));
        tooltip.add(row(Component.translatable(GOGGLE + "critical", kmh())));
        tooltip.add(row(Component.translatable(GOGGLE + (pressed ? "cap.down" : "cap.up"))));
        tooltip.add(row(Component.translatable(GOGGLE + (braking ? "working.on" : "working.off"))));
        tooltip.add(row(Component.translatable(GOGGLE + (builtin ? "mount.builtin" : "mount.addon"))));
        // The last train that passed: bogey style, axle count, this bogey / axle load, this car and the
        // whole train. Wording and data format both live in LoadSnapshot, shared with the trackside pot.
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

    public static void tick(Level level, BlockPos pos, BlockState state, RetarderTrackBlockEntity be) {
        be.tick();
    }

    @Override
    public void tick() {
        // Run Create's own logic first (connection validation, tilt smoothing), then the retarder
        super.tick();
        Level level = getLevel();
        BlockPos pos = worldPosition;
        BlockState state = getBlockState();
        if (level == null || level.isClientSide) {
            return;
        }
        // External tools editing the chunk directly bypass onRemove, leaving the block entity behind
        if (!(level.getBlockState(pos).getBlock() instanceof RetarderTrackBlock)) {
            level.removeBlockEntity(pos);
            return;
        }
        // Only level straight runs carry pots; curves, slopes and switches lay fine but have no braking
        // or cap animation
        if (!RetarderTrackBlock.isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            return;
        }
        // A diagonal heads (±1, ±1), which a Direction cannot express, so use a vector
        double[] dir = RetarderTrackBlock.trackDirection(state);
        RetarderDrive.State st = drive.tick(level, pos, dir[0], dir[1]);

        // Recompute the load whenever a new train has just passed. Cached per bogey: when the same train
        // passes several devices, TrainLoad reuses the result within a tick and does not re-sum the mass
        // of a whole sub-level each time.
        BlockEntity passing = drive.lastBogey();
        if (passing != null && passing != loadFor) {
            loadFor = passing;
            applyLoad(TrainLoad.of(level, passing, dir[0], dir[1]));
            sendData();
        }

        if (braking != st.braking()) {
            braking = st.braking();
            // Only resend the block entity data; the cap's setBlock already sent a block update
            sendData();
        }
        if (state.getValue(RetarderTrackBlock.PRESSED) != st.pressed()) {
            level.setBlock(pos, state.setValue(RetarderTrackBlock.PRESSED, st.pressed()), Block.UPDATE_ALL);
            if (st.pressed()) {
                // A muffled thud as the cap seats, kept quiet so a long row does not get noisy
                level.playSound(null, pos, SoundEvents.METAL_PRESSURE_PLATE_CLICK_ON,
                        SoundSource.BLOCKS, 0.22f, 1.6f);
            }
        }
    }

    /** Store one load computation in the snapshot (later synced by {@code write(clientPacket)}). */
    private void applyLoad(TrainLoad.Report r) {
        load.apply(r);
    }

    /** Body of {@code /create_railway_engineering pot probe} (track version). */
    public static List<Component> probe(Level level, BlockPos pos, BlockState state) {
        if (!(level.getBlockEntity(pos) instanceof RetarderTrackBlockEntity be)) {
            return List.of(Component.translatable(ProbeReport.KEY + "not.track"));
        }
        Direction axis = RetarderTrackBlock.axisOf(state);
        Component stateLine = Component.translatable(ProbeReport.KEY + "state.track",
                state.getValue(RetarderTrackBlock.PRESSED));
        return ProbeReport.build(level, pos, axis, be.drive.criticalStep(),
                be.criticalSpeed(), state.getBlock().getDescriptionId(), stateLine);
    }

    /** Release every brake override when the block is broken or replaced. */
    public void releaseAll(BlockPos controller) {
        drive.releaseAll(controller);
    }

    /** SmartBlockEntity makes saveAdditional final, so only write / read can be overridden. */
    @Override
    protected void write(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.write(tag, registries, clientPacket);
        tag.putInt(TAG_STEP, drive.criticalStep());
        tag.putInt(TAG_PRESS, drive.pressTicks());
        tag.putBoolean(TAG_BRAKE, braking);
        load.write(tag);
    }

    @Override
    protected void read(CompoundTag tag, HolderLookup.Provider registries, boolean clientPacket) {
        super.read(tag, registries, clientPacket);
        drive.setCriticalStep(tag.getInt(TAG_STEP));
        drive.setPressTicks(tag.getInt(TAG_PRESS));
        braking = tag.getBoolean(TAG_BRAKE);
        load.read(tag);
    }

    /** SmartBlockEntity's setRemoved is final, so the removal hook goes in remove. */
    @Override
    public void remove() {
        if (level != null && !level.isClientSide) {
            drive.releaseAll(worldPosition);
        }
        super.remove();
    }
}
