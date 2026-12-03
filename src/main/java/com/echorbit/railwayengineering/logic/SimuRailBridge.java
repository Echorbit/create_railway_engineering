package com.echorbit.railwayengineering.logic;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import net.neoforged.fml.ModList;

/**
 * SimuRail bridge. Everything goes through reflection so the whole mod still loads and blocks still
 * render when that mod is absent.
 *
 * <p>The methods used live on {@code PhysicsBogeyBlockEntity} and mean "remote controller override":
 * this is exactly the channel SimuRail's handheld remote controller uses, so the braking ends up in
 * its normal force resolution and does not bypass the wheel-rail friction model.
 *
 * <p>Three hard constraints, all checked against the 0.1.4 implementation — re-read it before
 * changing anything:
 * <ul>
 *   <li>The override is timestamped and dropped once {@code now - timestamp > 2}, so it <b>must be
 *       refreshed every tick</b>; refreshing every other tick lands exactly on the boundary.</li>
 *   <li>The brake override is {@code (value/15)²} and the strength override is {@code value/15}, and
 *       the two are multiplied in {@code getBrakeStrength() * getStressMultiplier()} — setting the
 *       same value on both is a cube, and a level of 3 leaves 0.8%, i.e. no braking at all. So
 *       strength is always set to 15 (full multiplier) and only brake is modulated.</li>
 *   <li>{@code getMovementSpeed()} gives the real linear speed (blocks per tick) directly, with no
 *       need to estimate it from block displacement.</li>
 * </ul>
 */
public final class SimuRailBridge {
    private static final String BOGEY_CLASS =
            "com.crystaelix.simurail.content.bogey.PhysicsBogeyBlockEntity";
    private static final String SWITCH_BE_CLASS =
            "com.crystaelix.simurail.content.track_switch.TrackSwitchBlockEntity";
    private static final String SWITCH_STATE_CLASS =
            "com.crystaelix.simurail.content.track_switch.TrackSwitchState";

    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    private static boolean resolved;
    private static Method setBrake;
    private static Method setStrength;
    private static Method removeController;
    private static Method movementSpeed;
    /** Why reflection failed. Early versions swallowed the exception, leaving no way to explain a retarder that does not slow anything down. */
    private static String lastError = "";
    private static String lastCallError = "";

    private static boolean switchResolved;
    private static Class<?> switchStateClass;
    private static Method readSwitch;
    private static Method writeSwitch;
    private static Method hasLeftExit;
    private static Method hasRightExit;

    private SimuRailBridge() {
    }

    public static boolean present() {
        return ModList.get().isLoaded("simurail");
    }

    private static synchronized void resolve() {
        if (resolved) {
            return;
        }
        resolved = true;
        if (!present()) {
            return;
        }
        try {
            Class<?> c = Class.forName(BOGEY_CLASS);
            setBrake = c.getMethod("setRemoteBrakeOverride", net.minecraft.core.BlockPos.class, int.class);
            setStrength = c.getMethod("setRemoteStrengthOverride", net.minecraft.core.BlockPos.class, int.class);
            removeController = c.getMethod("removeRemoteController", net.minecraft.core.BlockPos.class);
            movementSpeed = c.getMethod("getMovementSpeed");
            lastError = "";
            LOGGER.info("[create_railway_engineering] SimuRail brake override bound: {}", BOGEY_CLASS);
        } catch (Throwable t) {
            setBrake = null;
            setStrength = null;
            removeController = null;
            movementSpeed = null;
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
            LOGGER.warn("[create_railway_engineering] SimuRail brake override methods not found, retarders will only change state and never actually slow anything: {}",
                    lastError);
        }
    }

    /** Link state. The wording lives in the language files; only the verdict is given here. */
    public enum Link {
        /** SimuRail is not installed, devices are decoration only. */
        ABSENT,
        /** SimuRail is installed but the braking methods were not found (version mismatch). */
        UNBOUND,
        /** The methods were found but invoking them threw. */
        FAULTED,
        /** The brake override is usable. */
        READY
    }

    public static Link link() {
        resolve();
        if (!present()) {
            return Link.ABSENT;
        }
        if (setBrake == null) {
            return Link.UNBOUND;
        }
        return lastCallError.isEmpty() ? Link.READY : Link.FAULTED;
    }

    /** The reason when not {@link Link#READY}; an empty string when usable. */
    public static String linkDetail() {
        resolve();
        return setBrake == null ? lastError : lastCallError;
    }

    /** Whether reflection is actually wired up (when false every brake call is a no-op). */
    public static boolean brakeReady() {
        resolve();
        return setBrake != null;
    }

