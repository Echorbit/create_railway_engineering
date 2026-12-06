package com.echorbit.railwayengineering.logic;

import java.util.Locale;
import net.minecraft.network.chat.Component;

/**
 * What a desk face shows, assembled on the client.
 *
 * <p>Only numbers, a label and a couple of flags cross the wire. Strings are built here so the
 * translation is resolved against the player's own language: a server-side {@code Component} would
 * arrive already flattened into the server locale, and the desk face would read in the wrong language
 * on a client that had chosen another one.
 *
 * <p>Three lines is the whole budget — a desk is one block wide and the font is scaled down to fit
 * the worktop, so anything longer runs off the edge. That is why the section line is written
 * {@code L 24 (8)} rather than as a sentence.
 */
public record DispatchDeskReadout(DeviceKind kind, String label, double va, double vb, double vc,
                                  boolean occupied, int dir, boolean bound) {

    /** Number of lines the renderer draws. */
    public static final int LINES = 3;

    /** Which way a vehicle on the bound section was moving, as a short word. */
    private String direction() {
        if (!occupied) {
            return "";
        }
        return switch (dir) {
            case 1 -> Component.translatable("create_railway_engineering.desk.dir.forward").getString();
            case 2 -> Component.translatable("create_railway_engineering.desk.dir.reverse").getString();
            default -> Component.translatable("create_railway_engineering.desk.dir.stopped").getString();
        };
    }

    /** One line of the face, already localized. Empty string means "draw nothing". */
    public String line(int index) {
        if (kind == DeviceKind.NONE) {
            if (index == 0) {
                return bound
                        ? Component.translatable("create_railway_engineering.desk.missing").getString()
                        : Component.translatable("create_railway_engineering.desk.idle").getString();
            }
            return "";
        }
        if (index == 0) {
            String device = Component.translatable(kind.translationKey()).getString();
            return label.isEmpty() ? device : label + " " + device;
        }
        if (index == 1) {
            return switch (kind) {
                case SECTION -> String.format(Locale.ROOT, "L %.0f (%d)",
                        va, (int) vb);
                case SPEED, RETARDER -> String.format(Locale.ROOT, "%.2f m/s", va);
                case WEIGH -> String.format(Locale.ROOT, "%.2f t", va);
                default -> "";
            };
        }
        return switch (kind) {
            case SECTION -> occupied
                    ? Component.translatable("create_railway_engineering.desk.occupied", (int) vb).getString()
                    + " " + direction()
                    : Component.translatable("create_railway_engineering.desk.clear").getString();
            case SPEED -> String.format(Locale.ROOT, "pk %.2f", vb);
            case WEIGH -> String.format(Locale.ROOT, "tr %.2f", vb);
            case RETARDER -> Component.translatable("create_railway_engineering.desk.critical").getString();
            default -> "";
        };
    }
}
