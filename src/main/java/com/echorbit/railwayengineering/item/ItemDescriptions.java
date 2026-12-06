package com.echorbit.railwayengineering.item;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.TooltipFlag;

/**
 * The tooltip every item in this mod carries: one line, and the rest behind Shift.
 *
 * <p><b>Why it is not one long paragraph.</b> These blocks do a lot - a gearbox splits a kinetic
 * network, a console carries three handles and six addressed switches, a section sensor is a track
 * circuit - and the first version said all of it, every time. A player moving the mouse across a
 * creative tab then reads a wall of text per icon: the wall is skipped, and the one line that says
 * what the thing is gets skipped with it.
 *
 * <p>So the rule is the one the mods around this one already follow. The default tooltip carries a
 * single sentence - what the block is, in the terms a player already has - and a hint that there is
 * more. Holding Shift replaces the hint with the full description, wrapped at sentence ends so it
 * reads as a list of facts rather than as a paragraph. Nothing is lost; it is behind a key.
 *
 * <p>The keys come from {@code getDescriptionId()}, so a new item needs no Java at all: a
 * {@code .desc} line and, if it is worth more, a {@code .desc.full} one.
 */
final class ItemDescriptions {

    /** "Hold [Shift] for details", in the player's language. */
    private static final String EXPAND = "create_railway_engineering.tooltip.expand";

    static void append(Item item, TooltipFlag flag, List<Component> lines) {
        String id = item.getDescriptionId();
        lines.add(Component.translatable(id + ".desc").withStyle(ChatFormatting.GRAY));
        if (flag.hasShiftDown()) {
            lines.add(Component.translatable(id + ".desc.full")
                    .withStyle(ChatFormatting.DARK_GRAY));
        } else {
            lines.add(Component.translatable(EXPAND)
                    .withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
        }
    }

    private ItemDescriptions() {
    }
}
