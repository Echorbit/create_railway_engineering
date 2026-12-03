package com.echorbit.railwayengineering.block;

import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;

/**
 * 减速顶的基类：只负责水平朝向。
 *
 * <p>模型约定：朝北（north）时股道沿 Z 轴、顶帽在股道内侧；其余朝向由 blockstate
 * 的 y 旋转得到。减速顶本身不需要红石，所以不声明 {@code isSignalSource}。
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

    /** 供子类在构造函数里复用：默认朝北。 */
    protected static Direction defaultFacing() {
        return Direction.NORTH;
    }
}
