package com.echorbit.railwayengineering.logic;

/**
 * Turns a measurement into a wireless redstone strength, and fixes the range the instruments are set
 * against.
 *
 * <p>Create's wireless redstone carries an integer 0–15 and nothing else. A measurement therefore
 * has to be expressed as a fraction of some full scale, and the scale is what decides how much of
 * the reading survives: with a fixed 0–50 m/s scale a shunting move at 4 m/s would read 1, which is
 * indistinguishable from "nothing there". So the full scale is a property of the instrument, set by
 * the player in the frequency editor.
 *
 * <p><b>The speed box runs to 300 m/s, not to Simulated's 50.</b> 50 was chosen when the only thing
 * on these rails was a Create train, whose ceiling is 40 m/s
 * ({@code CTrains.poweredTrainTopSpeed}; 28 for an unpowered train). A physicalised bogey has no
 * such ceiling -- it is driven by force, not held to a speed clamp -- and a sensor that reads 15 from
 * the first metre is not a speedometer. 300 m/s is above anything those rails are likely to see and
 * keeps a full-throttle physical train off the top of the box. It costs resolution: one redstone
 * step is 20 m/s at full scale. That is why the scale belongs to the instrument and why the default
 * stays at 10 -- you set the box to the speed you are working at, not to the fastest thing that
 * could pass.
 *
 * <p>The mass range has no counterpart to copy, so it is the same box read in steps of 100 kpg: the
 * 1–300 box covers 100–30000 kpg, defaulting to 1000 -- one car's worth.
 *
 * <p>This scale is reporting, not control: the controlled retarder measures the train's speed itself
 * and reads the link only as an on/off command, so a coarse full scale never coarsens braking.
 */
public final class LinkOutput {

    /** Highest strength a Create wireless link can carry. */
    public static final int MAX_SIGNAL = 15;

    /** Lowest full scale either instrument accepts, in its own index. */
    public static final int MIN_SCALE = 1;
    /**
     * Highest full scale the speed output accepts, in m/s.
     *
     * <p>Set above Create's own ceiling rather than at it: a physicalised bogey is not clamped to a
     * top speed, and 300 m/s leaves the box usable on a line built for those trains. The cost is
     * resolution -- 20 m/s per redstone step at full scale -- which a smaller setting buys back.
     */
    public static final int MAX_SPEED_SCALE = 300;
    /** Default full scale in m/s: the box a train of this sort is usually measured in. */
    public static final int DEFAULT_SPEED_SCALE = 10;

    /**
     * The mass box, in steps of {@link #MASS_SCALE_STEP} kpg.
     *
     * <p>A physicalised consist is not one car. A train of loaded hoppers runs into the hundreds of
     * thousands of kpg, and a box that stops at 30000 would read 15 from the first wagon; the box
     * therefore runs to a million steps, 100,000,000 kpg -- five decades above the 1000 kpg one car
     * weighs. That span is why the slider that sets it is graduated logarithmically (see
     * {@code RangeSlider}): on a linear travel a car's own 1000 kpg would sit one percent from the
     * left end and could not be set at all.
     */
    public static final int MAX_MASS_SCALE = 1000000;
    /** One step of the mass box, in kpg. */
    public static final int MASS_SCALE_STEP = 100;
    public static final int DEFAULT_MASS_SCALE = 10;

    /**
     * {@code value / fullScale} mapped onto 0–15, rounded, clamped.
     *
     * <p>Rounded rather than floored: a reading exactly at full scale should read 15, not 14, and a
     * reading at 1/15 of the scale should already show 1 instead of waiting until 2/15. A missing
     * reading (NaN) and a nonsense scale both yield 0 rather than an exception — this runs inside the
     * link network's update, where throwing would take the section offline.
     */
    public static int strength(double value, double fullScale) {
        if (Double.isNaN(value) || Double.isInfinite(value) || fullScale <= 0) {
            return 0;
        }
        double scaled = Math.round(value / fullScale * MAX_SIGNAL);
        return (int) Math.max(0, Math.min(MAX_SIGNAL, scaled));
    }

    private LinkOutput() {
    }
}
