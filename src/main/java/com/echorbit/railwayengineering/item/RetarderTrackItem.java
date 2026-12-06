package com.echorbit.railwayengineering.item;

import net.minecraft.world.level.block.Block;

/**
 * Retarder Track: one <b>track block carrying its own pair of retarders</b>.
 *
 * <p>The behaviour lives entirely on the block side — appearance (only the four straight models
 * carry pots), detection and braking (the block entity), and the block entity itself
 * ({@code RetarderTrackBlock#onPlace} only raises {@code HAS_BE} on straight runs). The item adds
 * nothing but the tooltip description from {@link DescribedTrackItem}, and in particular does not
 * override {@code useOn}: Create's laying chain must stay untouched. See {@link DescribedTrackItem}
 * for why.
 */
public class RetarderTrackItem extends DescribedTrackItem {

    public RetarderTrackItem(Block block, Properties props) {
        super(block, props);
    }
}
