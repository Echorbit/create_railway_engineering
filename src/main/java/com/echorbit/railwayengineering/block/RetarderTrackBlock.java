package com.echorbit.railwayengineering.block;

import com.echorbit.railwayengineering.blockentity.RetarderTrackBlockEntity;
import com.echorbit.railwayengineering.item.TrackDeviceItem;
import com.echorbit.railwayengineering.registry.ModBlocks;
import com.echorbit.railwayengineering.registry.ModTrackMaterial;
import com.mojang.serialization.MapCodec;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import com.simibubi.create.content.trains.track.TrackShape;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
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
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.BlockHitResult;

/**
 * 带减速顶的列车轨道：<b>一种能像普通轨道一样铺设的轨道</b>，直股上自带一对减速顶。
 *
 * <p>它继承 {@code TrackBlock}，所以轨道图、连接、信号、车站、联锁全都照旧认它，
 * 列车照常通过；造型与碰撞也完全交回 {@code TrackBlock}（本类不改 {@code getShape}）。
 *
 * <p>铺设走 Create 的 {@code TrackBlockItem} / {@code TrackPlacement}：两点选线、自动接轨
 * 由 Create 原样完成，本类不做任何拦截。铺完之后只有平地直股（含 45° 斜线）保留减速顶；
 * 弯道、坡道、道岔在 {@link #onPlace} 里整格退回 {@code create:track}，
 * 所以一条线可以从直股一路铺到弯道，不会中途卡住。
 * {@link #convertRun} 是旧存档 / 别家工具铺出来的直股的自愈路径。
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
        // 必须挂在自己的 TrackMaterial 上：Create 铺轨按材质取方块，挂 ANDESITE 就永远铺出 create:track
        super(props, ModTrackMaterial.RETARDER);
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

    /**
     * 平地直股：ZO（沿 z）、XO（沿 x）、PD / ND（平地 45° 斜线）。
     * 曲线（AN/AS/AE/AW 等）、坡道、交叉与道岔都不接受。
     */
    public static boolean isStraightShape(TrackShape shape) {
        return shape == TrackShape.ZO || shape == TrackShape.XO
                || shape == TrackShape.PD || shape == TrackShape.ND;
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
        BlockState swapped = fromTrack(ctx.getLevel().getBlockState(ctx.getClickedPos()),
                ctx.getLevel(), ctx.getClickedPos());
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
        // 自己铺出来的轨道，顶与轨一体，扳手拆不掉；
        // HAS_BE 置 true：本模组的轨道始终带方块实体（减速顶要 tick）
        return base.setValue(PRESSED, Boolean.FALSE)
                .setValue(MOUNTED, Boolean.FALSE)
                .setValue(TrackBlock.HAS_BE, Boolean.TRUE);
    }

    /**
     * 这一格是否<b>真的</b>带着贝塞尔连接（曲线 / 坡道端点）。
     *
     * <p>不能只看 {@code HAS_BE}：本模组装顶时会强制把它置 true（减速顶要 tick、
     * 要存档位），拆顶后若没还原成 false，这格就顶着一个"假接头"，
     * 再装减速顶时被当成曲线/坡道端点拒掉 —— 也就是"拆了装不回去"。
     *
     * <p>以方块实体里有没有连接为准；没有方块实体却挂着 HAS_BE，同样不算接头。
     * 拿不到上下文时返回 true（保守：宁可不换，也不要把真连接扯断）。
     */
    public static boolean hasRealConnection(Level level, BlockPos pos) {
        if (level == null || pos == null) {
            return true;
        }
        return level.getBlockEntity(pos) instanceof TrackBlockEntity be
                && !be.getConnections().isEmpty();
    }

    /**
     * 由被替换的那一格轨道状态推出减速顶轨道状态；不是直股就返回 null。
     *
     * <p>物品路径不经过 {@link BlockPlaceContext}（轨道不允许被替换，落点会被挪走），
     * 所以物品直接拿点击到的方块状态调这个方法，再 {@code setBlock}。
     */
    public BlockState fromTrack(BlockState old) {
        return fromTrack(old, null, null);
    }

    /**
     * 同上，但带上位置信息，用来识别"假接头"（见 {@link #hasRealConnection}）。
     */
    public BlockState fromTrack(BlockState old, Level level, BlockPos pos) {
        if (!isPlainTrack(old) || old.getBlock() instanceof RetarderTrackBlock
                || isSwitchLike(old)) {
            return null;
        }
        TrackShape shape = old.getValue(TrackBlock.SHAPE);
        if (!isStraightShape(shape)) {
            return null;
        }
        // 带真实贝塞尔连接的格子（曲线端点、坡道、既有岔尖）不能被拆掉。
        // 只看 HAS_BE 会把本模组自己置的假标记也算进���，所以查方块实体。
        if (hasRealConnection(level, pos)) {
            return null;
        }
        // 由「减速顶」物品装上去的，标记成可拆（mounted=true），扳手能取下顶
        return defaultBlockState()
                .setValue(TrackBlock.SHAPE, shape)
                .setValue(TrackBlock.HAS_BE, true)
                .setValue(TrackBlock.WATERLOGGED, old.getValue(TrackBlock.WATERLOGGED))
                .setValue(PRESSED, Boolean.FALSE)
                .setValue(MOUNTED, Boolean.TRUE);
    }

    // ------------------------------------------------------------ 铺完之后的兜底换块

    /**
     * 兜底：把刚铺好的一段里<b>不是本模组</b>的直轨换成带减速顶的轨道。
     *
     * <p>正常情况下用不着——{@link ModTrackMaterial} 已经让 Create 直接铺出本模组的方块
     * （它按 {@code TrackMaterial.getBlock()} 取方块，而不是按手里的物品）。
     * 只有铺轨被别的东西接管、或者材质没生效时，这一段才会是 {@code create:track}；
     * 那时本方法在第一格就发现没有要换的，<b>什么都不动</b>。
     *
     * @param from 起点格（Create 记在物品上的那一格）
     * @param to   终点格
     */
    public static void convertRun(Level level, BlockPos from, BlockPos to) {
        if (level.isClientSide) {
            return;
        }
        int stepX = Integer.signum(to.getX() - from.getX());
        int stepZ = Integer.signum(to.getZ() - from.getZ());
        // 斜线时两轴同时走一格，段长取两轴位移的较大值（不是相加）
        int length = Math.max(Math.abs(to.getX() - from.getX()), Math.abs(to.getZ() - from.getZ()));
        if (length <= 0) {
            return;
        }
        List<BlockPos> run = new ArrayList<>(length + 1);
        BlockPos.MutableBlockPos cursor = from.mutable();
        for (int i = 0; i <= length; i++) {
            run.add(cursor.immutable());
            cursor.move(stepX, 0, stepZ);
        }

        // 两件事分开做：
        // 1) 这一段里还有"别家的"直轨 → 整段换成我们的方块（正常情况下用不着，
        //    ModTrackMaterial 已经让 Create 直接铺出本模组的方块）；
        // 2) 不管换没换，本模组自己铺出来的直股都要补上 HAS_BE —— Create 在
        //    placeTracks 里对着"没有贝塞尔连接的直线"写的是 HAS_BE=false，
        //    而我们的减速顶要 tick、要存档位，必须有方块实体。这一步是功能性的，
        //    漏了就是"轨道铺出来了、减速顶却是死的"。
        if (needsConvert(level, run)) {
            // TrackBlock.onRemove 会顺手删掉「对面那一格」里指向本格的连接，光搬自己那份不够：
            // 先把整段、以及每格所有连接的对端都存一份方块实体数据，换完再统一灌回去。
            Map<BlockPos, CompoundTag> saved = new LinkedHashMap<>();
            for (BlockPos pos : run) {
                remember(level, saved, pos);
                if (level.getBlockEntity(pos) instanceof TrackBlockEntity be) {
                    for (BlockPos far : be.getConnections().keySet()) {
                        remember(level, saved, far);
                    }
                }
            }
            for (BlockPos pos : run) {
                swapToRetarder(level, pos);
            }
            for (Map.Entry<BlockPos, CompoundTag> entry : saved.entrySet()) {
                if (level.getBlockEntity(entry.getKey()) instanceof TrackBlockEntity be) {
                    be.loadWithComponents(entry.getValue(), level.registryAccess());
                    be.setChanged();
                    BlockState state = level.getBlockState(entry.getKey());
                    level.sendBlockUpdated(entry.getKey(), state, state, Block.UPDATE_ALL);
                }
            }
        }

        for (BlockPos pos : run) {
            ensureBlockEntity(level, pos);
            // 顺带扫一圈邻居：Create 铺斜线时端点会取整到旁边的格子，只盯这条线
            // 可能漏掉首尾那一两格。对别家轨道和曲线都没有副作用（见方法注释）。
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                ensureBlockEntity(level, pos.relative(dir));
            }
        }
    }

    /**
     * 给本模组铺出来的直股补上方块实体（把 HAS_BE 从 false 抬成 true）。
     *
     * <p>Create 的 {@code TrackPlacement.placeTracks} 只给"有贝塞尔连接"的格子写
     * HAS_BE=true；平地直线和 45° 斜线都不建连接，于是铺出来是 HAS_BE=false —— 那样
     * {@link #newBlockEntity} 会返回 null，减速顶不 tick、档位也存不住。
     * 曲线 / 坡道 / 交叉段不动：那些格子的连接是真的，动 HAS_BE 会扯断轨道图。
     */
    public static void ensureBlockEntity(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof RetarderTrackBlock)) {
            return;
        }
        if (state.getValue(TrackBlock.HAS_BE)) {
            return;
        }
        if (!isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            return;
        }
        level.setBlock(pos, state.setValue(TrackBlock.HAS_BE, Boolean.TRUE), Block.UPDATE_ALL);
    }

    /** 这一段里有没有需要换的格子。 */
    private static boolean needsConvert(Level level, List<BlockPos> run) {
        for (BlockPos pos : run) {
            BlockState state = level.getBlockState(pos);
            if (state.getBlock() instanceof TrackBlock
                    && !(state.getBlock() instanceof RetarderTrackBlock)
                    && isStraightShape(state.getValue(TrackBlock.SHAPE))) {
                return true;
            }
        }
        return false;
    }

    private static void remember(Level level, Map<BlockPos, CompoundTag> saved, BlockPos pos) {
        BlockPos key = pos.immutable();
        if (saved.containsKey(key)) {
            return;
        }
        if (level.getBlockEntity(key) instanceof TrackBlockEntity be) {
            saved.put(key, be.saveWithoutMetadata(level.registryAccess()));
        }
    }

    /** 换一格；曲线、道岔、交叉段不动，免得把连接扯断。 */
    private static void swapToRetarder(Level level, BlockPos pos) {
        BlockState old = level.getBlockState(pos);
        if (!(old.getBlock() instanceof TrackBlock) || old.getBlock() instanceof RetarderTrackBlock) {
            return;
        }
        TrackShape shape = old.getValue(TrackBlock.SHAPE);
        if (!isStraightShape(shape)) {
            return;
        }
        level.setBlock(pos, ((RetarderTrackBlock) ModBlocks.RETARDER_TRACK.get()).defaultBlockState()
                .setValue(TrackBlock.SHAPE, shape)
                .setValue(TrackBlock.HAS_BE, true)
                .setValue(TrackBlock.WATERLOGGED, old.getValue(TrackBlock.WATERLOGGED))
                .setValue(PRESSED, Boolean.FALSE)
                .setValue(MOUNTED, Boolean.FALSE), Block.UPDATE_ALL);
    }

    // ------------------------------------------------------------ 方块实体

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        // HAS_BE 必须和"有没有方块实体"一致，否则区块加载时会对着空气建 BE，
        // 报 Invalid block entity ... got Block{minecraft:air} 并把 BE 丢掉。
        // 原版直线轨道的 HAS_BE 是 false（直线不建贝塞尔连接，见 TrackPlacement），
        // 但减速顶需要每 tick 检测转向架、要有地方存临界速度档位，
        // 所以本模组的轨道**始终**带方块实体，放置时就把 HAS_BE 置 true。
        if (!state.getValue(TrackBlock.HAS_BE)) {
            return null;
        }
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

    /**
     * 空手右键<b>不显示任何数据</b>：档位与临界速度看工程师护目镜
     * （{@code RetarderTrackBlockEntity#addToGoggleTooltip}），改档位用 Create 的扳手。
     *
     * <p>这里只留一次方块实体补建：旧版本或别家工具铺出来的格子可能
     * {@code HAS_BE=false}、根本没有方块实体，右键一下就能自愈，免得"铺出来是死的"
     * 却看不出原因。补完把交互交回 {@code TrackBlock}，不取消、不拦截。
     */
    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!level.isClientSide && state.getValue(TrackBlock.HAS_BE)) {
            return super.useWithoutItem(state, level, pos, player, hit);
        }
        if (!level.isClientSide) {
            ensureBlockEntity(level, pos);
        }
        return super.useWithoutItem(level.getBlockState(pos), level, pos, player, hit);
    }

    // ------------------------------------------------------------ 放下之后

    /**
     * 每格放下时补方块实体。
     *
     * <p>Create 的 {@code TrackPlacement.placeTracks} 对「不建贝塞尔连接的直线 / 平地斜线」
     * 写的是 {@code HAS_BE=false}（那种格子只有连接需要 BE），而减速顶要每 tick 检测转向架、
     * 要存档位，所以必须抬成 true。曲线和坡道<b>不动</b>：它们的 BE 里有真实的连接，
     * 交给 Create 自己设 true。
     *
     * <p>为什么放在方块层而不是铺轨物品里：铺设路径不止一条（Create 的两点铺轨、
     * 物品单放、结构 / 命令 / 其它模组写方块），挂在 {@code onPlace} 上哪条都能自愈，
     * 也不用再往 {@code TrackBlockItem.useOn} 里塞东西——那条链路一碰就断。
     */
    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (level.isClientSide) {
            return;
        }
        // 曲线、道岔、坡道不放减速顶：整格退回 Create 的普通轨道（create:track）。
        // 这是唯一能同时覆盖「两点铺轨 / 物品单放 / 结构 / 命令」四种写入路径的钩子；
        // Create 的 placeTracks 是先 setBlock 再 getBlockEntity 写连接，所以在这里
        // 换掉方块，随后它拿到的是普通轨道的方块实体，连接照旧写进去，轨道图不断。
        if (!isStraightShape(state.getValue(TrackBlock.SHAPE))) {
            demoteToVanilla(level, pos, state);
            return;
        }
        if (state.getValue(TrackBlock.HAS_BE)) {
            return;
        }
        ensureBlockEntity(level, pos);
    }

    // ------------------------------------------------------------ 退回普通轨道

    /** 缓存 {@code create:track}，避免每格放置都查一次注册表。 */
    private static Block vanillaTrack;

    /**
     * 铺到非直股（曲线 / 道岔 / 坡道）时把这一格换成 Create 的普通轨道。
     *
     * <p>属性逐个搬过去，所以 shape / turn / waterlogged / HAS_BE 与铺设计算出来的
     * 完全一致，只是不再带减速顶。方块实体不手动搬运：Create 的 {@code placeTracks}
     * 在 setBlock 之后才取方块实体并写 {@code BezierConnection}，换掉后它拿到的是
     * 新建的普通轨道方块实体，连接不会丢。
     */
    public static void demoteToVanilla(Level level, BlockPos pos, BlockState state) {
        Block plain = vanillaTrack();
        if (plain == null || plain == state.getBlock()) {
            return;
        }
        level.setBlock(pos, copySharedProperties(state, plain.defaultBlockState()), Block.UPDATE_ALL);
    }

    /**
     * 按注册表拿 {@code create:track}。
     *
     * <p>不用 {@code AllBlocks.TRACK}：那会牵出 registrate 的 {@code BlockEntry}，
     * 离线编译的 classpath 里没有它，而这里只需要「普通轨道」这一件事。
     */
    private static Block vanillaTrack() {
        if (vanillaTrack == null) {
            vanillaTrack = BuiltInRegistries.BLOCK.get(
                    ResourceLocation.fromNamespaceAndPath("create", "track"));
        }
        return vanillaTrack;
    }

    /** 把同名属性原样搬过去（两边的属性集合都来自 create:track 的 blockstate）。 */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static BlockState copySharedProperties(BlockState from, BlockState to) {
        for (Property<?> property : from.getProperties()) {
            if (!to.hasProperty(property)) {
                continue;
            }
            to = to.setValue((Property) property, (Comparable) from.getValue(property));
        }
        return to;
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

    /**
     * 轨道走向：shape 决定轴向，用于扫描转向架。
     *
     * <p>只对单轴形状（ZO / XO）准确；斜线请用 {@link #trackDirection(BlockState)}，
     * 对角走向 {@link Direction} 表达不了。这里保留是给诊断显示用的。
     */
    public static Direction axisOf(BlockState state) {
        return state.getValue(TrackBlock.SHAPE) == TrackShape.XO
                ? Direction.EAST : Direction.NORTH;
    }

    /**
     * 轨道走向的单位向量（x, z）。
     *
     * <p>ZO 沿 z、XO 沿 x、PD 沿 +x+z、ND 沿 +x-z。
     * 扫描器会自己归一化，所以这里只给整数分量。
     */
    public static double[] trackDirection(BlockState state) {
        return switch (state.getValue(TrackBlock.SHAPE)) {
            case XO -> new double[]{1, 0};
            case PD -> new double[]{1, 1};
            case ND -> new double[]{1, -1};
            default -> new double[]{0, 1};
        };
    }
}
