package com.echorbit.railwayengineering.logic;

import java.util.List;
import net.minecraft.core.Direction;

/**
 * Where the console's controls are, in model units, and how a click on the block maps onto them.
 *
 * <p><b>One description, three readers.</b> The block's hit test, the renderer that draws the moving
 * parts, and the model generator all need to agree about where the throttle slot ends and where a
 * lever pivots. Writing the numbers three times is how a control ends up a unit away from the thing
 * that draws it, which reads as "clicking the lever does nothing". The numbers live here, the
 * generator repeats them (it is Python and cannot import Java), and the preflight checks the two
 * against each other by name.
 *
 * <p><b>Model space.</b> Units are sixteenths, 0..16 on each axis, in the orientation the model is
 * authored in: {@code facing=north}, driver standing at low {@code z}, instrument panel at high
 * {@code z}. A click arrives in block space, so it is rotated back by the block's facing before any
 * of this is used - see {@link #toModelX}/{@link #toModelZ}.
 *
 * <p><b>Why all three handles are levers.</b> A continuously variable reference wants travel the hand can
 * measure, and a lever's position <i>is</i> the setting. All three are read from the angle of the
 * handle and set by pushing the handle rather than by clicking a height on it: a grip is a box, and
 * its top face sits a unit above its side face, so a click height reads two different values from
 * one lever position.
 */
public final class CabPanel {

    /** How many auxiliary switch caps the desk carries. */
    public static final int SWITCHES = 6;

    // ---------------------------------------------------------------- chassis
    public static final float DESK_TOP = 8.2f;
    /** Where the instrument panel starts. */
    public static final float PANEL_FACE = 12.8f;
    /**
     * The top of the black base: anything a click lands below this is the settings entry.
     *
     * <p>Just above the underside of the desk overhang (7.4), so the lip of the desk counts as
     * furniture rather than as base: it is grey, it is edge-on to the driver's hands, and a click
     * there is far more likely to be a miss than a request for the panel.
     */
    public static final float BASE_TOP = 7.45f;

    // ---------------------------------------------------------------- reverser
    //
    // It stands a hand's width from the throttle, not a finger's: the two handles of a driver's
    // controller are worked by one hand, and a hand closing on the throttle was catching the
    // reverser beside it. Moving the pivot out puts the two a block and a half apart, which is the
    // spacing of the desks this follows.
    public static final float REVERSER_X = 2.4f;
    public static final float REVERSER_Y = 8.6f;
    public static final float REVERSER_Z = 4.5f;
    /** Handle angle at the two extreme positions, degrees about the model's x axis. */
    public static final float REVERSER_SWING = 25f;

    // ---------------------------------------------------------------- brake
    public static final float BRAKE_X = 12.5f;
    public static final float BRAKE_Y = 8.6f;
    public static final float BRAKE_Z = 4.5f;
    /** Released and full service, degrees about the model's x axis. */
    public static final float BRAKE_RELEASED = -18f;
    public static final float BRAKE_APPLIED = 52f;

    // ---------------------------------------------------------------- throttle
    //
    // A lever, not a slide. The first version put the throttle in a slot on the desk, and a slot is
    // the wrong control for it: it has no handle to rest a hand on, it cannot be found by touch,
    // and its position is read from a knob lying flat - which at arm's length is a knob seen edge
    // on. A power lever is what a driving desk has, and it works the same way there: the handle's
    // own position is the setting, pushed forward for more and pulled back for less.
    //
    // The travel is 68 degrees, from laid-back to pushed-forward. Forty-six forward is as far as a
    // hand can reach over a desk without the elbow leaving the armrest, and twenty-two back keeps
    // the grip over the quadrant.
    //
    // It stands beside the reverser, not in the middle: on a real desk the two handles of the
    // driver's controller are one group, and the brake valve is the other hand.
    public static final float THROTTLE_X = 5.6f;
    public static final float THROTTLE_Y = 8.6f;
    public static final float THROTTLE_Z = 4.9f;
    /** Handle angle at no power, degrees about the model's x axis. Negative tips toward the driver. */
    public static final float THROTTLE_IDLE = -22f;
    /** Handle angle at full power. */
    public static final float THROTTLE_FULL = 46f;

