package com.echorbit.railwayengineering.block;

import com.echorbit.railwayengineering.blockentity.ControlledRetarderTrackBlockEntity;
import com.echorbit.railwayengineering.logic.ControlledSection;
import com.echorbit.railwayengineering.logic.TrackLamps;
import com.echorbit.railwayengineering.registry.ModBlocks;
import com.echorbit.railwayengineering.registry.ModTrackMaterial;
import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackShape;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;

/**
 * Track carrying a pair of <b>controlled</b> retarders: the pots work only while the section has a
 * redstone signal.
 *
 * <p>Three things differ from {@link RetarderTrackBlock}:
 * <ul>
 *   <li><b>The pots stand outboard.</b> Each one sits on the ballast shoulder outside its rail and
 *       reaches in over the web with a bracket, so the inside of the gauge stays completely clear.
 *       That is how the first build of this mod looked; the model is generated from that geometry
 *       (see {@code tools/gen_controlled_track.py}).</li>
 *   <li><b>A redstone signal gates the braking.</b> Without a signal the drive applies nothing, and
 *       the caps are drawn sunk, so a section that is not wired up reads at a glance as out of
 *       service. There is no separate "locked" state to manage: the signal is the whole
 *       interface.</li>
 *   <li><b>The signal is shared by the whole run.</b> {@code POWERED} describes the connected section
 *       rather than this block, so powering any one block switches on every block joined to it — one
 *       lever per installation, not one per sleeper. See {@link ControlledSection} for what joins
 *       two blocks.</li>
 * </ul>
 *
 * <p>Everything else is unchanged: it extends {@code TrackBlock}, is attached to its own
 * {@code TrackMaterial} so Create's two-point laying resolves it, forces {@code HAS_BE} (the drive
 * ticks), and hands curves, slopes and switches back to {@code create:track} in {@link #onPlace}.
 */
public class ControlledRetarderTrackBlock extends TrackBlock implements EntityBlock {
    /** Whether the section is receiving a redstone signal; only then do the pots resist. */
    public static final BooleanProperty POWERED = BooleanProperty.create("powered");

    /** Whether a wheel is currently on the caps. */
    public static final BooleanProperty PRESSED = BooleanProperty.create("pressed");

    public ControlledRetarderTrackBlock(Properties props) {
        // Own material: Create picks the block to lay from the material, never from the held item
        super(props, ModTrackMaterial.CONTROLLED);
        registerDefaultState(defaultBlockState()
                .setValue(POWERED, Boolean.FALSE)
                .setValue(PRESSED, Boolean.FALSE));
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return MapCodec.unit(this);
    }

