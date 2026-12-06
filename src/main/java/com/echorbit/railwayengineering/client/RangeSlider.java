package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.menu.FrequencyMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/**
 * The editor's one slider: a graduated brass scale, in Create's palette.
 *
 * <p><b>Why a slider and not the two buttons this replaced.</b> Buttons walked the scale one step
 * at a time, so crossing a box of a million steps would have been a million clicks, and the value
 * was read out beside them rather than shown on anything you could point at. Dragging puts the whole
 * range under the hand and the knob says where in that range the setting sits -- which is how the
 * scale of a real instrument is set.
 *
 * <p><b>The same widget serves two kinds of setting</b>, and the difference is the travel: an
 * instrument's full scale, and the four critical-speed steps of a retarder section. A step row is
 * linear and has a notch at every step, because four settings spread over a logarithmic travel would
 * put three of them in the last forty pixels; a full scale keeps the logarithm described below.
 *
 * <p><b>The travel is logarithmic, because the mass box spans five decades.</b> The speed box is
 * 1..300 m/s. The mass box is 1..1,000,000 steps of 100 kpg, that is 100 kpg to 100,000,000 kpg. On
 * a linear travel a single car -- 1000 kpg -- would sit one percent of the way along and the entire
 * working range of a normal consist would live in the first twenty pixels, unsettable. The knob is
 * therefore placed by the logarithm of the box value: every decade of the box takes the same
 * distance, so a car sits a sixth of the way along a scale car and a loaded train four fifths along
 * it, and both can be set. That is also how a dial with five decades on its face is marked.
 *
 * <p><b>The graduations follow the value, not the pixels.</b> Marks go at 1, 2 and 5 of each decade
 * when the box is three and a half decades wide or less -- 1..300 gives 1/2/5/10/20/50/100/200 -- and
 * at 1 and 5 when it is wider, which is the mass box: 100k, 500k, 1M, 5M ... 100M. Decades are drawn
 * as longer marks. Both sequences land on numbers a player can name, which is the whole point of a
 * scale, and the wider one keeps twenty marks off a hundred and forty pixels.
 *
 * <p><b>It is drawn as a graduated scale rather than as vanilla's slider.</b> Vanilla's
 * {@code widget/slider} sprites are a near-black trough meant for the dark options screen; on a
 * {@code #C6C6C6} panel they read as a black bar cut out of the window. Vanilla's slider is also
 * ungraduated -- it says nothing about where the value sits in the range except where the handle
 * happens to be, so a player dragging it has no landmarks.
 *
 * <p>So the track is a brass bar in Create's own copper ramp, with the part the value has already
 * reached filled in bright copper against the darker trough. That fill is what makes it read as a
 * gauge rather than as a line with ticks on it, and it is the same thing a Create value bar does.
 * The knob is cream against the copper, outlined in near-black, with a dark line down its middle so
 * it is a pointer standing on a mark, not a pebble on a wire.
 *
 * <p><b>The number moves while the hand moves; the device changes when the hand lets go.</b> Every
 * pixel of a drag is a new value, and sending one packet per pixel would have the block entity
 * notify its neighbours, recompute its strength and broadcast to the link network a few hundred
 * times a second -- which the redstone update path is not built for and which no player asked for.
 * So the drag is local and {@link #commit} sends exactly one value when it ends.
 *
 * <p>No text is drawn on the slider. The readout sits above it on its brass plate, so the knob never
 * covers the number it is setting -- vanilla's sliders put the caption on the track, which works for
 * "Music: 100%" and not for a value the player is watching change.
 */
public class RangeSlider extends AbstractWidget {

    /**
     * Create's palette: the ink its scales and labels are drawn in, and the four stops of the brass
     * ramp its knobs and value boxes use. Sampled from {@code assets/create/textures/gui}.
     */
    private static final int INK = 0xFF5A3620;
    private static final int BRASS_OUTLINE = 0xFF2A1408;
    private static final int BRASS = 0xFFCEA05A;
    private static final int BRASS_LIGHT = 0xFFE9D7BC;
    private static final int BRASS_SHADE = 0xFF8A5A33;
    private static final int HIGHLIGHT = 0xFFFFFFFF;

