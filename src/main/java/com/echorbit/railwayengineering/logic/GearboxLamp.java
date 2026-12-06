package com.echorbit.railwayengineering.logic;

/**
 * The gearbox's redstone lamp strip: the five things it can be saying, and the rhythm it says each
 * of them in.
 *
 * <p><b>Why the strip exists.</b> A train gearbox is buried inside a machine room or a car body, and
 * the one question a fitter has while wiring it is "is this end actually connected to anything?" -
 * answered by the shape of a light rather than by opening a panel. Create's clutch does the same
 * thing with a single band, and a single band is enough for a clutch because a clutch has one state
 * to report. A gearbox has four, and they arrive in a fixed order, so the strip walks the fitter
 * through the wiring: bogeys, then source, then cab.
 *
 * <p><b>The order is the meaning.</b> Each rhythm is a superset of the one before it, so a strip
 * that is doing something new means exactly one thing was just connected. Short blink is "output
 * live"; long blink is "output live, and the source is turning it"; pulse is "and a cab is on this
 * structure, so it can be driven". A player who joins a half-wired gearbox can tell at a glance how
 * far along it is without reading a single line of text.
 *
 * <p><b>Steady light is not a fifth stage, it is an interruption.</b> While a cab is asking for a
 * speed the train has not reached, the strip holds steady, then drops back to pulsing. That is the
 * only state that reports a moment rather than a configuration, which is why it outranks the others:
 * a fitter watching a train accelerate should see the machine working, not the wiring diagram.
 *
 * <p><b>Brightness, not colour.</b> All five rhythms light the same band at different brightness.
 * Colouring the stages differently would be four more textures and a legend the player has to learn;
 * a strip that blinks faster the more complete the machine is needs no legend. The band itself is a
 * dim red rather than a lit lamp white - see the renderer for why an indicator should not glare.
 *
 * <p><b>Why the timing lives here and not in the block entity.</b> The block entity only decides
 * which mode is true, tick by tick, and sends that one integer. The animation itself is evaluated on
 * the client, per frame, from the world clock - so the strip is smooth at any frame rate, and a
 * gearbox does not have to send a packet twenty times a second to make a light blink.
 */
public final class GearboxLamp {

    /** Nothing on the output side: no bogeys found, so there is nothing to drive. */
    public static final int OFF = 0;

    /** Output reaches bogeys but the input is not turning: short blink. */
    public static final int SHORT = 1;

    /** Both ends wired, no driver's cab on this structure: long blink. */
    public static final int LONG = 2;

    /** Wired end to end and a cab is present: breathing pulse. */
    public static final int PULSE = 3;

    /** A cab is asking for a speed the train has not reached: steady. */
    public static final int SOLID = 4;

    /** Cycle lengths and on-times, in ticks. */
    private static final float SHORT_PERIOD = 18f;
    private static final float SHORT_ON = 5f;
    private static final float LONG_PERIOD = 34f;
    private static final float LONG_ON = 17f;
    private static final float PULSE_PERIOD = 48f;

    /**
     * Residual glow while a blinking strip is dark.
     *
     * <p>Not zero: a redstone lamp that goes fully black reads as broken between flashes, and the
     * difference between "dark" and "off" is the difference between a working machine and an
     * unpowered one. 0.16 is dim enough that the flash is unmistakable and bright enough that the
     * band is still visible as a band once the renderer's dim tint is applied to it.
     */
    private static final float GLOW = 0.16f;

    private GearboxLamp() {
    }

    /**
     * How bright the strip should be drawn this frame, 0 to 1.
     *
     * @param mode      one of this class's constants, as last synced from the server
     * @param gameTime  world time in ticks
     * @param partial   partial tick, so the pulse does not step at 20 Hz
     */
    public static float brightness(int mode, long gameTime, float partial) {
        float t = gameTime + partial;
        switch (mode) {
            case SHORT -> {
                float p = t % SHORT_PERIOD;
                return p < SHORT_ON ? 1f : GLOW;
            }
            case LONG -> {
                float p = t % LONG_PERIOD;
                return p < LONG_ON ? 1f : GLOW;
            }
            case PULSE -> {
                // Raised cosine: starts and ends at GLOW with no jump, peaks at 1 in the middle. A
                // linear ramp in and out would read as a sawtooth, which is not what a lamp does.
                double phase = (t % PULSE_PERIOD) / PULSE_PERIOD * Math.PI * 2.0;
                float wave = (float) (0.5 - 0.5 * Math.cos(phase));
                return GLOW + (1f - GLOW) * wave;
            }
            case SOLID -> {
                return 1f;
            }
            default -> {
                return 0f;
            }
        }
    }

    public static String name(int mode) {
        return switch (mode) {
            case SHORT -> "short blink (bogeys only)";
            case LONG -> "long blink (bogeys and source)";
            case PULSE -> "pulse (wired, cab present)";
            case SOLID -> "steady (cab is asking for a change)";
            default -> "off";
        };
    }
}
