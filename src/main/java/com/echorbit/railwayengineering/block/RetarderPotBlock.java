package com.echorbit.railwayengineering.block;

import com.echorbit.railwayengineering.blockentity.RetarderPotBlockEntity;
import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackShape;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Retarder pot: mounted inside or outside the rails, with no external power. Below the critical speed the
 * cap is pressed down and does nothing; above it the cap holds the wheel and brakes.
 */
public class RetarderPotBlock extends FacingBlock implements EntityBlock {
    public static final MapCodec<RetarderPotBlock> CODEC = simpleCodec(RetarderPotBlock::new);
    /** Whether the cap is raised (toggled by the block entity according to the critical speed). */
    public static final BooleanProperty ACTIVE = BooleanProperty.create("active");
    /**
     * Whether the cap is pushed down by a wheel. Separate from {@link #ACTIVE}: a slow train presses the cap
     * down just the same, it simply produces no braking force. Visually this follows the vanilla button —
     * model swap plus collision box swap, no extra renderer.
     */
    public static final BooleanProperty PRESSED = BooleanProperty.create("pressed");

    /**
     * The collision box is only 2/16 of a block tall, matching the vanilla button.
     * <p>
     * Only a small stub of the cap should stand above the rail head, and giving it a full model-height
     * collision box would make a passing train catch on this block — Create's train collision is checked
     * block by block, so however far the block's top face rises above the rail head is how far the train
     * gets stuck. At button height the train treats it as ballast.
     */
    private static final VoxelShape SHAPE = Block.box(4.5, 0.0, 4.5, 11.5, 2.0, 11.5);
    /** Collision box while pressed: 0.4 lower than the raised one, like a vanilla button being stepped on. */
    private static final VoxelShape SHAPE_PRESSED = Block.box(4.5, 0.0, 4.5, 11.5, 1.6, 11.5);

    public RetarderPotBlock(Properties props) {
        super(props);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, defaultFacing())
                .setValue(ACTIVE, Boolean.FALSE)
                .setValue(PRESSED, Boolean.FALSE));
    }

    @Override
    protected MapCodec<? extends RetarderPotBlock> codec() {
        return CODEC;
    }

    /**
     * Align the facing with the nearest straight track on placement.
     *
     * <p>The base class ({@link FacingBlock}) uses "the opposite of the player's facing": when placing a pot
     * while leaning over next to the track, that facing is exactly <b>perpendicular</b> to it — the cap
     * pointing sideways is a minor issue, but the scan direction goes wrong with it and finds no trains.
     * So this looks for straight track within two blocks of the target and takes its axis; only when there
     * is no track nearby (the pot is placed a few blocks away) does it fall back to the player's facing.
     */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        BlockState state = super.getStateForPlacement(ctx);
        if (state == null) {
            return null;
        }
        Direction along = alongTrackNear(ctx.getLevel(), ctx.getClickedPos());
        return along == null ? state : state.setValue(FACING, along);
    }

    /** Axis of straight track within two blocks of the target; null when none. Diagonals use the dominant component. */
    private static Direction alongTrackNear(Level level, BlockPos origin) {
        for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-2, -1, -2), origin.offset(2, 1, 2))) {
            BlockState state = level.getBlockState(pos);
            if (!(state.getBlock() instanceof TrackBlock)) {
                continue;
            }
            TrackShape shape = state.getValue(TrackBlock.SHAPE);
            if (!RetarderTrackBlock.isStraightShape(shape)) {
                continue;
            }
            return shape == TrackShape.XO || shape == TrackShape.PD || shape == TrackShape.ND
                    ? Direction.EAST : Direction.NORTH;
        }
        return null;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(ACTIVE, PRESSED);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return state.getValue(PRESSED) ? SHAPE_PRESSED : SHAPE;
    }

    // Empty-hand right click no longer shows any data: the step and critical speed are only visible with
    // Engineer's Goggles ({@code RetarderPotBlockEntity#addToGoggleTooltip}), and the step is changed with
    // Create's wrench. Consistent with the retarder track, the interaction simply goes back to FacingBlock.

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new RetarderPotBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (lvl, pos, st, be) -> {
            if (be instanceof RetarderPotBlockEntity pot) {
                RetarderPotBlockEntity.tick(lvl, pos, st, pot);
            }
        };
    }
}
