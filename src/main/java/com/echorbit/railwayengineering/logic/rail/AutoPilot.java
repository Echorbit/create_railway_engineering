package com.echorbit.railwayengineering.logic.rail;

import java.util.ArrayList;
import java.util.List;

/**
 * Automatic operation, as arithmetic: where the train stands along its plan, how fast it should be
 * going, and which handle positions that implies.
 *
 * <p><b>Why this is not in the block entity.</b> Three separate questions meet here - a projection,
 * a braking curve and a direction - and each of them is a small piece of mathematics that can be
 * reasoned about on its own. Keeping them out of the tick loop is what makes the loop readable and
 * what makes a train that brakes a metre late diagnosable: the curve can be printed, plotted and
 * checked without a world, a level or a single block.
 *
 * <p><b>What it does not decide.</b> Nothing about authority, keys, gearboxes or coupling: a plan
 * being followed is not a licence to drive, and the caller has already answered every one of those
 * questions before a step is taken. What arrives here is a position, a speed and a ceiling.
 *
 * <p><b>The plan is a polyline, not a schedule.</b> Stations on this railway are places, and the
 * only thing a place says about a journey is where it ends. So the controller's whole horizon is
 * "distance remaining", and its whole speed policy is a braking curve towards that number. A
 * timetable - a speed for each stretch - is a later layer that will sit on top of this one rather
 * than replace it.
 *
 * <p><b>Direction is learned, not assumed.</b> Neither the pose of a sub-level nor the placement of
 * a console says which way "reverser forward" moves the train; only the railway does. When the
 * train is already rolling the caller can infer the sign from the movement and hand it in as a
 * hint. When it cannot, this class probes: it opens the throttle a little and watches the mileage,
 * and if the train goes the wrong way it stops, reverses, and carries on. Half a metre of motion in
 * the wrong direction is a cheaper answer than a wrong guess that runs a train off the end of a
 * branch.
 */
public final class AutoPilot {

    /** What the controller is doing, as the panel reports it. */
    public enum Mode {
        /** Probing for the sense of the reverser. */
        ALIGNING,
        /** Under power, following the plan. */
        RUNNING,
        /** Slowing for the end of the plan. */
        BRAKING,
        /** Stopped at the end of the plan. */
        ARRIVED,
        /** Asked to move and not moving: the traction is not doing what it was told. */
        STALLED,
        /** The train is no longer on the plan. */
        OFF_ROUTE,
        /** No plan to follow. */
        LOST,
        /**
         * Stopped because the railway ahead is not open to this train.
         *
         * <p>Not a fault and not an ending: a point machine has the switch thrown against the plan,
         * or the machine cannot report that it is where it was told to be. The run is still on, and
         * the train moves off by itself the moment the indication agrees - which is why this sits
         * beside {@link #RUNNING} rather than beside {@link #ARRIVED}.
         */
        HELD
    }

    /**
     * Why the railway ahead is not this train's to run, and therefore why it is held.
     *
     * <p><b>One word was answering four questions.</b> "Held" was the whole of what the panel said,
     * and it was the same word for a switch set against the plan, a turnout nobody drives, a route
     * that belongs to another train, and a block section that has not been given up. The four are a
     * different walk from the cab each time - throw the points, place a machine, wait for the other
     * train, wait for the section - so telling them apart is the difference between a driver who
     * knows what to do and one who reads the record afterwards.
     *
     * <p>The order below is the order they are tested in, and it is the order of the fix: what is
     * wrong on the rails in front of the train comes before what is wrong with the paperwork.
     */
    public enum Hold {
        /** Running: nothing is holding the train. */
        NONE("create_railway_engineering.atc.auto.held"),
        /** A point machine on the plan has its points set against it, or cannot report where they are. */
        POINTS("create_railway_engineering.atc.auto.hold.points"),
        /** A turnout on the plan has no point machine at all, so nothing is holding its points. */
        TURNOUT("create_railway_engineering.atc.auto.hold.turnout"),
        /** The route is not this train's: another train holds it, or the table refused it. */
        ROUTE("create_railway_engineering.atc.auto.hold.route"),
        /** The stretch of line ahead has not been given up, so the train cannot enter it. */
        SECTION("create_railway_engineering.atc.auto.hold.section");

        /**
         * The sentence the panel prints for this hold.
         *
         * <p>On the constant rather than in a table on the client, because the goggles read it on
         * the server side of the same block: one list of four sentences, reached from both.
         */
        private final String key;

        Hold(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }
    }

    /**
     * One tick's worth of handles.
     *
     * @param power    throttle position, 0..1 in this console's frame
     * @param brake    brake position, 0..1
     * @param reverser -1, 0 or +1 in this console's frame
     * @param targetMps the speed being asked for, blocks per second
     * @param along    distance covered along the plan, blocks
     * @param mode     what the controller thinks it is doing
     */
    public record Command(double power, double brake, int reverser, double targetMps,
                          double along, Mode mode) {
    }

    /**
     * The fastest this controller will ask for, blocks per second.
     *
     * <p>A ceiling of its own, not the locomotive's rating. The rating is what the machine can do,
     * and a controller that used all of it would run every train at the machine's maximum on a
     * railway whose curves were laid for a quarter of it. Seventy-two kilometres an hour is line
     * speed for the stock this mod is built around, and a driver who wants more can move the
     * rating down and find the controller no faster than the machine.
     */
    private static final double CRUISE = 20.0;

    /** Acceleration the throttle may ask for, blocks per second squared. */
    private static final double ACCEL = 0.45;

    /**
     * Deceleration the braking curve is drawn at, blocks per second squared.
     *
     * <p>Deliberately below what the brake can actually do: the curve is the plan, and a plan
     * drawn at the limit has no margin for a wet rail, a heavier train than expected, or a tick
     * spent somewhere else. The controller stops short of the mark and creeps up to it rather than
     * arriving with the wheels locked.
     */
    private static final double DECEL = 0.55;

