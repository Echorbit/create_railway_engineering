package com.echorbit.railwayengineering.logic;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Releasing the couplers between two cars, from somewhere other than the coupler itself.
 *
 * <p><b>Why this cannot be done by breaking a block.</b> Uncoupling is not the removal of the coupler
 * - the coupler stays on its car for the next shunt - it is the release of the joint the two cars
 * share. SimuRail keeps that in the coupler block entity: the partner it is coupled to, in the
 * partner's own plot, plus a physics constraint that holds the two rigid bodies together. Releasing
 * it means calling the same method the coupler's own controls call, so the other side, the
 * constraint, the noise and the flag that stops it recoupling on the next tick all happen exactly
 * once and in exactly the order SimuRail expects.
 *
 * <p><b>Reflection, bound softly, and deliberately not shared with the graph walk.</b>
 * {@link SableBogeys} already reads one field of this class to build the coupling graph; this class
 * writes to it. Sharing the binding would mean a rename in a future SimuRail took the graph down as
 * well as the action, and the graph is what tells the rest of the mod that the train exists. Two
 * bindings cost two lookups and fail independently: without this one, the train still knows what it
 * is made of and only the button stops working.
 */
public final class Couplers {

    private static final String COUPLER_CLASS =
            "com.crystaelix.simurail.content.automatic_coupler.AutomaticCouplerBlockEntity";

    private static final String COUPLER_INTERFACE =
            "com.crystaelix.simurail.content.automatic_coupler.AutomaticCoupler";

    private static boolean resolved;
    private static boolean available;
    private static String lastError = "";
    private static Field partnerSubLevelId;
    private static Method removeCouplerPartner;
    private static Method isPowered;

    /**
     * Bound on the interface rather than on the plain class, and the field looked up per class.
     *
     * <p>SimuRail's copycat coupler is a sibling of the plain one - same fields and same interface,
     * different superclass - so a method or field resolved against the plain class throws on it. The
     * old binding found the coupler (the name still ends in "AutomaticCouplerBlockEntity"), then
     * failed on the very next call and reported nothing, which is why a train coupled with disguised
     * couplers could not be uncoupled from the window either.
     */
    private static Class<?> couplerInterface;
    private static final Map<Class<?>, Field> partnerFields = new java.util.HashMap<>();

    /**
     * The couplers found are powered, so releasing them would last one tick.
     *
     * <p>An automatic coupler that is being held by redstone is an automatic coupler that couples
     * back: it records the release and then, because it is powered, declines to honour it. The
     * release itself would still succeed and the train would still be in one piece a moment later,
     * which is the worst of both - the button answered and nothing happened. Refusing is the only
     * answer that tells the truth.
     */
    public static final int POWERED = -1;

    private Couplers() {
    }

    private static synchronized void resolve() {
        if (resolved) {
            return;
        }
        resolved = true;
        try {
            Class<?> coupler = Class.forName(COUPLER_CLASS);
            partnerSubLevelId = coupler.getDeclaredField("partnerSubLevelID");
            partnerSubLevelId.setAccessible(true);
            Class<?> declared = coupler;
            try {
                couplerInterface = Class.forName(COUPLER_INTERFACE);
                declared = couplerInterface;
            } catch (Throwable ignored) {
                couplerInterface = null;
            }
            removeCouplerPartner = declared.getMethod("removeCouplerPartner");
            isPowered = declared.getMethod("isPowered");
            available = true;
        } catch (Throwable t) {
            available = false;
            lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    public static boolean available() {
        resolve();
        return available;
    }

    public static String lastError() {
        resolve();
        return lastError;
    }

    /**
     * Release every coupler holding car {@code a} to car {@code b}.
     *
     * <p><b>Every one, not the first.</b> A pair of cars can be held by more than one coupler - two
     * short-coupled couplers, or a coupler and a gangway - and releasing one of two leaves the train
     * still coupled with a joint that now looks broken from the outside. Each call is idempotent:
     * releasing a coupler also releases its partner's half, so the second side of the same pair
     * finds nothing to do.
     *
     * @return how many couplers were released; 0 when the two cars were not coupled at all, and
     *         {@link #POWERED} when the joint is being held by redstone and would close again
     */
    public static int release(Level level, UUID a, UUID b) {
        resolve();
        if (!available || level == null || a == null || b == null || a.equals(b)) {
            return 0;
        }
        List<BlockEntity> mine = between(level, a, b);
        List<BlockEntity> theirs = between(level, b, a);
        for (BlockEntity coupler : mine) {
            if (powered(coupler)) {
                return POWERED;
            }
        }
        for (BlockEntity coupler : theirs) {
            if (powered(coupler)) {
                return POWERED;
            }
        }
        int released = releaseAll(mine) + releaseAll(theirs);
        if (released > 0) {
            // The graph is cached per tick; without this the rest of this tick still believes the
            // train is one piece, including the list the window is about to be sent.
            SableBogeys.invalidateCouplers();
        }
        return released;
    }

    private static int releaseAll(List<BlockEntity> couplers) {
        int released = 0;
        for (BlockEntity coupler : couplers) {
            try {
                // The coupler's own release path: clears both halves, drops the constraint, plays
                // the sound, and sets the flag that keeps it from recoupling immediately.
                removeCouplerPartner.invoke(coupler);
                released++;
            } catch (Throwable t) {
                lastError = t.getClass().getSimpleName() + ": " + t.getMessage();
            }
        }
        return released;
    }

    private static boolean powered(BlockEntity coupler) {
        try {
            return Boolean.TRUE.equals(isPowered.invoke(coupler));
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Couplers in car {@code mine} whose partner is car {@code other}. */
    private static List<BlockEntity> between(Level level, UUID mine, UUID other) {
        List<BlockEntity> out = new ArrayList<>();
        for (BlockEntity coupler : couplersOf(level, mine)) {
            if (other.equals(partnerOf(coupler))) {
                out.add(coupler);
            }
        }
        return out;
    }

    /** Every coupler block entity standing in one car. */
    private static List<BlockEntity> couplersOf(Level level, UUID car) {
        Map<BlockPos, BlockEntity> blocks = SableBogeys.blocksBySubLevel(level).get(car);
        List<BlockEntity> out = new ArrayList<>();
        if (blocks == null) {
            return out;
        }
        for (BlockEntity be : blocks.values()) {
            if (SableBogeys.isCoupler(be)) {
                out.add(be);
            }
        }
        return out;
    }

    /**
     * The partner this coupler records, read from the field on its own class.
     *
     * <p>Null rather than a throw: an unreadable coupler is one joint this class will not release,
     * and the rest of the train is still releasable.
     */
    private static UUID partnerOf(BlockEntity be) {
        Field field = partnerField(be.getClass());
        if (field == null) {
            return null;
        }
        try {
            Object value = field.get(be);
            return value instanceof UUID id ? id : null;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Field partnerField(Class<?> type) {
        synchronized (partnerFields) {
            if (partnerFields.containsKey(type)) {
                return partnerFields.get(type);
            }
            Field found = null;
            for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
                try {
                    found = c.getDeclaredField("partnerSubLevelID");
                    found.setAccessible(true);
                    break;
                } catch (NoSuchFieldException ignored) {
                    // Keep walking: a subclass may inherit the plain coupler's field.
                }
            }
            partnerFields.put(type, found);
            return found;
        }
    }
}
