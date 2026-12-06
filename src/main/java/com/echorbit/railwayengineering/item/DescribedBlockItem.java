package com.echorbit.railwayengineering.item;

import java.util.List;
import net.minecraft.world.item.BlockItem;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;

/**
 * A block item whose tooltip is one line, with the long version behind Shift.
 *
 * <p>The keys are {@code getDescriptionId()} + {@code .desc} for the sentence that always shows and
 * {@code .desc.full} for the detail: see {@link ItemDescriptions} for why the split exists at all.
 */
public class DescribedBlockItem extends BlockItem {
    public DescribedBlockItem(Block block, Properties props) {
        super(block, props);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> lines,
                                TooltipFlag flag) {
        super.appendHoverText(stack, ctx, lines, flag);
        ItemDescriptions.append(this, flag, lines);
    }
}
