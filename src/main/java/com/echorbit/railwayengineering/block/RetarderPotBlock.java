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
 * 减速顶：装在钢轨内侧或外侧，无外部能源。车辆速度低于临界速度时顶帽被压下去、不起作用；
 * 高于临界速度才顶住车轮，产生制动作用。
 */
public class RetarderPotBlock extends FacingBlock implements EntityBlock {
    public static final MapCodec<RetarderPotBlock> CODEC = simpleCodec(RetarderPotBlock::new);
    /** 顶帽是否顶起（由方块实体按临界速度切换）。 */
    public static final BooleanProperty ACTIVE = BooleanProperty.create("active");
    /**
     * 顶帽是否被车轮压下去。与 {@link #ACTIVE} 分开：慢车通过时顶帽照样被压下去，
     * 只是不产生制动力。视觉上照原版按钮做——换模型 + 换碰撞箱，没有额外渲染器。
     */
    public static final BooleanProperty PRESSED = BooleanProperty.create("pressed");

    /**
     * 碰撞箱只有 2/16 格高，与原版按钮一致。
     * <p>
     * 顶帽本应只有一小截露出轨面，若按模型高度给碰撞箱，列车经过时会被这一格顶住——
     * Create 的列车碰撞是逐格检测的，方块顶面高出轨面多少就卡多少。压到按钮那种高度后，
     * 列车只当它是道砟。
     */
    private static final VoxelShape SHAPE = Block.box(4.5, 0.0, 4.5, 11.5, 2.0, 11.5);
    /** 压下去时的碰撞箱：比顶起时低 0.4，和原版按钮踩下去一样。 */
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
     * 放置时让朝向对齐最近的直股轨道。
     *
     * <p>基类（{@link FacingBlock}）用的是「玩家朝向的反面」：站在股道旁边俯身放顶时，
     * 这个朝向恰好<b>垂直于</b>股道——顶帽横过来是小事，扫描方向跟着错就会扫不到车。
     * 这里从落点往外找两格内的直股轨道，按它的轴向定朝向；附近没有轨道
     * （顶放在轨道外几格）才退回玩家朝向。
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

    /** 落点周围两格内的直股轨道轴向；找不到返回 null。斜线取主分量。 */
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

    // 空手右键不再显示任何数据：档位与临界速度戴上工程师护目镜才看得到
    // （{@code RetarderPotBlockEntity#addToGoggleTooltip}），改档位用 Create 的扳手。
    // 与「带减速顶的列车轨道」保持一致，空手时直接把交互交回 FacingBlock。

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
