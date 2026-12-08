package com.echorbit.railwayengineering.logic;

/**
 * One thing the console can be asked to do, as a number on the wire.
 *
 * <p><b>One payload, many controls.</b> Every control on this block is the same request: "this part
 * of this console, to this value". Giving each control its own packet would mean a protocol version
 * for every switch, so the identifier travels as a side band and the value as a float - and adding a
 * control later costs an enum constant rather than a packet.
 *
 * <p><b>The ids are the protocol.</b> They are explicit rather than {@code ordinal()} because a
 * reordering of this file must not silently reinterpret a client's click as a different control.
 */
public enum CabControl {

    /** Move the throttle by {@code value} clicks of {@link DriveControls#POWER_STEP}. */
    POWER_STEP(0),
    /** Put the throttle at {@code value}, 0..1. Used by a click in the slot. */
    POWER_SET(1),
    /** Move the brake by {@code value} clicks of {@link DriveControls#BRAKE_STEP}. */
    BRAKE_STEP(2),
    /** Put the brake at {@code value}, 0..1. */
    BRAKE_SET(3),
    /** Put the reverser at {@code value}: -1, 0 or +1. */
    REVERSER_SET(4),
    /** Turn switch {@code index} over. */
    SWITCH_TOGGLE(5),
    /** Reserved: was "walk a switch to its next function". The functions are gone. */
    UNUSED_FUNCTION(6),
    /** The key: take the consist. */
    KEY(7),
    /** The red button: throttle to zero, reverser to the middle. */
    ESTOP(8),
    /** Throttle mode: 1 for nine detents, 0 for continuously variable. */
    MODE_SET(9),
    /** The throttle's far end, in metres per second. */
    MAX_SPEED_SET(10),
    /** Whether the key is authenticated against a registered driver. */
    AUTH_SET(11),
    /** Register the acting player as this console's driver. */
    BIND_KEY(12),
    /** Forget the registered driver. */
    CLEAR_KEY(13),
    /** Rename this locomotive; the name travels in the payload's text field. */
    CAB_NAME(14),
    /**
     * Reserved: was "rename the train".
     *
     * <p>Moved to the automatic unit, which is the block whose job is the consist: a train has two
     * consoles and one name, so whichever console a player happened to be standing at was the wrong
     * place to set it. The id stays so that the numbers below do not shift.
     */
    UNUSED_TRAIN_NAME(15),
    /** Rename switch {@code index}. */
    SWITCH_NAME(16),
    /**
     * Reserved: was "name the AFN channel of switch {@code index}".
     *
     * <p>Retired with the channel name. AFN addresses a cap by the frequency boards in its two
     * wells, so there is no name left to set; the id stays so that the numbers below do not shift.
     */
    UNUSED_CHANNEL(17),
    /**
     * Open switch {@code index}'s settings page. Handled by the menu, not by the block: which page a
     * panel is showing is per-player and per-panel, so it is never written into the console.
     */
    SWITCH_OPEN(18),
    /**
     * Stamp one of switch {@code index}'s two addresses (the slot is {@code value}) with whatever
     * the player is holding. The item is read on the server and is not consumed.
     */
    SWITCH_STAMP(19),
    /** Let switch {@code index} reach the whole level: {@code value} 1 means yes, 0 means no. */
    SWITCH_RANGE(20),
    /**
     * Whether the rating follows the driveline: {@code value} 1 means automatic, 0 means the number
     * on the plate stands.
     *
     * <p>Automatic means {@link DriveControls#theoreticalMaxMps()}, computed on the server and
     * written to every desk of the consist like any other shared rating. Dragging the slider turns
     * it off, because a hand on the slider is a driver saying what the plate should read.
     */
    MAX_SPEED_AUTO(21),
    /**
     * Press engine key {@code index}: 0 run, 1 idle, 2 stop.
     *
     * <p>One control with three positions rather than three controls, because the keys share one
     * address: what the console has to do is latch one and release the others, and that cannot be
     * expressed as "set switch 7 on".
     */
    ENGINE_KEY(22);

    private final int id;

    CabControl(int id) {
        this.id = id;
    }

    public int id() {
        return id;
    }

    public static CabControl byId(int id) {
        for (CabControl value : values()) {
            if (value.id == id) {
                return value;
            }
        }
        return null;
    }
}
