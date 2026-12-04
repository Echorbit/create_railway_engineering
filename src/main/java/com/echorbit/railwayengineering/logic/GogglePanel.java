package com.echorbit.railwayengineering.logic;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

/**
 * Row formatting for the Engineer's Goggles panel.
 *
 * <p>Create draws the item icon over the panel's top-left corner: {@code GoggleOverlayRenderer} puts it at
 * {@code (x + 10, y - 16)} while the text starts at {@code (x + 12, y - 12)}, so the icon covers the first
 * 16 px of every row's leading edge. Create's own panels clear it with {@code LangBuilder.forGoggles}, whose
 * default indent is four spaces: {@code getIndents(font, 4)} returns the pixel count as a space count while
 * the vanilla space glyph is exactly 4 px wide, giving 4 spaces = 16 px. This class repeats that indent so
 * the panel lines up with Create's own and no row starts underneath the icon.
 *
 * <p>catnip is not a dependency here, hence the hand-written equivalent instead of {@code forGoggles}.
 */
public final class GogglePanel {
    /** Four spaces, matching {@code LangBuilder.forGoggles}'s default of 16 px. */
    private static final String INDENT = "    ";

    private GogglePanel() {
    }

    /** One grey row of the panel, indented clear of the overlay icon. */
    public static Component row(Component value) {
        return Component.literal(INDENT).append(value).withStyle(ChatFormatting.GRAY);
    }
}
