package com.echorbit.railwayengineering.logic.dispatch;

/**
 * The panel's own grid, shared by the side that draws it and the side that reads clicks.
 *
 * <p><b>One unit is one pixel of a sixteen-pixel block.</b> A wall of {@code w} cells is
 * {@code w * 16} units wide, so a picture can be drawn in the same units whether it spans one cell or
 * eight, and a click can be answered in the units the click was drawn in. Everything that has a
 * fixed position - the header, the footer, the two buttons - is computed here rather than in the
 * renderer, because a button the server does not know the rectangle of is a button that does
 * nothing.
 */
public final class DispatchLayout {

    /** Units in one block. */
    public static final int UNIT = 16;

    /** Height of the title strip, in units. */
    public static final int HEADER = 10;

    /** Margin around the diagram, in units. */
    public static final int MARGIN = 6;

    /** Height of the footer strip holding the train list and the buttons, in units. */
    public static final int FOOTER = 14;

    /** The two buttons, in units. */
    public static final int BUTTON_W = 17;
    public static final int BUTTON_H = 10;

    /** Width of a train's bar on the diagram, and its thickness, in units. */
    public static final int TRAIN_W = 13;
    public static final int TRAIN_H = 5;

    /** How many rows of trains the footer can list, per column. */
    private DispatchLayout() {
    }

    public static int width(int cellsW) {
        return cellsW * UNIT;
    }

    public static int height(int cellsH) {
        return cellsH * UNIT;
    }

    /** Top of the diagram, in units from the top of the panel. */
    public static int diagramTop(int cellsH) {
        return HEADER + 2;
    }

    /** Bottom of the diagram, in units from the top of the panel. */
    public static int diagramBottom(int cellsH) {
        int height = height(cellsH);
        int footer = cellsH >= 3 ? FOOTER : 9;
        return height - footer - 2;
    }

    /** Height of the footer actually used for this wall. */
    public static int footer(int cellsH) {
        return cellsH >= 3 ? FOOTER : 9;
    }

    /** Top of the footer, in units from the top of the panel. */
    public static int footerTop(int cellsH) {
        return height(cellsH) - footer(cellsH);
    }

    /** The rectangle of the automatic button: x, y, width, height in units. */
    public static double[] autoButton(int cellsW, int cellsH) {
        int y = height(cellsH) - BUTTON_H - 3;
        return new double[]{width(cellsW) - 2 * BUTTON_W - 9, y, BUTTON_W, BUTTON_H};
    }

    /** The rectangle of the stop button. */
    public static double[] stopButton(int cellsW, int cellsH) {
        int y = height(cellsH) - BUTTON_H - 3;
        return new double[]{width(cellsW) - BUTTON_W - 6, y, BUTTON_W, BUTTON_H};
    }

    /** Whether a point is inside a rectangle given as {@code {x, y, w, h}}. */
    public static boolean inside(double[] rect, double x, double y) {
        return x >= rect[0] && x <= rect[0] + rect[2] && y >= rect[1] && y <= rect[1] + rect[3];
    }
}
