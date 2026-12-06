package com.echorbit.railwayengineering.logic.rail;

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

    /** Throttle opened while probing for the direction. */
    private static final double PROBE_POWER = 0.12;

    /** How far the train must travel before the probe is an answer, blocks. */
    private static final double PROBE_TRAVEL = 0.8;

    /** How far off the plan the train may drift before it is not on it, blocks. */
    private static final double OFF_ROUTE = 6.0;

    /** Ticks of asking to move with nothing happening before the controller gives up. */
    private static final int STALL_TICKS = 200;

    /** Half a tick, in seconds: one control step at twenty ticks a second. */
    private static final double DT = 0.05;

    private List<TrackRoute.Point> line = List.of();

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

    /** Which reverser position makes the train move forwards along the plan; 0 while unknown. */
    private int driveSign;

    /** Whether the train is being stopped so the reverser can go the other way. */
    private boolean swapping;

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

    /** Mileage when the probe began, for deciding which way the train actually went. */
    private double probeFrom;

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

    /** Mileage reached, blocks from the start of the plan. */
    public double along() {
        return along;
    }

    /** What the controller is doing. */
    public Mode mode() {
        return mode;
    }

    /** How far the train last stood off its plan, in blocks. */
    public double offset() {
        return lastOff;
    }

    /** The speed being asked for, blocks per second; 0 until the first step. */
    public double targetMps() {
        return speedCmd;
    }

    /**
     * Tell the controller which reverser position runs forwards, once something knows.
     *
     * <p>Only taken while the answer is still unknown: a hint that arrived after the probe had
     * settled it would overwrite a fact the railway itself supplied with a guess.
     */
    public void hint(int sign) {
        if (driveSign == 0 && sign != 0) {
            driveSign = Integer.compare(sign, 0);
            probeFrom = along;
            swapping = false;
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
        swapping = false;
        probeFrom = along;
        probeX = x;
        probeZ = z;
        progressAt = along;
        stallTicks = 0;
        braking = false;
        brakeCmd = 0;
        limit = Double.MAX_VALUE;
        mode = line.size() < 2 ? Mode.LOST : Mode.RUNNING;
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
        swapping = false;
        stallTicks = 0;
        braking = false;
        brakeCmd = 0;
        limit = Double.MAX_VALUE;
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
     * @param clear    whether the railway ahead is open to this train; false brakes to a stand
     *                 without ending the run
     */
    public Command step(double x, double z, double speedMps, double maxMps, boolean clear) {
        return step(x, z, speedMps, maxMps, clear, Double.MAX_VALUE);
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
    public Command step(double x, double z, double speedMps, double maxMps, boolean clear,
                        double limit) {
        this.limit = limit > 0 ? limit : 0;
        if (line.size() < 2) {
            mode = Mode.LOST;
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
        if (!clear) {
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

        // A direction that has not been settled is settled by watching the mileage: a probe that
        // ends with the train further along was right, one that ends behind where it started was
        // backwards and has to be turned round at a stand.
        if (driveSign == 0 || swapping) {
            return probe(x, z, speedMps, maxMps);
        }
        if (travelled < -0.25 && speedMps > 0.3) {
            // It was moving forwards a moment ago and is now losing mileage: the plan and the train
            // disagree about which way is forwards, and the only safe answer is to stop.
            swapping = true;
            speedCmd = 0;
            return new Command(0, brakeTo(1), 0, 0, along, Mode.ALIGNING);
        }

        double target = speedPolicy(speedMps, maxMps);
        Command command = handles(speedMps, maxMps, target);
        watchProgress(speedMps, target);
        return command;
    }

    /**
     * Open the throttle a little and see which way the mileage moves.
     *
     * <p><b>Why a probe rather than a convention.</b> There is no field in the world that says which
     * way a locomotive's forward handle moves it. The pose of a sub-level is a rotation whose front
     * is a property of how the car was built; the console's facing is a placement; the gearbox turns
     * a shaft whose sense depends on which side of it the wheels are on. All three are guesses, and
     * a wrong guess at speed is a train going the wrong way up the line. A train that has just moved
     * is the only witness that cannot be wrong, and a train that has not moved can be made to move
     * a hand's width.
     */
    private Command probe(double x, double z, double speedMps, double maxMps) {
        mode = Mode.ALIGNING;
        if (!swapping) {
            // Going forwards on a guess: power on, and enough of it to move but not to run away.
            double dx = x - probeX;
            double dz = z - probeZ;
            double moved = Math.hypot(dx, dz);
            if (moved >= PROBE_TRAVEL) {
                double[] tangent = tangent(along);
                double dot = dx * tangent[0] + dz * tangent[1];
                if (dot >= 0) {
                    driveSign = 1;
                    mode = Mode.RUNNING;
                    progressAt = along;
                    stallTicks = 0;
                    // Straight back into normal control. Falling through to the reversal below would
                    // brake a train that has just proved it is going the right way.
                    return new Command(0, brakeTo(0), 1, 0, along, Mode.RUNNING);
                }
                swapping = true;
                return new Command(0, brakeTo(1), 0, 0, along, Mode.ALIGNING);
            }
            if (driveSign == 0) {
                double power = Math.min(PROBE_POWER, speedMps / Math.max(1.0, maxMps) + 0.02);
                watchProgress(speedMps, power * maxMps);
                return new Command(power, 0, 1, 0, along, Mode.ALIGNING);
            }
        }
        // Turning round: shut the throttle, put the brake on, and wait for the wheels to stop before
        // the reverser moves. A shaft asked to change sign under load is a slip in the model and a
        // burnt motor in the world.
        if (speedMps > STANDSTILL) {
            return new Command(0, brakeTo(1), 0, 0, along, Mode.ALIGNING);
        }
        swapping = false;
        driveSign = -1;
        probeX = x;
        probeZ = z;
        probeFrom = along;
        progressAt = along;
        stallTicks = 0;
        speedCmd = 0;
        mode = Mode.RUNNING;
        return new Command(0, brakeTo(0), -1, 0, along, Mode.RUNNING);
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
        double cruise = Math.min(CRUISE, maxMps);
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
            next = Math.max(goal, next - DECEL * DT);
        }
        speedCmd = next;
        mode = speedCmd > 0.2 && remain < speedCmd * speedCmd / (2 * DECEL) + 2 ? Mode.BRAKING
                : Mode.RUNNING;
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
        if (limit - STOP_MARGIN <= STOP_REACH && speedMps <= STANDSTILL && target <= STANDSTILL) {
            mode = Mode.HELD;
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
