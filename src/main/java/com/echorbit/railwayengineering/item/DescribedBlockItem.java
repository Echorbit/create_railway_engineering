package com.echorbit.railwayengineering.item;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;

/**
 * A block item with a description.
 * <p>
 * Two language keys, both derived from {@code getDescriptionId()} (i.e.
 * {@code block.create_railway_engineering.<name>}):
 * <ul>
 *   <li>{@code .desc} — grey, one sentence on what the block does;</li>
 *   <li>{@code .hint} — dark grey, how to use it and the key parameters.</li>
 * </ul>
 * Splitting into two lines is deliberate: the first answers "what is this", the second "how do I use it".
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
