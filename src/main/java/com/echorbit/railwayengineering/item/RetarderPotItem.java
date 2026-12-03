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
 * <p>两种轨道都认：Create 原版轨道、汽鸣铁道等等，只要是继承 {@code TrackBlock}
 * 的直股就能整格换成带一对减速顶的轨道；换成之后轨道功能不变，顶也跟着列车一起工作。
 *
 * <p>装顶只认<b>平地、直线、不带接头</b>的格子，这一点和铺「带减速顶的列车轨道」不同：
 * 后者遇到弯道、坡道、道岔会安静地铺成普通轨道，而这里是对着既有轨道加装，
 * 装不上就必须明确拒绝——不能把顶挪到旁边冒充，也不能让玩家以为装上去了。
 */
public class RetarderPotItem extends DescribedBlockItem implements TrackDeviceItem {

    private static final String MSG_STRAIGHT_ONLY = "create_railway_engineering.msg.retarder_pot.straight_only";
    private static final String MSG_JOINT = "create_railway_engineering.msg.retarder_pot.joint";
    private static final String MSG_EXISTS = "create_railway_engineering.msg.retarder_track.exists";

    public RetarderPotItem(Block block, Properties props) {
        super(block, props);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Level level = ctx.getLevel();
        BlockPos pos = ctx.getClickedPos();
        BlockState target = level.getBlockState(pos);

        if (!(target.getBlock() instanceof TrackBlock)) {
            // 不是轨道：按普通方块放一台地面减速顶
            return super.useOn(ctx);
        }
        if (target.getBlock() instanceof RetarderTrackBlock) {
            return reject(ctx, MSG_EXISTS);
        }
        if (isSwitchLike(target)
                || !RetarderTrackBlock.isStraightShape(target.getValue(TrackBlock.SHAPE))) {
            return reject(ctx, MSG_STRAIGHT_ONLY);
        }
        // 带真实贝塞尔连接的一格是曲线 / 坡道的端点，整格换掉会把连接扯断。
        // 不能只看 HAS_BE：本模组装顶时会强制置 true，拆顶后若没还原成 false，
        // 这格就顶着一个"假接头"再也装不回去 —— 以方块实体里真有没有连接为准。
        if (RetarderTrackBlock.hasRealConnection(level, pos)) {
            return reject(ctx, MSG_JOINT);
        }

        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        BlockState placed = ((RetarderTrackBlock) ModBlocks.RETARDER_TRACK.get())
                .fromTrack(target, level, pos);
        if (placed == null) {
            return reject(ctx, MSG_STRAIGHT_ONLY);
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

    /**
     * 装不上时把原因送到动作栏。
     *
     * <p>两端都发：返回 {@code FAIL} 时客户端根本不会把这次点击发给服务端，
     * 只写服务端分支玩家就永远看不到原因。
     */
    private static InteractionResult reject(UseOnContext ctx, String key) {
        if (ctx.getPlayer() != null) {
            ctx.getPlayer().displayClientMessage(Component.translatable(key), true);
        }
        return InteractionResult.FAIL;
    }
}
