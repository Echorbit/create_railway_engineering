package com.echorbit.railwayengineering.item;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;

/**
 * 带说明的方块物品。
 * <p>
 * 两个语言键，都由 {@code getDescriptionId()} 派生（即 {@code block.create_railway_engineering.<名>}）：
 * <ul>
 *   <li>{@code .desc} —— 灰色，一句话说清这方块干什么；</li>
 *   <li>{@code .hint} —— 深灰，写操作方式和关键参数。</li>
 * </ul>
 * 分成两行是有意的：上面回答"这是什么"，下面回答"我要怎么用"。
 */
public class DescribedBlockItem extends BlockItem {
    public DescribedBlockItem(Block block, Properties props) {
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
