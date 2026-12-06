package com.echorbit.railwayengineering.logic;

/**
 * Cruise governor: turns "hold this speed" into "run the output shaft at this speed".
 *
 * <p><b>Why a governor and not a gear ratio.</b> SimuRail derives an axle's target speed from the
 * kinetic network's speed ({@code targetSpeed = axleTargetSpeedFactor * bogey.getSpeed()}), so the
 * network speed is a speed command, not a gear. A fixed ratio therefore only holds a speed on level
 * ground at a fixed load: any gradient or any change of mass moves the train away from the setting
 * and nothing brings it back. This class closes that loop - it measures what the train is actually
 * doing and moves the shaft until the two agree.
 *
 * <p><b>Why it works on a magnitude.</b> {@code getMovementSpeed()} is documented as unsigned, so a
 * signed controller would read every train as running forwards and would wind the integral up the
 * wrong way on the first reverse move. Direction is therefore taken from the target alone, and the
 * loop only ever decides how much. That also makes a train rolling backwards down a gradient a
 * simple "too fast" case rather than a sign error.
 *
 * <p><b>Why it needs no calibration.</b> The constant that converts RPM to blocks per tick is a
 * SimuRail config value, differs with the wheel radius, and is not worth depending on. Instead the
 * factor is <em>learned</em>: whenever the shaft is turning and the train is moving, the observed
 * ratio is folded into an estimate. The feed-forward term then lands near the right RPM immediately
 * and the integral removes the rest. A governor that had to be told the wheel radius would be wrong
 * on every train but the one it was tuned on.
 *
 * <p><b>Why the integral is capped.</b> A train held against a hill it cannot climb would integrate
 * forever, and the moment the hill ended the accumulated term would release as a lurch. The cap is a
 * fraction of the speed limit, which keeps that release inside what the shaft can deliver.
 *
 * <p><b>Zero is a special case, not a small target.</b> Changing the direction of a source means
 * tearing the kinetic network down and building it again (Create's own gearshift does the same:
 * detach, change, attach). So the governor never crosses zero in one step: it walks the shaft down
 * to a standstill, pauses, and only then lets the opposite direction build up. Without that a train
 * asked to reverse would rebuild its network twice a tick.
 */
public final class CruiseGovernor {

    /**
     * Learned conversion, blocks per tick per RPM.
     *
     * <p>Starts at SimuRail's own figure rather than at a guess: {@code axleTargetSpeedFactor}
     * defaults to 0.25 in units of <b>blocks per second</b> per RPM (its config declares it with the
     * {@code velocity} unit, which is annotated {@code /s}), so one RPM is 0.25 m/s, or 0.0125 blocks
     * per tick. Starting seven times too high is not a harmless guess - the feed-forward would ask
     * for a seventh of the RPM the train actually needs and the integral would spend the first
     * fifteen seconds of every trip walking up to the answer.
     */
    private double factor = 0.0125;

    /** Accumulated error, in RPM. */
    private double integral;

    /** Shaft speed magnitude the governor asks for, RPM, always zero or positive. */
    private double magnitude;

    /** Direction currently being driven, -1, 0 or +1. */
    private int direction;

    /** Ticks left of the deliberate pause at zero before a direction change. */
    private int zeroDwell;

    /**
     * How fast the shaft may change speed, RPM per tick.
     *
     * <p>120 RPM/s: fast enough that a notch feels like a notch, slow enough that the wheels do not
     * break traction on every change and that the network is not rebuilt on a step.
     */
    private static final double SLEW = 6.0;

    /** Error to RPM conversion. Small on purpose - the feed-forward does the work. */
    private static final double KI = 0.25;

    /** How much of each observation replaces the learned factor. */
    private static final double LEARN = 0.04;

    /** Integral cap, as a fraction of the speed limit. */
    private static final double INTEGRAL_LIMIT = 0.6;

    /** Below this the train is not moving enough to learn from, blocks per tick. */
    private static final double LEARN_MIN_SPEED = 0.075;

