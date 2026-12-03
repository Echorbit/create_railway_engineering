package com.echorbit.railwayengineering.block;

import com.echorbit.railwayengineering.blockentity.RetarderTrackBlockEntity;
import com.echorbit.railwayengineering.item.TrackDeviceItem;
import com.echorbit.railwayengineering.logic.RetarderDrive;
import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackMaterial;
import com.simibubi.create.content.trains.track.TrackShape;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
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

/**
 * 带减速顶的列车轨道：<b>一种能像普通轨道一样铺设的轨道</b>，直股上自带一对减速顶。
 *
 * <p>它继承 {@code TrackBlock}，所以轨道图、连接、信号、车站、联锁全都照旧认它，
 * 列车照常通过；造型与碰撞也完全交回 {@code TrackBlock}（本类不改 {@code getShape}）。
 *
 * <p>铺设走 Create 的 {@code TrackBlockItem} / {@code TrackPlacement}：
 * 两点选线、曲线、坡道、自动接轨都由 Create 自己完成，铺出来的形状值与本类
 * blockstate 一一对应。曲线、坡道、交叉段铺得出来，但<b>上面没有减速顶</b>：顶只落在直股上。
 *
 * <p>新增的只有两件事：
 * <ul>
 *   <li>顶上的一对减速顶与压下动画（纯 blockstate 换模型，照原版按钮）；</li>
 *   <li>方块实体里的检测与制动，见 {@link RetarderTrackBlockEntity}。</li>
 * </ul>
 */
public class RetarderTrackBlock extends TrackBlock implements EntityBlock {
    /** 顶帽是否被车轮压下去。由方块实体按转向架位置切换。 */
    public static final BooleanProperty PRESSED = BooleanProperty.create("pressed");

    /**
     * 这一对减速顶是"另装上去的"还是"轨道自带的"。
     *
     * <p>true：玩家拿「减速顶」往既有直轨上装的——扳手右键能把顶拆下来，轨道留下；
     * <br>false：用「带减速顶的列车轨道」铺出来的，顶与轨是一体——扳手拆不掉，
     * 只能整格拆掉重铺。
     *
     * <p>两种状态用的是同一个方块，靠这个属性区分，免得维护两套方块与两套模型。
     */
    public static final BooleanProperty MOUNTED = BooleanProperty.create("mounted");

    public RetarderTrackBlock(Properties props) {
        super(props, TrackMaterial.ANDESITE);
        registerDefaultState(defaultBlockState()
                .setValue(PRESSED, Boolean.FALSE)
                .setValue(MOUNTED, Boolean.FALSE));
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return MapCodec.unit(this);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(PRESSED);
        builder.add(MOUNTED);
    }

    // ------------------------------------------------------------ 放置

    /** 能替换的轨道：任何继承 Create {@code TrackBlock} 的直股，且不带曲线连接。 */
    public static boolean isPlainTrack(BlockState state) {
        return state.getBlock() instanceof TrackBlock;
    }

    /** 直股：ZO（沿 z）或 XO（沿 x）。曲线、坡道、正交连接都不接受。 */
    public static boolean isStraightShape(TrackShape shape) {
        return shape == TrackShape.ZO || shape == TrackShape.XO;
    }

    /**
     * 道岔类轨道：别家模组的道岔方块也继承 {@code TrackBlock}，整格换掉会把尖轨 / 辙叉扯断。
     * 按类名挡一道，比硬编码某个类稳——换了道岔实现也不用改这里。
     */
    static boolean isSwitchLike(BlockState state) {
        return state.getBlock().getClass().getSimpleName().contains("Switch");
    }