    /** The quadrant the lever stands in: a plate with two cheeks it swings between. */
    public static final float QUADRANT_X0 = 4.7f;
    public static final float QUADRANT_X1 = 6.5f;
    public static final float QUADRANT_Z0 = 3.4f;
    public static final float QUADRANT_Z1 = 6.6f;

    // ---------------------------------------------------------------- key / e-stop
    public static final float KEY_X0 = 2.0f;
    public static final float KEY_X1 = 3.2f;
    public static final float KEY_Y0 = 8.45f;
    public static final float KEY_Y1 = 9.15f;
    public static final float KEY_Z0 = 12.35f;
    public static final float KEY_Z1 = 12.75f;

    public static final float ESTOP_X0 = 13.0f;
    public static final float ESTOP_X1 = 14.4f;
    public static final float ESTOP_Y0 = 8.35f;
    public static final float ESTOP_Y1 = 9.0f;
    public static final float ESTOP_Z0 = 11.8f;
    public static final float ESTOP_Z1 = 12.75f;

    /**
     * Switch caps: two ranks of three, on the flat in front of the driver.
     *
     * <p><b>Why they are ahead of the levers and not between them.</b> The middle of the desk is
     * still behind the levers: a driver reading the caps from where he stands looks over three
     * grips to see them, and the ranks nearest the panel sit in the swing of a lever. Ahead of the
     * levers there is nothing between the driver and the caps at all, which is where the switch
     * panel of a real cab is - the flat his hands rest on, not the strip under the windscreen.
     */
    public static final float SWITCH_Y0 = 8.2f;
    public static final float SWITCH_Y1 = 8.85f;
    /** Cap x, the near rank first and the far rank second. */
    public static final float[] SWITCH_X = {7.6f, 8.9f, 10.2f, 7.6f, 8.9f, 10.2f};
    /** Cap near edge z. The two ranks are a rank and a half apart, as a toggle panel is laid out. */
    public static final float[] SWITCH_Z = {2.9f, 2.9f, 2.9f, 4.4f, 4.4f, 4.4f};
    /** Depth of one cap along z, and its width and height, in model units. */
    public static final float SWITCH_DEPTH = 1.0f;
    public static final float SWITCH_W = 1.0f;

    // ---------------------------------------------------------------- engine keys
    //
    // Three keys for the locomotive's diesel, sharing one address between them: run, idle, stop.
    //
    // Why keys rather than another rank of switches. The engine answers redstone the other way
    // round from everything else on this desk - a signal of 15 shuts it down and no signal at all is
    // full power - so "switched on" and "engine running" are opposites, and a row of caps labelled
    // the same way as the six above them would be read wrong every time. A rank of push buttons
    // with one lamp apiece says "pick one of three", which is what the control is.
    //
    // Why they sit in front of the switch ranks. The keys are worked every time the engine is
    // started or stopped, and those are the two moments a hand is on the desk already. The rank is
    // closest to the driver, on the flat his hands rest on.

    /** How many engine keys the desk carries. */
    public static final int ENGINE_KEYS = 3;

    /**
     * The index space of the settings panel: the six caps, then the engine group at
     * {@link #ENGINE_CAP}.
     *
     * <p>The engine group is one more "cap" as far as the panel is concerned - it has a name, two
     * addresses and a reach, exactly as a cap does - so the page, the wells and the stamping code
     * are shared rather than written twice.
     */
    public static final int CAPS = SWITCHES + 1;
    /** The engine group's index in the panel's cap space. Not a cap on the model. */
    public static final int ENGINE_CAP = SWITCHES;

    /**
     * How many caps this console's settings panel has.
     *
     * <p>The plain console has the six and no engine group: there is no engine address to give a
     * name, a channel and a reach to, and a page for a group that does not exist on the desk would
     * be the panel inventing a control. Every list, saturation test and page in the panel is sized
     * from this, so one console has six rows and the other seven.
     */
    public static int caps(boolean engineKeys) {
        return engineKeys ? CAPS : SWITCHES;
    }