    /** Below this shaft speed the observation is too coarse to learn from, RPM. */
    private static final double LEARN_MIN_RPM = 12;

    /** Speed under which the train counts as stopped, blocks per tick. */
    private static final double STOPPED = 0.02;

    /**
     * One tick.
     *
     * @param upstreamRpm what the input shaft is doing, RPM; zero means the source is not turning
     * @param actualSpeed measured train speed, blocks per tick, <b>unsigned</b>
     * @param target      requested speed, blocks per tick, signed; zero means hold still
     * @param limit       the largest shaft speed the server allows, RPM, positive
     * @return the shaft speed to generate this tick, RPM, signed
     */
    public float step(float upstreamRpm, double actualSpeed, double target, float limit) {
        if (upstreamRpm == 0 || limit <= 0) {
            // Nothing turning at the input. A gearbox cannot generate rotation from a stationary
            // shaft, and pretending otherwise would be the one thing a player could never diagnose.
            reset();
            return 0;
        }

        if (target == 0) {
            direction = 0;
            zeroDwell = 0;
            magnitude = slew(magnitude, 0, SLEW);
            if (magnitude < 0.5) {
                magnitude = 0;
                integral = 0;
            }
            return 0;
        }

        int wanted = target < 0 ? -1 : 1;
        double goal = Math.abs(target);
        double speed = Math.abs(actualSpeed);

        if (direction == 0) {
            direction = wanted;
        } else if (direction != wanted) {
            if (zeroDwell > 0) {
                zeroDwell--;
                return 0;
            }
            // Opposite direction: stop first, then reverse. Rebuilding a network mid-reverse is the
            // expensive case, so it happens once, deliberately, with the shaft already at rest.
            magnitude = slew(magnitude, 0, SLEW);
            if (magnitude < 1.5) {
                magnitude = 0;
                integral = 0;
                direction = wanted;
                zeroDwell = 3;
            }
            return (float) (direction * magnitude);
        }

        if (zeroDwell > 0) {
            zeroDwell--;
            return 0;
        }

        learn(speed);

        double error = goal - speed;
        integral += error * KI;
        double cap = limit * INTEGRAL_LIMIT;
        integral = Math.max(-cap, Math.min(cap, integral));

        // Feed-forward in RPM: goal (blocks per tick) / factor (blocks per tick per RPM).
        double feedForward = goal / factor;
        double want = feedForward + integral;
        want = Math.max(0, Math.min(limit, want));

        magnitude = slew(magnitude, want, SLEW);
        return (float) (direction * magnitude);
    }

    /**
     * Fold one observation into the RPM-to-speed estimate.
     *
     * <p>Both lower bounds matter: a train creeping at 0.01 blocks per tick says nothing useful
     * about the ratio (the measurement sits inside the slip model's dead band), and neither does a
     * shaft turning at 3 RPM.
     */
    private void learn(double speed) {
        if (speed < LEARN_MIN_SPEED || magnitude < LEARN_MIN_RPM) {
            return;
        }
        double observed = speed / magnitude;
        if (observed < 0.005 || observed > 2.0) {
            return;
        }
        factor += (observed - factor) * LEARN;
    }

    /** Move {@code from} toward {@code to} by at most {@code maxDelta}. */
    private static double slew(double from, double to, double maxDelta) {
        if (from < to) {
            return Math.min(to, from + maxDelta);
        }
        return Math.max(to, from - maxDelta);
    }

    /** The governor's current answer, for the panel between ticks. */
    public float rpm() {
        return (float) (direction * magnitude);
    }

    /** The learned conversion, for the panel and for diagnosing a train that will not hold speed. */
    public double factor() {
        return factor;
    }

    /** Whether the train counts as stopped, which is what the panel calls "held". */
    public static boolean stopped(double speed) {
        return Math.abs(speed) < STOPPED;
    }

    /** Forget everything - the block was broken, the train vanished, or the input stopped. */
    public void reset() {
        magnitude = 0;
        direction = 0;
        integral = 0;
        zeroDwell = 0;
    }
}