    /** How far short of the end the curve aims, blocks. */
    private static final double STOP_MARGIN = 0.8;

    /** How close to the end counts as there, blocks. */
    private static final double STOP_REACH = 1.5;

    /** Under this the train counts as stopped, blocks per second. */
    private static final double STANDSTILL = 0.12;

    /** How far over the asked speed the brake is allowed to come on, blocks per second. */
    private static final double BRAKE_LEAD = 0.45;

    /** How far over the asked speed the brake stays on, blocks per second. The gap is the hysteresis. */
    private static final double RELEASE_LEAD = 0.15;

    /**
     * How much of the brake's travel per block per second of overspeed.
     *
     * <p><b>Gentle on purpose.</b> The bogey's brake is quantised into fifteen steps and squares
     * what it is given, so the first step is already half a percent and the seventh is a fifth of
     * full force: a gain that reaches the far end of the handle on a metre per second of overspeed
     * has only two positions in practice, off and full, and a train asked for the two alternately
     * shakes. A gain that needs five metres per second of overspeed to reach full leaves the
     * handle somewhere in between, where a brake valve actually spends its life.
     */
    private static final double BRAKE_GAIN = 0.22;

    /**
     * Brake handle travel per tick while it is being applied.
     *
     * <p>A handle, not a switch: a demand that jumps from nothing to full in one tick is a jolt
     * whatever the physics does with it, and the bogey's own brake strength follows the handle
     * with no ramp of its own. A second from released to full is slower than a hand on a real
     * handle and still far faster than the curve needs.
     */
    private static final double BRAKE_RAMP_UP = 0.05;

    /**
     * Brake handle travel per tick while it is being released.
     *
     * <p>Faster than the application, which is how a brake valve behaves: the air that put the
     * blocks on takes its time going in and leaves at once. Releasing faster also keeps the
     * controller from carrying brake into the part of the approach where the train is already
     * slower than it was told to be.
     */
    private static final double BRAKE_RAMP_DOWN = 0.09;

    /** Throttle opened while probing for the direction, at the end of the ramp. */
    private static final double PROBE_POWER = 0.12;

    /**
     * Throttle opened at the start of a probe, and how fast it is allowed to grow.
     *
     * <p><b>A probe that cannot open the throttle is not a probe.</b> The opening was written as
     * the current speed plus two points, capped by {@link #PROBE_POWER}: at a stand, where every
     * probe begins, that is two points for ever. Two points of throttle is enough to keep a rolling
     * train rolling and nowhere near enough to start a heavy one, so the probe spent its whole
     * window asking a stationary train to move very politely, gave up, and reported the train as
     * having left its plan - when nothing had moved at all.
     *
     * <p>Starting small and growing keeps the cheap answer cheap: a light train is proved right
     * before the throttle is worth noticing, and a heavy one is given the rest of the window to
     * show what it can do.
     */
    private static final double PROBE_CREEP = 0.02;
    private static final double PROBE_RAMP = 0.0008;

    /** How far the train must travel before the probe is an answer, blocks. */
    private static final double PROBE_TRAVEL = 0.8;

    /**
     * How many times the reverser may be turned round in one attempt to find forwards.
     *
     * <p>Two directions exist and one of them is forwards, so a third turn means the plan itself
     * disagrees with the railway under the train - a probe that keeps turning is a probe that has
     * run out of answers, not one that needs another. Left alone it would stand still, open the
     * throttle, go backwards, stop and open it again for as long as the run lasted.
     */
    private static final int MAX_SWAPS = 3;

    /** How far off the plan the train may drift before it is not on it, blocks. */
    private static final double OFF_ROUTE = 6.0;

    /** How far ahead two plans must run the same line before one may take over from the other. */
    private static final double SWAP_AHEAD = 10.0;

    /**
     * The least stretch ahead that is worth comparing, in blocks.
     *
     * <p>Below this the junction is already at the train: a road chosen there is a road the points
     * have to be thrown for with no room to throw them, and the train stops and starts again on it.
     */
    private static final double SWAP_NEAR = 6.0;

    /** How far apart two samples of "the same line" may stand, blocks. */
    private static final double SWAP_TOL = 1.0;

    /** Ticks of asking to move with nothing happening before the controller gives up. */
    private static final int STALL_TICKS = 300;

    /** Half a tick, in seconds: one control step at twenty ticks a second. */
    private static final double DT = 0.05;

    private List<TrackRoute.Point> line = List.of();

    /**
     * The pieces of track the plan walks, in order, keyed the way the block partition keys them.
     *
     * <p><b>Kept because a picture cannot say which track it is.</b> The polyline is positions; two
     * parallel tracks a block apart, a gentle curve and a straight through a turnout all look alike
     * once rounded. The edge chain is the plan's own answer to "which track", which is the question a
     * turnout has to be asked, and it is free - the route already carries it.
     */
    private List<Long> planPath = List.of();

    /** Distance along the plan at each of its points; {@code at[0]} is zero. */
    private double[] at = new double[0];

    private double length;

    /** Last mileage, blocks from the start of the plan. */
    private double along;

    /**
     * How far the last fix stood off the plan, in blocks.
     *
     * <p>Kept because it is the one number that says whether a train is on its line or beside it,
     * and the answer is needed by things that are not the controller: the goggles print it, and a
     * run being recorded keeps it per tick so that the moment a train left its plan can be found
     * afterwards. A local in the step would be thrown away twenty times a second.
     */
    private double lastOff;

    /** Speed the controller is asking for, blocks per second; slewed, never stepped. */
    private double speedCmd;

    /**
     * The fastest this plan may be run, blocks per second.
     *
     * <p><b>A ceiling of the run, not of the machine.</b> {@link #CRUISE} is what the mod thinks a
     * railway of this kind is laid for; a dispatcher who knows better - a freight rake on a curve, a
     * unit asked to keep time - sets this per unit, and it is applied as a ceiling under the
     * locomotive's own rating. Both are ceilings and neither can raise the other: the handle cannot
     * give more than the machine, and the machine is not asked for more than the timetable allows.
     */
    private double cruise = CRUISE;

