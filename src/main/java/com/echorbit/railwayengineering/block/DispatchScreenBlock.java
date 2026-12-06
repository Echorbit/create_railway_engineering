package com.echorbit.railwayengineering.block;

import com.echorbit.railwayengineering.blockentity.DispatchScreenBlockEntity;
import com.echorbit.railwayengineering.logic.dispatch.DispatchWall;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * One cell of a dispatch wall.
 *
 * <p><b>A wall is what the cells make, not what a controller says.</b> Placing a cell beside another
 * one grows the wall; breaking the corner re-elects it. Every cell carries a block entity because
 * every cell has to draw its own slice and answer clicks that land on it, but only the bottom-left
 * cell runs the panel: the others hand their clicks over. This is the same split the AFN bridge
 * uses, and it is the one that survives a wall being built, extended and half-broken without any
 * of those actions being a special case.
 *
 * <p><b>The screen faces the operator.</b> {@code FACING} is the side the picture is on, so a cell
 * placed against a wall of blocks faces away from it, towards the player who placed it.
 */
public class DispatchScreenBlock extends HorizontalDirectionalBlock implements EntityBlock {

    public static final com.mojang.serialization.MapCodec<DispatchScreenBlock> CODEC =
            simpleCodec(DispatchScreenBlock::new);

    /** The plate is a full block; only its face is a screen. */
    private static final VoxelShape SHAPE = Shapes.block();

    public DispatchScreenBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.SOUTH));
    }

    @Override
    protected com.mojang.serialization.MapCodec<? extends HorizontalDirectionalBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos,
                                  CollisionContext context) {
        return SHAPE;
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos,
                                           CollisionContext context) {
        return SHAPE;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new DispatchScreenBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                 BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (lvl, pos, st, be) -> {
            if (be instanceof DispatchScreenBlockEntity screen) {
                screen.tick();
            }
        };
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState,
                           boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (!level.isClientSide) {
            DispatchWall.rebuild(level, pos);
        }
    }

    /**
     * A click anywhere on the wall is answered in panel coordinates.
     *
     * <p>The block does not know what is where - the panel's own model does. All this does is turn a
     * point on a face into a point on the picture, which is the one thing only the block knows.
     */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                               Player player, BlockHitResult hit) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (!(level.getBlockEntity(pos) instanceof DispatchScreenBlockEntity screen)) {
            return InteractionResult.PASS;
        }
        Direction right = state.getValue(FACING).getCounterClockWise();
        double along = (hit.getLocation().x - pos.getX()) * right.getStepX()
                + (hit.getLocation().z - pos.getZ()) * right.getStepZ();
        double up = hit.getLocation().y - pos.getY();
        screen.click(player, along, up);
        return InteractionResult.SUCCESS;
    }
}