    /** The handle is eight pixels wide and sixteen tall; the bar it rides is eight tall. */
    private static final int HANDLE_W = 8;
    private static final int HANDLE_H = 16;
    private static final int BAR_H = 8;

    private final FrequencyMenu menu;

    /** The value under the player's hand; not the value the device is currently using. */
    private int value;
    private boolean dragging;

    public RangeSlider(int x, int y, int width, int height, FrequencyMenu menu) {
        super(x, y, width, height, Component.empty());
        this.menu = menu;
        this.value = menu.rowIndex();
    }

    /** The value the slider is showing, which leads the device while a drag is in progress. */
    public int displayValue() {
        return value;
    }

    public boolean isDragging() {
        return dragging;
    }

    /**
     * Take the handle to the pointer and start dragging.
     *
     * <p>Called by the screen rather than by vanilla's click dispatch: the screen is also the one
     * that forwards the drag and the release, so a drag that leaves the widget, or ends over a slot,
     * still finishes and still commits.
     */
    public void beginDrag(double mouseX) {
        this.dragging = true;
        moveHandle(mouseX);
    }

    public void dragTo(double mouseX) {
        if (dragging) {
            moveHandle(mouseX);
        }
    }

    /** End the drag and send the value it landed on. */
    public void endDrag() {
        if (dragging) {
            this.dragging = false;
            commit();
        }
    }

    /**
     * Follow the device when it changes from somewhere else -- the packet echo of this very drag,
     * a paste, the block entity arriving after a chunk load.
     *
     * <p>Ignored mid-drag: the value under the hand is the truth then, and adopting the echo would
     * drag the handle back to where the previous value was while the player is still moving it.
     */
    public void syncFromModel() {
        if (dragging) {
            return;
        }
        int current = menu.rowIndex();
        if (current != value) {
            value = current;
        }
    }

    /**
     * Send the value, if it is not the one the device already has.
     *
     * <p>The comparison against the menu rather than against a remembered "last sent" is deliberate:
     * once the server has taken the value, the block entity update carries it back and the menu
     * reports it, so the two agree and a second release sends nothing. If the server clamped the
     * value, the menu holds the clamped one, the handle snaps to it in {@link #syncFromModel}, and
     * the next release sends the clamped value -- not the one that was refused.
     */
    private void commit() {
        if (value != menu.rowIndex()) {
            menu.setRow(value);
        }
    }

    private void moveHandle(double mouseX) {
        int travel = this.width - HANDLE_W - 8;
        // The pointer is placed at the handle's centre, not its left edge, or grabbing a handle
        // that is already at one end would jump it by half its width on the first frame.
        double fraction = Mth.clamp((mouseX - getX() - 4 - HANDLE_W / 2.0) / travel, 0.0, 1.0);
        this.value = valueAt(fraction);
    }

    /** Where in the travel this box value sits: one decade of the box, one equal step. */
    private double fraction() {
        return fractionOf(value);
    }

    /**
     * Where a box value sits in the travel.
     *
     * <p>Logarithmic for a full scale and linear for a step row. Four steps on a logarithm would put
     * the first three within a third of the travel and make the fourth the only one reachable, which
     * is the opposite of what four evenly-spaced settings should feel like.
     */
    private double fractionOf(int boxValue) {
        int min = menu.rowMin();
        int max = menu.rowMax();
        if (max <= min || boxValue <= min) {
            return 0.0;
        }
        if (menu.hasStep()) {
            return (double) (boxValue - min) / (max - min);
        }
        return Math.log((double) boxValue / min) / Math.log((double) max / min);
    }