    /**
     * The highest ceiling a unit may be given, blocks per second: 500 km/h.
     *
     * <p><b>The top of the dial, not a claim about the railway.</b> The ceiling is only ever an
     * upper bound and the locomotive's own rating is applied under it, so a number larger than any
     * engine can reach costs nothing - while a number smaller than what a fast line is built for
     * would silently cap it. Five hundred is where the panel's scale ends, so the slider's far end
     * and this constant are the same limit rather than two numbers that have to be kept in step.
     */
    public static final double MAX_CRUISE = 500.0 / 3.6;

    /** The lowest useful ceiling, blocks per second: 18 km/h. */
    public static final double MIN_CRUISE = 5.0;

    /**
     * Set the ceiling this plan may be run at.
     *
     * <p>A value of zero, or anything not finite, means "no setting of its own" and puts the mod's
     * own line speed back - which is what a unit that has never been told a limit should do, and the
     * only sane answer for a saved number that was read back from a file.
     */
    public void setCruise(double mps) {
        cruise = Double.isFinite(mps) && mps > 0
                ? Math.max(MIN_CRUISE, Math.min(MAX_CRUISE, mps))
                : CRUISE;
    }

    /** The ceiling in force, blocks per second. */
    public double cruise() {
        return cruise;
    }

    /** The mod's own line speed, for a caller that offers "back to the default". */
    public static double defaultCruise() {
        return CRUISE;
    }

    /** Which reverser position makes the train move forwards along the plan; 0 while unknown. */
    private int driveSign;

    /**
     * The reverser position the current probe is testing, which is the guess until measurement
     * contradicts it.
     *
     * <p>Held separately from {@link #driveSign} because they answer different questions: the sign
     * being tried is what goes on the handle now, and the sign that has been proved is what may be
     * trusted to keep the train on its plan. Collapsing them into one field is what used to make a
     * wrong guess permanent - there was no way to express "this is what I am trying" and no way to
     * express "this has not been checked yet".
     */
    private int probeSign;

    /** Whether the train has actually been seen to move the way the plan runs. */
    private boolean verified;

    /** How many times the reverser has been turned round in this run, for {@link #MAX_SWAPS}. */
    private int swaps;

    /**
     * Both directions have been measured as wrong.
     *
     * <p>A plan whose start tangent does not lie along the track under the train cannot be run by
     * turning the reverser, whatever the handle does: the train would leave the line in either
     * direction. This is latched until the plan is replaced, so the controller stops instead of
     * spending the run alternately opening the throttle and putting the brake on.
     */
    private boolean stuck;

    /** Ticks spent in the current probe without travelling {@link #PROBE_TRAVEL}. */
    private int verifyTicks;

    /**
     * How far ahead a stop lies that is not the end of the plan, in blocks.
     *
     * <p><b>A limit, not a demand.</b> A block section belonging to somebody else is a stop partway
     * along the plan, and the only thing this class has to know about it is that the curve must
     * reach it: the same square root that ends the run at a platform ends the approach to a closed
     * block, which is what makes the braking smooth instead of a switch thrown at the last moment.
     * {@link #step}'s {@code clear} flag is still what says "stop now" when that has failed to be
     * enough; this is what keeps it from ever having to.
     */
    private double limit = Double.MAX_VALUE;

    /**
     * Where the train stood when the probe began, in world blocks.
     *
     * <p>Not the mileage, which is what the first version compared: a train that backs away from
     * the start of its plan projects onto that same start point, so its mileage never changes and
     * the probe could never see the answer it was looking for. The displacement does change,
     * whichever end of the plan the train is near.
     */
    private double probeX;
    private double probeZ;

    /** Mileage at the last moment the train was known to be making progress. */
    private double progressAt;

    private int stallTicks;

    private boolean braking;

    /**
     * The brake handle position actually commanded, 0..1.
     *
     * <p>The policy decides a demand every tick; this is what the handle is allowed to be, and it
     * only ever moves at {@link #BRAKE_RAMP_UP} or {@link #BRAKE_RAMP_DOWN}. Holding it here rather
     * than recomputing it is what makes the demand a request instead of a position.
     */
    private double brakeCmd;

    private Mode mode = Mode.LOST;

    /**
     * Why the train is standing on its brakes with the run still on; {@link Hold#NONE} while it is free.
     *
     * <p>Kept beside the mode rather than inside it, because it outlives the mode by the ticks a
     * panel needs: the command a tick returns says HELD, and the reason has to still be there when
     * the window asks, which is a slower clock.
     */
    private Hold hold = Hold.NONE;

    /** Mileage reached, blocks from the start of the plan. */
    public double along() {
        return along;
    }

    /**
     * The pieces of track this plan walks, as the keys the block partition gives them.
     *
     * <p>Empty for a route that never reached the graph - a decoded picture, or no plan at all - in
     * which case callers fall back to measuring against the line.
     */
    public List<Long> planPath() {
        return planPath;
    }

    /** What the controller is doing. */
    public Mode mode() {
        return mode;
    }

    /** Why the train is held, for the panel and the record; {@link Hold#NONE} when it is not. */
    public Hold hold() {
        return hold;
    }

    /** How far the train last stood off its plan, in blocks. */
    public double offset() {
        return lastOff;
    }

    /**
     * Which reverser position the controller believes runs forwards; 0 while it has no belief yet.
     *
     * <p>Read by the record and by the goggles: a train that is running its plan backwards is a
     * train whose handles say one thing and whose plan says the other, and that pair of facts is
     * the first thing to check when it leaves the line.
     */
    public int driveSign() {
        return driveSign;
    }

    /** Whether that belief has been measured rather than guessed. */
    public boolean verified() {
        return verified;
    }

    /** The speed being asked for, blocks per second; 0 until the first step. */
    public double targetMps() {
        return speedCmd;
    }

