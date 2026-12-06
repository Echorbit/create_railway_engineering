package com.echorbit.railwayengineering.logic;

import java.util.Locale;

/**
 * Display unit of a measured speed.
 *
 * <p>Readings are stored in one canonical unit — metres per second, which is what Create: Aeronautics
 * prints and what Simulated's velocity sensor reports — and this enum only decides how a stored number
 * is written out. Nothing is converted on the way in, so switching the unit never changes a reading,
 * and two sections on the same line cannot disagree about a speed because one of them is set
 * differently.
 *
 * <p>{@link #MPS} is the default: these instruments are read next to Simulated's, and a number that has
 * to be converted before it can be compared is a number that will be misread. km/h is offered because
 * every timetable and every speed board in the world outside the mod is in km/h.
 */
public enum SpeedUnit {
    MPS("m/s", 1.0),
    KMH("km/h", 3.6);

    /** How many of this unit one metre per second is. */
    private final double perMetrePerSecond;
    private final String label;

    SpeedUnit(String label, double perMetrePerSecond) {
        this.label = label;
        this.perMetrePerSecond = perMetrePerSecond;
    }

    /** What goes after the number in the panel, e.g. {@code km/h}. */
    public String label() {
        return label;
    }

    /** The next unit in the cycle, i.e. what a wrench right-click selects. */
    public SpeedUnit next() {
        return this == MPS ? KMH : MPS;
    }

    /**
     * A stored reading in this unit, formatted, or a dash when nothing has been measured.
     *
     * <p>The unit travels with the number so a panel row cannot be read against the wrong one: the
     * three rows of a speed section are the same figure taken at three moments, and a unit that is
     * stated once at the top of the panel is a unit somebody will scroll past.
     */
    public String format(double metresPerSecond) {
        if (Double.isNaN(metresPerSecond)) {
            return "—";
        }
        return String.format(Locale.ROOT, "%.1f %s", metresPerSecond * perMetrePerSecond, label);
    }

    /** NBT round-trip. An unknown or missing name falls back to {@link #MPS}, never to null. */
    public static SpeedUnit byName(String name) {
        for (SpeedUnit unit : values()) {
            if (unit.name().equals(name)) {
                return unit;
            }
        }
        return MPS;
    }
}