    /**
     * 手里拿着减速顶时，把被点的那一格轨道本身当成落点。
     * 原版 {@link BlockPlaceContext} 会把落点挪到轨道上方一格，见 {@code SwitchTrackBlock} 的同名方法。
     */
    @Override
    protected boolean canBeReplaced(BlockState state, BlockPlaceContext ctx) {
        if (ctx.getItemInHand().getItem() instanceof TrackDeviceItem) {
            return true;
        }
        return super.canBeReplaced(state, ctx);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext ctx) {
        // 对着既有直轨用减速顶物品：整格换成带顶的（沿用那一格的 shape/waterlogged）
        BlockState swapped = fromTrack(ctx.getLevel().getBlockState(ctx.getClickedPos()));
        if (swapped != null) {
            return swapped;
        }
        // 单独铺设：走 TrackBlock 自己的判定，拿不到直线形状时按朝向兜底，
        // 免得落下 SHAPE=none（那个状态渲染成空气，等于放了个隐形方块）
        BlockState base = super.getStateForPlacement(ctx);
        if (base == null) {
            return null;
        }
        if (base.getValue(TrackBlock.SHAPE) == TrackShape.NONE) {
            Direction.Axis axis = ctx.getHorizontalDirection().getAxis();
            base = base.setValue(TrackBlock.SHAPE, axis == Direction.Axis.X ? TrackShape.XO : TrackShape.ZO);
        }
        // 自己铺出来的轨道，顶与轨一体，扳手拆不掉
        return base.setValue(PRESSED, Boolean.FALSE).setValue(MOUNTED, Boolean.FALSE);
    }

    /**
     * 由被替换的那一格轨道状态推出减速顶轨道状态；不是直股就返回 null。
     *
     * <p>物品路径不经过 {@link BlockPlaceContext}（轨道不允许被替换，落点会被挪走），
     * 所以物品直接拿点击到的方块状态调这个方法，再 {@code setBlock}。
     */
    public BlockState fromTrack(BlockState old) {
        if (!isPlainTrack(old) || old.getBlock() instanceof RetarderTrackBlock
                || isSwitchLike(old)) {
            return null;
        }
        TrackShape shape = old.getValue(TrackBlock.SHAPE);
        if (!isStraightShape(shape)) {
            return null;
        }
        // 带贝塞尔连接的格子（曲线端点、坡道、既有岔尖）不能被拆掉
        if (old.getValue(TrackBlock.HAS_BE)) {
            return null;
        }
        // 由「减速顶」物品装上去的，标记成可拆（mounted=true），扳手能取下顶
        return defaultBlockState()
                .setValue(TrackBlock.SHAPE, shape)
                .setValue(TrackBlock.HAS_BE, false)
                .setValue(TrackBlock.WATERLOGGED, old.getValue(TrackBlock.WATERLOGGED))
                .setValue(PRESSED, Boolean.FALSE)
                .setValue(MOUNTED, Boolean.TRUE);
    }

    // ------------------------------------------------------------ 方块实体

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new RetarderTrackBlockEntity(pos, state);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) {
            return null;
        }
        return (lvl, pos, st, be) -> {
            if (be instanceof RetarderTrackBlockEntity track) {
                RetarderTrackBlockEntity.tick(lvl, pos, st, track);
            }
        };
    }

    // ------------------------------------------------------------ 交互

    /** 右键切换临界速度档位，和地面减速顶一致（不影响方块状态，只改方块实体里的档位）。 */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!(level.getBlockEntity(pos) instanceof RetarderTrackBlockEntity track)) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide) {
            double kmh = RetarderDrive.blocksPerTickToKmh(track.cycleCritical());
            player.displayClientMessage(
                    Component.translatable("message.create_railway_engineering.pot_critical",
                            String.format(Locale.ROOT, "%.1f", kmh)), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    // ------------------------------------------------------------ 拆除

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof RetarderTrackBlockEntity track) {
            track.releaseAll(pos);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        if (!state.is(newState.getBlock()) && !level.isClientSide
                && level.getBlockEntity(pos) instanceof RetarderTrackBlockEntity track) {
            track.releaseAll(pos);
        }
        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    /** 轨道走向：shape 决定轴向，用于扫描转向架。 */
    public static Direction axisOf(BlockState state) {
        return state.getValue(TrackBlock.SHAPE) == TrackShape.XO
                ? Direction.EAST : Direction.NORTH;
    }
}