    /**
     * Offer a guess at which reverser position runs forwards, once something knows.
     *
     * <p><b>A hint, not an answer.</b> The caller reads this off the train's heading against the
     * plan's first tangent, and both of those are things a player can have built the other way
     * round: a consist assembled backwards, a console placed at the tail end, a heading that was
     * never known at all. So the guess decides which way the handle is first turned and nothing
     * else - the probe still has to see the train move before the sign is trusted. Taking it as
     * settled, as this used to, is a wrong guess that lasts the whole run.
     */
    public void hint(int sign) {
        if (driveSign == 0 && sign != 0) {
            driveSign = Integer.compare(sign, 0);
            probeSign = driveSign;
        }
    }

    /** Distance left on the plan, blocks. */
    public double remaining() {
        return Math.max(0, length - along);
    }

    /**
     * How far ahead the braking curve has to be started from a speed, in blocks.
     *
     * <p><b>Why this is public.</b> The plan's end is not the only thing a train stops for: a block
     * section that belongs to somebody else is a stop that lies partway along the plan, and whoever
     * is watching for it has to know when to say so. That moment is exactly where the curve this
     * class draws reaches the speed the train is carrying - {@code v² / 2a} - and if the two numbers
     * were worked out separately the caller would brake at one rate and the curve at another.
     *
     * @param speedMps measured speed, blocks per second, unsigned
     */
    public static double stoppingDistance(double speedMps) {
        double speed = Math.abs(speedMps);
        return speed * speed / (2 * DECEL) + STOP_MARGIN;
    }

    /**
     * Take up a plan and find the train on it.
     *
     * @param route    the plan to follow
     * @param x        the train's centre, east, in world blocks
     * @param z        the same, south
     * @param hintSign the reverser sign believed to run forwards, or 0 to probe for it
     */
    public void begin(TrackRoute route, double x, double z, int hintSign) {
        line = route == null ? List.of() : route.line();
        planPath = route == null ? List.of() : route.path();
        length = route == null ? 0 : route.length();
        at = new double[line.size()];
        double total = 0;
        for (int i = 1; i < line.size(); i++) {
            total += Math.hypot(line.get(i).x() - line.get(i - 1).x(),
                    line.get(i).z() - line.get(i - 1).z());
            at[i] = total;
        }
        // The reported length is the plan's own sum; measuring it again here would let a rounding
        // difference between the two make the last metre of the braking curve not exist.
        if (total > 0) {
            length = total;
        }
        along = project(x, z, -1);
        lastOff = 0;
        speedCmd = 0;
        driveSign = Integer.compare(hintSign, 0);
        // Whatever the hint said, the first stretch has to be measured: a sign that came from the
        // train's heading is exactly the sign a train built backwards would get wrong.
        probeSign = driveSign == 0 ? 1 : driveSign;
        verified = false;
        swaps = 0;
        stuck = false;
        verifyTicks = 0;
        probeX = x;
        probeZ = z;
        progressAt = along;
        stallTicks = 0;
        braking = false;
        brakeCmd = 0;
        limit = Double.MAX_VALUE;
        mode = line.size() < 2 ? Mode.LOST : Mode.RUNNING;
    }

    /**
     * Take another plan without ending the run.
     *
     * <p><b>For the road chosen at the throat.</b> Every way to a station runs the same line until
     * the junction that leads into its platforms, so a driver who has not decided which platform to
     * take has not changed the journey by deciding at the last mile. Replacing the plan there must
     * not be the same event as stopping the train: the controller keeps the mileage it has reached,
     * the reverser sign it has proved and the speed it was carrying, and only the line ahead changes.
     * That is exactly what {@link #begin} cannot do - it re-finds the train on the plan, forgets the
     * proved sign and asks for zero speed, which at speed is a brake application.
     *
     * <p>The caller is responsible for having checked that the new plan runs the same line where the
     * train stands; see {@link #agreesWith}. Nothing here re-anchors the train to the new line, and a
     * plan that does not pass through the train's position would be measured against a line it is
     * not standing on.
     */
    public void replan(TrackRoute route) {
        if (route == null || route.line().size() < 2) {
            return;
        }
        line = route.line();
        planPath = route.path();
        at = new double[line.size()];
        double total = 0;
        for (int i = 1; i < line.size(); i++) {
            total += Math.hypot(line.get(i).x() - line.get(i - 1).x(),
                    line.get(i).z() - line.get(i - 1).z());
            at[i] = total;
        }
        length = total > 0 ? total : route.length();
        // along, lastOff, speedCmd, driveSign, probeSign, verified and mode are deliberately left
        // where they were: the train has not moved, and this plan runs the same line under it.
    }

    /**
     * Whether another plan runs the same line from where the train stands, far enough ahead that
     * taking it over is not a change of journey.
     *
     * <p><b>Compared as positions along the plan, not as lists of points or of track pieces.</b>
     * Two plans to two roads of one station are sampled at densities that depend on their own
     * lengths, and the pieces of track they walk are the same pieces joined in a different order -
     * neither form lines up index for index. Mileage does: both plans start where the train was
     * standing when the list was drawn, so "the same place this far along" is a question both can
     * answer, and it is the question that matters - whether the line under the next ten blocks of
     * this train is the line it was already going to run.
     *
     * <p><b>Refused when the plan is shorter than the check.</b> A train ten blocks from its platform
     * has no stretch ahead to compare, and the honest answer there is not "same line" but "too late
     * to tell" - which reads as a refusal and leaves the driver the safe option: stop, and start
     * again on the new road.
     */
    public boolean agreesWith(TrackRoute other) {
        if (other == null || other.line().size() < 2 || line.size() < 2) {
            return false;
        }
        double check = Math.min(SWAP_AHEAD, Math.min(length, other.length()) - along);
        if (check < SWAP_NEAR) {
            return false;
        }
        for (double d = along; d <= along + check + 1e-6; d += 2.0) {
            TrackRoute.Point a = sample(line, d);
            TrackRoute.Point b = sample(other.line(), d);
            if (a == null || b == null) {
                return false;
            }
            if (Math.hypot(a.x() - b.x(), a.z() - b.z()) > SWAP_TOL) {
                return false;
            }
        }
        return true;
    }

