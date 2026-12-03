package com.echorbit.railwayengineering.item;

import com.echorbit.railwayengineering.block.RetarderTrackBlock;
import com.echorbit.railwayengineering.registry.ModBlocks;
import com.simibubi.create.content.trains.track.TrackBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 减速顶物品：<b>对着列车轨道使用就装到轨道上</b>，对着别处则放一台地面减速顶。
 *
 * <p>两种轨道都认：Create 原版轨道、气鸣铁道等等，只要是继承 {@code TrackBlock}
 * 的直股（{@code shape} 为 zo / xo、没有贝塞尔连接、不是道岔），就能整格换成
 * 带一对减速顶的轨道；换成之后轨道功能不变，顶也跟着列车一起工作。
 *
 * <p>曲线、坡道和道岔不换（会扯断连接），这时退回普通放置，在点击面旁边放一台
 * 地面减速顶——那也是真实编组场里"装在股道外侧"的一种用法。
 */
public class RetarderPotItem extends DescribedBlockItem implements TrackDeviceItem {
    public RetarderPotItem(Block block, Properties props) {
        super(block, props);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        BlockPos pos = ctx.getClickedPos();
        BlockState target = level.getBlockState(pos);

        if (target.getBlock() instanceof RetarderTrackBlock) {
            return reject(level, ctx, "create_railway_engineering.msg.retarder_track.exists");
        }
        if (!(target.getBlock() instanceof TrackBlock)) {
            // 不是轨道：按普通方块放一台地面减速顶
            return super.useOn(ctx);
        }
        if (isSwitchLike(target)
                || !RetarderTrackBlock.isStraightShape(target.getValue(TrackBlock.SHAPE))
                || target.getValue(TrackBlock.HAS_BE)) {
            // 换不了就把顶放到轨道旁边（点击面的相邻格），不硬拆轨道
            return super.useOn(ctx);
        }
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        BlockState placed = ((RetarderTrackBlock) ModBlocks.RETARDER_TRACK.get()).fromTrack(target);
        if (placed == null) {
            return super.useOn(ctx);
        }
        level.setBlock(pos, placed, Block.UPDATE_ALL);
        level.playSound(null, pos, placed.getSoundType().getPlaceSound(),
                SoundSource.BLOCKS, 1.0F, 1.0F);
        if (ctx.getPlayer() != null && !ctx.getPlayer().getAbilities().instabuild) {
            ctx.getItemInHand().shrink(1);
        }
        return InteractionResult.CONSUME;
    }

    /**
     * 道岔类轨道：本模组不做道岔，但别的模组的道岔方块也继承 {@code TrackBlock}。
     * 那些方块整格换掉会把尖轨/辙叉扯断，所以按类名挡一道——比硬编码某个类稳，
     * 换了道岔实现也不用改这里。
     */
    private static boolean isSwitchLike(BlockState state) {
        return state.getBlock().getClass().getSimpleName().contains("Switch");
    }

    /** 拒绝安装并把原因送到动作栏。客户端不重复发一遍，免得刷两条。 */
    private static InteractionResult reject(Level level, UseOnContext ctx, String key) {
        if (!level.isClientSide && ctx.getPlayer() != null) {
            ctx.getPlayer().displayClientMessage(Component.translatable(key), true);
        }
        return InteractionResult.FAIL;
    }
}
