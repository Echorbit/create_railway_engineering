package com.echorbit.railwayengineering.logic;

import com.echorbit.railwayengineering.block.RetarderPotBlock;
import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.blockentity.RetarderPotBlockEntity;
import com.echorbit.railwayengineering.blockentity.RetarderTrackBlockEntity;
import com.echorbit.railwayengineering.registry.ModItems;
import com.simibubi.create.AllSoundEvents;
import com.simibubi.create.content.equipment.wrench.WrenchItem;
import com.simibubi.create.content.trains.track.TrackBlock;
import com.simibubi.create.content.trains.track.TrackBlockEntity;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/**
 * 扳手交互：临界速度档位调整 + 拆顶，全部只认 Create 的扳手。
 *
 * <p>分工沿用 Create 自己的习惯 —— 扳手右键是「调」，潜行 + 扳手是「拆」：
 * <ul>
 *   <li>不潜行 + 扳手：切换临界速度档位。地面减速顶和轨道内嵌减速顶通用，
 *       改用扳手是为了不让人空手误触把整条线的档位调乱；</li>
 *   <li>潜行 + 扳手：把「另装上去的」顶拆下来（掉一台减速顶物品），轨道恢复成
 *       Create 普通直轨，shape / HAS_BE / waterlogged 原样带过去，轨道图不断。
 *       一体式（用「带减速顶的列车轨道」铺出来的）不给拆，只提示要拆整格，
 *       否则会把轨道拆断。</li>
 * </ul>
 *
 * <p>监听 {@code RightClickBlock} 而不是覆写 {@code Block#useItemOn}：扳手是物品行为，
 * 物品的 {@code useOn} 先于方块的 {@code useItemOn}，不在这里拦下来就轮不到我们。
 */
public final class WrenchInteraction {
    private WrenchInteraction() {
    }

    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        // 只认主手，副手拿着扳手时别重复触发一遍
        if (event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        if (!(event.getItemStack().getItem() instanceof WrenchItem)) {
            return;
        }
        Level level = event.getLevel();
        BlockPos pos = event.getPos();
        BlockState state = level.getBlockState(pos);
        Player player = event.getEntity();

        // ---------------------------------------------------------- 地面减速顶
        if (state.getBlock() instanceof RetarderPotBlock) {
            // 先拦住扳手自己的逻辑（它会把 FacingBlock 转个方向），两侧表现一致
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.SUCCESS);
            if (!level.isClientSide && level.getBlockEntity(pos) instanceof RetarderPotBlockEntity pot) {
                announce(level, pos, player, pot.cycleCritical());
            }
            return;
        }

        // ---------------------------------------------------------- 轨道内嵌减速顶
        if (!(state.getBlock() instanceof RetarderTrackBlock)) {
            return;
        }
        // 旧版本铺出来的格子可能没有方块实体（HAS_BE=false），先补上再调档
        if (!level.isClientSide) {
            RetarderTrackBlock.ensureBlockEntity(level, pos);
            state = level.getBlockState(pos);
        }
        boolean mounted = state.getValue(RetarderTrackBlock.MOUNTED);

        if (player != null && player.isShiftKeyDown()) {
            // 潜行 = 拆。一体式的顶和轨道是同一次放置的，拆了轨道会断，只提示
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.SUCCESS);
            if (level.isClientSide) {
                return;
            }
            if (!mounted) {
                if (player != null) {
                    player.displayClientMessage(
                            Component.translatable("message.create_railway_engineering.pot_fixed"), true);
                }
                return;
            }
            unmount(level, pos, state, player);
            return;
        }

        // 不潜行 = 调档
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof RetarderTrackBlockEntity track) {
            announce(level, pos, player, track.cycleCritical());
        }
    }

    /** 切换成功后的反馈：新档位（km/h）+ 扳手转动音。 */
    private static void announce(Level level, BlockPos pos, Player player, double blocksPerTick) {
        AllSoundEvents.WRENCH_ROTATE.playOnServer(level, pos, 0.6f, 1.0f);
        if (player == null) {
            return;
        }
        double kmh = RetarderDrive.blocksPerTickToKmh(blocksPerTick);
        player.displayClientMessage(
                Component.translatable("message.create_railway_engineering.pot_critical",
                        String.format(Locale.ROOT, "%.1f", kmh)), true);
    }

    /** 拆掉另装上去的顶：整格换回 Create 普通直轨并掉一台减速顶。 */
    private static void unmount(Level level, BlockPos pos, BlockState state, Player player) {
        // 这一格真有贝塞尔连接就不能动：拆掉方块实体会把曲线/坡道的连接扯断。
        // 正常装顶的格子是 HAS_BE=false 的直线，走不到这里，但别家轨道可能有意外组合。
        if (level.getBlockEntity(pos) instanceof TrackBlockEntity be && !be.getConnections().isEmpty()) {
            if (player != null) {
                player.displayClientMessage(
                        Component.translatable("message.create_railway_engineering.pot_jointed"), true);
            }
            return;
        }

        // 直接查注册表拿 create:track，不走 AllBlocks —— 那会牵出 registrate 的
        // BlockEntry 类型，离线编译的 classpath 里没有它，且这里只需要"普通轨道"这一件事。
        Block track = BuiltInRegistries.BLOCK.get(
                ResourceLocation.fromNamespaceAndPath("create", "track"));

        // HAS_BE 必须还原成 false。
        // 装顶时本模组把它强制置了 true（减速顶要 tick、要存档位），但那个 true
        // 对普通直线轨道是个"假信号"：RetarderPotItem 靠 HAS_BE 判断"这格带着曲线/
        // 坡道接头"，于是拆完顶就再也装不回去。原版直线轨道的 HAS_BE 本来就是 false
        // （TrackPlacement 对水平直线不写 BezierConnection），这里必须还原。
        BlockState plain = track.defaultBlockState()
                .setValue(TrackBlock.SHAPE, state.getValue(TrackBlock.SHAPE))
                .setValue(TrackBlock.HAS_BE, Boolean.FALSE)
                .setValue(TrackBlock.WATERLOGGED, state.getValue(TrackBlock.WATERLOGGED));
        level.setBlock(pos, plain, Block.UPDATE_ALL);
        Block.popResource(level, pos, new ItemStack(ModItems.RETARDER_POT.get()));
        AllSoundEvents.WRENCH_REMOVE.playOnServer(level, pos);
    }
}