    public static final float ENGINE_Y0 = 8.2f;
    public static final float ENGINE_Y1 = 8.85f;
    /** Key x, left to right: run, idle, stop. */
    public static final float[] ENGINE_X = {7.6f, 8.9f, 10.2f};
    /** Key near edge z: the rank nearest the driver, ahead of the two switch ranks. */
    public static final float ENGINE_Z = 1.55f;
    public static final float ENGINE_DEPTH = 1.0f;
    public static final float ENGINE_W = 1.0f;

    /** Which key is which, in the order they stand. */
    public static final int ENGINE_RUN = 0;
    public static final int ENGINE_IDLE = 1;
    public static final int ENGINE_STOP = 2;

    /**
     * The strength each key puts on the shared address.
     *
     * <p><b>The engine's curve is inverted, and this table is where that is written down.</b> A
     * diesel in Create Diesel Generators reads its redstone as a throttle cut: {@code throttle =
     * (15 - strength) / 15}, so 15 is a stopped engine, 0 is full power, and anything between is a
     * fraction of it. Idle is therefore 14 - the smallest strength that still burns fuel - and not
     * the 1 or 2 a player would guess from "a little bit of signal".
     *
     * <p>Zero rather than "no signal" for run: a link that has never transmitted reads as 0 at the
     * receiver, which is exactly full power, so the cab and the engine agree from the first tick.
     */
    public static final int[] ENGINE_LEVEL = {0, 14, 15};

    // ---------------------------------------------------------------- instruments
    //
    // A console without instruments is a set of handles with no answer: the driver pulls, and has
    // to look at a screen or a tooltip to find out what happened. The three readouts here are the
    // ones every driving desk carries, and the ones the models this follows carry too - an analog
    // speedometer, a digital speed repeater, and a brake gauge - plus a load bar and three telltales.
    //
    // Scale and travel are stated once, because the needle and the printed face have to agree: a
    // dial whose ticks are painted at one sweep and a needle that swings through another reads as
    // broken at exactly the moment the driver is looking at it.

    // The numbers below are read off the model, not chosen: a bezel runs y 9.3 .. 12.6 centered on
    // 10.95, and the screen is the inset face at y 9.1 .. 12.6 between x 6.0 and 10.0. Every readout
    // is placed inside the face it belongs to, because a needle whose hub sits at the bezel's top
    // edge swings out of the dial and a three-digit reading printed above the glass is a number
    // with nothing under it. Change the model here and these move with it.

    /** The speedometer's centre, in model units, on the bezel at the driver's right. */
    public static final float DIAL_L_X = 3.5f;
    /** The brake gauge's centre, on the bezel at his left. */
    public static final float DIAL_R_X = 12.5f;
    public static final float DIAL_Y = 10.95f;
    /** The bezel's north face is at z 12.45; the needle rides a hair in front of it. */
    public static final float DIAL_Z = 12.43f;
    /** Needle length from the hub, and how far either side of straight up it may swing. */
    public static final float NEEDLE_R = 1.3f;
    public static final float NEEDLE_SWEEP = 120f;
    /** Full deflection of the speedometer: the largest rating a console can be given, m/s. */
    public static final float SPEED_FULL_MPS = 120f;

    /** The digital readout, on the screen's north face (z 12.5). */
    public static final float SCREEN_Z = 12.47f;
    public static final float DIGIT_W = 0.86f;
    public static final float DIGIT_H = 1.65f;
    public static final float DIGIT_T = 0.16f;
    public static final float DIGIT_PITCH = 1.06f;
    public static final float DIGIT_X0 = 6.51f;
    public static final float DIGIT_Y0 = 10.45f;

    /** The load bar under the readout: ten segments, filling with the throttle. */
    public static final float BAR_X0 = 6.55f;
    public static final float BAR_Y0 = 9.45f;
    public static final float BAR_W = 2.9f;
    public static final float BAR_H = 0.42f;
    public static final int BAR_SEGMENTS = 10;

    /**
     * Telltales on the panel strip: lead engine, brake applied, traction demanded.
     *
     * <p>Under the screen rather than across it. They used to sit at y 9.5 on the panel's own face,
     * which put two of the three behind the glass once the screen grew to y 9.1 - lit windows that
     * could not be seen at all. The strip below the screen is free between the key and the e-stop,
     * and a lamp that is missed by nobody is worth more there than a lamp in a smarter place.
     */
    public static final float TELL_Y0 = 8.52f;
    public static final float TELL_Y1 = 8.94f;
    public static final float TELL_Z = 12.78f;
    public static final float TELL_W = 0.85f;
    public static final float[] TELL_X = {6.2f, 7.4f, 8.6f};