    /**
     * The box value at a point in the travel.
     *
     * <p>Rounded, not floored: the box value is the setting, and a knob that had to be nudged a pixel
     * further to reach the number beside it would feel broken. Clamped because a drag past either end,
     * or a logarithm of a fraction of the minimum, can land outside the box.
     */
    private int valueAt(double fraction) {
        int min = menu.rowMin();
        int max = menu.rowMax();
        double f = Mth.clamp(fraction, 0.0, 1.0);
        if (menu.hasStep()) {
            return Mth.clamp(min + (int) Math.round(f * (max - min)), min, max);
        }
        double raw = min * Math.pow((double) max / min, f);
        return Mth.clamp((int) Math.round(raw), min, max);
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        boolean hot = dragging || isMouseOver(mouseX, mouseY);
        int middle = getY() + this.height / 2;
        // The knob's centre travels from eight pixels in to eight pixels short of the far end; that
        // is the line the bar is cut against, so the two ends of the scale are the two ends of the
        // travel rather than the ends of the widget.
        int from = getX() + 4 + HANDLE_W / 2;
        int to = getX() + this.width - 4 - HANDLE_W / 2;
        int barTop = middle - BAR_H / 2;
        int barBottom = barTop + BAR_H;

        int knot = from + (int) Math.round((to - from) * fraction());
        int centre = knot + HANDLE_W / 2;

        // The bar: outline, trough, then the reached part in bright copper with its lit top edge.
        graphics.fill(from - 3, barTop, to + 3, barBottom, BRASS_OUTLINE);
        graphics.fill(from - 2, barTop + 1, to + 2, barBottom - 1, BRASS_SHADE);
        graphics.fill(from - 2, barTop + 1, centre, barBottom - 1, BRASS);
        graphics.fill(from - 2, barTop + 1, centre, barTop + 2, BRASS_LIGHT);
        ticks(graphics, from, to, barTop, barBottom);

        int right = knot + HANDLE_W;
        int top = middle - HANDLE_H / 2;
        int bottom = top + HANDLE_H;
        graphics.fill(knot, top, right, bottom, BRASS_OUTLINE);
        graphics.fill(knot + 1, top + 1, right - 1, bottom - 1, hot ? HIGHLIGHT : BRASS_LIGHT);
        graphics.fill(knot + 1, bottom - 2, right - 1, bottom - 1, BRASS);
        graphics.fill(centre - 1, top + 3, centre, bottom - 3, BRASS_SHADE);
    }

    /**
     * The graduations, cut across the bar at the round numbers of the box.
     *
     * <p>Placed by the same logarithm as the knob, or the marks would not line up with the values
     * they name. A box three decades wide or less is marked 1-2-5 per decade; a wider one is marked
     * 1 and 5, because twenty marks do not fit across a hundred and forty pixels without turning
     * into a hatched bar. Decades -- 1, 10, 100 -- are drawn as the longer marks.
     *
     * <p>A step row gets one full-height mark per step instead, and they are not here to be named:
     * four notches are how the hand finds the middle of a detent, and the readout above says which
     * speed each one stands for.
     */
    private void ticks(GuiGraphics graphics, int from, int to, int barTop, int barBottom) {
        int min = menu.rowMin();
        int max = menu.rowMax();
        if (max <= min) {
            return;
        }
        if (menu.hasStep()) {
            for (int step = min; step <= max; step++) {
                int x = from + (int) Math.round((to - from) * fractionOf(step));
                graphics.fill(x, barTop + 1, x + 1, barBottom - 1, INK);
            }
            return;
        }
        boolean wide = Math.log10((double) max / min) > 3.5;
        int[] multiples = wide ? new int[]{1, 5} : new int[]{1, 2, 5};
        for (int decade = 1; decade <= max; decade *= 10) {
            for (int multiple : multiples) {
                long candidate = (long) decade * multiple;
                if (candidate < min || candidate > max) {
                    continue;
                }
                int x = from + (int) Math.round((to - from) * fractionOf((int) candidate));
                boolean major = multiple == 1;
                graphics.fill(x, barTop + 1, x + 1, major ? barBottom - 1 : barTop + 4, INK);
            }
            if (decade > max / 10) {
                break;
            }
        }
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput narration) {
        // The readout above the slider is ordinary label text and already reachable; narrating the
        // number again here would say it twice.
    }
}