    /** The point at a mileage along a plan's own polyline, or null when the plan ends sooner. */
    private static TrackRoute.Point sample(List<TrackRoute.Point> line, double distance) {
        if (line.isEmpty() || distance < 0) {
            return null;
        }
        double walked = 0;
        TrackRoute.Point previous = line.get(0);
        for (int i = 1; i < line.size(); i++) {
            TrackRoute.Point next = line.get(i);
            double step = Math.hypot(next.x() - previous.x(), next.z() - previous.z());
            if (walked + step >= distance) {
                double t = step <= 1e-9 ? 0 : (distance - walked) / step;
                return new TrackRoute.Point(previous.x() + (next.x() - previous.x()) * t,
                        previous.z() + (next.z() - previous.z()) * t);
            }
            walked += step;
            previous = next;
        }
        return null;
    }

    /** Forget everything: the plan was cleared, the unit lost its console, somebody took over. */
    public void reset() {
        line = List.of();
        at = new double[0];
        length = 0;
        along = 0;
        lastOff = 0;
        speedCmd = 0;
        driveSign = 0;
        probeSign = 0;
        verified = false;
        swaps = 0;
        stuck = false;
        verifyTicks = 0;
        stallTicks = 0;
        braking = false;
        brakeCmd = 0;
        limit = Double.MAX_VALUE;
        hold = Hold.NONE;
        mode = Mode.LOST;
    }

    /**
     * One tick of control.
     *
     * <p><b>No "somebody else has the train" input.</b> There used to be one: a stop marker could cut
     * the traction under an approaching train, and the controller had to stop fighting it. Markers no
     * longer brake anything, so the only two ways a run ends from outside are a hand on a handle and
     * the authority moving - both of which the caller sees before it calls, and neither of which is
     * this class's to interpret.
     *
     * @param x        the train's centre, east, in world blocks
     * @param z        the same, south
     * @param speedMps measured speed, blocks per second, unsigned
     * @param maxMps   the locomotive's rating, blocks per second
     * @param hold     why the railway ahead is not this train's, {@link Hold#NONE} if it is; any
     *                 other value brakes to a stand without ending the run
     */
    public Command step(double x, double z, double speedMps, double maxMps, Hold hold) {
        return step(x, z, speedMps, maxMps, hold, Double.MAX_VALUE);
    }

    /**
     * One tick of control, with a stop short of the end of the plan.
     *
     * <p>The {@code limit} is where the plan is no longer this train's to run - the entrance to a
     * block section held by somebody else. It is not a request to stop and it does not end the run:
     * the train still has a destination, the line it is standing on is still its own, and the
     * moment the section is given back the curve simply stretches out again.
     *
     * @param limit distance to that stop, in blocks; {@link Double#MAX_VALUE} for the plan's own end
     */
    public Command step(double x, double z, double speedMps, double maxMps, Hold hold,
                        double limit) {
        this.limit = limit > 0 ? limit : 0;
        if (line.size() < 2) {
            mode = Mode.LOST;
            return new Command(0, brakeTo(1), 0, 0, along, mode);
        }
        if (stuck) {
            // Both reverser positions were measured as leaving the plan. Nothing left to try, and
            // trying again would only re-open the throttle on a train that has already been shown
            // where it is going.
            mode = Mode.OFF_ROUTE;
            speedCmd = 0;
            return new Command(0, brakeTo(1), 0, 0, along, mode);
        }

        double previous = along;
        Fix fix = scan(x, z, previous);
        double distanceOff = fix.off();
        lastOff = distanceOff;
        if (distanceOff > OFF_ROUTE) {
            mode = Mode.OFF_ROUTE;
            speedCmd = 0;
            return new Command(0, brakeTo(1), 0, 0, along, mode);
        }
        along = fix.along();
        double travelled = along - previous;

        if (mode == Mode.OFF_ROUTE || mode == Mode.LOST) {
            // Back on the plan after having been off it: start the speed policy again rather than
            // resuming a command from before the interruption.
            speedCmd = Math.abs(speedMps);
            mode = Mode.RUNNING;
        }

        // A closed railway ahead overrides everything below, including the direction probe: a train
        // that has not settled which way its reverser runs must still not roll into a switch that is
        // set against it. Braking only - the run is not over, the plan is not dropped, and the
        // throttle comes back the moment the indication agrees.
        if (hold != Hold.NONE) {
            this.hold = hold;
            speedCmd = Math.max(0, speedCmd - DECEL * DT);
            braking = true;
            mode = Mode.HELD;
            return new Command(0, brakeTo(1), driveSign, 0, along, mode);
        }
        if (mode == Mode.HELD) {
            // Released. The speed policy resumes from a stand rather than from wherever the command
            // was when the railway closed, and the mode it finds is RUNNING, not HELD - otherwise
            // the policy would zero its own goal on the first tick back.
            mode = Mode.RUNNING;
        }
        // Nothing is holding the train at the rails. A hold of the section kind is set again inside
        // the handle policy if the curve still cannot pull up short of the boundary, so clearing
        // here is the plain reading of a tick on which nothing was reported.
        this.hold = Hold.NONE;

        // Direction is measured before it is trusted. A hint from the caller decides which way the
        // handle is first turned; nothing else about it is taken on faith.
        if (!verified) {
            return verify(x, z, speedMps, maxMps);
        }
        if (travelled < -0.25 && speedMps > 0.3) {
            // It was moving forwards a moment ago and is now losing mileage: the plan and the train
            // disagree about which way is forwards. Stop, turn the handle over, and let the probe
            // say whether the other direction is the one - not by writing "-1" and trying again,
            // which is what used to leave a train running the plan backwards for ever.
            verified = false;
            probeSign = -driveSign;
            probeX = x;
            probeZ = z;
            verifyTicks = 0;
            swaps++;
            if (swaps > MAX_SWAPS) {
                stuck = true;
            }
            speedCmd = 0;
            return new Command(0, brakeTo(1), 0, 0, along, Mode.ALIGNING);
        }

        double target = speedPolicy(speedMps, maxMps);
        Command command = handles(speedMps, maxMps, target);
        watchProgress(speedMps, target);
        return command;
    }