    /** Slack on a control's box, in model units, so an edge-on click still counts as a hit. */
    private static final double EPS = 0.02;

    /**
     * Where the needle points for a fraction of full scale.
     *
     * <p><b>A dial reads clockwise.</b> Zero sits at the low end on the driver's left - seven or
     * eight o'clock - and the sweep climbs over the top to the right, ending at four or five
     * o'clock, where the printed face carries its red mark. The first version ran the sweep the
     * other way and every reading came out mirrored: a needle at full scale pointed at the empty
     * left of the face, and a standing locomotive looked like it was at maximum.
     *
     * <p>The sign is set against the printed face rather than against the maths. Angles turn about
     * the model's {@code z} axis, and on the face as the driver sees it a positive angle turns
     * anticlockwise - hence the negative end at zero.
     */
    public static float needleAngle(double fraction) {
        float f = (float) Math.max(0.0, Math.min(1.0, fraction));
        return 2f * NEEDLE_SWEEP * f - NEEDLE_SWEEP;
    }

    /**
     * One control's volume, in model units.
     *
     * <p>These boxes are <b>the block's collision shape as well as the click test</b>. That is the
     * whole trick, and it is worth stating plainly: a control that is not part of the collision
     * volume is a control the ray passes straight through. It then lands on the desk behind the
     * handle, and how far behind depends on how high the handle stands and how far away the player
     * is standing - aiming at a lever grip could put the landing point five units back, which read
     * as "clicking the lever opens the settings panel". Measuring the landing point and reaching
     * backwards by a fixed amount is a guess that is right for flat switch caps and wrong for
     * anything taller.
     *
     * <p>So the controls are solid. The ray stops on the surface of the handle the player aimed at,
     * the hit point is inside that handle's own box by construction, and the outline of the block
     * is the outline of the model - which is what a player expects when he looks at it.
     */
    public record Volume(Part part, int index,
                         float x0, float y0, float z0, float x1, float y1, float z1) {
    }

    /** The parts of the console a click can land on. */
    public enum Part {
        /** The black base: the one part that opens the settings panel. */
        BASE,
        /** Everything else: the desk surface, the panel, the hood. Says nothing, does nothing. */
        MASS,
        REVERSER,
        THROTTLE,
        BRAKE,
        KEY,
        ESTOP,
        SWITCH,
        /** One of the three engine keys, {@code index} telling which. */
        BUTTON
    }

    /** What a click landed on: a part, and which cap when the part is {@link Part#SWITCH}. */
    public record Hit(Part part, int index) {
        /** Nothing workable: the block itself, at no particular cap. */
        public static final Hit NONE = new Hit(Part.MASS, -1);
    }

