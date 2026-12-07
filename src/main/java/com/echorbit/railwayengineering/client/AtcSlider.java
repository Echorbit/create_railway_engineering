package com.echorbit.railwayengineering.client;

import java.util.function.IntConsumer;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/**
 * A scale for the automatic ceiling, in the window's own palette.
 *
 * <p><b>Why the ATC window gets its own slider.</b> The mod already has one, and it is built for
 * Create's brass instrument panels: cream knob, copper trough, logarithmic travel over five decades.
 * None of that fits here. This window is a dark map overlay, its values are linear, and a brass bar
 * on it would read as a piece of another machine. What is shared is the idea - a graduated bar with
 * the reached part filled in and a knob that is a pointer rather than a pebble - and the palette is
 * this window's own.
 *
 * <p><b>Linear, because the range is a range.</b> The brass slider is logarithmic because it spans
 * five decades of mass and a linear travel would put every real value in its first twenty pixels.
 * Zero to five hundred kilometres per hour has no such problem: a hundred is a fifth of the way
 * along, which is where a reader expects a hundred to be.
 *
 * <p><b>The number moves with the hand, the unit hears about it once.</b> Every pixel of a drag is a
 * new value, and a packet per pixel would write the block entity, mark it dirty and push a data slot
 * back sixty times a second for a number nothing reads until the next speed is asked for. The drag is
 * local; {@link #endDrag} sends exactly one value.
 *
 * <p>No text is drawn on the widget. The readout sits above the bar on the panel's own ground, so the
 * knob never covers the number it is setting.
 */
class AtcSlider extends AbstractWidget {

    private static final int INK = 0xFF04090D;
    private static final int TROUGH = 0xFF12202B;
    private static final int TROUGH_LIT = 0xFF22384A;
    private static final int FILL = 0xFF3E6EA8;
    private static final int MARK = 0xFF2C4257;
    private static final int HANDLE = 0xFFD9E6F2;
    private static final int HANDLE_EDGE = 0xFF04090D;
    private static final int HANDLE_HOT = 0xFFFFFFFF;

    private static final int HANDLE_W = 6;
    private static final int HANDLE_H = 12;
    private static final int BAR_H = 6;

    /** The top of the scale, in whatever unit the caller counts in. */
    private final int max;

    /** What the hand is on; leads the unit while a drag is in progress. */
    private int value;
    private boolean dragging;

    /** Told once, on release, with the value the hand left behind. */
    private final IntConsumer commit;

    AtcSlider(int x, int y, int width, int height, int max, int value, IntConsumer commit) {
        super(x, y, width, height, Component.empty());
        this.max = Math.max(1, max);
        this.value = Mth.clamp(value, 0, this.max);
        this.commit = commit;
    }

    int displayValue() {
        return value;
    }

    boolean isDragging() {
        return dragging;
    }

    void beginDrag(double mouseX) {
        dragging = true;
        moveHandle(mouseX);
    }

    void dragTo(double mouseX) {
        if (dragging) {
            moveHandle(mouseX);
        }
    }

    void endDrag() {
        if (dragging) {
            dragging = false;
            commit.accept(value);
        }
    }

    /**
     * Follow the unit when it changes from somewhere else, which is usually the echo of this drag.
     *
     * <p>Ignored mid-drag: while the hand is down the hand is the truth, and adopting the echo would
     * drag the knob back to the previous value under the finger.
     */
    void syncFromModel(int current) {
        if (dragging) {
            return;
        }
        value = Mth.clamp(current, 0, max);
    }

    private void moveHandle(double mouseX) {
        int travel = this.width - HANDLE_W - 8;
        double fraction = Mth.clamp((mouseX - getX() - 4 - HANDLE_W / 2.0) / travel, 0.0, 1.0);
        value = (int) Math.round(fraction * max);
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        boolean hot = dragging || isMouseOver(mouseX, mouseY);
        int middle = getY() + this.height / 2;
        int from = getX() + 4 + HANDLE_W / 2;
        int to = getX() + this.width - 4 - HANDLE_W / 2;
        int barTop = middle - BAR_H / 2;
        int barBottom = barTop + BAR_H;
        int knot = from + (int) Math.round((to - from) * ((double) value / max));
        int centre = knot + HANDLE_W / 2;

        graphics.fill(from - 2, barTop - 1, to + 2, barBottom + 1, INK);
        graphics.fill(from - 1, barTop, to + 1, barBottom, TROUGH);
        graphics.fill(from - 1, barTop, centre, barBottom, FILL);
        graphics.fill(from - 1, barTop, centre, barTop + 1, TROUGH_LIT);
        // One mark every tenth of the scale, longer at the half and the end: a bar with no landmarks
        // says nothing about where in the range the handle sits, which is the only thing a scale is
        // for. Ten marks over two hundred pixels is one every twenty, which reads as a scale rather
        // than as hatching.
        for (int tenth = 0; tenth <= 10; tenth++) {
            int x = from + (int) Math.round((to - from) * (tenth / 10.0));
            boolean major = tenth == 0 || tenth == 5 || tenth == 10;
            graphics.fill(x, barTop + 1, x + 1, barBottom - (major ? 1 : 3), MARK);
        }

        int right = knot + HANDLE_W;
        int top = middle - HANDLE_H / 2;
        int bottom = top + HANDLE_H;
        graphics.fill(knot, top, right, bottom, HANDLE_EDGE);
        graphics.fill(knot + 1, top + 1, right - 1, bottom - 1, hot ? HANDLE_HOT : HANDLE);
        graphics.fill(centre - 1, top + 2, centre, bottom - 2, FILL);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput narration) {
        // The readout above the scale is ordinary label text and is already reachable; reading the
        // number again here would say it twice.
    }
}