    /**
     * Red dust off the two signal plates while the section is enabled.
     *
     * <p>The plates are set into the fixed body castings (see {@code tools/gen_controlled_track.py}),
     * low down beside the feet, so they do not move when a wheel presses a cap -- {@code PRESSED}
     * only chooses the sunk model. Without a signal there is nothing to report and the caps are
     * drawn away, so the early return is the whole state machine.
     */
    @Override
    public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
        if (!state.getValue(POWERED)) {
            return;
        }
        TrackLamps.retarder(level, pos, state);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(POWERED);
        builder.add(PRESSED);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        BlockState base = super.getStateForPlacement(ctx);
        if (base == null) {
            return null;
        }
        // SHAPE=none renders as air (an invisible block); fall back to the facing, as the retarder
        // track does
        if (base.getValue(TrackBlock.SHAPE) == TrackShape.NONE) {
            Direction.Axis axis = ctx.getHorizontalDirection().getAxis();
            base = base.setValue(TrackBlock.SHAPE, axis == Direction.Axis.X ? TrackShape.XO : TrackShape.ZO);
        }
        return base.setValue(POWERED, ctx.getLevel().hasNeighborSignal(ctx.getClickedPos()))
                .setValue(PRESSED, Boolean.FALSE)
                .setValue(TrackBlock.HAS_BE, Boolean.TRUE);
    }

    /**
     * Drive {@code POWERED} from the world, for the whole connected section.
     *
     * <p>Set here rather than only in the block entity: redstone changes have to reach the client
     * as a block update, otherwise the caps keep their old pose until the chunk is reloaded. And it
     * is set for the section rather than this block, so one lever switches the whole run.
     */
    @Override
    public void neighborChanged(BlockState state, Level level, BlockPos pos, Block block,
                                BlockPos fromPos, boolean isMoving) {
        super.neighborChanged(state, level, pos, block, fromPos, isMoving);
        if (level.isClientSide) {
            return;
        }
        // A section block never changes the answer: the enable depends on neighbours that are not
        // ours, and every block of the run is rewritten in one pass by whoever reacts. Without this
        // filter, giving a long run its signal would have each block re-flood-fill the whole run.
        if (level.getBlockState(fromPos).getBlock() instanceof ControlledRetarderTrackBlock) {
            return;
        }
        ControlledSection.refresh(level, pos);
    }

    /** Recompute the section's {@code POWERED}; returns the state of {@code pos} afterwards. */
    public static BlockState refreshPowered(Level level, BlockPos pos, BlockState state) {
        ControlledSection.refresh(level, pos);
        return level.getBlockState(pos);
    }

    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (level.isClientSide) {
            return;
        }
        // Curves, slopes and switches carry no pots: give the block back to create:track. The whole
        // block is swapped, so the connection Create writes right after setBlock lands in a plain
        // track block entity and the track graph survives.
        if (!RetarderTrackBlock.isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            RetarderTrackBlock.demoteToVanilla(level, pos, state);
            return;
        }
        // Only a real placement joins a section. Raising HAS_BE further down re-enters this method
        // with the same block, and refreshing there would just repeat the same flood fill.
        boolean placed = !oldState.is(state.getBlock());
        BlockState current = state;
        if (!current.getValue(TrackBlock.HAS_BE)) {
            current = current.setValue(TrackBlock.HAS_BE, Boolean.TRUE);
            level.setBlock(pos, current, Block.UPDATE_ALL);
        }
        // TrackPlacement copies the material's default state, so the signal has to be sampled again;
        // a new block may also have joined two runs into one section.
        if (placed) {
            ControlledSection.refresh(level, pos);
            // And it joins the run's critical speed rather than resetting it: laying one more block
            // against a run set to the shunting limit must not put the run back to the default.
            ControlledRetarderTrackBlockEntity.joinRunStep(level, pos);
        }
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        // HAS_BE and "is there a block entity" must agree, or chunk loading builds one against air
        if (!state.getValue(TrackBlock.HAS_BE)) {
            return null;
        }
        return new ControlledRetarderTrackBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (lvl, pos, st, be) -> {
            if (be instanceof ControlledRetarderTrackBlockEntity track) {
                track.tick();
            }
        };
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state,
                                        net.minecraft.world.entity.player.Player player) {
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof ControlledRetarderTrackBlockEntity track) {
            track.releaseAll(pos);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && !level.isClientSide
                && level.getBlockEntity(pos) instanceof ControlledRetarderTrackBlockEntity track) {
            track.releaseAll(pos);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
        // Pulling a block out cuts the run in two, and neither half keeps the enable the whole run
        // had: each side recomputes for itself.
        if (!state.is(newState.getBlock())) {
            ControlledSection.refreshAround(level, pos);
        }
    }

    /** The block this class is registered for, used by tooling that only has a state. */
    public static Block block() {
        return ModBlocks.CONTROLLED_RETARDER_TRACK.get();
    }


    // ------------------------------------------------------------ Frequency editor

    /**
     * Empty hand opens the frequency editor.
     *
     * <p>Empty hand specifically, and only that: every other gesture on a track arrives with
     * something in hand -- the next piece to lay, a wrench, a controller -- so this cannot steal
     * one of them. The frequencies are no longer clicked in the world at all; see
     * {@code TrackLinkSlots#frequencySlots} for the geometric reason that had to move.
     */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (!level.isClientSide && player instanceof ServerPlayer server
                && level.getBlockEntity(pos) instanceof ControlledRetarderTrackBlockEntity device) {
            server.openMenu(device, buffer -> buffer.writeBlockPos(pos));
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