    /**
     * The controls, ordered from the ones that stand proudest to the ones that lie flattest.
     *
     * <p>The order only matters for the click test on the off-chance that two volumes touch: a
     * lever's box overlaps the cap behind it, and the lever is what the player sees under the
     * cursor.
     */
    public static final List<Volume> VOLUMES = List.of(
            // Reverser: the handle swings through 25 degrees, so its box is the swept volume -
            // the travel of the grip at the far end, not just the arm at the pivot.
            new Volume(Part.REVERSER, -1,
                    REVERSER_X - 0.85f, 8.55f, 2.5f, REVERSER_X + 0.85f, 11.75f, 6.6f),
            // Brake: the same lever, red band and all, swept through its full 70 degrees.
            new Volume(Part.BRAKE, -1,
                    BRAKE_X - 0.85f, 8.55f, 2.5f, BRAKE_X + 0.85f, 11.75f, 7.7f),
            // Throttle: the quadrant and the lever's whole sweep, so a click anywhere along the
            // travel - on the plate, on the arm, on the grip - sets the handle there.
            new Volume(Part.THROTTLE, -1,
                    QUADRANT_X0, 8.55f, 2.9f, QUADRANT_X1, 11.75f, 7.9f),
            new Volume(Part.KEY, -1, KEY_X0, KEY_Y0, KEY_Z0, KEY_X1, KEY_Y1, PANEL_FACE),
            new Volume(Part.ESTOP, -1, ESTOP_X0, ESTOP_Y0, ESTOP_Z0, ESTOP_X1, ESTOP_Y1,
                    PANEL_FACE),
            new Volume(Part.SWITCH, 0, SWITCH_X[0], SWITCH_Y0, SWITCH_Z[0],
                    SWITCH_X[0] + SWITCH_W, SWITCH_Y1, SWITCH_Z[0] + SWITCH_DEPTH),
            new Volume(Part.SWITCH, 1, SWITCH_X[1], SWITCH_Y0, SWITCH_Z[1],
                    SWITCH_X[1] + SWITCH_W, SWITCH_Y1, SWITCH_Z[1] + SWITCH_DEPTH),
            new Volume(Part.SWITCH, 2, SWITCH_X[2], SWITCH_Y0, SWITCH_Z[2],
                    SWITCH_X[2] + SWITCH_W, SWITCH_Y1, SWITCH_Z[2] + SWITCH_DEPTH),
            new Volume(Part.SWITCH, 3, SWITCH_X[3], SWITCH_Y0, SWITCH_Z[3],
                    SWITCH_X[3] + SWITCH_W, SWITCH_Y1, SWITCH_Z[3] + SWITCH_DEPTH),
            new Volume(Part.SWITCH, 4, SWITCH_X[4], SWITCH_Y0, SWITCH_Z[4],
                    SWITCH_X[4] + SWITCH_W, SWITCH_Y1, SWITCH_Z[4] + SWITCH_DEPTH),
            new Volume(Part.SWITCH, 5, SWITCH_X[5], SWITCH_Y0, SWITCH_Z[5],
                    SWITCH_X[5] + SWITCH_W, SWITCH_Y1, SWITCH_Z[5] + SWITCH_DEPTH),
            // The engine keys stand ahead of the switch ranks, nearest the driver. Their boxes are
            // listed last for the same reason the caps are: nothing tall overlaps them, and a miss
            // that lands between two keys should reach the desk and say nothing.
            //
            // A console without a diesel leaves this rank out; see {@link #VOLUMES_NO_KEYS}.
            new Volume(Part.BUTTON, 0, ENGINE_X[0], ENGINE_Y0, ENGINE_Z,
                    ENGINE_X[0] + ENGINE_W, ENGINE_Y1, ENGINE_Z + ENGINE_DEPTH),
            new Volume(Part.BUTTON, 1, ENGINE_X[1], ENGINE_Y0, ENGINE_Z,
                    ENGINE_X[1] + ENGINE_W, ENGINE_Y1, ENGINE_Z + ENGINE_DEPTH),
            new Volume(Part.BUTTON, 2, ENGINE_X[2], ENGINE_Y0, ENGINE_Z,
                    ENGINE_X[2] + ENGINE_W, ENGINE_Y1, ENGINE_Z + ENGINE_DEPTH));

    /**
     * The same controls, less the engine keys.
     *
     * <p><b>A control that is not on the model must not be clickable.</b> The plain console has the
     * flat where the key rank stands on the diesel one, so a box left here would be a control the
     * player can see nothing of: aiming at the empty desk in front of the switches would press a
     * key, and the only clue would be the engine it is not wired to.
     *
     * <p>Filtered rather than written out a second time, so the two lists cannot drift: the handles,
     * the caps and the panel fittings are stated once.
     */
    public static final List<Volume> VOLUMES_NO_KEYS = VOLUMES.stream()
            .filter(volume -> volume.part() != Part.BUTTON)
            .toList();

    /** The controls a console has, by whether it carries the diesel's three keys. */
    public static List<Volume> volumes(boolean engineKeys) {
        return engineKeys ? VOLUMES : VOLUMES_NO_KEYS;
    }