    /**
     * Apply a brake override of 1..15. SimuRail squares the normalised strength, so a level of 3 here
     * is only 4%. The strength override is pinned to 15 (full multiplier), otherwise the two levels
     * multiply into a cube and low steps brake nothing.
     */
    public static void brake(Object bogeyEntity, net.minecraft.core.BlockPos controller, int strength) {
        resolve();
        if (setBrake == null || bogeyEntity == null) {
            return;
        }
        int value = Math.max(1, Math.min(15, strength));
        try {
            setBrake.invoke(bogeyEntity, controller, value);
            if (setStrength != null) {
                setStrength.invoke(bogeyEntity, controller, 15);
            }
            lastCallError = "";
        } catch (Throwable t) {
            // A mod version change degrades to "display only, no braking", but keep the reason for probe
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    /**
     * The bogey's real linear speed in blocks per tick (already converted from Sable's blocks per
     * second); {@link Double#NaN} when unreadable.
     *
     * <p>Mind the unit: Sable's physics pipeline integrates per second (SimuRail's config defaults
     * {@code trackCheckTime} to 0.1 in seconds, and {@code timeStep} is decremented in seconds), so
     * {@code getMovementSpeed()} gives blocks per second. This mod uses blocks per tick internally,
     * hence the division by 20 — miss it and every threshold is off by 20x, which means "any train on
     * the rails gets pinned to a stop".
     */
    public static double speedBpt(Object bogeyEntity) {
        double raw = speedRaw(bogeyEntity);
        return Double.isNaN(raw) ? raw : raw / 20.0;
    }

    /**
     * The raw {@code getMovementSpeed()} value, <b>without any unit conversion</b>.
     *
     * <p>This entry point exists because "blocks per second or per tick" cannot be assumed: get it
     * wrong and either the critical speed is never reached (off by 20x, no braking at all) or every
     * train is braked to a stop. {@link RetarderDrive} compares it against world-position sampling to
     * pin the factor down in the field.
     */
    public static double speedRaw(Object bogeyEntity) {
        resolve();
        if (movementSpeed == null || bogeyEntity == null) {
            return Double.NaN;
        }
        try {
            Object v = movementSpeed.invoke(bogeyEntity);
            return v instanceof Number n ? Math.abs(n.doubleValue()) : Double.NaN;
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return Double.NaN;
        }
    }

    // ------------------------------------------------------------ Bogey specs

    /**
     * The static spec of one bogey.
     *
     * <p>Source is SimuRail's {@code PhysicsBogeyOptions.type} (a {@code BogeySubtype}):
     * {@code axleCount()} gives the axle count directly, {@code style()} the style (a localisable
     * displayName) and {@code wheelRadius()} the wheel radius. <b>The axle count defaults to 2</b>
     * and only changes when the style registered an override in {@code BogeyPropertyOverrides}
     * (Create's small/large, Railway's narrow gauge, Create-Bits-Bobs' 1..5 axles are all in that
     * registry), so it must not be guessed from the size.
     *
     * @param styleId     style id (such as {@code create:standard}); the client looks up the display name with it
     * @param axles       axle count
     * @param wheelRadius wheel radius in blocks
     */
    public record BogeyInfo(String styleId, int axles, double wheelRadius) {
        public static final BogeyInfo UNKNOWN = new BogeyInfo("", 0, 0);

        public boolean known() {
            return axles > 0;
        }
    }

    private static boolean infoResolved;
    private static Method getOptions;
    private static Field optionsType;
    private static Method axleCount;
    private static Method wheelRadius;
    private static Method style;
    private static Field styleId;
    /** Specs are static, so they are cached per block entity and collected with it via weak references. */
    private static final java.util.Map<net.minecraft.world.level.block.entity.BlockEntity, BogeyInfo> INFO_CACHE =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private static synchronized void resolveInfo() {
        if (infoResolved) {
            return;
        }
        infoResolved = true;
        if (!present()) {
            return;
        }
        try {
            Class<?> c = Class.forName(BOGEY_CLASS);
            getOptions = c.getMethod("getOptions");
            Class<?> opt = Class.forName("com.crystaelix.simurail.content.bogey.PhysicsBogeyOptions");
            optionsType = opt.getField("type");
            Class<?> subtype = Class.forName("com.crystaelix.simurail.api.bogey.BogeySubtype");
            axleCount = subtype.getMethod("axleCount");
            wheelRadius = subtype.getMethod("wheelRadius");
            style = subtype.getMethod("style");
            Class<?> styleClass = Class.forName("com.simibubi.create.content.trains.bogey.BogeyStyle");
            styleId = styleClass.getField("id");
        } catch (Throwable t) {
            getOptions = null;
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    /** Read one bogey's spec; {@link BogeyInfo#UNKNOWN} when unreadable. */
    public static BogeyInfo bogeyInfo(Object bogeyEntity) {
        if (!(bogeyEntity instanceof net.minecraft.world.level.block.entity.BlockEntity be)) {
            return BogeyInfo.UNKNOWN;
        }
        resolveInfo();
        if (getOptions == null) {
            return BogeyInfo.UNKNOWN;
        }
        BogeyInfo cached = INFO_CACHE.get(be);
        if (cached != null) {
            return cached;
        }
        try {
            Object options = getOptions.invoke(be);
            Object type = optionsType == null || options == null ? null : optionsType.get(options);
            if (type == null) {
                return BogeyInfo.UNKNOWN;
            }
            int axles = ((Number) axleCount.invoke(type)).intValue();
            double radius = 0;
            try {
                radius = ((Number) wheelRadius.invoke(type)).doubleValue();
            } catch (Throwable ignored) {
                // Older versions lack this method; leave the wheel radius unset
            }
            String id = "";
            try {
                Object s = style.invoke(type);
                if (s != null && styleId != null) {
                    Object v = styleId.get(s);
                    id = v == null ? "" : v.toString();
                }
            } catch (Throwable ignored) {
                // An unreadable style does not affect the axle count
            }
            BogeyInfo info = new BogeyInfo(id, axles, radius);
            if (info.known()) {
                INFO_CACHE.put(be, info);
            }
            return info;
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return BogeyInfo.UNKNOWN;
        }
    }

    public static void release(Object bogeyEntity, net.minecraft.core.BlockPos controller) {
        resolve();
        if (removeController == null || bogeyEntity == null) {
            return;
        }
        try {
            removeController.invoke(bogeyEntity, controller);
        } catch (Throwable ignored) {
            // Same as above
        }
    }

    // -------------------------------------------------------------- Switches

    private static synchronized void resolveSwitch() {
        if (switchResolved) {
            return;
        }
        switchResolved = true;
        if (!present()) {
            return;
        }
        try {
            switchStateClass = Class.forName(SWITCH_STATE_CLASS);
            Class<?> be = Class.forName(SWITCH_BE_CLASS);
            readSwitch = be.getMethod("getState");
            writeSwitch = be.getMethod("trySetState", switchStateClass);
            hasLeftExit = be.getMethod("hasLeftExit");
            hasRightExit = be.getMethod("hasRightExit");
        } catch (Throwable t) {
            readSwitch = null;
            writeSwitch = null;
        }
    }

    /** Whether this position holds a SimuRail switch. */
    public static boolean isSwitchAt(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos) {
        if (!present() || pos == null || level == null) {
            return false;
        }
        net.minecraft.world.level.block.entity.BlockEntity be = level.getBlockEntity(pos);
        return be != null && SWITCH_BE_CLASS.equals(be.getClass().getName());
    }

    /**
     * Read the switch's actual position: 0 = straight, 1 = left, 2 = right, -1 = unreadable.
     * The switch "indication" should come from here rather than from our own memory.
     */
    public static int readSwitchState(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos) {
        if (!present() || pos == null || level == null) {
            return -1;
        }
        resolveSwitch();
        if (readSwitch == null) {
            return -1;
        }
        net.minecraft.world.level.block.entity.BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !SWITCH_BE_CLASS.equals(be.getClass().getName())) {
            return -1;
        }
        try {
            Object value = readSwitch.invoke(be);
            if (!(value instanceof Enum<?> state)) {
                return -1;
            }
            return switch (state.name()) {
                case "STRAIGHT" -> 0;
                case "LEFT" -> 1;
                case "RIGHT" -> 2;
                default -> -1;
            };
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Command the switch: with reverse=true, prefer the side that actually has an exit. */
    public static boolean setSwitchState(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos, boolean reverse) {
        if (!present() || pos == null || level == null) {
            return false;
        }
        resolveSwitch();
        if (writeSwitch == null || switchStateClass == null) {
            return false;
        }
        net.minecraft.world.level.block.entity.BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !SWITCH_BE_CLASS.equals(be.getClass().getName())) {
            return false;
        }
        try {
            String want;
            if (!reverse) {
                want = "STRAIGHT";
            } else if (leftExit(be)) {
                want = "LEFT";
            } else {
                want = "RIGHT";
            }
            Object value = enumByName(want);
            if (value == null) {
                return false;
            }
            writeSwitch.invoke(be, value);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean leftExit(Object be) {
        try {
            return hasLeftExit == null || (Boolean) hasLeftExit.invoke(be);
        } catch (Throwable t) {
            return true;
        }
    }

    private static Object enumByName(String name) {
        if (switchStateClass == null) {
            return null;
        }
        for (Object constant : switchStateClass.getEnumConstants()) {
            if (constant instanceof Enum<?> e && e.name().equals(name)) {
                return constant;
            }
        }
        return null;
    }
}