    /**
     * Open the throttle a little and see which way the train actually moves.
     *
     * <p><b>Why a probe rather than a convention.</b> There is no field in the world that says which
     * way a locomotive's forward handle moves it. The pose of a sub-level is a rotation whose front
     * is a property of how the car was built; the console's facing is a placement; the gearbox turns
     * a shaft whose sense depends on which side of it the wheels are on. All three are guesses, and
     * a wrong guess at speed is a train going the wrong way up the line. A train that has just moved
     * is the only witness that cannot be wrong, and a train that has not moved can be made to move
     * a hand's width.
     *
     * <p><b>What the measurement compares.</b> Not the mileage: a train standing just beyond the
     * start of its plan projects onto that same start point wherever it goes, so its mileage does not
     * change while it leaves the line. The displacement is compared against the plan's tangent, which
     * is a direction the railway supplied and which no clamp can flatten.
     *
     * <p><b>The handle, not the sign, is what is turned.</b> The probe tries {@link #probeSign}; a
     * measurement that agrees promotes that sign to {@link #driveSign}, and one that disagrees turns
     * the tried sign over and starts again. The old version wrote {@code -1} on every disagreement,
     * so a first guess of {@code -1} could never be corrected: the train ran its plan backwards,
     * stopped at the switch of every block, and set off backwards again, until it was far enough off
     * the line to be declared lost.
     */
    private Command verify(double x, double z, double speedMps, double maxMps) {
        mode = Mode.ALIGNING;
        double dx = x - probeX;
        double dz = z - probeZ;
        double moved = Math.hypot(dx, dz);
        if (moved < PROBE_TRAVEL) {
            // Not enough travel to be an answer yet. A train that cannot even make this much ground
            // is a train whose traction is not doing what it was told, and waiting longer will not
            // change that.
            if (++verifyTicks > STALL_TICKS) {
                stuck = true;
                speedCmd = 0;
                // Nothing moved, so nothing is off anything: saying "off route" here sends the
                // reader looking for a wrong turn that never happened, when the question is why a
                // train with the throttle open did not roll.
                return new Command(0, brakeTo(1), 0, 0, along, Mode.STALLED);
            }
            double power = Math.min(PROBE_POWER, PROBE_CREEP + verifyTicks * PROBE_RAMP);
            return new Command(power, 0, probeSign, 0, along, Mode.ALIGNING);
        }
        verifyTicks = 0;
        double[] tangent = tangent(along);
        double dot = dx * tangent[0] + dz * tangent[1];
        if (dot >= 0) {
            driveSign = probeSign;
            verified = true;
            swaps = 0;
            mode = Mode.RUNNING;
            progressAt = along;
            stallTicks = 0;
            // Straight back into normal control. Falling through to the reversal below would brake a
            // train that has just proved it is going the right way.
            return new Command(0, brakeTo(0), driveSign, 0, along, Mode.RUNNING);
        }
        // Turned the wrong way: shut the throttle, put the brake on, and wait for the wheels to stop
        // before the reverser moves. A shaft asked to change sign under load is a slip in the model
        // and a burnt motor in the world.
        if (speedMps > STANDSTILL) {
            return new Command(0, brakeTo(1), 0, 0, along, Mode.ALIGNING);
        }
        if (++swaps > MAX_SWAPS) {
            stuck = true;
            speedCmd = 0;
            return new Command(0, brakeTo(1), 0, 0, along, Mode.OFF_ROUTE);
        }
        probeSign = -probeSign;
        driveSign = probeSign;
        probeX = x;
        probeZ = z;
        progressAt = along;
        stallTicks = 0;
        verifyTicks = 0;
        speedCmd = 0;
        mode = Mode.RUNNING;
        return new Command(0, brakeTo(0), driveSign, 0, along, Mode.RUNNING);
    }

    /**
     * The speed the plan allows at this point, slewed towards rather than jumped to.
     *
     * <p>The braking curve is the whole speed policy: fast until the distance left is worth less
     * than the speed the train is carrying, then a square root towards zero. It is written as a
     * limit rather than as a target so that the same number serves both the run and the approach -
     * a train already slower than the curve is not asked to speed up to meet it.
     */
    private double speedPolicy(double speedMps, double maxMps) {
        double cruise = Math.min(this.cruise, maxMps);
        double remain = Math.max(0, length - along - STOP_MARGIN);
        // Whichever stop comes first: the end of the plan, or a block the train is not allowed into.
        // The margin is taken off both, so "stopped" means the same thing at either.
        remain = Math.min(remain, Math.max(0, limit - STOP_MARGIN));
        double curve = Math.sqrt(2 * DECEL * remain);
        double goal = Math.min(cruise, curve);
        if (mode != Mode.RUNNING && mode != Mode.BRAKING) {
            goal = 0;
        }
        double next = speedCmd;
        if (next < goal) {
            next = Math.min(goal, next + ACCEL * DT);
        } else {
            // <b>Down at once, not at the rate the train can shed speed.</b> This used to slew down
            // by DECEL per tick, the same rate the brake is assumed to work at - so the asked speed
            // could never fall faster than the train itself, and the curve was always met one step
            // late. The two are not the same quantity: the curve is what is left to give, the slew
            // is a limit on how fast the handle is asked to move. Held equal, the last eight blocks
            // of a run went by at two to three metres a second with the curve already at zero, and
            // every arrival stopped that many blocks past its mark. The run of 17:07 is the proof:
            // `remain=0.00 sp=2.05` at the mark, then three blocks of coasting on full brake.
            // The curve is continuous in `remain`, so following it directly cannot jolt anything;
            // what it can do is brake earlier, which is the point.
            next = goal;
        }
        speedCmd = next;
        // Braking means "the curve is holding this train below cruise", which is a state of the
        // policy rather than a distance: the old test compared the distance left with the distance
        // this speed needs, and once the asked speed follows the curve those two are equal by
        // construction, so it answered "braking" for the whole run.
        mode = speedCmd > 0.2 && speedCmd < cruise - BRAKE_LEAD ? Mode.BRAKING : Mode.RUNNING;
        return speedCmd;
    }

