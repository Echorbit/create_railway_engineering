package com.echorbit.railwayengineering.logic;

/**
 * Presentation of a carriage plate's stamp and face, shared by every plate on the same carriage.
 *
 * <p>Real carriage plates are painted to the operator's standard: an enamel field colour, a rim
 * colour, and lettering whose colour, size and weight are chosen to stay legible on them. These
 * six values are carried with the carriage identity in {@link VehicleNumbers}, so all plates on a
 * car show the same finish and a change from any one plate updates the rest.
 *
 * @param textColor   RGB of the lettering
 * @param plateColor  RGB of the enamel field behind the lettering
 * @param borderColor RGB of the rim around the field
 * @param size        lettering size in percent of the base glyph height ({@link #SIZE_MIN} to
 *                    {@link #SIZE_MAX}); very wide lines still shrink to fit the field
 * @param bold        whether the lettering is bold
 * @param italic      whether the lettering is italic
 */
public record PlateStyle(int textColor, int plateColor, int borderColor, int size,
                         boolean bold, boolean italic) {

    /** Ivory lettering on the dark enamel of a classic carriage plate. */
    public static final int DEFAULT_TEXT_COLOR = 0xF2E7CE;

    /** Dark blue-black enamel field. */
    public static final int DEFAULT_PLATE_COLOR = 0x1B2026;

    /** Brass rim around the field. */
    public static final int DEFAULT_BORDER_COLOR = 0xC49C52;

    public static final int SIZE_MIN = 50;
    public static final int SIZE_MAX = 150;
    public static final int SIZE_DEFAULT = 100;
    public static final int SIZE_STEP = 10;

    public static final PlateStyle DEFAULT = new PlateStyle(
            DEFAULT_TEXT_COLOR, DEFAULT_PLATE_COLOR, DEFAULT_BORDER_COLOR,
            SIZE_DEFAULT, false, false);

    /** Clamp network or saved values to the supported ranges; colours are reduced to RGB. */
    public PlateStyle sanitized() {
        int text = textColor & 0xFFFFFF;
        int plate = plateColor & 0xFFFFFF;
        int border = borderColor & 0xFFFFFF;
        int clamped = Math.max(SIZE_MIN, Math.min(SIZE_MAX, size));
        if (text == textColor && plate == plateColor && border == borderColor && clamped == size) {
            return this;
        }
        return new PlateStyle(text, plate, border, clamped, bold, italic);
    }

    /** Font colour with opaque alpha. */
    public int textArgb() {
        return 0xFF000000 | (textColor & 0xFFFFFF);
    }

    public PlateStyle withTextColor(int rgb) {
        return new PlateStyle(rgb, plateColor, borderColor, size, bold, italic).sanitized();
    }

    public PlateStyle withPlateColor(int rgb) {
        return new PlateStyle(textColor, rgb, borderColor, size, bold, italic).sanitized();
    }

    public PlateStyle withBorderColor(int rgb) {
        return new PlateStyle(textColor, plateColor, rgb, size, bold, italic).sanitized();
    }

    public PlateStyle withSize(int percent) {
        return new PlateStyle(textColor, plateColor, borderColor, percent, bold, italic)
                .sanitized();
    }

    public PlateStyle withBold(boolean value) {
        return new PlateStyle(textColor, plateColor, borderColor, size, value, italic);
    }

    public PlateStyle withItalic(boolean value) {
        return new PlateStyle(textColor, plateColor, borderColor, size, bold, value);
    }
}
