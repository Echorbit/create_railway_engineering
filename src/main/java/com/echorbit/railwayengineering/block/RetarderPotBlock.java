package com.echorbit.railwayengineering.block;

import com.echorbit.railwayengineering.blockentity.RetarderPotBlockEntity;
import com.echorbit.railwayengineering.logic.YardSpec;
import com.mojang.serialization.MapCodec;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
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
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * 减速顶（对应现实里的油气减速顶 / Dowty 型）：装在钢轨内侧或外侧，无外部能源。
 * 车辆速度低于临界速度时顶帽被压下去、不起作用；高于临界速度才顶住车轮起制动作用。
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
     * 碰撞箱只有 2/16 格高，和原版按钮一致。
     * <p>
     * 减速顶本来就只有顶帽露出轨面，早期版本按模型高度给了 9.3/16 的碰撞箱，
     * 结果列车经过时会被这一格"顶"住——Create 的列车碰撞是逐格检测的，
     * 方块顶面高出轨面多少就卡多少。压低到按钮那种高度后，列车只当它是道砟。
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

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(ACTIVE, PRESSED);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return state.getValue(PRESSED) ? SHAPE_PRESSED : SHAPE;
    }

    /**
     * 右键切换临界速度档位。对应用户侧的"可调顶"：同一个顶群，头部可以调低提前减速，
     * 尾部调高避免抱死。真正的可控顶（电缆 + 集中控制）以后接联锁柜再说。
     */
    @Override
    public InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.getBlockEntity(pos) instanceof RetarderPotBlockEntity pot) {
            if (!level.isClientSide) {
                double kmh = YardSpec.blocksPerTickToKmh(pot.cycleCritical());
                player.displayClientMessage(
                        Component.translatable("message.create_railway_engineering.pot_critical",
                                String.format(Locale.ROOT, "%.1f", kmh)), true);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        return super.useWithoutItem(state, level, pos, player, hit);
    }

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