    /**
     * A click in block space, turned back into model space.
     *
     * <p>The model is authored facing north and the block is rotated to its own facing, so the
     * inverse of that rotation is what turns a hit into the numbers above. The cosines and sines are
     * rounded before use: at 90, 180 and 270 degrees they are 0 and +-1 to within floating point
     * noise, and a click that lands a hair inside the desk would otherwise miss a cap by 1e-16.
     */
    public static float toModelX(Direction facing, double x, double z) {
        double dx = x - 0.5;
        double dz = z - 0.5;
        double angle = Math.toRadians(switch (facing) {
            case EAST -> 90.0;
            case SOUTH -> 180.0;
            case WEST -> 270.0;
            default -> 0.0;
        });
        double cos = Math.round(Math.cos(angle));
        double sin = Math.round(Math.sin(angle));
        return (float) ((dx * cos + dz * sin + 0.5) * 16.0);
    }

    /** The {@code z} half of {@link #toModelX}. */
    public static float toModelZ(Direction facing, double x, double z) {
        double dx = x - 0.5;
        double dz = z - 0.5;
        double angle = Math.toRadians(switch (facing) {
            case EAST -> 90.0;
            case SOUTH -> 180.0;
            case WEST -> 270.0;
            default -> 0.0;
        });
        double cos = Math.round(Math.cos(angle));
        double sin = Math.round(Math.sin(angle));
        return (float) ((-dx * sin + dz * cos + 0.5) * 16.0);
    }

    /**
     * What a click at this point of the model hit.
     *
     * <p>Boxes are tried in the volumes' order, so a lever wins over the cap it overlaps. Anything
     * that misses every box falls to the base or to the mass depending on its height, which is what
     * makes the black underside the settings entry and everything above it inert.
     */
    public static Hit hit(double x, double y, double z, boolean engineKeys) {
        for (Volume volume : volumes(engineKeys)) {
            if (inside(x, y, z,
                    volume.x0() - EPS, volume.y0() - EPS, volume.z0() - EPS,
                    volume.x1() + EPS, volume.y1() + EPS, volume.z1() + EPS)) {
                return new Hit(volume.part(), volume.index());
            }
        }
        return new Hit(y <= BASE_TOP ? Part.BASE : Part.MASS, -1);
    }

    private static boolean inside(double x, double y, double z,
                                  double x0, double y0, double z0,
                                  double x1, double y1, double z1) {
        return x >= x0 && x <= x1 && y >= y0 && y <= y1 && z >= z0 && z <= z1;
    }

    /**
     * Throttle setting from a click on the lever, 0..1.
     *
     * <p>The angle is measured from the pivot to the click, not from the click's height: the grip is
     * a box, and its top face sits a unit above its side face, so a height reads two different
     * settings from one lever position. {@code dy} is floored so a click level with the pivot does
     * not put the reading on the far side of the quadrant.
     */
    public static double powerAt(float y, float z) {
        double dy = Math.max(y - THROTTLE_Y, 0.75);
        return DriveControls.clamp01(
                (Math.toDegrees(Math.atan2(z - THROTTLE_Z, dy)) - THROTTLE_IDLE)
                        / (THROTTLE_FULL - THROTTLE_IDLE));
    }

    /** The reverse: where the throttle handle stands for a setting, in degrees. */
    public static float throttleAngle(double power) {
        return (float) (THROTTLE_IDLE
                + DriveControls.clamp01(power) * (THROTTLE_FULL - THROTTLE_IDLE));
    }

    /** Brake setting from a click on the brake handle, 0..1. Same angle rule as the throttle. */
    public static double brakeAt(float y, float z) {
        double dy = Math.max(y - BRAKE_Y, 0.75);
        return DriveControls.clamp01(
                (Math.toDegrees(Math.atan2(z - BRAKE_Z, dy)) - BRAKE_RELEASED)
                        / (BRAKE_APPLIED - BRAKE_RELEASED));
    }

    /** Where the reverser handle stands for a notch: -1 back, 0 centre, +1 forward. */
    public static float reverserAngle(int notch) {
        return Integer.signum(notch) * REVERSER_SWING;
    }

    /** Where the brake handle stands for a setting, in degrees. */
    public static float brakeAngle(double brake) {
        double clamped = DriveControls.clamp01(brake);
        return (float) (BRAKE_RELEASED + clamped * (BRAKE_APPLIED - BRAKE_RELEASED));
    }

    private CabPanel() {
    }
}
