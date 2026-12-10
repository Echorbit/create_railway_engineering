package com.echorbit.railwayengineering.logic;

import com.echorbit.railwayengineering.logic.rail.Turnouts;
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
    private static Class<?> switchBeClass;
    private static Class<?> switchStateClass;
    private static Method readSwitch;
    private static Method writeSwitch;
    private static Method getTrackSwitch;
    private static Method getCurrentExit;
    private static Field straightExitField;
    private static Field leftExitField;
    private static Field rightExitField;
    /** The same three roads on the edge point, which is the copy Create's graph reads. */
    private static Field pointStraightExit;
    private static Field pointLeftExit;
    private static Field pointRightExit;
    /** The switch's own node pair, on {@code TrackEdgePoint} - inherited, so not a declared field. */
    private static Field edgeLocationField;
    /** The latched road, on the edge point: what the graph asks for a road, and what a write changes. */
    private static Field pointStateField;
    /**
     * Whether the switch takes part in a train's choice of road at all, on the edge point.
     *
     * <p><b>The gate nobody was looking at.</b> {@code TravellingPoint} asks the graph which edge to
     * take, and SimuRail only substitutes a switch's answer after filtering the edge points by
     * {@code isActive()}. {@code updateExits} sets that flag, and it returns early in three cases -
     * no edge found for the node pair, the switch standing away from the middle of that edge, or
     * fewer than two ways leaving the edge's second node - and every one of those leaves the flag
     * false. A switch with the flag false is skipped, the train takes Create's own choice, and
     * nothing anywhere says so: the machine reads its latch back as the road it wrote, the route
     * reports the switch as set for it, and the train leaves the plan at the points. That is the
     * shape of the field report, and this field is what tells it apart from a wrong road.
     */
    private static Method pointActiveMethod;
    /**
     * The flag itself, so that a switch whose roads are still known can be put back in service.
     *
     * <p><b>Clearing the flag is not the same as forgetting the roads.</b> {@code invalidate()} - what
     * Create calls on every edge point whenever the graph is rebuilt - writes {@code active = false}
     * and does not touch the three exits. {@code updateExits} writes {@code active = true} only after
     * all three are resolved, and {@code tick} calls it only while {@code initialized} is false. So a
     * switch that was resolved once and then invalidated keeps three good roads and a cleared flag
     * for ever: the train ignores it, the machine cannot drive it, and the route stops at it. Writing
     * the flag back is what makes it answer again, and costs nothing on the rails.
     */
    private static Field pointActiveField;
    /**
     * Whether the roads have been resolved for the graph as it stands now, on the edge point.
     *
     * <p>{@code setLocation} clears it and {@code tick} resolves the roads when it is clear. Written
     * together with {@link #pointActiveField} after a revival so that a tick cannot resolve them a
     * second time and, if that attempt gives up, clear both the roads and the flag again.
     */
    private static Field pointInitializedField;
    /** {@code updateRot(TrackGraph)}: the switch's drawn orientation, refreshed from the pair. */
    private static Method updateRotMethod;
    /** {@code position}: how far along the edge the switch stands, in blocks; writable. */
    private static Field pointPositionField;
    /** {@code setLocation(Couple, double)}: the one supported way to move an edge point. */
    private static Method locationSetter;
    /** {@code updateExits(TrackGraph)}: rebuilds the three roads from the graph, and the flag. */
    private static Method updateExitsMethod;
    /** {@code TrackNodeLocation.getLocation()}: the exact node position, not its floored corner. */
    private static Method nodeLocation;

    /** SimuRail's RPM-to-speed factor, m/s per RPM; {@link Double#NaN} until read. */
    private static double axleFactor = Double.NaN;
    private static boolean axleFactorResolved;

    private SimuRailBridge() {
    }

    /**
     * Take SimuRail's switches out of road selection, once per session.
     *
     * <p><b>Why this is needed at all.</b> SimuRail wraps the same track-selection call this mod now
     * wraps, and it answers first whenever a switch of its own is <i>active</i> on the edge. Its
     * switches are asked for nothing by this mod any more - no machine writes a road to them, so they
     * sit in whatever road they were left in, and would steer every train in the world onto it. Its
     * own flag for "do not consult switches" is public and read at selection time; raising it once
     * makes its wrapper defer to the game, which is what lets this mod's turnout points decide.
     *
     * <p>Lazy, and silent when SimuRail is absent: this must not turn a soft dependency into a hard
     * one, and a mod that renames its flag must lose the takeover, not the server.
     */
    public static void quietSwitchSteering() {
        if (quieted) {
            return;
        }
        quieted = true;
        try {
            Class<?> type = Class.forName("com.crystaelix.simurail.content.track_switch.TrackSwitchVariables");
            java.lang.reflect.Field flag = type.getField("skipSwitches");
            flag.setBoolean(null, true);
            LOGGER.info("[create_railway_engineering] SimuRail switches no longer steer trains;"
                    + " this mod's turnout points do");
        } catch (Throwable absent) {
            // SimuRail not installed, or its flag moved: nothing to take over.
        }
    }

    /** Whether SimuRail's selection has already been stood down this session. */
    private static boolean quieted;

    /** Whether SimuRail is installed at all. */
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

    // ------------------------------------------------------------ speed factor

    /**
     * How many metres per second of train speed one RPM of shaft speed asks for.
     *
     * <p><b>This is the only speed conversion in the game, and it is a config value.</b>
     * SimuRail's {@code PhysicsBogeyAxle} sets
     * {@code targetSpeed = axleTargetSpeedFactor * bogey.getSpeed()} on every tick, so the shaft
     * speed is a <em>speed command</em> and this factor is the unit it is expressed in. It does not
     * depend on the wheel radius - the radius only scales the visual rotation of the wheel
     * ({@code getWheelAngle}) - so a bigger bogey does not run faster for the same RPM.
     *
     * <p><b>Why read it rather than hard-code 0.25.</b> A pack that tunes the factor changes what
     * every locomotive is worth, and a construction speed derived from the default would then be
     * wrong by the same ratio. Ghost-loading the config class is cheap and happens once.
     *
     * @return metres per second per RPM; 0.25 when SimuRail is absent or the config moved
     */
    public static double axleSpeedFactor() {
        if (axleFactorResolved) {
            return axleFactor;
        }
        axleFactorResolved = true;
        axleFactor = 0.25;
        if (!present()) {
            return axleFactor;
        }
        try {
            Class<?> config = Class.forName("com.crystaelix.simurail.config.SimurailConfig");
            Object server = config.getMethod("server").invoke(null);
            Object physics = server.getClass().getField("physics").get(server);
            Object spec = physics.getClass().getField("axleTargetSpeedFactor").get(physics);
            Object value = spec.getClass().getMethod("get").invoke(spec);
            if (value instanceof Double d && d > 0) {
                axleFactor = d;
            }
        } catch (Throwable t) {
            // A config field that moved, or a pack that renamed the class: the default is still the
            // value SimuRail ships, so the answer stays useful rather than missing.
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
        return axleFactor;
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
            switchBeClass = Class.forName(SWITCH_BE_CLASS);
            switchStateClass = Class.forName(SWITCH_STATE_CLASS);
        } catch (Throwable t) {
            switchBeClass = null;
            switchStateClass = null;
            return;
        }
        // Every lookup is guarded on its own. One missing method used to null the whole set, which
        // took reading and writing with it: a machine would have shown "unreadable" for ever because
        // an unrelated helper such as getCurrentExit had been renamed.
        Class<?> be = switchBeClass;
        readSwitch = methodOrNull(be, "getState");
        writeSwitch = switchStateClass == null ? null : methodOrNull(be, "trySetState", switchStateClass);
        // The switch's own edge point, which is where its chosen exit is recorded. Reached
        // through the block entity rather than the graph because the machine stands next to the
        // block and asks about that block, not about a point id it would have to keep in step.
        getTrackSwitch = methodOrNull(be, "getTrackSwitch");
        // The three roads' own far ends. Read as fields rather than through the public helpers:
        // hasLeftExit() says a road was laid, not where it goes, and a route that has to be locked
        // needs the direction. Both names live on the switch block entity in 0.1.4; a version that
        // renames them simply leaves the directions unknown, which is reported by the null return.
        //
        // The edge point's copy is read first. `TrackSwitch` keeps the same three fields and is what
        // Create's graph actually asks for a road, so it is the authority; the block entity's copy is
        // a mirror that is filled on load and on sync, and a mirror that has not been filled yet is
        // three nulls. Falling back to it keeps a version that moves the fields on the block entity
        // working, and reading the point first keeps a stale mirror from deciding a route.
        Class<?> edgePointClass = getTrackSwitch == null ? null : getTrackSwitch.getReturnType();
        pointStraightExit = edgePointClass == null ? null : fieldAnywhere(edgePointClass, "straightExit");
        pointLeftExit = edgePointClass == null ? null : fieldAnywhere(edgePointClass, "leftExit");
        pointRightExit = edgePointClass == null ? null : fieldAnywhere(edgePointClass, "rightExit");
        straightExitField = fieldOrNull(be, "straightExit");
        leftExitField = fieldOrNull(be, "leftExit");
        rightExitField = fieldOrNull(be, "rightExit");
        getCurrentExit = edgePointClass == null
                ? null : methodOrNull(edgePointClass, "getCurrentExit");
        // The rails the switch actually joins. `TrackEdgePoint.edgeLocation` is the pair of nodes
        // Create joined at the turnout, and it is a field of the *edge point* - the block entity
        // holds a `TrackTargetingBehaviour` and has no field of that name at all, so looking for it
        // on the block entity found nothing, `switchRails` answered null for every switch in the
        // world, and every question about a turnout was answered from its box instead of its rails.
        edgeLocationField = edgePointClass == null ? null : fieldAnywhere(edgePointClass, "edgeLocation");
        if (edgeLocationField == null) {
            edgeLocationField = fieldAnywhere(be, "edgeLocation");
        }
        // The road that is actually chosen. `trySetState` writes this field on the edge point and
        // nothing else; the block entity's own `state` is a mirror that `updateSync` refills on its
        // next tick. Reading the mirror therefore answers with the previous road for a tick after a
        // write - which is the whole width of a false "not in position", and it is exactly what the
        // controller asks about half a second apart.
        pointStateField = edgePointClass == null ? null : fieldAnywhere(edgePointClass, "state");
        // The gate on the switch's participation, and the two handles needed to shut or open it.
        // Bound separately from the rest so that a version without them still reads and writes
        // roads - the gate then answers "unknown", which keeps a route from assuming it is open.
        pointActiveMethod = edgePointClass == null ? null : methodOrNull(edgePointClass, "isActive");
        pointActiveField = edgePointClass == null ? null : fieldAnywhere(edgePointClass, "active");
        pointInitializedField = edgePointClass == null
                ? null : fieldAnywhere(edgePointClass, "initialized");
        updateRotMethod = edgePointClass == null
                ? null : methodOrNull(edgePointClass, "updateRot",
                        com.simibubi.create.content.trains.graph.TrackGraph.class);
        pointPositionField = edgePointClass == null
                ? null : fieldAnywhere(edgePointClass, "position");
        locationSetter = edgePointClass == null
                ? null : methodOrNull(edgePointClass, "setLocation",
                        net.createmod.catnip.data.Couple.class, double.class);
        updateExitsMethod = edgePointClass == null
                ? null : methodOrNull(edgePointClass, "updateExits",
                        com.simibubi.create.content.trains.graph.TrackGraph.class);
        nodeLocation = null;
        try {
            nodeLocation = methodOrNull(
                    Class.forName("com.simibubi.create.content.trains.graph.TrackNodeLocation"),
                    "getLocation");
        } catch (Throwable ignored) {
            // Without it the node's floored corner is used, which is a block out at worst.
        }
    }

    /**
     * A field declared anywhere up the hierarchy, made readable, or null when it is not there.
     *
     * <p>{@link #fieldOrNull} only looks at one class, which is right for the exit fields SimuRail
     * declares itself. The node pair is inherited from Create's edge point, and a declared-field
     * lookup never sees it - so a switch would report "no rails" on a version where everything else
     * reads perfectly.
     */
    private static Field fieldAnywhere(Class<?> owner, String name) {
        for (Class<?> c = owner; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                Field field = c.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (Throwable ignored) {
                // keep walking up
            }
        }
        return null;
    }

    private static Method methodOrNull(Class<?> owner, String name, Class<?>... args) {
        try {
            return owner.getMethod(name, args);
        } catch (Throwable t) {
            return null;
        }
    }

    /** A declared field made readable, or null when this version of SimuRail has renamed it. */
    private static Field fieldOrNull(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Whether this position holds a turnout.
     *
     * <p><b>Two kinds answer yes.</b> This mod's own {@link Turnouts} throat - which is what every
     * automatic run uses now, and which needs no SimuRail at all - and a SimuRail switch block, kept
     * so that a world built before this change still binds its machines and so that a player can
     * still point at the block they can see. Everything below is asked in terms of this method, so
     * the rest of the mod does not know which kind it got.
     */
    public static boolean isSwitchAt(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos) {
        if (Turnouts.present(level, pos)) {
            return true;
        }
        if (!present() || pos == null || level == null) {
            return false;
        }
        net.minecraft.world.level.block.entity.BlockEntity be = level.getBlockEntity(pos);
        if (be == null) {
            return false;
        }
        resolveSwitch();
        // Assignable rather than equal: a mod update that adds a subclass of the switch for a
        // different kind of turnout must not make every machine in the world lose its points, and
        // the class name is only a fallback for the case where the class could not be loaded.
        if (switchBeClass != null) {
            return switchBeClass.isInstance(be);
        }
        return SWITCH_BE_CLASS.equals(be.getClass().getName());
    }

    /**
     * Whether this block entity is a switch, without a level lookup.
     *
     * <p>For a sweep that already has the block entities in hand: asking the chunk what it holds and
     * filtering is one pass over a map, while probing positions one at a time is a lookup each - and
     * a switch differs from the rail it sits beside by a few blocks, so a position grid only finds
     * it by brute force.
     */
    public static boolean isSwitch(net.minecraft.world.level.block.entity.BlockEntity be) {
        if (be == null) {
            return false;
        }
        resolveSwitch();
        if (switchBeClass != null) {
            return switchBeClass.isInstance(be);
        }
        return SWITCH_BE_CLASS.equals(be.getClass().getName());
    }

    /**
     * Read the switch's actual position: 0 = straight, 1 = left, 2 = right, -1 = unreadable.
     * The switch "indication" should come from here rather than from our own memory.
     *
     * <p><b>Read where the write lands.</b> The road is latched on the edge point, because that is
     * the object Create's graph asks for a road when a train chooses one - {@code getCurrentExit}
     * answers from it and {@code selectTarget} matches a track node against it. The block entity's
     * {@code state} is a copy that {@code updateSync} refreshes on its own tick, so a read taken
     * immediately after a write sees the previous road and reports the switch out of position. The
     * mirror is still the fallback: it is what a version of SimuRail that keeps the latched road on
     * the block entity would have, and it is what answers when the edge point is not there.
     */
    public static int readSwitchState(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos) {
        if (Turnouts.present(level, pos)) {
            return Turnouts.read(level, pos);
        }
        if (!present() || pos == null || level == null) {
            return -1;
        }
        resolveSwitch();
        if (readSwitch == null && pointStateField == null) {
            return -1;
        }
        net.minecraft.world.level.block.entity.BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !isSwitchAt(level, pos)) {
            return -1;
        }
        try {
            Object value = latchedRoad(be);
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

    /** The latched road, off the edge point when it can be read and off the block entity when not. */
    private static Object latchedRoad(Object be) throws Exception {
        if (pointStateField != null && getTrackSwitch != null) {
            Object point = getTrackSwitch.invoke(be);
            if (point != null) {
                Object state = pointStateField.get(point);
                if (state != null) {
                    return state;
                }
            }
        }
        return readSwitch == null ? null : readSwitch.invoke(be);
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
        if (be == null || !isSwitchAt(level, pos)) {
            return false;
        }
        try {
            String want;
            if (!reverse) {
                want = "STRAIGHT";
            } else if (switchHasExit(level, pos, 1)) {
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

    /**
     * Command one named position: 0 = straight, 1 = left, 2 = right.
     *
     * <p><b>Different from {@link #setSwitchState}</b>, which is the retarder's helper and only ever
     * wants "the road I am on" or "the other one". A point machine is told exactly which of the three
     * roads a route requires, and a switch whose right-hand exit does not exist must be seen to fail
     * rather than be quietly given the left one.
     *
     * <p><b>The return value is not a verdict.</b> SimuRail's {@code trySetState} assigns the value
     * and then calls {@code validateState()}, which may correct it - so this reports that the call
     * was made, and the caller has to read the position back to learn what happened. That is exactly
     * what a point machine does every few ticks anyway.
     */
    public static boolean setSwitchPosition(net.minecraft.world.level.Level level,
                                            net.minecraft.core.BlockPos pos, int target) {
        if (Turnouts.present(level, pos)) {
            return Turnouts.set(level, pos, target);
        }
        if (!present() || pos == null || level == null) {
            return false;
        }
        resolveSwitch();
        if (writeSwitch == null || switchStateClass == null) {
            return false;
        }
        net.minecraft.world.level.block.entity.BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !isSwitchAt(level, pos)) {
            return false;
        }
        Object value = enumByName(positionName(target));
        if (value == null) {
            return false;
        }
        try {
            writeSwitch.invoke(be, value);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** The enum constant's name for a position number; "" when the number is not one. */
    private static String positionName(int target) {
        return switch (target) {
            case 0 -> "STRAIGHT";
            case 1 -> "LEFT";
            case 2 -> "RIGHT";
            default -> "";
        };
    }

    /**
     * Whether the switch has an exit in the asked direction at all.
     *
     * <p>A machine told to set a road that was never laid would otherwise report "not in position"
     * for ever with nothing to say about why. Asking first separates "the switch will not move" from
     * "there is no such road", and the second is a route that has to be planned differently.
     */
    /**
     * Whether one of a switch's three roads was ever laid, read where the road itself is.
     *
     * <p><b>Not from the block entity.</b> {@code hasStraightExit()} and its two sisters read the
     * block entity's own copies of the three exits, and those copies are the ones that came out as
     * "straight: no, left: yes, right: no" for a switch whose edge point held two of them. A point
     * machine asks this question before every write - "was the road I was told to hold ever laid?" -
     * and on that answer it either drives the points or lights the fault lamp. A stale copy
     * therefore does not mis-report: it refuses to move the switch at all, and the field record is
     * `target=2 actual=0` repeated every half second for as long as the run lasts.
     *
     * <p>So the exits are read through {@link #exitPoints}, which prefers the edge point - the same
     * object {@code validateState} consults when it decides whether a road may be selected, and the
     * same one {@code getCurrentExit} answers a train from.
     */
    public static boolean switchHasExit(net.minecraft.world.level.Level level,
                                        net.minecraft.core.BlockPos pos, int target) {
        if (Turnouts.present(level, pos)) {
            return Turnouts.has(level, pos, target);
        }
        if (!present() || pos == null || level == null) {
            return false;
        }
        double[][] ends = exitPoints(level, pos);
        return ends != null && target >= 0 && target < ends.length && ends[target] != null;
    }

    /**
     * Whether this switch takes part in a train's choice of road, or is only a latch and a lamp.
     *
     * <p><b>A switch whose flag is false cannot be driven, however the panel reads.</b> Create asks
     * the graph for the edges leaving a node and picks one; SimuRail replaces that answer only for
     * an edge point that {@code isActive()}. The flag is set by {@code updateExits}, which returns
     * early when it cannot find the edge, when the switch is not near the middle of it, or when
     * fewer than two ways leave the edge's second node - and each of those leaves the flag false.
     *
     * <p>That is why a bad reading of position and a switch that does nothing look identical from
     * the cab: the latch is written and reads back, the lamps agree, the route lists the switch as
     * set for it, and the train takes Create's default road because the switch was never consulted.
     * Every check this mod makes has to be told about it, or it reports a route that is prepared
     * when nothing is prepared at all.
     *
     * @return true when the flag was read and is set, or when this version does not expose it - a
     *         check that cannot be made must not stop every switch in the world from working; false
     *         only when the flag was read and is clear
     */
    public static boolean switchActive(net.minecraft.world.level.Level level,
                                       net.minecraft.core.BlockPos pos) {
        // One of ours is always in service: the roads are read from the graph on every ask, so there
        // is no flag for a graph rebuild to clear and nothing that can be stale.
        if (Turnouts.present(level, pos)) {
            return true;
        }
        if (!present() || level == null || pos == null) {
            return true;
        }
        resolveSwitch();
        if (pointActiveMethod == null || getTrackSwitch == null) {
            return true;
        }
        net.minecraft.world.level.block.entity.BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !isSwitchAt(level, pos)) {
            return false;
        }
        try {
            Object point = getTrackSwitch.invoke(be);
            if (point == null) {
                return false;
            }
            return Boolean.TRUE.equals(pointActiveMethod.invoke(point));
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Whether any of a switch's three roads can still be found in the graph as it stands.
     *
     * <p><b>What separates "switched off" from "never resolved".</b> Both read {@code active=false},
     * and they want opposite answers. A switch that was resolved once and then invalidated still
     * holds three nodes the graph knows; writing its flag back costs nothing and makes it answer
     * again. A switch whose roads were never resolved holds three nulls (or three positions from a
     * graph that no longer exists), and writing the flag would only make it answer "no road" - or,
     * worse, a road from the old graph. Read through the same edge lookup a train uses: a key that
     * comes back is a road whose far node is in this switch's own neighbour list.
     */
    public static boolean exitsResolved(net.minecraft.world.level.Level level,
                                        net.minecraft.core.BlockPos pos) {
        long[] keys = exitEdges(level, pos);
        if (keys == null) {
            return false;
        }
        for (long key : keys) {
            if (key != 0L) {
                return true;
            }
        }
        return false;
    }

    /**
     * Put a switch back in road selection without touching its roads, and say whether it took.
     *
     * <p><b>The cheap repair, and the common one.</b> {@code invalidate} clears {@code active} and
     * leaves the exits alone, so everything a train needs is still there; the only thing wrong is one
     * boolean. It is written back together with {@code initialized} so that the switch's own tick
     * cannot resolve the roads again - an attempt that, by the very act of giving up, clears both the
     * roads and the flag, which is how a switch repaired a second earlier went inert again.
     */
    public static boolean forceActive(net.minecraft.world.level.Level level,
                                      net.minecraft.core.BlockPos pos) {
        if (!present() || level == null || pos == null) {
            return false;
        }
        resolveSwitch();
        if (pointActiveField == null || getTrackSwitch == null) {
            return false;
        }
        try {
            Object[] found = edgeAndPair(level, pos);
            if (found == null) {
                return false;
            }
            Object point = found[0];
            if (updateRotMethod != null) {
                try {
                    updateRotMethod.invoke(point, found[3]);
                } catch (Throwable ignored) {
                    // Orientation is drawing only; the roads are what a train reads.
                }
            }
            pointActiveField.setBoolean(point, true);
            if (pointInitializedField != null) {
                pointInitializedField.setBoolean(point, true);
            }
            boolean awake = pointActiveMethod == null
                    || Boolean.TRUE.equals(pointActiveMethod.invoke(point));
            if (awake) {
                LOGGER.info("[create_railway_engineering] switch at {} was switched off with its"
                        + " roads intact; put it back in road selection", pos.toShortString());
            }
            return awake;
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return false;
        }
    }

    /**
     * Resolve a switch's three roads again from the graph as it stands now.
     *
     * <p><b>For a switch that was rebuilt under, not one that was switched off.</b> Relaying track or
     * moving a sub-level gives the turnout new nodes; the old three exits then point at places the
     * graph has forgotten, and only a fresh walk from the throat can name the roads again.
     */
    public static boolean rebuildExits(net.minecraft.world.level.Level level,
                                       net.minecraft.core.BlockPos pos) {
        if (!present() || level == null || pos == null) {
            return false;
        }
        resolveSwitch();
        if (updateExitsMethod == null || getTrackSwitch == null) {
            return false;
        }
        try {
            Object[] found = edgeAndPair(level, pos);
            if (found == null) {
                return false;
            }
            updateExitsMethod.invoke(found[0], found[3]);
            boolean awake = pointActiveMethod == null
                    || Boolean.TRUE.equals(pointActiveMethod.invoke(found[0]));
            if (awake) {
                // Worth a line: this call clears the three roads before it resolves them, so it is
                // the one repair that is visible to a bogey for a tick. If a rake ever comes apart
                // with nothing else in the log, this is the line that would otherwise be missing.
                LOGGER.info("[create_railway_engineering] switch at {} had its three roads resolved"
                        + " again from the graph; it answers for a train once more", pos.toShortString());
            }
            return awake;
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return false;
        }
    }

    /**
     * Bring a switch back into road selection, by the cheapest means that can work, and say whether
     * it is now answering.
     *
     * <p><b>Three different faults, three different answers, tried in the order of how little they
     * change.</b> A cleared flag over intact roads is a boolean, so it is written back. A flag
     * cleared by a rebuild needs the roads resolved again. A pair recorded from the far end needs
     * turning round - and that is the only one of the three that changes somebody else's data, so it
     * is tried last, and only when the caller says no route is relying on the meaning of those three
     * road names. A switch none of them fixes is one that stands off the middle of its edge, whose
     * throat has a single way out, or whose two ends disagree; nothing here can help it, and it must
     * be reported rather than papered over.
     *
     * <p><b>All three wait for the wheels to be off the points.</b> Each of them makes the switch
     * start or stop answering halfway through a rake if it is done underneath one, and that is
     * exactly how cars end up on two roads at once. Nothing about a switch is urgent enough to be
     * done with a train standing on it.
     *
     * @param allowFlip whether the node pair may be turned round, which mirrors left and right; false
     *                  while a route holds a road on this switch
     * @return true when the switch was inert and now answers for a train; false when it was already
     *         answering, when wheels are on it, or when nothing here could help it
     */
    public static boolean reviveSwitch(net.minecraft.world.level.Level level,
                                       net.minecraft.core.BlockPos pos,
                                       boolean allowFlip) {
        // A turnout of ours has nothing to revive: no flags, no cached exits, no orientation.
        if (Turnouts.present(level, pos)) {
            return false;
        }
        if (!present() || level == null || pos == null) {
            return false;
        }
        if (switchActive(level, pos)) {
            return false;
        }
        if (!railsClear(level, pos)) {
            return false;
        }
        resolveSwitch();
        if (pointActiveField == null) {
            return false;
        }
        if (exitsResolved(level, pos)) {
            return forceActive(level, pos);
        }
        if (rebuildExits(level, pos)) {
            keepResolved(level, pos);
            return true;
        }
        if (allowFlip && repairSwitch(level, pos)) {
            keepResolved(level, pos);
            return true;
        }
        return false;
    }

    /**
     * Tell the switch its roads have just been resolved, so its own tick does not resolve them again.
     *
     * <p><b>Why this is not redundant.</b> {@code setLocation} and {@code updateExits} are followed on
     * the next tick by {@code updateRot} and a second {@code updateExits} - and that second attempt
     * can fail where the first did not, because the graph is rebuilt in between. Failing is not
     * harmless: {@code updateExits} clears the three roads before it looks at anything, so a second
     * attempt that gives up leaves a switch with no roads at all. That is exactly the run in which a
     * switch repaired at 00:40 stood inert again six seconds later, with {@code path=---} instead of
     * the three roads it had just been given.
     */
    private static void keepResolved(net.minecraft.world.level.Level level,
                                     net.minecraft.core.BlockPos pos) {
        if (pointInitializedField == null) {
            return;
        }
        try {
            Object[] found = edgeAndPair(level, pos);
            if (found == null) {
                return;
            }
            if (updateRotMethod != null) {
                try {
                    updateRotMethod.invoke(found[0], found[3]);
                } catch (Throwable ignored) {
                    // Drawing only.
                }
            }
            pointInitializedField.setBoolean(found[0], true);
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    /**
     * Rebuild a switch whose roads were resolved at the wrong end of its edge, if that is what it is.
     *
     * <p><b>Why this can happen at all.</b> The three roads are found by walking out from the edge's
     * <i>second</i> node, and the node pair is recorded in the order the turnout was laid in. If that
     * order puts the far end second - a switch laid from the branch side, or one whose graph was
     * rebuilt after the track under it was relaid - the walk leaves from a node with one way out of
     * it, {@code updateExits} gives up, and the switch is inert for ever. Nothing in the mod can
     * throw it: the points are physically joined, and a train should follow them.
     *
     * <p><b>So the pair is turned round and the roads are resolved again.</b> The switch stands in
     * the middle of its edge, so its position becomes {@code length - position}, and the three exits
     * then come from the throat - which is the node a train actually arrives at.
     *
     * <p><b>And if that does not work, it is put back exactly as it was.</b> Moving an edge point is
     * a real change to somebody else's data; leaving one moved and still inert would be worse than
     * finding it inert, because the next reader would trust a position that means something else.
     *
     * @return true when the switch was inert and is now taking part in road selection; false when
     *         nothing was changed
     */
    public static boolean repairSwitch(net.minecraft.world.level.Level level,
                                       net.minecraft.core.BlockPos pos) {
        if (!present() || level == null || pos == null) {
            return false;
        }
        resolveSwitch();
        if (getTrackSwitch == null || edgeLocationField == null || pointPositionField == null
                || locationSetter == null || updateExitsMethod == null
                || pointActiveMethod == null) {
            return false;
        }
        net.minecraft.world.level.block.entity.BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !isSwitchAt(level, pos)) {
            return false;
        }
        try {
            Object point = getTrackSwitch.invoke(be);
            if (point == null || Boolean.TRUE.equals(pointActiveMethod.invoke(point))) {
                return false;
            }
            Object raw = edgeLocationField.get(point);
            if (!(raw instanceof net.createmod.catnip.data.Couple<?> pair)
                    || !(pair.getFirst() instanceof com.simibubi.create.content.trains.graph.TrackNodeLocation first)
                    || !(pair.getSecond() instanceof com.simibubi.create.content.trains.graph.TrackNodeLocation second)) {
                return false;
            }
            com.simibubi.create.content.trains.graph.TrackGraph graph =
                    com.simibubi.create.Create.RAILWAYS.trackNetworks.values().stream()
                            .filter(g -> g != null && !g.isEmpty())
                            .filter(g -> g.locateNode(first) != null && g.locateNode(second) != null)
                            .findFirst().orElse(null);
            if (graph == null) {
                return false;
            }
            com.simibubi.create.content.trains.graph.TrackNode atFirst = graph.locateNode(first);
            com.simibubi.create.content.trains.graph.TrackNode atSecond = graph.locateNode(second);
            if (atFirst == null || atSecond == null) {
                return false;
            }
            int waysFirst = graph.getConnectionsFrom(atFirst).size();
            int waysSecond = graph.getConnectionsFrom(atSecond).size();
            // <b>Turning helps when one end is a throat and the other is not.</b> Which of the two is
            // the throat is decided by the node pair, and the pair is derived from the block's
            // facing - so a turnout whose block faces the far end resolves nothing and hides from
            // every train. Turning it puts the throat second and, because the position is mirrored
            // with the pair, at the same time moves the point from {@code position} to
            // {@code length - position} as seen from the new second node - which is the other half
            // of the same failure and the reason one turn fixes both.
            //
            // When neither end has three ways there is no throat to turn onto: the turnout was laid
            // between two joints, and no amount of turning makes a block beside plain line into a
            // junction. That one is reported, not repaired.
            if (waysSecond >= 3 || Math.max(waysFirst, waysSecond) < 3) {
                return false;
            }
            net.createmod.catnip.data.Couple<com.simibubi.create.content.trains.graph.TrackNodeLocation>
                    turned = net.createmod.catnip.data.Couple.create(second, first);
            com.simibubi.create.content.trains.graph.TrackEdge back =
                    graph.getConnection(net.createmod.catnip.data.Couple.create(atSecond, atFirst));
            if (back == null) {
                return false;
            }
            double wasPosition = ((Number) pointPositionField.get(point)).doubleValue();
            double turnedPosition = Math.max(0, Math.min(back.getLength(),
                    back.getLength() - wasPosition));
            // <b>The same gate as the route layer.</b> Both sides turn pairs, and a pair turned by
            // one and turned back by the other is what put two bogeys of one rake on two roads.
            if (!flipAllowed(level, pos)) {
                return false;
            }
            locationSetter.invoke(point, turned, turnedPosition);
            noteFlip(level, pos);
            updateExitsMethod.invoke(point, graph);
            if (switchResolves(level, pos)) {
                settle(level, pos);
                LOGGER.info("[create_railway_engineering] switch at {} had its roads resolved from the"
                        + " far end; turned the node pair round so the throat decides them",
                        pos.toShortString());
                return true;
            }
            locationSetter.invoke(point, pair, wasPosition);
            updateExitsMethod.invoke(point, graph);
            return false;
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return false;
        }
    }

    /**
     * How many ways leave each end of a switch's edge, as {@code {first, second}}, or null.
     *
     * <p>The count includes the edge itself, so a throat answers three - the way in and the two ways
     * on - while a dead end answers one. {@code updateExits} gives up at fewer than two after
     * discounting the edge, which is the same test as this one answering fewer than three.
     */
    public static int[] switchWays(net.minecraft.world.level.Level level,
                                   net.minecraft.core.BlockPos pos) {
        if (!present() || level == null || pos == null) {
            return null;
        }
        resolveSwitch();
        if (getTrackSwitch == null || edgeLocationField == null) {
            return null;
        }
        net.minecraft.world.level.block.entity.BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !isSwitchAt(level, pos)) {
            return null;
        }
        try {
            Object point = getTrackSwitch.invoke(be);
            Object raw = point == null ? null : edgeLocationField.get(point);
            if (!(raw instanceof net.createmod.catnip.data.Couple<?> pair)
                    || !(pair.getFirst() instanceof com.simibubi.create.content.trains.graph.TrackNodeLocation first)
                    || !(pair.getSecond() instanceof com.simibubi.create.content.trains.graph.TrackNodeLocation second)) {
                return null;
            }
            for (com.simibubi.create.content.trains.graph.TrackGraph graph
                    : com.simibubi.create.Create.RAILWAYS.trackNetworks.values()) {
                if (graph == null || graph.isEmpty()) {
                    continue;
                }
                com.simibubi.create.content.trains.graph.TrackNode a = graph.locateNode(first);
                com.simibubi.create.content.trains.graph.TrackNode b = graph.locateNode(second);
                if (a == null || b == null) {
                    continue;
                }
                return new int[]{graph.getConnectionsFrom(a).size(),
                        graph.getConnectionsFrom(b).size()};
            }
            return null;
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return null;
        }
    }

    /**
     * Where each of a switch's three roads ends, as world positions {@code {x, z}}, indexed
     * {@code 0} straight, {@code 1} left, {@code 2} right; a null entry means that road was never
     * laid.
     *
     * <p><b>Positions, not directions.</b> This used to answer with unit vectors measured from the
     * switch's block, and the answer was wrong for three compounding reasons. The block is furniture
     * beside the sleepers (four blocks out, measured), so the vector started in the wrong place; the
     * far end was read as a floored corner rather than as the node's exact position; and a real
     * turnout's two roads differ by six to twelve degrees, which is smaller than the error those two
     * offsets produce. Three roads, a forty-five degree cone, and fourteen degrees of noise: every
     * road was inside the cone, so "which road does the plan take" was decided by the noise.
     *
     * <p><b>What is read instead.</b> {@code straightExit}, {@code leftExit} and {@code rightExit} are
     * {@code TrackNodeLocation}s - the actual nodes each road reaches at its far end. The plan is
     * built from those same nodes, so the road the plan takes is the one whose far end lies on the
     * plan. That is a distance of about zero for the right road and a distance that grows with the
     * branch for the other two, which needs no angle, no threshold and no assumption about how far
     * away the far end is.
     */
    /**
     * Where a switch stands on its edge, and how far that is from the end the rails walk out from.
     *
     * <p><b>Not the middle of the edge.</b> {@code updateExits} returns early unless
     * {@code |position - (length - 0.5)| <= 0.875} - that is, unless the edge point stands half a
     * block from its <i>second</i> node, which is exactly where a block placed against a joint ends
     * up. A reading of "half the edge length" produces a plausible number that is wrong on every
     * edge longer than one block, and it says a perfectly good turnout is unfixable.
     *
     * <p>Mirroring the position when the pair is turned keeps the physical point where it was, so
     * this distance is not made better by turning: a switch that fails on it was laid away from the
     * joint, and only relaying moves it.
     *
     * @return {@code {position, edge length, distance from the second end minus half a block}}, or
     *         null when the edge the pair names is not in the graph at all - the other reason
     *         {@code updateExits} gives up
     */
    public static double[] switchPlacement(net.minecraft.world.level.Level level,
                                           net.minecraft.core.BlockPos pos) {
        if (!present() || level == null || pos == null) {
            return null;
        }
        resolveSwitch();
        if (pointPositionField == null) {
            return null;
        }
        try {
            Object[] found = edgeAndPair(level, pos);
            if (found == null) {
                return null;
            }
            double position = ((Number) pointPositionField.get(found[0])).doubleValue();
            double length = ((com.simibubi.create.content.trains.graph.TrackEdge) found[2])
                    .getLength();
            return new double[]{position, length, Math.abs(position - (length - 0.5))};
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return null;
        }
    }

    /** One line of {@link #switchPlacement} for a record: {@code position/length@from end}. */
    public static String placementText(net.minecraft.world.level.Level level,
                                       net.minecraft.core.BlockPos pos) {
        if (Turnouts.present(level, pos)) {
            // A turnout of ours has no position on an edge to be wrong about: its identity is the
            // throat node itself, so there is nothing here that a rebuild can move.
            return "throat";
        }
        double[] place = switchPlacement(level, pos);
        if (place == null) {
            return "?";
        }
        return String.format(java.util.Locale.ROOT, "%.1f/%.1f@%.2f",
                place[0], place[1], place[2]);
    }

    /**
     * Whether {@code updateExits} would accept this switch's placement on its edge.
     *
     * <p><b>{@code 0.875} is the engine's own number.</b> Repeating it here is the point: the
     * question "would the engine resolve this turnout" has to be answered with the engine's test,
     * not with a similar-looking one.
     */
    public static boolean switchSited(net.minecraft.world.level.Level level,
                                      net.minecraft.core.BlockPos pos) {
        double[] place = switchPlacement(level, pos);
        return place != null && place[2] <= 0.875;
    }

    public static double[][] exitPoints(net.minecraft.world.level.Level level,
                                        net.minecraft.core.BlockPos pos) {
        if (Turnouts.present(level, pos)) {
            java.util.List<Turnouts.Exit> roads = Turnouts.exits(level, pos);
            if (roads.isEmpty()) {
                return null;
            }
            // <b>As many ends as there are roads.</b> A station throat has more than three, and the
            // roads are numbered by {@link Turnouts#exits}; an answer fixed at three while the edge
            // keys are not is a caller indexing past its own array - which is how a four-road
            // throat brought the server down in {@code roadByPath}.
            double[][] out = new double[roads.size()][];
            for (int i = 0; i < roads.size(); i++) {
                net.minecraft.world.phys.Vec3 at = roads.get(i).node().getLocation();
                out[i] = new double[]{at.x, at.z};
            }
            return out;
        }
        if (!present() || pos == null || level == null) {
            return null;
        }
        resolveSwitch();
        net.minecraft.world.level.block.entity.BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !isSwitchAt(level, pos)) {
            return null;
        }
        Object point = null;
        if (getTrackSwitch != null) {
            try {
                point = getTrackSwitch.invoke(be);
            } catch (Throwable ignored) {
                // No point: the block entity's mirror is read instead.
            }
        }
        return new double[][]{
                exitPoint(point, pointStraightExit, be, straightExitField),
                exitPoint(point, pointLeftExit, be, leftExitField),
                exitPoint(point, pointRightExit, be, rightExitField)};
    }

    /**
     * The piece of track each of a switch's three roads leaves on, as edge keys numbered the way a
     * plan numbers its own chain; zero where a road was never laid or could not be resolved.
     *
     * <p><b>The discrete answer to a question that has been answered by geometry.</b> "Which road
     * does the plan take here" has been decided by measuring distances and angles: the right road's
     * far end lies on the plan and the other two diverge, which works only when the divergence is
     * wide. A turnout on a gentle curve diverges by four degrees, and over the four blocks to the far
     * node that is half a block - the same size as the error in a plan point rounded to a whole
     * block. On the run of 00:25 that ambiguity chose a road whose points were in position, agreed
     * with every latch and lamp in the system, and still sent the train straight through a curve.
     *
     * <p><b>Asked of the graph, not of the picture.</b> SimuRail resolves an edge by walking the
     * neighbours of the switch's own node and taking the one whose location equals one of these three
     * exits. So each road <i>is</i> an edge, and a plan already names the edges it walks. Comparing
     * keys is exact: two roads are different pieces of track or they are not, and no threshold,
     * no angle and no rounding takes part. Every key here is produced by
     * {@link com.echorbit.railwayengineering.logic.rail.BlockNetwork#edgeKey}, the same function the
     * search used, so the two numberings cannot drift apart.
     *
     * @return three keys, indexed as {@link #exitPoints} indexes its roads, or null when no graph or
     *         no edge point could be read
     */
    public static long[] exitEdges(net.minecraft.world.level.Level level,
                                   net.minecraft.core.BlockPos pos) {
        if (Turnouts.present(level, pos)) {
            return Turnouts.exitEdges(level, pos);
        }
        if (!present() || level == null || pos == null) {
            return null;
        }
        resolveSwitch();
        if (getTrackSwitch == null || edgeLocationField == null) {
            return null;
        }
        net.minecraft.world.level.block.entity.BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !isSwitchAt(level, pos)) {
            return null;
        }
        try {
            Object point = getTrackSwitch.invoke(be);
            Object raw = point == null ? null : edgeLocationField.get(point);
            if (!(raw instanceof net.createmod.catnip.data.Couple<?> pair)
                    || !(pair.getFirst() instanceof com.simibubi.create.content.trains.graph.TrackNodeLocation first)
                    || !(pair.getSecond() instanceof com.simibubi.create.content.trains.graph.TrackNodeLocation second)) {
                return null;
            }
            com.simibubi.create.content.trains.graph.TrackGraph graph = null;
            com.simibubi.create.content.trains.graph.TrackNode atFirst = null;
            com.simibubi.create.content.trains.graph.TrackNode atSecond = null;
            for (com.simibubi.create.content.trains.graph.TrackGraph candidate
                    : com.simibubi.create.Create.RAILWAYS.trackNetworks.values()) {
                if (candidate == null || candidate.isEmpty()) {
                    continue;
                }
                atFirst = candidate.locateNode(first);
                atSecond = candidate.locateNode(second);
                if (atFirst != null && atSecond != null) {
                    graph = candidate;
                    break;
                }
            }
            if (graph == null) {
                return null;
            }
            long[] keys = new long[3];
            Field[] fields = {pointStraightExit, pointLeftExit, pointRightExit};
            for (int road = 0; road < fields.length; road++) {
                if (fields[road] == null) {
                    continue;
                }
                Object exit = fields[road].get(point);
                if (!(exit instanceof com.simibubi.create.content.trains.graph.TrackNodeLocation location)) {
                    continue;
                }
                // By location, not by identity: the graph keeps one node object per position, but a
                // node read back through locateNode need not be the very instance the neighbour map
                // holds, and a map miss here would silently answer "this road was never laid".
                keys[road] = roadEdgeKey(graph, atFirst, atSecond, location);
            }
            return keys;
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return null;
        }
    }

    /** The key of the edge joining one of the switch's two nodes to a road's far node, or zero. */
    private static long roadEdgeKey(
            com.simibubi.create.content.trains.graph.TrackGraph graph,
            com.simibubi.create.content.trains.graph.TrackNode first,
            com.simibubi.create.content.trains.graph.TrackNode second,
            com.simibubi.create.content.trains.graph.TrackNodeLocation exit) {
        for (com.simibubi.create.content.trains.graph.TrackNode side : new com.simibubi.create.content.trains.graph.TrackNode[]{first, second}) {
            if (side == null) {
                continue;
            }
            for (java.util.Map.Entry<com.simibubi.create.content.trains.graph.TrackNode,
                    com.simibubi.create.content.trains.graph.TrackEdge> entry
                    : graph.getConnectionsFrom(side).entrySet()) {
                if (entry.getKey() != null && exit.equals(entry.getKey().getLocation())
                        && entry.getValue() != null) {
                    return com.echorbit.railwayengineering.logic.rail.BlockNetwork
                            .edgeKey(entry.getValue());
                }
            }
        }
        return 0L;
    }

    /**
     * Whether {@code updateExits} would resolve three roads for this switch, in its present shape.
     *
     * <p><b>Both of the engine's conditions, and nothing else.</b> {@code updateExits} returns early
     * when the edge the pair names is not in the graph, when the point stands more than {@code 0.875}
     * blocks from {@code length - 0.5}, and when its second node has one way or none after
     * discounting the edge itself. All three are readable without writing anything, so this asks
     * them in the same order and answers the same question the engine will.
     *
     * <p>An earlier version asked only the third - {@code ways(second) >= 3} - which is right for a
     * switch at a joint and wrong for one laid mid-edge: it called that one ready, the machine threw
     * the blades, and the turnout never took part in road selection. It also reported the placement
     * distance from {@code length * 0.5} instead of {@code length - 0.5}, which showed every ordinary
     * turnout as far off centre and hid the genuine case.
     *
     * <p><b>Which end is the throat is not a preference.</b> {@code updateExits} walks out from
     * {@code node2} and the rails only consult the switch when a train leaves by {@code node2}
     * ({@code isPrimary}); both facts are decided by the node pair. Turning the pair is therefore not
     * a correction of taste but the only way to make a switch whose pair starts at the far end do
     * anything at all - see {@link #alignSwitch}.
     */
    public static boolean switchResolves(net.minecraft.world.level.Level level,
                                         net.minecraft.core.BlockPos pos) {
        if (!switchSited(level, pos)) {
            return false;
        }
        int[] ways = switchWays(level, pos);
        return ways != null && ways[1] >= 3;
    }

    /** Ticks a switch must sit still between two turns of its node pair. */
    private static final int FLIP_SETTLE = 100;

    /** Turns of one pair worth trying before it is left as it was laid. */
    private static final int FLIP_TRIES = 3;

    /** The window those tries are counted in, ticks: two minutes. */
    private static final int FLIP_WINDOW = 2400;

    /** Turns of a switch's pair: the last one, how many, and when the count began. */
    private record Flips(long last, int count, long since) {
    }

    private static final java.util.Map<Long, Flips> FLIPS =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Switches seen resolving their three roads, so the fact is said once in the log.
     *
     * <p><b>Not a lock, and it must not become one.</b> The node pair is not ours: Create rewrites
     * it from the block's facing whenever it rebuilds the edge point - {@code createEdgePoint} turns
     * the pair and mirrors the position according to the placement direction - so an orientation
     * that was right can come back wrong through no action of the machine beside it. Treating the
     * first success as final, as this set did for one version, meant that the one failure the mod can
     * repair was repaired once and then refused: the turnout went inert again on the next rebuild and
     * the train stood at the points with a fault lamp and no explanation.
     *
     * <p>So this only keeps the log honest. What stops the pair being turned back and forth is
     * {@link #flipAllowed}: nothing on the wheels, five seconds between turns, three turns per two
     * minutes, and a warning when even those run out.
     */
    private static final java.util.Set<Long> SETTLED =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Whether a switch's node pair may be turned round here and now.
     *
     * <p><b>Nothing standing on the points, and not more often than it settles.</b> Turning the pair
     * mirrors the switch's position along its edge and re-resolves the three roads from the other
     * end, and {@code updateExits} clears {@code active} and every exit before it looks. A bogey
     * that reads the switch before the turn and one that reads it after are therefore sent down two
     * different roads - the rake folds at the coupler, and no latch, lamp or record shows a fault.
     * This is the one change the mod makes to somebody else's data, so it waits until no wheel is
     * standing on the section at all.
     *
     * <p>And not more than three times in two minutes: if a pair keeps being turned back, its two
     * ends disagree about which one is the throat, and turning it a fourth time cannot settle that.
     */
    private static boolean flipAllowed(net.minecraft.world.level.Level level,
                                      net.minecraft.core.BlockPos pos) {
        if (!railsClear(level, pos)) {
            return false;
        }
        long key = flipKey(level, pos);
        long now = level.getGameTime();
        Flips seen = FLIPS.get(key);
        if (seen == null || now - seen.since() > FLIP_WINDOW) {
            return true;
        }
        return seen.count() < FLIP_TRIES && now - seen.last() >= FLIP_SETTLE;
    }

    /** Record one turn of the pair, and say so once when the switch has spent its three tries. */
    private static void noteFlip(net.minecraft.world.level.Level level,
                                 net.minecraft.core.BlockPos pos) {
        long key = flipKey(level, pos);
        long now = level.getGameTime();
        Flips next = FLIPS.compute(key, (k, seen) -> seen == null || now - seen.since() > FLIP_WINDOW
                ? new Flips(now, 1, now)
                : new Flips(now, seen.count() + 1, seen.since()));
        if (next != null && next.count() == FLIP_TRIES) {
            LOGGER.warn("[create_railway_engineering] switch at {} has had its node pair turned"
                            + " round {} times in {} seconds and gone inert again after each; left as"
                            + " laid. Its two ends disagree about which one is the throat, which no"
                            + " amount of turning settles - look at where the turnout was laid",
                    pos.toShortString(), FLIP_TRIES, FLIP_WINDOW / 20);
        }
    }

    private static long flipKey(net.minecraft.world.level.Level level,
                                net.minecraft.core.BlockPos pos) {
        return ((long) level.dimension().location().hashCode() << 32) ^ pos.asLong();
    }

    /**
     * Note that a switch resolves its three roads from the end they are being resolved from.
     *
     * <p><b>A note, not a promise.</b> This says nothing about the future: Create derives the pair
     * from the block's facing the next time it rebuilds the edge point, so the roads may be resolved
     * from the other end again without this mod being involved. The note exists so the log has one
     * line saying which orientation this turnout works in, and so a later failure reads as "it was
     * right at 00:40 and the pair was rewritten" rather than as a mystery.
     *
     * <p>The road the points carry is a separate matter and is only ever changed by a route asking
     * for a different one - which is what happens when the next train comes and wants the other way.
     */
    private static void settle(net.minecraft.world.level.Level level,
                               net.minecraft.core.BlockPos pos) {
        if (SETTLED.add(flipKey(level, pos))) {
            LOGGER.info("[create_railway_engineering] switch at {} resolves its roads from the end"
                    + " the rails walk out by. It stays where it is thrown until another route asks"
                    + " for a different road", pos.toShortString());
        }
    }

    /**
     * Whether anything is standing on or beside the rails at a switch.
     *
     * <p><b>Wheels, not mileage.</b> Every other guard in this mod reasons about where a train's
     * front has got to on a plan, which is a statement about one controller: a second train, a cut
     * of wagons left standing on the points, or the rear cars of a long rake are invisible to it.
     * The bogey index is a list of every physical wheel in the level, in world blocks, whoever is
     * driving it - so it is the one answer that does not depend on whose plan is being read.
     *
     * <p><b>A radius, not a section.</b> Asking which section a switch's node sits on looks
     * tidier and answers the wrong question twice over: the node's height need not land on the
     * section the bogeys report, and a change made while the rake is half across the turnout is
     * exactly as destructive on the approach side as on the far side. A dozen blocks of clearance in
     * the plane, the same margin the route layer keeps for a rake, is what the danger actually is.
     */
    public static boolean railsClear(net.minecraft.world.level.Level level,
                                     net.minecraft.core.BlockPos pos) {
        if (!present() || level == null || pos == null) {
            return false;
        }
        try {
            double x = pos.getX() + 0.5;
            double z = pos.getZ() + 0.5;
            double y = pos.getY();
            Object[] found = edgeAndPair(level, pos);
            if (found != null && found[1] instanceof net.createmod.catnip.data.Couple<?> couple
                    && couple.getSecond()
                    instanceof com.simibubi.create.content.trains.graph.TrackNodeLocation second) {
                net.minecraft.world.phys.Vec3 at = second.getLocation();
                x = at.x;
                z = at.z;
                y = at.y;
            }
            for (com.echorbit.railwayengineering.logic.BogeyIndex.Hit hit
                    : com.echorbit.railwayengineering.logic.BogeyIndex.hits(level)) {
                double dx = hit.x() - x;
                double dz = hit.z() - z;
                if (Math.abs(hit.y() - y) > RAKE_REACH) {
                    continue;
                }
                if (dx * dx + dz * dz <= RAKE_REACH * RAKE_REACH) {
                    return false;
                }
            }
            return true;
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
            // Cannot tell, so assume the worst: a repair that waits a second costs nothing, one
            // that folds a rake costs the run.
            return false;
        }
    }

    /**
     * How far from a switch a wheel has to be before the switch may be changed, blocks.
     *
     * <p>The same rake length the route layer holds its roads for: close enough that anything on
     * the approach side is included, wide enough that ordinary work on a stretch of plain line is
     * not held up.
     */
    private static final double RAKE_REACH = 12.0;

    /**
     * Turn a switch's node pair round so that the rails walk out of its second node, and say whether
     * it now resolves.
     *
     * <p><b>This is the only thing that can make a wrongly-laid pair work at all.</b> SimuRail walks
     * out from {@code node2} to find the three roads and the rails only consult a switch when a train
     * leaves by {@code node2}; both are decided by the pair. A pair that starts at the far end is not
     * "slightly misaligned" - it resolves nothing, so the turnout is invisible to every train and
     * Create's own choice of edge (the straightest) is taken instead.
     *
     * <p><b>Nothing on the railway moves.</b> The physical point on the edge is the same one: the
     * couplers and the blades stay on the same sleepers because the position is mirrored with the
     * pair. What changes is which of the two ends the three roads are counted from - and for a pair
     * that resolved nothing there were no roads to lose.
     *
     * <p><b>Only with nothing on the points.</b> {@code updateExits} clears {@code active} and the
     * exits before it resolves them, so a turn taken between two bogeys of one rake sends the front
     * down one road and the back down another. {@link #flipAllowed} holds the line - no wheels within
     * a rake length, five seconds between turns, three turns per two minutes.
     *
     * <p><b>It is not a one-off correction.</b> Create derives the pair from the block's facing every
     * time it rebuilds the edge point, so the wrong orientation comes back by itself. This is called
     * from the machine's look, every look, for as long as the switch stays inert.
     *
     * <p><b>Restored on failure.</b> The swap is undone if it does not take, because a switch turned
     * round and then broken cannot be told apart from one that was never touched, and the next
     * attempt would have nothing to build on.
     *
     * @return true when the switch now resolves its roads, whether it had to be turned or not
     */
    public static boolean alignSwitch(net.minecraft.world.level.Level level,
                                      net.minecraft.core.BlockPos pos) {
        if (!present() || level == null || pos == null) {
            return false;
        }
        if (switchResolves(level, pos)) {
            // Already the way round the rails need. Note it for the log; do not lock it.
            settle(level, pos);
            return true;
        }
        if (!flipAllowed(level, pos)) {
            return false;
        }
        resolveSwitch();
        if (locationSetter == null || updateExitsMethod == null || pointPositionField == null) {
            return false;
        }
        try {
            Object[] found = edgeAndPair(level, pos);
            if (found == null) {
                return false;
            }
            Object point = found[0];
            net.createmod.catnip.data.Couple<?> pair = (net.createmod.catnip.data.Couple<?>) found[1];
            com.simibubi.create.content.trains.graph.TrackEdge edge =
                    (com.simibubi.create.content.trains.graph.TrackEdge) found[2];
            com.simibubi.create.content.trains.graph.TrackGraph graph =
                    (com.simibubi.create.content.trains.graph.TrackGraph) found[3];
            double was = ((Number) pointPositionField.get(point)).doubleValue();
            double length = edge.getLength();
            net.createmod.catnip.data.Couple<Object> swapped =
                    net.createmod.catnip.data.Couple.create(pair.getSecond(), pair.getFirst());
            locationSetter.invoke(point, swapped, Math.max(0, Math.min(length, length - was)));
            noteFlip(level, pos);
            updateExitsMethod.invoke(point, graph);
            if (switchResolves(level, pos)) {
                settle(level, pos);
                return true;
            }
            locationSetter.invoke(point, pair, was);
            updateExitsMethod.invoke(point, graph);
            return false;
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return false;
        }
    }

    /**
     * The edge point, its node pair, the edge those nodes joined, and the graph it is in; null when
     * any of them cannot be found.
     *
     * <p>Four things always wanted together: every question about a switch's rails is asked of the
     * edge, and the edge is only reachable through the pair and the graph.
     */
    private static Object[] edgeAndPair(net.minecraft.world.level.Level level,
                                        net.minecraft.core.BlockPos pos) {
        try {
            return edgeAndPairUnchecked(level, pos);
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return null;
        }
    }

    private static Object[] edgeAndPairUnchecked(net.minecraft.world.level.Level level,
                                                 net.minecraft.core.BlockPos pos)
            throws Exception {
        net.minecraft.world.level.block.entity.BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !isSwitchAt(level, pos)) {
            return null;
        }
        Object point = getTrackSwitch.invoke(be);
        if (point == null) {
            return null;
        }
        Object raw = edgeLocationField.get(point);
        if (!(raw instanceof net.createmod.catnip.data.Couple<?> pair)
                || !(pair.getFirst() instanceof com.simibubi.create.content.trains.graph.TrackNodeLocation first)
                || !(pair.getSecond() instanceof com.simibubi.create.content.trains.graph.TrackNodeLocation second)) {
            return null;
        }
        for (com.simibubi.create.content.trains.graph.TrackGraph graph
                : com.simibubi.create.Create.RAILWAYS.trackNetworks.values()) {
            if (graph == null || graph.isEmpty()) {
                continue;
            }
            com.simibubi.create.content.trains.graph.TrackNode a = graph.locateNode(first);
            com.simibubi.create.content.trains.graph.TrackNode b = graph.locateNode(second);
            if (a == null || b == null) {
                continue;
            }
            com.simibubi.create.content.trains.graph.TrackEdge edge = graph.getConnection(
                    net.createmod.catnip.data.Couple.create(a, b));
            if (edge == null) {
                continue;
            }
            return new Object[]{point, pair, edge, graph};
        }
        return null;
    }

    /** One road's far end, in world blocks, or null when that road has no far end recorded. */
    private static double[] exitPoint(Object point, Field onPoint, Object be, Field onBe) {
        if (point != null && onPoint != null) {
            try {
                double[] at = nodeXZ(onPoint.get(point));
                if (at != null) {
                    return at;
                }
            } catch (Throwable ignored) {
                // fall through to the mirror
            }
        }
        if (onBe == null) {
            return null;
        }
        try {
            return nodeXZ(onBe.get(be));
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * The two rail nodes a switch stands between, in world blocks as {@code {x1, z1, x2, z2}}; null
     * when the edge point is missing or this version of SimuRail does not expose it.
     *
     * <p><b>Why the rails and not the block.</b> A turnout's block is a box beside the sleepers - the
     * thing a player sees and a machine is placed next to - while the turnout itself is the pair of
     * nodes the two roads meet at. Every question this mod asks about a switch ("is it on my plan",
     * "which way does the plan run here", "how far off is it") is a question about the rails, and
     * measuring from the block answers all three with an offset that is furniture, not track. The
     * measured size of that offset was four blocks: larger than any sane reach, so every machine on a
     * working railway was invisible to the train it was supposed to protect.
     *
     * <p>The exact node position is read when it can be; the floored corner it also carries is a
     * block out at worst, which is inside the reach anyway.
     */
    public static double[] switchRails(net.minecraft.world.level.Level level,
                                       net.minecraft.core.BlockPos pos) {
        if (Turnouts.present(level, pos)) {
            return Turnouts.rails(level, pos);
        }
        if (!present() || pos == null || level == null) {
            return null;
        }
        resolveSwitch();
        if (getTrackSwitch == null || edgeLocationField == null) {
            return null;
        }
        net.minecraft.world.level.block.entity.BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !isSwitchAt(level, pos)) {
            return null;
        }
        try {
            Object edgePoint = getTrackSwitch.invoke(be);
            if (edgePoint == null) {
                return null;
            }
            Object pair = edgeLocationField.get(edgePoint);
            if (!(pair instanceof net.createmod.catnip.data.Couple<?> couple)) {
                return null;
            }
            double[] first = nodeXZ(couple.getFirst());
            double[] second = nodeXZ(couple.getSecond());
            if (first == null || second == null) {
                return null;
            }
            return new double[]{first[0], first[1], second[0], second[1]};
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Where the turnout itself stands, in world blocks as {@code {x, z}}: the midpoint of the node
     * pair it was laid between.
     *
     * <p><b>The pair is the edge, not the switch.</b> {@code edgeLocation} holds the two nodes of
     * the track edge the switch belongs to - its two <i>ends</i>. The switch sits between them,
     * because {@code updateExits} only accepts a block within 0.875 of the edge's half length. So
     * asking "is this turnout on my plan" at either end answers for a point up to half an edge
     * away: on the run measured for this, an eight-block edge put the nearest end 4.0 blocks off
     * the rails the train actually ran on, which is further than the reach the plan allows, and
     * every turnout on that railway was reported as not on it.
     *
     * <p>The midpoint is the switch. Either end remains available through {@link #switchRails} for
     * the one question that is genuinely about ends - which road the plan takes.
     */
    public static double[] switchCentre(net.minecraft.world.level.Level level,
                                        net.minecraft.core.BlockPos pos) {
        if (Turnouts.present(level, pos)) {
            // <b>Two numbers here, three in {@link Turnouts#centre}.</b> That one answers the panel
            // and the renderer, which want a height; every caller of this method asks the plan
            // where a turnout stands and the plan is flat. Handing the three through unchanged made
            // the second number a height read as a Z, so a turnout's centre landed off the map and
            // every geometry that starts there was measured from nothing.
            double[] throat = Turnouts.centre(level, pos);
            return throat == null ? null : new double[]{throat[0], throat[2]};
        }
        if (!present() || pos == null || level == null) {
            return null;
        }
        resolveSwitch();
        if (getTrackSwitch == null || edgeLocationField == null) {
            return null;
        }
        net.minecraft.world.level.block.entity.BlockEntity be = level.getBlockEntity(pos);
        if (be == null || !isSwitchAt(level, pos)) {
            return null;
        }
        try {
            Object edgePoint = getTrackSwitch.invoke(be);
            if (edgePoint == null) {
                return null;
            }
            Object pair = edgeLocationField.get(edgePoint);
            if (!(pair instanceof net.createmod.catnip.data.Couple<?> couple)) {
                return null;
            }
            double[] first = nodeXZ(couple.getFirst());
            double[] second = nodeXZ(couple.getSecond());
            if (first == null || second == null) {
                return first == null ? second : first;
            }
            return new double[]{(first[0] + second[0]) / 2, (first[1] + second[1]) / 2};
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Whether the rails will ask this switch anything for a train heading a given way.
     *
     * <p><b>{@code isPrimary} has a direction, and it is not symmetric.</b> SimuRail's travelling
     * point walks the edge points of the edge the bogie is on, in the order it meets them, and keeps
     * the first that answers {@code isPrimary(forward ? edge.node2 : edge.node1)}. Create's
     * {@code isPrimary(node)} is {@code edgeLocation.getSecond().equals(node.getLocation())}, so the
     * switch is asked only when the node the train is <i>leaving by</i> is the pair's second - that
     * is, only when the train runs into the turnout from its first node.
     *
     * <p><b>Not refused: not seen.</b> A train crossing the same turnout the other way is not slowed
     * and not stopped; the switch simply does not enter its choice of edge, so Create's own answer -
     * the straightest continuation - is taken, and every lamp and latch in this mod still reads
     * "set". No controller can fix that direction: the turnout has to be laid the other way round, or
     * the block turned to face the other way, which is a job for the builder.
     *
     * <p>Both node positions projected onto the heading answer exactly this question, because a pair
     * names the two ends of one edge: the second is the one the train is leaving by precisely when it
     * lies further along the way the train is going.
     *
     * @param dirX the direction of travel across the turnout, east
     * @param dirZ the same, south
     */
    public static boolean switchAnswersHeading(net.minecraft.world.level.Level level,
                                               net.minecraft.core.BlockPos pos,
                                               double dirX, double dirZ) {
        if (!present() || level == null || pos == null || (dirX == 0 && dirZ == 0)) {
            return false;
        }
        resolveSwitch();
        if (getTrackSwitch == null || edgeLocationField == null) {
            return false;
        }
        try {
            net.minecraft.world.level.block.entity.BlockEntity be = level.getBlockEntity(pos);
            if (be == null || !isSwitchAt(level, pos)) {
                return false;
            }
            Object edgePoint = getTrackSwitch.invoke(be);
            Object raw = edgePoint == null ? null : edgeLocationField.get(edgePoint);
            if (!(raw instanceof net.createmod.catnip.data.Couple<?> couple)) {
                return false;
            }
            double[] first = nodeXZ(couple.getFirst());
            double[] second = nodeXZ(couple.getSecond());
            if (first == null || second == null) {
                return false;
            }
            return second[0] * dirX + second[1] * dirZ >= first[0] * dirX + first[1] * dirZ;
        } catch (Throwable t) {
            lastCallError = t.getClass().getSimpleName() + ": " + t.getMessage();
            return false;
        }
    }

    /**
     * What this bridge can read of one switch, as one short set of columns.
     *
     * <p>Added because "the point machine does nothing" has three causes that look identical from
     * the cab and want opposite answers: the reflection not finding a field; the switch not having
     * been through the graph yet, since its three far ends are filled once on the switch's first
     * tick and never again; and the machine never being told which road to hold. This prints the
     * two readings that separate them, in the order they become true.
     */
    public static String describeSwitch(net.minecraft.world.level.Level level,
                                        net.minecraft.core.BlockPos pos) {
        if (!present()) {
            return "simurail=absent";
        }
        if (pos == null || level == null || !isSwitchAt(level, pos)) {
            return "not a switch";
        }
        double[] rails = switchRails(level, pos);
        double[][] ends = exitPoints(level, pos);
        int roads = 0;
        if (ends != null) {
            for (double[] end : ends) {
                if (end != null) {
                    roads++;
                }
            }
        }
        // The three-road column is read from the same place the roads themselves are, so that it
        // cannot contradict its own `roads=` count. It used to ask the block entity's mirror, which
        // is filled once on the switch's first tick and does not follow a switch rebuilt under it -
        // the field reading came out as `roads=2 exits=-L-`, which reads as "two roads, only one of
        // them left", and sent the search for the fault to the rails instead of to this line.
        return "rails=" + (rails == null ? "none" : "ok") + " roads=" + roads
                + " exits=" + (ends != null && ends[0] != null ? "S" : "-")
                + (ends != null && ends[1] != null ? "L" : "-")
                + (ends != null && ends[2] != null ? "R" : "-")
                + " active=" + (switchActive(level, pos) ? "yes" : "NO")
                + " ways=" + waysText(level, pos)
                + " place=" + placementText(level, pos);
    }

    /** The two ends' way counts, as {@code first/second} or {@code ?} when the pair cannot be read. */
    public static String waysText(net.minecraft.world.level.Level level,
                                  net.minecraft.core.BlockPos pos) {
        if (Turnouts.present(level, pos)) {
            // Always three: the roads are the edges that meet at the throat, read live.
            return "3/3";
        }
        int[] ways = switchWays(level, pos);
        return ways == null ? "?" : ways[0] + "/" + ways[1];
    }

    /** One node's ground position, exactly when it can be read and from its corner when not. */
    private static double[] nodeXZ(Object node) {
        if (node == null) {
            return null;
        }
        if (nodeLocation != null) {
            try {
                Object vec = nodeLocation.invoke(node);
                if (vec instanceof net.minecraft.world.phys.Vec3 at) {
                    return new double[]{at.x, at.z};
                }
            } catch (Throwable ignored) {
                // fall through to the corner
            }
        }
        if (node instanceof net.minecraft.core.Vec3i corner) {
            return new double[]{corner.getX() + 0.5, corner.getZ() + 0.5};
        }
        return null;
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
