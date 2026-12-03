package com.echorbit.railwayengineering.item;

import com.simibubi.create.content.trains.track.TrackBlockItem;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;

/**
 * 「带减速顶的列车轨道」：一节<b>自带一对减速顶的轨道</b>，铺法与 Create 的列车轨道完全一致。
 *
 * <p>继承 {@link TrackBlockItem}，所以两点选线、曲线、坡道、自动接轨、拆轨回退全部由
 * Create 自己那套逻辑负责——{@code TrackPlacement} 铺轨时取的是
 * {@code ((BlockItem) stack.getItem()).getBlock()}，也就是本模组的方块，
 * 因此不需要再维护一份铺轨代码，也不会出现"铺上去接不进轨道图"的半成品。
 *
 * <p>曲线、坡道段会铺成普通轨道外观（上面没有减速顶）：真实编组场的制动位本来
 * 也只在直股上，顶装在曲线上没有意义。
 *
 * <p>若要把<b>已有的</b>一格直轨换成带顶的，仍然用「减速顶」物品对着它使用——
 * 那是替换，不是铺设，两件事分开。
 */
public class RetarderTrackItem extends TrackBlockItem {
    public RetarderTrackItem(Block block, Properties props) {
        super(block, props);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> lines, TooltipFlag flag) {
        super.appendHoverText(stack, ctx, lines, flag);
        String id = getDescriptionId();
        lines.add(Component.translatable(id + ".desc").withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable(id + ".hint").withStyle(ChatFormatting.DARK_GRAY));
    }
}
