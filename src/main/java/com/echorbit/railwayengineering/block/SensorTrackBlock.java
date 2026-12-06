package com.echorbit.railwayengineering.block;

import com.echorbit.railwayengineering.blockentity.SensorTrackBlockEntity;
import com.echorbit.railwayengineering.logic.SensorKind;
import com.echorbit.railwayengineering.logic.TrackLamps;
import com.echorbit.railwayengineering.registry.ModBlockEntities;
import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackMaterial;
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
 * A measuring section: track that reads what passes over it.
 *
 * <p>It is laid, connected and driven over exactly like ordinary track — it extends
 * {@link TrackBlock} and is attached to its own {@link TrackMaterial}, so Create's two-point laying
 * resolves the block by material and builds this one, connections included. Shapes and collision are
 * left entirely to {@code TrackBlock}.
 *
 * <p>Two rules, both taken from what the equipment physically is:
 * <ul>
 *   <li><b>Straight level runs only.</b> A weighing section has to sit on level straight track: the
 *       load distribution in {@link com.echorbit.railwayengineering.logic.TrainLoad} treats the car
 *       as a beam on equally stiff supports, which stops being true the moment the section is on a
 *       curve or a gradient. A speed section is restricted the same way so the two behave alike and
 *       a run can be laid in one go. Anything else is laid as plain {@code create:track}.</li>
 *   <li><b>Always a block entity.</b> The reading has to be taken every tick and stored, so
 *       {@code HAS_BE} is raised both on placement and in {@code onPlace}. Create writes
 *       {@code HAS_BE=false} for a straight line without bezier connections, and a measuring section
 *       with no block entity would be a dead piece of track.</li>
 * </ul>
 *
 * <p>Only straight-run shapes are ever demoted, and the demotion is done by handing the block back
 * to {@code create:track} with the placement's own properties — see
 * {@link RetarderTrackBlock#demoteToVanilla}. That path is shared with the retarder track on
 * purpose: two copies of "how a curve is given back to Create" would drift apart.
 */
public class SensorTrackBlock extends TrackBlock implements EntityBlock {
    /**
     * Whether the section is currently transmitting a redstone signal.
     *
     * <p>Driven by the block entity from its own transmission strength and stored as a blockstate
     * because that is what switches the model: the signal strips on the plate are painted dark on
     * the idle model and lit on the {@code _lit} one. Create's redstone link reports its own state
     * the same way -- a {@code POWERED} property, cycled by the block entity, with a second set of
     * models -- and a blockstate is the only channel that reaches every client for free, without a
     * block entity renderer of our own.
     */
    public static final BooleanProperty POWERED = BooleanProperty.create("powered");

    private final SensorKind kind;

    public SensorTrackBlock(Properties props, TrackMaterial material, SensorKind kind) {
        super(props, material);
        this.kind = kind;
        // TrackBlock registers SHAPE / HAS_BE / WATERLOGGED in its constructor; this adds the one
        // property this block declares of its own.
        registerDefaultState(defaultBlockState().setValue(POWERED, Boolean.FALSE));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(POWERED);
    }

    public SensorKind kind() {
        return kind;
    }

    /**
     * Red dust off the signal plates while the section is transmitting.
     *
     * <p>Same cue vanilla gives a lit redstone torch, and the same reason: the plate is a few
     * hundredths of a block across and dark until something is going through, which is hard to
     * judge from a moving train. The dust says "live" from across the yard.
     *
     * <p>{@code POWERED} is the condition rather than "a train is on the section": the plate lights
     * from the transmission strength, so it stays lit for as long as the reading does, and the
     * particles follow the plate rather than inventing a second rule.
     */
    @Override
    public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
        if (!state.getValue(POWERED)) {
            return;
        }
        if (kind == SensorKind.SPEED) {
            TrackLamps.speed(level, pos, state);
        } else {
            TrackLamps.weigh(level, pos, state);
        }
    }

    /** Units only: the block instance itself is the codec, as in {@link RetarderTrackBlock}. */
    @Override
    protected MapCodec<? extends Block> codec() {
        return MapCodec.unit(this);
    }

    /**
     * Placement: keep Create's resolution, then force {@code HAS_BE}.
     *
     * <p>{@code SHAPE=none} is replaced by an axis-aligned run, the same guard the retarder track
     * uses: that state renders as air, i.e. an invisible block, and it is what a placement against
     * something unexpected resolves to.
     */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        BlockState base = super.getStateForPlacement(ctx);
        if (base == null) {
            return null;
        }
        if (base.getValue(TrackBlock.SHAPE) == TrackShape.NONE) {
            Direction.Axis axis = ctx.getHorizontalDirection().getAxis();
            base = base.setValue(TrackBlock.SHAPE,
                    axis == Direction.Axis.X ? TrackShape.XO : TrackShape.ZO);
        }
        return base.setValue(TrackBlock.HAS_BE, Boolean.TRUE)
                .setValue(POWERED, Boolean.FALSE);
    }

    /**
     * Heal the block after any write path: two-point laying, a single item, a structure, a command.
     *
     * <p>Curves / slopes / switches are handed back to {@code create:track} here rather than in the
     * item, because this hook covers all four paths while {@code TrackBlockItem.useOn} covers only
     * one and breaks if it is touched.
     */
    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (level.isClientSide) {
            return;
        }
        if (!RetarderTrackBlock.isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            RetarderTrackBlock.demoteToVanilla(level, pos, state);
            return;
        }
        if (!state.getValue(TrackBlock.HAS_BE)) {
            level.setBlock(pos, state.setValue(TrackBlock.HAS_BE, Boolean.TRUE), Block.UPDATE_ALL);
        }
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        // HAS_BE and "is there a block entity" must agree, otherwise chunk loading builds one
        // against air and the block entity is dropped.
        if (!state.getValue(TrackBlock.HAS_BE)) {
            return null;
        }
        return new SensorTrackBlockEntity(type(), pos, state, kind);
    }

    private BlockEntityType<?> type() {
        return kind == SensorKind.SPEED
                ? ModBlockEntities.SPEED_TRACK.get()
                : ModBlockEntities.WEIGH_TRACK.get();
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (lvl, pos, st, be) -> {
            if (be instanceof SensorTrackBlockEntity sensor) {
                sensor.tick();
            }
        };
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
                && level.getBlockEntity(pos) instanceof SensorTrackBlockEntity device) {
            server.openMenu(device, buffer -> buffer.writeBlockPos(pos));
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