    /**
     * Turn an asked speed into handle positions, with the brake outranking the throttle.
     *
     * <p><b>The brake is a demand, and the handle has to travel to it.</b> Two things kept the
     * automatic side from braking smoothly, and both were in this method. The demand jumped: a
     * floor of a sixth of the travel meant the smallest correction was already a sixth of full
     * brake, and a gain that reached the far end on two and a half metres per second of overspeed
     * meant most corrections were full brake. And it jumped back to nothing the instant the train
     * fell inside the release band, where the throttle was waiting: the drive pulled a train the
     * blocks were still holding, twenty times a second, which is what a passenger calls a shake.
     *
     * <p>So the demand is proportional and capped, the handle follows it at a finite rate, and the
     * throttle is only released once the brake has actually come off. A train now slows in one
     * continuous application instead of a burst of small ones.
     */
    private Command handles(double speedMps, double maxMps, double target) {
        // Arrived: inside the reach of the stop with the speed run down. Held on the brake until
        // somebody releases the unit, which is exactly what a driver does at a platform.
        if (remaining() <= STOP_REACH && speedMps <= STANDSTILL && target <= STANDSTILL) {
            mode = Mode.ARRIVED;
            speedCmd = 0;
            return new Command(0, brakeTo(1), driveSign, 0, along, mode);
        }
        if (remaining() <= STOP_REACH && target <= 0.05) {
            return new Command(0, brakeTo(1), driveSign, 0, along, Mode.BRAKING);
        }
        // Held at a block that is not this train's, standing on its brakes: the run is not over and
        // the plan is not dropped, so this is the same state as a switch set against the route. A
        // train left on a grade with the brake off would roll back into the block it just left.
        // Named as the section, because it is the only one of the four holds that is decided here
        // rather than reported from outside: the curve ran out before the boundary, which is a
        // train standing too close to line it has not been given.
        if (limit - STOP_MARGIN <= STOP_REACH && speedMps <= STANDSTILL && target <= STANDSTILL) {
            mode = Mode.HELD;
            hold = Hold.SECTION;
            speedCmd = 0;
            return new Command(0, brakeTo(1), driveSign, 0, along, mode);
        }

        boolean over = braking ? speedMps > target + RELEASE_LEAD : speedMps > target + BRAKE_LEAD;
        braking = over;
        double demand = 0;
        if (over) {
            demand = Math.min(1, (speedMps - target) * BRAKE_GAIN);
            // At walking pace the brake valve's first notch is already a stop; below it a full
            // handle would lock the wheels and jolt the train at the moment it should settle.
            if (speedMps < 0.6) {
                demand = Math.min(demand, 0.35);
            }
        }
        double brake = brakeTo(demand);
        if (brake > 0) {
            // Whatever the policy is deciding, a handle with travel left on it is still holding the
            // train, and asking for power through it is the drive fighting its own brake.
            return new Command(0, brake, driveSign, target, along, Mode.BRAKING);
        }
        double power = target <= 0 ? 0 : Math.min(1, target / Math.max(1.0, maxMps));
        return new Command(power, 0, driveSign, target, along, mode);
    }

    /**
     * Move the brake handle towards a demand, at no more than one ramp step a tick.
     *
     * <p>Returns the position the handle is at now, which is what goes into the command and what
     * the next tick starts from. A demand of zero is answered by travelling back to the stop rather
     * than by reporting zero at once: a brake that is commanded off in one tick is a brake that was
     * never really applied.
     */
    private double brakeTo(double demand) {
        double want = Math.max(0, Math.min(1, demand));
        if (want > brakeCmd) {
            brakeCmd = Math.min(want, brakeCmd + BRAKE_RAMP_UP);
        } else {
            brakeCmd = Math.max(want, brakeCmd - BRAKE_RAMP_DOWN);
        }
        return brakeCmd;
    }

    /**
     * Notice a train that is being asked to move and is not moving.
     *
     * <p>Not a fault detector: a train held by its own brake, by a marker, or by a load it cannot
     * start would otherwise sit with the throttle open for ever, and the dispatcher would see a
     * panel that says "running" and nothing happening. Ten seconds of no progress is long enough
     * for a heavy train to take up its slack and short enough to be worth reporting.
     */
    private void watchProgress(double speedMps, double target) {
        if (Math.abs(along - progressAt) > 0.4) {
            progressAt = along;
            stallTicks = 0;
            return;
        }
        if (target > 0.5 && speedMps < 0.25) {
            if (++stallTicks > STALL_TICKS) {
                mode = Mode.STALLED;
                speedCmd = 0;
            }
        } else {
            stallTicks = Math.max(0, stallTicks - 1);
        }
    }

    // ------------------------------------------------------------------ geometry

    /**
     * Where a point in the world falls on the plan.
     *
     * @param along mileage of the nearest point, blocks from the start
     * @param off   distance from that point, blocks
     * @param dirX  the plan's direction there, as a unit vector, east
     * @param dirZ  the same, south
     */
    public record Fix(double along, double off, double dirX, double dirZ) {
    }

    /**
     * Find a point on the whole plan.
     *
     * <p><b>No window.</b> This is asked about things that are not the train - a switch standing
     * beside the route, whose mileage the caller does not know yet - and a window around a mileage
     * the caller has not got would be a window around nothing. The windowed form below is for the
     * train's own position, where a nearby parallel line must not capture the fix.
     */
    public Fix locate(double x, double z) {
        return scan(x, z, -1);
    }

