package com.echorbit.railwayengineering.logic;

/**
 * The numbers behind the console's three handles: a throttle, a reverser and a brake.
 *
 * <p><b>Why the throttle is a fraction and not a speed.</b> A real controller handle is a power
 * demand: it says "this much of what the machine has", and the machine's rating is a separate
 * number on a plate. Keeping the handle as 0..1 means the same console still works when the driver
 * changes {@code maxMps}, when a longer train is coupled behind it, or when the same console is
 * copied into a locomotive with a bigger traction motor. The alternative - storing the speed -
 * silently re-scales the handle every time the rating is touched.
 *
 * <p><b>Why nine detents and a continuous mode both exist.</b> Real stock is built one way or the
 * other: a 韶山 controller has numbered notches with a spring-loaded handle, a modern desk has a
 * continuously variable reference that the computer turns into torque. Both are wanted here, and they are the
 * same physical handle, so the mode is a setting rather than a second block. In stepped mode the
 * handle snaps to eighths of the travel, which is exactly what a nine-position detent plate does.
 *
 * <p><b>The brake is a fraction, and SimuRail squares it.</b> {@code setRemoteBrakeOverride} takes
 * 0..15 and the bogey uses {@code (value / 15)^2} of it, so a linear handle passed straight in
 * would do nothing for the first third of its travel and then lock the wheels. {@link #brakeLevel}
 * takes the square root, which puts the handle's travel back in proportion to the braking force.
 */
public final class DriveControls {

    /** Nine detents: 0 is "no power", 8 is the far end of the handle. */
    public static final int DETENTS = 9;

    /** Travel per click of a continuous throttle. Forty clicks from idle to full. */
    public static final double POWER_STEP = 0.025;

    /** Travel per click of the brake handle. Ten clicks from released to full service. */
    public static final double BRAKE_STEP = 0.1;

    /** Travel per notch of the mouse wheel, for both handles. */
    public static final double WHEEL_STEP = 0.01;

    public static final double MIN_MAX_MPS = 5.0;
    public static final double MAX_MAX_MPS = 120.0;

    /** Sixty metres per second is 216 km/h: line speed for the stock this mod is built around. */
    public static final double DEFAULT_MAX_MPS = 60.0;

    /** A handle below this is at zero as far as the interlocks are concerned. */
    public static final double ZERO = 0.005;

    /** Standing still, for the reverser interlock. */
    public static final double STANDSTILL = 0.5;

    private DriveControls() {
    }

    public static double clamp01(double value) {
        return value < 0 ? 0 : (value > 1 ? 1 : value);
    }

    /** The detent a handle position sits nearest, 0..8. */
    public static int detent(double power) {
        int d = (int) Math.round(clamp01(power) * (DETENTS - 1));
        return Math.max(0, Math.min(DETENTS - 1, d));
    }

    /** The handle position of a detent. */
    public static double detentPower(int detent) {
        int d = Math.max(0, Math.min(DETENTS - 1, detent));
        return (double) d / (DETENTS - 1);
    }

    /** Snap a position to the nearest detent, for stepped mode. */
    public static double snap(double power) {
        return detentPower(detent(power));
    }

    /** The detent label, which is the number painted beside the notch on the plate. */
    public static String detentName(int detent) {
        return String.valueOf(Math.max(0, Math.min(DETENTS - 1, detent)));
    }

    /**
     * Speed the gearbox is asked to hold, blocks per second, signed.
     *
     * <p>Zero when the reverser is in the middle: a handle with power on and no direction is a
     * locomotive that is not going anywhere, and saying "0" here keeps that out of the governor
     * rather than letting a signed zero decide it.
     */
    public static double speed(double power, int reverser, double maxMps) {
        if (reverser == 0) {
            return 0;
        }
        return Math.signum(reverser) * clamp01(power) * clampMax(maxMps);
    }

    public static double clampMax(double maxMps) {
        if (!Double.isFinite(maxMps)) {
            return DEFAULT_MAX_MPS;
        }
        return Math.max(MIN_MAX_MPS, Math.min(MAX_MAX_MPS, maxMps));
    }

    /**
     * Brake handle position to SimuRail's 0..15 brake override, taking the square root of the level.
     *
     * <p>The bogey squares what it is given, so this is the inverse: a half-travel handle asks for a
     * quarter of full braking, which is what a brake valve does and what the hand expects.
     * Rounded up, so a handle nudged off the stop still applies something rather than rounding to
     * "released".
     */
    public static int brakeLevel(double brake) {
        double fraction = clamp01(brake);
        if (fraction <= 0) {
            return 0;
        }
        int level = (int) Math.ceil(Math.sqrt(fraction) * 15.0);
        return Math.max(1, Math.min(15, level));
    }

    /**
     * The name of a locomotive end: Ⅰ or Ⅱ.
     *
     * <p>Chinese railways number the ends with Roman numerals and call the one the number plate is
     * on the Ⅰ end; export and metro stock uses A and B. Either way it is the same idea - a
     * double-ended engine is not symmetric, one end leads.
     */
    public static String endName(int end) {
        return switch (end) {
            case 1 -> "Ⅰ";
            case 2 -> "Ⅱ";
            case 3 -> "Ⅲ";
            default -> String.valueOf(end);
        };
    }

    /** Translation key of a reverser position. */
    public static String reverserKey(int reverser) {
        return switch (Integer.signum(reverser)) {
            case 1 -> "create_railway_engineering.cab.reverser.forward";
            case -1 -> "create_railway_engineering.cab.reverser.reverse";
            default -> "create_railway_engineering.cab.reverser.neutral";
        };
    }
}
