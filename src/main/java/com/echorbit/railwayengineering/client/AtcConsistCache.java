package com.echorbit.railwayengineering.client;

import com.echorbit.railwayengineering.network.AtcConsistPayload;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;

/**
 * The last consist each automatic unit reported, for its window to list.
 *
 * <p>Kept beside the unit rather than in it, for the reason {@code AtcMotionCache} gives: the packet
 * carries a plot coordinate and looking the block entity up by it works only when the client maps
 * that chunk the same way, which is exactly when it is least needed. A cache cannot fail to find
 * itself.
 *
 * <p><b>The order is load-bearing.</b> A command travels back to the server as an index into this
 * list, so the client must present it in the order it arrived rather than sorting it for display.
 *
 * <p>Bounded rather than cleaned: a handful of entries per unit, dropped wholesale if a server has
 * hundreds of them.
 */
public final class AtcConsistCache {

    /** A car with no locomotive in it. */
    public static final byte WAGON = AtcConsistPayload.WAGON;

    /** A locomotive that is switched in and pulling with the lead. */
    public static final byte HELPER = AtcConsistPayload.HELPER;

    /** A locomotive whose traction is switched out: an engine being carried as a wagon. */
    public static final byte HELPER_CUT = AtcConsistPayload.HELPER_CUT;

    /** The locomotive whose console is answering: the lead, which cannot switch itself out here. */
    public static final byte LEAD = AtcConsistPayload.LEAD;

    /** A locomotive with a cab but no drive line behind it: a wagon with a desk in it. */
    public static final byte HELPER_DEAD = AtcConsistPayload.HELPER_DEAD;

    /** One train, front to back, as the server listed it. */
    public record State(List<String> names, List<Byte> kinds, List<Byte> loads,
                        List<Byte> brakes) {

        public int size() {
            return names.size();
        }

        public String name(int index) {
            return index >= 0 && index < names.size() ? names.get(index) : "";
        }

        public byte kind(int index) {
            return index >= 0 && index < kinds.size() ? kinds.get(index) : WAGON;
        }

        /** How hard the engine on this row is pulling, per cent of its own capacity; 0 when idle. */
        public int load(int index) {
            return index >= 0 && index < loads.size() ? loads.get(index) & 0xFF : 0;
        }

        /** Whether this entry is an engine, and therefore whether the window offers a switch. */
        public boolean isEngine(int index) {
            byte kind = kind(index);
            return kind == HELPER || kind == HELPER_CUT;
        }

        /**
         * Whether this car carries a locomotive at all.
         *
         * <p>Wider than {@link #isEngine} on purpose: it also answers true for the lead, which has
         * no traction switch of its own, and for a locomotive whose drive line is not there. Those
         * two rows belong on the locomotive page - a rake with two engines in it that lists one is
         * the roster telling the driver his train is shorter than it is.
         */
        public boolean hasLoco(int index) {
            return kind(index) != WAGON;
        }

        /**
         * Whether this car is cut out of the train pipe.
         *
         * <p>A wagon answers false for the same reason it answers false to {@link #isEngine}: there
         * is no cab to cut out, and the column is never drawn for it.
         */
        public boolean brakeCut(int index) {
            return index >= 0 && index < brakes.size() && brakes.get(index) != 0;
        }

        /** Whether a car has a desk in it at all, and so can be cut out of the pipe. */
        public boolean hasCab(int index) {
            return kind(index) != WAGON;
        }
    }

    private static final int LIMIT = 512;

    private static final Map<BlockPos, State> STATES = new ConcurrentHashMap<>();

    public static void put(BlockPos pos, List<String> names, List<Byte> kinds,
                           List<Byte> loads, List<Byte> brakes) {
        if (STATES.size() > LIMIT) {
            STATES.clear();
        }
        STATES.put(pos.immutable(), new State(List.copyOf(names), List.copyOf(kinds),
                List.copyOf(loads), List.copyOf(brakes)));
    }

    public static State get(BlockPos pos) {
        return STATES.get(pos);
    }

    private AtcConsistCache() {
    }
}
