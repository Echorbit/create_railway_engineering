package com.echorbit.railwayengineering.item;

import com.simibubi.create.content.trains.track.TrackBlockItem;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;

/**
 * A track item whose tooltip carries a one-line description.
 *
 * <p>{@code useOn} is deliberately <b>not</b> overridden. Create's two-point selection, preview
 * line, automatic joining, continuous extension and removal rollback all live inside
 * {@link TrackBlockItem#useOn} and depend on two data components it maintains itself
 * ({@code TRACK_CONNECTING_FROM} / {@code TRACK_EXTENDED_CURVE}). Inserting a check in the middle
 * breaks the chain — the symptom is "clicking does nothing and it never connects".
 *
 * <p>What actually decides the block being laid is the {@code TrackMaterial} attached to the block:
 * {@code TrackPlacement.placeTracks} resolves the block via {@code trackMaterial.getBlock()}, not via
 * the held item. So nothing about laying needs to be special-cased per item; the tooltip is the only
 * thing this class adds.
 *
 * <p>The keys come from {@code getDescriptionId()} + {@code .desc} and {@code .desc.full}, so a new
 * track item needs two language entries and no Java at all. The second only shows with Shift held:
 * see {@link ItemDescriptions}.
 */
public class DescribedTrackItem extends TrackBlockItem {

    public DescribedTrackItem(Block block, Properties props) {
        super(block, props);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> lines,
                                TooltipFlag flag) {
        super.appendHoverText(stack, ctx, lines, flag);
        ItemDescriptions.append(this, flag, lines);
    }
}
