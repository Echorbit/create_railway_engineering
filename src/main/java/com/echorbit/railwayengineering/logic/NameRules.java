package com.echorbit.railwayengineering.logic;

/**
 * What a player is allowed to call a locomotive, a train, or a switch.
 *
 * <p><b>Names are typed by players, so they are sanitised rather than trusted.</b> The text arrives
 * in a packet, goes into block entity data, is written to the save, and later comes back out into a
 * panel and a chat line - four places a control character or a half-megabyte string would be a
 * problem in. The rule here is an allow list, not a deny list: writing down what may appear is the
 * only way to be sure nothing else does.
 *
 * <p><b>What may appear.</b> Letters and digits in any script - Chinese included, since a Chinese
 * player names his engine 东风 rather than Df - plus space, hyphen, underscore and the interpunct.
 * A locomotive number in the real world is written with exactly those: 东风4-1234, DF4_1234,
 * HXD1·0001. Punctuation that would let a name masquerade as another field's label is out: no
 * braces, no slashes, no control codes.
 *
 * <p><b>Sixteen characters.</b> That is what fits a switch cell at the panel's width in either
 * script - eight Chinese glyphs or sixteen ASCII ones is the same number of pixels. A name longer
 * than the cell would be a name the player cannot read back.
 */
public final class NameRules {

    /** Maximum length, counted in code points so a Chinese glyph costs one and not two. */
    public static final int MAX = 16;

    private NameRules() {
    }

    /** Whether one code point may appear in a name. */
    public static boolean allowed(int codePoint) {
        if (codePoint == ' ' || codePoint == '-' || codePoint == '_' || codePoint == '\u00b7') {
            return true;
        }
        // Letters and digits of any script: this is what admits 中文 and 0123456789 alike.
        return Character.isLetterOrDigit(codePoint);
    }

    /**
     * Clean a typed name into the form that will be stored.
     *
     * <p>Disallowed characters are dropped rather than refused, because the player is typing and a
     * refusal would cost him the whole string. Runs of spaces collapse to one and the ends are
     * trimmed, so a name cannot be used to push a layout sideways. Over-long input is cut at
     * {@link #MAX}.
     */
    public static String clean(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        boolean pendingSpace = false;
        for (int i = 0; i < raw.length(); ) {
            int codePoint = raw.codePointAt(i);
            i += Character.charCount(codePoint);
            if (!allowed(codePoint)) {
                continue;
            }
            if (codePoint == ' ') {
                // Leading and repeated spaces are not part of the name; one between words is.
                if (out.isEmpty()) {
                    continue;
                }
                pendingSpace = true;
                continue;
            }
            if (out.codePointCount(0, out.length()) >= MAX) {
                break;
            }
            if (pendingSpace && out.codePointCount(0, out.length()) < MAX) {
                out.append(' ');
                pendingSpace = false;
            }
            out.appendCodePoint(codePoint);
        }
        return out.toString();
    }
}
