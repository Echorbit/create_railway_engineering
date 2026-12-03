package com.echorbit.railwayengineering.item;

import com.simibubi.create.content.trains.track.TrackBlockItem;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;

/**
 * Retarder Track: one <b>track block carrying its own pair of retarders</b>.
 *
 * <p><b>{@code useOn} is deliberately not overridden</b> — that is the point, and the key to the last bug fix.
 *
 * <p>Create's two-point selection, preview line, automatic joining, continuous extension and track-removal
 * rollback all live inside {@link TrackBlockItem#useOn} and depend on two data components it maintains itself
 * ({@code TRACK_CONNECTING_FROM} / {@code TRACK_EXTENDED_CURVE}). If a subclass inserts one check in the
 * middle and returns {@code FAIL}, the chain breaks: when the second click lands somewhere "not strictly
 * coaxial / diagonal", Create would normally lay a curve, but we refuse first — which looks like "clicking does
 * nothing and it will not connect".
 *
 * <p>Railway (Steam 'n' Rails) registers items for its custom track with
 * {@code .item(TrackBlockItem::new)} as well, adding no subclass logic, and its track lays exactly like
 * vanilla.
 *
 * <p>So where did "retarders only on straight runs" go? It moved to the <b>block side</b>:
 * <ul>
 *   <li>Appearance: retarders are only drawn on the four models {@code z_ortho / x_ortho / pd / nd}; curves
 *       and slopes keep Create's own segmented models, which have no pots anyway;</li>
 *   <li>Behaviour: {@code RetarderTrackBlockEntity.tick} checks the shape up front and skips anything that is
 *       not a straight run;</li>
 *   <li>Block entity: {@link com.echorbit.railwayengineering.block.RetarderTrackBlock#onPlace} only adds
 *       {@code HAS_BE} to straight runs, and curve connections stay under Create's control.</li>
 * </ul>
 *
 * <p>Whether what gets laid is this mod's block is not up to the item either:
 * {@code TrackPlacement.placeTracks} resolves the block via {@code TrackMaterial.getBlock()}, and
 * {@code TrackMaterial.fromItem} goes through the block's {@code getMaterial()}, so laying with this item held
 * necessarily produces this mod's block (see
 * {@link com.echorbit.railwayengineering.registry.ModTrackMaterial}).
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