    /** Nearest point on the plan: mileage, distance off it, and the plan's direction there. */
    private Fix scan(double x, double z, double around) {
        double best = Double.MAX_VALUE;
        double bestAt = around < 0 ? 0 : around;
        double bestDx = 0;
        double bestDz = 0;
        for (int i = 1; i < line.size(); i++) {
            // A window around the last mileage keeps a train from snapping onto a parallel track
            // twenty blocks away when the two happen to run close together.
            if (around >= 0 && (at[i] < around - 24 || at[i - 1] > around + 40)) {
                continue;
            }
            TrackRoute.Point a = line.get(i - 1);
            TrackRoute.Point b = line.get(i);
            double dx = b.x() - a.x();
            double dz = b.z() - a.z();
            double span = dx * dx + dz * dz;
            double t = span < 1.0e-6 ? 0 : ((x - a.x()) * dx + (z - a.z()) * dz) / span;
            t = Math.max(0, Math.min(1, t));
            double px = a.x() + dx * t;
            double pz = a.z() + dz * t;
            double distance = Math.hypot(x - px, z - pz);
            if (distance < best) {
                best = distance;
                bestAt = at[i - 1] + (at[i] - at[i - 1]) * t;
                double run = Math.sqrt(span);
                bestDx = run < 1.0e-6 ? 0 : dx / run;
                bestDz = run < 1.0e-6 ? 0 : dz / run;
            }
        }
        if (best == Double.MAX_VALUE) {
            return new Fix(around < 0 ? 0 : around, Double.MAX_VALUE, 0, 0);
        }
        return new Fix(bestAt, best, bestDx, bestDz);
    }

    /** Project a position onto the plan without any window, for the first fix. */
    private double project(double x, double z, double around) {
        return scan(x, z, around).along();
    }

    /**
     * Every place on the plan that comes within a distance of a point in the world.
     *
     * <p><b>Why one fix is not enough.</b> {@link #locate} answers with the nearest point, which is
     * the right question for a train - a train is in one place. It is the wrong question for a
     * switch beside a loop: the same machine stands beside the line twice, and on a loop those two
     * passages want the points thrown opposite ways. A nearest-point projection collapses them into
     * one, always picking whichever passage happens to be closer, so the plan could prepare the
     * points for the second passage while the train was heading for the first.
     *
     * <p>Passages closer together than {@link #SAME_VISIT} are one passage: a switch is a metre or
     * two of track, and its own curve can put two segments of the polyline equally near the same
     * bolt without there being two ways past it.
     *
     * @param reach how far off the plan still counts as "beside it", blocks
     * @return passages in the order the train meets them; empty when the point is nowhere near
     */
    public List<Fix> locateAll(double x, double z, double reach) {
        List<Fix> hits = new ArrayList<>();
        for (int i = 1; i < line.size(); i++) {
            TrackRoute.Point a = line.get(i - 1);
            TrackRoute.Point b = line.get(i);
            double dx = b.x() - a.x();
            double dz = b.z() - a.z();
            double span = dx * dx + dz * dz;
            double t = span < 1.0e-6 ? 0 : ((x - a.x()) * dx + (z - a.z()) * dz) / span;
            t = Math.max(0, Math.min(1, t));
            double px = a.x() + dx * t;
            double pz = a.z() + dz * t;
            double distance = Math.hypot(x - px, z - pz);
            if (distance > reach) {
                continue;
            }
            double run = Math.sqrt(span);
            hits.add(new Fix(at[i - 1] + (at[i] - at[i - 1]) * t, distance,
                    run < 1.0e-6 ? 0 : dx / run, run < 1.0e-6 ? 0 : dz / run));
        }
        if (hits.isEmpty()) {
            return List.of();
        }
        hits.sort(java.util.Comparator.comparingDouble(Fix::along));
        // One passage, one answer: keep the nearest fix of each run of segments that are too close
        // together to be two different ways past the same machine.
        List<Fix> out = new ArrayList<>();
        Fix best = hits.get(0);
        for (int i = 1; i < hits.size(); i++) {
            Fix fix = hits.get(i);
            if (fix.along() - best.along() > SAME_VISIT) {
                out.add(best);
                best = fix;
            } else if (fix.off() < best.off()) {
                best = fix;
            }
        }
        out.add(best);
        return List.copyOf(out);
    }

    /**
     * How far apart two projections must be to count as two passages of the same track.
     *
     * <p>Two blocks: a switch's own length, and comfortably more than the spacing between the
     * polyline points of a curve.
     */
    private static final double SAME_VISIT = 2.0;

    /**
     * The plan's own position at a mileage, in world blocks.
     *
     * <p>Not the train's projected position: a caller asking what the railway looks like a few
     * blocks ahead wants a point on the line, not a point on the train. Returns {@code null} past
     * the end of the plan, which is what tells a caller there is nothing ahead to ask about.
     */
    public TrackRoute.Point pointAt(double along) {
        if (line.isEmpty() || along > length) {
            return null;
        }
        for (int i = 1; i < line.size(); i++) {
            if (at[i] >= along) {
                TrackRoute.Point a = line.get(i - 1);
                TrackRoute.Point b = line.get(i);
                double span = at[i] - at[i - 1];
                double t = span < 1.0e-6 ? 0 : (along - at[i - 1]) / span;
                t = Math.max(0, Math.min(1, t));
                return new TrackRoute.Point(a.x() + (b.x() - a.x()) * t,
                        a.z() + (b.z() - a.z()) * t);
            }
        }
        return line.get(line.size() - 1);
    }

    /** The direction the plan runs at a mileage, as a unit vector. */
    public double[] tangent(double along) {
        for (int i = 1; i < line.size(); i++) {
            if (at[i] >= along) {
                TrackRoute.Point a = line.get(i - 1);
                TrackRoute.Point b = line.get(i);
                double dx = b.x() - a.x();
                double dz = b.z() - a.z();
                double span = Math.hypot(dx, dz);
                return span < 1.0e-6 ? new double[]{0, 0} : new double[]{dx / span, dz / span};
            }
        }
        return new double[]{0, 0};
    }
}
