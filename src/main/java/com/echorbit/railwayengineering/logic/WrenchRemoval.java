package com.echorbit.railwayengineering.logic;

import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.registry.ModItems;
import com.simibubi.create.AllSoundEvents;
import com.simibubi.create.content.trains.track.TrackBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/**
 * 扳手拆顶：只对「另装上去的」那一对减速顶生效。
 *
 * <p>两种来源共用一个方块，靠 {@link RetarderTrackBlock#MOUNTED} 区分：
 * <ul>
 *   <li>{@code mounted=true} —— 玩家拿「减速顶」右键既有直轨装上去的。
 *       扳手右键把顶拆下来（掉一台减速顶物品），轨道恢复成 Create 普通直轨，
 *       shape、HAS_BE、waterlogged 原样带过去，轨道图不断；</li>
 *   <li>{@code mounted=false} —— 用「带减速顶的列车轨道」铺出来的。
 *       顶与轨是一体，扳手不接手，只能整格拆掉重铺。</li>
 * </ul>
 *
 * <p>监听 {@code RightClickBlock} 而不是覆写 {@code Block#useItemOn}：扳手是物品行为，
 * 物品的 {@code useOn} 先于方块的 {@code useItemOn}，不在这里拦下来就轮不到我们。
 */
public final class WrenchRemoval {
    private WrenchRemoval() {
    }

    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        // 只认主手，副手拿着扳手时别重复触发一遍
        if (event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        if (!(event.getItemStack().getItem() instanceof com.simibubi.create.content.equipment.wrench.WrenchItem)) {
            return;
        }
        Level level = event.getLevel();
        BlockPos pos = event.getPos();
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof RetarderTrackBlock)) {
            return;
        }
        if (!state.getValue(RetarderTrackBlock.MOUNTED)) {
            return;
        }

        // 先拦住扳手自己的逻辑，两侧表现一致
        event.setCanceled(true);
        event.setCancellationResult(InteractionResult.SUCCESS);
        if (level.isClientSide) {
            return;
        }

        // 直接查注册表拿 create:track，不走 AllBlocks —— 那会牵出 registrate 的
        // BlockEntry 类型，离线编译的 classpath 里没有它，且这里只需要"普通轨道"这一件事。
        Block track = BuiltInRegistries.BLOCK.get(
                ResourceLocation.fromNamespaceAndPath("create", "track"));
        BlockState plain = track.defaultBlockState()
                .setValue(TrackBlock.SHAPE, state.getValue(TrackBlock.SHAPE))
                .setValue(TrackBlock.HAS_BE, state.getValue(TrackBlock.HAS_BE))
                .setValue(TrackBlock.WATERLOGGED, state.getValue(TrackBlock.WATERLOGGED));
        level.setBlock(pos, plain, Block.UPDATE_ALL);
        Block.popResource(level, pos, new ItemStack(ModItems.RETARDER_POT.get()));
        AllSoundEvents.WRENCH_REMOVE.playOnServer(level, pos);
    }
}
