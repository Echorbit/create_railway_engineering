package com.echorbit.railwayengineering.block;

import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;

/**
 * Base class of the retarder pot: horizontal facing only.
 *
 * <p>Model convention: facing north puts the track along the z axis with the cap on the inside of the track; other
 * facings come from the blockstate's y rotation. A retarder needs no redstone, so {@code isSignalSource} is not
 * declared.
 */
public abstract class FacingBlock extends HorizontalDirectionalBlock {
    protected FacingBlock(Properties props) {
        super(props);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        return defaultBlockState().setValue(FACING, ctx.getHorizontalDirection().getOpposite());
    }

    /** For subclasses to reuse in their constructor: north by default. */
    protected static Direction defaultFacing() {
        return Direction.NORTH;
    }
}
